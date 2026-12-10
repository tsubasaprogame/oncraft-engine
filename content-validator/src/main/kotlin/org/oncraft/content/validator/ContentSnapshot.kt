package org.oncraft.content.validator

/**
 * Snapshot of all valid ids in the content.
 * Built once at startup from the loaded content.
 */
data class ContentSnapshot(
    val systemIds: Set<String>,
    val planetIds: Set<String>,
    val facilityIds: Set<String>,
    val factionIds: Set<String>,
    val blueprintIds: Set<String>,
    val dialogueIds: Set<String>,
    /**
     * `StationLocation.stationId`: сценические локации вида `facility:<id>`.
     * Это не facility для входа (`enterFacility`), но `Step.locationId`
     * описывает место сцены, а не точку входа.
     */
    val stationIds: Set<String> = emptySet(),
) {
    companion object {
        val EMPTY = ContentSnapshot(
            systemIds = emptySet(),
            planetIds = emptySet(),
            facilityIds = emptySet(),
            factionIds = emptySet(),
            blueprintIds = emptySet(),
            dialogueIds = emptySet(),
            stationIds = emptySet(),
        )
    }
}
