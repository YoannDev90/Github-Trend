use serde_json::{json, Value};

use crate::config::Config;
use crate::db::Db;
use crate::error::CoreError;
use crate::http::Http;

/// What GitHub says about the signed-in user for one repository.
#[derive(Debug, Clone, Copy, uniffi::Record)]
pub struct RepoActionState {
    pub starred: bool,
    pub watching: bool,
}

const NODE_QUERY: &str = r#"query($owner: String!, $name: String!) {
  repository(owner: $owner, name: $name) { id viewerHasStarred viewerSubscription }
}"#;

const ADD_STAR: &str = r#"mutation($id: ID!) {
  addStar(input: { starrableId: $id }) { starrable { viewerHasStarred } }
}"#;

const REMOVE_STAR: &str = r#"mutation($id: ID!) {
  removeStar(input: { starrableId: $id }) { starrable { viewerHasStarred } }
}"#;

const SET_SUBSCRIPTION: &str = r#"mutation($id: ID!, $state: SubscriptionState!) {
  updateSubscription(input: { subscribableId: $id, state: $state }) {
    subscribable { viewerSubscription }
  }
}"#;

#[derive(Debug)]
struct Node {
    id: String,
    state: RepoActionState,
}

pub fn state(
    http: &Http,
    config: &Config,
    token: &str,
    owner: &str,
    name: &str,
) -> Result<RepoActionState, CoreError> {
    Ok(node(http, config, token, owner, name)?.state)
}

pub fn set_star(
    http: &Http,
    config: &Config,
    db: &Db,
    token: &str,
    owner: &str,
    name: &str,
    starred: bool,
) -> Result<RepoActionState, CoreError> {
    let node = node(http, config, token, owner, name)?;
    let mut state = node.state;

    if node.state.starred != starred {
        let query = if starred { ADD_STAR } else { REMOVE_STAR };
        let payload = graphql(http, config, token, query, json!({ "id": node.id }))?;
        state.starred = read_bool(
            &payload,
            if starred { "addStar" } else { "removeStar" },
            "starrable",
            "viewerHasStarred",
        )
        .unwrap_or(starred);
    }

    db.set_starred(&format!("{owner}/{name}"), state.starred)?;
    tracing::info!(repo = %format!("{owner}/{name}"), starred = state.starred, "star updated");
    Ok(state)
}

pub fn set_watch(
    http: &Http,
    config: &Config,
    db: &Db,
    token: &str,
    owner: &str,
    name: &str,
    watching: bool,
) -> Result<RepoActionState, CoreError> {
    let node = node(http, config, token, owner, name)?;
    let mut state = node.state;

    if node.state.watching != watching {
        let target = if watching { "SUBSCRIBED" } else { "UNSUBSCRIBED" };
        let payload = graphql(
            http,
            config,
            token,
            SET_SUBSCRIPTION,
            json!({ "id": node.id, "state": target }),
        )?;
        state.watching = read_subscription(&payload)
            .map(|value| value == "SUBSCRIBED")
            .unwrap_or(watching);
    }

    db.set_watched(&format!("{owner}/{name}"), state.watching)?;
    tracing::info!(repo = %format!("{owner}/{name}"), watching = state.watching, "watch updated");
    Ok(state)
}

fn node(
    http: &Http,
    config: &Config,
    token: &str,
    owner: &str,
    name: &str,
) -> Result<Node, CoreError> {
    let payload = graphql(
        http,
        config,
        token,
        NODE_QUERY,
        json!({ "owner": owner, "name": name }),
    )?;
    parse_node(&payload)
}

fn graphql(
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

fn parse_node(payload: &Value) -> Result<Node, CoreError> {
    let repository = payload
        .pointer("/data/repository")
        .filter(|value| !value.is_null())
        .ok_or_else(|| CoreError::GraphQl {
            detail: "repository not found, or the token cannot see it".to_string(),
        })?;

    Ok(Node {
        id: repository
            .get("id")
            .and_then(Value::as_str)
            .ok_or_else(|| CoreError::GraphQl {
                detail: "the answer has no repository id".to_string(),
            })?
            .to_string(),
        state: RepoActionState {
            starred: repository
                .get("viewerHasStarred")
                .and_then(Value::as_bool)
                .unwrap_or(false),
            watching: matches!(
                repository.get("viewerSubscription").and_then(Value::as_str),
                Some("SUBSCRIBED")
            ),
        },
    })
}

fn read_bool(payload: &Value, mutation: &str, node: &str, field: &str) -> Option<bool> {
    payload
        .pointer(&format!("/data/{mutation}/{node}/{field}"))
        .and_then(Value::as_bool)
}

fn read_subscription(payload: &Value) -> Option<String> {
    payload
        .pointer("/data/updateSubscription/subscribable/viewerSubscription")
        .and_then(Value::as_str)
        .map(str::to_string)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_node_query_answers_the_current_state() {
        let payload = json!({
            "data": { "repository": {
                "id": "R_kgDO1",
                "viewerHasStarred": true,
                "viewerSubscription": "SUBSCRIBED"
            }}
        });

        let node = parse_node(&payload).unwrap();
        assert_eq!(node.id, "R_kgDO1");
        assert!(node.state.starred);
        assert!(node.state.watching);
    }

    #[test]
    fn watched_and_starred_are_independent() {
        let payload = json!({
            "data": { "repository": {
                "id": "R_1", "viewerHasStarred": false, "viewerSubscription": "IGNORED"
            }}
        });

        let node = parse_node(&payload).unwrap();
        assert!(!node.state.starred);
        assert!(!node.state.watching);
    }

    #[test]
    fn a_missing_repository_is_an_explicit_error() {
        let error = parse_node(&json!({ "data": { "repository": null } })).unwrap_err();
        assert!(error.to_string().contains("not found"));
    }

    #[test]
    fn mutations_are_read_back() {
        let payload = json!({ "data": { "addStar": { "starrable": { "viewerHasStarred": true } } } });
        assert_eq!(read_bool(&payload, "addStar", "starrable", "viewerHasStarred"), Some(true));

        let payload = json!({ "data": { "updateSubscription": {
            "subscribable": { "viewerSubscription": "SUBSCRIBED" }
        }}});
        assert_eq!(read_subscription(&payload).as_deref(), Some("SUBSCRIBED"));
    }
}
