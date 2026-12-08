package org.oncraft.asset.pipeline

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.module.kotlin.KotlinModule
import com.fasterxml.jackson.module.kotlin.readValue
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories

/**
 * JSON-контракт манифеста.
 *
 * Mapper намеренно терпим к лишним полям (`FAIL_ON_UNKNOWN_PROPERTIES = false`),
 * как и остальные JSON-загрузчики проекта. Неизвестный [AssetType] превращается
 * в [AssetType.UNKNOWN] вместо падения.
 */
object AssetJson {

    val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        .configure(DeserializationFeature.READ_UNKNOWN_ENUM_VALUES_USING_DEFAULT_VALUE, true)
        .configure(SerializationFeature.INDENT_OUTPUT, true)
        .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)

    /** Канонический JSON: записи отсортированы по id, в конце перевод строки. */
    fun toJson(manifest: AssetManifest): String =
        mapper.writeValueAsString(manifest.sorted()) + "\n"

    fun fromJson(json: String): AssetManifest = mapper.readValue(json)

    fun read(path: Path): AssetManifest = mapper.readValue(path.toFile())

    /** Прочитать манифест или вернуть пустой, если файла ещё нет. */
    fun readOrEmpty(path: Path): AssetManifest =
        if (Files.isRegularFile(path)) read(path) else AssetManifest()

    /**
     * Записать манифест, только если канонический JSON изменился.
     *
     * @return `true`, если файл был перезаписан
     */
    fun writeIfChanged(path: Path, manifest: AssetManifest): Boolean {
        val target = path.toAbsolutePath().normalize()
        val json = toJson(manifest)
        if (Files.isRegularFile(target) && Files.readString(target) == json) return false

        target.parent?.createDirectories()
        val tmp = Files.createTempFile(target.parent, ".manifest-", ".tmp")
        try {
            Files.writeString(tmp, json, StandardCharsets.UTF_8)
            moveReplacing(tmp, target)
        } finally {
            Files.deleteIfExists(tmp)
        }
        return true
    }
}
