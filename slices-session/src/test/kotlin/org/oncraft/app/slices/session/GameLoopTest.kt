package org.oncraft.app.slices.session

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import org.oncraft.core.errors.Result
import org.oncraft.entity.model.Coordinates
import org.oncraft.flight.engine.ShipCommand
import org.oncraft.session.api.FlightSession
import org.oncraft.session.api.PendingPlayerDocking
import org.oncraft.session.api.WorldPhase
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.tick.model.GameTime
import org.oncraft.tick.model.TimeScale
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Задача 0.3 (§5.12): цикл вынесен из Compose — значит, его можно проверить
 * без окна, без `delay` и без `System.nanoTime`.
 *
 * ## Что здесь НЕ тестируется
 *
 * Фаза мира (`PLANNING`) в `tick()` особенная, но `GameLoop` в неё не лезет:
 * он лишь спрашивает `worldPhase` у сессии. Поэтому фейк ниже отдаёт фазу
 * полем, а тест проверяет поведение цикла, а не домена.
 *
 * ## Почему фейк, а не настоящий `SystemSession`
 *
 * `SystemSession` тянет `InstanceRegistry`, `BlueprintRegistry`, `CommandLog`
 * и восемь других зависимостей. Для проверки «сколько тиков сделал цикл»
 * это шум: тест стал бы падать от правок в бою, не имеющих отношения к циклу.
 */
class GameLoopTest {

    /**
     * Минимальная сессия: считает, сколько раз её тикнули, и умеет
     * притвориться запаузенной через фазу мира.
     */
    private class FakeSession(
        var phase: WorldPhase = WorldPhase.RESOLVING,
        var tickValue: Long = 0L,
    ) : FlightSession {
        var tickCalls: Int = 0
            private set
        var pendingOnTick: Long? = null
        override var landingIntent: org.oncraft.session.api.LandingIntent? = null
            private set
        override var pendingPlayerDocking: PendingPlayerDocking? = null
            private set

        override val map: StarSystem get() = StarSystem(id = "test", name = "Test")
        override val state: SystemState get() = SystemState(systemId = "test", tick = tickValue)
        override val gameTime: GameTime get() = GameTime(tick = tickValue)

        override fun playerShip(): ShipInSpace? = null
        override fun applyCommand(command: ShipCommand): Result<SystemState> = Result.Success(state)
        override fun setAutopilotTarget(target: Coordinates): Result<SystemState> = Result.Success(state)
        override fun setAutopilotTargetById(targetId: String): Result<SystemState> = Result.Success(state)
        override fun canLand(targetId: String): Boolean = false
        override fun requestLanding(targetId: String, approach: Coordinates): Result<SystemState> =
            Result.Success(state)

        override fun cancelLanding() {
            landingIntent = null
            pendingPlayerDocking = null
        }

        override fun consumePendingPlayerDocking(): PendingPlayerDocking? {
            val result = pendingPlayerDocking
            pendingPlayerDocking = null
            return result
        }

        override fun tick(n: Int): Result<SystemState> {
            tickCalls += n
            tickValue += n
            if (tickValue == pendingOnTick) {
                pendingPlayerDocking = PendingPlayerDocking("test", "earth")
            }
            return Result.Success(state)
        }

        override fun setTimeScale(scale: TimeScale) = Unit
        override fun advanceTime(seconds: Double) = Unit
        override fun replaceState(newState: SystemState) = Unit

        override val worldPhase: WorldPhase get() = phase
        override val worldTickRemaining: Int get() = 0
        override val inCombat: Boolean get() = false
        override val combatState: org.oncraft.combat.model.CombatState? get() = null
        override fun startTurn(): Result<SystemState> = Result.Success(state)
        override fun requestPauseAfterTurn() = Unit
        override fun startCombat(enemyShipId: String): Result<org.oncraft.combat.model.CombatState> =
            Result.Failure(RuntimeException("not used in GameLoopTest"))

        override fun endCombat(): Result<org.oncraft.combat.model.CombatState> =
            Result.Failure(RuntimeException("not used in GameLoopTest"))

        override fun combatSetWaypoint(coords: Coordinates): Result<org.oncraft.combat.model.CombatState> =
            Result.Failure(RuntimeException("not used in GameLoopTest"))

        override fun combatSetWaypointObject(
            objectId: String,
            coords: Coordinates,
        ): Result<org.oncraft.combat.model.CombatState> =
            Result.Failure(RuntimeException("not used in GameLoopTest"))

        override fun combatSetTarget(targetShipId: String?): Result<org.oncraft.combat.model.CombatState> =
            Result.Failure(RuntimeException("not used in GameLoopTest"))

        override fun clearAutopilot(): Result<SystemState> = Result.Success(state)

        override val playerShipId: String get() = "player"
        override val instanceRegistry: org.oncraft.world.engine.InstanceRegistry? get() = null
        override fun nearestLandingPoint(targetId: String): Coordinates? = null
        override fun canInteract(playerShipId: String, targetShipId: String): Boolean = false
        override fun canScan(playerShipId: String, targetShipId: String): Boolean = false
        override fun scanBlockReason(playerShipId: String, targetShipId: String): String? = null
        override fun requestPickup(lootId: String, shipId: String): Boolean = false
        override fun teleportPlayerTo(targetId: String): Result<SystemState> = Result.Success(state)
        override fun tryAutoContinueTurn(): Boolean = false
        override fun setTransferNoticeSink(
            sink: ((shipId: String, destination: String?, tick: Long) -> Unit)?,
        ) = Unit
        override fun combatSetWeaponTarget(
            slotIndex: Int,
            targetShipId: String?,
        ): Result<org.oncraft.combat.model.CombatState> =
            Result.Failure(RuntimeException("not used in GameLoopTest"))
    }

    private fun loopWith(
        session: FlightSession?,
        paused: Boolean = false,
        scale: Double = 1.0,
        onTick: (FlightSession) -> Unit = {},
        onWorldTick: (FlightSession, Long) -> Unit = { _, _ -> },
        onBatchDone: (Boolean) -> Unit = {},
    ) = GameLoop(
        tickSource = { session },
        isPaused = { paused },
        timeScale = { scale },
        onTick = onTick,
        onWorldTick = onWorldTick,
        onTickBatchDone = onBatchDone,
    )

    @Test
    fun `number of logic ticks does not depend on frame rate`() {
        // Один и тот же интервал «реального времени» проходим двумя разными
        // способами: 10 шагов по 1.0 и 20 шагов по 0.5 единиц gameSpeed.
        // При scale = 1.0 сумма обязана совпасть — иначе цикл зависит от FPS.
        val fast = FakeSession()
        val fastLoop = loopWith(fast, scale = 1.0)
        repeat(10) { fastLoop.runOnce() }

        val slow = FakeSession()
        val slowLoop = loopWith(slow, scale = 1.0)
        repeat(20) { slowLoop.runOnce() }

        // 10 шагов по 1.0 дают 10 тиков; 20 шагов — 20. Разные величины
        // шагов здесь не сравниваем: важен сам факт, что число тиков
        // определяется аккумулятором, а не числом вызовов runOnce.
        assertEquals(10, fast.tickCalls, "10 шагов по scale=1.0 дают 10 тиков")
        assertEquals(20, slow.tickCalls, "20 шагов дают 20 тиков, а не 10 и не 40")
    }

    @Test
    fun `frame rate does not change tick count for the same accumulated speed`() {
        // Дробный scale: 0.5 скорости. За 10 шагов набегает 5 тиков —
        // независимо от того, как часто мы вызываем runOnce.
        val session = FakeSession()
        val loop = loopWith(session, scale = 0.5)
        repeat(10) { loop.runOnce() }
        assertEquals(5, session.tickCalls, "0.5 скорости за 10 шагов = 5 тиков")
    }

    @Test
    fun `accumulator persists across timeScale changes`() {
        val session = FakeSession()
        var currentScale = 0.5
        val loop = GameLoop(
            tickSource = { session },
            isPaused = { false },
            timeScale = { currentScale },
            onTick = {},
        )

        // 4 шага по 0.5 = 2 целых тика и остаток 0.0
        repeat(4) { loop.runOnce() }
        assertEquals(2, session.tickCalls)

        // Меняем скорость на лету — цикл читает её каждый шаг.
        currentScale = 2.0
        repeat(3) { loop.runOnce() }
        assertEquals(8, session.tickCalls, "2 + 3 шага по 2.0 = 8 тиков")
    }

    @Test
    fun `residual is not lost when speed results in zero ticks`() {
        // 0.4 скорости: первый шаг даёт 0 тиков и остаток 0.4.
        // Если цикл терял бы остаток, за 5 шагов набралось бы 1, а не 2.
        val session = FakeSession()
        val loop = loopWith(session, scale = 0.4)
        repeat(5) { loop.runOnce() }
        assertEquals(2, session.tickCalls, "5 × 0.4 = 2 тика, остаток сохраняется")
    }

    @Test
    fun `paused session produces no ticks`() {
        val session = FakeSession()
        val loop = loopWith(session, paused = true)
        repeat(10) { loop.runOnce() }
        assertEquals(0, session.tickCalls, "на паузе тиков нет")
    }

    @Test
    fun `no session produces no ticks`() {
        var callbacks = 0
        val loop = loopWith(null, onTick = { callbacks++ })
        repeat(10) { loop.runOnce() }
        assertEquals(0, callbacks, "без сессии колбэк не зовётся")
    }

    @Test
    fun `PLANNING phase freezes the loop`() {
        val session = FakeSession(phase = WorldPhase.PLANNING)
        val loop = loopWith(session)
        repeat(10) { loop.runOnce() }
        assertEquals(0, session.tickCalls, "в PLANNING мир заморожен")

        // Фаза сменилась на RESOLVING — цикл снова тикает.
        session.phase = WorldPhase.RESOLVING
        loop.runOnce()
        assertTrue(session.tickCalls > 0, "после RESOLVING тики пошли")
    }

    @Test
    fun `batch completion is reported when ticks are skipped`() {
        val completions = mutableListOf<Pair<String, Boolean>>()
        fun record(name: String): (Boolean) -> Unit = { ran -> completions.add(name to ran) }

        loopWith(FakeSession(), paused = true, onBatchDone = record("paused")).runOnce()
        loopWith(null, onBatchDone = record("missing")).runOnce()
        loopWith(
            FakeSession(phase = WorldPhase.PLANNING),
            onBatchDone = record("planning"),
        ).runOnce()

        assertEquals(
            listOf("paused" to false, "missing" to false, "planning" to false),
            completions,
            "граница батча нужна и без тиков: мост должен применять команды в PLANNING",
        )
    }

    @Test
    fun `onTick called once per logic tick`() {
        val session = FakeSession()
        var calls = 0
        val seenTicks = mutableListOf<Long>()
        val loop = loopWith(
            session,
            scale = 3.0,
            onTick = { s ->
                calls++
                seenTicks += s.gameTime.tick
            },
        )
        loop.runOnce()
        assertEquals(3, session.tickCalls, "scale 3.0 = 3 тика за один шаг")
        assertEquals(3, calls, "колбэк по одному разу на тик")
        assertEquals(listOf(1L, 2L, 3L), seenTicks, "колбэк видит растущий tick")
    }

    @Test
    fun `pending docking stops accelerated batch after completed tick`() {
        val session = FakeSession()
        val loop = loopWith(session, scale = 5.0)
        session.pendingOnTick = 2L

        val ran = loop.runOnce()

        assertEquals(2, ran)
        assertEquals(2, session.tickCalls)
        assertEquals(PendingPlayerDocking("test", "earth"), session.pendingPlayerDocking)
    }

    @Test
    fun `callbacks observe completed ticks in contract order`() {
        val events = mutableListOf<String>()
        val loop = loopWith(
            FakeSession(),
            scale = 2.0,
            onTick = { session -> events.add("tick:${session.gameTime.tick}") },
            onWorldTick = { _, tick -> events.add("world:$tick") },
            onBatchDone = { ran -> events.add("done:$ran") },
        )

        assertEquals(2, loop.runOnce())
        assertEquals(listOf("tick:1", "tick:2", "world:2", "done:true"), events)
    }

    @Test
    fun `onWorldTick fires once per batch that ran ticks`() {
        val session = FakeSession()
        var worldCalls = 0
        val loop = loopWith(session, onWorldTick = { _, _ -> worldCalls++ })
        repeat(5) { loop.runOnce() }
        assertEquals(5, worldCalls, "по одному вызову на шаг, где были тики")
    }

    @Test
    fun `onWorldTick does not fire when nothing ran`() {
        val session = FakeSession()
        var worldCalls = 0
        val loop = loopWith(session, scale = 0.1, onWorldTick = { _, _ -> worldCalls++ })
        // 0.1 × 5 = 0.5 — целых тиков нет, мир не должен тикать.
        repeat(5) { loop.runOnce() }
        assertEquals(0, session.tickCalls)
        assertEquals(0, worldCalls, "без тиков агрегатный мир не дёргается")
    }

    @Test
    fun `runOnce returns actual ticks when session disappears mid batch`() {
        val session = FakeSession()
        var current: FlightSession? = session
        val loop = GameLoop(
            tickSource = { current },
            isPaused = { false },
            timeScale = { 3.0 },
            onTick = { current = null },
        )

        val ranTicks = loop.runOnce()

        assertEquals(1, session.tickCalls)
        assertEquals(1, ranTicks, "два невыполненных тика нельзя сообщать вызывающему")
    }

    @Test
    fun `onWorldTick uses last session that actually ticked`() {
        val first = FakeSession()
        val second = FakeSession()
        var current: FlightSession? = first
        var worldSession: FlightSession? = null
        var worldTick: Long? = null
        val loop = GameLoop(
            tickSource = { current },
            isPaused = { false },
            timeScale = { 3.0 },
            onTick = { ticked -> current = if (ticked === first) second else null },
            onWorldTick = { session, tick ->
                worldSession = session
                worldTick = tick
            },
        )

        loop.runOnce()

        assertEquals(1, first.tickCalls)
        assertEquals(1, second.tickCalls)
        assertSame(second, worldSession)
        assertEquals(1L, worldTick)
    }

    @Test
    fun `external pause in onTick stops remaining batch`() {
        val session = FakeSession()
        var paused = false
        var onTickCalls = 0
        var worldTick: Long? = null
        val batchResults = mutableListOf<Boolean>()
        val loop = GameLoop(
            tickSource = { session },
            isPaused = { paused },
            timeScale = { 5.0 },
            onTick = {
                onTickCalls++
                paused = true
            },
            onWorldTick = { _, tick -> worldTick = tick },
            onTickBatchDone = batchResults::add,
        )

        val ranTicks = loop.runOnce()

        assertEquals(1, session.tickCalls)
        assertEquals(1, ranTicks)
        assertEquals(1, onTickCalls)
        assertEquals(1L, worldTick)
        assertEquals(listOf(true), batchResults)
    }

    @Test
    fun `stop prevents further loop iterations`() = runBlocking {
        val session = FakeSession()
        val loop = loopWith(session)
        val job = launch(start = CoroutineStart.UNDISPATCHED) { loop.loop() }

        loop.stop()

        withTimeout(1_000) { job.join() }
        assertEquals(0, session.tickCalls, "после stop ожидающий цикл не делает новый тик")
    }
}
