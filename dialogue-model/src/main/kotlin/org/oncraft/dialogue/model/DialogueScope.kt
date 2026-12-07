package org.oncraft.dialogue.model

/**
 * Область видимости диалога — кто его видит/получает.
 */
enum class DialogueScope {
    ONLY_ME, PLAYERS_IN_ZONE, PLAYERS_IN_SYSTEM, ALL_PLAYERS, PARTY
}
