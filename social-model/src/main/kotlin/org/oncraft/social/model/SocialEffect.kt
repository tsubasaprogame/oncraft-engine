package org.oncraft.social.model

import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.stat.model.StatId

/**
 * Эффект социального действия.
 *
 * Эффект — изменение ОДНОГО параметра у одной цели.
 * Для нескольких эффектов используется список SocialEffect.
 *
 * Фиксированный эффект = minAmount == maxAmount.
 * Вилка (например, кража −10..+15) = minAmount != maxAmount;
 * конкретное значение выбирается движком через RNG.
 *
 * statId == null означает случайный активный параметр цели.
 * Используется в corelib для "кража → случайный параметр у друга −5".
 * Выбор случайного параметра делает social-engine, детерминированно
 * (seeded RNG от tick+actor+target), не SocialEffect.
 *
 * Пример (help):   target=TARGET, statId=null,  min=15, max=15
 * Пример (lie):    target=SELF,   statId=null,  min=5,  max=5
 * Пример (steal1): target=SELF,   statId=null,  min=-10, max=15
 * Пример (steal2): target=TARGET, statId=null,  min=-5, max=-5
 */
data class SocialEffect(
    @JsonProperty("target") val target: SocialEffectTarget,
    @JsonProperty("statId") val statId: StatId? = null,
    @JsonProperty("minAmount") val minAmount: Int,
    @JsonProperty("maxAmount") val maxAmount: Int
) {
    /** Фиксированный эффект — без вилки. */
    val isFixed: Boolean
        get() = minAmount == maxAmount
}
