package org.rexglue.masseffect.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FrameGenerationTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun dllBytes(size: Long, header: String = "MZ"): ByteArray =
        ByteArray(size.toInt()).also { header.toByteArray().copyInto(it) }

    @Test
    fun offOrWithoutDllPassesNothing() {
        assertTrue(frameGenerationArguments(FrameGenerationSettings(enabled = false), "/x/Lossless.dll").isEmpty())
        assertTrue(frameGenerationArguments(FrameGenerationSettings(enabled = true), null).isEmpty())
    }

    @Test
    fun onPassesTheDllSettingsAndForcesFifo() {
        val arguments = frameGenerationArguments(
            FrameGenerationSettings(enabled = true, flowScale = 75, performance = true),
            "/data/user/0/app/files/lsfg/Lossless.dll",
        )
        assertEquals(
            listOf(
                "--framegen_lsfg_dll=/data/user/0/app/files/lsfg/Lossless.dll",
                "--framegen_flow_scale=75",
                "--framegen_performance=true",
                "--vulkan_allow_present_mode_immediate=false",
                "--vulkan_allow_present_mode_mailbox=false",
                "--vulkan_allow_present_mode_fifo_relaxed=false",
                "--present_own_thread=true",
                "--present_thread_wait_media_max_us=0",
            ),
            arguments,
        )
    }

    @Test
    fun unknownFlowScaleFallsBackTo100() {
        assertEquals(100, flowScaleOrDefault(null))
        assertEquals(100, flowScaleOrDefault(30))
        assertEquals(50, flowScaleOrDefault(50))
    }

    @Test
    fun windowsDllHeader() {
        assertTrue(looksLikeWindowsDll("MZ\u0090".toByteArray()))
        assertFalse(looksLikeWindowsDll("PK".toByteArray()))
        assertFalse(looksLikeWindowsDll(ByteArray(1)))
    }

    @Test
    fun importKeepsAValidDll() = runBlocking {
        val store = LosslessDllStore(folder.newFolder("lsfg"))
        assertNull(store.current())
        val imported = store.import { dllBytes(LOSSLESS_DLL_MIN_BYTES).inputStream() }
        assertEquals(LOSSLESS_DLL_MIN_BYTES, imported.sizeBytes)
        assertNotNull(store.current())
        store.delete()
        assertNull(store.current())
    }

    @Test
    fun badImportsLeaveThePreviousDll() = runBlocking {
        val root = folder.newFolder("lsfg")
        val store = LosslessDllStore(root)
        store.import { dllBytes(LOSSLESS_DLL_MIN_BYTES).inputStream() }
        assertThrows(LosslessDllImportException::class.java) {
            runBlocking { store.import { dllBytes(LOSSLESS_DLL_MIN_BYTES, "PK").inputStream() } }
        }
        assertThrows(LosslessDllImportException::class.java) {
            runBlocking { store.import { dllBytes(1024).inputStream() } }
        }
        assertEquals(LOSSLESS_DLL_MIN_BYTES, store.current()?.sizeBytes)
        assertEquals(listOf(LosslessDllStore.FILE_NAME), root.list()?.toList())
    }
}
