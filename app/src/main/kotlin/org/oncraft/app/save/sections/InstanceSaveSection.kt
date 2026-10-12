package org.oncraft.app.save.sections

import org.oncraft.save.model.SaveSection
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.PersistentInstance

/**
 * Адаптер: InstanceRegistry -> SaveSection.
 *
 * Сериализует все persistent instances (NPC, корабли, сущности).
 * Включает factionOpinions (relations), location, state, flags.
 *
 * При load: секция извлекается из GameSave и передаётся в InstanceRegistry.load().
 */
class InstanceSaveSection(
    private val registry: InstanceRegistry
) : SaveSection {

    override val sectionId: String = "instances"
    override val sectionVersion: Int = 1

    override fun serialize(): Any {
        return InstanceSectionData(
            instances = registry.all().map { it.toSaveDto() }
        )
    }
}

/**
 * DTO для сериализации InstanceSection.
 *
 * PersistentInstance сам сериализуется через Jackson (@JsonProperty),
 * но мы используем explicit DTO для:
 * 1. Контроля версионирования (sectionVersion)
 * 2. Возможности добавить метаданные в будущем (totalCount, etc.)
 * 3. Явного контракта между save/load
 */
data class InstanceSectionData(
    val instances: List<PersistentInstanceDto> = emptyList()
)

/**
 * Flat DTO для PersistentInstance.
 *
 * PersistentInstance имеет JsonNode (overrides) и sealed interface (InstanceLocation),
 * которые требуют сложных Jackson-конфигураций.
 *
 * Flat DTO упрощает сериализацию и даёт полный контроль над форматом.
 */
data class PersistentInstanceDto(
    val instanceId: String,
    val blueprintId: String,
    val overrides: String? = null, // JSON string (nullable)
    val locationType: String,      // InSystem, OnPlanet, InTransit, Destroyed, Unknown
    val locationSystemId: String? = null,
    val locationCoordinatesX: Int? = null,
    val locationCoordinatesY: Int? = null,
    val locationPlanetId: String? = null,
    val locationFromSystemId: String? = null,
    val locationToSystemId: String? = null,
    val locationArrivalTick: Long? = null,
    val state: String = "ALIVE",   // ALIVE, DEAD, FLED, CAPTURED, UNKNOWN
    val createdAt: Long = 0L,
    val lastSimulatedTick: Long = 0L,
    val factionId: String? = null,
    val flags: List<String> = emptyList(),
    val lastAttackTick: Long? = null,
    val lastInteractionTick: Long? = null,
    val relations: List<NpcRelationDto> = emptyList()
)

/**
 * DTO для NpcRelation.
 */
data class NpcRelationDto(
    val playerId: String,
    val reputation: Int = 0,
    val lastInteractionTick: Long? = null,
    val notes: List<String> = emptyList()
)

/**
 * Extension: PersistentInstance -> PersistentInstanceDto.
 */
fun PersistentInstance.toSaveDto(): PersistentInstanceDto {
    // Flatten InstanceLocation to flat fields
    var locationType = ""
    var systemId: String? = null
    var coordsX: Int? = null
    var coordsY: Int? = null
    var planetId: String? = null
    var fromSys: String? = null
    var toSys: String? = null
    var arrivalTick: Long? = null

    when (val loc = location) {
        is org.oncraft.world.model.InstanceLocation.InSystem -> {
            locationType = "InSystem"
            systemId = loc.systemId
            coordsX = loc.coordinates.x
            coordsY = loc.coordinates.y
        }
        is org.oncraft.world.model.InstanceLocation.InHangar -> {
            locationType = "InHangar"
        }
        is org.oncraft.world.model.InstanceLocation.OnPlanet -> {
            locationType = "OnPlanet"
            planetId = loc.planetId
        }
        is org.oncraft.world.model.InstanceLocation.InTransit -> {
            locationType = "InTransit"
            fromSys = loc.fromSystemId
            toSys = loc.toSystemId
            arrivalTick = loc.arrivalTick
        }
        is org.oncraft.world.model.InstanceLocation.Destroyed -> {
            locationType = "Destroyed"
        }
        is org.oncraft.world.model.InstanceLocation.Unknown -> {
            locationType = "Unknown"
        }
    }

    return PersistentInstanceDto(
        instanceId = instanceId,
        blueprintId = blueprintId,
        overrides = overrides?.toString(),
        locationType = locationType,
        locationSystemId = systemId,
        locationCoordinatesX = coordsX,
        locationCoordinatesY = coordsY,
        locationPlanetId = planetId,
        locationFromSystemId = fromSys,
        locationToSystemId = toSys,
        locationArrivalTick = arrivalTick,
        state = state.name,
        createdAt = createdAt,
        lastSimulatedTick = lastSimulatedTick,
        factionId = factionId,
        flags = flags.map { it.name }.toList(),
        lastAttackTick = lastAttackTick,
        lastInteractionTick = lastInteractionTick,
        relations = relations.map { (playerId, rel) ->
            NpcRelationDto(
                playerId = playerId,
                reputation = rel.reputation,
                lastInteractionTick = rel.lastInteractionTick,
                notes = rel.notes
            )
        }.toList()
    )
}

/**
 * Companion factory: PersistentInstanceDto -> PersistentInstance.
 *
 * Используется при load для восстановления InstanceRegistry.
 */
fun PersistentInstanceDto.toInstance(): PersistentInstance {
    val location = when (locationType) {
        "InSystem" -> org.oncraft.world.model.InstanceLocation.InSystem(
            systemId = locationSystemId ?: error("InSystem requires systemId"),
            coordinates = org.oncraft.entity.model.Coordinates(
                x = locationCoordinatesX ?: 0,
                y = locationCoordinatesY ?: 0
            )
        )
        "OnPlanet" -> org.oncraft.world.model.InstanceLocation.OnPlanet(
            planetId = locationPlanetId ?: error("OnPlanet requires planetId")
        )
        "InTransit" -> org.oncraft.world.model.InstanceLocation.InTransit(
            fromSystemId = locationFromSystemId ?: error("InTransit requires fromSystemId"),
            toSystemId = locationToSystemId ?: error("InTransit requires toSystemId"),
            arrivalTick = locationArrivalTick ?: 0L
        )
        "Destroyed" -> org.oncraft.world.model.InstanceLocation.Destroyed
        "Unknown" -> org.oncraft.world.model.InstanceLocation.Unknown
        else -> error("Unknown location type: $locationType")
    }

    val state = runCatching {
        org.oncraft.world.model.InstanceState.valueOf(state)
    }.getOrElse {
        org.oncraft.world.model.InstanceState.ALIVE
    }

    val flags = flags.mapNotNull { flagName ->
        runCatching { org.oncraft.world.model.NpcFlag.valueOf(flagName) }.getOrNull()
    }.toSet()

    val relations = relations.associate { dto ->
        dto.playerId to org.oncraft.world.model.NpcRelation(
            targetId = dto.playerId,
            reputation = dto.reputation,
            lastInteractionTick = dto.lastInteractionTick,
            notes = dto.notes
        )
    }

    val overrides = overrides?.let {
        com.fasterxml.jackson.databind.ObjectMapper().readTree(it)
    }

    return PersistentInstance(
        instanceId = instanceId,
        blueprintId = blueprintId,
        overrides = overrides,
        location = location,
        state = state,
        createdAt = createdAt,
        lastSimulatedTick = lastSimulatedTick,
        factionId = factionId,
        flags = flags,
        lastAttackTick = lastAttackTick,
        lastInteractionTick = lastInteractionTick,
        relations = relations
    )
}
