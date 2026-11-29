//! Core engine for GitHub Trend.
//!
//! Owns everything that is not UI: HTTP access to the trending feed and the
//! colours catalog, the SQLite cache, retries, logging. Exposed to Kotlin
//! through UniFFI (`dev.yoann.githubtrend.core`).

uniffi::setup_scaffolding!();

mod actions;
mod auth;
mod client;
mod config;
mod db;
mod facts;
mod error;
mod graphql;
mod http;
mod languages;
mod lists;
mod logging;
mod model;
mod popularity;
mod prefs;
mod text;
mod trending;
mod vault;

pub use client::{CoreInfo, GhTrendCore};
pub use db::{CacheStats, CacheTable};
pub use facts::{LanguageShare, RepoFacts};
pub use languages::LanguageStat;
pub use logging::LogScope;
pub use popularity::LanguageRank;
pub use error::CoreError;
pub use auth::{AuthSession, DeviceCode};
pub use model::{Builder, LanguageColor, TrendingRepo};
pub use prefs::Preferences;
pub use actions::RepoActionState;
pub use lists::{RepoListMembership, StarList};
pub use trending::{DataSource, TrendingResult};

/// Convenience re-exports for the Kotlin bindings generator.
pub use config::Config;
