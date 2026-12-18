package org.rexglue.masseffect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GameFolderLocatorTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun gameFolder(root: File, relative: String): File =
        File(root, relative).also { File(it, "game_root").mkdirs(); File(it, "game_root/default.xex").writeText("x") }

    @Test
    fun findsRomsFolderOnSecondVolume() {
        val internal = temp.newFolder("emulated")
        val sdCard = temp.newFolder("sd")
        val expected = gameFolder(sdCard, "roms/xbox360/masseffect")
        assertEquals(expected, GameFolderLocator.locate(listOf(internal, sdCard)))
    }

    @Test
    fun prefersRomsFolderOverTopLevelFolder() {
        val volume = temp.newFolder("sd")
        gameFolder(volume, "masseffect")
        val roms = gameFolder(volume, "roms/xbox360/masseffect")
        assertEquals(roms, GameFolderLocator.locate(listOf(volume)))
    }

    @Test
    fun ignoresFolderWithoutExecutable() {
        val volume = temp.newFolder("sd")
        File(volume, "roms/xbox360/masseffect/game_root").mkdirs()
        assertNull(GameFolderLocator.locate(listOf(volume)))
    }

    @Test
    fun listsCandidatesPerVolumeInOrder() {
        val a = File("/a")
        val b = File("/b")
        assertEquals(
            listOf("/a/roms/xbox360/masseffect", "/a/masseffect", "/b/roms/xbox360/masseffect", "/b/masseffect"),
            GameFolderLocator.candidates(listOf(a, b)).map { it.path },
        )
    }
}
