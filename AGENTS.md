# Working notes

## Shape

- `core/gh-trend-core` — Rust core, UniFFI 0.33. Everything that touches SQLite,
  HTTP, the keyring and the log lives here. Kotlin never opens a file.
- `composeApp` — Compose Multiplatform UI (desktop + Android share `commonMain`).
  `composeApp/src/commonMain/kotlin/dev/yoann/githubtrend/core/gh_trend_core.kt`
  is generated; never edit it by hand.
- Bindings: `make bindings` (builds the `cdylib`, then runs `uniffi-bindgen
  generate --library target/debug/libgh_trend_core.so --language kotlin`).
- Legacy .NET app is recoverable at `f471a95^`; the trending endpoint
  `https://githubtrending.lessx.xyz/trending` must stay unchanged.

## Build and test

```sh
export PATH=$HOME/.cargo/bin:$PATH
export JAVA_HOME=$HOME/tools/jdk-21.0.13.1+2
export ANDROID_HOME=$HOME/tools/android-sdk

cargo test --manifest-path core/gh-trend-core/Cargo.toml   # 52 unit + 1 smoke
./gradlew :composeApp:desktopTest                          # Kotlin tests
./gradlew :composeApp:compileDebugKotlinAndroid
```

## Verifying the UI without waiting for CI

The preview workflow takes ~15 minutes per run, so calibrate clicks locally
first. `xvfb`, `xdotool`, `imagemagick` and `sqlite3` install with apt once
`apt-get update` has run.

```sh
Xvfb :99 -screen 0 1440x960x24 &
export DISPLAY=:99 XDG_DATA_HOME=/tmp/loc
./composeApp/build/compose/binaries/main/app/GithubTrend/bin/GithubTrend &
sleep 22
xdotool mousemove 1255 94 click 1        # the settings gear
xdotool mousemove 720 600 click --repeat 6 5   # wheel-scroll the dialog
import -window root /tmp/x.png
```

Gotchas learned the hard way:

- `createDistributable` can report up-to-date while the packaged
  `lib/app/resources/libgh_trend_core.so` is stale. `rm -rf
  composeApp/build/compose/binaries` before re-packaging when Rust changed.
- The supply image can change between sessions: check `which cargo java` first
  and reinstall what vanished (`apt-get install -y openjdk-21-jdk-headless xvfb
  xdotool imagemagick sqlite3`, plus `rustup-init` for Rust — Debian's rustc
  1.85 is too old for the locked dependencies).
- Coordinates, window 1240x830 inside a 1440x960 screen: gear at (1255, 94),
  "Edit theme…" at (160, 268), "View the log" at (727, 353). Settings is a full
  page now, so nothing needs scrolling to be captured.
- The trending endpoint occasionally answers with an empty array; the core logs
  that at warn. An empty screen with `count=0` at info was a silent failure
  before.

## Logging

- `logging::init(log_dir, prefix, level)` installs a daily-rotating file layer
  plus stderr. The level is reloadable, so `save_preferences` retunes a running
  app.
- Levels matter: lifecycle events at `info`, per-request HTTP at `debug`,
  failures and retries at `warn`. A batch of enrichment produces two dozen
  requests, and putting those at `info` buried the three lines that matter.
- `GH_TREND_LOG` overrides the stored level for the case where the app will not
  start.
- `tests/logging_smoke.rs` owns its own process because the subscriber is a
  global; keep it to one core instance per test binary.
