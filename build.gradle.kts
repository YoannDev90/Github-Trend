plugins {
    alias(libs.plugins.kotlinMultiplatform) apply false
    alias(libs.plugins.androidApplication) apply false
    alias(libs.plugins.androidKmpLibrary) apply false
    alias(libs.plugins.composeMultiplatform) apply false
    alias(libs.plugins.composeCompiler) apply false
}

// The app version has one source: the Rust workspace, which already reports it
// in the core logs and through CoreInfo. Modules read it back from here.
val cargoWorkspaceToml = layout.projectDirectory.file("core/Cargo.toml").asFile
val appVersion = Regex("""(?ms)\[workspace\.package\].*?^\s*version\s*=\s*"([^"]+)"""")
    .find(cargoWorkspaceToml.readText())
    ?.groupValues?.get(1)
    ?: error("no [workspace.package] version in $cargoWorkspaceToml")
extra["appVersion"] = appVersion
