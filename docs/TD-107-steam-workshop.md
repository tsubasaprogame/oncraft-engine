# TD-107: Steam Workshop

> **Статус (ревизия 2026-10-18):** ФИЧА НА БУДУЩЕЕ — сознательно после релиза в Steam.

**Приоритет:** 🟣 (после релиза в Steam)
**Оценка:** 2-4 недели

## Суть

Интеграция с Steam Workshop для модов.

Пользователи публикуют и подписываются на моды прямо из игры.

## Решение

### SteamWorkshopService

```kotlin
/**
 * Сервис интеграции с Steam Workshop.
 * Публикация и подписка на контент.
 */
class SteamWorkshopService(
    private val steamAPI: SteamAPI,
    private val packageRegistry: PackageRegistry,
    private val contentDir: Path
) {
    /**
     * Опубликовать пакет в Workshop.
     * @return Steam ID публикации
     */
    fun publishToWorkshop(package: SessionPackage): Long {
        val zipPath = prepareZip(package)

        val result = steamAPI.workshop.publish(
            file = zipPath.toString(),
            previewFile = getPreviewImage(package).toString(),
            title = package.name,
            description = package.description,
            tags = listOf("mod", package.contentType.name.lowercase(), package.author)
        )

        if (result.success) {
            // Сохранить связь packageId → steamId
            saveWorkshopMapping(package.packageId, result.steamId)
        }

        return result.steamId
    }

    /**
     * Подписаться на публикацию из Workshop.
     * Автоматически скачивает и устанавливает.
     */
    fun subscribeFromWorkshop(steamId: Long): Boolean {
        val result = steamAPI.workshop.subscribe(steamId)

        if (result.success) {
            val packagePath = result.packagePath
            val installed = packageRegistry.install(packagePath)

            // Сохранить связь steamId → packageId
            saveWorkshopMapping(installed.packageId, steamId)
        }

        return result.success
    }

    /**
     * Получить список подписок пользователя.
     */
    fun getSubscriptions(): List<WorkshopSubscription> {
        return steamAPI.workshop.getSubscribedItems()
            .map { item ->
                WorkshopSubscription(
                    steamId = item.steamId,
                    packageId = loadWorkshopMapping(item.steamId),
                    title = item.title,
                    downloads = item.downloads,
                    lastUpdated = item.lastUpdated
                )
            }
    }

    /**
     * Удалить подписку.
     */
    fun unsubscribe(steamId: Long) {
        steamAPI.workshop.unsubscribe(steamId)
        val packageId = loadWorkshopMapping(steamId)
        packageId?.let { packageRegistry.uninstall(it) }
        removeWorkshopMapping(steamId)
    }

    /**
     * Синхронизация: обновить все подписки.
     * Вызывается при запуске игры.
     */
    fun syncSubscriptions() {
        val subscribed = steamAPI.workshop.getSubscribedItems()
        for (item in subscribed) {
            val packagePath = getPackagePath(item.steamId)
            if (packagePath != null && !isPackageInstalled(packagePath)) {
                installPackage(packagePath)
            }
        }
    }

    private fun prepareZip(package: SessionPackage): Path {
        val zipPath = contentDir.resolve("temp_${package.packageId}.zip")
        PackageExporter(contentDir, registry).saveToZip(package, zipPath)
        return zipPath
    }

    private fun saveWorkshopMapping(packageId: String, steamId: Long) {
        val mappingPath = contentDir.resolve("workshop_mapping.json")
        val mapping = loadWorkshopMappingFile()
        mapping[packageId] = steamId
        objectMapper.writeValue(mappingPath.toFile(), mapping)
    }

    private fun loadWorkshopMapping(steamId: Long): String? {
        val mapping = loadWorkshopMappingFile()
        return mapping.entries.find { it.value == steamId }?.key
    }

    private fun loadWorkshopMappingFile(): MutableMap<String, Long> {
        val path = contentDir.resolve("workshop_mapping.json")
        return if (path.exists()) {
            objectMapper.readValue(path.toFile(), Map::class.java) as MutableMap<String, Long>
        } else mutableMapOf()
    }
}

data class WorkshopSubscription(
    val steamId: Long,
    val packageId: String?,
    val title: String,
    val downloads: Int,
    val lastUpdated: Instant
)
```

### SteamWorkshopUI

```kotlin
/**
 * UI для работы с Workshop.
 * Список подписок, публикация, превью.
 */
data class SteamWorkshopScreen(
    val workshopService: SteamWorkshopService,
    val returnTo: Screen = Screen.Galaxy
) : Screen {
    var selectedTab: Tab = Tab.SUBSCRIBED
    var selectedPackage: WorkshopSubscription? = null

    enum class Tab {
        SUBSCRIBED,  // мои подписки
        BROWSE       // браузер модов
    }

    override fun render() {
        drawHeader("Steam Workshop")

        when (selectedTab) {
            Tab.SUBSCRIBED -> renderSubscribedList()
            Tab.BROWSE -> renderBrowseList()
        }

        drawFooter("ESC — назад")
    }

    private fun renderSubscribedList() {
        val subscriptions = workshopService.getSubscriptions()

        for ((i, sub) in subscriptions.withIndex()) {
            val isSelected = selectedPackage == sub
            val y = 100f + i * 50f

            drawButton(
                x = 50f, y = y,
                width = 600f, height = 40f,
                text = "${sub.title} (${sub.downloads} скачиваний)",
                selected = isSelected
            ) {
                selectedPackage = sub
            }

            if (isSelected) {
                drawButton(
                    x = 670f, y = y,
                    width = 100f, height = 40f,
                    text = "Удалить"
                ) {
                    workshopService.unsubscribe(sub.steamId)
                }
            }
        }
    }

    private fun renderBrowseList() {
        // Список популярных модов из Workshop
        val popular = workshopService.getPopularMods()

        for ((i, mod) in popular.withIndex()) {
            val y = 100f + i * 50f

            drawButton(
                x = 50f, y = y,
                width = 600f, height = 40f,
                text = "${mod.title} — ${mod.downloads} скачиваний",
                selected = selectedPackage == mod
            ) {
                selectedPackage = mod
            }

            if (selectedPackage == mod) {
                drawButton(
                    x = 670f, y = y,
                    width = 100f, height = 40f,
                    text = "Подписаться"
                ) {
                    workshopService.subscribeFromWorkshop(mod.steamId)
                }
            }
        }
    }

    override fun onKeyDown(key: Int) {
        when (key) {
            Keyboard.ESCAPE -> navigateTo(returnTo)
            Keyboard.TAB -> selectedTab = if (selectedTab == Tab.SUBSCRIBED) Tab.BROWSE else Tab.SUBSCRIBED
        }
    }
}
```

### SteamAPI (stub)

```kotlin
/**
 * Интерфейс Steam API.
 * Реализация зависит от steamworks4j или аналога.
 */
interface SteamAPI {
    val workshop: WorkshopAPI

    interface WorkshopAPI {
        /** Опубликовать контент. */
        fun publish(
            file: String,
            previewFile: String?,
            title: String,
            description: String,
            tags: List<String>
        ): PublishResult

        /** Подписаться. */
        fun subscribe(steamId: Long): SubscribeResult

        /** Получить подписки. */
        fun getSubscribedItems(): List<WorkshopItem>

        /** Удалить подписку. */
        fun unsubscribe(steamId: Long)

        /** Получить популярные моды. */
        fun getPopularMods(limit: Int = 20): List<WorkshopItem>
    }

    data class PublishResult(
        val success: Boolean,
        val steamId: Long = 0L
    )

    data class SubscribeResult(
        val success: Boolean,
        val packagePath: Path? = null
    )

    data class WorkshopItem(
        val steamId: Long,
        val title: String,
        val downloads: Int,
        val lastUpdated: Instant
    )
}
```

## Файлы

- `:workshop-model/src/.../SteamWorkshopService.kt`
- `:workshop-ui/src/.../SteamWorkshopScreen.kt`
- `:workshop-api/src/.../SteamAPI.kt`
- `docs/TD-107-steam-workshop.md`
