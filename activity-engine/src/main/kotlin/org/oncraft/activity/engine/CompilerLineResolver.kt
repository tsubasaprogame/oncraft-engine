package org.oncraft.activity.engine

import org.oncraft.activity.model.Activity

/**
 * TD-22-compiler: одна реплика компилятора за квест.
 *
 * Детерминированный выбор по playerId.hashCode() — при reload та же реплика.
 * Показывается только в день 3 или 4.
 */
object CompilerLineResolver {

    fun resolve(activity: Activity, playerId: String, day: Int): String? {
        if (activity.compilerLines.isEmpty()) return null
        if (day !in 3..4) return null
        val size = activity.compilerLines.size
        val idx = ((playerId.hashCode() % size) + size) % size
        return activity.compilerLines[idx]
    }
}
