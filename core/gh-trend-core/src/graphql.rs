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
    call_with(http, config, token, query, variables, true)
}

/// A GraphQL mutation: the same parsing, but no resend after a lost answer.
pub fn call_once(
    http: &Http,
    config: &Config,
    token: &str,
    query: &str,
    variables: Value,
) -> Result<Value, CoreError> {
    call_with(http, config, token, query, variables, false)
}

fn call_with(
    http: &Http,
    config: &Config,
    token: &str,
    query: &str,
    variables: Value,
    retry: bool,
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
            return Err(CoreError::GraphQl {
                detail: messages.join("; "),
            });
        }
    }

    Ok(payload)
}
