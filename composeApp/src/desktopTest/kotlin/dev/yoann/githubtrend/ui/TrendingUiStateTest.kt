package dev.yoann.githubtrend.ui

import dev.yoann.githubtrend.core.ApiQuota
import dev.yoann.githubtrend.core.RepoFacts
import dev.yoann.githubtrend.core.TrendingRepo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TrendingUiStateTest {
    @Test
    fun languages_are_ordered_by_frequency_then_name() {
        assertEquals(
            listOf("Go", "Rust", "Zig"),
            orderLanguages(listOf("Zig", "Go", "Rust", "Rust", "Go", null, " ")),
        )
    }

    @Test
    fun a_query_naming_a_language_is_recognised_whatever_its_case() {
        val languages = listOf("Rust", "Swift")

        assertEquals("Swift", namedLanguage("  swift ", languages))
        assertEquals("Rust", namedLanguage("RUST", languages))
        assertNull(namedLanguage("swi", languages), "a prefix is not a language")
        assertNull(namedLanguage("  ", languages))
    }

    @Test
    fun the_selected_languages_and_the_catalogue_never_disappear() {
        val state = TrendingUiState(
            feedLanguages = listOf("Rust", "Go"),
            catalog = listOf("C++", "Go", "Rust", "Zig"),
            selectedLanguages = setOf("Kotlin"),
        )

        assertEquals(listOf("Rust", "Go", "Kotlin", "C++", "Zig"), state.languages)
    }

    @Test
    fun chips_stay_short_but_keep_the_selection() {
        val state = TrendingUiState(
            feedLanguages = listOf("Rust", "Go"),
            catalog = listOf("Zig"),
            selectedLanguages = setOf("Kotlin"),
        )

        assertEquals(listOf("Kotlin", "Rust", "Go"), state.quickLanguages)
    }

    @Test
    fun several_languages_are_narrowed_down_locally() {
        val repos = listOf(
            repo("Rust", "rust-lang/rust"),
            repo("Go", "golang/go"),
            repo("Zig", "ziglang/zig"),
        )
        val state = TrendingUiState(repos = repos, selectedLanguages = setOf("Rust", "Go"))

        assertEquals(listOf("rust-lang/rust", "golang/go"), state.visibleRepos.map { it.fullName })
        assertEquals(listOf("Go", "Rust"), state.fetchLanguages)
    }

    @Test
    fun a_single_language_is_fetched_from_the_server() {
        val state = TrendingUiState(selectedLanguages = setOf("Rust"))
        assertEquals(listOf("Rust"), state.fetchLanguages)
    }

    @Test
    fun every_selected_language_is_asked_for_separately() {
        val state = TrendingUiState(selectedLanguages = setOf("Rust", "Swift", "Go"))
        assertEquals(listOf("Go", "Rust", "Swift"), state.fetchLanguages)
    }

    @Test
    fun the_quota_notice_only_shows_when_the_allowance_is_spent() {
        val spent = ApiQuota(
            remaining = 0L,
            resetAt = 1_800_000_000uL,
            authenticated = false,
            depleted = true,
        )
        val left = ApiQuota(
            remaining = 12L,
            resetAt = 1_800_000_000uL,
            authenticated = false,
            depleted = false,
        )

        val bare = repo("Rust", "rust-lang/rust")
        assertEquals(true, TrendingUiState(repos = listOf(bare), quota = spent).quotaExhausted)
        assertEquals(
            false,
            TrendingUiState(repos = listOf(bare), quota = left).quotaExhausted,
        )
        assertEquals(
            false,
            TrendingUiState(repos = listOf(bare), quota = null).quotaExhausted,
            "nothing seen yet",
        )
        assertEquals(
            false,
            TrendingUiState(
                repos = listOf(bare),
                quota = spent,
                prefs = TrendingUiState().prefs.copy(enrichmentLimit = 0u),
            ).quotaExhausted,
            "enrichment is switched off on purpose",
        )
        assertEquals(
            false,
            TrendingUiState(
                repos = listOf(bare),
                facts = mapOf("rust-lang/rust" to enriched("rust-lang/rust")),
                quota = spent,
            ).quotaExhausted,
            "every row is enriched, the notice would be noise",
        )
    }

    private fun enriched(fullName: String) = RepoFacts(
        fullName = fullName,
        stars = 1uL,
        forks = 0uL,
        watchers = 0uL,
        openIssues = 0uL,
        openPulls = 0uL,
        license = "MIT",
        topics = emptyList(),
        primaryLanguage = "Rust",
        languages = emptyList(),
        pushedSecondsAgo = 60uL,
        createdSecondsAgo = 60uL,
        isArchived = false,
        sizeKb = 1uL,
        homepage = null,
        latestRelease = null,
        latestReleaseSecondsAgo = null,
        contributorsTotal = null,
        restSource = false,
    )

    private fun repo(language: String, fullName: String): TrendingRepo {
        val parts = fullName.split("/")
        val owner = parts[0]
        val name = parts[1]
        return TrendingRepo(
            fullName = fullName,
            owner = owner,
            repoName = name,
            repositoryUrl = "https://github.com/$fullName",
            description = null,
            language = language,
            stars = 1u,
            forks = 0u,
            starsGained = 0u,
            starsGainedLabel = null,
            bannerUrl = null,
            builders = emptyList(),
        )
    }
}
