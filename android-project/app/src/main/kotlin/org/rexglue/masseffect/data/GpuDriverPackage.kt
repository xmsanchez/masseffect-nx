package org.rexglue.masseffect.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * A driver package's description: the `meta.json` of the AdrenoTools driver zips (Turnip builds), whose
 * `libraryName` is the driver's file inside the zip. Unknown fields are ignored.
 */
@Serializable
data class GpuDriverMeta(
    val name: String,
    val libraryName: String,
    val description: String = "",
    val author: String = "",
    val driverVersion: String = "",
    val minApi: Int = 0,
)

/** An import that cannot be installed; [message] is shown to the user. */
class GpuDriverImportException(message: String) : Exception(message)

const val DRIVER_META_FILE = "meta.json"

/** Written by the app next to an installed driver: the meta it was installed with. */
const val INSTALLED_META_FILE = "rexglue_driver.json"

private const val MAX_FILE_NAME_LENGTH = 128
private const val MAX_ID_LENGTH = 64
private const val COPY_BUFFER_BYTES = 64 * 1024
const val MAX_DRIVER_PACKAGE_BYTES = 256L * 1024 * 1024

val driverJson = Json { ignoreUnknownKeys = true }

/**
 * A plain file name: no folders, no "." or "..", no separators or NUL. Applied to every zip entry and to
 * `libraryName` before either is joined to a folder or handed to the native loader.
 */
fun isFlatFileName(name: String): Boolean =
    name.isNotEmpty() && name.length <= MAX_FILE_NAME_LENGTH && name != "." && name != ".." &&
        '/' !in name && '\\' !in name && '\u0000' !in name

/**
 * Extracts a driver zip into [targetDir] (which must exist and be empty). Rejects folders, nested paths and our own
 * [INSTALLED_META_FILE], and stops once [maxBytes] have actually been written (the sizes a zip declares are not
 * trusted). Returns the extracted file names.
 */
fun extractDriverZip(input: InputStream, targetDir: File, maxBytes: Long = MAX_DRIVER_PACKAGE_BYTES): List<String> {
    val names = mutableListOf<String>()
    var written = 0L
    val buffer = ByteArray(COPY_BUFFER_BYTES)
    ZipInputStream(input).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            val name = entry.name
            if (entry.isDirectory || !isFlatFileName(name)) {
                throw GpuDriverImportException("The zip holds a folder or an unsafe name ($name): not a driver package.")
            }
            if (name == INSTALLED_META_FILE || name in names) {
                throw GpuDriverImportException("The zip holds an unexpected or repeated file ($name).")
            }
            File(targetDir, name).outputStream().use { out ->
                while (true) {
                    val read = zip.read(buffer)
                    if (read < 0) break
                    written += read
                    if (written > maxBytes) {
                        throw GpuDriverImportException("The zip is larger than ${maxBytes / (1024 * 1024)} MB.")
                    }
                    out.write(buffer, 0, read)
                }
            }
            names += name
        }
    }
    if (names.isEmpty()) throw GpuDriverImportException("The zip is empty.")
    return names
}

/**
 * The driver described by the extracted files: `meta.json` when there is one, otherwise the zip's only `.so` (named
 * after its file). Checks that the library is a plain `.so` name that was extracted and that this Android version is
 * new enough ([sdkInt] = Build.VERSION.SDK_INT).
 */
fun resolveDriverMeta(extracted: List<String>, readMeta: () -> String?, sdkInt: Int): GpuDriverMeta {
    val metaText = if (DRIVER_META_FILE in extracted) readMeta() else null
    val meta = if (metaText != null) {
        runCatching { driverJson.decodeFromString(GpuDriverMeta.serializer(), metaText) }
            .getOrElse { throw GpuDriverImportException("meta.json cannot be read: ${it.message}") }
    } else {
        val libraries = extracted.filter { it.endsWith(".so") }
        val library = libraries.singleOrNull()
            ?: throw GpuDriverImportException("No meta.json and not exactly one .so file in the zip.")
        GpuDriverMeta(name = library.removeSuffix(".so"), libraryName = library)
    }
    if (!isFlatFileName(meta.libraryName) || !meta.libraryName.endsWith(".so")) {
        throw GpuDriverImportException("meta.json names an invalid driver library (${meta.libraryName}).")
    }
    if (meta.libraryName !in extracted) {
        throw GpuDriverImportException("The driver library ${meta.libraryName} is not in the zip.")
    }
    if (meta.minApi > sdkInt) {
        throw GpuDriverImportException("This driver needs Android API ${meta.minApi}; this device has API $sdkInt.")
    }
    return meta
}

/** Folder name for an installed driver: its name and version, reduced to [A-Za-z0-9._-]. */
fun driverId(meta: GpuDriverMeta): String {
    val raw = listOf(meta.name, meta.driverVersion).filter { it.isNotBlank() }.joinToString("-")
    val cleaned = raw.replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_', '.').take(MAX_ID_LENGTH)
    return cleaned.ifEmpty { "driver" }
}
