# Forza telemetry and vehicle estimation

`:forza-telemetry` turns an already recorded Forza Horizon 5/6 session into an approximate
Jolt vehicle preset for the race demo. It runs on a plain JVM: no game, GPU, renderer or Jolt
native call is needed for parsing and analysis. Jolt is only touched by `JoltPresetMapper` and
the optional headless smoke test.

```text
FH5/FH6 Data Out UDP (324 bytes) --record--> coach JSONL --analyse--> preset.json
                                                        |
                                                        +--> JoltVehicleConfig (:physics-jolt)
```

## Packet layout (FH5/FH6, 324 bytes, little-endian)

The game does not include an explicit packet version. Detection is by length. FH5 and FH6 share
the 324-byte layout; the 232-byte FM6/FH2 and 311-byte FM7/FH3 layouts are recognised only to
reject them with a clear reason.

| Offset | Size | Type | Field |
|---:|---:|---|---|
| 0 | 4 | u32 | `IsRaceOn` |
| 4 | 4 | u32 | `TimestampMS` |
| 8 | 4 | f32 | `EngineMaxRpm` |
| 12 | 4 | f32 | `EngineIdleRpm` |
| 16 | 4 | f32 | `CurrentEngineRpm` |
| 20 | 12 | 3 x f32 | `Acceleration` XYZ |
| 32 | 12 | 3 x f32 | `Velocity` XYZ |
| 44 | 12 | 3 x f32 | `AngularVelocity` XYZ |
| 56 | 12 | 3 x f32 | `Yaw`, `Pitch`, `Roll` |
| 68 | 16 | 4 x f32 | `NormalizedSuspensionTravel` FL/FR/RL/RR |
| 84 | 16 | 4 x f32 | `TireSlipRatio` |
| 100 | 16 | 4 x f32 | `WheelRotationSpeed` (rad/s) |
| 116 | 16 | 4 x i32 | `WheelOnRumbleStrip` |
| 132 | 16 | 4 x f32 | `WheelInPuddleDepth` |
| 148 | 16 | 4 x f32 | `SurfaceRumble` |
| 164 | 16 | 4 x f32 | `TireSlipAngle` |
| 180 | 16 | 4 x f32 | `TireCombinedSlip` |
| 196 | 16 | 4 x f32 | `SuspensionTravelMeters` |
| 212 | 4 | i32 | `CarOrdinal` |
| 216 | 4 | i32 | `CarClass` |
| 220 | 4 | i32 | `CarPerformanceIndex` |
| 224 | 4 | i32 | `DrivetrainType` (0 FWD, 1 RWD, 2 AWD) |
| 228 | 4 | i32 | `NumCylinders` |
| 232 | 12 | bytes | `HorizonPlaceholder` |
| 244 | 12 | 3 x f32 | `Position` XYZ (metres, Y up) |
| 256 | 4 | f32 | `Speed` (m/s) |
| 260 | 4 | f32 | `Power` (W) |
| 264 | 4 | f32 | `Torque` (Nm) |
| 268 | 16 | 4 x f32 | `TireTemp` |
| 284 | 4 | f32 | `Boost` |
| 288 | 4 | f32 | `Fuel` |
| 292 | 4 | f32 | `DistanceTraveled` |
| 296 | 4 | f32 | `BestLap` |
| 300 | 4 | f32 | `LastLap` |
| 304 | 4 | f32 | `CurrentLap` |
| 308 | 4 | f32 | `CurrentRaceTime` |
| 312 | 2 | u16 | `LapNumber` |
| 314 | 1 | u8 | `RacePosition` |
| 315 | 1 | u8 | `Accel` |
| 316 | 1 | u8 | `Brake` |
| 317 | 1 | u8 | `Clutch` |
| 318 | 1 | u8 | `HandBrake` |
| 319 | 1 | u8 | `Gear` |
| 320 | 1 | i8 | `Steer` |
| 321 | 1 | i8 | `NormalizedDrivingLine` |
| 322 | 1 | i8 | `NormalizedAIBrakeDifference` |
| 323 | 1 | padding | ignored |

`ForzaPacketParser.parse(bytes)` decodes every field. Any float that is NaN or infinite rejects
the whole packet; short, long and legacy packets are rejected with a reason. `ForzaPacketFormat`
reports the detected layout.

## Coach JSONL keys

The importer reads the frozen coach format. Unknown keys (including nested `raw`/`derived`
objects) are ignored. Missing keys become `null` and trigger a documented fallback.

| Key | Type | Meaning |
|---|---|---|
| `rpm` | number | current engine rpm |
| `rpm_max` | number | reported maximum rpm |
| `speed_ms` | number | vehicle speed, m/s |
| `gear` | integer | gear (0 is reverse/neutral for the estimator) |
| `accel` | number | throttle input, 0..1 (`throttle` is also accepted) |
| `brake` | number | brake input, 0..1 |
| `steer` | number | steering input, -1..1 |
| `power_w` | number | reported power, W |
| `torque_nm` | number | reported torque, Nm |
| `wheel_speed` | 4 numbers | wheel rotation speed, rad/s |
| `pos` | 3 numbers | world position [x, y, z], metres |
| `dist` | number | distance travelled, metres |
| `ts_ms` | integer | packet/session timestamp, ms |
| `lap` | integer | lap number |
| `class` | integer | Forza car class |
| `pi` | integer | performance index |
| `drivetrain` | integer | 0 FWD, 1 RWD, 2 AWD |
| `ordinal` | integer | car ordinal |
| `slip` | 4 numbers | combined tire slip |
| `tire_temp` | 4 numbers | tire temperatures |
| `t` | number | alternative time, seconds |
| `game` | string | `FH5` or `FH6` |

`ForzaSessionReader` sorts frames by `ts_ms`, else `t * 1000`, else a synthetic 60 Hz index;
ties keep file order. It records how many frames arrived out of order. Warmup frames before
`first_timestamp + warmupMillis` are removed from the analysable view (the default is 2000 ms).
Laps are grouped by the recorded `lap` value; missing lap numbers use group `0`. The estimator
only sees the analysable frames, but `frames` still contains the full sorted session.

## Estimator formulas

All values are deterministic and finite-checked. There is no wall clock and no random source.

### Engine

* **Max power**: 99th percentile of `power_w`; if missing, `torque_nm * rpm * 2*pi/60`.
  Converted to hp with 1 hp = 745.699872 W.
* **Max torque**: 99th percentile of `torque_nm`; if missing, derived from power/rpm.
* **Max rpm**: max of reported `rpm_max` and observed `rpm`; fallback 6500 rpm.
* **Idle rpm**: minimum observed rpm above 300; fallback 15 % of max rpm, clamped to
  600..1400 rpm. A race recording rarely idles, so this value is low confidence.

### Wheel radius

For each sample with `speed_ms > 5`, finite wheel speed and mean absolute slip <= 0.12:

```text
radius_i = speed_ms / mean(|wheel_omega_1..4|)
wheel_radius = median(radius_i)   // accepted range 0.15..0.60 m
```

Fallback: 0.35 m with confidence 0.10.

### Gear ratios

For each non-slip sample in a forward gear above 800 rpm:

```text
engine_rad_s = rpm * 2*pi/60
ratio_gear  = engine_rad_s / mean(|wheel_omega|)
```

Each gear uses the median of its samples (accepted range 0.4..40). **Absolute ratio** is
engine rad/s per wheel rad/s. The preset also contains **relativeRatio** = ratio divided by the
top-gear ratio, so the top gear is exactly 1.0. The preset shows both forms and the note is
repeated in `drivetrain.gearRatiosNote`.

### Mass and drag area

Samples need `throttle > 0.5`, `speed > 5 m/s`, finite speed and a central-difference
acceleration `a = dv/dt`:

```text
power_w / v = m * a + 0.5 * rho * CdA * v^2 + Crr * m * g
y = power_w / v,  x = [a, v^2, 1]
[ m, 0.5*rho*CdA, Crr*m*g ] = least squares(x, y)
```

The fit is repeated up to three times, discarding residuals beyond 3 x 1.4826 x MAD. At least
six rows are required, and each fitted coefficient must be physically plausible
(400..3500 kg, 0.1..3.0 m^2). `rho = 1.225 kg/m^3`, `g = 9.81 m/s^2`. The preset records
`fitSamples` and `fitR2`.

If `power_w` is missing, the fallback uses wheel force from engine torque and the estimated
gear ratio:

```text
wheel_force = torque_nm * absolute_gear_ratio / wheel_radius * 0.90
```

If there are still fewer than six rows, mass comes from a generic class/PI placeholder
(850..2300 kg) and CdA is 0.70 m^2, both with confidence 0.10. The placeholder is not a car
database.

### Rolling resistance and brakes

* **Rolling resistance**: median of coast samples (`throttle < 0.05`, `brake < 0.05`,
  `speed > 8`) after removing drag: `(decel - 0.5*rho*CdA*v^2/m) / g`, clamped to
  0.004..0.06. If there are not enough coast samples, the constant term of the mass fit is
  used: `Crr = b / (m*g)`.
* **Brake torque**: for `brake > 0.5` samples, remove drag and rolling from the measured
  deceleration, multiply by mass and wheel radius, then divide by four wheels and by the brake
  input. The preset stores a **per-wheel** torque matching `JoltVehicleConfig.brakeTorque`.
  Clamped to 100..20000 Nm. Fallback: 0.5 g total deceleration split over four wheels.
* **Max decel**: observed braking deceleration / g.

### Tire grip and downforce trend

Curvature is derived from three consecutive `pos` samples (X/Z plane). For each segment:

```text
turn       = wrapped(heading_i - heading_{i-1})
curvature  = |turn| / segment_length
lateral_a  = v^2 * curvature
```

Samples with `v` in 5..120 m/s and curvature <= 0.5 are fitted with:

```text
lateral_a = a0 + a1 * v^2
grip      = a0 / g            // clamped 0.4..2.0
downforce_trend = a1          // clamped 0..0.02, unit 1/m
```

`downforce_trend` is only a **trend**, not a downforce map: it is the slope of lateral
acceleration against speed squared. If the fit has fewer than eight rows or a non-positive
intercept, grip falls back to the 90th percentile of `lateral_a / g` and the trend is 0.

### Max steer

Using the same position headings and a bicycle model:

```text
yaw_rate = turn / dt
delta    = atan(yaw_rate * wheelbase / v)
max_steer = median(|delta| / |steer|)   // samples with |steer| > 0.4
```

Clamped to 15..50 degrees. Fallback: 35 degrees.

### Chassis dimensions

Chassis length/width/height/wheelbase are **generic placeholders** from the Forza class and
performance index, not measurements of the recorded car. The preset marks
`chassis.approximate = true`. They exist only so a valid Jolt box and wheel layout can be built.

## Preset schema v1

`ForzaCarPreset` is camel-case JSON with a fixed property order. It has no timestamps, absolute
paths or random data, so the same session always produces byte-identical JSON. Every estimate
is a `{ value, unit, samples, confidence, method }` object.

Skeleton:

```json
{
  "schemaVersion": 1,
  "generator": "oncraft-forza-telemetry/1",
  "source": { "game": "FH5", "frames": 0, "analysedFrames": 0, "laps": 0,
              "durationSeconds": 0.0, "carOrdinal": null, "carClass": null,
              "performanceIndex": null, "drivetrainType": null },
  "engine": { "maxPower": {}, "maxTorque": {}, "maxRpm": {}, "idleRpm": {} },
  "drivetrain": { "wheelRadius": {}, "gearRatios": [], "gearRatiosNote": "" },
  "massAndDrag": { "mass": {}, "dragArea": {}, "rollingResistance": {},
                   "fitSamples": 0, "fitR2": 0.0 },
  "brakes": { "brakeTorque": {}, "maxDecelG": {} },
  "tires": { "gripCoefficient": {}, "downforceTrend": {}, "maxSteerAngle": {} },
  "chassis": { "lengthM": 0.0, "widthM": 0.0, "heightM": 0.0, "wheelbaseM": 0.0,
               "approximate": true, "method": "" },
  "warnings": []
}
```

`confidence` is 0..1 and combines sample count with fit quality. It is a hint, not a guarantee.

## Jolt mapping

`JoltPresetMapper.toVehicleConfig(preset)` builds an additive `JoltVehicleConfig`:

| Preset | Jolt config |
|---|---|
| `mass` | `mass` |
| chassis length/width/height | `JoltVehicleChassis.Box` half-extents |
| wheel radius + wheelbase | four `JoltWheelConfig` positions/radii |
| `maxTorque`, `maxRpm`, `idleRpm` | engine torque/rpm |
| per-wheel `brakeTorque` | `brakeTorque` |
| `maxSteerAngle` | `maxSteerAngle` (radians) |
| `gripCoefficient / 1.2` | `wheelFriction` multiplier on Jolt's base tire curve |
| absolute gear ratios / 3.42 | `gearRatios` (Jolt total ratio = gear x differential) |
| Forza drivetrain | `driveMode` (0 FWD, 1 RWD, 2 AWD) |

`JoltVehicleConfig` gained two additive fields with defaults that preserve the previous
behaviour: `gearRatios` (default `2.66, 1.78, 1.30, 1.00, 0.74`) and `differentialRatio`
(default 3.42). Existing callers keep their values.

**Not applied by physics yet**: `dragArea` and `downforceTrend` stay in the preset. The current
Jolt wheeled-vehicle setup has no aero stage, so the mapper does not pretend to apply them.
Wiring an aero force per step is a separate change.

## CLI

Analyse a recorded session:

```bat
gradlew.bat :forza-telemetry:run -- --session sessions\race.jsonl --out presets\car.json
```

Optional `--warmup-ms <n>` overrides the 2000 ms warmup cutoff. The command prints frames,
analysed frames, laps, warmup/out-of-order counts, power, torque, mass, gear count, grip, wheel
radius and the output path.

Record live Data Out for later analysis (only when explicitly requested; there is no daemon):

```bat
gradlew.bat :forza-telemetry:run -- --udp 5300 --out sessions\race.jsonl
gradlew.bat :forza-telemetry:run -- --udp 5300 --out sessions\race.jsonl --seconds 120 --game FH6
```

Exit codes: `0` success, `2` usage error, `3` input/IO error, `4` no usable frames.

The user's existing `fh5-coach` folder is empty at the time of writing, so the importer is
validated against synthetic fixtures. When a real `sessions/*.jsonl` path is available, run the
first command above; no code change should be needed.

## Tests and tolerances

```bash
./gradlew :forza-telemetry:test :physics-jolt:test
```

The suite covers:

* 324-byte round-trip at every field boundary, finite validation, legacy/short/long rejection;
* JSONL parsing with unknown keys, out-of-order timestamps, `t` fallback, lap splitting and
  warmup filtering;
* synthetic sessions with known mass, power, drag, wheel radius and gear ratios. The asserted
  tolerances are power +/-3 %, mass +/-2 %, CdA +/-3 %, wheel radius +/-0.5 %, gear ratio +/-1 %,
  grip +/-10 %, downforce trend +/-30 % and brake torque +/-25 %;
* documented fallbacks when wheel speed, power, torque or position are missing;
* deterministic preset JSON and the session-to-preset CLI path;
* `JoltPresetMapper` output, plus a headless `RaceSimulation`/`JoltPhysicsWorld` smoke test that
  skips when the native Jolt runtime is unavailable.

## Limits and confidence

* This is an approximate estimator, not a vehicle model. It has **no tyre model**, no
  per-compound data, no temperature/wear model and no downforce map.
* Forza `Power` may be measured at the wheels; drivetrain losses are not modelled. The torque
  fallback uses a fixed 0.90 efficiency.
* Mass and CdA are correlated when the recording barely changes speed. A long session with
  varied acceleration and a wide speed range gives a much better split.
* Wheel radius and gear ratios need non-slipping samples. Wheelspin, lockup and a very short
  recording reduce confidence.
* Grip and the downforce trend need clean position/curvature data; GPS jumps and kerbs add
  noise. The estimator clamps both values.
* Max steer needs meaningful steering input and yaw; a mostly straight recording uses the
  35-degree fallback.
* Chassis dimensions are generic class/PI placeholders, clearly marked approximate.
* Confidence and sample counts are recorded per estimate; low confidence means a fallback or a
  weak fit, not a measurement.

## Next step

Load a generated preset into the race demo (a tiny additive preset-loading hook in
`:race-demo`) so `play-race.bat` can use an estimated car instead of the default
`JoltVehicleConfig`. After that, the live mirror path can feed the same `ForzaFrame` stream into
the same estimator without changing the preset contract.
