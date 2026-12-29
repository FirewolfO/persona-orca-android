package persona.feature.agents

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import persona.core.contracts.api.*
import persona.core.designsystem.*
import persona.core.designsystem.icons.PersonaIcons
import persona.core.domain.sort.*
import persona.core.moduleapi.SecondaryAction.DirectoryGroupActions
import persona.core.moduleapi.SecondaryAction.DirectoryTerminalHistory
import persona.core.moduleapi.SecondaryPlacementRegion
import persona.core.moduleapi.rememberSecondaryPlacement
import persona.core.navigation.TerminalRoute

/** Use the same pairing-aware service as the terminal browser, including its device and machine gates. */
val LocalOrcaTerminalPanes = staticCompositionLocalOf<TerminalPanes?> { null }

internal data class OrcaTerminal(val route: TerminalRoute, val program: String, val label: String)

/** A tab may contain several panes. The directory id, never the cwd or tab title, determines membership. */
internal class OrcaPaneIndex(private val machine: String, response: PanesResponse) {
    private val host = response.hosts.singleOrNull { it.kind == ORCA_KIND }
    private val spaces = host?.workspaces.orEmpty().groupBy { it.id }
    private val tabs = host?.tabs.orEmpty().associateBy { it.workspaceId to it.id }
    private val items = host?.panes.orEmpty().filter { it.pane.isNotBlank() }
        .groupBy { it.pane }.values.mapNotNull { it.singleOrNull() }.groupBy { it.workspaceId }

    fun terminals(folder: AgentWorkspace): List<OrcaTerminal> {
        if (folder.machineId != machine || folder.source != ORCA_KIND || folder.sourceId.isBlank() || folder.online == false || folder.available == false)
            return emptyList()
        val space = spaces[folder.sourceId]?.singleOrNull() ?: return emptyList()
        if (!space.cwd.isNullOrBlank() && space.cwd != folder.cwd) return emptyList()
        return items[space.id].orEmpty().mapNotNull { pane ->
            val address = TerminalAddress.key(folder.machineId, pane.pane)
            if (pane.terminal.isNotEmpty() && pane.terminal != address.sessionId) return@mapNotNull null
            val tab = tabs[space.id to pane.tabId]
            val program = pane.agent?.trim().orEmpty().ifEmpty { pane.foreground?.trim().orEmpty() }
            val label = tab?.label?.trim().orEmpty().ifEmpty { pane.title?.trim().orEmpty() }
            val session = pane.sessionId?.takeIf(String::isNotBlank) ?: pane.agentSession?.takeIf(String::isNotBlank)
            val route = TerminalRoute(folder.machineId, session ?: address.sessionId,
                if (session == null) listOf(folder.title, label).filter(String::isNotBlank).joinToString(" › ") else "")
            OrcaTerminal(route, program, label)
        }
    }
}

internal sealed interface OrcaPaneRead {
    data object Loading : OrcaPaneRead
    data object Unavailable : OrcaPaneRead
    data object Failed : OrcaPaneRead
    data class Loaded(val index: OrcaPaneIndex) : OrcaPaneRead
}

internal suspend fun readOrcaPanes(service: TerminalPanes?, machine: String): OrcaPaneRead {
    if (service == null || !service.lists(machine) || !service.canWrite(machine)) return OrcaPaneRead.Unavailable
    return try {
        OrcaPaneRead.Loaded(OrcaPaneIndex(machine, service.panes(machine)))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        OrcaPaneRead.Failed
    }
}

internal data class OrcaPaneAccess(val status: OrcaPaneRead, val retry: () -> Unit = {})

/** One inventory per visible computer, independent of the number of rows and the session list refresh. */
@Composable
internal fun rememberOrcaPanes(page: AgentsPageState, available: Boolean, online: Set<String>): Map<String, OrcaPaneAccess> {
    val service = LocalOrcaTerminalPanes.current
    val owner = LocalLifecycleOwner.current
    if (!available || service == null || page.settings.quick != AgentQuickFilter.All) return emptyMap()
    val targets = remember(page.list, page.includeHidden) {
        page.list.groups.mapNotNull { it.worktree?.emptyDirectory }
            .filter { it.online != false && it.available != false && (!it.hiddenByDirectory || page.includeHidden) }
            .map { it.machineId }.distinct()
    }
    val result = mutableMapOf<String, OrcaPaneAccess>()
    for (machine in targets) if (machine in online) key(service, machine) {
        var retry by remember { mutableIntStateOf(0) }
        var read by remember { mutableStateOf<OrcaPaneRead>(OrcaPaneRead.Loading) }
        LaunchedEffect(owner, retry) {
            owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                read = OrcaPaneRead.Loading
                while (true) {
                    read = readOrcaPanes(service, machine)
                    delay(60_000)
                }
            }
        }
        result[machine] = OrcaPaneAccess(read) { retry++ }
    }
    return result
}

@Composable
private fun OrcaPaneRead.label(terminals: List<OrcaTerminal>): String = when (this) {
    OrcaPaneRead.Loading -> stringResource(R.string.agents_orca_reading)
    OrcaPaneRead.Failed -> stringResource(R.string.agents_worktree_retry)
    OrcaPaneRead.Unavailable -> stringResource(R.string.agents_orca_details)
    is OrcaPaneRead.Loaded -> when (terminals.size) {
        0 -> stringResource(R.string.agents_orca_details)
        1 -> listOf(terminals.single().program.take(12), stringResource(R.string.agents_source_terminal))
            .filter(String::isNotBlank).joinToString(" · ")
        else -> stringResource(R.string.agents_orca_terminals, terminals.size)
    }
}

@Composable
internal fun OrcaDirectoryLine(
    group: AgentListGroup, title: String, slot: RepoCardSlot, quiet: Boolean, tally: String?,
    panes: OrcaPaneAccess?, toggle: () -> Unit, longClick: (() -> Unit)?, open: (TerminalRoute) -> Unit,
) {
    val line = group.worktree
    val folder = line?.emptyDirectory
    val read = panes?.status ?: OrcaPaneRead.Unavailable
    val terminals = remember(read, folder) {
        if (folder == null || read !is OrcaPaneRead.Loaded) emptyList() else read.index.terminals(folder)
    }
    var details by remember(folder?.machineId, folder?.sourceId) { mutableStateOf(false) }
    val label = read.label(terminals)
    val enter: () -> Unit = { terminals.singleOrNull()?.let { open(it.route) } ?: run { details = true } }
    val nested = line?.directoryParent == true && !group.folded && terminals.isNotEmpty()
    AgentWorktreeLine(title, main = group.repo == RepoLevel.MainCheckout, folded = group.folded,
        onToggle = toggle, modifier = Modifier.repoCard(slot.first, slot.last && !nested), level = slot.level,
        branch = line?.branch, detached = line?.detached == true, tally = tally,
        quiet = quiet, offline = line?.offline == true, pinned = line?.pinned == true,
        onLongClick = longClick, empty = line?.emptyWorkspace != null, actionsLabel = stringResource(R.string.agents_worktree_actions),
        emptyLabel = label.takeIf { folder != null }, onOpenEmpty = enter.takeIf { folder != null })
    if (nested) AgentRepoTerminalLine(label, slot.level + 1, enter, Modifier.repoCard(false, slot.last))
    if (details && folder != null) OrcaTerminalSheet(folder, title, read, terminals, panes?.retry, { details = false }, open)
}

@Composable
private fun OrcaTerminalSheet(
    folder: AgentWorkspace, title: String, read: OrcaPaneRead, terminals: List<OrcaTerminal>,
    retry: (() -> Unit)?, dismiss: () -> Unit, select: (TerminalRoute) -> Unit,
) {
    val note = when (read) {
        OrcaPaneRead.Loading -> stringResource(R.string.agents_orca_reading)
        OrcaPaneRead.Failed -> stringResource(R.string.agents_orca_failed)
        OrcaPaneRead.Unavailable -> stringResource(R.string.agents_orca_unavailable)
        is OrcaPaneRead.Loaded -> if (terminals.isEmpty()) stringResource(R.string.agents_orca_empty) else null
    }
    val terminal = stringResource(R.string.agents_source_terminal)
    val placement = rememberSecondaryPlacement(SecondaryPlacementRegion.AgentsDirectory)
    val actions = placement.menu<JActionSheetEntry>(buildList {
        terminals.forEachIndexed { i, tab ->
            val label = tab.label.ifBlank { tab.program.ifBlank { terminal } }
            val program = tab.program.takeIf { it.isNotBlank() && it != label }
            add(placement.bind(DirectoryTerminalHistory,
                JActionSheetEntry.Detail("${i + 1}. $label", program, PersonaIcons.terminal) { select(tab.route) }))
        }
        if (retry != null && read != OrcaPaneRead.Loading && terminals.isEmpty())
            add(placement.bind(DirectoryTerminalHistory, JAction(stringResource(R.string.agents_worktree_retry), onClick = retry)))
        workspaceCopyPathAction(folder)?.let { add(placement.bind(DirectoryGroupActions, it)) }
    })
    JActionSheet(actions, dismiss, title = title, note = listOfNotNull(folder.cwd, note).joinToString("\n"))
}
