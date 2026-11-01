# TD-98: UI-редактор (Object Editor)

> **Статус (ревизия 2026-10-18):** ФИЧА НА БУДУЩЕЕ — `ObjectEditor` — 0 вхождений; сознательно после анонса.

**Приоритет:** 🟡 (после анонса)
**Оценка:** 2-4 недели

## Суть

Форма для blueprints. Создать корабль, выбрать слоты, сохранить. Без JSON.

## Решение

### Архитектура

```
:ui-editor          — редактор рядом с :ui-desktop
:ui-editor-model    — модели редактора
:ui-editor-widgets  — виджеты редактора
```

### EditorScreen

```kotlin
/**
 * Экран редактора объектов.
 * Выбрать тип → создать/редактировать → сохранить.
 */
sealed interface EditorScreen {
    data class ShipEditor(
        val blueprint: ShipBlueprint? = null,
        val returnTo: Screen = EditorMain
    ) : EditorScreen

    data class ModuleEditor(
        val blueprint: ModuleBlueprint? = null,
        val returnTo: Screen = EditorMain
    ) : EditorScreen

    data class QuestEditor(
        val quest: Quest? = null,
        val returnTo: Screen = EditorMain
    ) : EditorScreen

    data object EditorMain : EditorScreen
}
```

### BlueprintEditor

```kotlin
/**
 * Универсальный редактор blueprint.
 * Форма с полями + валидация.
 */
class BlueprintEditor(
    private val currentBlueprint: Any?,
    private val onSave: (Any) -> Unit,
    private val onCancel: () -> Unit
) {
    /** Поля формы. */
    var fields: MutableMap<String, Any> = mutableMapOf()

    /** Валидация. */
    var errors: List<String> = emptyList()

    fun validate(): Boolean {
        errors = validateFields(currentBlueprint, fields)
        return errors.isEmpty()
    }

    fun save() {
        if (validate()) {
            onSave(fields)
        }
    }
}
```

### ShipEditorWidget

```kotlin
/**
 * Виджет редактора корабля.
 * Форма + визуальный предпросмотр слотов.
 */
class ShipEditorWidget(
    private val blueprint: ShipBlueprint?,
    private val onChange: (ShipBlueprint) -> Unit
) {
    /** Текущее состояние формы. */
    var name: String = blueprint?.name ?: ""
    var hullHp: Int = blueprint?.hullHp ?: 100
    var shieldHp: Int = blueprint?.shieldHp ?: 50
    var speed: Int = blueprint?.speed ?: 100
    var slots: MutableList<SlotConfig> = blueprint?.slots?.mapTo(mutableListOf()) {
        SlotConfig(
            type = it.type,
            moduleId = it.moduleId,
            locked = it.locked
        )
    } ?: mutableListOf()

    /** Сохранить изменения. */
    fun save(): ShipBlueprint {
        return ShipBlueprint(
            id = blueprint?.id ?: "ship_${UUID.randomUUID()}",
            name = name,
            hullHp = hullHp,
            shieldHp = shieldHp,
            speed = speed,
            slots = slots.map { it.toSlot() }
        )
    }
}

data class SlotConfig(
    val type: SlotType,
    val moduleId: String?,
    val locked: Boolean
) {
    fun toSlot(): Slot = Slot(
        type = type,
        moduleId = moduleId,
        locked = locked
    )
}
```

### ModulePicker

```kotlin
/**
 * Виджет выбора модуля в слот.
 * Список доступных модулей → фильтр по типу → выбор.
 */
class ModulePicker(
    private val availableModules: List<ModuleBlueprint>,
    private val slotType: SlotType
) {
    var selectedModule: ModuleBlueprint? = null
    var searchQuery: String = ""

    val filteredModules: List<ModuleBlueprint>
        get() = availableModules
            .filter { it.type == slotType }
            .filter { searchQuery.isBlank() || it.name.contains(searchQuery, ignoreCase = true) }
}
```

### EditorSaveService

```kotlin
/**
 * Сохранение blueprints из редактора.
 * JSON-файл в content/ или custom format.
 */
class EditorSaveService(
    private val contentDir: Path
) {
    fun saveBlueprint(blueprint: Any) {
        when (blueprint) {
            is ShipBlueprint -> saveShipBlueprint(blueprint)
            is ModuleBlueprint -> saveModuleBlueprint(blueprint)
            is Quest -> saveQuest(blueprint)
        }
    }

    private fun saveShipBlueprint(bp: ShipBlueprint) {
        val file = contentDir.resolve("ships/${bp.id}.json")
        file.parent?.toFile()?.mkdirs()
        file.writeText(objectMapper.writeValueAsString(bp))
    }

    private fun saveModuleBlueprint(bp: ModuleBlueprint) {
        val file = contentDir.resolve("modules/${bp.id}.json")
        file.parent?.toFile()?.mkdirs()
        file.writeText(objectMapper.writeValueAsString(bp))
    }

    private fun saveQuest(quest: Quest) {
        val file = contentDir.resolve("quests/${quest.id}.json")
        file.parent?.toFile()?.mkdirs()
        file.writeText(objectMapper.writeValueAsString(quest))
    }
}
```

## Файлы

- `:ui-editor/src/.../EditorScreen.kt`
- `:ui-editor/src/.../BlueprintEditor.kt`
- `:ui-editor/src/.../ShipEditorWidget.kt`
- `:ui-editor/src/.../ModulePicker.kt`
- `:ui-editor/src/.../EditorSaveService.kt`
- `docs/TD-98-ui-editor.md`
