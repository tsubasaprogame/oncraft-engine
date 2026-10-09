package org.oncraft.ui.desktop.input

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * TD-73: вынесено из Main.kt.
 *
 * Сигналы клавиатуры. AWT-listener живёт в main() внутри Window{} и не видит
 * Compose-состояние (cameraState, session), поэтому используем паттерн
 * «клавиша → StateFlow»: dispatcher пишет сигнал, composable-подписчик читает.
 */

/**
 * Пробел: прервать ход / запустить ход (TD-63, КР2-стиль).
 * Инкремент при каждом нажатии — подписчик реагирует на изменение значения.
 */
internal val spaceAbortSignal = MutableStateFlow(0)

/**
 * TD-65 §5: сигнал клавиш камеры.
 * Значения: "player" | "nearest" | "farthest" | "selected"
 */
internal val cameraKeySignal = MutableStateFlow("")
