use serde_json::Value;

use crate::config::Config;
use crate::db::Db;
use crate::error::CoreError;
use crate::http::Http;

/// The extra facts the trending feed does not carry, fetched per repository
/// from the REST API and cached for an hour.
#[derive(Debug, Clone, uniffi::Record, serde::Serialize, serde::Deserialize)]
pub struct RepoDetails {
    pub full_name: String,
    pub license: Option<String>,
    pub topics: Vec<String>,
    /// Age of the last push. `updated_at` cannot be used for this: starring a
    /// repository moves it. The UI says "updated 3 hours ago" from this value
    /// without owning a clock of its own.
    pub last_push_seconds_ago: u64,
    pub stars: u64,
    pub forks: u64,
    pub archived: bool,
}

pub fn fetch(
    db: &Db,
    http: &Http,
    config: &Config,
    owner: &str,
    name: &str,
    token: Option<&str>,
    force: bool,
) -> Result<RepoDetails, CoreError> {
    if !force {
        if let Some(json) = db.repo_details_json(owner, name)? {
            if let Ok(details) = serde_json::from_str::<RepoDetails>(&json) {
                return Ok(details);
            }
            tracing::warn!(owner, name, "ignoring unreadable repository details cache");
        }
    }

    let url = format!(
        "{}/repos/{owner}/{name}",
        config.github.api_base_url.trim_end_matches('/')
    );
    let payload = http.get_json(&url, token)?;
    let details = parse_details(&payload, owner, name)?;

    if let Ok(json) = serde_json::to_string(&details) {
        if let Err(err) = db.put_repo_details(
            owner,
            name,
            &json,
            config.trending.repository_details_cache_ttl_hours,
        ) {
            tracing::warn!(owner, name, %err, "failed to persist repository details");
        }
    }

    Ok(details)
}

fn parse_details(payload: &Value, owner: &str, name: &str) -> Result<RepoDetails, CoreError> {
    let pushed_at = payload
        .get("pushed_at")
        .and_then(Value::as_str)
        .or_else(|| payload.get("updated_at").and_then(Value::as_str))
        .unwrap_or_default();

    Ok(RepoDetails {
        full_name: payload
            .get("full_name")
            .and_then(Value::as_str)
            .map(str::to_string)
            .unwrap_or_else(|| format!("{owner}/{name}")),
        license: payload
            .pointer("/license/spdx_id")
            .and_then(Value::as_str)
            .filter(|spdx| *spdx != "NOASSERTION")
            .or_else(|| payload.pointer("/license/name").and_then(Value::as_str))
            .map(str::to_string),
        topics: payload
            .get("topics")
            .and_then(Value::as_array)
            .map(|topics| {
                topics
                    .iter()
                    .filter_map(Value::as_str)
                    .take(6)
                    .map(str::to_string)
                    .collect()
            })
            .unwrap_or_default(),
        last_push_seconds_ago: seconds_ago(pushed_at),
        stars: payload
            .get("stargazers_count")
            .and_then(Value::as_u64)
            .unwrap_or(0),
        forks: payload.get("forks_count").and_then(Value::as_u64).unwrap_or(0),
        archived: payload
            .get("archived")
            .and_then(Value::as_bool)
            .unwrap_or(false),
    })
}

/// Parses `2025-11-20T10:00:00Z` into "seconds since then".
///
/// Hand-rolled rather than pulling a date crate: the only shape GitHub sends
/// here is RFC 3339 in UTC, and the UI only needs a coarse age.
fn seconds_ago(timestamp: &str) -> u64 {
    let Ok(pushed) = parse_rfc3339_utc(timestamp) else {
        return 0;
    };
    now().saturating_sub(pushed)
}

fn now() -> u64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|elapsed| elapsed.as_secs())
        .unwrap_or(0)
}

fn parse_rfc3339_utc(timestamp: &str) -> Result<u64, CoreError> {
    let trimmed = timestamp.trim_end_matches('Z');
    let (date, time) = trimmed.split_once('T').ok_or_else(|| CoreError::Parse {
        detail: format!("{timestamp} is not an RFC 3339 timestamp"),
    })?;

    let mut date_parts = date.split('-');
    let year: i64 = parse_part(date_parts.next(), timestamp)?;
    let month: i64 = parse_part(date_parts.next(), timestamp)?;
    let day: i64 = parse_part(date_parts.next(), timestamp)?;

    let mut time_parts = time.split(':');
    let hour: i64 = parse_part(time_parts.next(), timestamp)?;
    let minute: i64 = parse_part(time_parts.next(), timestamp)?;
    let seconds_field = time_parts.next().unwrap_or("0");
    let second: i64 = parse_part(Some(seconds_field.split('.').next().unwrap_or("0")), timestamp)?;

    let days = days_from_civil(year, month, day);
    let stamp = days * 86_400 + hour * 3_600 + minute * 60 + second;
    Ok(stamp.max(0) as u64)
}

fn parse_part(part: Option<&str>, original: &str) -> Result<i64, CoreError> {
    part.and_then(|value| value.parse::<i64>().ok())
        .ok_or_else(|| CoreError::Parse {
            detail: format!("{original} is not an RFC 3339 timestamp"),
        })
}

/// Days since 1970-01-01, after Howard Hinnant's civil-from-days inverse.
fn days_from_civil(year: i64, month: i64, day: i64) -> i64 {
    let year = if month <= 2 { year - 1 } else { year };
    let era = if year >= 0 { year } else { year - 399 } / 400;
    let year_of_era = year - era * 400;
    let day_of_year = (153 * (month + if month > 2 { -3 } else { 9 }) + 2) / 5 + day - 1;
    let day_of_era = year_of_era * 365 + year_of_era / 4 - year_of_era / 100 + day_of_year;
    era * 146_097 + day_of_era - 719_468
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn details_are_parsed_from_the_rest_payload() {
        let payload = json!({
            "full_name": "rust-lang/rust",
            "license": { "spdx_id": "MIT", "name": "MIT License" },
            "topics": ["rust", "compiler", "language"],
            "pushed_at": "2025-11-20T10:00:00Z",
            "updated_at": "2025-11-28T16:00:00Z",
            "stargazers_count": 100_000,
            "forks_count": 13_000,
            "archived": false
        });

        let details = parse_details(&payload, "rust-lang", "rust").unwrap();
        assert_eq!(details.full_name, "rust-lang/rust");
        assert_eq!(details.license.as_deref(), Some("MIT"));
        assert_eq!(details.topics, ["rust", "compiler", "language"]);
        assert_eq!(details.stars, 100_000);
        assert!(details.last_push_seconds_ago > 0, "pushed_at wins over updated_at");
        assert!(!details.archived);
    }

    #[test]
    fn a_repository_without_a_licence_says_so() {
        let payload = json!({ "license": { "spdx_id": "NOASSERTION", "name": null }, "topics": [] });
        let details = parse_details(&payload, "a", "b").unwrap();
        assert_eq!(details.license, None);
        assert!(details.topics.is_empty());
        assert_eq!(details.full_name, "a/b");
    }

    #[test]
    fn timestamps_are_converted_to_epoch_seconds() {
        assert_eq!(parse_rfc3339_utc("1970-01-01T00:00:00Z").unwrap(), 0);
        assert_eq!(parse_rfc3339_utc("2024-01-01T00:00:00Z").unwrap(), 1_704_067_200);
        assert_eq!(parse_rfc3339_utc("2000-02-29T12:34:56Z").unwrap(), 951_827_696);
        assert!(parse_rfc3339_utc("not a date").is_err());
    }

    #[test]
    fn a_garbage_timestamp_reads_as_zero_seconds_ago() {
        assert_eq!(seconds_ago("garbage"), 0);
    }

    #[test]
    fn cached_details_are_served_without_the_network() {
        let dir = tempfile::tempdir().unwrap();
        let db = Db::open(&dir.path().join("test.db")).unwrap();

        let details = RepoDetails {
            full_name: "a/b".into(),
            license: Some("MIT".into()),
            topics: vec!["rust".into()],
            last_push_seconds_ago: 3_600,
            stars: 10,
            forks: 2,
            archived: false,
        };
        db.put_repo_details("a", "b", &serde_json::to_string(&details).unwrap(), 1)
            .unwrap();

        let cached: RepoDetails =
            serde_json::from_str(&db.repo_details_json("a", "b").unwrap().unwrap()).unwrap();
        assert_eq!(cached.topics, ["rust"]);
        assert_eq!(cached.last_push_seconds_ago, 3_600);
    }
}
