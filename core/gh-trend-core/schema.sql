-- GitHub-Trend SQLite schema.
CREATE TABLE IF NOT EXISTS trending_cache (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    cache_key TEXT NOT NULL UNIQUE,
    since TEXT NOT NULL,
    language TEXT,
    data_json TEXT NOT NULL,
    cached_at_utc TEXT NOT NULL DEFAULT (datetime('now')),
    expires_at_utc TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_trending_cache_key ON trending_cache(cache_key);
CREATE INDEX IF NOT EXISTS idx_trending_cache_expires ON trending_cache(expires_at_utc);

CREATE TABLE IF NOT EXISTS repository_details_cache (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    owner TEXT NOT NULL,
    name TEXT NOT NULL,
    data_json TEXT NOT NULL,
    etag TEXT,
    cached_at_utc TEXT NOT NULL DEFAULT (datetime('now')),
    expires_at_utc TEXT NOT NULL,
    UNIQUE(owner, name)
);

CREATE INDEX IF NOT EXISTS idx_repo_details_owner ON repository_details_cache(owner, name);
CREATE INDEX IF NOT EXISTS idx_repo_details_expires ON repository_details_cache(expires_at_utc);

CREATE TABLE IF NOT EXISTS colors_cache (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    data_json TEXT NOT NULL,
    cached_at_utc TEXT NOT NULL DEFAULT (datetime('now')),
    expires_at_utc TEXT NOT NULL
);

-- The worldwide language ranking is derived from a 430 KB dataset; only the
-- derived top list is stored so later launches cost nothing.
CREATE TABLE IF NOT EXISTS popularity_cache (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    data_json TEXT NOT NULL,
    cached_at_utc TEXT NOT NULL DEFAULT (datetime('now')),
    expires_at_utc TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS auth_tokens (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    github_account_id INTEGER NOT NULL UNIQUE,
    access_token_encrypted TEXT NOT NULL,
    expires_at TEXT NOT NULL,
    scope_list_json TEXT NOT NULL DEFAULT '[]',
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    revoked_at TEXT,
    login TEXT,
    name TEXT,
    email TEXT,
    avatar_url TEXT
);

CREATE TABLE IF NOT EXISTS user_starred (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    slug TEXT NOT NULL UNIQUE,
    starred_at_utc TEXT NOT NULL DEFAULT (datetime('now'))
);

CREATE TABLE IF NOT EXISTS user_watched (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    slug TEXT NOT NULL UNIQUE,
    watched_at_utc TEXT NOT NULL DEFAULT (datetime('now'))
);

CREATE TABLE IF NOT EXISTS dismissed_repos (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    slug TEXT NOT NULL UNIQUE,
    dismissed_at_utc TEXT NOT NULL DEFAULT (datetime('now'))
);

CREATE INDEX IF NOT EXISTS idx_dismissed_slug ON dismissed_repos(slug);

CREATE TABLE IF NOT EXISTS preferences (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    data_json TEXT NOT NULL,
    updated_at TEXT NOT NULL DEFAULT (datetime('now'))
);
