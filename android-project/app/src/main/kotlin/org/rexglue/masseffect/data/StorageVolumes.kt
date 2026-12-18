package org.rexglue.masseffect.data

import android.content.Context
import android.os.Environment
import android.os.storage.StorageManager
import java.io.File

/** Root folders of the mounted storage volumes (internal shared storage first, then SD cards and USB drives). */
fun mountedVolumeRoots(context: Context): List<File> =
    context.getSystemService(StorageManager::class.java).storageVolumes
        .filter { it.state == Environment.MEDIA_MOUNTED }
        .mapNotNull { it.directory }

/** The game folder on any mounted volume, or null (also when the app may not read external storage). */
fun locateGameFolder(context: Context): File? =
    runCatching { GameFolderLocator.locate(mountedVolumeRoots(context)) }.getOrNull()
