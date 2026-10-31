package org.oncraft.render.api

import com.fasterxml.jackson.annotation.JsonInclude

const val RENDER_SCHEMA_VERSION: Int = 1

enum class RenderMessageType { SNAPSHOT, COMMAND, COMMAND_ACK, PROTOCOL_ERROR }
enum class RenderWorldPhase { PLANNING, RESOLVING }
enum class RenderBodyKind { PLANET, MOON, STATION }
enum class RenderLocationKind { SPACE, PLANET, FACILITY }
enum class RenderCommandKind {
    START_TURN,
    SET_AUTOPILOT,
    START_COMBAT,
    SET_WEAPON_TARGET,
    CLEAR_WEAPON_TARGET,
    REQUEST_LANDING,
    COMPLETE_LANDING,
    TAKEOFF,
    ENTER_FACILITY,
    LEAVE_FACILITY,
}

data class RenderPoint(val x: Float, val y: Float)

data class RenderModuleState(
    val slotIndex: Int,
    val moduleId: String,
    val enabled: Boolean,
    val energyAllocation: Int,
)

data class RenderWeapon(
    val slotIndex: Int,
    val moduleId: String,
    val damage: Int,
    val range: Int,
    val initiative: Int,
    val damageType: String,
)

data class RenderWeaponTarget(
    val slotIndex: Int,
    val targetId: String,
)

data class RenderShot(
    val shooterId: String,
    val targetId: String,
    val from: RenderPoint,
    val to: RenderPoint,
    val damage: Int,
    val moduleId: String,
    val slotIndex: Int,
    val damageType: String,
    val volleyIndex: Int,
    val delayTicks: Int,
)

data class RenderCombat(
    val turnNumber: Int,
    val resolutionTicksTotal: Int,
    val tickRemaining: Int,
    val sharedTargetId: String?,
    val weaponTargets: List<RenderWeaponTarget> = emptyList(),
    val lastShots: List<RenderShot> = emptyList(),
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
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val modules: List<RenderModuleState> = emptyList(),
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val weapons: List<RenderWeapon> = emptyList(),
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val shieldReductionPercent: Int = 0,
)

data class RenderBody(
    val id: String,
    val kind: RenderBodyKind,
    val position: RenderPoint,
    val radius: Float,
    val modelId: String,
)

data class RenderFacility(val id: String, val name: String, val kind: String)

data class RenderLanding(val targetId: String, val requestTick: Long)

data class RenderLocation(
    val kind: RenderLocationKind = RenderLocationKind.SPACE,
    val systemId: String = "",
    val planetId: String? = null,
    val facilityId: String? = null,
    val facilities: List<RenderFacility> = emptyList(),
    val landableTargetIds: List<String> = emptyList(),
    val pendingLanding: RenderLanding? = null,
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
    val combat: RenderCombat? = null,
    val location: RenderLocation = RenderLocation(),
    val type: RenderMessageType = RenderMessageType.SNAPSHOT,
) : RenderServerMessage

data class RenderCommand(
    val schemaVersion: Int = RENDER_SCHEMA_VERSION,
    val commandId: String,
    val kind: RenderCommandKind,
    val x: Int? = null,
    val y: Int? = null,
    val slotIndex: Int? = null,
    val targetId: String? = null,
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
