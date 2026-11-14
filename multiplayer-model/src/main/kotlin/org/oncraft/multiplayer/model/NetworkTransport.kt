package org.oncraft.multiplayer.model

import org.oncraft.core.errors.Result

/**
 * Транспорт для кооперативной сессии.
 *
 * ## Что здесь контракт, а что реализация
 *
 * Интерфейс намеренно ничего не знает про сокеты, потоки хоста или формат
 * сообщений. Это позволяет проверять правила коопа на [OfflineTransport]
 * и на счётчике в памяти, не поднимая сеть.
 *
 * ## Почему пары action/payload, а не типизированные сообщения
 *
 * Правила коопа живут в `:multiplayer-engine` и меняются чаще транспорта.
 * Типизированные сообщения означали бы правку модели при каждом новом
 * действии. Строковый `action` с JSON-payload держит границу стабильной:
 * неизвестное действие доходит до движка и отклоняется там, где есть контекст.
 *
 * ## Модель доставки
 *
 * Доставка **at-least-once**: сообщение может прийти дважды, но не может
 * потеряться молча. Поэтому каждое действие несёт `messageId`, а повтор
 * отбрасывается по нему в [MultiplayerInbox]. Это то же правило, что
 * идемпотентность `CommandGate` в рендер-мосте.
 */
interface NetworkTransport {
    /** Есть ли соединение прямо сейчас. */
    val isConnected: Boolean

    /**
     * Роль канала: надёжный или нет.
     *
     * Правила игры не должны менять поведение от этого флага, но им нужно
     * знать, можно ли рассчитывать на порядок и доставку. Диагностика
     * и UI тоже различают случаи «сообщение потерялось штатно» и «канал сломан».
     */
    val reliability: NetworkReliability get() = NetworkReliability.RELIABLE

    /**
     * Идентификатор локального участника.
     *
     * Пустая строка, пока соединение не установлено: идентификатор выдаёт
     * хост при подключении, а не клиент сам себе.
     */
    val localPlayerId: String

    /** Отправить действие. Ошибка означает, что сообщение не ушло. */
    suspend fun send(action: String, payload: String): Result<Unit>

    /**
     * Забрать накопившиеся входящие сообщения.
     *
     * Пустой список — это не ошибка, а «пока ничего не пришло».
     * `Result.Failure` означает разрыв или ошибку протокола, после которой
     * транспорт надо пересоздать.
     */
    suspend fun receive(): Result<List<IncomingAction>>

    /** Закрыть транспорт. Повторный вызов безопасен. */
    suspend fun close() {}
}

/**
 * Роль канала в двухканальной схеме.
 *
 * - [RELIABLE] — TCP: сервер ↔ тонкий клиент. Лобби, приказы хода, результаты.
 *   Порядок и доставка гарантированы; потеря ломает состояние.
 * - [UNRELIABLE] — UDP: между игроками в матче. Позиция, ввод.
 *   Потеря отдельного сообщения штатна и сглаживается интерполяцией.
 *
 * Критерий выбора — цена потери, а не тип игры: пошаговые ходы под
 * [UNRELIABLE] не попадают никогда.
 */
enum class NetworkReliability {
    RELIABLE,
    UNRELIABLE,
}

/**
 * Входящее действие вместе с идентификатором для отбрасывания повторов.
 *
 * @param messageId стабильный идентификатор отправки; повтор с тем же
 *   `messageId` от того же `senderId` не должен применяться дважды
 * @param senderId кто отправил
 */
data class IncomingAction(
    val messageId: String,
    val senderId: String,
    val action: String,
    val payload: String,
)

/**
 * Транспорт без сети: всё отправленное тут же возвращается обратно.
 *
 * Нужен для двух вещей: проверки правил коопа в одиночном режиме и тестов,
 * где вторая сторона не требуется. `isConnected` при этом `true`, потому что
 * с точки зрения движка сессия жива.
 */
class OfflineTransport(
    private val playerId: String = "local_player",
) : NetworkTransport {
    override val isConnected: Boolean = true
    override val localPlayerId: String get() = playerId

    /** Локальный эхо-транспорт ничего не теряет — он надёжный. */
    override val reliability: NetworkReliability get() = NetworkReliability.RELIABLE

    private val queue = ArrayDeque<IncomingAction>()
    private var sequence = 0L

    override suspend fun send(action: String, payload: String): Result<Unit> {
        queue.addLast(
            IncomingAction(
                messageId = "$playerId-${sequence++}",
                senderId = playerId,
                action = action,
                payload = payload,
            ),
        )
        return Result.Success(Unit)
    }

    override suspend fun receive(): Result<List<IncomingAction>> {
        if (queue.isEmpty()) return Result.Success(emptyList())
        val drained = queue.toList()
        queue.clear()
        return Result.Success(drained)
    }
}

/**
 * Отбрасывает повторно доставленные сообщения.
 *
 * ## Зачем отдельный класс, а не проверка на месте
 *
 * Транспорт даёт at-least-once, а правила коопа должны видеть каждое действие
 * ровно один раз. Проверка «а не видел ли я это», раскиданная по обработчикам,
 * рано или поздно забывается в одном из них — и ход применяется дважды.
 *
 * Память ограничена: помним последние [retention] идентификаторов. Старые
 * вытесняются, потому что повтор через час после отправки уже неактуален.
 */
class MultiplayerInbox(
    private val retention: Int = DEFAULT_RETENTION,
) {
    private val seen = LinkedHashSet<String>()

    init {
        require(retention > 0) { "retention must be positive" }
    }

    /**
     * @return `true`, если сообщение новое и его надо обработать;
     *   `false` для повтора.
     */
    fun accept(message: IncomingAction): Boolean {
        val key = "${message.senderId}:${message.messageId}"
        if (!seen.add(key)) return false
        while (seen.size > retention) {
            val eldest = seen.iterator()
            eldest.next()
            eldest.remove()
        }
        return true
    }

    /** Сколько идентификаторов сейчас в памяти. */
    fun size(): Int = seen.size

    fun clear() = seen.clear()

    companion object {
        /** 512 сообщений — это несколько минут активной сессии. */
        const val DEFAULT_RETENTION: Int = 512
    }
}
