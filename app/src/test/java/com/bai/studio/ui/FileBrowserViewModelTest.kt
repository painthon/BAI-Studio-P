package com.bai.studio.ui

import com.bai.studio.ble.DeviceFileSystem
import com.bai.studio.domain.model.FileEntry
import com.bai.studio.domain.model.StorageInfo
import com.bai.studio.ui.viewmodel.ClipboardOp
import com.bai.studio.ui.viewmodel.FileBrowserViewModel
import com.bai.studio.ui.viewmodel.FileSortField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class FileBrowserViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var fileSystem: DeviceFileSystem

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        fileSystem = mock()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `createFolder createFile rename move copy delete and saveSelectedFile delegate to DeviceFileSystem`() = runTest(testDispatcher) {
        val sampleFile = FileEntry(name = "test.txt", path = "/test.txt", isDirectory = false, size = 5)
        whenever(fileSystem.listDirectory(any())).thenReturn(Result.success(listOf(sampleFile)))
        whenever(fileSystem.getStorageInfo()).thenReturn(Result.success(StorageInfo(internalTotal = 0, internalFree = 0, externalTotal = 1024, externalFree = 512, hasSdCard = true)))
        whenever(fileSystem.createDirectory(any())).thenReturn(Result.success(Unit))
        whenever(fileSystem.writeFile(any(), any())).thenReturn(Result.success(12L))
        whenever(fileSystem.readFileBytes(any())).thenReturn(Result.success("hello".toByteArray()))
        whenever(fileSystem.rename(any(), any())).thenReturn(Result.success(Unit))
        whenever(fileSystem.move(any(), any())).thenReturn(Result.success(Unit))
        whenever(fileSystem.copy(any(), any())).thenReturn(Result.success(Unit))
        whenever(fileSystem.delete(any(), any())).thenReturn(Result.success(Unit))

        val vm = FileBrowserViewModel(fileSystem).apply { computeDispatcher = testDispatcher }
        advanceUntilIdle()

        assertEquals("/", vm.state.value.currentPath)
        assertEquals(1, vm.state.value.entries.size)

        vm.createFolder("loot")
        advanceUntilIdle()
        verify(fileSystem).createDirectory("/loot")

        vm.createFile("notes.txt", "abc")
        advanceUntilIdle()
        verify(fileSystem).writeFile("/notes.txt", "abc")

        vm.onEntryClick(sampleFile)
        advanceUntilIdle()
        assertEquals("hello", vm.state.value.fileContent)
        assertFalse(vm.state.value.isBinaryFile)

        vm.setEditing(true)
        vm.saveSelectedFile("updated text")
        advanceUntilIdle()
        verify(fileSystem).writeFile("/test.txt", "updated text")
        assertFalse(vm.state.value.isEditing)
        assertEquals("updated text", vm.state.value.fileContent)

        vm.saveSelectedFileAs("backup.txt", "backup text")
        advanceUntilIdle()
        verify(fileSystem).writeFile("/backup.txt", "backup text")

        vm.renameEntry(sampleFile, "renamed.txt")
        advanceUntilIdle()
        verify(fileSystem).rename("/test.txt", "renamed.txt")

        vm.moveEntry(sampleFile, "/archive/")
        advanceUntilIdle()
        verify(fileSystem).move("/test.txt", "/archive/test.txt")

        vm.copyEntry(sampleFile, "/copy_test.txt")
        advanceUntilIdle()
        verify(fileSystem).copy("/test.txt", "/copy_test.txt")

        vm.deleteEntry(sampleFile)
        advanceUntilIdle()
        verify(fileSystem).delete("/test.txt", false)
        vm.deleteEntry(vm.state.value.selectedFile!!)
        advanceUntilIdle()
        verify(fileSystem).delete("/backup.txt", false)
        assertNull(vm.state.value.selectedFile)
    }

    @Test
    fun `binary file opens in read-only hex preview and blocks text editing`() = runTest(testDispatcher) {
        val binFile = FileEntry(name = "payload.bin", path = "/payload.bin", isDirectory = false, size = 4)
        val rawBytes = byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte())
        whenever(fileSystem.listDirectory(any())).thenReturn(Result.success(listOf(binFile)))
        whenever(fileSystem.getStorageInfo()).thenReturn(Result.success(StorageInfo(0, 0, hasSdCard = true)))
        whenever(fileSystem.readFileBytes("/payload.bin")).thenReturn(Result.success(rawBytes))

        val vm = FileBrowserViewModel(fileSystem).apply { computeDispatcher = testDispatcher }
        advanceUntilIdle()

        vm.onEntryClick(binFile)
        advanceUntilIdle()

        assertTrue(vm.state.value.isBinaryFile)
        assertNull(vm.state.value.fileContent)
        assertNotNull(vm.state.value.hexPreview)
        assertTrue(vm.state.value.hexPreview!!.contains("DE AD BE EF"))

        vm.setEditing(true)
        assertFalse(vm.state.value.isEditing)
        assertNotNull(vm.state.value.error)
    }

    @Test
    fun `multi-select clipboard paste and batch delete work across directories`() = runTest(testDispatcher) {
        val folder = FileEntry(name = "PortalTemplates", path = "/PortalTemplates", isDirectory = true)
        val fileA = FileEntry(name = "a.sub", path = "/a.sub", isDirectory = false, size = 10)
        val fileB = FileEntry(name = "b.ir", path = "/b.ir", isDirectory = false, size = 50)
        whenever(fileSystem.listDirectory("/")).thenReturn(Result.success(listOf(folder, fileA, fileB)))
        whenever(fileSystem.listDirectory("/PortalTemplates")).thenReturn(Result.success(emptyList()))
        whenever(fileSystem.getStorageInfo()).thenReturn(Result.success(StorageInfo(0, 0, hasSdCard = true)))
        whenever(fileSystem.move(any(), any())).thenReturn(Result.success(Unit))
        whenever(fileSystem.delete(any(), any())).thenReturn(Result.success(Unit))
        whenever(fileSystem.writeFileBytes(any(), any())).thenReturn(Result.success(3L))

        val vm = FileBrowserViewModel(fileSystem).apply { computeDispatcher = testDispatcher }
        advanceUntilIdle()

        // Sort by size descending (folders always stay first)
        vm.setSort(FileSortField.SIZE)
        vm.setSort(FileSortField.SIZE)
        assertEquals("PortalTemplates", vm.state.value.entries[0].name)
        assertEquals("b.ir", vm.state.value.entries[1].name)
        assertEquals("a.sub", vm.state.value.entries[2].name)

        // Multi-select + cut + navigate + paste
        vm.toggleEntrySelection(fileA)
        assertTrue(vm.state.value.isMultiSelectMode)
        vm.stageCut(listOf(fileA))
        assertEquals(ClipboardOp.CUT, vm.state.value.clipboard?.operation)

        vm.navigateToPath("/PortalTemplates")
        advanceUntilIdle()
        vm.pasteClipboardHere()
        advanceUntilIdle()
        verify(fileSystem).move("/a.sub", "/PortalTemplates/a.sub")
        assertNull(vm.state.value.clipboard)

        // Import bytes
        vm.importFile("upload.sub", byteArrayOf(1, 2, 3))
        advanceUntilIdle()
        verify(fileSystem).writeFileBytes(eq("/PortalTemplates/upload.sub"), any())

        // Batch delete back in /
        vm.navigateToPath("/")
        advanceUntilIdle()
        vm.selectAllEntries(listOf("/a.sub", "/b.ir"))
        vm.deleteSelectedEntries()
        advanceUntilIdle()
        verify(fileSystem).delete("/a.sub", false)
        verify(fileSystem).delete("/b.ir", false)
        assertFalse(vm.state.value.isMultiSelectMode)
    }
}
