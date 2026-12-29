package persona.feature.agents

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import persona.core.contracts.Machine
import persona.core.contracts.Session
import persona.core.contracts.api.AgentWorkspace
import persona.core.domain.sort.*

class OrcaDirectoryTreeTest {
    private val computer = Machine("desk", "Desk", online = true, engine = "orca")
    private fun entry(id: String, parent: String?, rank: Int) = AgentWorkspace(
        machineId = computer.id, source = "orca", sourceId = id, title = id, index = rank,
        projectId = "books", projectName = "Books", cwd = "/books", parentSourceId = parent,
    )
    private val root = entry("Stories", null, 1)
    private val child = entry("Chapter", "Stories", 3)
    private val leaf = entry("Draft", "Chapter", 4)
    private val sibling = entry("Notes", null, 2)
    private val rows = listOf(child, sibling, leaf, root)
    private val session = AgentSession(Session(machineId = computer.id, sessionId = "edit", title = "Edit chapter",
        state = "working", status = "working", spaceKind = "orca", spaceId = leaf.sourceId, cwd = leaf.cwd))

    @Test fun repositoryOwnsTheWholeSubtreeWhileFoldersFoldIndependently() {
        val settings = AgentListSettings(workspaces = rows)
        fun entries(vararg folded: String) = agentTreeEntries(
            buildAgentList(listOf(session), listOf(computer), settings = settings.copy(folded = folded.toSet())), "", idleRepos = true)
        val open = entries()
        val groups = open.filterIsInstance<TreeGroupEntry>().map { it.group }
        assertEquals(listOf("Books", "Stories", "Chapter", "Draft", "Notes"), groups.map { it.title.shown })
        assertEquals(listOf(0, 1, 2, 3, 4, 1), repoCardSlots(open).values.map { it.level })
        assertEquals(groups, groups.withReachableHeadings())
        assertEquals(listOf("Books", "Stories", "Notes"),
            entries(groups[1].id).filterIsInstance<TreeGroupEntry>().map { it.group.title.shown })
        assertEquals(4, entries(groups[2].id).size)
        assertEquals(1, entries(groups[0].id).size)
    }

    @Test fun catalogKeepsEmptyFoldersOnFailureAndDropsThemOnSuccessfulRemoval() = runTest {
        val service = PaseoCatalogTestService().also { it.rows = rows }
        val catalog = AgentsWorkspaceCatalog()
        suspend fun refresh(): List<AgentWorkspace> {
            catalog.refresh(service, emptyList(), listOf(computer.id to true))
            return catalog.listed.first()
        }
        assertEquals(rows.toSet(), refresh().toSet())
        service.failure = IllegalStateException("offline")
        assertTrue(refresh().let { it.size == rows.size && it.all { w -> w.available == false } })
        service.failure = null
        service.rows = listOf(sibling)
        assertEquals(listOf(sibling), refresh())
    }
}
