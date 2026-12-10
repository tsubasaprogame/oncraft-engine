package org.oncraft.turn

internal fun pid(name: String): ParticipantId = ParticipantId(name)

internal fun actor(
    name: String,
    initiative: Int,
    team: String? = null,
    actionPoints: Int = 1,
    defeated: Boolean = false,
): TurnParticipant = TurnParticipant(
    id = ParticipantId(name),
    initiative = initiative,
    team = team?.let { TeamId(it) },
    actionPoints = actionPoints,
    defeated = defeated,
)

internal fun TurnScheduler.names(): List<String> = order.map { it.name }

internal fun TurnScheduler.currentName(): String? = current?.name
