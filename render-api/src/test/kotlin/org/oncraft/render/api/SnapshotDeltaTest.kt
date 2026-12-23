package org.oncraft.render.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Дельта снапшота: сборка на сервере и обратное применение на клиенте.
 *
 * Главное требование — **клиент после серии дельт обязан получить то же
 * состояние, что сервер отправил бы полным снапшотом**. Иначе дельта
 * превращается в тихое расхождение картинки, которое ищут неделями.
 */
class SnapshotDeltaTest {

    private fun ship(
        id: String,
        x: Float = 0f,
        hull: Int = 100,
        heading: Double = 0.0,
        autopilot: RenderPoint? = null,
    ) = RenderShip(
        id = id,
        player = id == "player",
        position = RenderPoint(x, 0f),
        heading = heading,
        speed = 1.0,
        hullHp = hull,
        maxHullHp = 100,
        shieldHp = 0,
        maxShieldHp = 0,
        modelId = "mk1",
        autopilotTarget = autopilot,
    )

    private fun snapshot(
        seq: Long,
        ships: List<RenderShip>,
        systemId: String = "sol",
        phase: RenderWorldPhase = RenderWorldPhase.PLANNING,
        combat: RenderCombat? = null,
    ) = RenderSnapshot(
        sequence = seq,
        tick = seq * 10,
        systemId = systemId,
        worldPhase = phase,
        ships = ships,
        bodies = emptyList(),
        combat = combat,
    )

    @Test
    fun `entity or camera change requires a full snapshot`() {
        val count = SnapshotDeltaBuilder.MIN_FULL_SHIP_COUNT + 4
        val base = snapshot(1, (0 until count).map { ship("s$it") })
        val withCar = base.copy(
            sequence = 2,
            entities = listOf(RenderEntity(id = "car", mesh = RenderMeshKind.BOX)),
        )
        val builder = SnapshotDeltaBuilder()
        builder.rememberFull(base)

        assertNull(
            builder.build(withCar),
            "дельта не несёт entities: изменение обязано поднять полный кадр",
        )

        builder.rememberFull(withCar)
        val otherCamera = withCar.copy(
            sequence = 3,
            camera = RenderCamera(mode = RenderCameraMode.CHASE, targetId = "car"),
        )
        assertNull(builder.build(otherCamera))
    }

    @Test
    fun `race hud change requires a full snapshot`() {
        val count = SnapshotDeltaBuilder.MIN_FULL_SHIP_COUNT + 4
        val ships = (0 until count).map { ship("s$it") }
        val base = snapshot(1, ships).copy(
            raceHud = RenderRaceHud(speed = 10.0, position = 1, totalCars = 1),
        )
        val moved = snapshot(2, ships).copy(
            raceHud = RenderRaceHud(speed = 12.0, position = 1, totalCars = 1),
        )
        val builder = SnapshotDeltaBuilder()
        builder.rememberFull(base)

        assertNull(
            builder.build(moved),
            "дельта не несёт raceHud: изменение обязано поднять полный кадр",
        )
    }

    @Test
    fun `rpg hud change requires a full snapshot`() {
        val count = SnapshotDeltaBuilder.MIN_FULL_SHIP_COUNT + 4
        val ships = (0 until count).map { ship("s$it") }
        val base = snapshot(1, ships).copy(
            rpgHud = RenderRpgHud(health = 100, stamina = 80),
        )
        val moved = snapshot(2, ships).copy(
            rpgHud = RenderRpgHud(health = 90, stamina = 60),
        )
        val builder = SnapshotDeltaBuilder()
        builder.rememberFull(base)

        assertNull(
            builder.build(moved),
            "дельта не несёт rpgHud: изменение обязано поднять полный кадр",
        )
    }

    @Test
    fun `first delta without base needs a full snapshot`() {
        val builder = SnapshotDeltaBuilder()
        assertNull(builder.build(snapshot(1, listOf(ship("player")))))
    }

    @Test
    fun `client state after deltas equals server state`() {
        // Сцена выше порога MIN_FULL_SHIP_COUNT: дельта выгоднее полного кадра.
        val count = SnapshotDeltaBuilder.MIN_FULL_SHIP_COUNT + 12
        val frame0 = snapshot(1, (0 until count).map { ship("s$it", x = it.toFloat()) })
        // Двигается только каждый третий: иначе правило maxChangedRatio
        // решает, что полный кадр дешевле, и возвращает null.
        fun moved(seq: Long, step: Float) = snapshot(
            seq,
            (0 until count).map { if (it % 3 == 0) ship("s$it", x = it + step) else ship("s$it", x = it.toFloat()) },
        )
        val frame1 = moved(2, 1f)
        val frame2 = moved(3, 2f)

        val builder = SnapshotDeltaBuilder()
        builder.rememberFull(frame0)

        val d1 = assertNotNull(builder.build(frame1))
        builder.commit(d1, frame1)
        val client1 = assertNotNull(frame0.applyDelta(d1))

        val d2 = assertNotNull(builder.build(frame2))
        builder.commit(d2, frame2)
        val client2 = assertNotNull(client1.applyDelta(d2))

        assertEquals(frame2.ships.map { it.id to it.hullHp }, client2.ships.map { it.id to it.hullHp })
        assertEquals(
            frame2.ships.map { it.position },
            client2.ships.map { it.position },
            "позиции после двух дельт обязаны совпасть с серверными",
        )
        assertEquals(frame2.tick, client2.tick)
        assertEquals(frame2.sequence, client2.sequence)
    }

    @Test
    fun `delta does not carry immutable ship passport`() {
        val count = SnapshotDeltaBuilder.MIN_FULL_SHIP_COUNT + 4
        val frame0 = snapshot(1, (0 until count).map { ship("s$it") })
        val frame1 = snapshot(2, (0 until count).map { if (it == 0) ship("s$it", x = 5f) else ship("s$it") })

        val builder = SnapshotDeltaBuilder()
        builder.rememberFull(frame0)
        val delta = assertNotNull(builder.build(frame1))

        assertEquals(1, delta.ships.size)
        val change = delta.ships.first()
        assertEquals("s0", change.id)
        assertNotNull(change.position)
        assertNull(change.hullHp, "HP не менялся — в дельту не попадает")
        assertNull(change.heading, "курс не менялся — в дельту не попадает")
    }

    @Test
    fun `every mutable ship field reaches the delta`() {
        val count = SnapshotDeltaBuilder.MIN_FULL_SHIP_COUNT + 4
        val frame0 = snapshot(1, (0 until count).map { ship("s$it") })
        val frame1 = snapshot(
            2,
            (0 until count).map {
                if (it == 0) ship("s$it", x = 7f, hull = 61, heading = 1.5) else ship("s$it")
            },
        )

        val builder = SnapshotDeltaBuilder()
        builder.rememberFull(frame0)
        val delta = assertNotNull(builder.build(frame1))
        val change = delta.ships.single()

        assertEquals(7f, change.position?.x)
        assertEquals(61, change.hullHp)
        assertEquals(1.5, change.heading)

        val client = assertNotNull(frame0.applyDelta(delta))
        val server = frame1.ships.first { it.id == "s0" }
        val received = client.ships.first { it.id == "s0" }
        assertEquals(server.hullHp, received.hullHp)
        assertEquals(server.heading, received.heading)
        assertEquals(server.position, received.position)
    }

    @Test
    fun `interaction and its clearing travel with delta`() {
        val count = SnapshotDeltaBuilder.MIN_FULL_SHIP_COUNT + 4
        val ships = (0 until count).map { ship("s$it") }
        val withInteraction = snapshot(1, ships).copy(
            interaction = RenderInteraction(
                credits = 500,
                player = RenderPlayer(playerId = "p1", name = "Tester", reputation = mapOf("reglans" to 3)),
            ),
        )

        val builder = SnapshotDeltaBuilder()
        builder.rememberFull(withInteraction)
        val cleared = assertNotNull(builder.build(snapshot(2, ships)))
        assertTrue(cleared.clearsInteraction)
        val client = assertNotNull(withInteraction.applyDelta(cleared))
        assertNull(client.interaction)
    }

    @Test
    fun `system change forces full snapshot`() {
        val builder = SnapshotDeltaBuilder()
        builder.rememberFull(snapshot(1, listOf(ship("a"))))
        assertNull(builder.build(snapshot(2, listOf(ship("a")), systemId = "vega")))
    }

    @Test
    fun `world phase change forces full snapshot`() {
        val builder = SnapshotDeltaBuilder()
        builder.rememberFull(snapshot(1, listOf(ship("a"))))
        assertNull(
            builder.build(snapshot(2, listOf(ship("a")), phase = RenderWorldPhase.RESOLVING)),
            "смена фазы переключает режим отрисовки на клиенте",
        )
    }

    @Test
    fun `small scene falls back to full snapshot`() {
        val builder = SnapshotDeltaBuilder()
        builder.rememberFull(snapshot(1, listOf(ship("a"), ship("b"))))
        val moved = listOf(ship("a", x = 9f), ship("b", x = 9f))
        assertNull(
            builder.build(snapshot(2, moved)),
            "на двух кораблях дельта не экономит ничего",
        )
    }

    @Test
    fun `added and removed ships are tracked`() {
        val count = SnapshotDeltaBuilder.MIN_FULL_SHIP_COUNT + 4
        val frame0 = snapshot(1, (0 until count).map { ship("s$it") })
        // Меняется ровно два корабля из шестнадцати: дельта выгодна.
        val frame1 = snapshot(2, (0 until count).map { if (it < 2) ship("s$it", x = 1f) else ship("s$it") })

        val builder = SnapshotDeltaBuilder()
        builder.rememberFull(frame0)
        val delta = assertNotNull(builder.build(frame1))

        assertTrue("s0" in delta.removedShipIds == false)
        assertEquals(2, delta.ships.size)

        val client = assertNotNull(frame0.applyDelta(delta))
        assertEquals(frame1.ships.map { it.id }.sorted(), client.ships.map { it.id }.sorted())
    }

    @Test
    fun `autopilot can be cleared by delta`() {
        val withAutopilot = snapshot(1, listOf(ship("a", autopilot = RenderPoint(5f, 5f))) + (1 until 10).map { ship("s$it") })
        val without = snapshot(2, listOf(ship("a", autopilot = null)) + (1 until 10).map { ship("s$it") })

        val builder = SnapshotDeltaBuilder()
        builder.rememberFull(withAutopilot)
        val delta = assertNotNull(builder.build(without))
        val change = delta.ships.first { it.id == "a" }
        assertTrue(change.clearsAutopilot, "сброс автопилота должен быть явным флагом")
        assertNull(change.autopilotTarget)

        val client = assertNotNull(withAutopilot.applyDelta(delta))
        assertNull(client.ships.first { it.id == "a" }.autopilotTarget)
    }

    @Test
    fun `delta on unknown base is rejected by client`() {
        val count = SnapshotDeltaBuilder.MIN_FULL_SHIP_COUNT + 4
        val frame0 = snapshot(1, (0 until count).map { ship("s$it") })
        val frame1 = snapshot(2, (0 until count).map { if (it == 0) ship("s$it", x = 1f) else ship("s$it") })

        val builder = SnapshotDeltaBuilder()
        builder.rememberFull(frame0)
        val delta = assertNotNull(builder.build(frame1))

        val wrongBase = frame0.copy(sequence = 999)
        assertNull(
            wrongBase.applyDelta(delta),
            "дельта на неизвестную базу не применяется — клиент обязан взять полный снапшот",
        )
    }

    @Test
    fun `empty delta is valid and changes nothing`() {
        val count = SnapshotDeltaBuilder.MIN_FULL_SHIP_COUNT + 4
        val ships = (0 until count).map { ship("s$it") }
        val frame0 = snapshot(1, ships)
        val frame1 = snapshot(2, ships)

        val builder = SnapshotDeltaBuilder()
        builder.rememberFull(frame0)
        val delta = assertNotNull(builder.build(frame1))

        assertTrue(delta.ships.isEmpty())
        assertTrue(delta.addedShips.isEmpty())
        assertTrue(delta.removedShipIds.isEmpty())

        val client = assertNotNull(frame0.applyDelta(delta))
        assertEquals(frame1.sequence, client.sequence)
    }

    @Test
    fun `delta is smaller than full snapshot for big scene`() {
        val count = SnapshotDeltaBuilder.MIN_FULL_SHIP_COUNT + 32
        val frame0 = snapshot(1, (0 until count).map { ship("s$it", x = it.toFloat()) })
        val frame1 = snapshot(2, (0 until count).map { if (it % 3 == 0) ship("s$it", x = it + 1f) else ship("s$it", x = it.toFloat()) })

        val builder = SnapshotDeltaBuilder()
        builder.rememberFull(frame0)
        val delta = assertNotNull(builder.build(frame1))

        val fullBytes = RenderJson.encode(frame1).length
        val deltaBytes = RenderJson.encode(delta).length

        assertTrue(
            deltaBytes < fullBytes,
            "дельта ($deltaBytes байт) обязана быть меньше полного снапшота ($fullBytes байт)",
        )
    }

    @Test
    fun `reset drops the base and requests a full snapshot`() {
        val count = SnapshotDeltaBuilder.MIN_FULL_SHIP_COUNT + 4
        val frame0 = snapshot(1, (0 until count).map { ship("s$it") })
        val frame1 = snapshot(2, (0 until count).map { if (it == 0) ship("s$it", x = 2f) else ship("s$it") })

        val builder = SnapshotDeltaBuilder()
        builder.rememberFull(frame0)
        assertNotNull(builder.base())

        builder.reset()

        assertNull(builder.base(), "после reset базы нет")
        assertNull(builder.build(frame1), "без базы клиент обязан получить полный снапшот")
    }

    @Test
    fun `combat can be cleared by delta`() {
        val count = SnapshotDeltaBuilder.MIN_FULL_SHIP_COUNT + 4
        val ships = (0 until count).map { ship("s$it") }
        val withCombat = snapshot(
            1,
            ships,
            combat = RenderCombat(1, 10, 5, "s0"),
        )
        val withoutCombat = snapshot(2, ships)

        val builder = SnapshotDeltaBuilder()
        builder.rememberFull(withCombat)
        val delta = assertNotNull(builder.build(withoutCombat))

        assertTrue(delta.clearsCombat)
        val client = assertNotNull(withCombat.applyDelta(delta))
        assertNull(client.combat, "бой закончился — клиент обязан это увидеть")
    }

    @Test
    fun `combat change is carried by delta`() {
        val count = SnapshotDeltaBuilder.MIN_FULL_SHIP_COUNT + 4
        val ships = (0 until count).map { ship("s$it") }
        val before = snapshot(1, ships, combat = RenderCombat(1, 10, 5, "s0"))
        val after = snapshot(2, ships, combat = RenderCombat(2, 10, 3, "s1"))

        val builder = SnapshotDeltaBuilder()
        builder.rememberFull(before)
        val delta = assertNotNull(builder.build(after))

        assertEquals(2, delta.combat?.turnNumber)
        val client = assertNotNull(before.applyDelta(delta))
        assertEquals(2, client.combat?.turnNumber)
        assertEquals("s1", client.combat?.sharedTargetId)
    }

    @Test
    fun `location change is carried by delta`() {
        val count = SnapshotDeltaBuilder.MIN_FULL_SHIP_COUNT + 4
        val ships = (0 until count).map { ship("s$it") }
        val before = snapshot(1, ships)
        val after = snapshot(2, ships).copy(
            location = RenderLocation(kind = RenderLocationKind.PLANET, planetId = "earth"),
        )

        val builder = SnapshotDeltaBuilder()
        builder.rememberFull(before)
        val delta = assertNotNull(builder.build(after))

        assertEquals(RenderLocationKind.PLANET, delta.location?.kind)
        val client = assertNotNull(before.applyDelta(delta))
        assertEquals(RenderLocationKind.PLANET, client.location.kind)
    }

    @Test
    fun `delta for unknown ship in base is rejected`() {
        val count = SnapshotDeltaBuilder.MIN_FULL_SHIP_COUNT + 4
        val frame0 = snapshot(1, (0 until count).map { ship("s$it") })
        val frame1 = snapshot(2, (0 until count).map { if (it == 0) ship("s$it", x = 3f) else ship("s$it") })

        val builder = SnapshotDeltaBuilder()
        builder.rememberFull(frame0)
        val delta = assertNotNull(builder.build(frame1))

        // Клиент потерял корабль s0 — применить такую дельту нельзя.
        val brokenBase = frame0.copy(ships = frame0.ships.filter { it.id != "s0" })
        assertNull(brokenBase.applyDelta(delta))
    }

    @Test
    fun `changed ratio above threshold falls back to full snapshot`() {
        val count = SnapshotDeltaBuilder.MIN_FULL_SHIP_COUNT + 8
        val frame0 = snapshot(1, (0 until count).map { ship("s$it") })
        val frame1 = snapshot(2, (0 until count).map { ship("s$it", x = 1f) })

        val builder = SnapshotDeltaBuilder()
        builder.rememberFull(frame0)

        assertNull(builder.build(frame1))
    }

    @Test
    fun `same sequence produces no delta`() {
        val count = SnapshotDeltaBuilder.MIN_FULL_SHIP_COUNT + 4
        val frame0 = snapshot(7, (0 until count).map { ship("s$it") })

        val builder = SnapshotDeltaBuilder()
        builder.rememberFull(frame0)

        assertNull(builder.build(frame0))
    }

    @Test
    fun `iron yard hud change requests a full snapshot instead of an empty delta`() {
        val base = snapshot(10, emptyList()).copy(
            systemId = "iron-yard",
            ironYardHud = RenderIronYardHud(speedKmh = 10, timer = "2:00"),
        )
        val moved = base.copy(sequence = 11, ironYardHud = base.ironYardHud!!.copy(speedKmh = 42))

        val builder = SnapshotDeltaBuilder()
        builder.rememberFull(base)
        assertNull(builder.build(moved))
    }

    @Test
    fun `iron yard scene change requests a full snapshot instead of an empty delta`() {
        val scene0 = RenderIronYardScene(
            objects = listOf(RenderIronYardObject(index = 1)),
        )
        val scene1 = RenderIronYardScene(
            objects = listOf(RenderIronYardObject(index = 1, position = RenderVector3(5.0, 0.0, 0.0))),
        )
        val base = snapshot(20, emptyList()).copy(
            systemId = "iron-yard",
            ironYardScene = scene0,
        )
        val moved = base.copy(sequence = 21, ironYardScene = scene1)

        val builder = SnapshotDeltaBuilder()
        builder.rememberFull(base)
        assertNull(builder.build(moved))

        // Одинаковые каналы при пустых кораблях по-прежнему дают пустую дельту-пропуск.
        val unchanged = base.copy(sequence = 22)
        val skip = assertNotNull(builder.build(unchanged))
        assertEquals(20L, skip.baseSequence)
    }
}
