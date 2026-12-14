# OnCraft Native Client — {{VERSION}}

A self-contained distribution of **oncraft-native**, the wgpu window client for
the OnCraft render bridge (Rust `render-client-rs` workspace). It renders the
scene published by the Kotlin render bridge over a loopback TCP connection
(default `127.0.0.1:4747`), and can also run fully offline for demos and model
inspection.

## What this is

- `oncraft-native.exe` — the prebuilt client (no runtime DLLs required beyond
  a standard Windows install).
- `content/assets/audio/` — sound cues the client auto-discovers relative to
  its own folder (combat SFX, music, UI clicks). Override with
  `ONCRAFT_AUDIO_DIR` or `--audio-dir`.
- `config/input-map.json` — default key bindings, loaded relative to the
  working directory; the client falls back to embedded defaults if absent.
- `examples/` — sample inputs you can point the flags at:
  - `examples/model-scene/` — bridge-free glTF/GLB + JSON scenes for
    `--model-scene` (includes a skinned, animated hero and materials);
  - `examples/demo-scene-v1.json` — snapshot for `--demo --scene`;
  - `examples/ui/` — UI documents for `--ui-document` (PNG icons included).
- `licenses/` — licensing documents (see below).

## How to run

Double-click `run.bat` (it launches the client from this folder), or run:

```bat
oncraft-native.exe --window
```

With no arguments the client connects to the bridge on `127.0.0.1:4747`.
To play offline without a bridge, use the embedded demo scene:

```bat
oncraft-native.exe --window --demo
```

Full option list: `oncraft-native.exe --help`.

## Key flags

| Flag | Meaning |
|---|---|
| `--window` | open the native window instead of the headless loop |
| `--host` / `--port` | bridge address, default `127.0.0.1` / `4747` |
| `--backend` / `--adapter` | `auto`, `dx12`, `vulkan`, `gl`; adapter `auto` or `warp` (software) |
| `--protocol` | `json` (default), `binary` or `auto` transport |
| `--demo` | render the embedded snapshot without a bridge |
| `--scene <FILE>` | snapshot JSON for `--demo` |
| `--screenshot <FILE>` | render one offscreen frame to PNG |
| `--model-scene <FILE>` | render an imported glTF/GLB, JSON or OCPK scene bridge-free |
| `--model <ID>=<FILE>` | register a named model for snapshot `modelInstances` |
| `--model-clip`, `--attach` | startup clip / bone attachment for model scenes |
| `--ui-document <FILE>` | v1 JSON UI document rendered by the native overlay |
| `--race` / `--net-input` / `--fps` | input modes for race / network / first-person demos |
| `--audio-dir` / `--no-audio` | sound directory or disable audio |
| `--input-map <FILE>` | explicit action/binding JSON |
| `--debug-ui` | egui inspector window (F1 toggles) |
| `--ui-control` | loopback UI-control endpoint for local agents |
| `--benchmark-seconds` / `--warmup-seconds` / `--benchmark-report` | frame-rate benchmarks |

Environment overrides: `ONCRAFT_AUDIO_DIR` (sound folder),
`ONCRAFT_UI_CONTROL_TOKEN` (UI-control secret), `oncraft.render.protocol`
(transport mode).

## Licenses

The client and its dependencies are distributed under the licenses listed in
this folder:

- `licenses/LICENSE` — project license (Apache-2.0).
- `licenses/NOTICE` — attribution notices.
- `licenses/THIRD-PARTY.md` — dependency inventory and licenses.
- `licenses/ASSET-LICENSES.md` — per-asset license notes (including Kenney
  packs under `content/assets/`).

Third-party content keeps its original license files; nothing is re-licensed.