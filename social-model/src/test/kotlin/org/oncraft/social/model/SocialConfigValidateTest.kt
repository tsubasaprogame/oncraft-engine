package org.oncraft.social.model

import org.junit.jupiter.api.Test
import org.oncraft.stat.model.StatDelta
import org.oncraft.stat.model.StatId
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SocialConfigValidateTest {

    // ── fixtures ──

    private fun effect(
        target: SocialEffectTarget = SocialEffectTarget.SELF,
        statId: StatId? = null,
        min: Int = 5,
        max: Int = 5
    ) = SocialEffect(target, statId, min, max)

    private fun action(
        id: String,
        requiresTarget: Boolean = true,
        effects: List<SocialEffect> = listOf(effect()),
        cost: SocialCost = SocialCost(),
        risk: SocialRisk = SocialRisk(),
        specialRole: String? = null
    ) = SocialActionSpec(
        id = SocialActionId(id),
        name = id,
        icon = "?",
        displayOrder = 1,
        requiresTarget = requiresTarget,
        cost = cost,
        effects = effects,
        risk = risk,
        specialRole = specialRole
    )

    private fun config(
        actions: List<SocialActionSpec> = listOf(action("help")),
        defaultWitnessCount: Int = 2,
        defaultWitnessProbability: Double = 0.5
    ) = SocialConfig(SocialSchema(actions), defaultWitnessCount, defaultWitnessProbability)

    // ── tests ──

    @Test
    fun valid_config_has_no_issues() {
        assertEquals(emptyList(), config().validate())
    }

    @Test
    fun duplicate_action_ids_is_error() {
        val cfg = config(actions = listOf(action("help"), action("help")))
        val issues = cfg.validate()
        assertTrue(issues.any {
            it.severity == SocialSeverity.ERROR && "duplicate action ids" in it.message
        })
    }

    @Test
    fun empty_actions_is_warning_not_error() {
        val cfg = config(actions = emptyList())
        val issues = cfg.validate()
        assertTrue(issues.any {
            it.severity == SocialSeverity.WARNING && "empty" in it.message
        })
        assertTrue(issues.none { it.severity == SocialSeverity.ERROR })
    }

    @Test
    fun effect_min_greater_than_max_is_error() {
        val bad = effect(min = 15, max = 5)
        val cfg = config(actions = listOf(action("steal", effects = listOf(bad))))
        val issues = cfg.validate()
        assertTrue(issues.any {
            it.severity == SocialSeverity.ERROR && "minAmount=15" in it.message
        })
    }

    @Test
    fun target_effect_with_requires_target_false_is_error() {
        val bad = action(
            id = "silent",
            requiresTarget = false,
            effects = listOf(effect(target = SocialEffectTarget.TARGET))
        )
        val cfg = config(actions = listOf(bad))
        val issues = cfg.validate()
        assertTrue(issues.any {
            it.severity == SocialSeverity.ERROR &&
                "requiresTarget=false" in it.message
        })
    }

    @Test
    fun duplicate_effect_target_stat_is_error() {
        val bad = action(
            id = "lie",
            effects = listOf(
                effect(target = SocialEffectTarget.SELF, statId = StatId.STABILITY),
                effect(target = SocialEffectTarget.SELF, statId = StatId.STABILITY)
            )
        )
        val cfg = config(actions = listOf(bad))
        val issues = cfg.validate()
        assertTrue(issues.any {
            it.severity == SocialSeverity.ERROR && "duplicate effects" in it.message
        })
    }

    @Test
    fun same_target_with_different_statIds_is_ok() {
        val cfg = config(actions = listOf(action(
            id = "mixed",
            effects = listOf(
                effect(target = SocialEffectTarget.SELF, statId = StatId.STABILITY),
                effect(target = SocialEffectTarget.SELF, statId = StatId.SPEED)
            )
        )))
        assertEquals(emptyList(), cfg.validate())
    }

    @Test
    fun caught_flag_with_zero_witnesses_is_error() {
        val bad = action(
            id = "lie",
            risk = SocialRisk(caughtFlag = "caught_lying", requiredWitnesses = 0)
        )
        val cfg = config(actions = listOf(bad))
        val issues = cfg.validate()
        assertTrue(issues.any {
            it.severity == SocialSeverity.ERROR && "requiredWitnesses=0" in it.message
        })
    }

    @Test
    fun default_witness_count_zero_is_error() {
        val cfg = config(defaultWitnessCount = 0)
        val issues = cfg.validate()
        assertTrue(issues.any {
            it.severity == SocialSeverity.ERROR && "defaultWitnessCount=0" in it.message
        })
    }

    @Test
    fun cost_with_negative_energy_is_ok() {
        val cost = SocialCost(listOf(
            StatDelta(StatId.ENERGY, -15),
            StatDelta(StatId.BID, -5)
        ))
        val cfg = config(actions = listOf(action("help", cost = cost)))
        assertEquals(emptyList(), cfg.validate())
    }

    @Test
    fun special_role_is_optional() {
        // без specialRole — валидно
        val normal = action("help")
        assertEquals(emptyList(), config(actions = listOf(normal)).validate())

        // с specialRole — тоже валидно
        val withRole = action("witness", specialRole = "witness")
        assertEquals(emptyList(), config(actions = listOf(withRole)).validate())
    }

    @Test
    fun default_witness_probability_out_of_range_is_error() {
        val cfg = config(defaultWitnessProbability = 1.5)
        val issues = cfg.validate()
        assertTrue(issues.any {
            it.severity == SocialSeverity.ERROR &&
                "defaultWitnessProbability" in it.message
        })
    }

    @Test
    fun default_witness_probability_valid() {
        val cfg = config(defaultWitnessProbability = 0.8)
        assertEquals(emptyList(), cfg.validate())
    }
}
