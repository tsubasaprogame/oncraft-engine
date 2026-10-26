package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonValue

/**
 * ACTIVITY Фаза 4a: откуда квест берёт предметы.
 *
 * ## Зачем отдельный тип, а не строка
 *
 * Идентификатор источника попадает в JSON (`"inventorySources": ["quest", "ship"]`)
 * и в валидатор. Строка без проверки означала бы, что опечатка `"shp"` тихо
 * отключит источник — игрок увидит пустой инвентарь и не поймёт почему.
 * Enum-обёртка не даёт загрузить неизвестный источник: Jackson бросит
 * исключение при чтении контента, а не в рантайме.
 *
 * ## Read-only vs мутируемый
 *
 * Только [Quest] **мутируется** квестом. [Player] и [Ship] — источники
 * **только для чтения**: квест может проверить наличие предмета, но не
 * забрать его у игрока или корабля. Иначе квестовая логика получила бы
 * право менять `PlayerEngine.inventory` в обход `PlayerDialogueActionApplier`,
 * где живут все 13 типов последствий.
 *
 * @param id строковый идентификатор в JSON (`quest` / `player` / `ship`)
 */
enum class ItemSource(@get:JsonValue val id: String) {
    /** Инвентарь квеста — `questStats["inventory.<itemId>"]`. Мутируется командами квеста. */
    QUEST("quest"),

    /** Инвентарь игрока — read-only. Мутации идут через `PlayerDialogueActionApplier`. */
    PLAYER("player"),

    /** Инвентарь корабля — read-only. Мутации идут через `ShipLoadoutService`. */
    SHIP("ship"),
    ;

    companion object {
        /**
         * Найти источник по строке из JSON.
         *
         * Возвращает `null` для неизвестного идентификатора — валидатор
         * должен превратить это в ошибку контента, а не в молчаливый пропуск.
         */
        fun fromIdOrNull(id: String): ItemSource? =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) }

        /**
         * Строгая версия для Jackson.
         *
         * Возвращает `null` Jackson превращает в `null` **внутри списка**
         * без ошибки — контент с опечаткой `"shp"` загрузился бы
         * с `[null]`, и место падения сместилось бы в рантайм.
         * Здесь опечатка падает сразу при чтении контента.
         */
        @JvmStatic
        @JsonCreator
        fun fromId(id: String): ItemSource =
            fromIdOrNull(id) ?: throw IllegalArgumentException(
                "Неизвестный ItemSource: '$id'. Допустимые: $validIds",
            )

        /** Все допустимые идентификаторы — для сообщения валидатора. */
        @JvmStatic
        val validIds: List<String> get() = entries.map { it.id }
    }
}
