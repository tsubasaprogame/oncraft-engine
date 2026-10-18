package org.oncraft.activity.model

/**
 * Фаза дня квеста.
 *
 * Влияет только на UI-оформление (иконки, показ шанса ролла,
 * пометки «второе действие»). Логика flow — в choices + nextStepId.
 *
 * MORNING   — основное действие утра
 * EVENING   — второе действие (только если выбрано «Без сна»)
 * SLEEP     — выбор сна (Рано/Норма/Поздно/Без сна)
 * FORK      — развилка Author/Customer/alloc (без действия)
 * FINALE    — финальные шаги (submit/refuse/desert)
 * DEBRIEF   — экран сборки команды (после morning action, перед финалом)
 * NEUTRAL   — пролог/эпилог/служебные шаги (default)
 */
enum class StepPhase {
    MORNING,
    EVENING,
    SLEEP,
    FORK,
    FINALE,
    DEBRIEF,
    NEUTRAL,
    NIGHT_LORE
}
