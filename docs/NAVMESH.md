# Navmesh (`:navmesh`)

Детерминированная обёртка над Recast/Detour для навигации по треугольной геометрии.
Модуль не зависит от рендера, физики и UI; он принимает triangle soup и отдаёт
navmesh-запросы.

## Зависимость

`org.recast4j:recast`, `detour`, `detour-crowd` 1.5.12 — **Zlib**, разрешена
политикой `docs/LICENSING.md`. Upstream: Copyright (c) 2015 Mikko Mononen,
Piotr Piastucki. Запись добавлена в `docs/THIRD-PARTY.md` и `NOTICE`.

## API

| Тип | Назначение |
|---|---|
| `NavMeshConfig` | Параметры вокселизации и агента: `cellSize`, `cellHeight`, `agentHeight`, `agentRadius`, `agentMaxClimb`, `agentMaxSlopeDegrees`, размеры регионов, `vertsPerPoly`, detail sampling, `NavPartitionType` |
| `NavMeshBuilder.build(vertices, indices, config)` | Строит `NavMeshData` из `FloatArray` xyz и `IntArray` индексов |
| `NavMeshData` | Держит `NavMesh` и `NavMeshQuery`; `pathfinder` — ленивая обёртка |
| `NavMeshPathfinder` | `findPath`, `nearestPoint`, `closestPoint`, `raycast`, `randomPoint(seed)` |
| `NavMeshPath` / `NavPathStatus` | `FOUND`, `PARTIAL`, `FAILED` и точки пути |
| `NavRaycast` | Доля сегмента `0..1`, точка и нормаль препятствия |
| `NavMeshCrowd` | Detour crowd: агенты, `requestMoveTarget`, `update(dt)`, позиции/скорости |

## Важное про угол

`RecastConfig.walkableSlopeAngle` в recast4j — **градусы**, хотя многие примеры
передают радианы. `NavMeshConfig.agentMaxSlopeDegrees` передаётся в Recast как
есть; не конвертируйте его в радианы, иначе почти вертикальные поверхности
станут «проходимыми».

## Пример

```kotlin
val data = NavMeshBuilder.build(vertices, indices, NavMeshConfig(agentRadius = 0.35f))
val path = data.pathfinder.findPath(
    NavVec3(0f, 0f, -20f),
    NavVec3(0f, 0f, 20f),
)
if (path.status == NavPathStatus.FOUND) {
    // path.points — упрощённый straight path
}
```

## Детерминизм и границы

- Одинаковые вершины, индексы и конфиг дают одинаковый navmesh и путь.
- Один `NavMeshQuery` stateful: используйте один pathfinder на поток симуляции.
- Сейчас это single-tile navmesh: нет dynamic obstacles, off-mesh connections,
  tiled streaming и автоматической перестройки при изменении геометрии.
- Модуль не интегрирован в рендер: `:fps-core` и будущие RTS/город используют
  его как обычную библиотеку.

## Проверки

```bash
./gradlew :navmesh:test
```

Тесты покрывают плоскую площадку, обход стены, рампу, raycast, nearest point,
детерминизм и crowd-движение.
