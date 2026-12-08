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

- Top bar: scene identity/selector, prototype badge, play/pause/stop,
  Build & Cook, backend/frame/FPS chips.
- Left: scene tree (`World → Terrain → Heightfield/Splat Layers/LOD Rings`,
  Water, Vegetation, Lighting, Sky, Entities) with filter, selection,
  expand/collapse and demo visibility switches.
- Centre: static terrain preview with perspective/top/front camera tabs,
  grid/gizmo/stats overlays, tool rail, camera badges and viewport stats.
- Right: inspector with Properties / Render stats tabs — terrain LOD,
  splat layers, surface/shadow toggles, water, vegetation, atmosphere/fog
  sliders, demo-change counter and reset.
- Bottom: asset browser (category filter, selection) and console.

## Data policy

`EditorScene` is a read-only snapshot. `EditorScenes.all` is demo data and is
labelled in the top bar and inspector. `EditorScenes.unboundScene` models the
live case with no editor API attached: every unknown value is `null` and the UI
renders `—`; demo numbers are never substituted.

Local slider/toggle state is window-local (`EditorUiState`) and is counted as
demo changes. Nothing writes gameplay, scene files, save/replay or the render
bridge, and transport/Build & Cook are demo controls only.

## Tests

Headless Compose tests (`editor/src/test`) cover shell regions, scene
navigation, camera tabs, tree selection/filter, inspector tabs, toggles,
sliders, reset, asset selection/filter, console clear, and unknown-value
rendering.

## Next step

Wire a live `EditorSceneSource` to `FlightSession`/the versioned render contract
and a future editor API: scene graph, inspector properties, asset database,
viewport frames/stats, and real console/cook output. Unknown fields stay `null`
and render as `—`.
