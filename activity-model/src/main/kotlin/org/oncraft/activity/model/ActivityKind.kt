package org.oncraft.activity.model

/**
 * TD-21: категория Activity. Отображается в TasksScreen как тег.
 */
enum class ActivityKind {
    STORY,   // Сюжет — основной сюжет
    LORE,    // История — раскрывает лор
    WORK,    // Работа — bounty, delivery, patrol
    EVENT,   // Событие — одноразовое, из мира
}
