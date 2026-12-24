package com.onyxlens.helix.api

import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerStack
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

private const val MAX_LOOKUPS = 4

/** What compose puts after the stack's name: `-<service>-<n>`, or with underscores from compose v1. */
private val SERVICE_AND_NUMBER = Regex("""[-_].+[-_]\d+""")

internal fun DockerContainer.bareName(): String = name.removePrefix("/")

/**
 * Container name to stack name, for the containers that do not say it themselves: Termix lists them without.
 *
 * Compose names a container `<stack>-<service>-<n>`. A stack whose [DockerStack.serviceCount] matches those names is
 * settled. Every other stack is looked up, because a container can have a name of its own, and that answer is
 * final. An answer can take a container from another stack that looked settled, so this goes on until nothing
 * changes; no stack is looked up twice. A stack without an answer keeps every container that starts with its name,
 * and a stack that is not deployed has none.
 *
 * [lookUp] gives the names of a stack's containers, or nothing when Termix cannot say.
 */
internal suspend fun stackMembers(
    stacks: List<DockerStack>,
    containers: List<DockerContainer>,
    lookUp: suspend (stackName: String) -> List<String>,
): Map<String, String> {
    val names = containers.filter { it.stackName.isNullOrBlank() }.map { it.bareName() }
    val open = stacks.filter { it.containers.isEmpty() && it.serviceCount > 0 }
    val deployed = stacks.filter { it.containers.isNotEmpty() || it.serviceCount > 0 }.map { it.name }
    val asked = mutableSetOf<String>()
    val answers = mutableMapOf<String, String>()
    while (true) {
        val byName = ownersByName(names - answers.keys, deployed - answers.values.toSet())
        val byCompose = byName.filter { (name, stack) -> name.removePrefix(stack).matches(SERVICE_AND_NUMBER) }
        val counts = byCompose.values.groupingBy { it }.eachCount()
        val settled = open.filter { it.serviceCount == counts[it.name] }.map { it.name }.toSet()
        val ask = open.map { it.name }.filter { it !in settled && it !in asked }
        if (ask.isEmpty()) return byName.filter { (name, stack) -> stack !in settled || name in byCompose } + answers
        asked += ask
        answers += lookUpAll(ask, lookUp)
    }
}

/** The stack with the longest name that a container's name starts with. */
private fun ownersByName(names: List<String>, stacks: List<String>): Map<String, String> {
    val longestFirst = stacks.filter { it.isNotBlank() }.sortedByDescending { it.length }
    return names.mapNotNull { name ->
        longestFirst.firstOrNull { name.startsWith("$it-") || name.startsWith("${it}_") }?.let { name to it }
    }.toMap()
}

private suspend fun lookUpAll(
    stacks: List<String>,
    lookUp: suspend (stackName: String) -> List<String>,
): List<Pair<String, String>> = coroutineScope {
    val gate = Semaphore(MAX_LOOKUPS)
    stacks.map { stack ->
        async { gate.withPermit { lookUp(stack) }.map { it.removePrefix("/") to stack } }
    }.awaitAll().flatten()
}
