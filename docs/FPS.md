# FPS foundation (`:fps-core`, `:fps-demo`)

Первый вертикальный срез шутера от первого лица: детерминированный контроллер на
Jolt `CharacterVirtual`, hitscan-оружие, арена и native-клиент с
first-person камерой и простым viewmodel.

## Модули

| Модуль | Граница |
|---|---|
| `:physics-jolt` | Обёртка `CharacterVirtual` (`JoltCharacter`, `JoltCharacterDef`, `JoltCharacterState`), raycast и fixed-step мир |
| `:fps-core` | `FpsWorld`, `FpsPlayerConfig`, `FpsInput`, `FpsWeaponConfig`, `FpsSnapshot`; без UI и рендера |
| `:fps-demo` | Арена, `RenderTcpServer`, `SET_FPS_INPUT`, маппинг в `RenderSnapshot`; `play-fps.bat` |

`:fps-core` не импортирует Compose, LWJGL или render-api. Маппинг в
render contract живёт в `:fps-demo`.

## Контроллер

- Jolt `CharacterVirtual` — капсула, `maxSlopeAngle`, `characterPadding`,
  `mass`, `maxStrength`; `extendedUpdate` разрешает коллизии, ступени и
  прилипание к полу.
- **Гравитация вызывается явно**: `JoltCharacter.applyGravity(dt)` добавляет
  `world.gravity * dt` к скорости. Сам `CharacterVirtual` не интегрирует
  гравитацию в `mLinearVelocity`.
- Ground-проверка — короткий raycast вниз из центра капсулы; `supported`
  учитывает нормаль склона и отсутствие вертикального импульса вверх.
- `FpsWorld.step()` — ровно один fixed tick (1/60 с), без wall clock и RNG.
- Управление: WASD, мышь, Space (прыжок), Shift (спринт), Ctrl (присед),
  LMB (огонь), F (перезарядка), R (респавн).
- Look-дельты — **сырые mouse counts**; сервер умножает их на
  `FpsPlayerConfig.mouseSensitivity`. Опущенные look-поля команды становятся
  нулём (импульс), опущенные кнопки/оси сохраняют предыдущее значение.

## Render contract

Аддитивные поля JSON v1:

- `RenderCameraMode.FIRST_PERSON`;
- `RenderCamera.eyePosition`, `yaw`, `pitch`, `eyeHeight` (radians, положительный
  pitch смотрит вверх);
- `RenderCommandKind.SET_FPS_INPUT` и поля `moveX`, `moveZ`, `jump`, `sprint`,
  `crouch`, `lookYawDelta`, `lookPitchDelta`, `fire`, `reload`, `reset`.

Native-клиент `--fps`:

- захватывает курсор (`CursorGrabMode::Locked`), читает `DeviceEvent::MouseMotion`;
- отправляет `SET_FPS_INPUT` с heartbeat 15 Гц и сразу при изменении;
- строит first-person `CameraFrame` из `eyePosition`/`yaw`/`pitch`;
- рисует клиентский viewmodel (коробка оружия) и центральную точку через
  существующий PBR-путь, без изменения протокола.

Binary v2 (`entities`/`camera`) по-прежнему не несёт: FPS-демо работает на
JSON Lines v1. Это осознанная граница, а не ошибка.

## Запуск

```powershell
.\play-fps.bat
.\play-fps.bat -SmokeTest
.\play-fps.bat -Backend gl -Port 4748
```

`play-fps.bat` поднимает `:fps-demo` на loopback-порту, собирает release
`oncraft-native`, открывает окно с `--fps` и останавливает демо при закрытии окна.

## Проверки

```bash
./gradlew :navmesh:test :physics-jolt:test :fps-core:test :fps-demo:test
./gradlew :render-api:test :render-bridge:test
cd render-client-rs && cargo test -p oncraft-native -p oncraft-protocol
```

Тесты покрывают: CharacterVirtual (пол, стена, прыжок, детерминизм), движение и
hitscan, cooldown/перезарядку, one-shot look, валидацию `SET_FPS_INPUT`,
first-person камеру и loopback-сервер.

## Границы

- Single-player demo: сеть, prediction и несколько игроков не подключены.
- Viewmodel — примитивы; импортированная модель/анимация оружия не добавлена.
- Присед меняет скорость и высоту камеры, но не форму капсулы.
- Нет HUD кроме центральной точки; полноценный HUD требует отдельного UI-среза.
- `CharacterVirtual` не сталкивается с другими character’ами без
  `CharacterVsCharacterCollisionSimple`.
