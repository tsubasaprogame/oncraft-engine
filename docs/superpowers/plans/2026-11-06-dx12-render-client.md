# План: нативный DirectX 12 клиент рендера OnCraft

Дата: 2026-11-06
Исполнитель: Керн (dsh-агент, локальная модель qwen3.8-32k через Ollama)
Статус: УТВЕРЖДЁН Повелителем

## Цель

Отдельный нативный Windows-процесс `render-dx12` (C++, D3D12), который
подключается к существующему TCP-мосту `render-bridge` и рисует ту же сцену,
что и `render-lwjgl` (OpenGL 3.3). Мост и протокол НЕ меняются.

## Архитектурные основания (что уже изучено)

- Протокол: `render-api/.../RenderContract.kt`
  - Newline-delimited JSON поверх TCP loopback, порт **4747** (default).
  - Сервер→клиент: `RenderSnapshot`, `CommandAck`, `RenderProtocolError`.
  - Клиент→сервер: `RenderCommand`.
  - `schemaVersion = 1`. Дедуп: игнорировать снапшот, если `sequence` не
    вырос в рамках того же `systemId`.
- Мир (главное!): `SceneGeometry.kt`
  - `WORLD_SCALE = 10f`, `SHIP_HEIGHT = 0.65f`.
  - Мировые координаты: `x = px/10`, `y = 0.65`, `z = -py/10`.
- Тик: 33_333_333 нс (30 тиков/с). Интерполяция: `SnapshotInterpolator.kt`
  — lerp позиций кораблей/тел, угловой lerp heading через IEEEremainder.
- Меши: `Mesh.kt` — процедурные `cube()`, `ship()`, `sphere(segments=24, rings=12)`.
  Портировать генерацию вершин/индексов 1:1.
- Шейдеры (GLSL, портировать в HLSL): `render-lwjgl/src/main/resources/render/`
  — `basic.vert`, `basic.frag`, `instanced.vert`, `overlay.frag`.
- Клиент-сетевой слой (образец): `RenderClient.kt` — отдельный reader-тред,
  `LimitedLineReader`, буфер «последний снапшот».
- Ввод→команды (образец): `LwjglMain.kt`
  — L: REQUEST_LANDING; 1..9: оружие; A: ARM_ALL; X: CLEAR_TARGETS;
  Esc: CLEAR_LOCAL; Space: START_TURN; T: TAKEOFF; Enter/цифры: FACILITY;
  ЛКМ: пик цели / SET_AUTOPILOT (через screenToGround);
  колесо: zoom; ПКМ+драг: rotate камеры.
- Окно/тайтл: ack-и команд отражаются в заголовке окна.

## Железные границы

1. Не трогать `render-api`, `render-bridge`, игровую логику. Только новая
   папка `render-dx12/` в корне репозитория + документация.
2. Windows-only. Нативный код: C++17, MSVC 2022, Windows SDK 10.0.26100,
   CMake. Winsock2 (ws2_32.lib) для сети.
3. CMake-проект автономен: `cmake -S render-dx12 -B render-dx12/build` и
   сборка не должны ломать Gradle-сборку JVM-модулей.
4. Вендоренные зависимости — только заголовочные, с указанием источника.
5. Работа в git-ветке `dx12-render-client` (создать от текущего master).

## Ловушки машины (проверено)

- `curl.exe` и PowerShell `Invoke-WebRequest` НЕ работают (schannel сломан,
  SEC_E_NO_CREDENTIALS). Скачивать через **node** (`https.get` — OpenSSL
  работает). Node: `C:\Program Files\nodejs\node.exe`.
- `python` в PATH — заглушка Windows Store. Не использовать. При нужде:
  `C:\Users\User\Documents\kimi\Workspaces\телеграмм\owl\.venv\Scripts\python.exe`.
- JVM/Gradle работают (бригада OWL ими пользуется) — мост можно запустить.

## Этап 0 — Разведка (без кода)

1. Прочитать `AGENTS.md`, `AI_CONTEXT.md`, `docs/adr/002-render-bridge-and-llm.md`.
2. Прочитать: `RenderContract.kt`, `RenderJson.kt`, `RenderClient.kt`,
   `SnapshotInterpolator.kt`, `SceneGeometry.kt`, `Mesh.kt`, `OrbitCamera.kt`,
   `GlRenderer.kt` (структура, не каждую строку), шейдеры из `resources/render/`.
3. Лучшие практики D3D12 — через node-загрузку страниц:
   - https://learn.microsoft.com/en-us/windows/win32/direct3d12/direct3d-12-overview
   - https://learn.microsoft.com/en-us/windows/win32/direct3ddxgi/dxgi-flip-model
   - https://learn.microsoft.com/en-us/windows/win32/direct3d12/user-mode-callback-fences
   - Образцы (референс-структура): https://github.com/microsoft/DirectX-Graphics-Samples/tree/master/Samples/Desktop/D3D12HelloWorld (смотреть через raw.githubusercontent.com).
4. Скачать через node в `render-dx12/third_party/nlohmann/`:
   https://raw.githubusercontent.com/nlohmann/json/develop/single_include/nlohmann/json.hpp
   (MIT, указать в NOTICE).
5. Результат этапа: краткая заметка `render-dx12/NOTES.md` — что взято из
   каждого источника и какие решения приняты (swap chain flip-model, fences,
   per-frame allocators).

## Этап 1 — Скелет: окно + D3D12 + чистый кадр

1. `render-dx12/CMakeLists.txt`, `src/main.cpp`, `src/dx/`, `src/net/`, `src/scene/`.
2. Win32 окно 1280x720, WndProc, цикл сообщений.
3. D3D12: device (D3D_FEATURE_LEVEL_11_0), command queue, swap chain
   (2 буфера, DXGI flip-model, DXGI_FORMAT_R8G8B8A8_UNORM), RTV-heap,
   per-frame command allocator + list, fence на кадр, ожидание в конце кадра.
4. Очистка кадра тёмным цветом фона (взять тон у UiPalette.kt — тёмная тема).
5. Сборка скриптом `render-dx12/build.ps1` (cmake -A x64 + msbuild/–build).
6. **Критерий приёмки:** `build.ps1` зелёный, окно открывается, 60 fps,
   Alt+F4 закрывает без ошибок валидатором (включить D3D12 debug layer
   через `EnableDebugLayer` за флагом `#ifdef _DEBUG`).

## Этап 2 — Сеть: снапшоты в память

1. `src/net/BridgeClient.{h,cpp}`: Winsock TCP на `127.0.0.1:4747`
   (порт аргументом командной строки `--port`), reader-тред,
   построчный разбор nlohmann::json, дедуп по `sequence`/`systemId`
   (зеркало `RenderClient.accept`).
2. Структуры данных `scene/Snapshot.h` — зеркало RenderContract:
   Ship, Body, Combat, Location, Interaction (можно частично на этапе 2).
3. Режим `--probe`: N секунд собирать снапшоты, печатать статистику
   (count ships/bodies, tick, sequence) и выходить. Нужен для проверки без
   глаз — критерий: запущенный `render-bridge` + `--probe` показывает
   живые данные.
4. **Критерий приёмки:** `./oncraft-render-dx12 --probe 5` при работающем
   мосте печатает непустые снапшоты.

## Этап 3 — Сцена: паритет с OpenGL-клиентом

1. Камера `scene/OrbitCamera` — портировать математику из `OrbitCamera.kt`
   (rotate/zoom/screenToGround; view-proj матрицы — DirectXMath или свои
   row-major матрицы; внимание: D3D12 clip z [0..1], не [-1..1]!).
2. Меши `scene/MeshFactory.cpp` — порт cube/ship/sphere из `Mesh.kt`,
   vertex: position+normal, индексный буфер.
3. HLSL: `shaders/basic.hlsl` (VS+PS по basic.vert/frag) и
   `shaders/instanced.hlsl` (по instanced.vert — instanced drawing кораблей).
   Компиляция шейдеров на лету через D3DCompile из d3dcompiler.lib,
   блобы .cso кэшировать в build.
4. Отрисовка: тела (sphere) и корабли (instanced, per-instance world+
   color), глубина, resize окна (пересоздание RTV+depth), vsync.
5. Интерполяция `scene/Interpolator.cpp` — порт SnapshotInterpolator.
6. **Критерий приёмки:** окно DX12 рядом с окном OpenGL показывает одну
   и ту же живую сцену моста (позиции совпадают визуально).

## Этап 4 — Ввод и команды

1. Raw Input / обычные сообщения мыши-клавиатуры; маппинг как в LwjglMain.
2. Обратный канал: `RenderCommand` JSON-строкой в сокет (UUID через
   Win32 RPC UUID или свой счётчик+random; формат команд см. контракт).
3. Ack → заголовок окна.
4. **Критерий приёмки:** SET_AUTOPILOT по клику и START_TURN по Space
   работают против живого моста (корабль двигается в обоих клиентах).

## Этап 5 — Приёмка и документация

1. `render-dx12/README.md`: сборка, запуск, флаги, маппинг клавиш,
   известные расхождения с OpenGL-клиентом (overlay-ы текстом/боя —
   отдельной строкой: реализованы не будут в этом срезе, если не попросят).
2. Проверить по `docs/render-acceptance.md` — что применимо к нативному
   клиенту (пункты про platform/GL-only код).
3. Отчёт Повелителю: чек-лист паритета, время кадра, размер бинаря.

## Порядок работы для Керна

- Делать этапы строго по очереди. После каждого этапа: сборка/проверка
  критерия, краткая запись в `render-dx12/NOTES.md`.
- Если что-то не сходится с контрактом — остановиться и записать вопрос
  в NOTES.md, не угадывать.
- Коммит после каждого пройденного критерия приёмки (ветка
  `dx12-render-client`, сообщения `feat(dx12): этап N — ...`).
