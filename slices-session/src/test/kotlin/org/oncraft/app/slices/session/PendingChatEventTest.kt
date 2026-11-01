package org.oncraft.app.slices.session

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * TD-214: установка `pendingChat` обязана публиковать `PlayerStateChangedEvent`.
 *
 * ## Почему это критично
 *
 * `pendingChat` — обычная `@Volatile var` на обычном классе, **не** Compose
 * state. UI читает её в `LaunchedEffect(pendingChatNow)`, который создаётся
 * при первой композиции со значением `null` и больше не перезапускается,
 * если Compose не узнает об изменении.
 *
 * Без события фолбэк `flushPendingChat` **мёртв**: игрок видит анимацию набора
 * и пустой чат, потому что сообщение никогда не попадёт в лог.
 *
 * Это тот же класс дефекта, что DOCKED-триггер в TD-230: логика верна,
 * но условие срабатывания никогда не выполняется.
 *
 * ## Что проверяет тест
 *
 * Тест статический: читает исходник и требует, чтобы рядом с присваиванием
 * `pendingChat = PendingChat(` был вызов, уведомляющий UI. Реальная проверка
 * цепочки «событие → refreshPlayer → перерисовка» требует запуска Compose
 * (TD-211, UI-тесты), недоступного в JVM-тестах.
 */
class PendingChatEventTest {

    private fun source(): String {
        val candidates = listOf(
            java.io.File("slices-session/src/main/kotlin/org/oncraft/app/slices/session/SocialSessionOrchestrator.kt"),
            java.io.File("../slices-session/src/main/kotlin/org/oncraft/app/slices/session/SocialSessionOrchestrator.kt"),
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("SocialSessionOrchestrator.kt not found from ${java.io.File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun `pendingChat assignment notifies the UI`() {
        val text = source()
        val assignment = text.indexOf("pendingChat = PendingChat(")
        assertTrue(assignment > 0, "присваивание pendingChat должно существовать")

        // Ищем вызов уведомления в пределах ТЕЛА МЕТОДА, а не по числу
        // символов.
        //
        // Раньше здесь стоял лимит 2000 символов, и любая правка между
        // присваиванием и вызовом ломала тест, хотя свойство не менялось:
        // зеркалирование записи в доску группы (ACTIVITY Фаза 4b) добавило
        // 159 символов и тест упал при живом уведомлении.
        val methodEnd = run {
            val next = text.indexOf("\n    }", assignment)
            if (next < 0) text.length else next
        }
        val tail = text.substring(assignment, methodEnd)

        assertTrue(
            tail.contains("playerEngine.updateActive") || tail.contains("eventBus?.publish"),
            "После установки pendingChat UI должен получить событие, иначе " +
                "LaunchedEffect не перезапустится и фолбэк flushPendingChat не сработает",
        )
    }
}
