# Godot → OnCraft migration tool

`oncraft-godot-migrate` makes a Godot project importable in one command. It parses a real
`project.godot`, converts the `[input]` action map into a canonical `oncraft.input-map` v1
document, inventories the text `.tscn` scene files and writes a deterministic migration report with
concrete next steps.

The tool understands the same input model as a space RPG built in Godot 3.x or 4.x: keyboard,
gamepad buttons, sticks/triggers and mouse buttons. It does not open a window, poll a device or read
a clock. Scene inventory is analysis only: `.tscn` files are not converted into OnCraft scenes.

## 1. Quick start

From the repository root:

```bat
.\gradlew.bat :godot-migrate:run --args="--project C:\path\to\godot-game --out config\godot-input-map.json --report build\godot-migration-report.md"
```

Or with the installed distribution:

```bat
oncraft-godot-migrate --project C:\path\to\godot-game --out config\godot-input-map.json --report build\godot-migration-report.md
```

The output is validated twice before it is written: `InputMapConfig`/`InputMapJson` parse it and an
immutable `InputMap` is built from it. An invalid generated map exits with code `3` and writes
nothing.

Useful variations:

```bat
:: JSON report instead of Markdown
oncraft-godot-migrate --project . --out build\input-map.json --report build\migration.json

:: Add OnCraft default actions that the Godot project does not declare
oncraft-godot-migrate --project . --out build\input-map.json --merge-default

:: Use a custom default map
... --merge-default --defaults C:\oncraft\config\input-map.json

:: Non-UI actions go to a "ship" context instead of "gameplay"
... --default-context ship

:: Parse, convert and validate without writing anything
... --dry-run

:: Skip `.tscn` parsing when only the input map matters
... --no-scenes
```

Scene inventory is on by default and bounded to 1000 files. Use `--no-scenes` to skip it on large
projects or when only the input map is needed.

### Options

| Option | Meaning |
|---|---|
| `--project DIR` | Directory containing `project.godot` (required). |
| `--out FILE` | Canonical input map JSON. Required unless `--dry-run`. |
| `--report FILE` | `.json` writes JSON; any other suffix writes Markdown. |
| `--merge-default` | Add missing actions from the OnCraft default map. Converted actions win. |
| `--defaults FILE` | Default map for the merge. Default: nearest `config/input-map.json` above the working directory. |
| `--default-context ID` | Context for actions outside `ui_*`/`pause`/`cancel`. Default: `gameplay`. |
| `--scenes` | Parse the `.tscn` scene inventory. Default. |
| `--no-scenes` | Skip `.tscn` files entirely; no scene counter or scene tables. |
| `--dry-run` | Full parse/convert/validate; no files written. |
| `--help`, `-h` | Print usage and exit `0`. |

### Exit codes

| Code | Meaning |
|---|---|
| `0` | Success, including `--help`. |
| `2` | Usage error: unknown/duplicate option, missing `--project`/`--out`, blank context. |
| `3` | Parse/validation error: invalid generated map, invalid `--defaults`, bad default context. |
| `4` | IO error: project path missing, `project.godot` unreadable, output cannot be written. |

## 2. Godot 3.x and 4.x support

The parser accepts both generations of `project.godot`.

| Signal | Godot 3.x | Godot 4.x |
|---|---|---|
| `config_version` | `4` | `5` |
| `[application] config/features` | may contain `"3.5"` | contains `"4.2"`, `"4.3"`, … |
| Keyboard fields | `scancode`, `physical_scancode` | `physical_keycode`, `keycode` |
| Modifier fields | `shift`/`control`/`alt`/`meta`/`command` | `shift_pressed`/`ctrl_pressed`/`alt_pressed`/`meta_pressed` |
| Joypad/mouse events | `InputEventJoypadButton`, `InputEventJoypadMotion`, `InputEventMouseButton` | same classes |

Detected version and the evidence used are written to the report (`engineVersion`,
`versionEvidence`). Detection order is:

1. `config_version` (`5` → `4.x`, `4` → `3.x`);
2. the first numeric `config/features` entry (`4.*`/`3.*`);
3. the presence of `physical_keycode`/`keycode` versus `scancode`/`physical_scancode`.

For a keyboard event the converter takes the first non-zero value in this order:
`physical_keycode`, `keycode`, `physical_scancode`, `scancode`, `unicode`. Godot 3.4+ files that
contain both `scancode` and `physical_scancode` therefore work, and older files with only
`scancode` work too.

The parser is intentionally forgiving. It handles multiline `action={...}` dictionaries, nested
`Object(...)` arguments, `Vector2(...)`, `PackedStringArray(...)` and comments. Malformed lines,
actions, events and unknown event classes become warnings; they never crash the run.

## 3. Scene inventory (`--scenes`)

`--scenes` is enabled by default. The tool walks the project, reads every `.tscn` file in relative
path order and adds a `scenes` object to the report. `--no-scenes` skips scene files entirely when
only the input map matters. Scene inventory is analysis only; it is not a scene converter.

Parsed per file:

- `[gd_scene load_steps=N format=M uid="..."]` header (`format`, `load_steps`, `uid`);
- `[ext_resource type="..." path="res://..." id="..."]` and
  `[sub_resource type="..." id="..."]`;
- `[node name="..." type="..." parent="..." instance=ExtResource("...")]`, including root nodes and
  inherited scenes whose root instances a base scene;
- `script = ExtResource("...")` on node sections. Only `.gd`/`.cs` targets count as attached scripts.

Quoted values with escapes, multiline `PackedStringArray`, `NodePath(...)`, `Vector3(...)`,
`Transform3D(...)`, dictionaries, `groups=[...]` headers and unknown properties are tolerated.
Properties are not evaluated. A malformed or truncated file never aborts the run: it produces a
`MALFORMED_SCENE` warning with the project-relative path and the rest of the project is still
inventoried.

The report aggregates:

- scenes scanned/skipped, node count, external and sub resource counts;
- node types, root types and nodes with `instance=ExtResource(...)`;
- `res://` asset references by extension and by category (`mesh`, `material`, `texture`, `script`,
  `audio`, `animation`, `scene`, plus `font`, `shader`, `environment`, `other`);
- `.gd`/`.cs` scripts attached to nodes;
- per-scene root type, node count, top node types, instance count and attached scripts.

Limits:

- at most 1000 `.tscn` files are parsed, in path order. Remaining files are counted as skipped and
  reported with a `SCENE_LIMIT_REACHED` warning. Counts are exact for every parsed file.
- a per-scene node type list keeps the top 20 types; `nodeTypeCount` still reports the exact number
  of distinct types in that scene.
- Markdown tables show at most 25 rows and 50 scene rows. The JSON report contains every parsed
  scene and the full aggregate lists.
- No property evaluation, no `.res`/`.tres`/binary resource parsing, no node-tree conversion.

Practical port targets suggested by the inventory:

| Godot | OnCraft target |
|---|---|
| `MeshInstance3D` + mesh/texture resources | glTF/GLB import + OCPK (`ImportedScene`, `:asset-pipeline`) |
| `AnimationPlayer` / `AnimationTree` | `:animation-core` with `:animation-format` |
| `Control` / `CanvasLayer` UI | Compose Desktop (`:ui-desktop`) or the `ui-web` HUD |
| Instanced scenes (`instance=ExtResource(PackedScene)`) | `ScenePrefab` v1 (`:scene-model`, `docs/PREFAB_FORMAT.md`) |
| `Node3D`/`Spatial` trees | `SceneDocument` v1 (`:scene-model`) or `:ecs-core` entities/components |
| Nodes with a `.gd`/`.cs` script | Kotlin systems or `:lua-scripting` |

## 4. Supported events and control mapping

### Keyboard

ASCII letters, digits, space and common punctuation keep their code point. Letters and digits map
to `A`…`Z` and `0`…`9`; lowercase `unicode` values are normalized to uppercase key names.

| Godot | OnCraft `key` code |
|---|---|
| `32` | `Space` |
| `39` | `Apostrophe` |
| `44`, `45`, `46`, `47` | `Comma`, `Minus`, `Period`, `Slash` |
| `48`…`57` | `0`…`9` |
| `59`, `61` | `Semicolon`, `Equal` |
| `65`…`90` (or `97`…`122`) | `A`…`Z` |
| `91`, `92`, `93`, `96` | `BracketLeft`, `Backslash`, `BracketRight`, `QuoteLeft` |

Special keys use the same offsets in both engines:

- Godot 4 base: `4_194_304` (`1 << 22`);
- Godot 3 base: `16_777_216` (`1 << 24`).

| Offset | Control | Offset | Control |
|---|---|---|---|
| `0x01` | `Escape` | `0x14` | `PageDown` |
| `0x02` | `Tab` | `0x15` | `Shift` |
| `0x03` | `Backtab` | `0x16` | `Ctrl` |
| `0x04` | `Backspace` | `0x17` | `Meta` |
| `0x05` | `Enter` | `0x18` | `Alt` |
| `0x06` | `NumpadEnter` | `0x19` | `CapsLock` |
| `0x07` | `Insert` | `0x1A` | `NumLock` |
| `0x08` | `Delete` | `0x1B` | `ScrollLock` |
| `0x09` | `Pause` | `0x1C`…`0x3E` | `F1`…`F35` |
| `0x0A` | `Print` | `0x81` | `NumpadMultiply` |
| `0x0B` | `SysReq` | `0x82` | `NumpadDivide` |
| `0x0C` | `Clear` | `0x83` | `NumpadSubtract` |
| `0x0D` | `Home` | `0x84` | `NumpadDecimal` |
| `0x0E` | `End` | `0x85` | `NumpadAdd` |
| `0x0F` | `Left` | `0x86`…`0x8F` | `Numpad0`…`Numpad9` |
| `0x10` | `Up` | | |
| `0x11` | `Right` | | |
| `0x12` | `Down` | | |
| `0x13` | `PageUp` | | |

Unknown key/scancode values produce `UNSUPPORTED_KEY` and are skipped. Modifier keys inside
`InputEventKey` (`shift_pressed`, `shift`, …) have no v1 representation: the base key is kept and a
`MODIFIERS_IGNORED` warning is written. This is deliberate; silently changing a `Shift+W` binding
into `W` without telling the user would be worse.

### Gamepad buttons

| `button_index` | OnCraft |
|---|---|
| `0` | `South` |
| `1` | `East` |
| `2` | `West` |
| `3` | `North` |
| `4` | `Back` |
| `5` | `Guide` |
| `6` | `Start` |
| `7` | `LeftStick` |
| `8` | `RightStick` |
| `9` | `LeftBumper` |
| `10` | `RightBumper` |
| `11`…`14` | `DPadUp`, `DPadDown`, `DPadLeft`, `DPadRight` |

Other indices produce `UNSUPPORTED_GAMEPAD_BUTTON` and are skipped.

### Gamepad axes

| `axis` | OnCraft control |
|---|---|
| `0` | `GamepadStick("Left", X)` |
| `1` | `GamepadStick("Left", Y)` |
| `2` | `GamepadStick("Right", X)` |
| `3` | `GamepadStick("Right", Y)` |
| `4` | `GamepadAxis("LeftTrigger")` |
| `5` | `GamepadAxis("RightTrigger")` |

A negative `axis_value` sets `invert = true`; a positive value leaves `invert = false`. Axis value
`0.0` is ambiguous and is skipped with `AMBIGUOUS_AXIS_VALUE`. The action's `deadzone` is attached
only to analog bindings. Values outside `0.0..1.0` are clamped (`0.0` or `0.999`) with a
`DEADZONE_CLAMPED` warning.

### Mouse buttons

| `button_index` | OnCraft |
|---|---|
| `1`, `2`, `3` | `Left`, `Right`, `Middle` |
| `4`, `5` | `WheelUp`, `WheelDown` |
| `6`, `7` | `WheelLeft`, `WheelRight` |
| `8`, `9` | `XButton1`, `XButton2` |

Other indices produce `UNSUPPORTED_MOUSE_BUTTON`.

### Contexts

Action names are preserved exactly (`move_left`, `ui_accept`, …).

- `ui_*`, `pause` and `cancel` always go to the `menu` context.
- Every other action goes to `--default-context` (`gameplay` by default).
- `menu` is declared with priority `200`, disabled by default; the target context has priority `100`
  and is enabled by default. If `--default-context menu` is used, only the menu context is declared.

This mirrors the engine default map: `pause` and `ui_cancel` can both use physical `Escape` because
they live in different contexts and context priority resolves them.

## 5. `--merge-default`

The merge adds actions from `config/input-map.json` that are missing from the converted project.
Existing converted actions are never replaced, so a project's own bindings win. Missing default
contexts are added as well. The merged document is canonicalized and validated exactly like the
non-merged one.

If `--defaults` is omitted, the tool walks up from the working directory looking for
`config/input-map.json`. In a repository checkout this is the project default map.

## 6. Report contents

`--report` writes a deterministic document with no timestamp or hash-ordered collections. Identical
inputs produce identical bytes.

JSON report (`oncraft.godot-migration-report` v1):

```json
{
  "format": "oncraft.godot-migration-report",
  "version": 1,
  "project": {
    "source": "project.godot",
    "engineVersion": "4.x",
    "versionEvidence": ["config_version=5"],
    "configVersion": 5,
    "name": "Orion Drift",
    "version": "0.4.0",
    "features": ["4.2", "GL Compatibility"],
    "mainScene": "res://scenes/main.tscn",
    "icon": "res://icon.svg",
    "autoloads": [{"name": "GameState", "path": "res://scripts/game_state.gd", "singleton": true}],
    "display": [{"key": "window/size/viewport_width", "value": "1600"}],
    "rendering": [{"key": "renderer/rendering_method", "value": "gl_compatibility"}]
  },
  "input": {
    "actionCount": 16,
    "eventCount": 20,
    "bindingCount": 18,
    "skippedEventCount": 2,
    "contexts": ["menu", "gameplay"],
    "actions": [
      {"id": "move_left", "context": "gameplay", "eventCount": 2, "bindingCount": 2, "skippedEventCount": 0, "warningCount": 0}
    ]
  },
  "sourceFiles": {
    "total": 9,
    "byExtension": [{"extension": ".gd", "count": 1}],
    "files": ["scenes/main.tscn", "scripts/player.gd"]
  },
  "scenes": {
    "enabled": true,
    "scanned": 2,
    "skipped": 0,
    "totalNodes": 9,
    "totalExternalResources": 5,
    "totalSubResources": 1,
    "instancedScenes": 1,
    "scriptAttachments": 2,
    "formats": [{"format": 3, "count": 2}],
    "nodeTypes": [{"type": "Node3D", "count": 2}],
    "externalResourceTypes": [{"type": "Script", "count": 2}],
    "subResourceTypes": [{"type": "StandardMaterial3D", "count": 1}],
    "roots": [{"type": "Node3D", "count": 2}],
    "assets": {
      "total": 5,
      "unique": 4,
      "byExtension": [{"name": ".gd", "count": 2}],
      "byType": [{"name": "script", "count": 2}]
    },
    "attachedScripts": [{"name": "scripts/player.gd", "count": 1}],
    "scenes": [
      {
        "path": "scenes/main.tscn",
        "format": 3,
        "loadSteps": 4,
        "uid": "uid://...",
        "rootType": "Node3D",
        "rootScene": null,
        "nodeCount": 5,
        "nodeTypeCount": 4,
        "externalResources": 3,
        "subResources": 1,
        "instancedScenes": 1,
        "scriptCount": 1,
        "nodeTypes": [{"type": "Node3D", "count": 2}],
        "scripts": ["scripts/player.gd"]
      }
    ],
    "warnings": [
      {"file": "scenes/broken.tscn", "line": 1, "code": "MALFORMED_SCENE", "message": "..."}
    ]
  },
  "spaceRpgSuggestions": [
    {
      "onCraftAction": "thrust_forward",
      "intent": "Main forward thrust",
      "godotActions": [],
      "note": "Keyboard W/Up plus left-stick Y or left trigger; keep the analog binding."
    }
  ],
  "warnings": [
    {"code": "MODIFIERS_IGNORED", "action": "modified", "line": 120, "message": "..."}
  ],
  "mappingRecommendations": [
    {"godot": ".tscn scenes", "onCraft": ":scene-model documents or :ecs-core prefabs", "note": "Manual port; ..."}
  ],
  "nextSteps": ["Review the generated map at '...'", "..."]
}
```

The Markdown report contains the same information as tables plus `## Scenes` and `## Next steps`
sections. Scene tables are bounded for readability; the JSON report is authoritative.

### Scene inventory

The `scenes` object is additive to report v1 and is always present. `enabled` is `false` under
`--no-scenes`; `scanned` is zero when the project has no `.tscn` files and no warning is produced in
that case. Paths in `scenes`, `attachedScripts` and `warnings` are project-relative and use `/`.

Count tables are ordered deterministically: count descending, then name/type ascending. Format lists
are ordered by format ascending with unknown formats last. Scene and script lists are path-ordered.
`nodeTypes` inside a scene is capped at 20 entries while `nodeTypeCount` stays exact.

### Space RPG action suggestions

The report suggests a vocabulary for a 3D space RPG and lists which Godot actions matched by
tokenized name (`shoot` matches `fire_primary`, `move_forward` matches `thrust_forward`, …):

| OnCraft action | Intent |
|---|---|
| `thrust_forward` | Main forward thrust |
| `thrust_backward` | Reverse thrust / brake |
| `yaw_left`, `yaw_right` | Yaw |
| `pitch_up`, `pitch_down` | Pitch |
| `roll_left`, `roll_right` | Roll |
| `fire_primary` | Primary weapon |
| `target` | Target / cycle target |
| `dock_land` | Dock or land |
| `map` | Galaxy/system map |
| `pause` | Pause / menu |

Suggestions are advisory: the converter never renames project actions. Rename them in the generated
map (or in the game code) once the intended flight model is clear.

### Source files scanned

The report recursively counts `.tscn`, `.gd`, `.tres`, `.import`, `.glb`, `.gltf`, common image
formats (`.png`, `.jpg`, `.jpeg`, `.webp`, `.svg`, `.bmp`, `.tga`, `.exr`, `.hdr`, `.ktx`) and common
audio formats (`.ogg`, `.wav`, `.mp3`, `.flac`). `.godot`, `.git`, `node_modules` and `build`
directories are skipped. Paths are relative and use `/`. Scene *contents* are summarised separately
in `scenes`; the source file inventory only counts files.

## 7. Limitations

- **No scene conversion.** `.tscn` files are parsed for the inventory only: headers, resources, node
  types, instances and attached scripts. They are not converted into `:scene-model` documents,
  `ScenePrefab`, ECS prefabs or render entities. That requires a separate scene importer.
- **No property evaluation.** Scene properties such as transforms, materials, animation tracks and
  exported values are not evaluated. The inventory counts structure, resource references and types.
- **No binary resource parsing.** `.res`, `.scn` and packed binary resources are not parsed. `.tres`
  files are counted by the source inventory but their contents are not read.
- **No GDScript conversion.** `.gd` files are counted and attached scripts are listed. There is no
  GDScript VM, transpiler or automatic Kotlin/Lua rewrite.
- **No resource conversion.** `.tres`/`.res`, materials, animations and imported binary assets are
  reported, not converted. Use JSON content, OCPK and `:animation-core` manually.
- **Input map only.** Only `[input]` is converted. `[application]`, `[autoload]`, `[display]` and
  `[rendering]` are read for the report.
- **Modifiers are not representable** in `oncraft.input-map` v1. Base keys are kept and reported.
- **No per-device routing.** Bindings are player-agnostic, matching `:input-actions`.
- **Unsupported events are skipped**, including `InputEventAction`, MIDI, touch/screen, gestures and
  other classes. They produce `UNSUPPORTED_EVENT` warnings.
- **No dead-zone inference.** A missing `deadzone` uses Godot's default `0.5` for analog bindings.
- **No semantic remapping.** `move_left` stays `move_left`; the space RPG suggestions are only a
  report section.
- **Godot 3 coverage** is based on the `config_version=4`, `scancode`/`physical_scancode` format.
  Unusual custom engine forks or hand-written files may still produce warnings.

## 8. Recommended porting order

1. Run the converter and commit the generated input map.
2. Review every warning. Rebind skipped controls manually; decide what to do with modified keys.
3. Rename actions to the space RPG vocabulary (`thrust_forward`, `yaw_left`, `fire_primary`, …) and
   wire them to `InputActions` state in gameplay systems.
4. Use the scene inventory to rank work: start with the main scene and the player ship, then port
   `MeshInstance3D`/mesh resources to glTF/OCPK, `AnimationPlayer` to `:animation-core`, `Control`
   screens to Compose/HUD and instanced scenes to `ScenePrefab`.
5. Port GDScript to Kotlin systems or `:lua-scripting`; translate signals to `:event`. The inventory's
   `attachedScripts` list is the shortest path to scripts that actually drive scenes.
6. Move resources to JSON/OCPK, AnimationPlayer clips to `:animation-core`, physics bodies and ship
   collisions to `:physics-jolt`, and Control/CanvasLayer UI to Compose Desktop or `ui-web`.
7. Keep the generated map under version control and re-run the tool after each Godot input change.

## 9. Verification

```bat
.\gradlew.bat :godot-migrate:test :godot-migrate:check --console=plain
.\gradlew.bat :input-actions:test --console=plain
```

Tests cover Godot 3 and 4 fixtures (multiline dictionaries, keyboard, gamepad button, joypad motion,
mouse, modifiers), duplicate actions, malformed/empty `[input]`, unknown controls, default merge,
dry run, atomic writes, invalid project paths, exact canonical map output, report determinism,
JSON/Markdown rendering and round-trip through `InputMapJson` into an `InputMap`.

Scene inventory tests cover Godot 4 and Godot 3 `.tscn` headers, nested nodes, instanced scenes,
sub_resource materials, attached `.gd`/`.cs` scripts, quoted escapes, multiline values, unknown
properties, a malformed file warning, exact aggregate counts, per-scene caps, the file-count cap,
`--no-scenes`, a project without scenes, relative paths and byte-identical JSON/Markdown output.
