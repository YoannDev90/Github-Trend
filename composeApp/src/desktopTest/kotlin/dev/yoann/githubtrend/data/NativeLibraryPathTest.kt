package dev.yoann.githubtrend.data

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NativeLibraryPathTest {
    private val library = System.mapLibraryName("gh_trend_core")

    private fun tempDirWithLibrary(): File =
        createTempDirectory("native-path").toFile().also { File(it, library).writeText("stub") }

    @Test
    fun packaged_resources_win_over_a_baked_build_path() {
        val dir = tempDirWithLibrary()

        assertEquals(
            dir.path,
            resolveNativeLibraryDir(
                packagedResources = dir.path,
                existingPath = "/nonexistent/build/native",
            ),
        )
    }

    @Test
    fun resources_dir_without_the_library_falls_back_to_the_injected_path() {
        val empty = createTempDirectory("native-path").toFile()

        assertEquals(
            "/gradle/build/native",
            resolveNativeLibraryDir(packagedResources = empty.path, existingPath = "/gradle/build/native"),
        )
    }

    @Test
    fun finds_the_dev_build_directory_from_the_working_dir() {
        val root = createTempDirectory("native-path").toFile()
        val native = File(root, "composeApp/build/native").apply { mkdirs() }
        File(native, library).writeText("stub")

        assertEquals(native.absolutePath, resolveNativeLibraryDir(null, null, workingDir = root))
    }

    @Test
    fun nothing_found_leaves_the_property_alone() {
        val empty = createTempDirectory("native-path").toFile()

        assertNull(resolveNativeLibraryDir(packagedResources = empty.path, existingPath = null, workingDir = empty))
    }
}
