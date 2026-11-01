package org.oncraft.multiplayer.model

import org.oncraft.core.errors.Result

/**
 * Заглушка для будущей сети. Сейчас только OfflineTransport.
 * Реальная реализация будет через Ktor, WebSocket, что угодно.
 */
interface NetworkTransport {
    val isConnected: Boolean
    suspend fun send(action: String, payload: String): Result<Unit>
    suspend fun receive(): Result<List<Pair<String, String>>>   // (action, payload)
}

class OfflineTransport : NetworkTransport {
    override val isConnected: Boolean = false
    override suspend fun send(action: String, payload: String): Result<Unit> =
        Result.Success(Unit)
    override suspend fun receive(): Result<List<Pair<String, String>>> =
        Result.Success(emptyList())
}
