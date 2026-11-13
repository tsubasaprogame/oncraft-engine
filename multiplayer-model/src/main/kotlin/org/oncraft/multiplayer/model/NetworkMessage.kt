package org.oncraft.multiplayer.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Сообщение обмена между участниками кооперативной сессии.
 *
 * ## Формат на проводе
 *
 * JSON Lines: одно сообщение — одна строка. Тот же формат, что у рендер-моста,
 * и по той же причине: его видно глазами в отладке, он переживает обрыв
 * посреди потока и не требует схемы для разбора кадра.
 *
 * ## Версия схемы
 *
 * [schemaVersion] обязательна и проверяется при приёме. Добавлять поля можно
 * без смены версии, если у них есть безопасные значения по умолчанию.
 * Изменять смысл существующего поля — только через новую версию.
 */
data class NetworkMessage @JsonCreator constructor(
    @JsonProperty("schemaVersion") val schemaVersion: Int = NETWORK_SCHEMA_VERSION,
    @JsonProperty("messageId") val messageId: String,
    @JsonProperty("senderId") val senderId: String,
    @JsonProperty("action") val action: String,
    @JsonProperty("payload") val payload: String = "",
    /**
     * `true` для служебных сообщений транспорта (`hello`, `welcome`, `ping`).
     *
     * Служебные не доходят до правил коопа: их обрабатывает сам транспорт.
     */
    @JsonProperty("control") val control: Boolean = false,
)

/** Ответ хоста на подключение: выдаёт участнику его идентификатор. */
data class HelloPayload @JsonCreator constructor(
    @JsonProperty("playerName") val playerName: String,
)

data class WelcomePayload @JsonCreator constructor(
    @JsonProperty("playerId") val playerId: String,
    @JsonProperty("hostId") val hostId: String,
    @JsonProperty("players") val players: List<String> = emptyList(),
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty("rejectReason") val rejectReason: String? = null,
)

/**
 * Имена служебных действий.
 *
 * Строки, а не enum: неизвестное действие не должно ломать разбор на стороне,
 * которая обновилась раньше.
 */
object NetworkControl {
    const val HELLO = "net.hello"
    const val WELCOME = "net.welcome"
    const val PING = "net.ping"
    const val LEAVE = "net.leave"

    /** Код отказа в подключении. */
    const val REJECT_FULL = "ROOM_FULL"
    const val REJECT_SCHEMA = "INCOMPATIBLE_SCHEMA"
    const val REJECT_CLOSED = "HOST_CLOSED"
}

/** Текущая версия сетевой схемы кооператива. */
const val NETWORK_SCHEMA_VERSION: Int = 1
