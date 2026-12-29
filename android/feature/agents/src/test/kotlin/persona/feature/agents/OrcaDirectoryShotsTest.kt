package persona.feature.agents

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import persona.core.contracts.api.PaneHost
import persona.core.contracts.api.PaneItem
import persona.core.contracts.api.PaneSpace
import persona.core.contracts.api.PanesResponse
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import persona.core.contracts.Machine
import persona.core.contracts.api.AgentWorkspace
import persona.core.designsystem.*
import persona.core.domain.sort.*

@RunWith(AndroidJUnit4::class)
@Config(sdk = [37], qualifiers = "zh-w360dp-h760dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OrcaDirectoryShotsTest {
    @get:Rule val rule = createComposeRule()

    @Test fun emptyLeavesOpenTheExactTerminalOrOfferAChoice() {
        val folder = AgentWorkspace(machineId = "desk", source = "orca", sourceId = "draft", index = 1, cwd = "/books", title = "Draft")
        val list = buildAgentList(emptyList(), listOf(Machine("desk", online = true, engine = "orca")),
            settings = AgentListSettings(workspaces = listOf(folder)))
        val leaf = list.groups.single { it.worktree != null }
        val pane = PaneItem("orca:p", workspaceId = "draft", title = "First", foreground = "editor")
        var items by mutableStateOf(listOf(pane))
        val opened = mutableListOf<String>()
        rule.setContent {
            PersonaTheme(style = AppStyle.Glass, darkTheme = false, reduceMotion = true) {
                val host = PaneHost("orca", workspaces = listOf(PaneSpace("draft", cwd = "/books")), panes = items)
                val read = OrcaPaneRead.Loaded(OrcaPaneIndex("desk", PanesResponse(listOf(host))))
                OrcaDirectoryLine(leaf, "Draft", RepoCardSlot(true, true, 1), false, null, OrcaPaneAccess(read),
                    toggle = { error("A leaf has no children") }, longClick = null, open = { opened += it.sessionId })
            }
        }
        rule.onNodeWithContentDescription("Draft", substring = true).performClick()
        rule.runOnIdle {
            assertEquals(listOf("pane:orca:p"), opened)
            items = listOf(pane, pane.copy(pane = "orca:q", title = "Second"))
        }
        rule.onNodeWithContentDescription("Draft", substring = true).performClick()
        rule.onNodeWithText("2. Second", substring = true).performClick()
        rule.runOnIdle { assertEquals(listOf("pane:orca:p", "pane:orca:q"), opened) }
    }

    @Test fun emptyBranchesExpandAndFoldOnAndroid17() {
        val base = AgentWorkspace(machineId = "desk", source = "orca", cwd = "/books", projectName = "Books")
        val settings = AgentListSettings(workspaces = listOf(
            base.copy(sourceId = "a", index = 1, title = "Stories"),
            base.copy(sourceId = "b", index = 2, title = "Chapter", parentSourceId = "a"),
            base.copy(sourceId = "c", index = 3, title = "Draft", parentSourceId = "b"),
            base.copy(sourceId = "d", index = 4, title = "Notes"),
        ))
        val computers = listOf(Machine("desk", "Desk", online = true, engine = "orca"))
        var dark by mutableStateOf(false)
        var folds by mutableStateOf(emptySet<String>())
        rule.setContent {
            PersonaTheme(style = AppStyle.Glass, darkTheme = dark, reduceMotion = true) {
                val list = buildAgentList(emptyList(), computers, settings = settings.copy(folded = folds))
                val entries = agentTreeEntries(list, "", idleRepos = true)
                val slots = repoCardSlots(entries)
                Column(Modifier.testTag("tree").background(PersonaTheme.palette.background).padding(Tokens.Space.l)) {
                    entries.filterIsInstance<TreeGroupEntry>().forEach { entry ->
                        val group = entry.group
                        val slot = slots.getValue(entry.key)
                        val toggle = { folds = if (group.folded) folds - group.id else folds + group.id }
                        val card = Modifier.repoCard(slot.first, slot.last)
                        if (group.repo == RepoLevel.Repository) AgentRepoHeader(group.title.text(), group.folded, toggle, card)
                        else AgentWorktreeLine(group.title.text(), main = false, folded = group.folded, onToggle = toggle,
                            modifier = card, level = slot.level, empty = group.worktree?.emptyWorkspace != null)
                    }
                }
            }
        }
        val out = File("build/orca-directory-shots").also { it.mkdirs() }
        for (night in listOf(false, true)) {
            rule.runOnIdle { dark = night }
            rule.onNodeWithContentDescription("Draft", substring = true).assertIsDisplayed()
            val image = rule.onNodeWithTag("tree").captureToImage().asAndroidBitmap()
            val file = if (night) "dark.png" else "light.png"
            out.resolve(file).outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            rule.onNodeWithContentDescription("Stories", substring = true).performClick()
            rule.onNodeWithContentDescription("Draft", substring = true).assertDoesNotExist()
            rule.onNodeWithContentDescription("Notes", substring = true).assertIsDisplayed()
            rule.onNodeWithContentDescription("Stories", substring = true).performClick()
        }
    }
}
