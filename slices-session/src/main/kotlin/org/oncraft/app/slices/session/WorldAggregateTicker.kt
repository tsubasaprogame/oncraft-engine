package org.oncraft.app.slices.session

import org.oncraft.galaxy.model.Galaxy
import org.oncraft.world.engine.LodManager
import org.oncraft.world.model.WorldTier

/**
 * TD-20.7a: мир тикает даже там, где игрока нет.
 *
 * ## Что делает
 *
 * Раз в [stepTicks] тиков обходит все системы галактики, **кроме активной**,
 * и двигает их агрегатную симуляцию через [LodManager]. Активную систему
 * ведёт `SystemSession` полностью — если тикать её ещё и здесь, NPC в ней
 * двигались бы вдвое быстрее.
 *
 * ## Почему не каждый тик
 *
 * В чужой системе некому смотреть на плавность: игрок видит результат только
 * после перелёта. Шаг в 15 тиков (полсекунды при 30 Гц) даёт достаточную
 * точность и экономит кадры.
 *
 * ## Детерминизм
 *
 * `LodManager.tickSystem` берёт случайность от `(systemId, elapsedTicks)`,
 * поэтому два прогона одного сейва дают одинаковый мир.
 */
class WorldAggregateTicker(
    private val registryProvider: () -> org.oncraft.world.engine.InstanceRegistry,
    private val galaxyProvider: () -> Galaxy?,
    private val activeSystemIdProvider: () -> String?,
    private val lodManagerProvider: () -> LodManager,
    private val stepTicks: Long = LodManager.AGGREGATE_STEP_TICKS,
) : AggregateTicker {

    private var lastTick: Long = Long.MIN_VALUE

    /** Последний результат — для отладки и будущего WorldEventEngine. */
    @Volatile
    var lastResults: List<org.oncraft.world.engine.TickResult> = emptyList()
        private set

    override fun tick(elapsedTicks: Long) {
        if (lastTick == Long.MIN_VALUE) {
            lastTick = elapsedTicks
            return
        }
        val elapsed = elapsedTicks - lastTick
        if (elapsed < stepTicks) return
        lastTick = elapsedTicks

        val galaxy = galaxyProvider() ?: return
        val activeSystemId = activeSystemIdProvider()
        val lod = lodManagerProvider()

        lastResults = galaxy.systems.keys
            .filter { it != activeSystemId }
            // Детерминизм (TD-230): порядок Map не гарантирован. Сейчас он
            // не влияет: системы тикаются независимо. Но `WorldEventEngine`
            // на этом списке уже будет зависеть от порядка — например, какая
            // из двух систем первой заявит конфликт.
            .sorted()
            .mapNotNull { systemId ->
                val tier = lod.tierFor(galaxy, activeSystemId ?: "", systemId)
                // NEAR ранее отсекался целиком — но тогда NPC, летящие В активную
                // систему, не материализовались никогда: `SystemSpawner.populate`
                // прошёл раньше, чем они прибыли. Теперь NEAR получает только
                // перелёты (без агрегатных боёв — их ведёт `SystemSession`).
                if (tier == WorldTier.DORMANT) return@mapNotNull null
                lod.tickSystem(systemId, tier, elapsed)
            }
            .filterNot { it.isEmpty }
    }

    /** Сколько систем было просимулировано на последнем шаге — для тестов. */
    val lastSystemCount: Int get() = lastResults.size
}
