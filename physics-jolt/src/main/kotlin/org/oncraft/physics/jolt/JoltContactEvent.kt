package org.oncraft.physics.jolt

/** A begin/end contact pair reported by Jolt for at least one dynamic body. */
data class JoltContactEvent(
    val type: JoltContactType,
    val first: BodyId,
    val second: BodyId,
)

enum class JoltContactType {
    BEGIN,
    END,
}
