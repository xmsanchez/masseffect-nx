package org.rexglue.masseffect

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class LaunchArgumentsTest {
    @Test
    fun missingOrBlankGivesNoArguments() {
        assertArrayEquals(emptyArray<String>(), parseLaunchArguments(null))
        assertArrayEquals(emptyArray<String>(), parseLaunchArguments("   "))
    }

    @Test
    fun splitsOnAnyWhitespace() {
        assertArrayEquals(
            arrayOf("--log_level=debug", "--game_data_root=/sdcard/me"),
            parseLaunchArguments("  --log_level=debug \t --game_data_root=/sdcard/me "),
        )
    }

    @Test
    fun quotedPartKeepsItsSpaces() {
        assertArrayEquals(
            arrayOf("--game_data_root=/storage/51F8-9E49/Mass Effect/game_root", "--x"),
            parseLaunchArguments("--game_data_root=\"/storage/51F8-9E49/Mass Effect/game_root\" --x"),
        )
    }

    @Test
    fun emptyQuotesGiveAnEmptyArgument() {
        assertArrayEquals(arrayOf("--name=", "next"), parseLaunchArguments("--name=\"\" next"))
    }
}
