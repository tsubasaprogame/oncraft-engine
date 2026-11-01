# TD-95: Транспорт с пассажирами

> **Статус (ревизия 2026-10-18):** ФИЧА НА БУДУЩЕЕ — зависит от TD-90 и TD-94 (оба не начаты).

**Приоритет:** 🟢 (после TD-90 + TD-94)
**Оценка:** 3-4 недели после базы

## Суть

NPC летают в транспорте. Игрок видит персонажей. Работники, торговцы, бармены.

Мир связывается между слоями: орбита ↔ поверхность.

## Решение

### TransportPassenger

```kotlin
/**
 * Пассажир транспорта.
 * NPC, который перемещается между точками на поверхности.
 */
data class TransportPassenger(
    val npcId: String,
    val npcRole: NpcRole,
    val currentStation: StationId,
    val targetStation: StationId,
    val arrivalTick: Int,
    val farePaid: Int = 0
)
```

### TransportVehicle

```kotlin
/**
 * Транспортное средство на поверхности.
 * Автобус, такси, шаттл.
 */
data class TransportVehicle(
    val vehicleId: String,
    val route: TransportRoute,
    val capacity: Int,
    val passengers: List<TransportPassenger> = emptyList(),
    val position: Coordinates2D,
    val state: VehicleState = VehicleState.IDLE
) {
    val occupancy: Float
        get() = passengers.size / capacity.toFloat()
}

enum class VehicleState {
    IDLE,       // ожидает пассажиров
    MOVING,     // едет по маршруту
    BOARDING,   // посадка/высадка
    FULL        // полный
}
```

### TransportRoute

```kotlin
/**
 * Маршрут транспорта.
 * Последовательность станций.
 */
data class TransportRoute(
    val routeId: String,
    val stations: List<StationId>,
    val travelTimePerSegment: Int,  // в тиках
    val farePerSegment: Int
)
```

### TransportStation

```kotlin
/**
 * Станция транспорта (остановка).
 * NPC ждут здесь свой транспорт.
 */
data class TransportStation(
    val stationId: String,
    val position: Coordinates2D,
    val waitingPassengers: MutableList<TransportPassenger> = mutableListOf(),
    val vehicleId: String? = null  // текущий транспорт на станции
)
```

### TransportService

```kotlin
/**
 * Сервис транспорта.
 * Управляет маршрутами, пассажирами, расписанием.
 */
class TransportService(
    private val routes: Map<String, TransportRoute>,
    private val stations: MutableMap<String, TransportStation> = mutableMapOf(),
    private val vehicles: MutableList<TransportVehicle> = mutableListOf(),
    private val clock: WorldClock
) {
    /** NPC вызывает транспорт. */
    fun requestTransport(npcId: String, role: NpcRole, from: String, to: String): Boolean {
        val fromStation = stations[from] ?: return false
        val toStation = stations[to] ?: return false

        val route = findRoute(fromStation, toStation) ?: return false

        val passenger = TransportPassenger(
            npcId = npcId,
            npcRole = role,
            currentStation = from,
            targetStation = to,
            arrivalTick = clock.currentTick() + route.travelTimePerSegment
        )

        fromStation.waitingPassengers.add(passenger)
        scheduleVehicle(route)
        return true
    }

    /** Тик сервиса. */
    fun tick() {
        // 1. Обновить позиции транспортных
        for (vehicle in vehicles) {
            updateVehicle(vehicle)
        }

        // 2. Обработать посадку/высадку
        for ((stationId, station) in stations) {
            processStation(station)
        }
    }

    private fun updateVehicle(vehicle: TransportVehicle) {
        when (vehicle.state) {
            VehicleState.MOVING -> {
                vehicle.position = interpolatePosition(vehicle)
                if (vehicle.position == vehicle.route.nextStationPosition) {
                    vehicle.state = VehicleState.BOARDING
                }
            }
            VehicleState.BOARDING -> {
                // Высадить
                for (p in vehicle.passengers) {
                    if (p.targetStation == vehicle.currentStation) {
                        p.remove()
                    }
                }
                // Посадить
                val station = stations[vehicle.currentStation]
                station?.waitingPassengers?.take(vehicle.remainingCapacity)?.let {
                    vehicle.passengers = vehicle.passengers + it
                    it.clear()
                }
                vehicle.state = VehicleState.MOVING
            }
            else -> {}
        }
    }

    private fun findRoute(from: TransportStation, to: TransportStation): TransportRoute? {
        for (route in routes.values) {
            if (route.stations.contains(from.stationId) && route.stations.contains(to.stationId)) {
                return route
            }
        }
        return null
    }

    private fun scheduleVehicle(route: TransportRoute) {
        // Создать или направить транспорт на маршрут
    }
}
```

### Интеграция с SurfaceEngine

```kotlin
/**
 * SurfaceEngine получает TransportService.
 * NPC вызывают транспорт через интерфейс.
 */
class SurfaceEngine(
    private val transportService: TransportService
) {
    fun npcRequestTransport(npc: SurfaceNpc, targetStation: String) {
        transportService.requestTransport(
            npcId = npc.npcId,
            role = npc.role,
            from = npc.currentStation,
            to = targetStation
        )
    }
}
```

## Файлы

- `:transport-model/src/.../TransportPassenger.kt`
- `:transport-model/src/.../TransportVehicle.kt`
- `:transport-model/src/.../TransportRoute.kt`
- `:transport-model/src/.../TransportStation.kt`
- `:transport-engine/src/.../TransportService.kt`
- Обновить `:surface-engine/src/.../SurfaceEngine.kt`
- `docs/TD-95-transport.md`
