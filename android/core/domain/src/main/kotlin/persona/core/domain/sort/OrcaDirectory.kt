package persona.core.domain.sort

import persona.core.contracts.api.AgentWorkspace

/**
 * A sidebar position or lineage distinguishes a directory from a legacy, pin-only catalog.
 * Keep the whole computer's directory, including isolated roots. Never guess between duplicate identities.
 */
fun List<AgentWorkspace>.orcaDirectoryRows(): List<AgentWorkspace> {
    val rows = filter { it.source == "orca" && it.machineId.isNotBlank() && it.sourceId.isNotBlank() && it.cwd.isNotBlank() }
    val machines = rows.filter { it.index != null || !it.parentSourceId.isNullOrBlank() }.mapTo(mutableSetOf()) { it.machineId }
    if (machines.isEmpty()) return emptyList()
    return rows.filter { it.machineId in machines }.groupBy { it.repoWorkspaceKey }.values.mapNotNull { it.singleOrNull() }
}

/** Keep the path to a result, without bringing along its siblings or any filtered-out sessions. */
internal fun AgentListSettings.orcaDirectoryFor(shown: Set<Triple<String, String, String>>): List<AgentWorkspace> {
    val directory = orcaDirectory.filter { machineFilter.isEmpty() || it.machineId == machineFilter }
    if (directory.isEmpty()) return emptyList()
    val search = (workspaceQuery ?: query).takeIf(String::isNotEmpty)?.let { AgentQuery.parse(it) }
    val all = quick == AgentQuickFilter.All
    if (all && search == null) return directory
    val byKey = directory.associateBy { it.repoWorkspaceKey }
    val keep = mutableSetOf<AgentWorkspace>()
    for (row in directory) {
        if (row.repoWorkspaceKey !in shown && !(all && search?.matchesWorkspace(row) == true)) continue
        var current: AgentWorkspace? = row
        while (current != null && keep.add(current)) {
            current = byKey[Triple(row.machineId, row.source, current.parentSourceId ?: break)]
        }
    }
    return keep.toList()
}

private val sidebarOrder = compareBy(PinsFirst) { row: AgentWorkspace -> row.nativePin }
    .thenBy { it.index ?: Int.MAX_VALUE }.thenBy { it.title }.thenBy { it.sourceId }

/**
 * Walk one computer in sidebar order. A parent can be in another project, so only roots choose their
 * repository. The explicit stack bounds call depth. Orphans are roots; a cycle gets one deterministic root.
 */
internal fun orcaDirectoryRepos(
    directory: List<AgentWorkspace>,
    assigned: Map<AgentWorkspace?, List<AgentSession>>,
): List<AgentRepo> = directory.groupBy { it.machineId }.flatMap { (machine, local) ->
    val sorted = local.sortedWith(sidebarOrder)
    val byId = sorted.associateBy { it.sourceId }
    val children = sorted.groupBy { row -> row.parentSourceId?.takeIf { it in byId && it != row.sourceId } }
    val visited = mutableSetOf<String>()
    val projects = linkedMapOf<String, MutableList<AgentWorktree>>()
    for (root in children[null].orEmpty() + sorted) {
        if (root.sourceId in visited) continue
        val project = root.projectId?.takeIf(String::isNotBlank) ?: root.projectPath?.takeIf(String::isNotBlank) ?: root.cwd
        val trees = projects.getOrPut(project) { mutableListOf() }
        val stack = ArrayDeque<Pair<AgentWorkspace, Int>>()
        stack.addLast(root to 1)
        while (stack.isNotEmpty()) {
            val (row, depth) = stack.removeLast()
            if (!visited.add(row.sourceId)) continue
            val nested = children[row.sourceId].orEmpty().filter { it.sourceId !in visited }
            val branch = row.branch?.takeIf(String::isNotBlank)
            val name = row.title.ifBlank { branch ?: row.cwd.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').ifBlank { UnnamedRepo } }
            trees += AgentWorktree("tree/catalog/$machine/orca/${row.sourceId}", name, row.cwd, row.isMain == true,
                assigned[row].orEmpty(), branch, workspace = row, pin = row.nativePin,
                hasChildren = nested.isNotEmpty(), directoryDepth = depth)
            for (child in nested.asReversed()) stack.addLast(child to depth + 1)
        }
    }
    projects.map { (project, trees) ->
        val root = checkNotNull(trees.first().workspace)
        val path = root.projectPath?.takeIf(String::isNotBlank) ?: root.cwd
        val name = root.projectName?.takeIf(String::isNotBlank) ?: path.trimEnd('/').substringAfterLast('/').ifBlank { UnnamedRepo }
        AgentRepo("repo/catalog/$machine/orca/$project", machine, name, path, trees, catalogProject = true)
    }
}
