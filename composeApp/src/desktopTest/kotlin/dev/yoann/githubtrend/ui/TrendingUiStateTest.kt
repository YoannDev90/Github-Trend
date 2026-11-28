package dev.yoann.githubtrend.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class TrendingUiStateTest {
    @Test
    fun languages_are_ordered_by_frequency_then_name() {
        assertEquals(
            listOf("Go", "Rust", "Zig"),
            orderLanguages(listOf("Zig", "Go", "Rust", "Rust", "Go", null, " ")),
        )
    }

    @Test
    fun the_selected_language_and_the_catalogue_never_disappear() {
        val state = TrendingUiState(
            feedLanguages = listOf("Rust", "Go"),
            catalog = listOf("C++", "Go", "Rust", "Zig"),
            language = "Kotlin",
        )

        assertEquals(listOf("Rust", "Go", "Kotlin", "C++", "Zig"), state.languages)
    }

    @Test
    fun chips_stay_short_but_keep_the_selection() {
        val state = TrendingUiState(
            feedLanguages = listOf("Rust", "Go"),
            catalog = listOf("Zig"),
            language = "Kotlin",
        )

        assertEquals(listOf("Kotlin", "Rust", "Go"), state.quickLanguages)
    }
}
