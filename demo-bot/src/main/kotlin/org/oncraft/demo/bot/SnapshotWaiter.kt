package org.oncraft.demo.bot

import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderSnapshot
import java.time.Duration

class SnapshotWaiter(
    private val transport: DemoTransport,
    private val journal: DemoJournal,
) {
    private val stateChanges = StateChangeLogger(journal)

    fun await(
        stage: DemoStage,
        description: String,
        timeout: Duration,
        predicate: (RenderSnapshot) -> Boolean,
    ): RenderSnapshot {
        require(!timeout.isNegative) { "timeout must not be negative" }
        val deadline = System.nanoTime() + timeout.toNanos()
        transport.protocolError()?.let { throw transportFailure(stage, description, it.code, it.message) }

        var afterSequence = 0L
        var lastHeartbeatTick: Long? = null
        transport.latestSnapshot()?.let { snapshot ->
            afterSequence = snapshot.sequence
            lastHeartbeatTick = snapshot.tick
            stateChanges.log(stage, description, snapshot.compactState(), snapshot.tick)
            if (predicate(snapshot)) return snapshot
        }

        while (true) {
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) throw stuck(stage, description)
            val snapshot = try {
                transport.awaitNextSnapshot(afterSequence, Duration.ofNanos(remaining))
            } catch (error: DemoTransportException) {
                if (error.code == "SNAPSHOT_TIMEOUT") throw stuck(stage, description)
                val detail = error.message.orEmpty().removePrefix("[${error.code}] ")
                throw transportFailure(stage, description, error.code, detail)
            }
            transport.protocolError()?.let { throw transportFailure(stage, description, it.code, it.message) }

            stateChanges.log(stage, description, snapshot.compactState(), snapshot.tick)
            val heartbeatBaseline = lastHeartbeatTick
            if (heartbeatBaseline == null) {
                lastHeartbeatTick = snapshot.tick
            } else if (journal.heartbeat(stage, description, heartbeatBaseline, snapshot.tick)) {
                lastHeartbeatTick = snapshot.tick
            }
            if (predicate(snapshot)) return snapshot
            afterSequence = maxOf(afterSequence, snapshot.sequence)
        }
    }

    private fun stuck(stage: DemoStage, description: String): DemoException {
        val message = "[$stage] STUCK while waiting for $description"
        journal.error(stage, message, fields = mapOf("code" to "STUCK", "description" to description))
        return DemoException(stage, message)
    }

    private fun transportFailure(
        stage: DemoStage,
        description: String,
        code: String,
        detail: String,
    ): DemoException {
        val message = "[$stage] Waiting for $description aborted: [$code] $detail"
        journal.error(
            stage,
            message,
            fields = mapOf("code" to code, "description" to description),
        )
        return DemoException(stage, message)
    }
}

internal fun RenderSnapshot.compactState(): String {
    val compactLocation = with(location) {
        "kind=$kind,system=$systemId,planet=$planetId,facility=$facilityId," +
            "facilities=${facilities.map { it.id }.sorted()},landable=${landableTargetIds.sorted()}," +
            "pending=${pendingLanding?.let { "${it.targetId}@${it.requestTick}" }}"
    }
    val compactShips = ships.sortedBy { it.id }.joinToString(prefix = "[", postfix = "]") {
        "${it.id}(player=${it.player},position=(${it.position.x},${it.position.y})," +
            "hull=${it.hullHp}/${it.maxHullHp},shield=${it.shieldHp}/${it.maxShieldHp})"
    }
    val compactCombat = combat?.let { current ->
        val targets = current.weaponTargets.sortedBy { it.slotIndex }.joinToString(prefix = "[", postfix = "]") {
            "${it.slotIndex}:${it.targetId}"
        }
        val shots = current.lastShots.joinToString(prefix = "[", postfix = "]") {
            "${it.shooterId}->${it.targetId}(damage=${it.damage},slot=${it.slotIndex}," +
                "volley=${it.volleyIndex},delay=${it.delayTicks})"
        }
        "turn=${current.turnNumber},shared=${current.sharedTargetId},targets=$targets,shots=$shots"
    }
    val compactInteraction = interaction?.let { current ->
        val dialogue = current.dialogue?.let { active ->
            val choices = active.choices.joinToString(prefix = "[", postfix = "]") {
                "${it.id}:${it.enabled}:${it.text}"
            }
            "${active.sessionId}/${active.dialogueId}(npc=${active.npcId},speaker=${active.speaker}," +
                "body=${active.body},terminal=${active.terminal},choices=$choices)"
        }
        val activities = current.activities.sortedBy { it.activityId }.joinToString(prefix = "[", postfix = "]") {
            val choices = it.choices.joinToString(prefix = "[", postfix = "]") { choice ->
                "${choice.id}:${choice.enabled}:${choice.text}"
            }
            "${it.activityId}(status=${it.status},ready=${it.readyToTurnIn},accept=${it.canAccept}," +
                "turnIn=${it.canTurnIn},step=${it.currentStepId},progress=${it.progress},choices=$choices)"
        }
        "credits=${current.credits},dialogue=$dialogue,activities=$activities," +
            "market=${current.market?.let { "offers(${it.offers.size})" }}"
    }
    return "system=$systemId phase=$worldPhase location=($compactLocation) ships=$compactShips " +
        "combat=($compactCombat) interaction=($compactInteraction)"
}
