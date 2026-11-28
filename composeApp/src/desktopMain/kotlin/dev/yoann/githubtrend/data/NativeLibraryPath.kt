package dev.yoann.githubtrend.data

import java.io.File

private const val LIBRARY_BASE_NAME = "gh_trend_core"

/**
 * JNA wants a directory in `jna.library.path`.
 *
 * A packaged build carries the cdylib in `resources/`, which Compose exposes as
 * `compose.application.resources.dir`, and that must win: the launcher config
 * also contains the `jna.library.path` of the machine that built the package.
 */
internal fun resolveNativeLibraryDir(
    packagedResources: String? = System.getProperty("compose.application.resources.dir"),
    existingPath: String? = System.getProperty("jna.library.path"),
    workingDir: File = File("."),
): String? {
    val library = System.mapLibraryName(LIBRARY_BASE_NAME)
    if (packagedResources != null && File(packagedResources, library).exists()) return packagedResources
    if (existingPath != null) return existingPath

    return listOf("build/native", "../build/native", "composeApp/build/native")
        .map { File(workingDir, it) }
        .firstOrNull { File(it, library).exists() }
        ?.absolutePath
}

fun configureNativeLibraryPath() {
    resolveNativeLibraryDir()?.let { System.setProperty("jna.library.path", it) }
}
