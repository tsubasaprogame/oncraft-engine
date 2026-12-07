package org.oncraft.social.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Риск социального действия.
 *
 * По умолчанию действие безобидно (help, silent) — caughtFlag = null.
 *
 * Если caughtFlag задан, движок после разрешения действия
 * проверяет свидетелей. Если свидетелей >= requiredWitnesses —
 * ставит флаг caughtFlag (например, "caught_lying") на игрока.
 *
 * Witness-действие в corelib работает по той же схеме:
 * caughtFlag = null (само не ставит), но детектит чужие риски
 * через движок — см. TD-119.
 */
data class SocialRisk(
    @JsonProperty("caughtFlag") val caughtFlag: String? = null,
    @JsonProperty("requiredWitnesses") val requiredWitnesses: Int = 2
)
