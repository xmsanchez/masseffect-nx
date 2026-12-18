package org.rexglue.masseffect.data

import java.io.File

/** A driver the game may load: an existing library inside the imported-drivers folder. */
data class GpuDriverSelection(val dir: File, val libraryName: String)

/**
 * Validates the driver passed to the game activity (it is exported, so the extras are not trusted): the folder must be
 * inside [driversRoot] after resolving links, and the library a plain `.so` file name that exists there.
 */
fun validateGpuDriverSelection(driversRoot: File, dir: String?, libraryName: String?): GpuDriverSelection? {
    if (dir.isNullOrBlank() || libraryName == null) return null
    if (!isFlatFileName(libraryName) || !libraryName.endsWith(".so")) return null
    val root = runCatching { driversRoot.canonicalFile.toPath() }.getOrNull() ?: return null
    val folder = runCatching { File(dir).canonicalFile }.getOrNull() ?: return null
    val path = folder.toPath()
    if (path == root || !path.startsWith(root)) return null
    if (!File(folder, libraryName).isFile) return null
    return GpuDriverSelection(folder, libraryName)
}
