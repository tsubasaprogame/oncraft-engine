package org.oncraft.player.model

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo
import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.inventory.model.Inventory
import org.oncraft.ship.model.ShipInstance

@JsonTypeInfo(
    use = JsonTypeInfo.Id.NAME,
    include = JsonTypeInfo.As.PROPERTY,
    property = "type"
)
@JsonSubTypes(
    JsonSubTypes.Type(value = PlayerState.Active::class, name = "active")
)
sealed interface PlayerState {
    val playerId: String
    val name: String
    val credits: Long
    val inventory: Inventory
    val reputation: Map<String, Int>
    val ship: ShipInstance?
    val version: Long
    val locale: String
    val missionLog: MissionLog
    val activities: org.oncraft.activity.model.ActivityState
    val brokenRefs: List<String>

    data class Active constructor(
        @JsonProperty("playerId") override val playerId: String,
        @JsonProperty("name") override val name: String = "Ranger",
        @JsonProperty("credits") override val credits: Long = 1000L,
        @JsonProperty("inventory") override val inventory: Inventory = Inventory.EMPTY,
        @JsonProperty("reputation") override val reputation: Map<String, Int> = emptyMap(),
        @JsonProperty("ship") override val ship: ShipInstance? = null,
        @JsonProperty("version") override val version: Long = 0L,
        @JsonProperty("locale") override val locale: String = "en",
        @JsonProperty("missionLog") override val missionLog: MissionLog = MissionLog.EMPTY,
        @JsonProperty("brokenRefs") override val brokenRefs: List<String> = emptyList(),
        // TD-22-quest-corelib: флаги игрока (напр. "met_alien", "spared_pirate").
        @JsonProperty("flags") val flags: Set<String> = emptySet(),
        @JsonProperty("activities")
        override val activities: org.oncraft.activity.model.ActivityState =
            org.oncraft.activity.model.ActivityState.EMPTY,
        /**
         * ACTIVITY Фаза 4b: квестовое состояние группы.
         *
         * `null` — соло: единственный источник это [activities].
         * Так старые сейвы читаются без миграции, а соло-путь
         * не получает ни одной новой ветки кода.
         */
        @JsonProperty("group")
        val group: org.oncraft.activity.model.GroupActivity? = null,
        @JsonProperty("ships") val ships: List<ShipInstance> = emptyList(),
        @JsonProperty("activeShipId") val activeShipId: String? = null,
        /**
         * Решение 2026-10-21: у каждой локации (станция/планета/луна)
         * свой отдельный инвентарь, общий на все визиты.
         *
         * Локации **бесконечны** — чтобы перекладывание модулей не теряло предметы.
         * Отдельные инвентари выбраны специально: один общий склад давал бы
         * конфликты владения стаком между локациями.
         */
        @JsonProperty("locationInventories")
        val locationInventories: Map<String, Inventory> = emptyMap(),
        /**
         * ACTIVITY Фаза 5: история завершённых попыток прохождения.
         *
         * `Activity.repeatable` разрешает повтор, но ничего не помнит.
         * Журнал даёт cooldown (`closedAtTick`), номер попытки
         * для вариаций контента и понимание «проходили ли вообще».
         *
         * `AttemptLog()` — поведение до этой фазы: старые сейвы читаются без миграции.
         */
        @JsonProperty("attempts")
        val attempts: org.oncraft.activity.model.AttemptLog =
            org.oncraft.activity.model.AttemptLog(),
    ) : PlayerState {

        /**
         * Резолвит активный корабль по цепочке:
         * 1. ships.firstOrNull { it.id == activeShipId } (save v2)
         * 2. ship (legacy, save v1)
         * 3. ships.firstOrNull() (fallback)
         */
        @get:JsonIgnore
        val activeShip: ShipInstance?
            get() = ships.find { it.id == activeShipId }
                ?: ship
                ?: ships.firstOrNull()

        // TD-22-quest-corelib: helpers для флагов.
        fun withFlag(flag: String): Active = copy(flags = flags + flag)
        fun withoutFlag(flag: String): Active = copy(flags = flags - flag)
        fun hasFlag(flag: String): Boolean = flag in flags

        /** Инвентарь локации; пустой, но не null — локация создаётся при первом визите. */
        fun inventoryAt(locationId: String): Inventory =
            locationInventories[locationId] ?: Inventory.EMPTY

        /** Заменить инвентарь конкретной локации, не трогая остальные. */
        fun withLocationInventory(locationId: String, inventory: Inventory): Active =
            copy(locationInventories = locationInventories + (locationId to inventory))
    }
}
