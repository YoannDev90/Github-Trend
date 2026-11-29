package dev.yoann.githubtrend.data

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import java.nio.file.Files.createTempDirectory

/**
 * End-to-end check that the JVM can load the Rust cdylib through JNA/UniFFI
 * and that the core opens (and creates) the shared SQLite database.
 */
class CoreGatewayTest {

    @Test
    fun core_opens_a_fresh_database() = runBlocking {
        val dataDir = createTempDirectory("gh-trend-test").toFile().absolutePath

        CoreGateway(dataDir).use { gateway ->
            assertEquals(dataDir, gateway.info.dataDir)

            val stats = gateway.cacheStats()
            assertEquals(0uL, stats.trendingEntries)
            assertTrue(
                java.io.File(stats.databasePath).exists(),
                "expected the core to create ${stats.databasePath}",
            )
        }
    }

    @Test
    fun cached_trending_is_empty_before_the_first_fetch() = runBlocking {
        val dataDir = createTempDirectory("gh-trend-test").toFile().absolutePath

        CoreGateway(dataDir).use { gateway ->
            val cached = gateway.cachedTrending("daily", emptyList())
            assertTrue(cached.isEmpty())
        }
    }
}
