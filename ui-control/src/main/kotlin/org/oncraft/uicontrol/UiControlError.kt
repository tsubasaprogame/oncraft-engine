package org.oncraft.uicontrol

/**
 * Стабильные коды отказа контура. Строки уходят на провод и в аудит, поэтому
 * меняться не должны: новый отказ — новый код.
 */
enum class UiControlError(val code: String) {
    /** Нет аутентификации или токен не сопоставлен принципалу. */
    Unauthorized("unauthorized"),

    /** Принципал аутентифицирован, но права на действие нет. */
    NotPermitted("not_permitted"),

    /** Эффект отсутствует в allowlist. */
    UnknownEffect("unknown_effect"),

    /** Параметры эффекта отсутствуют, лишние или вне диапазона. */
    BadParams("bad_params"),

    /** Исчерпан бюджет эффектов принципала. */
    BudgetExceeded("budget_exceeded"),

    /** Повтор `commandId`; эффект не применяется второй раз. */
    Duplicate("duplicate"),

    /** Тик меньше уже обработанного; команда отбрасывается. */
    StaleTick("stale_tick"),
}
