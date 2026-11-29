package dev.yoann.githubtrend.ui

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

class SettingsPageTest {

    @Test
    fun the_sections_pair_up_only_when_the_window_can_hold_two_columns() {
        assertEquals(1, settingsColumnCount(360.dp), "a phone gets one column")
        assertEquals(1, settingsColumnCount(720.dp), "a narrow window still gets one")
        assertEquals(1, settingsColumnCount(979.dp), "just under the threshold")
        assertEquals(2, settingsColumnCount(980.dp), "the threshold itself earns the second column")
        assertEquals(2, settingsColumnCount(1440.dp))
    }
}
