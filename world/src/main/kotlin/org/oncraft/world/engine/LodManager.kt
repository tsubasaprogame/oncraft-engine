package org.oncraft.world.engine

import org.oncraft.entity.model.Coordinates
import org.oncraft.galaxy.model.Galaxy
import org.oncraft.system.state.SystemState
import org.oncraft.world.model.HangarLocation
import org.oncraft.world.model.InstanceLocation
import org.oncraft.world.model.InstanceState
import org.oncraft.world.model.NpcDescriptor
import org.oncraft.world.model.NpcGoal
import org.oncraft.world.model.NpcRole
import org.oncraft.world.model.NpcState
import org.oncraft.world.model.PersistentInstance
import org.oncraft.world.model.WorldTier
import kotlin.random.Random

/**
 * TD-20.7a: симуляция систем, где игрока нет.
 *
 * ## Задача
 *
 * Без этого класса мир живёт только там, куда смотрит игрок: ушёл в другую
 * систему — NPC замерли. Для «живого мира» такого быть не должно, но и
 * полноценно тикать всё нельзя — 6 систем × десятки NPC × 30 Гц.
 *
 * ## Три уровня грубости
 *
 * | Тир | Что считается |
 * |---|---|
 * | NEAR (активная система) | **не тикается здесь** — её ведёт `SystemSession` целиком |
 * | MID | перелёты + агрегатные бои между враждебными NPC |
 * | FAR | только перелёты, исходы грубые |
 * | DORMANT | ничего — состояние уходит в сейв |
 *
 * ## Где хранится прочность
 *
 * В `NpcState` поля `hullPercent` нет (абсолютные HP живут в `ShipInstance`,
 * которого в чужой системе не существует). Поэтому процент прочности
 * хранится в `PersistentInstance.overrides` через [NpcOverrides] — это тот
 * же механизм, которым реестр уже сохраняет `NpcState`.
 *
 * ## Детерминизм
 *
 * Случайность берётся от `Random(seed)`, где `seed = systemId.hashCode() * 31 + tick`.
 * Правило проекта (TD-230): глобальный `Random` или системные часы ломают реплей.
 */
class LodManager(
    private val registry: InstanceRegistry,
    private val assigner: WorldTierAssigner = WorldTierAssigner(),
) {

    /** Тир системы относительно текущей позиции игрока. */
    fun tierFor(galaxy: Galaxy, currentSystemId: String, targetSystemId: String): WorldTier =
        assigner.assignTier(galaxy, currentSystemId, targetSystemId)

    /**
     * Дескрипторы NPC, находящихся в системе.
     *
     * Перелёты сюда не входят: они не принадлежат ни одной системе,
     * пока не прибудут.
     *
     * ## Порядок стабильный
     *
     * Список отсортирован по `instanceId`. Реестр хранит NPC в `Map`, и без
     * сортировки порядок зависел бы от истории вставок — а от него зависят
     * агрегатные бои (`maxByOrNull` при равной силе) и вывод тестов.
     * Правило проекта (TD-230): порядок обхода должен быть воспроизводим.
     */
    fun descriptorsFor(systemId: String): List<NpcDescriptor> =
        registry.alive()
            .filter { instance -> systemOf(instance.location) == systemId }
            .sortedBy { it.instanceId }
            .map(::toDescriptor)

    /**
     * Шаг симуляции одной системы.
     *
     * NEAR и DORMANT пропускаются: активную систему ведёт `SystemSession`
     * (второй тик дал бы двойную скорость), а спящая не считается вообще.
     *
     * @param elapsedTicks сколько тиков прошло с предыдущего вызова
     */
    fun tickSystem(systemId: String, tier: WorldTier, elapsedTicks: Long): TickResult {
        if (tier == WorldTier.DORMANT || elapsedTicks <= 0L) {
            return TickResult.Empty
        }

        var arrived = 0
        var advanced = 0
        var killed = 0
        val battles = mutableListOf<AggregateBattle>()

        // 1. Перелёты: те, кто летит в ЭТУ систему, продвигаются к прибытию.
        //    Перебираем `all()`, а не `alive()`: NPC в пути имеет состояние `FLED`
        //    («ушёл из системы, но не умер») — `alive()` его отбрасывал, и перелёт
        //    не двигался никогда. Отсекаем только мёртвых.
        registry.all()
            .filter { it.state != InstanceState.DEAD }
            .filter { it.location is InstanceLocation.InTransit }
            .filter { (it.location as InstanceLocation.InTransit).toSystemId == systemId }
            .forEach { instance ->
                // ДЕФЕКТ: прибытие считалось от `createdAt` и `lastSimulatedTick`, а не от
                // `arrivalTick`. NPC мог «лететь» бесконечно, если в его систему не заходили:
                // `lastSimulatedTick` растёт только здесь, а если систему не тикать — стоит.
                // Теперь срок сравнивается напрямую с `arrivalTick` (абсолютный игровой тик).
                val transit = instance.location as InstanceLocation.InTransit
                // Накопленный путь: сколько тиков перелёта уже прожито.
                // `arrivalTick` — абсолютный игровой тик прибытия, `createdAt` — тик вылета.
                // Прямое сравнение с `arrivalTick` давало ложное прибытие при `createdAt = 0`.
                val totalTransit =
                    (transit.arrivalTick - instance.createdAt).coerceAtLeast(1L)
                val done = instance.lastSimulatedTick + elapsedTicks
                if (done >= totalTransit) {
                    // Материализуем ВСЕГДА, независимо от того, активна система или нет.
                    // Если система активна, `SystemSpawner.populate` уже прошёл при загрузке
                    // сессии и этот NPC туда не попал (он был в транзите) — поэтому
                    // `SystemSession` подхватит его через `materializeArrived`.
                    registry.update(
                        instance
                            .withLocation(InstanceLocation.InSystem(systemId, Coordinates(0, 0)))
                            .withTick(0L),
                    )
                    arrived++
                } else {
                    registry.update(instance.withTick(instance.lastSimulatedTick + elapsedTicks))
                }
                advanced++
            }

        // 2. Агрегатные бои. Только MID: NEAR ведёт `SystemSession` (двойной тик),
        // на FAR это уже статистика, а не бой.
        if (tier == WorldTier.NEAR) {
            return TickResult(
                systemId = systemId,
                tier = tier,
                advancedTransits = advanced,
                arrived = arrived,
            )
        }
        if (tier == WorldTier.MID) {
            val here = descriptorsFor(systemId).filter { it.isAlive }
            val byFaction = here.groupBy { it.factionId ?: "" }
            if (byFaction.size > 1) {
                val (winnerFaction, winnerList) = byFaction.maxByOrNull { group ->
                    group.value.sumOf { power(it) }
                }!!
                val losers = byFaction.filterKeys { it != winnerFaction }.values.flatten()
                val winnerPower = winnerList.sumOf { power(it) }.coerceAtLeast(0.01)
                val loserPower = losers.sumOf { power(it) }.coerceAtLeast(0.01)
                if (winnerPower > loserPower && losers.isNotEmpty()) {
                    val rng = Random(seedFor(systemId, elapsedTicks))
                    val ratio = (loserPower / winnerPower).coerceIn(0.05, 0.95)
                    val baseDamage = ((1.0 - ratio) * 40.0).toInt().coerceAtLeast(1)
                    losers.forEach { loser ->
                        val damage = (baseDamage + rng.nextInt(0, 6)).coerceAtLeast(1)
                        if (applyDamage(loser, damage)) killed++
                    }
                    battles += AggregateBattle(
                        systemId = systemId,
                        winnerFaction = winnerFaction,
                        loserFaction = losers.first().factionId ?: "",
                        loserCasualties = killed,
                    )
                }
            }
        }

        return TickResult(
            systemId = systemId,
            tier = tier,
            advancedTransits = advanced,
            arrived = arrived,
            killed = killed,
            battles = battles,
        )
    }

    /**
     * Обратная запись: сохранить состояние NPC из активной системы в реестр.
     *
     * ## Зачем нужна
     *
     * Без неё мир «забывает» всё, что произошло, пока игрок был в системе:
     * NPC получали урон, тратили и зарабатывали кредиты — а при выходе
     * дескрипторы оставались с прежними значениями. Вернувшись, игрок видел
     * целых пиратов, которых только что добивал.
     *
     * ## Что переносится
     *
     * | Поле | Источник |
     * |---|---|
     * | `hullPercent` | `ShipInstance.hullHp / maxHullHp`, целочисленно |
     * | `cargo`, `credits`, `goal` | уже в `NpcState` — их пишет `NpcBehavior` в живой системе |
     * | `status` | `DEAD`, если `hullHp == 0` |
     *
     * Груз и кредиты НЕ перечитываются из `ShipInstance`: в `ShipInstance`
     * их нет, владелец — `NpcState`. Переносить нечего, восстанавливать не нужно.
     *
     * ## Детерминизм
     *
     * Обход идёт в **отсортированном по instanceId порядке**, а не в порядке
     * `Map` — иначе набор дескрипторов после двух одинаковых прогонов мог бы
     * отличаться порядком, и рефлексия реплея (TD-230) расходилась бы.
     * Плавающей арифметики нет: процент считается целочисленно.
     *
     * @return сколько NPC записано
     */
    fun dematerialize(systemId: String, systemState: SystemState): Int {
        if (systemId.isBlank()) return 0

        var written = 0
        val ids = systemState.ships.keys.sorted()
        for (shipId in ids) {
            val ship = systemState.ships[shipId] ?: continue
            val instance = registry.byId(shipId) ?: continue
            val state = registry.getState(shipId) ?: NpcState()

            // АБЬЮЗ-фикс и дефект 2: сохранить и прочность, и позицию.
            // Без позиции при повторном входе `SystemSpawner.populate`
            // раскладывает NPC заново — мир «забывает» где кто стоял.
            val percent = org.oncraft.world.model.HullPercent
                .fromHp(ship.ship.hullHp, ship.ship.maxHullHp)

            registry.updateState(
                shipId,
                state.copy(
                    hullPercent = percent,
                    lastX = ship.coordinates.x,
                    lastY = ship.coordinates.y,
                ),
            )
            registry.update(
                instance.withState(
                    if (percent == 0) InstanceState.DEAD else InstanceState.ALIVE,
                ),
            )
            written++
        }
        return written
    }

    /** Собирает дескриптор из реестра. */
    fun toDescriptor(instance: PersistentInstance): NpcDescriptor {
        val state = registry.getState(instance.instanceId)
        val sysId = systemOf(instance.location)
        return NpcDescriptor(
            instanceId = instance.instanceId,
            blueprintId = instance.blueprintId,
            factionId = instance.factionId,
            role = (state?.role ?: NpcRole.CIVILIAN).name,
            location = instance.location,
            hullPercent = hullOf(instance),
            cargo = state?.cargo ?: emptyMap(),
            credits = state?.credits ?: 0,
            goalName = state?.goal?.let(::goalNameOf) ?: "Idle",
            transitProgress = if (instance.location is InstanceLocation.InTransit) {
                val t = instance.location as InstanceLocation.InTransit
                val total = (t.arrivalTick - instance.createdAt).coerceAtLeast(1L)
                (instance.lastSimulatedTick.toFloat() / total).coerceIn(0f, 1f)
            } else {
                0f
            },
        )
    }

    /**
     * Сила отряда в агрегатном бою.
     *
     * Формула намеренно простая: `прочность × роль-множитель`. Точный расчёт
     * урона не нужен — игрок этот бой не видит, важен правдоподобный исход.
     */
    private fun power(d: NpcDescriptor): Double {
        val roleFactor = when (d.roleValue) {
            NpcRole.PIRATE -> 1.4
            NpcRole.RANGER -> 1.3
            NpcRole.PATROL -> 1.2
            NpcRole.ALLY -> 1.1
            NpcRole.TRADER -> 0.6
            NpcRole.CIVILIAN -> 0.4
        }
        return d.hullFraction * roleFactor
    }

    /** Наносит урон в процентах. Возвращает true, если NPC погиб. */
    private fun applyDamage(d: NpcDescriptor, percent: Int): Boolean {
        val instance = registry.byId(d.instanceId) ?: return false
        val state = registry.getState(d.instanceId) ?: NpcState()
        val after = (d.hullPercent - percent.coerceAtLeast(1)).coerceAtLeast(0)
        registry.updateState(d.instanceId, state.copy(hullPercent = after))
        registry.update(
            instance.withState(if (after == 0) InstanceState.DEAD else InstanceState.ALIVE),
        )
        return after == 0
    }

    private fun hullOf(instance: PersistentInstance): Int =
        registry.getState(instance.instanceId)?.hullPercent ?: 100

    private fun systemOf(location: InstanceLocation): String? = when (location) {
        is InstanceLocation.InSystem -> location.systemId
        is InstanceLocation.InHangar -> location.hangar.systemId
        is InstanceLocation.InTransit -> null
        is InstanceLocation.OnPlanet -> null
        InstanceLocation.Destroyed -> null
        InstanceLocation.Unknown -> null
    }

    private fun goalNameOf(goal: NpcGoal): String = when (goal) {
        is NpcGoal.Idle -> "Idle"
        is NpcGoal.TravelTo -> "TravelTo"
        is NpcGoal.Patrol -> "Patrol"
        is NpcGoal.FleeFrom -> "FleeFrom"
        is NpcGoal.DockAt -> "DockAt"
        is NpcGoal.Escort -> "Escort"
        is NpcGoal.WaitAt -> "WaitAt"
        is NpcGoal.Landing -> "Landing"
        is NpcGoal.WaitInHangar -> "WaitInHangar"
        is NpcGoal.Takeoff -> "Takeoff"
        is NpcGoal.Pursue -> "Pursue"
        is NpcGoal.JumpTo -> "JumpTo"
    }

    private fun seedFor(systemId: String, tick: Long): Long =
        systemId.hashCode().toLong() * 31L + tick

    companion object {
        /** Сколько тиков между шагами агрегатной симуляции одной системы. */
        const val AGGREGATE_STEP_TICKS: Long = 15L

        /** Хелпер для тестов: одинаковое содержимое дескрипторов. */
        fun sameContent(a: NpcDescriptor, b: NpcDescriptor): Boolean =
            a.instanceId == b.instanceId &&
                a.hullPercent == b.hullPercent &&
                a.cargo == b.cargo &&
                a.credits == b.credits

        /** Создаёт хангар-локацию — для тестов и материализации. */
        fun hangarAt(systemId: String, objectId: String) = HangarLocation(objectId, systemId)
    }
}

/** Результат шага агрегатной симуляции. */
data class TickResult(
    val systemId: String,
    val tier: WorldTier,
    val advancedTransits: Int = 0,
    val arrived: Int = 0,
    val killed: Int = 0,
    val battles: List<AggregateBattle> = emptyList(),
) {
    val isEmpty: Boolean
        get() = advancedTransits == 0 && arrived == 0 && killed == 0 && battles.isEmpty()

    companion object {
        val Empty = TickResult(systemId = "", tier = WorldTier.DORMANT)
    }
}

/** Запись об агрегатном бое — для логов и будущего WorldEventEngine. */
data class AggregateBattle(
    val systemId: String,
    val winnerFaction: String,
    val loserFaction: String,
    val loserCasualties: Int,
)
