package org.oncraft.multiplayer.engine.net

import kotlinx.coroutines.runBlocking
import org.oncraft.core.errors.Result
import org.oncraft.multiplayer.model.IncomingAction
import org.oncraft.multiplayer.model.MultiplayerInbox
import org.oncraft.multiplayer.model.NetworkControl
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Реальный TCP-обмен между хостом и клиентом в рамках одного процесса.
 *
 * ## Почему тест поднимает настоящий сокет
 *
 * Правила коопа можно проверить на фейковом транспорте, но обмен
 * рукопожатием, отказом и разрывом проверяется только на сокете.
 * Ошибки здесь того класса, которые фейк не воспроизводит: непрочитанный
 * буфер, зависшее рукопожатие, потерянный отказ.
 */
class TcpCoopTest {

    private val hosts = mutableListOf<TcpCoopHost>()

    @AfterTest
    fun cleanUp() {
        hosts.forEach { runCatching { it.close() } }
        hosts.clear()
    }

    private fun startHost(maxPlayers: Int = 4): TcpCoopHost {
        val host = TcpCoopHost(port = 0, maxPlayers = maxPlayers)
        hosts += host
        return host
    }

    @Test
    fun `client receives its id from the host handshake`() = runBlocking {
        val host = startHost()
        val accepted = acceptAsync(host)

        val client = TcpCoopClient(port = host.localPort, playerName = "tester")
        try {
            assertTrue(client.isConnected)
            assertTrue(client.localPlayerId.isNotBlank(), "хост обязан выдать идентификатор")
            assertNotEquals(host.hostId, client.localPlayerId)

            val hostSideId = awaitValue { accepted.id }
            assertEquals(client.localPlayerId, hostSideId)
        } finally {
            client.close()
        }
    }

    @Test
    fun `action sent by client reaches the host`() = runBlocking {
        val host = startHost()
        val accepted = acceptAsync(host)

        val client = TcpCoopClient(port = host.localPort, playerName = "tester")
        try {
            awaitValue { accepted.id }
            assertTrue(client.send("turn.end", """{"turn":2}""") is Result.Success)

            val incoming = awaitNonNull { host.drainIncoming().takeIf { it.isNotEmpty() } }
            assertEquals(1, incoming.size)
            assertEquals("turn.end", incoming.single().action)
            assertEquals("""{"turn":2}""", incoming.single().payload)
        } finally {
            client.close()
        }
    }

    @Test
    fun `host broadcast reaches every other participant`() = runBlocking {
        val host = startHost(maxPlayers = 4)
        val first = acceptAsync(host)
        val clientA = TcpCoopClient(port = host.localPort, playerName = "a")
        awaitValue { first.id }
        val second = acceptAsync(host)
        val clientB = TcpCoopClient(port = host.localPort, playerName = "b")
        awaitValue { second.id }

        try {
            assertTrue(host.broadcast("phase.changed", """{"phase":"night"}""") is Result.Success)

            val fromA = awaitSuspend {
                (clientA.receive() as? Result.Success)?.value?.takeIf { it.isNotEmpty() }
            }
            val fromB = awaitSuspend {
                (clientB.receive() as? Result.Success)?.value?.takeIf { it.isNotEmpty() }
            }
            assertEquals("phase.changed", fromA.single().action)
            assertEquals("phase.changed", fromB.single().action)
        } finally {
            clientA.close()
            clientB.close()
        }
    }

    @Test
    fun `host rejects a participant beyond the limit`() {
        val host = startHost(maxPlayers = 1)
        val accepted = acceptAsync(host)
        val first = TcpCoopClient(port = host.localPort, playerName = "first")
        // Второй клиент тоже должен быть принят на уровне сокета, иначе
        // соединение останется в очереди accept() и никакого отказа не будет:
        // хост обязан ответить отказом, а не молчать.
        val secondAccept = acceptAsync(host)
        try {
            runBlocking { awaitValue { accepted.id } }

            var failure: Throwable? = null
            try {
                TcpCoopClient(port = host.localPort, playerName = "second")
            } catch (error: Throwable) {
                failure = error
            }

            assertTrue(failure != null, "второй участник не должен подключаться при лимите 1")
            assertTrue(
                failure.message.orEmpty().contains(NetworkControl.REJECT_FULL),
                "отказ обязан называть причину, а не закрывать молча: ${failure.message}",
            )
            // Отказ возвращает null из acceptOne — это успех, а не отсутствие ответа:
            // ждать идентификатор нечего, ждём завершения accept-потока.
            runBlocking { awaitCondition { secondAccept.done.count == 0L } }
            assertNull(secondAccept.id, "отказ не должен выдавать идентификатор участника")
        } finally {
            runBlocking { first.close() }
        }
    }

    @Test
    fun `duplicate delivery is dropped by the inbox`() = runBlocking {
        val host = startHost()
        val accepted = acceptAsync(host)
        val inbox = MultiplayerInbox()

        val client = TcpCoopClient(port = host.localPort, playerName = "tester")
        try {
            awaitValue { accepted.id }
            client.send("turn.end", "{}")

            val first = awaitNonNull { host.drainIncoming().takeIf { it.isNotEmpty() } }
            // Транспорт даёт at-least-once: то же сообщение может прийти снова.
            val repeated: List<IncomingAction> = first + first

            val applied = repeated.count { inbox.accept(it) }
            assertEquals(1, applied, "повторная доставка не должна применяться дважды")
        } finally {
            client.close()
        }
    }

    @Test
    fun `send after close reports failure instead of throwing`() = runBlocking {
        val host = startHost()
        val accepted = acceptAsync(host)
        val client = TcpCoopClient(port = host.localPort, playerName = "tester")
        awaitValue { accepted.id }

        client.close()

        assertTrue(!client.isConnected)
        assertTrue(
            client.send("turn.end", "{}") is Result.Failure,
            "закрытый транспорт отвечает ошибкой, а не падением",
        )
    }

    @Test
    fun `disconnected participant stays in the room but marked offline`() = runBlocking {
        val host = startHost()
        val accepted = acceptAsync(host)
        val client = TcpCoopClient(port = host.localPort, playerName = "tester")
        val id = awaitValue { accepted.id }

        client.close()
        awaitCondition { host.connectedParticipants().none { it == id } }

        assertTrue(id in host.participants(), "разрыв не удаляет участника из сессии")
        assertTrue(id !in host.connectedParticipants(), "но помечает его отключённым")
    }

    private class Accepted {
        @Volatile
        var id: String? = null
        val done = CountDownLatch(1)
    }

    private fun acceptAsync(host: TcpCoopHost): Accepted {
        val accepted = Accepted()
        thread(isDaemon = true, name = "coop-accept-test") {
            accepted.id = host.acceptOne()
            accepted.done.countDown()
        }
        return accepted
    }

    /**
     * Ожидание значения без блокировки потока.
     *
     * `Thread.sleep` внутри `runBlocking` блокирует поток, на котором живёт
     * корутина, и результат, приходящий из другого потока, может не дойти
     * до проверки. Отсюда зависание вместо падения.
     */
    private suspend fun <T> awaitValue(read: () -> T?): T {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            read()?.let { return it }
            kotlinx.coroutines.delay(5)
        }
        error("Timed out waiting for value")
    }

    private suspend fun <T> awaitNonNull(read: () -> T?): T = awaitValue(read)

    private suspend fun <T> awaitSuspend(read: suspend () -> T?): T {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            read()?.let { return it }
            kotlinx.coroutines.delay(5)
        }
        error("Timed out waiting for value")
    }

    private suspend fun awaitCondition(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            if (condition()) return
            kotlinx.coroutines.delay(5)
        }
        error("Condition not met in time")
    }
}
