package com.onyxlens.helix.testmode

import com.onyxlens.helix.core.model.TermixHost
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** `docker compose pull` of a large image. */
internal const val SLOW_PULL_MS = 25_000L

/** `docker stop` waits 10 seconds for a container that ignores the signal, then kills it. */
internal const val SLOW_STOP_MS = 11_000L

private const val STACKS_ROOT = "/opt/stacks"

private class FakeContainer(val id: String, val name: String, val running: Boolean, val ports: String = "")

/** [managed] is false for a compose project outside the stacks folder: Termix lists it but has no file for it. */
private class FakeStack(val name: String, val managed: Boolean, val containers: List<FakeContainer>) {
    val running = containers.count { it.running }
    val state = if (running == 0) "stopped" else if (running == containers.size) "running" else "partial"
    val composeFile = if (managed) "compose.yaml" else "/srv/compose/$name/docker-compose.yml"
}

private class FakeEngine(val stacks: List<FakeStack>, val loose: List<FakeContainer> = emptyList()) {
    val containers = stacks.flatMap { it.containers } + loose
}

/** The replies of Plugin-Docker (`routes.ts`, `stacks.ts`, `connect.ts`). Actions change nothing. */
internal object TermixDockerReplies {
    private val plex = FakeContainer("c1media01", "media-plex-1", running = true, ports = "192.0.2.10:32400->32400/tcp")
    private val grafana = FakeContainer("c1mon0002", "monitoring-grafana-1", running = false)

    private val engines = mapOf(
        1L to FakeEngine(
            stacks = listOf(
                // `docker compose ls` knows it, the stacks folder does not.
                FakeStack("legacy", managed = false, listOf(FakeContainer("c1leg0001", "legacy-wiki-1", running = true))),
                FakeStack("media", managed = true, listOf(plex, FakeContainer("c1media02", "media-sonarr-1", running = true))),
                FakeStack(
                    "monitoring",
                    managed = true,
                    // container_name is set, so the name does not start with the stack's.
                    listOf(FakeContainer("c1mon0001", "prometheus", running = true), grafana),
                ),
            ),
            loose = listOf(
                FakeContainer("c1loose01", "watcher", running = true),
                FakeContainer("c1loose02", "backup", running = false),
            ),
        ),
        2L to FakeEngine(
            listOf(FakeStack("storage", managed = true, listOf(FakeContainer("c2stor001", "storage-samba-1", running = true)))),
        ),
    )

    fun connect(host: TermixHost): Reply = when {
        !host.isUp() -> Reply(
            SERVER_ERROR,
            buildJsonObject {
                put("success", false)
                put("message", "Timed out while waiting for handshake")
                putJsonArray("connectionLogs") {}
            },
        )
        host.id !in engines -> failed(
            FORBIDDEN,
            "Docker is not enabled for this host. Enable it in Host Settings.",
            code = "DOCKER_DISABLED",
        )
        else -> success {
            put("status", "success")
            putJsonArray("connectionLogs") {}
        }
    }

    fun keepalive(): Reply = success { put("connected", true) }

    /** [path] without the session: `containers`, `containers/{id}/{action}`, `stacks/{name}` and so on. */
    fun answer(hostId: Long, method: String, path: List<String>, body: JsonObject, onlyRunning: Boolean): Reply {
        val engine = engines[hostId] ?: return notFound()
        val name = path.getOrNull(1)
        val call = path.getOrNull(2)
        return when {
            path.first() == "containers" && name == null -> Reply(OK, containerList(engine, onlyRunning))
            path.first() == "containers" -> container(engine.containers.firstOrNull { it.id == name }, call)
            path.first() != "stacks" -> notFound()
            name == null -> Reply(OK, stackList(engine))
            else -> {
                val stack = engine.stacks.firstOrNull { it.name == name } ?: return failed(NOT_FOUND, "Stack not found")
                when {
                    call == null && method == "GET" -> Reply(OK, stackDetail(stack))
                    call == "compose" -> saveCompose(stack, body)
                    call == "action" -> stackAction(stack, body.text("action"))
                    else -> notFound()
                }
            }
        }
    }

    private fun containerList(engine: FakeEngine, onlyRunning: Boolean): JsonArray = buildJsonArray {
        engine.containers.filter { it.running || !onlyRunning }.forEach {
            addJsonObject {
                put("id", it.id)
                put("name", it.name)
                put("image", it.image())
                put("status", it.status())
                put("state", it.state())
                put("ports", it.ports)
                put("created", "2023-11-11 22:13:20 +0000 UTC")
            }
        }
    }

    private fun container(container: FakeContainer?, call: String?): Reply = when {
        container == null -> failed(NOT_FOUND, "Container not found", code = "CONTAINER_NOT_FOUND", success = false)
        call == "logs" -> success { put("logs", logs(container)) }
        container === grafana && call in setOf("start", "restart") ->
            failed(SERVER_ERROR, PORT_IN_USE, success = false)
        else -> success(if (container === plex && call == "stop") SLOW_STOP_MS else 0) {
            put("message", "Container $call succeeded")
        }
    }

    private fun logs(container: FakeContainer): String =
        "2023-11-14T22:13:20Z ${container.name} started\n2023-11-14T22:13:21Z listening on :8080\n"

    private fun stackList(engine: FakeEngine): JsonObject = buildJsonObject {
        put("root", STACKS_ROOT)
        putJsonArray("stacks") {
            engine.stacks.forEach {
                addJsonObject {
                    put("name", it.name)
                    put("managed", it.managed)
                    put("state", it.state)
                    put("running", it.running)
                    put("total", it.containers.size)
                    put("composeFile", it.composeFile)
                }
            }
        }
    }

    private fun stackDetail(stack: FakeStack): JsonObject = buildJsonObject {
        put("name", stack.name)
        put("managed", stack.managed)
        // Both are null for a stack Termix does not manage.
        put("composeFile", stack.composeFile.takeIf { stack.managed })
        put("compose", composeYaml(stack.name).takeIf { stack.managed })
        put("env", null as String?)
        putJsonArray("declaredServices") { if (stack.managed) stack.containers.forEach { add(it.service()) } }
        putJsonArray("services") {
            stack.containers.forEach {
                addJsonObject {
                    put("service", it.service())
                    put("name", it.name)
                    put("id", it.id)
                    put("image", it.image())
                    put("state", it.state())
                    put("status", it.status())
                    put("health", "")
                    put("ports", it.ports)
                }
            }
        }
        put("state", stack.state)
        put("running", stack.running)
        put("total", stack.containers.size)
    }

    private fun saveCompose(stack: FakeStack, body: JsonObject): Reply = when {
        body.text("content").isNullOrBlank() -> failed(BAD_REQUEST, "Compose file is empty")
        !stack.managed -> failed(NOT_FOUND, "Stack not found")
        else -> success {}
    }

    private fun stackAction(stack: FakeStack, action: String?): Reply {
        if (action !in STACK_ACTIONS) return failed(BAD_REQUEST, "Invalid action")
        if (grafana in stack.containers && action in setOf("deploy", "start", "restart")) {
            val output = " Container ${grafana.name}  Starting\n$PORT_IN_USE\n"
            return Reply(
                SERVER_ERROR,
                buildJsonObject {
                    put("error", output.trim())
                    put("output", output)
                },
            )
        }
        val slow = plex in stack.containers && action == "pull"
        return success(if (slow) SLOW_PULL_MS else 0) { put("output", " ${stack.name} $action done\n") }
    }

    private fun composeYaml(stack: String): String =
        "services:\n  $stack:\n    image: example/$stack:latest\n    restart: unless-stopped\n"

    private fun FakeContainer.service() = name.substringAfter('-').substringBefore('-')
    private fun FakeContainer.image() = "example/${service()}:latest"
    private fun FakeContainer.state() = if (running) "running" else "exited"
    private fun FakeContainer.status() = if (running) "Up 3 days" else "Exited (0) 2 hours ago"

    private const val PORT_IN_USE = "Error response from daemon: driver failed programming external connectivity on " +
        "endpoint monitoring-grafana-1: Bind for 192.0.2.10:3000 failed: port is already allocated"

    private val STACK_ACTIONS = setOf(
        "deploy", "redeploy", "pull", "start", "stop", "restart", "pause", "unpause", "down", "destroy",
    )
}

internal fun success(delayMs: Long = 0, more: JsonObjectBuilder.() -> Unit): Reply =
    Reply(OK, buildJsonObject { put("success", true); more() }, delayMs)

/** Some routes add `success: false` to the error and some do not. */
internal fun failed(status: Int, error: String, code: String? = null, success: Boolean? = null): Reply =
    Reply(
        status,
        buildJsonObject {
            success?.let { put("success", it) }
            put("error", error)
            code?.let { put("code", it) }
        },
    )
