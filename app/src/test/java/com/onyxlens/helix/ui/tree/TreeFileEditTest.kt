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

/** Ordinary files in Tree are read-only and never write back to the host. */
@OptIn(ExperimentalCoroutinesApi::class)
class TreeFileEditTest {

    private val repo = FakeWorkspaceTreeRepository()
    private val entry = SftpEntry(name = "app.log", path = "/app.log")

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun aFileThatIsNotText_marksItsLockAndNeverWrites() = runTest {
        val tree = TreeViewModel(repo)
        listOf(
            SftpFileContent(path = entry.path, content = "G1szMm1vaw==", encoding = "base64"),
            SftpFileContent(path = entry.path, content = "caf\uFFFD"),
        ).forEach {
            repo.file = it
            tree.openFile(1, entry)
            val open = checkNotNull(tree.uiState.value.fileEdit)
            assertEquals(TextLock.NOT_TEXT, open.lock)
            assertEquals("app.log", open.name)
            tree.dismissFile()
            assertNull(tree.uiState.value.fileEdit)
            assertNull(repo.lastWrittenFile)
        }
    }

    @Test
    fun aTextFile_opensForReadingAndClosesCleanly() = runTest {
        val tree = TreeViewModel(repo)
        repo.file = SftpFileContent(path = entry.path, content = "hello")
        tree.openFile(1, entry)
        val open = checkNotNull(tree.uiState.value.fileEdit)
        assertNull(open.lock)
        assertEquals("hello", open.content)
        tree.dismissFile()
        assertNull(tree.uiState.value.fileEdit)
        assertNull(repo.lastWrittenFile)
    }
}
