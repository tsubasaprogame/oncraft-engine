# TD-100: Шаринг сессий

> **Статус (ревизия 2026-10-18):** ФИЧА НА БУДУЩЕЕ — `SessionPackage` — 0 вхождений; сознательно после анонса.

**Приоритет:** 🟡 (после анонса)
**Оценка:** 2-4 недели

## Суть

Экспорт пакета. Импорт. Хостинг. Workshop.

Контент распространяется. Без этого — мёртвая платформа.

## Решение

### SessionPackage

```kotlin
/**
 * Пакет контента для шаринга.
 * ZIP-архив с manifest.json + content files.
 */
data class SessionPackage(
    val packageId: String,
    val name: String,
    val description: String,
    val author: String,
    val version: String,
    val contentType: PackageType,
    val files: Map<String, ByteArray>,  // path → content
    val manifest: PackageManifest
) {
    enum class PackageType {
        QUEST,       // квест/кампания
        SYSTEM,      // звёздная система
        SHIP,        // корабль
        MODULE,      // модуль
        MOD,         // мод (несколько типов)
        CAMPAIGN     // кампания
    }
}

data class PackageManifest(
    val formatVersion: Int = 1,
    val gameVersion: String,
    val dependencies: List<String> = emptyList(),
    val requiresFactions: List<String> = emptyList(),
    val requiresSystems: List<String> = emptyList()
)
```

### PackageExporter

```kotlin
/**
 * Экспорт сессии в пакет.
 */
class PackageExporter(
    private val contentDir: Path,
    private val registry: ContentRegistry
) {
    /**
     * Экспортировать контент в пакет.
     * @param contentIds ID экспортируемого контента
     * @param type тип пакета
     */
    fun export(
        contentIds: List<String>,
        type: SessionPackage.PackageType,
        name: String,
        description: String,
        author: String
    ): SessionPackage {
        val files = mutableMapOf<String, ByteArray>()
        val requiresFactions = mutableListOf<String>()
        val requiresSystems = mutableListOf<String>()

        for (id in contentIds) {
            when (type) {
                SessionPackage.PackageType.QUEST -> {
                    val quest = registry.quest.get(id)
                    files["quests/${id}.json"] = objectMapper.writeValueAsString(quest).toByteArray()
                }
                SessionPackage.PackageType.SYSTEM -> {
                    val system = registry.system.get(id)
                    files["systems/${id}.json"] = objectMapper.writeValueAsString(system).toByteArray()
                    requiresSystems.addAll(system.planets.map { it.id })
                }
                SessionPackage.PackageType.SHIP -> {
                    val ship = registry.ship.get(id)
                    files["ships/${id}.json"] = objectMapper.writeValueAsString(ship).toByteArray()
                }
                SessionPackage.PackageType.MOD -> {
                    // Экспортировать все изменённые файлы
                    exportModifiedFiles(files)
                }
            }
        }

        val manifest = PackageManifest(
            gameVersion = GameVersion.current,
            requiresFactions = requiresFactions.distinct(),
            requiresSystems = requiresSystems.distinct()
        )

        return SessionPackage(
            packageId = "pkg_${UUID.randomUUID()}",
            name = name,
            description = description,
            author = author,
            version = "1.0.0",
            contentType = type,
            files = files,
            manifest = manifest
        )
    }

    private fun exportModifiedFiles(files: MutableMap<String, ByteArray>) {
        // Найти все изменённые файлы в content/
        for (file in contentDir.walk()) {
            if (file.isFile && file.extension == "json") {
                files[file.path] = file.readBytes()
            }
        }
    }

    /** Сохранить пакет в ZIP. */
    fun saveToZip(package: SessionPackage, outputPath: Path) {
        ZipOutputStream(outputPath).use { zip ->
            // Добавить manifest
            zip.putEntry("manifest.json", objectMapper.writeValueAsString(package.manifest).toByteArray())

            // Добавить файлы
            for ((path, content) in package.files) {
                zip.putEntry(path, content)
            }
        }
    }
}
```

### PackageImporter

```kotlin
/**
 * Импорт пакета контента.
 */
class PackageImporter(
    private val contentDir: Path,
    private val registry: ContentRegistry
) {
    /**
     * Импортировать пакет.
     * @return список ID импортированного контента
     */
    fun importFromZip(inputPath: Path): List<String> {
        val importedIds = mutableListOf<String>()

        ZipInputStream(inputPath).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (entry.name == "manifest.json") {
                    // Проверить manifest
                    val manifest = objectMapper.readValue(zip.readBytes(), PackageManifest::class.java)
                    if (!checkCompatibility(manifest)) {
                        throw PackageIncompatibleException(manifest)
                    }
                } else if (entry.name.startsWith("quests/")) {
                    val id = entry.name.removePrefix("quests/").removeSuffix(".json")
                    val content = zip.readBytes().decodeToString()
                    val quest = objectMapper.readValue(content, Quest::class.java)
                    registry.quest.save(id, quest)
                    importedIds.add(id)
                } else if (entry.name.startsWith("systems/")) {
                    val id = entry.name.removePrefix("systems/").removeSuffix(".json")
                    val content = zip.readBytes().decodeToString()
                    val system = objectMapper.readValue(content, StarSystem::class.java)
                    registry.system.save(id, system)
                    importedIds.add(id)
                } else if (entry.name.startsWith("ships/")) {
                    val id = entry.name.removePrefix("ships/").removeSuffix(".json")
                    val content = zip.readBytes().decodeToString()
                    val ship = objectMapper.readValue(content, ShipBlueprint::class.java)
                    registry.ship.save(id, ship)
                    importedIds.add(id)
                }
                entry = zip.nextEntry
            }
        }

        return importedIds
    }

    private fun checkCompatibility(manifest: PackageManifest): Boolean {
        // Проверить version compatibility
        return GameVersion.isCompatible(manifest.gameVersion, GameVersion.current)
    }
}
```

### PackageRegistry

```kotlin
/**
 * Реестр установленных пакетов.
 * Управление модами, DLC, пользовательским контентом.
 */
class PackageRegistry(
    private val packagesDir: Path
) {
    /** Установленные пакеты. */
    val installedPackages: List<InstalledPackage>
        get() = packagesDir.listFiles { it.extension == "pkg" }
            ?.mapNotNull { parsePackage(it) }
            ?: emptyList()

    /** Установить пакет. */
    fun install(packagePath: Path): InstalledPackage {
        val pkg = readPackage(packagePath)
        val installDir = packagesDir.resolve(pkg.packageId)
        installDir.toFile().mkdirs()

        // Сохранить файлы
        for ((path, content) in pkg.files) {
            val file = installDir.resolve(path)
            file.parent.toFile().mkdirs()
            file.writeBytes(content)
        }

        return InstalledPackage(
            packageId = pkg.packageId,
            name = pkg.name,
            version = pkg.version,
            installedAt = Instant.now()
        )
    }

    /** Удалить пакет. */
    fun uninstall(packageId: String) {
        packagesDir.resolve(packageId).toFile().deleteRecursively()
    }

    private fun parsePackage(file: File): InstalledPackage? {
        val manifestFile = file.resolve("manifest.json")
        if (!manifestFile.exists()) return null
        val manifest = objectMapper.readValue(manifestFile.readText(), PackageManifest::class.java)
        return InstalledPackage(
            packageId = file.name,
            name = file.name,
            version = manifest.gameVersion,
            installedAt = file.lastModifiedTime().toInstant()
        )
    }
}

data class InstalledPackage(
    val packageId: String,
    val name: String,
    val version: String,
    val installedAt: Instant
)
```

## Файлы

- `:sharing-model/src/.../SessionPackage.kt`
- `:sharing-model/src/.../PackageManifest.kt`
- `:sharing-engine/src/.../PackageExporter.kt`
- `:sharing-engine/src/.../PackageImporter.kt`
- `:sharing-engine/src/.../PackageRegistry.kt`
- `docs/TD-100-sharing.md`
