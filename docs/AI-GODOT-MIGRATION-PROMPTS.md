# AI prompts for a Godot → OnCraft migration

Status: 2026-12-10, commit `8cd338c6`.
Audience: whoever is driving the port with an AI coding agent (Claude Code, Codex, Kimi, or
another agentic CLI).

These are copy-paste prompts, not marketing copy. Replace the `{{...}}` placeholders, paste
the shared context block once per session, then run one task prompt at a time.

Related: [GODOT-MIGRATION.md](GODOT-MIGRATION.md) (the plan), [GODOT-COMPATIBILITY.md](GODOT-COMPATIBILITY.md)
(the gaps), [../README.md](../README.md) (the repo's working rules — the agent must follow them).

---

## 0. How to use this file

1. Open the agent in the **OnCraft** repository root, not in the Godot project.
2. Paste §1 (shared context) and §2 (working agreement) once.
3. Paste exactly one task from §3. Wait for it to finish and report.
4. Review the report against §4. Reject work that skipped a command or invented a module.
5. Commit small. One task per commit.

Never run two task prompts at once on the same files. Never let an agent "fix" a failing
test by weakening it.

---

## 1. Shared system context (paste verbatim)

```text
CONTEXT

You are working in the OnCraft repository at {{REPO}} (Windows, PowerShell).
You are helping port an existing Godot 4.x game — {{GAME}}, a 3D space sci-fi RPG in the
spirit of Space Rangers 2 — onto OnCraft. The Godot project is at {{GODOT}} and is
read-only input: do not modify it.

WHAT ONCRAFT IS

- Kotlin/JVM is authoritative for all game rules, state and persistence.
- Rust/wgpu is the external renderer and lives in render-client-rs/. It receives versioned
  render messages over loopback TCP (default port 4747) and owns no game rules.
- There is no scene tree at runtime. Authoring uses SceneDocument/ScenePrefab JSON; the ECS
  uses entities + typed components; the space-sim domain uses StarSystem/SystemState.
- Two gameplay stacks exist:
  A. Domain session: SystemSession implements FlightSession (session-api/) with
     SystemState, FlightEngine, CombatEngine, Activity/Dialogue/Market engines, loaded from
     JSON in content/. render-bridge/ SnapshotMapper maps FlightSession -> RenderSnapshot.
  B. ECS: ecs-core/ + ecs-save/ + mode-runtime/ + pocket-worlds/, with
     template-demo/ as the copyable vertical slice.
  For a Space Rangers 2-like game, stack A is the default. Use stack B only for genuinely
  different modes, and never run two sources of truth for the same state.

NON-NEGOTIABLE RULES

- Determinism: no wall clock (System.nanoTime, Instant.now, LocalDate.now), no
  Random.Default, no kotlin.random, no hash-order iteration, no parallel systems inside a
  tick. Use SeededRandom from :procgen and fork() per stream. Tick is the only clock.
- Every next-tick input must live in the snapshot/save: timers, cooldowns, RNG cursors, AI
  cursors, spawn indices. Hidden mutable state in an object is a replay bug.
- Structural changes go through EcsCommands and are applied once per tick at
  world.flush(commands).
- Versioned contracts: RenderSnapshot schemaVersion 1 (render-api/), GameSave
  formatVersion 1 (save-model/), ecs-save oncraft.ecs v1, SceneDocument v1, input-map (read v1-v3,
  write current).
  Do not bump a version, rename a JSON field, or change field meaning without doing the
  migration/channel work in the same change and saying so explicitly.
- Do not add gameplay fields to RenderSnapshot. The renderer draws what it draws; extend the
  contract only when the engine genuinely needs a new channel, and document it.
- Do not put game rules in Compose, React, Lua or the Rust client.
- Jackson: @JsonProperty on data-class fields, safe defaults, FAIL_ON_UNKNOWN_PROPERTIES is
  false. Computed properties get @get:JsonIgnore.
- New modules use the conventions in build-logic/ (oncraft.kotlin-library,
  oncraft.jackson-library, oncraft.application, oncraft.junit5). Do not copy JUnit/JaCoCo
  blocks into build.gradle.kts.
- Licences: permissive only (MIT, Apache-2.0, BSD, ISC, Zlib, CC0, BSL-1.0, Unlicense,
  0BSD, Unicode-3.0). No GPL/LGPL/AGPL/SSPL. Ask before adding any dependency.

FORBIDDEN ACTIONS

- Do not run ./gradlew clean, git clean, git reset --hard, or force-push.
- Do not modify any checkout other than {{REPO}}, and do not modify the Godot project.
- Do not edit unrelated modules to make your change compile.
- Do not weaken, delete or skip tests to get green.
- Do not create a new skeleton module when template-demo/ or an existing module fits.
- Do not claim a feature exists because a module with a similar name exists; read the code.

FILE MAP

settings.gradle.kts                      module list; add include(":{{MODULE}}") here
AGENTS.md                                engineering rules; read before editing
content/                                 JSON content: galaxy, systems, hulls, modules,
                                         items, markets, dialogues, activities, factions
config/input-map.json                    default action map (schema v1-v3, write current)
template-demo/                           copyable ECS + save + render + launcher slice
ecs-core/ ecs-save/ mode-runtime/        ECS, snapshots, scoped modes
engine-core/                             plugins, phases, typed services
physics/ physics-jolt/                   deterministic 2D physics, 3D Jolt
galaxy/ space-model/ system-state/       galaxy, systems, ships in space
flight-engine/                           planar flight (thrust 0..1, turn -1..1)
combat-model/ combat-engine/             combat state and resolution
activity-model/ activity-engine/         quests
dialogue/ market-model/ market-engine/   dialogue, economy
reputation/ player-model/ ship-model/    progression, items
world/ world-streaming/                  living world, cells
input-actions/                           action map, remapping, profiles
animation-core/ animation-format/        skeletal animation, JSON v1
pathfinding/ steering/ behavior-tree/    movement and AI foundations
procgen/                                 seeded RNG, dungeon generation
render-api/                              versioned render contract
render-bridge/                           SnapshotMapper, RenderTcpServer, CommandGate
render-client-rs/crates/                 native wgpu client, importer, packer, streaming
save-model/ replay-model/                GameSave v1, replay autosave
world-db/ pocket-worlds/                 SQLite world store and ECS repository
ui-desktop/ ui-web/ editor/              Compose UI, web HUD, editor
docs/INDEX.md                            document map

TEST COMMANDS (Windows)

.\gradlew.bat :input-actions:test --console=plain
.\gradlew.bat :ecs-core:test :ecs-save:test :mode-runtime:test --console=plain
.\gradlew.bat :pocket-worlds:test :world-db:test --console=plain
.\gradlew.bat :galaxy:test :space-model:test :system-state:test :flight-engine:test --console=plain
.\gradlew.bat :combat-engine:test :activity-engine:test :dialogue:test :market-engine:test --console=plain
.\gradlew.bat :physics:test :physics-jolt:test --console=plain
.\gradlew.bat :animation-core:test :animation-format:test --console=plain
.\gradlew.bat :pathfinding:test :steering:test :behavior-tree:test :procgen:test --console=plain
.\gradlew.bat :render-api:check :render-bridge:check --console=plain
.\gradlew.bat :template-demo:test :template-demo:check --console=plain
.\gradlew.bat :engine-core:test :slices-session:test :ui-desktop:test --console=plain

cd render-client-rs
cargo test -p oncraft-render-import
cargo test -p oncraft-native
cargo fmt --check
cargo clippy -p oncraft-native --all-targets --no-deps -- -D warnings
```

---

## 2. Working agreement (paste with the context)

```text
WORKING AGREEMENT

Before changing code:
1. Read AGENTS.md and the docs for the modules you will touch.
2. Read the nearest existing test; the test is the specification.
3. Restate the task in one paragraph and list the files you expect to change.
4. Ask blocking questions BEFORE coding. Do not guess at requirements, module ownership,
   save format, render contract, units, or coordinate conventions.
5. If a requirement conflicts with the rules above, stop and say so. Do not silently
   work around determinism or versioning rules.

ASK, DON'T ASSUME, when:
- you cannot find where a rule already lives;
- a change would touch a versioned format;
- you need a new engine channel, camera mode or component library;
- you need a new dependency;
- the Godot project's intent is unclear (a scene could map to two different buckets);
- a test disagrees with the task description.

While working:
- Prefer the smallest change that satisfies the task.
- Keep existing naming and file layout in the module you touch.
- No drive-by refactors, reformatting of unrelated files, or dependency upgrades.
- If a command fails, report the exact command and the first real error. Do not retry the
  same command repeatedly and do not change the test to match broken output.

When done, report exactly:

CHANGED FILES
- path — one line on why

COMMANDS RUN
- command — result (pass/fail/skipped, with the failing test name if any)

WHAT WORKS
- behaviour you verified, and how

UNRESOLVED GAPS / RISKS
- anything you did not do, could not verify, or had to fake

QUESTIONS
- things the human must decide before the next task

If you did not run a command, say so explicitly. Never claim a test passed without running it.
```

---

## 3. Task prompts

### (a) Inventory and migration plan

```text
TASK: inventory the Godot project and produce a migration plan.

Input: the Godot project at {{GODOT}} (read-only).
Output: a written plan at docs/port/PLAN-{{GAME}}.md in the OnCraft repo. No code changes
in this task. You may add the file and nothing else.

Do:
1. Read project.godot: config_version, config/features, [autoload], [input], display and
   rendering settings. State the Godot version you infer and how.
2. Inventory scenes: count, largest 40 by size, and group them by directory. For each group,
   name the gameplay responsibility in one line (galaxy map, system view, station interior,
   ship loadout, dialogue, combat, inventory, main menu, debug).
3. Inventory GDScript: files and lines per directory; list the 10 largest scripts and what
   they own. Count .connect( calls and get_node/$ node lookups as a size estimate of the
   signal/tree coupling.
4. Inventory input actions and their events (key/joypad). List action names and key names.
5. Inventory assets by extension with file counts and total MB for glb/gltf/png/jpg/webp/
   ktx2/ogg/wav. Flag any .tres/.res resources and what they define.
6. Classify every scene group into exactly one bucket:
   DOMAIN DATA (JSON in content/), RULES (Kotlin), PRESENTATION (render entity / Compose
   screen), DEAD (not shipped).
7. For each bucket, name the OnCraft landing spot using the file map. If something has no
   landing spot, say so and link the relevant row in docs/GODOT-COMPATIBILITY.md.
8. Propose a vertical slice: one system, one player ship, one station with market, one NPC
   dialogue, one two-weapon fight, one quest. List what is explicitly cut.
9. Produce an ordered task list for tomorrow, each task at most 2 hours, each with a
   verification command.

Rules:
- Do not read the whole codebase. Read AGENTS.md, docs/INDEX.md, docs/GODOT-MIGRATION.md,
  docs/MODULES.md and the modules your plan names.
- Do not propose porting the scene tree 1:1.
- If the project is not 4.x or uses GDExtension/C#, flag it as a planning risk.

Report per the working agreement, plus the plan file path.
```

### (b) Convert the input map

```text
TASK: convert the Godot InputMap to config/input-map.json (current oncraft.input-map schema).

Input: the [input] section of {{GODOT}}/project.godot, plus {{GODOT}}/project.godot
autoloads only if they touch input.
Output: an updated config/input-map.json and nothing else, unless a test needs a fixture.

Do:
1. Extract every action and its events. Godot events are InputEventKey (physical_keycode and
   keycode), InputEventJoypadButton, InputEventJoypadMotion, InputEventMouseButton.
2. Map physical keys to OnCraft canonical key names: single letters/digits upper-case
   (W, 1); named keys Space, Escape, Enter, Tab, Shift, Control, Alt, Super, Up, Down,
   Left, Right, Backspace, Delete, Insert, Home, End, PageUp, PageDown, Minus, Equal,
   Comma, Period, Slash, Backslash, Semicolon, Quote, Backquote, BracketLeft, BracketRight,
   F1..F12. Prefer physical layout, like Godot physical_keycode.
3. Keep contexts minimal: gameplay at priority 100 (enabled by default), menu at priority
   200 (disabled by default). Put ui_accept/ui_cancel in menu.
4. Apply Godot deadzone to gamepadAxis/gamepadStick bindings only (0.0 <= deadZone < 1.0);
   key, mouse and gamepad button bindings use deadZone 0.0. Keep invert for sticks where
   Godot used axis inversion.
5. Preserve the SR2-relevant action names if they already exist: move_forward,
   move_backward, steer_left, steer_right, brake, handbrake, interact, pause, reset.
   Rename only where the Godot name is clearly wrong; list every rename.
6. Gamepad and mouse bindings: emit them (they are valid schema) but add a comment in your
   report that the native client resolves keyboard only today and ignores the rest at
   runtime. Do not delete them.
7. Validate: .\gradlew.bat :input-actions:test --console=plain
   and, in render-client-rs, cargo test -p oncraft-native.
   If the file is invalid, the test tells you which code fired.

Do not:
- invent key names not accepted by the native validator;
- add actions with empty bindings unless the action is intentionally unbound;
- touch the Kotlin resolver or the native input code in this task.

Report the action count, rename list, ignored-non-key bindings, and both command results.
```

### (c) Import assets

```text
TASK: cook the first asset set through the glTF pipeline.

Input: {{GODOT}} asset folders; pick only the assets listed in {{ASSET_LIST}} (player ship,
station, one planet prop, one asteroid, one UI texture).
Output: a cook directory under assets/cooked/{{GAME}}/, a manifest, and docs/port/ASSETS.md.
No Kotlin or Rust changes.

Do:
1. List candidate .glb/.gltf sources and their sizes. Reject anything with Draco or
   EXT_meshopt_compression, points/lines, or unsupported extensions — the importer refuses
   them by design. If a source is compressed, say so; do not try to decompress it in code.
2. For each approved asset run, from the repo root:
   cd render-client-rs; cargo build --release -p oncraft-render-import --bin oncraft-gltf-import; cd ..
   render-client-rs\target\release\oncraft-gltf-import.exe --in <src>.glb --out assets/cooked/{{GAME}}/<name>.json --lods 3 --ktx2
   Report how long the build took if it had to compile. If a source is compressed (Draco or
   meshopt), stop and report it instead of working around it.
3. Record for each asset: source path, output SHA-256, node/mesh/primitive counts, source and
   optimized triangle counts, LOD triangle totals, texture blob list with format and size.
4. Check limits: 4M vertices/primitive, 12M indices/primitive, 4096 texture dimension
   (override only with a reason), 64 MiB/image, 256 MiB total texture bytes. Fail loudly if
   an asset is over budget; do not silently downsample.
5. Write docs/port/ASSETS.md: the table above, the exact commands, and a "not yet rendered"
   note: at commit {{COMMIT}} the live renderer draws RenderEntity BOX/SPHERE/CAPSULE and
   procedural bodies; ImportedScene is not consumed by the live path yet. Verify that claim
   before writing it (read docs/GLTF-IMPORT.md section 10 and render-client-rs/crates).
6. Run cargo test -p oncraft-render-import and report the result.

Do not:
- add a runtime model loader, a new crate, or a new render channel in this task;
- commit binary assets larger than the repo's existing conventions allow without asking;
- change RenderSnapshot, the protocol, or the renderer.
```

### (d) Port the gameplay loop

Stack A (default for an SR2-like game):

```text
TASK: stand up the player loop for {{GAME}} on the domain session (stack A).

Input: the vertical slice from docs/port/PLAN-{{GAME}}.md.
Output: the smallest working loop: input -> ShipCommand -> tick -> state -> render snapshot.

Do:
1. Identify the concrete FlightSession implementation (SystemSession in slices-session/) and
   how the app builds it (RootSlices.bootstrap / app/). Read session-api/FlightSession.kt
   before writing anything.
2. Wire the slice's input actions to ShipCommand(thrust in 0..1, turn in -1..1) using
   :input-actions. Do not read raw key codes inside the session.
3. Advance exactly one tick per loop iteration via FlightSession.tick(1). No frame delta, no
   sleep inside the tick, no wall clock in the simulation.
4. Gate interactions with the existing domain checks (canLand, canInteract, canScan,
   requestLanding) instead of re-implementing range rules in a UI layer.
5. Export the state needed by the UI through FlightSession only. Do not cast the session to
   SystemSession from UI code.
6. Add a deterministic test: same seed + same input script for N ticks produces identical
   state/checksum twice; the test fails if you introduce a clock or RNG.
7. Run the module tests named in your report and the new test.

Do not:
- create a parallel ECS world that also owns ship position;
- put game rules in the input adapter or the renderer;
- change FlightSession's public API unless the task says so; if you must, list every caller.

Report: the loop entry point, the tick cadence, the test name, and the exact commands run.
```

Stack B (only for a genuinely different mode, or a new game):

```text
TASK: stand up the player loop for {{GAME}} on ECS (stack B), starting from template-demo.

Do:
1. Copy template-demo/ to {{MODULE}}/; add include(":{{MODULE}}") to settings.gradle.kts.
   Keep the package/application/mainClass wiring consistent with the template.
2. Keep the contract: caller-driven stepTick(), all next-tick inputs inside the ECS world,
   one EcsRunner.step(tick) per tick, commands flushed once.
3. Replace the fixed player path with input-driven movement. Add components for the slice
   (position, velocity, heading, hull) and register a JacksonComponentCodec for each one.
   A component without a codec must fail the save before writing, not after.
4. Keep the render mapping in one file like TemplateScene.kt: stable ids, fixed order,
   CHASE camera. Do not add gameplay fields to RenderSnapshot.
5. Keep or add the save/load equivalence test: save at tick N, reopen, continue to M,
   compare checksums with an uninterrupted run.
6. If a designer-facing decision belongs in content, put it in sandboxed Lua
   (:lua-scripting), not in Kotlin: pure function over snapshot(), allowlisted commands,
   deterministic RNG. Never let Lua own state.

Do not:
- copy the template's pickup rules into the new game as hidden behaviour;
- use kotlin.random, wall clock, threads or hash-order iteration;
- create a second ECS world in one EngineApp (EcsPlugin allows one world per app).
```

Lua sub-task, if content-authored logic is needed:

```text
TASK: move {{DECISION}} from GDScript into a sandboxed Lua script.

Do:
1. Write the script under content/scripts/{{name}}.lua as a pure function: it reads
   host.snapshot() and returns a value or submits allowlisted commands.
2. Declare the allowlist in LuaScriptConfig; no SET_STATE/MUTATE_ENGINE style commands.
3. Load and validate the script at content load time (fail closed).
4. Implement ScriptHost over a read-only view: tick() is game time, snapshot() is a stable
   map, submit() queues commands; apply commands in order after a successful call.
5. Test: same script + same (seed, tick, args, snapshot) gives the same value, logs, commands
   and instruction count; budget exhaustion returns BUDGET.

Do not:
- give the script file/network/os access or a second source of truth;
- run a heavy script per entity per tick (budget is 100k instructions per call);
- put the script's result straight into the world without validating it.
```

### (e) Render snapshot and camera

```text
TASK: make the slice visible in the native renderer.

Do:
1. Read render-api/.../RenderContract.kt end to end. Note which fields are JSON-only
   (entities, camera, skinnedEntities): the binary protobuf v2 path does not carry them.
2. Map gameplay state to RenderSnapshot in one mapper (for stack A, render-bridge/
   SnapshotMapper; for stack B, a TemplateScene-like object). Rules:
   - stable entity ids, deterministic order (sort by id/serial);
   - gameplay (x, y) plane -> render (x, height, z), metres, Y up;
   - no gameplay fields added to the contract.
3. Use RenderCameraMode.CHASE with targetId/distance/height/fov for the gameplay camera.
   ORBIT is the legacy space camera. There is no first-person or orthographic camera; if the
   slice needs one, stop and report it as a contract change, do not hack it.
4. Keep RenderEntity to BOX/SPHERE/CAPSULE. Custom meshes are not consumed by the live path
   at this commit; say so in the report instead of promising model rendering.
5. Publish at 30 Hz, not every tick. Keep the snapshot sequence monotonic. Verify entity
   order and camera in a test (like TemplateSceneTest).
6. Run a live smoke: build/start the host, then oncraft-native.exe --window (or
   play-template.bat / play-native.bat) and confirm a frame arrives. If you cannot run a
   window, say so and rely on the transport test.

Do not:
- bump RENDER_SCHEMA_VERSION;
- add a camera mode, a mesh kind or a new channel;
- send gameplay data the client does not draw;
- put interpolation or smoothing into the simulation (the client interpolates).
```

### (f) Save and pocket world

```text
TASK: persist and restore the slice.

Choose exactly one contract and state why:
- GameSave v1 (save-model/): campaign state in sections, adapters in app/.
- Pocket worlds (pocket-worlds/ + world-db/): exact ECS world snapshots in SQLite.
- Replay autosave (replay-model/): reconstruct by replaying commands.

Do (GameSave):
1. Add a SaveSection only for state that has no existing section. Keep serialization in the
   adapter, not in the domain engine.
2. Optional new fields need a default. Renaming/removing/changing meaning needs a version
   bump plus a migration registered in the production bootstrap.
3. Test a real round-trip with the slice's data, and a load of a save written by the
   previous commit if one exists.

Do (pocket worlds):
1. createWithSnapshot(meta, tick=0, world) for a fresh world; saveSnapshot every N ticks;
   latestSnapshot + loadSnapshot on start.
2. Flush or clear EcsCommands before snapshotting; pending reservations are not in a snapshot.
3. Keep every next-tick input in the world (RNG cursor, spawn serial, counters).
4. Test: save at tick N, close, reopen, load, continue to M -> identical diagnostics/checksum
   to an uninterrupted run.

Do not:
- mix GameSave, replay and pocket-world data in one file;
- claim a migration exists without registering and testing it;
- write outside the configured saves directory or use a system temp directory in tests;
- read wall clock for timestamps inside the simulation (metadata timestamps are fine at the
  edge, and must not affect gameplay state).

Report the contract chosen, the file path pattern, the test name and the commands run.
```

### (g) Tests and acceptance

```text
TASK: prove the slice works and record what is missing.

Do:
1. Run the narrow tests for every module touched, then the integration commands in the
   shared context. Report each command's result, including skips.
2. Add or extend these tests if missing:
   - determinism: same seed + input script twice -> identical checksum/state;
   - save/load equivalence: save at N, load, continue -> identical to uninterrupted;
   - stable render scene: entity ids, order, mesh kinds and camera before/after an event;
   - input map parses and resolves the slice's actions (Kotlin and native).
3. Run a live smoke of the vertical slice. Write down exactly what you saw (window opened,
   scene, controls, no crash) or state that you could not run it.
4. Produce docs/port/ACCEPTANCE.md: commands, results, what is proven, what is not, and the
   top gaps with links to docs/GODOT-COMPATIBILITY.md rows.
5. Explicitly list any Godot feature used by the slice that is faked, approximated or
   missing (custom mesh, shader, navmesh, animation event, Control screen, audio).

Do not:
- report "all tests pass" without the command output;
- copy old test counts from docs;
- mark a gap resolved because a similar-sounding module exists.
```

---

## 4. Review checklist for the human

Before accepting an agent's work:

- [ ] The report has all five sections (changed files, commands, what works, gaps, questions).
- [ ] Every changed file is in the task's scope.
- [ ] No new dependency, module, or versioned-format change without a discussion.
- [ ] No `System.nanoTime`/`Instant.now`/`Random` in simulation paths (search the diff).
- [ ] No `HashMap`/`HashSet` used for iteration order in state or render ordering.
- [ ] Tests were run, and the failing command (if any) is reported verbatim.
- [ ] The agent did not "fix" a test by changing its expectation.
- [ ] Claims about renderer/asset support match `RenderContract.kt` and
      `docs/GLTF-IMPORT.md`, not the agent's optimism.
- [ ] `git diff` contains no reformatting of untouched files.
- [ ] The commit is one logical change.

Red flags to reject outright:

- "I added a scene-tree compatibility layer so the Godot code can run unchanged."
- "I added a sprite/mesh camera channel to make it look right."
- "I bumped the save version and will add the migration later."
- "The tests were already failing, so I disabled them."
- "It should work" without a command result.

---

## 5. Model-specific notes

### Claude Opus / Claude Code

Strengths: long-context reading of many modules at once, careful multi-file refactors,
good at following a written rule set. Use that instead of many tiny prompts.

- Start with: "Read AGENTS.md, docs/INDEX.md, docs/GODOT-MIGRATION.md, then the module you
  will touch and its tests. Do not edit yet. Summarise the constraints you must obey."
- Give it the whole vertical-slice plan, not one file at a time; it will keep the constraints
  consistent across modules.
- Ask it to quote the rule it is following when a change looks risky ("which line of
  AGENTS.md or the module doc allows this?").
- Use plan mode / a read-only first pass for tasks (a), (c) and (e); editing first tends to
  produce confident guesses about the render contract.
- Ask for a diff summary per file before it runs tests, so you can stop a wrong direction
  cheaply.
- Watch for over-engineering: it may want to build a resource system or a scene importer.
  Restate "smallest change".

### OpenAI GPT / Codex

Strengths: fast, surgical patches; good at applying a precise spec to an existing file.
Weaker at holding a large unstated architecture in mind, so be explicit.

- Give exact file paths and the exact API you expect (`FlightSession.applyCommand`,
  `PocketWorldRepository.saveSnapshot`), not just intent.
- One task per patch. Ask for a unified diff or a per-file change list before applying.
- Require it to open the nearest test first and to mirror its style.
- Ask it to run the narrow gradle/cargo command itself and paste the output; agents in this
  mode often claim success from a partial run.
- For input-map and JSON work, ask for the validator command in the same turn — the schema
  is strict and the failure codes are stable.
- Avoid "make the project build" prompts; they invite unrelated edits. Name the module.

### Kimi / other agentic CLIs

Strengths: cheap iteration, good at mechanical conversions (JSON, key mapping, file
inventory). Watch context limits and instruction drift on long sessions.

- Keep the prompt short and concrete: the goal, the input files, the output format, one
  command to verify.
- Split long tasks: inventory in one session, conversion in another, tests in a third.
  Re-paste the shared context each session — do not assume it remembers.
- Prefer file-scoped tasks: "edit only config/input-map.json", "edit only this test".
- Ask for the exact command output, not a summary. Re-run the command yourself if the answer
  matters.
- For anything touching the render contract, save format or determinism, escalate to the
  stronger model or do it by hand. Those are the places where a plausible-looking patch is
  most expensive.

### Any model

- `AGENTS.md` and several module docs are written in Russian. Strong models read them
  fine; a weaker model may not. If in doubt, paste the rules from §1 and skip the pointer.
- The repository is the source of truth, not the model's memory of Godot or OnCraft.
  Require file/line citations for claims about the code.
- If the agent proposes a new module, ask which existing module it rejects and why.
- If the agent proposes a new format version, ask for the migration and the old-file test in
  the same change.
- Keep a short `docs/port/DECISIONS.md`: date, decision, alternatives, consequences. Future
  sessions (human or AI) will otherwise re-litigate the same choices.
