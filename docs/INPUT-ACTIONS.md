# INPUT-ACTIONS: Device-Agnostic Input Actions

`docs/INPUT-ACTIONS.md` describes `:input-actions`, a pure Kotlin/JVM foundation for mapping physical
controls to game actions. The tick resolver depends on `:core` only and has no LWJGL, winit, Compose,
JNI, socket or wall-clock dependency. The optional configuration/persistence layer adds Jackson and
`java.nio.file` for `config/input-map.json` and user profiles; see
[INPUT-MAP.md](INPUT-MAP.md). Native windows, browser HUDs and UI toolkits are expected to translate
their own events into abstract snapshots later.

The layer is genre-neutral: RPG, racing, RTS, roguelike, flight and menu UI all use the same action,
context and tick model. Game-specific meaning lives in action names and in the consumer.

## 1. Goals

- Platform-neutral control identities for keys, mouse buttons, gamepad buttons, axes and sticks.
- A complete per-tick input snapshot instead of an event queue, so dropped events cannot leave a key
  stuck.
- Deterministic action resolution: no wall clock, no hash iteration order, no parallel state.
- Explicit contexts with priorities for gameplay, HUD, menu and modal input.
- Axis dead zones with rescaling, inversion, scaling and stable multi-binding combination.
- Tick-based input buffering for jump/attack windows.
- Two-button chords and N-ary chord specs (with an optional primary trigger) as optional binding
  sources.
- Static conflict detection for ambiguous buttons and overlapping chords/chord specs, with automatic
  resolution when user profiles rebind keys.
- Stable diagnostics for logs, tests and in-game debug overlays.

## 2. Module layout

```text
input-actions/src/main/kotlin/org/oncraft/input/
  ActionId.kt          ActionId value class and validation
  InputControl.kt      Key, MouseButton, GamepadButton, GamepadAxis, GamepadStick
  InputSignal.kt       one button/axis sample
  InputFrame.kt        immutable, ordered per-tick snapshot
  InputContext.kt      context id, priority, default enablement and optional frame predicate
  ContextSnapshot.kt   immutable enabled-context snapshot for push/pop
  ActionBinding.kt     ActionBinding, Chord, ChordBinding, scoped bindings, BindingSlot/BindingKind
  ChordSpec.kt         ChordSpec, ChordSpecBinding, ScopedChordSpecBinding
  InputMap.kt          immutable map + builder + toBuilder + copy-on-write rebinding + findConflicts
  InputConflict.kt     InputConflict, InputConflictKind, ConflictResolution, ConflictResolver
  InputMapConfig.kt    versioned JSON DTOs, validation and InputMap.fromConfig/toConfig
  InputMapJson.kt      canonical Jackson reader/writer
  InputProfile.kt      sparse user overrides and InputSettings merge
  InputSettingsStore.kt atomic profile persistence
  ActionState.kt       ActionState and ControlState
  InputActions.kt      tick-driven resolver, contexts, buffers
  InputDiagnostics.kt  stable snapshot and toText()
  Internal.kt          deterministic ordering, clamping and dead-zone math
  InputErrorCode.kt    stable failure codes and InputException
input-actions/src/test/kotlin/org/oncraft/input/
  InputControlTest.kt
  ChordSpecTest.kt
  ChordSpecActionsTest.kt
  InputFrameTest.kt
  InputMapTest.kt
  InputMapConfigTest.kt
  InputMapConflictTest.kt
  InputBindingSlotsTest.kt
  InputContextStackTest.kt
  InputContextPredicateTest.kt
  InputMapRemapTest.kt
  InputMapIntegrationTest.kt
  InputSettingsStoreTest.kt
  InputActionsTest.kt
  InputDiagnosticsTest.kt
```

Configuration, remapping and persistence are covered by [INPUT-MAP.md](INPUT-MAP.md).

## 3. Controls, signals and frames

### Control names

Names are canonical engine identifiers, not native key codes. Implementations must not silently
alias or case-fold them: `Key("W")` and `Key("w")` are different controls. Recommended convention is
ASCII PascalCase, with dotted action ids in lower case.

| Type | Example | `stableId` |
|---|---|---|
| `Key` | `Key("W")`, `Key("Space")`, `Key("Escape")` | `key:W`, `key:Space` |
| `PhysicalKey` | `PhysicalKey("KeyW")`, `PhysicalKey("Space")` | `physical:KeyW`, `physical:Space` |
| `MouseButton` | `MouseButton("Left")` | `mouse:Left` |
| `GamepadButton` | `GamepadButton("South")` | `pad:South` |
| `GamepadAxis` | `GamepadAxis("LeftTrigger")` | `axis:LeftTrigger` |
| `GamepadStick` | `GamepadStick("Left", StickAxis.X)` | `stick:Left:x` |

Names must be non-blank, must not carry surrounding whitespace and must not contain ISO control
characters. `StickAxis` is `X` or `Y`; separate sticks are distinguished by the stick name.

`PhysicalKey` uses the W3C `KeyboardEvent.code` value, so it identifies a key by position rather than
by the layout-dependent character. Adapters that can report both layers should emit `PhysicalKey`
alongside `Key`; a physical binding wins over a logical `Key` binding for the same action in the same
context (see §6).

### Input signals and frames

```kotlin
sealed class InputSignal {
    data class Button(val control: InputControl, val isDown: Boolean) : InputSignal()
    data class Axis(val control: InputControl, val value: Float) : InputSignal()
}

val frame = InputFrame.of(
    InputSignal.Button(InputControl.Key("W"), isDown = true),
    InputSignal.Axis(InputControl.GamepadStick("Left", StickAxis.X), 0.65f),
)
```

`InputFrame` is a **complete snapshot**, not a delta and not an event list. Every tick the adapter
reports all currently held buttons and all current axis values. A control absent from the frame is
released (`0`), which clears stale signals. Duplicate button/axis signals and non-finite axis values
are rejected. Axis values are finite at construction and clamped into `-1..1` by the frame.

Press/release transitions are deliberately **not** supplied by the adapter:

- `Button` describes current physical state, so an adapter that drops or coalesces an event cannot
  leave a key logically stuck.
- `InputActions.update` derives `wasPressed`/`wasReleased` from the previous tick and exposes them
  as booleans in `ControlState` and `ActionState`.
- Axis press/release edges at control level are zero-crossings; dead zones belong to bindings.

Frames and signals iterate in `InputControl.stableId` order regardless of insertion order.

## 4. Action map

```kotlin
val map = InputMap.builder()
    .context("gameplay", priority = InputContext.GAMEPLAY_PRIORITY)
    .context("menu", priority = InputContext.MENU_PRIORITY, enabledByDefault = false)
    .addAction(ActionId("move.forward"))
    .addAction(ActionId("menu.confirm"))
    .bind("gameplay", ActionId("move.forward"), InputControl.Key("W"))
    .bind("menu", ActionId("menu.confirm"), InputControl.Key("Enter"))
    .build()
```

Rules:

- Action ids are non-blank and ordered lexicographically. Duplicate action ids are rejected with
  `DUPLICATE_ACTION`.
- Context ids are equally validated; duplicate contexts are rejected with `DUPLICATE_CONTEXT`.
- A binding targets an action that must already exist; the context may be declared before or after
  the binding and is validated on `build()` (`UNKNOWN_ACTION`, `UNKNOWN_CONTEXT`).
- Registering the exact same context/control/scale/dead-zone/inversion/ramp tuple twice is rejected
  with `DUPLICATE_BINDING`. Binding the same control with a different scale or ramp is allowed, as
  is using the same control in another context.
- A control may feed several actions in the same context (fan-out); context consumption is about
  visibility to lower contexts, not exclusive use inside one context.
- Actions with no bindings are allowed and always resolve neutral. They are useful in maps that are
  extended with `toBuilder()`.
- The map is immutable after `build()`. Public lists are unmodifiable; later builder calls do not
  affect an already-built map. `toBuilder()` is the explicit rebuild path.

### Binding slots and kinds

Every `ActionBinding` carries two metadata fields:

```kotlin
val map = InputMap.builder()
    .context("gameplay", priority = InputContext.GAMEPLAY_PRIORITY)
    .addAction("pause")
    .bind(
        "gameplay",
        "pause",
        InputControl.Key("Escape"),
        kind = BindingKind.FIXED,   // always keeps its default control
    )
    .bind(
        "gameplay",
        "move_forward",
        InputControl.Key("W"),
        slot = BindingSlot.PRIMARY,
    )
    .build()
```

- `BindingSlot` (`PRIMARY`, `SECONDARY`, `GAMEPAD`) labels a binding's role for settings UIs. It
  does not change resolution and is not part of the duplicate-binding tuple.
- `BindingKind` (`ASSIGNABLE`, `FIXED`, `HIDDEN`) controls reassignment: `FIXED` bindings survive
  profile merges (`InputProfile.applyTo`), conflict resolution never drops them, and
  `rebind`/`removeBinding` reject them with `FIXED_BINDING`. `HIDDEN` bindings resolve exactly like
  `ASSIGNABLE` ones; the flag only tells settings UIs not to list them.

Neither field affects `update()` resolution, conflict detection or determinism. JSON
representation and merge semantics are documented in [INPUT-MAP.md](INPUT-MAP.md).

### Binding ramp

`ActionBinding.ramp` is an optional attack rate for **button** bindings:

```kotlin
.bind("gameplay", "thrust", InputControl.Key("W"), ramp = 0.25f)
```

While the control is held, the contribution is multiplied by
`min(1, heldTicks * ramp)`. With `ramp = 0.25f` the action reaches full value after four ticks;
`ramp = null` (the default) keeps the instant contribution and existing maps resolve identically.
Axes already carry an analog value, so `ramp` is ignored for axis controls. `ramp` must be finite
and positive, and is part of the duplicate-binding tuple.

## 5. Contexts and priority

Contexts are enabled explicitly on `InputActions`:

```kotlin
val input = InputActions(map)
input.enableContext("menu")   // menu overlay now owns its controls
input.disableContext("menu")
input.setContextEnabled("menu", true)
```

Enabled contexts are visited by descending priority, then by id. Recommended priorities leave room
for overlays: `GAMEPLAY = 0`, `HUD = 100`, `MENU = 1000`, `MODAL = 2000`.

A context owns **every control referenced by its bindings, chords and chord specs**, whether or not
the bound action is currently active. Once a higher-priority context owns a control, lower contexts
see that control as released (`0`). This prevents a menu confirm key from also firing a gameplay
action, and prevents an analog stick from leaking from a modal into the game. Disabling the context
removes the reservation.

Context switching clears action edge history on the next `update`:

- Held controls in a newly active context report `wasPressed = true` on the switch tick.
- Actions that are no longer visible report neutral; no stale `wasPressed`/`wasReleased` edge is
  carried over and `isDown` cannot remain stuck.
- Buffers are intentionally kept across a context switch so a buffered jump can survive closing a
  menu. Consumers that do not want this can call `consumeBuffered` or start a fresh `InputActions`.

Multiple enabled contexts may map the same action; contributions from visible bindings combine with
the same rule as multiple bindings on one action.

### Context stack

Nested UI states (menu over gameplay, a modal over a menu) are easier to save and restore than to
replay as individual `enableContext`/`disableContext` calls. `pushContexts()` captures the enabled
state of every context into an immutable `ContextSnapshot`; `popContexts(snapshot)` restores it:

```kotlin
val snapshot = input.pushContexts()   // before opening the settings menu
input.enableContext("menu")
// ... user interacts ...
input.popContexts(snapshot)           // on close, the previous set is back
```

Snapshots are value objects created only by `InputActions`, compare by content and are safe to hold
across ticks; several can be nested and popped in reverse order. A pop changes the enabled set on the
next `update`, which clears action edge history exactly like `setContextEnabled`. Predicate-driven
activation is **not** captured — a snapshot records persistent enabled state only, never contexts
that a frame predicate would activate.

### Predicate-driven activation

A context may carry an optional `predicate: (InputFrame) -> Boolean`. On every `update`, a context is
also treated as active when it is **not** explicitly enabled and its predicate holds on the current
frame. Explicit enablement always takes precedence, so a predicate is only consulted for contexts
that are currently disabled:

```kotlin
val map = InputMap.builder()
    .context("gameplay")
    .context(
        "radar",
        priority = InputContext.HUD_PRIORITY,
        enabledByDefault = false,
        predicate = { frame -> frame.isDown(toggleKey) },  // RADAR-style overlay
    )
    .addAction("scan")
    .bind("radar", "scan", InputControl.Key("F"))
    .build()
```

This is the "priority condition" pattern: a context that listens only while a condition holds,
without a full mode switch. Predicates are pure functions of the frame and must be deterministic and
side-effect free; they are runtime metadata and are never serialized to JSON (the `oncraft.input-map`
schema is unchanged). They do not affect conflict detection, determinism guarantees or the
`activeContexts` property, which lists explicitly enabled contexts only.

## 6. Binding resolution

For an axis binding:

```text
raw   = frame value clamped to -1..1
dead  = 0                                                   when |raw| <= deadZone
        sign(raw) * (|raw| - deadZone) / (1 - deadZone)     otherwise
value = clamp((invert ? -dead : dead) * scale, -1..1)
```

`deadZone` must be finite and `0.0 <= deadZone < 1.0`. Rescaling means the dead-zone edge maps to
`0` and full deflection still maps to `1`, so no resolution is lost above the threshold. Inversion is
applied after the dead zone and before scaling. `scale` must be finite and non-zero; values outside
`-1..1` after scaling are clamped.

For a button binding, `deadZone` is ignored. The contribution while held is `scale` (or `-scale` when
inverted) multiplied by the optional `ramp` factor from §4; while released it is `0`. A negative
scale can be used instead of `invert`; both are supported but should not be mixed confusingly.

If an action has an active `PhysicalKey` binding in a context, its logical `Key` bindings for that
same action are skipped for that tick. This keeps an adapter that emits both layers (for example
winit's `KeyW` plus logical `W`) from producing a second, layout-dependent contribution when the
user authored a physical binding. The preference is per action and context; other actions are
unaffected.

Combination per action:

- `isDown` is true when **any** visible button or active chord/chord-spec is down, or **any** visible
  axis has a non-zero post-dead-zone value. This is button OR, not a sum.
- `value` is the contribution with the **largest absolute value**. Ties keep the first contribution
  in deterministic order: higher-priority context first, then binding registration order inside the
  map. A later binding never replaces an earlier contribution with equal magnitude.
- Button and axis bindings may be mixed freely on one action; `isDown` is the OR and `value` is the
  max-absolute contribution.
- The final value is always finite and clamped into `-1..1`.

Multiple bindings are therefore well suited to digital fallbacks (keyboard `W` plus a gamepad
trigger), opposite directions (`+1` and `-1` sources), and sensitivity variants, without arithmetic
double-counting.

## 7. Tick semantics

`InputActions.update(frame)` advances exactly one tick:

```kotlin
input.update(frame)
val jump = input.action(ActionId("jump"))
if (jump.wasPressed || input.consumeBuffered(ActionId("jump"))) {
    // start jump
}
```

`ActionState` contains:

| Field | Meaning |
|---|---|
| `isDown` | Current resolved down state |
| `wasPressed` | Down now, not down on the previous tick |
| `wasReleased` | Up now, down on the previous tick |
| `value` | Combined, clamped `-1..1` value |
| `pressedTicks` | Consecutive ticks down; `0` while up |
| `releasedTicks` | Consecutive ticks up; `0` while down; starts at `1` on the first idle tick |

The resolver reads no clock. `InputActions.tick` is a counter of completed updates. Running the same
frame sequence twice produces identical action states, control states and `InputDiagnostics.toText()`.

`ControlState` exposes `isDown`, `wasPressed`, `wasReleased` and `value` for any control. Missing
controls report neutral state; a control that disappears while down reports `wasReleased = true` for
that one tick. Controls that are in the frame but not registered in the map are still accepted and
queryable; they simply feed no action.

## 8. Buffering

```kotlin
input.update(frame)
if (input.bufferIfPressed(ActionId("jump"), ticks = 5)) {
    // the press was buffered automatically
}
// later, possibly from another system:
if (input.consumeBuffered(ActionId("jump"))) {
    startJump()
}
```

`buffer(action, ticks)` (also exposed as `buffered(action, ticks)`) arms a deterministic window. A
call made after update `N` is consumable after updates `N+1 .. N+ticks`. The first update after
arming exposes the full tick count; each following update decrements it. Re-arming replaces the old
window. `consumeBuffered` returns `true` once and clears the buffer. `bufferedTicks` reports the
remaining consumable updates and `bufferIfPressed` is the common one-call helper.

Buffers are tick-based and survive context switches; they are not wall-clock timeouts. Invalid tick
counts (`<= 0`) and unknown actions are rejected.

## 9. Chords and chord specs

```kotlin
InputMap.builder()
    .context("gameplay")
    .addAction("move.left")
    .addAction("move.right")
    .addAction("dash")
    .bind("gameplay", "move.left", InputControl.Key("A"))
    .bind("gameplay", "move.right", InputControl.Key("D"))
    .bindChord("gameplay", "dash", InputControl.Key("A"), InputControl.Key("D"))
    .build()
```

A chord contains exactly two different button controls and is canonicalized by `stableId`, so
`bindChord(A, D)` and `bindChord(D, A)` are the same chord. Axis controls are rejected.

While a chord is active in a context it **suppresses the individual bindings of both its controls
inside that same context for that tick**. In the example, holding `A` and `D` fires `dash` and
`move.left`/`move.right` do not fire. Releasing one control makes the chord release and the
remaining individual binding can press. Chord controls are still owned by the context, so lower
contexts never see them. A chord is inactive if a higher-priority context has consumed one of its
controls.

### N-ary chord specs

`ChordSpec` generalizes the two-button chord to any number of controls and adds an optional
`primary` trigger control:

```kotlin
val grapple = ChordSpec(listOf(shift, space), primary = space)
val combo = ChordSpec.of(shift, ctrl, space)   // canonical order, no primary
InputMap.builder()
    .context("gameplay")
    .addAction("grapple")
    .addAction("combo")
    .bindChordSpec("gameplay", "grapple", grapple)
    .bindChordSpec("gameplay", "combo", combo)
    .build()
```

The rules mirror chords: at least two **distinct button** controls are required (axis controls are
rejected), `ChordSpec.of(...)` orders controls by `stableId` like `Chord.of`, and an active spec
suppresses the individual bindings of **all** of its controls in its context for that tick.

The `primary` control changes only the action's **press edge**, not its `isDown` window:

- the spec is active (and the action `isDown`) while every control is held, exactly as without a
  primary;
- `wasPressed` is true only on the tick when the primary is **newly pressed** while every other
  control is held — the normal completion edge is blocked while the spec is active;
- completing the spec with a control other than the primary (for example holding the primary first
  and pressing the rest afterwards) produces no fresh press edge.

A spec without a primary behaves like a two-button chord: the edge follows the action's own
down/up trajectory and fires on the completion tick.

Duplicate detection is unified across both forms: the key is the sorted set of control `stableId`s
plus the primary id, so a binary chord and an equal two-control spec without a primary collide with
`DUPLICATE_BINDING`, while specs that differ only by their primary are distinct bindings.

## 10. Conflict detection and resolution

`InputMap.findConflicts()` statically detects binding smells:

```kotlin
val conflicts = map.findConflicts()
for (conflict in conflicts) {
    println(conflict.toText())
}
```

Two kinds exist:

- `AMBIGUOUS_CONTROL` — one **button** control feeds two or more distinct actions in one context.
  Pressing it fires all of them. Axis controls are deliberately exempt: one stick axis driving
  `move_forward` and `move_backward` with opposite inversion is a supported dual-rail pattern whose
  contributions the resolver combines by value.
- `CHORD_OVERLAP` — two or more chords or chord specs in one context use the same set of controls, so
  holding them fires every bound action. Grouping is by the exact control set: a binary chord and an
  equal two-control spec without a primary overlap, and two specs with different primaries on the same
  set overlap as well.

Findings are deterministic: contexts in `contexts()` order (descending priority, then id), within a
context sorted by kind, then controls, then actions. `InputConflict.message` is a readable one-liner
and `InputConflict.toText()` is the stable golden-test form.

Conflicts are a smell report, not a resolution failure — `InputActions.update` still produces
deterministic results for every map. Rebinding UIs should call `findConflicts()` before applying user
changes. `InputProfile.applyTo` can resolve them automatically:

```kotlin
val merged = profile.applyTo(defaultConfig)            // default: REPLACE
val strict = profile.applyTo(
    defaultConfig,
    ConflictResolver { ConflictResolution.REJECT },    // fail on any clash
)
```

After the plain merge, every conflict that involves an action overridden by the profile is resolved:

- `REPLACE` (default) — the overridden action wins; the other action's bindings on the contested
  controls are dropped in that context. This mirrors the auto-removal mature console-style remappers
  perform when a key is reassigned away from an occupied binding.
- `REJECT` — the merge fails with `InputErrorCode.CONFLICT`.

A conflict between two actions that are both overridden always fails with `CONFLICT` (there is no
default binding to drop). Conflicts that exist entirely within the default map are left untouched for
backward compatibility; inspect them separately. The merge loop recomputes conflicts after each
removal, so chained clashes resolve in one call.

## 11. Diagnostics

`InputActions.diagnostics()` returns a snapshot with stable ordering:

- contexts by descending priority then id;
- actions by `ActionId`;
- controls by `InputControl.stableId`.

```text
tick=2
activeContext=menu
contexts:
  menu priority=1000 enabled=true default=false
  gameplay priority=0 enabled=true default=true
actions:
  jump down=false pressed=false released=false value=0 pressedTicks=0 releasedTicks=1 buffer=2
  menu.confirm down=true pressed=true released=false value=1 pressedTicks=1 releasedTicks=0 buffer=0
controls:
  key:Enter down=true pressed=true released=false value=1
```

`toText()` is intended for logs and golden tests. Its layout is stable for a given build but is not a
machine format.

### Binding queries for UI/HUD

Settings and HUD code can ask the immutable map instead of walking it:

```kotlin
val binding = map.currentBindingFor(InputControl.Key("W")) // highest-priority context, then action id
val all = map.bindingsFor(InputControl.Key("W"))           // ScopedActionBinding, canonical order
val actions = map.actionsUsing(InputControl.Key("W"))      // includes chords and chord specs
```

`bindingsFor`/`actionsUsing` return unmodifiable lists in canonical order; `actionsUsing` is
deduplicated and lexicographically sorted. `currentBindingFor` returns only direct bindings and
prefers the highest-priority context, so a menu rebind does not get hidden by a gameplay binding.
All three are pure queries with no clock, RNG or hash iteration.

## 12. Adapter mapping

Adapters live in their own modules and only produce `InputFrame` snapshots plus context
enable/disable calls. They must not duplicate game rules, dead zones or buffering.

| Source | Mapping sketch |
|---|---|
| winit (Rust native client) | `PhysicalKey`/`KeyCode` → canonical `Key` names and W3C `PhysicalKey` names; cursor button → `MouseButton`; gilrs/winit gamepad events → `GamepadButton`/`GamepadAxis`/`GamepadStick`; axis values normalized to `-1..1`; snapshot each tick. |
| LWJGL/GLFW (`:render-lwjgl` and future clients) | `GLFW_KEY_*` → `Key("W")`, `GLFW_MOUSE_BUTTON_*`, `GLFW_GAMEPAD_BUTTON_*`, `GLFW_GAMEPAD_AXIS_*`; `glfwGetKey`/`glfwGetGamepadState` once per tick. |
| Compose Desktop / editor | key events, pointer buttons and controller APIs → the same control names; feed one frame per game tick. |
| Browser HUD / net-render input | keyboard/pointer state in `ui-web` → bridge message → frame on the Kotlin side. Existing `W/S/A/D/Space/R` race keys map directly to actions (`throttle`, `steer`, `brake`, `handbrake`, `reset`) instead of ad-hoc held-key structs. |

The native race input resolves the shared input map: keyboard bindings and
gilrs-backed gamepad snapshots feed opposite action bindings, and the window
cancels those actions into the same wire command. This module still does not
change render or network contracts.

Adapter checklist:

1. Emit a full frame every tick, even when nothing changed.
2. Normalize stick and trigger ranges to `-1..1` before creating `GamepadStick`/`GamepadAxis`
   signals. Triggers that are physically `0..1` should be remapped by the adapter if the game wants
   a centred axis.
3. Use stable, documented control names and keep one translation table per platform.
4. Toggle contexts on menu/modal open/close; do not synthesize "key up" events to clear state.
5. Drive `InputActions.update` from the same tick as movement/physics, and consume `wasPressed`
   once per tick.

## 13. Determinism, limitations and non-goals

Guarantees:

- No wall clock, `Random`, threads, hash-order iteration or platform API inside the resolver.
- No action state survives a context switch in a way that can keep `isDown` stuck.
- Stable ordering in frames, map queries, combination tie-breaks and diagnostics.
- Immutable maps and frames after construction.

Limitations:

- This is not a polling loop and does not read devices. An adapter must supply frames.
- It does not implement text input, IME, clipboard, OS shortcuts, gesture recognition, touch
  pressure, device enumeration, rumble, LEDs or hot-plug policy.
- It has no event queue, key-repeat emulation or timestamped events. Everything is one tick.
- It is single-threaded. Do not call `update` from multiple threads.
- Analog-to-digital conversion threshold is expressed through dead zones and action consumers; there
  is no separate "pressed at 0.5" hysteresis mode yet.
- Transport, render commands and multiplayer authority are out of scope. A networked game must
  decide whether it sends actions or raw control intent; this module does not change the render,
  network or physics contracts.

Non-goals: replacing renderer/native input code, adding platform input libraries, changing
`render-client-rs`, networking, race physics or ECS/AI/animation modules.

## 14. Verification

```bash
./gradlew :input-actions:test :input-actions:check
```

Tests cover button transitions across ticks, stale controls, dead-zone rescale/invert/clamp,
multiple-binding combination and tie-breaks, duplicate action/binding/chord/chord-spec handling,
context priority and consumption, context-switch edge clearing, context-stack push/pop and
predicate-driven activation, buffer expiry/consume, chord suppression, N-ary spec activation and
primary-edge semantics, conflict detection ordering and profile conflict resolution (replace/reject),
binding slot/kind defaults, serialization and fixed-binding enforcement, immutability, diagnostics
order and frame-sequence determinism.
