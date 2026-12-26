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

use oncraft_wgpu_renderer::{FrameOptions, NativeBackend, SkyMode};

use crate::model_scene::{BoneAttachmentSpec, NamedModelSpec};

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

/// Render transport selected by `--protocol` / `oncraft.render.protocol`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ProtocolMode {
    /// Schema v1 JSON Lines. Default, byte-compatible with existing clients.
    Json,
    /// Schema v2 binary frames; sends a hello on connect.
    Binary,
    /// Decode whichever first byte arrives (`{` = JSON, OC2 magic = binary)
    /// and send hello only after binary is detected.
    Auto,
}

impl ProtocolMode {
    pub fn parse(value: &str) -> Option<Self> {
        match value.trim().to_ascii_lowercase().as_str() {
            "json" | "json-lines" | "v1" => Some(Self::Json),
            "binary" | "bin" | "v2" => Some(Self::Binary),
            "auto" | "dual" => Some(Self::Auto),
            _ => None,
        }
    }

    pub fn as_str(self) -> &'static str {
        match self {
            Self::Json => "json",
            Self::Binary => "binary",
            Self::Auto => "auto",
        }
    }
}

/// Camera preset for a bridge-free imported model scene.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ModelCameraMode {
    /// Interactive orbit framed on the scene bounds; yaw starts at a 3/4 view.
    Orbit,
    /// Same orbit camera, framed straight down the model's -Z front axis.
    Front,
}

impl ModelCameraMode {
    pub fn parse(value: &str) -> Option<Self> {
        match value.trim().to_ascii_lowercase().as_str() {
            "orbit" => Some(Self::Orbit),
            "front" => Some(Self::Front),
            _ => None,
        }
    }

    pub fn as_str(self) -> &'static str {
        match self {
            Self::Orbit => "orbit",
            Self::Front => "front",
        }
    }
}

/// Startup animation clip selection.
///
/// `--model-clip <CLIP>` targets `--model-scene`; `--model-clip <ID>=<CLIP>`
/// targets a named `--model` asset. `CLIP` is a clip name, a 0-based index, or
/// `none`/`bind-pose` to start on the bind pose.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ClipSpec {
    /// `None` selects a clip on `--model-scene`; `Some(id)` on `--model`.
    pub target: Option<String>,
    pub clip: String,
}

impl ClipSpec {
    pub fn parse(value: &str) -> Result<Self, CliError> {
        let (target, clip) = match value.split_once('=') {
            Some((target, clip)) => (Some(target.trim()), clip.trim()),
            None => (None, value.trim()),
        };
        if clip.is_empty() {
            return Err(CliError::InvalidValue {
                flag: "--model-clip".to_string(),
                value: value.to_string(),
            });
        }
        if target.is_some_and(|target| target.is_empty()) {
            return Err(CliError::InvalidValue {
                flag: "--model-clip".to_string(),
                value: value.to_string(),
            });
        }
        Ok(Self {
            target: target.map(str::to_string),
            clip: clip.to_string(),
        })
    }
}

/// Startup animation state-machine selection.
///
/// `--model-state-machine <FILE>` targets `--model-scene`;
/// `--model-state-machine <ID>=<FILE>` targets a named `--model` asset.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct StateMachineSpec {
    /// `None` selects a state machine on `--model-scene`; `Some(id)` on `--model`.
    pub target: Option<String>,
    pub path: PathBuf,
}

impl StateMachineSpec {
    pub fn parse(value: &str) -> Result<Self, CliError> {
        let (target, path) = match value.split_once('=') {
            Some((target, path)) => (Some(target.trim()), path.trim()),
            None => (None, value.trim()),
        };
        if path.is_empty() || target.is_some_and(|target| target.is_empty()) {
            return Err(CliError::InvalidValue {
                flag: "--model-state-machine".to_string(),
                value: value.to_string(),
            });
        }
        Ok(Self {
            target: target.map(str::to_string),
            path: PathBuf::from(path),
        })
    }
}

fn protocol_from_env() -> Result<ProtocolMode, CliError> {
    match std::env::var("oncraft.render.protocol") {
        Ok(value) => ProtocolMode::parse(&value).ok_or_else(|| CliError::InvalidValue {
            flag: "oncraft.render.protocol".to_string(),
            value,
        }),
        Err(_) => Ok(ProtocolMode::Json),
    }
}

/// Environment fallback for the UI-control token.
const UI_CONTROL_TOKEN_ENV: &str = "ONCRAFT_UI_CONTROL_TOKEN";

/// Resolve the UI-control token: an explicit flag always wins, otherwise a
/// non-empty environment variable is accepted.
fn resolve_ui_control_token(flag: Option<String>, env: Option<String>) -> Result<String, CliError> {
    if let Some(token) = flag {
        return Ok(token);
    }
    match env {
        Some(token) if !token.is_empty() => Ok(token),
        _ => Err(CliError::Conflict(format!(
            "--ui-control needs --ui-control-token or a non-empty {UI_CONTROL_TOKEN_ENV}"
        ))),
    }
}

/// Whether the bridge host points back at this machine.
fn host_is_loopback(host: &str) -> bool {
    let host = host.trim();
    let host = host
        .strip_prefix('[')
        .and_then(|rest| rest.strip_suffix(']'))
        .unwrap_or(host);
    host.eq_ignore_ascii_case("localhost")
        || host
            .parse::<std::net::IpAddr>()
            .is_ok_and(|address| address.is_loopback())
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
    /// Render transport: JSON Lines (default), binary schema v2 or auto.
    pub protocol: ProtocolMode,
    /// Вертикальная синхронизация.
    pub vsync: bool,
    /// Включён ли звук в окне.
    pub audio: bool,
    /// Каталог звуков; `None` — поиск по умолчанию.
    pub audio_dir: Option<PathBuf>,
    /// Окно без моста: синтетический снапшот для GPU-приёмки в песочнице.
    pub demo: bool,
    /// Race demo input: W/S throttle, A/D steer, Space handbrake, R reset.
    pub race: bool,
    /// Hide the built-in HUD overlay (`PresentationModel`), including the race
    /// HUD; `--ui-document` overlays stay independent.
    pub no_hud: bool,
    /// Sky pass override for window frames. `None` picks Atmosphere for
    /// `--race`/`--rpg` and Space otherwise.
    pub sky: Option<SkyMode>,
    /// Disable the default FXAA edge antialiasing in window frames.
    pub no_fxaa: bool,
    /// Top-down orthographic map camera (pan/zoom) for live window mode.
    pub map2d: bool,
    /// Network demo input: the same vehicle keys, sent as `SET_VEHICLE_INPUT` while rendering
    /// any entity/camera snapshot. Does not assume race-only snapshot fields.
    pub net_input: bool,
    /// First-person demo input: WASD + mouse look + LMB fire, sent as `SET_FPS_INPUT`.
    pub fps: bool,
    /// RPG demo input: WASD + mouse look + LMB sword + RMB/Q spell + E interact, sent as
    /// `SET_RPG_INPUT`. Shows the RPG HUD and defaults to the atmosphere sky.
    pub rpg: bool,
    /// IRON YARD demo input: held keys + contextual UI actions, sent as
    /// `SET_IRON_YARD_INPUT`. Shows the IRON YARD HUD and defaults to the
    /// atmosphere sky.
    pub iron_yard: bool,
    /// Не показывать окно (нужно автоматическому smoke-прогону).
    pub hidden: bool,
    /// Opt-in egui inspector window (`--debug-ui`).
    pub debug_ui: bool,
    /// Explicit action/binding JSON; `None` — `config/input-map.json` when present.
    pub input_map: Option<PathBuf>,
    /// JSON-снапшот для `--demo`; `None` — встроенная фикстура.
    pub scene: Option<PathBuf>,
    /// Отрисовать кадр без окна и сохранить PNG. Работает с `--demo`/`--scene`.
    pub screenshot: Option<PathBuf>,
    /// Imported glTF scene JSON or OCPK pack. In headless mode it is loaded,
    /// validated and reported; with `--window` it is rendered without a bridge.
    pub model_scene: Option<PathBuf>,
    /// Optional v1 material override JSON applied to `model_scene`.
    pub material_overrides: Option<PathBuf>,
    /// Optional `oncraft.shader-material` v1 document; loaded and validated at
    /// startup (CPU WGSL parse + ABI checks) and reported. Rendering hookup is
    /// a follow-up slice.
    pub shader_material: Option<PathBuf>,
    /// Where the play-in-editor saves its scene-edit document. Defaults to
    /// `<base>.scene-edit.json` next to the scene.
    pub export_scene: Option<PathBuf>,
    /// Write a standalone baked scene (`.json` or `.ocpk`) and exit.
    pub bake_scene: Option<PathBuf>,
    /// Load a scene-edit document even when its base hash no longer matches.
    pub ignore_scene_hash: bool,
    /// Startup clip override(s); see [`ClipSpec`].
    pub clips: Vec<ClipSpec>,
    /// Startup animation state-machine document(s); see [`StateMachineSpec`].
    pub state_machines: Vec<StateMachineSpec>,
    /// Repeatable `--attach <BONE>=<FILE>` bone attachments for `model_scene`.
    pub attachments: Vec<BoneAttachmentSpec>,
    /// Optional `oncraft.ui-document` JSON (schema v1-v3) rendered by the native overlay.
    pub ui_document: Option<PathBuf>,
    /// Screen id inside `ui_document`; defaults to the first screen.
    pub ui_screen: Option<String>,
    /// Opt-in loopback UI-control endpoint for agents and tests.
    pub ui_control: bool,
    /// Loopback port for `--ui-control`; `0` asks for an ephemeral port.
    pub ui_control_port: Option<u16>,
    /// Shared token for `--ui-control`; env `ONCRAFT_UI_CONTROL_TOKEN` is the
    /// fallback so the secret does not have to be on the command line.
    pub ui_control_token: Option<String>,
    /// Repeatable `--model <id>=<path>` assets used by snapshot
    /// `modelInstances`. Each model is uploaded once and cached by id.
    pub models: Vec<NamedModelSpec>,
    /// Directory or OCPK pack with `oncraft.particle-preset` v1 documents used
    /// by snapshot `particleEmitters`.
    pub particle_presets: Option<PathBuf>,
    /// Camera preset used when framing `--model-scene`.
    pub model_camera: ModelCameraMode,
    /// Начальный поворот камеры в радианах; нужен для сравнимых кадров.
    pub camera_yaw: Option<f32>,
    /// Начальная дистанция камеры; переводится в зум `BASE / distance`.
    pub camera_distance: Option<f32>,
    /// Длительность измеряемого окна после прогрева.
    pub benchmark_seconds: Option<u64>,
    /// Прогрев, исключаемый из статистики.
    pub benchmark_warmup_seconds: Option<u64>,
    /// Куда записать общий отчёт бенчмарка v1.
    pub benchmark_report: Option<PathBuf>,
    /// Имя сцены для отчёта; по умолчанию берётся из `--scene` или demo.
    pub benchmark_scene: Option<String>,
    /// Сид сцены для отчёта; 0 означает «не передан».
    pub benchmark_seed: Option<i64>,
}

impl Args {
    /// Whether the built-in HUD overlay is drawn. Race mode draws only the
    /// race HUD (`raceHud` in the snapshot) and never the spacecraft cockpit;
    /// `--no-hud` turns the HUD off for every window mode.
    pub fn hud_enabled(&self) -> bool {
        !self.no_hud
    }

    /// Effective renderer sky fallback: an explicit `--sky` wins, otherwise
    /// race/RPG use the outdoor atmosphere sky and every other mode keeps space.
    pub fn effective_sky_mode(&self) -> SkyMode {
        self.sky
            .unwrap_or(if self.race || self.rpg || self.iron_yard {
                SkyMode::Atmosphere
            } else {
                SkyMode::Space
            })
    }

    /// Per-frame renderer options for the window. FXAA is on by default so
    /// object silhouettes do not show stair-stepping; `--no-fxaa` restores the
    /// exact pre-antialiasing path for comparisons.
    pub fn frame_options(&self) -> FrameOptions {
        if self.no_fxaa {
            FrameOptions::NONE
        } else {
            FrameOptions::FXAA
        }
    }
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
            protocol: ProtocolMode::Json,
            vsync: true,
            audio: true,
            audio_dir: None,
            demo: false,
            race: false,
            no_hud: false,
            sky: None,
            no_fxaa: false,
            map2d: false,
            net_input: false,
            fps: false,
            rpg: false,
            iron_yard: false,
            hidden: false,
            debug_ui: false,
            input_map: None,
            scene: None,
            screenshot: None,
            model_scene: None,
            material_overrides: None,
            shader_material: None,
            export_scene: None,
            bake_scene: None,
            ignore_scene_hash: false,
            clips: Vec::new(),
            state_machines: Vec::new(),
            attachments: Vec::new(),
            ui_document: None,
            ui_screen: None,
            ui_control: false,
            ui_control_port: None,
            ui_control_token: None,
            models: Vec::new(),
            particle_presets: None,
            model_camera: ModelCameraMode::Orbit,
            camera_yaw: None,
            camera_distance: None,
            benchmark_seconds: None,
            benchmark_warmup_seconds: None,
            benchmark_report: None,
            benchmark_scene: None,
            benchmark_seed: None,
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
  --model-scene <FILE>     render an imported glTF/GLB scene (JSON, OCPK or raw
                           .gltf/.glb) without a bridge; without --window,
                           validate it and print mesh/draw counts
  --model <ID>=<FILE>      register a named model (JSON, OCPK or glTF/GLB) for
                           snapshot modelInstances; repeatable, ids must be unique
  --particle-presets <PATH> directory or OCPK pack with oncraft.particle-preset v1
                           documents for snapshot particleEmitters (needs --window)
  --model-camera <MODE>    orbit (default) or front framing for --model-scene
  --model-clip <CLIP>      startup clip for --model-scene (name, 0-based index
                           or none); repeatable as <ID>=<CLIP> for --model assets
  --model-state-machine <FILE>  startup animation state machine for --model-scene;
                           repeatable as <ID>=<FILE> for --model assets
  --attach <BONE>=<FILE>   attach a model to a named skeleton node of
                           --model-scene; repeatable
  --material-overrides <FILE>  v1 JSON material/alpha overrides for --model-scene
                           and named --model assets (entries may set modelId)
  --shader-material <FILE> v1 custom WGSL material document; validated at startup
  --export-scene <FILE>    save target for the play-in-editor (window + model-scene)
  --bake-scene <FILE>      write a standalone baked scene (.json or .ocpk) and exit
  --ignore-scene-hash      load an edit even when its base asset hash changed
  --ui-document <FILE>     oncraft.ui-document JSON (v1-v3) rendered by the overlay
  --ui-screen <ID>         screen inside --ui-document (default: first)
  --ui-control             opt-in loopback UI-control endpoint for local agents
  --ui-control-port <PORT> control port, default 4750 (0 = ephemeral)
  --ui-control-token <T>   shared token; env ONCRAFT_UI_CONTROL_TOKEN also works
  --race                   race input: W/S throttle, A/D steer, Space handbrake, R reset;
                           also shows the race HUD instead of the space HUD and defaults
                           to the atmosphere sky
  --no-hud                 hide the built-in HUD overlay, space and race (needs --window)
  --sky <MODE>             sky pass: atmosphere or space; default space, atmosphere for
                           --race (needs --window)
  --no-fxaa                disable the default FXAA edge antialiasing (needs --window)
  --map2d                  top-down orthographic map camera (wheel zoom, middle/right-drag pan)
  --net-input              network input: same keys, sent as SET_VEHICLE_INPUT to the bridge
  --fps                    first-person input: WASD, mouse look, Space jump, LMB fire, R reset
  --rpg                    RPG input: WASD, mouse look, Space jump, Shift sprint, LMB sword,
                           RMB/Q spell, E interact, R reset; shows the RPG HUD and defaults
                           to the atmosphere sky
  --iron-yard              IRON YARD input: W/S/A/D or arrows drive, Space handbrake, Shift
                           nitro, R reset, P pause, Enter UI action, 1-9 pick/zone, T test/back,
                           M sound, K shake; shows the IRON YARD HUD and defaults to atmosphere
  --scene <FILE>           snapshot JSON for --demo
  --screenshot <FILE>      render one frame offscreen to PNG (no window); use
                           with --scene/--demo and optional camera flags
  --camera-yaw <RAD>       initial camera yaw in radians
  --camera-distance <N>    initial camera distance in world units (live space: 30 = zoom 1;
                           model-scene fits the scene unless this is set)
  --hidden                 do not show the demo window
  --debug-ui               open the opt-in egui inspector (F1 toggles; needs --window)
  --input-map <FILE>       action/binding JSON; default config/input-map.json when present
  --no-vsync               disable vertical sync
  --audio-dir <DIR>        directory with combat/*.wav; default auto-detect
  --no-audio               start with the null audio engine
  --connect-seconds <N>    close the window after N seconds (sandbox checks)
  --benchmark-seconds <N>  measure frames for N seconds after warmup
  --warmup-seconds <N>     exclude the first N seconds from statistics
  --benchmark-report <F>   write the common benchmark report v1 to F
  --benchmark-scene <S>    scene name recorded in the report
  --benchmark-seed <N>     scene seed recorded in the report

Common:
  --protocol <MODE>        json (default), binary or auto; env oncraft.render.protocol
  --host <HOST>            bridge host, default 127.0.0.1
  --port <PORT>            bridge port, default 4747
  -h, --help               show this help

Exit codes: 0 — success; 2 — failure.
";

/// Разобрать аргументы без имени программы.
pub fn parse<I: IntoIterator<Item = String>>(args: I) -> Result<CliAction, CliError> {
    let mut parsed = Args {
        protocol: protocol_from_env()?,
        ..Args::default()
    };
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
            "--protocol" => {
                let value = take_value(&mut iter, &flag)?;
                parsed.protocol =
                    ProtocolMode::parse(&value).ok_or_else(|| CliError::InvalidValue {
                        flag: flag.clone(),
                        value,
                    })?;
            }
            "--demo" => parsed.demo = true,
            "--race" => parsed.race = true,
            "--no-hud" => parsed.no_hud = true,
            "--no-fxaa" => parsed.no_fxaa = true,
            "--map2d" => parsed.map2d = true,
            "--sky" => {
                let value = take_value(&mut iter, &flag)?;
                parsed.sky = Some(
                    SkyMode::parse(&value.trim().to_ascii_lowercase()).ok_or_else(|| {
                        CliError::InvalidValue {
                            flag: flag.clone(),
                            value,
                        }
                    })?,
                );
            }
            "--net-input" => parsed.net_input = true,
            "--fps" => parsed.fps = true,
            "--rpg" => parsed.rpg = true,
            "--iron-yard" => parsed.iron_yard = true,
            "--scene" => parsed.scene = Some(PathBuf::from(take_value(&mut iter, &flag)?)),
            "--screenshot" => {
                parsed.screenshot = Some(PathBuf::from(take_value(&mut iter, &flag)?));
            }
            "--model-scene" => {
                parsed.model_scene = Some(PathBuf::from(take_value(&mut iter, &flag)?));
            }
            "--material-overrides" => {
                parsed.material_overrides = Some(PathBuf::from(take_value(&mut iter, &flag)?));
            }
            "--shader-material" => {
                parsed.shader_material = Some(PathBuf::from(take_value(&mut iter, &flag)?));
            }
            "--export-scene" => {
                parsed.export_scene = Some(PathBuf::from(take_value(&mut iter, &flag)?));
            }
            "--bake-scene" => {
                parsed.bake_scene = Some(PathBuf::from(take_value(&mut iter, &flag)?));
            }
            "--ignore-scene-hash" => parsed.ignore_scene_hash = true,
            "--model-clip" => {
                let value = take_value(&mut iter, &flag)?;
                parsed.clips.push(ClipSpec::parse(&value)?);
            }
            "--model-state-machine" => {
                let value = take_value(&mut iter, &flag)?;
                parsed.state_machines.push(StateMachineSpec::parse(&value)?);
            }
            "--attach" => {
                let value = take_value(&mut iter, &flag)?;
                parsed
                    .attachments
                    .push(BoneAttachmentSpec::parse(&value).map_err(|error| {
                        CliError::InvalidValue {
                            flag: "--attach".to_string(),
                            value: format!("{value} ({error})"),
                        }
                    })?);
            }
            "--ui-document" => {
                parsed.ui_document = Some(PathBuf::from(take_value(&mut iter, &flag)?));
            }
            "--ui-screen" => {
                parsed.ui_screen = Some(take_value(&mut iter, &flag)?);
            }
            "--ui-control" => parsed.ui_control = true,
            "--ui-control-port" => {
                let value = take_value(&mut iter, &flag)?;
                parsed.ui_control_port =
                    Some(value.parse().map_err(|_| CliError::InvalidValue {
                        flag: flag.clone(),
                        value,
                    })?);
            }
            "--ui-control-token" => {
                parsed.ui_control_token = Some(take_value(&mut iter, &flag)?);
            }
            "--model" => {
                let value = take_value(&mut iter, &flag)?;
                let spec =
                    NamedModelSpec::parse(&value).map_err(|error| CliError::InvalidValue {
                        flag: flag.clone(),
                        value: format!("{value} ({error})"),
                    })?;
                if parsed.models.iter().any(|existing| existing.id == spec.id) {
                    return Err(CliError::InvalidValue {
                        flag: flag.clone(),
                        value: format!("{value} (duplicate model id '{}')", spec.id),
                    });
                }
                parsed.models.push(spec);
            }
            "--particle-presets" => {
                parsed.particle_presets = Some(PathBuf::from(take_value(&mut iter, &flag)?));
            }
            "--model-camera" => {
                let value = take_value(&mut iter, &flag)?;
                parsed.model_camera =
                    ModelCameraMode::parse(&value).ok_or_else(|| CliError::InvalidValue {
                        flag: flag.clone(),
                        value,
                    })?;
            }
            "--camera-yaw" => {
                parsed.camera_yaw = Some(parse_finite_float(&mut iter, &flag)?);
            }
            "--camera-distance" => {
                parsed.camera_distance = Some(parse_positive_float(&mut iter, &flag)?);
            }
            "--hidden" => parsed.hidden = true,
            "--debug-ui" => parsed.debug_ui = true,
            "--input-map" => {
                parsed.input_map = Some(PathBuf::from(take_value(&mut iter, &flag)?));
            }
            "--no-vsync" => parsed.vsync = false,
            "--audio-dir" => {
                parsed.audio_dir = Some(PathBuf::from(take_value(&mut iter, &flag)?));
            }
            "--no-audio" => parsed.audio = false,
            "--benchmark-seconds" => {
                parsed.benchmark_seconds = Some(parse_positive(&mut iter, &flag)?);
            }
            "--warmup-seconds" => {
                parsed.benchmark_warmup_seconds = Some(parse_non_negative(&mut iter, &flag)?);
            }
            "--benchmark-report" => {
                parsed.benchmark_report = Some(PathBuf::from(take_value(&mut iter, &flag)?));
            }
            "--benchmark-scene" => {
                parsed.benchmark_scene = Some(take_value(&mut iter, &flag)?);
            }
            "--benchmark-seed" => {
                let value = take_value(&mut iter, &flag)?;
                parsed.benchmark_seed =
                    Some(value.parse().map_err(|_| CliError::InvalidValue {
                        flag: flag.clone(),
                        value,
                    })?);
            }
            other => return Err(CliError::UnknownFlag(other.to_string())),
        }
    }

    if parsed.race && parsed.snapshot.is_some() {
        return Err(CliError::Conflict(
            "--race needs a live race-demo bridge; --snapshot replays a file".to_string(),
        ));
    }
    if parsed.race && parsed.demo {
        return Err(CliError::Conflict(
            "--race cannot be combined with --demo".to_string(),
        ));
    }
    if parsed.net_input {
        if parsed.race {
            return Err(CliError::Conflict(
                "--net-input cannot be combined with --race".to_string(),
            ));
        }
        if parsed.demo {
            return Err(CliError::Conflict(
                "--net-input needs a live bridge; --demo is offline".to_string(),
            ));
        }
        if parsed.snapshot.is_some() {
            return Err(CliError::Conflict(
                "--net-input needs a live bridge; --snapshot replays a file".to_string(),
            ));
        }
    }

    if parsed.fps {
        if parsed.race {
            return Err(CliError::Conflict(
                "--fps cannot be combined with --race".to_string(),
            ));
        }
        if parsed.net_input {
            return Err(CliError::Conflict(
                "--fps cannot be combined with --net-input".to_string(),
            ));
        }
        if parsed.demo {
            return Err(CliError::Conflict(
                "--fps needs a live bridge; --demo is offline".to_string(),
            ));
        }
        if parsed.snapshot.is_some() {
            return Err(CliError::Conflict(
                "--fps needs a live bridge; --snapshot replays a file".to_string(),
            ));
        }
        if !parsed.window {
            return Err(CliError::Conflict("--fps needs --window".to_string()));
        }
    }

    if parsed.iron_yard {
        for (conflict, flag) in [
            (parsed.race, "--race"),
            (parsed.fps, "--fps"),
            (parsed.rpg, "--rpg"),
            (parsed.net_input, "--net-input"),
        ] {
            if conflict {
                return Err(CliError::Conflict(format!(
                    "--iron-yard cannot be combined with {flag}"
                )));
            }
        }
        if parsed.demo {
            return Err(CliError::Conflict(
                "--iron-yard needs a live bridge; --demo is offline".to_string(),
            ));
        }
        if parsed.snapshot.is_some() {
            return Err(CliError::Conflict(
                "--iron-yard needs a live bridge; --snapshot replays a file".to_string(),
            ));
        }
        if !parsed.window {
            return Err(CliError::Conflict("--iron-yard needs --window".to_string()));
        }
    }

    if parsed.rpg {
        for (conflict, flag) in [
            (parsed.race, "--race"),
            (parsed.fps, "--fps"),
            (parsed.iron_yard, "--iron-yard"),
            (parsed.net_input, "--net-input"),
        ] {
            if conflict {
                return Err(CliError::Conflict(format!(
                    "--rpg cannot be combined with {flag}"
                )));
            }
        }
        if parsed.demo {
            return Err(CliError::Conflict(
                "--rpg needs a live bridge; --demo is offline".to_string(),
            ));
        }
        if parsed.snapshot.is_some() {
            return Err(CliError::Conflict(
                "--rpg needs a live bridge; --snapshot replays a file".to_string(),
            ));
        }
        if !parsed.window {
            return Err(CliError::Conflict("--rpg needs --window".to_string()));
        }
    }

    if parsed.model_camera != ModelCameraMode::Orbit && parsed.model_scene.is_none() {
        return Err(CliError::Conflict(
            "--model-camera requires --model-scene".to_string(),
        ));
    }
    if parsed.material_overrides.is_some()
        && parsed.model_scene.is_none()
        && parsed.models.is_empty()
    {
        return Err(CliError::Conflict(
            "--material-overrides requires --model-scene or --model".to_string(),
        ));
    }
    if parsed.export_scene.is_some() && parsed.model_scene.is_none() {
        return Err(CliError::Conflict(
            "--export-scene requires --model-scene".to_string(),
        ));
    }
    if parsed.export_scene.is_some() && !parsed.window {
        return Err(CliError::Conflict(
            "--export-scene requires --window".to_string(),
        ));
    }
    if parsed.bake_scene.is_some() && parsed.model_scene.is_none() {
        return Err(CliError::Conflict(
            "--bake-scene requires --model-scene".to_string(),
        ));
    }
    if parsed.bake_scene.is_some() && parsed.window {
        return Err(CliError::Conflict(
            "--bake-scene is headless; drop --window".to_string(),
        ));
    }
    if parsed.bake_scene.is_some() && parsed.screenshot.is_some() {
        return Err(CliError::Conflict(
            "--bake-scene cannot be combined with --screenshot".to_string(),
        ));
    }
    if parsed.bake_scene.is_some() && parsed.export_scene.is_some() {
        return Err(CliError::Conflict(
            "--bake-scene cannot be combined with --export-scene".to_string(),
        ));
    }
    if parsed.bake_scene.is_some() && parsed.material_overrides.is_some() {
        return Err(CliError::Conflict(
            "--bake-scene bakes the source materials; drop --material-overrides".to_string(),
        ));
    }
    if parsed.bake_scene.is_some()
        && (!parsed.clips.is_empty()
            || !parsed.state_machines.is_empty()
            || !parsed.attachments.is_empty()
            || parsed.model_camera != ModelCameraMode::Orbit
            || !parsed.models.is_empty()
            || parsed.particle_presets.is_some())
    {
        return Err(CliError::Conflict(
            "--bake-scene bakes the scene only; drop playback flags (--model-clip, \
             --model-state-machine, --attach, --model-camera, --model, \
             --particle-presets)"
                .to_string(),
        ));
    }
    if parsed.bake_scene.is_some()
        && (parsed.snapshot.is_some()
            || parsed.dump_snapshot.is_some()
            || parsed.frames.is_some()
            || parsed.presentation)
    {
        return Err(CliError::Conflict(
            "--bake-scene is its own headless mode; drop the snapshot/diagnostics flags"
                .to_string(),
        ));
    }
    if parsed.ignore_scene_hash && parsed.model_scene.is_none() {
        return Err(CliError::Conflict(
            "--ignore-scene-hash requires --model-scene".to_string(),
        ));
    }
    if !parsed.attachments.is_empty() && parsed.model_scene.is_none() {
        return Err(CliError::Conflict(
            "--attach requires --model-scene".to_string(),
        ));
    }
    if parsed.ui_document.is_some() && !parsed.window {
        return Err(CliError::Conflict(
            "--ui-document requires --window".to_string(),
        ));
    }
    if parsed.ui_screen.is_some() && parsed.ui_document.is_none() {
        return Err(CliError::Conflict(
            "--ui-screen requires --ui-document".to_string(),
        ));
    }
    if parsed.ui_control && !parsed.window {
        return Err(CliError::Conflict(
            "--ui-control requires --window".to_string(),
        ));
    }
    if parsed.ui_control_port.is_some() && !parsed.ui_control {
        return Err(CliError::Conflict(
            "--ui-control-port requires --ui-control".to_string(),
        ));
    }
    if parsed.ui_control_token.is_some() && !parsed.ui_control {
        return Err(CliError::Conflict(
            "--ui-control-token requires --ui-control".to_string(),
        ));
    }
    if parsed.ui_control {
        let token = resolve_ui_control_token(
            parsed.ui_control_token.take(),
            std::env::var_os(UI_CONTROL_TOKEN_ENV)
                .map(|value| value.to_string_lossy().into_owned()),
        )?;
        let port = parsed
            .ui_control_port
            .unwrap_or(crate::ui_control::DEFAULT_PORT);
        let options = crate::ui_control::UiControlOptions {
            port,
            token: token.clone(),
        };
        options.validate().map_err(|_| CliError::InvalidValue {
            flag: "--ui-control-token".to_string(),
            value: "invalid token (8..=128 bytes, no whitespace)".to_string(),
        })?;
        if port != 0 && parsed.port == port && host_is_loopback(&parsed.host) {
            return Err(CliError::Conflict(format!(
                "--ui-control-port {port} collides with the loopback bridge --port {port}; \
                 pick another port"
            )));
        }
        parsed.ui_control_token = Some(options.token);
    }
    let mut clip_targets = std::collections::BTreeSet::new();
    for spec in &parsed.clips {
        match &spec.target {
            None if parsed.model_scene.is_none() => {
                return Err(CliError::Conflict(
                    "--model-clip <CLIP> requires --model-scene".to_string(),
                ));
            }
            Some(id) if parsed.models.is_empty() => {
                return Err(CliError::Conflict(
                    "--model-clip <ID>=<CLIP> requires --model".to_string(),
                ));
            }
            Some(id) if !parsed.models.iter().any(|model| &model.id == id) => {
                return Err(CliError::InvalidValue {
                    flag: "--model-clip".to_string(),
                    value: format!("{id} is not a registered --model id"),
                });
            }
            _ => {}
        }
        if !clip_targets.insert(spec.target.clone()) {
            return Err(CliError::InvalidValue {
                flag: "--model-clip".to_string(),
                value: format!(
                    "duplicate clip selection for {}",
                    spec.target.as_deref().unwrap_or("--model-scene")
                ),
            });
        }
    }
    let mut state_machine_targets = std::collections::BTreeSet::new();
    for spec in &parsed.state_machines {
        match &spec.target {
            None if parsed.model_scene.is_none() => {
                return Err(CliError::Conflict(
                    "--model-state-machine <FILE> requires --model-scene".to_string(),
                ));
            }
            Some(id) if parsed.models.is_empty() => {
                return Err(CliError::Conflict(
                    "--model-state-machine <ID>=<FILE> requires --model".to_string(),
                ));
            }
            Some(id) if !parsed.models.iter().any(|model| &model.id == id) => {
                return Err(CliError::InvalidValue {
                    flag: "--model-state-machine".to_string(),
                    value: format!("{id} is not a registered --model id"),
                });
            }
            _ => {}
        }
        if !state_machine_targets.insert(spec.target.clone()) {
            return Err(CliError::InvalidValue {
                flag: "--model-state-machine".to_string(),
                value: format!(
                    "duplicate state machine selection for {}",
                    spec.target.as_deref().unwrap_or("--model-scene")
                ),
            });
        }
        if clip_targets.contains(&spec.target) {
            let target = spec.target.as_deref().unwrap_or("--model-scene");
            return Err(CliError::Conflict(format!(
                "--model-clip and --model-state-machine cannot both select animation for {target}"
            )));
        }
    }
    if parsed.model_scene.is_some() {
        if !parsed.models.is_empty() {
            return Err(CliError::Conflict(
                "--model-scene is one static bridge-free scene; --model named assets cannot be combined with it"
                    .to_string(),
            ));
        }
        for (set, flag) in [
            (parsed.demo, "--demo"),
            (parsed.race, "--race"),
            (parsed.net_input, "--net-input"),
            (parsed.fps, "--fps"),
            (parsed.rpg, "--rpg"),
            (parsed.iron_yard, "--iron-yard"),
        ] {
            if set {
                return Err(CliError::Conflict(format!(
                    "--model-scene is bridge-free and cannot be combined with {flag}"
                )));
            }
        }
    }

    if parsed.screenshot.is_some() {
        if parsed.window {
            return Err(CliError::Conflict(
                "--screenshot renders offscreen; do not combine it with --window".to_string(),
            ));
        }
        if parsed.model_scene.is_some() {
            return Err(CliError::Conflict(
                "--screenshot renders snapshot scenes; --model-scene is not supported".to_string(),
            ));
        }
        if parsed.material_overrides.is_some() {
            return Err(CliError::Conflict(
                "--screenshot renders snapshot scenes; --material-overrides is not supported"
                    .to_string(),
            ));
        }
        if parsed.race || parsed.net_input || parsed.fps || parsed.rpg || parsed.iron_yard {
            return Err(CliError::Conflict(
                "--screenshot is offline and cannot use live input".to_string(),
            ));
        }
        if parsed.snapshot.is_some()
            || parsed.dump_snapshot.is_some()
            || parsed.frames.is_some()
            || parsed.presentation
        {
            return Err(CliError::Conflict(
                "--screenshot is its own headless mode; drop the snapshot/diagnostics flags"
                    .to_string(),
            ));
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
        if parsed.hidden && !parsed.demo && parsed.model_scene.is_none() && parsed.models.is_empty()
        {
            return Err(CliError::Conflict(
                "--hidden requires --demo, --model-scene or --model".to_string(),
            ));
        }
        if parsed.benchmark_seconds.is_some() != parsed.benchmark_report.is_some() {
            return Err(CliError::Conflict(
                "--benchmark-seconds and --benchmark-report must be used together".to_string(),
            ));
        }
        if parsed.benchmark_seconds.is_none()
            && (parsed.benchmark_warmup_seconds.is_some()
                || parsed.benchmark_scene.is_some()
                || parsed.benchmark_seed.is_some())
        {
            return Err(CliError::Conflict(
                "benchmark options require --benchmark-seconds".to_string(),
            ));
        }
        if parsed.adapter == AdapterPreference::Warp
            && !matches!(parsed.backend, NativeBackend::Auto | NativeBackend::Dx12)
        {
            return Err(CliError::Conflict(
                "--adapter warp is a DX12 adapter; use --backend dx12 or auto".to_string(),
            ));
        }
    } else {
        // Аудио и окно существуют только в оконном режиме; headless-захват
        // использует backend/adapter/scene без окна.
        for (set, flag) in [
            (parsed.audio_dir.is_some(), "--audio-dir"),
            (!parsed.audio, "--no-audio"),
            (parsed.demo && parsed.screenshot.is_none(), "--demo"),
            (parsed.hidden && parsed.model_scene.is_none(), "--hidden"),
            (parsed.debug_ui, "--debug-ui"),
            (parsed.no_hud, "--no-hud"),
            (parsed.sky.is_some(), "--sky"),
            (parsed.no_fxaa, "--no-fxaa"),
            (parsed.map2d, "--map2d"),
            (parsed.particle_presets.is_some(), "--particle-presets"),
            (parsed.input_map.is_some(), "--input-map"),
            (parsed.net_input, "--net-input"),
            (parsed.fps, "--fps"),
            (parsed.rpg, "--rpg"),
            (parsed.iron_yard, "--iron-yard"),
            (parsed.benchmark_seconds.is_some(), "--benchmark-seconds"),
            (
                parsed.benchmark_warmup_seconds.is_some(),
                "--warmup-seconds",
            ),
            (parsed.benchmark_report.is_some(), "--benchmark-report"),
            (parsed.benchmark_scene.is_some(), "--benchmark-scene"),
            (parsed.benchmark_seed.is_some(), "--benchmark-seed"),
            (adapter_set && parsed.screenshot.is_none(), "--adapter"),
            (
                parsed.scene.is_some() && parsed.screenshot.is_none(),
                "--scene",
            ),
            (
                parsed.camera_yaw.is_some() && parsed.screenshot.is_none(),
                "--camera-yaw",
            ),
            (
                parsed.camera_distance.is_some() && parsed.screenshot.is_none(),
                "--camera-distance",
            ),
        ] {
            if set {
                return Err(CliError::Conflict(format!("{flag} requires --window")));
            }
        }
        if parsed.screenshot.is_some()
            && parsed.adapter == AdapterPreference::Warp
            && !matches!(parsed.backend, NativeBackend::Auto | NativeBackend::Dx12)
        {
            return Err(CliError::Conflict(
                "--adapter warp is a DX12 adapter; use --backend dx12 or auto".to_string(),
            ));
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

fn parse_non_negative<I: Iterator<Item = String>>(
    iter: &mut I,
    flag: &str,
) -> Result<u64, CliError> {
    let value = take_value(iter, flag)?;
    value.parse::<u64>().map_err(|_| CliError::InvalidValue {
        flag: flag.to_string(),
        value,
    })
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

fn parse_finite_float<I: Iterator<Item = String>>(
    iter: &mut I,
    flag: &str,
) -> Result<f32, CliError> {
    let value = take_value(iter, flag)?;
    match value.parse::<f32>() {
        Ok(number) if number.is_finite() => Ok(number),
        _ => Err(CliError::InvalidValue {
            flag: flag.to_string(),
            value,
        }),
    }
}

fn parse_positive_float<I: Iterator<Item = String>>(
    iter: &mut I,
    flag: &str,
) -> Result<f32, CliError> {
    let value = parse_finite_float(iter, flag)?;
    if value > 0.0 {
        Ok(value)
    } else {
        Err(CliError::InvalidValue {
            flag: flag.to_string(),
            value: value.to_string(),
        })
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
        assert_eq!(ProtocolMode::Json, args.protocol);
        assert!(!args.race);
        assert!(!args.net_input);
    }

    #[test]
    fn race_mode_parses_and_conflicts_with_offline_sources() {
        let headless = run_args(&["--race", "--connect-seconds", "4"]);
        assert!(headless.race);
        let window = run_args(&["--window", "--race"]);
        assert!(window.race);

        for items in [
            vec!["--race", "--demo"],
            vec!["--window", "--race", "--demo"],
            vec!["--race", "--snapshot", "in.json"],
        ] {
            assert!(
                matches!(parse_args(&items), Err(CliError::Conflict(_))),
                "{items:?} must conflict"
            );
        }
    }

    #[test]
    fn net_input_parses_for_a_window_and_conflicts_with_race_and_offline_sources() {
        let window = run_args(&["--window", "--net-input"]);
        assert!(window.net_input);
        assert!(!window.race);

        for items in [
            vec!["--net-input"],
            vec!["--window", "--net-input", "--race"],
            vec!["--window", "--net-input", "--demo"],
            vec!["--net-input", "--snapshot", "in.json"],
        ] {
            assert!(
                matches!(parse_args(&items), Err(CliError::Conflict(_))),
                "{items:?} must conflict"
            );
        }
    }

    #[test]
    fn fps_parses_for_a_window_and_conflicts_with_other_input_modes() {
        let window = run_args(&["--window", "--fps"]);
        assert!(window.fps);
        assert!(!window.race);
        assert!(!window.net_input);

        for items in [
            vec!["--fps"],
            vec!["--window", "--fps", "--race"],
            vec!["--window", "--fps", "--net-input"],
            vec!["--window", "--fps", "--demo"],
            vec!["--fps", "--snapshot", "in.json"],
        ] {
            assert!(
                matches!(parse_args(&items), Err(CliError::Conflict(_))),
                "{items:?} must conflict"
            );
        }
    }

    #[test]
    fn rpg_parses_for_a_window_and_conflicts_with_other_modes() {
        let window = run_args(&["--window", "--rpg"]);
        assert!(window.rpg);
        assert!(!window.race);
        assert!(!window.fps);
        assert!(!window.net_input);
        assert_eq!(SkyMode::Atmosphere, window.effective_sky_mode());
        assert_eq!(
            SkyMode::Space,
            run_args(&["--window", "--rpg", "--sky", "space"]).effective_sky_mode()
        );
        assert_eq!(FrameOptions::FXAA, window.frame_options());

        for items in [
            vec!["--rpg"],
            vec!["--window", "--rpg", "--race"],
            vec!["--window", "--rpg", "--fps"],
            vec!["--window", "--rpg", "--net-input"],
            vec!["--window", "--rpg", "--demo"],
            vec!["--rpg", "--snapshot", "in.json"],
            vec!["--model-scene", "scene.json", "--rpg"],
            vec!["--window", "--model-scene", "scene.json", "--rpg"],
            vec!["--screenshot", "shot.png", "--rpg"],
        ] {
            assert!(
                matches!(parse_args(&items), Err(CliError::Conflict(_))),
                "{items:?} must conflict"
            );
        }
        assert!(USAGE.contains("--rpg"));
    }

    #[test]
    fn iron_yard_parses_for_a_window_and_conflicts_with_other_modes() {
        let window = run_args(&["--window", "--iron-yard"]);
        assert!(window.iron_yard);
        assert!(!window.race);
        assert!(!window.rpg);
        assert!(!window.fps);
        assert_eq!(SkyMode::Atmosphere, window.effective_sky_mode());
        assert_eq!(
            SkyMode::Space,
            run_args(&["--window", "--iron-yard", "--sky", "space"]).effective_sky_mode()
        );

        for items in [
            vec!["--iron-yard"],
            vec!["--window", "--iron-yard", "--race"],
            vec!["--window", "--iron-yard", "--fps"],
            vec!["--window", "--iron-yard", "--rpg"],
            vec!["--window", "--iron-yard", "--net-input"],
            vec!["--window", "--iron-yard", "--demo"],
            vec!["--iron-yard", "--snapshot", "in.json"],
            vec!["--model-scene", "scene.json", "--iron-yard"],
            vec!["--window", "--model-scene", "scene.json", "--iron-yard"],
            vec!["--screenshot", "shot.png", "--iron-yard"],
        ] {
            assert!(
                matches!(parse_args(&items), Err(CliError::Conflict(_))),
                "{items:?} must conflict"
            );
        }
        assert!(USAGE.contains("--iron-yard"));
    }

    #[test]
    fn protocol_flag_accepts_json_binary_and_auto() {
        assert_eq!(
            ProtocolMode::Json,
            run_args(&["--protocol", "json"]).protocol
        );
        assert_eq!(
            ProtocolMode::Binary,
            run_args(&["--protocol", "binary"]).protocol
        );
        assert_eq!(
            ProtocolMode::Auto,
            run_args(&["--protocol", "auto"]).protocol
        );
        assert!(matches!(
            parse_args(&["--protocol", "carrier-pigeon"]).unwrap_err(),
            CliError::InvalidValue { .. }
        ));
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
        assert!(!defaults.debug_ui);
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
    fn camera_flags_are_window_only_and_validated() {
        let args = run_args(&["--window", "--camera-yaw", "0.6", "--camera-distance", "70"]);
        assert_eq!(Some(0.6), args.camera_yaw);
        assert_eq!(Some(70.0), args.camera_distance);

        assert!(matches!(
            parse_args(&["--camera-yaw", "0.6"]),
            Err(CliError::Conflict(_))
        ));
        assert!(matches!(
            parse_args(&["--window", "--camera-distance", "0"]),
            Err(CliError::InvalidValue { .. })
        ));
        assert!(matches!(
            parse_args(&["--window", "--camera-yaw", "nan"]),
            Err(CliError::InvalidValue { .. })
        ));
    }

    #[test]
    fn export_scene_requires_model_scene_and_window() {
        let args = run_args(&[
            "--window",
            "--model-scene",
            "scene.json",
            "--export-scene",
            "edited.scene-edit.json",
        ]);
        assert_eq!(
            Some(PathBuf::from("edited.scene-edit.json")),
            args.export_scene
        );
        assert!(matches!(
            parse_args(&["--window", "--export-scene", "edited.json"]),
            Err(CliError::Conflict(_))
        ));
        assert!(matches!(
            parse_args(&[
                "--model-scene",
                "scene.json",
                "--export-scene",
                "edited.json"
            ]),
            Err(CliError::Conflict(_))
        ));
    }

    #[test]
    fn bake_scene_is_headless_and_requires_a_model_scene() {
        let args = run_args(&[
            "--model-scene",
            "edit.scene-edit.json",
            "--bake-scene",
            "baked.ocpk",
        ]);
        assert_eq!(Some(PathBuf::from("baked.ocpk")), args.bake_scene);
        assert!(!args.ignore_scene_hash);

        let ignored = run_args(&[
            "--model-scene",
            "edit.scene-edit.json",
            "--ignore-scene-hash",
            "--bake-scene",
            "baked.json",
        ]);
        assert!(ignored.ignore_scene_hash);

        for items in [
            vec!["--bake-scene", "baked.json"],
            vec![
                "--window",
                "--model-scene",
                "scene.json",
                "--bake-scene",
                "baked.json",
            ],
            vec![
                "--model-scene",
                "scene.json",
                "--screenshot",
                "frame.png",
                "--bake-scene",
                "baked.json",
            ],
            vec![
                "--model-scene",
                "scene.json",
                "--export-scene",
                "edit.json",
                "--bake-scene",
                "baked.json",
            ],
            vec![
                "--model-scene",
                "scene.json",
                "--material-overrides",
                "materials.json",
                "--bake-scene",
                "baked.json",
            ],
            vec![
                "--model-scene",
                "scene.json",
                "--presentation",
                "--bake-scene",
                "baked.json",
            ],
            vec![
                "--model-scene",
                "scene.json",
                "--snapshot",
                "in.json",
                "--bake-scene",
                "baked.json",
            ],
            vec![
                "--model-scene",
                "scene.json",
                "--model-clip",
                "wave",
                "--bake-scene",
                "baked.json",
            ],
            vec![
                "--model-scene",
                "scene.json",
                "--attach",
                "hand=gun.glb",
                "--bake-scene",
                "baked.json",
            ],
            vec![
                "--model-scene",
                "scene.json",
                "--model-camera",
                "front",
                "--bake-scene",
                "baked.json",
            ],
            vec![
                "--model",
                "hero=hero.glb",
                "--model-scene",
                "scene.json",
                "--bake-scene",
                "baked.json",
            ],
        ] {
            assert!(
                matches!(parse_args(&items), Err(CliError::Conflict(_))),
                "{items:?}"
            );
        }
        assert!(matches!(
            parse_args(&["--ignore-scene-hash"]),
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
    fn debug_ui_flag_is_off_by_default_and_requires_the_window() {
        assert!(!run_args(&[]).debug_ui);
        let args = run_args(&["--window", "--debug-ui"]);
        assert!(args.debug_ui);
        assert!(run_args(&["--window", "--demo", "--debug-ui"]).debug_ui);
        assert!(
            run_args(&["--window", "--demo", "--hidden", "--debug-ui"]).debug_ui,
            "hidden demos accept the flag but must not create a visible UI"
        );
        assert!(matches!(
            parse_args(&["--debug-ui"]),
            Err(CliError::Conflict(_))
        ));
        assert!(matches!(
            parse_args(&["--snapshot", "in.json", "--debug-ui"]),
            Err(CliError::Conflict(_))
        ));
        assert!(USAGE.contains("--debug-ui"));
    }

    #[test]
    fn no_hud_and_sky_are_window_only_and_race_defaults_leave_space() {
        let default = run_args(&[]);
        assert!(default.hud_enabled());
        assert_eq!(SkyMode::Space, default.effective_sky_mode());

        let race = run_args(&["--window", "--race"]);
        assert!(
            race.hud_enabled(),
            "race draws the race HUD; the spacecraft cockpit is filtered in the window"
        );
        assert_eq!(SkyMode::Atmosphere, race.effective_sky_mode());

        let race_space = run_args(&["--window", "--race", "--sky", "space"]);
        assert!(race_space.hud_enabled());
        assert_eq!(SkyMode::Space, race_space.effective_sky_mode());

        let race_no_hud = run_args(&["--window", "--race", "--no-hud"]);
        assert!(!race_no_hud.hud_enabled());

        let no_hud = run_args(&["--window", "--no-hud", "--sky", "outdoor"]);
        assert!(!no_hud.hud_enabled());
        assert_eq!(SkyMode::Atmosphere, no_hud.effective_sky_mode());

        let atmosphere = run_args(&["--window", "--sky", "atmosphere"]);
        assert!(atmosphere.hud_enabled());
        assert_eq!(SkyMode::Atmosphere, atmosphere.effective_sky_mode());

        for items in [
            vec!["--no-hud"],
            vec!["--sky", "atmosphere"],
            vec!["--demo", "--no-hud"],
            vec!["--no-fxaa"],
            vec!["--map2d"],
        ] {
            assert!(
                matches!(parse_args(&items), Err(CliError::Conflict(_))),
                "{items:?} must require --window"
            );
        }
        assert!(matches!(
            parse_args(&["--window", "--sky", "stars"]),
            Err(CliError::InvalidValue { .. })
        ));
        assert!(USAGE.contains("--no-hud"));
        assert!(USAGE.contains("--sky"));
    }

    #[test]
    fn fxaa_is_enabled_by_default_and_can_be_disabled() {
        assert_eq!(FrameOptions::FXAA, run_args(&["--window"]).frame_options());
        assert_eq!(
            FrameOptions::FXAA,
            run_args(&["--window", "--race"]).frame_options()
        );
        assert_eq!(
            FrameOptions::NONE,
            run_args(&["--window", "--no-fxaa"]).frame_options()
        );
        assert!(matches!(
            parse_args(&["--no-fxaa"]),
            Err(CliError::Conflict(_))
        ));
        assert!(USAGE.contains("--no-fxaa"));
    }

    #[test]
    fn input_map_flag_is_window_only_and_parsed() {
        let args = run_args(&["--window", "--input-map", "config/custom-input.json"]);
        assert_eq!(
            Some(PathBuf::from("config/custom-input.json")),
            args.input_map
        );
        assert!(run_args(&["--window"]).input_map.is_none());
        assert!(matches!(
            parse_args(&["--input-map", "config/input-map.json"]),
            Err(CliError::Conflict(_))
        ));
        assert!(matches!(
            parse_args(&["--window", "--input-map"]),
            Err(CliError::MissingValue(_))
        ));
        assert!(USAGE.contains("--input-map"));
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
    fn benchmark_flags_require_the_window_and_a_report() {
        let args = run_args(&[
            "--window",
            "--benchmark-seconds",
            "5",
            "--warmup-seconds",
            "0",
            "--benchmark-report",
            "report.json",
            "--benchmark-scene",
            "stress-2000",
            "--benchmark-seed",
            "0",
        ]);
        assert_eq!(Some(5), args.benchmark_seconds);
        assert_eq!(Some(0), args.benchmark_warmup_seconds);
        assert_eq!(Some(PathBuf::from("report.json")), args.benchmark_report);
        assert_eq!(Some("stress-2000".to_string()), args.benchmark_scene);
        assert_eq!(Some(0), args.benchmark_seed);

        for items in [
            vec!["--benchmark-seconds", "5", "--benchmark-report", "r.json"],
            vec!["--window", "--benchmark-seconds", "5"],
            vec!["--window", "--benchmark-report", "r.json"],
            vec!["--window", "--warmup-seconds", "1"],
        ] {
            assert!(
                matches!(parse_args(&items), Err(CliError::Conflict(_))),
                "{items:?} must be a conflict"
            );
        }
    }

    #[test]
    fn model_scene_parses_for_headless_and_window_modes() {
        let headless = run_args(&[
            "--model-scene",
            "fixtures/model-scene-v1.json",
            "--material-overrides",
            "fixtures/materials.json",
            "--presentation",
        ]);
        assert_eq!(
            Some(PathBuf::from("fixtures/model-scene-v1.json")),
            headless.model_scene
        );
        assert_eq!(
            Some(PathBuf::from("fixtures/materials.json")),
            headless.material_overrides
        );
        assert_eq!(ModelCameraMode::Orbit, headless.model_camera);
        assert!(headless.presentation);
        assert!(!headless.window);

        let window = run_args(&[
            "--window",
            "--model-scene",
            "assets/scene.ocpk",
            "--model-camera",
            "front",
            "--hidden",
            "--connect-seconds",
            "2",
        ]);
        assert!(window.window);
        assert!(window.hidden);
        assert_eq!(ModelCameraMode::Front, window.model_camera);
        assert_eq!(Some(2), window.connect_seconds);

        assert_eq!(
            ModelCameraMode::Orbit,
            ModelCameraMode::parse("ORBIT").unwrap()
        );
        assert_eq!(
            ModelCameraMode::Front,
            ModelCameraMode::parse("front").unwrap()
        );
        assert!(ModelCameraMode::parse("chase").is_none());
    }

    #[test]
    fn animation_clip_and_attachment_flags_parse_and_validate() {
        let args = run_args(&[
            "--window",
            "--model-scene",
            "assets/hero.glb",
            "--model-clip",
            "walk",
            "--attach",
            "right-hand=assets/raygun.glb",
            "--attach",
            "head=assets/helmet.ocpk",
        ]);
        assert_eq!(
            vec![ClipSpec {
                target: None,
                clip: "walk".to_string()
            }],
            args.clips
        );
        assert_eq!(2, args.attachments.len());
        assert_eq!("right-hand", args.attachments[0].bone);
        assert_eq!(PathBuf::from("assets/raygun.glb"), args.attachments[0].path);

        let named = run_args(&[
            "--window",
            "--demo",
            "--model",
            "hero=assets/hero.glb",
            "--model-clip",
            "hero=0",
        ]);
        assert_eq!(
            Some("hero".to_string()),
            named.clips[0].target,
            "named target parses"
        );

        for items in [
            vec!["--model-clip", "walk"],
            vec!["--window", "--demo", "--model-clip", "hero=walk"],
            vec!["--attach", "hand=glove.glb"],
            vec![
                "--window",
                "--demo",
                "--model",
                "hero=hero.glb",
                "--model-clip",
                "missing=walk",
            ],
            vec![
                "--window",
                "--model-scene",
                "scene.glb",
                "--model-clip",
                "walk",
                "--model-clip",
                "run",
            ],
        ] {
            assert!(
                matches!(
                    parse_args(&items),
                    Err(CliError::Conflict(_)) | Err(CliError::InvalidValue { .. })
                ),
                "{items:?} must be rejected"
            );
        }
        assert!(matches!(
            parse_args(&["--model-scene", "scene.glb", "--attach", "hand"]),
            Err(CliError::InvalidValue { .. })
        ));
        assert!(ClipSpec::parse("none").is_ok());
        assert!(ClipSpec::parse("ship=0").is_ok());
        for bad in ["", "ship=", "=walk", "  "] {
            assert!(ClipSpec::parse(bad).is_err(), "{bad:?} must be rejected");
        }
        assert!(USAGE.contains("--attach"));
        assert!(USAGE.contains("--model-clip"));
        assert!(USAGE.contains("--model-state-machine"));
    }

    #[test]
    fn animation_state_machine_flags_parse_and_validate() {
        let args = run_args(&[
            "--window",
            "--model-scene",
            "assets/hero.glb",
            "--model-state-machine",
            "fixtures/hero.state-machine.json",
        ]);
        assert_eq!(
            vec![StateMachineSpec {
                target: None,
                path: PathBuf::from("fixtures/hero.state-machine.json"),
            }],
            args.state_machines
        );

        let named = run_args(&[
            "--window",
            "--demo",
            "--model",
            "hero=assets/hero.glb",
            "--model-state-machine",
            "hero=fixtures/hero.state-machine.json",
        ]);
        assert_eq!(
            Some("hero".to_string()),
            named.state_machines[0].target,
            "named target parses"
        );
        assert_eq!(
            PathBuf::from("fixtures/hero.state-machine.json"),
            named.state_machines[0].path
        );

        for items in [
            vec!["--model-state-machine", "hero.json"],
            vec![
                "--window",
                "--demo",
                "--model-state-machine",
                "hero=hero.json",
            ],
            vec![
                "--window",
                "--demo",
                "--model",
                "hero=hero.glb",
                "--model-state-machine",
                "missing=hero.json",
            ],
            vec![
                "--window",
                "--model-scene",
                "scene.glb",
                "--model-state-machine",
                "hero.json",
                "--model-state-machine",
                "other.json",
            ],
            vec![
                "--window",
                "--model-scene",
                "scene.glb",
                "--model-clip",
                "walk",
                "--model-state-machine",
                "hero.json",
            ],
            vec![
                "--window",
                "--demo",
                "--model",
                "hero=hero.glb",
                "--model-clip",
                "hero=wave",
                "--model-state-machine",
                "hero=hero.json",
            ],
            vec![
                "--bake-scene",
                "out.glb",
                "--model-scene",
                "scene.glb",
                "--model-state-machine",
                "hero.json",
            ],
        ] {
            assert!(
                matches!(
                    parse_args(&items),
                    Err(CliError::Conflict(_)) | Err(CliError::InvalidValue { .. })
                ),
                "{items:?} must be rejected"
            );
        }
        assert!(StateMachineSpec::parse("hero.json").is_ok());
        assert!(StateMachineSpec::parse("ship=hero.json").is_ok());
        for bad in ["", "ship=", "=hero.json", "  "] {
            assert!(
                StateMachineSpec::parse(bad).is_err(),
                "{bad:?} must be rejected"
            );
        }
    }

    #[test]
    fn ui_document_flags_parse_and_require_a_window() {
        let args = run_args(&[
            "--window",
            "--demo",
            "--ui-document",
            "fixtures/ui/selection-panel.json",
            "--ui-screen",
            "selection",
        ]);
        assert_eq!(
            Some(PathBuf::from("fixtures/ui/selection-panel.json")),
            args.ui_document
        );
        assert_eq!(Some("selection".to_string()), args.ui_screen);
        assert!(USAGE.contains("--ui-document"));
        assert!(USAGE.contains("--ui-screen"));
        for items in [
            vec!["--ui-document", "ui.json"],
            vec!["--window", "--ui-screen", "selection"],
            vec!["--ui-document", "ui.json", "--ui-screen", "selection"],
        ] {
            assert!(
                matches!(parse_args(&items), Err(CliError::Conflict(_))),
                "{items:?} must be a conflict"
            );
        }
    }

    #[test]
    fn ui_control_flags_parse_and_require_a_window_token_and_distinct_ports() {
        const TOKEN: &str = "control-token-123";
        let args = run_args(&[
            "--window",
            "--demo",
            "--ui-control",
            "--ui-control-port",
            "4760",
            "--ui-control-token",
            TOKEN,
        ]);
        assert!(args.ui_control);
        assert_eq!(Some(4760), args.ui_control_port);
        assert_eq!(Some(TOKEN.to_string()), args.ui_control_token);
        assert!(USAGE.contains("--ui-control"));
        assert!(USAGE.contains("--ui-control-port"));
        assert!(USAGE.contains("--ui-control-token"));

        let ephemeral = run_args(&[
            "--window",
            "--demo",
            "--ui-control",
            "--ui-control-port",
            "0",
            "--ui-control-token",
            TOKEN,
        ]);
        assert_eq!(Some(0), ephemeral.ui_control_port);

        let remote_bridge = run_args(&[
            "--window",
            "--demo",
            "--host",
            "10.0.0.5",
            "--ui-control",
            "--ui-control-port",
            "4747",
            "--ui-control-token",
            TOKEN,
        ]);
        assert_eq!(Some(4747), remote_bridge.ui_control_port);

        for items in [
            vec!["--ui-control", "--ui-control-token", TOKEN],
            vec!["--window", "--demo", "--ui-control-port", "4760"],
            vec!["--window", "--demo", "--ui-control-token", TOKEN],
            vec![
                "--window",
                "--demo",
                "--ui-control",
                "--ui-control-port",
                "4747",
                "--ui-control-token",
                TOKEN,
            ],
        ] {
            assert!(
                matches!(parse_args(&items), Err(CliError::Conflict(_))),
                "{items:?} must be a conflict"
            );
        }

        assert!(matches!(
            parse_args(&[
                "--window",
                "--demo",
                "--ui-control",
                "--ui-control-token",
                "short",
            ]),
            Err(CliError::InvalidValue { .. })
        ));

        // The token requirement and the env fallback are tested on the pure
        // resolver so the test never depends on the ambient environment.
        assert!(matches!(
            resolve_ui_control_token(None, None),
            Err(CliError::Conflict(_))
        ));
        assert!(matches!(
            resolve_ui_control_token(None, Some(String::new())),
            Err(CliError::Conflict(_))
        ));
        assert_eq!(
            TOKEN.to_string(),
            resolve_ui_control_token(None, Some(TOKEN.to_string())).unwrap()
        );
        assert_eq!(
            "flag-token-123".to_string(),
            resolve_ui_control_token(Some("flag-token-123".to_string()), Some(TOKEN.to_string()))
                .unwrap()
        );
    }

    #[test]
    fn model_scene_conflicts_are_explicit() {
        for items in [
            vec!["--model-scene", "scene.json", "--demo"],
            vec!["--model-scene", "scene.json", "--race"],
            vec!["--model-scene", "scene.json", "--net-input"],
            vec!["--model-camera", "front"],
            vec!["--material-overrides", "materials.json"],
            vec!["--window", "--model-scene", "scene.json", "--demo"],
            vec!["--window", "--model-scene", "scene.json", "--race"],
            vec!["--window", "--model-scene", "scene.json", "--net-input"],
        ] {
            assert!(
                matches!(parse_args(&items), Err(CliError::Conflict(_))),
                "{items:?} must be a conflict"
            );
        }
        assert!(matches!(
            parse_args(&["--window", "--model-camera", "sideways"]),
            Err(CliError::Conflict(_)) | Err(CliError::InvalidValue { .. })
        ));
        assert!(matches!(
            parse_args(&["--model-scene", "scene.json", "--model-camera", "sideways"]),
            Err(CliError::InvalidValue { .. })
        ));
        assert!(USAGE.contains("--model-scene"));
        assert!(USAGE.contains("--model-camera"));
        assert!(USAGE.contains("--material-overrides"));
    }

    #[test]
    fn named_model_assets_parse_repeatably_and_reject_duplicates() {
        let args = run_args(&[
            "--window",
            "--demo",
            "--model",
            "ship=fixtures/ship.json",
            "--model",
            "station=fixtures/station.ocpk",
            "--hidden",
        ]);
        assert_eq!(2, args.models.len());
        assert_eq!("ship", args.models[0].id);
        assert_eq!(PathBuf::from("fixtures/ship.json"), args.models[0].path);
        assert_eq!("station", args.models[1].id);

        assert!(matches!(
            parse_args(&["--model", "ship=a.json", "--model", "ship=b.json",]),
            Err(CliError::InvalidValue { .. })
        ));
        for bad in ["ship", "=a.json", "bad id=a.json", "ship="] {
            assert!(
                matches!(
                    parse_args(&["--model", bad]),
                    Err(CliError::InvalidValue { .. })
                ),
                "{bad:?} must be rejected"
            );
        }
        assert!(matches!(
            parse_args(&["--model-scene", "scene.json", "--model", "ship=a.json"]),
            Err(CliError::Conflict(_))
        ));
        assert!(USAGE.contains("--model <ID>=<FILE>"));
    }

    #[test]
    fn shader_material_flag_parses_and_usage_mentions_it() {
        assert!(USAGE.contains("--shader-material"));
        let args = run_args(&["--shader-material", "materials/glow.shader.json"]);
        assert_eq!(
            Some(PathBuf::from("materials/glow.shader.json")),
            args.shader_material
        );
    }

    #[test]
    fn material_overrides_accept_named_models_and_report_conflicts() {
        let args = run_args(&[
            "--model",
            "hero=fixtures/hero.glb",
            "--material-overrides",
            "fixtures/materials.json",
            "--presentation",
        ]);
        assert_eq!(1, args.models.len());
        assert_eq!(
            Some(PathBuf::from("fixtures/materials.json")),
            args.material_overrides
        );

        for (items, expected) in [
            (
                vec!["--material-overrides", "materials.json"],
                "--material-overrides requires --model-scene or --model",
            ),
            (
                vec![
                    "--model-scene",
                    "scene.json",
                    "--material-overrides",
                    "materials.json",
                    "--bake-scene",
                    "baked.json",
                ],
                "--bake-scene bakes the source materials; drop --material-overrides",
            ),
            (
                vec![
                    "--screenshot",
                    "shot.png",
                    "--model",
                    "ship=a.json",
                    "--material-overrides",
                    "materials.json",
                ],
                "--screenshot renders snapshot scenes; --material-overrides is not supported",
            ),
        ] {
            match parse_args(&items) {
                Err(CliError::Conflict(message)) => {
                    assert_eq!(expected, message, "{items:?}");
                }
                other => panic!("{items:?}: expected conflict, got {other:?}"),
            }
        }
    }

    #[test]
    fn particle_presets_flag_is_window_only_and_conflicts_with_bake_scene() {
        let args = run_args(&["--window", "--particle-presets", "fixtures/particles"]);
        assert_eq!(
            Some(PathBuf::from("fixtures/particles")),
            args.particle_presets
        );
        assert_eq!(None, run_args(&["--window"]).particle_presets);
        assert!(matches!(
            parse_args(&["--particle-presets", "fixtures/particles"]),
            Err(CliError::Conflict(_))
        ));
        assert!(matches!(
            parse_args(&["--particle-presets"]),
            Err(CliError::MissingValue(_))
        ));
        assert!(matches!(
            parse_args(&[
                "--bake-scene",
                "scene.json",
                "--particle-presets",
                "fixtures/particles"
            ]),
            Err(CliError::Conflict(_))
        ));
        assert!(USAGE.contains("--particle-presets <PATH>"));
    }

    #[test]
    fn screenshot_is_a_headless_mode_with_scene_and_camera_flags() {
        let args = run_args(&[
            "--screenshot",
            "target/shot.png",
            "--scene",
            "target/live-snapshot.json",
            "--camera-distance",
            "220",
            "--camera-yaw",
            "2.6",
            "--backend",
            "vulkan",
        ]);
        assert_eq!(Some(PathBuf::from("target/shot.png")), args.screenshot);
        assert_eq!(Some(PathBuf::from("target/live-snapshot.json")), args.scene);
        assert_eq!(Some(220.0), args.camera_distance);
        assert_eq!(Some(2.6), args.camera_yaw);
        assert!(!args.window);
        assert!(USAGE.contains("--screenshot <FILE>"));
    }

    #[test]
    fn screenshot_rejects_window_and_live_only_modes() {
        for items in [
            vec!["--window", "--screenshot", "shot.png"],
            vec!["--screenshot", "shot.png", "--model-scene", "scene.json"],
            vec!["--screenshot", "shot.png", "--race"],
            vec!["--screenshot", "shot.png", "--snapshot", "a.json"],
        ] {
            assert!(
                matches!(parse_args(&items), Err(CliError::Conflict(_))),
                "{items:?} must be rejected"
            );
        }
        // Без --screenshot эти флаги остаются оконными.
        assert!(matches!(
            parse_args(&["--scene", "a.json"]),
            Err(CliError::Conflict(_))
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
