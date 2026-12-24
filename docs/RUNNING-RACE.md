# Running the race demo

`play-race.bat` is the one-command launcher for the FlatOut-style vertical slice:
a Kotlin Jolt race simulation publishes render entities and a chase camera over
the existing loopback render protocol, and the Rust/wgpu native client draws
them in a window.

```bat
play-race.bat
```

The launcher starts `:race-demo:run` on port `4747`, waits for the listener,
builds `oncraft-native` in release mode when needed, and opens the window with
`--race`. Closing the window stops the demo process. Ctrl+C in the launcher
performs the same cleanup.

```bat
play-race.bat -SmokeTest      rem headless: race-demo + native --race --connect-seconds 4
play-race.bat -Backend gl     rem force a wgpu backend
play-race.bat -Port 4748      rem use another loopback port
```

`play-native.bat` is unchanged and still runs the space bridge.

## Optional imported truck models

The physics-driven player truck can optionally be drawn with imported models.
No model path is hardcoded; the default run without model options keeps the
original placeholder `car` box snapshot exactly as before. Local user models
are accepted as before, and the repository also ships two original procedural
car packages (see [Bundled original Derby Banger package](#bundled-original-derby-banger-package)
and [Bundled original Vandal Coupe package](#bundled-original-vandal-coupe-package)).

```bat
play-race.bat -TruckBody "C:\local\models\truck_body.ocpk" -TruckWheel "C:\local\models\truck_wheel.ocpk"
play-race.bat -TruckBody "C:\local\models\body.glb" ^
  -TruckWheelFront "C:\local\models\wheel_front.ocpk" ^
  -TruckWheelRear "C:\local\models\wheel_rear.ocpk"
play-race.bat -SmokeTest -TruckBody "C:\local\models\truck_body.ocpk" -TruckWheel "C:\local\models\truck_wheel.ocpk"
play-race.bat -TruckBody "C:\local\models\body.ocpk" ^
  -TruckWheelFront "C:\local\models\wheel_front_left.ocpk" ^
  -TruckWheelFrontRight "C:\local\models\wheel_front_right.ocpk" ^
  -TruckWheelRear "C:\local\models\wheel_rear_left.ocpk" ^
  -TruckWheelRearRight "C:\local\models\wheel_rear_right.ocpk" ^
  -TruckManifest "C:\local\models\truck_manifest.json"
play-race.bat -TruckBody "C:\local\models\body.glb" -TruckWheel "C:\local\models\wheel.glb" ^
  -TruckManifest "C:\local\models\truck_manifest.json"
```

The native loader accepts raw `.glb`/`.gltf`, cooked JSON and OCPK assets (see
[docs/MODEL-SCENE-RUNTIME.md](MODEL-SCENE-RUNTIME.md)). The launcher forwards
each non-empty model option to the native client as `--model <id>=<path>` and to
`:race-demo:run` through `ORG_GRADLE_PROJECT_raceModel*` Gradle properties, so
paths with spaces work. The optional manifest is host-side only (it is not a
native `--model` asset) and is forwarded through
`ORG_GRADLE_PROJECT_raceModelManifest`. All options are optional and partial
configurations are valid:

| Launcher option | Native `--model` id | `:race-demo` CLI shortcut | System property | Role |
|---|---|---|---|---|
| `-TruckBody` | `truck_body` | `--truck-body` | `oncraft.race.model.body` | Player truck body (`truck-body`). |
| `-TruckWheel` | `truck_wheel` | `--truck-wheel` | `oncraft.race.model.wheel` | Generic wheel fallback for both axles. |
| `-TruckWheelFront` | `truck_wheel_front` | `--truck-wheel-front` | `oncraft.race.model.wheelFront` | Front-left wheel in manifest mode; front axle override without a manifest. |
| `-TruckWheelRear` | `truck_wheel_rear` | `--truck-wheel-rear` | `oncraft.race.model.wheelRear` | Rear-left wheel in manifest mode; rear axle override without a manifest. |
| `-TruckWheelFrontRight` | `truck_wheel_front_right` | `--truck-wheel-front-right` | `oncraft.race.model.wheelFrontRight` | Manifest front-right wheel model. |
| `-TruckWheelRearRight` | `truck_wheel_rear_right` | `--truck-wheel-rear-right` | `oncraft.race.model.wheelRearRight` | Manifest rear-right wheel model. |
| `-TruckManifest` | - (host only) | `--truck-manifest` | `oncraft.race.model.manifest` | Local-only JSON with model-frame wheel placements, wheel model metadata, bounds and local rotations. |

The host parser also accepts native-style `--model <id>=<path>` and
`--truck-body=<path>` spellings, rejects unknown ids/options and duplicate ids
(exit code `2`), and combines CLI values with system properties (CLI wins).
The manifest is read and validated at `:race-demo` startup; an unreadable file
or invalid JSON fails with exit code `2` in the same `race-demo:` error style.
The launcher's Gradle properties are `raceModelBody`, `raceModelWheel`,
`raceModelWheelFront`, `raceModelWheelRear`, `raceModelWheelFrontRight`,
`raceModelWheelRearRight` and `raceModelManifest`. Without the launcher:

```bat
gradlew.bat :race-demo:run --args="--model truck_body=C:\local\body.ocpk --model truck_wheel=C:\local\wheel.ocpk"
gradlew.bat :race-demo:run -PraceModelBody=C:\local\body.ocpk -PraceModelWheelFront=C:\local\wheel_front_left.ocpk -PraceModelWheelFrontRight=C:\local\wheel_front_right.ocpk -PraceModelWheelRear=C:\local\wheel_rear_left.ocpk -PraceModelWheelRearRight=C:\local\wheel_rear_right.ocpk -PraceModelManifest=C:\local\truck_manifest.json
gradlew.bat :race-demo:run --args="--truck-manifest C:\local\truck_manifest.json"
```

Without a manifest, physics wheels have no side: `truck_wheel_front` overrides
`truck_wheel` for front physics wheels (`wheel.position.z > 0`) and
`truck_wheel_rear` overrides it for rear physics wheels; the right-specific
slots are only selected by a manifest. With a manifest, each wheel's referenced
`wheelModels[]` entry resolves its model id by `axle` + `side` with this
precedence (entries with no configured path are skipped):

| Manifest wheel | Model id precedence |
|---|---|
| front + left | `truck_wheel_front` → `truck_wheel` |
| front + right | `truck_wheel_front_right` → `truck_wheel_front` → `truck_wheel` |
| rear + left | `truck_wheel_rear` → `truck_wheel` |
| rear + right | `truck_wheel_rear_right` → `truck_wheel_rear` → `truck_wheel` |

That keeps older manifest configurations working when only `truck_wheel` or
only `truck_wheel_front`/`truck_wheel_rear` are supplied. A wheel entry without
a `model` reference falls back to its `steered` flag (`truck_wheel_front` →
`truck_wheel` when steered; `truck_wheel_rear` → `truck_wheel` otherwise). A
wheel or body instance is emitted only when its resolved model id has a
configured path. Supplying a manifest without any body/wheel model path is
valid: it is parsed and validated, logs the manifest, and emits no model
instances.

### Optional local world environment

`:race-demo` can also publish one static imported world model as the native
`world` `--model` asset, replacing the placeholder arena visuals while keeping
the Jolt physics plane, race rules, checkpoints, car anchor and opponents
unchanged. All world options are optional; without them the default track and
snapshot stay byte-compatible with the arena.

```bat
play-race.bat -WorldModel "C:\local\world\world.ocpk" ^
  -WorldPosition "0,0.26,-30" -WorldYaw 0 -WorldScale 1
play-race.bat -WorldManifest "C:\local\world\world_manifest.json" ^
  -WorldPosition "0,0.26,-30"
gradlew.bat :race-demo:run --args="--world-manifest C:\local\world\world_manifest.json --world-position 0,0.26,-30"
```

| Launcher option | Native `--model` id | `:race-demo` CLI shortcut | System property | Role |
|---|---|---|---|---|
| `-WorldModel` | `world` | `--world-model` | `oncraft.race.world.model` | Local world model (`.glb`/`.gltf`, cooked JSON or OCPK). |
| `-WorldManifest` | - (host only) | `--world-manifest` | `oncraft.race.world.manifest` | Local-only world manifest emitted by the exporter; when `-WorldModel` is omitted, the cooked sibling `<file-stem>.ocpk` next to the manifest (or the manifest `file`) is used. |
| `-WorldPosition` | - (snapshot) | `--world-position x,y,z` | `oncraft.race.world.position` | Race-world position of the baked model origin in metres (default `0,0,0`). |
| `-WorldYaw` | - (snapshot) | `--world-yaw <degrees>` | `oncraft.race.world.yaw` | Yaw around `+Y` in degrees (default `0`). |
| `-WorldScale` | - (snapshot) | `--world-scale <factor>` | `oncraft.race.world.scale` | Uniform model scale, positive (default `1`). |

The host parser also accepts `--model world=<path>`, rejects duplicate/unknown
options and placement values without a world model or manifest (exit code `2`),
and reads the manifest at startup with the same validation style as the truck
manifest. The launcher forwards `world=<path>` to the native client and the
manifest/placement through `ORG_GRADLE_PROJECT_raceWorld*` Gradle properties
(`raceWorldModel`, `raceWorldManifest`, `raceWorldPosition`, `raceWorldYaw`,
`raceWorldScale`). The exported geometry is baked relative to the manifest
`origin`, so placement is race-world coordinates of that origin.

When a world model is configured, the scene omits the placeholder `ground`,
`wall-*` and `obstacle-*` entities from snapshots but still emits checkpoints,
the hidden/visible car anchor and opponents; the `world` model instance is
published first in `modelInstances` with layer `world`. A world-only
configuration keeps the placeholder `car` box visible as the fallback; importing
truck models hides it exactly as before.

### Bundled original Derby Banger package

`race-assets/cars/derby_banger/` contains the first original procedural car
package generated by `tools/blender/build_derby_banger.py`: `wheel.glb`, five
clean liveries (`body_rusty_rooster.glb`, `body_midnight_wrecker.glb`,
`body_toxic_lemon.glb`, `body_swamp_rat.glb`, `body_copperhead.glb`), five
damaged variants (`*_damaged.glb`), `truck_manifest.json`, and the
`oncraft.race-car` v1 description `derby_banger.race-car.json` (physics,
detachable panels, damage stages and livery list). It is never selected
automatically; run it explicitly from the repository root. The one-flag form
loads the whole package (`--truck-car` / launcher `-TruckCar`):

```bat
play-race.bat -TruckCar race-assets\cars\derby_banger\derby_banger.race-car.json
play-race.bat -TruckCar race-assets\cars\derby_banger\derby_banger.race-car.json ^
  -TruckLivery midnight_wrecker -TruckHealth 0.3
```

`--truck-car` reads the `oncraft.race-car` v1 spec and fills any unset
body/wheel/manifest slots from the spec's directory; `--truck-livery` selects a
livery (`visual.defaultLivery` by default) and `--truck-health` (`0..1`, default
`1.0`) selects the clean or damaged body stage from the damage thresholds.
Without a `--preset`, the spec's `physics` block drives the Jolt vehicle.
Explicit `--truck-body`/`--truck-wheel*`/`--truck-manifest` paths still override
the spec. The equivalent explicit form is:

```bat
play-race.bat -TruckBody race-assets\cars\derby_banger\body_rusty_rooster.glb ^
  -TruckWheel race-assets\cars\derby_banger\wheel.glb ^
  -TruckManifest race-assets\cars\derby_banger\truck_manifest.json
```

Add `-SmokeTest` for the headless check. Optional OCPK copies can be cooked
next to the sources into the git-ignored `cooked/` directory and used the same
way:

```bat
python tools\blender\cook_race_assets.py
play-race.bat -SmokeTest ^
  -TruckBody race-assets\cars\derby_banger\cooked\body_rusty_rooster.ocpk ^
  -TruckWheel race-assets\cars\derby_banger\cooked\wheel.ocpk ^
  -TruckManifest race-assets\cars\derby_banger\truck_manifest.json
```

Regenerate the GLB assets and manifest with
`blender --background --factory-startup --python tools/blender/build_derby_banger.py`.
The manifest has an empty `wheelModels` array because all four wheels share
`wheel.glb`; each wheel resolves through the generic `truck_wheel` slot and its
rolling radius comes from the manifest centre height (`0.35` m).

### Bundled original Vandal Coupe package

`race-assets/cars/vandal_coupe/` contains a mid-poly original two-door fastback
muscle coupe generated from the Baku (bpy-style) scripts in
`tools/baku/vandal_coupe/`: `wheel.glb` (shared by all four corners),
four clean liveries (`body_sunset_rebel.glb`, `body_midnight_viper.glb`,
`body_toxic_fury.glb`, `body_crimson_widow.glb`), four damaged variants
(`*_damaged.glb`), `truck_manifest.json`, and the `oncraft.race-car` v1
description `vandal_coupe.race-car.json` (RWD, 1120 kg, 2.70 m wheelbase,
1.62 m track, 31 named/detachable part nodes, 0.335 m wheel radius). It is
also never selected automatically:

```bat
play-race.bat -SmokeTest -TruckCar race-assets\cars\vandal_coupe\vandal_coupe.race-car.json
play-race.bat -TruckCar race-assets\cars\vandal_coupe\vandal_coupe.race-car.json ^
  -TruckLivery toxic_fury -TruckHealth 0.4
python tools\blender\cook_race_assets.py --car-dir race-assets\cars\vandal_coupe
```

Regenerate the package (wheel, clean/damaged bodies for all liveries, manifest
and spec) through the Baku CLI (Blender 5.x; session name is arbitrary):

```bat
ba --session oncraft-mid script tools\baku\vandal_coupe\build_assets.js ^
  --root . --module_paths tools\baku\vandal_coupe
```

`tools/baku/vandal_coupe/export.js` writes `truck_manifest.json` and
`vandal_coupe.race-car.json` via `fs.write`, so `--root` must be the repository
root. The `.glb` files contain no textures or images (procedural PBR materials
only); optional OCPK copies go to the git-ignored `cooked/` directory.

### Bundled original Scorpione RS package

`race-assets/cars/scorpione_rs/` contains an original wedge fastback rally coupe
with a mid-rear supercharged engine, generated from the Baku scripts in
`tools/baku/scorpione_rs/`: `wheel.glb` (shared by all four corners), four clean
liveries (`body_rosso_furia.glb`, `body_blu_corsa.glb`, `body_giallo_sole.glb`,
`body_bianco_neve.glb`), four damaged variants (`*_damaged.glb`),
`truck_manifest.json`, and the `oncraft.race-car` v1 description
`scorpione_rs.race-car.json` (RWD, 1060 kg, 2.46 m wheelbase, 1.63 m track,
32 named/detachable part nodes, 0.335 m wheel radius). The body shell is the
master part; every bolt-on detail references an explicit anchor in
`body_mounts.json` (`oncraft.body-mounts` v1, schema `visual.mounts`), intended
for part swapping and visual tuning. It is never selected automatically:

```bat
play-race.bat -SmokeTest -TruckCar race-assets\cars\scorpione_rs\scorpione_rs.race-car.json
play-race.bat -TruckCar race-assets\cars\scorpione_rs\scorpione_rs.race-car.json ^
  -TruckLivery blu_corsa -TruckHealth 0.4
python tools\blender\cook_race_assets.py --car-dir race-assets\cars\scorpione_rs
```

Regenerate the package (wheel, clean/damaged bodies for all liveries, manifest,
spec and body mounts) through the Baku CLI:

```bat
ba --session oncraft-mid script tools\baku\scorpione_rs\build_assets.js ^
  --root . --module_paths tools\baku\scorpione_rs
```

`export.js` writes `truck_manifest.json`, `scorpione_rs.race-car.json` and
`body_mounts.json` via `fs.write`, so `--root` must be the repository root; it
also checks that the built objects match every entry in `PARTS`. The `.glb`
files contain no textures or images (procedural PBR materials only); optional
OCPK copies go to the git-ignored `cooked/` directory.

### Optional local truck manifest

`--truck-manifest <path>` (or `--truck-manifest=<path>`,
`-Doncraft.race.model.manifest=<path>`, Gradle `-PraceModelManifest=<path>`,
launcher `-TruckManifest <path>`) adds an optional local-only JSON manifest that
describes the imported model's own wheel placements. It lets the rendered
wheels stay aligned with an imported body whose wheel count or axle spacing does
not match Jolt's four-wheel physics vehicle. The manifest is never required;
keep user-supplied manifests outside version control (the generated Derby
Banger manifest above belongs to the repository's own original asset package).
The schema is:

```json
{
  "wheelModels": [
    {
      "file": "wheel_front_left.glb",
      "axle": "front",
      "side": "left",
      "bounds": {"min": [-0.15, -0.5, -0.5], "max": [0.15, 0.5, 0.5]}
    },
    {
      "file": "wheel_front_right.glb",
      "axle": "front",
      "side": "right",
      "bounds": {"min": [-0.15, -0.5, -0.5], "max": [0.15, 0.5, 0.5]}
    },
    {
      "file": "wheel_rear_left.glb",
      "axle": "rear",
      "side": "left",
      "bounds": {"min": [-0.15, -0.5, -0.5], "max": [0.15, 0.5, 0.5]}
    },
    {
      "file": "wheel_rear_right.glb",
      "axle": "rear",
      "side": "right",
      "bounds": {"min": [-0.15, -0.5, -0.5], "max": [0.15, 0.5, 0.5]}
    }
  ],
  "wheels": [
    {
      "index": 0,
      "axle": "front",
      "side": "left",
      "center": [0.9, 0.5, -2.0],
      "steered": true,
      "model": "wheel_front_left.glb",
      "rotation": [0, 0, 0, 1]
    },
    {
      "index": 1,
      "axle": "rear",
      "side": "right",
      "center": [-0.9, 0.5, 2.0],
      "steered": false,
      "model": "wheel_rear_right.glb"
    }
  ]
}
```

- `wheels` is a required array. Each entry requires a finite `center` array of
  three numbers `[x, y, z]` in the imported model frame (metres, origin on the
  model ground origin, `+X` right, `+Y` up, `-Z` forward). Optional `index` is
  a unique non-negative integer used for the instance id
  `truck-wheel-<index>` (defaults to the list position). Optional `steered`
  defaults to `axle == "front"`; otherwise it is a boolean. Optional `model`
  names the wheel model asset and must match a `wheelModels[].file` entry;
  an unknown `model` filename or a reference with no matching `wheelModels`
  entry is a validation error (exit code `2`). Optional `rotation` is a finite
  unit quaternion `[x, y, z, w]` (default `[0, 0, 0, 1]`, tolerance `1e-3`,
  normalized on load).
- `wheelModels` is optional. When present, each entry requires a unique
  non-blank `file`, `axle` (`front` or `rear`), `side` (`left` or `right`) and
  finite `bounds.min`/`bounds.max` arrays of three numbers. The visual wheel
  radius is `max(|min.y|, |max.y|)` from the wheel's referenced `model` entry,
  falling back to `abs(center.y)` and then the physics vehicle wheel radius.
  Unknown fields are ignored.

With a manifest, the body instance keeps the same chassis pose, ground plane
(`bodyGroundOffsetY(vehicleConfig)`) and `R_chassis * Ry(PI)` rotation as
without a manifest. Wheels are taken from the manifest instead of the physics
wheel list: each resolved center is placed at
`bodyWorldPosition + bodyModelRotation * center`, and its model id resolves
from the referenced `wheelModels[]` entry's `axle` + `side` using the
precedence above (entries with no resolved path are skipped). Steered wheels
steer by `Ry(-appliedSteer * maxSteerAngle)` around local Y; non-steered wheels
do not steer. Rolling spin is accumulated deterministically on the fixed 60 Hz
tick as `forwardSpeed / visualWheelRadius * dt` per manifest wheel and reset to
zero on `R`; the spin state holds
`max(manifest wheel count, physics wheel count)` entries. The per-wheel local
quaternion is applied rightmost so the final wheel rotation is
`R_body * Ry(steer) * Rx(-spin) * R_wheel_local` (quaternion composition
`q_body * q_steer * q_spin * q_wheel_local`). Without a manifest, the original
physics-wheel layout and behavior are unchanged.

### Model contract and coordinates

The published channel is the additive schema-v1 `RenderSnapshot.modelInstances`
field. Each entry uses the normal render contract: `id`, `modelId`, `position`
(world metres, `Double`, Y up), `rotation` (YXZ Euler radians: `x` pitch,
`y` yaw, `z` roll), `scale` (`1,1,1`), `layer="car"` and omitted `tint`/
`emissive`. `truck-body` is always the body id. Without a manifest, wheel ids
are `truck-wheel-<index>` in `vehicleConfig.wheels` order; with a manifest, they
are `truck-wheel-<manifest index>` (the entry's `index`, defaulting to its list
position) in manifest order. Example for the default four-wheel config:

```json
{
  "modelInstances": [
    {
      "id": "truck-body",
      "modelId": "truck_body",
      "position": {"x": 0.0, "y": 0.1398, "z": -30.0},
      "rotation": {"x": 0.0, "y": 3.141592653589793, "z": 0.0},
      "scale": {"x": 1.0, "y": 1.0, "z": 1.0},
      "layer": "car"
    },
    {
      "id": "truck-wheel-0",
      "modelId": "truck_wheel_front",
      "position": {"x": -0.85, "y": 0.4898, "z": -28.55},
      "rotation": {"x": 0.0, "y": 3.141592653589793, "z": 0.0},
      "scale": {"x": 1.0, "y": 1.0, "z": 1.0},
      "layer": "car"
    }
  ]
}
```

(The shown numbers are rounded default start-pose values at `(0, 1.15, -30)`;
the actual snapshot contains the body and all four wheels.) When no model path is configured
`modelInstances` is empty and omitted from JSON, preserving the legacy snapshot
byte-for-byte. The placeholder `car` entity and ghost-bot boxes remain in the
entity list so the entity contract and the chase camera's `targetId="car"`
stay unchanged; when at least one truck `modelInstance` is published, the
player `car` entity keeps its id, position and rotation as the camera anchor
but gets zero scale (`0,0,0`), so the red placeholder box draws no pixels
while the imported truck and wheel instances are the visible vehicle. Ghost
bot boxes are unaffected.

Model asset conventions (metres, right-handed, authoring contract):

- Body model: origin on the ground at the truck origin, `+Y` up, `-Z` forward,
  `+X` right.
- Wheel model: separate GLB per axle or one shared wheel; origin at the wheel
  centre, same axes, axle (rolling axis) along `X`. The demo uses the same
  orientation for left and right wheels without mirroring, so a shared model
  should be symmetric across its `X` axle plane.
- Physics chassis frame is different: Jolt uses `+Z` forward, `+Y` up and
  therefore `-X` as the physical right. The model-to-chassis basis change is
  `M = Ry(PI)` (`diag(-1, 1, -1)`): model `-Z` forward maps to chassis `+Z`,
  model `+X` right to chassis `-X`.
- Render rotations compose as `R = Ry(yaw) * Rx(pitch) * Rz(roll)`. The body
  instance rotation is `R_phys * Ry(PI) = Ry(yaw + PI) * Rx(-pitch) * Rz(-roll)`
  (away from gimbal lock), so the body model follows the physics pose.
- Wheel centre position is the chassis pose applied to the chassis-local offset
  `(wheel.position.x, wheel.position.y - restingSuspension, wheel.position.z)`.
  Jolt does not expose a public live suspension-length query, so the visual
  suspension length is the static estimate
  `clamp(suspensionMaxLength - g / (2*pi*suspensionFrequencyHz)^2, min, max)`
  with `g = 9.81` (within roughly 1 cm of the settled default vehicle). The
  body model's local ground offset Y is the lowest wheel contact plane:
  `min(wheel.position.y - restingSuspension - wheel.radius)`, so body origin
  and wheel bottoms share one plane. With a manifest, the body pose is
  unchanged and each manifest wheel center is placed at
  `bodyWorldPosition + bodyModelRotation * center` instead.
- Front wheels are physics wheels with `wheel.position.z > 0` (the same rule
  Jolt uses for steering); in manifest mode `steered` (defaulting to
  `axle == "front"`) and the referenced `wheelModels[]` entry's `axle`+`side`
  select model id resolution; the wheel's `steered` flag still controls
  steering. Positive `appliedSteer` turns physical right; because positive
  rotation about chassis `+Y` turns `+Z` towards physical left `+X`, visual
  steering is `Ry(-appliedSteer * maxSteerAngle)` around local `Y` for
  front/steered wheels only.
- Wheel rolling is accumulated deterministically on the fixed 60 Hz physics
  tick as `spin += forwardSpeed / radius * dt` for each player wheel (only when
  models are configured), and reset to zero on `R`. In manifest mode the radius
  is the referenced `wheelModels[]` entry's visual radius per manifest wheel
  list position (see above); without a manifest it is `wheel.radius`. Forward
  rolling is `Rx(-spin)` in the model frame; the final wheel rotation is
  `R_body * Ry(steer) * Rx(-spin) * R_wheel_local` (rear `steer = 0`,
  `R_wheel_local` from the wheel's `rotation` quaternion).
- Models are unskinned instances (no LOD, no CSM shadow casting, no full
  material graph); tint/emissive are not used by the race demo.

## Controls

| Input | Action |
|---|---|
| `W` | Throttle forward. |
| `S` | Throttle reverse / brake. |
| `A` / `D` | Steer left / right. |
| `Space` | Handbrake. |
| `R` | Reset the race: player and opponents return to the start grid, lap progress and timers restart, and the countdown replays when configured. |

The native client sends `SET_VEHICLE_INPUT` when a key changes and repeats the
current input as a 15 Hz heartbeat. Space HUD actions are not reachable in
`--race` mode; the same keys keep their old meaning without `--race`.

In the window, `--race` replaces the spacecraft cockpit with a compact race
HUD driven by the additive `raceHud` field of the snapshot: current lap/total
laps, position/total cars, next checkpoint, speed in km/h, best/last lap times
and a countdown/finish banner (values only from the snapshot; no mock numbers).
A race snapshot without `raceHud` draws no HUD at all instead of falling back
to the spacecraft panels. `--race` also switches the sky pass from the space
sky (`sky.wgsl` plus the layered star/nebula atlases) to the analytic outdoor
atmosphere (`atmosphere.wgsl`, no textures). The presentation model still
drives input and overlays. The defaults can be overridden with two
window-only flags: `--no-hud` hides the built-in HUD (space or race), and
`--sky space|atmosphere` (`outdoor` is an alias) selects the sky pass
explicitly; an explicit `--sky` wins over the `--race` default. Headless
bridge runs keep the original space-sky default. Window frames also enable the
renderer's FXAA edge pass by default so truck and track silhouettes are not
stair-stepped; `--no-fxaa` restores the exact un-antialiased path for
comparisons. HUD/overlay text is drawn after FXAA and is unaffected. Because
`--demo` cannot be combined with `--race`, previewing a race snapshot without a
live bridge passes the flags explicitly (the snapshot itself selects the race
HUD):

```bat
oncraft-native.exe --window --demo --scene race-snapshot.json ^
  --model truck_body=C:\local\body.ocpk --model truck_wheel=C:\local\wheel.ocpk ^
  --sky atmosphere
```

## What the demo is

- `:race-demo` starts `JoltPhysicsWorld` + `RaceTrack` + `RaceSimulation`
  directly. It does **not** call `RootSlices.bootstrap` and does not load
  content, saves, quests or the space session.
- Physics runs at a fixed 60 Hz. Snapshots are published at 30 Hz with a
  monotonic `sequence` and `tick`.
- The snapshot uses `systemId="race-demo"` with empty `ships`/`bodies`. Base
  visible geometry is in the additive `entities` channel:
  ground slab, four boundary walls, two obstacles, four checkpoint pads and
  the car as a red `BOX`. With `-Doncraft.race.bots=N`, up to three coloured
  ghost-car boxes are appended after the player car. With optional truck model
  paths, the imported body and wheels are additionally published through
  `modelInstances` as described above.
- The camera is `CHASE` with `targetId="car"`, `distance=12` and `height=5`.
- Checkpoints are evaluated in order by `RaceSimulation`; the next pad is
  highlighted green.
- `RaceDemoSimulation` feeds the Jolt progress into the pure `:race-rules`
  `RaceSession`. Race events (phase, lap, best lap, finish and standings) are
  logged, and the snapshot carries them in the additive `raceHud` object
  (`speed`, `nextCheckpointId`, `lapsCompleted`, `lapCount`, `phase`,
  `countdownRemainingTicks`, `lastLapTicks`, `bestLapTicks`, `playerFinished`,
  `position`, `totalCars`) which the native race HUD renders. The default demo
  race is one lap with no countdown; both are configurable in code.
- Transport is schema-v1 JSON Lines. Binary schema v2 does not carry entities,
  the camera or `raceHud` yet, so the race demo must use the default JSON
  transport.

## Race rules and AI opponents

The tick-driven rules and driver live in `:race-rules`; see
[docs/RACE-RULES.md](RACE-RULES.md). AI opponents are off by default and opt-in
through a system property:

```bat
gradlew.bat :race-demo:run -Doncraft.race.bots=2
```

The value must be `0..3`. `RaceDemoSimulation` also accepts `botCount` and a
custom `RaceRulesConfig` directly for tests. When setting the property for
`play-race.bat`, pass it through the JVM:

```bat
set JAVA_TOOL_OPTIONS=-Doncraft.race.bots=2
play-race.bat
```

Each bot owns an independent `RaceSimulation` on the same track and starts from
a fixed grid offset. Cars do not collide with other cars, so opponents are
ghost cars: they only share the track and the race classification. They appear
as stable `bot-1`, `bot-2`, `bot-3` entities with distinct colours; the chase
camera stays on the player's red `car`.

## What the demo is not

- No damage, deformation, engine sound, minimap, full lap-time history or
  menus/multiplayer. AI opponents are the simple opt-in waypoint ghosts
  described above, not a racing AI. Imported truck models are opt-in local
  assets; without them the demo has no car model or wheels.
- The optional truck visuals use static rest-suspension offsets and accumulated
  forward-speed rolling rather than live per-wheel Jolt suspension/spin
  queries; there is no wheel slip, spring compression, airborne wheel droop or
  Ackermann steering correction. The optional manifest only changes rendered
  wheel placement/model/radius/steering/local rotation; Jolt physics remains on
  its configured wheel layout, and manifest wheels are not used for contact,
  forces or collision. Right-specific wheel slots are only used in manifest
  mode; physics-only mode has no left/right wheel distinction.
- No terrain, banked corners or mesh track: the venue is a flat rectangle with
  box walls and obstacles.
- No save/replay integration: a race session is not persisted.
- No gameplay changes to the space bridge, editor or scene formats.

## Smoke test

```bat
play-race.bat -SmokeTest
```

An invalid or unreadable `--truck-manifest` exits with code `2` before the
server starts; check the `race-demo:` error line in `bridge.err.log`/
`bridge.out.log`. A manifest supplied without any model asset path is valid
and emits no `modelInstances`.

The smoke run starts the race demo and runs:

```text
oncraft-native.exe --race --connect-seconds 4 --presentation --port 4747
```

without a window. It asserts a `state:`/`final:` line with
`system=race-demo` and a non-zero `entities=` count, prints `SMOKE PASS` and
exits `0`. If any `-Truck*` model option is supplied, it also asserts a
non-zero `modelInstances=` count in the same headless snapshot (the native
client must load the supplied model assets for that check to pass). Any build,
connection or assertion failure prints `SMOKE FAIL` and exits `1`. The demo is
always stopped afterwards.

## Portable Windows package

Workstream K adds a self-contained Windows x86-64 archive for the race demo with
the Forza preset selected:

```bat
gradlew.bat :packaging:distZip
```

The zip is written to
`packaging\build\distributions\oncraft-race-demo-<version>-windows-x64.zip` and
contains one top-level directory:

```text
play-forza.bat                       launcher (uses the bundled preset)
scripts\Start-OnCraftPortable.ps1    portable launcher implementation
app\bin\, app\lib\                   :race-demo installDist output and jars
runtime\                             bundled minimal OpenJDK jlink image
oncraft-native.exe                   release cargo build of oncraft-native
config\forza-superbee.preset.json    Forza telemetry preset
licenses\OPENJDK-RUNTIME-NOTICE.txt  bundled runtime GPLv2+CE notice summary
README.txt                           requirements, controls, preset notes
manifest.sha256                      sorted SHA-256 of every packaged file
```

Task graph:

```text
:packaging:distZip
  -> :race-demo:installDist          (bin scripts + lib jars, including Jolt)
  -> :packaging:cargoBuildNative     (cargo build --release -p oncraft-native)
  -> :packaging:buildRuntimeImage    (jdeps module scan + jlink runtime image)
  -> :packaging:classes
```

`:packaging:buildRuntimeImage` resolves a full JDK 17+ from `JAVA_HOME` (then
the Gradle JVM's `java.home`), fails clearly if `jlink` or `jdeps` is missing,
runs `jdeps --print-module-deps` over the installed `:race-demo` jars and
builds `runtime/` with `jlink --strip-debug --no-header-files --no-man-pages`.
The image includes the JDK `NOTICE` and the generated `legal/` files.

Extract anywhere and run `play-forza.bat`; the launcher resolves everything
from `%~dp0`/`$PSScriptRoot` and accepts the same switches as the repository
launcher (`-SmokeTest`, `-Port`, `-Backend`, `-Adapter`, `-NoVsync`,
`-NoAudio`, `-Preset`). It runs `runtime\bin\java.exe` from the package, so no
system JDK is required; if `runtime\` is removed it falls back to JDK 17+ from
`JAVA_HOME`, `PATH` or the usual install locations. Logs go to
`.run\logs\<stamp>-<pid>\` inside the extracted directory.

The bundled runtime is an unmodified OpenJDK/Temurin image under GPLv2 with
the Classpath Exception; it is not part of the Apache-2.0 OnCraft code. This is
a scoped licensing exception documented in `docs/LICENSING.md` and
`docs/THIRD-PARTY.md`; keep `runtime\NOTICE`, `runtime\legal\` and
`licenses\OPENJDK-RUNTIME-NOTICE.txt` with the package. `dist.ps1` accepts an
optional `-RuntimeImage <dir>` (or `-BundleRuntime` for
`packaging\build\runtime-image`) to copy the same image into a native
distribution.

The archive is deterministic where the JDK zip API allows it: entries are
written in sorted order with a fixed 1980-01-01 DOS timestamp, a fixed DEFLATE
level and no extra fields; `manifest.sha256` is generated from the actual bytes.
The file set and hashes are stable, but the compressed byte stream depends on
the zlib implementation of the JDK that built the archive and the runtime image
depends on the host JDK build, so compare extracted contents rather than raw
zip bytes across JDKs. The package is Windows x86-64 only; unit tests for the
layout, launcher, runtime tooling, manifest and duplicate rejection run without
a GPU via `gradlew.bat :packaging:test`.

## Troubleshooting

**Port already occupied** — the launcher exits with code `2` before starting
anything. Stop the previous bridge/race demo or use `play-race.bat -Port 4748`.
Check with `Get-NetTCPConnection -LocalPort 4747 -State Listen`.

**Jolt is unavailable** — `:physics-jolt` is Windows x86-64 only. Its native
DLL is extracted on first use; the demo exits with a Jolt error on other
platforms.

**Window is black or the car does not move** — check `client.err.log` for
adapter or shader errors and `bridge.out.log` for the periodic
`race-demo: tick=... speed=...` line. Try `play-race.bat -Backend gl` or
`-Backend vulkan`. The demo still simulates when no client is connected, so a
stale connection can be closed and reconnected.

**Keys do nothing** — the window must be focused. `--race` is a client input
mode; without it the same keys retain their space HUD meaning.

**Processes outlive the window** — the launcher stops the demo tree in its
`finally` block. If a leftover JVM still owns the port:

```powershell
Get-NetTCPConnection -LocalPort 4747 -State Listen |
    ForEach-Object { Stop-Process -Id $_.OwningProcess -Force }
```

## Logs

The launcher writes under `.run/logs/<yyyyMMdd-HHmmss>-<launcher pid>/`:
`bridge-build.*.log`, `bridge.*.log` (the race demo), `build.*.log`,
`client.*.log` and `smoke.*.log` during a smoke run.

## Next step

The race HUD (speed, lap, position, next checkpoint, lap times,
countdown/finish) is driven by the additive `raceHud` snapshot field; the
legacy space cockpit and space sky are suppressed in `--race` window mode and
can be hidden/overridden via `--no-hud`/`--sky`; window frames enable FXAA by
default (`--no-fxaa` opts out). The placeholder `car` box is hidden visually
via zero scale whenever truck models are published while staying the
chase-camera anchor; an explicit renderer visibility flag would be a cleaner
future alternative. None of this changes the frozen protocol contract: the
entity, `modelInstances` and `raceHud` channels are additive schema-v1 JSON
fields (binary v2 does not carry them yet). An optional local world environment
can now be published as the static `world` model instance from an exported
world manifest/OCPK while keeping the flat Jolt arena physics, checkpoints and
race rules unchanged. Live wheel suspension queries and per-wheel angular
velocity are still follow-up improvements to the static visual approximation;
the next world/road steps are real collision/terrain surfaces and finer
placement alignment for exported road slices.
