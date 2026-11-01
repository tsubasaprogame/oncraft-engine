package org.oncraft.ui.desktop.world

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.oncraft.combat.model.Shot
import org.oncraft.entity.model.Coordinates
import org.oncraft.ui.desktop.theme.DEBRIS_LIFETIME_TICKS
import org.oncraft.ui.desktop.theme.DebrisFlight
import org.oncraft.ui.desktop.theme.MAX_TRACKED_DEBRIS

/**
 * TD-74 Шов 3, группа 1: состояние экрана системы — бой и мир.
 *
 * Вынесено из OnCraftApp (Main.kt). Раньше эти поля были 10 отдельными
 * `var ... by remember` в теле 1900-строчной композабельной функции,
 * доступными всему — от tick loop до роутинга.
 *
 * Теперь это явная единица состояния: что нужно SystemMapView и tick loop,
 * и ничего больше. Диалог, посадка и настройки сюда НЕ входят —
 * у них свои группы (см. TD-74 §4).
 *
 * Все поля — Compose state: чтение регистрирует подписку на recomposition.
 */
internal class SystemViewState {

    /**
     * Waypoint, к которому летит игрок. Ставится кликом ЛКМ и из RMB-меню,
     * синхронизируется в tick loop из playerShip().targetCoordinates.
     * Рисуется как флаг + линия пути.
     */
    var combatWaypoint: Coordinates? by mutableStateOf(null)

    /** id цели боя (корабль). Показывается в панели цели. */
    var combatTarget: String? by mutableStateOf(null)

    /**
     * ACTIVITY Фаза 6: маркер цели квеста на карте.
     *
     * `null` — подсказки нет. Сбрасывается при смене системы и при
     * закрытии квеста: маркер, ведущий в уже пройденный квест, хуже
     * отсутствующего.
     */
    var questMarker: QuestMarker? by mutableStateOf(null)
        private set

    /** Поставить маркер; система сверяется с текущей. */
    fun showQuestMarker(marker: QuestMarker, currentSystemId: String): Boolean {
        if (marker.systemId != currentSystemId) return false
        questMarker = marker
        return true
    }

    /** Убрать маркер (квест закрыт или сменилась система). */
    fun clearQuestMarker() {
        questMarker = null
    }

    /**
     * Оторванные детали — для отрисовки разлёта.
     *
     * Список живёт в UI, а не в домене: это чисто визуальный след
     * события `ModuleDestroyedEvent`. Исчезает сам по сроку жизни
     * (`DEBRIS_LIFETIME_TICKS`), поэтому чистить его руками не нужно.
     */
    var debris: List<DebrisFlight> by mutableStateOf(emptyList())
        private set

    /** Запомнить отрыв: деталь полетит от `origin`. */
    fun addDebris(flight: DebrisFlight) {
        // Защита от мусора в памяти: если игрок долго не тикал,
        // десятки устаревших деталей не должны копиться.
        debris = (debris + flight).takeLast(MAX_TRACKED_DEBRIS)
    }

    /** Убрать отлетевшие детали к текущему тику. */
    fun pruneDebris(nowTick: Long) {
        if (debris.isEmpty()) return
        val alive = debris.filter { nowTick - it.destroyedAt < DEBRIS_LIFETIME_TICKS }
        if (alive.size != debris.size) debris = alive
    }

    /** Стереть всё — при смене системы обломки старой не нужны. */
    fun clearDebris() {
        debris = emptyList()
    }

    /** Выстрелы текущего разрешения хода — для отрисовки траекторий. */
    var combatShots: List<Shot> by mutableStateOf(emptyList())

    /** Последний полученный урон игроком — для всплывашки. */
    var combatLastDamage: Int by mutableStateOf(0)

    /** Счётчик событий урона: инкремент запускает анимацию всплывашки. */
    var damageEventCounter: Int by mutableStateOf(0)

    /** true — урон пришёл в щит (синий), false — в корпус (красный). */
    var damagePopupIsShield: Boolean by mutableStateOf(false)

    /** Сколько выстрелов игрока уже озвучено — чтобы не дублировать звук. */
    var combatShotsPlayedCount: Int by mutableStateOf(0)

    /**
     * TD-109c: сколько тиков залпа уже проиграно (в тиках, не в мс).
     *
     * Раньше прогресс жил только в `SystemMapView` (локальный Compose state),
     * поэтому звук в `Main.kt` не мог знать, когда именно играть каждый выстрел,
     * и играл все разом. Теперь прогресс — общий: рендер пишет, звук читает.
     *
     * `Float.MAX_VALUE` — залп не идёт (нет выстрелов или всё отрисовано).
     */
    var volleyElapsedTicks: Float by mutableStateOf(Float.MAX_VALUE)

    /** HP цели (hull, shield). null — цели нет. */
    var combatTargetHp: Pair<Int, Int>? by mutableStateOf(null)

    /** Автопродолжение ходов: при true ход запускается сам после завершения. */
    var autoContinue: Boolean by mutableStateOf(false)

    /** Игрок запросил прерывание боя (Space в RESOLVING). */
    var pendingAbort: Boolean by mutableStateOf(false)

    /** SR2-модель: открыта панель оружия внизу экрана. */
    var weaponPanelOpen: Boolean by mutableStateOf(false)

    /**
     * Активный инструмент мыши (2026-10-21).
     *
     * Владелец проекта описал это как гонку интерфейсов: ЛКМ ставит waypoint,
     * но та же кнопка нужна оружию и сканеру. Решение — **режим**: активный
     * инструмент ровно один, и он перехватывает ЛКМ целиком.
     *
     * `NONE` — обычный полёт, ЛКМ ставит waypoint.
     * `WEAPON` — ЛКМ назначает цель выбранному оружию, waypoint не ставится.
     * `SCAN` — ЛКМ сканирует корабль, пустота сбрасывает режим.
     */
    var activeTool: MapTool by mutableStateOf(MapTool.NONE)

    /** Сбросить инструмент в обычный полёт. */
    fun clearTool() {
        activeTool = MapTool.NONE
        selectedWeaponSlots = emptySet()
    }

    /**
     * Красная мигающая надпись сверху по центру: почему действие невозможно.
     *
     * Владелец проекта попросил не раздувать меню сканера: вместо отдельного
     * окна с причинами — одна строка над HUD, которая гаснет сама.
     */
    var actionBlockReason: String? by mutableStateOf(null)

    private var actionBlockSeq: Int by mutableStateOf(0)

    /** Показать причину; повторный вызов с тем же текстом перезапускает показ. */
    fun showActionBlock(reason: String) {
        actionBlockReason = reason
        actionBlockSeq++
    }

    /** Номер показа — ключ для LaunchedEffect, чтобы текст появлялся заново. */
    val actionBlockKey: Int get() = actionBlockSeq

    /**
     * Лента транспортных событий: прыжки и исчезновения NPC.
     *
     * Владелец видел в логе десятки строк `[System] ... despawned (left bounds)`
     * и не мог понять, куда делся корабль. Публикуем последние события в UI.
     * Список ограничен — иначе растёт бесконечно за долгую сессию.
     */
    var transferNotices: List<TransferNotice> by mutableStateOf(emptyList())

    /** Добавить событие в ленту; старые вытесняются. */
    fun addTransferNotice(notice: TransferNotice) {
        transferNotices = (transferNotices + notice).takeLast(MAX_TRANSFER_NOTICES)
    }

    companion object {
        /** Сколько последних событий держать. Меньше — не видно истории, больше — шум. */
        const val MAX_TRANSFER_NOTICES: Int = 5
    }

    /**
     * Счётчик изменений боевого состояния.
     *
     * `SystemSession.combatState` — обычное поле, не Compose-состояние,
     * поэтому UI не перерисовывался после назначения цели и бейджи
     * показывали устаревшие данные (баг «4 оружия на втором противнике»).
     * Инкремент после любого изменения заставляет перечитать план.
     */
    var combatRevision: Int by mutableStateOf(0)

    /** Сообщить UI, что боевое состояние изменилось. */
    fun bumpCombatRevision() {
        combatRevision++
    }

    /**
     * Последняя известная фаза мира, увиденная UI.
     *
     * `SystemSession.worldPhase` — обычный `var` в домене, а не Compose-состояние.
     * Без отслеживания перехода RESOLVING -> PLANNING UI не узнавал, что ход
     * закончился, и панель оружия продолжала показывать старый план: игрок
     * не мог навести новое оружие (баг «после хода не могу навестись»).
     */
    var knownWorldPhase: org.oncraft.session.api.WorldPhase by
        androidx.compose.runtime.mutableStateOf(org.oncraft.session.api.WorldPhase.PLANNING)

    /**
     * Зафиксировать текущую фазу мира.
     *
     * При смене фазы бампает [combatRevision] и сбрасывает выбор оружия:
     * взведённые гексы относятся к плану прошлого хода и в новом невалидны.
     *
     * @return `true`, если фаза изменилась
     */
    fun syncWorldPhase(phase: org.oncraft.session.api.WorldPhase): Boolean {
        if (phase == knownWorldPhase) return false
        knownWorldPhase = phase
        bumpCombatRevision()
        // Ход начался или закончился — прежний выбор оружия больше не актуален.
        selectedWeaponSlots = emptySet()
        // Счётчик озвученных выстрелов сбрасываем на новом ходу: у нового
        // залпа свои `volleyIndex`, и нумерация начинается заново.
        if (phase == org.oncraft.session.api.WorldPhase.RESOLVING) {
            combatShotsPlayedCount = 0
            playedVolleyIndices = emptySet()
        }
        return true
    }

    /**
     * Сколько выстрелов игрока уже озвучено в текущем залпе.
     *
     * TD-109c: залп идёт очередью, поэтому счётчик общий — недостаточно.
     * Здесь хранятся именно `volleyIndex` озвученных выстрелов, чтобы
     * каждый звук проигрывался ровно один раз в свой момент.
     */
    var playedVolleyIndices: Set<Int> by androidx.compose.runtime.mutableStateOf(emptySet())

    /** SR2-модель: выбранный гекс оружия (готов к наведению), null — ничего не выбрано. */
    /** SR2-модель: выбранные гексы оружия (готовы к наведению).
     *
     * Набор, а не одно значение: игрок может взвести сразу несколько
     * оружий и одним кликом по врагу назначить им всем цель.
     */
    var selectedWeaponSlots: Set<Int> by mutableStateOf(emptySet())

    /** Совместимость: первый выбранный слот (для подсказки в UI). */
    val selectedWeaponSlot: Int? get() = selectedWeaponSlots.minOrNull()

    /** Сбросить боевые снапшоты — при выходе из боя или смене системы. */
    fun clearCombat() {
        combatWaypoint = null
        combatTarget = null
        combatShots = emptyList()
        combatLastDamage = 0
        combatTargetHp = null
        pendingAbort = false
        combatShotsPlayedCount = 0
        playedVolleyIndices = emptySet()
        clearTool()
    }
}

/**
 * Событие перемещения NPC между системами или его исчезновения.
 *
 * Показывается в HUD, чтобы отлаживать живой мир глазами, а не по stderr.
 */
    data class TransferNotice(
    /** Краткое имя корабля/роль — то, что узнаёт игрок. */
    val shipLabel: String,
    /** Куда ушёл (например `sirius`); null — исчез за границей. */
    val destination: String?,
    /** Тик, на котором случилось событие — для порядка и дедупа. */
    val tick: Long,
) {
    /** Готовая строка для UI. */
    fun render(): String = if (destination != null) {
        "$shipLabel → $destination"
    } else {
        "$shipLabel исчез (за границей)"
    }
}

/**
 * Активный инструмент мыши в космосе. Ровно один в момент времени.
 *
 * Так решён конфликт ЛКМ: когда инструмент не `NONE`, клик принадлежит
 * ему и waypoint не ставится вовсе.
 */
enum class MapTool {
    /** Обычный полёт: ЛКМ ставит waypoint. */
    NONE,

    /** Наведение оружия: ЛКМ по врагу назначает цель. */
    WEAPON,

    /** Сканер: ЛКМ по кораблю сканирует, пустота — сбрасывает режим. */
    SCAN,
}
