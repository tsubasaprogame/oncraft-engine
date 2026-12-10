package org.oncraft.stat.model

/**
 * Изменение параметра или ресурса.
 *
 * Immutable. Не применяется сам — передаётся движку
 * (StatEngine.applyDelta), который возвращает новое состояние.
 *
 * @param id      что меняется
 * @param amount  на сколько (может быть отрицательным)
 * @param reason  опциональная причина для логов/debug
 */
data class StatDelta(
    val id: StatId,
    val amount: Int,
    val reason: String? = null
)
