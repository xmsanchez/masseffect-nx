package org.rexglue.masseffect.data

import java.io.File

/**
 * Finds the game folder on external storage: a folder holding `game_root/` (the disc files), next to which the
 * shader package, `masseffect.toml` and the pipeline cache live.
 */
object GameFolderLocator {
    /** Where the folder is looked for on every storage volume, in this order. */
    val relativeCandidates: List<String> = listOf("roms/xbox360/masseffect", "masseffect")

    fun candidates(volumeRoots: List<File>): List<File> =
        volumeRoots.flatMap { root -> relativeCandidates.map { File(root, it) } }

    fun isGameFolder(folder: File): Boolean = File(folder, "game_root/default.xex").isFile

    fun locate(volumeRoots: List<File>): File? = candidates(volumeRoots).firstOrNull(::isGameFolder)
}
