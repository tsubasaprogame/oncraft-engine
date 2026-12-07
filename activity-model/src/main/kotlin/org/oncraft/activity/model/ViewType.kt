package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonValue

/**
 * ACTIVITY Фаза 4a: как раскладываются панели экрана квеста.
 *
 * ## Два режима и зачем они разные
 *
 * [SINGLE] — одна панель на весь экран. Это поведение до 4a: чат занимает
 * всё место, как в терминале.
 *
 * [SWITCHER] — панели сгруппированы в табы, игрок переключается сам.
 * Нужен, когда чат копится, а игрок хочет посмотреть карту или картинку,
 * не теряя ленту. Это базовая эргономика групповой игры, и она дешевле
 * сейчас, пока экран всё равно переписывается.
 *
 * ## Почему enum, а не строка
 *
 * Та же причина, что в [PanelType]: опечатка в JSON не должна молча
 * превращаться в дефолтную вёрстку. См. AGENTS.md §Rules — для полей
 * JSON используем `enum`, не `sealed interface`.
 *
 * @param id строковый идентификатор в JSON (`single` / `switcher`)
 */
enum class ViewType(@get:JsonValue val id: String) {
    /** Одна панель занимает весь экран — поведение до фазы 4a. */
    SINGLE("single"),

    /** Панели в табах; игрок переключает вручную. */
    SWITCHER("switcher"),
    ;

    companion object {
        /** Найти режим по строке из JSON; `null` — неизвестный. */
        fun fromIdOrNull(id: String): ViewType? =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) }

        /**
         * Строгая версия для Jackson: неизвестное значение — исключение,
         * а не тихий откат на [SINGLE].
         */
        @JvmStatic
        @JsonCreator
        fun fromId(id: String): ViewType =
            fromIdOrNull(id) ?: throw IllegalArgumentException(
                "Неизвестный ViewType: '$id'. Допустимые: ${entries.map { it.id }}",
            )

        @JvmStatic
        val validIds: List<String> get() = entries.map { it.id }
    }
}
