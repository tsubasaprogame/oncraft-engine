package org.oncraft.render.bridge

internal class LocationStateMachine {
    private val completions = mutableMapOf<String, PendingLanding?>()

    var pendingLanding: PendingLanding? = null
        private set

    var revision: Long = 0
        private set

    fun startLanding(targetId: String, requestTick: Long) {
        pendingLanding = PendingLanding(targetId, requestTick)
        revision++
    }

    fun reserveCompletion(commandId: String) {
        val requested = pendingLanding
        completions[commandId] = requested
        if (requested != null) {
            pendingLanding = null
            revision++
        }
    }

    fun takeCompletion(commandId: String): PendingLanding? = completions.remove(commandId)

    fun releaseCompletion(commandId: String) {
        completions -= commandId
    }
}
