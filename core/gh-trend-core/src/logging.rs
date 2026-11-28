use std::path::Path;
use std::sync::OnceLock;

use tracing_appender::non_blocking::WorkerGuard;
use tracing_subscriber::layer::SubscriberExt;
use tracing_subscriber::EnvFilter;

use crate::error::CoreError;

static GUARD: OnceLock<WorkerGuard> = OnceLock::new();

/// Installs a daily-rotating file log plus stderr. Safe to call more than once;
/// the first successful call wins.
pub fn init(log_dir: &Path, file_prefix: &str) -> Result<(), CoreError> {
    if GUARD.get().is_some() {
        return Ok(());
    }

    std::fs::create_dir_all(log_dir)?;

    let appender = tracing_appender::rolling::Builder::new()
        .rotation(tracing_appender::rolling::Rotation::DAILY)
        .filename_prefix(file_prefix)
        .filename_suffix("log")
        .build(log_dir)
        .map_err(|err| CoreError::Config {
            detail: format!("cannot open log directory {}: {err}", log_dir.display()),
        })?;

    let (writer, guard) = tracing_appender::non_blocking(appender);

    let filter = EnvFilter::try_from_env("GH_TREND_LOG")
        .unwrap_or_else(|_| EnvFilter::new("info,gh_trend_core=debug"));

    let file_layer = tracing_subscriber::fmt::layer()
        .with_writer(writer)
        .with_ansi(false)
        .with_target(true);
    let stderr_layer = tracing_subscriber::fmt::layer().with_writer(std::io::stderr);

    let subscriber = tracing_subscriber::registry()
        .with(filter)
        .with(file_layer)
        .with(stderr_layer);

    if tracing::subscriber::set_global_default(subscriber).is_ok() {
        let _ = GUARD.set(guard);
    }

    tracing::info!(directory = %log_dir.display(), "core logging initialised");
    Ok(())
}
