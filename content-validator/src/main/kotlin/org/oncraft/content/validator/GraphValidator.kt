package org.oncraft.content.validator

import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.Action

/**
 * ACTIVITY Фаза 6: проверка связности графа активности.
 *
 * ## Зачем
 *
 * Инцидент 2026-10-27: при правке `corelib.json` подпись кнопки попала
 * не в `text`, а в `nextStepId` — получилось `"d1_morning (день {day})"`.
 *
 * **JSON остался валидным.** `json.load` такой дефект не видит; упали
 * только UI-тесты с «шаг d1_morning отсутствует в Activity». Игрок в такой
 * ситуации упирается в кнопку, которая ведёт в никуда.
 *
 * ## Что проверяется
 *
 * | # | Правило | Severity |
 * |---|---|---|
 * | 1 | `nextStepId` / `nextOnFalse` указывают на существующий шаг | ERROR |
 * | 2 | `choice.nextStepId` указывает на существующий шаг | ERROR |
 * | 3 | `onComplete` не ссылается на несуществующую активность/локацию | WARNING |
 * | 4 | Стартовый шаг достижим по графу (нет висячих шагов) | WARNING |
 *
 * ## Почему не ERROR для недостижимых шагов
 *
 * Недостижимый шаг может быть заготовкой под будущую ветку: автор пишет
 * текст заранее. Ругаться ошибкой за это — мешать работе. А вот битая
 * ссылка — всегда дефект, её гарантированно увидит игрок.
 */
object GraphValidator {

    /**
     * Проверить граф активности.
     *
     * @param activity активность целиком
     * @param knownActivityIds все id активностей контента (для `UNLOCK_ACTIVITY`)
     */
    fun validate(
        activity: Activity,
        knownActivityIds: Set<String> = emptySet(),
    ): List<ValidationIssue> {
        val issues = mutableListOf<ValidationIssue>()
        val source = "activity:${activity.id}"
        val stepIds = activity.steps.map { it.id }.toSet()

        fun requireStep(field: String, value: String?, where: String) {
            if (value.isNullOrBlank()) return
            if (value !in stepIds) {
                issues += ValidationIssue(
                    severity = Severity.ERROR,
                    source = source,
                    field = field,
                    value = value,
                    message = "$where ссылается на несуществующий шаг '$value'",
                )
            }
        }

        for (step in activity.steps) {
            // 1. Автопереход шага.
            requireStep("nextStepId", step.nextStepId, "Шаг '${step.id}'")
            requireStep("nextOnFalse", step.nextOnFalse, "Шаг '${step.id}' (nextOnFalse)")

            // 2. Выборы.
            for (choice in step.choices) {
                requireStep(
                    "choice.nextStepId",
                    choice.nextStepId,
                    "Выбор '${choice.id}' в шаге '${step.id}'",
                )
            }

            // 3. Действия, ссылающиеся на другие сущности.
            val actions = step.onComplete + step.choices.flatMap { it.onComplete } +
                (step.minigame?.onWin ?: emptyList()) +
                (step.minigame?.onLose ?: emptyList())
            for (action in actions) {
                checkAction(action, activity, knownActivityIds, issues, source, step.id)
            }
        }

        // 4. Достижимость: собираем все цели переходов и сравниваем с шагами.
        val referenced = buildSet {
            activity.steps.forEach { step ->
                step.nextStepId?.let(::add)
                step.nextOnFalse?.let(::add)
                step.choices.forEach { c -> c.nextStepId?.let(::add) }
            }
        }
        val start = activity.steps.firstOrNull()?.id
        val unreachable = activity.steps
            .map { it.id }
            .filter { it != start && it !in referenced }

        unreachable.forEach { orphan ->
            issues += ValidationIssue(
                severity = Severity.WARNING,
                source = source,
                field = "steps",
                value = orphan,
                message = "Шаг '$orphan' недостижим: на него никто не ссылается",
            )
        }

        return issues
    }

    /**
     * Действия `UNLOCK_ACTIVITY` / `UNLOCK_FACILITY` не проверяются здесь:
     * локации и активности живут в других реестрах, и валидатор графа
     * не должен тянуть их целиком. Для `UNLOCK_ACTIVITY` проверка есть,
     * если слой передал список id.
     */
    private fun checkAction(
        action: Action,
        activity: Activity,
        knownActivityIds: Set<String>,
        issues: MutableList<ValidationIssue>,
        source: String,
        stepId: String,
    ) {
        if (knownActivityIds.isEmpty()) return
        val key = action.key ?: return

        when (action.type) {
            org.oncraft.activity.model.ActionType.UNLOCK_ACTIVITY -> {
                if (key !in knownActivityIds) {
                    issues += ValidationIssue(
                        severity = Severity.WARNING,
                        source = source,
                        field = "onComplete.key",
                        value = key,
                        message = "Шаг '$stepId': UNLOCK_ACTIVITY ссылается на неизвестную активность '$key'",
                    )
                }
            }
            else -> Unit
        }
    }
}
