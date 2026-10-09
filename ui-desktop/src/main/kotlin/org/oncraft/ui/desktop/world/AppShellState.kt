package org.oncraft.ui.desktop.world

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.oncraft.core.settings.AppSettings

/**
 * TD-74 Шов 3, группа 4 (частичная): оболочка приложения.
 *
 * Вынесено из OnCraftApp (Main.kt): счётчики обновления, флаги UI,
 * настройки. Всё это НЕ участвует в tick loop мира и не связано
 * с навигацией.
 *
 * ЧТО НАМЕРЕННО НЕ ВЫНЕСЕНО (см. TD-74 §4):
 *   - `screen`, `screenFade`, `navigateTo` — инфраструктура навигации,
 *     `navigateTo` это замыкание, захватывающее локальные `screen` и
 *     `Animatable`; перенос сломал бы crossfade-переходы.
 *   - `renderState`, `cameraState` — уже отдельные классы.
 *   - `player` — подписан на EventBus через DisposableEffect.
 *   - `paused`, `timeScale` — читаются в tick loop как замыкания.
 *   - `currentLanguage` — производный от appSettings, живёт рядом с messages.
 */
internal class AppShellState(initialSettings: AppSettings) {

    /**
     * Счётчик обновлений игрока. Инкремент заставляет перечитать
     * PlayerState в produceState/remember по всему UI.
     */
    var playerRefresh: Int by mutableStateOf(0)

    /**
     * Тик игрового времени для HUD. Обновляется в tick loop при
     * изменении времени; используется как ключ для gameTimeStr.
     */
    var hudTimeTick: Long by mutableLongStateOf(0L)

    /** Сообщение об ошибке разблокировки слота (TD-52 Ф3). */
    var unlockError: String? by mutableStateOf(null)

    /** Открыт ли диалог настроек. */
    var showSettings: Boolean by mutableStateOf(false)

    /** Текущие настройки приложения (громкость, язык). */
    var appSettings: AppSettings by mutableStateOf(initialSettings)

    /** Запросить обновление UI игрока. */
    fun refreshPlayer() {
        playerRefresh++
    }

    /** Обновить тик времени HUD из игровой сессии. */
    fun syncTimeTick(tick: Long) {
        hudTimeTick = tick
    }
}
