package org.oncraft.activity.model

/**
 * TD-21: реестр Activity. Заполняется при bootstrap.
 * Stateless после загрузки. Регистр — не владелец состояния игрока.
 */
class ActivityRegistry(
    private val activities: MutableMap<String, Activity> = mutableMapOf()
) {
    fun register(activity: Activity) {
        activities[activity.id] = activity
    }

    fun get(id: String): Activity? = activities[id]

    fun all(): List<Activity> = activities.values.toList()

    fun ids(): Set<String> = activities.keys.toSet()

    fun size(): Int = activities.size

    fun clear() { activities.clear() }

    /**
     * TD-21: resolve по id + version. Пока version всегда 1.
     * Поле заложено для будущего пиннинга версий.
     */
    fun resolve(id: String, version: Int = 1): Activity? {
        // MVP: version игнорируется, всегда latest.
        // Позже: хранить версии и находить по (id, version).
        return activities[id]
    }
}
