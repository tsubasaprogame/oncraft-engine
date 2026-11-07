package org.oncraft.ui.desktop.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.oncraft.activity.model.ActivityKind
import org.oncraft.activity.model.ActivityMeta
import org.oncraft.activity.model.ActivitySource
import org.oncraft.app.slices.root.RootSlices
import org.oncraft.core.errors.Result
import org.oncraft.player.model.PlayerState
import org.oncraft.session.api.quest.QuestCommand
import org.oncraft.ui.desktop.ActivityRow
import org.oncraft.ui.desktop.SoundButton
import org.oncraft.ui.desktop.nav.Screen
import org.oncraft.ui.desktop.quest.dispatchAtCurrentRevision
import org.oncraft.ui.desktop.state.TasksData
import org.oncraft.ui.desktop.world.AppShellState
import org.oncraft.ui.desktop.world.QuestDialogueState

/**
 * Список задач: активные и доступные Activity, сгруппированные по виду.
 *
 * ## Почему вынесено из Main.kt
 *
 * Блок занимал 292 строки и содержал больше разметки, чем навигации:
 * секции STORY / LORE / WORK / AVAILABLE, кнопки «Отслеживать» и
 * «Переиграть». В Main.kt он соседствовал с обработкой рынка и корабля,
 * из-за чего правка списка квестов задевала файл навигации.
 *
 * ## Два режима вызова
 *
 * - `facilityId != null` — список открыт из здания: показываем только
 *   Activity этого здания, «Назад» ведёт обратно в заведение.
 * - `facilityId == null` — открыт из HUD: показываем все доступные,
 *   «Назад» ведёт в галактику (безопасный экран).
 *
 * ## Про `produceState`
 *
 * Данные читаются через `playerEngine.current()`, а не через `player`
 * из замыкания: список должен пересчитываться при `playerRefresh`, а
 * не держать снимок состояния на момент открытия.
 */
@Composable
internal fun TasksListHost(
    root: RootSlices,
    appState: AppShellState,
    scope: CoroutineScope,
    screen: Screen,
    facilityId: String?,
    qState: QuestDialogueState,
    navigateTo: (Screen) -> Unit,
) {
    // c.11.1: suspend-вызовы через produceState.
    val tasksData by produceState<TasksData?>(
        initialValue = null,
        screen,
        qState.missionTick,
        appState.playerRefresh,
    ) {
        // Legacy quests and missions removed — using Activity system only

        // TD-21: активные Activities
        val p = (root.session.playerEngine.current() as? Result.Success)
            ?.value as? PlayerState.Active
        val activitiesState = p?.activities ?: org.oncraft.activity.model.ActivityState.EMPTY
        val activeActivities = activitiesState.active.values.mapNotNull { active ->
            val activity = root.registry.activity.get(active.activityId) ?: return@mapNotNull null
            ActivityMeta(activity, active)
        }
        // TD-22-quest-corelib: available Activities.
        // Если facilityId == null (из HUD) — показываем ВСЕ доступные.
        // Если facilityId != null — фильтруем по станции.
        val allActivities = root.registry.activity.all()
        val availableActivities = allActivities
            .filter { activity ->
                if (facilityId != null) {
                    activity.giverFacilityId == facilityId
                } else {
                    true // из HUD — все доступные
                }
            }
            .filter { it.source == ActivitySource.STATION }
            // TD-137: hidden скрывает служебные Activity из списка задач.
            .filter { !it.hidden }
            // TD-138: активные — в WORK, не дублируем.
            .filter { !activitiesState.isActive(it.id) }
            // завершённые НЕ отсекаем: они остаются в AVAILABLE
            // с кнопкой «Переиграть» (см. ActivityRow.isCompleted).
            .map { activity ->
                ActivityMeta(activity, active = null)
            }
        value = TasksData(
            quests = emptyList(),
            story = emptyList(),
            lore = emptyList(),
            work = emptyList(),
            activeActivities = activeActivities,
            availableActivities = availableActivities,
            hasFinale = (p?.flags ?: emptySet()).any { it.startsWith("finale_") },
            completedIds = activitiesState.completed,
        )
    }

    val td = tasksData
    if (td == null) {
        Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
        return
    }

    // Activities-only tasks list (missions/quests removed)
    val activeStory = td.activeActivities.filter {
        it.kind == ActivityKind.STORY || it.kind == ActivityKind.EVENT
    }
    val activeLore = td.activeActivities.filter { it.kind == ActivityKind.LORE }
    val activeWork = td.activeActivities.filter { it.kind == ActivityKind.WORK }

    // Определяем, куда ведёт кнопка "Назад"
    val backScreen = if (facilityId != null) {
        Screen.Facility(facilityId)
    } else {
        // Из HUD — возвращаемся в Galaxy (безопасно)
        Screen.Galaxy
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF0B1020))) {
        Column(
            modifier = Modifier.fillMaxSize().padding(32.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.Top
        ) {
            SoundButton(onClick = { navigateTo(backScreen) }, modifier = Modifier.align(Alignment.Start)) {
                Text("\u2190 Back")
            }
            Spacer(Modifier.height(24.dp))
            Text(
                "Tasks (${td.activeActivities.size + td.availableActivities.size})",
                color = Color(0xFFFFD54F),
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(20.dp))

            // Helper: navigate to ActivityDetail
            fun navigateToActivity(activityId: String) {
                navigateTo(Screen.ActivityDetail(facilityId, activityId, returnTo = screen))
            }

            // TD-126 Task 2: Replay function
            fun replayActivity(activityId: String) {
                scope.launch {
                    // TD-136: ручной state.copy + accept не работали для завершённого
                    // квеста — mapValues по пустому active ничего не создавал,
                    // а accept отбивался проверкой isCompleted. restart снимает
                    // completed и пересоздаёт ActiveActivity атомарно.
                    root.session.quests.dispatchAtCurrentRevision(activityId) { id, activity, revision ->
                        QuestCommand.Restart(id, activity, revision)
                    }
                }
            }

            // TD-126: anyFinale hoisted outside sections
            val anyFinale = td.hasFinale

            // STORY section
            if (activeStory.isNotEmpty()) {
                Text("STORY", color = Color(0xFFFFC107), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                activeStory.forEach { meta ->
                    val replayAction = if (anyFinale) {
                        { replayActivity(meta.id) }
                    } else null
                    ActivityRow(
                        meta,
                        onActivityClick = { navigateToActivity(meta.id) },
                        onTrack = {
                            scope.launch {
                                root.session.quests.dispatchAtCurrentRevision(meta.id) { id, activity, revision ->
                                    QuestCommand.ToggleTracked(id, activity, revision)
                                }
                            }
                        },
                        onReplay = replayAction
                    )
                }
                Spacer(Modifier.height(20.dp))
            }

            // LORE section
            if (activeLore.isNotEmpty()) {
                Text("LORE", color = Color(0xFF80CBC4), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                activeLore.forEach { meta ->
                    val replayAction = if (anyFinale) {
                        { replayActivity(meta.id) }
                    } else null
                    ActivityRow(
                        meta,
                        onActivityClick = { navigateToActivity(meta.id) },
                        onTrack = {
                            scope.launch {
                                root.session.quests.dispatchAtCurrentRevision(meta.id) { id, activity, revision ->
                                    QuestCommand.ToggleTracked(id, activity, revision)
                                }
                            }
                        },
                        onReplay = replayAction
                    )
                }
                Spacer(Modifier.height(20.dp))
            }

            // WORK section
            if (activeWork.isNotEmpty()) {
                Text("WORK", color = Color(0xFFB0BEC5), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                activeWork.forEach { meta ->
                    val replayAction = if (anyFinale) {
                        { replayActivity(meta.id) }
                    } else null
                    ActivityRow(
                        meta,
                        onActivityClick = { navigateToActivity(meta.id) },
                        onTrack = {
                            scope.launch {
                                root.session.quests.dispatchAtCurrentRevision(meta.id) { id, activity, revision ->
                                    QuestCommand.ToggleTracked(id, activity, revision)
                                }
                            }
                        },
                        onReplay = replayAction
                    )
                }
                Spacer(Modifier.height(20.dp))
            }

            // Available section
            if (td.availableActivities.isNotEmpty()) {
                Text("AVAILABLE", color = Color(0xFF90A4AE), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                td.availableActivities.forEach { meta ->
                    // TD-138: завершённые остаются в AVAILABLE, но с «Переиграть».
                    val done = meta.id in td.completedIds
                    ActivityRow(
                        meta,
                        onActivityClick = { navigateToActivity(meta.id) },
                        onTrack = null,
                        onReplay = if (done) {
                            { replayActivity(meta.id) }
                        } else null,
                        isCompleted = done,
                    )
                }
                Spacer(Modifier.height(20.dp))
            }

            if (td.activeActivities.isEmpty() && td.availableActivities.isEmpty()) {
                Text("No tasks available", color = Color(0xFF9E9E9E), fontSize = 13.sp)
            }
        }
    }
}
