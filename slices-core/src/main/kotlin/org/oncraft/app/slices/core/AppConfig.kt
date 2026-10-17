package org.oncraft.app.slices.core

import java.nio.file.Path
import java.nio.file.Paths

/**
 * TD-6c: AppConfig — конфигурация приложения.
 *
 * Путь к данным читается из System.getProperty("oncraft.xxx.dir").
 * Дефолты — относительные, для разработки.
 */
data class AppConfig(
    val baseDir: Path,
    val saveDir: Path,
    val gameSeed: Long,
    val systemsDir: Path,
) {
    companion object {
        fun default(): AppConfig {
            val saveDir = Paths.get(
                System.getProperty("oncraft.saves.dir") ?: "../saves"
            )
            val systemsDir = Paths.get(
                System.getProperty("oncraft.systems.dir") ?: "../content/systems"
            )
            return AppConfig(
                baseDir = Paths.get("."),
                saveDir = saveDir,
                gameSeed = System.currentTimeMillis(),
                systemsDir = systemsDir,
            )
        }

        /**
         * TD-6c: из args CLI/UI. args[0] — путь к quests-dir (опционально).
         * Если пусто — берётся из system property.
         */
        fun fromArgs(args: Array<String>): AppConfig {
            val baseDir = try {
                val argPath = args.getOrElse(0) { "" }
                if (argPath.isNotBlank()) Paths.get(argPath)
                else Paths.get(System.getProperty("oncraft.quests.dir") ?: "../quests")
            } catch (e: Exception) {
                Paths.get("../quests")
            }
            val saveDir = Paths.get(
                System.getProperty("oncraft.saves.dir") ?: "../saves"
            )
            val systemsDir = Paths.get(
                System.getProperty("oncraft.systems.dir") ?: "../content/systems"
            )
            return AppConfig(
                baseDir = baseDir,
                saveDir = saveDir,
                gameSeed = System.currentTimeMillis(),
                systemsDir = systemsDir,
            )
        }
    }
}
