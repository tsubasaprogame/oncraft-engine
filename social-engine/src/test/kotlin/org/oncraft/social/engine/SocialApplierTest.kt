package org.oncraft.social.engine

import org.junit.jupiter.api.Test
import org.oncraft.social.engine.SocialApplier
import org.oncraft.social.engine.SocialResult
import org.oncraft.social.model.SocialActionId
import org.oncraft.stat.model.ResourceSchema
import org.oncraft.stat.model.ResourceSpec
import org.oncraft.stat.model.StatConfig
import org.oncraft.stat.model.StatDelta
import org.oncraft.stat.model.StatId
import org.oncraft.stat.model.StatKind
import org.oncraft.stat.model.StatParameterSpec
import org.oncraft.stat.model.StatRollSpec
import org.oncraft.stat.model.StatSchema
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SocialApplierTest {

    private val config: StatConfig = run {
        val params = listOf(
            StatParameterSpec(StatId.STABILITY, "S", "?", 1, 15),
            StatParameterSpec(StatId.SPEED, "Sp", "?", 2, 15),
            StatParameterSpec(StatId.COMPAT, "C", "?", 3, 15)
        )
        val resources = ResourceSchema(listOf(
            ResourceSpec(StatId.ENERGY, "E", "E", StatKind.RESOURCE, 1, 100, max = 100),
            ResourceSpec(StatId.BID, "B", "B", StatKind.MODIFIER, 2, 20)
        ))
        val schema = StatSchema(
            params,
            setOf(StatId.STABILITY, StatId.SPEED, StatId.COMPAT),
            defaultThreshold = 50,
            defaultPersonalFailBelow = 25,
            skewedMin = 25,
            skewedMax = 49,
            teamThresholds = mapOf(1 to 240)
        )
        StatConfig(schema, resources, StatRollSpec())
    }

    private fun result(
        cost: List<StatDelta> = emptyList(),
        self: List<StatDelta> = emptyList(),
        target: List<StatDelta> = emptyList(),
        targetId: String? = "bot_1",
        caughtFlag: String? = null
    ) = SocialResult(
        action = SocialActionId.LIE,
        actorId = "player",
        targetId = targetId,
        costDeltas = cost,
        selfEffectDeltas = self,
        targetEffectDeltas = target,
        witnesses = emptyList(),
        caughtFlag = caughtFlag,
        atTick = 100L
    )

    @Test
    fun applies_cost_and_self_to_player() {
        val r = result(
            cost = listOf(StatDelta(StatId.BID, 5)),
            self = listOf(StatDelta(StatId.STABILITY, 5))
        )
        val applied = SocialApplier.apply(
            r,
            playerStats = mapOf("bid" to 20, "stability" to 15),
            botStats = emptyMap(),
            flags = emptySet(),
            statConfig = config
        )
        assertEquals(25, applied.playerStats["bid"])
        assertEquals(20, applied.playerStats["stability"])
    }

    @Test
    fun applies_target_to_bot() {
        val r = result(
            targetId = "bot_1",
            target = listOf(StatDelta(StatId.SPEED, 15))
        )
        val applied = SocialApplier.apply(
            r,
            playerStats = emptyMap(),
            botStats = mapOf("bot_1" to mapOf("speed" to 15)),
            flags = emptySet(),
            statConfig = config
        )
        assertEquals(30, applied.botStats["bot_1"]?.get("speed"))
    }

    @Test
    fun caught_flag_added() {
        val r = result(caughtFlag = "caught_lying")
        val applied = SocialApplier.apply(
            r, emptyMap(), emptyMap(), emptySet(), config
        )
        assertTrue("caught_lying" in applied.flags)
    }

    @Test
    fun no_caught_no_flag() {
        val r = result(caughtFlag = null)
        val applied = SocialApplier.apply(
            r, emptyMap(), emptyMap(), emptySet(), config
        )
        assertFalse("caught_lying" in applied.flags)
    }

    @Test
    fun energy_clamped_to_max() {
        val r = result(cost = listOf(StatDelta(StatId.ENERGY, 50)))
        val applied = SocialApplier.apply(
            r,
            playerStats = mapOf("energy" to 90),
            botStats = emptyMap(),
            flags = emptySet(),
            statConfig = config
        )
        assertEquals(100, applied.playerStats["energy"])
    }

    @Test
    fun empty_deltas_do_not_touch_state() {
        val r = result()
        val applied = SocialApplier.apply(
            r,
            playerStats = mapOf("stability" to 15),
            botStats = mapOf("bot_1" to mapOf("speed" to 10)),
            flags = setOf("x"),
            statConfig = config
        )
        assertEquals(mapOf("stability" to 15), applied.playerStats)
        assertEquals(mapOf("bot_1" to mapOf("speed" to 10)), applied.botStats)
        assertEquals(setOf("x"), applied.flags)
    }
}
