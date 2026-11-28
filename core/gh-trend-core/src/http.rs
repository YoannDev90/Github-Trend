use std::time::Duration;

use serde_json::Value;

use crate::config::Config;
use crate::error::CoreError;

const ACCEPT: &str = "accept";
const GITHUB_JSON: &str = "application/vnd.github+json";

/// Blocking HTTP client with the retry/backoff policy from the config.
///
/// Blocking (rather than async) is deliberate: the Kotlin callers run core
/// calls on a background dispatcher, and a blocking FFI keeps the UniFFI
/// surface synchronous and trivially cancellable by dropping the caller.
pub struct Http {
    client: reqwest::blocking::Client,
    max_retries: u32,
    base_backoff: Duration,
}

impl Http {
    pub fn new(config: &Config) -> Result<Self, CoreError> {
        let client = reqwest::blocking::Client::builder()
            .user_agent(&config.github.user_agent)
            .timeout(Duration::from_secs(config.trending.request_timeout_seconds))
            .connect_timeout(Duration::from_secs(config.trending.connect_timeout_seconds))
            .pool_idle_timeout(Duration::from_secs(300))
            .build()
            .map_err(CoreError::network)?;

        Ok(Self {
            client,
            max_retries: config.trending.max_retries,
            base_backoff: Duration::from_millis(config.trending.base_backoff_milliseconds),
        })
    }

    pub fn get_text(&self, url: &str, query: &[(&str, &str)]) -> Result<String, CoreError> {
        let response = self.execute(url, || self.client.get(url).query(query))?;
        response.text().map_err(CoreError::network)
    }

    pub fn get_json(&self, url: &str, bearer: Option<&str>) -> Result<Value, CoreError> {
        let response = self.execute(url, || {
            let request = self.client.get(url).header(ACCEPT, GITHUB_JSON);
            with_bearer(request, bearer)
        })?;
        response.json().map_err(CoreError::parse)
    }

    pub fn post_json(
        &self,
        url: &str,
        body: &Value,
        bearer: Option<&str>,
    ) -> Result<Value, CoreError> {
        let response = self.execute(url, || {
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
    pub fn post_form(&self, url: &str, form: &[(&str, String)]) -> Result<Value, CoreError> {
        let response = self.execute(url, || {
            self.client
                .post(url)
                .header(ACCEPT, "application/json")
                .form(form)
        })?;
        response.json().map_err(CoreError::parse)
    }

    /// Runs `build` with retries on 429 and 5xx, honouring the backoff policy.
    fn execute(
        &self,
        url: &str,
        mut build: impl FnMut() -> reqwest::blocking::RequestBuilder,
    ) -> Result<reqwest::blocking::Response, CoreError> {
        let mut last_error: Option<CoreError> = None;

        for attempt in 0..=self.max_retries {
            match build().send() {
                Ok(response) => {
                    let status = response.status();
                    if status.is_success() {
                        return Ok(response);
                    }

                    let retriable = status.as_u16() == 429 || status.is_server_error();
                    let snippet = response
                        .text()
                        .unwrap_or_default()
                        .chars()
                        .take(300)
                        .collect::<String>();
                    let error = CoreError::Http {
                        status: status.as_u16(),
                        detail: snippet,
                    };

                    if !retriable || attempt == self.max_retries {
                        return Err(error);
                    }
                    last_error = Some(error);
                }
                Err(err) => {
                    if attempt == self.max_retries {
                        return Err(CoreError::network(err));
                    }
                    last_error = Some(CoreError::network(err));
                }
            }

            let backoff = self.backoff_for(attempt);
            tracing::warn!(attempt = attempt + 1, delay_ms = backoff.as_millis() as u64, url, "retrying HTTP request");
            std::thread::sleep(backoff);
        }

        Err(last_error.unwrap_or_else(|| CoreError::network("request failed")))
    }

    fn backoff_for(&self, attempt: u32) -> Duration {
        let factor = 1u32 << attempt.min(6);
        (self.base_backoff * factor).min(Duration::from_secs(30))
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
