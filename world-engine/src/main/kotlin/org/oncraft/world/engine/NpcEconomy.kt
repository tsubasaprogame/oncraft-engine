package org.oncraft.world.engine

import org.oncraft.market.model.Market
import org.oncraft.market.model.MarketKind
import org.oncraft.world.model.HangarLocation
import org.oncraft.world.model.NpcState
import org.oncraft.world.model.PersistentInstance

/**
 * Минимальная экономика NPC: деньги двигаются и превращаются в товар,
 * пока NPC стоит в ангаре.
 *
 * ## Что было и что стало
 *
 * До 2026-10-25 `NpcState.credits` существовал, но всегда оставался нулём:
 * `tick()` был пустой заглушкой. Затем появился кредитный дрейф, но
 * `NpcState.cargo` только читался и никогда не заполнялся — «экономика NPC»
 * была счётчиком кредитов.
 *
 * Теперь богатый NPC (`credits > [RICH_CREDITS]`) покупает товар на рынке
 * того объекта, где стоит ангар: списывает кредиты и кладёт единицы в
 * `NpcState.cargo`. Бедный и средний класс ведут себя как раньше: бедный
 * зарабатывает, средний держит баланс. Если рынка нет, товар не влезает в
 * трюм или предложения не по карману — остаётся прежний кредитный дрейф.
 *
 * ## Почему рынок приходит снаружи
 *
 * `:world-engine` не знает, где живёт рынок и как он устроен: ему передают
 * уже найденный [Market] для `hangar.objectId`. Поиск facility → market
 * делает `:slices-session` (там есть карта системы и `MarketSlices`).
 * Без рынка поведение остаётся прежним — только кредитный дрейф.
 *
 * ## Детерминизм
 *
 * Шаг и выбор товара считаются от `(instanceId, objectId, tick)`, а не от
 * глобального `Random`. Список предложений сортируется по `templateId`
 * (цена — tie-breaker), поэтому `HashMap`-порядок не влияет на выбор.
 * При одинаковом состоянии и тике результат одинаков — это важно для
 * реплея.
 *
 * ## Что покупается
 *
 * Приоритет — `MarketKind.ITEM` (торговый груз). Если товаров на рынке
 * нет, NPC может купить любое доступное предложение: `cargo` — это
 * `Map<templateId, count>`, и модуль/корпус в нём тоже допустим. Так
 * экономика работает и на рынке, где автор контента не завёл goods-вкладку.
 */
object NpcEconomy {

    /** Сколько тиков «работы» нужно, чтобы заработать/потратить один кредит. */
    const val TICKS_PER_CREDIT: Long = 8L

    /** Ниже этого баланса NPC зарабатывает. Должно совпадать с `NpcStateThresholds.POOR_CREDITS`. */
    const val POOR_CREDITS: Int = 100

    /** Выше этого баланса NPC тратит. Должно совпадать с `NpcStateThresholds.RICH_CREDITS`. */
    const val RICH_CREDITS: Int = 5000

    /**
     * Максимум единиц товара за один шаг покупки.
     *
     * Тот же порядок, что у кредитного дрейфа (1..3): стоянка не должна
     * опустошать рынок и превращать богатого NPC в мгновенного скупщика.
     */
    const val MAX_UNITS_PER_PURCHASE: Int = 3

    /** Соль для выбора предложения: не совпадает с солью кредитного шага. */
    private const val CHOICE_SALT: Int = 0x0C0FFEE

    /** Соль для выбора количества: независима от выбора предложения. */
    private const val QUANTITY_SALT: Int = 0x0BADF00D

    /**
     * Один шаг экономики NPC в ангаре.
     *
     * Возвращает новое состояние или `null`, если менять нечего —
     * чтобы вызывающий код не делал лишних `updateState` в реестре.
     *
     * @param state текущее состояние NPC (вместе со снимком `cargoCapacity`)
     * @param instance постоянный инстанс (нужен для детерминированного seed)
     * @param hangar где стоит NPC; `objectId` — часть seed и адрес рынка
     * @param tick тик мира — второй компонент seed
     * @param market рынок этого объекта/станции; `null` — покупок нет
     */
    fun tick(
        state: NpcState,
        instance: PersistentInstance,
        hangar: HangarLocation,
        tick: Long,
        market: Market? = null,
    ): NpcState? {
        // Экономика тикает не каждый тик, а раз в TICKS_PER_CREDIT:
        // иначе за стоянку в сотню тиков баланс менялся бы на сотни кредитов.
        if (tick % TICKS_PER_CREDIT != 0L) return null

        // Покупка — приоритетнее «траты»: если богатый NPC может купить
        // товар, он тратит кредиты на груз, а не просто сжигает их дрейфом.
        val purchase = market?.let {
            choosePurchase(state, instance.instanceId, hangar.objectId, tick, it)
        }
        if (purchase != null) {
            val newCount = (state.cargo[purchase.templateId] ?: 0) + purchase.qty
            return state.copy(
                credits = (state.credits - purchase.totalPrice).toInt(),
                // SortedMap, чтобы порядок ключей не зависел от истории вставок.
                cargo = (state.cargo + (purchase.templateId to newCount)).toSortedMap(),
            )
        }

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
     * Детерминированный выбор покупки.
     *
     * Возвращает `null`, если NPC не богат, трюм полон, на рынке нет
     * подходящего товара или его нельзя купить целиком.
     */
    private fun choosePurchase(
        state: NpcState,
        instanceId: String,
        objectId: String,
        tick: Long,
        market: Market,
    ): Purchase? {
        if (state.credits <= RICH_CREDITS) return null

        // Снимок вместимости пишется при посадке. 0 — неизвестна (старый
        // сейв или NPC ещё не садился): не рискуем превысить трюм.
        val freeSpace = state.cargoCapacity - state.cargo.values.sum()
        if (freeSpace <= 0) return null

        val credits = state.credits.toLong()
        val affordable = market.tabs
            .sortedBy { it.id }
            .flatMap { tab ->
                tab.offers
                    .asSequence()
                    .filter { it.price > 0L && it.price <= credits }
                    .filter { offer ->
                        val stock = offer.stock
                        stock == null || stock > 0
                    }
                    .sortedWith(compareBy({ it.templateId }, { it.price }))
                    .toList()
            }
        if (affordable.isEmpty()) return null

        // Сначала торговые товары: модуль/корпус в трюме — допустимый, но
        // нежелательный fallback для рынков без goods-вкладки.
        val goods = affordable.filter { it.kind == MarketKind.ITEM }
        val candidates = goods.ifEmpty { affordable }

        val choiceHash = purchaseHashOf(instanceId, objectId, tick, CHOICE_SALT)
        val offer = candidates[choiceHash % candidates.size]

        val maxByBudget = (credits / offer.price).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val maxByStock = offer.stock ?: Int.MAX_VALUE
        val maxUnits = minOf(freeSpace, maxByBudget, maxByStock, MAX_UNITS_PER_PURCHASE)
        if (maxUnits <= 0) return null

        val quantityHash = purchaseHashOf(instanceId, objectId, tick, QUANTITY_SALT)
        val qty = 1 + quantityHash % maxUnits
        return Purchase(
            templateId = offer.templateId,
            qty = qty,
            totalPrice = offer.price * qty,
        )
    }

    /**
     * Что именно куплено за один шаг. Не сериализуется — только результат
     * расчёта внутри [tick].
     */
    private data class Purchase(
        val templateId: String,
        val qty: Int,
        val totalPrice: Long,
    )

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

    /**
     * Хеш для выбора покупки. Отдельная соль, чтобы решение о товаре не
     * повторяло знак/величину кредитного дрейфа.
     */
    private fun purchaseHashOf(instanceId: String, objectId: String, tick: Long, salt: Int): Int {
        var h = hashOf(instanceId, objectId, tick)
        h = h * 31 + salt
        return (h xor (h ushr 16)) and 0x7FFFFFFF
    }
}
