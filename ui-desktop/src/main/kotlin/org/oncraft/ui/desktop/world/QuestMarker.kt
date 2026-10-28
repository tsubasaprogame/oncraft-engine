package org.oncraft.ui.desktop.world

import org.oncraft.event.model.QuestHintEvent

/**
 * ACTIVITY Фаза 6: маркер цели квеста на карте системы.
 *
 * ## Почему отдельный тип, а не поля в `SystemViewState`
 *
 * Маркер — значение, а не состояние экрана: его можно сравнить, положить
 * в тест и передать в отрисовку. Поля-размазня (`questHintSystem`,
 * `questHintTarget`, `questHintLabel`) пришлось бы проверять по одному
 * и легко забыть обнулить одно из трёх.
 *
 * @param questId какая активность просит внимания
 * @param systemId где рисовать
 * @param targetId конкретная цель внутри системы, `null` — маркер системы
 * @param label подпись под маркером
 */
data class QuestMarker(
    val questId: String,
    val systemId: String,
    val targetId: String? = null,
    val label: String = "",
) {
    /** Маркер указывает на систему целиком, а не на объект в ней. */
    val isSystemLevel: Boolean get() = targetId.isNullOrBlank()

    companion object {
        /**
         * Маркер из события подсказки.
         *
         * Пустые `questId`/`systemId` дают `null`: событие без адреса
         * нарисовало бы стрелку в никуда.
         */
        fun from(event: QuestHintEvent): QuestMarker? {
            if (event.questId.isBlank() || event.systemId.isBlank()) return null
            return QuestMarker(
                questId = event.questId,
                systemId = event.systemId,
                targetId = event.targetId?.takeIf { it.isNotBlank() },
                label = event.label,
            )
        }
    }
}
