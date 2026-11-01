package org.oncraft.stat.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Полная конфигурация стат-системы. Грузится из JSON.
 *
 * Одна точка входа для движка. Не зависит от контента.
 *
 * validate() возвращает список StatIssue — не крашит.
 * Пустой список означает, что конфиг корректен.
 * Сетевой сценарий: конфиг может прийти с клиента/мода,
 * движок продолжает работу с деградацией.
 */
data class StatConfig(
    @JsonProperty("statSchema") val schema: StatSchema,
    @JsonProperty("resourceSchema") val resources: ResourceSchema,
    @JsonProperty("statRollSpec") val roll: StatRollSpec
) {
    /**
     * Проверка конфига. Warnings, не исключения.
     *
     * Что проверяется:
     *   - active ссылается на существующие parameters
     *   - teamThresholds содержит запись для 1 игрока
     *   - teamThresholds положительны
     *   - ids параметров и ресурсов не пересекаются
     *   - resources не имеют kind = PARAMETER
     *   - roll spec корректен (dieSize, critMin, failMax)
     *   - defaultThreshold > defaultPersonalFailBelow
     */
    fun validate(): List<StatIssue> {
        val issues = mutableListOf<StatIssue>()

        val paramIds = schema.parameters.map { it.id }.toSet()

        // 1. active ссылается на существующие parameters
        val missingActive = schema.active - paramIds
        if (missingActive.isNotEmpty()) {
            issues += StatIssue(
                "active contains unknown parameter ids: ${missingActive.map { it.raw }}",
                StatSeverity.ERROR
            )
        }

        // 2. teamThresholds для 1 игрока
        if (!schema.teamThresholds.containsKey(1)) {
            issues += StatIssue(
                "teamThresholds missing threshold for 1 player",
                StatSeverity.ERROR
            )
        }

        // 3. teamThresholds положительны
        schema.teamThresholds.forEach { (players, threshold) ->
            if (players < 1) {
                issues += StatIssue(
                    "teamThresholds has invalid players=$players",
                    StatSeverity.ERROR
                )
            }
            if (threshold <= 0) {
                issues += StatIssue(
                    "teamThresholds[$players] = $threshold (must be > 0)",
                    StatSeverity.ERROR
                )
            }
        }

        // 4. defaultThreshold > defaultPersonalFailBelow
        if (schema.defaultThreshold <= schema.defaultPersonalFailBelow) {
            issues += StatIssue(
                "defaultThreshold=${schema.defaultThreshold} <= defaultPersonalFailBelow=${schema.defaultPersonalFailBelow}",
                StatSeverity.ERROR
            )
        }

        // 5. параметры не дублируются
        val duplicateParams = schema.parameters
            .groupBy { it.id }
            .filterValues { it.size > 1 }
            .keys
        if (duplicateParams.isNotEmpty()) {
            issues += StatIssue(
                "duplicate parameter ids: ${duplicateParams.map { it.raw }}",
                StatSeverity.ERROR
            )
        }

        // 6. ресурсы не пересекаются с параметрами
        val resIds = resources.resources.map { it.id }.toSet()
        val overlap = resIds intersect paramIds
        if (overlap.isNotEmpty()) {
            issues += StatIssue(
                "ids in both parameters and resources: ${overlap.map { it.raw }}",
                StatSeverity.ERROR
            )
        }

        // 7. ресурсы не PARAMETER
        resources.resources
            .filter { it.kind == StatKind.PARAMETER }
            .forEach {
                issues += StatIssue(
                    "resource ${it.id.raw} has kind=PARAMETER",
                    StatSeverity.ERROR
                )
            }

        // 8. ресурсы не дублируются
        val duplicateRes = resources.resources
            .groupBy { it.id }
            .filterValues { it.size > 1 }
            .keys
        if (duplicateRes.isNotEmpty()) {
            issues += StatIssue(
                "duplicate resource ids: ${duplicateRes.map { it.raw }}",
                StatSeverity.ERROR
            )
        }

        // 9. roll spec
        if (roll.dieSize < 2) {
            issues += StatIssue(
                "dieSize=${roll.dieSize} (must be >= 2)",
                StatSeverity.ERROR
            )
        }
        if (roll.critMin > roll.dieSize) {
            issues += StatIssue(
                "critMin=${roll.critMin} > dieSize=${roll.dieSize}",
                StatSeverity.ERROR
            )
        }
        if (roll.failMax >= roll.critMin) {
            issues += StatIssue(
                "failMax=${roll.failMax} >= critMin=${roll.critMin}",
                StatSeverity.ERROR
            )
        }
        if (roll.minBonus > roll.maxBonus) {
            issues += StatIssue(
                "minBonus=${roll.minBonus} > maxBonus=${roll.maxBonus}",
                StatSeverity.ERROR
            )
        }

        // 10. предупреждения (не блокеры)
        val unusedParams = paramIds - schema.active
        if (unusedParams.isNotEmpty()) {
            issues += StatIssue(
                "parameters not in active: ${unusedParams.map { it.raw }} (ok if planned for future)",
                StatSeverity.WARNING
            )
        }

        return issues
    }
}
