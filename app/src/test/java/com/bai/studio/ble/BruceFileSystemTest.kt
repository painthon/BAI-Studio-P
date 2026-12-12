package com.bai.studio.ble

import com.bai.studio.data.repository.CaptureCache
import com.bai.studio.security.SecurityUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class BruceFileSystemTest {

    @Test
    fun `CliDirectoryParser parses real LilyGO Bruce storage list output`() {
        val output = """
            COMMAND: storage list /
            bruce.conf	1827
            brucePins.conf	1734
            PortalTemplates	<DIR>
            ProbeData	<DIR>
            [F] signal one.sub 4096
            #
        """.trimIndent()

        val entries = CliDirectoryParser.parse(output, "/")
        assertEquals(5, entries.size)
        assertEquals("bruce.conf", entries[0].name)
        assertEquals("/bruce.conf", entries[0].path)
        assertEquals(1827L, entries[0].size)
        assertTrue(entries[2].isDirectory)
        assertEquals("/PortalTemplates", entries[2].path)
        assertTrue(entries[3].isDirectory)
        assertEquals("/ProbeData", entries[3].path)
        assertEquals("signal one.sub", entries[4].name)
        assertEquals(4096L, entries[4].size)
    }

    @Test
    fun `CliDirectoryParser detectCliError catches ERR and firmware errors without false positives`() {
        assertNotNull(CliDirectoryParser.detectCliError("COMMAND: storage read /PortalTemplates/logpk-nl.html\nERR: File is too big\n#"))
        assertNotNull(CliDirectoryParser.detectCliError("Error: Failed to open directory"))
        assertNotNull(CliDirectoryParser.detectCliError("No SD card mounted"))
        assertNull(CliDirectoryParser.detectCliError("COMMAND: storage list /\nPortalTemplates\t<DIR>\nbruce.conf\t1827\n#"))
        assertNull(CliDirectoryParser.detectCliError("Empty"))
    }

    @Test
    fun `BruceFileSystem maps legacy sdcard paths to Bruce root and fails cleanly on CLI errors`() = runTest {
        val multiplexer: BruceTransportMultiplexer = mock()
        whenever(multiplexer.activeTransport).thenReturn(MutableStateFlow(ActiveTransport.BLE))
        whenever(multiplexer.executeCommand("storage list \"/\""))
            .thenReturn(Result.success("COMMAND: storage list /\nPortalTemplates\t<DIR>\n#"))
        whenever(multiplexer.executeCommand("storage list \"/missing\""))
            .thenReturn(Result.success("Error: Directory does not exist"))
        whenever(multiplexer.executeCommand("storage mkdir \"/bad\""))
            .thenReturn(Result.success("Failed to create directory"))

        val fs = BruceFileSystem(multiplexer, SecurityUtils(), CaptureCache())

        val rootRes = fs.listDirectory("/sdcard")
        assertTrue(rootRes.isSuccess)
        assertEquals("/PortalTemplates", rootRes.getOrThrow().single().path)

        val listRes = fs.listDirectory("/missing")
        assertTrue(listRes.isFailure)

        val mkdirRes = fs.createDirectory("/sdcard/bad")
        assertTrue(mkdirRes.isFailure)
    }

    @Test
    fun `BruceFileSystem copy falls back to read and write when storage copy unsupported`() = runTest {
        val multiplexer: BruceTransportMultiplexer = mock()
        val payload = "Filetype: Flipper SubGhz Key File".toByteArray()
        whenever(multiplexer.activeTransport).thenReturn(MutableStateFlow(ActiveTransport.WIFI))
        whenever(multiplexer.executeCommand("storage copy \"/a.sub\" \"/b.sub\""))
            .thenReturn(Result.success("Unknown command"))
        whenever(multiplexer.readFile("/a.sub")).thenReturn(Result.success(payload))
        whenever(multiplexer.writeFile("/b.sub", payload)).thenReturn(Result.success(Unit))

        val fs = BruceFileSystem(multiplexer, SecurityUtils(), CaptureCache())
        val result = fs.copy("/sdcard/a.sub", "/sdcard/b.sub")

        assertTrue(result.isSuccess)
        verify(multiplexer).writeFile("/b.sub", payload)
    }
}
