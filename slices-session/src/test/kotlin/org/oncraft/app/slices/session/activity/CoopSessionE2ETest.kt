package org.oncraft.app.slices.session.activity

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import org.oncraft.activity.engine.ActivityEngine
import org.oncraft.activity.engine.ItemChecker
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityKind
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ActivitySource
import org.oncraft.activity.model.Choice
import org.oncraft.activity.model.Step
import org.oncraft.core.errors.Result
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.inventory.model.Inventory
import org.oncraft.multiplayer.engine.net.TcpCoopClient
import org.oncraft.multiplayer.engine.net.TcpCoopHost
import org.oncraft.multiplayer.model.IncomingAction
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Кооп целиком: два клиента, реальный сокет, применение в правила активности.
 *
 * ## Что проверяется
 *
 * Транспорт проверен отдельно (`TcpCoopTest`), маппинг — отдельно
 * (`RemoteActionApplierParseTest`). Здесь проверяется стык: действие,
 * отправленное одним клиентом, доезжает до хоста и меняет состояние
 * активности в `ActivitySlices` второго участника.
 *
 * Без этого теста цепочка «сеть → правила» была собрана, но ни разу
 * не пройдена от начала до конца.
 */
class CoopSessionE2ETest {

    private val hosts = mutableListOf<TcpCoopHost>()

    @AfterTest
    fun cleanUp() {
        hosts.forEach { runCatching { it.close() } }
        hosts.clear()
    }

    @Test
    fun `choice sent by a client is applied by the host`() = runBlocking {
        val host = TcpCoopHost(port = 0, maxPlayers = 2)
        hosts += host
        val accepted = acceptAsync(host)

        val fixture = fixture()
        val client = TcpCoopClient(port = host.localPort, playerName = "guest")
        try {
            val hostSideId = awaitValue { accepted.id }
            assertEquals(client.localPlayerId, hostSideId, "хост должен знать тот же идентификатор")

            // Клиент выбирает вариант в квесте.
            assertTrue(
                client.send(
                    RemoteActionApplier.CHOOSE_STEP,
                    """{"activityId":"$ACTIVITY_ID","choiceId":"$CHOICE_GO"}""",
                ) is Result.Success,
            )

            val incoming = awaitValue {
                host.drainIncoming().takeIf { it.isNotEmpty() }
            }

            // Хост применяет пришедшее через тот же обработчик, что и в игре.
            val applier = RemoteActionApplier(fixture.slices)
            val report = applier.applyBatch(incoming)

            assertEquals(1, report.applied, "действие должно быть применено")
            assertEquals(0, report.rejected)
            assertTrue(report.unknownActions.isEmpty())

            val active = fixture.player().activities.findActive(ACTIVITY_ID)
            assertEquals(
                "finish",
                active?.currentStepId,
                "выбор клиента обязан сдвинуть шаг у применявшей стороны",
            )
        } finally {
            client.close()
            fixture.slices.close()
        }
    }

    @Test
    fun `repeated delivery of the same message is applied once`() = runBlocking {
        val fixture = fixture()
        try {
            val applier = RemoteActionApplier(fixture.slices)
            val message = IncomingAction(
                messageId = "m-1",
                senderId = "guest",
                action = RemoteActionApplier.CHOOSE_STEP,
                payload = """{"activityId":"$ACTIVITY_ID","choiceId":"$CHOICE_GO"}""",
            )

            assertEquals(1, applier.applyBatch(listOf(message)).applied)
            val second = applier.applyBatch(listOf(message))

            assertEquals(0, second.applied, "повтор не применяется")
            assertEquals(1, second.duplicates, "повтор учтён как дубликат")
        } finally {
            fixture.slices.close()
        }
    }

    @Test
    fun `unknown action is reported instead of throwing`() = runBlocking {
        val fixture = fixture()
        try {
            val applier = RemoteActionApplier(fixture.slices)
            val report = applier.applyBatch(
                listOf(
                    IncomingAction(
                        messageId = "m-2",
                        senderId = "guest",
                        action = "activity.fromTheFuture",
                        payload = "{}",
                    ),
                ),
            )

            assertEquals(0, report.applied)
            assertEquals(1, report.rejected)
            assertTrue(
                report.unknownActions.contains("activity.fromTheFuture"),
                "неизвестное действие должно быть названо в отчёте",
            )
        } finally {
            fixture.slices.close()
        }
    }

    // --- инфраструктура ---

    private fun fixture(): Fixture {
        val registry = ActivityRegistry()
        registry.register(
            Activity(
                id = ACTIVITY_ID,
                kind = ActivityKind.WORK,
                title = "Choice",
                source = ActivitySource.STATION,
                steps = listOf(
                    Step(
                        id = "start",
                        condition = org.oncraft.activity.model.Condition(
                            type = org.oncraft.activity.model.ConditionType.KILL,
                        ),
                        choices = listOf(
                            Choice(id = CHOICE_GO, text = "Go", nextStepId = "finish"),
                        ),
                    ),
                    Step(
                        id = "finish",
                        condition = org.oncraft.activity.model.Condition(
                            type = org.oncraft.activity.model.ConditionType.KILL,
                        ),
                    ),
                ),
            ),
        )
        val eventBus = InMemoryEventBus()
        val playerEngine = PlayerEngine(
            PLAYER_ID,
            PlayerState.Active(
                playerId = PLAYER_ID,
                credits = 0,
                inventory = Inventory.EMPTY,
                activities = org.oncraft.activity.model.ActivityState(
                    active = mapOf(
                        ACTIVITY_ID to org.oncraft.activity.model.ActiveActivity(
                            activityId = ACTIVITY_ID,
                            currentStepId = "start",
                        ),
                    ),
                ),
            ),
            eventBus,
        )
        val slices = ActivitySlices(
            engine = ActivityEngine(registry, emptyMap()),
            registry = registry,
            playerEngine = playerEngine,
            eventBus = eventBus,
            playerId = PLAYER_ID,
            itemChecker = ItemChecker { _, _ -> true },
            statConfigs = emptyMap(),
        )
        return Fixture(slices, playerEngine)
    }

    private data class Fixture(val slices: ActivitySlices, val playerEngine: PlayerEngine)

    private suspend fun Fixture.player(): PlayerState.Active =
        (playerEngine.current() as Result.Success).value as PlayerState.Active

    private class Accepted {
        @Volatile
        var id: String? = null
        val done = CountDownLatch(1)
    }

    private fun acceptAsync(host: TcpCoopHost): Accepted {
        val accepted = Accepted()
        thread(isDaemon = true, name = "coop-e2e-accept") {
            accepted.id = host.acceptOne()
            accepted.done.countDown()
        }
        return accepted
    }

    private suspend fun <T> awaitValue(read: () -> T?): T {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            read()?.let { return it }
            delay(5)
        }
        error("Timed out waiting for value")
    }

    private companion object {
        const val PLAYER_ID = "host"
        const val ACTIVITY_ID = "coop_quest"
        const val CHOICE_GO = "go"
    }
}
