import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKmpLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

val appNamespace = providers.gradleProperty("appNamespace").get()
val appVersion = rootProject.extra["appVersion"] as String

// ── Rust core ────────────────────────────────────────────────────────────────
// The core is built by cargo, then its cdylib is copied where JNA can find it.
val rustRoot = rootProject.layout.projectDirectory.dir("core")
val rustProfile = providers.gradleProperty("rustProfile").getOrElse("debug")
val rustOutputDir = if (rustProfile == "release") "release" else "debug"
val rustLibraryName = System.mapLibraryName("gh_trend_core")

val cargoBuild = tasks.register<Exec>("cargoBuild") {
    group = "rust"
    description = "Builds the Rust core as a cdylib ($rustProfile)"
    workingDir = rustRoot.asFile
    commandLine(
        buildList {
            add("cargo")
            add("build")
            add("--lib")
            if (rustProfile == "release") add("--release")
        }
    )
    inputs.dir(rustRoot.dir("gh-trend-core/src"))
    inputs.file(rustRoot.file("gh-trend-core/Cargo.toml"))
    inputs.file(rustRoot.file("Cargo.toml"))
    outputs.file(rustRoot.file("target/$rustOutputDir/$rustLibraryName"))
    outputs.cacheIf { true }
}

val nativeDir = layout.buildDirectory.dir("native")

val syncRustLib = tasks.register<Sync>("syncRustLib") {
    group = "rust"
    description = "Copies the Rust cdylib next to the app for JNA"
    dependsOn(cargoBuild)
    from(rustRoot.dir("target/$rustOutputDir")) {
        include("libgh_trend_core.so", "libgh_trend_core.dylib", "gh_trend_core.dll")
    }
    into(nativeDir)
}

val appResources = tasks.register<Sync>("appResources") {
    group = "rust"
    description = "Bundles the cdylib into jpackage app resources"
    dependsOn(syncRustLib)
    from(nativeDir)
    into(layout.buildDirectory.dir("appResources/common"))
}

// ── Kotlin ───────────────────────────────────────────────────────────────────
kotlin {
    androidLibrary {
        namespace = "$appNamespace.shared"
        compileSdk = libs.versions.androidCompileSdk.get().toInt()
        minSdk = libs.versions.androidMinSdk.get().toInt()
        androidResources.enable = true
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.materialIconsExtended)
            implementation(compose.components.resources)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.coil.compose)
            implementation(libs.coil.network.ktor3)
        }

        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
            implementation(libs.ktor.client.okhttp)
            implementation("net.java.dev.jna:jna:${libs.versions.jna.get()}@aar")
            runtimeOnly(libs.slf4j.nop)
        }

        getByName("desktopMain").dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.kotlinx.coroutines.swing)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.jna)
            runtimeOnly(libs.slf4j.nop)
        }

        getByName("desktopTest").dependencies {
            implementation(kotlin("test"))
        }
    }
}

compose.resources {
    publicResClass = false
    packageOfResClass = "$appNamespace.resources"
    generateResClass = auto
}

compose.desktop {
    application {
        mainClass = "dev.yoann.githubtrend.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Deb, TargetFormat.Rpm, TargetFormat.Dmg, TargetFormat.Msi)
            packageName = "GithubTrend"
            packageVersion = appVersion
            description = "GitHub trending repositories, native and fast"
            vendor = "YoannDev90"
            appResourcesRootDir.set(layout.buildDirectory.dir("appResources"))

            linux { iconFile.set(rootProject.file("assets/icon.png")) }
            macOS { iconFile.set(rootProject.file("assets/icon.png")) }
            windows { iconFile.set(rootProject.file("assets/icon.ico")) }
        }
    }
}

// Make every JavaExec (including `:composeApp:run`) see the freshly built core.
// The property is only set on `run`: the jpackage task is a JavaExec too, and it
// would copy an absolute build path into the launcher config, where it shadows
// the cdylib packaged in `resources/`.
tasks.withType<JavaExec>().configureEach {
    dependsOn(syncRustLib)
    if (name == "run") {
        systemProperty("jna.library.path", nativeDir.get().asFile.absolutePath)
    }
}

tasks.withType<Test>().configureEach {
    dependsOn(syncRustLib)
    systemProperty("jna.library.path", nativeDir.get().asFile.absolutePath)
    // The default console output hides the cause; a native-load failure is
    // otherwise just "ExceptionInInitializerError at CoreGatewayTest.kt".
    testLogging { exceptionFormat = TestExceptionFormat.FULL }
}

// `prepareAppResources` is created by the Compose plugin and reads
// appResourcesRootDir, so it has to wait for our copy.
tasks.matching { it.name == "prepareAppResources" }
    .configureEach { dependsOn(appResources) }
