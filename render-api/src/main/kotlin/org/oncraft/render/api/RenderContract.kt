package org.oncraft.render.api

const val RENDER_SCHEMA_VERSION: Int = 1

enum class RenderMessageType { SNAPSHOT, COMMAND, COMMAND_ACK, PROTOCOL_ERROR }
enum class RenderWorldPhase { PLANNING, RESOLVING }
enum class RenderBodyKind { PLANET, MOON, STATION }
enum class RenderCommandKind { START_TURN, SET_AUTOPILOT }

data class RenderPoint(val x: Float, val y: Float)

data class RenderModuleState(
    val slotIndex: Int,
    val moduleId: String,
    val enabled: Boolean,
    val energyAllocation: Int,
)

data class RenderShip(
    val id: String,
    val player: Boolean,
    val position: RenderPoint,
    val heading: Double,
    val speed: Double,
    val hullHp: Int,
    val maxHullHp: Int,
    val shieldHp: Int,
    val maxShieldHp: Int,
    val modelId: String,
    val modules: List<RenderModuleState>,
)

data class RenderBody(
    val id: String,
    val kind: RenderBodyKind,
    val position: RenderPoint,
    val radius: Float,
    val modelId: String,
)

sealed interface RenderServerMessage

data class RenderSnapshot(
    val schemaVersion: Int = RENDER_SCHEMA_VERSION,
    val sequence: Long,
    val tick: Long,
    val systemId: String,
    val worldPhase: RenderWorldPhase,
    val ships: List<RenderShip>,
    val bodies: List<RenderBody>,
    val type: RenderMessageType = RenderMessageType.SNAPSHOT,
) : RenderServerMessage

data class RenderCommand(
    val schemaVersion: Int = RENDER_SCHEMA_VERSION,
    val commandId: String,
    val kind: RenderCommandKind,
    val x: Int? = null,
    val y: Int? = null,
    val type: RenderMessageType = RenderMessageType.COMMAND,
)

data class CommandAck(
    val schemaVersion: Int = RENDER_SCHEMA_VERSION,
    val commandId: String,
    val accepted: Boolean,
    val code: String? = null,
    val message: String? = null,
    val type: RenderMessageType = RenderMessageType.COMMAND_ACK,
) : RenderServerMessage

data class RenderProtocolError(
    val schemaVersion: Int = RENDER_SCHEMA_VERSION,
    val code: String,
    val message: String,
    val type: RenderMessageType = RenderMessageType.PROTOCOL_ERROR,
) : RenderServerMessage
