# oncraft-render-report

Deterministic headless render report and golden-frame capture for the wgpu
acceptance scenes (workstream K/7 of `docs/RENDER-HIGH-END-PLAN.md`).

The crate mirrors the four canonical acceptance scene categories with the public
`oncraft-client-core` / `oncraft-wgpu-renderer` APIs:

| `--scene` | Scene |
|---|---|
| `space` | default sRGB space frame (renderer baseline) |
| `terrain` | Crysis-like 16 km terrain, vegetation, water, CSM, atmosphere |
| `mixed` | Morrowind-like terrain + 16 PBR props + vegetation + shared CSM |
| `race` | FlatOut-like track + 43 PBR draws + terrain + shared CSM |
| `all` | all four in that stable order (default) |

## Usage

```powershell
cd render-client-rs
cargo run -p oncraft-render-report -- --scene all --frames 120 --warmup 20 `
  --width 1280 --height 720 --out target/render-report.json
```

Options:

| Option | Default | Meaning |
|---|---|---|
| `--scene space\|terrain\|mixed\|race\|all` | `all` | scene selection |
| `--frames N` | `120` | measured frames per scene (must be > 0) |
| `--warmup N` | `20` | discarded warm-up frames per scene |
| `--width` / `--height` | `1280` / `720` | offscreen size |
| `--out <json>` | stdout | report path; `-` means stdout |
| `--golden-dir <dir>` | none | write one PNG per scene and `golden.json` |
| `--check-golden` | off | compare fresh frames with the manifest (requires `--golden-dir`) |
| `--backend auto\|dx12\|vulkan\|gl\|noop` | `auto` | requested wgpu backend |

The JSON report goes to stdout or `--out`; progress and diagnostics go to
stderr. Exit codes: `0` success, `1` measured budget failure, `2` usage error,
`3` device/render/output error, `4` golden mismatch or unreadable goldens.

The tool is a measurement and acceptance aid. It is not part of the runtime
render path, does not alter the render contract and must not be used as a game
client.

## Schema v1

All fields are deterministic and camel-cased. Samples are sorted by scene
selection order and GPU passes by name (`BTreeMap`); there is no wall-clock
timestamp and no RNG.

```json
{
  "schemaVersion": 1,
  "scenes": [
    {
      "scene": "terrain",
      "width": 1280,
      "height": 720,
      "frames": 120,
      "warmup": 20,
      "environment": {
        "backend": "vulkan",
        "adapter": "GPU name",
        "gpuTimestamps": true
      },
      "cpuSubmit": { "samples": 120, "p50Ms": 1.2, "p95Ms": 1.8, "maxMs": 3.1, "meanMs": 1.3 },
      "gpu": {
        "available": true,
        "total": { "samples": 118, "p50Ms": 4.0, "p95Ms": 5.5, "maxMs": 6.2, "meanMs": 4.2 },
        "passes": [
          { "pass": "pbr", "timing": { "samples": 118, "p50Ms": 1.0, "p95Ms": 1.4, "maxMs": 1.9, "meanMs": 1.1 } }
        ]
      },
      "counts": {
        "pbrDraws": 0,
        "terrainDraws": 220,
        "vegetationInstances": 32000,
        "waterVertices": 16641,
        "shadowCascades": 4,
        "sharedShadowCasters": { "pbr": 0, "terrain": 0, "vegetation": 0 },
        "passCount": 12
      },
      "budgets": {
        "frame": { "metric": "cpuSubmitP95", "budgetMs": 16.6, "observedP95Ms": 1.8, "status": "pass" },
        "gpu": { "metric": "gpuTotalP95", "budgetMs": 14.0, "observedP95Ms": 5.5, "status": "pass" }
      }
    }
  ]
}
```

When the adapter does not expose both `TIMESTAMP_QUERY` and
`TIMESTAMP_QUERY_INSIDE_ENCODERS`, the GPU block is explicit:

```json
"gpu": { "available": false, "total": null, "passes": [] },
"budgets": { "gpu": { "status": "unavailable", "observedP95Ms": null } }
```

A metric that is unavailable is never counted as a failure. The process exits
`1` only when a *measured* p95 exceeds `FRAME_BUDGET_MS` (16.6 ms) or
`GPU_BUDGET_MS` (14.0 ms). Adapter name/backend are metadata and do not affect
pass/fail.

## Golden frames

`--golden-dir <dir>` additionally renders one fixed frame per selected scene
(frame index 0, fixed elapsed time) and writes:

```text
<dir>/<scene>.png
<dir>/golden.json
```

`golden.json` records schema version, width/height, the adapter/backend used and
per PNG: scene, file, SHA-256, width and height. Goldens are **same-adapter
references**: rasterization is not bit-identical across adapters, drivers or
backend versions. `--check-golden` therefore compares SHA-256 only when the
manifest backend *and* adapter name match the current renderer. Otherwise it
emits `"status": "skipped"` with a reason and exits `0`.

On a matching adapter a changed frame is a hard `mismatch` (`exit 4`). Keep
goldens in the same-adapter sandbox run rather than treating them as a
cross-machine pixel-equality gate. Golden comparison is opt-in, so the default
report stays independent of stored images.

## Known limitations

- **Adapter differences**: goldens are same-adapter references. Drivers, GPU
  architectures and backend versions may produce different pixels even for the
  same scene, so `--check-golden` skips instead of failing when backend or
  adapter name differs.
- **GPU timestamps**: per-pass and total GPU timings require both
  `TIMESTAMP_QUERY` and `TIMESTAMP_QUERY_INSIDE_ENCODERS`. When unavailable the
  report says so explicitly and the GPU budget is `unavailable`, not `fail`.
  Timings are read through a small ring, so a very short run (`--frames 1`)
  may have no GPU samples even though the adapter supports timestamps.
- **CPU submit** is the time around frame preparation/encoding and command
  submission, not the presented-frame interval; the headless harness has no
  presentation path.
- **Scene coverage**: the CLI exposes four canonical categories (`space`,
  `terrain`, `mixed`, `race`). `mixed` is the Morrowind-like PBR + terrain
  scene; the Battlefield-like variant remains in
  `crates/wgpu-renderer/tests/acceptance_scenes.rs` and is not a CLI scene.
- Budget failure exits `1` only when a metric was actually measured. A machine
  without GPU timestamps therefore cannot fail the GPU budget.

## Tests

Pure tests cover CLI parsing, scene selection, schema order/round-trips, budget
pass/fail/unavailable cases, SHA-256 vectors, manifest round-trips and mismatch
handling. `tests/gpu_probe.rs` renders one 64×64 frame and writes a PNG when an
adapter exists; on a machine without a usable device it prints a skip reason and
passes.

```powershell
cd render-client-rs
cargo test -p oncraft-render-report
cargo clippy -p oncraft-render-report --all-targets --no-deps -- -D warnings
```
