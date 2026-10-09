package org.oncraft.ui.desktop.systemmap

import androidx.compose.ui.geometry.Offset
import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.hit.CelestialHit

/**
 * TD-74 Шов 2: результат обработки события ввода на карте.
 *
 * Композабельная часть применяет эффект: двигает камеру, открывает меню,
 * обновляет тултип, вызывает клик-колбэки. Логика принятия решений
 * живёт в [MapInputController], а не в лямбде pointerInput.
 */
internal sealed interface InputEffect {
    /** Панорамирование камеры на [delta] пикселей. */
    data class Pan(val delta: Offset) : InputEffect

    /** Открыть RMB-меню в точке [pos] (только в PLANNING). */
    data class OpenMenu(val pos: Offset) : InputEffect

    /** Закрыть RMB-меню (началась панорама). */
    data object CloseMenu : InputEffect

    /** Одиночный клик ЛКМ по миру. */
    data class Click(val world: Coordinates, val celestial: CelestialHit?) : InputEffect

    /** Двойной клик ЛКМ по миру. */
    data class DoubleClick(val world: Coordinates, val celestial: CelestialHit?) : InputEffect

    /** Ничего не делать. */
    data object None : InputEffect
}

/**
 * TD-74 Шов 2: логика жестов мыши на карте системы. Вынесено из SystemMapView.
 *
 * `pointerInput` и `awaitPointerEventScope` остаются в композиции —
 * сюда переехала только логика принятия решений. Контроллер не знает
 * про Compose-состояние: всё приходит параметрами, результат — [InputEffect].
 *
 * Пороги (согласованы с UI):
 *   - 8px — граница drag/клик для ЛКМ и старта панорамы ПКМ;
 *   - 300 мс — максимальная длительность короткого клика;
 *   - 350 мс и 20px — окно двойного клика.
 */
internal class MapInputController {

    // --- Состояние жеста ---

    /** Идёт ли панорамирование (ПКМ сдвинулась больше порога). */
    var rmbDrag: Boolean = false
        private set

    /** Была ли нажата ЛКМ (между Press и Release). */
    val isPrimaryDown: Boolean get() = lmbDownPos != null

    private var rmbDownPos: Offset? = null
    private var rmbLastPos: Offset? = null

    private var lmbDownPos: Offset? = null
    private var lmbLastPos: Offset? = null
    private var lmbDownTime: Long = 0L
    private var lmbLastClickPos: Offset? = null
    private var lmbLastClickTime: Long = 0L
    private var lmbDragDistance: Float = 0f

    /**
     * Обработать движение мыши. Возвращает [InputEffect.None], если жест
     * не привёл к панораме или закрытию меню — hover-детект тултипа
     * выполняется в композабельной части безусловно (см. SystemMapView).
     */
    fun onMove(pos: Offset): InputEffect {
        // ПКМ: движение больше порога = панорама, меню закрывается.
        val rmbDown = rmbDownPos
        if (rmbDown != null && !rmbDrag && (pos - rmbDown).getDistance() > DRAG_THRESHOLD) {
            rmbDrag = true
            rmbLastPos = pos
            return InputEffect.CloseMenu
        }
        if (rmbDrag) {
            val last = rmbLastPos
            rmbLastPos = pos
            if (last != null) {
                return InputEffect.Pan(pos - last)
            }
            return InputEffect.None
        }
        // ЛКМ: накапливаем пройденное расстояние для отличия клика от drag.
        val lmbDown = lmbDownPos
        if (lmbDown != null) {
            val last = lmbLastPos
            if (last != null) {
                lmbDragDistance += (pos - last).getDistance()
            }
            lmbLastPos = pos
        }
        return InputEffect.None
    }

    /** ПКМ нажата: запомнить точку, при PLANNING — открыть меню сразу. */
    fun onSecondaryPress(pos: Offset, isPlanning: Boolean): InputEffect {
        rmbDownPos = pos
        rmbLastPos = pos
        return if (isPlanning) InputEffect.OpenMenu(pos) else InputEffect.None
    }

    /** ЛКМ нажата: начало потенциального клика. */
    fun onPrimaryPress(pos: Offset, nowMs: Long) {
        lmbDownPos = pos
        lmbLastPos = pos
        lmbDownTime = nowMs
        lmbDragDistance = 0f
    }

    /** ПКМ отпущена. */
    fun onSecondaryRelease() {
        rmbDrag = false
        rmbDownPos = null
        rmbLastPos = null
    }

    /**
     * ЛКМ отпущена. Возвращает клик, если это был короткий клик без drag,
     * иначе None (инертный отпуск после перетаскивания).
     *
     * @param worldToScreenPoint мировая точка под курсором (считается вызывающим)
     * @param celestialHit объект под курсором (считается вызывающим)
     */
    fun onPrimaryRelease(
        pos: Offset,
        nowMs: Long,
        worldToScreenPoint: Coordinates,
        celestialHit: CelestialHit?,
    ): InputEffect {
        if (lmbDownPos == null) return InputEffect.None

        val wasDrag = lmbDragDistance > DRAG_THRESHOLD
        val wasShortClick = (nowMs - lmbDownTime) < CLICK_MAX_MS
        var effect: InputEffect = InputEffect.None

        if (!wasDrag && wasShortClick) {
            val lastClick = lmbLastClickPos
            val isDouble = lastClick != null &&
                (nowMs - lmbLastClickTime) < DOUBLE_CLICK_MAX_MS &&
                (pos - lastClick).getDistance() < DOUBLE_CLICK_MAX_DIST
            effect = if (isDouble) {
                lmbLastClickPos = null
                lmbLastClickTime = 0L
                InputEffect.DoubleClick(worldToScreenPoint, celestialHit)
            } else {
                lmbLastClickPos = pos
                lmbLastClickTime = nowMs
                InputEffect.Click(worldToScreenPoint, celestialHit)
            }
        }
        lmbDownPos = null
        lmbLastPos = null
        lmbDragDistance = 0f
        return effect
    }

    internal companion object {
        const val DRAG_THRESHOLD: Float = 8f
        const val CLICK_MAX_MS: Long = 300L
        const val DOUBLE_CLICK_MAX_MS: Long = 350L
        const val DOUBLE_CLICK_MAX_DIST: Float = 20f
    }
}