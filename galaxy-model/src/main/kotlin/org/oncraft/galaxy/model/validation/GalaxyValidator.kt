package org.oncraft.galaxy.model.validation

import org.oncraft.galaxy.model.Galaxy
import org.oncraft.galaxy.model.PlanetType

data class ValidationReport(
    val errors: List<String>,
    val warnings: List<String>
) {
    val isValid: Boolean get() = errors.isEmpty()
}

class GalaxyValidator {
    fun validate(galaxy: Galaxy): ValidationReport {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        // ERRORS:

        // 1. startSystemId существует
        if (galaxy.startSystemId !in galaxy.systems) {
            errors += "startSystemId '${galaxy.startSystemId}' not found in systems"
        }

        // 2. startFuel > 0
        if (galaxy.startFuel <= 0) {
            errors += "startFuel must be > 0 (got ${galaxy.startFuel})"
        }

        // 3. Все route.fromSystemId и toSystemId существуют
        galaxy.routes.forEach { route ->
            if (route.fromSystemId !in galaxy.systems) {
                errors += "Route '${route.id}': fromSystemId '${route.fromSystemId}' not found"
            }
            if (route.toSystemId !in galaxy.systems) {
                errors += "Route '${route.id}': toSystemId '${route.toSystemId}' not found"
            }
            if (route.fuelCost <= 0) {
                errors += "Route '${route.id}': fuelCost must be > 0 (got ${route.fuelCost})"
            }
            if (route.distance < 0) {
                errors += "Route '${route.id}': distance must be >= 0"
            }
        }

        // 4. Нет дубликатов route.id
        val routeIds = galaxy.routes.map { it.id }
        val duplicateRoutes = routeIds.groupingBy { it }.eachCount().filter { it.value > 1 }.keys
        if (duplicateRoutes.isNotEmpty()) {
            errors += "Duplicate route ids: $duplicateRoutes"
        }

        // 5. Дубликаты planet.id внутри системы
        galaxy.systems.values.forEach { system ->
            val planetIds = system.planets.map { it.id }
            val duplicates = planetIds.groupingBy { it }.eachCount().filter { it.value > 1 }.keys
            if (duplicates.isNotEmpty()) {
                errors += "System '${system.id}': duplicate planet ids: $duplicates"
            }

            // 6. Дубликаты facility.id внутри планеты
            system.planets.forEach { planet ->
                val facilityIds = planet.facilities.map { it.id }
                val dupFac = facilityIds.groupingBy { it }.eachCount().filter { it.value > 1 }.keys
                if (dupFac.isNotEmpty()) {
                    errors += "Planet '${planet.id}': duplicate facility ids: $dupFac"
                }
            }
        }

        // WARNINGS:

        // 1. Односторонние маршруты
        galaxy.routes.forEach { route ->
            val hasReturn = galaxy.routes.any {
                it.fromSystemId == route.toSystemId && it.toSystemId == route.fromSystemId
            }
            if (!hasReturn) {
                warnings += "Route '${route.id}' (${route.fromSystemId} -> ${route.toSystemId}) is one-way"
            }
        }

        // 2. Недостижимые системы от start (BFS)
        val reachable = bfs(galaxy)
        val unreachable = galaxy.systems.keys - reachable
        if (unreachable.isNotEmpty()) {
            warnings += "Unreachable systems from '${galaxy.startSystemId}': $unreachable"
        }

        // 3. Планета с population=0 и type=HABITABLE
        galaxy.systems.values.forEach { system ->
            system.planets.forEach { planet ->
                if (planet.type == PlanetType.HABITABLE && planet.population == 0L) {
                    warnings += "Planet '${planet.id}': HABITABLE but population=0"
                }
            }
        }

        return ValidationReport(errors, warnings)
    }

    private fun bfs(galaxy: Galaxy): Set<String> {
        val visited = mutableSetOf<String>()
        val queue = ArrayDeque<String>()
        queue += galaxy.startSystemId
        visited += galaxy.startSystemId
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            galaxy.routes
                .filter { it.fromSystemId == current }
                .forEach { route ->
                    if (route.toSystemId !in visited) {
                        visited += route.toSystemId
                        queue += route.toSystemId
                    }
                }
        }
        return visited
    }
}
