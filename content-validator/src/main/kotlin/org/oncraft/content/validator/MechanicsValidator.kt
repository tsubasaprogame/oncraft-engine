package org.oncraft.content.validator

import org.oncraft.activity.model.Action
import org.oncraft.activity.model.ActionType
import org.oncraft.activity.model.Activity

/**
 * ACTIVITY Фаза 5: согласованность объявленных механик с содержимым квеста.
 *
 * ## Зачем
 *
 * `MechanicsConfig` позволяет выключить подсистему — например, выгорание
 * в детективе, где оно не нужно. Но если контент при этом **пишет** в
 * выключенную подсистему, движок молча ничего не сделает, и автор будет
 * искать причину в движке.
 *
 * Хуже того — без этой проверки легко получить квест, который выглядит
 * рабочим, но часть действий в нём мертва.
 *
 * ## Почему WARNING, а не ERROR
 *
 * Действие с выключенной механикой **не ломает** квест: шаг всё равно
 * продвинется, просто стат не запишется. Это дефект контента, но не
 * причина не пускать сборку.
 *
 * Исключение — `NO_SLEEP` при выключенном `SLEEP`: он существует ровно
 * ради выгорания. Если выгорание выключено, действие бессмысленно целиком,
 * и это ERROR.
 *
 * ## Что НЕ проверяется
 *
 * `GIVE_CREDITS`, `GIVE_ITEM`, `SET_FLAG` и прочее относятся к игроку,
 * а не к подсистемам квеста, и от `mechanics` не зависят.
 */
object MechanicsValidator {

    /** Действия, которые пишут в выгорание/энергию (механика RESOURCES). */
    private val RESOURCE_ACTIONS = setOf(
        ActionType.SET_RESOURCE,
        ActionType.ADD_RESOURCE,
    )

    /** Действия броска кубика (механика DICE). */
    private val DICE_ACTIONS = setOf(
        ActionType.ROLL_QUEST_MODE,
        ActionType.STAT_ACTION,
        ActionType.ROLL_RANDOM,
    )

    /**
     * Проверить все действия активности против её `mechanics`.
     *
     * `mechanics == null` — всё включено, проверять нечего.
     */
    fun validate(activity: Activity): List<ValidationIssue> {
        val mechanics = activity.mechanics ?: return emptyList()
        val issues = mutableListOf<ValidationIssue>()
        val source = "activity:${activity.id}"

        /** @param where откуда пришло действие — для сообщения */
        fun check(actions: List<Action>, where: String) {
            actions.forEach { action ->
                when {
                    action.type in RESOURCE_ACTIONS && !mechanics.resourcesEnabled -> {
                        issues += issue(
                            source, Severity.WARNING,
                            where, action,
                            "Ресурсы выключены в mechanics, но действие ${action.type} " +
                                "пишет в '${action.key}'. Стат не изменится.",
                        )
                    }

                    action.type in DICE_ACTIONS && !mechanics.diceEnabled -> {
                        issues += issue(
                            source, Severity.WARNING,
                            where, action,
                            "Кубик выключен в mechanics, но действие ${action.type} " +
                                "бросает его. Результат не будет записан.",
                        )
                    }

                    action.type == ActionType.NO_SLEEP && !mechanics.sleepEnabled -> {
                        issues += issue(
                            source, Severity.ERROR,
                            where, action,
                            "NO_SLEEP существует ради выгорания, но SLEEP выключен " +
                                "в mechanics. Действие не может сработать — уберите его " +
                                "или включите SLEEP.",
                        )
                    }
                }
            }
        }

        activity.steps.forEach { step ->
            check(step.onComplete, "шаг '${step.id}'.onComplete")
            step.choices.forEach { choice ->
                check(choice.onComplete, "выбор '${choice.id}' шага '${step.id}'")
            }
            step.minigame?.let { game ->
                check(game.onWin, "игра шага '${step.id}'.onWin")
                check(game.onLose, "игра шага '${step.id}'.onLose")
            }
        }

        // Механика включена, но подсистема не подключена — наоборот тоже дефект.
        if (mechanics.resourcesEnabled && activity.statConfigId == null) {
            issues += ValidationIssue(
                severity = Severity.WARNING,
                source = source,
                field = "statConfigId",
                value = "null",
                message = "RESOURCES включён в mechanics, но statConfigId не задан: " +
                    "ресурсы неоткуда взять.",
            )
        }
        if (mechanics.socialEnabled && activity.socialConfigId == null) {
            issues += ValidationIssue(
                severity = Severity.WARNING,
                source = source,
                field = "socialConfigId",
                value = "null",
                message = "SOCIAL включён в mechanics, но socialConfigId не задан: " +
                    "соцдействия неоткуда взять.",
            )
        }

        return issues
    }

    private fun issue(
        source: String,
        severity: Severity,
        where: String,
        action: Action,
        message: String,
    ) = ValidationIssue(
        severity = severity,
        source = source,
        field = where,
        value = "${action.type}${action.key?.let { ":$it" } ?: ""}",
        message = message,
    )
}
