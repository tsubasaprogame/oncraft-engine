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
  transforms and recomposes the hierarchy. `(0, 0)` returns the bind pose.

## Not implemented

- GPU skinning / bone palettes and the render contract.
- Morph targets, IK, constraints, additive layers, state-machine graphs, root motion extraction.
- Clip authoring/import formats and serialization. Clips are constructed in Kotlin for now.

## Tests

```powershell
.\gradlew.bat :animation-core:test :animation-core:check --console=plain
```
