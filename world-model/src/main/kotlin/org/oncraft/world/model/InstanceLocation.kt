package org.oncraft.world.model

import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo
import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.entity.model.Coordinates

/**
 * Где persistent instance сейчас.
 */
@JsonTypeInfo(
    use = JsonTypeInfo.Id.NAME,
    include = JsonTypeInfo.As.PROPERTY,
    property = "type"
)
@JsonSubTypes(
    JsonSubTypes.Type(value = InstanceLocation.InSystem::class, name = "InSystem"),
    JsonSubTypes.Type(value = InstanceLocation.OnPlanet::class, name = "OnPlanet"),
    JsonSubTypes.Type(value = InstanceLocation.InTransit::class, name = "InTransit"),
    JsonSubTypes.Type(value = InstanceLocation.Destroyed::class, name = "Destroyed"),
    JsonSubTypes.Type(value = InstanceLocation.Unknown::class, name = "Unknown")
)
sealed interface InstanceLocation {

    data class InSystem constructor(
        @JsonProperty("systemId") val systemId: String,
        @JsonProperty("coordinates") val coordinates: Coordinates
    ) : InstanceLocation

    data class OnPlanet constructor(
        @JsonProperty("planetId") val planetId: String
    ) : InstanceLocation

    data class InTransit constructor(
        @JsonProperty("fromSystemId") val fromSystemId: String,
        @JsonProperty("toSystemId") val toSystemId: String,
        @JsonProperty("arrivalTick") val arrivalTick: Long
    ) : InstanceLocation

    data object Destroyed : InstanceLocation

    data object Unknown : InstanceLocation
}
