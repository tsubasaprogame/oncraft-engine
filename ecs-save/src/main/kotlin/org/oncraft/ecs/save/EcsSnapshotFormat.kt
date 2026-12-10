package org.oncraft.ecs.save

/**
 * Constants for the ECS snapshot document format.
 *
 * The format is deliberately independent from `GameSave` and from the scene
 * authoring format: it persists only an [org.oncraft.ecs.EcsWorld]'s entities
 * and component values, never systems, schedules or engine services.
 */
object EcsSnapshotFormat {
    /** Root `format` discriminator. */
    const val FORMAT: String = "oncraft.ecs"

    /** The only snapshot schema version this module writes and reads. */
    const val CURRENT_VERSION: Int = 1
}
