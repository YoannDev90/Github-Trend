use std::net::{IpAddr, Ipv4Addr, SocketAddr};
use std::sync::atomic::{AtomicI64, AtomicU64, Ordering};
use std::sync::RwLock;
use std::time::{Duration, Instant};

use serde_json::Value;

use crate::config::Config;
use crate::error::{CoreError, error_chain};

const ACCEPT: &str = "accept";
const GITHUB_JSON: &str = "application/vnd.github+json";

/// The knobs the settings dialog can change while the app runs.
#[derive(Debug, Clone, Copy)]
pub struct NetworkPolicy {
    pub max_retries: u32,
    pub base_backoff: Duration,
    pub timeout: Duration,
}

/// Blocking HTTP client with the retry/backoff policy from the config.
///
/// Blocking (rather than async) is deliberate: the Kotlin callers run core
/// calls on a background dispatcher, and a blocking FFI keeps the UniFFI
/// surface synchronous and trivially cancellable by dropping the caller.
pub struct Http {
    client: reqwest::blocking::Client,
    policy: RwLock<NetworkPolicy>,
    user_agent: String,
    connect_timeout: Duration,
    /// Last `x-ratelimit-remaining` and `x-ratelimit-reset` the API sent.
    /// Anonymous callers only get 60 requests an hour, so the enrichment has to
    /// know when to stop instead of walking into a wall of 403s.
    remaining: AtomicI64,
    reset_at: AtomicU64,
}

/// What is left of the hourly API quota, as last seen on a response.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Quota {
    pub remaining: Option<i64>,
    /// Epoch seconds at which the window resets.
    pub reset_at: Option<u64>,
}

impl Http {
    pub fn new(config: &Config) -> Result<Self, CoreError> {
        let user_agent = config.github.user_agent.clone();
        let connect_timeout = Duration::from_secs(config.trending.connect_timeout_seconds);
        let client = reqwest::blocking::Client::builder()
            .user_agent(&user_agent)
            .connect_timeout(connect_timeout)
            .pool_idle_timeout(Duration::from_secs(300))
            .build()
            .map_err(|err| CoreError::network_chain(&err))?;

        Ok(Self {
            client,
            user_agent,
            connect_timeout,
            remaining: AtomicI64::new(-1),
            reset_at: AtomicU64::new(0),
            policy: RwLock::new(NetworkPolicy {
                max_retries: config.trending.max_retries,
                base_backoff: Duration::from_millis(config.trending.base_backoff_milliseconds),
                timeout: Duration::from_secs(config.trending.request_timeout_seconds),
            }),
        })
    }

    /// Remembers the quota headers. Hosts that do not send them (the trending
    /// API, raw.githubusercontent.com) leave the previous value alone.
    fn note_quota(&self, response: &reqwest::blocking::Response) {
        if let Some(remaining) = header(response, "x-ratelimit-remaining")
            .and_then(|value| value.trim().parse::<i64>().ok())
        {
            self.remaining.store(remaining, Ordering::Relaxed);
        }
        if let Some(reset) = header(response, "x-ratelimit-reset")
            .and_then(|value| value.trim().parse::<u64>().ok())
        {
            self.reset_at.store(reset, Ordering::Relaxed);
        }
    }

    #[cfg(test)]
    pub fn set_quota_for_tests(&self, remaining: i64) {
        self.remaining.store(remaining, Ordering::Relaxed);
    }

    pub fn quota(&self) -> Quota {
        let remaining = self.remaining.load(Ordering::Relaxed);
        let reset_at = self.reset_at.load(Ordering::Relaxed);
        Quota {
            remaining: (remaining >= 0).then_some(remaining),
            reset_at: (reset_at > 0).then_some(reset_at),
        }
    }

    /// True when the quota is spent, or so low that the next call would be the
    /// last one. `reserve` keeps a few requests for the detail sheet.
    pub fn out_of_quota(&self, reserve: i64) -> bool {
        matches!(self.quota().remaining, Some(remaining) if remaining <= reserve)
    }

    /// Applies new timeouts and retry budgets without rebuilding the client,
    /// so the connection pool survives a settings change.
    pub fn set_policy(&self, policy: NetworkPolicy) {
        if let Ok(mut held) = self.policy.write() {
            tracing::info!(
                timeout_seconds = policy.timeout.as_secs(),
                max_retries = policy.max_retries,
                backoff_ms = policy.base_backoff.as_millis() as u64,
                "network policy updated"
            );
            *held = policy;
        }
    }

    fn policy(&self) -> NetworkPolicy {
        match self.policy.read() {
            Ok(held) => *held,
            Err(poisoned) => *poisoned.into_inner(),
        }
    }

    pub fn get_text(&self, url: &str, query: &[(&str, &str)]) -> Result<String, CoreError> {
        let response = self.execute("GET", url, true, || self.client.get(url).query(query))?;
        response.text().map_err(|err| CoreError::network_chain(&err))
    }

    pub fn get_json(&self, url: &str, bearer: Option<&str>) -> Result<Value, CoreError> {
        let response = self.execute("GET", url, true, || {
            let request = self.client.get(url).header(ACCEPT, GITHUB_JSON);
            with_bearer(request, bearer)
        })?;
        response.json().map_err(CoreError::parse)
    }

    /// A GET that also answers the `Link` header, which is how the REST API
    /// reports a total without paging through it.
    pub fn get_json_with_link(
        &self,
        url: &str,
        query: &[(&str, &str)],
        bearer: Option<&str>,
    ) -> Result<(Value, Option<String>), CoreError> {
        let response = self.execute("GET", url, true, || {
            let request = self
                .client
                .get(url)
                .header(ACCEPT, GITHUB_JSON)
                .query(query);
            with_bearer(request, bearer)
        })?;
        let link = header(&response, "link");
        let body = response.json().map_err(CoreError::parse)?;
        Ok((body, link))
    }

    pub fn post_json(
        &self,
        url: &str,
        body: &Value,
        bearer: Option<&str>,
    ) -> Result<Value, CoreError> {
        self.post_json_with_retries(url, body, bearer, true)
    }

    /// A GraphQL mutation is not safe to resend after a lost response: the
    /// first one may have been applied, and the retry would report "already
    /// starred" as a failure.
    pub fn post_json_once(
        &self,
        url: &str,
        body: &Value,
        bearer: Option<&str>,
    ) -> Result<Value, CoreError> {
        self.post_json_with_retries(url, body, bearer, false)
    }

    fn post_json_with_retries(
        &self,
        url: &str,
        body: &Value,
        bearer: Option<&str>,
        retry: bool,
    ) -> Result<Value, CoreError> {
        let response = self.execute("POST", url, retry, || {
            let request = self
                .client
                .post(url)
                .header(ACCEPT, GITHUB_JSON)
                .json(body);
            with_bearer(request, bearer)
        })?;
        response.json().map_err(CoreError::parse)
    }

    /// Form-encoded POST that answers JSON, as the OAuth endpoints do.
    /// Retried like the other verbs: a repeated device-flow poll is ignored
    /// until the user approves, and a lost device-code request can be asked
    /// for again. One keep-alive connection closed by the edge used to abort
    /// the whole sign-in.
    ///
    /// Android's system resolver sometimes answers NODATA for `github.com`
    /// while the browser still reaches it through its own DoH. In that case
    /// the request is retried once against an address resolved over HTTPS.
    pub fn post_form(&self, url: &str, form: &[(&str, String)]) -> Result<Value, CoreError> {
        let error = match self.post_form_direct(url, form) {
            Ok(payload) => return Ok(payload),
            Err(error) => error,
        };
        if !is_dns_error(&error) {
            return Err(error);
        }

        tracing::warn!(%error, "system DNS failed, trying DNS-over-HTTPS");
        match self.post_form_via_doh(url, form) {
            Ok(payload) => Ok(payload),
            Err(fallback) => {
                tracing::warn!(%fallback, "DNS-over-HTTPS fallback failed");
                Err(CoreError::Network {
                    detail: format!("{error}; DNS-over-HTTPS fallback failed: {fallback}"),
                })
            }
        }
    }

    fn post_form_direct(
        &self,
        url: &str,
        form: &[(&str, String)],
    ) -> Result<Value, CoreError> {
        let response = self.execute("POST", url, true, || {
            self.client
                .post(url)
                .header(ACCEPT, "application/json")
                .form(form)
        })?;
        response.json().map_err(CoreError::parse)
    }

    fn post_form_via_doh(
        &self,
        url: &str,
        form: &[(&str, String)],
    ) -> Result<Value, CoreError> {
        let parsed = reqwest::Url::parse(url).map_err(CoreError::parse)?;
        let host = parsed
            .host_str()
            .ok_or_else(|| CoreError::Network {
                detail: format!("{url} has no host"),
            })?
            .to_string();
        let port = parsed.port_or_known_default().unwrap_or(443);
        let ip = self.resolve_via_doh(&host)?;
        let client = reqwest::blocking::Client::builder()
            .user_agent(&self.user_agent)
            .connect_timeout(self.connect_timeout)
            .resolve(&host, SocketAddr::new(ip, port))
            .build()
            .map_err(|err| CoreError::network_chain(&err))?;
        let response = client
            .post(url)
            .header(ACCEPT, "application/json")
            .form(form)
            .timeout(self.policy().timeout)
            .send()
            .map_err(|err| CoreError::network_chain(&err))?;
        let status = response.status();
        if !status.is_success() {
            let detail = response.text().unwrap_or_default();
            return Err(CoreError::Http {
                status: status.as_u16(),
                detail: detail.chars().take(300).collect(),
            });
        }
        response.json().map_err(CoreError::parse)
    }

    fn resolve_via_doh(&self, host: &str) -> Result<IpAddr, CoreError> {
        const ENDPOINTS: [(&str, &str); 4] = [
            ("https://1.1.1.1/dns-query", "application/dns-json"),
            ("https://8.8.8.8/resolve", "application/dns-json"),
            ("https://cloudflare-dns.com/dns-query", "application/dns-json"),
            ("https://dns.google/resolve", "application/dns-json"),
        ];
        let mut last_error = None;
        for (endpoint, accept) in ENDPOINTS {
            let result = self.execute("GET", endpoint, true, || {
                self.client
                    .get(endpoint)
                    .query(&[("name", host), ("type", "A")])
                    .header(ACCEPT, accept)
            });
            match result {
                Ok(response) => match response.json::<Value>() {
                    Ok(payload) => {
                        if let Some(ip) = parse_doh_ipv4(&payload) {
                            tracing::info!(host, endpoint, ip = %ip, "DNS-over-HTTPS resolved");
                            return Ok(ip);
                        }
                        last_error = Some(CoreError::Parse {
                            detail: format!("{endpoint} returned no A record for {host}"),
                        });
                    }
                    Err(err) => last_error = Some(CoreError::parse(err)),
                },
                Err(err) => last_error = Some(err),
            }
        }
        Err(last_error.unwrap_or_else(|| CoreError::Network {
            detail: "DNS-over-HTTPS returned no address".to_string(),
        }))
    }

    /// Runs `build` with retries on 429 and 5xx, honouring the current policy.
    fn execute(
        &self,
        method: &str,
        url: &str,
        retry: bool,
        mut build: impl FnMut() -> reqwest::blocking::RequestBuilder,
    ) -> Result<reqwest::blocking::Response, CoreError> {
        let policy = self.policy();
        let max_retries = if retry { policy.max_retries } else { 0 };
        let redacted = redact(url);
        let started = Instant::now();
        let mut last_error: Option<CoreError> = None;

        for attempt in 0..=max_retries {
            let mut wait_hint: Option<Duration> = None;
            match build().timeout(policy.timeout).send() {
                Ok(response) => {
                    let status = response.status();
                    let remaining = header(&response, "x-ratelimit-remaining");
                    self.note_quota(&response);
                    let elapsed_ms = started.elapsed().as_millis() as u64;

                    // Per-request lines are for a debug session: at the default
                    // level they would bury the lifecycle events.
                    if status.is_success() {
                        tracing::debug!(
                            target: "gh_trend_core::http",
                            method,
                            url = %redacted,
                            status = status.as_u16(),
                            elapsed_ms,
                            attempt = attempt + 1,
                            rate_limit_remaining = remaining.as_deref(),
                            "request succeeded"
                        );
                        return Ok(response);
                    }

                    let retriable = status.as_u16() == 429 || status.is_server_error();
                    let retry_after = header(&response, "retry-after");
                    wait_hint = retry_after.as_deref().and_then(parse_retry_after);
                    let snippet: String = response
                        .text()
                        .unwrap_or_default()
                        .chars()
                        .take(300)
                        .collect();
                    let error = CoreError::Http {
                        status: status.as_u16(),
                        detail: snippet.clone(),
                    };

                    tracing::warn!(
                        target: "gh_trend_core::http",
                        method,
                        url = %redacted,
                        status = status.as_u16(),
                        elapsed_ms,
                        attempt = attempt + 1,
                        retriable,
                        retry_after = retry_after.as_deref(),
                        body = %snippet,
                        "request failed"
                    );

                    if !retriable || attempt >= max_retries {
                        return Err(error);
                    }
                    last_error = Some(error);
                }
                Err(err) => {
                    tracing::warn!(
                        target: "gh_trend_core::http",
                        method,
                        url = %redacted,
                        elapsed_ms = started.elapsed().as_millis() as u64,
                        attempt = attempt + 1,
                        error = %error_chain(&err),
                        "transport error"
                    );
                    if attempt >= max_retries {
                        return Err(CoreError::network_chain(&err));
                    }
                    last_error = Some(CoreError::network_chain(&err));
                }
            }

            let backoff = backoff_for(policy, attempt).max(wait_hint.unwrap_or_default());
            tracing::warn!(
                target: "gh_trend_core::http",
                method = method,
                url = %redacted,
                attempt = attempt + 1,
                delay_ms = backoff.as_millis() as u64,
                "retrying"
            );
            std::thread::sleep(backoff);
        }

        Err(last_error.unwrap_or_else(|| CoreError::network("request failed")))
    }
}

fn is_dns_error(error: &CoreError) -> bool {
    match error {
        CoreError::Network { detail } => {
            detail.contains("dns error") || detail.contains("failed to lookup address")
        }
        _ => false,
    }
}

fn parse_doh_ipv4(payload: &Value) -> Option<IpAddr> {
    payload
        .get("Answer")?
        .as_array()?
        .iter()
        .filter(|answer| answer.get("type").and_then(Value::as_u64) == Some(1))
        .filter_map(|answer| answer.get("data").and_then(Value::as_str))
        .find_map(|data| data.parse::<Ipv4Addr>().ok())
        .map(IpAddr::V4)
}

fn header(response: &reqwest::blocking::Response, name: &str) -> Option<String> {
    response
        .headers()
        .get(name)
        .and_then(|value| value.to_str().ok())
        .map(str::to_string)
}

fn backoff_for(policy: NetworkPolicy, attempt: u32) -> Duration {
    let factor = 1u32 << attempt.min(6);
    (policy.base_backoff * factor).min(Duration::from_secs(30))
}

/// `Retry-After` is either seconds or an HTTP date. Only seconds are used, and
/// they are capped so a bad header cannot freeze the UI for long.
fn parse_retry_after(value: &str) -> Option<Duration> {
    let seconds = value.trim().parse::<u64>().ok()?;
    Some(Duration::from_secs(seconds.min(60)))
}

/// Drops the query string, which is where tokens and secrets travel.
fn redact(url: &str) -> String {
    match url.split_once('?') {
        Some((base, _)) => format!("{base}?…"),
        None => url.to_string(),
    }
}

fn with_bearer(
    request: reqwest::blocking::RequestBuilder,
    bearer: Option<&str>,
) -> reqwest::blocking::RequestBuilder {
    match bearer {
        Some(token) => request.bearer_auth(token),
        None => request,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn urls_lose_their_query_string_before_being_logged() {
        assert_eq!(
            redact("https://api.github.com/search?q=x&access_token=secret"),
            "https://api.github.com/search?…"
        );
        assert_eq!(
            redact("https://api.github.com/rate_limit"),
            "https://api.github.com/rate_limit"
        );
    }

    #[test]
    fn the_quota_starts_unknown_and_respects_the_reserve() {
        let http = Http::new(&Config::default()).unwrap();
        assert_eq!(http.quota(), Quota { remaining: None, reset_at: None });
        assert!(!http.out_of_quota(2), "an unknown quota must not stop the batch");

        http.remaining.store(3, Ordering::Relaxed);
        http.reset_at.store(1_800_000_000, Ordering::Relaxed);
        assert!(!http.out_of_quota(2));
        assert!(http.out_of_quota(3), "the reserve itself counts as spent");

        http.remaining.store(0, Ordering::Relaxed);
        assert!(http.out_of_quota(0));
        assert_eq!(
            http.quota(),
            Quota { remaining: Some(0), reset_at: Some(1_800_000_000) }
        );
    }

    #[test]
    fn backoff_doubles_until_it_is_capped() {
        let policy = NetworkPolicy {
            max_retries: 5,
            base_backoff: Duration::from_millis(250),
            timeout: Duration::from_secs(20),
        };
        assert_eq!(backoff_for(policy, 0), Duration::from_millis(250));
        assert_eq!(backoff_for(policy, 1), Duration::from_millis(500));
        assert_eq!(backoff_for(policy, 2), Duration::from_millis(1000));
        assert_eq!(backoff_for(policy, 20), Duration::from_secs(16));
    }

    #[test]
    fn a_retried_form_post_tries_again_after_a_server_error() {
        use std::io::{Read, Write};
        use std::net::TcpListener;
        use std::sync::Arc;
        use std::sync::atomic::{AtomicUsize, Ordering};

        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let address = listener.local_addr().unwrap();
        let hits = Arc::new(AtomicUsize::new(0));
        let counter = Arc::clone(&hits);
        let server = std::thread::spawn(move || {
            for (index, stream) in listener.incoming().take(2).enumerate() {
                let mut stream = stream.unwrap();
                let mut buffer = [0u8; 2048];
                let _ = stream.read(&mut buffer);
                counter.fetch_add(1, Ordering::SeqCst);
                let (status, body) = if index == 0 {
                    ("500 Internal Server Error", r#"{"message":"boom"}"#)
                } else {
                    ("200 OK", r#"{"ok":true}"#)
                };
                let response = format!(
                    "HTTP/1.1 {status}\r\ncontent-type: application/json\r\ncontent-length: {}\r\nconnection: close\r\n\r\n{}",
                    body.len(),
                    body
                );
                let _ = stream.write_all(response.as_bytes());
            }
        });

        let mut config = Config::default();
        config.trending.base_backoff_milliseconds = 5;
        let http = Http::new(&config).unwrap();
        let payload = http
            .post_form(&format!("http://{address}/token"), &[("code", "abc".to_string())])
            .unwrap();

        assert_eq!(payload["ok"], true);
        assert_eq!(hits.load(Ordering::SeqCst), 2, "the POST was retried once");
        server.join().unwrap();
    }

    #[test]
    fn a_form_post_retries_after_a_dropped_connection() {
        use std::io::{Read, Write};
        use std::net::TcpListener;
        use std::sync::Arc;
        use std::sync::atomic::{AtomicUsize, Ordering};

        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let address = listener.local_addr().unwrap();
        let hits = Arc::new(AtomicUsize::new(0));
        let counter = Arc::clone(&hits);
        let server = std::thread::spawn(move || {
            for (index, stream) in listener.incoming().take(2).enumerate() {
                let mut stream = stream.unwrap();
                let mut buffer = [0u8; 2048];
                let _ = stream.read(&mut buffer);
                counter.fetch_add(1, Ordering::SeqCst);
                if index == 0 {
                    continue;
                }
                let body = r#"{"ok":true}"#;
                let response = format!(
                    "HTTP/1.1 200 OK\r\ncontent-type: application/json\r\ncontent-length: {}\r\nconnection: close\r\n\r\n{}",
                    body.len(),
                    body
                );
                let _ = stream.write_all(response.as_bytes());
            }
        });

        let mut config = Config::default();
        config.trending.base_backoff_milliseconds = 5;
        let http = Http::new(&config).unwrap();
        let payload = http
            .post_form(&format!("http://{address}/token"), &[("code", "abc".to_string())])
            .unwrap();

        assert_eq!(payload["ok"], true);
        assert_eq!(hits.load(Ordering::SeqCst), 2, "the dropped POST was retried");
        server.join().unwrap();
    }

    #[test]
    fn a_doh_answer_yields_its_first_ipv4_address() {
        let payload = json!({
            "Status": 0,
            "Answer": [
                {"name": "github.com.", "type": 5, "data": "github.com."},
                {"name": "github.com.", "type": 1, "data": "140.82.113.3"}
            ]
        });
        assert_eq!(
            parse_doh_ipv4(&payload),
            Some(IpAddr::V4(Ipv4Addr::new(140, 82, 113, 3)))
        );
        assert_eq!(parse_doh_ipv4(&json!({"Status": 3})), None);
    }

    #[test]
    fn only_a_dns_failure_triggers_the_doh_fallback() {
        assert!(is_dns_error(&CoreError::Network {
            detail: "client error (Connect): dns error: no address".to_string(),
        }));
        assert!(!is_dns_error(&CoreError::Network {
            detail: "connection reset by peer".to_string(),
        }));
        assert!(!is_dns_error(&CoreError::Auth {
            detail: "access denied".to_string(),
        }));
    }

    #[test]
    fn retry_after_is_read_in_seconds_and_capped() {
        assert_eq!(parse_retry_after("12"), Some(Duration::from_secs(12)));
        assert_eq!(parse_retry_after(" 3 "), Some(Duration::from_secs(3)));
        assert_eq!(parse_retry_after("3600"), Some(Duration::from_secs(60)));
        assert_eq!(parse_retry_after("Wed, 21 Oct 2015 07:28:00 GMT"), None);
    }
}
