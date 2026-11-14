//! Разбор аргументов командной строки.
//!
//! ## Почему без `clap`
//!
//! У CLI десяток простых флагов и нет подкоманд. Внешняя зависимость ради
//! этого добавила бы дерево crate-ов в отчёт `cargo tree` и усложнила pinned
//! `Cargo.lock` без выгоды. Разбор ручной, но покрыт тестами: ошибка в нём
//! видна сразу, а не после «почему флаг проигнорирован».

use std::fmt;
use std::path::PathBuf;

use oncraft_wgpu_renderer::NativeBackend;

/// Что делать после разбора аргументов.
///
/// `Args` живёт в одном экземпляре на процесс и никуда не складывается
/// коллекцией, поэтому разница размеров вариантов здесь не стоит лишнего
/// выделения под `Box`.
#[allow(clippy::large_enum_variant)]
#[derive(Debug, Clone, PartialEq)]
pub enum CliAction {
    Run(Args),
    Help,
}

/// Какой адаптер просить у wgpu.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AdapterPreference {
    /// Обычный выбор бэкенда: физический адаптер, если он есть.
    Auto,
    /// Программный WARP: единственный D3D12-адаптер в песочнице без vGPU.
    Warp,
}

impl AdapterPreference {
    pub fn parse(value: &str) -> Option<Self> {
        match value {
            "auto" => Some(Self::Auto),
            "warp" => Some(Self::Warp),
            _ => None,
        }
    }
}

/// Параметры запуска.
#[derive(Debug, Clone, PartialEq)]
pub struct Args {
    pub host: String,
    pub port: u16,
    /// Разобрать сохранённый снапшот вместо подключения к мосту.
    pub snapshot: Option<PathBuf>,
    /// Куда записать последний полученный снапшот.
    pub dump_snapshot: Option<PathBuf>,
    /// Работать не дольше N секунд.
    pub connect_seconds: Option<u64>,
    /// Остановиться после N полученных сообщений.
    pub frames: Option<u64>,
    /// Напечатать модель представления: экран, диалог, активности, рынок.
    pub presentation: bool,
    /// Открыть окно winit вместо headless-цикла.
    pub window: bool,
    /// Ширина окна в физических пикселях.
    pub width: u32,
    /// Высота окна в физических пикселях.
    pub height: u32,
    /// Запрошенный GPU-бэкенд.
    pub backend: NativeBackend,
    /// Запрошенный адаптер: обычный или программный WARP.
    pub adapter: AdapterPreference,
    /// Вертикальная синхронизация.
    pub vsync: bool,
    /// Включён ли звук в окне.
    pub audio: bool,
    /// Каталог звуков; `None` — поиск по умолчанию.
    pub audio_dir: Option<PathBuf>,
    /// Окно без моста: синтетический снапшот для GPU-приёмки в песочнице.
    pub demo: bool,
    /// Не показывать окно (нужно автоматическому smoke-прогону).
    pub hidden: bool,
    /// JSON-снапшот для `--demo`; `None` — встроенная фикстура.
    pub scene: Option<PathBuf>,
}

impl Default for Args {
    fn default() -> Self {
        Self {
            host: "127.0.0.1".to_string(),
            port: 4747,
            snapshot: None,
            dump_snapshot: None,
            connect_seconds: None,
            frames: None,
            presentation: false,
            window: false,
            width: 1280,
            height: 720,
            backend: NativeBackend::Auto,
            adapter: AdapterPreference::Auto,
            vsync: true,
            audio: true,
            audio_dir: None,
            demo: false,
            hidden: false,
            scene: None,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum CliError {
    UnknownFlag(String),
    MissingValue(String),
    InvalidValue { flag: String, value: String },
    Conflict(String),
}

impl fmt::Display for CliError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::UnknownFlag(flag) => write!(f, "unknown flag: {flag}"),
            Self::MissingValue(flag) => write!(f, "missing value for {flag}"),
            Self::InvalidValue { flag, value } => {
                write!(f, "invalid value for {flag}: {value}")
            }
            Self::Conflict(detail) => write!(f, "{detail}"),
        }
    }
}

impl std::error::Error for CliError {}

pub const USAGE: &str = "\
oncraft-native — headless protocol client and wgpu window for the OnCraft bridge

Usage:
  oncraft-native [OPTIONS]

Headless diagnostics:
  --snapshot <FILE>        decode a saved snapshot instead of connecting
  --dump-snapshot <FILE>   write the last full snapshot as JSON
  --connect-seconds <N>    stop after N seconds of connection time
  --frames <N>             stop after N received messages
  --presentation           print the derived screen, dialogue, activities and market

Window (winit + wgpu):
  --window                 open the native window instead of the headless loop
  --width <PX>             window width, default 1280
  --height <PX>            window height, default 720
  --backend <NAME>         auto, dx12, vulkan or gl; default auto
  --adapter <NAME>         auto or warp; warp is the DX12 software adapter
  --demo                   render an embedded snapshot without a bridge
  --scene <FILE>           snapshot JSON for --demo
  --hidden                 do not show the demo window
  --no-vsync               disable vertical sync
  --audio-dir <DIR>        directory with combat/*.wav; default auto-detect
  --no-audio               start with the null audio engine
  --connect-seconds <N>    close the window after N seconds (sandbox checks)

Common:
  --host <HOST>            bridge host, default 127.0.0.1
  --port <PORT>            bridge port, default 4747
  -h, --help               show this help

Exit codes: 0 — success; 2 — failure.
";

/// Разобрать аргументы без имени программы.
pub fn parse<I: IntoIterator<Item = String>>(args: I) -> Result<CliAction, CliError> {
    let mut parsed = Args::default();
    let mut iter = args.into_iter();
    let mut adapter_set = false;

    while let Some(flag) = iter.next() {
        match flag.as_str() {
            "-h" | "--help" => return Ok(CliAction::Help),
            "--host" => parsed.host = take_value(&mut iter, &flag)?,
            "--port" => {
                let value = take_value(&mut iter, &flag)?;
                parsed.port = value.parse().map_err(|_| CliError::InvalidValue {
                    flag: flag.clone(),
                    value,
                })?;
            }
            "--snapshot" => {
                parsed.snapshot = Some(PathBuf::from(take_value(&mut iter, &flag)?));
            }
            "--dump-snapshot" => {
                parsed.dump_snapshot = Some(PathBuf::from(take_value(&mut iter, &flag)?));
            }
            "--connect-seconds" => {
                parsed.connect_seconds = Some(parse_positive(&mut iter, &flag)?);
            }
            "--frames" => parsed.frames = Some(parse_positive(&mut iter, &flag)?),
            "--presentation" => parsed.presentation = true,
            "--window" => parsed.window = true,
            "--width" => parsed.width = parse_dimension(&mut iter, &flag)?,
            "--height" => parsed.height = parse_dimension(&mut iter, &flag)?,
            "--backend" => {
                let value = take_value(&mut iter, &flag)?;
                parsed.backend =
                    NativeBackend::parse(&value).ok_or_else(|| CliError::InvalidValue {
                        flag: flag.clone(),
                        value,
                    })?;
            }
            "--adapter" => {
                let value = take_value(&mut iter, &flag)?;
                parsed.adapter =
                    AdapterPreference::parse(&value).ok_or_else(|| CliError::InvalidValue {
                        flag: flag.clone(),
                        value,
                    })?;
                adapter_set = true;
            }
            "--demo" => parsed.demo = true,
            "--scene" => parsed.scene = Some(PathBuf::from(take_value(&mut iter, &flag)?)),
            "--hidden" => parsed.hidden = true,
            "--no-vsync" => parsed.vsync = false,
            "--audio-dir" => {
                parsed.audio_dir = Some(PathBuf::from(take_value(&mut iter, &flag)?));
            }
            "--no-audio" => parsed.audio = false,
            other => return Err(CliError::UnknownFlag(other.to_string())),
        }
    }

    if parsed.window {
        // Эти флаги описывают headless-цикл; в окне они молча ничего не
        // сделали бы, поэтому отказ лучше тихого игнорирования.
        for (set, flag) in [
            (parsed.snapshot.is_some(), "--snapshot"),
            (parsed.dump_snapshot.is_some(), "--dump-snapshot"),
            (parsed.frames.is_some(), "--frames"),
            (parsed.presentation, "--presentation"),
        ] {
            if set {
                return Err(CliError::Conflict(format!(
                    "{flag} cannot be combined with --window"
                )));
            }
        }
        if parsed.scene.is_some() && !parsed.demo {
            return Err(CliError::Conflict("--scene requires --demo".to_string()));
        }
        if parsed.hidden && !parsed.demo {
            return Err(CliError::Conflict("--hidden requires --demo".to_string()));
        }
        if parsed.adapter == AdapterPreference::Warp
            && !matches!(parsed.backend, NativeBackend::Auto | NativeBackend::Dx12)
        {
            return Err(CliError::Conflict(
                "--adapter warp is a DX12 adapter; use --backend dx12 or auto".to_string(),
            ));
        }
    } else {
        // Аудио и адаптер существуют только в окне: headless-диагностика не
        // открывает устройство, поэтому флаги не должны выглядеть принятыми.
        for (set, flag) in [
            (parsed.audio_dir.is_some(), "--audio-dir"),
            (!parsed.audio, "--no-audio"),
            (adapter_set, "--adapter"),
            (parsed.demo, "--demo"),
            (parsed.scene.is_some(), "--scene"),
            (parsed.hidden, "--hidden"),
        ] {
            if set {
                return Err(CliError::Conflict(format!("{flag} requires --window")));
            }
        }
    }

    Ok(CliAction::Run(parsed))
}

fn take_value<I: Iterator<Item = String>>(iter: &mut I, flag: &str) -> Result<String, CliError> {
    iter.next()
        .ok_or_else(|| CliError::MissingValue(flag.to_string()))
}

fn parse_dimension<I: Iterator<Item = String>>(iter: &mut I, flag: &str) -> Result<u32, CliError> {
    let value = take_value(iter, flag)?;
    match value.parse::<u32>() {
        Ok(number) if number > 0 => Ok(number),
        _ => Err(CliError::InvalidValue {
            flag: flag.to_string(),
            value,
        }),
    }
}

fn parse_positive<I: Iterator<Item = String>>(iter: &mut I, flag: &str) -> Result<u64, CliError> {
    let value = take_value(iter, flag)?;
    match value.parse::<u64>() {
        Ok(number) if number > 0 => Ok(number),
        _ => Err(CliError::InvalidValue {
            flag: flag.to_string(),
            value,
        }),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn parse_args(items: &[&str]) -> Result<CliAction, CliError> {
        parse(items.iter().map(|item| item.to_string()))
    }

    fn run_args(items: &[&str]) -> Args {
        match parse_args(items).unwrap() {
            CliAction::Run(args) => args,
            CliAction::Help => panic!("expected run action"),
        }
    }

    #[test]
    fn defaults_point_at_the_local_bridge() {
        let args = run_args(&[]);
        assert_eq!("127.0.0.1", args.host);
        assert_eq!(4747, args.port);
        assert!(args.snapshot.is_none());
        assert!(args.dump_snapshot.is_none());
        assert!(args.connect_seconds.is_none());
        assert!(args.frames.is_none());
    }

    #[test]
    fn help_wins_over_other_flags() {
        assert_eq!(
            CliAction::Help,
            parse_args(&["--port", "4751", "--help"]).unwrap()
        );
    }

    #[test]
    fn all_flags_are_parsed() {
        let args = run_args(&[
            "--host",
            "localhost",
            "--port",
            "4751",
            "--connect-seconds",
            "5",
            "--frames",
            "7",
            "--snapshot",
            "in.json",
            "--dump-snapshot",
            "out.json",
        ]);
        assert_eq!("localhost", args.host);
        assert_eq!(4751, args.port);
        assert_eq!(Some(5), args.connect_seconds);
        assert_eq!(Some(7), args.frames);
        assert_eq!(Some(PathBuf::from("in.json")), args.snapshot);
        assert_eq!(Some(PathBuf::from("out.json")), args.dump_snapshot);
        assert!(!args.presentation);
    }

    #[test]
    fn presentation_flag_is_a_switch_not_a_value() {
        let args = run_args(&["--presentation"]);
        assert!(args.presentation);
        assert_eq!(
            CliError::MissingValue("--port".to_string()),
            parse_args(&["--presentation", "--port"]).unwrap_err()
        );
    }

    #[test]
    fn window_flags_are_parsed_and_defaults_stay_headless() {
        let defaults = run_args(&[]);
        assert!(!defaults.window);
        assert_eq!(1280, defaults.width);
        assert_eq!(720, defaults.height);
        assert_eq!(oncraft_wgpu_renderer::NativeBackend::Auto, defaults.backend);
        assert_eq!(AdapterPreference::Auto, defaults.adapter);
        assert!(!defaults.demo);
        assert!(!defaults.hidden);
        assert!(defaults.scene.is_none());
        assert!(defaults.vsync);
        assert!(defaults.audio);
        assert!(defaults.audio_dir.is_none());

        let args = run_args(&[
            "--window",
            "--width",
            "1600",
            "--height",
            "900",
            "--backend",
            "vulkan",
            "--no-vsync",
            "--audio-dir",
            "../content/assets/audio",
            "--no-audio",
            "--connect-seconds",
            "12",
        ]);
        assert!(args.window);
        assert_eq!(1600, args.width);
        assert_eq!(900, args.height);
        assert_eq!(oncraft_wgpu_renderer::NativeBackend::Vulkan, args.backend);
        assert!(!args.vsync);
        assert!(!args.audio);
        assert_eq!(
            Some(PathBuf::from("../content/assets/audio")),
            args.audio_dir
        );
        assert_eq!(Some(12), args.connect_seconds);
    }

    #[test]
    fn warp_adapter_is_explicit_and_window_only() {
        let args = run_args(&["--window", "--backend", "dx12", "--adapter", "warp"]);
        assert_eq!(AdapterPreference::Warp, args.adapter);

        assert!(matches!(
            parse_args(&["--adapter", "warp"]),
            Err(CliError::Conflict(_))
        ));
        assert!(matches!(
            parse_args(&["--window", "--backend", "gl", "--adapter", "warp"]),
            Err(CliError::Conflict(_))
        ));
        assert!(matches!(
            parse_args(&["--window", "--adapter", "hardware"]),
            Err(CliError::InvalidValue { .. })
        ));
    }

    #[test]
    fn demo_flags_are_window_only_and_need_each_other() {
        let args = run_args(&["--window", "--demo", "--hidden", "--scene", "scene.json"]);
        assert!(args.demo);
        assert!(args.hidden);
        assert_eq!(Some(PathBuf::from("scene.json")), args.scene);

        for items in [
            vec!["--demo"],
            vec!["--scene", "scene.json"],
            vec!["--hidden"],
        ] {
            assert!(
                matches!(parse_args(&items), Err(CliError::Conflict(_))),
                "{items:?} must require --window"
            );
        }
        assert!(matches!(
            parse_args(&["--window", "--scene", "scene.json"]),
            Err(CliError::Conflict(_))
        ));
        assert!(matches!(
            parse_args(&["--window", "--hidden"]),
            Err(CliError::Conflict(_))
        ));
    }

    #[test]
    fn audio_flags_require_the_window() {
        for items in [
            vec!["--no-audio"],
            vec!["--audio-dir", "../content/assets/audio"],
        ] {
            assert!(
                matches!(parse_args(&items), Err(CliError::Conflict(_))),
                "{items:?} must require --window"
            );
        }
    }

    #[test]
    fn window_rejects_headless_only_flags() {
        for items in [
            vec!["--window", "--snapshot", "in.json"],
            vec!["--window", "--dump-snapshot", "out.json"],
            vec!["--window", "--frames", "3"],
            vec!["--window", "--presentation"],
        ] {
            assert!(
                matches!(parse_args(&items), Err(CliError::Conflict(_))),
                "{items:?} must conflict with --window"
            );
        }
    }

    #[test]
    fn window_dimensions_and_backend_are_validated() {
        for bad in [
            vec!["--width", "0"],
            vec!["--height", "-1"],
            vec!["--width", "px"],
        ] {
            assert!(matches!(
                parse_args(&bad).unwrap_err(),
                CliError::InvalidValue { .. }
            ));
        }
        assert!(matches!(
            parse_args(&["--backend", "metal"]).unwrap_err(),
            CliError::InvalidValue { .. }
        ));
    }

    #[test]
    fn missing_value_is_reported_with_the_flag() {
        assert_eq!(
            CliError::MissingValue("--port".to_string()),
            parse_args(&["--port"]).unwrap_err()
        );
    }

    #[test]
    fn non_numeric_values_are_rejected() {
        assert!(matches!(
            parse_args(&["--port", "http"]).unwrap_err(),
            CliError::InvalidValue { .. }
        ));
        assert!(matches!(
            parse_args(&["--connect-seconds", "0"]).unwrap_err(),
            CliError::InvalidValue { .. }
        ));
        assert!(matches!(
            parse_args(&["--frames", "-3"]).unwrap_err(),
            CliError::InvalidValue { .. }
        ));
    }

    #[test]
    fn unknown_flag_is_rejected_not_ignored() {
        assert_eq!(
            CliError::UnknownFlag("--speed".to_string()),
            parse_args(&["--speed", "10"]).unwrap_err()
        );
    }
}
