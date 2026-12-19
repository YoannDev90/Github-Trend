//! How much of each language GitHub actually shows us.
//!
//! The order the rail shows comes from `popularity`, the ranking this
//! repository's CI regenerates every month from Octoverse and GitHub counts.
//! What is left over - languages that ranking does not know - falls back to
//! what the local caches measured: presence in the cached feeds, then the
//! language mix of the detail sheets that were opened.

use std::collections::HashMap;

use crate::db::Db;
use crate::error::CoreError;
use crate::facts::RepoFacts;
use crate::model::RawRepo;
use crate::popularity::LanguageRank;

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct LanguageStat {
    pub language: String,
    /// Position in the worldwide ranking, 1 = most used; 0 when unranked.
    pub worldwide: u32,
    /// Repositories of the cached feeds that use it, counted once each.
    pub feed: u32,
    /// Repositories with cached details that use it.
    pub repos: u32,
    /// Code seen for it, summed over those details.
    pub bytes: u64,
}

/// What the caches already know about every language: how often it shows up in
/// the feeds, how many detail sheets mention it, and how much code it is.
pub fn usage(db: &Db) -> Result<Vec<LanguageStat>, CoreError> {
    let mut totals: HashMap<String, LanguageStat> = HashMap::new();
    let mut feeds: HashMap<String, std::collections::HashSet<String>> = HashMap::new();

    for row in db.all_trending_json()? {
        let Ok(repos) = serde_json::from_str::<Vec<RawRepo>>(&row) else {
            continue;
        };
        for repo in repos {
            let Some(language) = repo.language.filter(|name| !name.trim().is_empty()) else {
                continue;
            };
            feeds.entry(language).or_default().insert(repo.name);
        }
    }

    for row in db.all_details_json()? {
        let Ok(facts) = serde_json::from_str::<RepoFacts>(&row) else {
            continue;
        };
        for share in facts.languages {
            if share.name.trim().is_empty() {
                continue;
            }
            let entry = totals.entry(share.name.clone()).or_insert_with(|| LanguageStat {
                language: share.name.clone(),
                worldwide: 0,
                feed: 0,
                repos: 0,
                bytes: 0,
            });
            entry.repos += 1;
            entry.bytes += share.bytes;
        }
    }

    for (language, seen) in feeds {
        let entry = totals.entry(language.clone()).or_insert_with(|| LanguageStat {
            language,
            worldwide: 0,
            feed: 0,
            repos: 0,
            bytes: 0,
        });
        entry.feed = seen.len() as u32;
    }

    Ok(totals.into_values().collect())
}

/// Worldwide popularity decides the order: the most used language first. The
/// languages the dataset never heard of keep the local evidence (feed presence,
/// then code seen) and end up behind the ranked ones.
pub fn ranked(
    measured: Vec<LanguageStat>,
    worldwide: Vec<LanguageRank>,
    catalog: Vec<String>,
) -> Vec<LanguageStat> {
    let ranks: HashMap<String, u32> = worldwide
        .into_iter()
        .map(|entry| (entry.language, entry.rank))
        .collect();

    let mut stats = measured;
    for stat in &mut stats {
        stat.worldwide = ranks.get(&stat.language).copied().unwrap_or(0);
    }

    let mut seen: std::collections::HashSet<String> =
        stats.iter().map(|stat| stat.language.clone()).collect();
    for language in catalog {
        if seen.insert(language.clone()) {
            stats.push(LanguageStat {
                worldwide: ranks.get(&language).copied().unwrap_or(0),
                language,
                feed: 0,
                repos: 0,
                bytes: 0,
            });
        }
    }

    stats.sort_by(|a, b| {
        let rank_of = |stat: &LanguageStat| {
            if stat.worldwide == 0 {
                u32::MAX
            } else {
                stat.worldwide
            }
        };
        rank_of(a)
            .cmp(&rank_of(b))
            .then(b.feed.cmp(&a.feed))
            .then(b.bytes.cmp(&a.bytes))
            .then(a.language.cmp(&b.language))
    });

    stats
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::facts::LanguageShare;

    fn facts(name: &str, languages: &[(&str, u64)]) -> RepoFacts {
        let total: u64 = languages.iter().map(|(_, bytes)| bytes).sum();
        RepoFacts {
            full_name: name.into(),
            stars: 1,
            forks: 0,
            watchers: 0,
            open_issues: 0,
            open_pulls: 0,
            license: None,
            topics: Vec::new(),
            primary_language: languages.first().map(|(name, _)| (*name).to_string()),
            languages: languages
                .iter()
                .map(|(name, bytes)| LanguageShare {
                    name: (*name).to_string(),
                    color: None,
                    percent: if total == 0 {
                        0.0
                    } else {
                        *bytes as f64 * 100.0 / total as f64
                    },
                    bytes: *bytes,
                })
                .collect(),
            pushed_seconds_ago: 0,
            created_seconds_ago: 0,
            is_archived: false,
            size_kb: 0,
            homepage: None,
            latest_release: None,
            latest_release_seconds_ago: None,
            contributors_total: None,
            rest_source: false,
        }
    }

    fn store(db: &Db, facts: &RepoFacts) {
        let (owner, name) = facts.full_name.split_once('/').unwrap();
        let json = serde_json::to_string(facts).unwrap();
        db.put_repo_details(owner, name, &json, 1).unwrap();
    }

    #[test]
    fn sums_bytes_and_counts_across_cached_repositories() {
        let dir = tempfile::tempdir().unwrap();
        let db = Db::open(&dir.path().join("usage.db")).unwrap();
        store(&db, &facts("a/b", &[("Rust", 600), ("Kotlin", 400)]));
        store(&db, &facts("c/d", &[("Kotlin", 900)]));

        let mut usage = usage(&db).unwrap();
        usage.sort_by(|a, b| a.language.cmp(&b.language));

        assert_eq!(usage.len(), 2);
        assert_eq!(usage[0].language, "Kotlin");
        assert_eq!(usage[0].bytes, 1_300);
        assert_eq!(usage[0].repos, 2);
        assert_eq!(usage[1].language, "Rust");
        assert_eq!(usage[1].bytes, 600);
        assert_eq!(usage[1].repos, 1);
    }

    #[test]
    fn counts_feed_languages_once_per_repository() {
        let dir = tempfile::tempdir().unwrap();
        let db = Db::open(&dir.path().join("feeds.db")).unwrap();
        let body = r#"[
            {"name": "a/one", "language": "Rust"},
            {"name": "b/two", "language": "Rust"},
            {"name": "c/three", "language": "Go"},
            {"name": "d/four"}
        ]"#;
        // The same repository in two periods must not count twice.
        db.put_trending("trending-daily-all", "daily", None, body, 1).unwrap();
        db.put_trending("trending-weekly-all", "weekly", None, body, 1).unwrap();

        let mut usage = usage(&db).unwrap();
        usage.sort_by(|a, b| a.language.cmp(&b.language));

        assert_eq!(usage.len(), 2);
        assert_eq!(usage[0].language, "Go");
        assert_eq!(usage[0].feed, 1);
        assert_eq!(usage[1].language, "Rust");
        assert_eq!(usage[1].feed, 2);
    }

    fn rank(language: &str, position: u32) -> LanguageRank {
        LanguageRank { language: language.into(), rank: position, repos: 1_000 / position as u64 }
    }

    #[test]
    fn worldwide_popularity_decides_the_order() {
        let measured = vec![
            LanguageStat { language: "Rust".into(), worldwide: 0, feed: 5, repos: 2, bytes: 500 },
            LanguageStat { language: "Go".into(), worldwide: 0, feed: 9, repos: 9, bytes: 9_000 },
            LanguageStat { language: "Zig".into(), worldwide: 0, feed: 0, repos: 1, bytes: 900 },
        ];
        let worldwide = vec![rank("Go", 1), rank("Rust", 2)];
        let catalog = vec!["Ada".into(), "Go".into(), "Rust".into(), "Zig".into()];

        let ranked = ranked(measured, worldwide, catalog);
        let order: Vec<&str> = ranked.iter().map(|stat| stat.language.as_str()).collect();
        // Go and Rust by worldwide rank; Zig keeps its local evidence; Ada last.
        assert_eq!(order, ["Go", "Rust", "Zig", "Ada"]);
        assert_eq!(ranked[0].worldwide, 1);
        assert_eq!(ranked[3].bytes, 0);
    }

    #[test]
    fn unranked_languages_fall_back_to_local_usage() {
        let measured = vec![
            LanguageStat { language: "Nim".into(), worldwide: 0, feed: 0, repos: 0, bytes: 100 },
            LanguageStat { language: "Zig".into(), worldwide: 0, feed: 3, repos: 0, bytes: 0 },
        ];
        let catalog = vec!["Ada".into(), "Nim".into(), "Zig".into()];

        let ranked = ranked(measured, Vec::new(), catalog);
        let order: Vec<&str> = ranked.iter().map(|stat| stat.language.as_str()).collect();
        assert_eq!(order, ["Zig", "Nim", "Ada"]);
    }
}
