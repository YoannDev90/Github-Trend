use serde::{Deserialize, Serialize};

use crate::db::Db;
use crate::error::CoreError;

pub const THEMES: [&str; 4] = ["system", "light", "dark", "black"];
pub const PERIODS: [&str; 4] = ["daily", "weekly", "monthly", "all"];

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
}
