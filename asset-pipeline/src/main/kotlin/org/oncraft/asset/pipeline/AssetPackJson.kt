package org.oncraft.asset.pipeline

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories

/**
 * JSON-описание уже собранного пака: удобно для ревью, тестов и сверки
 * Kotlin/Rust без чтения бинарника.
 *
 * Поле `metadata` остаётся строкой — в паке это произвольные UTF-8 байты,
 * обычно JSON-объект с importer'ом и source hash.
 */
data class AssetPackDescriptionEntry @JsonCreator constructor(
    @JsonProperty("id")
    val id: String = "",

    @JsonProperty("kind")
    val kind: AssetPackKind = AssetPackKind.RAW,

    @JsonProperty("byteLength")
    val byteLength: Long = 0,

    @JsonProperty("sha256")
    val sha256: String = "",

    @JsonProperty("sourcePath")
    val sourcePath: String? = null,

    @JsonProperty("metadata")
    val metadata: String? = null,

    @JsonProperty("payloadOffset")
    val payloadOffset: Long = 0,
)

data class AssetPackDescription @JsonCreator constructor(
    @JsonProperty("format")
    val format: String = AssetPackFormat.MAGIC,

    @JsonProperty("version")
    val version: Int = AssetPackFormat.VERSION,

    @JsonProperty("fileSize")
    val fileSize: Long = 0,

    @JsonProperty("fileSha256")
    val fileSha256: String = "",

    @JsonProperty("entries")
    val entries: List<AssetPackDescriptionEntry> = emptyList(),
) {
    companion object {
        fun from(reader: AssetPackReader, fileSha256: String): AssetPackDescription =
            AssetPackDescription(
                fileSize = reader.fileSize,
                fileSha256 = fileSha256,
                entries = reader.entries.map { entry ->
                    AssetPackDescriptionEntry(
                        id = entry.id,
                        kind = entry.kind,
                        byteLength = entry.byteLength,
                        sha256 = entry.sha256,
                        sourcePath = entry.sourcePath,
                        metadata = entry.metadata,
                        payloadOffset = entry.payloadOffset,
                    )
                },
            )
    }
}

object AssetPackJson {

    fun toJson(description: AssetPackDescription): String =
        AssetJson.mapper.writeValueAsString(description) + "\n"

    fun fromJson(json: String): AssetPackDescription =
        AssetJson.mapper.readValue(json, AssetPackDescription::class.java)

    fun write(path: Path, description: AssetPackDescription) {
        val target = path.toAbsolutePath().normalize()
        target.parent?.createDirectories()
        val json = toJson(description)
        val tmp = Files.createTempFile(target.parent, ".asset-pack-", ".json.tmp")
        try {
            Files.writeString(tmp, json, StandardCharsets.UTF_8)
            moveReplacing(tmp, target)
        } finally {
            Files.deleteIfExists(tmp)
        }
    }
}
