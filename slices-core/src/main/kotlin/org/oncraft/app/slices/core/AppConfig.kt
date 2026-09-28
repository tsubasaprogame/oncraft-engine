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
                System.getProperty("oncraft.saves.dir") ?: "saves"
            )
            val systemsDir = Paths.get(
                System.getProperty("oncraft.systems.dir") ?: "content/systems"
            )
            return AppConfig(
                baseDir = Paths.get("."),
                saveDir = saveDir,
                gameSeed = System.currentTimeMillis(),
                systemsDir = systemsDir,
            )
        }
    }
}
