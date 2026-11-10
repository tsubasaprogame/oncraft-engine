# Нативный импорт GLB и Земля в OnCraft

`:render-lwjgl` загружает статические GLB-модели через заранее подготовленный ресурсный пакет. WebView, Three.js, Assimp и видео с облаками не используются. Земля рендерится нативно через OpenGL 3.3 с базовой текстурой, объёмными облаками и тёплыми огнями городов на ночной стороне.

## Повторный импорт Земли

Команда выполняется из корня этой копии OnCraft:

```bash
python tools/import_glb.py ../earth-cloud-lab/public/models/earth.glb --model-id habitable
```

Исходный GLB не изменяется. Его SHA-256:

```text
c92dd811b773258ab085255796498b882c773e1e704e0d2631e8eab568f2b59b
```

Результат записывается в `render-lwjgl/src/main/resources/models/habitable/`:

- `manifest.json` — версия формата, primitives, материалы, bounds и SHA-256 источника;
- `geometry.bin` — позиции, нормали, UV и индексы;
- `basecolor-0.png` — базовая текстура;
- `night.png` — независимая скалярная карта ночных огней;
- `SOURCE.md` и лицензии — происхождение и условия распространения.

Конвертер центрирует геометрию и нормализует её размер. Повторный импорт с тем же входом даёт одинаковые geometry и manifest.

## Импорт другой модели

```bash
python tools/import_glb.py path/to/model.glb --model-id my_model
```

Необязательный `--output` задаёт другой каталог пакета. По умолчанию используется `render-lwjgl/src/main/resources/models/<modelId>/`.

Чтобы сущность использовала пакет, её `RenderBody.modelId` должен совпадать с `modelId`. Существующий сетевой протокол менять не требуется. Импорт не заменяет автоматически все корабли, станции или планеты.

Поддерживаются:

- GLB 2.0 с JSON- и BIN-chunk;
- nodes, meshes и triangle primitives;
- позиции, нормали и первый UV-набор;
- стандартные целочисленные индексы glTF;
- base color texture и base color factor;
- opaque и alpha-mask материалы;
- встроенные PNG/JPEG-текстуры.

Первая версия не поддерживает skinning, morph targets, GLTF-анимации, точки/линии, внешние URI-ресурсы, Draco/Meshopt/KTX2 и полный metallic-roughness PBR. Неподдерживаемый формат отклоняется с ошибкой вместо скрытой потери геометрии.

## Качество облаков

Параметр `-Doncraft.render.cloudQuality=<качество>` принимает:

| Качество | Шаги raymarch | Масштаб облачного FBO |
|---|---:|---:|
| `light` | 24 | 0,45 |
| `balanced` | 48 | 0,60 |
| `detail` | 72 | 0,80 |

По умолчанию используется `balanced`.

## Отдельный просмотр Земли

Из корня проекта в Windows:

```powershell
.\gradlew.bat :render-lwjgl:run --console=plain `
  -Doncraft.render.earthPreview=true `
  -Doncraft.render.earthSun=day `
  -Doncraft.render.cloudQuality=balanced
```

`oncraft.render.earthSun` принимает `day`, `terminator` или `night`. Preview открывается с размером кадра 1920×1080 и не требует игрового bridge.

Для автоматического снимка добавьте путь:

```powershell
.\gradlew.bat :render-lwjgl:run --console=plain `
  -Doncraft.render.earthPreview=true `
  -Doncraft.render.earthSun=terminator `
  -Doncraft.render.earthCapture=render-lwjgl/build/reports/earth-import/manual.png `
  -Doncraft.render.cloudQuality=balanced `
  -Doncraft.render.vsync=false
```

После 180 отрисованных кадров создаются PNG и одноимённый JSON с GPU, FPS, p95 и `glError`.

## Полная приёмка

Нужны JDK 17+ и Python 3. Из корня проекта:

```bash
python tools/verify_earth_import.py --quality balanced --with-game
```

Скрипт заново создаёт `day`, `terminator` и `night`, а с `--with-game` дополнительно запускает обычную сцену через `:render-bridge`. Для игровой проверки выбирается отдельный свободный loopback-порт; уже запущенные экземпляры OnCraft не завершаются. Игровой отсчёт кадров начинается только после первого реального network snapshot.

Условия замера:

- 1920×1080;
- 180 отрисованных кадров, из них 120 в измерительном окне;
- VSync отключён только для этой проверки;
- обязательные `glError=0`, непустой PNG и отсутствие fallback;
- фактические FPS зависят от GPU, драйвера и текущей сцены.

Результаты находятся в `render-lwjgl/build/reports/earth-import/`:

- `day.png`, `terminator.png`, `night.png`, `game.png`;
- одноимённые JSON и логи;
- `game-bridge.log`;
- `verification.json` с итоговым `status`.

Полезные варианты:

```bash
python tools/verify_earth_import.py --quality light --modes day
python tools/verify_earth_import.py --quality detail --output render-lwjgl/build/reports/earth-detail
python tools/verify_earth_import.py --quality balanced --with-game --timeout 240
```

## Проверенный результат

Проверка 2026-11-06, `balanced`, 1920×1080, VSync off, AMD Radeon RX 9070 XT:

| Режим | Средний FPS | p95 кадра |
|---|---:|---:|
| День | 559,7 | 2,219 мс |
| Терминатор | 525,7 | 2,231 мс |
| Ночь | 567,9 | 2,285 мс |
| Игровая сцена через bridge | 634,8 | 2,062 мс |

Во всех четырёх режимах `glError=0`; итог `verification.json` — `passed`. Это локальный замер, а не гарантированная частота кадров на другой конфигурации.

## Ошибки и fallback

- Отсутствующий или повреждённый пакет модели оставляет прежнюю процедурную сферу и пишет короткую диагностику.
- Отсутствующая ночная текстура отключает только огни городов.
- Ошибка инициализации облаков оставляет текстурированную планету без облаков.
- Приёмочный скрипт считает эти fallback ошибкой проверки, чтобы старый или упрощённый кадр не был принят за успешный результат.

## Тесты

```bash
python -m unittest discover -s tools -p test_import_glb.py -v
python -m unittest discover -s tools -p test_verify_earth_import.py -v
./gradlew.bat :render-lwjgl:check
```

Coverage gates `:render-lwjgl`: LINE не менее 80 %, BRANCH не менее 75 %.

## Исходники и лицензии

Проект `earth-cloud-lab` остаётся отдельно и не изменяется при импорте. Происхождение модели и ночной карты указано в `render-lwjgl/src/main/resources/models/habitable/SOURCE.md`; полные MIT-тексты лежат рядом с ресурсами. Сводка по ресурсам рендера и подтверждённому пользователем происхождению панорамы — `docs/ASSET-LICENSES.md`.

Исходная GLB не переводится под MIT автоматически. Ночная карта распространяется под MIT Earth Cloud Lab, адаптированное облачное ядро Procedural Terrains — под MIT ZyFou с сохранением уведомления. Перед распространением новой модели добавьте её собственные сведения об источнике и лицензии.
