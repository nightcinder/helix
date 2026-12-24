package com.onyxlens.helix.ui.tree

import com.onyxlens.helix.core.model.SftpEntry
import com.onyxlens.helix.core.model.SftpFileContent
import com.onyxlens.helix.core.model.TextLock
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.state.TreeViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** Tree must not save a file back that it could not read as text. */
@OptIn(ExperimentalCoroutinesApi::class)
class TreeFileEditTest {

    private val repo = FakeWorkspaceTreeRepository()
    private val entry = SftpEntry(name = "app.log", path = "/app.log")

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun aFileThatIsNotText_isOnlyRead() = runTest {
        val tree = TreeViewModel(repo)
        listOf(
            SftpFileContent(path = entry.path, content = "G1szMm1vaw==", encoding = "base64"),
            SftpFileContent(path = entry.path, content = "caf\uFFFD"),
        ).forEach {
            repo.file = it
            tree.openFile(1, entry)
            val edit = checkNotNull(tree.uiState.value.fileEdit)
            assertEquals(TextLock.NOT_TEXT, edit.lock)
            assertEquals("app.log", fileTitle(edit))
            assertEquals("Close", closeFileLabel(edit))
            tree.saveFile(edit, "changed")
            assertNull(repo.lastWrittenFile)
        }
    }

    @Test
    fun aTextFile_isStillSaved() = runTest {
        val tree = TreeViewModel(repo)
        tree.openFile(1, entry)
        tree.saveFile(checkNotNull(tree.uiState.value.fileEdit), "changed")
        assertEquals(Triple(1L, "/app.log", "changed"), repo.lastWrittenFile)
        assertNull(tree.uiState.value.fileEdit)
    }
}
