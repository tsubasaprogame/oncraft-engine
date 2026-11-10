package org.oncraft.demo.bot

import org.oncraft.render.api.RenderActivityStatus
import org.oncraft.render.api.RenderActivitySummary
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import java.time.Duration

class DemoScenario(
    private val commander: DemoCommander,
    private val waiter: SnapshotWaiter,
    private val transport: DemoTransport,
    private val journal: DemoJournal,
    private val stageTimeout: Duration = Duration.ofSeconds(30),
) {
    fun run() {
        runFlight()
        runCombat()
        runLanding()
        runDialogue()
        runActivity()
        runMarket()
        runReturn()
        runHyperjump()
    }

    fun runFlight() {
        val initial = transport.latestSnapshot() ?: waiter.await(
            DemoStage.FLIGHT,
            "initial snapshot",
            stageTimeout,
        ) { true }
        val player = initial.playerOrNull() ?: fail(DemoStage.FLIGHT, "Player ship is missing")
        val earth = initial.bodies.firstOrNull { it.id == EARTH_ID }
            ?: fail(DemoStage.FLIGHT, "Landing body '$EARTH_ID' is missing")
        val baseline = player.position

        commander.call(
            DemoStage.FLIGHT,
            RenderCommandKind.SET_AUTOPILOT,
            x = earth.position.x.toInt(),
            y = earth.position.y.toInt(),
        )
        commander.call(DemoStage.FLIGHT, RenderCommandKind.START_TURN)
        val moved = waiter.await(DemoStage.FLIGHT, "player movement", stageTimeout) { snapshot ->
            snapshot.playerOrNull()?.position?.let { it != baseline } == true
        }
        val currentPosition = moved.playerOrNull()?.position
            ?: fail(DemoStage.FLIGHT, "Player ship disappeared during movement")
        journal.transition(
            DemoStage.FLIGHT,
            "Player moved from $baseline to $currentPosition",
            moved.tick,
            fields = mapOf("from" to baseline.toString(), "to" to currentPosition.toString()),
        )
    }

    fun runCombat() {
        val initial = transport.latestSnapshot() ?: waiter.await(
            DemoStage.COMBAT,
            "initial snapshot",
            stageTimeout,
        ) { true }
        val player = initial.playerOrNull() ?: fail(DemoStage.COMBAT, "Player ship is missing")
        if (player.hullHp <= 0) fail(DemoStage.COMBAT, "Combat requires a live player")
        val target = initial.ships
            .filter { !it.player && it.hullHp > 0 }
            .minWithOrNull(compareBy<RenderShip> { distanceSquared(player, it) }.thenBy { it.id })
            ?: fail(DemoStage.COMBAT, "No living NPC target is available")
        val progress = CombatProgress(
            playerId = player.id,
            targetId = target.id,
            baselineHullHp = target.hullHp,
        )
        journal.transition(
            DemoStage.COMBAT,
            "Selected nearest living NPC ${target.id}",
            initial.tick,
            fields = mapOf(
                "targetId" to target.id,
                "hullHp" to target.hullHp.toString(),
                "shieldReductionPercent" to target.shieldReductionPercent.toString(),
            ),
        )

        if (initial.worldPhase == RenderWorldPhase.RESOLVING) {
            waiter.await(DemoStage.COMBAT, "PLANNING before combat", stageTimeout) {
                it.worldPhase == RenderWorldPhase.PLANNING
            }
        }
        commander.call(DemoStage.COMBAT, RenderCommandKind.START_COMBAT, targetId = target.id)
        commander.call(
            DemoStage.COMBAT,
            RenderCommandKind.SET_AUTOPILOT,
            x = target.position.x.toInt(),
            y = target.position.y.toInt(),
        )
        player.weapons.forEach { weapon ->
            commander.call(
                DemoStage.COMBAT,
                RenderCommandKind.SET_WEAPON_TARGET,
                slotIndex = weapon.slotIndex,
                targetId = target.id,
            )
        }
        var current = waiter.await(DemoStage.COMBAT, "combat state and weapon targets", stageTimeout) { snapshot ->
            val combat = snapshot.combat
            combat != null && player.weapons.all { weapon ->
                combat.weaponTargets.any { it.slotIndex == weapon.slotIndex && it.targetId == target.id }
            }
        }
        var turns = 0

        while (true) {
            val currentTarget = current.ships.firstOrNull { it.id == progress.targetId }
            if (current.combat != null && current.worldPhase == RenderWorldPhase.PLANNING &&
                currentTarget?.hullHp?.let { it <= 0 } != false && progress.playerShot && progress.targetDamaged
            ) {
                commander.call(DemoStage.COMBAT, RenderCommandKind.END_COMBAT)
                current = waiter.await(DemoStage.COMBAT, "combat end after target destruction", stageTimeout) {
                    it.combat == null
                }
            }
            if (current.combat == null) {
                if (!progress.playerShot || !progress.targetDamaged) {
                    fail(
                        DemoStage.COMBAT,
                        "Combat ended without confirmed player shot and selected target damage",
                    )
                }
                val livePlayer = current.playerOrNull()
                if (livePlayer == null || livePlayer.hullHp <= 0) {
                    fail(DemoStage.COMBAT, "Combat cannot complete without a live player")
                }
                journal.transition(
                    DemoStage.COMBAT,
                    "Combat completed with live player and confirmed damage to ${target.id}",
                    current.tick,
                    fields = mapOf(
                        "targetId" to target.id,
                        "baselineHullHp" to target.hullHp.toString(),
                        "playerHullHp" to livePlayer.hullHp.toString(),
                    ),
                )
                return
            }
            if (current.worldPhase != RenderWorldPhase.PLANNING) {
                current = waiter.await(DemoStage.COMBAT, "PLANNING or combat end", stageTimeout) {
                    it.combat == null || it.worldPhase == RenderWorldPhase.PLANNING
                }
                continue
            }
            if (turns >= MAX_COMBAT_TURNS) {
                fail(DemoStage.COMBAT, "Combat did not resolve within $MAX_COMBAT_TURNS turns")
            }

            commander.call(DemoStage.COMBAT, RenderCommandKind.START_TURN)
            turns++
            current = waiter.await(DemoStage.COMBAT, "RESOLVING after turn $turns", stageTimeout) {
                it.combat == null || it.worldPhase == RenderWorldPhase.RESOLVING
            }
            observeCombat(current, progress)
            if (current.combat == null) continue
            current = waiter.await(
                DemoStage.COMBAT,
                "player shot or next PLANNING after turn $turns",
                stageTimeout,
            ) { snapshot ->
                snapshot.combat == null || snapshot.worldPhase == RenderWorldPhase.PLANNING ||
                    snapshot.combat?.lastShots?.any { it.shooterId == progress.playerId } == true
            }
            observeCombat(current, progress)
        }
    }

    fun runLanding() {
        var current = transport.latestSnapshot() ?: waiter.await(
            DemoStage.LANDING,
            "initial snapshot",
            stageTimeout,
        ) { true }
        if (EARTH_ID !in current.location.landableTargetIds) {
            val earth = current.bodies.firstOrNull { it.id == EARTH_ID }
                ?: fail(DemoStage.LANDING, "Landing body '$EARTH_ID' is missing")
            commander.call(
                DemoStage.LANDING,
                RenderCommandKind.SET_AUTOPILOT,
                x = earth.position.x.toInt(),
                y = earth.position.y.toInt(),
            )
            var travelTurns = 0
            while (EARTH_ID !in current.location.landableTargetIds) {
                if (current.worldPhase != RenderWorldPhase.PLANNING) {
                    current = waiter.await(DemoStage.LANDING, "Earth approach or next PLANNING", stageTimeout) {
                        EARTH_ID in it.location.landableTargetIds || it.worldPhase == RenderWorldPhase.PLANNING
                    }
                    continue
                }
                if (travelTurns >= MAX_TRAVEL_TURNS) {
                    fail(DemoStage.LANDING, "Earth was not reached within $MAX_TRAVEL_TURNS turns")
                }
                commander.call(DemoStage.LANDING, RenderCommandKind.START_TURN)
                travelTurns++
                current = waiter.await(DemoStage.LANDING, "Earth approach or next PLANNING", stageTimeout) {
                    it.sequence > current.sequence &&
                        (EARTH_ID in it.location.landableTargetIds || it.worldPhase == RenderWorldPhase.PLANNING)
                }
            }
            if (current.worldPhase != RenderWorldPhase.PLANNING) {
                current = waiter.await(DemoStage.LANDING, "landing approach completion", stageTimeout) {
                    it.worldPhase == RenderWorldPhase.PLANNING
                }
            }
        }

        commander.call(DemoStage.LANDING, RenderCommandKind.REQUEST_LANDING, targetId = EARTH_ID)
        current = waiter.await(DemoStage.LANDING, "landing RESOLVING completion", stageTimeout) {
            it.worldPhase == RenderWorldPhase.PLANNING && it.location.pendingLanding?.targetId == EARTH_ID
        }
        commander.call(DemoStage.LANDING, RenderCommandKind.COMPLETE_LANDING, targetId = EARTH_ID)
        current = waiter.await(DemoStage.LANDING, "PLANET after landing", stageTimeout) {
            it.location.kind == RenderLocationKind.PLANET && it.location.planetId == EARTH_ID
        }
        journal.transition(
            DemoStage.LANDING,
            "Landing completed on $EARTH_ID",
            current.tick,
            fields = mapOf("location" to current.location.kind.name),
        )
    }

    fun runDialogue() {
        transport.latestSnapshot() ?: waiter.await(
            DemoStage.DIALOGUE,
            "initial snapshot",
            stageTimeout,
        ) { true }
        commander.call(DemoStage.DIALOGUE, RenderCommandKind.ENTER_FACILITY, targetId = EARTH_BAR_ID)
        val facility = waiter.await(DemoStage.DIALOGUE, "FACILITY $EARTH_BAR_ID", stageTimeout) {
            it.location.kind == RenderLocationKind.FACILITY && it.location.facilityId == EARTH_BAR_ID
        }

        commander.call(DemoStage.DIALOGUE, RenderCommandKind.START_HUB_DIALOGUE)
        var current = waiter.await(DemoStage.DIALOGUE, "hub dialogue start", stageTimeout) {
            it.sequence > facility.sequence && it.interaction != null
        }
        var choices = 0
        while (true) {
            val dialogue = current.interaction?.dialogue
            if (dialogue == null) {
                journal.transition(DemoStage.DIALOGUE, "Dialogue closed by game", current.tick)
                return
            }
            journal.transition(
                DemoStage.DIALOGUE,
                "Dialogue node",
                current.tick,
                fields = mapOf(
                    "sessionId" to dialogue.sessionId,
                    "speaker" to dialogue.speaker,
                    "body" to dialogue.body,
                ),
            )
            if (dialogue.terminal) {
                journal.transition(DemoStage.DIALOGUE, "Terminal dialogue node reached", current.tick)
                return
            }
            if (choices >= MAX_DIALOGUE_CHOICES) {
                fail(DemoStage.DIALOGUE, "Dialogue did not finish within $MAX_DIALOGUE_CHOICES choices")
            }
            val choice = dialogue.choices.firstOrNull { it.enabled }
                ?: fail(DemoStage.DIALOGUE, "Dialogue has no enabled choice")
            commander.call(
                DemoStage.DIALOGUE,
                RenderCommandKind.CHOOSE_DIALOGUE,
                sessionId = dialogue.sessionId,
                choiceId = choice.id,
            )
            choices++
            current = waiter.await(DemoStage.DIALOGUE, "dialogue node after choice $choices", stageTimeout) {
                it.sequence > current.sequence && it.interaction != null && it.interaction?.dialogue != dialogue
            }
        }
    }

    fun runActivity() {
        var current = transport.latestSnapshot() ?: waiter.await(
            DemoStage.ACTIVITY,
            "initial activity snapshot",
            stageTimeout,
        ) { true }
        var activity = current.corelibOrNull()
            ?: fail(DemoStage.ACTIVITY, "Activity '$CORELIB_ID' is missing")
        if (activity.status == RenderActivityStatus.AVAILABLE) {
            if (!activity.canAccept) fail(DemoStage.ACTIVITY, "Activity '$CORELIB_ID' cannot be accepted")
            commander.call(DemoStage.ACTIVITY, RenderCommandKind.ACCEPT_ACTIVITY, targetId = CORELIB_ID)
            val previous = activity
            current = waiter.await(DemoStage.ACTIVITY, "corelib becomes active", stageTimeout) { snapshot ->
                snapshot.sequence > current.sequence && snapshot.corelibOrNull() != previous
            }
            activity = current.corelibOrNull()
                ?: fail(DemoStage.ACTIVITY, "Activity disappeared after accept")
        }

        var actions = 0
        while (true) {
            val currentActivity = current.corelibOrNull()
            if (currentActivity == null) {
                journal.transition(
                    DemoStage.ACTIVITY,
                    "Activity completed",
                    current.tick,
                    fields = mapOf("credits" to current.interaction?.credits.toString()),
                )
                return
            }
            activity = currentActivity
            journal.transition(
                DemoStage.ACTIVITY,
                "Activity step ${activity.currentStepId}",
                current.tick,
                fields = mapOf(
                    "stepId" to activity.currentStepId.orEmpty(),
                    "objective" to activity.objective.orEmpty(),
                    "choices" to activity.choices.joinToString(",") { it.id },
                ),
            )
            if (activity.status == RenderActivityStatus.READY_TO_TURN_IN) {
                if (!activity.canTurnIn) fail(DemoStage.ACTIVITY, "Activity is ready but cannot be turned in")
                commander.call(DemoStage.ACTIVITY, RenderCommandKind.TURN_IN_ACTIVITY, targetId = CORELIB_ID)
                val completed = waiter.await(DemoStage.ACTIVITY, "corelib disappears after turn-in", stageTimeout) {
                    it.sequence > current.sequence && it.interaction != null && it.corelibOrNull() == null
                }
                journal.transition(
                    DemoStage.ACTIVITY,
                    "Activity completed",
                    completed.tick,
                    fields = mapOf("credits" to completed.interaction?.credits.toString()),
                )
                return
            }

            val choice = activity.choices.firstOrNull { it.enabled }
            if (choice == null) {
                val previous = activity
                current = waiter.await(DemoStage.ACTIVITY, "automatic activity transition", stageTimeout) {
                    it.sequence > current.sequence && it.corelibOrNull() != previous
                }
                continue
            }
            if (actions >= MAX_ACTIVITY_ACTIONS) {
                fail(DemoStage.ACTIVITY, "Activity did not finish within $MAX_ACTIVITY_ACTIONS actions")
            }
            commander.call(
                DemoStage.ACTIVITY,
                RenderCommandKind.CHOOSE_ACTIVITY,
                targetId = CORELIB_ID,
                choiceId = choice.id,
            )
            actions++
            val previous = activity
            current = waiter.await(DemoStage.ACTIVITY, "activity after choice $actions", stageTimeout) {
                it.sequence > current.sequence && it.corelibOrNull() != previous
            }
        }
    }

    fun runMarket() {
        commander.call(DemoStage.MARKET, RenderCommandKind.LEAVE_FACILITY)
        waiter.await(DemoStage.MARKET, "PLANET before market", stageTimeout) {
            it.location.kind == RenderLocationKind.PLANET
        }
        commander.call(DemoStage.MARKET, RenderCommandKind.ENTER_FACILITY, targetId = EARTH_MARKET_ID)
        val entered = waiter.await(DemoStage.MARKET, "FACILITY $EARTH_MARKET_ID", stageTimeout) {
            it.location.kind == RenderLocationKind.FACILITY &&
                it.location.facilityId == EARTH_MARKET_ID && it.interaction?.market != null
        }
        val interaction = entered.interaction!!
        val offer = interaction.market!!.offers.firstOrNull {
            it.kind == "MODULE" && it.canBuy && it.ownedCount == 0 &&
                it.stock?.let { stock -> stock > 0 } == true && it.price <= interaction.credits
        } ?: fail(DemoStage.MARKET, "No affordable module is available at $EARTH_MARKET_ID")
        val creditsBefore = interaction.credits
        val ownedBefore = offer.ownedCount
        val stockBefore = offer.stock!!
        val instancesBefore = offer.sellableInstanceIds.toSet()

        commander.call(
            DemoStage.MARKET,
            RenderCommandKind.BUY_MARKET_ITEM,
            targetId = offer.templateId,
            quantity = 1,
        )
        val bought = waiter.await(DemoStage.MARKET, "confirmed market purchase", stageTimeout) { snapshot ->
            val current = snapshot.interaction?.market?.offers
                ?.firstOrNull { it.templateId == offer.templateId } ?: return@await false
            val newIds = current.sellableInstanceIds.toSet() - instancesBefore
            snapshot.sequence > entered.sequence &&
                snapshot.interaction?.credits == creditsBefore - offer.price &&
                current.ownedCount == ownedBefore + 1 &&
                current.stock == stockBefore - 1 &&
                newIds.size == 1
        }
        val boughtOffer = bought.interaction!!.market!!.offers.single { it.templateId == offer.templateId }
        val instanceId = (boughtOffer.sellableInstanceIds.toSet() - instancesBefore).single()
        journal.transition(
            DemoStage.MARKET,
            "Module purchase confirmed",
            bought.tick,
            fields = mapOf(
                "facilityId" to EARTH_MARKET_ID,
                "templateId" to offer.templateId,
                "price" to offer.price.toString(),
                "creditsBefore" to creditsBefore.toString(),
                "creditsAfterPurchase" to bought.interaction?.credits.toString(),
                "ownedBefore" to ownedBefore.toString(),
                "ownedAfterPurchase" to boughtOffer.ownedCount.toString(),
                "stockBefore" to stockBefore.toString(),
                "stockAfterPurchase" to boughtOffer.stock.toString(),
                "instanceId" to instanceId,
            ),
        )

        commander.call(
            DemoStage.MARKET,
            RenderCommandKind.SELL_MARKET_ITEM,
            targetId = instanceId,
            quantity = 1,
        )
        val sold = waiter.await(DemoStage.MARKET, "confirmed market sale", stageTimeout) { snapshot ->
            val current = snapshot.interaction?.market?.offers
                ?.firstOrNull { it.templateId == offer.templateId } ?: return@await false
            snapshot.sequence > bought.sequence &&
                snapshot.interaction?.credits == creditsBefore - offer.price + offer.sellPrice &&
                current.ownedCount == ownedBefore &&
                current.stock == stockBefore &&
                instanceId !in current.sellableInstanceIds
        }
        val soldOffer = sold.interaction!!.market!!.offers.single { it.templateId == offer.templateId }
        journal.transition(
            DemoStage.MARKET,
            "Module sale confirmed",
            sold.tick,
            fields = mapOf(
                "facilityId" to EARTH_MARKET_ID,
                "templateId" to offer.templateId,
                "creditsAfterSale" to sold.interaction?.credits.toString(),
                "ownedAfterSale" to soldOffer.ownedCount.toString(),
                "stockAfterSale" to soldOffer.stock.toString(),
                "sellPrice" to offer.sellPrice.toString(),
                "instanceId" to instanceId,
            ),
        )
    }

    fun runReturn() {
        commander.call(DemoStage.RETURN, RenderCommandKind.LEAVE_FACILITY)
        val planet = waiter.await(DemoStage.RETURN, "PLANET after leaving facility", stageTimeout) {
            it.location.kind == RenderLocationKind.PLANET
        }
        journal.transition(DemoStage.RETURN, "Returned to planet", planet.tick)

        commander.call(DemoStage.RETURN, RenderCommandKind.TAKEOFF)
        val space = waiter.await(DemoStage.RETURN, "SPACE after takeoff", stageTimeout) {
            it.location.kind == RenderLocationKind.SPACE
        }
        journal.transition(DemoStage.RETURN, "Returned to space", space.tick)
    }

    fun runHyperjump() {
        val initial = transport.latestSnapshot() ?: waiter.await(
            DemoStage.HYPERJUMP,
            "initial hyperjump snapshot",
            stageTimeout,
        ) { true }
        val destination = initial.jumpPoints.minWithOrNull(
            compareBy<org.oncraft.render.api.RenderJumpPoint> { it.targetSystemId }.thenBy { it.id },
        ) ?: fail(DemoStage.HYPERJUMP, "No hyperjump destination is available")

        jumpTo(destination.targetSystemId)
        jumpTo(initial.systemId)
    }

    private fun jumpTo(targetSystemId: String) {
        var current = transport.latestSnapshot() ?: waiter.await(
            DemoStage.HYPERJUMP,
            "snapshot before $targetSystemId",
            stageTimeout,
        ) { true }
        val sourceSystemId = current.systemId
        val jumpPoint = current.jumpPoints.firstOrNull { it.targetSystemId == targetSystemId }
            ?: fail(DemoStage.HYPERJUMP, "No jump point leads from $sourceSystemId to $targetSystemId")

        if (!current.isInside(jumpPoint)) {
            commander.call(
                DemoStage.HYPERJUMP,
                RenderCommandKind.SET_AUTOPILOT,
                x = jumpPoint.position.x.toInt(),
                y = jumpPoint.position.y.toInt(),
            )
            var travelTurns = 0
            while (!current.isInside(jumpPoint)) {
                if (current.worldPhase != RenderWorldPhase.PLANNING) {
                    current = waiter.await(DemoStage.HYPERJUMP, "jump point approach", stageTimeout) {
                        it.isInside(jumpPoint) || it.worldPhase == RenderWorldPhase.PLANNING
                    }
                    continue
                }
                if (travelTurns >= MAX_TRAVEL_TURNS) {
                    fail(DemoStage.HYPERJUMP, "Jump point was not reached within $MAX_TRAVEL_TURNS turns")
                }
                commander.call(DemoStage.HYPERJUMP, RenderCommandKind.START_TURN)
                travelTurns++
                current = waiter.await(DemoStage.HYPERJUMP, "jump point approach", stageTimeout) {
                    it.sequence > current.sequence &&
                        (it.isInside(jumpPoint) || it.worldPhase == RenderWorldPhase.PLANNING)
                }
            }
        }
        if (current.worldPhase != RenderWorldPhase.PLANNING) {
            current = waiter.await(DemoStage.HYPERJUMP, "PLANNING before hyperjump", stageTimeout) {
                it.worldPhase == RenderWorldPhase.PLANNING
            }
        }

        commander.call(DemoStage.HYPERJUMP, RenderCommandKind.HYPERJUMP, targetId = targetSystemId)
        val arrived = waiter.await(DemoStage.HYPERJUMP, "arrival in $targetSystemId", stageTimeout) {
            it.systemId == targetSystemId && it.location.kind == RenderLocationKind.SPACE &&
                it.playerOrNull() != null
        }
        val arrivalPoint = arrived.jumpPoints.firstOrNull { it.targetSystemId == sourceSystemId }
            ?: fail(DemoStage.HYPERJUMP, "No return jump point in $targetSystemId leads to $sourceSystemId")
        if (!arrived.isInside(arrivalPoint)) {
            fail(DemoStage.HYPERJUMP, "Arrival in $targetSystemId is outside the return jump point")
        }
        journal.transition(
            DemoStage.HYPERJUMP,
            "Hyperjump confirmed",
            arrived.tick,
            fields = mapOf(
                "fromSystemId" to sourceSystemId,
                "toSystemId" to targetSystemId,
                "arrivalJumpPointId" to arrivalPoint.id,
                "position" to arrived.playerOrNull()!!.position.toString(),
            ),
        )
    }

    private fun RenderSnapshot.isInside(
        jumpPoint: org.oncraft.render.api.RenderJumpPoint,
    ): Boolean {
        val player = playerOrNull() ?: return false
        val dx = player.position.x - jumpPoint.position.x
        val dy = player.position.y - jumpPoint.position.y
        return kotlin.math.hypot(dx, dy) <= jumpPoint.radius
    }

    private val stateChanges = StateChangeLogger(journal)

    private fun observeCombat(snapshot: RenderSnapshot, progress: CombatProgress) {
        val player = snapshot.playerOrNull()
        if (player == null || player.hullHp <= 0) {
            fail(DemoStage.COMBAT, "Combat cannot continue without a live player")
        }
        val playerShots = snapshot.combat?.lastShots.orEmpty().filter { it.shooterId == progress.playerId }
        if (playerShots.isNotEmpty()) {
            progress.playerShot = true
            stateChanges.log(
                DemoStage.COMBAT,
                "player shots",
                playerShots.joinToString { "${it.targetId}:${it.moduleId}:${it.volleyIndex}" },
                snapshot.tick,
            )
        }
        val target = snapshot.ships.firstOrNull { it.id == progress.targetId } ?: return
        if (target.hullHp < progress.baselineHullHp) progress.targetDamaged = true
        stateChanges.log(
            DemoStage.COMBAT,
            "target ${target.id} state",
            "hullHp=${target.hullHp} shieldReductionPercent=${target.shieldReductionPercent}%",
            snapshot.tick,
        )
    }

    private fun distanceSquared(first: RenderShip, second: RenderShip): Float {
        val dx = first.position.x - second.position.x
        val dy = first.position.y - second.position.y
        return dx * dx + dy * dy
    }

    private class CombatProgress(
        val playerId: String,
        val targetId: String,
        val baselineHullHp: Int,
    ) {
        var playerShot = false
        var targetDamaged = false
    }

    private fun RenderSnapshot.playerOrNull(): RenderShip? = ships.firstOrNull { it.player }

    private fun RenderSnapshot.corelibOrNull(): RenderActivitySummary? =
        interaction?.activities?.firstOrNull { it.activityId == CORELIB_ID }

    private fun fail(stage: DemoStage, message: String): Nothing {
        journal.error(stage, message, fields = mapOf("code" to "INVALID_STATE"))
        throw DemoException(stage, "[$stage] $message")
    }

    private companion object {
        const val EARTH_ID = "earth"
        const val EARTH_BAR_ID = "earth_bar"
        const val EARTH_MARKET_ID = "earth_market"
        const val CORELIB_ID = "corelib"
        const val MAX_COMBAT_TURNS = 90
        const val MAX_TRAVEL_TURNS = 120
        const val MAX_DIALOGUE_CHOICES = 30
        const val MAX_ACTIVITY_ACTIONS = 60
    }
}
