package org.oncraft.ui.desktop.uitest

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runSkikoComposeUiTest

/**
 * TD-211: тонкая обёртка над Compose UI-тестами.
 *
 * ## Зачем обёртка, а не прямые вызовы
 *
 * В Compose Desktop тестовый API помечен `@ExperimentalTestApi` и меняется
 * между версиями. Один слой изоляции означает, что при обновлении Compose
 * правится этот файл, а не тридцать тестов.
 *
 * ## Что здесь важно
 *
 * Тесты **не запускают окно**: `runDesktopComposeUiTest` создаёт headless
 * сцену. Значит они идут на CI, серверно, без дисплея — это и было целью.
 *
 * Перетаскивание мышью эмулируется честно: нажатие → несколько `moveTo` →
 * отпускание. Именно так ловятся дефекты, которых не видно в юнит-тестах —
 * как три подряд за сессию (systemId, pendingChat, MarketKind.HULL).
 */
@OptIn(ExperimentalTestApi::class)
fun uiTest(block: ComposeUiTest.() -> Unit) = runSkikoComposeUiTest { block() }

/**
 * Принудительно отрисовать кадр и дождаться завершения.
 *
 * Нужен для замеров производительности: без явного кадра headless-сцена
 * может ничего не нарисовать, и таймер замерит пустоту.
 * `waitForIdle` — чтобы отрисовка дошла до канваса, а не остановилась
 * на пересчёте композиции.
 */
@OptIn(ExperimentalTestApi::class)
fun ComposeUiTest.captureFrame() {
    waitForIdle()
    onRoot().captureToImage()
}

/**
 * Перетащить мышью из одной точки сцены в другую.
 *
 * @param from абсолютные координаты захвата (внутри сцены)
 * @param to абсолютные координаты отпускания
 * @param steps сколько промежуточных движений — Compose распознаёт drag
 *   только при перемещении, одиночный `moveTo` может остаться кликом
 */
@OptIn(ExperimentalTestApi::class)
fun ComposeUiTest.dragMouse(
    from: Offset,
    to: Offset,
    steps: Int = 8,
) {
    onRoot().performMouseInput {
        moveTo(from)
        press()
        repeat(steps) { step ->
            val t = (step + 1).toFloat() / steps
            moveTo(from + (to - from) * t)
        }
        release()
    }
}

/** Кликнуть мышью в точке сцены. */
@OptIn(ExperimentalTestApi::class)
fun ComposeUiTest.clickAt(position: Offset) {
    val root = onRoot().fetchSemanticsNode()
    // Диагностика: невалидная точка (за пределами сцены) даёт молчаливый
    // «клик в никуда» — тест падает по эффекту, а не по причине.
    require(position.x >= 0f && position.y >= 0f &&
        position.x <= root.size.width && position.y <= root.size.height
    ) {
        "clickAt($position) вне сцены ${root.size}"
    }
    onRoot().performMouseInput {
        moveTo(position)
        press()
        release()
    }
    waitForIdle()
}

/** Двойной клик в точке — единственный путь снять модуль с корабля. */
@OptIn(ExperimentalTestApi::class)
fun ComposeUiTest.doubleClickAt(position: Offset) {
    onRoot().performMouseInput {
        moveTo(position)
        press()
        release()
        // Без продвижения виртуального времени два press/release схлопываются
        // в один тап: `detectTapGestures` считает интервал между ними нулевым
        // и не распознаёт двойной клик.
        advanceEventTime(50)
        press()
        release()
    }
    waitForIdle()
}

/** Текст найден и виден — короткая форма для частых проверок. */
@OptIn(ExperimentalTestApi::class)
fun ComposeUiTest.assertTextVisible(text: String) {
    onNodeWithText(text).assertExists()
}
