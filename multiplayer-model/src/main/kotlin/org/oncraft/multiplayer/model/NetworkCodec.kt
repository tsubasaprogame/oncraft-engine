package org.oncraft.multiplayer.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper

/**
 * Кодирование и разбор сетевых сообщений.
 *
 * Отдельный объект, а не методы транспорта: формат сообщения должен
 * проверяться тестами без сокета, а транспорт — без знания о JSON.
 */
object NetworkCodec {
    private val mapper = jacksonObjectMapper()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    fun encode(message: NetworkMessage): String = mapper.writeValueAsString(message)

    /**
     * Разобрать строку.
     *
     * @throws IllegalArgumentException если строка не является сообщением
     *   поддерживаемой версии схемы
     */
    fun decode(line: String): NetworkMessage {
        require(line.isNotBlank()) { "Empty network message" }
        val message = mapper.readValue(line, NetworkMessage::class.java)
        require(message.schemaVersion == NETWORK_SCHEMA_VERSION) {
            "Unsupported schema ${message.schemaVersion}, expected $NETWORK_SCHEMA_VERSION"
        }
        require(message.messageId.isNotBlank()) { "messageId must not be blank" }
        require(message.action.isNotBlank()) { "action must not be blank" }
        return message
    }

    fun encodePayload(value: Any): String = mapper.writeValueAsString(value)

    fun decodeHello(payload: String): HelloPayload = mapper.readValue(payload, HelloPayload::class.java)

    fun decodeWelcome(payload: String): WelcomePayload = mapper.readValue(payload, WelcomePayload::class.java)
}
