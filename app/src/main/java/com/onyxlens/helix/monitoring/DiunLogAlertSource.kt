package com.onyxlens.helix.monitoring

import com.onyxlens.helix.api.SharedConnect
import com.onyxlens.helix.api.isStaleSessionError
import com.onyxlens.helix.core.api.ClearFence
import com.onyxlens.helix.core.api.DockerApi
import com.onyxlens.helix.core.model.AlertSeverity
import com.onyxlens.helix.core.model.AlertSource
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.MonitoringAlert
import com.onyxlens.helix.core.model.MonitoringSourceException
import com.onyxlens.helix.core.model.SiteConfig
import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.tailnet.HomeRouteUnavailableException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException

/**
 * Extracts container image update notifications from Diun logs on [diunHostName] (HELIX_DIUN_HOST) via Termix [DockerApi].
 * Uses the session that Workspace has, else keeps one of its own.
 *
 * It runs with every check, so it must not repeat a login that went wrong: a host can ban the address after a few.
 * After one it waits until the user asks ([retryLogins]) or signs in again. A session that Workspace opens is used
 * meanwhile.
 */
class DiunLogAlertSource(
    private val dockerApi: DockerApi,
    private val existingSessionIdProvider: (hostId: Long) -> String? = { null },
    /** Termix host running the Diun container; blank disables this source. */
    private val diunHostName: String = SiteConfig.diunHost,
) {

    private val ownSessions = ConcurrentHashMap<Long, String>()
    private val failedLogins = ConcurrentHashMap<Long, MonitoringSourceException>()
    private val logins = ConcurrentHashMap<Long, SharedConnect>()
    private val fence = ClearFence()

    fun clearSessions() = fence.clear {
        ownSessions.clear()
        failedLogins.clear()
        logins.clear()
    }

    /** The user asks for a check, so a login that went wrong may be tried once more. */
    fun retryLogins() = failedLogins.clear()

    suspend fun fetchDiunAlerts(hosts: List<TermixHost>): List<MonitoringAlert> {
        if (diunHostName.isBlank()) {
            throw MonitoringSourceException(AlertSource.DIUN, "No host is set for Diun", notSetUp = true)
        }
        if (hosts.isEmpty()) throw MonitoringSourceException(AlertSource.DIUN, "The list of hosts is not there")
        val diunHost = HostKeyMatcher.findMatchingHost(hosts, diunHostName)
            ?: throw MonitoringSourceException(AlertSource.DIUN, "Termix has no host named $diunHostName")

        val startedAt = fence.mark()
        val (sessionId, containers) = runningContainers(diunHost, startedAt)

        val diunContainer = diunAmong(containers)
            ?: throw MonitoringSourceException(AlertSource.DIUN, "Diun is not running on ${diunHost.displayName}")

        val logsResult = try {
            dockerApi.getContainerLogs(sessionId, diunContainer.id, tail = DEFAULT_TAIL_LINES)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw MonitoringSourceException(
                source = AlertSource.DIUN,
                message = "Failed to read Diun logs: ${e.message}",
                cause = e,
            )
        }

        return parseDiunLogs(logsResult.combinedText)
    }

    /** The containers, and the session that gave them. */
    private suspend fun runningContainers(host: TermixHost, startedAt: Int): Pair<String, List<DockerContainer>> {
        // Workspace can still name a session that Termix has lost, so the own one is tried as well.
        listOfNotNull(existingSessionIdProvider(host.id), ownSessions[host.id])
            .filter { it.isNotBlank() }
            .distinct()
            .forEach { known ->
                listOrNull(known)?.let { return known to it }
                ownSessions.remove(host.id, known)
            }
        val new = logins.getOrPut(host.id) { SharedConnect() }.session({
            fence.publish(startedAt) {
                failedLogins[host.id]?.let { throw it }
                ownSessions[host.id]
            }
        }) { logIn(host, startedAt) }
        // Termix also answers a login that waits for a code, with a session that does not work.
        val containers = listOrNull(new) ?: run {
            ownSessions.remove(host.id, new)
            throw loginFailed(host, startedAt, IllegalStateException("The session does not work"))
        }
        return new to containers
    }

    private suspend fun logIn(host: TermixHost, startedAt: Int): String = try {
        val id = dockerApi.connectSsh(host.id).sessionId
        check(id.isNotBlank()) { "Termix gave no session" }
        fence.publish(startedAt) { ownSessions[host.id] = id }
        id
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw loginFailed(host, startedAt, e)
    }

    private fun loginFailed(host: TermixHost, startedAt: Int, e: Exception): MonitoringSourceException {
        val failure = MonitoringSourceException(
            source = AlertSource.DIUN,
            message = "Diun SSH connect failed on ${host.displayName}: ${e.message}",
            cause = e,
        )
        // Nothing reached Termix, so there was no login. Any other failure can be one.
        if (!e.neverReachedTermix()) fence.publish(startedAt) { failedLogins[host.id] = failure }
        return failure
    }

    private fun Throwable.neverReachedTermix(): Boolean = generateSequence(this) { it.cause }.any {
        it is ConnectException || it is NoRouteToHostException || it is UnknownHostException ||
            it is HomeRouteUnavailableException
    }

    /** Null when Termix no longer has the session. Any other error is no reason for a new login. */
    private suspend fun listOrNull(sessionId: String): List<DockerContainer>? = try {
        dockerApi.listContainers(sessionId, all = false)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if ((e as? TermixApiException)?.isStaleSessionError() == true) {
            null
        } else {
            throw MonitoringSourceException(
                source = AlertSource.DIUN,
                message = "Diun container list failed: ${e.message}",
                cause = e,
            )
        }
    }

    /** By its name, else by the name that Compose gives it ("monitoring-diun-1"), else by its image. */
    private fun diunAmong(containers: List<DockerContainer>): DockerContainer? {
        fun named(test: (String) -> Boolean) =
            containers.firstOrNull { test(it.displayName.trim().lowercase(Locale.US)) }
        return named { it == "diun" || it.endsWith("/diun") }
            ?: named(COMPOSE_NAME_REGEX::matches)
            ?: containers.firstOrNull {
                it.image.substringBefore('@').substringAfterLast('/').substringBefore(':') == "diun"
            }
    }

    companion object {
        private const val DEFAULT_TAIL_LINES = 200
        private val COMPOSE_NAME_REGEX = Regex("""(?:.+[-_])?diun[-_]\d+""")
        private val ANSI_ESCAPE_REGEX = Regex("""\u001B\[[0-9;]*[A-Za-z]""")
        private val IMAGE_UPDATE_REGEX = Regex(
            """(?:New image found|Image update found).*?\bimage=([^\s"']+)""",
            RegexOption.IGNORE_CASE,
        )
        private val RFC1123_TIMESTAMP_REGEX = Regex(
            """([A-Z][a-z]{2},\s+\d{1,2}\s+[A-Z][a-z]{2}\s+\d{4}\s+\d{2}:\d{2}:\d{2}\s+[A-Z0-9+-]+)""",
        )
        private val DIUN_NAMED_TZ_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm:ss z", Locale.US)

        /** The log names the image, not the host that runs it, so these alerts carry no host. */
        fun parseDiunLogs(rawLogs: String): List<MonitoringAlert> {
            if (rawLogs.isBlank()) return emptyList()

            val byImage = linkedMapOf<String, MonitoringAlert>()
            for (rawLine in rawLogs.lineSequence()) {
                val strippedMux = stripDockerMuxHeader(rawLine)
                val line = ANSI_ESCAPE_REGEX.replace(strippedMux, "")
                    .trimStart { it <= '\u001F' }
                    .trim()
                if (line.isEmpty()) continue

                val match = IMAGE_UPDATE_REGEX.find(line) ?: continue
                val rawImageTag = match.groupValues[1].trim().trim('"', '\'', ',', ';')
                if (rawImageTag.isEmpty()) continue

                val shortImage = rawImageTag.substringAfterLast('/').ifBlank { rawImageTag }
                val triggeredAtMs = parseDiunTimestamp(line)

                byImage[rawImageTag] = MonitoringAlert(
                    id = "diun:$rawImageTag",
                    source = AlertSource.DIUN,
                    severity = AlertSeverity.INFO,
                    title = "Update: $shortImage",
                    summary = rawImageTag,
                    targetHostName = HostKeyMatcher.UNATTRIBUTED_HOST,
                    triggeredAtEpochMs = triggeredAtMs,
                    state = "available",
                )
            }
            return byImage.values.toList()
        }

        private fun stripDockerMuxHeader(line: String): String {
            if (line.length >= 8 &&
                (line[0] == '\u0001' || line[0] == '\u0002') &&
                line[1] == '\u0000' &&
                line[2] == '\u0000' &&
                line[3] == '\u0000'
            ) {
                return line.substring(8)
            }
            return line
        }

        private fun parseDiunTimestamp(line: String): Long? {
            val match = RFC1123_TIMESTAMP_REGEX.find(line) ?: return null
            val rawTs = match.groupValues[1]
            return runCatching {
                ZonedDateTime.parse(rawTs, DIUN_NAMED_TZ_FORMATTER).toInstant().toEpochMilli()
            }.getOrNull() ?: runCatching {
                ZonedDateTime.parse(rawTs, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
            }.getOrNull()
        }
    }
}
