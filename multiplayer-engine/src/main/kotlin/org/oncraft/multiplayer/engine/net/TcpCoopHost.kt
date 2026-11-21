package org.oncraft.multiplayer.engine.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.oncraft.core.errors.Result
import org.oncraft.multiplayer.model.HelloPayload
import org.oncraft.multiplayer.model.IncomingAction
import org.oncraft.multiplayer.model.NETWORK_SCHEMA_VERSION
import org.oncraft.multiplayer.model.NetworkCodec
import org.oncraft.multiplayer.model.NetworkControl
import org.oncraft.multiplayer.model.NetworkMessage
import org.oncraft.multiplayer.model.WelcomePayload
import java.io.BufferedReader
import java.io.BufferedWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/**
 * Хост кооперативной сессии по TCP.
 *
 * ## Роль
 *
 * Хост только доставляет. Правила ходов, порядок инициативы и разрешение
 * конфликтов живут в `:multiplayer-engine` и в `PlayerState.group`, а не здесь.
 * Если хост начнёт решать, чей ход, получится второй источник правды, который
 * разойдётся с локальным путём в одиночной игре.
 *
 * ## Отключение участника
 *
 * Разрыв соединения не удаляет участника из сессии: он помечается
 * отключённым, чтобы ход можно было передать и вернуть. Удаление —
 * отдельное решение правил, а не следствие сетевой ошибки.
 *
 * ## Предел участников
 *
 * [maxPlayers] ограничивает комнату. Отказ приходит явным `WELCOME`
 * с `rejectReason`, а не молчаливым закрытием: клиент должен уметь
 * показать причину.
 */
class TcpCoopHost(
    port: Int = TcpCoopClient.DEFAULT_PORT,
    private val maxPlayers: Int = DEFAULT_MAX_PLAYERS,
    private val hostName: String = "host",
) : AutoCloseable {

    private val server = ServerSocket(port, BACKLOG, InetAddress.getLoopbackAddress())
    private val sequence = AtomicLong(0)
    private val participants = CopyOnWriteArrayList<Participant>()
    private val inbox = ArrayDeque<IncomingAction>()

    @Volatile
    private var running = true

    init {
        require(maxPlayers in 1..MAX_PLAYERS_LIMIT) { "maxPlayers must be 1..$MAX_PLAYERS_LIMIT" }
    }

    /** Порт, на котором реально слушает хост. */
    val localPort: Int get() = server.localPort

    /** Идентификатор хоста как участника. */
    val hostId: String = "host"

    private class Participant(
        val id: String,
        val name: String,
        val socket: Socket,
        val writer: BufferedWriter,
    ) {
        @Volatile
        var connected: Boolean = true
    }

    /**
     * Принять одного участника. Блокирует до подключения или закрытия хоста.
     *
     * @return идентификатор подключённого участника или `null`, если хост закрыт
     */
    fun acceptOne(): String? {
        if (!running) return null
        val socket = try {
            server.accept()
        } catch (_: Exception) {
            return null
        }
        socket.tcpNoDelay = true
        val reader = socket.getInputStream().bufferedReader(Charsets.UTF_8)
        val writer = socket.getOutputStream().bufferedWriter(Charsets.UTF_8)

        val helloLine = reader.readLine()
        if (helloLine == null) {
            runCatching { socket.close() }
            return null
        }
        val message = runCatching { NetworkCodec.decode(helloLine) }.getOrNull()
        if (message == null || message.action != NetworkControl.HELLO) {
            reject(writer, NetworkControl.REJECT_SCHEMA)
            runCatching { socket.close() }
            return null
        }
        if (participants.size >= maxPlayers) {
            reject(writer, NetworkControl.REJECT_FULL)
            runCatching { socket.close() }
            return null
        }

        val name = runCatching {
            NetworkCodec.decodeHello(message.payload).playerName
        }.getOrDefault("player")
        val id = "p${sequence.incrementAndGet()}"
        participants += Participant(id, name, socket, writer)
        writeRaw(
            writer,
            NetworkMessage(
                messageId = nextMessageId(),
                senderId = hostId,
                action = NetworkControl.WELCOME,
                payload = NetworkCodec.encodePayload(
                    WelcomePayload(
                        playerId = id,
                        hostId = hostId,
                        players = participants.map { it.id },
                    ),
                ),
                control = true,
            ),
        )
        startReading(id, reader)
        return id
    }

    /** Идентификаторы подключённых участников, включая хоста. */
    fun participants(): List<String> = listOf(hostId) + participants.map { it.id }

    /** Адресат и состояние: кто сейчас на связи. */
    fun connectedParticipants(): List<String> =
        listOf(hostId) + participants.filter { it.connected }.map { it.id }

    /** Отправить действие всем, кроме [exceptId]. */
    suspend fun broadcast(action: String, payload: String, exceptId: String? = null): Result<Unit> =
        withContext(Dispatchers.IO) {
            val message = NetworkMessage(
                messageId = nextMessageId(),
                senderId = hostId,
                action = action,
                payload = payload,
            )
            var failure: Exception? = null
            for (participant in participants) {
                if (participant.id == exceptId) continue
                try {
                    writeRaw(participant.writer, message)
                } catch (error: Exception) {
                    participant.connected = false
                    failure = error
                }
            }
            if (failure == null) Result.Success(Unit) else Result.Failure(failure)
        }

    /** Отправить действие одному участнику. */
    suspend fun sendTo(playerId: String, action: String, payload: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            val participant = participants.firstOrNull { it.id == playerId }
                ?: return@withContext Result.Failure(IllegalArgumentException("Unknown participant $playerId"))
            try {
                writeRaw(
                    participant.writer,
                    NetworkMessage(
                        messageId = nextMessageId(),
                        senderId = hostId,
                        action = action,
                        payload = payload,
                    ),
                )
                Result.Success(Unit)
            } catch (error: Exception) {
                participant.connected = false
                Result.Failure(error)
            }
        }

    /** Забрать накопленные входящие действия от участников. */
    fun drainIncoming(): List<IncomingAction> {
        if (inbox.isEmpty()) return emptyList()
        val drained = inbox.toList()
        inbox.clear()
        return drained
    }

    override fun close() {
        running = false
        for (participant in participants) {
            participant.connected = false
            runCatching { participant.writer.close() }
            runCatching { participant.socket.close() }
        }
        participants.clear()
        runCatching { server.close() }
    }

    private fun startReading(id: String, reader: BufferedReader) {
        val thread = Thread({ readLoop(id, reader) }, "coop-host-reader-$id")
        thread.isDaemon = true
        thread.start()
    }

    private fun readLoop(id: String, reader: BufferedReader) {
        try {
            while (running) {
                val line = reader.readLine() ?: break
                val message = runCatching { NetworkCodec.decode(line) }.getOrNull() ?: continue
                if (message.control) continue
                synchronized(inbox) {
                    inbox.addLast(
                        IncomingAction(
                            messageId = message.messageId,
                            senderId = id,
                            action = message.action,
                            payload = message.payload,
                        ),
                    )
                }
            }
        } catch (_: Exception) {
            // Разрыв — это отключение, а не удаление участника.
        } finally {
            participants.firstOrNull { it.id == id }?.connected = false
        }
    }

    private fun reject(writer: BufferedWriter, reason: String) {
        runCatching {
            writeRaw(
                writer,
                NetworkMessage(
                    messageId = nextMessageId(),
                    senderId = hostId,
                    action = NetworkControl.WELCOME,
                    payload = NetworkCodec.encodePayload(
                        WelcomePayload(playerId = "", hostId = hostId, rejectReason = reason),
                    ),
                    control = true,
                ),
            )
        }
    }

    private fun writeRaw(writer: BufferedWriter, message: NetworkMessage) {
        writer.write(NetworkCodec.encode(message))
        writer.newLine()
        writer.flush()
    }

    private fun nextMessageId(): String = "h-${sequence.incrementAndGet()}"

    companion object {
        const val DEFAULT_MAX_PLAYERS: Int = 4
        const val MAX_PLAYERS_LIMIT: Int = 8
        private const val BACKLOG = 8
    }
}
