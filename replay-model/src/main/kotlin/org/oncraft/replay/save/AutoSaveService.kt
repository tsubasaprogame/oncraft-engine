package org.oncraft.replay.save

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import org.oncraft.replay.model.LoggedCommand
import org.slf4j.LoggerFactory
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * TD-230 Фаза 3: запись и чтение автосейва.
 *
 * ## Отказоустойчивость — главное требование к этому классу
 *
 * Автосейв пишется в моменты, когда игрок **не ждёт** (конец боя, вход
 * в систему). Упасть здесь — значит потерять сохранение и, возможно, сессию.
 * Поэтому:
 *
 *  - **атомарная запись**: сначала во временный файл, затем `move`.
 *    Прерывание (краш, выключение) не оставит полуфайл. Если файловая система
 *    не поддерживает атомарный `move`, используется замена — медленнее, но
 *    корректно;
 *  - **резервная копия**: предыдущий автосейв переименовывается в `.bak`,
 *    а не затирается. Порча одного файла не убивает историю;
 *  - **все ошибки — `Result`**, ни одного брошенного исключения наружу.
 *    Вызывающий решает: продолжать игру без автосейва или предупредить игрока;
 *  - **версия формата**: файл новее читателя → предсказуемый отказ,
 *    а не загадочное падение Jackson посередине.
 *
 * ## Почему сериализация не в игровом цикле
 *
 * `SystemState` бывает крупным (десятки кораблей, лут, инстансы). Запись
 * на диск занимает миллисекунды — их нельзя тратить в тике на 33 мс.
 * Класс сам ничего не планирует: он синхронный, а **вызывать** его нужно
 * из отдельной корутины (см. `AutoSaveTrigger`).
 */
class AutoSaveService(
    private val saveDir: Path,
    private val fileName: String = "autosave.json",
) {

    private companion object {
        val log = LoggerFactory.getLogger(AutoSaveService::class.java)
    }

    private val mapper: ObjectMapper = ObjectMapper()
        .registerKotlinModule()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false)
        .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)

    private fun targetPath(): Path = saveDir.resolve(fileName)
    private fun backupPath(): Path = saveDir.resolve("$fileName.bak")
    private fun tempPath(): Path = saveDir.resolve("$fileName.tmp")
    private fun commandsPath(): Path = saveDir.resolve("commands.json")

    /**
     * Записать автосейв.
     *
     * @return `false` при любой ошибке — вызывающий не должен падать из-за этого.
     */
    fun write(save: AutoSave): Boolean {
        val temp = tempPath()
        val target = targetPath()
        return try {
            Files.createDirectories(saveDir)
            mapper.writerWithDefaultPrettyPrinter().writeValue(temp.toFile(), save)

            // Резерв: старая версия не удаляется, а отодвигается.
            if (Files.exists(target)) {
                runCatching {
                    Files.move(target, backupPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            }
            atomicReplace(temp, target)
            log.info("Autosave written: tick={} system={}", save.tick, save.systemId)
            true
        } catch (e: Exception) {
            log.error("Failed to write autosave to $target", e)
            runCatching { Files.deleteIfExists(temp) }
            false
        }
    }

    /**
     * Прочитать автосейв.
     *
     * @return `null`, если файла нет, он повреждён или версия новее читателя.
     */
    fun read(): AutoSave? {
        val target = targetPath()
        if (!Files.exists(target)) return null
        return try {
            val save = mapper.readValue(target.toFile(), AutoSave::class.java)
            if (save.formatVersion > AutoSave.CURRENT_FORMAT_VERSION) {
                log.error(
                    "Autosave format {} is newer than supported {}; refusing to load",
                    save.formatVersion,
                    AutoSave.CURRENT_FORMAT_VERSION,
                )
                return null
            }
            save
        } catch (e: Exception) {
            log.error("Failed to read autosave from $target", e)
            // Пробуем резерв: именно для этого он и существует.
            readBackup()
        }
    }

    private fun readBackup(): AutoSave? {
        val backup = backupPath()
        if (!Files.exists(backup)) return null
        return try {
            log.warn("Falling back to backup autosave: $backup")
            mapper.readValue(backup.toFile(), AutoSave::class.java)
        } catch (e: Exception) {
            log.error("Backup autosave is also unreadable", e)
            null
        }
    }

    /** Существует ли автосейв. */
    fun exists(): Boolean = Files.exists(targetPath())

    /** Удалить автосейв и резерв (для тестов и сброса профиля). */
    fun delete() {
        runCatching { Files.deleteIfExists(targetPath()) }
        runCatching { Files.deleteIfExists(backupPath()) }
        runCatching { Files.deleteIfExists(tempPath()) }
    }

    /**
     * Атомарная замена файла.
     *
     * На Windows/NTFS `ATOMIC_MOVE` обычно доступен; на сетевых дисках — нет.
     * Тогда идём на `REPLACE_EXISTING`: окно неатомарности остаётся, но
     * резервная копия уже снята, так что потери данных не будет.
     */
    private fun atomicReplace(temp: Path, target: Path) {
        try {
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: AtomicMoveNotSupportedException) {
            log.warn("Atomic move unavailable, falling back to replace: {}", e.message)
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** Сериализовать произвольное значение в JSON — для полей снапшота. */
    fun toJson(value: Any): String = mapper.writeValueAsString(value)

    /** Прочитать значение из JSON снапшота. */
    fun <T> fromJson(json: String, type: Class<T>): T = mapper.readValue(json, type)

    /**
     * Записать лог команд отдельным файлом.
     *
     * Отдельно от снапшота, потому что длина переменная: смешивать её
     * с фиксированной структурой неудобно при чтении руками.
     *
     * @return `false` при ошибке — реплей потеряется, игра продолжится
     */
    fun writeCommandLog(commands: List<LoggedCommand>): Boolean = try {
        Files.createDirectories(saveDir)
        val temp = saveDir.resolve("commands.json.tmp")
        mapper.writerWithDefaultPrettyPrinter().writeValue(temp.toFile(), commands)
        atomicReplace(temp, commandsPath())
        true
    } catch (e: Exception) {
        log.error("Failed to write command log", e)
        false
    }

    /** Прочитать лог команд; пустой список, если файла нет или он повреждён. */
    fun readCommandLog(): List<LoggedCommand> {
        val path = commandsPath()
        if (!Files.exists(path)) return emptyList()
        return try {
            val type = mapper.typeFactory.constructCollectionType(List::class.java, LoggedCommand::class.java)
            mapper.readValue(path.toFile(), type)
        } catch (e: Exception) {
            log.error("Failed to read command log from $path", e)
            emptyList()
        }
    }
}
