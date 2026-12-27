use std::path::PathBuf;
use std::sync::atomic::{AtomicU32, AtomicU64, Ordering};
use std::sync::{Arc, RwLock};
use std::time::{Duration, Instant};

use crate::actions::{self, RepoActionRow, RepoActionState};
use crate::auth::{self, AuthSession, DeviceCode};
use crate::config::Config;
use crate::db::{CacheStats, CacheTable, Db};
use crate::facts::{self, RepoFacts};
use crate::error::CoreError;
use crate::http::{Http, NetworkPolicy};
use crate::languages::{self, LanguageStat};
use crate::lists::{self, RepoListMembership, StarList};
use crate::logging::{self, LogScope};
use crate::model::{LanguageColor, TrendingRepo};
use crate::popularity;
use crate::prefs::{self, Preferences};
use crate::trending::{self, ApiQuota, TrendingResult};
use crate::vault::Vault;

#[derive(Debug, Clone, uniffi::Record)]
pub struct CoreInfo {
    pub version: String,
    pub data_dir: String,
    pub database_path: String,
    pub log_directory: String,
    /// The file the log viewer reads; empty until the first line is written.
    pub log_file: String,
    pub trending_url: String,
    pub database_schema: String,
}

/// The single entry point used by Compose. One instance per app process; all
/// methods are cheap to call from any thread.
#[derive(uniffi::Object)]
pub struct GhTrendCore {
    /// Kept behind a lock because the cache lifetimes are editable at runtime.
    config: RwLock<Config>,
    db: Db,
    http: Http,
    vault: Vault,
    info: CoreInfo,
    enrichment_limit: AtomicU32,
    auth_generation: AtomicU64,
    auth_pending_generation: AtomicU64,
}

#[uniffi::export]
impl GhTrendCore {
    #[uniffi::constructor]
    pub fn new(data_dir: String) -> Result<Arc<Self>, CoreError> {
        let data_dir = PathBuf::from(data_dir);
        std::fs::create_dir_all(&data_dir)?;

        let config = Config::load(&data_dir)?;
        let database_path = config.database_path(&data_dir);

        // The database opens before the logs so that the stored log level is
        // known when the subscriber is installed.
        let db = Db::open(&database_path)?;
        let prefs = prefs::load(&db).unwrap_or_default();
        logging::init(
            &config.log_directory(&data_dir),
            &config.app.log_file_prefix,
            &prefs.log_level,
        )?;

        tracing::info!(
            version = env!("CARGO_PKG_VERSION"),
            directory = %data_dir.display(),
            database = %database_path.display(),
            log_file = %logging::log_file().map(|path| path.display().to_string()).unwrap_or_default(),
            log_level = %prefs.log_level,
            "starting gh-trend-core"
        );

        let http = Http::new(&config)?;
        let vault = Vault::open(&data_dir)?;

        let info = CoreInfo {
            version: env!("CARGO_PKG_VERSION").to_string(),
            data_dir: data_dir.display().to_string(),
            database_path: database_path.display().to_string(),
            log_directory: config.log_directory(&data_dir).display().to_string(),
            log_file: logging::log_file().map(|path| path.display().to_string()).unwrap_or_default(),
            trending_url: config.github.trending_url.clone(),
            database_schema: "2".to_string(),
        };

        let core = Self {
            config: RwLock::new(config),
            db,
            http,
            vault,
            info,
            enrichment_limit: AtomicU32::new(prefs.enrichment_limit),
            auth_generation: AtomicU64::new(0),
            auth_pending_generation: AtomicU64::new(0),
        };
        core.apply(&prefs);
        Ok(Arc::new(core))
    }

    pub fn info(&self) -> CoreInfo {
        self.info.clone()
    }

    /// Fetches trending repositories for a period and a language selection.
    /// With `force = false` a fresh cache wins; on network failure an expired
    /// cache is served instead of an error. Several languages and "all time"
    /// become several requests, merged by the core.
    pub fn fetch_trending(
        &self,
        since: Option<String>,
        languages: Vec<String>,
        force: bool,
    ) -> Result<TrendingResult, CoreError> {
        let started = Instant::now();
        let mut result = trending::fetch_many(
            &self.db,
            &self.http,
            &self.config(),
            since.as_deref(),
            &languages,
            force,
        )?;
        self.hide_dismissed(&mut result.repos)?;
        tracing::debug!(
            since = ?since,
            languages = ?languages,
            force,
            repos = result.repos.len(),
            source = ?result.source,
            elapsed_ms = started.elapsed().as_millis() as u64,
            "trending fetched"
        );
        Ok(result)
    }

    /// Instant, offline-friendly read of whatever is in the database, even if
    /// expired. Used to paint the list on first frame.
    pub fn cached_trending(
        &self,
        since: Option<String>,
        languages: Vec<String>,
    ) -> Result<Vec<TrendingRepo>, CoreError> {
        let mut repos = trending::cached_many(
            &self.db,
            &self.config(),
            since.as_deref(),
            &languages,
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
        trending::language_colors(&self.db, &self.http, &self.config(), force)
    }

    /// Language names offered by the filter, catalogue order.
    pub fn languages(&self, force: bool) -> Vec<String> {
        trending::language_catalog(&self.db, &self.http, &self.config(), force)
    }

    /// Every language the catalogue knows, most used in the world first. The
    /// ranking lives in `languages`; `popularity` supplies the world order.
    pub fn language_stats(&self, force: bool) -> Vec<LanguageStat> {
        let measured = languages::usage(&self.db).unwrap_or_else(|err| {
            tracing::warn!(%err, "language usage unavailable");
            Vec::new()
        });
        let worldwide = popularity::ranking(&self.db, &self.http, &self.config(), force);
        let catalog = trending::language_catalog(&self.db, &self.http, &self.config(), force);
        tracing::debug!(
            measured = measured.len(),
            worldwide = worldwide.len(),
            catalog = catalog.len(),
            "language usage ranked"
        );
        languages::ranked(measured, worldwide, catalog)
    }

    // ── GitHub account ───────────────────────────────────────────────────────

    /// Starts a device-flow sign-in: show `user_code`, then call `auth_await`.
    pub fn auth_begin(&self) -> Result<DeviceCode, CoreError> {
        let generation = self.auth_generation.fetch_add(1, Ordering::SeqCst) + 1;
        self.auth_pending_generation.store(generation, Ordering::SeqCst);
        auth::begin(&self.http, &self.config())
    }

    /// Stops a running `auth_await`; safe to call from another thread.
    pub fn auth_cancel(&self) {
        self.auth_generation.fetch_add(1, Ordering::SeqCst);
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
            &self.config(),
            &self.db,
            &self.vault,
            &device_code,
            interval_seconds,
            expires_in_seconds,
            self.auth_pending_generation.load(Ordering::SeqCst),
            &self.auth_generation,
        )
    }

    /// The stored account, read from the database without any network call.
    /// A token the vault cannot open (the key was replaced) signs the user out
    /// instead of leaving a session whose actions all fail.
    pub fn auth_session(&self) -> Option<AuthSession> {
        let session = auth::session(&self.db).ok().flatten()?;
        if auth::token(&self.db, &self.vault).is_err() {
            tracing::warn!(
                login = %session.login,
                "the stored token cannot be decrypted, signing out"
            );
            let _ = auth::sign_out(&self.db);
            return None;
        }
        Some(session)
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
        actions::state(&self.http, &self.config(), &token, &owner, &name)
    }

    /// Star and watch state for many repositories, in batches of 20 aliases.
    pub fn repo_action_states(
        &self,
        slugs: Vec<String>,
    ) -> Result<Vec<RepoActionRow>, CoreError> {
        let token = auth::token(&self.db, &self.vault)?;
        let rows = action_states_in_chunks(&slugs, |chunk| {
            actions::states(&self.http, &self.config(), &token, chunk)
        })?;
        tracing::debug!(
            requested = slugs.len(),
            answered = rows.len(),
            "action states fetched"
        );
        Ok(rows)
    }

    pub fn set_star(
        &self,
        owner: String,
        name: String,
        starred: bool,
    ) -> Result<RepoActionState, CoreError> {
        let token = auth::token(&self.db, &self.vault)?;
        actions::set_star(&self.http, &self.config(), &self.db, &token, &owner, &name, starred)
    }

    pub fn set_watch(
        &self,
        owner: String,
        name: String,
        watching: bool,
    ) -> Result<RepoActionState, CoreError> {
        let token = auth::token(&self.db, &self.vault)?;
        actions::set_watch(&self.http, &self.config(), &self.db, &token, &owner, &name, watching)
    }

    // ── Star lists ──────────────────────────────────────────────────────────

    /// Every list of the signed-in viewer, newest membership counts included.
    pub fn star_lists(&self) -> Result<Vec<StarList>, CoreError> {
        let token = auth::token(&self.db, &self.vault)?;
        let lists = lists::viewer_lists(&self.http, &self.config(), &token)?;
        tracing::debug!(lists = lists.len(), "star lists fetched");
        Ok(lists)
    }

    /// Which lists already hold this repository.
    pub fn repo_list_membership(
        &self,
        owner: String,
        name: String,
    ) -> Result<RepoListMembership, CoreError> {
        let token = auth::token(&self.db, &self.vault)?;
        lists::repo_membership(&self.http, &self.config(), &token, &owner, &name)
    }

    pub fn create_star_list(
        &self,
        name: String,
        description: Option<String>,
        is_private: bool,
    ) -> Result<StarList, CoreError> {
        let token = auth::token(&self.db, &self.vault)?;
        let list = lists::create_list(
            &self.http,
            &self.config(),
            &token,
            &name,
            description,
            is_private,
        )?;
        tracing::info!(list = %list.name, private = list.is_private, "star list created");
        Ok(list)
    }

    /// Replaces the memberships of one repository with exactly `list_ids`.
    pub fn set_repo_lists(
        &self,
        owner: String,
        name: String,
        list_ids: Vec<String>,
    ) -> Result<(), CoreError> {
        let token = auth::token(&self.db, &self.vault)?;
        lists::set_repo_lists(
            &self.http,
            &self.config(),
            &token,
            &owner,
            &name,
            &list_ids,
        )?;
        tracing::info!(
            repo = %format!("{owner}/{name}"),
            lists = list_ids.len(),
            "star list memberships updated"
        );
        Ok(())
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
        let limit = self.enrichment_limit.load(Ordering::Relaxed) as usize;
        let mut full_names = full_names;
        if limit == 0 {
            tracing::debug!("enrichment is switched off in the preferences");
            return Ok(Vec::new());
        }
        if full_names.len() > limit {
            tracing::debug!(
                offered = full_names.len(),
                limit,
                "enrichment budget caps the batch"
            );
            full_names.truncate(limit);
        }
        let started = Instant::now();
        let token = auth::token(&self.db, &self.vault).ok();
        let facts = facts::fetch_many(
            &self.db,
            &self.http,
            &self.config(),
            &full_names,
            token.as_deref(),
            force,
        )?;
        tracing::debug!(
            requested = full_names.len(),
            answered = facts.len(),
            authenticated = token.is_some(),
            elapsed_ms = started.elapsed().as_millis() as u64,
            "repository facts fetched"
        );
        Ok(facts)
    }

    /// What is left of the hourly API quota, as last seen on a response. No
    /// network call: the headers come with every request the app already makes.
    pub fn api_quota(&self) -> ApiQuota {
        let quota = self.http.quota();
        ApiQuota {
            remaining: quota.remaining,
            reset_at: quota.reset_at,
            authenticated: auth::token(&self.db, &self.vault).is_ok(),
            depleted: quota
                .remaining
                .is_some_and(|remaining| remaining <= facts::QUOTA_RESERVE),
        }
    }

    /// How many people contributed to a repository.
    ///
    /// GraphQL has no such count, so this is the one REST request the detail
    /// sheet pays. The answer is folded into the cached facts, which means a
    /// sheet reopened within the details TTL costs nothing.
    pub fn contributor_total(&self, full_name: String, force: bool) -> Result<u64, CoreError> {
        let slug = full_name.trim().to_string();
        if !force {
            let cached = self.cached_contributors(&slug);
            if let Some(cached) = cached {
                return Ok(cached);
            }
        }
        let token = auth::token(&self.db, &self.vault).ok();
        let total = facts::fetch_contributor_total(
            &self.http,
            &self.config(),
            &slug,
            token.as_deref(),
        )?;
        self.store_contributors(&slug, total);
        tracing::debug!(slug, total, authenticated = token.is_some(), "contributors counted");
        Ok(total)
    }

    fn cached_contributors(&self, slug: &str) -> Option<u64> {
        let (owner, name) = slug.split_once('/')?;
        let json = self.db.repo_details_json(owner, name).ok().flatten()?;
        serde_json::from_str::<facts::RepoFacts>(&json)
            .ok()?
            .contributors_total
    }

    fn store_contributors(&self, slug: &str, total: u64) {
        let Some((owner, name)) = slug.split_once('/') else {
            return;
        };
        let Ok(Some(json)) = self.db.repo_details_json(owner, name) else {
            return;
        };
        let Ok(mut cached) = serde_json::from_str::<facts::RepoFacts>(&json) else {
            return;
        };
        cached.contributors_total = Some(total);
        let Ok(updated) = serde_json::to_string(&cached) else {
            return;
        };
        if let Err(err) = self.db.put_repo_details(
            owner,
            name,
            &updated,
            self.config().trending.repository_details_cache_ttl_hours,
        ) {
            tracing::warn!(slug, %err, "failed to cache the contributor count");
        }
    }

    pub fn preferences(&self) -> Result<Preferences, CoreError> {
        prefs::load(&self.db)
    }

    /// Saves and returns the repaired copy, which is what the UI should show.
    ///
    /// The core then applies the new values immediately: log level, network
    /// policy, cache lifetimes and the enrichment budget all take effect
    /// without restarting the app.
    pub fn save_preferences(&self, preferences: Preferences) -> Result<Preferences, CoreError> {
        let previous = prefs::load(&self.db).unwrap_or_default();
        let saved = prefs::save(&self.db, &preferences)?;
        if saved == previous {
            tracing::debug!("preferences saved unchanged");
            return Ok(saved);
        }
        self.apply(&saved);
        tracing::info!(
            changed = %changed_fields(&previous, &saved),
            log_level = %saved.log_level,
            "preferences saved"
        );
        Ok(saved)
    }

    /// Settings as a JSON document the user can keep or move to another machine.
    pub fn export_preferences(&self) -> Result<String, CoreError> {
        let json = prefs::export_json(&self.db)?;
        tracing::info!(bytes = json.len(), "preferences exported");
        Ok(json)
    }

    /// Restores settings from an exported document and answers what was stored.
    pub fn import_preferences(&self, json: String) -> Result<Preferences, CoreError> {
        let preferences = prefs::import_json(&self.db, &json)?;
        self.apply(&preferences);
        tracing::info!(theme = %preferences.theme, "preferences imported");
        Ok(preferences)
    }

    /// The last lines of today's log file, oldest first.
    pub fn log_tail(&self, lines: u32) -> String {
        logging::tail(lines as usize)
    }

    /// The same tail, keeping only the given levels (`error`, `warn`, …).
    pub fn log_tail_filtered(&self, lines: u32, levels: Vec<String>) -> String {
        logging::tail_filtered(lines as usize, &levels)
    }

    /// Deletes the shown log file, or every log file. Answers how many went.
    pub fn clear_logs(&self, scope: LogScope) -> Result<u64, CoreError> {
        logging::clear(scope)
    }

    /// Path of the current log file, for the "open folder" affordance.
    pub fn log_file(&self) -> String {
        logging::log_file()
            .map(|path| path.display().to_string())
            .unwrap_or_default()
    }

    pub fn cache_stats(&self) -> Result<CacheStats, CoreError> {
        self.db.stats()
    }
}

impl GhTrendCore {
    fn config(&self) -> std::sync::RwLockReadGuard<'_, Config> {
        match self.config.read() {
            Ok(held) => held,
            Err(poisoned) => poisoned.into_inner(),
        }
    }

    /// Pushes the preferences that the core itself obeys into the running
    /// subsystems. Called at construction and after every save.
    fn apply(&self, prefs: &Preferences) {
        logging::set_level(&prefs.log_level);

        let backoff = self.config().trending.base_backoff_milliseconds;
        self.http.set_policy(NetworkPolicy {
            max_retries: prefs.max_retries,
            base_backoff: Duration::from_millis(backoff),
            timeout: Duration::from_secs(prefs.request_timeout_seconds as u64),
        });

        {
            let mut config = match self.config.write() {
                Ok(held) => held,
                Err(poisoned) => poisoned.into_inner(),
            };
            config.trending.trending_cache_ttl_hours = prefs.trending_cache_hours;
            config.trending.repository_details_cache_ttl_hours = prefs.details_cache_hours;
        }

        self.enrichment_limit
            .store(prefs.enrichment_limit, Ordering::Relaxed);

        tracing::debug!(
            theme = %prefs.theme,
            density = %prefs.density,
            trending_ttl_hours = prefs.trending_cache_hours,
            details_ttl_hours = prefs.details_cache_hours,
            enrichment_limit = prefs.enrichment_limit,
            "runtime preferences applied"
        );
    }

    fn hide_dismissed(&self, repos: &mut Vec<TrendingRepo>) -> Result<(), CoreError> {
        let dismissed = match self.db.dismissed_slugs() {
            Ok(dismissed) => dismissed,
            Err(err) => {
                tracing::warn!(%err, "could not read the hidden repositories");
                return Ok(());
            }
        };
        if dismissed.is_empty() {
            return Ok(());
        }
        repos.retain(|repo| !dismissed.contains(&repo.full_name));
        Ok(())
    }
}

/// Names of the fields that differ, for the log line that records a save.
fn changed_fields(previous: &Preferences, next: &Preferences) -> String {
    let mut changed: Vec<&str> = Vec::new();
    let mut note = |name: &'static str, differs: bool| {
        if differs {
            changed.push(name);
        }
    };
    note("theme", previous.theme != next.theme);
    note("accent", previous.accent != next.accent);
    note("density", previous.density != next.density);
    note("showAvatars", previous.show_avatars != next.show_avatars);
    note("showLanguageMix", previous.show_language_mix != next.show_language_mix);
    note("showTopics", previous.show_topics != next.show_topics);
    note("enrichmentLimit", previous.enrichment_limit != next.enrichment_limit);
    note("autoRefresh", previous.auto_refresh != next.auto_refresh);
    note("autoRefreshMinutes", previous.auto_refresh_minutes != next.auto_refresh_minutes);
    note("rememberPeriod", previous.remember_period != next.remember_period);
    note("lastPeriod", previous.last_period != next.last_period);
    note("lastLanguages", previous.last_languages != next.last_languages);
    note("trendingCacheHours", previous.trending_cache_hours != next.trending_cache_hours);
    note("detailsCacheHours", previous.details_cache_hours != next.details_cache_hours);
    note("requestTimeoutSeconds", previous.request_timeout_seconds != next.request_timeout_seconds);
    note("maxRetries", previous.max_retries != next.max_retries);
    note("logLevel", previous.log_level != next.log_level);
    if changed.is_empty() {
        "none".to_string()
    } else {
        changed.join(",")
    }
}

/// A failed batch must not throw away the batches that already answered:
/// the UI can seed the rows it received and retry the rest later.
fn action_states_in_chunks<F>(
    slugs: &[String],
    mut fetch: F,
) -> Result<Vec<RepoActionRow>, CoreError>
where
    F: FnMut(&[String]) -> Result<Vec<RepoActionRow>, CoreError>,
{
    let mut rows = Vec::with_capacity(slugs.len());
    let mut first_error = None;
    for chunk in slugs.chunks(actions::BATCH) {
        match fetch(chunk) {
            Ok(batch) => rows.extend(batch),
            Err(err) => {
                tracing::warn!(%err, "one action-state batch failed");
                first_error.get_or_insert(err);
            }
        }
    }
    if rows.is_empty() && !slugs.is_empty() && let Some(err) = first_error {
        return Err(err);
    }
    Ok(rows)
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
        assert!(core.cached_trending(Some("daily".into()), Vec::new()).unwrap().is_empty());
    }

    #[test]
    fn a_save_reports_which_fields_moved() {
        let before = Preferences::default();
        let after = Preferences { log_level: "debug".into(), density: "compact".into(), ..before.clone() };
        assert_eq!(changed_fields(&before, &after), "density,logLevel");
        assert_eq!(changed_fields(&before, &before), "none");
    }

    #[test]
    fn action_batches_keep_the_rows_that_answered() {
        let slugs: Vec<String> = (0..25).map(|index| format!("owner/repo{index}")).collect();
        let mut calls = 0;
        let rows = action_states_in_chunks(&slugs, |chunk| {
            calls += 1;
            if calls == 2 {
                return Err(CoreError::Network {
                    detail: "the second batch timed out".to_string(),
                });
            }
            Ok(chunk
                .iter()
                .map(|slug| RepoActionRow {
                    full_name: slug.clone(),
                    state: RepoActionState {
                        starred: true,
                        watching: false,
                    },
                })
                .collect())
        })
        .unwrap();

        assert_eq!(rows.len(), actions::BATCH);
        assert_eq!(rows[0].full_name, "owner/repo0");
        assert_eq!(rows[rows.len() - 1].full_name, "owner/repo19");
    }

    #[test]
    fn action_batches_still_fail_when_nothing_answered() {
        let slugs = vec!["owner/repo".to_string()];
        let error = action_states_in_chunks(&slugs, |_| {
            Err(CoreError::Network {
                detail: "offline".to_string(),
            })
        })
        .unwrap_err();

        assert!(error.to_string().contains("offline"));
    }
}
