![GitHub Trend banner](assets/banner.svg)

# GitHub Trend

Desktop and mobile client for GitHub Trending. Rust core, Compose Multiplatform UI.

## What it does today

- Trending repositories for today / this week / this month / all time
- Filter by language (searchable rail on desktop, chips on mobile)
- Search across name, description and language
- Instant paint from the local SQLite cache, then refresh in the background
- Honest source badge: live, cached, or offline copy when the network fails
- Adaptive layout: side rail on wide windows, stacked filters on phones
- English and French UI strings

Not ported yet (the previous release had them): GitHub login / starring / watching,
per-repository detail screen, image disk cache, settings screen.

## Build and run

Requirements: Rust (stable), JDK 21, and the Android SDK with
`platforms;android-37.0` + `build-tools;37.0.0` when you build for Android.

```bash
make core-test      # cargo test on the Rust core
make desktop-run    # builds the core, then launches the desktop app
make android-build  # debug APK (needs ANDROID_HOME and the Rust Android targets)
make bindings       # regenerate the Kotlin bindings after an API change
```

Without `make`:

```bash
cd core && cargo build
./gradlew :composeApp:run                 # desktop
./gradlew :composeApp:assembleDebug       # android
```

## Architecture

```
core/                    Rust, exposed through UniFFI
  gh-trend-core/         trending fetch + parse, cache policy, SQLite, logging
composeApp/              Kotlin, Compose Multiplatform
  commonMain/kotlin      UI, state holder, core facade (platform agnostic)
    .../core/            UniFFI generated bindings (regenerate with `make bindings`)
  desktopMain/           JVM entry point, jpackage config
  androidMain/           Activity, manifest, JNA dependency
```

The Kotlin side never talks HTTP or SQL: `CoreGateway` is the only door into the
Rust core, and it moves every blocking call onto `Dispatchers.IO`.

## Data compatibility

The app reuses the data folder and SQLite schema of previous releases
(`~/.local/share/Github_Trend` on Linux, `%LOCALAPPDATA%\Github_Trend` on Windows,
`~/Library/Application Support/Github_Trend` on macOS). Existing cache entries are
picked up, and schema migrations are additive only.

## Status

Work in progress on `feat/rust-core-compose-multiplatform`. The desktop app builds,
loads the native core and passes its tests; Android assembles once the core is
cross-compiled for the device ABIs; iOS is not wired yet.

## Licence

See [LICENSE](LICENSE).
