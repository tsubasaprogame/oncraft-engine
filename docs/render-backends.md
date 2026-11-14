# Render backends OnCraft

Статус бэкендов рендера на 2026-11-14. Родительский план —
[2026-11-10-multi-backend-render-optimization.md](superpowers/plans/2026-11-10-multi-backend-render-optimization.md).

| Бэкенд | Клиент | Статус |
|---|---|---|
| OpenGL 3.3 Core | `:render-lwjgl` (Kotlin/LWJGL) | **Рабочий эталон и fallback.** Instancing, GPU-таймеры, layered sky, overlays, аудио. Приёмка — `docs/render-acceptance.md` |
| DirectX 12 | `render-dx12` (C++17) | **Рабочий эталон.** Полный перенос: панорама, бой, диалоги, XAudio2. Probe-диагностика в консоли (c 2026-11-14) |
| Rust + wgpu (native DX12/Vulkan/GL) | `render-client-rs` | **В работе.** Protocol, client-core, native TCP, wgpu-renderer: 3D-камера с перспективой и отсечением, корабли с мешем и поворотом по курсу, сферы планет/лун/станций с Lambert, кольца jump points, импорт OCM1 и текстур Земли (basecolor + night lights), подписи тел, B8-HUD (верхняя строка, корпус/щит, активности, карточка цели, док оружия, нижняя панель), клики по диалогу/активностям/рынку, winit-окно, ввод, hit-testing, боевое WAV-аудио, музыка/эмбиент и UI-клик с Null-fallback готовы и проверены на CPU/GL. Живая GPU-приёмка — в Windows Sandbox. Быстрый запуск — `run-rust-client.bat` |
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
`--backend gl` (после сбоя `dxgmms2.sys` D3D12 на хосте запрещён); явный
`--backend dx12` переопределяет это. Остальные аргументы передаются дальше:
`run-rust-client.bat --no-audio`.

> После сбоя `dxgmms2.sys` на хосте запрещено создание D3D12 device. Живая
> GPU-приёмка — только в Windows Sandbox с `<VGpu>Disable</VGpu>` и
> `--adapter warp`; выбор backend-а остаётся за запускающим.

```bash
# Диагностика без GPU: снапшот, presentation, переподключение
cargo run --manifest-path render-client-rs/Cargo.toml -p oncraft-native -- \
  --connect-seconds 5 --presentation

# Окно winit + wgpu. На хосте после сбоя dxgmms2.sys запрещено:
# запускать только в Windows Sandbox с <VGpu>Disable</VGpu> и --adapter warp.
cargo run --manifest-path render-client-rs/Cargo.toml -p oncraft-native \
  --bin oncraft-window -- --backend dx12 --width 1280 --height 720 \
  --audio-dir content/assets/audio
```

`--audio-dir` можно не указывать: клиент ищет `content/assets/audio`,
`../content/assets/audio` или `ONCRAFT_AUDIO_DIR`; без устройства или файлов
он честно переходит в Null-аудио. `--no-audio` отключает звук явно.

`--connect-seconds` в режиме окна задаёт автоматическое закрытие для приёмки;
код возврата 0 требует хотя бы одного полученного снапшота. Раскладка ввода
описана в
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
