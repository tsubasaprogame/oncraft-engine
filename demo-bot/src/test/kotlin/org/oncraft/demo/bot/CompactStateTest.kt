package org.oncraft.demo.bot

import org.junit.jupiter.api.Test
import org.oncraft.render.api.RenderInteraction
import org.oncraft.render.api.RenderMarket
import org.oncraft.render.api.RenderMarketOffer
import org.oncraft.render.api.RenderModuleState
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderWeaponTarget
import org.oncraft.render.api.RenderWorldPhase
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CompactStateTest {
    @Test
    fun `countdown-only change does not change compact state`() {
        val resolving = demoSnapshot(
            worldPhase = RenderWorldPhase.RESOLVING,
            combat = demoCombat().copy(tickRemaining = 10),
        )
        val nextTick = resolving.copy(
            combat = resolving.combat?.copy(tickRemaining = 9),
        )

        assertEquals(resolving.compactState(), nextTick.compactState())
    }

    @Test
    fun `compact state omits verbose payload and retains combat evidence`() {
        val player = demoPlayer().copy(
            modules = listOf(
                RenderModuleState(
                    slotIndex = 2,
                    moduleId = "verbose-module",
                    enabled = true,
                    energyAllocation = 2,
                ),
            ),
            weapons = listOf(demoWeapon(slotIndex = 2).copy(moduleId = "verbose-weapon")),
        )
        val snapshot = demoSnapshot(
            ships = listOf(player, demoNpc(hullHp = 72)),
            combat = demoCombat(
                turnNumber = 7,
                lastShots = listOf(demoShot().copy(damage = 23, moduleId = "verbose-shot-module")),
            ).copy(resolutionTicksTotal = 10, tickRemaining = 8),
            interaction = RenderInteraction(
                credits = 500,
                dialogue = demoDialogue(),
                activities = listOf(demoActivity()),
                market = RenderMarket(
                    offers = listOf(
                        RenderMarketOffer(
                            templateId = "verbose-offer",
                            kind = "MODULE",
                            price = 100,
                            ownedCount = 0,
                            canBuy = true,
                        ),
                    ),
                ),
            ),
        )

        val state = snapshot.compactState()

        assertFalse(state.contains("verbose-module"))
        assertFalse(state.contains("verbose-weapon"))
        assertFalse(state.contains("verbose-shot-module"))
        assertFalse(state.contains("verbose-offer"))
        assertFalse(state.contains("tickRemaining"))
        assertFalse(state.contains("resolutionTicksTotal"))
        assertTrue(state.contains("turn=7"))
        assertTrue(state.contains("2:pirate-near"))
        assertTrue(state.contains("player->pirate-near"))
        assertTrue(state.contains("damage=23"))
        assertTrue(state.contains("hull=72/100"))
        assertTrue(state.contains("credits=500"))
        assertTrue(state.contains("dialogue-session"))
        assertTrue(state.contains("corelib"))
    }

    @Test
    fun `meaningful state changes remain visible`() {
        val interaction = RenderInteraction(
            credits = 500,
            dialogue = demoDialogue(),
            activities = listOf(demoActivity()),
            market = RenderMarket(),
        )
        val baseline = demoSnapshot(
            combat = demoCombat(),
            location = demoFacilityLocation(),
            interaction = interaction,
        )
        val baselineState = baseline.compactState()
        val changes = listOf(
            "system" to baseline.copy(systemId = "alpha"),
            "phase" to baseline.copy(worldPhase = RenderWorldPhase.RESOLVING),
            "location" to baseline.copy(location = demoFacilityLocation("other")),
            "position" to baseline.copy(
                ships = listOf(demoPlayer(position = RenderPoint(1f, 2f)), demoNpc()),
            ),
            "hull" to baseline.copy(ships = listOf(demoPlayer(hullHp = 90), demoNpc())),
            "shield" to baseline.copy(
                ships = listOf(demoPlayer().copy(shieldHp = 40), demoNpc()),
            ),
            "turn" to baseline.copy(combat = demoCombat(turnNumber = 2)),
            "target" to baseline.copy(
                combat = demoCombat(weaponTargets = listOf(RenderWeaponTarget(2, "other"))),
            ),
            "shot" to baseline.copy(combat = demoCombat(lastShots = listOf(demoShot()))),
            "credits" to baseline.copy(interaction = interaction.copy(credits = 400)),
            "dialogue" to baseline.copy(
                interaction = interaction.copy(dialogue = demoDialogue(terminal = true)),
            ),
            "activity" to baseline.copy(
                interaction = interaction.copy(activities = listOf(demoActivity(canAccept = true))),
            ),
        )

        changes.forEach { (label, changed) ->
            assertTrue(baselineState != changed.compactState(), "Expected $label change to be visible")
        }
    }
}
