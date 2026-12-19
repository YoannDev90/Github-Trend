use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use serde_json::Value;

use crate::config::Config;
use crate::db::Db;
use crate::error::CoreError;
use crate::http::Http;
use crate::vault::Vault;

const DEVICE_GRANT: &str = "urn:ietf:params:oauth:grant-type:device_code";

/// What the UI shows while the user approves the app in a browser.
#[derive(Debug, Clone, uniffi::Record)]
pub struct DeviceCode {
    pub device_code: String,
    pub user_code: String,
    pub verification_uri: String,
    pub expires_in_seconds: u64,
    pub interval_seconds: u64,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct AuthSession {
    pub login: String,
    pub name: Option<String>,
    pub email: Option<String>,
    pub avatar_url: Option<String>,
    pub scopes: Vec<String>,
    /// Unix seconds, 0 when the token has no expiry.
    pub expires_at_epoch_seconds: u64,
}

struct Profile {
    id: i64,
    login: String,
    name: Option<String>,
    email: Option<String>,
    avatar_url: Option<String>,
}

enum Poll {
    Pending,
    SlowDown,
    Authorized {
        token: String,
        scopes: Vec<String>,
        expires_in: Option<u64>,
    },
}

/// Asks GitHub for a device code: the user types `user_code` on github.com.
pub fn begin(http: &Http, config: &Config) -> Result<DeviceCode, CoreError> {
    let form = [
        ("client_id", config.github.client_id.clone()),
        ("scope", config.github.scope_public.clone()),
    ];
    tracing::info!("starting the device-flow sign-in");
    let payload = http.post_form(&config.github.device_code_endpoint, &form)?;
    let code = parse_device_code(&payload)?;
    tracing::debug!(
        interval_seconds = code.interval_seconds,
        expires_in = code.expires_in_seconds,
        "device code obtained"
    );
    Ok(code)
}

/// Polls until the user approves, denies, cancels, or the code expires.
/// Blocking: the Kotlin side runs it on IO, and a generation bump stops it from
/// another thread within one poll step. A generation, rather than a flag, keeps
/// a new sign-in from reviving the poll of a cancelled one.
#[allow(clippy::too_many_arguments)]
pub fn await_authorization(
    http: &Http,
    config: &Config,
    db: &Db,
    vault: &Vault,
    device_code: &str,
    interval_seconds: u64,
    expires_in_seconds: u64,
    generation: u64,
    cancel: &AtomicU64,
) -> Result<AuthSession, CoreError> {
    let deadline = Instant::now() + Duration::from_secs(expires_in_seconds.clamp(30, 3600));
    let mut interval = Duration::from_secs(interval_seconds.clamp(1, 30));

    loop {
        if cancelled(generation, cancel) {
            return Err(cancelled_error());
        }
        if Instant::now() >= deadline {
            return Err(CoreError::Auth {
                detail: "the code expired before it was approved".to_string(),
            });
        }

        sleep_cancellable(interval, generation, cancel)?;

        match poll_once(http, config, device_code)? {
            Poll::Pending => {}
            Poll::SlowDown => interval += Duration::from_secs(5),
            Poll::Authorized {
                token,
                scopes,
                expires_in,
            } => {
                if cancelled(generation, cancel) {
                    return Err(cancelled_error());
                }
                let profile = fetch_profile(http, config, &token)?;
                let expires_at = expires_in.map(|secs| now() + secs).unwrap_or(0);
                let sealed = vault.seal(&token)?;

                db.put_auth_token(
                    profile.id,
                    &profile.login,
                    profile.name.as_deref(),
                    profile.email.as_deref(),
                    profile.avatar_url.as_deref(),
                    &sealed,
                    &scopes,
                    &expires_at.to_string(),
                )?;

                return Ok(AuthSession {
                    login: profile.login,
                    name: profile.name,
                    email: profile.email,
                    avatar_url: profile.avatar_url,
                    scopes,
                    expires_at_epoch_seconds: expires_at,
                });
            }
        }
    }
}

/// The stored session, without any network call. An expired token is revoked
/// and reported as signed out, so the UI never offers actions that cannot work.
pub fn session(db: &Db) -> Result<Option<AuthSession>, CoreError> {
    let Some(stored) = db.auth_token()? else {
        return Ok(None);
    };
    let expires_at: u64 = stored.expires_at.parse().unwrap_or(0);
    if expires_at != 0 && expires_at <= now() {
        tracing::info!(login = %stored.login, "the stored token expired, signing out");
        db.revoke_auth_token()?;
        return Ok(None);
    }

    Ok(Some(AuthSession {
        login: stored.login,
        name: stored.name,
        email: stored.email,
        avatar_url: stored.avatar_url,
        scopes: stored.scopes,
        expires_at_epoch_seconds: expires_at,
    }))
}

/// The plain-text token, or `NotSignedIn`.
pub fn token(db: &Db, vault: &Vault) -> Result<String, CoreError> {
    let stored = db.auth_token()?.ok_or(CoreError::NotSignedIn)?;
    let expires_at: u64 = stored.expires_at.parse().unwrap_or(0);
    if expires_at != 0 && expires_at <= now() {
        return Err(CoreError::NotSignedIn);
    }
    vault.reveal(&stored.encrypted_token)
}

pub fn sign_out(db: &Db) -> Result<(), CoreError> {
    db.revoke_auth_token()
}

fn cancelled(generation: u64, cancel: &AtomicU64) -> bool {
    cancel.load(Ordering::Relaxed) != generation
}

fn cancelled_error() -> CoreError {
    CoreError::Auth {
        detail: "the sign-in was cancelled".to_string(),
    }
}

fn sleep_cancellable(
    duration: Duration,
    generation: u64,
    cancel: &AtomicU64,
) -> Result<(), CoreError> {
    let mut slept = Duration::ZERO;
    while slept < duration {
        if cancelled(generation, cancel) {
            return Err(cancelled_error());
        }
        let step = Duration::from_millis(200).min(duration - slept);
        std::thread::sleep(step);
        slept += step;
    }
    Ok(())
}

fn poll_once(http: &Http, config: &Config, device_code: &str) -> Result<Poll, CoreError> {
    let form = [
        ("client_id", config.github.client_id.clone()),
        ("device_code", device_code.to_string()),
        ("grant_type", DEVICE_GRANT.to_string()),
    ];
    let payload = http.post_form(&config.github.access_token_endpoint, &form)?;
    parse_token_payload(&payload)
}

fn fetch_profile(http: &Http, config: &Config, token: &str) -> Result<Profile, CoreError> {
    let url = format!("{}/user", config.github.api_base_url.trim_end_matches('/'));
    parse_profile(&http.get_json(&url, Some(token))?)
}

fn parse_device_code(payload: &Value) -> Result<DeviceCode, CoreError> {
    let text = |key: &str| payload.get(key).and_then(Value::as_str).map(str::to_string);

    if let Some(error) = text("error") {
        return Err(CoreError::Auth {
            detail: match text("error_description") {
                Some(description) if !description.is_empty() => format!("{error}: {description}"),
                _ => error,
            },
        });
    }

    let required = |key: &str| {
        text(key).ok_or_else(|| CoreError::Auth {
            detail: format!("the device code answer has no {key}"),
        })
    };

    Ok(DeviceCode {
        device_code: required("device_code")?,
        user_code: required("user_code")?,
        verification_uri: required("verification_uri")?,
        expires_in_seconds: payload
            .get("expires_in")
            .and_then(Value::as_u64)
            .unwrap_or(900),
        interval_seconds: payload.get("interval").and_then(Value::as_u64).unwrap_or(5),
    })
}

fn parse_token_payload(payload: &Value) -> Result<Poll, CoreError> {
    if let Some(error) = payload.get("error").and_then(Value::as_str) {
        return match error {
            "authorization_pending" => Ok(Poll::Pending),
            "slow_down" => Ok(Poll::SlowDown),
            "expired_token" => Err(CoreError::Auth {
                detail: "the code expired, start the sign-in again".to_string(),
            }),
            "access_denied" => Err(CoreError::Auth {
                detail: "the sign-in was cancelled".to_string(),
            }),
            "device_flow_disabled" => Err(CoreError::Auth {
                detail: "device flow is disabled for this OAuth app".to_string(),
            }),
            "incorrect_client_credentials" => Err(CoreError::Auth {
                detail: "GitHub rejected the OAuth client id".to_string(),
            }),
            other => Err(CoreError::Auth {
                detail: other.to_string(),
            }),
        };
    }

    let token = payload
        .get("access_token")
        .and_then(Value::as_str)
        .ok_or_else(|| CoreError::Auth {
            detail: "the token answer has no access_token".to_string(),
        })?;

    Ok(Poll::Authorized {
        token: token.to_string(),
        scopes: parse_scopes(payload.get("scope").and_then(Value::as_str).unwrap_or("")),
        expires_in: payload.get("expires_in").and_then(Value::as_u64),
    })
}

fn parse_scopes(raw: &str) -> Vec<String> {
    raw.split([',', ' '])
        .map(str::trim)
        .filter(|scope| !scope.is_empty())
        .map(str::to_string)
        .collect()
}

fn parse_profile(payload: &Value) -> Result<Profile, CoreError> {
    let login = payload
        .get("login")
        .and_then(Value::as_str)
        .ok_or_else(|| CoreError::Auth {
            detail: "the profile answer has no login".to_string(),
        })?;

    Ok(Profile {
        id: payload.get("id").and_then(Value::as_i64).unwrap_or_default(),
        login: login.to_string(),
        name: payload.get("name").and_then(Value::as_str).map(str::to_string),
        email: payload.get("email").and_then(Value::as_str).map(str::to_string),
        avatar_url: payload
            .get("avatar_url")
            .and_then(Value::as_str)
            .map(|url| crate::text::avatar_url(url, 160)),
    })
}

fn now() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|elapsed| elapsed.as_secs())
        .unwrap_or(0)
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn device_code_answer_is_parsed() {
        let payload = json!({
            "device_code": "device-123",
            "user_code": "ABCD-1234",
            "verification_uri": "https://github.com/login/device",
            "expires_in": 900,
            "interval": 5
        });

        let code = parse_device_code(&payload).unwrap();
        assert_eq!(code.user_code, "ABCD-1234");
        assert_eq!(code.verification_uri, "https://github.com/login/device");
        assert_eq!(code.expires_in_seconds, 900);
        assert_eq!(code.interval_seconds, 5);
    }

    #[test]
    fn a_rejected_client_id_is_reported_plainly() {
        let payload = json!({ "error": "unauthorized_client", "error_description": "bad client" });
        let error = parse_device_code(&payload).unwrap_err();
        assert!(error.to_string().contains("unauthorized_client"));
    }

    #[test]
    fn pending_and_slow_down_keep_the_flow_alive() {
        assert!(matches!(
            parse_token_payload(&json!({ "error": "authorization_pending" })).unwrap(),
            Poll::Pending
        ));
        assert!(matches!(
            parse_token_payload(&json!({ "error": "slow_down" })).unwrap(),
            Poll::SlowDown
        ));
    }

    #[test]
    fn a_denied_or_expired_code_stops_the_flow() {
        assert!(parse_token_payload(&json!({ "error": "access_denied" })).is_err());
        assert!(parse_token_payload(&json!({ "error": "expired_token" })).is_err());
    }

    #[test]
    fn an_authorized_answer_yields_the_token_and_scopes() {
        let payload = json!({
            "access_token": "gho_abc",
            "scope": "read:user,user:email,notifications",
            "token_type": "bearer"
        });

        match parse_token_payload(&payload).unwrap() {
            Poll::Authorized { token, scopes, expires_in } => {
                assert_eq!(token, "gho_abc");
                assert_eq!(scopes, ["read:user", "user:email", "notifications"]);
                assert_eq!(expires_in, None);
            }
            _ => panic!("expected an authorized answer"),
        }
    }

    #[test]
    fn the_profile_is_parsed() {
        let profile = parse_profile(&json!({
            "id": 42,
            "login": "octocat",
            "name": "The Octocat",
            "email": null,
            "avatar_url": "https://avatars.githubusercontent.com/u/42"
        }))
        .unwrap();

        assert_eq!(profile.id, 42);
        assert_eq!(profile.login, "octocat");
        assert_eq!(profile.email, None);
    }

    #[test]
    fn a_stored_token_is_readable_and_revocable() {
        let dir = tempfile::tempdir().unwrap();
        let db = Db::open(&dir.path().join("test.db")).unwrap();
        let vault = Vault::open(dir.path()).unwrap();

        assert!(session(&db).unwrap().is_none());
        assert!(matches!(token(&db, &vault), Err(CoreError::NotSignedIn)));

        let sealed = vault.seal("gho_secret").unwrap();
        db.put_auth_token(42, "octocat", Some("The Octocat"), None, None, &sealed,
            &["read:user".to_string()], "0")
            .unwrap();

        let stored = session(&db).unwrap().unwrap();
        assert_eq!(stored.login, "octocat");
        assert_eq!(stored.scopes, ["read:user"]);
        assert_eq!(stored.expires_at_epoch_seconds, 0);
        assert_eq!(token(&db, &vault).unwrap(), "gho_secret");

        sign_out(&db).unwrap();
        assert!(session(&db).unwrap().is_none());
        assert!(matches!(token(&db, &vault), Err(CoreError::NotSignedIn)));
    }

    #[test]
    fn an_expired_token_is_signed_out() {
        let dir = tempfile::tempdir().unwrap();
        let db = Db::open(&dir.path().join("test.db")).unwrap();
        let vault = Vault::open(dir.path()).unwrap();
        let sealed = vault.seal("gho_secret").unwrap();

        db.put_auth_token(42, "octocat", None, None, None, &sealed, &[], "1")
            .unwrap();

        assert!(session(&db).unwrap().is_none());
        assert!(matches!(token(&db, &vault), Err(CoreError::NotSignedIn)));
    }

    #[test]
    fn a_future_expiry_keeps_the_session() {
        let dir = tempfile::tempdir().unwrap();
        let db = Db::open(&dir.path().join("test.db")).unwrap();
        let vault = Vault::open(dir.path()).unwrap();
        let sealed = vault.seal("gho_secret").unwrap();
        let expires = (now() + 3_600).to_string();

        db.put_auth_token(42, "octocat", None, None, None, &sealed, &[], &expires)
            .unwrap();

        assert!(session(&db).unwrap().is_some());
        assert_eq!(token(&db, &vault).unwrap(), "gho_secret");
    }

    #[test]
    fn a_cancelled_sign_in_stops_sleeping_at_once() {
        let cancel = AtomicU64::new(2);
        let started = Instant::now();
        assert!(sleep_cancellable(Duration::from_secs(5), 1, &cancel).is_err());
        assert!(started.elapsed() < Duration::from_secs(1));
    }
}
