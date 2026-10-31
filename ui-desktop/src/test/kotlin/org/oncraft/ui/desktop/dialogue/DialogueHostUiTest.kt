package org.oncraft.ui.desktop.dialogue

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.app.slices.root.RootSlices
import org.oncraft.dialogue.model.Dialogue
import org.oncraft.dialogue.model.DialogueAction
import org.oncraft.dialogue.model.DialogueChoice
import org.oncraft.dialogue.model.DialogueNode
import org.oncraft.i18n.MessagesRegistry
import org.oncraft.ui.desktop.uitest.uiTest
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class DialogueHostUiTest {
    @Test
    fun `start failure outside facility is displayed without creating a session`() {
        val root = dialogueRoot(facilityId = null)
        val probe = DialogueProbe()
        try {
            uiTest {
                setContent { DialogueHostFixture(root, probe) }
                waitForIdle()

                onNodeWithText("Dialogue requires the player to be inside a facility").assertExists()
            }

            assertNull(probe.sessionId)
        } finally {
            root.session.close()
        }
    }

    @Test
    fun `choices use current player state instead of the compose snapshot`() {
        val root = dialogueRoot(facilityId = "earth_spaceport")
        val probe = DialogueProbe()
        try {
            runBlocking {
                val player = root.session.playerEngine.current().getOrThrow()
                    as org.oncraft.player.model.PlayerState.Active
                if (!player.activities.isActive("patrol_sol")) {
                    root.session.interactions.acceptActivity("patrol_sol").getOrThrow()
                }
            }

            uiTest {
                setContent { DialogueHostFixture(root, probe) }
                waitForIdle()

                onNodeWithText("Взять патруль Sol-Sirius").assertDoesNotExist()
                onNodeWithText("До свидания").assertExists()
            }
        } finally {
            root.session.close()
        }
    }

    @Test
    fun `failed activity action is displayed and does not advance or refresh`() {
        val root = dialogueRoot(facilityId = "earth_spaceport")
        root.registry.dialogue.register(dialogueWithMissingActivity())
        val probe = DialogueProbe()
        try {
            uiTest {
                setContent { DialogueHostFixture(root, probe) }
                waitForIdle()
                onNodeWithText("Accept missing activity").performClick()
                waitForIdle()

                onNodeWithText("Activity not found: missing_activity").assertExists()
                onNodeWithText("Accepted").assertDoesNotExist()
            }

            assertEquals(0, probe.tick)
            assertEquals(0, probe.refreshes)
            assertEquals(0, probe.backs)
        } finally {
            root.session.close()
        }
    }

    @Test
    fun `close failure is displayed without clearing or navigating`() {
        val root = dialogueRoot(facilityId = "earth_spaceport")
        val probe = DialogueProbe()
        try {
            uiTest {
                setContent { DialogueHostFixture(root, probe) }
                waitForIdle()
                val sessionId = assertNotNull(probe.sessionId)
                root.domain.dialogueEngine.closeSession(sessionId)

                onNodeWithText("Close").performClick()
                waitForIdle()

                onNodeWithText("No active session: $sessionId").assertExists()
            }

            assertEquals(0, probe.clears)
            assertEquals(0, probe.backs)
            assertNotNull(probe.sessionId)
        } finally {
            root.session.close()
        }
    }

    @Composable
    private fun DialogueHostFixture(root: RootSlices, probe: DialogueProbe) {
        DialogueHost(
            dialogueId = "earth_spaceport_hub",
            npcId = "dispatcher",
            root = root,
            messages = MessagesRegistry.forLocale("en"),
            player = null,
            sessionId = probe.sessionId,
            tick = probe.tick,
            scope = rememberCoroutineScope(),
            onSessionCreated = { probe.sessionId = it },
            onSessionCleared = {
                probe.clears++
                probe.sessionId = null
            },
            onTickAdvance = { probe.tick++ },
            onPlayerRefresh = { probe.refreshes++ },
            onBack = { probe.backs++ },
        )
    }

    private class DialogueProbe {
        var sessionId by mutableStateOf<String?>(null)
        var tick by mutableStateOf(0)
        var refreshes = 0
        var clears = 0
        var backs = 0
    }

    private fun dialogueWithMissingActivity() = Dialogue(
        id = "earth_spaceport_hub",
        title = "Test hub",
        startNodeId = "start",
        nodes = mapOf(
            "start" to DialogueNode(
                id = "start",
                text = "Start",
                choices = listOf(
                    DialogueChoice(
                        id = "accept",
                        text = "Accept missing activity",
                        actions = listOf(DialogueAction.StartActivity("missing_activity")),
                        nextNodeId = "accepted",
                    ),
                ),
            ),
            "accepted" to DialogueNode(id = "accepted", text = "Accepted"),
        ),
    )

    private fun dialogueRoot(facilityId: String?): RootSlices {
        val content = "../content"
        mapOf(
            "oncraft.templates.dir" to "$content/templates",
            "oncraft.items.dir" to "$content/items",
            "oncraft.markets.dir" to "$content/markets",
            "oncraft.galaxy.dir" to "$content/galaxy",
            "oncraft.blueprints.dir" to "$content/blueprints",
            "oncraft.dialogues.dir" to "$content/dialogues",
            "oncraft.activities.dir" to "$content/activities",
            "oncraft.systems.dir" to "$content/systems",
            "oncraft.factions.dir" to "$content/factions",
            "oncraft.assets.dir" to "$content/assets",
            "oncraft.assetDefaults.dir" to "$content/blueprints/defaults",
            "oncraft.modules.dir" to "$content/modules",
            "oncraft.hulls.dir" to "$content/hulls",
            "oncraft.aiProfiles.dir" to "$content/ai_profiles",
            "oncraft.stats.dir" to "$content/stats",
            "oncraft.social.dir" to "$content/social",
        ).forEach { (key, value) -> System.setProperty(key, value) }
        val root = runBlocking { RootSlices.bootstrap(emptyArray()) }
        runBlocking {
            val galaxy = root.content.galaxySource.load().getOrThrow()
            root.domain.galaxyEngine.start(galaxy).getOrThrow()
            if (facilityId != null) {
                root.domain.galaxyEngine.land("earth").getOrThrow()
                root.domain.galaxyEngine.enterFacility(facilityId).getOrThrow()
            }
        }
        return root
    }
}
