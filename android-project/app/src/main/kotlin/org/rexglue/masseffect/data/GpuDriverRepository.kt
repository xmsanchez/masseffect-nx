package org.rexglue.masseffect.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID

/** An imported driver, installed in its own folder under the app's files/gpu_drivers. */
data class InstalledGpuDriver(val id: String, val meta: GpuDriverMeta, val dir: File) {
    val label: String get() = listOf(meta.name, meta.driverVersion).filter { it.isNotBlank() }.joinToString(" ")
}

/**
 * Imported Vulkan drivers in app-private storage ([root] = filesDir/gpu_drivers: libadrenotools cannot load a
 * driver from shared storage). Installing extracts into a hidden temporary folder, validates it, then swaps it in
 * (the old folder is moved aside first: a folder cannot be renamed over a non-empty one). Every operation runs on
 * the IO dispatcher, one at a time.
 */
class GpuDriverRepository(private val root: File, private val sdkInt: Int) {
    private val mutex = Mutex()

    suspend fun import(open: () -> InputStream): InstalledGpuDriver = locked {
        val staging = File(root, ".tmp-${UUID.randomUUID()}")
        try {
            if (!staging.mkdirs()) throw IOException("Cannot create $staging")
            val extracted = open().use { extractDriverZip(it, staging) }
            val meta = resolveDriverMeta(extracted, { File(staging, DRIVER_META_FILE).readText() }, sdkInt)
            File(staging, INSTALLED_META_FILE).writeText(driverJson.encodeToString(GpuDriverMeta.serializer(), meta))
            val id = driverId(meta)
            swapIn(staging, File(root, id))
            InstalledGpuDriver(id, meta, File(root, id))
        } finally {
            if (staging.exists()) staging.deleteRecursively()
        }
    }

    suspend fun list(): List<InstalledGpuDriver> = locked {
        root.listFiles().orEmpty()
            .onEach { if (it.isLeftover()) it.deleteRecursively() }
            .filter { it.isDirectory && !it.name.startsWith(".") }
            .mapNotNull(::readInstalled)
            .sortedBy { it.label.lowercase() }
    }

    suspend fun delete(id: String) = locked {
        if (isFlatFileName(id) && !id.startsWith(".")) File(root, id).deleteRecursively()
    }

    private suspend fun <T> locked(block: () -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            root.mkdirs()
            block()
        }
    }

    private fun swapIn(staging: File, target: File) {
        val backup = File(root, ".old-${UUID.randomUUID()}")
        val hadOld = target.exists()
        if (hadOld && !target.renameTo(backup)) throw IOException("Cannot move the old $target aside")
        if (!staging.renameTo(target)) {
            if (hadOld) backup.renameTo(target)
            throw IOException("Cannot install into $target")
        }
        if (hadOld) backup.deleteRecursively()
    }

    private fun readInstalled(dir: File): InstalledGpuDriver? = runCatching {
        val meta = driverJson.decodeFromString(GpuDriverMeta.serializer(), File(dir, INSTALLED_META_FILE).readText())
        InstalledGpuDriver(dir.name, meta, dir).takeIf { File(dir, meta.libraryName).isFile }
    }.getOrNull()

    private fun File.isLeftover() = isDirectory && (name.startsWith(".tmp-") || name.startsWith(".old-"))
}
