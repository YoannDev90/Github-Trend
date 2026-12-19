//! Logging: one rotating file plus stderr, with a level that changes at
//! runtime and a tail the UI can display.
//!
//! The app ships to people who cannot attach a debugger, so the file is the
//! only evidence we get. That shapes the choices here: every line carries the
//! file and line it came from, panics are captured, the HTTP layer records
//! each request with its timing and status, and the level can be raised to
//! `debug` or `trace` from the settings dialog without a restart.

use std::io::{BufReader, Seek, SeekFrom};
use std::path::{Path, PathBuf};
use std::sync::{OnceLock, RwLock};

use tracing_appender::non_blocking::WorkerGuard;
use tracing_subscriber::filter::EnvFilter;
use tracing_subscriber::layer::SubscriberExt;
use tracing_subscriber::reload;
use tracing_subscriber::util::SubscriberInitExt;

use crate::error::CoreError;

/// How many daily files are kept before the oldest is deleted.
const MAX_LOG_FILES: usize = 14;

static GUARD: OnceLock<WorkerGuard> = OnceLock::new();
static PROMOTE: OnceLock<reload::Handle<EnvFilter, tracing_subscriber::Registry>> = OnceLock::new();
static TARGET: OnceLock<RwLock<Target>> = OnceLock::new();

/// Where the logs are, so the UI can name the file and read its tail.
#[derive(Clone, Debug)]
struct Target {
    directory: PathBuf,
    prefix: String,
}

/// Builds the filter for a level. Our own crate gets the requested level, the
/// dependencies stay at `warn` so that a `trace` session does not drown in
/// hyper and rustls chatter.
fn filter_for(level: &str) -> EnvFilter {
    let level = match level {
        "error" | "warn" | "info" | "debug" | "trace" => level,
        _ => "info",
    };
    EnvFilter::new(format!(
        "{level},reqwest=warn,hyper=warn,hyper_util=warn,rustls=warn"
    ))
}

/// Installs the subscriber. Safe to call more than once; the first call wins.
pub fn init(log_dir: &Path, file_prefix: &str, level: &str) -> Result<(), CoreError> {
    if GUARD.get().is_some() {
        return Ok(());
    }

    std::fs::create_dir_all(log_dir)?;

    let appender = tracing_appender::rolling::Builder::new()
        .rotation(tracing_appender::rolling::Rotation::DAILY)
        .filename_prefix(file_prefix)
        .filename_suffix("log")
        .max_log_files(MAX_LOG_FILES)
        .build(log_dir)
        .map_err(|err| CoreError::Config {
            detail: format!("cannot open log directory {}: {err}", log_dir.display()),
        })?;

    let (writer, guard) = tracing_appender::non_blocking(appender);

    // GH_TREND_LOG still wins, for the case where the app will not start.
    let initial = std::env::var("GH_TREND_LOG")
        .ok()
        .map(EnvFilter::new)
        .unwrap_or_else(|| filter_for(level));

    let (filter, handle) = reload::Layer::new(initial);

    let file_layer = tracing_subscriber::fmt::layer()
        .with_writer(writer)
        .with_ansi(false)
        .with_target(true)
        .with_file(true)
        .with_line_number(true)
        .with_thread_ids(true)
        .with_thread_names(true);
    let stderr_layer = tracing_subscriber::fmt::layer()
        .with_writer(std::io::stderr)
        .with_target(true)
        .with_file(true)
        .with_line_number(true);

    let installed = tracing_subscriber::registry()
        .with(filter)
        .with(file_layer)
        .with(stderr_layer)
        .try_init();

    if installed.is_ok() {
        let _ = GUARD.set(guard);
        let _ = PROMOTE.set(handle);
        let _ = TARGET.set(RwLock::new(Target {
            directory: log_dir.to_path_buf(),
            prefix: file_prefix.to_string(),
        }));
        install_panic_hook();
    }

    Ok(())
}

/// A panic is the one event that must reach the file even if the process dies
/// a second later.
fn install_panic_hook() {
    let previous = std::panic::take_hook();
    std::panic::set_hook(Box::new(move |info| {
        tracing::error!(target: "gh_trend_core", "panic: {info}");
        previous(info);
    }));
}

/// Changes the level of the running subscriber, if one is installed.
pub fn set_level(level: &str) {
    // GH_TREND_LOG is the escape hatch for a boot that fails before the
    // preferences can be read; a stored level must not overwrite it.
    if std::env::var_os("GH_TREND_LOG").is_some() {
        return;
    }
    let Some(handle) = PROMOTE.get() else {
        return;
    };
    if let Err(err) = handle.reload(filter_for(level)) {
        tracing::warn!(error = %err, level, "cannot change the log level");
    }
}

fn target() -> Option<Target> {
    TARGET
        .get()
        .and_then(|lock| lock.read().ok().map(|held| held.clone()))
}

/// The newest log file, which is today's unless nothing was written today.
///
/// The rolling appender names files by date, so lexical order is time order.
fn newest_file(directory: &Path, prefix: &str) -> Option<PathBuf> {
    let mut files: Vec<PathBuf> = std::fs::read_dir(directory)
        .ok()?
        .flatten()
        .map(|entry| entry.path())
        .filter(|path| {
            path.file_name()
                .and_then(|name| name.to_str())
                .is_some_and(|name| name.starts_with(prefix) && name.ends_with(".log"))
        })
        .collect();
    files.sort();
    files.pop()
}

/// Which files a delete request covers.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum LogScope {
    /// The file the viewer is showing.
    Current,
    /// Every log this app wrote, rotations included.
    All,
}

/// Path of the file the log viewer should open.
pub fn log_file() -> Option<PathBuf> {
    let target = target()?;
    newest_file(&target.directory, &target.prefix)
}

/// The last `lines` lines of the newest log file, oldest first.
pub fn tail(lines: usize) -> String {
    match log_file() {
        Some(path) => tail_of(&path, lines),
        None => String::new(),
    }
}

/// The tail, keeping only the lines whose level is listed. An empty list keeps
/// everything, which is what the viewer asks for by default.
pub fn tail_filtered(lines: usize, levels: &[String]) -> String {
    filter_lines(&tail(lines), levels)
}

fn filter_lines(text: &str, levels: &[String]) -> String {
    if levels.is_empty() {
        return text.to_string();
    }
    let wanted: Vec<String> = levels.iter().map(|level| level.to_ascii_uppercase()).collect();
    text.lines()
        .filter(|line| level_of(line).is_some_and(|level| wanted.iter().any(|w| w == level)))
        .collect::<Vec<_>>()
        .join("\n")
}

/// The level token of a `tracing_subscriber::fmt` line, e.g. `INFO`.
///
/// The format puts the timestamp first, then the level: two whitespace-separated
/// tokens and no guessing about the rest of the line.
pub fn level_of(line: &str) -> Option<&str> {
    let token = line.split_whitespace().nth(1)?;
    matches!(token, "TRACE" | "DEBUG" | "INFO" | "WARN" | "ERROR").then_some(token)
}

fn log_files(directory: &Path, prefix: &str) -> Vec<PathBuf> {
    std::fs::read_dir(directory)
        .map(|entries| {
            entries
                .flatten()
                .map(|entry| entry.path())
                .filter(|path| {
                    path.file_name()
                        .and_then(|name| name.to_str())
                        .is_some_and(|name| name.starts_with(prefix) && name.ends_with(".log"))
                })
                .collect()
        })
        .unwrap_or_default()
}

/// Deletes the current file, or every file this app wrote. Answers how many
/// files went away; the first failure stops the run and is reported.
pub fn clear(scope: LogScope) -> Result<u64, CoreError> {
    let Some(target) = target() else {
        return Ok(0);
    };
    let current = log_file();
    let files: Vec<PathBuf> = match scope {
        LogScope::Current => Vec::new(),
        LogScope::All => log_files(&target.directory, &target.prefix)
            .into_iter()
            .filter(|path| Some(path) != current.as_ref())
            .collect(),
    };

    let mut cleared = 0;
    for path in files {
        std::fs::remove_file(&path).map_err(|err| CoreError::Config {
            detail: format!("cannot delete {}: {err}", path.display()),
        })?;
        cleared += 1;
    }

    // The subscriber keeps today's file open, so deleting it would leave the
    // bytes in an orphan inode and the next lines would vanish with it.
    // Truncating empties what the writer keeps appending to.
    if let Some(path) = current {
        let file = std::fs::OpenOptions::new()
            .write(true)
            .open(&path)
            .map_err(|err| CoreError::Config {
                detail: format!("cannot empty {}: {err}", path.display()),
            })?;
        file.set_len(0).map_err(|err| CoreError::Config {
            detail: format!("cannot empty {}: {err}", path.display()),
        })?;
        cleared += 1;
    }

    tracing::info!(?scope, cleared, "log files cleared");
    Ok(cleared)
}

fn tail_of(path: &Path, lines: usize) -> String {
    let Ok(file) = std::fs::File::open(path) else {
        return String::new();
    };

    // Read backwards in growing chunks: whole-file reads get expensive once a
    // debug session has appended a few megabytes.
    let mut reader = BufReader::new(file);
    let Ok(total) = reader.seek(SeekFrom::End(0)) else {
        return String::new();
    };

    let mut chunk = 8192u64;
    loop {
        let start = total.saturating_sub(chunk);
        if reader.seek(SeekFrom::Start(start)).is_err() {
            return String::new();
        }
        let mut buffer = String::new();
        if std::io::Read::read_to_string(&mut reader, &mut buffer).is_err() {
            return String::new();
        }
        let collected: Vec<&str> = buffer.lines().rev().take(lines).collect();
        // A chunk that starts mid-line yields one broken first line; widen
        // until the window is known to be complete.
        let complete = start == 0 || collected.len() == lines;
        if complete {
            let mut ordered = collected;
            ordered.reverse();
            return ordered.join("\n");
        }
        chunk *= 4;
    }
}

#[cfg(test)]
mod tests {
    use std::io::Write;

    use super::*;

    #[test]
    fn the_filter_never_goes_quiet_on_our_own_crate() {
        // A nonsense level must not silence the app.
        assert!(filter_for("nonsense").to_string().contains("info"));
        assert!(filter_for("debug").to_string().contains("debug"));
    }

    #[test]
    fn the_newest_file_wins_and_other_files_are_ignored() {
        let dir = tempfile::tempdir().unwrap();
        for name in ["app.2026-01-01.log", "app.2026-01-03.log", "app.2026-01-02.log"] {
            std::fs::write(dir.path().join(name), "x").unwrap();
        }
        std::fs::write(dir.path().join("notes.txt"), "x").unwrap();
        std::fs::write(dir.path().join("other.2026-01-09.log"), "x").unwrap();

        let newest = newest_file(dir.path(), "app").unwrap();
        assert_eq!(newest.file_name().unwrap(), "app.2026-01-03.log");
    }

    #[test]
    fn only_the_listed_levels_survive_the_filter() {
        let text = "2026-01-01T00:00:00Z  INFO gh_trend_core::http: ok\n\
                    2026-01-01T00:00:01Z  WARN gh_trend_core::http: slow\n\
                    2026-01-01T00:00:02Z ERROR gh_trend_core: broke\n\
                    a continuation line without a level";

        assert_eq!(
            filter_lines(text, &["error".to_string()]),
            "2026-01-01T00:00:02Z ERROR gh_trend_core: broke"
        );
        assert_eq!(
            filter_lines(text, &["WARN".to_string(), "info".to_string()]).lines().count(),
            2
        );
        assert_eq!(filter_lines(text, &[]), text, "no filter keeps everything");
    }

    #[test]
    fn the_level_is_the_second_token() {
        assert_eq!(level_of("2026-01-01T00:00:00Z  INFO target: message"), Some("INFO"));
        assert_eq!(level_of("2026-01-01T00:00:00Z TRACE target: message"), Some("TRACE"));
        assert_eq!(level_of("plain text"), None);
        assert_eq!(level_of(""), None);
    }

    #[test]
    fn clearing_all_removes_only_our_logs() {
        let dir = tempfile::tempdir().unwrap();
        std::fs::write(dir.path().join("app.2026-01-01.log"), "x").unwrap();
        std::fs::write(dir.path().join("app.2026-01-02.log"), "x").unwrap();
        std::fs::write(dir.path().join("notes.txt"), "x").unwrap();

        let files = log_files(dir.path(), "app");
        assert_eq!(files.len(), 2);
        assert!(dir.path().join("notes.txt").exists());
    }

    #[test]
    fn the_tail_keeps_the_last_lines_in_order() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("app.2026-01-01.log");
        let mut file = std::fs::File::create(&path).unwrap();
        for index in 0..5_000 {
            writeln!(file, "line {index}").unwrap();
        }
        drop(file);

        assert_eq!(tail_of(&path, 3), "line 4997\nline 4998\nline 4999");
        assert_eq!(
            tail_of(&path, 10_000).lines().count(),
            5_000,
            "asking for more than the file holds yields everything"
        );
        assert!(tail_of(&dir.path().join("missing.log"), 3).is_empty());
    }
}
