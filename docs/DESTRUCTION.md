# DESTRUCTION: Deterministic Damage, Detach and Jolt Breakable Parts

`docs/DESTRUCTION.md` describes `:destruction-core` and `:destruction-jolt`, the foundation for
FlatOut/Crashday-style vehicle destruction on the OnCraft engine.

This is a foundation, not a full destruction clone. Jolt 8 has no built-in breakable constraints
or soft-body mesh deformation, so the project provides:

- a pure, deterministic damage/deformation model with no native dependency;
- a minimal Jolt vertical slice where pre-authored parts are held by fixed constraints and a
  part flies free when the model detaches it;
- a visual proxy based on per-part scale/offset, not on welded mesh deformation.

It does **not** implement soft-body mesh welding, mesh tearing, cloth, fluid, or production car
assets. Those remain future work.

## 1. Goals and boundaries

| Goal | Implementation |
|---|---|
| Deterministic damage | Pure Kotlin arrays and ordered lists; no clock, RNG or hash iteration |
| Parts and hierarchy | Validated tree with exactly one root and deterministic sibling order |
| Armor and criticality | Flat armor reduction; critical multiplier `< 1`, cosmetic multiplier `> 1` |
| Detach cascade | Explicit `DETACH_DESCENDANTS` or `INHERIT_DAMAGE` mode |
| Plastic deformation proxy | Bounded accumulated 3D vector per part; no mesh dependency |
| Stable diagnostics | Monotonic FIFO event log and sorted text snapshot |
| Jolt bridge | Additive fixed-constraint API and optional contact relative speed |
| No render change | `AssemblyVisualSnapshot` is a plain data type for clients |

`:destruction-core` depends only on `:core`. `:destruction-jolt` depends on
`:destruction-core` and `:physics-jolt`. Neither module is part of the bootstrap slices or the
race demo.

## 2. Module layout

```text
destruction-core/src/main/kotlin/org/oncraft/destruction/
  Ids.kt                    PartId, AssemblyId
  Vector3.kt                small finite 3D value type
  PartDefinition.kt         PartKind, PartCriticality, PartDefinition, AssemblyDefinition
  PartGraph.kt              deterministic pre-order tree navigation
  Impact.kt                 DamageType, Impact
  DamageRules.kt            weights, multipliers, cascade mode, deformation scale
  DestructionEvent.kt       event kinds and FIFO entry
  DestructionSnapshot.kt    PartSnapshot, DestructionSnapshot, ImpactResult, text format
  DestructionState.kt       health, detach, deformation and event state machine

destruction-jolt/src/main/kotlin/org/oncraft/destruction/jolt/
  BreakableAssemblySpec.kt  per-part shapes/masses and assembly spec
  BreakableAssembly.kt      body/constraint mapping, impact bridge, reset
  AssemblyVisualSnapshot.kt per-part transform/scale/offset proxy
  JoltDestructionDemo.kt    box "car" demo and test fixture
```

## 3. Part graph

```kotlin
val definition = AssemblyDefinition(
    id = AssemblyId("car"),
    parts = listOf(
        PartDefinition(PartId("chassis"), maxHealth = 500f, deformationLimit = 0.2f),
        PartDefinition(
            id = PartId("hood"),
            parentId = PartId("chassis"),
            maxHealth = 70f,
            cosmetic = true,
            deformationLimit = 0.15f,
            mass = 30f,
        ),
    ),
)
val state = DestructionState(definition)
```

Construction validates:

- at least one part;
- unique part ids;
- exactly one root (`parentId == null`);
- every parent exists and is not the part itself;
- no cycles anywhere, including cycles disconnected from the root.

`PartGraph.orderedParts` is a pre-order walk from the root. Siblings are ordered by `PartId`,
so input list order and hash iteration cannot change the result. `childrenOf` and `descendantsOf`
use the same ordering.

`PartDefinition.position` is a reference point in assembly-local space. It resolves an impact
point to the nearest part and anchors the deformation direction. It is not a collision shape.

## 4. Damage model

### Impact

```kotlin
val impact = Impact(
    energy = 120f,
    type = DamageType.COLLISION,
    point = Vector3(0f, 0.5f, 1.4f),
    normal = Vector3(0f, 1f, 0f),
    source = "jolt-contact",
)
val result = state.applyImpact(PartId("hood"), impact)
```

Rules:

- `energy` must be finite and non-negative.
- `impulse`, when present, must be finite and non-negative.
- A supplied `normal` must be non-zero. It is the surface normal at the contact pointing away
  from the impacted part.
- Non-finite points, normals or energies are rejected at construction time.
- `point` is optional. Without an explicit target, the nearest attached part wins. Ties are
  broken by `PartId`.
- An impact on an already detached part is a no-op.

### Distribution

One impact is distributed to the target and its immediate neighbours:

| Recipient | Default weight |
|---|---|
| target | 1.00 |
| immediate parent | 0.25 |
| every immediate child | 0.10 each |

For each recipient:

```text
raw     = impact.energy * weight * multiplier
applied = max(0, raw - armor)
```

The multiplier is:

- `cosmeticMultiplier` (default `1.5`) for cosmetic parts;
- `criticalMultiplier` (default `0.75`) for critical parts;
- `1.0` otherwise.

Cosmetic takes precedence if a part is marked both cosmetic and critical. Armor is flat: it can
absorb an entire share but never heals. Health is clamped to zero. Processing order is target,
parent, then children sorted by `PartId`, which makes events and `damagedParts` deterministic.

Detection of overkill: only the health actually removed is reported as `totalDamage`; a 1000
point impact on a 10 HP part reports 10 damage.

## 5. Detach and cascade

A part detaches when its health reaches zero. Detached parts keep their body in the Jolt world
but no longer receive damage.

| `CascadeMode` | Behaviour |
|---|---|
| `DETACH_DESCENDANTS` (default) | Every still-attached descendant is detached too and its health is set to zero |
| `INHERIT_DAMAGE` | Descendants stay attached, but each immediate child receives `cascadeInheritFraction` of the damage that destroyed its parent, reduced by its own armor |

`INHERIT_DAMAGE` continues recursively: a child that reaches zero health detaches and passes its
own applied damage on. Inherited damage emits `DAMAGED` events with `detail = "cascade"` and does
not add deformation.

`AssemblyDestroyed` is emitted once, when no attached part remains. With
`DETACH_DESCENDANTS`, destroying the chassis destroys the whole assembly. With `INHERIT_DAMAGE`,
the chassis can detach while surviving children remain attached, so the assembly is not yet
destroyed.

## 6. Plastic deformation proxy

Each damaging impact adds a bounded local displacement vector to a part:

```text
deltaMagnitude = min(deformationLimit, appliedDamage * deformationPerDamage)
direction      = -normal, or from impact point toward part position, or +Z fallback
deformation    = clamp(deformation + direction * deltaMagnitude, deformationLimit)
```

- The default `deformationPerDamage` is `0.01` metres per damage point.
- `deformationLimit == 0` disables the proxy for that part.
- Combining is deterministic vector addition followed by a length cap.
- Repair restores health but leaves plastic deformation; `reset` clears it.
- The proxy is only a number. No vertex, mesh, skin or render contract is modified.

`PartVisualSnapshot` exposes the deformation plus an arbitrary `proxyScale` and `proxyOffset`
derived from the deformation ratio. A client may scale or translate a part model by those values
to fake a dent; this is **not** soft-body mesh deformation.

## 7. Events and snapshots

`DestructionState.drainEvents()` returns and clears a FIFO queue. Sequences start at zero and
increase by one for every event.

| Kind | Payload |
|---|---|
| `DAMAGED` | part, applied amount, previous/current health, source detail |
| `PART_DETACHED` | part, previous health, zero health, optional `cascade` detail |
| `DEFORMATION_CHANGED` | part and new accumulated vector |
| `ASSEMBLY_DESTROYED` | no part id |
| `REPAIRED` | part, restored amount, previous/current health, optional `reset` detail |

`DestructionSnapshot.parts` is sorted by `PartId`. `toText()` uses `Locale.ROOT` and a fixed
four-decimal format, so tests and logs are stable.

## 8. Jolt bridge

### Fixed constraints

`physics-jolt` now exposes an additive API:

```kotlin
val handle: ConstraintId = world.createFixedConstraint(bodyA, bodyB, worldPoint = pivot)
world.constraintBodies(handle)
world.isConstraintAlive(handle)
world.removeConstraint(handle)
```

- At least one body must be dynamic; bodies must be alive and distinct.
- `worldPoint == null` lets Jolt auto-detect the pivot; otherwise the same world-space point is
  used for both bodies.
- Constraints are world-owned. They are removed automatically before a referenced body is
  destroyed, and when the world closes.
- Handles carry a generation; a stale handle is rejected and can never touch a recycled slot.
- Vehicle constraints are not included in `constraintCount`.

### Contact impact data

Jolt 8's public contact manifold does not expose accumulated impulse. The additive solution is a
nullable `JoltContactEvent.relativeSpeed`:

- populated for `BEGIN` events with the magnitude of the relative linear velocity captured
  immediately before the fixed step that produced the contact;
- `null` for `END` events;
- existing consumers of `JoltContactEvent` are source-compatible because the new field has a
  default.

`BreakableAssembly.processContacts()` converts a contact to:

```text
energy = 0.5 * partMass * relativeSpeed^2 * impactEnergyScale
```

Contacts between two parts of the same assembly are ignored. Contacts below
`minimumImpactEnergy` are dropped. This is an honest approximation, not a solver impulse.

### Assembly lifecycle

`BreakableAssembly` creates one dynamic body per part and one fixed constraint per non-root part.
The root is the chassis; every child is connected to its parent at the child's initial world
position. Bodies are created in `PartGraph.orderedParts` order, so body/part mapping is
deterministic and independent of input list order.

When the core state detaches a part:

1. the core emits `PART_DETACHED`;
2. `BreakableAssembly` removes the fixed constraint that held the part to its parent;
3. the body remains alive and flies free;
4. cascade-detached descendants lose their constraints in the same way.

`reset(origin)` destroys all constraints and bodies, resets health/detach/deformation, and
rebuilds at the same or a new origin. `close()` releases constraints first, then bodies, and is
idempotent.

## 9. Known limits

- No soft-body mesh welding, mesh tearing, shell deformation or vertex skinning of dents.
- No production 40-part car asset; the demo is a box assembly of ten parts.
- Part collision shapes are authored explicitly; there is no automatic hull decomposition.
- Fixed constraints only. Hinges/sliders/breakable joints are not modelled yet beyond removing a
  fixed constraint on detach.
- Contact damage uses relative speed, not Jolt contact impulse; a low-speed long push and a
  high-speed short hit are distinguished by relative speed but not by contact duration.
- Jolt determinism is same-binary/same-platform only. The pure core model is deterministic
  across machines; the native slice inherits Jolt's limits.
- No multiplayer ownership, network replication, persistence or replay integration.
- No renderer change: proxy scale/offset must be applied by a client that chooses to use them.

## 10. Next steps toward FlatOut-like destruction

1. Constraint types: replace fixed constraints with configurable breakable hinge/slider joints
   and a per-joint break threshold.
2. Contact impulse: evaluate a Jolt step listener or contact callback path that can expose
   accumulated impulse, and keep relative speed as a fallback.
3. Real car assets: authored part meshes, pivots and convex hulls, plus a data-driven part graph
   importer.
4. Better proxy visuals: per-part dent/normal maps or a shader-side deformation proxy driven by
   the existing vector, still without CPU mesh welding.
5. Fire, smoke, sparks and audio reactions on detach and heavy damage (separate modules).
6. Persistence: versioned destruction snapshot with explicit migration.
7. Performance: sleeping detached bodies, broad-phase filtering for detached chunks, and a
   budgeted contact-to-impact path.

## 11. Verification

```bash
./gradlew :destruction-core:test :destruction-jolt:test :physics-jolt:test --console=plain
```

Jolt tests use JUnit assumptions and are reported as skipped when the native runtime is
unavailable. The pure `:destruction-core` tests always run.
