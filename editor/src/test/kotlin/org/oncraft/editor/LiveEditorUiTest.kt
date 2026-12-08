package org.oncraft.editor

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.jupiter.api.Test
import org.oncraft.editor.data.EditorConnectionState
import org.oncraft.editor.data.EditorSceneSource
import org.oncraft.editor.data.EditorScenes
import org.oncraft.editor.data.EditorSourceEvent
import org.oncraft.editor.data.EditorSourceMode
import org.oncraft.editor.data.EditorSourceState
import org.oncraft.editor.data.EditorSourceStatus
import org.oncraft.editor.data.LiveSceneMapper
import org.oncraft.editor.model.ConsoleLevel
import org.oncraft.editor.model.EditorScene
import org.oncraft.editor.ui.EditorApp
import org.oncraft.render.api.RenderBody
import org.oncraft.render.api.RenderBodyKind
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class LiveEditorUiTest {

    private val liveScene: EditorScene = LiveSceneMapper().map(
        RenderSnapshot(
            sequence = 12,
            tick = 480,
            systemId = "sol",
            worldPhase = RenderWorldPhase.PLANNING,
            ships = listOf(
                RenderShip(
                    id = "player",
                    player = true,
                    position = RenderPoint(1f, 2f),
                    heading = 0.5,
                    speed = 0.0,
                    hullHp = 84,
                    maxHullHp = 100,
                    shieldHp = 0,
                    maxShieldHp = 0,
                    modelId = "scout",
                ),
            ),
            bodies = listOf(
                RenderBody(
                    id = "earth",
                    kind = RenderBodyKind.PLANET,
                    position = RenderPoint(10f, 20f),
                    radius = 120f,
                    modelId = "earth",
                ),
            ),
        ),
    )

    private val connected = EditorSourceStatus(
        mode = EditorSourceMode.LIVE,
        connection = EditorConnectionState.CONNECTED,
        detail = "connected · seq 12 · tick 480",
        sequence = 12,
        tick = 480,
    )

    @Test
    fun `live status tree selection and inspector values`() = editorUiTest {
        setContent {
            EditorApp(
                liveSource = StubEditorSource(liveScene, connected),
                initialMode = EditorSourceMode.LIVE,
            )
        }
        waitForIdle()

        onNodeWithText("LIVE · CONNECTED").assertExists()
        onNodeWithTag("live-status").assertExists()
        onNodeWithText("connected · seq 12 · tick 480").assertExists()
        assertTrue(
            onAllNodesWithText("seq 12 · tick 480").fetchSemanticsNodes().isNotEmpty(),
            "viewport and inspector must show the latest snapshot tick",
        )
        onNodeWithText("1 bodies · 1 ships").assertExists()

        onNodeWithTag("tree-node:ship:player").performClick()
        onNodeWithTag("entity-name").assertTextEquals("player")
        onNodeWithText("Hull").assertExists()
        onNodeWithText("84 / 100").assertExists()
    }

    @Test
    fun `live scene renders unknown properties as em dash`() = editorUiTest {
        setContent {
            EditorApp(
                initialScene = EditorScenes.unboundScene,
                sceneCatalog = listOf(EditorScenes.unboundScene),
                liveSource = StubEditorSource(
                    EditorScenes.unboundScene,
                    connected.copy(connection = EditorConnectionState.CONNECTING, detail = "connecting to render bridge"),
                ),
                initialMode = EditorSourceMode.LIVE,
            )
        }
        waitForIdle()

        onNodeWithText("LIVE · CONNECTING").assertExists()
        onNodeWithText("No scene attached").assertExists()
        onNodeWithText("12.4k tris").assertDoesNotExist()
        onNodeWithText("1,600 m").assertDoesNotExist()
        val dashes = onAllNodesWithText("—").fetchSemanticsNodes()
        assertTrue(dashes.size >= 3, "unknown live values must render as em dashes, found ${dashes.size}")
    }

    @Test
    fun `demo and live switch swaps sources without writes`() = editorUiTest {
        setContent {
            EditorApp(liveSource = StubEditorSource(liveScene, connected))
        }

        onNodeWithText("Verdant Basin").assertExists()
        onNodeWithText("PROTOTYPE · DEMO DATA").assertExists()

        onNodeWithContentDescription("source:live").performClick()
        waitForIdle()
        onNodeWithText("LIVE · CONNECTED").assertExists()
        onNodeWithTag("tree-node:ship:player").assertExists()
        onNodeWithText("Read-only live values").assertExists()

        onNodeWithContentDescription("source:demo").performClick()
        waitForIdle()
        onNodeWithText("Verdant Basin").assertExists()
        onNodeWithText("PROTOTYPE · DEMO DATA").assertExists()
    }

    @Test
    fun `source protocol errors reach the console`() = editorUiTest {
        val message = "render protocol INCOMPATIBLE_SCHEMA: Expected 1 but received 9"
        setContent {
            EditorApp(
                liveSource = StubEditorSource(
                    scene = liveScene,
                    status = connected.copy(
                        connection = EditorConnectionState.ERROR,
                        detail = "protocol error INCOMPATIBLE_SCHEMA",
                    ),
                    logs = listOf(EditorSourceEvent.Log(ConsoleLevel.ERROR, message)),
                ),
                initialMode = EditorSourceMode.LIVE,
            )
        }
        waitForIdle()

        onNodeWithText(message).assertExists()
    }
}

private class StubEditorSource(
    scene: EditorScene,
    status: EditorSourceStatus,
    logs: List<EditorSourceEvent.Log> = emptyList(),
) : EditorSceneSource {
    override val mode: EditorSourceMode = EditorSourceMode.LIVE
    override val state: StateFlow<EditorSourceState> = MutableStateFlow(EditorSourceState(status, scene))
    override val events: SharedFlow<EditorSourceEvent> =
        MutableSharedFlow<EditorSourceEvent>(replay = 32, extraBufferCapacity = 32).apply {
            logs.forEach(::tryEmit)
        }

    override fun start() = Unit

    override fun stop() = Unit
}
