package org.oncraft.ui.desktop.dialogue

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.launch
import org.oncraft.app.slices.root.RootSlices
import org.oncraft.core.errors.Result
import org.oncraft.dialogue.model.DialogueAction
import org.oncraft.player.model.PlayerState
import org.oncraft.ui.desktop.DialogueScreen

/**
 * TD-73: вынесено из Main.kt.
 *
 * TD-21.6-f: хост рендера диалога.
 * Используется из `is Screen.Dialogue ->` (fallback) и будет использован
 * из `is Screen.Facility ->` (inline overlay поверх FacilityScreen).
 * Поведение — извлечено из исходного блока is Screen.Dialogue без изменений.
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
    val registry = root.registry.dialogue
    val dialogue = registry.get(dialogueId)

    if (dialogue == null) {
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            Text("Dialogue not found: $dialogueId", color = Color.Red)
        }
    } else {
        LaunchedEffect(dialogueId) {
            // ACTIVITY Фаза 4b: идентификатор из единого источника,
            // а не литерал: в коопе диалог должен открываться от своего имени.
            val r = de.start(dialogueId, npcId, root.domain.multiplayerEngine.localPlayerId)
            if (r is Result.Success) {
                onSessionCreated(r.value.sessionId)
            }
        }

        val sid = sessionId
        if (sid == null) {
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            val session = de.getSession(sid)
            if (session == null) {
                Box(Modifier.fillMaxSize(), Alignment.Center) {
                    Text("Session lost", color = Color.Red)
                }
            } else {
                val context = org.oncraft.dialogue.engine.DialogueContext(
                    activeActivityIds = player?.activities?.active?.keys?.toSet() ?: emptySet(),
                    readyToTurnInActivityIds = player?.activities?.active?.values
                        ?.filter { it.readyToTurnIn }
                        ?.map { it.activityId }
                        ?.toSet() ?: emptySet(),
                )
                val choices = de.getActiveChoices(sid, context)
                val node = session.dialogue.findNode(session.state.currentNodeId)
                if (node != null) {
                    key(tick) {
                        DialogueScreen(
                            dialogueTitle = session.dialogue.title,
                            currentNode = node,
                            availableChoices = choices,
                            onChoiceClick = { choiceId ->
                                scope.launch {
                                    val r = de.selectChoice(sid, choiceId, context)
                                    if (r is Result.Success) {
                                        val exec = r.value
                                        exec.executedActions.forEach { action ->
                                            val applyResult = when (action) {
                                                is DialogueAction.StartActivity -> {
                                                    root.session.activitySlices.accept(action.activityId)
                                                    Result.Success(Unit)
                                                }
                                                is DialogueAction.CompleteActivity -> {
                                                    root.session.activitySlices.completeTurnIn(action.activityId)
                                                    Result.Success(Unit)
                                                }
                                                else -> root.session.dialogueActionApplier.apply(action)
                                            }
                                            if (applyResult is Result.Failure) {
                                                System.err.println("[Dialogue] apply failed: ${applyResult.error.message}")
                                            }
                                        }
                                        onPlayerRefresh()
                                        if (exec.nextNodeId == null) {
                                            de.closeSession(sid)
                                            onSessionCleared()
                                            onBack()
                                        } else {
                                            onTickAdvance()
                                        }
                                    } else {
                                        System.err.println("[Dialogue] select failed")
                                    }
                                }
                            },
                            onClose = {
                                de.closeSession(sid)
                                onSessionCleared()
                                onBack()
                            },
                            messages = messages,
                        )
                    }
                }
            }
        }
    }
}
