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
    val dialogueIds: Set<String>
) {
    companion object {
        val EMPTY = ContentSnapshot(
            systemIds = emptySet(),
            planetIds = emptySet(),
            facilityIds = emptySet(),
            factionIds = emptySet(),
            blueprintIds = emptySet(),
            dialogueIds = emptySet()
        )
    }
}
