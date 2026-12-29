package persona.core.domain.sort

import org.junit.Assert.*
import org.junit.Test
import persona.core.contracts.Machine
import persona.core.contracts.Session
import persona.core.contracts.api.AgentWorkspace

class OrcaDirectoryTest {
    private val computer = Machine("desk", "Desk", online = true, engine = "orca")
    private fun folder(id: String, index: Int, parent: String? = null) = AgentWorkspace(
        machineId = computer.id, source = "orca", sourceId = id, parentSourceId = parent, index = index,
        projectId = "p", projectName = "Books", projectPath = "/books", cwd = "/books", title = id, workspaceKind = "git",
    )
    private val root = folder("Stories", 3)
    private val other = folder("Notes", 5)
    private val chapter = folder("Chapter", 2, root.sourceId)
    private val empty = folder("Epilogue", 4, root.sourceId)
    private val leaf = folder("Draft", 1, chapter.sourceId).copy(projectId = "q", projectName = "Other")
    private val catalog = listOf(leaf, other, empty, root, chapter)
    private val agent = AgentSession(Session(machineId = computer.id, sessionId = "s", state = "working", status = "working",
        title = "Edit", cwd = root.cwd, spaceKind = "orca", workspaceId = leaf.sourceId))
    private val settings = AgentListSettings(workspaces = catalog)

    @Test fun sameFolderDifferentIdentitiesAndCrossProjectLineage() {
        val chat = agent.copy(session = agent.session.copy(sessionId = "chat", workspaceId = null, spaceId = root.sourceId))
        val groups = buildAgentList(listOf(chat, agent), listOf(computer), settings = settings).groups
        assertEquals(listOf("Books", "Stories", "Chapter", "Draft", "Epilogue", "Notes"), groups.map { it.title.shown })
        assertEquals(listOf(1, 2, 3, 2, 1), groups.mapNotNull { it.worktree?.directoryDepth })
        assertEquals(listOf(empty, other), groups.mapNotNull { it.worktree?.emptyWorkspace })
        assertEquals(listOf(chat.id, agent.id), groups.flatMap { it.rows }.map { it.id })
        assertEquals(listOf(agent.id), groups.single { it.title.shown == "Draft" }.rows.map { it.id })
        assertTrue(groups.none { it.folded })
    }

    @Test fun searchAndFiltersKeepOnlyMatchesAndTheirParents() {
        fun titles(s: AgentListSettings) = buildAgentList(listOf(agent), listOf(computer), settings = s).groups.map { it.title.shown }
        assertEquals(listOf("Books", "Stories", "Epilogue"), titles(settings.copy(query = "epilogue")))
        val path = listOf("Books", "Stories", "Chapter", "Draft")
        assertEquals(path, titles(settings.copy(query = "Edit")))
        assertEquals(path, titles(settings.copy(quick = AgentQuickFilter.Working)))
        assertEquals(path, titles(settings.copy(workspaceQuery = "Edit")))
        assertTrue(titles(settings.copy(machineFilter = "elsewhere")).isEmpty())
        assertTrue(titles(settings.copy(query = "missing")).isEmpty())
    }

    @Test fun missingParentsCyclesAndDuplicatesCannotLoseOrStealSessions() {
        val broken = listOf(root.copy(parentSourceId = chapter.sourceId), chapter, other.copy(parentSourceId = "missing"),
            empty.copy(parentSourceId = empty.sourceId), leaf, leaf)
        val groups = buildAgentList(listOf(agent), listOf(computer), settings = settings.copy(workspaces = broken)).groups
        assertEquals(setOf("Stories", "Chapter", "Notes", "Epilogue"), groups.filter { it.worktree != null }.map { it.title.shown }.toSet())
        assertEquals(1, groups.sumOf { it.rows.size })
        assertEquals(groups.size, groups.distinctBy { it.id }.size)
    }

    @Test fun sameIdOnAnotherComputerAndUnrelatedSessionsStaySeparate() {
        val second = computer.copy(id = "two")
        val copy = root.copy(machineId = second.id, title = "Another")
        val unrelated = agent.copy(session = agent.session.copy(sessionId = "shell", spaceKind = "herdr"))
        val groups = buildAgentList(listOf(unrelated, agent), listOf(computer, second),
            settings = settings.copy(workspaces = catalog + copy)).groups
        assertEquals(2, groups.sumOf { it.rows.size })
        assertTrue(groups.single { it.title.shown == "Another" }.rows.isEmpty())
        assertNull(groups.single { unrelated in it.rows }.worktree)
        assertEquals("Draft", groups.single { agent in it.rows }.title.shown)
    }

    @Test fun idleSessionsStayVisibleBesideBusyOnesAndRespectExplicitFoldsAndFilters() {
        val idle = agent.copy(session = agent.session.copy(sessionId = "quiet", state = "idle", status = "done"))
        fun draft(rows: List<AgentSession>, options: AgentListSettings = settings) =
            buildAgentList(rows, listOf(computer), settings = options).groups.single { it.title.shown == "Draft" }
        val alone = draft(listOf(idle))
        assertEquals(listOf(idle.id), alone.visibleRows.map { it.id })
        assertNull(alone.idleFold)
        val both = listOf(idle, agent)
        assertEquals(both.map { it.id }.toSet(), draft(both).visibleRows.map { it.id }.toSet())
        assertNull(draft(both).idleFold)
        assertTrue(draft(both, settings.copy(folded = setOf(alone.id))).visibleRows.isEmpty())
        assertEquals(listOf(agent.id), draft(both, settings.copy(quick = AgentQuickFilter.Working)).visibleRows.map { it.id })
    }
}
