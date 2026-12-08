package org.oncraft.asset.pipeline

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.databind.SerializationFeature
import java.nio.file.Files
import java.nio.file.Path

/** Метаданные, которые CLI кладёт в каждую запись пака. */
data class AssetPackSourceMetadata @JsonCreator constructor(
    @JsonProperty("importerId")
    val importerId: String = "",

    @JsonProperty("importerVersion")
    val importerVersion: Int = 0,

    @JsonProperty("sourceHash")
    val sourceHash: String = "",

    @JsonProperty("dependencies")
    val dependencies: List<String> = emptyList(),
)

/** Результат offline-кулинарии: пути, размеры и записи без чтения payload'ов. */
data class CookedAssetPack(
    val output: Path,
    val fileSize: Long,
    val fileSha256: String,
    val entries: List<AssetPackEntry>,
)

/**
 * Собирает пак из существующего [AssetManifest].
 *
 * Для каждой записи манифеста читается `artifactPath` относительно cooked
 * root. Тип манифеста переводится в [AssetPackKind], а importer/source hash
 * попадают в metadata. Cooker не ходит в сеть и не запускает importer'ы:
 * предполагается, что кэш уже прогрет.
 */
object AssetPackCooker {

    fun build(manifest: AssetManifest, cookedRoot: Path): List<AssetPackInput> {
        val root = cookedRoot.toAbsolutePath().normalize()
        return manifest.sorted().assets.map { entry ->
            if (entry.id.isBlank()) {
                throw AssetPackException("manifest entry with blank id cannot be packed")
            }
            val artifact = root.resolve(entry.artifactPath).normalize()
            if (!artifact.startsWith(root)) {
                throw AssetPackException(
                    "artifact for '${entry.id}' is outside cooked root: $artifact",
                )
            }
            if (!Files.isRegularFile(artifact)) {
                throw AssetPackException(
                    "artifact for '${entry.id}' does not exist: $artifact",
                )
            }
            val kind = when (entry.type) {
                AssetType.TEXTURE -> AssetPackKind.TEXTURE
                AssetType.MODEL -> AssetPackKind.MODEL
                AssetType.SOUND -> AssetPackKind.AUDIO
                AssetType.DATA -> AssetPackKind.RAW
                AssetType.UNKNOWN -> throw AssetPackException(
                    "cannot cook '${entry.id}': unknown asset type",
                )
            }
            val metadata = AssetPackSourceMetadata(
                importerId = entry.importerId,
                importerVersion = entry.importerVersion,
                sourceHash = entry.sourceHash,
                dependencies = entry.dependencies,
            )
            AssetPackInput(
                id = entry.id,
                kind = kind,
                bytes = Files.readAllBytes(artifact),
                sourcePath = entry.sourcePath.takeIf { it.isNotBlank() },
                metadata = AssetJson.mapper.writer()
                    .without(SerializationFeature.INDENT_OUTPUT)
                    .writeValueAsString(metadata),
            )
        }
    }

    fun build(manifestFile: Path, cookedRoot: Path): List<AssetPackInput> =
        build(AssetJson.read(manifestFile), cookedRoot)

    fun cook(manifestFile: Path, cookedRoot: Path, output: Path): CookedAssetPack {
        val inputs = build(manifestFile, cookedRoot)
        val writer = AssetPackWriter(inputs)
        val bytes = writer.toByteArray()
        val target = writer.write(output)
        val reader = AssetPackReader.fromBytes(bytes)
        try {
            return CookedAssetPack(
                output = target,
                fileSize = bytes.size.toLong(),
                fileSha256 = Sha256.hash(bytes),
                entries = reader.entries,
            )
        } finally {
            reader.close()
        }
    }
}
