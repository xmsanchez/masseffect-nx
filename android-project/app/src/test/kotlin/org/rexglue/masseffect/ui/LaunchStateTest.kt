package org.rexglue.masseffect.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class LaunchStateTest {
    private val searched = listOf(File("/sd/roms/xbox360/masseffect"), File("/sd/masseffect"))

    @Test
    fun withoutAccessAsksForIt() {
        assertEquals(LaunchState.NeedsAllFilesAccess, resolveLaunchState(false, File("/sd/masseffect"), searched))
    }

    @Test
    fun withoutFolderListsSearchedPaths() {
        assertEquals(
            LaunchState.FolderMissing(listOf("/sd/roms/xbox360/masseffect", "/sd/masseffect")),
            resolveLaunchState(true, null, searched),
        )
    }

    @Test
    fun withAccessAndFolderIsReady() {
        assertEquals(LaunchState.Ready("/sd/masseffect"), resolveLaunchState(true, File("/sd/masseffect"), searched))
    }
}
