# IRON YARD • Derby Six

Демолишн-дерби: детерминированная 2D-симуляция Derby Six (Kotlin) плюс 3D-сцена
арены из конвертированного Spline-пакета `IYS1` и оверлейный HUD в native wgpu-клиенте.

Модуль и демо автономны: сервер **не** выполняет bootstrap `RootSlices` и не грузит
JSON-контент. Симуляция публикует снапшоты по loopback TCP (порт по умолчанию `4747`,
`systemId = "iron-yard"`), native-клиент рендерит 3D-сцену и HUD.

## Запуск

```bat
play-iron-yard.bat
play-iron-yard.bat -SmokeTest
play-iron-yard.bat -Port 4748 -Backend gl
```

Лаунчер вызывает `scripts/Start-OnCraftNative.ps1 -IronYard`:

1. собирает `:iron-yard-demo:classes` и поднимает хост `:iron-yard-demo:run` с
   `-Doncraft.render.port=<port>`;
2. при необходимости собирает release `oncraft-native.exe`;
3. открывает окно с `--iron-yard` (и `--protocol auto`, мост говорит JSON Lines v1);
4. останавливает хост и клиентское дерево процессов после закрытия окна.

Ручной запуск двух процессов (из корня репозитория):

```bash
./gradlew :iron-yard-demo:run
# отдельный терминал:
./render-client-rs/target/release/oncraft-native.exe --window --iron-yard --protocol json
```

`--iron-yard` требует `--window` и конфликтует с `--race`, `--fps`, `--rpg`,
`--net-input`, `--demo` и replay `--snapshot` (нужен живой мост).

## Управление

| Действие | Клавиши |
|---|---|
| Газ / тормоз / руль | `W/S/A/D` или стрелки |
| Ручник | `Space` |
| Закись азота (N₂O) | `Shift` |
| Сброс машины | `R` |
| Пауза | `P` |
| Подтвердить действие UI | `Enter` |
| Выбор / зона (`1`–`9`) | `1`–`9` |
| Тест / назад | `T` |
| Звук вкл/выкл | `M` |
| Тряска камеры вкл/выкл | `K` |
| Кнопки меню/гаража, категории и опции тюнинга | мышь (клик по панелям HUD) |

При потере фокуса окна удерживаемые клавиши сбрасываются, а идущий заезд ставится на паузу.

## Контракт и транспорт

Все новые каналы — **аддитивные поля schema v1 JSON Lines**:

- Команда `RenderCommandKind.SET_IRON_YARD_INPUT`:
  - `ironYardKeys` — полный отсортированный набор удерживаемых имён клавиш
    (заменяет предыдущий набор целиком);
  - `ironYardAction` — дискретное действие UI (`pause`, `test`, `pick:3`,
    `cat:2`, `opt:4` и т.д., строки JS-протокола оригинальной сцены);
  - `ironYardValue` — необязательный числовой аргумент.
- `RenderSnapshot.ironYardHud: RenderIronYardHud?` — состояние меню/гаража/теста/заезда,
  полосы тюнинга, варианты магазина, таблица позиций, радар, зоны повреждений и подписи
  кнопок. `null` скрывает оверлей и не сериализуется.
- `RenderSnapshot.ironYardScene: RenderIronYardScene?` — визуальный канал сцены:
  - `objects: List<RenderIronYardObject>` — индекс объекта в IYS1 (`index`), мировые
    метры `position`/`scale` и радианы `rotation` (Эйлер `YXZ`, как `RenderEntity`),
    `visible`, цвет `#rrggbb` (`color`), `emissive` (`0..1`), `alpha`, `blend`;
  - `marks` / `marksChanged` — 240 слотов следов торможения по 12 `Double`
    (4 мировые угловые точки четырёхугольника). Пустой `marks` при
    `marksChanged=false` означает «следы не менялись», клиент использует кэш;
  - `meshes` — динамические меши (`RenderIronYardMesh`): тюнинговые детали из
    `IronYardBuild` (`CarPart.built`), смятие стоковых панелей (`CarPart.mesh`) и
    деформированные семейства мусора (`fams`). Геометрия (`positions`/`indices`)
    присылается только при изменении (или каждые 120 тиков как полный рефреш для
    новых клиентов); при пустых `positions` клиент переиспользует уже загруженную
    на GPU модель. Пока стоковая деталь/мусор деформированы, клиент заменяет их базовый
    меш динамическим и убирает замену после сброса вмятия.

**JSON Lines only.** Binary schema v2 (protobuf) не содержит `ironYardHud` и
`ironYardScene` и теряет их при перекодировании (так же, как `raceHud`/`rpgHud`).
Сервер IRON YARD по умолчанию использует `RenderProtocolMode.JSON`.

Дельта-движок (`SnapshotDeltaBuilder`) не переносит `ironYardHud`/`ironYardScene`
внутри `RenderSnapshotDelta`, поэтому любое их изменение заставляет билдер вернуть
`null` (полный снапшот), а не пустую дельту-пропуск.

## Как native-клиент рисует сцену

1. При старте окна `--iron-yard` клиент читает `IYS1` пакет (путь по умолчанию
   `iron-yard-demo/src/main/resources/org/oncraft/ironyard/scene.bin.gz`, переопределяется
   переменной окружения `ONCRAFT_IRON_YARD_SCENE`) и декодирует его
   `decode_iron_yard_scene` из `wgpu-renderer` (модуль `iron_yard_scene.rs`).
2. Чистый модуль `native/src/iron_yard.rs` (`infer_parents`) восстанавливает
   родительские индексы из плоского DFS-порядка записей (предки всегда имеют меньший
   индекс). Каждая из 322 геометрий регистрируется один раз через
   `register_model_asset("iron-yard-geom-<g>", ModelScene)` плюс blend-варианты для
   геометрий `FX *` и один общий quad-меш для следов торможения.
3. На каждом кадре локальные матрицы берутся из оверрайдов `objects` (иначе из базовых
   IYS1), мировые матрицы считаются одним проходом по дереву. Непокрашенные заводские
   панели активной машины наследуют цвет корня кузова, трим/резина/стекло получают
   цвета по материальным ключам имени. Каждый видимый меш-объект становится
   `ModelInstanceDraw` (`tint`, `emissive`), и весь пакет отправляется через
   `set_model_instances` — геометрия на GPU не перезаливается.
   Поддеревья корней машин, не активированных хостом (`active` в симуляции и
   отсутствующих в `objects`), скрываются: в гараже стоит только выбранная машина,
   а на старте заезда все 9 активных участников.
4. Тюнинговые и деформированные меши (`meshes`) загружаются через
   `upsert_model_asset` (модель `iron-yard-dyn-<id>`), нормали пересчитываются по
   треугольникам при их отсутствии. Трансформы `meshes` локальны относительно
   `objectIndex` (для тюнинга — корень машины, для смятого стока — сама деталь).
5. Следы торможения строятся из кэшированного массива `marks` через общий blended
   quad-меш (`iron-yard-mark-quad`). Сам placeholder-объект `BrakeTrails` и два
   декоративных текстовых декаля билборда (`P46 board text ...`) пропускаются, чтобы
   не рисовать артефакты плоского экспорта.
6. HUD рисуется нативным оверлеем (`wgpu-renderer/src/overlay.rs`), отдельные
   правила игры в Rust не дублируются.

Если пакет сцены не найден или повреждён, клиент пишет ошибку в stderr и продолжает
работу в режиме «только HUD», не падая.

## Проверки

```bash
./gradlew :iron-yard-demo:test :render-api:check :race-demo:test
./play-iron-yard.bat -SmokeTest
```

В `render-client-rs` для тестов, создающих временные папки, убедитесь, что `TMP` и
`TEMP` указывают на доступный Windows-каталог (не на MSYS-путь `/tmp`):

```bash
cd render-client-rs
TMP="$PWD/target/test-tmp" TEMP="$PWD/target/test-tmp" cargo test -p oncraft-native --lib iron_yard
cargo clippy -p oncraft-native --all-targets --no-deps -- -D warnings
```
