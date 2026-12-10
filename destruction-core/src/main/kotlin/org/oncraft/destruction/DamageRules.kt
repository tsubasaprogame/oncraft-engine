package org.oncraft.destruction

/** What happens to descendants when a part is destroyed. */
enum class CascadeMode {
    /** Every still-attached descendant is detached too and its health is set to zero. */
    DETACH_DESCENDANTS,

    /**
     * Descendants stay attached but each immediate child receives a share of the damage that
     * destroyed its parent. The share is [DamageRules.cascadeInheritFraction] of the applied
     * damage and is reduced by the child's armor like any other damage. A child that reaches
     * zero health detaches and continues the cascade.
     */
    INHERIT_DAMAGE,
}

/**
 * Configurable damage, deformation and cascade rules.
 *
 * A single impact is distributed as: 100% to the target, 25% to its immediate parent and 10%
 * to every immediate child by default. Weights are multiplied by [criticalMultiplier] for
 * critical parts or by [cosmeticMultiplier] for cosmetic parts, then reduced by the part's
 * armor. Armor is flat: it can absorb a whole share but never adds health.
 *
 * [deformationPerDamage] converts applied damage into proxy displacement in metres per damage
 * point. A part's accumulated displacement is always clamped to its own
 * [PartDefinition.deformationLimit]. Set it to zero to disable the proxy.
 */
data class DamageRules(
    val targetWeight: Float = 1f,
    val parentWeight: Float = 0.25f,
    val childWeight: Float = 0.1f,
    val criticalMultiplier: Float = 0.75f,
    val cosmeticMultiplier: Float = 1.5f,
    val deformationPerDamage: Float = 0.01f,
    val cascadeMode: CascadeMode = CascadeMode.DETACH_DESCENDANTS,
    val cascadeInheritFraction: Float = 0.5f,
) {
    init {
        require(targetWeight.isFinite() && targetWeight >= 0f) {
            "targetWeight must be finite and non-negative"
        }
        require(parentWeight.isFinite() && parentWeight >= 0f) {
            "parentWeight must be finite and non-negative"
        }
        require(childWeight.isFinite() && childWeight >= 0f) {
            "childWeight must be finite and non-negative"
        }
        require(criticalMultiplier.isFinite() && criticalMultiplier > 0f && criticalMultiplier < 1f) {
            "criticalMultiplier must be finite and in (0, 1)"
        }
        require(cosmeticMultiplier.isFinite() && cosmeticMultiplier > 1f) {
            "cosmeticMultiplier must be finite and greater than 1"
        }
        require(deformationPerDamage.isFinite() && deformationPerDamage >= 0f) {
            "deformationPerDamage must be finite and non-negative"
        }
        require(cascadeInheritFraction.isFinite() && cascadeInheritFraction in 0f..1f) {
            "cascadeInheritFraction must be finite and in [0, 1]"
        }
    }

    /**
     * Damage multiplier for [part]. Cosmetic takes precedence when a part is marked both
     * cosmetic and critical; this keeps the rule total and deterministic.
     */
    fun multiplierFor(part: PartDefinition): Float = when {
        part.cosmetic -> cosmeticMultiplier
        part.criticality == PartCriticality.CRITICAL -> criticalMultiplier
        else -> 1f
    }
}
