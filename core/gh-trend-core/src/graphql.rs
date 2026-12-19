use serde_json::{json, Value};

use crate::config::Config;
use crate::error::CoreError;
use crate::http::Http;

/// One GraphQL call, with GitHub's error list turned into a `CoreError`.
pub fn call(
    http: &Http,
    config: &Config,
    token: &str,
    query: &str,
    variables: Value,
) -> Result<Value, CoreError> {
    call_with(http, config, token, query, variables, true, true)
}

/// A GraphQL mutation: the same parsing, but no resend after a lost answer.
pub fn call_once(
    http: &Http,
    config: &Config,
    token: &str,
    query: &str,
    variables: Value,
) -> Result<Value, CoreError> {
    call_with(http, config, token, query, variables, false, false)
}

fn call_with(
    http: &Http,
    config: &Config,
    token: &str,
    query: &str,
    variables: Value,
    retry: bool,
    allow_partial: bool,
) -> Result<Value, CoreError> {
    let body = json!({ "query": query, "variables": variables });
    let payload = if retry {
        http.post_json(&config.github.graph_ql_endpoint, &body, Some(token))?
    } else {
        http.post_json_once(&config.github.graph_ql_endpoint, &body, Some(token))?
    };

    if let Some(errors) = payload.get("errors").and_then(Value::as_array) {
        let messages: Vec<&str> = errors
            .iter()
            .filter_map(|error| error.get("message").and_then(Value::as_str))
            .collect();
        if !messages.is_empty() {
            let detail = messages.join("; ");
            let has_data = payload
                .get("data")
                .is_some_and(|data| !data.is_null());
            if allow_partial && has_data {
                tracing::warn!(%detail, "GraphQL answered with partial errors");
            } else {
                return Err(CoreError::GraphQl { detail });
            }
        }
    }

    Ok(payload)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::{Read, Write};
    use std::net::TcpListener;

    #[test]
    fn a_partial_query_keeps_its_data_but_a_mutation_fails() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let port = listener.local_addr().unwrap().port();
        std::thread::spawn(move || {
            for stream in listener.incoming().take(2) {
                let Ok(mut stream) = stream else { continue };
                let mut buffer = [0u8; 2048];
                let _ = stream.read(&mut buffer);
                let body = r#"{"data":{"viewer":{"lists":{"nodes":[]}}},"errors":[{"message":"one alias failed"}]}"#;
                let response = format!(
                    "HTTP/1.1 200 OK\r\ncontent-type: application/json\r\ncontent-length: {}\r\nconnection: close\r\n\r\n{}",
                    body.len(),
                    body
                );
                let _ = stream.write_all(response.as_bytes());
            }
        });

        let mut config = Config::default();
        config.github.graph_ql_endpoint = format!("http://127.0.0.1:{port}/graphql");
        config.trending.max_retries = 0;
        let http = Http::new(&config).unwrap();

        let partial = call(&http, &config, "token", "query { viewer { login } }", json!({}));
        assert!(partial.is_ok(), "a query keeps the aliases that answered");

        let mutation = call_once(
            &http,
            &config,
            "token",
            "mutation { addStar(input: { starrableId: \"R_1\" }) { starrable { viewerHasStarred } } }",
            json!({}),
        );
        assert!(mutation.is_err(), "a mutation must not look successful on an error");
    }
}
