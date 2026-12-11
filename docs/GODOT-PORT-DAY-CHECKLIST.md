# Godot → OnCraft: чеклист на первый день

Короткая практическая версия [GODOT-MIGRATION.md](GODOT-MIGRATION.md) для 3D space RPG
(SR2-подобная игра). Подробные таблицы, матрица совместимости и промпты для
Claude/Codex/Kimi — в [GODOT-MIGRATION.md](GODOT-MIGRATION.md),
[GODOT-COMPATIBILITY.md](GODOT-COMPATIBILITY.md) и
[AI-GODOT-MIGRATION-PROMPTS.md](AI-GODOT-MIGRATION-PROMPTS.md).

## 0. Проверить окружение

```bat
java -version
cargo --version
.\gradlew.bat :godot-migrate:test :input-actions:test
```

Нужны JDK 17+ и Rust. GPU — любой Vulkan/DX12-адаптер; headless-проверки работают без него.

## 1. Перенести управление одной командой

```bat
.\gradlew.bat :godot-migrate:run --args="--project C:\path\to\godot-game --out config/input-map.json --report build\godot-migration\report.md --merge-default"
```

Что произойдёт:

- `project.godot` (Godot 3.x или 4.x) разбирается без запуска Godot;
- keyboard, gamepad button/axis и mouse-события превращаются в `oncraft.input-map` v1;
- `ui_*`, `pause`, `cancel` уходят в контекст `menu`, остальное — в `gameplay`;
- отчёт перечисляет actions/events/warnings, файлы проекта и рекомендации под
  thrust/yaw/pitch/roll/fire/target/dock/map;
- результат проверяется через `InputMap`/`InputMapJson`.

Посмотреть отчёт и поправить конфликты:

```bat
type build\godot-migration\report.md
```

Дальше управление можно менять без кода: `config/input-map.json`, `InputProfile` и
native-панель **Input Map** (F1 → Rebind/Save/Reload).

## 2. Импортировать 3D-ассеты

```bat
cd render-client-rs
cargo run -p oncraft-render-import -- --in ..\assets\ship.glb --ocpk ..\assets\ship.ocpk --ktx2
cargo run -p oncraft-render-import -- --in ..\assets\station.glb --ocpk ..\assets\station.ocpk --ktx2
cd ..
```

`--ktx2` кодирует текстуры в BC7 KTX2 (permissive `basis-universal`). Без `--ktx2`
получится RGBA8, это тоже поддерживается.

Проверить, что модель реально рисуется:

```bat
play-model.bat assets\ship.ocpk
play-model.bat assets\ship.ocpk -SmokeTest
play-model.bat assets\ship.ocpk -DebugUi
```

Динамические корабли/станции: игра публикует `RenderSnapshot.modelInstances`
(`id`, `modelId`, transform, tint), а native регистрирует модели по id:

```bat
oncraft-native.exe --window --scene snapshot.json ^
  --model ship=assets\ship.ocpk --model station=assets\station.ocpk
```

Одна GPU-загрузка на `modelId`, инстансы группируются по модели; неизвестный id
пропускается с диагностикой. Модель со скином и клипами анимируется через GPU
skinning; `[`/`]` переключают клип у всех именованных моделей. Пока нет LOD,
CSM-теней и разного клипа на инстанс.

Если своих моделей ещё нет, сначала проверьте пайплайн на встроенных фикстурах:

```bat
play-model.bat render-client-rs\fixtures\model-scene\scene.json

rem Реальный GLB со скином и клипом `wave`.
play-model.bat render-client-rs\fixtures\model-scene\skinned-hero.glb -Clip wave

rem Оборудование на кости `hand`.
play-model.bat render-client-rs\fixtures\model-scene\skinned-hero.glb ^
  -Clip wave -Attach hand=render-client-rs\fixtures\model-scene\scene.json
```

`play-model.bat` собирает native-клиент и не поднимает Kotlin render bridge.

## 3. Не переносить scene tree 1:1

Для SR2-подобной игры используйте готовый домен, а не копию Godot-сцены:

| Godot | OnCraft |
|---|---|
| `Node`/`SceneTree` | ECS-компоненты + `ModeRuntime` |
| сигналы | scoped events, не глобальные per-frame listeners |
| GDScript | Kotlin или sandboxed Lua |
| `Resource`/`.tres` | JSON-контент или OCPK |
| `InputMap` | `config/input-map.json` |
| `MeshInstance3D` | glTF/GLB → `ImportedScene` → OCPK → render |
| `AnimationPlayer` | `animation-core` (пока без полного AnimationTree) |
| `NavigationAgent3D` | pathfinding/steering; 3D navmesh пока нет |
| `Control` UI | Compose Desktop или web HUD, не 1:1 |
| `GameSave`/`FileAccess` | GameSave v1, `ecs-save`, `pocket-worlds` |
| autoload/singleton | typed service/plugin |

Домен, который уже есть: `:galaxy`, `:space-model`, `:system-state`, `:flight-engine`,
`:player-*`, `:combat-*`, `:activity-*`, `:dialogue`, `:market-*`, `:world`,
`:reputation`, `:save-model`, `:pocket-worlds`.

## 4. Вертикальный срез на день

Не портировать всю игру. Собрать один срез:

1. одна звёздная система;
2. один корабль игрока (модель + полёт);
3. одна станция (модель + диалог/рынок);
4. один диалог и одна Activity;
5. сохранение и загрузка с идентичным состоянием;
6. 3–5 моделей, импортированных через `--ktx2 --ocpk`.

Всё остальное — потом, через контент и доменные модули, а не через переписывание
каждой Godot-сцены.

## 5. Что пока отсутствует или ограничено

- dynamic instances уже работают через `RenderSnapshot.modelInstances` и
  `--model id=path`; `--model-scene` принимает JSON, OCPK и raw `.glb`/`.gltf`;
- imported skinning/clips работают через GPU skinning (`--model-clip`,
  `--attach`), но нет blending/state machine и разного клипа на инстанс;
- glTF alpha modes, `KHR_materials_transmission` (alpha-приближение) и
  `--material-overrides` работают; камера model-scene кадрирует mm CAD-детали;
- полный PBR material graph, normal/metallic/roughness-текстуры в model-scene — нет;
- `Sprite2D`/`TileMap` — нет render-канала, использовать Compose Canvas или
  отложить;
- `Control`-дерево — переписывается на Compose/web HUD;
- `.tscn` не конвертируется автоматически: отчёт даёт инвентарь, перенос сцен —
  ручной;
- GDScript не конвертируется автоматически: Kotlin или Lua;
- 3D navmesh, кастомные shader'ы, console/mobile export — вне текущего среза.

## 6. Проверки перед коммитом порта

```bat
.\gradlew.bat :godot-migrate:test :input-actions:test :mode-runtime:test
cd render-client-rs
cargo test -p oncraft-native -p oncraft-wgpu-renderer
cargo fmt --all -- --check
cd ..
```

Детерминизм: никаких wall clock, `Random.Default`/`kotlin.random`, hash-order и
параллельных потоков в игровой логике; RNG — seeded; события — FIFO; команды —
через `ModeRuntime`/`EcsRunner`.
