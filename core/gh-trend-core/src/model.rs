use serde::Deserialize;

use crate::config::Config;
use crate::error::de_count;
use crate::text;

/// Big enough for the 22 dp avatars of the feed on a 3x screen.
const AVATAR_PIXELS: u32 = 160;

/// A trending repository, as seen by the UI. Values are already normalised:
/// counts are numbers, URLs are unescaped, the banner URL is derived.
#[derive(Debug, Clone, uniffi::Record)]
pub struct TrendingRepo {
    /// `owner/repo`
    pub full_name: String,
    pub owner: String,
    pub repo_name: String,
    pub repository_url: String,
    pub description: Option<String>,
    pub language: Option<String>,
    pub stars: u64,
    pub forks: u64,
    /// Stars gained in the selected period, parsed from `"1,608 stars today"`.
    pub stars_gained: u64,
    /// Raw upstream label, kept for display when `stars_gained` is 0.
    pub stars_gained_label: Option<String>,
    pub banner_url: Option<String>,
    pub builders: Vec<Builder>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct Builder {
    pub login: String,
    pub profile_url: String,
    pub avatar_url: String,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct LanguageColor {
    pub language: String,
    pub color: String,
}

impl TrendingRepo {
    pub fn from_raw(raw: RawRepo, config: &Config) -> Option<Self> {
        let full_name = raw.name.trim().to_string();
        if full_name.is_empty() {
            return None;
        }

        let (owner, repo_name) = full_name
            .split_once('/')
            .map(|(owner, repo)| (owner.to_string(), repo.to_string()))
            .unwrap_or_else(|| (String::new(), full_name.clone()));

        let repository_url = raw
            .repository
            .filter(|url| !url.trim().is_empty())
            .map(|url| text::html_unescape(url.trim()))
            .unwrap_or_else(|| format!("https://github.com/{full_name}"));

        let banner_url = (!owner.is_empty()).then(|| {
            config
                .github
                .open_graph_banner_url
                .replace("{owner}", &owner)
                .replace("{name}", &repo_name)
        });

        let stars_gained_label = raw
            .increased
            .as_deref()
            .map(str::trim)
            .filter(|label| !label.is_empty())
            .map(str::to_string);
        let stars_gained = stars_gained_label
            .as_deref()
            .map(text::leading_number)
            .unwrap_or(0);

        Some(Self {
            full_name,
            owner,
            repo_name,
            repository_url,
            description: raw
                .description
                .map(|text| html_unescape_text(&text))
                .filter(|text| !text.is_empty()),
            language: raw.language.filter(|language| !language.trim().is_empty()),
            stars: raw.stars,
            forks: raw.forks,
            stars_gained,
            stars_gained_label,
            banner_url,
            builders: raw
                .builders
                .into_iter()
                .filter(|builder| !builder.profile.trim().is_empty())
                .map(|builder| {
                    let profile_url = text::html_unescape(builder.profile.trim());
                    Builder {
                        login: text::slug_of(&profile_url),
                        avatar_url: text::avatar_url(&builder.avatar, AVATAR_PIXELS),
                        profile_url,
                    }
                })
                .collect(),
        })
    }
}

fn html_unescape_text(input: &str) -> String {
    text::html_unescape(input).trim().to_string()
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RawRepo {
    #[serde(default)]
    pub builders: Vec<RawBuilder>,
    #[serde(default)]
    pub repository: Option<String>,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub description: Option<String>,
    #[serde(default)]
    pub language: Option<String>,
    #[serde(default, deserialize_with = "de_count")]
    pub stars: u64,
    #[serde(default, deserialize_with = "de_count")]
    pub forks: u64,
    #[serde(default)]
    pub increased: Option<String>,
}

#[derive(Debug, Clone, Deserialize)]
pub struct RawBuilder {
    #[serde(default)]
    pub profile: String,
    #[serde(default)]
    pub avatar: String,
}

pub fn parse_trending(json: &str, config: &Config) -> Result<Vec<TrendingRepo>, crate::error::CoreError> {
    let raw: Vec<RawRepo> = serde_json::from_str(json)?;
    Ok(raw
        .into_iter()
        .filter_map(|repo| TrendingRepo::from_raw(repo, config))
        .collect())
}

#[cfg(test)]
mod tests {
    use super::*;

    const FIXTURE: &str = r#"
    [
      {
        "builders": [
          { "profile": "https://github.com/urmauur", "avatar": "https://avatars.githubusercontent.com/u/10354610?s=40&amp;v=4" }
        ],
        "repository": "https://github.com/janhq/jan",
        "name": "janhq/jan",
        "description": "Jan is an open source alternative to ChatGPT.  ",
        "language": "Rust",
        "stars": "46253",
        "forks": "3287",
        "increased": "1,608 stars today"
      },
      {
        "builders": [],
        "name": "",
        "stars": 12,
        "forks": 1
      }
    ]
    "#;

    #[test]
    fn normalises_a_trending_payload() {
        let config = Config::default();
        let repos = parse_trending(FIXTURE, &config).unwrap();

        assert_eq!(repos.len(), 1, "empty entries are dropped");
        let repo = &repos[0];
        assert_eq!(repo.full_name, "janhq/jan");
        assert_eq!(repo.owner, "janhq");
        assert_eq!(repo.repo_name, "jan");
        assert_eq!(repo.stars, 46_253);
        assert_eq!(repo.forks, 3_287);
        assert_eq!(repo.stars_gained, 1_608);
        assert_eq!(repo.description.as_deref(), Some("Jan is an open source alternative to ChatGPT."));
        assert_eq!(
            repo.banner_url.as_deref(),
            Some("https://opengraph.githubassets.com/1/janhq/jan")
        );
        assert_eq!(repo.builders[0].login, "urmauur");
        assert_eq!(
            repo.builders[0].avatar_url,
            "https://avatars.githubusercontent.com/u/10354610?s=160&v=4"
        );
    }
}
