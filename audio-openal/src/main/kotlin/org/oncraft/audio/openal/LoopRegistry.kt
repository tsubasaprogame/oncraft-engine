package org.oncraft.audio.openal

class LoopRegistry {
    data class Entry(val soundId: String, val leaseKey: Long)

    private val globals = LinkedHashMap<String, Entry>()
    private val keyed = LinkedHashMap<String, Entry>()

    fun global(soundId: String): Entry? = globals[soundId]
    fun keyed(key: String): Entry? = keyed[key]

    fun putGlobal(soundId: String, leaseKey: Long) {
        globals[soundId] = Entry(soundId, leaseKey)
    }

    fun putKeyed(key: String, soundId: String, leaseKey: Long) {
        keyed[key] = Entry(soundId, leaseKey)
    }

    fun removeGlobal(soundId: String, leaseKey: Long): Entry? {
        val entry = globals[soundId] ?: return null
        if (entry.leaseKey != leaseKey) return null
        globals.remove(soundId)
        return entry
    }

    fun removeKeyed(key: String): Entry? = keyed.remove(key)

    fun removeLease(leaseKey: Long): Entry? {
        val globalEntry = globals.entries.firstOrNull { it.value.leaseKey == leaseKey }
        if (globalEntry != null) {
            globals.remove(globalEntry.key)
            return globalEntry.value
        }
        val keyedEntry = keyed.entries.firstOrNull { it.value.leaseKey == leaseKey }
        if (keyedEntry != null) {
            keyed.remove(keyedEntry.key)
            return keyedEntry.value
        }
        return null
    }
}
