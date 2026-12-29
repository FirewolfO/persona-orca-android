package persona.feature.agents

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import persona.core.contracts.api.*

class OrcaDirectoryPanesTest {
    private val folder = AgentWorkspace(machineId = "desk", source = "orca", sourceId = "a", cwd = "/books", title = "Stories")
    private val plain = PaneItem("orca:one", "pane:orca:one", "editor", "a", foreground = "editor")
    private val host = PaneHost("orca", workspaces = listOf(PaneSpace("a", cwd = folder.cwd), PaneSpace("b", cwd = folder.cwd)),
        tabs = listOf(PaneTab("editor", "a", "First"), PaneTab("editor", "b", "Second")),
        panes = listOf(plain, PaneItem("orca:two", tabId = "split", workspaceId = "a", sessionId = "live"),
            PaneItem("orca:three", workspaceId = "b", agentSession = "stopped")))
    private fun index(vararg hosts: PaneHost) = OrcaPaneIndex("desk", PanesResponse(hosts.toList()))

    @Test fun matchesHostComputerAndIdentityAndPreservesEachTerminalRoute() {
        val rows = index(host, host.copy(kind = "herdr"))
        val items = rows.terminals(folder)
        assertEquals(listOf("pane:orca:one", "live"), items.map { it.route.sessionId })
        assertEquals("editor", items.first().program)
        assertEquals("First", items.first().label)
        assertTrue(items.none { it.route.resume })
        assertEquals("stopped", rows.terminals(folder.copy(sourceId = "b")).single().route.sessionId)
        assertTrue(rows.terminals(folder.copy(machineId = "other")).isEmpty())
        assertTrue(rows.terminals(folder.copy(source = "herdr")).isEmpty())
        assertTrue(rows.terminals(folder.copy(sourceId = "gone")).isEmpty())
        assertTrue(rows.terminals(folder.copy(cwd = "/other")).isEmpty())
        assertTrue(rows.terminals(folder.copy(available = false)).isEmpty())
    }

    @Test fun neverGuessesAcrossConflictingSpacesOrPanes() {
        assertTrue(index(host, host).terminals(folder).isEmpty())
        assertTrue(index(host.copy(workspaces = host.workspaces + host.workspaces.first())).terminals(folder).isEmpty())
        assertTrue(index(host.copy(panes = listOf(plain, plain.copy(workspaceId = "b")))).terminals(folder).isEmpty())
        assertTrue(index(host.copy(panes = listOf(plain.copy(terminal = "pane:other")))).terminals(folder).isEmpty())
    }

    @Test fun unsupportedReadOnlyAndFailedFetchDoNotOpenTerminals() = runTest {
        var listed = false
        var writable = false
        var calls = 0
        val service = object : TerminalPanes {
            override val available = flowOf(true)
            override fun lists(machineId: String) = listed
            override fun canWrite(machineId: String) = writable
            override suspend fun newTab(machineId: String, workspaceId: String, kind: String?, cwd: String?) = error("No writes")
            override suspend fun panes(machineId: String): PanesResponse {
                calls++
                if (calls == 1) error("Unavailable")
                if (calls == 2) return PanesResponse(listOf(host))
                throw CancellationException("Left page")
            }
        }
        assertEquals(OrcaPaneRead.Unavailable, readOrcaPanes(service, "desk"))
        listed = true
        assertEquals(OrcaPaneRead.Unavailable, readOrcaPanes(service, "desk"))
        assertEquals(0, calls)
        writable = true
        assertEquals(OrcaPaneRead.Failed, readOrcaPanes(service, "desk"))
        assertTrue(readOrcaPanes(service, "desk") is OrcaPaneRead.Loaded)
        assertTrue(runCatching { readOrcaPanes(service, "desk") }.exceptionOrNull() is CancellationException)
    }
}
