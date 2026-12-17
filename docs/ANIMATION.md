# Animation Core

`animation-core` is the deterministic CPU foundation for skeletal animation. It is pure
Kotlin/JVM: no Compose, LWJGL, wgpu, Jolt or native code. GPU skinning is deliberately out of
scope for this layer.

## Conventions

- Right-handed, **Y-up** world; a bone's local **+Z is forward**.
- Units are metres and seconds.
- Bones keep their input order and indices. World transforms are evaluated parent-first in a
  deterministic topological order (smallest index wins ties).
- `parent.compose(child)` is the transform composition; scale is inherited component-wise.
- A bone's `parentIndex` of `-1` is a root. Exactly one root is required by default;
  `Skeleton(..., allowMultipleRoots = true)` supports multi-chain skeletons.
- Sampling and playback never read a wall clock or a global RNG. Repeating the same operations on
  the same JVM produces bit-identical floats.
- Non-uniform scale plus a rotated child is represented by the usual TRS approximation; the
  transform type cannot encode the shear a full matrix would produce.

## Model

- `Bone(name, parentIndex, bindPose)` and `Skeleton(bones)` with duplicate-name, parent-index,
  cycle and root-count validation.
- `Transform(translation, rotation, scale)` where `rotation` is a quaternion.
- `AnimationClip(name, durationSeconds, channels)` with per-bone `BoneChannel` tracks:
  `translation`, `rotation`, `scale`. Key times must be strictly increasing and inside the clip.
- `SamplingMode.LOOP` wraps into `[0, duration)` and interpolates across the seam;
  `SamplingMode.CLAMP` holds the first/last key. Vector tracks use linear interpolation and
  rotations use shortest-path slerp with binary-searched key segments.
- Missing bones or missing track components fall back to the bind pose.
- `AnimationPlayer(skeleton, clip, speed, loop)` exposes `advance`, `seek`, `reset`,
  `evaluateLocal()` and `evaluate()` (local + world `Pose`).
- `AnimationBlender.blend(...)` normalises two clamped `0..1` weights, interpolates local
  transforms and recomposes the hierarchy. `(0, 0)` returns the bind pose. `blendLocal(...)` exposes
  the same blending in local space.

## State machine

`AnimationStateMachine(skeleton, states, initialState, transitions = emptyList(), parameters = AnimationParameterSet())`
is a deterministic graph over clips. It has no wall clock and no global state.

- `AnimationParameterSet` declares typed `FLOAT`, `BOOL` and `STRING` parameters with default
  values. Typed getters throw `AnimationException` for unknown names or type mismatches; `*OrNull`
  lookups return `null`. Setter methods (and `AnimationStateMachine.setParameter`) only accept
  declared names; `reset()` restores defaults.
- `AnimationState(name, clip, loop, speed, startTimeSeconds)` validates the name, a finite
  non-negative speed and a finite non-negative start time. Every state clip is validated against
  the machine's skeleton when the machine is constructed.
- `AnimationTransition(from, to, conditions, durationSeconds, priority)` requires distinct
  endpoints and a finite non-negative duration. Conditions are `Numeric` (equals, not-equals,
  greater, greater-or-equal, less, less-or-equal), `BoolEquals` and `StringEquals`; all conditions
  are ANDed. An empty condition list makes the transition unconditional. A missing or
  type-mismatched parameter makes a condition false and never throws at runtime.
- Selection is deterministic: the highest priority wins, and equal priorities keep the earliest
  transition in the constructor list. Transitions are evaluated once per `update` (including
  `update(0f)`) and are not re-evaluated during an active crossfade; the update after completion
  evaluates transitions from the new current state.
- `update(dt)` advances each active clip by `dt * state.speed` with the state's loop mode: looping
  clips wrap, non-looping clips clamp at the end. `evaluateLocal()` and `evaluate()` reuse the
  existing clip-sampling and blend math.
- A crossfade keeps both clips playing. `crossfadeWeight` is the incoming weight in `0..1` and `0`
  when idle. `durationSeconds == 0` switches instantly in the same update, and that update's delta
  is applied to the newly entered state. `currentState`, `nextState`, `currentTimeSeconds` and
  `nextTimeSeconds` are read-only.
- `reset()` returns to the initial state and clears the crossfade. Parameter values are inputs and
  are left unchanged; call `parameters.reset()` to restore their defaults.

Determinism: the same construction and `setParameter`/`update` sequence produces bit-identical
times, weights and poses on the same JVM. No wall clock, RNG, hash-order iteration or concurrency is
involved.

## JSON format v1

`animation-format` is a separate module that adds a versioned JSON document format for skeletons and
clips. Jackson lives only there; `:animation-core` stays dependency-free.

```kotlin
AnimationJson.writeSkeleton(skeleton, id = "humanoid", name = "Humanoid")
AnimationJson.readSkeleton(json)
AnimationJson.writeClip(clip, skeleton)
AnimationJson.readClip(json, skeleton)
AnimationJson.writeStateMachine(machine, name = "locomotion")
AnimationJson.readStateMachine(json, skeleton, clipsById)
```

- Every document declares `schemaVersion` (currently `1`) and explicit units: `metres`, `seconds`,
  `radians`. Unsupported versions or units are rejected.
- Skeleton bones keep their input order because `parentIndex` indexes that order. Bind poses are
  stored as TRS (`translation`, `rotation`, `scale`).
- Clip channels are written sorted by bone index and keys inside each track are written in time
  order. Canonical output has stable field order and indented JSON.
- The reader constructs the normal `Skeleton`/`AnimationClip` types, so existing core validation
  (duplicate names, cycles, parent range, root count, sorted keys, duration bounds) still applies.
  Format-level failures throw `AnimationFormatException`; core validation failures throw
  `AnimationException`.
- Unknown JSON fields are ignored for additive evolution. Missing required fields, unsupported
  versions/units, non-finite numbers, duplicate channels and unknown bone indices are rejected.
  A clip document does not embed a skeleton, so pass a skeleton to `readClip`/`writeClip` to validate
  bone indices.
- Quaternions are written exactly as the core stores them and are **not** normalised by the format
  layer. A value that the core accepted stays bit-identical across write and read.

- State-machine documents (`writeStateMachine`/`readStateMachine`) use the same v1
  envelope (`schemaVersion`, `units`, `name`) plus `initialState`, `parameters`,
  `states` and `transitions`. States reference clips by name; the reader resolves
  them from a caller-supplied `Map<String, AnimationClip>` and validates every
  state clip against the skeleton. Parameter declarations keep their order and
  typed default values; transition order is preserved because equal priorities
  are broken by earliest-in-list. Conditions are `NUMERIC` (with `comparison` and
  finite numeric `value`), `BOOL` or `STRING` (equality). Unknown fields are
  ignored; missing fields, non-finite numbers, type mismatches and duplicate
  declarations are rejected.

Limitations: clip graphs, events and blend trees are not serialized yet. Skeletons,
single clips and state-machine graphs have v1 documents.

## Not implemented

- GPU skinning / bone palettes and the render contract live in `:render-api`,
  `:render-protocol-v2` and the Rust natives, not in `:animation-core`.
- Morph targets, IK, constraints, additive layers, blend trees, root motion extraction.
- State-machine events/notifications, transition interruption, per-state blend masks and
  parameter-driven blend spaces.
- State-machine/clip-graph serialization beyond the v1 state-machine document.

## Tests

```powershell
.\gradlew.bat :animation-core:test :animation-format:test :render-api:test :render-protocol-v2:test --console=plain
```
