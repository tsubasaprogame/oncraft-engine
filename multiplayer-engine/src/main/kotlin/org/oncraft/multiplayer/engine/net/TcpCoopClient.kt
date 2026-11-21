package org.oncraft.multiplayer.engine.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.oncraft.core.errors.Result
import org.oncraft.multiplayer.model.IncomingAction
import org.oncraft.multiplayer.model.NetworkCodec
import org.oncraft.multiplayer.model.NetworkControl
import org.oncraft.multiplayer.model.NetworkMessage
import org.oncraft.multiplayer.model.NETWORK_SCHEMA_VERSION
import org.oncraft.multiplayer.model.NetworkTransport
import org.oncraft.multiplayer.model.WelcomePayload
import java.io.BufferedReader
import java.io.BufferedWriter
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicLong

/**
 * Клиент кооперативной сессии по TCP.
 *
 * ## Почему TCP и почему loopback
 *
 * Это **локальный кооператив одного хоста**: хост и клиент на одной машине
 * или в одной локальной сети. TCP выбран из-за порядка и надёжности: правила
 * коопа построены на очередности ходов, а не на свежести позиции. Для
 * реального времени (гонки, шутер) нужен отдельный протокол, и он сюда
 * не подмешивается.
 *
 * ## Что делает конструктор
 *
 * Подключается и обменивается рукопожатием **синхронно**: после создания
 * объект либо подключён и знает свой `playerId`, либо конструктор бросил.
 * Это убирает состояние «подключаюсь» из правил коопа — движку не нужно
 * ждать асинхронного события, чтобы понять, кто он.
 *
 * Тот же приём, что у `RenderClient`: сокет открывается в конструкторе,
 * а чтение идёт в фоновом потоке.
 */
class TcpCoopClient(
    host: String = InetAddress.getLoopbackAddress().hostAddress,
    port: Int = DEFAULT_PORT,
    private val playerName: String = "player",
    connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
) : NetworkTransport {

    private val socket = Socket()
    private val writer: BufferedWriter
    private val reader: BufferedReader
    private val sequence = AtomicLong(0)

    @Volatile
    private var closed = false

    @Volatile
    private var assignedId: String = ""

    override val isConnected: Boolean
        get() = !closed && socket.isConnected && !socket.isClosed

    /** TCP: канал сервер ↔ тонкий клиент. Потеря сообщения ломает состояние. */
    override val reliability: org.oncraft.multiplayer.model.NetworkReliability
        get() = org.oncraft.multiplayer.model.NetworkReliability.RELIABLE

    override val localPlayerId: String
        get() = assignedId

    init {
        socket.connect(java.net.InetSocketAddress(host, port), connectTimeoutMs)
        socket.tcpNoDelay = true
        // Таймаут чтения: рукопожатие и receive не должны висеть вечно,
        // если собеседник замолчал. Без него тест или игра зависает
        // вместо явной ошибки.
        socket.soTimeout = READ_TIMEOUT_MS
        writer = socket.getOutputStream().bufferedWriter(Charsets.UTF_8)
        reader = socket.getInputStream().bufferedReader(Charsets.UTF_8)

        // Рукопожатие: клиент представляется, хост выдаёт идентификатор.
        // Если хост отказал — конструктор бросает, и объект не существует.
        writeRaw(
            NetworkMessage(
                messageId = nextMessageId(),
                senderId = "",
                action = NetworkControl.HELLO,
                payload = NetworkCodec.encodePayload(
                    org.oncraft.multiplayer.model.HelloPayload(playerName),
                ),
                control = true,
            ),
        )
        val line = reader.readLine() ?: throw IllegalStateException("Host closed during handshake")
        val welcome = NetworkCodec.decode(line)
        require(welcome.action == NetworkControl.WELCOME) {
            "Expected WELCOME, got ${welcome.action}"
        }
        val payload = NetworkCodec.decodeWelcome(welcome.payload)
        val reject = payload.rejectReason
        if (reject != null) throw IllegalStateException("Host rejected connection: $reject")
        assignedId = payload.playerId
    }

    override suspend fun send(action: String, payload: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!isConnected) return@withContext Result.Failure(IllegalStateException("Not connected"))
        try {
            writeRaw(
                NetworkMessage(
                    messageId = nextMessageId(),
                    senderId = assignedId,
                    action = action,
                    payload = payload,
                ),
            )
            Result.Success(Unit)
        } catch (error: Exception) {
            closed = true
            Result.Failure(error)
        }
    }

    override suspend fun receive(): Result<List<IncomingAction>> = withContext(Dispatchers.IO) {
        if (!isConnected) return@withContext Result.Failure(IllegalStateException("Not connected"))
        val collected = ArrayList<IncomingAction>()
        try {
            // Читаем столько, сколько уже пришло: сокет неблокирующего чтения
            // «до конца» здесь нет, поэтому опираемся на готовность буфера.
            while (reader.ready()) {
                val line = reader.readLine() ?: break
                toIncoming(line)?.let { collected += it }
            }
            Result.Success(collected)
        } catch (error: Exception) {
            closed = true
            Result.Failure(error)
        }
    }

    override suspend fun close() {
        closed = true
        runCatching { writer.close() }
        runCatching { reader.close() }
        runCatching { socket.close() }
    }

    private fun toIncoming(line: String): IncomingAction? {
        val message = runCatching { NetworkCodec.decode(line) }.getOrNull() ?: return null
        if (message.control) return null
        return IncomingAction(
            messageId = message.messageId,
            senderId = message.senderId,
            action = message.action,
            payload = message.payload,
        )
    }

    private fun writeRaw(message: NetworkMessage) {
        writer.write(NetworkCodec.encode(message))
        writer.newLine()
        writer.flush()
    }

    private fun nextMessageId(): String = "$CLIENT_PREFIX-${sequence.incrementAndGet()}"

    companion object {
        const val DEFAULT_PORT: Int = 4757
        const val DEFAULT_CONNECT_TIMEOUT_MS: Int = 5_000
        /** Таймаут чтения: молчащий собеседник даёт ошибку, а не вечное ожидание. */
        const val READ_TIMEOUT_MS: Int = 5_000
        private const val CLIENT_PREFIX = "c"
    }
}
