package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-22-quest-corelib: world-хуки — побочные эффекты завершения activity.
 *
 * Определяют, как завершение activity влияет на мир:
 * - rewardTogether: награда за совместное выполнение (репутация фракции)
 * - rewardOwn: персональная награда (предмет, кредиты)
 * - hookAuthor: появление NPC в других квестах
 * - hookCustomer: NPC может стать врагом/союзником
 */
data class WorldHooks @JsonCreator constructor(
    @JsonProperty("rewardTogether") val rewardTogether: String? = null,   // "+15 rep faction_devs"
    @JsonProperty("rewardOwn") val rewardOwn: String? = null,            // "item corelib.tar.gz"
    @JsonProperty("hookAuthor") val hookAuthor: String? = null,          // "appears in quest_04"
    @JsonProperty("hookCustomer") val hookCustomer: String? = null       // "can become enemy"
)
