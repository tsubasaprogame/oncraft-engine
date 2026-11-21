# Render backends OnCraft

Статус бэкендов рендера на 2026-11-14. Родительский план —
[2026-11-10-multi-backend-render-optimization.md](superpowers/plans/2026-11-10-multi-backend-render-optimization.md).

| Бэкенд | Клиент | Статус |
|---|---|---|
| OpenGL 3.3 Core | `:render-lwjgl` (Kotlin/LWJGL) | **Рабочий эталон и fallback.** Instancing, GPU-таймеры, layered sky, overlays, аудио. Приёмка — `docs/render-acceptance.md` |
| DirectX 12 | `render-dx12` (C++17) | **Рабочий эталон.** Полный перенос: панорама, бой, диалоги, XAudio2. Probe-диагностика в консоли (c 2026-11-14) |
| Rust + wgpu (native DX12/Vulkan/GL) | `render-client-rs` | **В работе.** Protocol, client-core, native TCP, wgpu-renderer: 3D-камера с перспективой и отсечением, корабли с мешем и поворотом по курсу, сферы планет/лун/станций с Lambert, кольца jump points, импорт OCM1 и текстур Земли (basecolor + night lights), подписи тел, B8-HUD (верхняя строка, корпус/щит, активности, карточка цели, док оружия, нижняя панель), клики по диалогу/активностям/рынку, winit-окно, ввод, hit-testing, боевое WAV-аудио, музыка/эмбиент и UI-клик с Null-fallback. DX12/WARP-приёмка пройдена в Windows Sandbox (`backend=Dx12`, benchmark, capture и live-гейт); Vulkan проверен на физическом адаптере хоста (capture и live-гейт); физический DX12 и живое аудио ещё не проверялись. Быстрый запуск — `run-rust-client.bat` |
| Rust + wgpu (WASM WebGPU/WebGL2) | `render-client-rs/crates/web` | Планируется (Task 8) |
| DirectX 11 | — | Вне основной линии: `wgpu` его не предоставляет. Только отдельный ADR при доказанной потребности |

## Запуск Rust-клиента

Мост должен быть запущен первым (`./gradlew :render-bridge:run`).

Быстрый запуск живой сцены в один клик — из корня репозитория:

```bat
run-rust-client.bat
```

Лаунчер поднимает мост с `-Doncraft.render.startNear=earth -Doncraft.render.combatStand=true`,
ждёт порт `4747`, собирает release-окно `oncraft-native.exe` и после
закрытия окна останавливает только тот мост, который стартовал сам. Если мост
уже слушает порт, лаунчер его не трогает. По умолчанию окно идёт через
`--backend gl` (после сбоя `dxgmms2.sys` D3D12 на хосте запрещён). Остальные
аргументы передаются дальше: `run-rust-client.bat --no-audio`.

> После сбоя `dxgmms2.sys` на хосте запрещено создание D3D12 device. Живая
> DX12-приёмка — только в Windows Sandbox с `<VGpu>Disable</VGpu>` и
> `--adapter warp`.

```bash
# Диагностика без GPU: снапшот, presentation, переподключение
cargo run --manifest-path render-client-rs/Cargo.toml -p oncraft-native -- \
  --connect-seconds 5 --presentation

# Все пайплайны и шейдеры без моста, на разрешённом GL
cargo run --manifest-path render-client-rs/Cargo.toml -p oncraft-native -- \
  --window --backend gl --demo --connect-seconds 6 --no-audio

# DX12 на WARP: только Windows Sandbox, не на хосте
powershell -NoProfile -ExecutionPolicy Bypass -File sandbox/launch-rust-sandbox.ps1
```

DX12/WARP-прогон 2026-11-14: `backend=Dx12`,
`adapter=Microsoft Basic Render Driver type=Cpu`, `demo=true`, 426 кадров за
20 секунд, exit 0. Результаты — `sandbox/results/rust-dx12-warp.txt` и
`rust-dx12-warp-pass.txt`. Профиль песочницы: `<VGpu>Disable</VGpu>`,
`<Networking>Disable</Networking>`, исходники read-only, результаты — во
второй mapped-папке. Лаунчер сам кладёт `vcruntime140.dll` рядом с exe:
чистая песочница не содержит MSVC runtime.

`--audio-dir` можно не указывать: клиент ищет `content/assets/audio`,
`../content/assets/audio` или `ONCRAFT_AUDIO_DIR`; без устройства или файлов
он честно переходит в Null-аудио. `--no-audio` отключает звук явно.

`--connect-seconds` в режиме окна задаёт автоматическое закрытие для приёмки;
в demo-режиме успех требует хотя бы одного отрисованного кадра, в live —
хотя бы одного полученного снапшота. Раскладка ввода описана в
[2026-11-10-rust-wgpu-client-design.md](superpowers/specs/2026-11-10-rust-wgpu-client-design.md#132-раскладка-ввода).

Правила:

- `:render-lwjgl` и `render-dx12` не удаляются до прохождения parity-гейтов
  Tasks 6–8 плана. Удаление — отдельное изменение с записанным gate.
- Метал/Metal-бэкенд документируется только после реального запуска на Apple
  hardware; наличие бэкенда в `wgpu` не засчитывается.
- Источник игрового состояния всегда JVM-домен + `:render-bridge`; игровые
  правила в клиентах (Kotlin, C++, Rust) не дублируются.
- `render-client/` как имя каталога занято Kotlin-модулем `:render-snapshot-client`;
  Rust-workspace живёт в `render-client-rs/`.

## Native backend matrix (2026-11-15)

Матрица зафиксирована в
[`render-client-rs/config/backends.json`](../render-client-rs/config/backends.json):
по умолчанию `--backend auto`, явный override — `dx12`, `vulkan` или `gl`.
`auto` не считается fallback-ом; принудительный backend, который wgpu не
нашёл, завершается ошибкой и не подменяется молча. `BackendSelection`
записывает запрошенный и фактический backend; в benchmark-отчёте остаются
`backend`, `requestedBackend` и `fallbackUsed`, а причина fallback попадает
в `limitations`.

| backend | где проверен | адаптер | benchmark | capture | live gate | soak |
|---|---|---|---|---|---|---|
| DX12 | Windows Sandbox, `<VGpu>Disable</VGpu>`, WARP | Microsoft Basic Render Driver | да (не GPU-приёмка) | да | да | не проводился |
| Vulkan | хост | AMD Radeon RX 9070 XT | да (2 пары) | да | да | не проводился |
| OpenGL | хост | AMD Radeon RX 9070 XT | да (2 пары) | да | да | да (30 мин) |

DX12-строка валидна функционально, но не для performance acceptance:
`performanceValid=false` в конфиге. Vulkan проверен на физическом адаптере
хоста: это не D3D12, поэтому запрет AGENTS.md на создание D3D12 device его
не блокирует. В песочнице без vGPU Vulkan-адаптера нет. Default остаётся
`auto`: выбирать DX12 или Vulkan по WARP-числам было бы неверно, а
физический DX12 ещё не пройден. C++ DX12 и LWJGL сохраняются до прохождения
WASM parity и физической матрицы.

Запуск строк матрицы:

```powershell
python render-client-rs/tests/backend_matrix.py --backends gl
# в Windows Sandbox:
python render-client-rs/tests/backend_matrix.py --backends dx12
python render-client-rs/tests/soak_native.py --minutes 30 --backend gl
```

### Измерения GL/Vulkan

Две пары B→C/C→B (`demo`, 1280×720, vsync off, 30 с после 3 с прогрева,
один адаптер AMD Radeon RX 9070 XT):

| пара | backend | frames | p50, мс | p95, мс | avg FPS |
|---|---|---:|---:|---:|---:|
| прямая | OpenGL | 27650 | 1.022 | 1.589 | 921.7 |
| прямая | Vulkan | 46528 | 0.622 | 0.855 | 1550.9 |
| обратная | Vulkan | 47320 | 0.612 | 0.816 | 1577.3 |
| обратная | OpenGL | 27826 | 1.017 | 1.579 | 927.5 |

Порядок пары не изменил результат: Vulkan быстрее OpenGL примерно на
68–70 % по среднему FPS и на 46–48 % по p95. Это измерение одного адаптера
и одной сцены, не обещание для других GPU.

Default остаётся `auto`, потому что физический DX12 не измерен: выбирать
между DX12 и Vulkan по неполной матрице нельзя. Документированный override
для этого адаптера — `--backend vulkan`. Решение о смене default принимается
после физической DX12-строки.

### Soak

`soak_native.py --minutes 30 --backend gl` прошёл 83 цикла
`space → facility → dialogue → takeoff` с ресайзом окна между циклами:
297 326 кадров, 1080 снапшотов, working set 143.2 → 143.7 МБ (рост 0.4 МБ
при пороге 150 МБ), клиент жив, финальный кадр не пустой. DX12- и
Vulkan-soak не проводились; для DX12 нужен отдельный 30-минутный прогон в
песочнице.
