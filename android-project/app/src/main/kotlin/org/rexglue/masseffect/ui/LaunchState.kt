package org.rexglue.masseffect.ui

import java.io.File

/** What the launcher shows: why the game cannot start yet, or that it can. */
sealed interface LaunchState {
    data object Checking : LaunchState

    /** The app may not read the game files: all-files access is not granted. */
    data object NeedsAllFilesAccess : LaunchState

    /** No game folder in any of [searchedPaths]. */
    data class FolderMissing(val searchedPaths: List<String>) : LaunchState

    data class Ready(val gameFolder: String) : LaunchState
}

fun resolveLaunchState(hasAllFilesAccess: Boolean, gameFolder: File?, searched: List<File>): LaunchState = when {
    !hasAllFilesAccess -> LaunchState.NeedsAllFilesAccess
    gameFolder == null -> LaunchState.FolderMissing(searched.map { it.absolutePath })
    else -> LaunchState.Ready(gameFolder.absolutePath)
}
