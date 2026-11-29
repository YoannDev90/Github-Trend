use std::path::{Path, PathBuf};

use serde::Deserialize;
use serde_json::Value;

use crate::error::CoreError;

const DEFAULT_CONFIG: &str = include_str!("../default-config.json");

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Config {
    pub github: GithubSection,
    pub trending: TrendingSection,
    pub app: AppSection,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct GithubSection {
    pub trending_url: String,
    pub colors_url: String,
    /// Push-event counts per language per quarter (the githut dataset): the
    /// closest thing to a worldwide popularity ranking that needs no token.
    pub popularity_url: String,
    pub open_graph_banner_url: String,
    pub api_base_url: String,
    pub user_agent: String,
    pub api_accept: String,
    pub api_version: String,
    pub client_id: String,
    pub device_code_endpoint: String,
    pub access_token_endpoint: String,
    pub graph_ql_endpoint: String,
    pub scope_public: String,
    pub scope_private: String,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TrendingSection {
    pub trending_cache_ttl_hours: u32,
    pub colors_cache_ttl_hours: u32,
    pub popularity_cache_ttl_hours: u32,
    pub repository_details_cache_ttl_hours: u32,
    pub max_retries: u32,
    pub base_backoff_milliseconds: u64,
    pub request_timeout_seconds: u64,
    pub connect_timeout_seconds: u64,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AppSection {
    pub database_file_name: String,
    pub log_directory_name: String,
    pub log_file_prefix: String,
}

impl Default for Config {
    fn default() -> Self {
        serde_json::from_str(DEFAULT_CONFIG).expect("embedded default-config.json is valid")
    }
}

impl Config {
    /// Loads `config.json` from `data_dir` on top of the embedded defaults, so an
    /// existing deployment can override only the keys it cares about.
    pub fn load(data_dir: &Path) -> Result<Self, CoreError> {
        let path = data_dir.join("config.json");
        if !path.exists() {
            return Ok(Self::default());
        }

        let overlay: Value =
            serde_json::from_str(&std::fs::read_to_string(&path)?).map_err(|err| {
                CoreError::Config {
                    detail: format!("{}: {err}", path.display()),
                }
            })?;

        let mut merged: Value =
            serde_json::from_str(DEFAULT_CONFIG).expect("embedded default-config.json is valid");
        merge_json(&mut merged, overlay);

        serde_json::from_value(merged).map_err(|err| CoreError::Config {
            detail: format!("{}: {err}", path.display()),
        })
    }

    pub fn database_path(&self, data_dir: &Path) -> PathBuf {
        data_dir.join(&self.app.database_file_name)
    }

    pub fn log_directory(&self, data_dir: &Path) -> PathBuf {
        data_dir.join(&self.app.log_directory_name)
    }
}

fn merge_json(base: &mut Value, overlay: Value) {
    match (base, overlay) {
        (Value::Object(base_map), Value::Object(overlay_map)) => {
            for (key, value) in overlay_map {
                match base_map.get_mut(&key) {
                    Some(slot) => merge_json(slot, value),
                    None => {
                        base_map.insert(key, value);
                    }
                }
            }
        }
        (base_slot, overlay_value) => *base_slot = overlay_value,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn embedded_defaults_are_complete() {
        let config = Config::default();
        assert!(config.github.trending_url.starts_with("https://"));
        assert!(config.github.client_id.starts_with("Ov"));
        assert_eq!(config.trending.trending_cache_ttl_hours, 24);
    }

    #[test]
    fn partial_override_keeps_other_defaults() {
        let dir = tempfile::tempdir().unwrap();
        std::fs::write(
            dir.path().join("config.json"),
            r#"{ "trending": { "trendingCacheTtlHours": 6 } }"#,
        )
        .unwrap();

        let config = Config::load(dir.path()).unwrap();
        assert_eq!(config.trending.trending_cache_ttl_hours, 6);
        assert_eq!(config.trending.colors_cache_ttl_hours, 24);
        assert!(config.github.trending_url.starts_with("https://"));
    }
}
