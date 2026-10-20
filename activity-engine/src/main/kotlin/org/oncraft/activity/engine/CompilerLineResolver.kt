package org.oncraft.activity.engine

import org.oncraft.activity.model.Activity

/**
 * TD-226: голос компилятора — случайная фраза на каждый день.
 *
 * Было две проблемы:
 *  1. `if (day != 3) return null` — реплика появлялась ОДИН раз за партию.
 *  2. seed не включал `startedAtTick` — при одном `playerId` фраза была
 *     всегда одинаковой между партиями.
 *
 * Теперь: seed = playerId + startedAtTick + day. Внутри партии стабильно
 * (reload = та же шутка), между партиями — разное.
 */
object CompilerLineResolver {

    /** Со скольки дня компилятор вообще вступает. */
    private const val FIRST_DAY = 2

    fun resolve(
        activity: Activity,
        playerId: String,
        day: Int,
        startedAtTick: Long = 0L,
    ): String? {
        if (activity.compilerLines.isEmpty()) return null
        if (day < FIRST_DAY) return null
        val size = activity.compilerLines.size
        // startedAtTick меняется при каждом accept — новая партия = новая фраза.
        // Смешиваем через multiply+xor: простое сложение давало коллизии
        // (тики 100 и 500 при size=20 попадали в один индекс).
        var mix = playerId.hashCode().toLong()
        mix = mix * 0x9E3779B1L + startedAtTick
        mix = mix xor (mix ushr 33)
        mix *= -0x00AE502812AA7333L // 0xFF51AFD7ED558CCD как signed
        mix = mix xor (mix ushr 33)
        mix += day * 0x100000001B3L
        val idx = ((mix % size) + size) % size
        return activity.compilerLines[idx.toInt()]
    }
}
