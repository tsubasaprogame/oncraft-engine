package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonValue

/**
 * ACTIVITY Фаза 4a: тип панели на экране квеста.
 *
 * ## Зачем enum, а не строка
 *
 * Тип панели приходит из `quest-screen.json` / `screenConfig` в JSON активности
 * и определяет, **какой Composable отрисуется**. Опечатка `"imgae"` в строке
 * означала бы пустую панель в рантайме — игрок увидит дыру в вёрстке без
 * объяснения и без ошибки в логе.
 *
 * Enum-обёртка с [fromId] роняет загрузку контента сразу, на этапе чтения
 * JSON, а не на экране игрока. Тот же приём, что в [ItemSource].
 *
 * ## Почему не sealed interface
 *
 * Правило проекта (AGENTS.md §Rules): для JSON-полей — `enum`, не
 * `sealed interface`. Конфиг панели — данные, не поведение; поведение
 * (рендер) живёт в UI-слое, а не в модели.
 *
 * @param id строковый идентификатор в JSON (`chat` / `image` / …)
 */
enum class PanelType(@get:JsonValue val id: String) {
    /** Лента чата / терминал квеста. */
    CHAT("chat"),

    /** Картинка текущего шага — `Step.imageId` → `content/images/manifest.json`. */
    IMAGE("image"),

    /** Карта системы — встраивает `SystemMapView`. */
    MAP("map"),

    /** Инвентарь — источник задаётся в [PanelConfig.source]. */
    INVENTORY("inventory"),

    /** Статы квеста — `questStats` в виде таблицы. */
    STATS("stats"),

    /** Блок текста: описание шага, scene text. */
    TEXT("text"),
    ;

    companion object {
        /**
         * Найти тип по строке из JSON.
         *
         * Возвращает `null` для неизвестного идентификатора — вызывающий
         * (валидатор или UI) решает, что делать. UI сейчас падает
         * на [fromId] до этого состояния, так что `null` здесь — только
         * для мягких путей вроде предпросмотра контента.
         */
        fun fromIdOrNull(id: String): PanelType? =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) }

        /**
         * Строгая версия для Jackson.
         *
         * `null` из [fromIdOrNull] превращается в исключение, а не в тихий
         * пропуск: битый `quest-screen.json` должен падать при загрузке
         * контента, а не давать пустой экран в игре.
         */
        @JvmStatic
        @JsonCreator
        fun fromId(id: String): PanelType =
            fromIdOrNull(id) ?: throw IllegalArgumentException(
                "Неизвестный PanelType: '$id'. Допустимые: ${entries.map { it.id }}",
            )

        /** Все допустимые идентификаторы — для сообщения валидатора. */
        @JvmStatic
        val validIds: List<String> get() = entries.map { it.id }
    }
}
