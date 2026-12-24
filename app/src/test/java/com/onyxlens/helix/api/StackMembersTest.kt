package com.onyxlens.helix.api

import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerStack
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class StackMembersTest {

    private val asked = mutableListOf<String>()

    /** [services] is what Termix answers; a stack that is not in it gets no answer. */
    private suspend fun members(
        totals: Map<String, Int>,
        containers: List<String>,
        services: Map<String, List<String>> = emptyMap(),
    ): Map<String, String> = stackMembers(
        stacks = totals.map { (name, total) -> DockerStack(name = name, serviceCount = total) },
        containers = containers.map { DockerContainer(id = it, name = "/$it") },
        lookUp = { asked += it; services[it].orEmpty() },
    )

    @Test
    fun anAnswerThatTakesAContainerFromASettledStack_asksThatStackToo() = runTest {
        // "app-db-cache-1" is db-cache of "app", but reads like the one container of "app-db".
        val members = members(
            totals = mapOf("app" to 2, "app-db" to 1),
            containers = listOf("app-web-1", "app-db-cache-1", "pg"),
            services = mapOf("app" to listOf("app-web-1", "app-db-cache-1"), "app-db" to listOf("pg")),
        )
        assertEquals(mapOf("app-web-1" to "app", "app-db-cache-1" to "app", "pg" to "app-db"), members)
        assertEquals(listOf("app", "app-db"), asked)
    }

    @Test
    fun aContainerThatAnAnswerLeavesOut_canStillBelongToTheShorterName() = runTest {
        val members = members(
            totals = mapOf("app" to 1, "app-db" to 2),
            containers = listOf("app-db-cache-1", "pg", "pg-backup"),
            services = mapOf("app-db" to listOf("pg", "pg-backup")),
        )
        assertEquals("app", members["app-db-cache-1"])
        assertEquals("app-db", members["pg"])
    }

    @Test
    fun aSettledStack_doesNotTakeALooseContainerWithASimilarName() = runTest {
        val members = members(totals = mapOf("media" to 1), containers = listOf("media-sonarr-1", "media-backup"))
        assertEquals(mapOf("media-sonarr-1" to "media"), members)
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun withoutAnyAnswer_eachStackIsAskedOnceAndTheNamesDecide() = runTest {
        val members = members(
            totals = mapOf("app" to 5, "app-db" to 5),
            containers = listOf("app-web-1", "app-db_pg_1", "app-tool", "other"),
        )
        assertEquals(mapOf("app-web-1" to "app", "app-db_pg_1" to "app-db", "app-tool" to "app"), members)
        assertEquals(listOf("app", "app-db"), asked)
    }

    @Test
    fun aStackThatIsNotDeployed_takesNoContainersAndIsNotAskedFor() = runTest {
        val members = members(mapOf("media" to 0), listOf("media-backup", "media-sonarr-1", "other"))
        assertEquals(emptyMap<String, String>(), members)
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun aStackThatIsNotDeployed_doesNotHideAContainerFromTheShorterName() = runTest {
        val members = members(mapOf("app" to 1, "app-db" to 0), listOf("app-db-cache-1"))
        assertEquals(mapOf("app-db-cache-1" to "app"), members)
        assertEquals(emptyList<String>(), asked)
    }
}
