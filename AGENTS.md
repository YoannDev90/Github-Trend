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

cargo test --manifest-path core/gh-trend-core/Cargo.toml   # 82 unit + 1 smoke
./gradlew :composeApp:desktopTest                          # Kotlin tests
./gradlew :composeApp:compileDebugKotlinAndroid
```

## Releasing

The build lives in `.github/workflows/package.yml`, called by both
`preview.yml` (pre-release under `preview-N` and a rolling `preview` tag) and
`release.yml` (`v<version>`, published as latest). Bump
`[workspace.package] version` in `core/Cargo.toml` first: `release.yml`
refuses to run when the input and that line disagree, because the version
names the APK, the .deb and the window title.

```sh
gh workflow run release.yml --ref <branch> -f version=3.0.0 -f draft=false
```

The APK is signed with the release keystore only when `KEYSTORE_BASE64`,
`KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD` are repository secrets.
Without them the run warns and falls back to the debug key, which the release
notes then disclose. `install.sh` picks the newest release carrying an APK, so
a release without one silently falls back to an older tag.

## Verifying the UI without waiting for CI

The preview workflow takes ~15 minutes per run, so calibrate clicks locally
first. `xvfb`, `xdotool`, `imagemagick` and `sqlite3` install with apt once
`apt-get update` has run.

```sh
Xvfb :99 -screen 0 1440x960x24 &
export DISPLAY=:99 XDG_DATA_HOME=/tmp/loc
./composeApp/build/compose/binaries/main/app/GithubTrend/bin/GithubTrend --log &
sleep 22
import -window root /tmp/x.png
```

The desktop binary opens the feed, settings, the theme editor or the log
directly: `--settings`, `--theme`, `--log`. Use those instead of clicking the
gear, whose position moves with the header (the hidden-repos pill makes the row
taller).

Gotchas learned the hard way:

- `createDistributable` can report up-to-date while the packaged
  `lib/app/resources/libgh_trend_core.so` is stale. `rm -rf
  composeApp/build/compose/binaries` before re-packaging when Rust changed.
- The supply image can change between sessions: check `which cargo java` first
  and reinstall what vanished (`apt-get install -y openjdk-21-jdk-headless xvfb
  xdotool imagemagick sqlite3`, plus `rustup-init` for Rust — Debian's rustc
  1.85 is too old for the locked dependencies).
- The window asks for screen minus 80 dp on each axis, so 1440x960 gives
  1360x880. The header row height depends on what the feed shows (the
  hidden-repos pill is a button), which is why the gear is not a stable click
  target: prefer the `--settings` / `--theme` / `--log` switches.
- Avatars: the feed asks GitHub for `s=40`, so the core rewrites the query to
  `s=160` (`text::avatar_url`). Anything smaller is visibly muddy at 22 dp.
- The trending upstream answers `[]` on roughly half its requests while it
  struggles: a "Nothing to show yet" screen is usually that, not a bug. The
  core now asks again up to `EMPTY_FEED_ATTEMPTS` times before believing it.
- Anonymous GitHub allows 60 requests an hour and a full feed costs two per
  row. `Http` remembers `x-ratelimit-remaining`/`-reset`, `facts::rest_budget`
  sizes the REST batch from what is left minus `QUOTA_RESERVE`, and the UI
  explains the bare rows instead of leaving them unexplained. To see the
  notice by hand, spend the quota: toggle two languages with a fresh window.
- Compose resources are not Android resources: a French apostrophe is a plain
  `'` in `values-fr/strings.xml`. `\'` renders with the backslash.
- Language ranking is data, not app logic: `.github/workflows/languages.yml`
  runs monthly and writes `data/languages.json` = the Octoverse base order
  (`data/octoverse-baseline.json`, editorial, no API) plus GitHub repository
  counts from the search API (the monthly indicator). The app only fetches it
  (`popularityUrl`, cached 30 days in `popularity_cache`). Regenerate locally
  with `make languages`; the file must be committed for the raw URL to serve it.
- `languages::ranked` still merges three things: the generated worldwide rank
  first, then feed presence, then detail bytes, then the colours catalogue
  alphabetically. Never let a local measurement outrank the world ranking.
- The rail lists every language in two columns (`chunked(2)` rows, not
  `LazyVerticalGrid`, to keep the `All languages` row full width).
- `ModalBottomSheet` caps itself at `BottomSheetDefaults.SheetMaxWidth` (640 dp)
  and the project detail looked like a phone strip on desktop. `RepoSheet`
  passes `sheetMaxWidth = Dp.Infinity`, fills the height, and switches to two
  panes at 840 dp (`BoxWithConstraints`). Keep the narrow branch single-column:
  it is what Android gets.
- Legend cells must keep `fillMaxWidth()` before their padding: without it the
  weighted name collapses and the trailing byte count slides into the next
  column.
- Icons come from `compose.materialIconsExtended` (pinned 1.7.3 upstream). The
  wrappers in `Glyphs.kt` keep the old names, so call sites did not move; sizes
  were nudged +2 dp because Material icons keep a margin in their 24 dp box.
- The window icon is set through `Window(icon = painterResource(...))`. Verify
  it under a window manager (`openbox` on `:99`), not bare Xvfb: without a WM
  there is no titlebar to look at, and `_NET_WM_ICON` is not set on X11.
- The anonymous GitHub REST budget runs out fast on a shared IP; when detail
  sheets come up empty, read the log for `API rate limit exceeded` before
  suspecting the parser.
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
