# RPG vertical slice (`:rpg-demo`)

`play-rpg.bat` launches an original first-person RPG slice on the shared
schema-v1 render bridge and native wgpu client. It is fully original OnCraft
content: no third-party game data or assets are imported.

## Run

```powershell
.\play-rpg.bat
.\play-rpg.bat -SmokeTest
.\play-rpg.bat -Backend gl -Port 4748
```

The launcher starts `:rpg-demo:run` on loopback port `4747`, builds the release
`oncraft-native.exe` when missing, opens it with `--window --rpg ...`, and stops
the host when the window closes. `-SmokeTest` runs a headless presentation
client and asserts a `system=rpg-demo` snapshot with entities and a
`FIRST_PERSON` camera.

## Controls

| Action | Input |
|---|---|
| move | `W`/`A`/`S`/`D` |
| look | mouse motion (raw counts; server applies sensitivity) |
| jump | `Space` |
| sprint | `Shift` |
| sword attack | left mouse button |
| spell cast | right mouse button or `Q` |
| interact / open postern or gate | `E` |
| reset the slice | `R` |

## Slice flow

1. **Cinderwatch** — escape the cell block, open the rusted postern with `E`.
2. **Cinderwatch Road** — walk out into Thornvale valley and follow the road.
3. **Gloamfang ambush** — three raiders attack on the road; use the sword or
   spell bolts to clear them.
4. **Spear Gate** — reach the walled city of Alderwatch and interact with the
   gate to open and enter it.
5. **Alderwatch** — the quest completes inside the city; `R` resets the slice.

## HUD and rendering

- The additive `rpgHud` field on schema-v1 `RenderSnapshot` carries location,
  phase (`EXPLORING`/`COMBAT`/`COMPLETE`/`DEFEATED`), health/magicka/stamina,
  compass heading and objective bearing/distance, quest tracker, interaction
  prompt, timed banner and viewmodel animation values.
- The native client renders this HUD through the built-in overlay (`--rpg`
  requires `rpgHud` in the snapshot and never falls back to the space or race
  HUDs), uses the outdoor atmosphere sky by default and the default FXAA pass.
- The first-person viewmodel is an original client-local PBR sword and focus
  crystal driven by `viewmodelSwing` / `spellFlash`; the FPS gun is not reused.
- Input is sent as additive `SET_RPG_INPUT` render commands. Binary schema v2
  does not carry `rpgHud` or RPG command fields yet; the RPG bridge uses JSON.

## Verification

```powershell
.\gradlew.bat :rpg-demo:test :render-api:test --console=plain
cd render-client-rs
cargo test -p oncraft-protocol -p oncraft-client-core
cargo test -p oncraft-wgpu-renderer --lib overlay
cargo test -p oncraft-native --lib cli::tests --lib input::tests
cargo test -p oncraft-native --lib render_loop::tests::rpg_viewmodel
```

`--rpg` is a window-only mode: it conflicts with `--race`, `--fps`,
`--net-input`, `--demo`, `--snapshot` and bridge-free model modes.

### Sandbox Vulkan QA

GPU-dependent checks (native window, Vulkan rendering, screenshots) can run in
Windows Sandbox on a CPU Vulkan driver such as Mesa lavapipe when the host must
stay headless:

1. Stage the native client (`oncraft-native.exe` plus its VC++ runtime DLLs),
   an installed `:rpg-demo:installDist` tree, a JDK 21, and a lavapipe ICD
   (`lvp_icd.x86_64.json` + `vulkan-1.dll`).
2. Map those folders read-only into the sandbox (`C:\app`, `C:\rpg-demo`,
   `C:\jdk`, `C:\tools`) and a writable `C:\results`, disable virtual GPU and
   networking, and register the ICD under
   `HKLM\SOFTWARE\Khronos\Vulkan\Drivers` with `VK_DRIVER_FILES`/`PATH`
   pointing at `C:\tools\lvp\lvp_icd.x86_64.json`.
3. Start `org.oncraft.rpg.demo.RpgDemoMainKt` from the installed libs, wait for
   `port=4747`, then start `oncraft-native.exe --window --rpg --backend vulkan
   --width 1280 --height 720 --no-vsync --no-audio --port 4747`.
4. Drive the focused window with synthetic keyboard/mouse input (sprint to the
   postern, `E`, run to the ambush, sword/spell combat, travel to the Spear
   Gate, `E`, `R` reset) while polling the server stdout for tick/phase/quest
   state, and capture client screenshots into `C:\results` at each milestone.
5. Stop both processes and shut the sandbox down when finished.
