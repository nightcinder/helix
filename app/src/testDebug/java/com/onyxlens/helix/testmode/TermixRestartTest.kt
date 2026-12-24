package com.onyxlens.helix.testmode

import com.onyxlens.helix.api.DockerApiClient
import com.onyxlens.helix.api.SftpApiClient
import com.onyxlens.helix.api.WorkspaceTreeRepositoryImpl
import com.onyxlens.helix.core.model.DockerContainerAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import org.junit.Assert.assertNull
import org.junit.Test

/** Termix restarts and forgets every session. The next call of each kind has to work all the same. */
class TermixRestartTest {

    private var server = FakeTermixServer(pause = {})
    private val http = OkHttpClient.Builder().addInterceptor(Interceptor { server.intercept(it) }).build()
    private val workspace = WorkspaceTreeRepositoryImpl(
        dockerApi = DockerApiClient(http, FakeTermixServer.BASE_URL),
        sftpApi = SftpApiClient(http, FakeTermixServer.BASE_URL),
        ioDispatcher = Dispatchers.Unconfined,
    )

    private suspend fun worksAfterARestart(what: String, call: suspend () -> Result<*>) {
        assertNull("$what, first", call().exceptionOrNull())
        server = FakeTermixServer(pause = {})
        assertNull("$what, after the restart", call().exceptionOrNull())
        assertNull(workspace.lastError.value)
    }

    @Test
    fun files() = runTest {
        worksAfterARestart("list") { workspace.browseSftpDirectory(1, "/") }
        worksAfterARestart("read") { workspace.readSftpFile(1, "/opt/app/notes.txt") }
        worksAfterARestart("save") { workspace.writeSftpFile(1, "/opt/app/notes.txt", "Hello") }
        worksAfterARestart("copy") { workspace.transferSftpFileToHost(1, "/etc/motd", 2, "/etc/motd") }
    }

    @Test
    fun docker() = runTest {
        worksAfterARestart("list") { workspace.refreshDockerTree(1) }
        worksAfterARestart("logs") { workspace.fetchContainerLogs(1, "c1mon0001", 50) }
        worksAfterARestart("restart") { workspace.performContainerAction(1, "c1mon0001", DockerContainerAction.RESTART) }
        worksAfterARestart("compose") { workspace.getStackCompose(1, "media") }
    }
}
