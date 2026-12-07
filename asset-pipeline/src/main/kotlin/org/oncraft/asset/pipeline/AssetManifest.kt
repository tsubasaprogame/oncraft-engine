package org.oncraft.asset.pipeline

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonEnumDefaultValue
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Тип импортированного ассета. Значение попадает в манифест как имя enum.
 *
 * [UNKNOWN] — безопасный default для старых/ручных манифестов: неизвестное
 * значение не должно ронять загрузку всего кэша.
 */
enum class AssetType {
    TEXTURE,
    SOUND,
    MODEL,
    DATA,

    @JsonEnumDefaultValue
    UNKNOWN,
}

/**
 * Одна запись манифеста: связь исходника, importer'а и cooked-артефакта.
 *
 * Пути (`sourcePath`, `artifactPath`) хранятся относительными и с прямыми
 * слэшами, чтобы манифест был переносимым между машинами и ОС. `sourcePath`
 * относителен [AssetCache] source root, `artifactPath` — cooked root.
 *
 * @param id стабильный идентификатор ассета; по умолчанию — относительный путь
 *   исходника (например, `sprites/player.png`)
 * @param importerVersion версия importer'а; несовпадение инвалидирует кэш
 * @param sourceHash SHA-256 исходного файла в lowercase hex
 * @param dependencies id других ассетов, от которых зависит этот (порядок значим)
 */
data class AssetEntry @JsonCreator constructor(
    @JsonProperty("id")
    val id: String = "",

    @JsonProperty("type")
    val type: AssetType = AssetType.UNKNOWN,

    @JsonProperty("sourcePath")
    val sourcePath: String = "",

    @JsonProperty("importerId")
    val importerId: String = "",

    @JsonProperty("importerVersion")
    val importerVersion: Int = 0,

    @JsonProperty("sourceHash")
    val sourceHash: String = "",

    @JsonProperty("artifactPath")
    val artifactPath: String = "",

    @JsonProperty("dependencies")
    val dependencies: List<String> = emptyList(),
)

/**
 * Каталог импортированных ассетов. Список, а не map: порядок записей задаёт
 * детерминированный JSON, а поиск по id остаётся удобным через [find].
 */
data class AssetManifest @JsonCreator constructor(
    @JsonProperty("version")
    val version: Int = CURRENT_VERSION,

    @JsonProperty("assets")
    val assets: List<AssetEntry> = emptyList(),
) {
    /** Найти запись по id; `null`, если ассет ещё не импортирован. */
    fun find(id: String): AssetEntry? = assets.firstOrNull { it.id == id }

    /** Добавить запись или заменить существующую с тем же id. */
    fun upsert(entry: AssetEntry): AssetManifest {
        val index = assets.indexOfFirst { it.id == entry.id }
        if (index < 0) return copy(assets = assets + entry)
        return copy(
            assets = assets.toMutableList().also { it[index] = entry },
        )
    }

    /** Удалить запись по id; отсутствие записи не ошибка. */
    fun remove(id: String): AssetManifest =
        copy(assets = assets.filterNot { it.id == id })

    /** Детерминированный порядок для записи на диск и сравнения. */
    fun sorted(): AssetManifest =
        copy(assets = assets.sortedWith(compareBy({ it.id }, { it.sourcePath })))

    @get:JsonIgnore
    val ids: Set<String>
        get() = assets.mapTo(LinkedHashSet()) { it.id }

    companion object {
        const val CURRENT_VERSION: Int = 1
    }
}
