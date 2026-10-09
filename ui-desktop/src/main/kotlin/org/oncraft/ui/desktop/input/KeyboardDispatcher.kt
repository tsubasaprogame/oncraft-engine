package org.oncraft.ui.desktop.input

import java.awt.KeyboardFocusManager
import java.awt.event.KeyEvent

/**
 * TD-73: вынесено из Main.kt.
 *
 * TD-63 fix: keyPressed на окне не срабатывает, когда фокус ушёл
 * на Compose-кнопку (после клика по HUD). KeyEventDispatcher перехватывает
 * клавиши ДО доставки в сфокусированный компонент — работает всегда.
 *
 * Регистрирует dispatcher и снимает его при отмене корутины.
 * Вызывать из LaunchedEffect — suspend-функция держит подписку до отмены.
 */
internal suspend fun installKeyboardDispatcher() {
    val dispatcher = object : java.awt.KeyEventDispatcher {
        override fun dispatchKeyEvent(e: KeyEvent): Boolean {
            if (e.id != KeyEvent.KEY_PRESSED) return false
            return when (e.keyCode) {
                KeyEvent.VK_SPACE -> {
                    spaceAbortSignal.value = spaceAbortSignal.value + 1
                    true
                }
                KeyEvent.VK_C,
                KeyEvent.VK_H -> {
                    cameraKeySignal.value = "player"
                    true
                }
                KeyEvent.VK_X -> {
                    cameraKeySignal.value = "nearest"
                    true
                }
                KeyEvent.VK_Z -> {
                    cameraKeySignal.value = "farthest"
                    true
                }
                KeyEvent.VK_F -> {
                    cameraKeySignal.value = "selected"
                    true
                }
                else -> false
            }
        }
    }
    KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(dispatcher)
    try {
        kotlinx.coroutines.awaitCancellation()
    } finally {
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(dispatcher)
    }
}
