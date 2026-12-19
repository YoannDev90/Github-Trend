use std::collections::{HashMap, HashSet};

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

/// What is left of the hourly GitHub API quota. Signed out it is sixty
/// requests, which a couple of feeds exhaust, so the UI can say why the rows
/// suddenly lost their counters instead of looking broken.
#[derive(Debug, Clone, Copy, uniffi::Record, PartialEq, Eq)]
pub struct ApiQuota {
    /// `None` until a GitHub response has been seen.
    pub remaining: Option<i64>,
    /// Epoch seconds at which the window refills.
    pub reset_at: Option<u64>,
    pub authenticated: bool,
    /// Too little left to enrich the rest of the feed: the rows will show
    /// their name, description and stars only.
    pub depleted: bool,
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

/// The periods one call has to cover. "all" is not a period the upstream
/// knows: it answers with the daily feed, which is why "all time" used to show
/// exactly the daily list. The union of the three real periods is what the
/// label promises.
fn periods(since: Option<&str>) -> Vec<Option<&str>> {
    match since.map(str::trim).filter(|value| !value.is_empty()) {
        Some("all") => vec![Some("daily"), Some("weekly"), Some("monthly")],
        other => vec![other],
    }
}

/// Past this many requests, a wide language selection is collapsed back to the
/// global feed instead of being turned into a burst of calls.
const MAX_REQUESTS: usize = 12;

/// The upstream scraper answers `[]` on roughly half its requests when it is
/// struggling; three tries in a row coming back empty means it is really empty.
const EMPTY_FEED_ATTEMPTS: usize = 3;

fn combinations<'a>(
    since: Option<&'a str>,
    languages: &'a [String],
) -> Vec<(Option<&'a str>, Option<&'a str>)> {
    let periods = periods(since);
    let mut langs: Vec<Option<&'a str>> = languages
        .iter()
        .map(|language| Some(language.trim()))
        .filter(|language| language.is_some_and(|value| !value.is_empty()))
        .collect();
    if langs.is_empty() {
        langs.push(None);
    }
    if periods.len() * langs.len() > MAX_REQUESTS {
        tracing::info!(
            languages = langs.len(),
            requests = periods.len() * langs.len(),
            "language selection too wide to fetch one by one, asking for the global feed"
        );
        return periods.into_iter().map(|period| (period, None)).collect();
    }
    periods
        .into_iter()
        .flat_map(|period| langs.iter().map(move |language| (period, *language)))
        .collect()
}

/// Runs one call per combination, four at a time. A multi-language feed is a
/// handful of round trips, and doing them in sequence made the list crawl in.
/// Results keep their combination order; a panicking worker simply loses its
/// share instead of taking the whole feed down.
fn fan_out<T, F>(combos: &[(Option<&str>, Option<&str>)], call: F) -> Vec<Result<T, CoreError>>
where
    T: Send,
    F: Fn(Option<&str>, Option<&str>) -> Result<T, CoreError> + Sync,
{
    let workers = combos.len().min(4);
    if workers <= 1 {
        return combos
            .iter()
            .map(|(since, language)| call(*since, *language))
            .collect();
    }

    let mut slots: Vec<Option<Result<T, CoreError>>> = combos.iter().map(|_| None).collect();
    std::thread::scope(|scope| {
        let chunk = combos.len().div_ceil(workers);
        let handles: Vec<_> = combos
            .chunks(chunk)
            .map(|slice| {
                let call = &call;
                scope.spawn(move || {
                    slice
                        .iter()
                        .map(|(since, language)| call(*since, *language))
                        .collect::<Vec<_>>()
                })
            })
            .collect();
        for (offset, handle) in handles.into_iter().enumerate() {
            if let Ok(results) = handle.join() {
                for (index, result) in results.into_iter().enumerate() {
                    slots[offset * chunk + index] = Some(result);
                }
            }
        }
    });
    slots.into_iter().flatten().collect()
}

fn merged_source(sources: &[DataSource]) -> DataSource {
    if sources.contains(&DataSource::Network) {
        DataSource::Network
    } else if sources.contains(&DataSource::Cache) {
        DataSource::Cache
    } else {
        DataSource::StaleCache
    }
}

/// The feed for a period and a language selection: one request per combination,
/// merged and deduplicated by repository, first period winning.
pub fn fetch_many(
    db: &Db,
    http: &Http,
    config: &Config,
    since: Option<&str>,
    languages: &[String],
    force: bool,
) -> Result<TrendingResult, CoreError> {
    let combos = combinations(since, languages);
    let outcomes = fan_out(&combos, |since, language| {
        fetch(db, http, config, since, language, force)
    });

    let result = merge(outcomes);
    tracing::debug!(
        requests = combos.len(),
        repos = result.as_ref().map(|merged| merged.repos.len()).unwrap_or(0),
        "trending batch merged"
    );
    result
}

/// Concatenates the per-request feeds, keeping the first occurrence of a
/// repository. One failed request does not sink the batch, unless nothing at
/// all came back.
fn merge(outcomes: Vec<Result<TrendingResult, CoreError>>) -> Result<TrendingResult, CoreError> {
    let mut repos: Vec<TrendingRepo> = Vec::new();
    let mut seen: HashSet<String> = HashSet::new();
    let mut sources: Vec<DataSource> = Vec::new();
    let mut failures: Vec<CoreError> = Vec::new();

    for outcome in outcomes {
        match outcome {
            Ok(result) => {
                sources.push(result.source);
                for repo in result.repos {
                    if seen.insert(repo.full_name.to_lowercase()) {
                        repos.push(repo);
                    }
                }
            }
            Err(err) => {
                tracing::warn!(%err, "one request of the trending batch failed");
                failures.push(err);
            }
        }
    }

    if repos.is_empty() && !failures.is_empty() {
        return Err(failures.swap_remove(0));
    }
    Ok(TrendingResult {
        repos,
        source: merged_source(&sources),
    })
}

/// What the cache holds for a period and a language selection, expired or not.
pub fn cached_many(
    db: &Db,
    config: &Config,
    since: Option<&str>,
    languages: &[String],
) -> Result<Vec<TrendingRepo>, CoreError> {
    let mut repos: Vec<TrendingRepo> = Vec::new();
    let mut seen: HashSet<String> = HashSet::new();
    for (since, language) in combinations(since, languages) {
        match cached(db, config, since, language) {
            Ok(found) => {
                for repo in found {
                    if seen.insert(repo.full_name.to_lowercase()) {
                        repos.push(repo);
                    }
                }
            }
            Err(err) => tracing::warn!(%err, "ignoring unreadable cached feed"),
        }
    }
    Ok(repos)
}

fn fetch(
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
    let fetched = fetch_with_retry(http, config, &query, &key);

    match fetched {
        Ok(body) => {
            let repos = parse_trending(&body, config)?;
            // An empty answer is often a hiccup upstream. It must not replace a
            // good row: the stale fallback is what keeps the feed usable then.
            if repos.is_empty() {
                tracing::warn!(
                    key,
                    body_bytes = body.len(),
                    "the trending feed came back empty, trying the previous cache"
                );
                let stale = db
                    .trending_json_allow_expired(&key)
                    .ok()
                    .flatten()
                    .and_then(|json| parse_trending(&json, config).ok())
                    .filter(|repos| !repos.is_empty());
                if let Some(repos) = stale {
                    tracing::warn!(key, count = repos.len(), "serving stale trending cache");
                    return Ok(TrendingResult {
                        repos,
                        source: DataSource::StaleCache,
                    });
                }
            } else {
                tracing::info!(key, count = repos.len(), "trending fetched from network");
                if let Err(err) = db.put_trending(
                    &key,
                    since.unwrap_or_default(),
                    language,
                    &body,
                    config.trending.trending_cache_ttl_hours,
                ) {
                    tracing::warn!(key, %err, "failed to persist trending cache");
                }
            }

            Ok(TrendingResult {
                repos,
                source: DataSource::Network,
            })
        }
        Err(err) => {
            tracing::warn!(key, %err, "trending request failed, trying stale cache");

            let stale = db
                .trending_json_allow_expired(&key)
                .ok()
                .flatten()
                .and_then(|json| parse_trending(&json, config).ok())
                .filter(|repos| !repos.is_empty());
            if let Some(repos) = stale {
                tracing::warn!(key, count = repos.len(), "serving stale trending cache");
                return Ok(TrendingResult {
                    repos,
                    source: DataSource::StaleCache,
                });
            }

            Err(err)
        }
    }
}

/// The upstream scraper answers `[]` every other request when it is having a
/// bad day, and an empty feed costs the user a manual refresh, so an empty
/// answer is asked for again before it is believed.
fn fetch_with_retry(
    http: &Http,
    config: &Config,
    query: &[(&str, &str)],
    key: &str,
) -> Result<String, CoreError> {
    let mut body = String::new();
    for attempt in 1..=EMPTY_FEED_ATTEMPTS {
        body = http.get_text(&config.github.trending_url, query)?;
        if !parse_trending(&body, config)?.is_empty() {
            break;
        }
        tracing::warn!(key, attempt, "the trending feed came back empty, asking again");
    }
    Ok(body)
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
        let cached = db
            .colors_json()
            .ok()
            .flatten()
            .and_then(|json| parse_colors(&json).ok());
        if let Some(colors) = cached {
            return Ok(colors);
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

    #[test]
    fn an_empty_feed_keeps_the_previous_cache() {
        use std::io::{Read, Write};
        use std::net::TcpListener;
        use std::sync::Arc;
        use std::sync::atomic::{AtomicBool, Ordering};

        const GOOD: &str =
            r#"[{"name":"a/b","stars":"10","forks":"2","increased":"5 stars today"}]"#;
        let empty = Arc::new(AtomicBool::new(false));
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let port = listener.local_addr().unwrap().port();
        let flag = Arc::clone(&empty);
        std::thread::spawn(move || {
            for stream in listener.incoming() {
                let Ok(mut stream) = stream else { continue };
                let mut buffer = [0u8; 2048];
                let _ = stream.read(&mut buffer);
                let body = if flag.load(Ordering::SeqCst) { "[]" } else { GOOD };
                let response = format!(
                    "HTTP/1.1 200 OK\r\ncontent-type: application/json\r\ncontent-length: {}\r\nconnection: close\r\n\r\n{}",
                    body.len(),
                    body
                );
                let _ = stream.write_all(response.as_bytes());
            }
        });

        let dir = tempfile::tempdir().unwrap();
        let db = Db::open(&dir.path().join("db.sqlite")).unwrap();
        let mut config = Config::default();
        config.github.trending_url = format!("http://127.0.0.1:{port}/trending");
        config.trending.max_retries = 0;
        let http = Http::new(&config).unwrap();

        let first = fetch(&db, &http, &config, Some("daily"), None, true).unwrap();
        assert_eq!(first.repos.len(), 1, "the good feed was cached");

        empty.store(true, Ordering::SeqCst);
        let second = fetch(&db, &http, &config, Some("daily"), None, true).unwrap();
        assert_eq!(second.source, DataSource::StaleCache);
        assert_eq!(second.repos.len(), 1, "the previous feed is served instead of nothing");

        let cached = db
            .trending_json_allow_expired("trending-daily-all")
            .unwrap()
            .expect("the previous good cache row survived");
        assert!(cached.contains("a/b"));
    }

    fn repo(full_name: &str) -> TrendingRepo {
        TrendingRepo {
            full_name: full_name.to_string(),
            owner: full_name.split('/').next().unwrap_or_default().to_string(),
            repo_name: full_name.split('/').nth(1).unwrap_or_default().to_string(),
            repository_url: format!("https://github.com/{full_name}"),
            description: None,
            language: Some("Swift".to_string()),
            stars: 10,
            forks: 1,
            stars_gained: 5,
            stars_gained_label: None,
            banner_url: None,
            builders: Vec::new(),
        }
    }

    fn feed(source: DataSource, names: &[&str]) -> Result<TrendingResult, CoreError> {
        Ok(TrendingResult {
            repos: names.iter().map(|name| repo(name)).collect(),
            source,
        })
    }

    #[test]
    fn all_time_covers_the_three_real_periods() {
        assert_eq!(
            vec![Some("daily"), Some("weekly"), Some("monthly")],
            periods(Some("all"))
        );
        assert_eq!(vec![Some("daily")], periods(Some("daily")));
        assert_eq!(vec![None], periods(None));
    }

    #[test]
    fn a_language_selection_becomes_one_request_each() {
        let languages = vec!["Swift".to_string(), "Rust".to_string()];
        let combos = combinations(Some("daily"), &languages);

        assert_eq!(2, combos.len());
        assert_eq!((Some("daily"), Some("Swift")), combos[0]);
        assert_eq!((Some("daily"), Some("Rust")), combos[1]);
    }

    #[test]
    fn no_language_asks_for_the_global_feed() {
        assert_eq!(
            vec![(Some("daily"), None)],
            combinations(Some("daily"), &[])
        );
        assert_eq!(
            vec![
                (Some("daily"), None),
                (Some("weekly"), None),
                (Some("monthly"), None)
            ],
            combinations(Some("all"), &[])
        );
    }

    #[test]
    fn a_wide_selection_falls_back_to_the_global_feed() {
        let languages: Vec<String> = (0..8).map(|index| format!("Lang{index}")).collect();
        let combos = combinations(Some("all"), &languages);

        assert_eq!(3, combos.len(), "8 languages times 3 periods is over the cap");
        assert!(combos.iter().all(|(_, language)| language.is_none()));
    }

    #[test]
    fn the_same_repository_appears_once() {
        let merged = merge(vec![
            feed(DataSource::Network, &["a/one", "b/two"]),
            feed(DataSource::Network, &["B/Two", "c/three"]),
        ])
        .expect("merged feed");

        let names: Vec<&str> = merged.repos.iter().map(|r| r.full_name.as_str()).collect();
        assert_eq!(vec!["a/one", "b/two", "c/three"], names);
    }

    #[test]
    fn a_failed_request_does_not_sink_the_others() {
        let merged = merge(vec![
            feed(DataSource::Cache, &["a/one"]),
            Err(CoreError::Network {
                detail: "boom".to_string(),
            }),
        ])
        .expect("the surviving feed wins");

        assert_eq!(1, merged.repos.len());
        assert_eq!(DataSource::Cache, merged.source);
    }

    #[test]
    fn an_empty_batch_with_failures_is_an_error() {
        let merged = merge(vec![Err(CoreError::Network {
                detail: "boom".to_string(),
            })]);
        assert!(merged.is_err());
    }

    #[test]
    fn a_mixed_batch_reports_the_freshest_source() {
        let merged = merge(vec![
            feed(DataSource::Cache, &["a/one"]),
            feed(DataSource::Network, &["b/two"]),
        ])
        .expect("merged feed");

        assert_eq!(DataSource::Network, merged.source);
    }
}
