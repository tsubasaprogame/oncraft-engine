package org.oncraft.ui.desktop.uitest

import org.oncraft.app.system.SystemSession
import org.oncraft.combat.model.ResolvedWeapon
import org.oncraft.combat.model.WeaponResolver
import org.oncraft.core.errors.Result
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.GalaxyCoordinates
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.junit.jupiter.api.Test

/** Временная проба: сколько тиков длится боевой ход и в какой фазе заканчивается. */
class TurnPhaseProbeTest {

    private fun map() = StarSystem(
        id = "t", name = "T", description = "", starClass = "G",
        galaxyCoordinates = GalaxyCoordinates(0.0, 0.0), width = 1000, height = 1000,
    )

    private fun ship(id: String, x: Int, hull: Int = 100, c: ControllerType = ControllerType.AI_PIRATE) =
        ShipInSpace(
            shipId = id,
            ship = ShipInstance(id = id, templateId = "tpl", name = id, hullHp = hull, maxHullHp = hull, shieldHp = 0, maxShieldHp = 0),
            coordinates = Coordinates(x, 100), velocity = Velocity.ZERO, heading = 0.0, controller = c,
        )

    @Test
    fun `probe turn length and final phase`() {
        val s = SystemSession(
            map(), "player",
            SystemState(systemId = "t", ships = mapOf(
                "player" to ship("player", 0, c = ControllerType.PLAYER_MANUAL),
                "pirateA" to ship("pirateA", 10),
                "pirateB" to ship("pirateB", 20),
            )),
        )
        s.weaponResolver = object : WeaponResolver {
            override fun weaponsFor(ship: ShipInstance) = listOf(
                ResolvedWeapon(slotIndex = 0, moduleId = "laser", damage = 10, range = 500, initiative = 5),
            )
        }
        s.startCombat("pirateA")
        assert(s.startTurn() is Result.Success)
        System.err.println("[PROBE] start: world=${s.worldPhase} cs=${s.combatState?.phase} remaining=${s.combatState?.tickRemaining}")

        var ticks = 0
        while (ticks < 120 && (s.worldPhase.name == "RESOLVING" || s.combatState?.phase?.name == "RESOLVING")) {
            s.tick(1)
            ticks++
            if (ticks % 30 == 0 || ticks >= 88) {
                System.err.println("[PROBE] tick=$ticks world=${s.worldPhase} cs=${s.combatState?.phase} remaining=${s.combatState?.tickRemaining}")
            }
        }
        System.err.println("[PROBE] END ticks=$ticks world=${s.worldPhase} cs=${s.combatState?.phase} hullA=${s.state.findShip("pirateA")?.ship?.hullHp}")
    }
}
