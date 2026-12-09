package io.github.zxianyap142857.pcplay.core

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

class GameRunnerTest {
    @Test
    fun kirikiriUsesItsOwnAddOnByDefault() {
        assertEquals(PluginFamily.KIRIKIRI, GameRunner.familyFor(Engine.KIRIKIRI, null))
        assertEquals(PluginFamily.KIRIKIRI, GameRunner.familyFor(Engine.KIRIKIRI, GameRunner.NATIVE))
    }

    @Test
    fun kirikiriCanSwitchToWindows() {
        assertEquals(PluginFamily.WINDOWS, GameRunner.familyFor(Engine.KIRIKIRI, GameRunner.WINDOWS))
    }

    @Test
    fun choiceIsIgnoredWhereItMakesNoSense() {
        assertEquals(PluginFamily.JOIPLAY, GameRunner.familyFor(Engine.RENPY, GameRunner.WINDOWS))
        assertEquals(PluginFamily.NONE, GameRunner.familyFor(Engine.UNKNOWN, GameRunner.WINDOWS))
        assertEquals(PluginFamily.WINDOWS, GameRunner.familyFor(Engine.SIGLUS, GameRunner.NATIVE))
        assertFalse(GameRunner.canChoose(Engine.SIGLUS))
        assertFalse(GameRunner.canChoose(Engine.RENPY))
        assertTrue(GameRunner.canChoose(Engine.KIRIKIRI))
    }

    @Test
    fun unknownIdsFallBack() {
        assertNull(GameRunner.fromId("wine"))
        assertNull(GameRunner.fromId(null))
        assertEquals(GameRunner.WINDOWS, GameRunner.fromId("windows"))
    }
}
