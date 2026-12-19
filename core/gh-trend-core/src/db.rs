use std::path::{Path, PathBuf};
use std::sync::Mutex;

use rusqlite::{Connection, OptionalExtension, params};

use crate::error::CoreError;

const SCHEMA: &str = include_str!("../schema.sql");

/// Thin, synchronous wrapper around the SQLite cache.
///
/// The database lives in the app's private data directory, which is tightened
/// to owner-only permissions on Unix because it holds star lists and the
/// encrypted token.
pub struct Db {
    conn: Mutex<Connection>,
    path: PathBuf,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct CacheStats {
    pub trending_entries: u64,
    pub colors_entries: u64,
    pub repository_details_entries: u64,
    pub database_size_bytes: u64,
    pub database_path: String,
}

impl Db {
    pub fn open(path: &Path) -> Result<Self, CoreError> {
        if let Some(parent) = path.parent() {
            std::fs::create_dir_all(parent)?;
            restrict_permissions(parent, 0o700);
        }

        let conn = Connection::open(path)?;
        restrict_permissions(path, 0o600);
        conn.busy_timeout(std::time::Duration::from_secs(5))?;
        conn.pragma_update(None, "journal_mode", "WAL")?;
        conn.pragma_update(None, "synchronous", "NORMAL")?;
        conn.pragma_update(None, "foreign_keys", "ON")?;

        tracing::debug!(path = %path.display(), "database opened");
        let db = Self {
            conn: Mutex::new(conn),
            path: path.to_path_buf(),
        };
        db.ensure_schema()?;
        Ok(db)
    }

    fn ensure_schema(&self) -> Result<(), CoreError> {
        let conn = self.lock();
        conn.execute_batch(SCHEMA)?;
        Ok(())
    }

    fn lock(&self) -> std::sync::MutexGuard<'_, Connection> {
        // A poisoned mutex means a previous caller panicked while holding the
        // connection; SQLite itself is still consistent, so recovering is safe.
        self.conn.lock().unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    pub fn trending_json(&self, cache_key: &str) -> Result<Option<String>, CoreError> {
        self.trending_json_query(cache_key, true)
    }

    pub fn trending_json_allow_expired(&self, cache_key: &str) -> Result<Option<String>, CoreError> {
        self.trending_json_query(cache_key, false)
    }

    fn trending_json_query(&self, cache_key: &str, fresh_only: bool) -> Result<Option<String>, CoreError> {
        let conn = self.lock();
        let sql = if fresh_only {
            "SELECT data_json FROM trending_cache
             WHERE cache_key = ?1 AND expires_at_utc > datetime('now')"
        } else {
            "SELECT data_json FROM trending_cache WHERE cache_key = ?1"
        };

        Ok(conn
            .query_row(sql, params![cache_key], |row| row.get::<_, String>(0))
            .optional()?)
    }

    pub fn put_trending(
        &self,
        cache_key: &str,
        since: &str,
        language: Option<&str>,
        data_json: &str,
        ttl_hours: u32,
    ) -> Result<(), CoreError> {
        let conn = self.lock();
        conn.execute(
            "INSERT INTO trending_cache (cache_key, since, language, data_json, cached_at_utc, expires_at_utc)
             VALUES (?1, ?2, ?3, ?4, datetime('now'), datetime('now', ?5))
             ON CONFLICT(cache_key) DO UPDATE SET
                since = excluded.since,
                language = excluded.language,
                data_json = excluded.data_json,
                cached_at_utc = excluded.cached_at_utc,
                expires_at_utc = excluded.expires_at_utc",
            params![cache_key, since, language, data_json, format!("+{ttl_hours} hours")],
        )?;
        Ok(())
    }

    pub fn colors_json(&self) -> Result<Option<String>, CoreError> {
        let conn = self.lock();
        Ok(conn
            .query_row(
                "SELECT data_json FROM colors_cache WHERE expires_at_utc > datetime('now')
                 ORDER BY id DESC LIMIT 1",
                [],
                |row| row.get::<_, String>(0),
            )
            .optional()?)
    }

    pub fn put_colors(&self, data_json: &str, ttl_hours: u32) -> Result<(), CoreError> {
        let conn = self.lock();
        conn.execute("DELETE FROM colors_cache", [])?;
        conn.execute(
            "INSERT INTO colors_cache (data_json, cached_at_utc, expires_at_utc)
             VALUES (?1, datetime('now'), datetime('now', ?2))",
            params![data_json, format!("+{ttl_hours} hours")],
        )?;
        Ok(())
    }

    pub fn popularity_json(&self) -> Result<Option<String>, CoreError> {
        let conn = self.lock();
        Ok(conn
            .query_row(
                "SELECT data_json FROM popularity_cache WHERE expires_at_utc > datetime('now')
                 ORDER BY id DESC LIMIT 1",
                [],
                |row| row.get::<_, String>(0),
            )
            .optional()?)
    }

    pub fn put_popularity(&self, data_json: &str, ttl_hours: u32) -> Result<(), CoreError> {
        let conn = self.lock();
        conn.execute("DELETE FROM popularity_cache", [])?;
        conn.execute(
            "INSERT INTO popularity_cache (data_json, cached_at_utc, expires_at_utc)
             VALUES (?1, datetime('now'), datetime('now', ?2))",
            params![data_json, format!("+{ttl_hours} hours")],
        )?;
        Ok(())
    }

    /// Keeps exactly one account: signing in with another one replaces the row
    /// so the app never has to guess which token to use.
    #[allow(clippy::too_many_arguments)]
    pub fn put_auth_token(
        &self,
        account_id: i64,
        login: &str,
        name: Option<&str>,
        email: Option<&str>,
        avatar_url: Option<&str>,
        encrypted_token: &str,
        scopes: &[String],
        expires_at: &str,
    ) -> Result<(), CoreError> {
        let conn = self.lock();
        let scopes_json = serde_json::to_string(scopes)?;

        conn.execute(
            "INSERT INTO auth_tokens (user_id, github_account_id, access_token_encrypted,
                expires_at, scope_list_json, created_at, updated_at, login, name, email, avatar_url)
             VALUES (?1, ?2, ?3, ?4, ?5, datetime('now'), datetime('now'), ?6, ?7, ?8, ?9)
             ON CONFLICT(user_id, github_account_id) DO UPDATE SET
                access_token_encrypted = excluded.access_token_encrypted,
                expires_at = excluded.expires_at,
                scope_list_json = excluded.scope_list_json,
                updated_at = excluded.updated_at,
                revoked_at = NULL,
                login = excluded.login,
                name = excluded.name,
                email = excluded.email,
                avatar_url = excluded.avatar_url",
            params![
                account_id.to_string(),
                account_id,
                encrypted_token,
                expires_at,
                scopes_json,
                login,
                name,
                email,
                avatar_url
            ],
        )?;

        conn.execute(
            "DELETE FROM auth_tokens WHERE github_account_id != ?1",
            params![account_id],
        )?;
        Ok(())
    }

    pub fn auth_token(&self) -> Result<Option<StoredToken>, CoreError> {
        let conn = self.lock();
        let row = conn
            .query_row(
                "SELECT github_account_id, login, name, email, avatar_url,
                        scope_list_json, access_token_encrypted, expires_at
                 FROM auth_tokens
                 WHERE revoked_at IS NULL
                 ORDER BY updated_at DESC
                 LIMIT 1",
                [],
                |row| {
                    Ok((
                        row.get::<_, i64>(0)?,
                        row.get::<_, Option<String>>(1)?,
                        row.get::<_, Option<String>>(2)?,
                        row.get::<_, Option<String>>(3)?,
                        row.get::<_, Option<String>>(4)?,
                        row.get::<_, String>(5)?,
                        row.get::<_, String>(6)?,
                        row.get::<_, String>(7)?,
                    ))
                },
            )
            .optional()?;

        Ok(row.map(|(account_id, login, name, email, avatar_url, scopes, token, expires_at)| {
            StoredToken {
                account_id,
                login: login.unwrap_or_default(),
                name,
                email,
                avatar_url,
                scopes: serde_json::from_str(&scopes).unwrap_or_default(),
                encrypted_token: token,
                expires_at,
            }
        }))
    }

    pub fn revoke_auth_token(&self) -> Result<(), CoreError> {
        let conn = self.lock();
        conn.execute(
            "UPDATE auth_tokens SET revoked_at = datetime('now'), updated_at = datetime('now')
             WHERE revoked_at IS NULL",
            [],
        )?;
        Ok(())
    }

    /// Local mirror of the starred state, so the UI can show it before GitHub
    /// answers again.
    pub fn set_starred(&self, slug: &str, starred: bool) -> Result<(), CoreError> {
        let conn = self.lock();
        if starred {
            conn.execute(
                "INSERT INTO user_starred (slug) VALUES (?1) ON CONFLICT(slug) DO NOTHING",
                params![slug],
            )?;
        } else {
            conn.execute("DELETE FROM user_starred WHERE slug = ?1", params![slug])?;
        }
        Ok(())
    }

    pub fn set_watched(&self, slug: &str, watching: bool) -> Result<(), CoreError> {
        let conn = self.lock();
        if watching {
            conn.execute(
                "INSERT INTO user_watched (slug) VALUES (?1) ON CONFLICT(slug) DO NOTHING",
                params![slug],
            )?;
        } else {
            conn.execute("DELETE FROM user_watched WHERE slug = ?1", params![slug])?;
        }
        Ok(())
    }

    pub fn repo_details_json(&self, owner: &str, name: &str) -> Result<Option<String>, CoreError> {
        let conn = self.lock();
        Ok(conn
            .query_row(
                "SELECT data_json FROM repository_details_cache
                 WHERE owner = ?1 AND name = ?2 AND expires_at_utc > datetime('now')",
                params![owner, name],
                |row| row.get::<_, String>(0),
            )
            .optional()?)
    }

    /// Every cached trending body, so the language ranking can start from what
    /// the feed itself shows instead of waiting for detail sheets to be opened.
    pub fn all_trending_json(&self) -> Result<Vec<String>, CoreError> {
        let conn = self.lock();
        let mut stmt = conn.prepare("SELECT data_json FROM trending_cache")?;
        let rows = stmt.query_map([], |row| row.get::<_, String>(0))?;
        Ok(rows.collect::<Result<Vec<_>, _>>()?)
    }

    /// Every cached detail payload, expired rows included: the usage ranking is
    /// a record of what was seen, not of what is still fresh.
    pub fn all_details_json(&self) -> Result<Vec<String>, CoreError> {
        let conn = self.lock();
        let mut stmt = conn.prepare("SELECT data_json FROM repository_details_cache")?;
        let rows = stmt.query_map([], |row| row.get::<_, String>(0))?;
        Ok(rows.collect::<Result<Vec<_>, _>>()?)
    }

    pub fn put_repo_details(
        &self,
        owner: &str,
        name: &str,
        data_json: &str,
        ttl_hours: u32,
    ) -> Result<(), CoreError> {
        let conn = self.lock();
        conn.execute(
            "INSERT INTO repository_details_cache (owner, name, data_json, cached_at_utc, expires_at_utc)
             VALUES (?1, ?2, ?3, datetime('now'), datetime('now', ?4))
             ON CONFLICT(owner, name) DO UPDATE SET
                data_json = excluded.data_json,
                cached_at_utc = excluded.cached_at_utc,
                expires_at_utc = excluded.expires_at_utc",
            params![owner, name, data_json, format!("+{ttl_hours} hours")],
        )?;
        Ok(())
    }

    pub fn preferences_json(&self) -> Result<Option<String>, CoreError> {
        let conn = self.lock();
        Ok(conn
            .query_row("SELECT data_json FROM preferences WHERE id = 1", [], |row| {
                row.get::<_, String>(0)
            })
            .optional()?)
    }

    pub fn put_preferences(&self, data_json: &str) -> Result<(), CoreError> {
        let conn = self.lock();
        conn.execute(
            "INSERT INTO preferences (id, data_json, updated_at)
             VALUES (1, ?1, datetime('now'))
             ON CONFLICT(id) DO UPDATE SET
                data_json = excluded.data_json,
                updated_at = excluded.updated_at",
            params![data_json],
        )?;
        Ok(())
    }

    pub fn dismiss(&self, slug: &str) -> Result<(), CoreError> {
        let conn = self.lock();
        conn.execute(
            "INSERT INTO dismissed_repos (slug) VALUES (?1) ON CONFLICT(slug) DO NOTHING",
            params![slug],
        )?;
        Ok(())
    }

    pub fn restore(&self, slug: &str) -> Result<(), CoreError> {
        let conn = self.lock();
        conn.execute("DELETE FROM dismissed_repos WHERE slug = ?1", params![slug])?;
        Ok(())
    }

    pub fn clear_dismissed(&self) -> Result<u64, CoreError> {
        let conn = self.lock();
        Ok(conn.execute("DELETE FROM dismissed_repos", [])? as u64)
    }

    pub fn dismissed_slugs(&self) -> Result<std::collections::HashSet<String>, CoreError> {
        let conn = self.lock();
        let mut statement = conn.prepare("SELECT slug FROM dismissed_repos")?;
        let rows = statement.query_map([], |row| row.get::<_, String>(0))?;

        let mut slugs = std::collections::HashSet::new();
        for slug in rows {
            slugs.insert(slug?);
        }
        Ok(slugs)
    }

    pub fn clear(&self, table: CacheTable) -> Result<u64, CoreError> {
        let conn = self.lock();
        Ok(conn.execute(&format!("DELETE FROM {}", table.as_str()), [])? as u64)
    }

    pub fn stats(&self) -> Result<CacheStats, CoreError> {
        let conn = self.lock();
        let count = |table: &str| -> Result<u64, CoreError> {
            Ok(conn.query_row(&format!("SELECT COUNT(*) FROM {table}"), [], |row| {
                row.get::<_, i64>(0)
            })? as u64)
        };

        let size = std::fs::metadata(&self.path).map(|meta| meta.len()).unwrap_or(0);
        Ok(CacheStats {
            trending_entries: count("trending_cache")?,
            colors_entries: count("colors_cache")?,
            repository_details_entries: count("repository_details_cache")?,
            database_size_bytes: size,
            database_path: self.path.display().to_string(),
        })
    }
}

/// A token row, as stored. The token itself stays encrypted until the vault
/// opens it.
#[derive(Debug, Clone)]
pub struct StoredToken {
    pub account_id: i64,
    pub login: String,
    pub name: Option<String>,
    pub email: Option<String>,
    pub avatar_url: Option<String>,
    pub scopes: Vec<String>,
    pub encrypted_token: String,
    pub expires_at: String,
}

#[derive(Debug, Clone, Copy, uniffi::Enum)]
pub enum CacheTable {
    Trending,
    Colors,
    RepositoryDetails,
}

impl CacheTable {
    fn as_str(self) -> &'static str {
        match self {
            Self::Trending => "trending_cache",
            Self::Colors => "colors_cache",
            Self::RepositoryDetails => "repository_details_cache",
        }
    }
}

/// Best effort: a filesystem without Unix modes, or a read-only directory,
/// must not stop the cache from opening.
#[cfg(unix)]
fn restrict_permissions(path: &Path, mode: u32) {
    use std::os::unix::fs::PermissionsExt;
    if let Err(err) = std::fs::set_permissions(path, std::fs::Permissions::from_mode(mode)) {
        tracing::debug!(path = %path.display(), %err, "could not tighten permissions");
    }
}

#[cfg(not(unix))]
fn restrict_permissions(_path: &Path, _mode: u32) {}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn schema_is_created_and_cache_round_trips() {
        let dir = tempfile::tempdir().unwrap();
        let db = Db::open(&dir.path().join("test.db")).unwrap();

        assert_eq!(db.trending_json("key").unwrap(), None);

        db.put_trending("key", "daily", Some("Rust"), r#"[{"name":"a/b"}]"#, 24)
            .unwrap();
        assert_eq!(
            db.trending_json("key").unwrap().as_deref(),
            Some(r#"[{"name":"a/b"}]"#)
        );

        let stats = db.stats().unwrap();
        assert_eq!(stats.trending_entries, 1);
        assert!(stats.database_size_bytes > 0);

        assert_eq!(db.clear(CacheTable::Trending).unwrap(), 1);
        assert_eq!(db.trending_json("key").unwrap(), None);
    }

    #[test]
    fn expired_entries_are_hidden_but_kept_for_fallback() {
        let dir = tempfile::tempdir().unwrap();
        let db = Db::open(&dir.path().join("test.db")).unwrap();

        db.put_trending("key", "daily", None, "payload", 0).unwrap();
        assert_eq!(db.trending_json("key").unwrap(), None);
        assert_eq!(
            db.trending_json_allow_expired("key").unwrap().as_deref(),
            Some("payload")
        );
    }

    #[test]
    fn dismissed_repositories_are_hidden_until_restored() {
        let dir = tempfile::tempdir().unwrap();
        let db = Db::open(&dir.path().join("test.db")).unwrap();

        db.dismiss("a/b").unwrap();
        db.dismiss("a/b").unwrap();
        assert!(db.dismissed_slugs().unwrap().contains("a/b"));

        db.restore("a/b").unwrap();
        assert!(db.dismissed_slugs().unwrap().is_empty());

        db.dismiss("c/d").unwrap();
        assert_eq!(db.clear_dismissed().unwrap(), 1);
        assert!(db.dismissed_slugs().unwrap().is_empty());
    }

    #[test]
    fn opening_an_existing_database_is_idempotent() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("test.db");
        drop(Db::open(&path).unwrap());
        let reopened = Db::open(&path).unwrap();
        assert_eq!(reopened.stats().unwrap().trending_entries, 0);
    }

    #[cfg(unix)]
    #[test]
    fn the_database_file_is_owner_only() {
        use std::os::unix::fs::PermissionsExt;

        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("private.db");
        let db = Db::open(&path).unwrap();
        let mode = std::fs::metadata(&path).unwrap().permissions().mode() & 0o777;
        assert_eq!(mode, 0o600);
        drop(db);
    }
}
