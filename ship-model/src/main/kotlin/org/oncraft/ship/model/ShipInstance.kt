package org.oncraft.ship.model

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.entity.model.EntityType
import org.oncraft.entity.model.HasStats
import org.oncraft.entity.model.Ship
import org.oncraft.entity.model.Typed

data class ShipInstance constructor(
    @JsonProperty("id") override val id: String,
    @JsonProperty("templateId") val templateId: String,
    @JsonProperty("name") override val name: String = "Unnamed Ship",
    @JsonProperty("hullId") val hullId: String? = null,
    @JsonProperty("mass") val mass: Int = 0,
    @JsonProperty("maxMass") val maxMass: Int = 100,
    @JsonProperty("massFactor") val massFactor: Float = 1.0f,
    @JsonProperty("overloaded") val overloaded: Boolean = false,
    @JsonProperty("hullHp") override val hullHp: Int = 100,
    @JsonProperty("maxHullHp") override val maxHullHp: Int = 100,
    @JsonProperty("shieldHp") override val shieldHp: Int = 50,
    @JsonProperty("maxShieldHp") override val maxShieldHp: Int = 50,
    @JsonProperty("fuel") override val fuel: Double = 20.0,
    @JsonProperty("maxFuel") override val maxFuel: Double = 20.0,
    @JsonProperty("cargoCapacity") val cargoCapacity: Int = 10,
    @JsonProperty("speed") val speed: Int = 5,
    @JsonProperty("interactionRadius") val interactionRadius: Int = 0,
    @JsonProperty("scannerPercent") val scannerPercent: Int = 0,
    @JsonProperty("grabRadius") val grabRadius: Int = 0,
    @JsonProperty("pullSpeed") val pullSpeed: Int = 0,
    @JsonProperty("accel") val accel: Int = 0,
    @JsonProperty("turn")  val turn: Int = 0,
    @JsonProperty("stats") override val stats: Map<String, Int> = emptyMap(),
    @JsonProperty("slots") val slots: List<org.oncraft.entity.model.Slot> = emptyList()
) : Ship, HasStats, Typed {

    override val type: EntityType = EntityType.SHIP

    @get:JsonIgnore
    val isAlive: Boolean get() = hullHp > 0

    /**
     * Есть ли у корабля корпус.
     *
     * Без корпуса статы нулевые и корабль не летает: это маяк погибшего игрока
     * или NPC вне корабля. Проверка лётности — в сессии, не здесь.
     */
    @get:JsonIgnore
    val hasHull: Boolean get() = !hullId.isNullOrBlank()

    @get:JsonIgnore
    val hasShield: Boolean get() = shieldHp > 0

    fun takeDamage(amount: Int): ShipInstance {
        require(amount >= 0) { "Damage must be >= 0, got $amount" }
        // TD-22: слой reduction (спец. щит) перед HP-щитом.
        val reductionPct = stats["damageReduction"] ?: 0
        val afterReduction = if (reductionPct > 0) {
            (amount * (100 - reductionPct) / 100).coerceAtLeast(1)
        } else {
            amount
        }
        val absorbed = afterReduction.coerceAtMost(shieldHp)
        val remaining = afterReduction - absorbed
        val newShield = shieldHp - absorbed
        val newHull = (hullHp - remaining).coerceAtLeast(0)
        return copy(
            shieldHp = newShield,
            hullHp = newHull,
            maxHullHp = maxOf(maxHullHp, hullHp),
            maxShieldHp = maxOf(maxShieldHp, shieldHp)
        )
    }

    fun repairHull(amount: Int): ShipInstance {
        require(amount >= 0) { "Repair must be >= 0, got $amount" }
        return copy(hullHp = (hullHp + amount).coerceAtMost(maxHullHp))
    }

    fun rechargeShield(amount: Int): ShipInstance {
        require(amount >= 0) { "Recharge must be >= 0, got $amount" }
        return copy(shieldHp = (shieldHp + amount).coerceAtMost(maxShieldHp))
    }

    fun spendFuel(amount: Double): ShipInstance {
        require(amount >= 0.0) { "Fuel spend must be >= 0, got $amount" }
        require(amount <= fuel) { "Not enough fuel: have $fuel, need $amount" }
        return copy(fuel = fuel - amount)
    }

    fun refuel(amount: Double): ShipInstance {
        require(amount >= 0.0) { "Refuel must be >= 0, got $amount" }
        return copy(fuel = (fuel + amount).coerceAtMost(maxFuel))
    }

    @get:JsonIgnore
    val installedModules: List<String>
        // TD-52 Ф2c: moduleId (legacy) or moduleInstanceId (linked).
        get() = slots.mapNotNull { it.moduleId ?: it.moduleInstanceId }

    fun slotAt(index: Int): org.oncraft.entity.model.Slot? =
        slots.firstOrNull { it.index == index }
}
