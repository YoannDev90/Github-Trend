package dev.yoann.githubtrend.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ThemeSchemeTest {

    @Test
    fun an_accent_takes_over_the_primary_family() {
        val scheme = schemeFor("dark", "#7C5CFF", systemDark = false)

        assertEquals(parseHexColor("#7C5CFF"), scheme.primary)
        assertEquals(Color(0xFFFFFFFF), scheme.onPrimary, "a deep accent wants white text")
        assertEquals(parseHexColor("#11161E"), scheme.surface, "the layers are untouched")
    }

    @Test
    fun a_bright_accent_gets_dark_text() {
        val scheme = schemeFor("light", "#FFB020", systemDark = false)

        assertEquals(parseHexColor("#FFB020"), scheme.primary)
        assertTrue(scheme.onPrimary.luminance() < 0.2f, "amber needs dark text, not white")
    }

    @Test
    fun an_unreadable_accent_is_ignored() {
        val plain = schemeFor("dark", null, systemDark = false)

        assertEquals(plain, schemeFor("dark", "nonsense", systemDark = false))
        assertEquals(plain, schemeFor("dark", "#GGGGGG", systemDark = false))
        assertEquals(plain, schemeFor("dark", "#12345", systemDark = false))
    }

    @Test
    fun black_is_actually_black_and_beats_the_system_setting() {
        assertEquals(parseHexColor("#000000"), schemeFor("black", null, systemDark = false).background)
        assertEquals(parseHexColor("#000000"), schemeFor("black", null, systemDark = true).background)

        val tinted = schemeFor("black", "#3DDC97", systemDark = true)
        assertEquals(parseHexColor("#3DDC97"), tinted.primary)
        assertEquals(parseHexColor("#000000"), tinted.background, "an accent does not light up the page")
    }

    @Test
    fun system_mode_follows_the_platform() {
        assertNotEquals(
            schemeFor("system", null, systemDark = true).background,
            schemeFor("system", null, systemDark = false).background,
        )
        assertEquals(parseHexColor("#0A0E14"), schemeFor("system", null, systemDark = true).background)
    }
}
