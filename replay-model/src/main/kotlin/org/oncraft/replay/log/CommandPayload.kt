package org.oncraft.replay.log

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.module.kotlin.registerKotlinModule

/**
 * JSON-кодирование аргументов команды (TD-230 Фаза 1).
 *
 * ## Зачем отдельный объект, а не Jackson в сессии
 *
 * `SystemSession` — игровой слой, он не должен знать про формат лога. Если
 * сериализация рассыпана по сессии, то смена формата (например, на бинарный
 * для компактности) потребует правок в десятке мест.
 *
 * ## Почему настройки жёстко зашиты, а не берутся из общего маппера
 *
 * Лог — **долгоживущий артефакт**: его пишут сейчас, а читают через полгода
 * другой сборкой. Поэтому:
 *  - `FAIL_ON_UNKNOWN_PROPERTIES = false` — новая версия может добавить поле,
 *    а старая сборка обязана прочесть старую запись без падения;
 *  - `WRITE_DATES_AS_TIMESTAMPS = false` — читаемо для человека, а лог
 *    открывают руками при разборе бага;
 *  - `ORDER_MAP_ENTRIES_BY_KEYS` — стабильный байтовый вид, иначе один и тот же
 *    лог даёт разный JSON и бесполезен для сравнения хэшей.
 *
 * ## Отказоустойчивость
 *
 * `encode` **никогда не бросает** на игровом пути: если сериализация не удалась,
 * это не повод ронять бой. Возвращается маркер `UNENCODABLE`, а факт считается
 * в [encodeFailures]. Молча терять данные нельзя — поэтому счётчик, а не тишина.
 */
object CommandPayload {

    /**
     * Маркер неудачной сериализации.
     *
     * Реплей такую команду **не** воспроизведёт, но и не упадёт: он увидит
     * маркер и пропустит запись, сохранив работоспособность остального лога.
     */
    const val UNENCODABLE: String = "{\"_unencodable\":true}"

    /** Сколько раз `encode` не смог сериализовать. Для диагностики и тестов. */
    @Volatile
    var encodeFailures: Long = 0L
        private set

    private val mapper: ObjectMapper = ObjectMapper()
        .registerKotlinModule()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false)
        .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)

    /** Сериализовать аргументы. Не бросает. */
    fun encode(value: Any?): String {
        if (value == null) return "{}"
        return try {
            mapper.writeValueAsString(value)
        } catch (e: Exception) {
            encodeFailures++
            UNENCODABLE
        }
    }

    /**
     * Прочитать аргументы.
     *
     * @return `null`, если payload повреждён или помечен [UNENCODABLE].
     *   Вызывающий обязан это обработать: реплей — пропустить, диагностика —
     *   сообщить. Исключения наружу не выходят по той же причине, что и в `encode`.
     */
    fun <T> decode(payload: String, type: Class<T>): T? {
        if (payload.isBlank() || payload == UNENCODABLE) return null
        return try {
            mapper.readValue(payload, type)
        } catch (e: Exception) {
            null
        }
    }

    /** Проверка: payload пригоден для реплея. */
    fun isReplayable(payload: String): Boolean =
        payload.isNotBlank() && payload != UNENCODABLE
}
