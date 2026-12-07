package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * ACTIVITY Фаза 4a: описание одной панели экрана квеста.
 *
 * ## Почему `source` — строка, а не `ItemSource`
 *
 * У разных типов панелей источник означает разное:
 * - [PanelType.INVENTORY] — `quest` / `ship` / `player` (совпадает с [ItemSource]);
 * - [PanelType.MAP] — `system` (встроенная карта текущей системы);
 * - [PanelType.CHAT] — не используется.
 *
 * Единый enum заставил бы держать в нём `system` и прочие не-инвентарные
 * значения, и тогда `ItemSource` перестал бы быть «источником предметов».
 * Валидатор проверяет `source` **по типу панели** — это его работа, а не
 * модели.
 *
 * @param type какой Composable рисуется
 * @param id идентификатор панели для табов и `variants`; пустой — панель без таба
 * @param title подпись таба; пустая — таб без текста
 * @param source источник данных для INVENTORY/MAP, см. выше
 * @param columns число колонок для INVENTORY/STATS; 1 — список
 */
data class PanelConfig @JsonCreator constructor(
    @JsonProperty("type")
    val type: PanelType,

    @JsonProperty("id")
    val id: String = "",

    @JsonProperty("title")
    val title: String = "",

    @JsonProperty("source")
    val source: String? = null,

    @JsonProperty("columns")
    val columns: Int = 1,
) {
    init {
        // Отрицательное число колонок — ошибка контента, а не повод отрисовать
        // пустоту. Ноль допустим: панель без сетки (например, текст).
        require(columns >= 0) { "PanelConfig.columns must be >= 0, got $columns" }
    }
}
