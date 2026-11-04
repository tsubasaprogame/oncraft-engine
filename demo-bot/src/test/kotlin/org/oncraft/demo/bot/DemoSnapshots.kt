package org.oncraft.demo.bot

import org.oncraft.render.api.RenderActivityStatus
import org.oncraft.render.api.RenderActivitySummary
import org.oncraft.render.api.RenderBody
import org.oncraft.render.api.RenderBodyKind
import org.oncraft.render.api.RenderChoice
import org.oncraft.render.api.RenderCombat
import org.oncraft.render.api.RenderDialogue
import org.oncraft.render.api.RenderInteraction
import org.oncraft.render.api.RenderJumpPoint
import org.oncraft.render.api.RenderLocation
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderShot
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWeapon
import org.oncraft.render.api.RenderWeaponTarget
import org.oncraft.render.api.RenderWorldPhase

internal fun demoSnapshot(
    sequence: Long = 1,
    tick: Long = sequence * 10,
    systemId: String = "sol",
    ships: List<RenderShip> = listOf(demoPlayer(), demoNpc()),
    bodies: List<RenderBody> = listOf(demoEarth()),
    worldPhase: RenderWorldPhase = RenderWorldPhase.PLANNING,
    combat: RenderCombat? = null,
    location: RenderLocation = RenderLocation(),
    interaction: RenderInteraction? = null,
    jumpPoints: List<RenderJumpPoint> = emptyList(),
) = RenderSnapshot(
    sequence = sequence,
    tick = tick,
    systemId = systemId,
    worldPhase = worldPhase,
    ships = ships,
    bodies = bodies,
    combat = combat,
    location = location,
    interaction = interaction,
    jumpPoints = jumpPoints,
)

internal fun demoPlayer(
    position: RenderPoint = RenderPoint(0f, 0f),
    hullHp: Int = 100,
    weapons: List<RenderWeapon> = listOf(demoWeapon(slotIndex = 2), demoWeapon(slotIndex = 5)),
) = demoShip(
    id = "player",
    player = true,
    position = position,
    hullHp = hullHp,
    weapons = weapons,
)

internal fun demoNpc(
    id: String = "pirate-near",
    position: RenderPoint = RenderPoint(50f, 0f),
    hullHp: Int = 100,
) = demoShip(id = id, position = position, hullHp = hullHp)

internal fun demoShip(
    id: String,
    player: Boolean = false,
    position: RenderPoint,
    hullHp: Int = 100,
    weapons: List<RenderWeapon> = emptyList(),
) = RenderShip(
    id = id,
    player = player,
    position = position,
    heading = 0.0,
    speed = 0.0,
    hullHp = hullHp,
    maxHullHp = 100,
    shieldHp = 50,
    maxShieldHp = 50,
    modelId = "ship",
    weapons = weapons,
    shieldReductionPercent = 25,
)

internal fun demoEarth() = RenderBody(
    id = "earth",
    kind = RenderBodyKind.PLANET,
    position = RenderPoint(900f, 500f),
    radius = 100f,
    modelId = "earth",
)

internal fun demoWeapon(slotIndex: Int) = RenderWeapon(
    slotIndex = slotIndex,
    moduleId = "laser-$slotIndex",
    damage = 10,
    range = 500,
    initiative = 10,
    damageType = "ENERGY",
)

internal fun demoCombat(
    turnNumber: Int = 1,
    targetId: String = "pirate-near",
    weaponTargets: List<RenderWeaponTarget> = listOf(
        RenderWeaponTarget(slotIndex = 2, targetId = targetId),
        RenderWeaponTarget(slotIndex = 5, targetId = targetId),
    ),
    lastShots: List<RenderShot> = emptyList(),
    sharedTargetId: String? = targetId,
) = RenderCombat(
    turnNumber = turnNumber,
    resolutionTicksTotal = 10,
    tickRemaining = 0,
    sharedTargetId = sharedTargetId,
    weaponTargets = weaponTargets,
    lastShots = lastShots,
)

internal fun demoShot(
    shooterId: String = "player",
    targetId: String = "pirate-near",
) = RenderShot(
    shooterId = shooterId,
    targetId = targetId,
    from = RenderPoint(0f, 0f),
    to = RenderPoint(50f, 0f),
    damage = 10,
    moduleId = "laser-2",
    slotIndex = 2,
    damageType = "ENERGY",
    volleyIndex = 0,
    delayTicks = 0,
)

internal fun demoDialogue(
    sessionId: String = "dialogue-session",
    speaker: String = "Barkeeper",
    body: String = "Welcome",
    choices: List<RenderChoice> = listOf(RenderChoice("continue", "Continue")),
    terminal: Boolean = false,
) = RenderDialogue(
    sessionId = sessionId,
    dialogueId = "barkeeper_greeting",
    npcId = "barkeeper",
    title = "The Drunken Pilot",
    speaker = speaker,
    body = body,
    choices = choices,
    terminal = terminal,
)

internal fun demoActivity(
    status: RenderActivityStatus = RenderActivityStatus.AVAILABLE,
    canAccept: Boolean = false,
    canTurnIn: Boolean = false,
    currentStepId: String? = null,
    objective: String? = null,
    choices: List<RenderChoice> = emptyList(),
    progress: Int = 0,
) = RenderActivitySummary(
    activityId = "corelib",
    title = "corelib",
    body = "Restore the engine",
    objective = objective,
    status = status,
    readyToTurnIn = status == RenderActivityStatus.READY_TO_TURN_IN,
    canAccept = canAccept,
    canTurnIn = canTurnIn,
    currentStepId = currentStepId,
    progress = progress,
    choices = choices,
)

internal fun demoFacilityLocation(facilityId: String = "earth_bar") = RenderLocation(
    kind = org.oncraft.render.api.RenderLocationKind.FACILITY,
    planetId = "earth",
    facilityId = facilityId,
)
