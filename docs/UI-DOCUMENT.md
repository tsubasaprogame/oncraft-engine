# UI Document v3 (`oncraft.ui-document`)

A small, versioned, data-bound UI format for the native overlay. It is the
public alternative to hard-coding every panel in Rust: one JSON document
describes anchored windows, rows, lists, buttons, tooltips, clickable image
regions and actions. The same schema is intended for the web HUD; the native
renderer is implemented first.

The document model, layout and input rules are **game-agnostic**. The built-in
palette and the B8 HUD are only defaults/one game's theme built on the same
overlay primitives; a document defines its own screens, theme and nested modal
windows without depending on B8 ids or panel layout.

- Loader/runtime: `render-client-rs/crates/native/src/ui.rs`
- Overlay primitives: `render-client-rs/crates/wgpu-renderer/src/overlay.rs`
- Examples: `render-client-rs/fixtures/ui/selection-panel.json` (v1),
  `render-client-rs/fixtures/ui/v3-overlay-demo.json` (v3)
- CLI: `oncraft-native --window --ui-document <FILE> [--ui-screen <ID>]`
- Tests: `cargo test -p oncraft-native --lib ui::`

## 1. Document

```json
{
  "format": "oncraft.ui-document",
  "version": 1,
  "screens": [
    {
      "id": "selection",
      "windows": [
        {
          "id": "inspector",
          "title": "{{title}}",
          "anchor": "top-right",
          "width": 380,
          "offset": [0, 0],
          "rows": [
            { "type": "label", "text": "{{kind}}", "style": "muted" },
            { "type": "separator" },
            {
              "type": "list",
              "items": ["{{line0}}", "{{line1}}", "{{line2}}"],
              "empty": "No selection"
            },
            {
              "type": "image",
              "source": "icons/selection.png",
              "caption": "{{title}}",
              "height": 72,
              "action": { "id": "inspect", "payload": "{{title}}" },
              "tooltip": "Click to inspect"
            },
            {
              "type": "button",
              "text": "Close",
              "action": { "id": "close-selection" }
            }
          ]
        }
      ]
    }
  ]
}
```

- `format` must be `oncraft.ui-document`; `version` is `1`, `2` or `3`.
  Documents written for the current loader use `3`; v1 and v2 remain fully
  readable and keep their old behavior (the example above is v1 on purpose).
  Version 1 uses the built-in palette; v2 adds themes; v3 adds `maxHeight`,
  `scrollable`, `collapsible`, `modal` and `zIndex`.
- Schema fields are camelCase (`maxHeight`, `maxRows`, `scrollable`,
  `collapsible`, `modal`, `zIndex`) and unknown fields are rejected.
- Screen and window ids are 1–64 portable ASCII characters
  (`A-Z`, `a-z`, `0-9`, `_`, `-`, `.`, `:`); screen ids are unique.
- A document needs at least one screen and at most 8 windows per screen.
- All geometry — window `width`/`offset`, margins, row heights, tooltips,
  clickable regions and the selection marker — is in **logical HUD pixels**
  (CSS-like points scaled by the display scale, same units as the B8 HUD).
  Native callers pass `hud_size()`/`hud_cursor()`; the renderer converts to
  clip space against the same logical size.
- Windows are auto-height unless `maxHeight` caps them. `anchor` is
  `top-left`, `top-right` (default), `bottom-left`, `bottom-right` or `center`.
  Multiple windows on the same edge stack with a small gap. `offset` shifts
  one window.
- The window width and height are clamped to the viewport with 24 px margins
  (the height clamp also applies without `maxHeight`). Text is wrapped or
  truncated; lists report `+N more` and set `truncated` instead of silently
  dropping rows.

### Themes (v2)

Version 2 adds an optional document-level `themes` map and a `theme` id on a
screen:

```json
{
  "format": "oncraft.ui-document",
  "version": 2,
  "themes": {
    "night": {
      "ink": "#D2E3EF",
      "muted": "#8C9EB3",
      "accent": "#4392E9",
      "warning": "#CE3030",
      "raised": "#020408F5",
      "panel": "#010203F0",
      "line": "#A9CEE929",
      "imageLine": "#1A385C",
      "tooltipBg": "#010305FA"
    }
  },
  "screens": [
    { "id": "hud", "theme": "night", "windows": [] }
  ]
}
```

Every theme field is optional and accepts `#RRGGBB` or `#RRGGBBAA`; omitted
fields keep the built-in native palette, so a v1 document and an empty theme
render identically. A document may declare at most 32 themes. Themes recolor the window panel, title/ink, muted text,
accent/warning labels, separators, image borders and tooltips. They do not
change layout, font sizes or per-row semantics: row `style` remains the v1
selector `normal`/`title`/`muted`/`accent`/`warning`. A screen may reference
only a declared theme; unknown ids and malformed colors fail validation.
Per-row style classes and padding/font overrides are not part of this loader.

### Layout, scrolling, focus and modals (v3)

Version 3 adds optional window fields (all default to off/zero, so v1/v2
documents parse identically):

| Field | Meaning |
|---|---|
| `maxHeight` | Cap on total window height including the title bar; finite and in `(0, 4096]`. The effective height also respects the viewport margins. Overflowing rows are clipped for both drawing and hit-testing. |
| `scrollable` | The mouse wheel over the clipped window body scrolls its rows instead of zooming the camera. Scroll offsets are clamped to `[0, maxScroll]` on every layout, including after viewport resize or collapse. |
| `collapsible` | Clicking the title bar folds the window down to a short title strip; clicking it again restores the previous rows/scroll. |
| `modal` | While visible, this window blocks lower windows: only the topmost modal receives clicks/actions and the rest of the viewport returns `OverlayAction::ModalBackdrop`. Clicks, wheel and `Esc` are swallowed by the modal layer. |
| `zIndex` | Signed integer paint/hit priority (default `0`). Higher values draw above lower ones; the focused window raises within its layer, and every modal stacks above non-modals. |

Interaction rules:

- **Paint order** is bottom-to-top by `(modal, focused, zIndex, document
  order)`; hit regions are exposed in the reverse topmost-first order, so
  overlapping windows, nested panels and clipped rows resolve to the visible
  top surface. Clicking a window focuses it; a click outside all windows is
  ignored by the document.
- **Clipping** applies to every primitive in a scrollable/clamped container
  (rectangles, panel borders, text, images, separators, hover tooltips and hit
  regions). A row scrolled or clipped out of view has no clickable region, even
  at the coordinates it would occupy unclipped.
- **Wheel** uses the innermost scrollable area under the cursor (nested panel
  over window). One wheel line scrolls 48 logical pixels; positive delta
  scrolls up, negative down. Wheel events outside scrollable UI are not
  consumed, so camera zoom keeps working. A visible modal consumes wheel events
  everywhere, scrolling its own area under the cursor or swallowing the
  backdrop.
- **Escape** on a v3 document closes the topmost visible window (modal windows
  are naturally topmost) and consumes the key. On v1/v2 documents `Esc` is left
  to the host, preserving selection clearing.
- State lives in `UiInteractionState` (`render-client-rs/crates/native/src/ui.rs`):
  scroll offsets, collapsed containers, closed windows and focused window id,
  keyed deterministically by window id or `<window>/<row index>/...` path.
  `build_overlay_with_state` returns a `UiOverlay` whose `click`, `scroll` and
  `escape` methods apply exactly the geometry that was built. The stateless
  `build_overlay` wrapper remains for callers that only draw.

## 2. Widgets

| Type | Fields | Behaviour |
|---|---|---|
| `label` | `text`, `style`, `tooltip` | Wrapped text; styles `normal`, `title`, `muted`, `accent`, `warning` |
| `button` | `text`, `action`, `tooltip` | Hover highlight and a clickable `ui-action` region |
| `list` | `items`, `empty`, `maxRows`, `action` | Bulleted rows; empty items are skipped; `empty` is shown when nothing remains; clickable rows emit the action with `{index}`/`{value}` substituted (or the row index) |
| `separator` | — | One-pixel divider |
| `spacer` | `height` | Fixed vertical gap, `0..=512` |
| `image` | `source`, `caption`, `height`, `action`, `tooltip` | PNG loaded relative to the document, drawn inside a clickable region |
| `checkbox` | `label`, `action`, `checked`, `value_key`, `tooltip` | Toggle box; emits the action with `true`/`false` payload |
| `slider` | `label`, `action`, `min`, `max`, `value`, `step`, `value_key`, `tooltip` | Draggable track; emits metadata payload (`__slider__|…`) that the window resolves to a value and template |
| `dropdown` | `label`, `action`, `options`, `selected`, `value_key`, `tooltip` | Closed select with a local toggle region and list rows for the open menu |
| `textInput` | `label`, `action`, `value`, `placeholder`, `value_key`, `tooltip` | Click focuses and places the caret at the clicked character; see [Text inputs](#text-inputs) |
| `panel` | `title`, `rows`, `height`, `maxHeight`, `scrollable`, `collapsible` | Nested panel with its own row stack (see below) |

Rows are laid out top-to-bottom. A `panel` can contain the same widgets,
including another panel, up to four levels. Lists and windows are capped so a
malformed document cannot create unbounded overlay geometry.

Panels support the same v3 container features as windows: `maxHeight` (finite,
in `(0, 2048]`, title and padding included) clips content and hit regions;
`scrollable` scrolls overflowing rows with the wheel when hovered; `collapsible`
folds the panel to a 36 px title strip and requires `title`. Panel state paths
are derived from their position (`window/2`, `window/2/1`, ...), so nested
panels collapse and scroll independently. `height` remains an explicit fixed
panel height.

### Image widgets

Image widgets load PNG files relative to the document, upload them as RGBA8
sRGB textures and draw them inside a clickable region. `source`, `caption`,
`height`, `action` and `tooltip` are supported. `source` is a static asset key:
it uses forward slashes, cannot contain `{{…}}` bindings, and may not escape the
document folder. Images larger than 2048×2048 or non-PNG files are rejected at
startup. The texture is stretched to the widget rectangle, minus the 1 px
border; aspect ratio is not preserved yet. The overlay uses a linear clamp
sampler and multiplies the texture by the vertex colour; the caption is drawn
on top.

A document may reference the built-in render-to-texture key `rtt://scene-preview`
as an image `source`. The native client does not load it from disk; instead it
renders the active model scene, named models, attachments and animated skinned
frames into a 320×180 offscreen frame (at most every 500 ms) and injects it as
an RGBA8 image under that key. This lets a panel show a live 3D preview of the
current camera/view while the main viewport draws the same scene. Other
`rtt://` keys are skipped at load time and stay empty until injected.

### Text inputs

A `textInput` row keeps its local value keyed by the row path. Clicking the field
emits `focus:<key>|<textX0>|<maxTextWidth>` locally (not forwarded to the host):
the window focuses the input, seeds its value and maps the cursor X to the nearest
character boundary inside the visible window. The stored `value`/`value_key` is
only the seed; the edited value is committed to the host as the widget's `action`
payload when `Enter` is pressed or when focus leaves the input (clicking another
widget, another text input, or `Tab`/`Shift+Tab`). `Esc` cancels without emitting
an action. While focused, `Tab`/`Shift+Tab` commits the current field and moves
focus to the next/previous text input in overlay order (wrapping). Supported keys: `Enter` commits, `Esc` cancels,
printable text and IME `Commit`, `Backspace`,
`Delete`, `ArrowLeft`/`ArrowRight`, `Home`/`End` (with `Shift` to extend the
selection), `Space`, `Ctrl+A` (select all), `Ctrl+C`/`Ctrl+X`/`Ctrl+V` (in-app
clipboard), and IME preedit composition (shown in the accent colour with an
underline at the caret; the stored value is not modified until `Commit`).
All positions are Unicode scalar indices, the visible window scrolls
horizontally to keep the caret inside the field, and the selection background
plus a caret bar are drawn only while focused. Clicking elsewhere blurs the
input and clears the composition.

## 3. Data bindings

`{{key}}` is replaced from the caller's `UiData` map in text, list items,
captions and action payloads. Missing keys become empty strings. This keeps
documents reusable across a scene draw, a named model instance and future game
screens.

The built-in selection screens receive:

| Key | Value |
|---|---|
| `title` | draw/node/instance name |
| `kind` | `imported scene draw`, `model instance · <id>`, … |
| `line0`…`line5` | mesh/material/triangle/clip facts |
| `line6+` | reserved |
| `position` | selected draw/instance origin, `x, y, z` |
| `step` | one nudge step in scene units (12 logical HUD pixels at the orbit target; static draws only) |
| `mode` | active gizmo tool: `translate`, `rotate` or `scale` |
| `status` | last save result, e.g. `saved scene.scene-edit.json · 12345 bytes` |
| `export` | current save path shown in the Save button tooltip |
| `anim-count` | number of clips in the `--model-scene` animation |
| `anim-clip` | current clip name, `bind-pose` or `none` |
| `anim-status` | `playing · 0.5s · speed 1x` / `paused · …` |
| `anim-pause-label` | `Pause` or `Resume` |
| `anim-looping` | `on` or `off` |
| `anim-speed` | current playback speed, e.g. `1.0` |

An external document receives the same keys whenever something is selected,
plus the `anim-*` keys whenever a `--model-scene` animation is loaded. Without
a selection the other keys are empty and the document still renders.

## 4. Actions

Every button and image action becomes `OverlayAction::UiAction { id, payload }`.
The native window routes:

| Id | Payload | Meaning |
|---|---|---|
| `close-selection` | — | Clear the 3D selection |
| `nudge` | `x-`, `x+`, `y-`, `y+`, `z-`, `z+` | Move the selected static draw by one `step` |
| `reset-draw` | — | Restore the draw's startup transform |
| `save-scene` | — | Write the versioned `oncraft.scene-edit` document |
| `gizmo-mode` | `translate`, `rotate`, `scale` or `cycle` | Switch the transform tool |
| `focus-selection` | — | Frame the selected draw with the orbit camera |
| `anim-prev` / `anim-next` | optional `--model` id | Previous / next clip (default: `--model-scene`) |
| `anim-pause` | optional `--model` id | Pause or resume the current clip |
| `anim-restart` | optional `--model` id | Restart the current clip from time 0 |
| `anim-loop` | optional `--model` id | Toggle looping; off clamps at the clip end |
| `anim-speed` | optional `--model` id | Cycle playback speed 0.5× → 1× → 2× |
| `ui-panel` | — | Consume a click on the window background |
| anything else | — | Log `ui-action: id=... payload=...` and consume the click |

Nudge/reset/focus only apply to static `--model-scene` draws. Skinned draws are
animated by a separate runtime, so their transform actions log a diagnostic and
do nothing. Unknown actions never fall through to 3D picking.

Picking and UI obey one priority: UI action/window first, then the transform
gizmo, then imported draw or model-instance picking, then the existing space
HUD/commands.

## 5. Running

`--model-scene` windows default to the built-in `selection-edit` screen with
X/Y/Z nudge buttons, Reset, Focus and Close. Snapshot `--model` windows default
to the read-only `selection` screen. To replace the editor with the example
document:

```bat
oncraft-native.exe --window --model-scene render-client-rs\fixtures\model-scene\scene.json ^
  --ui-document render-client-rs\fixtures\ui\selection-panel.json ^
  --ui-screen selection --no-audio
```

`play-model.bat` can pass the same flags through `-Ui <file>` and
`-Screen <id>` (see the script usage). `--export-scene <FILE>` (or `-Export`)
sets the Ctrl+S target for built-in or external editor documents.

## 6. Limits

- Vertical row layout only; no flex/grid engine (Taffy is not used), no
  horizontal scrolling, scroll-into-view or drag-and-drop yet. Scrollable
  windows/panels draw a vertical scrollbar thumb when content overflows; drag it
  with the left button or click the track to jump. `maxHeight`, viewport
  clamping, wheel scrolling and collapse cover the responsive containers
  currently supported.
- Focus is pointer- or Tab-driven: clicking raises a window, `Tab`/`Shift+Tab`
  cycle focused text inputs and `Esc` closes the topmost one. There is no general
  keyboard focus traversal for non-input widgets, per-window close button,
  `visibleWhen` condition or multiple focus scopes yet. Text inputs commit their
  value on `Enter` or focus loss; there is no per-keystroke host update.
- Modal windows block input and expose a full-viewport `ModalBackdrop` region,
  but do not add a dimming/blur pass or animation.
- UI image textures have no mip chain; a large PNG shown in a much smaller
  widget can alias. Aspect ratio is not preserved.
- No visual document editor or live reload yet; edit JSON and restart.
- Transform editing saves an `oncraft.scene-edit` overlay; produce a standalone
  cooked JSON/OCPK with `--bake-scene`. There is no undo/redo or numeric
  transform entry yet.
- Material overrides, camera state and selection are not part of the saved
  scene edit.
- No localization/resource lookup; bindings provide strings.
- The web HUD does not consume this schema yet. It remains a separate React
  implementation until a shared renderer lands.

## 7. Synthetic action demo (wire contract)

`render-client-rs/fixtures/ui/action-refuel-demo.json` is a generic synthetic
v3 document (no game HUD/content) used by contract tests for UI action wiring.
It contains `refuel` (no payload), `start-hub-dialogue` (no payload),
`choose-dialogue` (`{{dialogue_session_id}}|advance`, binding-provided),
`close-dialogue` (`{{dialogue_session_id}}`, binding-provided),
`buy-market-item` (`laser_mk1|1`) and `sell-market-item`
(`{{sell_item_id}}|1`, binding-provided).

Demo invocation:

```bat
oncraft-native.exe --window --ui-document render-client-rs\fixtures\ui\action-refuel-demo.json ^
  --ui-screen station --no-audio
```

Canonical wire command JSON for the same actions is stored in
`render-client-rs/fixtures/ui/action-wire-contract.json` and is consumed by
native encoder/bridge tests and Kotlin `RenderJson.decodeCommand` gate tests
(commandId normalized in comparison; sell test substitutes only the real
instance id from the buy result).

Limitations: synthetic test fixture only; payloads are simple `|`-separated
strings expected by the current bridge handlers; `sell_item_id` must be
supplied by the real runtime/binding (the fixture does not discover inventory),
and the demo does not represent a complete game UI flow.
