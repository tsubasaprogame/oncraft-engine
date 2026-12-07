package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-21: выбор игрока в Step (для ветвлений).
 *
 * ACTIVITY Фаза 5 (универсальность): `condition` — условие доступности выбора.
 * Без него нельзя выразить базовый приём SR2 «эта опция только если есть
 * предмет / репутация / флаг» (Банкет, Пицца, Выборы, Сваркок, Ксенопарк).
 *
 * Тип — [FinaleCondition], а не новый enum: у него уже есть полное
 * выражение-дерево (FlagSet, StatAbove, And/Or/Not, ItemHeld, StepVisited,
 * RandomChance) и он сериализуется в JSON. Второй механизм условий
 * разошёлся бы с первым — это правило из ACTIVITY-ROADMAP.md, часть 2.1.
 *
 * `null` — выбор доступен всегда (поведение до этой фазы: старый
 * `corelib.json` читается без миграции).
 */
data class Choice @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("text") val text: String,
    @JsonProperty("nextStepId") val nextStepId: String? = null,
    // TD-22-quest-corelib: actions при выборе (напр. SET_FLAG для author-line).
    @JsonProperty("onComplete") val onComplete: List<Action> = emptyList(),
    // ACTIVITY Фаза 5: условие доступности. null = всегда доступен.
    @JsonProperty("condition") val condition: FinaleCondition? = null,
    /**
     * ACTIVITY Фаза 5: что делать с недоступным выбором.
     *
     * `false` (по умолчанию) — показать серым и заблокировать клик:
     * игрок видит, что возможность существует, но не дотягивает.
     * `true` — скрыть совсем: для опций, о которых игрок не должен знать.
     */
    @JsonProperty("hideIfLocked") val hideIfLocked: Boolean = false,
    /**
     * ACTIVITY Фаза 6: к какой зоне экрана относится выбор.
     *
     * `AUTO` (по умолчанию) — выбор рисуется в зоне действий: разговоры,
     * предметы, финалы. Это поведение до разделения зон, поэтому старый
     * контент ничего не знает о поле и продолжает работать как раньше.
     * `MOVE` — перемещение во времени и пространстве («идти в бар»,
     * «завершить день»): игрок ищет его там же, где следит за временем.
     *
     * Почему не выводить из `nextStepId` или `targetId`: связь выбора
     * с локацией — смысл автора, а не следствие структуры графа.
     */
    @JsonProperty("kind") val kind: ChoiceKind = ChoiceKind.AUTO,
    // TD-195: выбор считается СОЦИАЛЬНЫМ действием — показывается в панели
    // СОЦИАЛЬНОЕ отдельно от остальных кнопок сцены и засчитывается
    // как действие дня. Нужно для квестов БЕЗ socialConfigId (там нет ботов).
    @JsonProperty("isSocial") val isSocial: Boolean = false,
) {
    @get:JsonIgnore
    val isAlwaysAvailable: Boolean get() = condition == null

    /** Идёт ли выбор в зону «пространство · время». */
    @get:JsonIgnore
    val isSpatial: Boolean get() = kind == ChoiceKind.MOVE
}
