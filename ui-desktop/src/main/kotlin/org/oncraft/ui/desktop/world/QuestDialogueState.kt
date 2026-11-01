package org.oncraft.ui.desktop.world

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * TD-74 Шов 3, группа 3: состояние диалогов и квестов.
 *
 * Вынесено из OnCraftApp (Main.kt). Отвечает за:
 *   — активный диалог (сессия + оверлей поверх facility)
 *   — перезагрузку квестов и миссий (tick-счётчики)
 *   — ошибки загрузки квестов
 *
 * Отделено от [SystemViewState] и [NavigationState]: диалог — это UI-поток,
 * он не участвует в tick loop мира и не должен его видеть.
 *
 * Механика tick-счётчиков: инкремент заставляет `produceState(ключ)` перечитать
 * данные из движка. Это простой способ инвалидации без Flow.
 */
internal class QuestDialogueState {

    // --- Диалог ---

    /** id активной сессии диалога в DialogueEngine. null — диалога нет. */
    var dialogueSessionId: String? by mutableStateOf(null)

    /** Счётчик для перерисовки узла диалога при переходе между нодами. */
    var dialogueTick: Int by mutableStateOf(0)

    /**
     * Активный диалог-оверлей поверх FacilityScreen.
     * Pair(dialogueId, npcId). null — оверлея нет.
     */
    var activeDialogueOverlay: Pair<String, String>? by mutableStateOf(null)

    /**
     * TD-21.6-e: guard от повторного авто-открытия hub-диалога.
     * Хранит facilityId, для которой hub уже открывался.
     */
    var lastHubFacilityId: String? by mutableStateOf(null)

    // --- Scan ---

    /** id цели для сканирования. null — скан-оверлей закрыт. */
    var scanTargetId: String? by mutableStateOf(null)

    // --- Квесты и миссии ---

    /** Инкремент — перечитать состояние квеста (questState, transitions). */
    var questTick: Int by mutableStateOf(0)

    /** id последнего загруженного файла квеста. */
    var questLoadedQuestId: String? by mutableStateOf(null)

    /** Текст ошибки загрузки квеста для показа игроку. */
    var questError: String? by mutableStateOf(null)

    /** Инкремент — перечитать миссии, метки, лог, задачи. */
    var missionTick: Int by mutableStateOf(0)

    /** Открыть диалог-оверлей поверх facility. */
    fun openOverlay(dialogueId: String, npcId: String) {
        activeDialogueOverlay = dialogueId to npcId
    }

    /** Закрыть оверлей и сессию диалога. */
    fun closeDialogue() {
        activeDialogueOverlay = null
        dialogueSessionId = null
    }

    /** Сбросить hub-guard — при выходе из Facility вызывается заново. */
    fun resetHubGuard() {
        lastHubFacilityId = null
    }

    /** Запросить перечитывание квестов из движка. */
    fun refreshQuests() {
        questTick++
    }

    /** Запросить перечитывание миссий из движка. */
    fun refreshMissions() {
        missionTick++
    }
}
