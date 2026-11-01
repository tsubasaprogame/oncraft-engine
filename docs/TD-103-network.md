# TD-103: Сеть

> **Статус (ревизия 2026-10-18):** ФИЧА НА БУДУЩЕЕ — `NetworkService`/`LobbyService` — 0 вхождений; `MultiplayerEngine` — заглушка. Отдельный проект.

**Приоритет:** 🔴 (отдельный проект)
**Оценка:** 4-6 недель

## Суть

= TD-35 из AI_CONTEXT. Хост-авторитет, синхронизация событий, lobby, disconnect.

~50% архитектуры готово (playerId, per-player state, shared world).

## Решение

### Архитектура

```
:net-model          — модели сети
:net-engine         — сетевой движок
:net-lobby          — lobby system
```

### NetworkMessage

```kotlin
/**
 * Сетевое сообщение.
 * Все сообщения проходят через сериализацию.
 */
sealed interface NetworkMessage {
    /** От клиента к хосту. */
    sealed interface ClientToHost : NetworkMessage {
        data class ShipCommand(
            val playerId: String,
            val command: ShipCommand
        ) : ClientToHost

        data class ChatMessage(
            val playerId: String,
            val text: String
        ) : ClientToHost

        data class ReadySignal(
            val playerId: String
        ) : ClientToHost

        data class Disconnect(
            val playerId: String,
            val reason: String? = null
        ) : ClientToHost
    }

    /** От хоста к клиенту. */
    sealed interface HostToClient : NetworkMessage {
        data class WorldState(
            val tick: Int,
            val ships: List<ShipSnapshot>,
            val planets: List<PlanetSnapshot>
        ) : HostToClient

        data class PlayerJoined(
            val playerId: String,
            val playerName: String
        ) : HostToClient

        data class PlayerLeft(
            val playerId: String,
            val reason: String?
        ) : HostToClient

        data class GameEvent(
            val event: GameEvent
        ) : HostToClient

        data class Error(
            val code: Int,
            val message: String
        ) : HostToClient
    }
}
```

### ShipSnapshot

```kotlin
/**
 * Снимок состояния корабля для синхронизации.
 * Минимальный набор полей для детерминизма.
 */
data class ShipSnapshot(
    val shipId: String,
    val playerId: String?,
    val position: Coordinates,
    val velocity: Velocity2D,
    val heading: Float,
    val hullHp: Int,
    val shieldHp: Int,
    val fuel: Int,
    val alive: Boolean
)
```

### NetEngine

```kotlin
/**
 * Сетевой движок.
 * Хост-авторитет: хост — единственный источник правды.
 */
class NetEngine(
    private val host: NetHost,
    private val clients: MutableMap<String, NetClient> = mutableMapOf(),
    private val eventBus: EventBus
) {
    /**
     * Хост: обработка сообщения от клиента.
     */
    fun onClientMessage(clientId: String, message: NetworkMessage.ClientToHost) {
        when (message) {
            is NetworkMessage.ClientToHost.ShipCommand -> {
                // Валидация + применение на хосте
                val result = host.applyCommand(clientId, message.command)
                if (result.isSuccess) {
                    // Рассылка state всем клиентам
                    broadcastWorldState()
                } else {
                    // Ошибка клиенту
                    sendError(clientId, result.error)
                }
            }
            is NetworkMessage.ClientToHost.ChatMessage -> {
                eventBus.publish(ChatEvent(message.playerId, message.text))
            }
            is NetworkMessage.ClientToHost.ReadySignal -> {
                host.markReady(message.playerId)
                if (host.allReady) {
                    host.startGame()
                }
            }
            is NetworkMessage.ClientToHost.Disconnect -> {
                handleDisconnect(clientId, message.reason)
            }
        }
    }

    /**
     * Рассылка состояния мира всем клиентам.
     */
    private fun broadcastWorldState() {
        val state = host.getWorldState()
        val message = NetworkMessage.HostToClient.WorldState(
            tick = state.tick,
            ships = state.ships.map { it.toSnapshot() },
            planets = state.planets.map { it.toSnapshot() }
        )
        for (client in clients.values) {
            client.send(message)
        }
    }

    /**
     * Обработка disconnect.
     */
    private fun handleDisconnect(clientId: String, reason: String?) {
        clients.remove(clientId)
        val message = NetworkMessage.HostToClient.PlayerLeft(clientId, reason)
        broadcast(message)
    }
}
```

### NetHost

```kotlin
/**
 * Хост игры.
 * Управляет lobby, игроками, состоянием игры.
 */
class NetHost(
    private val port: Int = 7777,
    private val maxPlayers: Int = 4,
    private val players: MutableMap<String, NetPlayer> = mutableMapOf()
) {
    /** Присоединить игрока. */
    fun joinPlayer(playerId: String, playerName: String): Boolean {
        if (players.size >= maxPlayers) return false
        players[playerId] = NetPlayer(playerId, playerName, ready = false)
        return true
    }

    /** Все игроки готовы? */
    val allReady: Boolean
        get() = players.values.all { it.ready }

    /** Применить команду на хосте. */
    fun applyCommand(playerId: String, command: ShipCommand): Result<Unit> {
        // Валидация: игрок существует, корабль существует
        val player = players[playerId] ?: return Result.failure(IllegalArgumentException("Unknown player"))
        // Применение к world state
        return Result.success(Unit)
    }

    /** Получить состояние мира. */
    fun getWorldState(): WorldState {
        // ...
    }

    /** Запустить игру. */
    fun startGame() {
        // Сброс состояния, старт тиков
    }
}

data class NetPlayer(
    val playerId: String,
    val playerName: String,
    val ready: Boolean,
    val connectedAt: Instant = Instant.now()
)
```

### NetClient

```kotlin
/**
 * Клиент сети.
 * Отправляет команды, получает state.
 */
class NetClient(
    private val hostAddress: String,
    private val port: Int = 7777,
    private val playerId: String
) {
    /** Подключиться к хосту. */
    fun connect(): Boolean {
        // TCP connection
        return true
    }

    /** Отправить команду. */
    fun sendCommand(command: ShipCommand) {
        val message = NetworkMessage.ClientToHost.ShipCommand(playerId, command)
        sendMessage(message)
    }

    /** Получить состояние мира. */
    fun receiveWorldState(): NetworkMessage.HostToClient.WorldState? {
        // Асинхронное получение
        return null
    }

    /** Отключиться. */
    fun disconnect() {
        val message = NetworkMessage.ClientToHost.Disconnect(playerId, "Client disconnect")
        sendMessage(message)
    }
}
```

### Lobby

```kotlin
/**
 * Lobby system.
 * Список игроков, готовность, запуск.
 */
class Lobby(
    private val hostId: String,
    private val players: MutableMap<String, LobbyPlayer> = mutableMapOf()
) {
    /** Присоединиться к lobby. */
    fun join(playerId: String, playerName: String): Lobby {
        players[playerId] = LobbyPlayer(playerId, playerName, ready = false)
        return this
    }

    /** Готовность игрока. */
    fun setReady(playerId: String, ready: Boolean) {
        players[playerId]?.ready = ready
    }

    /** Получить список игроков. */
    fun getPlayers(): List<LobbyPlayer> = players.values.toList()

    /** Все готовы? */
    val allReady: Boolean
        get() = players.values.all { it.ready }

    /** Запустить игру. */
    fun start(): GameSession {
        // Создать game session, передать управление NetEngine
        return GameSession(hostId, players.keys.toList())
    }
}

data class LobbyPlayer(
    val playerId: String,
    val playerName: String,
    var ready: Boolean
)
```

## Файлы

- `:net-model/src/.../NetworkMessage.kt`
- `:net-model/src/.../ShipSnapshot.kt`
- `:net-engine/src/.../NetEngine.kt`
- `:net-engine/src/.../NetHost.kt`
- `:net-engine/src/.../NetClient.kt`
- `:net-lobby/src/.../Lobby.kt`
- `docs/TD-103-network.md`
