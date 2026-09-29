# OnCraft — Agent Guide

## Architecture
- Multi-module Gradle. Each module has ONE responsibility.
- `:combat-model` — CombatState, CombatPlan, AiProfile, AIPilot. NO dependencies on :app.
- `:system-state` — SystemState, ShipInSpace. Ship lives here.
- `:space-model` — StarSystem, Planet, Moon, Coordinates, GridNavigator.
- `:ship-model` — ShipInstance, ShipFactory.
- `:app` — AppContext, FileSources, SystemSession.

## Key APIs (do NOT guess)
- `SystemState.findShip(id): ShipInSpace?`
- `ShipInSpace.shipId: String` (NOT `id`)
- `ShipInSpace.ship: ShipInstance`
- `ShipInSpace.positionFloat: Pair<Float, Float>`
- `ShipInSpace.isAlive: Boolean`
- `ShipInstance.hullHp: Int`, `maxHullHp: Int`, `shieldHp`, `maxShieldHp`
- `Coordinates(x: Int, y: Int)`
- `CombatPlan(playerId, waypoints, ready, target, weaponTargets, waypointObjectId)`
- `WeaponResolver.weaponsFor(ship: ShipInstance): List<ResolvedWeapon>`

## Rules
- Jackson: use `enum class`, NOT `sealed interface` for JSON fields.
- Every data class field: `@JsonProperty("...")` + default value.
- `FAIL_ON_UNKNOWN_PROPERTIES = false` in all ObjectMappers.
- Float-path for interpolation (positionFloat, not coordinates).
- No hardcoded paths — read from System.getProperty().