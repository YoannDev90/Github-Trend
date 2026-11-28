import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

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
    androidTarget {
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
            implementation(compose.components.resources)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.coil.compose)
            implementation(libs.coil.network.ktor3)
        }

        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
            implementation(libs.ktor.client.okhttp)
            implementation("net.java.dev.jna:jna:${libs.versions.jna.get()}@aar")
        }

        getByName("desktopMain").dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.kotlinx.coroutines.swing)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.jna)
        }

        getByName("desktopTest").dependencies {
            implementation(kotlin("test"))
        }
    }
}

// Android ships one cdylib per ABI. They are cross-compiled with cargo
// (`--target aarch64-linux-android`, ...) and picked up here when present.
val androidAbis = mapOf(
    "aarch64-linux-android" to "arm64-v8a",
    "armv7-linux-androideabi" to "armeabi-v7a",
    "x86_64-linux-android" to "x86_64",
    "i686-linux-android" to "x86",
)

val jniLibsDir = layout.buildDirectory.dir("jniLibs")

val syncAndroidRustLibs = tasks.register<Copy>("syncAndroidRustLibs") {
    group = "rust"
    description = "Copies cross-compiled Android cdylibs into jniLibs"
    androidAbis.forEach { (rustTarget, abi) ->
        from(rustRoot.dir("target/$rustTarget/release")) {
            include(rustLibraryName)
            into(abi)
        }
    }
    into(jniLibsDir)
}

android {
    namespace = "dev.yoann.githubtrend"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.yoann.githubtrend"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }

    sourceSets.getByName("main").jniLibs.srcDir(jniLibsDir.get().asFile)

    tasks.named("preBuild") { dependsOn(syncAndroidRustLibs) }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
        }
    }
}

compose.resources {
    publicResClass = false
    packageOfResClass = "dev.yoann.githubtrend.resources"
    generateResClass = auto
}

compose.desktop {
    application {
        mainClass = "dev.yoann.githubtrend.MainKt"

        jvmArgs += listOf("-Djna.library.path=${nativeDir.get().asFile.absolutePath}")

        nativeDistributions {
            targetFormats(TargetFormat.Deb, TargetFormat.Rpm, TargetFormat.Dmg, TargetFormat.Msi)
            packageName = "GithubTrend"
            packageVersion = "0.1.0"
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
tasks.withType<JavaExec>().configureEach {
    dependsOn(syncRustLib)
}

tasks.withType<Test>().configureEach {
    dependsOn(syncRustLib)
    systemProperty("jna.library.path", nativeDir.get().asFile.absolutePath)
}

// `prepareAppResources` is created by the Compose plugin and reads
// appResourcesRootDir, so it has to wait for our copy.
tasks.matching { it.name == "prepareAppResources" }
    .configureEach { dependsOn(appResources) }
