package org.oncraft.ui.desktop.dialogue

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.launch
import org.oncraft.app.slices.root.RootSlices
import org.oncraft.core.errors.Result
import org.oncraft.dialogue.model.DialogueChoice
import org.oncraft.player.model.PlayerState
import org.oncraft.ui.desktop.DialogueScreen

/**
 * Тонкий Compose-адаптер над InteractionSession для экрана и inline overlay.
 */
@Composable
internal fun DialogueHost(
    dialogueId: String,
    npcId: String,
    root: RootSlices,
    messages: org.oncraft.i18n.Messages,
    player: PlayerState.Active?,
    sessionId: String?,
    tick: Int,
    scope: kotlinx.coroutines.CoroutineScope,
    onSessionCreated: (String) -> Unit,
    onSessionCleared: () -> Unit,
    onTickAdvance: () -> Unit,
    onPlayerRefresh: () -> Unit,
    onBack: () -> Unit,
) {
    val de = root.domain.dialogueEngine
    val interactions = root.session.interactions
    val dialogue = root.registry.dialogue.get(dialogueId)
    var failure by remember(dialogueId) { mutableStateOf<String?>(null) }

    if (dialogue == null) {
        DialogueFailure("Dialogue not found: $dialogueId")
        return
    }

    LaunchedEffect(dialogueId) {
        when (val result = interactions.startDialogue(dialogueId, npcId)) {
            is Result.Success -> {
                failure = null
                onSessionCreated(result.value.sessionId)
            }
            is Result.Failure -> {
                failure = result.error.message ?: "Dialogue start failed"
                System.err.println("[Dialogue] start failed: ${result.error.message}")
            }
        }
    }

    failure?.let {
        DialogueFailure(it)
        return
    }

    val sid = sessionId
    if (sid == null) {
        DialogueLoading()
        return
    }

    val session = de.getSession(sid)
    if (session == null) {
        DialogueFailure("Session lost")
        return
    }

    val choicesResult by produceState<Result<List<DialogueChoice>>?>(
        initialValue = null,
        sid,
        tick,
        player,
    ) {
        value = interactions.dialogueChoices(sid)
    }
    when (val result = choicesResult) {
        null -> DialogueLoading()
        is Result.Failure -> DialogueFailure(result.error.message ?: "Dialogue choices failed")
        is Result.Success -> {
            val node = session.dialogue.findNode(session.state.currentNodeId)
            if (node != null) {
                key(tick) {
                    DialogueScreen(
                        dialogueTitle = session.dialogue.title,
                        currentNode = node,
                        availableChoices = result.value,
                        onChoiceClick = { choiceId ->
                            scope.launch {
                                when (val selected = interactions.chooseDialogue(sid, choiceId)) {
                                    is Result.Success -> {
                                        failure = null
                                        onPlayerRefresh()
                                        if (selected.value.nextNodeId == null) {
                                            onSessionCleared()
                                            onBack()
                                        } else {
                                            onTickAdvance()
                                        }
                                    }
                                    is Result.Failure -> {
                                        failure = selected.error.message ?: "Dialogue choice failed"
                                        System.err.println("[Dialogue] select failed: ${selected.error.message}")
                                    }
                                }
                            }
                        },
                        onClose = {
                            scope.launch {
                                when (val closed = interactions.closeDialogue(sid)) {
                                    is Result.Success -> {
                                        failure = null
                                        onSessionCleared()
                                        onBack()
                                    }
                                    is Result.Failure -> {
                                        failure = closed.error.message ?: "Dialogue close failed"
                                        System.err.println("[Dialogue] close failed: ${closed.error.message}")
                                    }
                                }
                            }
                        },
                        messages = messages,
                    )
                }
            }
        }
    }
}

@Composable
private fun DialogueLoading() {
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        CircularProgressIndicator()
    }
}

@Composable
private fun DialogueFailure(message: String) {
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Text(message, color = Color.Red)
    }
}
