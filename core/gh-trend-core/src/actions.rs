use serde_json::{json, Value};

use crate::config::Config;
use crate::db::Db;
use crate::error::CoreError;
use crate::graphql::{call, call_once};
use crate::http::Http;

/// What GitHub says about the signed-in user for one repository.
#[derive(Debug, Clone, Copy, uniffi::Record)]
pub struct RepoActionState {
    pub starred: bool,
    pub watching: bool,
}

/// One row of the batched state read.
#[derive(Debug, Clone, uniffi::Record)]
pub struct RepoActionRow {
    pub full_name: String,
    pub state: RepoActionState,
}

/// Repositories per batched request. Twenty aliases cost one point of quota.
pub const BATCH: usize = 20;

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

/// The star and watch state of up to [`BATCH`] repositories in one request.
///
/// Asking per repository cost one round trip each, which is what made a cold
/// start crawl: twelve sequential calls before the list showed its stars.
pub fn states(
    http: &Http,
    config: &Config,
    token: &str,
    slugs: &[String],
) -> Result<Vec<RepoActionRow>, CoreError> {
    let query = build_batch_query(slugs);
    if query.is_empty() {
        return Ok(Vec::new());
    }
    let payload = call(http, config, token, &query, json!({}))?;
    Ok(parse_batch(&payload, slugs))
}

fn build_batch_query(slugs: &[String]) -> String {
    let mut aliases = String::new();
    for (index, slug) in slugs.iter().enumerate() {
        let Some((owner, name)) = slug.split_once('/') else {
            continue;
        };
        if [owner, name]
            .iter()
            .any(|part| part.is_empty() || !part.chars().all(is_slug_char))
        {
            continue;
        }
        aliases.push_str(&format!(
            "r{index}: repository(owner: \"{owner}\", name: \"{name}\") {{ id viewerHasStarred viewerSubscription }} "
        ));
    }
    if aliases.is_empty() {
        return String::new();
    }
    format!("query States {{ {aliases}rateLimit {{ cost remaining }} }}")
}

fn is_slug_char(c: char) -> bool {
    c.is_ascii_alphanumeric() || matches!(c, '-' | '_' | '.')
}

/// Reads a batch answer, keeping the request order. Repositories the API
/// refused (renamed, deleted, invisible) come back as `null` and are skipped.
fn parse_batch(payload: &Value, slugs: &[String]) -> Vec<RepoActionRow> {
    let Some(data) = payload.get("data").and_then(Value::as_object) else {
        return Vec::new();
    };

    let mut rows: Vec<(usize, RepoActionRow)> = data
        .iter()
        .filter_map(|(alias, node)| {
            let index = alias.strip_prefix('r')?.parse::<usize>().ok()?;
            let slug = slugs.get(index)?;
            if node.is_null() {
                return None;
            }
            Some((
                index,
                RepoActionRow {
                    full_name: slug.clone(),
                    state: RepoActionState {
                        starred: node
                            .get("viewerHasStarred")
                            .and_then(Value::as_bool)
                            .unwrap_or(false),
                        watching: matches!(
                            node.get("viewerSubscription").and_then(Value::as_str),
                            Some("SUBSCRIBED")
                        ),
                    },
                },
            ))
        })
        .collect();
    rows.sort_by_key(|(index, _)| *index);
    rows.into_iter().map(|(_, row)| row).collect()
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
        let payload = call_once(http, config, token, query, json!({ "id": node.id }))?;
        state.starred = read_bool(
            &payload,
            if starred { "addStar" } else { "removeStar" },
            "starrable",
            "viewerHasStarred",
        )
        .unwrap_or(starred);
    }

    if let Err(err) = db.set_starred(&format!("{owner}/{name}"), state.starred) {
        tracing::warn!(
            repo = %format!("{owner}/{name}"),
            error = %err,
            "GitHub accepted the star but the local cache could not be updated"
        );
    }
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
        let payload = call_once(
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

    if let Err(err) = db.set_watched(&format!("{owner}/{name}"), state.watching) {
        tracing::warn!(
            repo = %format!("{owner}/{name}"),
            error = %err,
            "GitHub accepted the watch but the local cache could not be updated"
        );
    }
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
    let payload = call(
        http,
        config,
        token,
        NODE_QUERY,
        json!({ "owner": owner, "name": name }),
    )?;
    parse_node(&payload)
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
    fn the_batch_query_aliases_one_repository_per_slug() {
        let query = build_batch_query(&[
            "rust-lang/rust".to_string(),
            "o/n".to_string(),
            "no-slash".to_string(),
        ]);
        assert!(query.contains("r0: repository(owner: \"rust-lang\", name: \"rust\")"));
        assert!(query.contains("r1: repository(owner: \"o\", name: \"n\")"));
        assert!(!query.contains("r2:"));
    }

    #[test]
    fn the_batch_answer_keeps_the_request_order_and_skips_nulls() {
        let slugs = vec![
            "a/one".to_string(),
            "b/two".to_string(),
            "c/three".to_string(),
        ];
        let payload = json!({
            "data": {
                "r2": { "id": "R3", "viewerHasStarred": false, "viewerSubscription": "SUBSCRIBED" },
                "r0": { "id": "R1", "viewerHasStarred": true, "viewerSubscription": "IGNORED" },
                "r1": null,
            }
        });

        let rows = parse_batch(&payload, &slugs);
        assert_eq!(rows.len(), 2);
        assert_eq!(rows[0].full_name, "a/one");
        assert!(rows[0].state.starred);
        assert!(!rows[0].state.watching);
        assert_eq!(rows[1].full_name, "c/three");
        assert!(!rows[1].state.starred);
        assert!(rows[1].state.watching);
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
