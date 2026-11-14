package org.oncraft.multiplayer.model

import kotlinx.coroutines.runBlocking
import org.oncraft.core.errors.Result
import org.oncraft.core.errors.Result.Success
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Контракт транспорта и кодек сообщений.
 *
 * Здесь проверяется то, что не зависит от сокета: формат сообщения,
 * отбрасывание повторов и поведение офлайн-транспорта.
 */
class NetworkTransportTest {

    private fun message(
        id: String = "m1",
        sender: String = "p1",
        action: String = "turn.end",
        payload: String = "{}",
        control: Boolean = false,
    ) = NetworkMessage(
        messageId = id,
        senderId = sender,
        action = action,
        payload = payload,
        control = control,
    )

    @Test
    fun `message survives json round trip`() {
        val original = message(payload = """{"turn":3}""")
        val decoded = NetworkCodec.decode(NetworkCodec.encode(original))
        assertEquals(original, decoded)
    }

    @Test
    fun `schema version is carried and checked`() {
        val encoded = NetworkCodec.encode(message()).replace("\"schemaVersion\":1", "\"schemaVersion\":99")
        val error = assertFailsWith<IllegalArgumentException> { NetworkCodec.decode(encoded) }
        assertTrue(error.message!!.contains("Unsupported schema"))
    }

    @Test
    fun `blank action is rejected`() {
        val encoded = NetworkCodec.encode(message()).replace("\"action\":\"turn.end\"", "\"action\":\"\"")
        assertFailsWith<IllegalArgumentException> { NetworkCodec.decode(encoded) }
    }

    @Test
    fun `blank line is rejected`() {
        assertFailsWith<IllegalArgumentException> { NetworkCodec.decode("  ") }
    }

    @Test
    fun `welcome payload carries rejection reason`() {
        val payload = NetworkCodec.encodePayload(
            WelcomePayload(playerId = "", hostId = "host", rejectReason = NetworkControl.REJECT_FULL),
        )
        val decoded = NetworkCodec.decodeWelcome(payload)
        assertEquals(NetworkControl.REJECT_FULL, decoded.rejectReason)
    }

    @Test
    fun `inbox drops duplicates and keeps order`() {
        val inbox = MultiplayerInbox()
        val first = IncomingAction("m1", "p1", "turn.end", "{}")
        val second = IncomingAction("m2", "p1", "turn.end", "{}")

        assertTrue(inbox.accept(first))
        assertFalse(inbox.accept(first), "повтор того же сообщения не применяется")
        assertTrue(inbox.accept(second))
        assertEquals(2, inbox.size())
    }

    @Test
    fun `inbox treats same id from different senders as distinct`() {
        val inbox = MultiplayerInbox()
        assertTrue(inbox.accept(IncomingAction("m1", "p1", "a", "")))
        assertTrue(
            inbox.accept(IncomingAction("m1", "p2", "a", "")),
            "идентификатор уникален в пределах отправителя, а не глобально",
        )
    }

    @Test
    fun `inbox evicts oldest beyond retention`() {
        val inbox = MultiplayerInbox(retention = 2)
        listOf("m1", "m2", "m3").forEach { inbox.accept(IncomingAction(it, "p1", "a", "")) }

        assertEquals(2, inbox.size())
        assertTrue(
            inbox.accept(IncomingAction("m1", "p1", "a", "")),
            "вытесненный идентификатор уже не считается повтором",
        )
    }

    @Test
    fun `non positive retention is rejected`() {
        assertFailsWith<IllegalArgumentException> { MultiplayerInbox(retention = 0) }
    }

    @Test
    fun `offline transport echoes to itself`() = runBlocking {
        val transport = OfflineTransport(playerId = "solo")
        assertTrue(transport.isConnected)
        assertEquals("solo", transport.localPlayerId)

        assertIs<Success<Unit>>(transport.send("turn.end", "{}"))
        val received = assertIs<Success<List<IncomingAction>>>(transport.receive()).value
        assertEquals(1, received.size)
        assertEquals("turn.end", received.single().action)
        assertEquals("solo", received.single().senderId)

        val empty = assertIs<Success<List<IncomingAction>>>(transport.receive()).value
        assertTrue(empty.isEmpty(), "повторный receive возвращает пусто")
    }

    @Test
    fun `reliability marks a channel, not a game mode`() {
        // Два значения покрывают двухканальную схему: TCP — то, что нельзя
        // потерять; UDP — то, что можно. Пошаговый ход всегда RELIABLE.
        assertEquals(2, NetworkReliability.entries.size)
        assertEquals(NetworkReliability.RELIABLE, NetworkReliability.entries[0])
        assertEquals(NetworkReliability.UNRELIABLE, NetworkReliability.entries[1])
    }

    @Test
    fun `offline transport is reliable because it loses nothing`() = runBlocking {
        val transport = OfflineTransport()
        assertEquals(NetworkReliability.RELIABLE, transport.reliability)
    }
}
