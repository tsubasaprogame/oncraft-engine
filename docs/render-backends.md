# Render backends OnCraft

Статус бэкендов рендера на 2026-11-14. Родительский план —
[2026-11-10-multi-backend-render-optimization.md](superpowers/plans/2026-11-10-multi-backend-render-optimization.md).

| Бэкенд | Клиент | Статус |
|---|---|---|
| OpenGL 3.3 Core | `:render-lwjgl` (Kotlin/LWJGL) | **Рабочий эталон и fallback.** Instancing, GPU-таймеры, layered sky, overlays, аудио. Приёмка — `docs/render-acceptance.md` |
| DirectX 12 | `render-dx12` (C++17) | **Рабочий эталон.** Полный перенос: панорама, бой, диалоги, XAudio2. Probe-диагностика в консоли (c 2026-11-14) |
| Rust + wgpu (native DX12/Vulkan/GL) | `render-client-rs` | **В работе.** `oncraft-protocol`, `oncraft-client-core`, `oncraft-native` (TCP) и `oncraft-wgpu-renderer` (сцена, небо, lifecycle) готовы; проверены на NOOP-бэкенде. Окно и живая GPU-приёмка — в Windows Sandbox, Task 5 не закрыт |
| Rust + wgpu (WASM WebGPU/WebGL2) | `render-client-rs/crates/web` | Планируется (Task 8) |
| DirectX 11 | — | Вне основной линии: `wgpu` его не предоставляет. Только отдельный ADR при доказанной потребности |

Правила:

- `:render-lwjgl` и `render-dx12` не удаляются до прохождения parity-гейтов
  Tasks 6–8 плана. Удаление — отдельное изменение с записанным gate.
- Метал/Metal-бэкенд документируется только после реального запуска на Apple
  hardware; наличие бэкенда в `wgpu` не засчитывается.
- Источник игрового состояния всегда JVM-домен + `:render-bridge`; игровые
  правила в клиентах (Kotlin, C++, Rust) не дублируются.
- `render-client/` как имя каталога занято Kotlin-модулем `:render-snapshot-client`;
  Rust-workspace живёт в `render-client-rs/`.
