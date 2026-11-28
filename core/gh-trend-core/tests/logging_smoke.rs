//! One process, one global subscriber: this lives in its own test binary so it
//! can install the logger against a temporary directory without racing the
//! unit tests.

use std::time::Duration;

use gh_trend_core::{GhTrendCore, Preferences};

#[test]
fn the_core_writes_a_log_a_user_can_send_us() {
    let dir = tempfile::tempdir().unwrap();
    let core = GhTrendCore::new(dir.path().display().to_string()).unwrap();

    core.dismiss_repo("owner/repo".to_string()).unwrap();
    let saved = core
        .save_preferences(Preferences {
            log_level: "debug".into(),
            ..Preferences::default()
        })
        .unwrap();
    assert_eq!(saved.log_level, "debug");

    // The file writer is non-blocking: give the worker a moment to drain.
    std::thread::sleep(Duration::from_millis(400));

    let tail = core.log_tail(500);
    assert!(
        tail.contains("starting gh-trend-core"),
        "startup banner missing:\n{tail}"
    );
    assert!(tail.contains("repository hidden"), "action not logged:\n{tail}");
    assert!(
        tail.contains("preferences saved"),
        "preference save not logged:\n{tail}"
    );
    assert!(
        tail.contains("logLevel"),
        "the changed field should be named:\n{tail}"
    );
    assert!(!core.log_file().is_empty(), "the log path should be reported");

    // A level the core does not know is repaired, never kept, and changing it
    // never disturbs the rest of the API.
    for level in ["error", "warn", "info", "debug", "trace", "nonsense"] {
        let saved = core
            .save_preferences(Preferences {
                log_level: level.to_string(),
                ..Preferences::default()
            })
            .unwrap();
        // A level the core does not know is repaired, never kept.
        assert!(
            ["error", "warn", "info", "debug", "trace"].contains(&saved.log_level.as_str()),
            "{level} was stored verbatim"
        );
    }

    // And the cache still answers after all that.
    let stats = core.cache_stats().unwrap();
    assert_eq!(stats.trending_entries, 0);
}
