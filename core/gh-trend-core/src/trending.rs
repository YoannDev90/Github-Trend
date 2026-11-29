use std::collections::HashMap;

use serde::Deserialize;

use crate::config::Config;
use crate::db::Db;
use crate::error::CoreError;
use crate::http::Http;
use crate::model::{LanguageColor, TrendingRepo, parse_trending};

/// Where the returned payload came from, so the UI can be honest about it.
#[derive(Debug, Clone, Copy, uniffi::Enum, PartialEq, Eq)]
pub enum DataSource {
    Network,
    Cache,
    StaleCache,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct TrendingResult {
    pub repos: Vec<TrendingRepo>,
    pub source: DataSource,
}

pub fn cache_key(since: Option<&str>, language: Option<&str>) -> String {
    format!(
        "trending-{}-{}",
        normalise(since),
        normalise(language).to_lowercase()
    )
}

fn normalise(value: Option<&str>) -> String {
    value
        .map(str::trim)
        .filter(|value| !value.is_empty())
        .unwrap_or("all")
        .to_string()
}

pub fn fetch(
    db: &Db,
    http: &Http,
    config: &Config,
    since: Option<&str>,
    language: Option<&str>,
    force: bool,
) -> Result<TrendingResult, CoreError> {
    let key = cache_key(since, language);

    if !force {
        match db.trending_json(&key) {
            Ok(Some(json)) => match parse_trending(&json, config) {
                Ok(repos) => {
                    tracing::info!(key, count = repos.len(), "trending served from cache");
                    return Ok(TrendingResult {
                        repos,
                        source: DataSource::Cache,
                    });
                }
                Err(err) => tracing::warn!(key, %err, "ignoring unreadable trending cache"),
            },
            Ok(None) => {}
            Err(err) => tracing::warn!(key, %err, "failed to read trending cache"),
        }
    }

    let mut query: Vec<(&str, &str)> = Vec::new();
    if let Some(since) = since.map(str::trim).filter(|value| !value.is_empty()) {
        query.push(("since", since));
    }
    if let Some(language) = language.map(str::trim).filter(|value| !value.is_empty()) {
        query.push(("language", language));
    }

    tracing::debug!(
        key,
        force,
        since = since.unwrap_or("daily"),
        language = language.unwrap_or("all"),
        ttl_hours = config.trending.trending_cache_ttl_hours,
        "going to the network for the trending feed"
    );
    let fetched = http.get_text(&config.github.trending_url, &query);

    match fetched {
        Ok(body) => {
            let repos = parse_trending(&body, config)?;
            // An empty answer is often a hiccup upstream, and it used to be
            // kept for the full three hours: the filter looked broken until
            // the entry expired. Caching it with no lifetime means the next
            // load asks again.
            let ttl_hours = if repos.is_empty() {
                tracing::warn!(
                    key,
                    body_bytes = body.len(),
                    "the trending feed came back empty"
                );
                0
            } else {
                tracing::info!(key, count = repos.len(), "trending fetched from network");
                config.trending.trending_cache_ttl_hours
            };

            if let Err(err) = db.put_trending(
                &key,
                since.unwrap_or_default(),
                language,
                &body,
                ttl_hours,
            ) {
                tracing::warn!(key, %err, "failed to persist trending cache");
            }

            Ok(TrendingResult {
                repos,
                source: DataSource::Network,
            })
        }
        Err(err) => {
            tracing::warn!(key, %err, "trending request failed, trying stale cache");

            if let Ok(Some(stale)) = db.trending_json_allow_expired(&key) {
                if let Ok(repos) = parse_trending(&stale, config) {
                    if !repos.is_empty() {
                        tracing::warn!(key, count = repos.len(), "serving stale trending cache");
                        return Ok(TrendingResult {
                            repos,
                            source: DataSource::StaleCache,
                        });
                    }
                }
            }

            Err(err)
        }
    }
}

pub fn cached(
    db: &Db,
    config: &Config,
    since: Option<&str>,
    language: Option<&str>,
) -> Result<Vec<TrendingRepo>, CoreError> {
    let key = cache_key(since, language);
    match db.trending_json_allow_expired(&key)? {
        Some(json) => parse_trending(&json, config),
        None => Ok(Vec::new()),
    }
}

#[derive(Debug, Deserialize)]
struct RawColor {
    #[serde(default)]
    color: Option<String>,
}

pub fn language_colors(
    db: &Db,
    http: &Http,
    config: &Config,
    force: bool,
) -> Result<Vec<LanguageColor>, CoreError> {
    if !force {
        if let Ok(Some(json)) = db.colors_json() {
            if let Ok(colors) = parse_colors(&json) {
                return Ok(colors);
            }
        }
    }

    match http.get_text(&config.github.colors_url, &[]) {
        Ok(body) => {
            let colors = parse_colors(&body)?;
            if let Err(err) = db.put_colors(&body, config.trending.colors_cache_ttl_hours) {
                tracing::warn!(%err, "failed to persist colors cache");
            }
            Ok(colors)
        }
        Err(err) => {
            tracing::warn!(%err, "colors request failed, trying stale cache");
            match db.colors_json() {
                Ok(Some(json)) => parse_colors(&json),
                _ => Err(err),
            }
        }
    }
}

fn catalog_names(colors: Vec<LanguageColor>) -> Vec<String> {
    colors.into_iter().map(|entry| entry.language).collect()
}

/// Every language the colours catalogue knows, so the filter can offer more
/// than the handful of languages present in one trending page.
///
/// A missing catalogue is not fatal: an empty list makes the UI fall back to
/// the languages of the current feed.
pub fn language_catalog(db: &Db, http: &Http, config: &Config, force: bool) -> Vec<String> {
    match language_colors(db, http, config, force) {
        Ok(colors) => {
            let names = catalog_names(colors);
            tracing::debug!(count = names.len(), "language catalogue loaded");
            names
        }
        Err(err) => {
            tracing::warn!(%err, "language catalogue unavailable, filtering on the feed only");
            Vec::new()
        }
    }
}

fn parse_colors(json: &str) -> Result<Vec<LanguageColor>, CoreError> {
    let raw: HashMap<String, RawColor> = serde_json::from_str(json)?;
    let mut colors: Vec<LanguageColor> = raw
        .into_iter()
        .filter_map(|(language, entry)| {
            let color = entry.color?;
            color.starts_with('#').then_some(LanguageColor { language, color })
        })
        .collect();
    colors.sort_by(|a, b| a.language.cmp(&b.language));
    Ok(colors)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn cache_keys_are_stable() {
        assert_eq!(cache_key(None, None), "trending-all-all");
        assert_eq!(cache_key(Some("daily"), Some("Rust")), "trending-daily-rust");
        assert_eq!(cache_key(Some("  "), Some("")), "trending-all-all");
    }

    #[test]
    fn colors_are_parsed_and_sorted() {
        let colors = parse_colors(
            r##"{ "Rust": { "color": "#dea584" }, "Go": { "color": "#00ADD8" }, "Odd": { "color": null } }"##,
        )
        .unwrap();
        assert_eq!(colors.len(), 2);
        assert_eq!(colors[0].language, "Go");
        assert_eq!(colors[1].color, "#dea584");
    }

    #[test]
    fn catalogue_keeps_the_alphabetical_catalogue_order() {
        let colors = parse_colors(
            r##"{ "Rust": { "color": "#dea584" }, "Go": { "color": "#00ADD8" }, "Odd": { "color": null } }"##,
        )
        .unwrap();
        assert_eq!(catalog_names(colors), vec!["Go".to_string(), "Rust".to_string()]);
    }

    #[test]
    fn catalogue_is_empty_rather_than_fatal_when_offline() {
        let dir = tempfile::tempdir().unwrap();
        let mut config = Config::default();
        config.github.colors_url = "http://127.0.0.1:1/colors".to_string();
        config.trending.max_retries = 0;
        let db = Db::open(&dir.path().join("db.sqlite")).unwrap();
        let http = Http::new(&config).unwrap();

        assert!(language_catalog(&db, &http, &config, false).is_empty());
    }

    #[test]
    fn cache_hit_avoids_the_network() {
        let dir = tempfile::tempdir().unwrap();
        let config = Config::default();
        let db = Db::open(&dir.path().join("db.sqlite")).unwrap();
        // An unreachable URL proves the cached path never touches HTTP.
        let mut offline = config.clone();
        offline.github.trending_url = "http://127.0.0.1:1/trending".to_string();
        let http = Http::new(&offline).unwrap();

        db.put_trending(
            "trending-daily-rust",
            "daily",
            Some("Rust"),
            r#"[{"name":"a/b","stars":"10","forks":"2","increased":"5 stars today"}]"#,
            24,
        )
        .unwrap();

        let result = fetch(&db, &http, &config, Some("daily"), Some("Rust"), false).unwrap();
        assert_eq!(result.source, DataSource::Cache);
        assert_eq!(result.repos.len(), 1);
        assert_eq!(result.repos[0].stars_gained, 5);
    }
}
