package org.oncraft.galaxy.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo
import com.fasterxml.jackson.annotation.JsonProperty

@JsonTypeInfo(
    use = JsonTypeInfo.Id.NAME,
    include = JsonTypeInfo.As.PROPERTY,
    property = "type"
)
@JsonSubTypes(
    JsonSubTypes.Type(value = GalaxyState.Active::class, name = "Active")
)
sealed interface GalaxyState {
    val galaxyId: String
    val currentSystemId: String
    val currentPlanetId: String?
    val currentFacilityId: String?
    val fuel: Int
    val visitedSystemIds: Set<String>

    data class Active @JsonCreator constructor(
        @JsonProperty("galaxyId") override val galaxyId: String,
        @JsonProperty("currentSystemId") override val currentSystemId: String,
        @JsonProperty("currentPlanetId") override val currentPlanetId: String?,
        @JsonProperty("currentFacilityId") override val currentFacilityId: String?,
        @JsonProperty("fuel") override val fuel: Int,
        @JsonProperty("visitedSystemIds") override val visitedSystemIds: Set<String>
    ) : GalaxyState
}
