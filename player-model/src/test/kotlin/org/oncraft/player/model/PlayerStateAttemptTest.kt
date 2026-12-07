package org.oncraft.player.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.ActivityAttempt
import org.oncraft.activity.model.AttemptLog

/**
 * ACTIVITY Фаза 5: история попыток внутри сейва игрока.
 *
 * Проверяем то, чего не видно из `:activity-model`: журнал — часть
 * `PlayerState`, поэтому старые сейвы без него обязаны читаться, а новые
 * переживать round-trip.
 */
class PlayerStateAttemptTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    @Test
    fun `old save without attempts field reads as empty log`() {
        val json = """{ "type": "active", "playerId": "p1" }"""

        val player = mapper.readValue(json, PlayerState.Active::class.java)

        assertTrue(player.attempts.isEmpty, "Старый сейв не должен падать и не должен иметь попыток")
        assertEquals(1, player.attempts.nextAttemptNumber("q"))
    }

    @Test
    fun `attempt log survives round-trip through player state`() {
        val player = PlayerState.Active(
            playerId = "p1",
            attempts = AttemptLog().withAttempt(
                ActivityAttempt("q", 1, closedAtTick = 42L, finaleId = "done"),
            ),
        )

        val back = mapper.readValue(
            mapper.writeValueAsString(player),
            PlayerState.Active::class.java,
        )

        assertEquals(1, back.attempts.countFor("q"))
        assertEquals("done", back.attempts.lastFor("q")?.finaleId)
        assertEquals(42L, back.attempts.lastClosedTick("q"))
        assertEquals(2, back.attempts.nextAttemptNumber("q"))
    }
}
