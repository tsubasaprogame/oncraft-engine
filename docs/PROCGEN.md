# Deterministic procedural generation (`:procgen`)

`:procgen` is a pure Kotlin/JVM module with deterministic, seed-driven generation primitives that
are not tied to a genre: roguelike dungeons, sandbox layouts, loot tables, star systems, waves and
name selection. It depends on `:core` only. There is no Jackson, Compose, render, native or
network dependency, and production code never calls a clock or a platform random source.

```kotlin
val rng = SeededRandom(0xC0FFEEL)
val loot = WeightedTable(
    listOf(
        WeightedEntry("scrap", weight = 8.0, minCount = 1, maxCount = 3),
        WeightedEntry("cell", weight = 3.0, minCount = 1, maxCount = 1),
        WeightedEntry("core", weight = 1.0, minCount = 1, maxCount = 1),
    ),
)
val dungeon = DungeonGenerator.generate(
    DungeonConfig(
        width = 24,
        height = 16,
        roomAttempts = 50,
        roomMinSize = 4,
        roomMaxSize = 7,
        seed = 1234L,
    ),
)
```

| Type | Responsibility |
|---|---|
| `SeededRandom` | Mutable SplitMix64 stream with explicit seed, bounded draws, unit doubles/floats, forking and stable string seeds |
| `ProcgenCollections` | Deterministic `shuffle`, `sample`, `sampleWithoutReplacement` |
| `WeightedEntry` / `WeightedTable` | Weighted selection in input order plus inclusive count ranges |
| `weightedPick` | Convenience top-level overloads for entries or an existing table |
| `DungeonConfig` | Validated map, room, corridor and seed configuration |
| `DungeonGenerator` / `DungeonResult` | Deterministic room placement, corridors, doors, start/exit and ASCII rendering |
| `ProcgenStats` | Seed, attempts, placed rooms, rejects, floor/door/walkable counts |
| `Procgen.VERSION` | Version of the generation contract to persist next to seeds/configs |

## SeededRandom

`SeededRandom` implements canonical SplitMix64:

```text
state += 0x9E3779B97F4A7C15
z = state
z = (z xor (z ushr 30)) * 0xBF58476D1CE4E5B9
z = (z xor (z ushr 27)) * 0x94D049BB133111EB
return z xor (z ushr 31)
```

`state` starts at the constructor seed. The constants are written as signed `Long` bit patterns in
the source, so the arithmetic is exactly the same on every JVM. `mix64` is the finalizer without
the increment; it is public for seed derivation and is a bijection on 64-bit values.

### Test vectors

These values are part of the contract and are asserted in `SeededRandomTest`.

| Seed | First eight `nextLong()` values (hex) |
|---|---|
| `0` | `E220A8397B1DCDAF`, `6E789E6AA1B965F4`, `06C45D188009454F`, `F88BB8A8724C81EC`, `1B39896A51A8749B`, `53CB9F0C747EA2EA`, `2C829ABE1F4532E1`, `C584133AC916AB3C` |
| `42` | `BDD732262FEB6E95`, `28EFE333B266F103`, `47526757130F9F52`, `581CE1FF0E4AE394`, `09BC585A244823F2`, `DE4431FA3C80DB06`, `37E9671C45376D5D`, `CCF635EE9E9E2FA4` |

### Draw semantics

| Method | Range / result | Randomness consumed |
|---|---|---|
| `nextLong()` | full signed 64-bit range | 1 SplitMix step |
| `nextLong(bound)` | `0 until bound`, upper exclusive | 1+ steps (rejection to avoid modulo bias) |
| `nextInt(bound)` | `0 until bound`, upper exclusive | 1+ steps |
| `nextInt(from, until)` | `from until until` | 1+ steps |
| `nextInt()` | full 32-bit range | 1 step |
| `nextDouble()` | `[0.0, 1.0)`, 53 bits | 1 step |
| `nextFloat()` | `[0.0f, 1.0f)`, 24 bits | 1 step |
| `nextBoolean()` | `false`/`true` | 1 step |

All bounded methods reject zero or negative bounds with `IllegalArgumentException`; the
`from`/`until` overload also rejects an empty range. Power-of-two bounds consume one value and mask
the low bits. Other bounds use rejection sampling over the non-negative 63-bit half of the stream.
The values for seed `123L` and bound `10` are `7, 4, 0, 5, 1, 8, 7, 8, 0, 4`; for seed `777L` and
`nextInt(10)` they are `7, 6, 8, 1, 0, 2, 2, 4, 3, 0, 4, 9`.

### Strings and streams

`SeededRandom.seedOf(name)` hashes the **UTF-8** bytes with FNV-1a 64 and applies `mix64`. The
empty string is valid. Stable examples:

| Name | `seedOf` |
|---|---|
| `""` | `-780787492076525413` |
| `"dungeon"` | `345134115579391170` |
| `"loot"` | `8404231764342784662` |
| `"wave"` | `-1344065899127272380` |
| `"alpha"` | `8596495612706370024` |
| `"beta"` | `-1152702589536533100` |

`fork(stream: Long)` derives a new generator from the **constructor seed**, not from the current
position:

```text
childSeed = mix64(parentSeed + 0x9E3779B97F4A7C15 * stream)
```

The parent is not advanced, so forking is repeatable even after many draws. `stream(name)` is
`fork(seedOf(name))`; different stream identifiers and names produce independent sequences.
Examples: `SeededRandom(0).fork(0).seed == 0`, `SeededRandom(0).fork(1).seed ==
-2152535657050944081`, `SeededRandom(42).fork(2).seed == 2949826092126892291`.

Instances are mutable and **not thread-safe**. Do not share one generator across threads; use
`fork` or `stream` to create one generator per independent job. There is no hidden global or
thread-local generator.

## Collections

`ProcgenCollections` never mutates the caller's list. All functions consume the RNG in a fixed
order.

| Function | Semantics | RNG use |
|---|---|---|
| `shuffle(list, rng)` | New Fisher-Yates permutation; walks `lastIndex downTo 1`, one `nextInt(i + 1)` per step | `n - 1` draws |
| `sample(list, rng)` | One element, or `null` for an empty list | 1 draw for non-empty |
| `sampleWithoutReplacement(list, count, rng)` | Partial Fisher-Yates, distinct elements in selection order; count in `0..size` | `count` draws; zero uses none |

Examples for `["a","b","c","d","e","f"]`: seed `123` shuffles to
`["b","c","f","a","e","d"]`, samples `"d"`, and samples three without replacement as
`["d","f","c"]`. Seed `7` shuffles to `["d","a","f","e","c","b"]`.

## WeightedTable

An entry is `WeightedEntry(value, weight, minCount = 1, maxCount = null)`:

* `weight` must be positive and finite; the table must be non-empty and its total must stay finite.
* `minCount >= 0`; `maxCount == null` means exactly `minCount`; otherwise
  `maxCount >= minCount` and the inclusive range is `minCount..maxCount`.
* `pick` / `pickIndex` add weights in **input order** and select the first cumulative bucket
  containing `nextDouble() * totalWeight`. There is no sorting, hashing or reordering. A
  floating-point fallback clamps to the last entry.
* `rollCounts(rng)` returns every entry in input order with its rolled count, including zeros.
  `roll(rng)` expands the counts into a flat list.
* Fixed counts (`minCount == maxCount`) consume no randomness; a variable count consumes exactly
  one `nextInt` call. This makes mixed loot tables stable when a fixed entry is edited without
  changing its count.

For entries `a:1, b:2, c:3, d:4`, seeds `1, 2, 3, 42, 99, 123` pick
`c, c, b, d, b, d`. With counts `a:1..3, b:2..2, c:0..2`, seed `555` rolls
`a=1, b=2, c=0` and expands to `["a","b","b"]`.

## Dungeon generator

### Configuration and validation

```kotlin
DungeonConfig(
    width: Int,
    height: Int,
    roomAttempts: Int,
    roomMinSize: Int,
    roomMaxSize: Int,
    seed: Long,
    roomPadding: Int = 1,
    corridorWidth: Int = 1,
    roomShape: RoomShape = RoomShape.RECTANGLE,
    doors: Boolean = true,
)
```

| Rule | Reason |
|---|---|
| `width >= 5`, `height >= 5` | outer wall plus at least a 3-cell interior on each axis |
| `roomAttempts >= 1` | bounded placement loop |
| `3 <= roomMinSize <= roomMaxSize <= min(width, height) - 2` | every candidate fits inside the walls |
| `roomPadding >= 0` | minimum number of empty cells between room bounding boxes |
| `corridorWidth in 1..3` | bounded corridor brush; the border is never opened |

### Algorithm

1. Fill the grid with `WALL`; the border stays wall.
2. Run exactly `roomAttempts` attempts in ascending order. Each attempt draws room width, height,
   `x`, `y` from the seeded stream in that order, then rejects the candidate if its bounding box is
   too close (per `roomPadding`) to an already placed room. Accepted rooms are appended in
   placement order; rejected candidates increment `rejectedOverlap`. There is no infinite loop:
   the attempt count is the hard bound.
3. Connect rooms in placement order: room 0 to room 1 to room 2, and so on. This chain guarantees
   that every placed room is reachable from the first room. Each L-shaped corridor runs through
   room centres and uses one `nextBoolean()` to choose horizontal-first or vertical-first.
4. Optionally mark a room-perimeter `FLOOR` as `DOOR` when it touches a walkable cell outside the
   room. With `doors = false` no doors are marked.
5. `start` is the first room centre. `exit` is the last room centre; for a one-room dungeon it is
   the farthest walkable tile from the start, so the two markers are distinct when a second tile
   exists.
6. Count tiles and return an immutable `DungeonResult`.

Room shapes are `RECTANGLE`, `ROUND` (ellipse inscribed in the bounding box) and `L_SHAPED`
(deterministic notch in the top-right quadrant). Overlap and padding checks always use the room
bounding box, independent of shape. All shapes carve their centre.

### Snapshot and stats

For the config `24x16`, `roomAttempts=50`, `roomMinSize=4`, `roomMaxSize=7`, seed `1234`,
padding `1`, corridor width `1`, rectangle, doors enabled:

```text
########################
##.......###....########
##.......###....########
##...E...###....########
##.+.....###....########
###.########..+.########
###.##########.#########
###.#######...+...######
#..+.######.......######
#....######...S...######
#....######++++...######
#...+..........#########
#....###################
#....###################
#....###################
########################
```

`#` wall, `.` floor, `+` door, `S` start, `E` exit. The same config always produces this grid;
`DungeonGeneratorTest` asserts it exactly and also checks connectivity with a BFS over all
walkable tiles.

`ProcgenStats` contains `seed`, `width`, `height`, `roomAttempts`, `roomsPlaced`,
`rejectedOverlap`, `floorTiles`, `doorTiles` and the derived `walkableTiles`. `summary()` is a
stable one-line diagnostic. For every generation,
`rejectedOverlap == roomAttempts - roomsPlaced` and
`walkableTiles == floorTiles + doorTiles`.

### Complexity

* Room placement: `O(roomAttempts * roomsPlaced)` rectangle comparisons worst case.
* Corridors: `O(total carved corridor length * corridorWidth^2)`.
* Doors and final counting: `O(width * height)`.
* Memory: `O(width * height)` for the grid plus `O(rooms)`.

## Determinism contract and save/replay

For a fixed `Procgen.VERSION`, the same seed plus the same inputs always produce the same result:

* no wall clock, platform RNG, hash-ordered iteration, parallel work or hidden mutable global;
* generator instances are explicit and passed by the caller;
* all iteration order is input order, placement order or ascending scan order;
* string seeds are UTF-8; double/float draws use fixed bit widths.

To reproduce a generated dungeon in a save or replay, persist the seed, the complete
`DungeonConfig`, and `Procgen.VERSION`. Regenerate the grid from those values instead of
serializing every tile. If the RNG algorithm, stream derivation, collection semantics, weighted
selection, corridor order or room placement changes, increment `Procgen.VERSION`; old snapshots
must not be assumed to match. Replays that embed generated state must also pin the procgen version.

## Limits and non-goals

* The module ships primitives, not complete star-system, wave, name or loot content generators.
  Genre models should compose `SeededRandom`, `WeightedTable` and `ProcgenCollections`.
* No pathfinding, collision, navigation graph, rendering or save-file integration.
* No cryptographic randomness or security guarantee.
* No thread safety: an instance belongs to one generation task.
* No infinite growth: dungeon placement is bounded by `roomAttempts`; tables and collections are
  bounded by their input sizes. Callers should keep `minCount`/`maxCount` sane because `roll`
  expands counts into a list.
* No automatic migration of previously generated grids across incompatible versions.

## Tests

```bash
./gradlew :procgen:test :procgen:check --console=plain
```

The suite covers SplitMix64 test vectors, identical and different seeds, bounded-draw ranges and
rejections, exact bounded sequences, `seedOf` and `fork`/`stream` determinism, exact shuffle,
sample and weighted-pick results, non-mutating collections, weighted count ranges and validation,
the exact dungeon snapshot, BFS connectivity, room spacing, deterministic repeats, tiny and
overloaded maps, room shapes, wide corridors and a source-level scan for platform randomness,
clocks and hash-ordered iteration.
