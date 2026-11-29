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
    let body = json!({ "query": query, "variables": variables });
    let payload = http.post_json(&config.github.graph_ql_endpoint, &body, Some(token))?;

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
