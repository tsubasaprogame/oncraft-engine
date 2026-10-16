package org.oncraft.activity.engine

import org.oncraft.activity.model.Activity

/**
 * TD-22-compiler: одна реплика компилятора за квест.
 *
 * Seed = playerId.hashCode() * 31 + startedAtTick.
 * startedAtTick меняется при каждом accept → разная реплика между партиями.
 * Внутри одной партии — стабильно (reload save = та же шутка).
 * Показывается только в день 3 — один раз за партию.
 */
object CompilerLineResolver {

    fun resolve(
        activity: Activity,
        playerId: String,
        day: Int,
        startedAtTick: Long = 0L,
    ): String? {
        if (activity.compilerLines.isEmpty()) return null
        if (day != 3) return null
        val size = activity.compilerLines.size
        val seed = playerId.hashCode().toLong() * 31 + startedAtTick
        val idx = ((seed % size) + size) % size
        return activity.compilerLines[idx.toInt()]
    }
}
