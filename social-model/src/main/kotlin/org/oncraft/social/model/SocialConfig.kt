package org.oncraft.social.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Полная конфигурация social-системы. Грузится из JSON.
 *
 * Одна точка входа для движка. Не зависит от контента.
 *
 * validate() возвращает список SocialIssue — не крашит.
 * Пустой список означает, что конфиг корректен.
 */
data class SocialConfig(
    @JsonProperty("schema") val schema: SocialSchema,
    @JsonProperty("defaultWitnessCount") val defaultWitnessCount: Int = 2,
    @JsonProperty("defaultWitnessProbability") val defaultWitnessProbability: Double = 0.5
) {
    /**
     * Проверка конфига. Warnings, не исключения.
     *
     * Что проверяется:
     *   - action id уникальны
     *   - у каждого действия уникальные (target, statId) эффекты
     *   - min/max согласованы (min <= max)
     *   - if min != max, statId должен быть null или явный
     *     (движок сам выберет значение, но spec должен быть валидным)
     *   - requiresTarget == false, но effects имеют TARGET — ERROR
     *   - risk.requiredWitnesses >= 1
     *   - defaultWitnessCount >= 1
     *   - предупреждение: actions пустой список
     */
    fun validate(): List<SocialIssue> {
        val issues = mutableListOf<SocialIssue>()

        // 1. id уникальны
        val duplicates = schema.actions
            .groupBy { it.id }
            .filterValues { it.size > 1 }
            .keys
        if (duplicates.isNotEmpty()) {
            issues += SocialIssue(
                "duplicate action ids: ${duplicates.map { it.raw }}",
                SocialSeverity.ERROR
            )
        }

        // 2. actions не пусто
        if (schema.actions.isEmpty()) {
            issues += SocialIssue(
                "schema.actions is empty",
                SocialSeverity.WARNING
            )
        }

        // 3. per-action проверки
        schema.actions.forEach { action ->
            // min <= max
            action.effects.forEach { eff ->
                if (eff.minAmount > eff.maxAmount) {
                    issues += SocialIssue(
                        "action ${action.id.raw}: effect minAmount=${eff.minAmount} > maxAmount=${eff.maxAmount}",
                        SocialSeverity.ERROR
                    )
                }
            }

            // requiresTarget = false, но есть TARGET-эффекты
            if (!action.requiresTarget) {
                val hasTargetEffect = action.effects.any {
                    it.target == SocialEffectTarget.TARGET
                }
                if (hasTargetEffect) {
                    issues += SocialIssue(
                        "action ${action.id.raw}: requiresTarget=false but has TARGET effect",
                        SocialSeverity.ERROR
                    )
                }
            }

            // дубликаты эффектов (target, statId)
            val effectKeys = action.effects.map { it.target to it.statId }
            val duplicateEffects = effectKeys
                .groupingBy { it }
                .eachCount()
                .filterValues { it > 1 }
                .keys
            if (duplicateEffects.isNotEmpty()) {
                issues += SocialIssue(
                    "action ${action.id.raw}: duplicate effects on ${duplicateEffects.map { "${it.first}:${it.second?.raw ?: "random"}" }}",
                    SocialSeverity.ERROR
                )
            }

            // risk.requiredWitnesses >= 1
            if (action.risk.caughtFlag != null && action.risk.requiredWitnesses < 1) {
                issues += SocialIssue(
                    "action ${action.id.raw}: caughtFlag set but requiredWitnesses=${action.risk.requiredWitnesses} < 1",
                    SocialSeverity.ERROR
                )
            }
        }

        // 4. defaultWitnessCount >= 1
        if (defaultWitnessCount < 1) {
            issues += SocialIssue(
                "defaultWitnessCount=$defaultWitnessCount < 1",
                SocialSeverity.ERROR
            )
        }

        // 5. defaultWitnessProbability in [0, 1]
        if (defaultWitnessProbability !in 0.0..1.0) {
            issues += SocialIssue(
                "defaultWitnessProbability=$defaultWitnessProbability not in [0, 1]",
                SocialSeverity.ERROR
            )
        }

        return issues
    }
}
