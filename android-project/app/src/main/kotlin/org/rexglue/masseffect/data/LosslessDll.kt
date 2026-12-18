package org.rexglue.masseffect.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream

class LosslessDllImportException(message: String) : Exception(message)

/** The imported Lossless.dll, as the launcher shows it. */
data class LosslessDll(val file: File, val sizeBytes: Long)

const val LOSSLESS_DLL_MIN_BYTES = 1L shl 20
const val LOSSLESS_DLL_MAX_BYTES = 200L shl 20
private const val COPY_BUFFER_BYTES = 64 * 1024

/** A Windows DLL starts with "MZ"; Bloodframe checks the rest when it reads the shaders. */
fun looksLikeWindowsDll(header: ByteArray): Boolean =
    header.size >= 2 && header[0] == 'M'.code.toByte() && header[1] == 'Z'.code.toByte()

/**
 * Keeps the player's Lossless.dll (their own Lossless Scaling copy) in app-private storage, where the game's
 * frame generation reads it. One file: importing again replaces it; a failed import leaves the old one.
 */
class LosslessDllStore(private val root: File) {
    private val mutex = Mutex()

    val file: File get() = File(root, FILE_NAME)

    suspend fun current(): LosslessDll? = withContext(Dispatchers.IO) {
        file.takeIf { it.isFile }?.let { LosslessDll(it, it.length()) }
    }

    suspend fun import(open: () -> InputStream): LosslessDll = mutex.withLock {
        withContext(Dispatchers.IO) {
            root.mkdirs()
            val staging = File(root, "$FILE_NAME.tmp")
            try {
                open().use { input -> copyChecked(input, staging) }
                if (!staging.renameTo(file)) throw IOException("cannot move the file into place")
                LosslessDll(file, file.length())
            } finally {
                staging.delete()
            }
        }
    }

    suspend fun delete() = mutex.withLock { withContext(Dispatchers.IO) { file.delete() } }

    private fun copyChecked(input: InputStream, destination: File) {
        var written = 0L
        destination.outputStream().use { output ->
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (written == 0L && !looksLikeWindowsDll(buffer.copyOf(read))) {
                    throw LosslessDllImportException("This is not a Windows DLL. Pick Lossless.dll from Lossless Scaling.")
                }
                written += read
                if (written > LOSSLESS_DLL_MAX_BYTES) {
                    throw LosslessDllImportException("The file is too large to be Lossless.dll.")
                }
                output.write(buffer, 0, read)
            }
        }
        if (written < LOSSLESS_DLL_MIN_BYTES) {
            throw LosslessDllImportException("The file is too small to be Lossless.dll.")
        }
    }

    companion object {
        const val FILE_NAME = "Lossless.dll"
    }
}
