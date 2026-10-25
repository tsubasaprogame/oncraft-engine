package org.oncraft.world.engine

import org.oncraft.world.model.HangarLocation
import org.oncraft.world.model.PersistentInstance
import org.oncraft.world.model.NpcState

/**
 * Минимальная экономика NPC: деньги двигаются, пока NPC стоит в ангаре.
 *
 * ## Почему именно так
 *
 * До 2026-10-25 `NpcState.credits` существовал, но всегда оставался нулём:
 * `tick()` был пустой заглушкой. Из-за этого `TradeConsideration` не мог
 * отличить нищего торговца от богатого, а решения принимались «вслепую».
 *
 * Здесь намеренно **нет** сложной модели: ни цен, ни спроса, ни складов.
 * Задача — чтобы кредиты **жили**, а балансировка придёт с настоящей
 * торговлей (TD-22-f3 блок C).
 *
 * ## Детерминизм
 *
 * Величина шага считается от `(instanceId, tick)`, а не от глобального
 * `Random`. Причина не эстетическая: в проекте есть реплей (TD-230), и
 * экономика, зависящая от системного времени, ломала бы воспроизводимость.
 *
 * ## Темп
 *
 * NPC стоит в ангаре десятки тиков. Шаг 1–3 кредита за тик даёт
 * +100..300 за типичную стоянку — этого хватает, чтобы бедный поднялся
 * выше порога `POOR_CREDITS`, но не хватает, чтобы мгновенно разбогатеть.
 */
object NpcEconomy {

    /** Сколько тиков «работы» нужно, чтобы заработать/потратить один кредит. */
    const val TICKS_PER_CREDIT: Long = 8L

    /** Ниже этого баланса NPC зарабатывает. Должно совпадать с `NpcStateThresholds.POOR_CREDITS`. */
    const val POOR_CREDITS: Int = 100

    /** Выше этого баланса NPC тратит. Должно совпадать с `NpcStateThresholds.RICH_CREDITS`. */
    const val RICH_CREDITS: Int = 5000

    /**
     * Один шаг экономики NPC в ангаре.
     *
     * Возвращает новое состояние или `null`, если менять нечего —
     * чтобы вызывающий код не делал лишних `updateState` в реестре.
     *
     * @param state текущее состояние NPC
     * @param instance постоянный инстанс (нужен для детерминированного seed)
     * @param hangar где стоит NPC (в текущей модели влияет только на «работает ли»)
     * @param tick тик мира — второй компонент seed
     */
    fun tick(
        state: NpcState,
        instance: PersistentInstance,
        hangar: HangarLocation,
        tick: Long,
    ): NpcState? {
        // Экономика тикает не каждый тик, а раз в TICKS_PER_CREDIT:
        // иначе за стоянку в сотню тиков баланс менялся бы на сотни кредитов.
        if (tick % TICKS_PER_CREDIT != 0L) return null

        val delta = stepFor(state.credits, instance.instanceId, hangar.objectId, tick)
        if (delta == 0) return null

        val next = (state.credits + delta).coerceAtLeast(0)
        if (next == state.credits) return null
        return state.copy(credits = next)
    }

    /**
     * Шаг баланса за один «рабочий» тик.
     *
     * Бедный зарабатывает, богатый тратит, средний держится около нуля.
     * Знак фиксирован статусом, а величина (1..3) — от детерминированного хеша.
     */
    internal fun stepFor(credits: Int, instanceId: String, objectId: String, tick: Long): Int {
        val magnitude = 1 + (hashOf(instanceId, objectId, tick) % 3)
        return when {
            credits < POOR_CREDITS -> magnitude
            credits > RICH_CREDITS -> -magnitude
            else -> 0
        }
    }

    /**
     * Детерминированный неотрицательный хеш от тройки (id, объект, тик).
     *
     * Используется вместо `Random`, чтобы два прогона одного сценария
     * давали одинаковые балансы.
     */
    private fun hashOf(instanceId: String, objectId: String, tick: Long): Int {
        var h = instanceId.hashCode()
        h = h * 31 + objectId.hashCode()
        h = h * 31 + tick.hashCode()
        // Убираем знак, сохраняя «разброс» младших битов.
        return (h xor (h ushr 16)) and 0x7FFFFFFF
    }
}
