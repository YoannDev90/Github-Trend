package dev.yoann.githubtrend.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class RepoFactsFormatTest {

    @Test
    fun percentages_keep_one_decimal_and_drop_it_when_whole() {
        assertEquals("56.9", oneDecimal(56.94))
        assertEquals("100", oneDecimal(100.0))
        assertEquals("0.5", oneDecimal(0.5))
        assertEquals("33.3", oneDecimal(33.333))
    }
}
