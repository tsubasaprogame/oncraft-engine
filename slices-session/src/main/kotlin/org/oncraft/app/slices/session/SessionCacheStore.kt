package org.oncraft.app.slices.session

import org.oncraft.app.system.SystemSession

/**
 * TD-6c-session-cache: владелец cache систем.
 *
 * Не data class — потому что мутабельный. Владение — явное:
 * SessionSlices держит SessionCacheStore, store держит Map.
 *
 * Инкапсулирует: get/put/clear. Не отдаёт mutable map наружу.
 */
class SessionCacheStore {
    private val cache = mutableMapOf<String, SystemSession>()

    fun get(systemId: String): SystemSession? = cache[systemId]

    /**
     * Все загруженные сессии — снимок, не живая коллекция.
     *
     * Нужен там, где система не известна заранее: например автосейв
     * при посадке на планету, где `Screen` не несёт `systemId`.
     */
    fun all(): List<SystemSession> = cache.values.toList()

    fun put(systemId: String, session: SystemSession) {
        cache[systemId] = session
    }

    fun getOrCreate(
        systemId: String,
        factory: () -> SystemSession,
    ): SystemSession {
        cache[systemId]?.let { return it }
        val created = factory()
        cache[systemId] = created
        return created
    }

    fun clear() {
        cache.clear()
    }

    fun size(): Int = cache.size

    /** Returns the single cached systemId, or null if empty. */
    fun currentSystemId(): String? = cache.keys.firstOrNull()
}
