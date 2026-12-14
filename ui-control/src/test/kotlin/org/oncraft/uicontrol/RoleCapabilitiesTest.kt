package org.oncraft.uicontrol

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoleCapabilitiesTest {

    private fun principal(role: UiRole) = Principal("agent:test", role)

    @Test
    fun `players and spectators never get server effects`() {
        val effectCapabilities = EffectKind.entries.map(EffectKind::capability).toSet()
        val player = RoleCapabilities.of(UiRole.PLAYER)
        val spectator = RoleCapabilities.of(UiRole.SPECTATOR)

        assertTrue(player.none { it in effectCapabilities })
        assertTrue(spectator.none { it in effectCapabilities })
        assertTrue(Capability.OBSERVE in player)
        assertTrue(Capability.OBSERVE in spectator)
        assertTrue(Capability.UI_ACT in player)
        assertFalse(Capability.UI_ACT in spectator)
    }

    @Test
    fun `director gets every effect and observation but no ui actions`() {
        val capabilities = RoleCapabilities.of(UiRole.DIRECTOR)
        val expected = EffectKind.entries.map(EffectKind::capability).toSet() +
            Capability.OBSERVE

        assertEquals(expected, capabilities)
        assertFalse(Capability.UI_ACT in capabilities)
    }

    @Test
    fun `tester can act and broadcast but does not touch the economy`() {
        assertEquals(
            setOf(Capability.UI_ACT, Capability.OBSERVE, Capability.EFFECT_BROADCAST_MESSAGE),
            RoleCapabilities.of(UiRole.TESTER),
        )
    }

    @Test
    fun `every capability is granted to at least one role`() {
        val granted = UiRole.entries.flatMap { RoleCapabilities.of(it) }.toSet()
        assertEquals(Capability.entries.toSet(), granted)
    }

    @Test
    fun `policy denies exactly what the role lacks`() {
        assertNull(UiControlPolicy.check(principal(UiRole.DIRECTOR), EffectKind.GRANT_CREDITS))
        assertNull(UiControlPolicy.check(principal(UiRole.PLAYER), Capability.UI_ACT))
        assertEquals(
            UiControlError.NotPermitted,
            UiControlPolicy.check(principal(UiRole.SPECTATOR), Capability.UI_ACT),
        )
        assertEquals(
            UiControlError.NotPermitted,
            UiControlPolicy.check(principal(UiRole.PLAYER), EffectKind.SPAWN_PATROL),
        )
        assertEquals(
            UiControlError.NotPermitted,
            UiControlPolicy.check(principal(UiRole.TESTER), EffectKind.GRANT_CREDITS),
        )
    }

    @Test
    fun `principal id cannot be blank`() {
        assertFailsWith<IllegalArgumentException> { Principal("   ", UiRole.PLAYER) }
        assertEquals(UiRole.SPECTATOR, Principal("viewer:1", UiRole.SPECTATOR).role)
    }
}
