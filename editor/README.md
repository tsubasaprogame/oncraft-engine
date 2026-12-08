# :editor — Compose Desktop engine editor shell

First editing slice of the engine editor described in `docs/ENGINE-PROGRAM.md`
(workstream I). It ports the approved layout from
`ui-web/prototypes/engine-editor-v1.html` to Compose Desktop using the B8 dark
visual language. B8 itself and `:ui-desktop` are untouched.

DEMO stays local, SCENE edits are copy-on-write with undo/redo and an atomic
save to an explicitly configured scene file, and LIVE stays strictly read-only.

Run:

```powershell
.\gradlew.bat :editor:run
.\gradlew.bat :editor:build
```

## Layout

- Top bar: scene identity/selector, explicit `DEMO / SCENE / LIVE` switch,
  connection badge, play/pause/stop, Build & Cook, backend/frame/FPS chips.
- Left: scene tree (`World → ...`). Demo mode keeps the prototype graph; scene
  mode builds the real entity tree from a versioned `SceneDocument`
  (`parentId`/`order`); live mode builds `Bodies`, `Ships` and `Jump Points`
  folders from the latest render-contract snapshot.
- Centre: static terrain preview with perspective/top/front camera tabs,
  grid/gizmo/stats overlays, tool rail, camera badges. In live mode a status
  overlay shows snapshot sequence/tick/counts. This is not a GPU viewport.
- Right: inspector with Properties / Render stats tabs. Scene selections show
  the entity's reflection-derived property rows (label, value, group) plus the
  scene-document identity. When the scene was loaded from a writable file the
  rows become editors (numeric fields, vector axes, toggles, enums/selects,
  entity name). Enter or focus loss commits one undoable command, Escape
  reverts the field, and rejected values appear on a dedicated error line.
  Live selections stay read-only. Terrain/material/GPU fields that the document
  or render contract does not carry render as `—`.
- Editing chrome: `*` dirty marker, Undo/Redo buttons (`Ctrl+Z`, `Ctrl+Y` /
  `Ctrl+Shift+Z`), Save and Revert. Save is disabled with the reason shown when
  the bundled classpath scene or a non-writable path is loaded.
- Bottom: asset browser (category filter, selection) and console. The asset
  browser remains demo/static because there is no live asset index yet.

## Data policy

`EditorScene` is a read-only snapshot.

- `DemoEditorSource` is the prototype path: local demo scenes, clearly
  labelled, with window-local slider/toggle changes counted as demo changes.
- `SceneDocumentEditorSource` loads a versioned `SceneDocument` through
  `SceneDocumentService.load(...)` on a daemon worker. The bundled demo scene
  lives at `editor/src/main/resources/scenes/verdant-basin.scene.json`; the
  `oncraft.editor.scene` system property or environment variable can point at
  another `.scene.json`. Entity trees, node visibility, and reflection-driven
  property rows are mapped from the immutable document. Load errors set
  `EditorConnectionState.ERROR` and are logged, never thrown at the UI.
- `SceneEditSession` owns every mutation of a SCENE document. Commands validate
  through reflection descriptors and `SceneValidator`; copy-on-write preserves
  entity order and never mutates the previous document. History is bounded to
  100 entries and tracks a dirty flag/revision. The source itself still has no
  save API: only the session calls `SceneDocumentService.save(...)`, which uses
  `<name>.tmp` plus `ATOMIC_MOVE` when the loaded path is a real writable file.
  The bundled classpath scene is read-only: edits and save are rejected before
  any file is written and the disabled reason is visible in the inspector.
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
  Scene editing never touches the live source and LIVE mode exposes no edit
  controls.

Note: `RenderTcpServer` is a single-client transport, so connecting the editor
to a bridge that is already serving the game renderer replaces that client.
Use a dedicated bridge process for live editor inspection.

## Tests

Headless Compose tests (`editor/src/test`) cover shell regions, scene
navigation, camera tabs, tree selection/filter, inspector tabs, toggles,
sliders, reset, asset selection/filter, console clear, unknown-value rendering,
live status/tree/inspector values, demo↔live switching and protocol errors in
the console. Scene-source tests cover the bundled document, tree/property
mapping, selection, defaults, unknown values, error states and the
no-write/no-save contract. Edit tests cover command apply/undo/redo/revert,
bounded history, descriptor validation, copy-on-write identity, atomic save
round-trip, bundled read-only refusal, and Compose editing with dirty marker,
save enablement and keyboard shortcuts.

Source tests cover snapshot-to-scene mapping with null unknowns, snapshot plus
delta updates, reconnect after a dropped feed, read-only socket behaviour,
clean shutdown and the demo source.

## Next step

Wire a live editor viewport (editor renderer or offscreen target) that reflects
the edited document, or build prefab/scene composition on top of the command
model. The contract — unknowns render as `—`, live stays read-only, saves are
atomic only to real files — must stay intact.
