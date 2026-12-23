package com.onyxlens.helix.testmode

import com.onyxlens.helix.core.model.TermixHost
import java.util.Base64
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

private const val MAX_READ_SIZE = 500L * 1024 * 1024
private const val SAMPLE_SIZE = 8192
private const val FIRST_PRINTABLE = 32
private const val PERCENT = 100
private const val NUL: Byte = 0
private const val SECONDS = 1000
private val TEXT_CONTROLS = setOf<Byte>(9, 10, 13)

private class FakeFile(val path: String, val text: String? = null, val size: Long = text.orEmpty().length.toLong()) {
    val isFolder = text == null && size == 0L
    val name = path.substringAfterLast('/')
}

/** The replies of Plugin-File-Manager (`index.ts`, `list-routes.ts`, `content-routes.ts`). Writes are dropped. */
internal object TermixFileReplies {
    private const val LOCKED = "/lost+found"

    private val tree: Map<String, List<FakeFile>> = mapOf(
        "/" to listOf("/etc", LOCKED, "/opt", "/srv").map { FakeFile(it) },
        "/etc" to listOf(FakeFile("/etc/hostname", "core\n"), FakeFile("/etc/motd", "Welcome to the test homelab\n")),
        "/opt" to listOf(FakeFile("/opt/app")),
        "/opt/app" to listOf(
            // Colour codes are control bytes, and two of them make Termix send the file as base64.
            FakeFile("/opt/app/build.log", "\u001b[32mok\u001b[0m compiled\n\u001b[31mfailed\u001b[0m tests\n"),
            // One control byte in a file this short is over 1%.
            FakeFile("/opt/app/bell.txt", "ding\u0007\n"),
            FakeFile("/opt/app/disk.img", size = 2 * MAX_READ_SIZE),
            FakeFile("/opt/app/notes.txt", "Fake contents of /opt/app/notes.txt\n"),
        ),
        "/srv" to emptyList(),
    )

    fun connect(host: TermixHost): Reply {
        val up = host.isUp()
        return Reply(
            if (up) OK else SERVER_ERROR,
            buildJsonObject {
                put("status", if (up) "success" else "error")
                put("message", if (up) "SSH connection established" else "Timed out while waiting for handshake")
                putJsonArray("connectionLogs") {}
            },
        )
    }

    fun answer(hostId: Long, call: String, path: String): Reply = when (call) {
        "listFiles" -> list(path.trimEnd('/').ifEmpty { "/" })
        "readFile" -> read(path)
        "writeFile" -> done("File written successfully", "File written: $path", path)
        "uploadFileStream" -> done("File uploaded successfully", "File uploaded: $path", path)
        "transferToHost" -> Reply(OK, buildJsonObject { put("transferId", "test-transfer-$hostId") })
        else -> notFound()
    }

    private fun list(path: String): Reply {
        if (path == LOCKED) {
            return Reply(
                FORBIDDEN,
                buildJsonObject {
                    put("error", "Permission denied: Cannot access $path")
                    put("needsSudo", true)
                    put("path", path)
                },
            )
        }
        val files = tree[path] ?: return Reply(
            NOT_FOUND,
            buildJsonObject {
                put("error", "Could not read this folder: ls: cannot access '$path': No such file or directory")
                put("listFailed", true)
            },
        )
        return Reply(
            OK,
            buildJsonObject {
                putJsonArray("files") {
                    files.forEach {
                        addJsonObject {
                            put("name", it.name)
                            put("type", if (it.isFolder) "directory" else "file")
                            if (!it.isFolder) put("size", it.size)
                            put("modified", "Nov 14 22:13")
                            put("modifiedTimestamp", TestFixtures.NOW / SECONDS)
                            put("permissions", if (it.isFolder) "drwxr-xr-x" else "-rw-r--r--")
                            put("owner", "1000")
                            put("group", "1000")
                            put("path", it.path)
                            put("executable", false)
                        }
                    }
                }
                put("path", path)
            },
        )
    }

    private fun read(path: String): Reply {
        val file = tree.values.flatten().firstOrNull { it.path == path }
        return when {
            file == null -> Reply(
                NOT_FOUND,
                buildJsonObject {
                    put("error", "File not found")
                    put("fileNotFound", true)
                },
            )
            file.isFolder -> failed(BAD_REQUEST, "Path is not a regular file")
            file.size > MAX_READ_SIZE -> Reply(
                BAD_REQUEST,
                buildJsonObject {
                    put("error", "File exceeds the editor read limit. Use download instead.")
                    put("fileSize", file.size)
                    put("maxSize", MAX_READ_SIZE)
                    put("tooLarge", true)
                },
            )
            else -> {
                val bytes = file.text.orEmpty().toByteArray()
                val binary = detectBinary(bytes)
                Reply(
                    OK,
                    buildJsonObject {
                        put("path", path)
                        put("content", if (binary) Base64.getEncoder().encodeToString(bytes) else file.text)
                        put("encoding", if (binary) "base64" else "utf8")
                    },
                )
            }
        }
    }

    /**
     * `detectBinary` in the plugin. In the first 8 KB two control bytes are enough, or one when that is over 1% of
     * them. A NUL counts twice.
     */
    private fun detectBinary(bytes: ByteArray): Boolean {
        val sample = bytes.take(SAMPLE_SIZE)
        val controls = sample.count { it in 0 until FIRST_PRINTABLE && it !in TEXT_CONTROLS }
        val nuls = sample.count { it == NUL }
        return controls + nuls > 1 || controls * PERCENT > sample.size
    }

    private fun done(message: String, toast: String, path: String) = Reply(
        OK,
        buildJsonObject {
            put("message", message)
            put("path", path)
            putJsonObject("toast") {
                put("type", "success")
                put("message", toast)
            }
        },
    )
}
