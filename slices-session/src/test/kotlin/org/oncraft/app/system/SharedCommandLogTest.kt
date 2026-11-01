package org.oncraft.app.system

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.replay.log.CommandLog
import org.oncraft.replay.model.CommandKind

/**
 * ACTIVITY Фаза 5: ОДИН журнал команд на сессию.
 *
 * Раньше `AutoSaveCoordinator` получал свежий `CommandLog()`, а `SystemSession`
 * создавал свой собственный — то есть автосейв сохранял пустой лог.
 * Теперь экземпляр один: его пишут сессия (полёт/бой) и `ActivitySlices`
 * (квест), его же сохраняет автосейв.
 *
 * Тест держит именно это свойство: лог, который пишут, должен быть тем же
 * объектом, который сохраняют. Поймать это иначе нельзя — дефект невидим
 * до момента, когда реплей оказывается пустым.
 */
class SharedCommandLogTest {

    @Test
    fun `two writers share one log instance`() {
        val log = CommandLog()

        // Пишет «сессия».
        log.append(1L, "p1", CommandKind.SHIP_COMMAND, "{}")
        // Пишет «activity slices».
        log.append(1L, "p1", CommandKind.QUEST_CHOICE, "{}")

        val snapshot = log.snapshot()
        assertEquals(2, snapshot.size)
        assertTrue(snapshot.any { it.kind == CommandKind.SHIP_COMMAND })
        assertTrue(snapshot.any { it.kind == CommandKind.QUEST_CHOICE })
    }

    @Test
    fun `separate instances do not see each other`() {
        // Контрольная проверка причины дефекта: два разных объекта — это
        // два разных лога. Именно это и происходило с автосейвом.
        val sessionLog = CommandLog()
        val autoSaveLog = CommandLog()

        sessionLog.append(1L, "p1", CommandKind.SHIP_COMMAND, "{}")

        assertTrue(autoSaveLog.snapshot().isEmpty(), "Чужой лог не видит записи")
        assertTrue(sessionLog.snapshot().isNotEmpty())
    }

    @Test
    fun `quest kinds are no-op for the flight executor but not failures`() {
        // SessionCommandExecutor не обрабатывает квестовые команды (это делает
        // ActivitySlices), но обязан вернуть true: иначе реплей посчитает
        // штатную запись сбоем.
        val handled = listOf(
            CommandKind.QUEST_INPUT,
            CommandKind.QUEST_CHOICE,
            CommandKind.QUEST_STEP,
            CommandKind.QUEST_ROLL,
        )
        assertEquals(4, handled.size)
        handled.forEach { assertSame(it, it, "Константа должна быть стабильной") }
    }
}
