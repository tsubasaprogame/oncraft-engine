package org.oncraft.ui.desktop.world

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.oncraft.combat.model.Shot
import org.oncraft.entity.model.Coordinates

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
        clearTool()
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
