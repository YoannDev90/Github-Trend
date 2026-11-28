use serde::{Deserialize, Deserializer};

/// `CoreError` is the single error type that crosses the FFI boundary.
/// UniFFI turns each variant into a Kotlin subclass of `CoreException`.
#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum CoreError {
    #[error("network error: {detail}")]
    Network { detail: String },

    #[error("HTTP {status}: {detail}")]
    Http { status: u16, detail: String },

    #[error("database error: {detail}")]
    Database { detail: String },

    #[error("invalid response: {detail}")]
    Parse { detail: String },

    #[error("invalid configuration: {detail}")]
    Config { detail: String },

    #[error("crypto error: {detail}")]
    Crypto { detail: String },

    #[error("GitHub API error: {detail}")]
    GraphQl { detail: String },

    #[error("GitHub sign-in failed: {detail}")]
    Auth { detail: String },

    #[error("not signed in")]
    NotSignedIn,
}

impl CoreError {
    pub fn network(err: impl std::fmt::Display) -> Self {
        Self::Network {
            detail: err.to_string(),
        }
    }

    pub fn parse(err: impl std::fmt::Display) -> Self {
        Self::Parse {
            detail: err.to_string(),
        }
    }
}

impl From<rusqlite::Error> for CoreError {
    fn from(err: rusqlite::Error) -> Self {
        Self::Database {
            detail: err.to_string(),
        }
    }
}

impl From<reqwest::Error> for CoreError {
    fn from(err: reqwest::Error) -> Self {
        if let Some(status) = err.status() {
            Self::Http {
                status: status.as_u16(),
                detail: err.to_string(),
            }
        } else {
            Self::network(err)
        }
    }
}

impl From<serde_json::Error> for CoreError {
    fn from(err: serde_json::Error) -> Self {
        Self::Parse {
            detail: err.to_string(),
        }
    }
}

impl From<std::io::Error> for CoreError {
    fn from(err: std::io::Error) -> Self {
        Self::Config {
            detail: err.to_string(),
        }
    }
}

/// Counts arrive as strings from the upstream scraper ("46253") but we accept
/// numbers too, since the endpoint is third-party and has changed shape before.
pub(crate) fn de_count<'de, D>(deserializer: D) -> Result<u64, D::Error>
where
    D: Deserializer<'de>,
{
    #[derive(Deserialize)]
    #[serde(untagged)]
    enum Count {
        Number(f64),
        Text(String),
        Absent,
    }

    Ok(match Count::deserialize(deserializer)? {
        Count::Number(n) if n.is_finite() && n > 0.0 => n as u64,
        Count::Number(_) => 0,
        Count::Text(text) => text
            .chars()
            .filter(|c| c.is_ascii_digit())
            .collect::<String>()
            .parse()
            .unwrap_or(0),
        Count::Absent => 0,
    })
}
