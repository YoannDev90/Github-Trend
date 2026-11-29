plugins {
    alias(libs.plugins.androidApplication)
}

val appNamespace = providers.gradleProperty("appNamespace").get()
val appVersion = rootProject.extra["appVersion"] as String
val ndkVersion = providers.gradleProperty("ndkVersion").get()

// ── Rust core, one cdylib per ABI ────────────────────────────────────────────
// They land in jniLibs, which the APK packs under lib/<abi>/. JNA finds them
// through `Native.register`, so no System.loadLibrary dance is needed.
val rustRoot = rootProject.layout.projectDirectory.dir("core")
val abiToRustTarget = mapOf(
    "arm64-v8a" to "aarch64-linux-android",
    "armeabi-v7a" to "armv7-linux-androideabi",
    "x86_64" to "x86_64-linux-android",
    "x86" to "i686-linux-android",
)

val requestedAbis = providers.gradleProperty("androidAbis").get()
    .split(',')
    .map(String::trim)
    .filter(String::isNotEmpty)
    .also { abis -> check(abis.isNotEmpty()) { "androidAbis is empty in gradle.properties" } }

val ndkDir = run {
    val explicit = System.getenv("ANDROID_NDK_HOME") ?: System.getenv("ANDROID_NDK_ROOT")
    if (!explicit.isNullOrBlank()) {
        File(explicit)
    } else {
        (System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT"))
            ?.let { File(it, "ndk/$ndkVersion") }
            ?.takeIf { it.isDirectory }
    }
}

val ndkBinDir = ndkDir?.let { ndk ->
    val os = System.getProperty("os.name").lowercase()
    val arch = System.getProperty("os.arch").lowercase()
    val hosts = when {
        os.contains("mac") -> listOf("darwin-$arch", "darwin-x86_64")
        os.contains("win") -> listOf("windows-x86_64")
        else -> listOf("linux-x86_64")
    }
    hosts.map { File(ndk, "toolchains/llvm/prebuilt/$it/bin") }.firstOrNull { it.isDirectory }
}

val apiLevel = libs.versions.androidMinSdk.get()
val clangByTarget = mapOf(
    "aarch64-linux-android" to "aarch64-linux-android$apiLevel-clang",
    "armv7-linux-androideabi" to "armv7a-linux-androideabi$apiLevel-clang",
    "x86_64-linux-android" to "x86_64-linux-android$apiLevel-clang",
    "i686-linux-android" to "i686-linux-android$apiLevel-clang",
)

val cargoTasks = requestedAbis.map { abi ->
    val target = abiToRustTarget[abi]
        ?: error("Unknown ABI '$abi'; expected one of ${abiToRustTarget.keys}")
    val name = "cargoBuild" + abi.split('-', '_').joinToString("") { it.replaceFirstChar(Char::uppercase) }

    tasks.register<Exec>(name) {
        group = "rust"
        description = "Cross-compiles the Rust core for $abi ($target)"
        workingDir = rustRoot.asFile
        commandLine("cargo", "build", "--lib", "--release", "--target", target)

        // The NDK is only needed when this task runs, so a machine without it
        // can still build and test the desktop app.
        doFirst {
            // Idempotent and cheap when the target is already installed. A
            // dropped connection here leaves cargo complaining about a missing
            // `core` crate, which reads like a code error, so try twice and
            // say so when both attempts fail.
            val added = (1..2).any { attempt ->
                val code = runCatching {
                    ProcessBuilder("rustup", "target", "add", target).inheritIO().start().waitFor()
                }.getOrNull()
                if (code != 0) logger.warn("rustup target add $target exited with $code (attempt $attempt)")
                code == 0
            }
            if (!added) logger.warn("rustup target add $target never succeeded; cargo may fail next")
            val bin = ndkBinDir ?: error(
                "Android NDK $ndkVersion not found. Install it with " +
                    "`sdkmanager \"ndk;$ndkVersion\"` or point ANDROID_NDK_HOME at it."
            )
            val clang = File(bin, clangByTarget.getValue(target))
            check(clang.exists()) { "NDK clang missing: $clang" }
            val llvmAr = File(bin, "llvm-ar")
            val underscored = target.replace('-', '_')

            environment("ANDROID_NDK_HOME", ndkDir!!.absolutePath)
            environment("ANDROID_NDK_ROOT", ndkDir.absolutePath)
            environment("CARGO_TARGET_${target.uppercase().replace('-', '_')}_LINKER", clang.absolutePath)
            // cc-rs builds the bundled SQLite, so give it the same toolchain.
            listOf("CC" to clang, "AR" to llvmAr).forEach { (tool, exe) ->
                environment("${tool}_$target", exe.absolutePath)
                environment("${tool}_$underscored", exe.absolutePath)
            }
        }

        inputs.dir(rustRoot.dir("gh-trend-core/src"))
        inputs.file(rustRoot.file("gh-trend-core/Cargo.toml"))
        inputs.file(rustRoot.file("Cargo.toml"))
        inputs.file(rustRoot.file("Cargo.lock"))
        outputs.file(rustRoot.file("target/$target/release/libgh_trend_core.so"))
    }
}

val jniLibsDir = layout.buildDirectory.dir("jniLibs")

val copyAndroidRustLibs = tasks.register<Copy>("copyAndroidRustLibs") {
    group = "rust"
    description = "Gathers the per-ABI cdylibs into jniLibs"
    dependsOn(cargoTasks)
    requestedAbis.forEach { abi ->
        from(rustRoot.dir("target/${abiToRustTarget.getValue(abi)}/release")) {
            include("libgh_trend_core.so")
            into(abi)
        }
    }
    into(jniLibsDir)
}

android {
    namespace = appNamespace
    compileSdk = libs.versions.androidCompileSdk.get().toInt()

    defaultConfig {
        applicationId = appNamespace
        minSdk = libs.versions.androidMinSdk.get().toInt()
        targetSdk = libs.versions.androidTargetSdk.get().toInt()
        // major*10000 + minor*100 + patch, overridable for CI builds.
        versionCode = providers.gradleProperty("appVersionCode").map(String::toInt).getOrElse(
            appVersion.split('.')
                .map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
                .let { parts -> parts[0] * 10_000 + parts.getOrElse(1) { 0 } * 100 + parts.getOrElse(2) { 0 } }
        )
        versionName = appVersion

        ndk.abiFilters.addAll(requestedAbis)
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }

    sourceSets.getByName("main").jniLibs.srcDir(jniLibsDir.get().asFile)

    tasks.named("preBuild") { dependsOn(copyAndroidRustLibs) }

    signingConfigs {
        // Only declared when the release workflow decodes its keystore, so a
        // local `assembleRelease` keeps producing an unsigned APK.
        val keystore = providers.gradleProperty("keystoreFile").orNull
        if (keystore != null) {
            create("release") {
                storeFile = file(keystore)
                storePassword = providers.gradleProperty("keystorePassword").orNull
                keyAlias = providers.gradleProperty("keyAlias").orNull
                keyPassword = providers.gradleProperty("keyPassword").orNull
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            // Preview APKs have to install without a release keystore; this is
            // opt-in so a real release build can never pick the debug key.
            if (providers.gradleProperty("previewSigning").isPresent) {
                signingConfig = signingConfigs.getByName("debug")
            } else if (providers.gradleProperty("keystoreFile").isPresent) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
}

dependencies {
    implementation(project(":composeApp"))
}
