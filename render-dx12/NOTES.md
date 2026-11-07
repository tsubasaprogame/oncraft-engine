# Конспект разведки (Этап 0) — подготовлен Аколитом

Контекст у тебя — 65536 токенов (хватает с запасом), модель — kern-devstral.
Мелкие файлы (до 3 KB) читать можно: OrbitCamera.kt, UiPalette.kt,
SceneGeometry.kt, SnapshotInterpolator.kt, шейдеры в resources/render/.

## Протокол (зеркало render-api)

- TCP loopback, newline-delimited JSON, порт 4747 (аргумент `--port`).
- Сервер→клиент по строке: объект с `type` = `SNAPSHOT` | `COMMAND_ACK` |
  `PROTOCOL_ERROR`. Клиент→сервер: `RenderCommand` (`type: COMMAND`).
- Snapshot: `schemaVersion`(=1), `sequence`(long, растёт), `tick`,
  `systemId`, `worldPhase`(PLANNING|RESOLVING), `ships[]`, `bodies[]`,
  `combat?`, `location`, `interaction?`.
- Ship: `id, player, position{x,y}, heading(градусы 0..360), speed,
  hullHp, maxHullHp, shieldHp, maxShieldHp, modelId`.
- Body: `id, kind(PLANET|MOON|STATION), position{x,y}, radius, modelId`.
- CommandAck: `commandId, accepted, code?, message?`.
- **Дедуп (как в RenderClient.accept):** игнорировать снапшот, если тот же
  `systemId` и `sequence <=` последнего принятого. Смена systemId — сброс.

## Мир (SceneGeometry.kt)

```
WORLD_SCALE = 10f
SHIP_HEIGHT = 0.65f
world.x = position.x / 10
world.y = 0.65            // корабли летают на фиксированной высоте
world.z = -position.y / 10  // МИНУС! юг мира -> +z
```

## Тик и интерполяция (SnapshotInterpolator.kt)

- Тик 33_333_333 нс (30 тиков/с). Держать буфер из ДВУХ снапшотов.
- alpha = clamp((now - receivedAt) / tickNanos, 0..1).
- Позиции: lerp(x,y). Heading: `old + IEEEremainder(new-old, 360) * alpha`,
  результат нормализовать в [0,360).
- Тела — lerp позиций, без heading.

## Меши (Mesh.kt — портировать 1:1)

Вершина: позиция (3 float) + нормаль (3 float). Индексы int.
- `cube()` — единичный куб, нормали по граням.
- `ship()` — плоский корпус (смотри файл, ~40 вершин).
- `sphere(segments=24, rings=12)` — сфера радиуса 1.
Порядок индексов и направление обхода важны: OpenGL CCW с front-face CCW.
В D3D12 по умолчанию тоже CCW — оставить как есть, при «вывернутых»
мешах переключить RasterizerDesc.FrontCounterClockwise.

## Шейдеры (GLSL → HLSL)

Источники: render-lwjgl/src/main/resources/render/{basic.vert, basic.frag,
instanced.vert, overlay.frag}. Порты: shaders/basic.hlsl, instanced.hlsl.
basic.vert: uniform mat4 viewProjection; attribute pos/normal + uniform
world + color. instanced.vert: per-instance world matrix + color.
frag: простой lambert + flat tint.

## Камера (OrbitCamera.kt — 2.3 KB, читай целиком)

Методы: rotate(dx), zoom(dy), screenToGround(mx,my,w,h). Проекция
перспективная, вверх = +Y, смотрит на центр сцены. Для D3D12 помни:
clip z в [0..1], а не [-1..1] — используй DirectXMath (встроен в Windows SDK:
`#include <DirectXMath.h>`, `DirectX::XMMatrixPerspectiveFovLH`).

## Палитра (UiPalette.kt — 2.4 KB, читай целиком)

Тёмная тема по умолчанию. Возьми фон сцены (тёмно-синий/чёрный) для
ClearRenderTargetView на Этапе 1.

## Решения (зафиксировано)

- Swap chain: 2 буфера, flip-model (`DXGI_SWAP_EFFECT_FLIP_DISCARD`),
  `DXGI_FORMAT_R8G8B8A8_UNORM`, vsync по умолчанию.
- Один command queue; fence на кадр; per-frame command allocator
  (2 фрейма в полёте → 2 allocator-а, индекс кадра % 2).
- Debug layer: `D3D12GetDebugInterface` + `EnableDebugLayer` под `#ifdef _DEBUG`,
  флаг CMAKE_BUILD_TYPE=Debug по умолчанию в build.ps1.
- Сеть: Winsock2, `ws2_32.lib`; reader-тред; nlohmann/json уже в
  third_party/nlohmann/json.hpp (MIT) — включать через include_directories.

## Ловушки машины

- curl.exe и Invoke-WebRequest — сломаны (schannel). Скачивать только через
  node (`C:\Program Files\nodejs\node.exe`).
- python в PATH — заглушка Store. Не использовать.
- Компилятор: MSVC 2022 (C:\Program Files\Microsoft Visual Studio\2022\
  Community), Windows SDK 10.0.26100, cmake в PATH.
- CMake для MSVC: `cmake -S . -B build` (генератор VS 2022 по умолчанию),
  сборка: `cmake --build build --config Debug`.

## Сборка (критерий Этапа 1)

`powershell -ExecutionPolicy Bypass -File render-dx12/build.ps1` → cmake configure + build. Бинарь
`build/Debug/oncraft-render-dx12.exe`. Критерий: `--frames 60` → exit code 0 (проверено 2026-11-06, EXITCODE=0).
Политика PowerShell машины блокирует прямой запуск .ps1 (нет цифровой подписи) — всегда запускать через
`-ExecutionPolicy Bypass`. ВАЖНО: скрытое окно (WindowStyle Hidden) с Present(1,0) повисает — DWM не выдаёт
vsync невидимому окну; при заданном лимите кадров программа сама отключает vsync.

## Этап 3 — сцена (2026-11-07)

- Портированы cube/ship/sphere, OrbitCamera и двухснапшотовая интерполяция;
  `screenToGround` считает луч в double, чтобы не терять точность на обращении матрицы.
- Добавлены D3D12 depth buffer, resize, HLSL-кэш, раздельные per-frame instance buffers
  для тел и кораблей, режимы SPACE/PLANET/FACILITY и `--demo`.
- HLSL `viewProjection` объявлен `row_major`: это соответствует `XMFLOAT4X4` и
  `mul(vector, matrix)`. Без этого кадр очищался, но вся геометрия клипировалась.
- Нормаль использует transpose(inverse(world)), как `Matrix4f.normal` в LWJGL.
- Проверки: `scene_tests` 4/4; `render_smoke.py` — 60 кадров, 4 инстанса;
  `capture_demo.py` — 3114 цветных пикселей, визуально 2 тела и 2 корабля;
  `live_probe.py` — живой `sol`, 1 корабль, 11 тел, 120 кадров без ошибок.
- Бок-о-бок сравнение с OpenGL и resize живого окна остаются в финальной приёмке;
  звёздное небо и текстовые overlay-ы в этот срез не входят.

## Этап 4 — ввод и команды (2026-11-07)

- Реализованы полная запись `RenderCommand` в TCP с новой строкой, UUID через Win32 RPC,
  потокобезопасное хранение `CommandAck` и запрет записи после disconnect.
- ЛКМ в SPACE отправляет `SET_AUTOPILOT` через `screenToGround`; Space без auto-repeat
  отправляет `START_TURN`; ПКМ+drag вращает камеру, колесо меняет масштаб.
- ACK отображается в заголовке: ACCEPTED либо REJECTED с code/message.
- Исправлен разбор реальных ACK: Jackson передаёт необязательные `code` и `message`
  как JSON null; тест воспроизвёл ошибку до исправления.
- Проверки: scene 4/4, protocol 5/5, bridge 1/1, render smoke 60 кадров;
  `live_commands.py` получил ACCEPTED для обеих команд и подтвердил движение игрока
  `(0.0,0.0) -> (-8.3,-27.0)` по итоговому снапшоту моста.
- `render-bridge` является single-client транспортом: тестовый монитор подключается
  после закрытия DX12-окна. Одновременное прямое подключение DX12 и OpenGL к одному
  порту невозможно без внешнего proxy; это учитывается в финальной приёмке.

## Этап 5 — приёмка и документация (2026-11-07)

- Визуальное сравнение выявило зеркалирование LH-камеры. Новый тест сначала упал на
  требовании OpenGL-ориентации `+X` вправо; после перевода view/projection и обратного
  луча на RH все 5 scene-тестов прошли, включая round-trip клика на дистанциях 70 и 250.
- Включён Per Monitor V2 DPI awareness. `capture_demo.py` подтвердил непустой кадр,
  изменение изображения после ПКМ+drag и колеса, resize 1298×767 → 960×640 и отсутствие
  чёрных DPI-полос. Прежний вариант теста краёв падал до исправления DPI.
- Полные проверки: scene 5/5, protocol 5/5, bridge 1/1; demo smoke — 60 кадров,
  4 инстанса, `avg_ms=0.376`, `p95_ms=0.333`; живой smoke — 120 кадров, 12 инстансов,
  `avg_ms=0.315`, `p95_ms=0.398`. Метрики измеряют время вызова `Renderer::render` на CPU.
- `live_commands.py` повторно получил ACCEPTED для SET_AUTOPILOT и START_TURN после
  исправления камеры; игрок переместился `(0.0,0.0) -> (34.4,10.2)`.
- `visual_compare.py` последовательно снял OpenGL и DX12 с одинаковыми sequence=1,
  tick=0, phase=PLANNING; координаты всех 11 тел совпали. Ручной просмотр коллажа
  подтвердил совпадение положений планет и корабля. Освещение планеты, HUD и оформление
  различаются: это проверка компоновки сцены, не пиксельный паритет.
- Размер Debug EXE — 1 682 432 байта (около 1,60 MiB). Сборочные артефакты и снимки
  находятся в `render-dx12/build/` и в коммит не входят.
- Добавлены README со сборкой, флагами, управлением, проверками и ограничениями, а также
  отдельный DX12-раздел в `docs/render-acceptance.md`.


## Полный DX12-перенос и финальная приёмка (2026-11-07)

- После базового среза добавлены панорама/небулы и каталог из 49 454 звёзд, текстовые и боевые
  overlays, HUD, режимы PLANET/FACILITY, посадка/взлёт, вооружение и назначение целей,
  залпы/лучи/разрушения, диалоги, задания, прокрутка, навигация и тёмная/светлая темы.
  Полный ввод описан в `README.md`; игровая логика по-прежнему находится только в JVM-мосте.
- Боевой звук перенесён на XAudio2 без изменения пяти исходных WAV. PCM16 mono/stereo
  декодируется нативно; движок игрока и до семи ближайших движущихся NPC получают циклические
  голоса, laser/hit/explosion/module_break запускаются один раз на событие. Чистая `AudioScene`
  проверяется отдельно от `AudioSink`; есть флаг `--no-audio` и ограничение one-shot пула.
- Итоговый CTest: **6/6 PASS** — scene, protocol, bridge, presentation, star-catalog, audio.
  `render_smoke.py`: 60 кадров, 4 инстанса, `avg_ms=8.097`, `p95_ms=12.996`, панорама и звёзды
  доступны, отдельный двухкадровый `--no-audio` прогон дал `AUDIO DISABLED`.
- Capture-проверки прошли: demo (включая camera/resize/DPI), planet `bright=536750`,
  facility `bright=399`, combat `green=1596 gold=1624`, dialogue, узкий dialogue 640×720,
  activities и light activities. В боевом отчёте `AUDIO OK loops=0 one_shots=4`.
- Живые проверки прошли последовательно: SET_AUTOPILOT/START_TURN ACCEPTED и перемещение
  `(0.0,0.0) -> (34.4,10.2)`; probe — 120 кадров, sequence=1, tick=0, 1 корабль и 11 тел;
  combat — SET_WEAPON_TARGET/START_TURN ACCEPTED, `shots=2`; interactions —
  REQUEST_LANDING/COMPLETE_LANDING/ENTER_FACILITY/START_HUB_DIALOGUE/CHOOSE_DIALOGUE/TAKEOFF
  ACCEPTED, sequence `1->98`. Доступного Activity-действия в этой живой ветке не было,
  что сценарий разрешает и явно отображает.
- В живом interaction-тесте обнаружена ошибка самой проверки: жёсткий клик `y=600` попадал
  на 4 пикселя выше области вариантов. После вычисления центра первой реплики от фактической
  высоты клиентского окна CHOOSE_DIALOGUE получил ACCEPTED; продуктовый ввод не изменялся.
- `visual_compare.py` получил одинаковые sequence=1/tick=0/PLANNING и одинаковые координаты
  всех 11 тел у OpenGL и DX12. Ручной просмотр `live-comparison.png`, combat, location и
  interaction-снимков подтвердил компоновку, читаемость, обе темы и отсутствие искажённых
  кадров. Это не пиксельный паритет: панорама, освещение и оформление различаются.
- Размер итогового Debug EXE — **2 902 016 байта** (около **2,77 MiB**). Сборочные артефакты
  и снимки остаются в `render-dx12/build/` и не коммитятся.
- Ограничения приёмки: XAudio2-голоса и число событий проверены программно, но человеком не
  прослушаны. `FRAME TIME` — короткий CPU render-call smoke, не GPU benchmark, не FPS живого
  окна и не нагрузочный тест AI. Базовый экран станции после завершения терминального диалога
  может не содержать Activity-действий; это зависит от живого снапшота, а не от потери кадра.
