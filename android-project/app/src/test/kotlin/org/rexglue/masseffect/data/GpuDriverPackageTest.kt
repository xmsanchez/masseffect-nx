package org.rexglue.masseffect.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private const val TURNIP_META =
    """{"schemaVersion":1,"name":"Turnip","description":"Mesa","author":"x","packageVersion":"1","vendor":"Mesa","driverVersion":"25.1.0","minApi":28,"libraryName":"vulkan.ad07XX.so"}"""

private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
    val bytes = ByteArrayOutputStream()
    ZipOutputStream(bytes).use { zip ->
        entries.forEach { (name, data) ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(data)
            zip.closeEntry()
        }
    }
    return bytes.toByteArray()
}

private fun turnipZip() = zipOf("meta.json" to TURNIP_META.toByteArray(), "vulkan.ad07XX.so" to ByteArray(1024) { 7 })

private inline fun expectImportError(block: () -> Unit) {
    try {
        block()
        fail("expected GpuDriverImportException")
    } catch (_: GpuDriverImportException) {
    }
}

class GpuDriverPackageTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun flatNamesOnly() {
        assertTrue(isFlatFileName("vulkan.ad07XX.so"))
        listOf("", ".", "..", "a/b.so", "a\\b.so", "../x.so", "/abs.so", "nul\u0000.so", "x".repeat(129)).forEach {
            assertFalse(it, isFlatFileName(it))
        }
    }

    @Test
    fun extractsFlatZip() {
        val dir = temp.newFolder()
        val names = extractDriverZip(ByteArrayInputStream(turnipZip()), dir)
        assertEquals(listOf("meta.json", "vulkan.ad07XX.so"), names)
        assertEquals(1024L, File(dir, "vulkan.ad07XX.so").length())
    }

    @Test
    fun rejectsNestedFoldersAndOwnMetaName() {
        expectImportError { extractDriverZip(ByteArrayInputStream(zipOf("lib/x.so" to ByteArray(1))), temp.newFolder()) }
        expectImportError { extractDriverZip(ByteArrayInputStream(zipOf("../x.so" to ByteArray(1))), temp.newFolder()) }
        expectImportError {
            extractDriverZip(ByteArrayInputStream(zipOf(INSTALLED_META_FILE to ByteArray(1))), temp.newFolder())
        }
        expectImportError { extractDriverZip(ByteArrayInputStream(zipOf()), temp.newFolder()) }
    }

    @Test
    fun capCountsWrittenBytes() {
        expectImportError {
            extractDriverZip(ByteArrayInputStream(zipOf("big.so" to ByteArray(4096))), temp.newFolder(), maxBytes = 1000)
        }
    }

    @Test
    fun metaFromJsonOrSingleLibrary() {
        val meta = resolveDriverMeta(listOf("meta.json", "vulkan.ad07XX.so"), { TURNIP_META }, sdkInt = 35)
        assertEquals("Turnip", meta.name)
        assertEquals("vulkan.ad07XX.so", meta.libraryName)
        assertEquals("Turnip-25.1.0", driverId(meta))
        val fallback = resolveDriverMeta(listOf("libvulkan_freedreno.so", "notes.txt"), { null }, sdkInt = 35)
        assertEquals("libvulkan_freedreno.so", fallback.libraryName)
    }

    @Test
    fun metaRejections() {
        expectImportError { resolveDriverMeta(listOf("a.so", "b.so"), { null }, 35) }
        expectImportError { resolveDriverMeta(listOf("meta.json"), { "not json" }, 35) }
        expectImportError {
            resolveDriverMeta(listOf("meta.json", "x.so"), { """{"name":"n","libraryName":"../x.so"}""" }, 35)
        }
        expectImportError { resolveDriverMeta(listOf("meta.json"), { """{"name":"n","libraryName":"x.so"}""" }, 35) }
        expectImportError {
            resolveDriverMeta(listOf("meta.json", "x.so"), { """{"name":"n","libraryName":"x.so","minApi":36}""" }, 35)
        }
    }

    @Test
    fun idsAreSafeFolderNames() {
        assertEquals("Turnip_v25_R2-1.0", driverId(GpuDriverMeta("Turnip v25 R2", "x.so", driverVersion = "1.0")))
        assertEquals("driver", driverId(GpuDriverMeta("../..", "x.so")))
    }

    @Test
    fun repositoryInstallsReplacesListsAndDeletes() = runBlocking {
        val root = temp.newFolder("gpu_drivers")
        val repository = GpuDriverRepository(root, sdkInt = 35)
        val first = repository.import { ByteArrayInputStream(turnipZip()) }
        assertEquals("Turnip-25.1.0", first.id)
        // Same id again: replaced through the backup swap, no leftovers.
        repository.import { ByteArrayInputStream(turnipZip()) }
        val listed = repository.list()
        assertEquals(listOf("Turnip-25.1.0"), listed.map { it.id })
        assertEquals("Turnip 25.1.0", listed.single().label)
        assertTrue(root.listFiles()!!.none { it.name.startsWith(".") })
        repository.delete("Turnip-25.1.0")
        assertTrue(repository.list().isEmpty())
    }

    @Test
    fun failedImportLeavesNothingBehind() = runBlocking {
        val root = temp.newFolder("gpu_drivers")
        val repository = GpuDriverRepository(root, sdkInt = 35)
        try {
            repository.import { ByteArrayInputStream(zipOf("a.so" to ByteArray(1), "b.so" to ByteArray(1))) }
            fail("expected GpuDriverImportException")
        } catch (_: GpuDriverImportException) {
        }
        assertTrue(root.listFiles()!!.isEmpty())
    }

    @Test
    fun launchSelectionMustStayInsideTheDriversFolder() {
        val root = temp.newFolder("gpu_drivers")
        val driver = File(root, "Turnip").apply { mkdirs() }
        File(driver, "vulkan.ad07XX.so").writeText("x")
        val sibling = temp.newFolder("gpu_drivers_x")
        File(sibling, "vulkan.ad07XX.so").writeText("x")
        assertEquals(driver.canonicalFile, validateGpuDriverSelection(root, driver.path, "vulkan.ad07XX.so")?.dir)
        assertNull(validateGpuDriverSelection(root, sibling.path, "vulkan.ad07XX.so"))
        assertNull(validateGpuDriverSelection(root, "${driver.path}/../../gpu_drivers_x", "vulkan.ad07XX.so"))
        assertNull(validateGpuDriverSelection(root, root.path, "vulkan.ad07XX.so"))
        assertNull(validateGpuDriverSelection(root, driver.path, "../vulkan.ad07XX.so"))
        assertNull(validateGpuDriverSelection(root, driver.path, "missing.so"))
        assertNull(validateGpuDriverSelection(root, null, "vulkan.ad07XX.so"))
    }
}
