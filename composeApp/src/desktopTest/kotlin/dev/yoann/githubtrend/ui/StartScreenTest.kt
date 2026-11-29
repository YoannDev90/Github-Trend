package dev.yoann.githubtrend.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class StartScreenTest {

    @Test
    fun a_plain_launch_opens_the_feed() {
        assertEquals(StartScreen.Feed, StartScreen.fromArgs(emptyList()))
    }

    @Test
    fun each_switch_opens_its_screen() {
        assertEquals(StartScreen.Settings, StartScreen.fromArgs(listOf("--settings")))
        assertEquals(StartScreen.ThemeEditor, StartScreen.fromArgs(listOf("--theme")))
        assertEquals(StartScreen.Log, StartScreen.fromArgs(listOf("--log")))
    }

    @Test
    fun unrelated_arguments_are_ignored() {
        assertEquals(StartScreen.Feed, StartScreen.fromArgs(listOf("--verbose", "notes.txt")))
        assertEquals(StartScreen.Log, StartScreen.fromArgs(listOf("--verbose", "--log")))
    }
}
