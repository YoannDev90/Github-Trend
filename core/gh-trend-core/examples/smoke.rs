//! End-to-end smoke test against the real services.
//!
//! `cargo run --example smoke -- /tmp/gh-trend-smoke`

use gh_trend_core::GhTrendCore;

fn main() -> Result<(), Box<dyn std::error::Error>> {
    let dir = std::env::args()
        .nth(1)
        .unwrap_or_else(|| "/tmp/gh-trend-smoke".to_string());

    let core = GhTrendCore::new(dir.clone())?;
    println!("core {} · db {}", core.info().version, core.info().database_path);

    let result = core.fetch_trending(Some("daily".into()), Some("rust".into()), true)?;
    println!("{:?} -> {} repositories", result.source, result.repos.len());

    for repo in result.repos.iter().take(5) {
        println!(
            "{:<40} stars:{:<8} +{:<5} {:<10} {}",
            repo.full_name,
            repo.stars,
            repo.stars_gained,
            repo.language.as_deref().unwrap_or("-"),
            repo.banner_url.as_deref().unwrap_or("-"),
        );
        if let Some(author) = repo.builders.first() {
            println!("    first builder: {} {}", author.login, author.avatar_url);
        }
    }

    let colors = core.language_colors(false)?;
    let rust = colors.iter().find(|c| c.language == "Rust");
    println!("{} language colors, Rust = {:?}", colors.len(), rust.map(|c| &c.color));
    println!("cache: {:?}", core.cache_stats()?);
    Ok(())
}
