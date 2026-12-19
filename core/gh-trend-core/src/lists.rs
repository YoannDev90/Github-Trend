use serde_json::{json, Value};

use crate::config::Config;
use crate::error::CoreError;
use crate::graphql::{call, call_once};
use crate::http::Http;

/// A GitHub star list, as the viewer sees it.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct StarList {
    pub id: String,
    pub name: String,
    pub description: Option<String>,
    pub is_private: bool,
    pub item_count: u64,
}

/// The repository node id and the lists it currently belongs to.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct RepoListMembership {
    pub item_id: String,
    pub list_ids: Vec<String>,
}

const VIEWER_LISTS: &str = r#"query {
  viewer {
    lists(first: 100) {
      nodes { id name description isPrivate items { totalCount } }
    }
  }
}"#;

const REPOSITORY_ID: &str = r#"query($owner: String!, $name: String!) {
  repository(owner: $owner, name: $name) { id }
}"#;

const ITEM_LISTS: &str = r#"query($id: ID!) {
  node(id: $id) { ... on Repository { listIds } }
}"#;

const CREATE_LIST: &str = r#"mutation($name: String!, $description: String, $isPrivate: Boolean!) {
  createUserList(input: { name: $name, description: $description, isPrivate: $isPrivate }) {
    list { id name description isPrivate items { totalCount } }
  }
}"#;

const SET_ITEM_LISTS: &str = r#"mutation($itemId: ID!, $listIds: [ID!]!) {
  updateUserListsForItem(input: { itemId: $itemId, listIds: $listIds }) {
    item { ... on Repository { nameWithOwner } }
  }
}"#;

pub fn viewer_lists(
    http: &Http,
    config: &Config,
    token: &str,
) -> Result<Vec<StarList>, CoreError> {
    let payload = call(http, config, token, VIEWER_LISTS, json!({}))?;
    Ok(parse_lists(&payload))
}

pub fn repo_membership(
    http: &Http,
    config: &Config,
    token: &str,
    owner: &str,
    name: &str,
) -> Result<RepoListMembership, CoreError> {
    let item_id = repository_id(http, config, token, owner, name)?;
    let payload = call(http, config, token, ITEM_LISTS, json!({ "id": item_id }))?;
    let list_ids = payload
        .pointer("/data/node/listIds")
        .and_then(Value::as_array)
        .map(|ids| {
            ids.iter()
                .filter_map(Value::as_str)
                .map(str::to_string)
                .collect()
        })
        .unwrap_or_default();
    Ok(RepoListMembership { item_id, list_ids })
}

pub fn create_list(
    http: &Http,
    config: &Config,
    token: &str,
    name: &str,
    description: Option<String>,
    is_private: bool,
) -> Result<StarList, CoreError> {
    let name = name.trim();
    if name.is_empty() {
        return Err(CoreError::GraphQl {
            detail: "a star list needs a name".to_string(),
        });
    }
    let payload = call_once(
        http,
        config,
        token,
        CREATE_LIST,
        json!({
            "name": name,
            "description": description.filter(|text| !text.trim().is_empty()),
            "isPrivate": is_private,
        }),
    )?;
    parse_list(payload.pointer("/data/createUserList/list").unwrap_or(&Value::Null)).ok_or_else(
        || CoreError::GraphQl {
            detail: "GitHub did not return the new list".to_string(),
        },
    )
}

/// Replaces the list memberships of one repository: the ids given here are the
/// complete set afterwards, which is what `updateUserListsForItem` expects.
pub fn set_repo_lists(
    http: &Http,
    config: &Config,
    token: &str,
    owner: &str,
    name: &str,
    list_ids: &[String],
) -> Result<(), CoreError> {
    let item_id = repository_id(http, config, token, owner, name)?;
    let mut unique: Vec<&str> = Vec::with_capacity(list_ids.len());
    for id in list_ids {
        let id = id.trim();
        if !id.is_empty() && !unique.contains(&id) {
            unique.push(id);
        }
    }
    call_once(
        http,
        config,
        token,
        SET_ITEM_LISTS,
        json!({ "itemId": item_id, "listIds": unique }),
    )?;
    Ok(())
}

fn repository_id(
    http: &Http,
    config: &Config,
    token: &str,
    owner: &str,
    name: &str,
) -> Result<String, CoreError> {
    let payload = call(
        http,
        config,
        token,
        REPOSITORY_ID,
        json!({ "owner": owner, "name": name }),
    )?;
    payload
        .pointer("/data/repository/id")
        .and_then(Value::as_str)
        .map(str::to_string)
        .ok_or_else(|| CoreError::GraphQl {
            detail: "repository not found, or the token cannot see it".to_string(),
        })
}

fn parse_lists(payload: &Value) -> Vec<StarList> {
    payload
        .pointer("/data/viewer/lists/nodes")
        .and_then(Value::as_array)
        .map(|nodes| nodes.iter().filter_map(parse_list).collect())
        .unwrap_or_default()
}

fn parse_list(node: &Value) -> Option<StarList> {
    Some(StarList {
        id: node.get("id")?.as_str()?.to_string(),
        name: node.get("name")?.as_str()?.to_string(),
        description: node
            .get("description")
            .and_then(Value::as_str)
            .map(str::to_string),
        is_private: node.get("isPrivate").and_then(Value::as_bool).unwrap_or(false),
        item_count: node
            .pointer("/items/totalCount")
            .and_then(Value::as_u64)
            .unwrap_or(0),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn lists_are_read_with_their_counters() {
        let payload = json!({
            "data": { "viewer": { "lists": { "nodes": [
                { "id": "L_1", "name": "Rust", "description": null, "isPrivate": false,
                  "items": { "totalCount": 12 } },
                { "id": "L_2", "name": "Read later", "description": "weekend",
                  "isPrivate": true, "items": { "totalCount": 3 } }
            ] } } }
        });

        let lists = parse_lists(&payload);
        assert_eq!(lists.len(), 2);
        assert_eq!(lists[0].name, "Rust");
        assert_eq!(lists[0].item_count, 12);
        assert!(lists[1].is_private);
        assert_eq!(lists[1].description.as_deref(), Some("weekend"));
    }

    #[test]
    fn a_missing_viewer_answers_no_list() {
        assert!(parse_lists(&json!({ "data": { "viewer": null } })).is_empty());
        assert!(parse_lists(&json!({})).is_empty());
    }

    #[test]
    fn membership_reads_the_list_ids() {
        let payload = json!({ "data": { "node": { "listIds": ["L_1", "L_3"] } } });
        let ids: Vec<String> = payload
            .pointer("/data/node/listIds")
            .and_then(Value::as_array)
            .map(|ids| ids.iter().filter_map(Value::as_str).map(str::to_string).collect())
            .unwrap_or_default();
        assert_eq!(ids, vec!["L_1".to_string(), "L_3".to_string()]);
    }
}
