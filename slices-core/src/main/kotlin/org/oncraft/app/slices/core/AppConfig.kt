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
    /**
     * Сколько NPC создавать в **каждом** ангаре при первом заходе в систему.
     *
     * Почему не константа: плотность населения — параметр баланса, а не логика.
     * Владелец должен менять её без пересборки: `-Doncraft.npcPerHangar=6`.
     *
     * Почему дефолт именно 6: в шести системах контента 37 заведений, из них
     * антаров (SPACEPORT) — около 8 на систему у крупных и 3 у мелких.
     * Цель — примерно 50 NPC на систему: 50 / 8 ≈ 6.
     * Формула важнее числа: при росте контента плотность останется той же.
     */
    val npcPerHangar: Int = DEFAULT_NPC_PER_HANGAR,
) {
    companion object {
        /** Дефолтная плотность населения: ~50 NPC на крупную систему. */
        const val DEFAULT_NPC_PER_HANGAR: Int = 6

        /**
         * Сид мира.
         *
         * Порядок поиска: `-Doncraft.gameSeed` (или исторический
         * `-Doncraft.seed`), переменная окружения `ONCRAFT_GAME_SEED`,
         * затем переданный fallback.
         *
         * Почему не всегда часы: сеть и реплей требуют одного мира на
         * сервере и клиенте. Сид из часов там означает два разных мира
         * при одинаковом логе команд.
         */
        fun readGameSeed(fallback: () -> Long = System::currentTimeMillis): Long {
            val raw = System.getProperty("oncraft.gameSeed")
                ?: System.getProperty("oncraft.seed")
                ?: System.getenv("ONCRAFT_GAME_SEED")
            return raw?.trim()?.toLongOrNull() ?: fallback()
        }

        /**
         * Читает `-Doncraft.npcPerHangar`, с защитой от мусора.
         *
         * Некорректное или неположительное значение игнорируется: пустой
         * космос хуже, чем дефолт, а `0` тихо выключил бы всех NPC.
         */
        fun readNpcPerHangar(): Int {
            val raw = System.getProperty("oncraft.npcPerHangar") ?: return DEFAULT_NPC_PER_HANGAR
            val parsed = raw.trim().toIntOrNull() ?: return DEFAULT_NPC_PER_HANGAR
            return if (parsed > 0) parsed else DEFAULT_NPC_PER_HANGAR
        }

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
                gameSeed = readGameSeed(),
                systemsDir = systemsDir,
                npcPerHangar = readNpcPerHangar(),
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
                gameSeed = readGameSeed(),
                systemsDir = systemsDir,
                npcPerHangar = readNpcPerHangar(),
            )
        }
    }
}
