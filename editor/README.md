# :editor — Compose Desktop engine editor shell

Read-only first slice of the engine editor described in `docs/ENGINE-PROGRAM.md`
(workstream I). It ports the approved layout from
`ui-web/prototypes/engine-editor-v1.html` to Compose Desktop using the B8 dark
visual language. B8 itself and `:ui-desktop` are untouched.

Run:

```powershell
.\gradlew.bat :editor:run
.\gradlew.bat :editor:build
```

## Layout

- Top bar: scene identity/selector, explicit `DEMO / LIVE` switch, connection
  badge, play/pause/stop, Build & Cook, backend/frame/FPS chips.
- Left: scene tree (`World → ...`). Demo mode keeps the prototype graph; live
  mode builds `Bodies`, `Ships` and `Jump Points` folders from the latest
  render-contract snapshot.
- Centre: static terrain preview with perspective/top/front camera tabs,
  grid/gizmo/stats overlays, tool rail, camera badges. In live mode a status
  overlay shows snapshot sequence/tick/counts. This is not a GPU viewport.
- Right: inspector with Properties / Render stats tabs. Live selections show
  live ship/body properties; live snapshot identity is shown separately.
  Terrain/material/GPU fields that the render contract does not carry render
  as `—`.
- Bottom: asset browser (category filter, selection) and console. The asset
  browser remains demo/static because there is no live asset index yet.

## Data policy

`EditorScene` is a read-only snapshot.

- `DemoEditorSource` is the prototype path: local demo scenes, clearly
  labelled, with window-local slider/toggle changes counted as demo changes.
- `LiveEditorSource` consumes the versioned render contract (`RenderSnapshot`
  and `RenderSnapshotDelta`) over loopback TCP, port `4747` by default
  (`-Doncraft.render.port` overrides it). One daemon worker owns the socket;
  the UI thread never blocks. Disconnects retry, and a delta without its base
  triggers a reconnect so the bridge sends a full snapshot.
- Live values that are unavailable are `null` in `EditorScene` and render as
  `—`. Demo numbers are never substituted. The editor does not claim a live
  wgpu backend or a real viewport.
- The live socket is opened read-only: only the input stream is used. The
  editor sends no commands, no full-snapshot requests and no scene writes.

Note: `RenderTcpServer` is a single-client transport, so connecting the editor
to a bridge that is already serving the game renderer replaces that client.
Use a dedicated bridge process for live editor inspection.

## Tests

Headless Compose tests (`editor/src/test`) cover shell regions, scene
navigation, camera tabs, tree selection/filter, inspector tabs, toggles,
sliders, reset, asset selection/filter, console clear, unknown-value rendering,
live status/tree/inspector values, demo↔live switching and protocol errors in
the console.

Source tests cover snapshot-to-scene mapping with null unknowns, snapshot plus
delta updates, reconnect after a dropped feed, read-only socket behaviour,
clean shutdown and the demo source.

## Next step

Replace the snapshot overlay with a real editor viewport: a future editor
renderer or offscreen render target, plus an editor API for scene graph,
inspector properties and a live asset database. Editing remains out of scope
until the read-only contract (unknowns, reconnects, no writes) is stable.
