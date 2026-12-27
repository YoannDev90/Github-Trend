//! Worldwide language popularity, served by this repository's own CI.
//!
//! Octoverse ranks languages by monthly contributors once a year and has no
//! API, so the base order is a snapshot checked in as `data/octoverse-baseline.json`.
//! `.github/workflows/languages.yml` turns that snapshot plus monthly GitHub
//! repository counts into `data/languages.json`; this module only fetches the
//! result and caches the derived list for a month.

use serde::Deserialize;

use crate::config::Config;
use crate::db::Db;
use crate::error::CoreError;
use crate::http::Http;

/// One language with its position (1 = most used) and the monthly indicator.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct LanguageRank {
    pub language: String,
    pub rank: u32,
    pub repos: u64,
}

#[derive(Debug, Deserialize)]
struct Payload {
    languages: Vec<Entry>,
}

#[derive(Debug, Deserialize)]
struct Entry {
    language: String,
    rank: u32,
    #[serde(default)]
    repos: u64,
}

/// The ranking, best first. An unreachable file is not fatal: the caller falls
/// back to the cache, then to whatever the local caches measured.
pub fn ranking(db: &Db, http: &Http, config: &Config, force: bool) -> Vec<LanguageRank> {
    if !force {
        let cached = db
            .popularity_json()
            .ok()
            .flatten()
            .and_then(|json| parse_ranks(&json).ok());
        if let Some(ranks) = cached {
            return ranks;
        }
    }

    match http.get_text(&config.github.popularity_url, &[]) {
        Ok(body) => match parse_payload(&body) {
            Ok(ranks) if ranks.is_empty() => {
                tracing::warn!("the language ranking came back empty, trying stale cache");
                stale(db)
            }
            Ok(ranks) => {
                if let Err(err) = db.put_popularity(
                    &serialize(&ranks),
                    config.trending.popularity_cache_ttl_hours,
                ) {
                    tracing::warn!(%err, "failed to persist popularity cache");
                }
                tracing::info!(
                    languages = ranks.len(),
                    "worldwide language ranking fetched from network"
                );
                ranks
            }
            Err(err) => {
                tracing::warn!(%err, "language ranking did not parse");
                stale(db)
            }
        },
        Err(err) => {
            tracing::warn!(%err, "language ranking request failed, trying stale cache");
            stale(db)
        }
    }
}

fn stale(db: &Db) -> Vec<LanguageRank> {
    db.popularity_json()
        .ok()
        .flatten()
        .and_then(|json| parse_ranks(&json).ok())
        .unwrap_or_default()
}

fn parse_payload(body: &str) -> Result<Vec<LanguageRank>, CoreError> {
    let payload: Payload = serde_json::from_str(body)?;
    let mut ranks: Vec<LanguageRank> = payload
        .languages
        .into_iter()
        .map(|entry| LanguageRank {
            language: entry.language,
            rank: entry.rank,
            repos: entry.repos,
        })
        .collect();
    ranks.sort_by(|a, b| a.rank.cmp(&b.rank).then(a.language.cmp(&b.language)));
    Ok(ranks)
}

fn serialize(ranks: &[LanguageRank]) -> String {
    let rows: Vec<(&str, u32, u64)> = ranks
        .iter()
        .map(|rank| (rank.language.as_str(), rank.rank, rank.repos))
        .collect();
    serde_json::to_string(&rows).unwrap_or_default()
}

fn parse_ranks(json: &str) -> Result<Vec<LanguageRank>, CoreError> {
    let rows: Vec<(String, u32, u64)> = serde_json::from_str(json)?;
    Ok(rows
        .into_iter()
        .map(|(language, rank, repos)| LanguageRank {
            language,
            rank,
            repos,
        })
        .collect())
}

#[cfg(test)]
mod tests {
    use super::*;

    const SAMPLE: &str = r#"{
        "generatedAt": "2026-11-01T05:17:00Z",
        "base": {"name": "Octoverse", "edition": 2025},
        "indicator": {"name": "GitHub repository count"},
        "languages": [
            {"language": "Python", "rank": 2, "octoverseRank": 2, "repos": 2100000},
            {"language": "TypeScript", "rank": 1, "octoverseRank": 1, "repos": 1800000},
            {"language": "Rust", "rank": 3, "octoverseRank": 0, "repos": 1540131}
        ]
    }"#;

    #[test]
    fn follows_the_generated_rank_and_keeps_the_indicator() {
        let ranks = parse_payload(SAMPLE).unwrap();
        let order: Vec<&str> = ranks.iter().map(|rank| rank.language.as_str()).collect();
        assert_eq!(order, ["TypeScript", "Python", "Rust"]);
        assert_eq!(ranks[0].rank, 1);
        assert_eq!(ranks[2].repos, 1_540_131);
    }

    #[test]
    fn derived_cache_round_trips() {
        let ranks = parse_payload(SAMPLE).unwrap();
        assert_eq!(parse_ranks(&serialize(&ranks)).unwrap(), ranks);
    }

    #[test]
    fn a_payload_without_languages_is_an_error() {
        assert!(parse_payload("{}").is_err());
        assert!(parse_payload("not json").is_err());
        assert!(parse_payload(r#"{"languages": []}"#).unwrap().is_empty());
    }
}
