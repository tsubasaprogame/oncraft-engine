# TD-99: Trigger Editor (визуальный)

> **Статус (ревизия 2026-10-18):** ФИЧА НА БУДУЩЕЕ — `TriggerNode` — 0 вхождений; сознательно после анонса.

**Приоритет:** 🟡 (после анонса)
**Оценка:** 1-3 месяца

## Суть

Визуальный ECA. Событие → Условие → Действие. Без JSON.

Порог входа падает в разы.

## Решение

### TriggerNode

```kotlin
/**
 * Узел триггера — ECA (Event-Condition-Action).
 * Визуальный граф в редакторе.
 */
sealed interface TriggerNode {
    /** Узел события. */
    data class EventNode(
        val nodeId: String,
        val eventType: String,
        val eventFilters: Map<String, String> = emptyMap()
    ) : TriggerNode

    /** Узел условия. */
    data class ConditionNode(
        val nodeId: String,
        val conditionType: String,
        val params: Map<String, Any> = emptyMap()
    ) : TriggerNode

    /** Узел действия. */
    data class ActionNode(
        val nodeId: String,
        val actionType: String,
        val params: Map<String, Any> = emptyMap()
    ) : TriggerNode
}
```

### TriggerGraph

```kotlin
/**
 * Граф триггеров.
 * EventNode → ConditionNode → ActionNode.
 * Визуальное представление в редакторе.
 */
data class TriggerGraph(
    val graphId: String,
    val name: String,
    val nodes: Map<String, TriggerNode> = emptyMap(),
    val edges: List<TriggerEdge> = emptyList(),
    val isActive: Boolean = true
) {
    /**
     * Запустить граф.
     * Проверить все EventNode на соответствие событиям.
     */
    fun onEvent(event: GameEvent): List<TriggerAction> {
        if (!isActive) return emptyList()

        val matchingEvents = nodes.values
            .filterIsInstance<TriggerNode.EventNode>()
            .filter { it.matches(event) }

        return matchingEvents.flatMap { eventNode ->
            // Найти condition nodes
            val conditions = edges
                .filter { it.from == eventNode.nodeId }
                .mapNotNull { edge -> nodes[edge.to] }
                .filterIsInstance<TriggerNode.ConditionNode>()

            // Проверить условия
            val conditionsMet = conditions.all { it.evaluate(event) }

            if (conditionsMet) {
                // Найти action nodes
                edges
                    .filter { it.from in conditions.map { it.nodeId } }
                    .mapNotNull { edge -> nodes[edge.to] }
                    .filterIsInstance<TriggerNode.ActionNode>()
                    .map { it.toAction() }
            } else emptyList()
        }
    }

    private fun TriggerNode.EventNode.matches(event: GameEvent): Boolean {
        return event::class.simpleName == eventType &&
            eventFilters.all { (key, value) ->
                getEventField(event, key) == value
            }
    }

    private fun TriggerNode.ConditionNode.evaluate(event: GameEvent): Boolean {
        return when (conditionType) {
            "ReputationCheck" -> evaluateReputation(event)
            "LocationCheck" -> evaluateLocation(event)
            "ItemCountCheck" -> evaluateItemCount(event)
            else -> true
        }
    }
}

data class TriggerEdge(
    val from: String,
    val to: String,
    val condition: String? = null  // label on edge
)
```

### TriggerEditorWidget

```kotlin
/**
 * Виджет визуального редактора триггеров.
 * Drag & drop nodes, connect with edges.
 */
class TriggerEditorWidget(
    private var graph: TriggerGraph = TriggerGraph(
        graphId = "new_graph",
        name = "New Trigger"
    )
) {
    /** Добавить узел. */
    fun addNode(node: TriggerNode) {
        graph = graph.copy(
            nodes = graph.nodes + (node.nodeId to node)
        )
    }

    /** Удалить узел. */
    fun removeNode(nodeId: String) {
        graph = graph.copy(
            nodes = graph.nodes - nodeId,
            edges = graph.edges.filter { it.from != nodeId && it.to != nodeId }
        )
    }

    /** Соединить узлы. */
    fun connect(fromId: String, toId: String) {
        graph = graph.copy(
            edges = graph.edges + TriggerEdge(fromId, toId)
        )
    }

    /** Экспорт в JSON. */
    fun export(): String = objectMapper.writeValueAsString(graph)

    /** Импорт из JSON. */
    fun import(json: String) {
        graph = objectMapper.readValue(json, TriggerGraph::class.java)
    }
}
```

### TriggerEngine

```kotlin
/**
 * Движок триггеров.
 * Запускает графы при событиях.
 */
class TriggerEngine(
    private val graphs: Map<String, TriggerGraph> = emptyMap()
) {
    /**
     * Обработать событие.
     * Запустить все активные графы.
     */
    fun onEvent(event: GameEvent): List<TriggerAction> {
        val actions = mutableListOf<TriggerAction>()
        for (graph in graphs.values) {
            actions.addAll(graph.onEvent(event))
        }
        return actions
    }

    /** Выполнить действие. */
    fun execute(action: TriggerAction, context: TriggerContext) {
        when (action) {
            is TriggerAction.GiveCredits -> context.player.addCredits(action.amount)
            is TriggerAction.StartQuest -> context.questEngine.startQuest(action.questId)
            is TriggerAction.SpawnShip -> context.world.spawnShip(action.shipId, action.position)
            is TriggerAction.SetFlag -> context.player.setFlag(action.flag, action.value)
        }
    }
}

sealed interface TriggerAction {
    data class GiveCredits(val amount: Int) : TriggerAction
    data class StartQuest(val questId: String) : TriggerAction
    data class SpawnShip(val shipId: String, val position: Coordinates) : TriggerAction
    data class SetFlag(val flag: String, val value: Boolean) : TriggerAction
}
```

## Файлы

- `:trigger-model/src/.../TriggerNode.kt`
- `:trigger-model/src/.../TriggerGraph.kt`
- `:trigger-editor/src/.../TriggerEditorWidget.kt`
- `:trigger-engine/src/.../TriggerEngine.kt`
- `docs/TD-99-trigger-editor.md`
