package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-200: единая запись живого лога.
 *
 * Раньше лог был `List<String>`, и каждая из 7 точек записи формировала
 * свою строку: `[k0s] "..."`, `[bot_1 (k0s)] "..."`, `[player] "@bot_1 ..."`.
 * Парсинг этого в UI ломался, дублировал сообщения и путал авторов.
 *
 * Теперь одна запись = одна структура. Текст в [text] — **чистый**:
 * без `[...]`, без `@`, без кавычек. Всё остальное — поля.
 *
 * @param author    кто говорит: игрок / бот / система / рассказчик
 * @param senderId  стабильный ID отправителя (`player`, `bot_1`, `system`, `n0de`)
 * @param day       игровой день, в который прозвучало
 * @param stepId    шаг, на котором прозвучало (null — вне шага)
 * @param text      чистый текст реплики
 * @param target    к кому обращение (`bot_1`, `player`, null — ни к кому)
 */
data class ChatMessage @JsonCreator constructor(
    @JsonProperty("author") val author: ChatAuthor,
    @JsonProperty("senderId") val senderId: String,
    @JsonProperty("day") val day: Int = 0,
    @JsonProperty("stepId") val stepId: String? = null,
    @JsonProperty("text") val text: String,
    @JsonProperty("target") val target: String? = null,
) {
    init {
        require(senderId.isNotBlank()) { "ChatMessage.senderId must not be blank" }
    }

    /** Идёт ли это сообщение в живой чат (а не в терминал). */
    @get:JsonIgnore
    val belongsToChat: Boolean get() = author != ChatAuthor.NARRATOR

    /** Идёт ли это сообщение в терминал (голоса n0de / компилятора). */
    @get:JsonIgnore
    val belongsToTerminal: Boolean get() = author == ChatAuthor.NARRATOR
}

/**
 * Автор реплики в живом логе.
 *
 * [NARRATOR] — голоса повествования (n0de, компилятор). Они НЕ идут в чат:
 * терминал рисует их отдельным потоком блоков.
 */
enum class ChatAuthor {
    PLAYER,
    BOT,
    SYSTEM,
    NARRATOR,
}

/**
 * TD-200: фабрики записей лога — единая точка создания.
 *
 * Любая часть движка, которой нужно сказать что-то в лог, зовёт одну из этих
 * функций, а не склеивает строку вручную. Так формат нельзя «забыть».
 */
object Chat {

    fun player(day: Int, text: String, stepId: String? = null, target: String? = null): ChatMessage =
        ChatMessage(ChatAuthor.PLAYER, SENDER_PLAYER, day, stepId, text, target)

    fun bot(day: Int, botId: String, text: String, stepId: String? = null, target: String? = null): ChatMessage =
        ChatMessage(ChatAuthor.BOT, botId, day, stepId, text, target)

    fun system(day: Int, text: String, stepId: String? = null): ChatMessage =
        ChatMessage(ChatAuthor.SYSTEM, SENDER_SYSTEM, day, stepId, text)

    fun narrator(day: Int, voiceId: String, text: String, stepId: String? = null): ChatMessage =
        ChatMessage(ChatAuthor.NARRATOR, voiceId, day, stepId, text)

    const val SENDER_PLAYER = "player"
    const val SENDER_SYSTEM = "system"
}
