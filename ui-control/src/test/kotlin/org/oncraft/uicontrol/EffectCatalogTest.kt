package org.oncraft.uicontrol

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.fail

class EffectCatalogTest {

    private fun accepted(wireId: String, vararg params: Pair<String, String>): Effect =
        when (val parsed = EffectCatalog.parse(wireId, mapOf(*params))) {
            is EffectParse.Accepted -> parsed.effect
            is EffectParse.Rejected ->
                fail("expected $wireId to be accepted, got ${parsed.error.code}")
        }

    private fun rejection(wireId: String, vararg params: Pair<String, String>): UiControlError =
        when (val parsed = EffectCatalog.parse(wireId, mapOf(*params))) {
            is EffectParse.Accepted -> fail("expected $wireId to be rejected")
            is EffectParse.Rejected -> parsed.error
        }

    @Test
    fun `wire ids are stable, unique and allowlisted`() {
        assertEquals(
            listOf("grant_credits", "set_flag", "spawn_patrol", "broadcast_message"),
            EffectCatalog.kinds.map(EffectKind::wireId),
        )
        assertEquals(
            EffectKind.entries.size,
            EffectKind.entries.map(EffectKind::wireId).toSet().size,
        )
        assertEquals(EffectKind.SET_FLAG, EffectKind.fromWireId("set_flag"))
        assertNull(EffectKind.fromWireId("reboot_world"))
    }

    @Test
    fun `director can authorize every catalog effect`() {
        val director = Principal("server:director", UiRole.DIRECTOR)
        for (kind in EffectCatalog.kinds) {
            assertNull(UiControlPolicy.check(director, kind), kind.wireId)
        }
    }

    @Test
    fun `valid params produce typed effects`() {
        assertEquals(Effect.GrantCredits(250), accepted("grant_credits", "amount" to "250"))
        assertEquals(
            Effect.SetFlag("story.intro", "done"),
            accepted("set_flag", "key" to "story.intro", "value" to "done"),
        )
        assertEquals(Effect.SpawnPatrol(3), accepted("spawn_patrol", "count" to "3"))
        assertEquals(
            Effect.BroadcastMessage("Буря близко"),
            accepted("broadcast_message", "text" to "  Буря близко  "),
        )
    }

    @Test
    fun `unknown effects are rejected before any parameter work`() {
        assertEquals(UiControlError.UnknownEffect, rejection("reboot_world"))
        assertEquals(UiControlError.UnknownEffect, rejection(""))
    }

    @Test
    fun `missing, extra and non numeric params are rejected`() {
        assertEquals(UiControlError.BadParams, rejection("grant_credits"))
        assertEquals(
            UiControlError.BadParams,
            rejection("grant_credits", "amount" to "10", "reason" to "free"),
        )
        assertEquals(
            UiControlError.BadParams,
            rejection("grant_credits", "amount" to "1.5"),
        )
        assertEquals(
            UiControlError.BadParams,
            rejection("spawn_patrol", "count" to "many"),
        )
        assertEquals(
            UiControlError.BadParams,
            rejection("set_flag", "key" to "story.intro"),
        )
    }

    @Test
    fun `numeric ranges are enforced`() {
        assertEquals(UiControlError.BadParams, rejection("grant_credits", "amount" to "0"))
        assertEquals(UiControlError.BadParams, rejection("grant_credits", "amount" to "-5"))
        assertEquals(
            UiControlError.BadParams,
            rejection("grant_credits", "amount" to (EffectCatalog.MAX_CREDITS + 1).toString()),
        )
        assertEquals(Effect.GrantCredits(EffectCatalog.MAX_CREDITS), accepted(
            "grant_credits",
            "amount" to EffectCatalog.MAX_CREDITS.toString(),
        ))
        assertEquals(UiControlError.BadParams, rejection("spawn_patrol", "count" to "0"))
        assertEquals(
            UiControlError.BadParams,
            rejection("spawn_patrol", "count" to (EffectCatalog.MAX_PATROL + 1).toString()),
        )
        assertEquals(
            Effect.SpawnPatrol(EffectCatalog.MAX_PATROL),
            accepted("spawn_patrol", "count" to EffectCatalog.MAX_PATROL.toString()),
        )
    }

    @Test
    fun `flag keys and values are bounded`() {
        assertEquals(UiControlError.BadParams, rejection("set_flag", "key" to "Story Intro", "value" to "x"))
        assertEquals(UiControlError.BadParams, rejection("set_flag", "key" to "story/intro", "value" to "x"))
        assertEquals(UiControlError.BadParams, rejection("set_flag", "key" to "9story", "value" to "x"))
        assertEquals(UiControlError.BadParams, rejection("set_flag", "key" to "a".repeat(65), "value" to "x"))
        assertEquals(UiControlError.BadParams, rejection("set_flag", "key" to "story.intro", "value" to ""))
        assertEquals(
            UiControlError.BadParams,
            rejection("set_flag", "key" to "story.intro", "value" to "x".repeat(EffectCatalog.MAX_FLAG_VALUE_CHARS + 1)),
        )
        assertEquals(
            Effect.SetFlag("a".repeat(EffectCatalog.MAX_FLAG_KEY_CHARS), "ok"),
            accepted("set_flag", "key" to "a".repeat(EffectCatalog.MAX_FLAG_KEY_CHARS), "value" to "ok"),
        )
    }

    @Test
    fun `message text is trimmed and control characters are rejected`() {
        assertEquals(UiControlError.BadParams, rejection("broadcast_message", "text" to "   "))
        assertEquals(
            UiControlError.BadParams,
            rejection("broadcast_message", "text" to "x".repeat(EffectCatalog.MAX_MESSAGE_CHARS + 1)),
        )
        assertEquals(
            UiControlError.BadParams,
            rejection("broadcast_message", "text" to "line\nbreak"),
        )
        assertEquals(
            UiControlError.BadParams,
            rejection("set_flag", "key" to "story.intro", "value" to "tab\there"),
        )
        assertEquals(
            Effect.BroadcastMessage("x".repeat(EffectCatalog.MAX_MESSAGE_CHARS)),
            accepted("broadcast_message", "text" to "x".repeat(EffectCatalog.MAX_MESSAGE_CHARS)),
        )
    }
}
