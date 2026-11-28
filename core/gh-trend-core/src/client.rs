use std::path::PathBuf;
use std::sync::Arc;

use crate::actions::{self, RepoActionState};
use crate::auth::{self, AuthSession, DeviceCode};
use crate::config::Config;
use crate::db::{CacheStats, CacheTable, Db};
use crate::facts::{self, RepoFacts};
use crate::error::CoreError;
use crate::http::Http;
use crate::logging;
use crate::model::{LanguageColor, TrendingRepo};
use crate::prefs::{self, Preferences};
use crate::trending::{self, TrendingResult};
use crate::vault::Vault;

#[derive(Debug, Clone, uniffi::Record)]
pub struct CoreInfo {
    pub version: String,
    pub data_dir: String,
    pub database_path: String,
    pub log_directory: String,
    pub trending_url: String,
    pub database_schema: String,
}

/// The single entry point used by Compose. One instance per app process; all
/// methods are cheap to call from any thread.
#[derive(uniffi::Object)]
pub struct GhTrendCore {
    config: Config,
    db: Db,
    http: Http,
    vault: Vault,
    info: CoreInfo,
}

#[uniffi::export]
impl GhTrendCore {
    #[uniffi::constructor]
    pub fn new(data_dir: String) -> Result<Arc<Self>, CoreError> {
        let data_dir = PathBuf::from(data_dir);
        std::fs::create_dir_all(&data_dir)?;

        let config = Config::load(&data_dir)?;
        logging::init(&config.log_directory(&data_dir), &config.app.log_file_prefix)?;

        tracing::info!(
            version = env!("CARGO_PKG_VERSION"),
            directory = %data_dir.display(),
            "starting gh-trend-core"
        );

        let database_path = config.database_path(&data_dir);
        let db = Db::open(&database_path)?;
        let http = Http::new(&config)?;
        let vault = Vault::open(&data_dir)?;

        let info = CoreInfo {
            version: env!("CARGO_PKG_VERSION").to_string(),
            data_dir: data_dir.display().to_string(),
            database_path: database_path.display().to_string(),
            log_directory: config.log_directory(&data_dir).display().to_string(),
            trending_url: config.github.trending_url.clone(),
            database_schema: "2".to_string(),
        };

        Ok(Arc::new(Self {
            config,
            db,
            http,
            vault,
            info,
        }))
    }

    pub fn info(&self) -> CoreInfo {
        self.info.clone()
    }

    /// Fetches trending repositories. With `force = false` a fresh cache wins;
    /// on network failure an expired cache is served instead of an error.
    pub fn fetch_trending(
        &self,
        since: Option<String>,
        language: Option<String>,
        force: bool,
    ) -> Result<TrendingResult, CoreError> {
        let mut result = trending::fetch(
            &self.db,
            &self.http,
            &self.config,
            since.as_deref(),
            language.as_deref(),
            force,
        )?;
        self.hide_dismissed(&mut result.repos)?;
        Ok(result)
    }

    /// Instant, offline-friendly read of whatever is in the database, even if
    /// expired. Used to paint the list on first frame.
    pub fn cached_trending(
        &self,
        since: Option<String>,
        language: Option<String>,
    ) -> Result<Vec<TrendingRepo>, CoreError> {
        let mut repos = trending::cached(
            &self.db,
            &self.config,
            since.as_deref(),
            language.as_deref(),
        )?;
        self.hide_dismissed(&mut repos)?;
        Ok(repos)
    }

    // ── Hidden repositories ─────────────────────────────────────────────────

    /// Hiding is local: the feed stays complete in the cache, the filter is
    /// applied on the way out.
    pub fn dismiss_repo(&self, full_name: String) -> Result<(), CoreError> {
        self.db.dismiss(&full_name)?;
        tracing::info!(repo = %full_name, "repository hidden");
        Ok(())
    }

    pub fn restore_repo(&self, full_name: String) -> Result<(), CoreError> {
        self.db.restore(&full_name)?;
        Ok(())
    }

    pub fn restore_all_repos(&self) -> Result<u64, CoreError> {
        self.db.clear_dismissed()
    }

    pub fn dismissed_repos(&self) -> Vec<String> {
        let mut slugs: Vec<String> = self
            .db
            .dismissed_slugs()
            .map(|set| set.into_iter().collect())
            .unwrap_or_default();
        slugs.sort();
        slugs
    }

    pub fn language_colors(&self, force: bool) -> Result<Vec<LanguageColor>, CoreError> {
        trending::language_colors(&self.db, &self.http, &self.config, force)
    }

    /// Language names offered by the filter, catalogue order.
    pub fn languages(&self, force: bool) -> Vec<String> {
        trending::language_catalog(&self.db, &self.http, &self.config, force)
    }

    // ── GitHub account ───────────────────────────────────────────────────────

    /// Starts a device-flow sign-in: show `user_code`, then call `auth_await`.
    pub fn auth_begin(&self) -> Result<DeviceCode, CoreError> {
        auth::begin(&self.http, &self.config)
    }

    /// Blocks until the user approves the code in their browser.
    pub fn auth_await(
        &self,
        device_code: String,
        interval_seconds: u64,
        expires_in_seconds: u64,
    ) -> Result<AuthSession, CoreError> {
        auth::await_authorization(
            &self.http,
            &self.config,
            &self.db,
            &self.vault,
            &device_code,
            interval_seconds,
            expires_in_seconds,
        )
    }

    /// The stored account, read from the database without any network call.
    pub fn auth_session(&self) -> Option<AuthSession> {
        auth::session(&self.db).ok().flatten()
    }

    pub fn auth_sign_out(&self) -> Result<(), CoreError> {
        auth::sign_out(&self.db)
    }

    // ── Repository actions ──────────────────────────────────────────────────

    pub fn repo_action_state(
        &self,
        owner: String,
        name: String,
    ) -> Result<RepoActionState, CoreError> {
        let token = auth::token(&self.db, &self.vault)?;
        actions::state(&self.http, &self.config, &token, &owner, &name)
    }

    pub fn set_star(
        &self,
        owner: String,
        name: String,
        starred: bool,
    ) -> Result<RepoActionState, CoreError> {
        let token = auth::token(&self.db, &self.vault)?;
        actions::set_star(&self.http, &self.config, &self.db, &token, &owner, &name, starred)
    }

    pub fn set_watch(
        &self,
        owner: String,
        name: String,
        watching: bool,
    ) -> Result<RepoActionState, CoreError> {
        let token = auth::token(&self.db, &self.vault)?;
        actions::set_watch(&self.http, &self.config, &self.db, &token, &owner, &name, watching)
    }

    pub fn clear_cache(&self, table: CacheTable) -> Result<u64, CoreError> {
        let removed = self.db.clear(table)?;
        tracing::info!(?table, removed, "cache cleared");
        Ok(removed)
    }

    /// Counters, licence, topics, languages, dates and last release for the
    /// given repositories, cached an hour.
    ///
    /// Signed in this is one GraphQL request per twenty repositories; signed
    /// out it falls back to two REST requests per repository.
    pub fn repo_facts(&self, full_names: Vec<String>, force: bool) -> Result<Vec<RepoFacts>, CoreError> {
        let token = auth::token(&self.db, &self.vault).ok();
        facts::fetch_many(
            &self.db,
            &self.http,
            &self.config,
            &full_names,
            token.as_deref(),
            force,
        )
    }

    pub fn preferences(&self) -> Result<Preferences, CoreError> {
        prefs::load(&self.db)
    }

    /// Saves and returns the repaired copy, which is what the UI should show.
    pub fn save_preferences(&self, preferences: Preferences) -> Result<Preferences, CoreError> {
        prefs::save(&self.db, &preferences)
    }

    pub fn cache_stats(&self) -> Result<CacheStats, CoreError> {
        self.db.stats()
    }
}

impl GhTrendCore {
    fn hide_dismissed(&self, repos: &mut Vec<TrendingRepo>) -> Result<(), CoreError> {
        let dismissed = self.db.dismissed_slugs()?;
        if dismissed.is_empty() {
            return Ok(());
        }
        repos.retain(|repo| !dismissed.contains(&repo.full_name));
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn constructs_against_a_fresh_directory() {
        let dir = tempfile::tempdir().unwrap();
        let core = GhTrendCore::new(dir.path().display().to_string()).unwrap();

        let info = core.info();
        assert!(info.database_path.ends_with("github-trend.db"));
        assert!(std::path::Path::new(&info.database_path).exists());

        let stats = core.cache_stats().unwrap();
        assert_eq!(stats.trending_entries, 0);
        assert!(core.cached_trending(Some("daily".into()), None).unwrap().is_empty());
    }
}
