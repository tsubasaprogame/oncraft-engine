package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * ACTIVITY Фаза 4a: конфиг экрана квеста целиком.
 *
 * ## Зачем `variants`
 *
 * Один и тот же квест может показывать разные наборы панелей в разных
 * режимах: соло — чат на весь экран, группа — чат + карта + инвентарь.
 * `variants` даёт именованные наборы панелей, а какой из них активен,
 * решает режим игры (`questMode` в `ActiveActivity`).
 *
 * Ключ варианта — произвольная строка (`"group"`, `"solo"`), чтобы контент
 * не был завязан на конкретные имена режимов в Kotlin.
 *
 * ## Почему `null` у `Activity.screenConfig` — валидное состояние
 *
 * Восемь существующих активностей в `content/activities` не знают о панелях.
 * `null` означает «использовать вёрстку до 4a». Это не временная заглушка —
 * это часть контракта: контент без конфига должен работать вечно, иначе
 * любая правка схемы ломает старые квесты.
 *
 * @param view режим раскладки: одна панель или табы
 * @param panels набор по умолчанию (при [ViewType.SINGLE] — единственная панель)
 * @param variants именованные наборы панелей поверх [panels]
 */
data class ScreenConfig @JsonCreator constructor(
    @JsonProperty("view")
    val view: ViewType = ViewType.SINGLE,

    @JsonProperty("panels")
    val panels: List<PanelConfig> = emptyList(),

    @JsonProperty("variants")
    val variants: Map<String, List<PanelConfig>> = emptyMap(),
) {
    init {
        // Табы без единой панели — это пустой экран с полосой табов.
        // Ошибка контента, а не повод отрисовать пустоту.
        require(view != ViewType.SWITCHER || panels.isNotEmpty()) {
            "ScreenConfig with view=switcher must declare at least one panel"
        }
    }

    /**
     * Набор панелей для режима [mode].
     *
     * Приоритет: `variants[mode]` → [panels]. Пустой `mode` или отсутствующий
     * вариант дают набор по умолчанию: квест не должен ломаться от того,
     * что игрок запустил его в режиме, которого контент не знает.
     */
    fun panelsFor(mode: String?): List<PanelConfig> {
        if (mode.isNullOrBlank()) return panels
        return variants[mode] ?: panels
    }

    /** Объявленные ключи вариантов — для валидатора. */
    @get:JsonIgnore
    val variantKeys: Set<String> get() = variants.keys
}
