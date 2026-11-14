//! `oncraft-native` — тонкий TCP-клиент к `:render-bridge`.
//!
//! Задача этого crate на шаге Task 4 — доказать, что протокол, состояние
//! и переподключение работают на живом мосту без GPU. Рендерер появится
//! отдельным crate-ом (`oncraft-wgpu-renderer`) и не будет менять транспорт.
//!
//! Границы:
//! * игровых правил здесь нет — только транспорт, очередь команд и сводка;
//! * GPU-типов нет, поэтому весь crate проверяется без устройства;
//! * `:render-lwjgl` и `render-dx12` остаются рабочими эталонами.

pub mod bridge;
pub mod cli;
pub mod render_loop;

pub use bridge::{
    read_snapshot, read_snapshot_file, write_snapshot_file, BridgeClient, BridgeSummary,
    NativeSession, PlayerSummary, SendError, CONNECT_TIMEOUT,
};
pub use cli::{parse, Args, CliAction, CliError, USAGE};
pub use render_loop::{camera_following_player, frame_for, visual_ships};
