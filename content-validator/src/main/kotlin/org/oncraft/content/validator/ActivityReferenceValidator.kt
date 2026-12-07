package org.oncraft.content.validator

import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ConditionType
import org.oncraft.activity.model.Step

/**
 * Проверяет внешние ссылки шагов Activity: картинки и локации.
 *
 * ## Зачем
 *
 * `Step.imageId` документирован как проверяемый валидатором, но проверки
 * не было: опечатка в id доходила до игрока как placeholder «Нет в каталоге».
 * `Step.locationId` тоже не проверялся — можно было сослаться на
 * несуществующую систему или facility.
 *
 * ## Что проверяется
 *
 * | Поле | Источник истины | Severity |
 * |---|---|---|
 * | `Step.imageId` | id из `content/images/manifest.json` | ERROR |
 * | `Step.locationId` (`system:<id>`) | `ContentSnapshot.systemIds` | ERROR |
 * | `Step.locationId` (`facility:<id>`) | `ContentSnapshot.facilityIds` + `stationIds` | ERROR |
 * | `CHECK_LOCATION.locationId` | только `systemIds` + `facilityIds` | ERROR |
 *
 * `Step.locationId` — сценическая локация, а не точка входа: `ActivityEngine`
 * использует её для сцены, а не для `matchesLocation`. Поэтому `facility:`
 * принимает и `StationLocation.stationId`: в контенте есть `facility:earth_station`.
 *
 * Пустые и пробельные значения разрешены: «картинки нет» и «шаг не привязан
 * к месту» — легальные состояния контента.
 *
 * ## Чего в модели нет
 *
 * В текущей `Activity` нет `variants[*].imageId`: `screenConfig.variants`
 * содержит `PanelConfig`, у которого поля `imageId` нет. Поэтому проверять
 * варианты нечего; если поле появится, его нужно добавить сюда.
 *
 * Валидатор не читает файлы и не знает путей: наборы id передаёт вызывающий
 * слой (`RegistrySlices`), который уже загрузил манифест и `ContentSnapshot`.
 */
object ActivityReferenceValidator {

    private const val SYSTEM_PREFIX = "system:"
    private const val FACILITY_PREFIX = "facility:"

    /**
     * @param activities активности, загруженные из контента
     * @param knownImageIds id из манифеста картинок
     * @param knownSystemIds id систем из `ContentSnapshot`
     * @param knownFacilityIds id facility из `ContentSnapshot`
     * @param knownStationIds id станций из `ContentSnapshot` (сценические локации)
     */
    fun validate(
        activities: List<Activity>,
        knownImageIds: Set<String>,
        knownSystemIds: Set<String>,
        knownFacilityIds: Set<String>,
        knownStationIds: Set<String> = emptySet(),
    ): List<ValidationIssue> {
        val issues = mutableListOf<ValidationIssue>()

        for (activity in activities) {
            for (step in activity.steps) {
                validateImage(activity, step, knownImageIds, issues)
                validateLocation(
                    activity,
                    step,
                    knownSystemIds,
                    knownFacilityIds + knownStationIds,
                    issues,
                )
                // CHECK_LOCATION исполняется через GalaxyEngine.matchesLocation,
                // а он понимает только system: и facility: (станции — нет).
                // Поэтому здесь станции не принимаются, в отличие от
                // описательного Step.locationId.
                validateRuntimeConditionLocation(
                    activity,
                    step,
                    stdSystemIds = knownSystemIds,
                    stdFacilityIds = knownFacilityIds,
                    issues = issues,
                )
            }
        }

        return issues
    }

    private fun validateImage(
        activity: Activity,
        step: Step,
        knownImageIds: Set<String>,
        issues: MutableList<ValidationIssue>,
    ) {
        val imageId = step.imageId
        if (imageId.isNullOrBlank()) return
        if (imageId in knownImageIds) return

        issues += issue(
            activity = activity,
            step = step,
            field = "imageId",
            value = imageId,
            message = "Шаг '${step.id}' ссылается на неизвестный imageId '$imageId': " +
                "его нет в content/images/manifest.json",
        )
    }

    private fun validateLocation(
        activity: Activity,
        step: Step,
        knownSystemIds: Set<String>,
        knownFacilityIds: Set<String>,
        issues: MutableList<ValidationIssue>,
    ) {
        val locationId = step.locationId
        if (locationId.isNullOrBlank()) return

        val (kind, rawId, knownIds) = when {
            locationId.startsWith(SYSTEM_PREFIX) -> Triple(
                "system",
                locationId.removePrefix(SYSTEM_PREFIX),
                knownSystemIds,
            )
            locationId.startsWith(FACILITY_PREFIX) -> Triple(
                "facility",
                locationId.removePrefix(FACILITY_PREFIX),
                knownFacilityIds,
            )
            else -> {
                issues += issue(
                    activity = activity,
                    step = step,
                    field = "locationId",
                    value = locationId,
                    message = "Шаг '${step.id}': locationId '$locationId' должен иметь вид " +
                        "'system:<id>' или 'facility:<id>'",
                )
                return
            }
        }

        if (rawId.isNotBlank() && rawId in knownIds) return

        val missingId = rawId.ifBlank { "<пусто>" }
        issues += issue(
            activity = activity,
            step = step,
            field = "locationId",
            value = locationId,
            message = "Шаг '${step.id}': locationId '$locationId' ссылается " +
                "на неизвестный $kind '$missingId'",
        )
    }

    private fun validateRuntimeConditionLocation(
        activity: Activity,
        step: Step,
        stdSystemIds: Set<String>,
        stdFacilityIds: Set<String>,
        issues: MutableList<ValidationIssue>,
    ) {
        val condition = step.condition
        if (condition.type != ConditionType.CHECK_LOCATION) return
        val locationId = condition.locationId
        if (locationId.isNullOrBlank()) {
            issues += issue(
                activity = activity,
                step = step,
                field = "condition.locationId",
                value = "",
                message = "Шаг '${step.id}': CHECK_LOCATION без locationId никогда не выполнится",
            )
            return
        }
        val known = when {
            locationId.startsWith(SYSTEM_PREFIX) ->
                locationId.removePrefix(SYSTEM_PREFIX) in stdSystemIds
            locationId.startsWith(FACILITY_PREFIX) ->
                locationId.removePrefix(FACILITY_PREFIX) in stdFacilityIds
            else -> false
        }
        if (known) return
        issues += issue(
            activity = activity,
            step = step,
            field = "condition.locationId",
            value = locationId,
            message = "Шаг '${step.id}': CHECK_LOCATION '$locationId' не совпадёт ни с одной " +
                "системой или facility (станции и свободный текст не поддерживаются)",
        )
    }

    private fun issue(
        activity: Activity,
        step: Step,
        field: String,
        value: String,
        message: String,
    ): ValidationIssue = ValidationIssue(
        severity = Severity.ERROR,
        source = "activity:${activity.id}",
        // Шаг в поле, а не только в сообщении: по field удобно искать
        // виновника, когда в активности десятки шагов.
        field = "step.${step.id}.$field",
        value = value,
        message = message,
    )
}
