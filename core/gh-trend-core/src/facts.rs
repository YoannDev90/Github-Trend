//! Everything the trending feed does not carry: counters, licence, topics,
//! language breakdown, dates, size, last release.
//!
//! One GraphQL request covers twenty repositories with all of that nested, and
//! costs a single point of quota — the same data over the anonymous REST API
//! takes two requests per repository. Signed out there is no GraphQL, so the
//! REST path stays as a degraded fallback. Results are cached for an hour.

use serde_json::{json, Value};

use crate::config::Config;
use crate::db::Db;
use crate::error::CoreError;
use crate::http::Http;

/// Repositories per GraphQL request. Twenty aliases with nested languages,
/// topics and a release still cost one point of quota.
pub const BATCH: usize = 20;

/// Languages kept per repository, matching the `first: 12` of the query.
const LANGUAGE_LIMIT: usize = 12;

/// Rows enriched per load when the caller is anonymous.
const REST_BUDGET: usize = 12;

/// Requests kept in hand when the quota runs low, so opening a detail sheet
/// still works after a feed has eaten the hourly allowance.
pub const QUOTA_RESERVE: i64 = 2;

/// The REST path asks for the repository and then for its contributors.
const REQUESTS_PER_REPO: i64 = 2;

#[derive(Debug, Clone, PartialEq, uniffi::Record, serde::Serialize, serde::Deserialize)]
pub struct LanguageShare {
    pub name: String,
    /// GitHub's own colour for the language; the UI has a catalogue fallback.
    pub color: Option<String>,
    /// Share of the codebase, 0–100 with one decimal.
    pub percent: f64,
    pub bytes: u64,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record, serde::Serialize, serde::Deserialize)]
pub struct RepoFacts {
    pub full_name: String,
    pub stars: u64,
    pub forks: u64,
    pub watchers: u64,
    pub open_issues: u64,
    pub open_pulls: u64,
    pub license: Option<String>,
    pub topics: Vec<String>,
    pub primary_language: Option<String>,
    /// Biggest first.
    pub languages: Vec<LanguageShare>,
    /// Age of the last push. `updated_at` cannot be used for this: starring a
    /// repository moves it.
    pub pushed_seconds_ago: u64,
    pub created_seconds_ago: u64,
    pub is_archived: bool,
    pub size_kb: u64,
    pub homepage: Option<String>,
    pub latest_release: Option<String>,
    pub latest_release_seconds_ago: Option<u64>,
    /// Only known once asked for: GraphQL has no contributor count, so the
    /// sheet pays one REST request the first time it is opened.
    #[serde(default)]
    pub contributors_total: Option<u64>,
    /// True for the signed-out REST path, which does not fetch the open pull
    /// count or the latest release. The UI shows those as unknown, not zero.
    #[serde(default)]
    pub rest_source: bool,
}

/// The fields every alias asks for. Kept in one place so the query and the
/// parser cannot drift apart unnoticed.
const FIELDS: &str = "nameWithOwner \
    stargazerCount forkCount \
    watchers { totalCount } \
    issues(states: OPEN) { totalCount } \
    pullRequests(states: OPEN) { totalCount } \
    licenseInfo { spdxId } \
    repositoryTopics(first: 10) { nodes { topic { name } } } \
    primaryLanguage { name } \
    languages(first: 12, orderBy: {field: SIZE, direction: DESC}) { \
        totalSize edges { size node { name color } } \
    } \
    pushedAt createdAt isArchived diskUsage homepageUrl \
    latestRelease { tagName publishedAt }";

pub fn build_query(slugs: &[String]) -> String {
    let mut aliases = String::new();
    for (index, slug) in slugs.iter().enumerate() {
        let Some((owner, name)) = slug.split_once('/') else {
            continue;
        };
        // Owners and names are alphanumeric plus `-._`, so nothing to escape;
        // anything else is rejected rather than interpolated.
        if [owner, name]
            .iter()
            .any(|part| part.is_empty() || !part.chars().all(is_slug_char))
        {
            continue;
        }
        aliases.push_str(&format!(
            "r{index}: repository(owner: \"{owner}\", name: \"{name}\") {{ {FIELDS} }} "
        ));
    }
    format!("query Batch {{ {aliases}rateLimit {{ cost remaining }} }}")
}

fn is_slug_char(c: char) -> bool {
    c.is_ascii_alphanumeric() || matches!(c, '-' | '_' | '.')
}

fn split_slug(slug: &str) -> Option<(&str, &str)> {
    let (owner, name) = slug.split_once('/')?;
    let valid = |part: &str| {
        !part.is_empty() && part.chars().all(is_slug_char)
    };
    (valid(owner) && valid(name)).then_some((owner, name))
}

/// Reads a batch answer. Aliases the API rejected (a renamed repository, a
/// deleted one) come back as `null` and are simply absent from the result.
pub fn parse_batch(payload: &Value, now: u64) -> Vec<RepoFacts> {
    let Some(data) = payload.get("data").and_then(Value::as_object) else {
        return Vec::new();
    };

    let mut facts: Vec<(usize, RepoFacts)> = data
        .iter()
        .filter_map(|(alias, node)| {
            let index = alias.strip_prefix('r')?.parse::<usize>().ok()?;
            Some((index, from_graph_ql(node, now)?))
        })
        .collect();
    facts.sort_by_key(|(index, _)| *index);
    facts.into_iter().map(|(_, facts)| facts).collect()
}

fn from_graph_ql(node: &Value, now: u64) -> Option<RepoFacts> {
    if node.is_null() {
        return None;
    }
    let full_name = node.get("nameWithOwner").and_then(Value::as_str)?;
    if full_name.trim().is_empty() {
        return None;
    }

    Some(RepoFacts {
        full_name: full_name.to_string(),
        stars: u64_at(node, "/stargazerCount"),
        forks: u64_at(node, "/forkCount"),
        watchers: u64_at(node, "/watchers/totalCount"),
        open_issues: u64_at(node, "/issues/totalCount"),
        open_pulls: u64_at(node, "/pullRequests/totalCount"),
        license: license_at(node.pointer("/licenseInfo/spdxId").and_then(Value::as_str)),
        topics: topics_at(node),
        primary_language: node
            .pointer("/primaryLanguage/name")
            .and_then(Value::as_str)
            .map(str::to_string),
        languages: languages_from_graph_ql(node, now),
        pushed_seconds_ago: seconds_ago(text_at(node, "/pushedAt"), now),
        created_seconds_ago: seconds_ago(text_at(node, "/createdAt"), now),
        is_archived: node
            .get("isArchived")
            .and_then(Value::as_bool)
            .unwrap_or(false),
        size_kb: u64_at(node, "/diskUsage"),
        homepage: non_empty(node.get("homepageUrl").and_then(Value::as_str)),
        latest_release: node
            .pointer("/latestRelease/tagName")
            .and_then(Value::as_str)
            .map(str::to_string),
        latest_release_seconds_ago: node
            .pointer("/latestRelease/publishedAt")
            .and_then(Value::as_str)
            .filter(|published| !published.is_empty())
            .map(|published| seconds_ago(published, now)),
        contributors_total: None,
        rest_source: false,
    })
}

fn languages_from_graph_ql(node: &Value, _now: u64) -> Vec<LanguageShare> {
    let total = u64_at(node, "/languages/totalSize");
    let edges = node
        .pointer("/languages/edges")
        .and_then(Value::as_array)
        .map(Vec::as_slice)
        .unwrap_or_default();

    shares(
        edges.iter().map(|edge| {
            (
                text_at(edge, "/node/name").to_string(),
                edge.pointer("/node/color").and_then(Value::as_str).map(str::to_string),
                u64_at(edge, "/size"),
            )
        }),
        total,
    )
}

/// The anonymous fallback: `/repos/{owner}/{name}` plus `/languages`, since
/// the repository payload only carries the language sizes' URL.
pub fn parse_rest(repo: &Value, languages: Option<&Value>, now: u64) -> Option<RepoFacts> {
    let full_name = repo.get("full_name").and_then(Value::as_str)?;

    let mut sizes: Vec<(String, Option<String>, u64)> = languages
        .and_then(Value::as_object)
        .map(|by_language| {
            by_language
                .iter()
                .filter_map(|(name, bytes)| Some((name.clone(), None, bytes.as_u64()?)))
                .collect()
        })
        .unwrap_or_default();
    sizes.sort_by_key(|(name, _, bytes)| (std::cmp::Reverse(*bytes), name.clone()));

    let total: u64 = sizes.iter().map(|(_, _, bytes)| *bytes).sum();

    Some(RepoFacts {
        full_name: full_name.to_string(),
        stars: u64_at(repo, "/stargazers_count"),
        forks: u64_at(repo, "/forks_count"),
        watchers: u64_at(repo, "/subscribers_count"),
        open_issues: u64_at(repo, "/open_issues_count"),
        open_pulls: 0,
        license: license_at(repo.pointer("/license/spdx_id").and_then(Value::as_str)),
        topics: topics_at(repo),
        primary_language: repo
            .get("language")
            .and_then(Value::as_str)
            .map(str::to_string),
        languages: shares(sizes.into_iter(), total),
        pushed_seconds_ago: seconds_ago(
            repo.get("pushed_at")
                .or_else(|| repo.get("updated_at"))
                .and_then(Value::as_str)
                .unwrap_or_default(),
            now,
        ),
        created_seconds_ago: seconds_ago(
            repo.get("created_at")
                .and_then(Value::as_str)
                .unwrap_or_default(),
            now,
        ),
        is_archived: repo
            .get("archived")
            .and_then(Value::as_bool)
            .unwrap_or(false),
        size_kb: u64_at(repo, "/size"),
        homepage: non_empty(repo.get("homepage").and_then(Value::as_str)),
        latest_release: None,
        latest_release_seconds_ago: None,
        contributors_total: None,
        rest_source: true,
    })
}

fn shares(
    languages: impl Iterator<Item = (String, Option<String>, u64)>,
    total: u64,
) -> Vec<LanguageShare> {
    languages
        .filter(|(name, _, _)| !name.is_empty())
        .take(LANGUAGE_LIMIT)
        .map(|(name, color, bytes)| LanguageShare {
            name,
            color: color.filter(|color| !color.is_empty()),
            percent: percent_of(bytes, total),
            bytes,
        })
        .collect()
}

fn percent_of(bytes: u64, total: u64) -> f64 {
    if total == 0 {
        return 0.0;
    }
    ((bytes as f64) * 1000.0 / (total as f64)).round() / 10.0
}

fn u64_at(value: &Value, pointer: &str) -> u64 {
    value.pointer(pointer).and_then(Value::as_u64).unwrap_or(0)
}

fn text_at<'a>(value: &'a Value, pointer: &str) -> &'a str {
    value.pointer(pointer).and_then(Value::as_str).unwrap_or("")
}

fn non_empty(value: Option<&str>) -> Option<String> {
    value
        .map(str::trim)
        .filter(|text| !text.is_empty())
        .map(str::to_string)
}

fn license_at(spdx: Option<&str>) -> Option<String> {
    spdx.filter(|spdx| !spdx.is_empty() && *spdx != "NOASSERTION")
        .map(str::to_string)
}

fn topics_at(value: &Value) -> Vec<String> {
    match value.get("topics").and_then(Value::as_array) {
        // REST: `"topics": ["rust", "compiler"]`
        Some(topics) => topics
            .iter()
            .filter_map(Value::as_str)
            .take(10)
            .map(str::to_string)
            .collect(),
        // GraphQL: `{"nodes": [{"topic": {"name": "rust"}}]}`
        None => value
            .pointer("/repositoryTopics/nodes")
            .and_then(Value::as_array)
            .map(|nodes| {
                nodes
                    .iter()
                    .filter_map(|node| node.pointer("/topic/name").and_then(Value::as_str))
                    .take(10)
                    .map(str::to_string)
                    .collect()
            })
            .unwrap_or_default(),
    }
}

/// Fetches what is missing from the cache: one GraphQL request per twenty
/// repositories when signed in, two REST requests per repository otherwise.
pub fn fetch_many(
    db: &Db,
    http: &Http,
    config: &Config,
    slugs: &[String],
    token: Option<&str>,
    force: bool,
) -> Result<Vec<RepoFacts>, CoreError> {
    let wanted = normalise(slugs);
    if wanted.is_empty() {
        return Ok(Vec::new());
    }

    let now = now();
    let mut fetched: Vec<RepoFacts> = Vec::new();
    let mut missing: Vec<String> = Vec::new();

    for slug in &wanted {
        let cached = if force { None } else { cached_facts(db, slug, now) };
        match cached {
            Some(facts) => fetched.push(facts),
            None => missing.push(slug.clone()),
        }
    }

    if !missing.is_empty() {
        let fresh = match token {
            Some(token) => fetch_graph_ql(db, http, config, &missing, token, now),
            None => fetch_rest(db, http, config, &missing, now),
        };
        fetched.extend(fresh);
    }

    // Hand the caller its repositories in the order it asked for them.
    let by_name: std::collections::HashMap<&str, &RepoFacts> = fetched
        .iter()
        .map(|facts| (facts.full_name.as_str(), facts))
        .collect();
    Ok(wanted
        .iter()
        .filter_map(|slug| by_name.get(slug.as_str()).map(|facts| (*facts).clone()))
        .collect())
}

/// Reads a contributor count out of `GET /repos/{o}/{r}/contributors?per_page=1`.
///
/// The REST API answers one page and puts the last page number in the `Link`
/// header; with `per_page=1` that number is the count. A single page without
/// the header means the body itself is the whole list.
pub fn contributor_total(body: &Value, link: Option<&str>) -> u64 {
    if let Some(last) = link.and_then(|link| {
        link.split(',')
            .find(|part| part.contains("rel=\"last\""))
    }) {
        // `per_page=1` also contains `page=`, hence the rightmost split.
        if let Some(page) = last
            .rsplit_once("page=")
            .and_then(|(_, rest)| rest.split(|c: char| !c.is_ascii_digit()).next())
            .and_then(|digits| digits.parse::<u64>().ok())
        {
            return page;
        }
    }
    body.as_array().map(|items| items.len() as u64).unwrap_or(0)
}

/// The one extra request the detail sheet pays for the contributor total.
pub fn fetch_contributor_total(
    http: &Http,
    config: &Config,
    slug: &str,
    token: Option<&str>,
) -> Result<u64, CoreError> {
    let (owner, name) = split_slug(slug).ok_or_else(|| CoreError::Parse {
        detail: format!("not an owner/name slug: {slug}"),
    })?;
    let base = config.github.api_base_url.trim_end_matches('/');
    let (body, link) = http.get_json_with_link(
        &format!("{base}/repos/{owner}/{name}/contributors"),
        &[("per_page", "1"), ("anon", "1")],
        token,
    )?;
    Ok(contributor_total(&body, link.as_deref()))
}

fn normalise(slugs: &[String]) -> Vec<String> {
    let mut wanted: Vec<String> = Vec::new();
    for slug in slugs {
        let slug = slug.trim();
        if split_slug(slug).is_none() || wanted.iter().any(|seen| seen == slug) {
            continue;
        }
        wanted.push(slug.to_string());
    }
    wanted
}

fn cached_facts(db: &Db, slug: &str, _now: u64) -> Option<RepoFacts> {
    let (owner, name) = slug.split_once('/')?;
    let json = match db.repo_details_json(owner, name) {
        Ok(Some(json)) => json,
        Ok(None) => return None,
        Err(err) => {
            tracing::debug!(slug, %err, "repository facts cache unreadable");
            return None;
        }
    };
    serde_json::from_str(&json).ok()
}

fn store(db: &Db, config: &Config, facts: &[RepoFacts]) {
    for facts in facts {
        let Some((owner, name)) = facts.full_name.split_once('/') else {
            continue;
        };
        let Ok(json) = serde_json::to_string(facts) else {
            continue;
        };
        if let Err(err) = db.put_repo_details(
            owner,
            name,
            &json,
            config.trending.repository_details_cache_ttl_hours,
        ) {
            tracing::warn!(owner, name, %err, "failed to persist repository facts");
        }
    }
}

fn fetch_graph_ql(
    db: &Db,
    http: &Http,
    config: &Config,
    slugs: &[String],
    token: &str,
    now: u64,
) -> Vec<RepoFacts> {
    let mut fetched = Vec::new();
    for chunk in slugs.chunks(BATCH) {
        let query = build_query(chunk);
        let payload = match http.post_json(
            &config.github.graph_ql_endpoint,
            &json!({ "query": query }),
            Some(token),
        ) {
            Ok(payload) => payload,
            Err(err) => {
                tracing::warn!(%err, "GraphQL facts batch failed");
                continue;
            }
        };
        if let Some(errors) = payload.get("errors") {
            tracing::debug!(%errors, "GraphQL answered with partial errors");
        }
        let batch = parse_batch(&payload, now);
        store(db, config, &batch);
        fetched.extend(batch);
    }
    fetched
}

/// How many rows the REST path can afford: two requests each, minus the
/// reserve kept for the detail sheets. Until a response has been seen the
/// historical dozen stands in.
fn rest_budget(http: &Http, wanted: usize) -> usize {
    let Some(remaining) = http.quota().remaining else {
        return wanted.min(REST_BUDGET);
    };
    let affordable = (remaining - QUOTA_RESERVE).max(0) / REQUESTS_PER_REPO;
    wanted.min(affordable.max(1) as usize)
}

fn fetch_rest(
    db: &Db,
    http: &Http,
    config: &Config,
    slugs: &[String],
    now: u64,
) -> Vec<RepoFacts> {
    let base = config.github.api_base_url.trim_end_matches('/');
    let mut fetched = Vec::new();
    for slug in slugs.iter().take(rest_budget(http, slugs.len())) {
        // Stopping one request early beats a dozen 403s: the quota refills in an
        // hour, and the rows already answered keep their counters.
        if http.out_of_quota(QUOTA_RESERVE) {
            tracing::warn!(
                quota = ?http.quota(),
                "anonymous API quota spent, leaving the rest of the rows bare"
            );
            break;
        }
        let Some((owner, name)) = split_slug(slug) else {
            continue;
        };
        let repo = match http.get_json(&format!("{base}/repos/{owner}/{name}"), None) {
            Ok(payload) => payload,
            Err(err) => {
                tracing::warn!(slug, %err, "REST repository fetch failed");
                if http.out_of_quota(QUOTA_RESERVE) {
                    break;
                }
                continue;
            }
        };
        let languages = http
            .get_json(&format!("{base}/repos/{owner}/{name}/languages"), None)
            .ok();
        if let Some(facts) = parse_rest(&repo, languages.as_ref(), now) {
            store(db, config, std::slice::from_ref(&facts));
            fetched.push(facts);
        }
    }
    fetched
}

fn now() -> u64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|elapsed| elapsed.as_secs())
        .unwrap_or(0)
}

fn seconds_ago(timestamp: &str, now: u64) -> u64 {
    match parse_rfc3339_utc(timestamp) {
        Ok(stamp) => now.saturating_sub(stamp),
        Err(_) => 0,
    }
}

/// Parses `2025-11-20T10:00:00Z` into epoch seconds.
///
/// Hand-rolled rather than pulling a date crate: the only shape GitHub sends
/// here is RFC 3339 in UTC, and the UI only needs a coarse age.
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

    const GRAPH_QL: &str = r##"{
      "data": {
        "r0": {
          "nameWithOwner": "obra/superpowers",
          "stargazerCount": 328872,
          "forkCount": 29252,
          "watchers": { "totalCount": 1192 },
          "issues": { "totalCount": 210 },
          "pullRequests": { "totalCount": 167 },
          "licenseInfo": { "spdxId": "MIT" },
          "repositoryTopics": { "nodes": [
            { "topic": { "name": "ai" } }, { "topic": { "name": "skills" } } ] },
          "primaryLanguage": { "name": "Shell" },
          "languages": {
            "totalSize": 561177,
            "edges": [
              { "size": 319471, "node": { "name": "Shell", "color": "#89e051" } },
              { "size": 196811, "node": { "name": "JavaScript", "color": "#f1e05a" } },
              { "size": 44895, "node": { "name": "Python", "color": null } }
            ]
          },
          "pushedAt": "2025-11-20T10:00:00Z",
          "createdAt": "2025-10-09T19:45:18Z",
          "isArchived": false,
          "diskUsage": 8374,
          "homepageUrl": "https://example.org",
          "latestRelease": { "tagName": "v7.0.2", "publishedAt": "2025-11-03T22:17:54Z" }
        },
        "r1": null,
        "rateLimit": { "cost": 1, "remaining": 4948 }
      }
    }"##;

    fn at(iso: &str) -> u64 {
        parse_rfc3339_utc(iso).unwrap()
    }

    #[test]
    fn a_batch_is_parsed_with_its_language_shares() {
        let now = at("2025-11-28T10:00:00Z");
        let facts = parse_batch(&serde_json::from_str(GRAPH_QL).unwrap(), now);

        assert_eq!(facts.len(), 1, "null aliases and rateLimit are skipped");
        let repo = &facts[0];
        assert_eq!(repo.full_name, "obra/superpowers");
        assert_eq!(repo.stars, 328_872);
        assert_eq!(repo.forks, 29_252);
        assert_eq!(repo.watchers, 1_192);
        assert_eq!(repo.open_issues, 210);
        assert_eq!(repo.open_pulls, 167);
        assert_eq!(repo.license.as_deref(), Some("MIT"));
        assert_eq!(repo.topics, ["ai", "skills"]);
        assert_eq!(repo.primary_language.as_deref(), Some("Shell"));
        assert!(!repo.is_archived);
        assert_eq!(repo.size_kb, 8_374);
        assert_eq!(repo.homepage.as_deref(), Some("https://example.org"));
        assert_eq!(repo.latest_release.as_deref(), Some("v7.0.2"));
        assert_eq!(repo.latest_release_seconds_ago, Some(2_115_726), "24 days 11 h 42 min ago");
        assert_eq!(repo.pushed_seconds_ago, 8 * 86_400);

        assert_eq!(repo.languages.len(), 3);
        assert_eq!(repo.languages[0].name, "Shell");
        assert_eq!(repo.languages[0].color.as_deref(), Some("#89e051"));
        assert_eq!(repo.languages[0].percent, 56.9);
        assert_eq!(repo.languages[1].percent, 35.1);
        assert_eq!(repo.languages[2].color, None);
        let total: f64 = repo.languages.iter().map(|share| share.percent).sum();
        assert!((total - 100.0).abs() < 0.2, "shares add up to 100 +/- rounding");
    }

    #[test]
    fn the_query_carries_one_alias_per_repository() {
        let query = build_query(&["obra/superpowers".into(), "janhq/jan".into()]);
        assert!(query.contains("r0: repository(owner: \"obra\", name: \"superpowers\")"));
        assert!(query.contains("r1: repository(owner: \"janhq\", name: \"jan\")"));
        assert!(query.contains("languages(first: 12"));
    }

    #[test]
    fn rest_slugs_reject_path_characters() {
        assert!(split_slug("rust-lang/rust").is_some());
        assert!(split_slug("a/b?x=1").is_none());
        assert!(split_slug("../etc/passwd").is_none());
        assert!(split_slug("owner/").is_none());
    }

    #[test]
    fn slugs_that_could_break_the_query_are_dropped() {
        let query = build_query(&["a/b\"injected".into(), "nocode".into()]);
        assert!(!query.contains("injected"));
        assert!(!query.contains("nocode"));
    }

    #[test]
    fn the_rest_fallback_rebuilds_the_same_shape() {
        let repo = json!({
            "full_name": "rust-lang/rust",
            "stargazers_count": 100_000,
            "forks_count": 13_000,
            "subscribers_count": 8_000,
            "open_issues_count": 9_000,
            "license": { "spdx_id": "MIT" },
            "topics": ["rust", "compiler"],
            "language": "Rust",
            "pushed_at": "2025-11-27T10:00:00Z",
            "created_at": "2010-06-16T11:43:22Z",
            "archived": false,
            "size": 1_000_000,
            "homepage": "https://www.rust-lang.org"
        });
        let languages = json!({ "Rust": 75_000, "Shell": 25_000 });

        let facts = parse_rest(&repo, Some(&languages), at("2025-11-28T10:00:00Z")).unwrap();
        assert_eq!(facts.full_name, "rust-lang/rust");
        assert_eq!(facts.stars, 100_000);
        assert_eq!(facts.watchers, 8_000);
        assert_eq!(facts.pushed_seconds_ago, 86_400);
        assert_eq!(facts.open_pulls, 0, "the REST repository payload has no such counter");
        assert_eq!(facts.languages.len(), 2);
        assert_eq!(facts.languages[0].name, "Rust");
        assert_eq!(facts.languages[0].percent, 75.0);
        assert_eq!(facts.languages[1].color, None, "colours come from the catalogue");
        assert_eq!(facts.latest_release, None);
    }

    #[test]
    fn the_rest_budget_follows_the_quota_and_keeps_the_reserve() {
        let http = Http::new(&Config::default()).unwrap();

        assert_eq!(rest_budget(&http, 20), REST_BUDGET, "no response yet");

        http.set_quota_for_tests(60);
        assert_eq!(rest_budget(&http, 20), 20, "a fresh hour covers the whole feed");
        assert_eq!(rest_budget(&http, 5), 5, "never more rows than asked for");

        http.set_quota_for_tests(20);
        assert_eq!(rest_budget(&http, 20), 9, "twenty left, two kept in hand");

        http.set_quota_for_tests(3);
        assert_eq!(rest_budget(&http, 20), 1, "a starving quota still tries one row");

        http.set_quota_for_tests(0);
        assert_eq!(rest_budget(&http, 20), 1);
    }

    #[test]
    fn a_missing_licence_is_none_not_noassertion() {
        let repo = json!({ "full_name": "a/b", "license": { "spdx_id": "NOASSERTION" } });
        let facts = parse_rest(&repo, None, 0).unwrap();
        assert_eq!(facts.license, None);
        assert!(facts.languages.is_empty());
    }

    #[test]
    fn cache_round_trips_through_the_database() {
        let dir = tempfile::tempdir().unwrap();
        let db = Db::open(&dir.path().join("test.db")).unwrap();
        let config = Config::default();

        let facts = vec![RepoFacts {
            full_name: "a/b".into(),
            stars: 10,
            forks: 2,
            watchers: 1,
            open_issues: 3,
            open_pulls: 0,
            license: Some("MIT".into()),
            topics: vec!["rust".into()],
            primary_language: Some("Rust".into()),
            languages: vec![LanguageShare {
                name: "Rust".into(),
                color: Some("#dea584".into()),
                percent: 100.0,
                bytes: 42,
            }],
            pushed_seconds_ago: 60,
            created_seconds_ago: 86_400,
            is_archived: false,
            size_kb: 12,
            homepage: None,
            latest_release: None,
            latest_release_seconds_ago: None,
            contributors_total: None,
            rest_source: false,
        }];
        store(&db, &config, &facts);

        let cached = cached_facts(&db, "a/b", 0).expect("hit");
        assert_eq!(cached, facts[0]);
        assert!(cached_facts(&db, "missing/repo", 0).is_none());
    }

    #[test]
    fn the_contributor_count_comes_from_the_last_page() {
        let link = Some(
            r#"<https://api.github.com/repositories/1/contributors?anon=1&per_page=1&page=2>; rel="next", <https://api.github.com/repositories/1/contributors?anon=1&per_page=1&page=812>; rel="last""#,
        );
        assert_eq!(contributor_total(&json!([{ "login": "a" }]), link), 812);
        // One page and no Link header: the body is the whole list.
        assert_eq!(contributor_total(&json!([{ "login": "a" }]), None), 1);
        assert_eq!(contributor_total(&json!([]), None), 0);
        // A header without rel="last" must not be mistaken for a total.
        let only_next = Some(r#"<https://api.github.com/x?page=7>; rel="next""#);
        assert_eq!(contributor_total(&json!([]), only_next), 0);
    }

    #[test]
    fn timestamps_stay_honest() {
        assert_eq!(parse_rfc3339_utc("1970-01-01T00:00:00Z").unwrap(), 0);
        assert_eq!(parse_rfc3339_utc("2024-01-01T00:00:00Z").unwrap(), 1_704_067_200);
        assert_eq!(parse_rfc3339_utc("2025-11-20T10:00:00Z").unwrap(), 1_763_632_800);
        assert!(parse_rfc3339_utc("not a date").is_err());
        assert_eq!(seconds_ago("garbage", 100), 0);
    }
}
