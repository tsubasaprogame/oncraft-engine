package org.oncraft.combat.model.ai

/** TD-80 Phase 1c diagnostic logger; tests may intercept [sink]. */
object ReputationDebugLog {
    @Volatile
    var sink: ((String) -> Unit)? = null

    fun enabled(): Boolean =
        System.getProperty("oncraft.debug.reputation", "false").toBoolean()

    fun log(line: String) {
        val destination = sink
        if (destination != null) destination(line) else println(line)
    }
}
