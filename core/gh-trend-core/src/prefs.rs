use serde::{Deserialize, Serialize};

use crate::db::Db;
use crate::error::CoreError;

pub const THEMES: [&str; 4] = ["system", "light", "dark", "black"];
pub const PERIODS: [&str; 4] = ["daily", "weekly", "monthly", "all"];
pub const DENSITIES: [&str; 2] = ["comfortable", "compact"];
pub const LOG_LEVELS: [&str; 5] = ["error", "warn", "info", "debug", "trace"];

/// User preferences, stored as one JSON row.
///
/// Everything here is validated on the way in: a hand-edited database should
/// never put the UI in a state it cannot render.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct Preferences {
    /// `system`, `light`, `dark` or `black` (true-black OLED).
    pub theme: String,
    /// `#RRGGBB`, or `None` for the theme's own accent.
    pub accent: Option<String>,
    pub auto_refresh: bool,
    pub auto_refresh_minutes: u32,
    /// Reopen the app on the period that was last looked at.
    pub remember_period: bool,
    /// `daily`, `weekly`, `monthly` or `all`.
    pub last_period: String,
    /// Empty means every language.
    pub last_languages: Vec<String>,

    // ── Feed ────────────────────────────────────────────────────────────────
    /// `comfortable` or `compact` rows.
    pub density: String,
    pub show_avatars: bool,
    /// The stacked language bar under each repository.
    pub show_language_mix: bool,
    /// How many rows get the batched GraphQL enrichment; 0 disables it.
    pub enrichment_limit: u32,

    // ── Cache ───────────────────────────────────────────────────────────────
    pub trending_cache_hours: u32,
    pub details_cache_hours: u32,

    // ── Network ─────────────────────────────────────────────────────────────
    pub request_timeout_seconds: u32,
    pub max_retries: u32,

    // ── Diagnostics ─────────────────────────────────────────────────────────
    /// `error`, `warn`, `info`, `debug` or `trace`.
    pub log_level: String,
}

impl Default for Preferences {
    fn default() -> Self {
        Self {
            theme: "system".to_string(),
            accent: None,
            auto_refresh: false,
            auto_refresh_minutes: 15,
            remember_period: true,
            last_period: "daily".to_string(),
            last_languages: Vec::new(),
            density: "comfortable".to_string(),
            show_avatars: true,
            show_language_mix: true,
            enrichment_limit: 20,
            trending_cache_hours: 3,
            details_cache_hours: 6,
            request_timeout_seconds: 20,
            max_retries: 2,
            log_level: "info".to_string(),
        }
    }
}

/// Accepts `4c9aff`, `#4c9aff` or `#4C9AFF` and answers `#4C9AFF`; anything
/// else becomes `None` so the UI never receives a colour it cannot parse.
pub fn normalise_accent(accent: Option<String>) -> Option<String> {
    let raw = accent?.trim().trim_start_matches('#').to_string();
    if raw.len() != 6 || !raw.chars().all(|c| c.is_ascii_hexdigit()) {
        return None;
    }
    Some(format!("#{}", raw.to_ascii_uppercase()))
}

impl Preferences {
    fn sanitised(mut self) -> Self {
        if !THEMES.contains(&self.theme.as_str()) {
            self.theme = "system".to_string();
        }
        self.accent = normalise_accent(self.accent.take());
        if !PERIODS.contains(&self.last_period.as_str()) {
            self.last_period = "daily".to_string();
        }
        self.auto_refresh_minutes = self.auto_refresh_minutes.clamp(5, 180);
        if !DENSITIES.contains(&self.density.as_str()) {
            self.density = "comfortable".to_string();
        }
        if !LOG_LEVELS.contains(&self.log_level.as_str()) {
            self.log_level = "info".to_string();
        }
        // 0 disables enrichment on purpose, so it is a legal value here.
        self.enrichment_limit = self.enrichment_limit.min(40);
        self.trending_cache_hours = self.trending_cache_hours.clamp(1, 168);
        self.details_cache_hours = self.details_cache_hours.clamp(1, 168);
        self.request_timeout_seconds = self.request_timeout_seconds.clamp(5, 120);
        self.max_retries = self.max_retries.min(5);

        let mut seen: Vec<String> = Vec::with_capacity(self.last_languages.len());
        for language in self.last_languages.drain(..) {
            let language = language.trim().to_string();
            if !language.is_empty() && !seen.contains(&language) {
                seen.push(language);
            }
        }
        self.last_languages = seen;
        self
    }
}

pub fn load(db: &Db) -> Result<Preferences, CoreError> {
    let Some(json) = db.preferences_json()? else {
        return Ok(Preferences::default());
    };

    Ok(serde_json::from_str::<Preferences>(&json)
        .unwrap_or_default()
        .sanitised())
}

pub fn save(db: &Db, preferences: &Preferences) -> Result<Preferences, CoreError> {
    let clean = preferences.clone().sanitised();
    db.put_preferences(&serde_json::to_string(&clean)?)?;
    Ok(clean)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn database() -> (tempfile::TempDir, Db) {
        let dir = tempfile::tempdir().unwrap();
        let db = Db::open(&dir.path().join("test.db")).unwrap();
        (dir, db)
    }

    #[test]
    fn defaults_come_back_when_nothing_is_stored() {
        let (_dir, db) = database();
        let prefs = load(&db).unwrap();
        assert_eq!(prefs, Preferences::default());
        assert_eq!(prefs.theme, "system");
        assert_eq!(prefs.last_period, "daily");
    }

    #[test]
    fn preferences_round_trip() {
        let (_dir, db) = database();
        let saved = save(
            &db,
            &Preferences {
                theme: "dark".into(),
                accent: Some("#7C5CFF".into()),
                auto_refresh: true,
                auto_refresh_minutes: 30,
                remember_period: false,
                last_period: "weekly".into(),
                last_languages: vec!["Rust".into(), "Go".into()],
                ..Preferences::default()
            },
        )
        .unwrap();

        assert_eq!(load(&db).unwrap(), saved);
        assert_eq!(saved.last_languages, ["Rust", "Go"]);
        assert_eq!(saved.accent.as_deref(), Some("#7C5CFF"));
    }

    #[test]
    fn nonsense_values_are_repaired() {
        let (_dir, db) = database();
        let saved = save(
            &db,
            &Preferences {
                theme: "neon".into(),
                auto_refresh_minutes: 600,
                last_period: "hourly".into(),
                last_languages: vec!["Rust".into(), " Rust ".into(), "  ".into()],
                ..Preferences::default()
            },
        )
        .unwrap();

        assert_eq!(saved.theme, "system");
        assert_eq!(saved.auto_refresh_minutes, 180);
        assert_eq!(saved.last_period, "daily");
        assert_eq!(saved.last_languages, ["Rust"]);
    }

    #[test]
    fn an_unreadable_row_falls_back_to_defaults() {
        let (_dir, db) = database();
        db.put_preferences("{not json").unwrap();
        assert_eq!(load(&db).unwrap(), Preferences::default());
    }

    #[test]
    fn the_black_theme_survives_a_round_trip() {
        let (_dir, db) = database();
        let saved = save(&db, &Preferences { theme: "black".into(), ..Preferences::default() }).unwrap();
        assert_eq!(saved.theme, "black", "an OLED request is not repaired away");
    }

    #[test]
    fn accents_are_normalised_and_garbage_is_dropped() {
        assert_eq!(normalise_accent(Some("4c9aff".into())).as_deref(), Some("#4C9AFF"));
        assert_eq!(normalise_accent(Some(" #4c9aff ".into())).as_deref(), Some("#4C9AFF"));
        assert_eq!(normalise_accent(Some("#12345".into())), None);
        assert_eq!(normalise_accent(Some("#GGGGGG".into())), None);
        assert_eq!(normalise_accent(Some("red".into())), None);
        assert_eq!(normalise_accent(None), None);
    }

    #[test]
    fn every_tunable_is_clamped_into_its_range() {
        let clean = Preferences {
            density: "cozy".into(),
            log_level: "verbose".into(),
            enrichment_limit: 900,
            trending_cache_hours: 0,
            details_cache_hours: 9_999,
            request_timeout_seconds: 1,
            max_retries: 42,
            auto_refresh_minutes: 1,
            ..Preferences::default()
        }
        .sanitised();

        assert_eq!(clean.density, "comfortable", "an unknown density falls back");
        assert_eq!(clean.log_level, "info", "an unknown level falls back");
        assert_eq!(clean.enrichment_limit, 40);
        assert_eq!(clean.trending_cache_hours, 1);
        assert_eq!(clean.details_cache_hours, 168);
        assert_eq!(clean.request_timeout_seconds, 5);
        assert_eq!(clean.max_retries, 5);
        assert_eq!(clean.auto_refresh_minutes, 5);
    }

    #[test]
    fn zero_enrichment_is_legal_because_it_means_off() {
        let clean = Preferences { enrichment_limit: 0, ..Preferences::default() }.sanitised();
        assert_eq!(clean.enrichment_limit, 0);
    }

    #[test]
    fn older_stored_preferences_gain_the_new_defaults() {
        let (_dir, db) = database();
        // A row written by the previous version: no density, no log level.
        db.put_preferences(r#"{"theme":"dark","autoRefresh":true,"autoRefreshMinutes":30}"#)
            .unwrap();

        let loaded = load(&db).unwrap();
        assert_eq!(loaded.theme, "dark");
        assert_eq!(loaded.auto_refresh_minutes, 30);
        assert_eq!(loaded.density, "comfortable");
        assert_eq!(loaded.log_level, "info");
        assert_eq!(loaded.enrichment_limit, 20);
    }
}
