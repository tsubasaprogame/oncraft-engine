//! Окно Rust-клиента: winit + поверхность wgpu.
//!
//! ## Что здесь есть
//!
//! Создание окна и поверхности, кадровый цикл из [`NativeSession`],
//! переподключение к мосту, раскладка winit-событий в [`Key`] и передача
//! готового [`PresentationModel`] в рендерер. Игровых правил нет: намерения
//! проверяет `client-core`, авторитетное состояние приходит от моста.
//!
//! ## Почему нет `unsafe` и ручного EventLoop
//!
//! winit 0.30 требует `ApplicationHandler`; мы держим всё состояние окна
//! в одном `WindowApp`, а рендерер создаём в `resumed`, когда window handle
//! уже валиден. Пока соединения нет, рисуется пустая сцена, а не последний
//! устаревший снапшот: молча показывать старые корабли нельзя.
//!
//! ## GPU на хосте
//!
//! По правилу проекта после сбоя `dxgmms2.sys` создание D3D12 device на
//! хосте запрещено. Этот модуль компилируется и тестируется на CPU; живой
//! запуск — только в Windows Sandbox с `<VGpu>Disable</VGpu>` и
//! `--adapter warp`.

use std::collections::BTreeMap;
use std::path::{Path, PathBuf};
use std::sync::mpsc::Receiver;
use std::sync::Arc;
use std::time::{Duration, Instant};

use glam::{Mat4, Vec2, Vec3};
use oncraft_client_core::{
    hover_target_at, menu_items, AudioCommand, AudioScene, BackendCapabilities, CameraFrame,
    ContextMenuView, FloatingOrigin, HudMotionState, OrbitCamera, ParticleLod,
    ParticlePresetLibrary, PresentationModel, Screen, SnapshotState, SpaceScene, ViewDescription,
    WorldPosition, CAMERA_FOV_Y, MAP_TO_WORLD,
};
use oncraft_wgpu_renderer::ui_kit::{push_line, push_rect};
use oncraft_wgpu_renderer::{
    backend_name, build_overlay, hit_test, is_surface_recoverable, AdapterChoice, BackendSelection,
    FrameOptions, GlyphAtlas, HitRegion, ModelInstanceFrame, NativeBackend, OverlayAction,
    OverlayFrame, OverlayImage, OverlayTarget, RenderError, RendererOptions, WgpuRenderer,
};
use winit::application::ApplicationHandler;
use winit::dpi::{LogicalSize, PhysicalSize};
use winit::event::{
    DeviceEvent, DeviceId, ElementState, MouseButton, MouseScrollDelta, WindowEvent,
};
use winit::event_loop::{ActiveEventLoop, ControlFlow, DeviceEvents, EventLoop};
use winit::keyboard::{KeyCode, PhysicalKey};
use winit::window::{CursorGrabMode, Window, WindowId};

use crate::audio::{AudioOptions, AudioStatus, NativeAudioEngine};
use crate::benchmark::{
    write_report, BenchmarkMetadata, BenchmarkOptions, BenchmarkRecorder, BenchmarkSnapshot,
    FrameCounts,
};
use crate::bridge::{BridgeClient, BridgeSummary, NativeSession, SendError, CONNECT_TIMEOUT};
use crate::cli::{AdapterPreference, Args, ClipSpec, ModelCameraMode, ProtocolMode};
use crate::debug_ui::{
    is_toggle_event, ConnectionInfo, DebugUi, RendererInfo, SnapshotInfo, DEBUG_TOGGLE_KEY,
};
use crate::gamepad::GamepadAdapter;
use crate::input::{
    actions_for_click, actions_for_key, choose_context_item, pending_assignments, Click, FpsInput,
    FpsKeyState, InputState, IronYardAction, IronYardKeyState, Key, PointerButton, RaceInput,
    RpgInput, RpgKeyState,
};
use crate::input_map::{key_code_name, physical_key_name, InputMapCommand, InputMapStore};
use crate::input_router::{
    key_owner, route_primary_press, route_wheel, InputLayer, InputRouter, KeyOwner, OverlayState,
    PrimaryHit, RightMove, RightPress, RightRelease,
};
use crate::iron_yard::IronYardRuntime;
use crate::model_animation::{AnimationPlayback, ModelAnimation};
use crate::model_scene::{
    animated_snapshot_instances_frame_with_state_machines, attachment_frame,
    attachment_frame_with_sample, merge_skinned_frames, without_skinned_instances,
    LoadedBoneAttachment, LoadedModelScene, LoadedNamedModel, ModelSceneBounds,
};
use crate::pick::{closest, project_point, screen_ray, Aabb, Ray};
use crate::render_loop::{
    fps_viewmodel_draws, frame_for, model_instance_world_model, particle_frame_for, pbr_frame_for,
    rpg_viewmodel_draws, scene_camera_eye_world, scene_camera_frame_for, skinned_frame_for,
    snapshot_model_instances_for, ParticleAttachmentContext,
};
use crate::scene_edit;
use crate::state_machine::StateMachine;
use crate::ui::{
    build_overlay_with_state as build_ui_overlay_with_state, text_input_click_index, UiAssets,
    UiClickResult, UiData, UiDocument, UiFrameOptions, UiInteractionState, UiOverlay,
    UiPointerState, SELECTION_EDIT_SCREEN, SELECTION_SCREEN,
};
use crate::ui_control::{
    resolve_action, ActionExpectation, ActionSource, ClientState, ControlAction, ControlError,
    ControlListing, ControlRequest, OverlaySnapshot, UiControlOptions, UiControlServer,
    MAX_PENDING_REQUESTS,
};

/// User event used only to wake the winit loop after a UI-control request.
#[derive(Debug, Clone, Copy)]
struct ControlWake;

/// Receiver and listener for the opt-in UI-control endpoint.
struct ControlLink {
    requests: Receiver<ControlRequest>,
    _server: UiControlServer,
}

/// Пауза перед повторным подключением.
const RECONNECT_DELAY: Duration = Duration::from_millis(500);
/// Верхняя граница интервала кадра. Vsync всё равно ограничит презентацию,
/// но таймер не даёт циклу крутиться без сна при скрытом окне.
const FRAME_INTERVAL: Duration = Duration::from_millis(16);
/// Vehicle-input heartbeat: 15 Hz keeps input alive without flooding the command queue.
const RACE_HEARTBEAT: Duration = Duration::from_millis(66);

/// Параметры окна и рендерера.
#[derive(Debug, Clone, PartialEq)]
pub struct WindowOptions {
    pub width: u32,
    pub height: u32,
    pub renderer: RendererOptions,
    /// Звук: включён, каталог файлов, `--no-audio`.
    pub audio: AudioOptions,
    /// Закрыть окно через N секунд. Нужно автоматической приёмке в песочнице;
    /// в ручном запуске остаётся `None`.
    pub exit_after: Option<Duration>,
    /// Снапшот для bridge-free демо: проверяет все пайплайны и шейдеры без
    /// Kotlin-моста и сети.
    pub demo: Option<SnapshotState>,
    /// Imported glTF scene rendered without a bridge. GPU upload happens once,
    /// after the surface renderer is created.
    pub model_scene: Option<LoadedModelScene>,
    /// Named model assets for snapshot `modelInstances`. Each is uploaded once
    /// and cached by id when the surface renderer is created.
    pub models: Vec<LoadedNamedModel>,
    /// Startup clip overrides for the model scene and named models.
    pub clips: Vec<ClipSpec>,
    /// Startup state machine for `--model-scene`, compiled against its clips.
    pub scene_state_machine: Option<StateMachine>,
    /// Startup state machines per named `--model` id, compiled against clips.
    pub state_machines: BTreeMap<String, StateMachine>,
    /// `--attach` bone attachments for the model scene.
    pub attachments: Vec<LoadedBoneAttachment>,
    /// Presets loaded from `--particle-presets` for snapshot `particleEmitters`.
    pub particle_presets: ParticlePresetLibrary,
    /// Optional external UI document rendered by the native overlay. `None`
    /// uses the built-in selection screen.
    pub ui_document: Option<UiDocument>,
    /// Screen id inside `ui_document`; validated against the document.
    pub ui_screen: Option<String>,
    /// RGBA8 images referenced by the UI document.
    pub ui_images: Vec<OverlayImage>,
    /// Save target for the play-in-editor; `None` derives a path next to the
    /// source scene.
    pub scene_export: Option<std::path::PathBuf>,
    /// Framing preset for `model_scene`.
    pub model_camera: ModelCameraMode,
    /// Race demo input layout: W/S throttle, A/D steer, Space handbrake, R reset.
    pub race: bool,
    /// Draw the built-in space HUD overlay (`PresentationModel`). Race mode
    /// turns it off; explicit `--ui-document` overlays are independent.
    pub hud: bool,
    /// Per-frame renderer options (FXAA is on by default in the window).
    pub frame_options: FrameOptions,
    /// Network render input layout: the same vehicle keys, but for any entity/camera snapshot
    /// served by the network demo. Never assumes race-only snapshot fields.
    pub net_input: bool,
    /// First-person input layout: WASD, mouse look, jump, fire, reload, reset.
    pub fps: bool,
    /// First-person RPG input layout: WASD, mouse look, jump, sprint,
    /// LMB sword, RMB/Q spell, E interact, R reset.
    pub rpg: bool,
    /// IRON YARD input layout: held keys plus contextual UI actions over
    /// `SET_IRON_YARD_INPUT`; shows the IRON YARD HUD only.
    pub iron_yard: bool,
    /// Top-down orthographic map camera (pan/zoom).
    pub map2d: bool,
    /// Начальные параметры камеры для сравнимых с эталоном кадров.
    pub camera_yaw: Option<f32>,
    pub camera_distance: Option<f32>,
    /// Не показывать окно (автоматический smoke).
    pub hidden: bool,
    /// Opt-in egui inspector window.
    pub debug_ui: bool,
    /// Explicit action/binding JSON. `None` uses `config/input-map.json` when
    /// it exists, otherwise the embedded defaults.
    pub input_map: Option<std::path::PathBuf>,
    /// Замер кадров и общий отчёт бенчмарка v1.
    pub benchmark: Option<BenchmarkOptions>,
    /// Render transport: JSON Lines, binary schema v2 or auto.
    pub protocol: ProtocolMode,
    /// Opt-in loopback UI-control endpoint for agents and tests.
    pub ui_control: Option<UiControlOptions>,
}

impl Default for WindowOptions {
    fn default() -> Self {
        Self {
            width: 1280,
            height: 720,
            renderer: RendererOptions::default(),
            audio: AudioOptions::default(),
            exit_after: None,
            demo: None,
            model_scene: None,
            models: Vec::new(),
            clips: Vec::new(),
            scene_state_machine: None,
            state_machines: BTreeMap::new(),
            attachments: Vec::new(),
            particle_presets: ParticlePresetLibrary::new(),
            ui_document: None,
            ui_screen: None,
            ui_images: Vec::new(),
            scene_export: None,
            model_camera: ModelCameraMode::Orbit,
            race: false,
            hud: true,
            frame_options: FrameOptions::FXAA,
            net_input: false,
            fps: false,
            rpg: false,
            iron_yard: false,
            map2d: false,
            camera_yaw: None,
            camera_distance: None,
            hidden: false,
            debug_ui: false,
            input_map: None,
            benchmark: None,
            protocol: ProtocolMode::Json,
            ui_control: None,
        }
    }
}

/// Итог запуска окна для журнала приёмки.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct WindowSummary {
    pub backend: String,
    pub adapter: String,
    pub audio: AudioStatus,
    pub frames: u64,
    pub received: u64,
    pub connections: u64,
    pub demo: bool,
    pub model_scene: bool,
    pub benchmark_report: Option<String>,
    pub last_error: Option<String>,
}

/// Почему окно не запустилось или закрылось с ошибкой.
#[derive(Debug)]
pub enum WindowError {
    EventLoop(String),
    Window(String),
    Render(RenderError),
    Demo(String),
    ModelScene(String),
    UiDocument(String),
    Benchmark(String),
    Control(String),
    ParticlePresets(String),
}

impl std::fmt::Display for WindowError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::EventLoop(detail) => write!(f, "event loop failed: {detail}"),
            Self::Window(detail) => write!(f, "window creation failed: {detail}"),
            Self::Render(error) => write!(f, "renderer failed: {error}"),
            Self::Demo(detail) => write!(f, "demo scene failed: {detail}"),
            Self::ModelScene(detail) => write!(f, "model scene failed: {detail}"),
            Self::UiDocument(detail) => write!(f, "ui document failed: {detail}"),
            Self::Benchmark(detail) => write!(f, "benchmark failed: {detail}"),
            Self::Control(detail) => write!(f, "ui-control failed: {detail}"),
            Self::ParticlePresets(detail) => write!(f, "particle presets failed: {detail}"),
        }
    }
}

impl std::error::Error for WindowError {}

impl From<RenderError> for WindowError {
    fn from(error: RenderError) -> Self {
        Self::Render(error)
    }
}

/// Открыть окно и подключиться к мосту.
///
/// Возвращается только после закрытия окна (или `exit_after`). Ошибка
/// создания окна/рендерера возвращается сразу, а не теряется в event loop.
pub fn run(options: WindowOptions, host: String, port: u16) -> Result<WindowSummary, WindowError> {
    let event_loop = EventLoop::<ControlWake>::with_user_event()
        .build()
        .map_err(|error| WindowError::EventLoop(error.to_string()))?;
    event_loop.set_control_flow(ControlFlow::WaitUntil(Instant::now() + FRAME_INTERVAL));
    let control = match options.ui_control.clone() {
        Some(control_options) => {
            control_options
                .validate()
                .map_err(|error| WindowError::Control(error.to_string()))?;
            let proxy = event_loop.create_proxy();
            let (sender, requests) = std::sync::mpsc::sync_channel(MAX_PENDING_REQUESTS);
            let wake = Arc::new(move || proxy.send_event(ControlWake).is_ok());
            let server = UiControlServer::spawn(control_options, sender, wake)
                .map_err(|error| WindowError::Control(error.to_string()))?;
            println!(
                "ui-control: 127.0.0.1:{} protocol 1 (token required)",
                server.port()
            );
            Some(ControlLink {
                requests,
                _server: server,
            })
        }
        None => None,
    };
    let mut app = WindowApp::new(options, host, port, control);
    print_audio_status(app.audio.status());
    let run_result = event_loop.run_app(&mut app);
    if let Some(error) = app.startup_error.take() {
        return Err(error);
    }
    run_result.map_err(|error| WindowError::EventLoop(error.to_string()))?;

    let (backend, adapter) = app
        .renderer
        .as_ref()
        .map(|renderer| {
            let choice = renderer.adapter_choice();
            (
                backend_name(choice.backend).to_string(),
                choice.name.clone(),
            )
        })
        .unwrap_or_else(|| ("none".to_string(), "none".to_string()));
    Ok(WindowSummary {
        backend,
        adapter,
        audio: app.audio.status().clone(),
        frames: app.frames,
        received: app.session.received(),
        connections: app.session.generation(),
        demo: app.demo.is_some(),
        model_scene: app.options.model_scene.is_some(),
        benchmark_report: app
            .benchmark_written
            .as_ref()
            .map(|path| path.display().to_string()),
        last_error: app.last_error,
    })
}

fn os_name() -> String {
    if cfg!(windows) {
        "Windows".to_string()
    } else {
        std::env::consts::OS.to_string()
    }
}

fn print_audio_status(status: &AudioStatus) {
    if status.ready {
        println!(
            "audio: {} ({})",
            status.detail,
            status
                .directory
                .as_ref()
                .map(|path| path.display().to_string())
                .unwrap_or_else(|| "no directory".to_string())
        );
    } else {
        eprintln!("audio: null — {}", status.detail);
    }
}

/// Запустить окно по разобранным аргументам CLI.
pub fn run_from_args(args: &Args) -> Result<WindowSummary, WindowError> {
    let demo = if args.demo {
        Some(load_demo_state(args.scene.as_deref())?)
    } else {
        None
    };
    if let Some(state) = &demo {
        println!(
            "demo: ships={} bodies={} location={:?}",
            state.snapshot.ships.len(),
            state.snapshot.bodies.len(),
            state.snapshot.location.kind
        );
    }
    let mut model_scene = match &args.model_scene {
        Some(path) => {
            let loaded = crate::model_scene::load_model_scene_with_options(
                path,
                crate::model_scene::SceneLoadOptions {
                    verify_base_hash: !args.ignore_scene_hash,
                },
            )
            .map_err(|error| WindowError::ModelScene(error.to_string()))?;
            for warning in &loaded.warnings {
                eprintln!("warning: {warning}");
            }
            Some(loaded)
        }
        None => None,
    };
    let mut models = crate::model_scene::load_named_models(&args.models)
        .map_err(|error| WindowError::ModelScene(error.to_string()))?;
    let mut attachments = crate::model_scene::load_bone_attachments(
        &args.attachments,
        model_scene
            .as_ref()
            .and_then(|loaded| loaded.animation.as_ref()),
    )
    .map_err(|error| WindowError::ModelScene(error.to_string()))?;
    if let Some(path) = args.material_overrides.as_ref() {
        let overrides = crate::material_overrides::load_material_overrides(path)
            .map_err(|error| WindowError::ModelScene(error.to_string()))?;
        let report = overrides
            .apply_many(model_scene.as_mut(), &mut models, &mut attachments)
            .map_err(|error| WindowError::ModelScene(error.to_string()))?;
        println!(
            "material-overrides: path={} materials={} objects={} draw_materials={}",
            path.display(),
            report.materials,
            report.objects,
            report.draw_materials
        );
    }
    if let Some(path) = args.shader_material.as_ref() {
        let doc = crate::shader_materials::load_shader_material(path)
            .map_err(|error| WindowError::ModelScene(error.to_string()))?;
        let blend = match doc.blend {
            crate::shader_materials::ShaderMaterialBlend::Opaque => {
                oncraft_wgpu_renderer::shader_material::CustomShaderBlend::Opaque
            }
            crate::shader_materials::ShaderMaterialBlend::Alpha => {
                oncraft_wgpu_renderer::shader_material::CustomShaderBlend::Alpha
            }
            crate::shader_materials::ShaderMaterialBlend::Additive => {
                oncraft_wgpu_renderer::shader_material::CustomShaderBlend::Additive
            }
        };
        let cull = match doc.cull {
            crate::shader_materials::ShaderMaterialCull::Back => {
                oncraft_wgpu_renderer::shader_material::CustomShaderCull::Back
            }
            crate::shader_materials::ShaderMaterialCull::Front => {
                oncraft_wgpu_renderer::shader_material::CustomShaderCull::Front
            }
            crate::shader_materials::ShaderMaterialCull::None => {
                oncraft_wgpu_renderer::shader_material::CustomShaderCull::None
            }
        };
        let abi = match doc.abi {
            crate::shader_materials::ShaderMaterialAbi::Model => {
                oncraft_wgpu_renderer::shader_material::ShaderMaterialAbi::ModelScene
            }
            crate::shader_materials::ShaderMaterialAbi::Skinned => {
                oncraft_wgpu_renderer::shader_material::ShaderMaterialAbi::Skinned
            }
        };
        let velocity = match doc.velocity {
            crate::shader_materials::ShaderMaterialVelocity::Off => {
                oncraft_wgpu_renderer::shader_material::CustomShaderVelocity::Disabled
            }
            crate::shader_materials::ShaderMaterialVelocity::Standard => {
                oncraft_wgpu_renderer::shader_material::CustomShaderVelocity::StandardSkinned
            }
        };
        let spec = std::sync::Arc::new(
            oncraft_wgpu_renderer::shader_material::CustomShaderSpec::new_with_abi(
                doc.name.clone(),
                doc.wgsl.clone(),
                doc.parameters_uniform(),
                blend,
                cull,
                abi,
            )
            .map_err(|error| WindowError::ModelScene(error.to_string()))?
            .try_with_velocity(velocity)
            .map_err(|error| WindowError::ModelScene(error.to_string()))?,
        );
        let mut applied = 0usize;
        if let Some(scene) = model_scene.as_mut() {
            for material in &mut scene.scene.materials {
                material.custom_shader = Some(spec.clone());
                applied += 1;
            }
        }
        for model in &mut models {
            for material in &mut model.loaded.scene.materials {
                material.custom_shader = Some(spec.clone());
                applied += 1;
            }
        }
        for attachment in &mut attachments {
            for material in &mut attachment.model.loaded.scene.materials {
                material.custom_shader = Some(spec.clone());
                applied += 1;
            }
        }
        println!(
            "shader-material-applied: name={} materials={} path={}",
            doc.name,
            applied,
            path.display()
        );
    }
    let particle_presets = match &args.particle_presets {
        Some(path) => {
            let presets = crate::particle_presets::load_particle_presets(path)
                .map_err(|error| WindowError::ParticlePresets(error.to_string()))?;
            println!(
                "particle-presets: path={} presets={} ids={}",
                path.display(),
                presets.len(),
                presets.ids().collect::<Vec<_>>().join(",")
            );
            presets
        }
        None => ParticlePresetLibrary::new(),
    };
    let ui_document = match &args.ui_document {
        Some(path) => Some(
            UiDocument::load(path).map_err(|error| WindowError::UiDocument(error.to_string()))?,
        ),
        None => None,
    };
    if let (Some(document), Some(screen)) = (&ui_document, &args.ui_screen) {
        if document.screen(screen).is_none() {
            return Err(WindowError::UiDocument(format!(
                "screen '{screen}' is not present; available screens: {}",
                document
                    .screens
                    .iter()
                    .map(|screen| screen.id.as_str())
                    .collect::<Vec<_>>()
                    .join(", ")
            )));
        }
        println!(
            "ui-document: path={} screens={} screen={screen}",
            args.ui_document
                .as_ref()
                .map(|path| path.display().to_string())
                .unwrap_or_default(),
            document.screens.len()
        );
    } else if let Some(document) = &ui_document {
        println!(
            "ui-document: path={} screens={} screen={}",
            args.ui_document
                .as_ref()
                .map(|path| path.display().to_string())
                .unwrap_or_default(),
            document.screens.len(),
            document
                .default_screen_id(None)
                .unwrap_or_else(|| "<none>".to_string())
        );
    }
    let ui_images = match (&ui_document, &args.ui_document) {
        (Some(document), Some(path)) => {
            let base = path.parent().unwrap_or_else(|| std::path::Path::new("."));
            UiAssets::load(document, base)
                .map_err(|error| WindowError::UiDocument(error.to_string()))?
                .images
        }
        _ => Vec::new(),
    };
    validate_startup_clips(model_scene.as_ref(), &models, &args.clips)?;
    let scene_state_machine = match args
        .state_machines
        .iter()
        .find(|spec| spec.target.is_none())
    {
        Some(spec) => Some(load_startup_state_machine(
            &spec.path,
            model_scene
                .as_ref()
                .and_then(|loaded| loaded.animation.as_ref()),
            "--model-scene",
        )?),
        None => None,
    };
    let mut state_machines = BTreeMap::new();
    for spec in &args.state_machines {
        let Some(id) = spec.target.as_deref() else {
            continue;
        };
        let model = models.iter().find(|model| model.id == id).ok_or_else(|| {
            WindowError::ModelScene(format!("--model-state-machine: unknown model id '{id}'"))
        })?;
        let machine = load_startup_state_machine(
            &spec.path,
            model.loaded.animation.as_ref(),
            &format!("model '{id}'"),
        )?;
        state_machines.insert(id.to_string(), machine);
    }
    for model in &models {
        println!(
            "model-asset: id={} path={} source={} draws={} meshes={} materials={} textures={} animated_draws={} clips={}",
            model.id,
            model.loaded.path.display(),
            model.loaded.source.as_str(),
            model.loaded.summary.draws,
            model.loaded.summary.primitives,
            model.loaded.summary.materials,
            model.loaded.summary.textures,
            model.loaded.summary.animated_draws,
            model.loaded.summary.animation_clips
        );
        if let Some(animation) = &model.loaded.animation {
            for (index, clip) in animation.clips().iter().enumerate() {
                println!(
                    "  clip {index}: name={} duration={:.3}s",
                    clip.name, clip.duration
                );
            }
        }
    }
    for attachment in &attachments {
        println!(
            "attachment: bone={} model={} path={} draws={} meshes={}",
            attachment.bone,
            attachment.model.id,
            attachment.model.loaded.path.display(),
            attachment.model.loaded.summary.draws,
            attachment.model.loaded.summary.primitives
        );
    }
    let force_fallback_adapter = args.adapter == AdapterPreference::Warp
        || std::env::var("ONCRAFT_FORCE_WARP").is_ok_and(|value| value == "1");
    let benchmark_scene = args.benchmark_scene.clone().unwrap_or_else(|| {
        args.scene
            .as_ref()
            .and_then(|path| path.file_stem())
            .map(|stem| stem.to_string_lossy().into_owned())
            .unwrap_or_else(|| {
                if args.demo {
                    "demo".to_string()
                } else {
                    "live-bridge".to_string()
                }
            })
    });
    let benchmark = args
        .benchmark_seconds
        .zip(args.benchmark_report.clone())
        .map(|(seconds, report)| BenchmarkOptions {
            report,
            scene: benchmark_scene,
            seed: args.benchmark_seed.unwrap_or(0),
            warmup: Duration::from_secs(args.benchmark_warmup_seconds.unwrap_or(0)),
            duration: Duration::from_secs(seconds),
        });
    let options = WindowOptions {
        width: args.width,
        height: args.height,
        renderer: RendererOptions {
            requested_backend: args.backend,
            vsync: args.vsync,
            force_fallback_adapter,
            model_dir: oncraft_wgpu_renderer::default_models_dir(),
            sky_dir: oncraft_wgpu_renderer::default_layered_sky_dir(),
            sky_mode: args.effective_sky_mode(),
            ..RendererOptions::default()
        },
        audio: AudioOptions {
            enabled: args.audio,
            directory: args.audio_dir.clone(),
        },
        exit_after: args.connect_seconds.map(Duration::from_secs),
        demo,
        model_scene,
        models,
        clips: args.clips.clone(),
        scene_state_machine,
        state_machines,
        attachments,
        particle_presets,
        ui_document,
        ui_screen: args.ui_screen.clone(),
        ui_images,
        ui_control: args
            .ui_control
            .then(|| crate::ui_control::UiControlOptions {
                port: args
                    .ui_control_port
                    .unwrap_or(crate::ui_control::DEFAULT_PORT),
                token: args.ui_control_token.clone().unwrap_or_default(),
            }),
        scene_export: args.export_scene.clone(),
        model_camera: args.model_camera,
        race: args.race,
        hud: args.hud_enabled(),
        frame_options: args.frame_options(),
        net_input: args.net_input,
        fps: args.fps,
        rpg: args.rpg,
        iron_yard: args.iron_yard,
        map2d: args.map2d,
        camera_yaw: args.camera_yaw,
        camera_distance: args.camera_distance,
        hidden: args.hidden,
        debug_ui: args.debug_ui,
        input_map: args.input_map.clone(),
        benchmark,
        protocol: args.protocol,
    };
    run(options, args.host.clone(), args.port)
}

/// Встроенная сцена для `--demo`: Земля, станция, луна и корабль игрока.
const DEMO_SCENE: &str = include_str!("../../../fixtures/demo-scene-v1.json");

/// Orbit camera for a bridge-free imported scene.
///
/// The live space camera clamps its distance to 10..=250 world units, which is
/// right for ships but hides millimetre-scale CAD parts. This camera keeps an
/// explicit distance and near/far derived from the scene bounds, and the window
/// hands it to the renderer as a `CameraFrame`; the space clamp never applies.
/// Right-drag orbits in yaw and pitch, middle-drag pans, `F` focuses the
/// selected draw and `Home` restores the initial framing.
#[derive(Debug, Clone, Copy, PartialEq)]
struct ModelSceneCamera {
    target: Vec3,
    distance: f32,
    radius: f32,
    yaw: f32,
    pitch: f32,
    home: ModelSceneHome,
}

#[derive(Debug, Clone, Copy, PartialEq)]
struct ModelSceneHome {
    target: Vec3,
    distance: f32,
    radius: f32,
    yaw: f32,
    pitch: f32,
}

/// Default 3/4 elevation: the historical `(sin yaw, 0.7, cos yaw)` direction
/// normalised, kept as an angle so vertical orbit and pan have a stable basis.
const MODEL_ORBIT_PITCH: f32 = 0.610_726;
/// Keep the camera away from the pole where the up vector becomes unstable.
const MODEL_PITCH_LIMIT: f32 = 1.45;
/// Radians of yaw/pitch per cursor pixel.
const MODEL_ORBIT_SENSITIVITY: f32 = 0.01;

impl ModelSceneCamera {
    fn fit(
        bounds: ModelSceneBounds,
        user_distance: Option<f32>,
        mode: ModelCameraMode,
        user_yaw: Option<f32>,
    ) -> Self {
        let radius = bounds.radius().max(1.0e-4);
        let distance = Self::fit_distance(radius, user_distance);
        let (default_yaw, pitch) = match mode {
            ModelCameraMode::Orbit => (0.65, MODEL_ORBIT_PITCH),
            ModelCameraMode::Front => (0.0, 0.0),
        };
        let yaw = user_yaw
            .filter(|yaw| yaw.is_finite())
            .unwrap_or(default_yaw);
        let target = Vec3::from_array(bounds.center());
        Self {
            target,
            distance,
            radius,
            yaw,
            pitch,
            home: ModelSceneHome {
                target,
                distance,
                radius,
                yaw,
                pitch,
            },
        }
    }

    fn fit_distance(radius: f32, user_distance: Option<f32>) -> f32 {
        let fit = radius / (CAMERA_FOV_Y * 0.5).tan() * 1.35;
        let min_distance = (radius * 0.02).max(1.0e-4);
        let max_distance = (radius * 200.0).max(1.0);
        user_distance
            .filter(|distance| distance.is_finite() && *distance > 0.0)
            .unwrap_or(fit)
            .clamp(min_distance, max_distance)
    }

    /// Unit vector from the target toward the eye.
    fn eye_direction(&self) -> Vec3 {
        let horizontal = self.pitch.cos();
        Vec3::new(
            self.yaw.sin() * horizontal,
            self.pitch.sin(),
            self.yaw.cos() * horizontal,
        )
    }

    /// Camera-right and camera-up in world space, derived from the same
    /// direction the frame uses.
    fn basis(&self) -> (Vec3, Vec3) {
        let forward = -self.eye_direction();
        let right = forward.cross(Vec3::Y).try_normalize().unwrap_or(Vec3::X);
        let up = right.cross(forward).try_normalize().unwrap_or(Vec3::Y);
        (right, up)
    }

    /// Camera-relative frame for the current orbit and window size.
    fn frame(&self, width: u32, height: u32) -> Option<CameraFrame> {
        if width == 0 || height == 0 {
            return None;
        }
        let eye = self.target + self.eye_direction() * self.distance;
        let near = (self.radius * 0.01).clamp(1.0e-5, 1.0);
        let far = (self.distance + self.radius * 8.0).max(near * 10.0);
        CameraFrame::from_look_at(
            eye,
            self.target,
            CAMERA_FOV_Y,
            near,
            far,
            width as f32,
            height as f32,
        )
        .ok()
    }

    /// Wheel zoom, clamped by scene size instead of the space camera range.
    fn zoom(&mut self, lines: f32) {
        if !lines.is_finite() || lines == 0.0 {
            return;
        }
        let factor = (1.0 - lines * 0.1).clamp(0.1, 10.0);
        let min_distance = (self.radius * 0.02).max(1.0e-4);
        let max_distance = (self.radius * 200.0).max(1.0);
        self.distance = (self.distance * factor).clamp(min_distance, max_distance);
    }

    /// Right-drag orbit. Pixel deltas keep the same feel as the space camera.
    fn rotate(&mut self, dx: f32, dy: f32) {
        if !dx.is_finite() || !dy.is_finite() {
            return;
        }
        self.yaw = (self.yaw + dx * MODEL_ORBIT_SENSITIVITY).rem_euclid(std::f32::consts::TAU);
        self.pitch = (self.pitch - dy * MODEL_ORBIT_SENSITIVITY)
            .clamp(-MODEL_PITCH_LIMIT, MODEL_PITCH_LIMIT);
    }

    /// Middle-drag pan. The target moves opposite to the cursor so the content
    /// follows the drag; the scale matches the projected size at the target.
    fn pan(&mut self, dx: f32, dy: f32, width: u32, height: u32) {
        if !dx.is_finite() || !dy.is_finite() || width == 0 || height == 0 {
            return;
        }
        let (right, up) = self.basis();
        let world_per_pixel = 2.0 * self.distance * (CAMERA_FOV_Y * 0.5).tan() / height as f32;
        self.target -= right * dx * world_per_pixel;
        self.target += up * dy * world_per_pixel;
        if !self.target.is_finite() {
            self.target = self.home.target;
        }
    }

    /// Frame a selected draw and keep its radius for near/far and zoom limits.
    fn focus(&mut self, center: Vec3, radius: f32) {
        if !center.is_finite() || !radius.is_finite() || radius <= 0.0 {
            return;
        }
        self.target = center;
        self.radius = radius;
        self.distance = Self::fit_distance(radius, None);
    }

    /// Restore the startup target, distance, radius and orientation.
    fn reset(&mut self) {
        self.target = self.home.target;
        self.distance = self.home.distance;
        self.radius = self.home.radius;
        self.yaw = self.home.yaw;
        self.pitch = self.home.pitch;
    }
}

/// One selected object. Scene draws are static and indexed by `scene.draws`;
/// model instances are looked up again each frame because they can move.
#[derive(Debug, Clone, PartialEq)]
enum Selection {
    SceneDraw { index: usize },
    ModelInstance { id: String, model_id: String },
}

/// Pickable static draw with a world-space AABB.
#[derive(Debug, Clone, Copy, PartialEq)]
struct ScenePickDraw {
    index: usize,
    aabb: Aabb,
}

/// Editable transforms for the bridge-free `--model-scene`.
///
/// `original` is aligned with the full scene draw list (selection indices).
/// `render_index` mirrors the draw removal in
/// [`LoadedModelScene::playback_scene`]: it maps a full draw to the compacted
/// static draw uploaded to the renderer, or `None` when a skinned draw is owned
/// by the animation runtime.
#[derive(Debug, Clone, PartialEq)]
struct SceneEditState {
    original: Vec<Mat4>,
    render_index: Vec<Option<usize>>,
}

impl SceneEditState {
    fn from_loaded(loaded: &LoadedModelScene) -> Self {
        let skinned = if loaded.animation.is_some() {
            loaded
                .skinned_draws
                .iter()
                .copied()
                .collect::<std::collections::BTreeSet<_>>()
        } else {
            std::collections::BTreeSet::new()
        };
        let mut next_render = 0usize;
        let render_index = loaded
            .scene
            .draws
            .iter()
            .enumerate()
            .map(|(index, _)| {
                if skinned.contains(&index) {
                    None
                } else {
                    let render = next_render;
                    next_render += 1;
                    Some(render)
                }
            })
            .collect();
        Self {
            original: loaded.scene.draws.iter().map(|draw| draw.model).collect(),
            render_index,
        }
    }
}

/// World axes and colours used by both the gizmo line and its hit test.
const GIZMO_AXES: [(Vec3, [f32; 4]); 3] = [
    (Vec3::X, [0.95, 0.25, 0.25, 0.95]),
    (Vec3::Y, [0.30, 0.90, 0.35, 0.95]),
    (Vec3::Z, [0.30, 0.55, 1.00, 0.95]),
];
const GIZMO_AXIS_HOT: [f32; 4] = [1.0, 0.92, 0.35, 1.0];
const GIZMO_HIT_RADIUS: f32 = 9.0;
const GIZMO_LINE_WIDTH: f32 = 3.0;
const GIZMO_RING_SEGMENTS: usize = 48;

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
enum GizmoMode {
    #[default]
    Translate,
    Rotate,
    Scale,
}

impl GizmoMode {
    fn as_str(self) -> &'static str {
        match self {
            Self::Translate => "translate",
            Self::Rotate => "rotate",
            Self::Scale => "scale",
        }
    }

    fn parse(value: &str) -> Option<Self> {
        match value.trim().to_ascii_lowercase().as_str() {
            "translate" | "move" => Some(Self::Translate),
            "rotate" => Some(Self::Rotate),
            "scale" => Some(Self::Scale),
            _ => None,
        }
    }

    fn next(self) -> Self {
        match self {
            Self::Translate => Self::Rotate,
            Self::Rotate => Self::Scale,
            Self::Scale => Self::Translate,
        }
    }
}

/// One active gizmo drag. Translate/scale store the ray/axis coordinate at
/// press; rotate stores the screen angle around the projected origin. Every
/// update is applied to the press-time matrix, so no error accumulates.
#[derive(Debug, Clone, Copy, PartialEq)]
struct GizmoDrag {
    mode: GizmoMode,
    full: usize,
    render: usize,
    axis: Vec3,
    origin: Vec3,
    start_model: Mat4,
    start_along: f32,
    start_angle: f32,
}

/// Screen-space distance from a point to a segment.
fn point_segment_distance(point: Vec2, from: Vec2, to: Vec2) -> f32 {
    let segment = to - from;
    let length_squared = segment.length_squared();
    if length_squared <= 1.0e-8 {
        return point.distance(from);
    }
    let t = ((point - from).dot(segment) / length_squared).clamp(0.0, 1.0);
    point.distance(from + segment * t)
}

/// World units covered by twelve pixels at the orbit target. This keeps a
/// keyboard nudge visible at every zoom level and tiny for millimetre parts.
fn nudge_step_for(distance: f32, height: u32) -> f32 {
    let height = height.max(1) as f32;
    let per_pixel = 2.0 * distance * (CAMERA_FOV_Y * 0.5).tan() / height;
    (per_pixel * 12.0).max(1.0e-6)
}

/// Intersect the cursor ray with a camera-facing plane through `origin` that
/// contains the drag axis, then return the coordinate along that axis. When
/// the axis points at the camera the plane is degenerate and the caller cannot
/// start a drag.
fn gizmo_axis_value(
    frame: &CameraFrame,
    origin: Vec3,
    axis: Vec3,
    cursor: (f32, f32),
    size: [u32; 2],
) -> Option<f32> {
    let width = size[0].max(1) as f32;
    let height = size[1].max(1) as f32;
    let ray = screen_ray(
        frame.view_proj,
        frame.eye,
        cursor.0,
        cursor.1,
        width,
        height,
    )?;
    let normal = frame.forward - axis * frame.forward.dot(axis);
    if normal.length_squared() < 1.0e-6 {
        return None;
    }
    let normal = normal.normalize();
    let denominator = ray.direction.dot(normal);
    if denominator.abs() < 1.0e-5 {
        return None;
    }
    let distance = (origin - ray.origin).dot(normal) / denominator;
    if !distance.is_finite() || distance <= 0.0 {
        return None;
    }
    let hit = ray.origin + ray.direction * distance;
    let along = (hit - origin).dot(axis);
    along.is_finite().then_some(along)
}

/// Rotate around a world axis through `origin`.
fn rotate_about(origin: Vec3, axis: Vec3, angle: f32) -> Mat4 {
    Mat4::from_translation(origin)
        * Mat4::from_axis_angle(axis, angle)
        * Mat4::from_translation(-origin)
}

/// Scale along one world axis around `origin`.
fn scale_about(origin: Vec3, axis: Vec3, factor: f32) -> Mat4 {
    let scale = Vec3::new(
        if axis.x.abs() > 0.5 { factor } else { 1.0 },
        if axis.y.abs() > 0.5 { factor } else { 1.0 },
        if axis.z.abs() > 0.5 { factor } else { 1.0 },
    );
    Mat4::from_translation(origin) * Mat4::from_scale(scale) * Mat4::from_translation(-origin)
}

/// Wrap an angle to `[-pi, pi]` so a drag across the seam does not jump.
fn wrap_angle(angle: f32) -> f32 {
    (angle + std::f32::consts::PI).rem_euclid(std::f32::consts::TAU) - std::f32::consts::PI
}

/// Screen angle increases clockwise, while a right-handed world rotation
/// appears counter-clockwise when its axis points toward the viewer. Flip the
/// sign for that case so the object follows the drag direction.
fn rotation_delta(axis: Vec3, forward: Vec3, start: f32, current: f32) -> f32 {
    let sign = if axis.dot(forward) <= 0.0 { -1.0 } else { 1.0 };
    wrap_angle(sign * (current - start))
}

/// Two perpendicular vectors spanning the plane normal to `axis`.
fn ring_basis(axis: Vec3) -> (Vec3, Vec3) {
    if axis.x.abs() > 0.5 {
        (Vec3::Y, Vec3::Z)
    } else if axis.y.abs() > 0.5 {
        (Vec3::Z, Vec3::X)
    } else {
        (Vec3::X, Vec3::Y)
    }
}

/// Points of one rotation ring, including the closing point.
fn ring_points(origin: Vec3, axis: Vec3, radius: f32) -> Vec<Vec3> {
    let (u, v) = ring_basis(axis);
    (0..=GIZMO_RING_SEGMENTS)
        .map(|index| {
            let angle = index as f32 / GIZMO_RING_SEGMENTS as f32 * std::f32::consts::TAU;
            origin + (u * angle.cos() + v * angle.sin()) * radius
        })
        .collect()
}

/// Build the screen-space gizmo from already-projected camera data. Kept free
/// of `WindowApp` so the line layout and hover colour are unit-testable.
fn build_gizmo_overlay(
    view_proj: Mat4,
    eye: Vec3,
    origin: Vec3,
    length: f32,
    hover: Option<usize>,
    size: [u32; 2],
    mode: GizmoMode,
) -> Option<OverlayFrame> {
    let width = size[0].max(1) as f32;
    let height = size[1].max(1) as f32;
    let origin_screen = project_point(view_proj, eye, origin, width, height)?;
    let mut frame = OverlayFrame::default();
    if mode == GizmoMode::Rotate {
        let radius = (length * 0.85).max(1.0e-5);
        for (index, (axis, color)) in GIZMO_AXES.iter().enumerate() {
            let color = if hover == Some(index) {
                GIZMO_AXIS_HOT
            } else {
                *color
            };
            let points = ring_points(origin, *axis, radius);
            for pair in points.windows(2) {
                let (Some(from), Some(to)) = (
                    project_point(view_proj, eye, pair[0], width, height),
                    project_point(view_proj, eye, pair[1], width, height),
                ) else {
                    continue;
                };
                push_line(
                    &mut frame,
                    width,
                    height,
                    [from.x, from.y],
                    [to.x, to.y],
                    2.0,
                    color,
                );
            }
        }
    } else {
        let handle = if mode == GizmoMode::Scale { 6.0 } else { 4.0 };
        for (index, (axis, color)) in GIZMO_AXES.iter().enumerate() {
            let Some(end) = project_point(view_proj, eye, origin + *axis * length, width, height)
            else {
                continue;
            };
            let color = if hover == Some(index) {
                GIZMO_AXIS_HOT
            } else {
                *color
            };
            push_line(
                &mut frame,
                width,
                height,
                [origin_screen.x, origin_screen.y],
                [end.x, end.y],
                GIZMO_LINE_WIDTH,
                color,
            );
            push_rect(
                &mut frame,
                width,
                height,
                [
                    end.x - handle,
                    end.y - handle,
                    end.x + handle,
                    end.y + handle,
                ],
                color,
            );
        }
    }
    push_rect(
        &mut frame,
        width,
        height,
        [
            origin_screen.x - 4.0,
            origin_screen.y - 4.0,
            origin_screen.x + 4.0,
            origin_screen.y + 4.0,
        ],
        [1.0, 1.0, 1.0, 1.0],
    );
    Some(frame)
}

#[derive(Debug, Clone, Default, PartialEq)]
struct ScenePickIndex {
    draws: Vec<ScenePickDraw>,
}

impl ScenePickIndex {
    fn from_loaded(loaded: &LoadedModelScene) -> Self {
        let draws = loaded
            .scene
            .draws
            .iter()
            .enumerate()
            .filter_map(|(index, draw)| {
                let mesh = loaded.scene.meshes.get(draw.mesh)?;
                let (min, max) = mesh.bounds();
                let aabb = Aabb::from_bounds(min, max)?.transformed(draw.model);
                Some(ScenePickDraw { index, aabb })
            })
            .collect();
        Self { draws }
    }
}

/// Values exposed to the UI document under `title`, `kind`, `line0..line5`
/// and `marker`-independent data keys.
struct SelectionData {
    title: String,
    kind: String,
    lines: Vec<String>,
    marker: Option<[f32; 4]>,
    /// Full draw origin for the transform panel.
    position: Option<Vec3>,
    /// One keyboard/panel nudge in scene units.
    nudge_step: Option<f32>,
    /// Last scene-edit save result.
    save_status: Option<String>,
    /// Where `Save scene` writes.
    export_path: Option<String>,
    /// Active gizmo mode (`translate`, `rotate`, `scale`).
    gizmo_mode: Option<&'static str>,
}

impl SelectionData {
    fn ui_data(&self) -> UiData {
        let mut data = UiData::new()
            .with("title", self.title.clone())
            .with("kind", self.kind.clone());
        for (index, line) in self.lines.iter().enumerate().take(6) {
            data.insert(format!("line{index}"), line.clone());
        }
        if let Some(position) = self.position {
            data.insert(
                "position",
                format!("{:.4}, {:.4}, {:.4}", position.x, position.y, position.z),
            );
        }
        if let Some(step) = self.nudge_step {
            data.insert("step", format!("{step:.6}"));
        }
        if let Some(status) = &self.save_status {
            data.insert("status", status.clone());
        }
        if let Some(export) = &self.export_path {
            data.insert("export", export.clone());
        }
        if let Some(mode) = self.gizmo_mode {
            data.insert("mode", mode);
        }
        data
    }
}

/// Model matrix for imported scene geometry under the frame's camera.
///
/// Imported geometry is authored in scene/world space at the origin. A
/// world-space view (the `--model-scene` orbit camera) needs identity; a
/// camera-relative view from a custom frame needs the same pre-translation
/// that snapshot-driven draws use.
fn imported_scene_model_matrix(view: &ViewDescription) -> Mat4 {
    let origin = view.render_origin;
    let mut model = Mat4::IDENTITY;
    if !origin.is_zero() {
        model = Mat4::from_translation(-Vec3::new(
            origin.x as f32,
            origin.y as f32,
            origin.z as f32,
        ));
    }
    match view.custom_frame {
        Some(frame) => frame.render_model(model),
        None => model,
    }
}

/// Startup clip selector for one target (`None` = `--model-scene`).
fn startup_clip<'a>(clips: &'a [ClipSpec], target: Option<&str>) -> Option<&'a str> {
    clips
        .iter()
        .find(|spec| spec.target.as_deref() == target)
        .map(|spec| spec.clip.as_str())
}

/// Resolve every `--model-clip` before any GPU work. A bad target, a scene
/// without skins or an unknown clip name is a startup error, not a silent
/// fallback to the first clip.
fn validate_startup_clips(
    model_scene: Option<&LoadedModelScene>,
    models: &[LoadedNamedModel],
    clips: &[ClipSpec],
) -> Result<(), WindowError> {
    for spec in clips {
        let (animation, context) = match spec.target.as_deref() {
            None => (
                model_scene.and_then(|loaded| loaded.animation.as_ref()),
                "--model-scene".to_string(),
            ),
            Some(id) => {
                let model = models.iter().find(|model| model.id == id).ok_or_else(|| {
                    WindowError::ModelScene(format!("--model-clip: unknown model id '{id}'"))
                })?;
                (model.loaded.animation.as_ref(), format!("model '{id}'"))
            }
        };
        let animation = animation.ok_or_else(|| {
            WindowError::ModelScene(format!("--model-clip: {context} has no skinned animation"))
        })?;
        AnimationPlayback::new(animation, Some(&spec.clip)).map_err(|error| {
            let available: Vec<&str> = animation
                .clips()
                .iter()
                .map(|clip| clip.name.as_str())
                .collect();
            WindowError::ModelScene(format!(
                "--model-clip: {context}: {error}; available clips: {}",
                if available.is_empty() {
                    "(none)".to_string()
                } else {
                    available.join(", ")
                }
            ))
        })?;
    }
    Ok(())
}

/// Load and validate a startup `--model-state-machine` document before any GPU
/// work. The document is compiled against the target model's clips.
fn load_startup_state_machine(
    path: &std::path::Path,
    animation: Option<&ModelAnimation>,
    target: &str,
) -> Result<StateMachine, WindowError> {
    let machine = StateMachine::load_file(path, animation).map_err(|error| {
        WindowError::ModelScene(format!("--model-state-machine: {target}: {error}"))
    })?;
    let state = machine.current_state();
    println!(
        "state-machine: target={target} path={} name={} initial={} states={} transitions={} parameters={} current={} clip={}",
        path.display(),
        machine.name(),
        machine.initial_state(),
        machine.states().len(),
        machine.transitions().len(),
        machine.parameters().declarations().len(),
        state.name,
        state.clip
    );
    Ok(machine)
}

/// Merge snapshot instances with attachment instances. Attachment ids are
/// generated from the registered `attach:N` name, so they never collide.
fn merge_model_instance_frames(
    base: Option<ModelInstanceFrame>,
    extra: Option<ModelInstanceFrame>,
) -> Option<ModelInstanceFrame> {
    match (base, extra) {
        (None, extra) => extra,
        (base, None) => base,
        (Some(mut base), Some(mut extra)) => {
            base.instances.append(&mut extra.instances);
            Some(base)
        }
    }
}

pub(crate) fn load_demo_state(
    path: Option<&std::path::Path>,
) -> Result<SnapshotState, WindowError> {
    let text = match path {
        Some(path) => std::fs::read_to_string(path)
            .map_err(|error| WindowError::Demo(format!("{}: {error}", path.display())))?,
        None => DEMO_SCENE.to_string(),
    };
    let line = text
        .lines()
        .find(|line| !line.trim().is_empty())
        .ok_or_else(|| WindowError::Demo("snapshot is empty".to_string()))?;
    match oncraft_protocol::decode_server_line(line) {
        Ok(oncraft_protocol::RenderServerMessage::Snapshot(snapshot)) => {
            Ok(SnapshotState::from_full(snapshot))
        }
        Ok(other) => Err(WindowError::Demo(format!(
            "expected a SNAPSHOT message, got {other:?}"
        ))),
        Err(error) => Err(WindowError::Demo(error.to_string())),
    }
}

/// Общий путь `oncraft-native --window` и бинаря `oncraft-window`.
///
/// Ноль возвращается только если окно закрылось и хотя бы один снапшот
/// был получен: пустое окно без моста — не успешная приёмка.
pub fn run_cli(args: &Args) -> i32 {
    match run_from_args(args) {
        Ok(summary) => {
            println!(
                "window: backend={} adapter={} demo={} model_scene={} audio_ready={} audio={} frames={} received={} connections={}",
                summary.backend,
                summary.adapter,
                summary.demo,
                summary.model_scene,
                summary.audio.ready,
                summary.audio.detail,
                summary.frames,
                summary.received,
                summary.connections
            );
            if let Some(error) = &summary.last_error {
                eprintln!("last connection error: {error}");
            }
            if let Some(report) = &summary.benchmark_report {
                println!("benchmark-report: {report}");
            }
            if summary.demo || summary.model_scene {
                if summary.frames == 0 {
                    eprintln!("window rendered no frames");
                    2
                } else {
                    0
                }
            } else if summary.received == 0 {
                eprintln!("no snapshot received");
                2
            } else {
                0
            }
        }
        Err(error) => {
            eprintln!("{error}");
            2
        }
    }
}

struct WindowApp {
    options: WindowOptions,
    host: String,
    port: u16,
    protocol: ProtocolMode,
    window: Option<Arc<Window>>,
    renderer: Option<WgpuRenderer>,
    session: NativeSession,
    client: Option<BridgeClient>,
    /// Статическая сцена для `--demo`; заменяет мост, но не его состояние.
    demo: Option<SnapshotState>,
    camera: OrbitCamera,
    map2d: Option<oncraft_client_core::Map2dCamera>,
    input: InputState,
    /// Imported clip playback for `--model-scene`; `None` for snapshot mode.
    model_playback: Option<AnimationPlayback>,
    /// Clip playback per named skinned model, keyed by `--model` id.
    model_playbacks: BTreeMap<String, AnimationPlayback>,
    /// State machine driving `--model-scene` when configured.
    model_state_machine: Option<StateMachine>,
    /// State machines driving named models, keyed by `--model` id.
    model_state_machines: BTreeMap<String, StateMachine>,
    /// Explicit orbit camera for the bridge-free model scene.
    model_orbit: Option<ModelSceneCamera>,
    /// Last rendered view, reused by picking so a click and the image agree.
    last_view: Option<ViewDescription>,
    /// Current 3D selection and its static pick index.
    selection: Option<Selection>,
    scene_pick: Option<ScenePickIndex>,
    /// In-memory transform editing for `--model-scene`; `None` when the run
    /// has no editable static scene.
    scene_edit: Option<SceneEditState>,
    /// Active 3D axis-drag, if any.
    gizmo_drag: Option<GizmoDrag>,
    /// Translate, rotate or scale gizmo.
    gizmo_mode: GizmoMode,
    /// UI document and resolved screen. External documents render even without
    /// a selection; the built-in selection screen only appears when selected.
    ui_document: UiDocument,
    ui_screen: String,
    ui_external: bool,
    /// Per-screen document interaction state: scroll offsets, collapsed
    /// containers, closed windows and focused window.
    ui_interaction: UiInteractionState,
    /// In-app clipboard for UI text inputs (Ctrl+C/X/V).
    ui_clipboard: String,
    /// Versioned action/binding map plus its resolver and file location.
    input_map: InputMapStore,
    /// Priority router for pointer/wheel/keyboard, right-button gesture and
    /// the `menu` context stack.
    input_router: InputRouter,
    /// Optional gilrs adapter; it only feeds snapshots to `input_map`.
    gamepad: GamepadAdapter,
    race_last_sent: Option<Instant>,
    race_last_input: RaceInput,
    fps_last_sent: Option<Instant>,
    fps_last_input: FpsInput,
    fps_keys: FpsKeyState,
    fps_look_dx: f32,
    fps_look_dy: f32,
    rpg_last_sent: Option<Instant>,
    rpg_last_input: RpgInput,
    rpg_keys: RpgKeyState,
    rpg_look_dx: f32,
    rpg_look_dy: f32,
    iron_yard_last_sent: Option<Instant>,
    iron_yard_keys: IronYardKeyState,
    iron_yard_world: Option<IronYardRuntime>,
    iron_yard_drag_x: Option<f32>,
    /// Last logged (state, mode, heatLabel) signature for IRON YARD HUD state logging.
    last_iy_hud_sig: Option<(String, String, String)>,
    audio: NativeAudioEngine,
    audio_scene: AudioScene,
    /// Тот же атлас, что у рендерера: hit-testing обязан использовать ту же
    /// раскладку строк, иначе клик попадёт в соседнюю реплику.
    hud_atlas: Option<GlyphAtlas>,
    /// Сглаживание шкал HUD: визуальное состояние, на игру не влияет.
    hud_motion: HudMotionState,
    hud_clock: Option<Instant>,
    size: [u32; 2],
    /// Display scale of the window (1.25 on a 125 % desktop). The HUD is laid
    /// out in logical pixels so its type scale matches the B8 CSS reference;
    /// the renderer still rasterizes the physical surface.
    ui_scale: f32,
    cursor: (f32, f32),
    /// Средняя кнопка держит панораму камеры model-scene.
    middle_dragging: bool,
    map2d_dragging: bool,
    preview_renderer: Option<WgpuRenderer>,
    preview_last: Option<Instant>,
    last_cursor_x: Option<f32>,
    last_cursor_y: Option<f32>,
    /// Shift превращает покупку 1 в покупку 5; подсказка есть в HUD.
    shift: bool,
    /// Alt включает точный шаг редактора (×0.1).
    alt: bool,
    /// Ctrl включает Ctrl+S.
    ctrl: bool,
    /// Last scene-edit save result, shown by the transform panel.
    save_status: Option<String>,
    started: Instant,
    deadline: Option<Instant>,
    last_connect_attempt: Option<Instant>,
    last_error: Option<String>,
    startup_error: Option<WindowError>,
    frames: u64,
    ///
    /// Команды, отправленные в текущем соединении: id → имя для заголовка.
    pending_acks: Vec<(String, String)>,
    /// Floating origin: rebases only when the camera leaves its threshold.
    floating_origin: FloatingOrigin,
    adapter: Option<AdapterChoice>,
    benchmark: Option<BenchmarkRecorder>,
    benchmark_written: Option<std::path::PathBuf>,
    /// Presentation-only egui inspector. Disabled by default; never mutates
    /// simulation or renderer state.
    debug: DebugUi,
    debug_frame_clock: Option<Instant>,
    /// Opt-in loopback control endpoint; requests are drained on this thread.
    control: Option<ControlLink>,
}

/// Camera matrix and eye used for screen-ray construction and marker projection.
///
/// `CameraFrame::view_proj` is camera-relative, so the eye is added back when
/// the ray leaves the near plane. The legacy `CameraView` matrix is already
/// world-space, so its eye offset is zero.
fn pick_matrix(view: &ViewDescription) -> (Mat4, Vec3) {
    match view.custom_frame {
        Some(frame) => (frame.view_proj, frame.eye),
        None => (view.current.view_projection(), Vec3::ZERO),
    }
}

fn mouse_button_name(button: MouseButton) -> Option<&'static str> {
    match button {
        MouseButton::Left => Some("Left"),
        MouseButton::Right => Some("Right"),
        MouseButton::Middle => Some("Middle"),
        MouseButton::Back => Some("Back"),
        MouseButton::Forward => Some("Forward"),
        MouseButton::Other(_) => None,
    }
}

/// Whether a document click result must stop propagation to gizmo editing,
/// 3D picking and gameplay HUD actions. Every variant except `Ignored` is
/// owned by the UI, including non-action panel/backdrop hits.
fn ui_click_consumed(result: &UiClickResult) -> bool {
    !matches!(result, UiClickResult::Ignored)
}

/// Axis encoded by a nudge button payload.
fn editor_axis(payload: &str) -> Option<Vec3> {
    match payload {
        "x-" => Some(-Vec3::X),
        "x+" => Some(Vec3::X),
        "y-" => Some(-Vec3::Y),
        "y+" => Some(Vec3::Y),
        "z-" => Some(-Vec3::Z),
        "z+" => Some(Vec3::Z),
        _ => None,
    }
}

/// Default save target next to a source scene.
fn default_scene_edit_path(source: &Path) -> PathBuf {
    let stem = source
        .file_stem()
        .map(|stem| stem.to_string_lossy().into_owned())
        .unwrap_or_else(|| "scene".to_string());
    source.with_file_name(format!("{stem}.scene-edit.json"))
}

/// Compare two paths after resolving them against the working directory.
fn same_path(a: &Path, b: &Path) -> bool {
    let absolute = |path: &Path| std::path::absolute(path).unwrap_or_else(|_| path.to_path_buf());
    #[cfg(windows)]
    {
        absolute(a)
            .to_string_lossy()
            .eq_ignore_ascii_case(&absolute(b).to_string_lossy())
    }
    #[cfg(not(windows))]
    {
        absolute(a) == absolute(b)
    }
}

impl WindowApp {
    fn request_redraw(&self) {
        if let Some(window) = &self.window {
            window.request_redraw();
        }
    }

    fn cursor_ray(&self) -> Option<Ray> {
        let view = self.last_view.as_ref()?;
        let (view_proj, eye) = pick_matrix(view);
        screen_ray(
            view_proj,
            eye,
            self.cursor.0,
            self.cursor.1,
            self.size[0] as f32,
            self.size[1] as f32,
        )
    }

    /// Build the selection panel and its projected marker for the current view.
    fn selection_data(&self, view: &ViewDescription) -> Option<SelectionData> {
        let selection = self.selection.as_ref()?;
        let (view_proj, eye) = pick_matrix(view);
        // The marker lives in the UI document, whose geometry is logical HUD
        // pixels. Project with the same logical viewport so markers, panels and
        // hit regions agree on scaled desktops.
        let hud = self.hud_size();
        let width = hud[0].max(1) as f32;
        let height = hud[1].max(1) as f32;
        match selection {
            Selection::SceneDraw { index } => {
                let loaded = self.options.model_scene.as_ref()?;
                let draw = loaded.scene.draws.get(*index)?;
                let mesh = loaded.scene.meshes.get(draw.mesh)?;
                let material = loaded.scene.materials.get(draw.material)?;
                let (min, max) = mesh.bounds();
                let aabb = Aabb::from_bounds(min, max)?.transformed(draw.model);
                let name = loaded
                    .draw_names
                    .get(*index)
                    .and_then(|name| name.as_deref())
                    .unwrap_or("imported draw");
                let material_name = loaded
                    .material_names
                    .get(draw.material)
                    .and_then(|name| name.as_deref())
                    .unwrap_or("default");
                let mut lines = vec![
                    format!("mesh {} · {} tris", draw.mesh, mesh.triangle_count()),
                    format!(
                        "material {} · {material_name} · alpha {}",
                        draw.material,
                        material.alpha_mode.as_str()
                    ),
                ];
                if loaded.skinned_draws.contains(index) {
                    lines.push("skinned · transform edit unsupported".to_string());
                }
                if let (Some(animation), Some(playback)) =
                    (loaded.animation.as_ref(), self.model_playback.as_ref())
                {
                    let clip = playback
                        .clip()
                        .and_then(|clip| animation.clips().get(clip))
                        .map(|clip| clip.name.as_str())
                        .unwrap_or("bind-pose");
                    lines.push(format!("clip {clip} · {:.2}s", playback.time()));
                }
                Some(SelectionData {
                    title: name.to_string(),
                    kind: "imported scene draw".to_string(),
                    lines,
                    marker: aabb.screen_rect(view_proj, eye, width, height),
                    position: Some(draw.model.w_axis.truncate()),
                    nudge_step: Some(self.nudge_step()),
                    save_status: self.save_status.clone(),
                    export_path: self
                        .scene_save_path()
                        .map(|path| path.display().to_string()),
                    gizmo_mode: Some(self.gizmo_mode.as_str()),
                })
            }
            Selection::ModelInstance { id, model_id } => {
                let state = self.live_state()?;
                let instance = state
                    .snapshot
                    .model_instances
                    .iter()
                    .find(|instance| &instance.id == id)?;
                let model = self
                    .options
                    .models
                    .iter()
                    .find(|model| &model.id == model_id)?;
                let world = model_instance_world_model(instance, view.render_origin)?;
                let aabb = Aabb::from_bounds(model.loaded.bounds.min, model.loaded.bounds.max)?
                    .transformed(world);
                Some(SelectionData {
                    title: id.clone(),
                    kind: format!("model instance · {model_id}"),
                    lines: vec![
                        format!(
                            "position ({:.2}, {:.2}, {:.2})",
                            instance.position.x, instance.position.y, instance.position.z
                        ),
                        format!(
                            "{} tris · {} clips",
                            model.loaded.summary.triangles, model.loaded.summary.animation_clips
                        ),
                    ],
                    marker: aabb.screen_rect(view_proj, eye, width, height),
                    position: Some(Vec3::new(
                        instance.position.x as f32,
                        instance.position.y as f32,
                        instance.position.z as f32,
                    )),
                    nudge_step: None,
                    save_status: None,
                    export_path: None,
                    gizmo_mode: None,
                })
            }
        }
    }

    /// Build the active UI document read-only from the interaction state, or
    /// `None` when the built-in selection screen has nothing to show.
    fn ui_frame(&self, view: &ViewDescription) -> Option<OverlayFrame> {
        let overlay = self.ui_overlay_for(view)?;
        let mut frame = overlay.into_frame();
        if let Some(gizmo) = self.gizmo_overlay(view) {
            // Gizmo under the marker and panels, so clicks on the panel still
            // win in `hit_test`.
            let mut solid = gizmo.solid;
            solid.append(&mut frame.solid);
            frame.solid = solid;
        }
        Some(frame)
    }

    fn build_preview_view(&self, width: u32, height: u32) -> ViewDescription {
        let mut camera = self.camera.view();
        camera.view_width = width as f32;
        camera.view_height = height as f32;
        let mut view = ViewDescription::new(camera, width, height);
        view.elapsed_seconds = self.started.elapsed().as_secs_f32();
        if let Some(orbit) = &self.model_orbit {
            if let Some(frame) = orbit.frame(width, height) {
                view = view.with_camera_frame(frame);
            }
        }
        if let Some(map2d) = &self.map2d {
            if let Some(frame) = map2d.camera_frame() {
                view = view.with_camera_frame(frame);
            }
        }
        view
    }

    fn refresh_rtt_preview(&mut self) {
        if self
            .preview_last
            .is_some_and(|t| t.elapsed() < Duration::from_millis(500))
        {
            return;
        }
        let width = 320u32;
        let height = 180u32;
        if self.preview_renderer.is_none() {
            let mut renderer = match WgpuRenderer::new_headless(
                RendererOptions {
                    requested_backend: self.options.renderer.requested_backend,
                    force_fallback_adapter: self.options.renderer.force_fallback_adapter,
                    model_dir: self.options.renderer.model_dir.clone(),
                    sky_dir: self.options.renderer.sky_dir.clone(),
                    ..RendererOptions::default()
                },
                width,
                height,
            ) {
                Ok(r) => r,
                Err(_) => return,
            };
            // Preview uses its own renderer, so imported assets must be uploaded
            // there too; otherwise the offscreen frame has no model geometry.
            if let Some(loaded) = &self.options.model_scene {
                let scene = loaded.playback_scene();
                let _ = renderer.set_model_scene(Some(&scene));
            }
            for named in &self.options.models {
                let scene = named.loaded.playback_scene();
                if !scene.draws.is_empty() {
                    let _ = renderer.register_model_asset(&named.id, &scene);
                }
            }
            for attachment in &self.options.attachments {
                let _ = renderer
                    .register_model_asset(&attachment.model.id, &attachment.model.loaded.scene);
            }
            self.preview_renderer = Some(renderer);
        }
        let (frame, view, skinned, model_instances) = if let Some(state) = self.demo.as_ref() {
            let mut camera =
                crate::render_loop::camera_following_player(state, width as f32, height as f32);
            if let Some(yaw) = self.options.camera_yaw {
                camera.yaw = yaw;
            }
            let frame = crate::render_loop::frame_for(state, &camera);
            let mut view = ViewDescription::new(camera, width, height);
            view.elapsed_seconds = self.started.elapsed().as_secs_f32();
            (frame, view, None, None)
        } else if self.model_orbit.is_some() || self.map2d.is_some() {
            let view = self.build_preview_view(width, height);
            let (skinned, model_instances) = if self.model_orbit.is_some() {
                let scene_to_view = imported_scene_model_matrix(&view);
                let imported_skinned = match (
                    self.options
                        .model_scene
                        .as_ref()
                        .and_then(|loaded| loaded.animation.as_ref()),
                    self.model_playback.as_ref(),
                ) {
                    (Some(animation), Some(playback)) => match self.model_state_machine.as_ref() {
                        Some(machine) => Some(playback.frame_with_sample(
                            animation,
                            machine.sample(),
                            false,
                            scene_to_view,
                        )),
                        None => Some(playback.frame_with_model(animation, scene_to_view)),
                    },
                    _ => None,
                };
                let named_skinned = animated_snapshot_instances_frame_with_state_machines(
                    &self.options.models,
                    &self.model_playbacks,
                    &self.model_state_machines,
                    None,
                );
                let attachment_instances = match (
                    self.options
                        .model_scene
                        .as_ref()
                        .and_then(|loaded| loaded.animation.as_ref()),
                    self.model_playback.as_ref(),
                ) {
                    (Some(animation), Some(playback)) if !self.options.attachments.is_empty() => {
                        match self.model_state_machine.as_ref() {
                            Some(machine) => attachment_frame_with_sample(
                                animation,
                                machine.sample(),
                                false,
                                &self.options.attachments,
                            ),
                            None => {
                                attachment_frame(animation, playback, &self.options.attachments)
                            }
                        }
                    }
                    _ => None,
                };
                let skinned = merge_skinned_frames([None, named_skinned, imported_skinned]);
                let instances = without_skinned_instances(
                    merge_model_instance_frames(None, attachment_instances),
                    &self.options.models,
                );
                (skinned, instances)
            } else {
                (None, None)
            };
            (
                oncraft_client_core::PreparedFrame::default(),
                view,
                skinned,
                model_instances,
            )
        } else {
            return;
        };
        let Some(renderer) = self.preview_renderer.as_mut() else {
            return;
        };

        if let Some(instances) = model_instances.as_ref() {
            renderer.set_model_instances(Some(instances));
        }
        let result = if skinned.is_some() {
            renderer.render_with_presentation_and_pbr_and_skinned_particles_options(
                &frame,
                &view,
                None,
                None,
                skinned.as_ref(),
                None,
                self.options.frame_options,
            )
        } else {
            renderer.render(&frame, &view)
        };
        if result.is_err() {
            return;
        }
        let Ok((w, h, rgba)) = renderer.read_offscreen_rgba() else {
            return;
        };
        self.options
            .ui_images
            .retain(|i| i.key != "rtt://scene-preview");
        self.options.ui_images.push(OverlayImage {
            key: "rtt://scene-preview".to_string(),
            width: w,
            height: h,
            rgba,
        });
        if let Some(main) = self.renderer.as_mut() {
            let _ = main.set_ui_images(&self.options.ui_images);
        }
        self.preview_last = Some(Instant::now());
    }

    fn ui_overlay_for(&self, view: &ViewDescription) -> Option<UiOverlay> {
        let selection = self.selection_data(view);
        if selection.is_none() && !self.ui_external {
            return None;
        }
        let (data, marker) = self.ui_document_data(selection);
        let atlas = self.hud_atlas.as_ref()?;
        let size = self.hud_size();
        let cursor = self.hud_cursor();
        let mut state = self.ui_interaction.clone();
        match build_ui_overlay_with_state(
            &self.ui_document,
            &UiFrameOptions {
                screen: &self.ui_screen,
                data: &data,
                cursor: Some(cursor),
                marker,
            },
            size,
            atlas,
            &mut state,
        ) {
            Ok(overlay) => Some(overlay),
            Err(error) => {
                eprintln!("ui-document: {error}");
                None
            }
        }
    }

    /// Build the active UI document against the live interaction state so
    /// clicks, wheel scrolling and Escape mutate the same geometry that is
    /// drawn.
    fn ui_overlay_mut(&mut self) -> Option<UiOverlay> {
        let (data, marker) = {
            let view = self.last_view.as_ref()?;
            let selection = self.selection_data(view);
            if selection.is_none() && !self.ui_external {
                return None;
            }
            self.ui_document_data(selection)
        };
        let atlas = self.hud_atlas.as_ref()?;
        let size = self.hud_size();
        let cursor = self.hud_cursor();
        match build_ui_overlay_with_state(
            &self.ui_document,
            &UiFrameOptions {
                screen: &self.ui_screen,
                data: &data,
                cursor: Some(cursor),
                marker,
            },
            size,
            atlas,
            &mut self.ui_interaction,
        ) {
            Ok(overlay) => Some(overlay),
            Err(error) => {
                eprintln!("ui-document: {error}");
                None
            }
        }
    }

    /// Bindings visible to the active UI document: selection text plus animation/scene data.
    ///
    /// `ui_frame` and the read-only `overlay` op share this so an agent reads exactly the text
    /// the frame was drawn with.
    fn ui_document_data(&self, selection: Option<SelectionData>) -> (UiData, Option<[f32; 4]>) {
        let (mut data, marker) = match &selection {
            Some(selection) => (selection.ui_data(), selection.marker),
            None => (UiData::new(), None),
        };
        self.insert_animation_bindings(&mut data);
        self.insert_scene_bindings(&mut data);
        (data, marker)
    }

    /// Expose the imported-animation state to UI-document bindings
    /// (`{{anim-clip}}`, `{{anim-status}}`, …). Only the `--model-scene`
    /// playback is bound; named models keep their own `[`/`]` controls.
    fn insert_animation_bindings(&self, data: &mut UiData) {
        let Some(animation) = self
            .options
            .model_scene
            .as_ref()
            .and_then(|loaded| loaded.animation.as_ref())
        else {
            return;
        };
        if animation.clips().is_empty() {
            return;
        }
        data.insert("anim-count", animation.clips().len().to_string());
        let Some(playback) = self.model_playback.as_ref() else {
            data.insert("anim-clip", "none".to_string());
            return;
        };
        let clip = playback
            .clip()
            .and_then(|index| animation.clips().get(index))
            .map(|clip| clip.name.as_str())
            .unwrap_or("bind-pose");
        data.insert("anim-clip", clip.to_string());
        data.insert(
            "anim-status",
            format!(
                "{} · {:.1}s · speed {}x",
                if playback.paused { "paused" } else { "playing" },
                playback.time(),
                playback.speed,
            ),
        );
        data.insert(
            "anim-pause-label",
            if playback.paused { "Resume" } else { "Pause" }.to_string(),
        );
        data.insert(
            "anim-looping",
            if playback.looping { "on" } else { "off" }.to_string(),
        );
        data.insert("anim-speed", format!("{:.1}", playback.speed));
    }

    /// Expose the imported scene to UI-document bindings (`{{scene-source}}`,
    /// `{{scene-draws}}`, `{{camera-distance}}`, …). Scene statistics are
    /// static after load; `camera-distance` is live and follows wheel zoom.
    /// The bindings exist only with `--model-scene`, so demo documents
    /// degrade to empty values in other modes.
    fn insert_scene_bindings(&self, data: &mut UiData) {
        let Some(loaded) = &self.options.model_scene else {
            return;
        };
        data.insert("scene-source", loaded.source.as_str().to_string());
        data.insert("scene-draws", loaded.summary.draws.to_string());
        data.insert("scene-meshes", loaded.summary.source_meshes.to_string());
        data.insert("scene-vertices", loaded.summary.vertices.to_string());
        data.insert("scene-triangles", loaded.summary.triangles.to_string());
        data.insert("scene-radius", format!("{:.3}", loaded.bounds.radius()));
        data.insert("scene-models", self.options.models.len().to_string());
        if let Some(orbit) = self.model_orbit.as_ref() {
            data.insert("camera-distance", format!("{:.2}", orbit.distance));
        }
    }

    /// Drain queued UI-control requests on the main thread. Called from
    /// `user_event`, so the endpoint never touches window state from its own
    /// threads.
    fn drain_control_requests(&mut self) {
        let Some(control) = self.control.as_ref() else {
            return;
        };
        let requests = control.requests.try_iter().collect::<Vec<_>>();
        for request in requests {
            self.handle_control_request(request);
        }
    }

    fn handle_control_request(&mut self, request: ControlRequest) {
        match request {
            ControlRequest::List { reply } => {
                let _ = reply.send(self.control_listing());
            }
            ControlRequest::Overlay { reply } => {
                let _ = reply.send(self.control_overlay());
            }
            ControlRequest::State { reply } => {
                let _ = reply.send(Ok(self.control_state()));
            }
            ControlRequest::Invoke {
                index,
                screen,
                expected,
                reply,
            } => {
                let _ = reply.send(self.control_invoke(index, screen, &expected));
            }
        }
    }

    /// Actions currently reachable by a click on the UI-document overlay.
    ///
    /// Only `UiAction` and `close-selection` are exposed. Gameplay actions
    /// (`BuyItem`, `ChooseDialogue`, …) are intentionally absent: this endpoint
    /// must not become a game channel.
    fn control_listing(&self) -> Result<ControlListing, ControlError> {
        let view = self.last_view.as_ref().ok_or(ControlError::UiNotReady)?;
        if self.hud_atlas.is_none() {
            return Err(ControlError::UiNotReady);
        }
        let frame = self.ui_frame(view).ok_or(ControlError::UiNotReady)?;
        Ok(ControlListing {
            frame: self.frames,
            actions: frame
                .regions
                .iter()
                .filter_map(control_action_from_region)
                .collect(),
        })
    }

    fn control_state(&self) -> ClientState {
        let ready = self.last_view.is_some();
        ClientState {
            connected: self.connected() || self.demo.is_some(),
            frames: self.frames,
            screen: self.ui_screen.clone(),
            external_ui: self.ui_external,
            selection: self.selection.as_ref().map(|selection| match selection {
                Selection::SceneDraw { .. } => "scene-draw".to_string(),
                Selection::ModelInstance { .. } => "model-instance".to_string(),
            }),
            ready,
            actions: if ready {
                self.control_listing()
                    .map(|listing| listing.actions.len())
                    .unwrap_or(0)
            } else {
                0
            },
            document_version: self.ui_document.version,
        }
    }

    /// Read-only semantic view of the frame currently on screen.
    ///
    /// The document snapshot and the hit regions are built from the same selection bindings as
    /// [`WindowApp::ui_frame`], so an agent sees the drawn text and the real click targets. The op
    /// cannot change anything: it only describes.
    fn control_overlay(&self) -> Result<OverlaySnapshot, ControlError> {
        let view = self.last_view.as_ref().ok_or(ControlError::UiNotReady)?;
        if self.hud_atlas.is_none() {
            return Err(ControlError::UiNotReady);
        }
        let selection = self.selection_data(view);
        if selection.is_none() && !self.ui_external {
            return Err(ControlError::UiNotReady);
        }
        let (data, _) = self.ui_document_data(selection);
        let document = self
            .ui_document
            .snapshot(&self.ui_screen, &data)
            .map_err(|error| {
                eprintln!("ui-document: {error}");
                ControlError::UiNotReady
            })?;
        let frame = self.ui_frame(view).ok_or(ControlError::UiNotReady)?;
        Ok(OverlaySnapshot {
            frame: self.frames,
            screen: self.ui_screen.clone(),
            document,
            actions: frame
                .regions
                .iter()
                .filter_map(control_action_from_region)
                .collect(),
        })
    }

    fn control_invoke(
        &mut self,
        index: Option<usize>,
        screen: Option<String>,
        expected: &ActionExpectation,
    ) -> Result<(), ControlError> {
        let listing = self.control_listing()?;
        let action = resolve_action(
            &listing.actions,
            index,
            expected,
            screen.as_deref(),
            &self.ui_screen,
        )?;
        match action.source {
            ActionSource::Document => {
                self.apply_document_ui_action(&action.id, action.payload.as_deref());
            }
            ActionSource::Builtin if action.id == "close-selection" => {
                self.clear_selection();
            }
            ActionSource::Builtin => return Err(ControlError::NotAllowed),
        }
        self.request_redraw();
        Ok(())
    }

    /// Commit the active text input to the host (if any) and blur it.
    ///
    /// Used when focus moves to another input or a non-focus UI action, so the
    /// value edited in a text field is not lost when the user clicks away.
    fn commit_focused_text_input(&mut self) {
        let Some(key) = self.ui_interaction.focused_input().map(str::to_owned) else {
            self.ui_interaction.set_focused_input(None, None);
            return;
        };
        let action_id = self
            .ui_interaction
            .focused_input_action()
            .unwrap_or("ui-text-input")
            .to_owned();
        let value = self
            .ui_interaction
            .text_input(&key)
            .unwrap_or("")
            .to_owned();
        self.ui_interaction.set_focused_input(None, None);
        self.forward_ui_action_to_host(&action_id, Some(&value));
    }

    fn handle_focused_text_input(&mut self, event: &winit::event::KeyEvent) -> bool {
        let Some(key) = self.ui_interaction.focused_input().map(str::to_owned) else {
            return false;
        };
        let action_id = self
            .ui_interaction
            .focused_input_action()
            .unwrap_or("ui-text-input")
            .to_owned();
        match &event.logical_key {
            winit::keyboard::Key::Named(winit::keyboard::NamedKey::Escape) => {
                self.ui_interaction.set_focused_input(None, None);
                return true;
            }
            winit::keyboard::Key::Named(winit::keyboard::NamedKey::Enter) => {
                let value = self
                    .ui_interaction
                    .text_input(&key)
                    .unwrap_or("")
                    .to_owned();
                self.ui_interaction.set_focused_input(None, None);
                self.forward_ui_action_to_host(&action_id, Some(&value));
                return true;
            }
            winit::keyboard::Key::Named(winit::keyboard::NamedKey::Backspace) => {
                self.ui_interaction.text_input_backspace(&key);
                return true;
            }
            winit::keyboard::Key::Named(winit::keyboard::NamedKey::Delete) => {
                self.ui_interaction.text_input_delete(&key);
                return true;
            }
            winit::keyboard::Key::Named(winit::keyboard::NamedKey::ArrowLeft) => {
                self.ui_interaction
                    .text_input_move_cursor(&key, -1, self.shift);
                return true;
            }
            winit::keyboard::Key::Named(winit::keyboard::NamedKey::ArrowRight) => {
                self.ui_interaction
                    .text_input_move_cursor(&key, 1, self.shift);
                return true;
            }
            winit::keyboard::Key::Named(winit::keyboard::NamedKey::Home) => {
                self.ui_interaction.text_input_home(&key, self.shift);
                return true;
            }
            winit::keyboard::Key::Named(winit::keyboard::NamedKey::End) => {
                self.ui_interaction.text_input_end(&key, self.shift);
                return true;
            }
            winit::keyboard::Key::Named(winit::keyboard::NamedKey::Space) => {
                self.ui_interaction.text_input_insert(&key, " ");
                return true;
            }
            winit::keyboard::Key::Named(winit::keyboard::NamedKey::Tab) => {
                let mut focusable: Vec<(String, String)> = Vec::new();
                if let Some(overlay) = self.ui_overlay_mut() {
                    for region in &overlay.frame().regions {
                        if let OverlayAction::UiAction {
                            id,
                            payload: Some(payload),
                        } = &region.action
                        {
                            if let Some(rest) = payload.strip_prefix("focus:") {
                                if let Some(next_key) = rest.split('|').next() {
                                    if !next_key.is_empty() {
                                        focusable.push((next_key.to_owned(), id.clone()));
                                    }
                                }
                            }
                        }
                    }
                }
                if focusable.is_empty() {
                    return true;
                }
                let current_index = focusable
                    .iter()
                    .position(|(candidate, _)| candidate == &key);
                let target_index = match current_index {
                    Some(index) if focusable.len() == 1 => index,
                    Some(index) if self.shift => (index + focusable.len() - 1) % focusable.len(),
                    Some(index) => (index + 1) % focusable.len(),
                    None if self.shift => focusable.len() - 1,
                    None => 0,
                };
                let (next_key, next_action_id) = &focusable[target_index];
                if next_key != &key {
                    let next_key = next_key.clone();
                    let next_action_id = next_action_id.clone();
                    self.commit_focused_text_input();
                    let value = self
                        .ui_interaction
                        .text_input(&next_key)
                        .unwrap_or("")
                        .to_owned();
                    self.ui_interaction.set_text_input(&next_key, value);
                    self.ui_interaction
                        .set_focused_input(Some(next_key.clone()), Some(next_action_id));
                    self.ui_interaction.text_input_clear_preedit(&next_key);
                }
                return true;
            }
            _ => {}
        }
        if self.ctrl {
            if let winit::keyboard::Key::Character(character) = &event.logical_key {
                if character.eq_ignore_ascii_case("a") {
                    self.ui_interaction.text_input_select_all(&key);
                    return true;
                }
                if character.eq_ignore_ascii_case("c") {
                    if let Some(text) = self.ui_interaction.text_input_copy(&key) {
                        self.ui_clipboard = text;
                    }
                    return true;
                }
                if character.eq_ignore_ascii_case("x") {
                    if let Some(text) = self.ui_interaction.text_input_cut(&key) {
                        self.ui_clipboard = text;
                    }
                    return true;
                }
                if character.eq_ignore_ascii_case("v") {
                    if !self.ui_clipboard.is_empty() {
                        let text = self.ui_clipboard.clone();
                        self.ui_interaction.text_input_paste(&key, &text);
                    }
                    return true;
                }
            }
        }
        if let Some(text) = event.text.as_ref().map(|s| s.as_str()) {
            if !text.is_empty() && !text.chars().any(|c| c.is_control()) {
                self.ui_interaction.text_input_insert(&key, text);
                return true;
            }
        }
        // Swallow keys while input is focused to avoid triggering gameplay.
        true
    }

    fn parse_slider_payload(payload: &str) -> Option<(f32, f32, f32, f32, f32, f32, String)> {
        let rest = payload.strip_prefix("__slider__|")?;
        let mut p = rest.splitn(7, '|');
        let min = p.next()?.parse().ok()?;
        let max = p.next()?.parse().ok()?;
        let step = p.next()?.parse().ok()?;
        let x0 = p.next()?.parse().ok()?;
        let x1 = p.next()?.parse().ok()?;
        let value = p.next()?.parse().ok()?;
        let template = p.next().unwrap_or_default().to_string();
        Some((min, max, step, x0, x1, value, template))
    }

    fn slider_value_from_cursor(
        min: f32,
        max: f32,
        step: f32,
        x0: f32,
        x1: f32,
        cursor_x: f32,
    ) -> f32 {
        let ratio = ((cursor_x - x0) / (x1 - x0).max(1.0)).clamp(0.0, 1.0);
        let mut v = min + ratio * (max - min);
        if step > 0.0 {
            v = (((v - min) / step).round() * step + min).clamp(min, max);
        }
        v.clamp(min, max)
    }

    fn forward_ui_action_to_host(&mut self, id: &str, payload: Option<&str>) {
        println!("ui-action: id={id} payload={}", payload.unwrap_or("-"));
        if self.client.is_some() {
            let result = self
                .client
                .as_mut()
                .map(|client| client.send_ui_action(id, payload));
            match result {
                Some(Ok(_)) => {}
                Some(Err(SendError::Io(error))) => {
                    self.last_error = Some(format!("send failed: {error}"));
                    if let Some(client) = self.client.take() {
                        client.shutdown();
                    }
                }
                Some(Err(error)) => eprintln!("ui-action send rejected: {error}"),
                None => {}
            }
        }
    }

    /// Shared dispatcher for UI-document actions. A mouse click and the local
    /// control endpoint both land here, so the two paths cannot drift.
    fn apply_document_ui_action(&mut self, id: &str, payload: Option<&str>) {
        // Built-in widget interactions (focus/toggle/select/slider) are local UI state.
        let is_focus = payload.is_some_and(|p| p.starts_with("focus:"));
        if let Some(p) = payload {
            if let Some((min, max, step, x0, x1, _value, template)) = Self::parse_slider_payload(p)
            {
                let (hx, _) = self.hud_cursor();
                let v = Self::slider_value_from_cursor(min, max, step, x0, x1, hx);
                let value = format!("{}", v);
                let out = if template.is_empty() {
                    value.clone()
                } else {
                    template.replace("{value}", &value)
                };
                self.ui_interaction
                    .set_active_slider(Some(crate::ui::ActiveSlider {
                        action_id: id.to_string(),
                        min,
                        max,
                        step,
                        track_x0: x0,
                        track_x1: x1,
                        last_value: Some(value.clone()),
                        template,
                    }));
                self.forward_ui_action_to_host(id, Some(&out));
                return;
            }
            if let Some(rest) = p.strip_prefix("focus:") {
                // Payload may carry text geometry: `focus:{key}|{text_x0}|{max_text_w}`.
                // Key is the first `|`-separated part (keys don't contain `|`).
                let mut parts = rest.splitn(3, '|');
                let key = parts.next().unwrap_or_default();
                let text_x0 = parts.next().and_then(|v| v.parse::<f32>().ok());
                let max_text_w = parts.next().and_then(|v| v.parse::<f32>().ok());
                let current = self
                    .ui_interaction
                    .text_input(key)
                    .unwrap_or("")
                    .to_string();
                if self
                    .ui_interaction
                    .focused_input()
                    .is_some_and(|previous| previous != key)
                {
                    self.commit_focused_text_input();
                }
                self.ui_interaction.set_text_input(key, current.clone());
                self.ui_interaction
                    .set_focused_input(Some(key.to_string()), Some(id.to_string()));
                if let (Some(text_x0), Some(max_text_w), Some(atlas)) =
                    (text_x0, max_text_w, self.hud_atlas.as_ref())
                {
                    let relative_x = self.hud_cursor().0 - text_x0;
                    let caret = self.ui_interaction.text_input_caret(key).cursor;
                    let index = text_input_click_index(
                        atlas, &current, caret, max_text_w, 0.55, relative_x,
                    );
                    self.ui_interaction.text_input_set_caret(key, index, false);
                }
                // Clicking/focusing input relocates caret and cancels active IME composition.
                self.ui_interaction.text_input_clear_preedit(key);
                return;
            }
            // Any non-focus UI action blurs and commits the active text input.
            self.commit_focused_text_input();
            self.ui_interaction.set_active_slider(None);
            self.ui_interaction.set_active_scroll(None);
            if let Some(key) = p.strip_prefix("toggle:") {
                self.ui_interaction.toggle_dropdown(key);
                return;
            }
            self.ui_interaction.close_all_dropdowns();
            if let Some(rest) = p.strip_prefix("select:") {
                // format: {key}:{index}:{value}
                let mut parts = rest.splitn(3, ':');
                let key = parts.next().unwrap_or_default();
                let _index = parts.next().unwrap_or_default();
                let value = parts.next().unwrap_or_default();
                self.ui_interaction.close_dropdown(key);
                // Forward selection as the widget's action with the selected value.
                self.forward_ui_action_to_host(id, Some(value));
                return;
            }
        }
        if !is_focus {
            self.commit_focused_text_input();
            self.ui_interaction.set_active_slider(None);
            self.ui_interaction.set_active_scroll(None);
            self.ui_interaction.close_all_dropdowns();
        }
        match id {
            "close-selection" => self.clear_selection(),
            "nudge" => {
                if let Some(axis) = payload.and_then(editor_axis) {
                    self.nudge_selected_draw(axis, 1.0);
                }
            }
            "reset-draw" => {
                self.reset_selected_draw();
            }
            "focus-selection" => {
                self.focus_selected_draw();
            }
            "save-scene" => {
                self.save_scene();
            }
            "gizmo-mode" => {
                let mode = payload.and_then(|payload| {
                    if payload.eq_ignore_ascii_case("cycle") {
                        Some(self.gizmo_mode.next())
                    } else {
                        GizmoMode::parse(payload)
                    }
                });
                if let Some(mode) = mode {
                    self.set_gizmo_mode(mode);
                }
            }
            "anim-next" => {
                self.handle_animation_ui_action("next", payload);
            }
            "anim-prev" => {
                self.handle_animation_ui_action("previous", payload);
            }
            "anim-pause" => {
                self.handle_animation_ui_action("pause", payload);
            }
            "anim-restart" => {
                self.handle_animation_ui_action("restart", payload);
            }
            "anim-loop" => {
                self.handle_animation_ui_action("loop", payload);
            }
            "anim-speed" => {
                self.handle_animation_ui_action("speed", payload);
            }
            "cam-frame" => {
                self.frame_model_scene();
            }
            "cam-reset" => {
                if let Some(orbit) = self.model_orbit.as_mut() {
                    orbit.reset();
                }
                println!("camera: reset");
            }
            "cam-focus" => {
                self.focus_selected_draw();
            }
            "ui-panel" => {}
            other => {
                self.forward_ui_action_to_host(other, payload);
            }
        }
    }

    /// Read-only pointer classification for the active UI document. Uses the
    /// last rendered view (matching [`Self::ui_overlay_mut`]); the overlay is
    /// built from a clone of the interaction state, so probing never changes
    /// focus, scroll or modal state.
    fn ui_pointer_state(&self) -> UiPointerState {
        let Some(view) = self.last_view.as_ref() else {
            return UiPointerState::default();
        };
        let Some(overlay) = self.ui_overlay_for(view) else {
            return UiPointerState::default();
        };
        overlay.pointer_state(self.hud_cursor())
    }

    /// Keep the `menu` input context in sync with foreground overlays. Runs
    /// after state changes and every drawn frame; the resolver's active-context
    /// set is recomputed immediately when it changes.
    fn sync_menu_context(&mut self) {
        let pointer = self.ui_pointer_state();
        let overlay = OverlayState {
            ui_modal: pointer.modal,
            context_menu: self.input.context_menu.is_some(),
            ship_screen: self.input.ship_screen,
            market_screen: self.input.market_screen,
            dialogue: false,
        };
        self.input_router
            .sync_menu_context(&mut self.input_map, overlay.menu_context_required());
    }

    /// Consume a click that landed on a UI window or action. Returns true when
    /// the event must not reach 3D picking or space input.
    ///
    /// Focus changes, collapse toggles and modal backdrop clicks are applied by
    /// the document interaction layer; actions go through the shared dispatcher.
    fn handle_ui_click(&mut self) -> bool {
        let Some(overlay) = self.ui_overlay_mut() else {
            return false;
        };
        let cursor = self.hud_cursor();
        let result = overlay.click(&mut self.ui_interaction, cursor);
        if !ui_click_consumed(&result) {
            return false;
        }
        let keeps_focus = matches!(
            &result,
            UiClickResult::Action(OverlayAction::UiAction { payload: Some(p), .. }) if p.starts_with("focus:")
        );
        let keeps_dropdown = matches!(
            &result,
            UiClickResult::Action(OverlayAction::UiAction { payload: Some(p), .. }) if p.starts_with("toggle:") || p.starts_with("select:")
        );
        if !keeps_focus {
            self.commit_focused_text_input();
        }
        if !keeps_dropdown {
            self.ui_interaction.close_all_dropdowns();
        }
        match result {
            UiClickResult::Action(OverlayAction::UiAction { id, payload }) => {
                self.apply_document_ui_action(&id, payload.as_deref());
            }
            UiClickResult::Action(OverlayAction::CloseSelection) => {
                self.clear_selection();
            }
            // Panel/backdrop and any future non-document action are still
            // owned by the UI and must not leak to picking or gameplay.
            UiClickResult::Ignored | UiClickResult::Consumed | UiClickResult::Action(_) => {}
        }
        self.request_redraw();
        true
    }

    /// Wheel scrolling over a scrollable document area. Returns true when the
    /// document consumed the wheel, so camera zoom must not run.
    fn scroll_ui(&mut self, lines: f32) -> bool {
        let Some(overlay) = self.ui_overlay_mut() else {
            return false;
        };
        let cursor = self.hud_cursor();
        let consumed = overlay.scroll(&mut self.ui_interaction, cursor, lines);
        if consumed {
            self.request_redraw();
        }
        consumed
    }

    /// Escape closes the topmost window on schema v3 documents. Older
    /// documents return false so existing selection/camera Escape handling is
    /// preserved.
    fn handle_ui_escape(&mut self, code: KeyCode) -> bool {
        if code != KeyCode::Escape {
            return false;
        }
        let Some(overlay) = self.ui_overlay_mut() else {
            return false;
        };
        if overlay.escape(&mut self.ui_interaction) {
            self.request_redraw();
            true
        } else {
            false
        }
    }

    fn model_instance_hit(&self, ray: &Ray) -> Option<Selection> {
        let state = self.live_state()?;
        let view = self.last_view.as_ref()?;
        let mut candidates = Vec::new();
        for instance in &state.snapshot.model_instances {
            let Some(model) = self
                .options
                .models
                .iter()
                .find(|model| model.id == instance.model_id)
            else {
                continue;
            };
            let Some(world) = model_instance_world_model(instance, view.render_origin) else {
                continue;
            };
            let Some(local) = Aabb::from_bounds(model.loaded.bounds.min, model.loaded.bounds.max)
            else {
                continue;
            };
            candidates.push((
                Selection::ModelInstance {
                    id: instance.id.clone(),
                    model_id: instance.model_id.clone(),
                },
                local.transformed(world),
            ));
        }
        closest(ray, candidates).map(|(selection, _)| selection)
    }

    /// Read-only probe matching [`Self::handle_scene_pick`]'s consumption:
    /// a draw/named-instance hit, or any click while editing a model scene.
    fn scene_pick_consumes(&self) -> bool {
        let Some(ray) = self.cursor_ray() else {
            return false;
        };
        if let Some(index) = &self.scene_pick {
            if closest(&ray, index.draws.iter().map(|draw| (draw.index, draw.aabb))).is_some() {
                return true;
            }
        }
        self.model_instance_hit(&ray).is_some() || self.options.model_scene.is_some()
    }

    /// Pick a static imported draw or a named model instance.
    ///
    /// Returns true when the click was consumed. In the bridge-free
    /// `--model-scene` view an empty click consumes the event (and clears the
    /// selection); snapshot mode returns false so the existing space click can
    /// still issue a move command.
    fn handle_scene_pick(&mut self) -> bool {
        let Some(ray) = self.cursor_ray() else {
            return false;
        };
        if let Some(index) = &self.scene_pick {
            if let Some((draw_index, _)) =
                closest(&ray, index.draws.iter().map(|draw| (draw.index, draw.aabb)))
            {
                self.selection = Some(Selection::SceneDraw { index: draw_index });
                self.request_redraw();
                return true;
            }
        }
        if let Some(selection) = self.model_instance_hit(&ray) {
            self.selection = Some(selection);
            self.request_redraw();
            return true;
        }
        let had_selection = self.selection.take().is_some();
        if had_selection {
            self.gizmo_drag = None;
            self.request_redraw();
        }
        self.options.model_scene.is_some()
    }
}

impl WindowApp {
    fn new(options: WindowOptions, host: String, port: u16, control: Option<ControlLink>) -> Self {
        let started = Instant::now();
        let benchmark = options
            .benchmark
            .as_ref()
            .map(|settings| BenchmarkRecorder::new(settings.clone(), started));
        // A benchmark has its own stop condition. Keep a generous safety
        // deadline so a wedged GPU path cannot leave the window forever; an
        // explicit --connect-seconds shorter than the benchmark must not cut
        // the measurement off.
        let deadline = match &benchmark {
            Some(recorder) => {
                let minimum = recorder.options().warmup
                    + recorder.options().duration
                    + Duration::from_secs(30);
                Some(
                    options
                        .exit_after
                        .map(|after| started + after)
                        .unwrap_or(started + minimum)
                        .max(started + minimum),
                )
            }
            None => options.exit_after.map(|after| started + after),
        };
        let audio = NativeAudioEngine::new(&options.audio);
        let mut camera = OrbitCamera::default();
        if let Some(yaw) = options.camera_yaw {
            camera.yaw = yaw;
        }
        if let Some(distance) = options.camera_distance {
            camera.set_zoom(oncraft_client_core::BASE_CAMERA_DISTANCE / distance);
        }
        let map2d = if options.map2d {
            Some(oncraft_client_core::Map2dCamera {
                center_x: camera.focus_x,
                center_y: camera.focus_y,
                pixels_per_unit: 1.0,
                view_width: options.width as f32,
                view_height: options.height as f32,
            })
        } else {
            None
        };
        let model_orbit = options.model_scene.as_ref().map(|loaded| {
            let orbit = ModelSceneCamera::fit(
                loaded.bounds,
                options.camera_distance,
                options.model_camera,
                options.camera_yaw,
            );
            camera.focus_x = orbit.target.x / MAP_TO_WORLD;
            camera.focus_y = -orbit.target.z / MAP_TO_WORLD;
            camera.yaw = orbit.yaw;
            orbit
        });
        let scene_pick = options
            .model_scene
            .as_ref()
            .map(ScenePickIndex::from_loaded);
        let scene_edit = options
            .model_scene
            .as_ref()
            .map(SceneEditState::from_loaded);
        let ui_external = options.ui_document.is_some();
        let ui_document = options
            .ui_document
            .clone()
            .unwrap_or_else(UiDocument::selection);
        let ui_screen = options
            .ui_screen
            .clone()
            .or_else(|| {
                if options.ui_document.is_none() && options.model_scene.is_some() {
                    Some(SELECTION_EDIT_SCREEN.to_string())
                } else {
                    ui_document.default_screen_id(None)
                }
            })
            .unwrap_or_else(|| SELECTION_SCREEN.to_string());
        let iron_yard_world = if options.iron_yard {
            match IronYardRuntime::load_default() {
                Ok(world) => {
                    println!(
                        "iron-yard: loaded scene pack with {} geometries and {} objects",
                        world.graph.geometry_count(),
                        world.graph.asset.objects.len()
                    );
                    Some(world)
                }
                Err(error) => {
                    eprintln!("iron-yard: 3D scene disabled (HUD only): {error}");
                    None
                }
            }
        } else {
            None
        };
        let protocol = options.protocol;
        let hud_atlas = match GlyphAtlas::embedded_cuts(&oncraft_wgpu_renderer::b8::SIZES) {
            Ok(atlas) => Some(atlas),
            Err(error) => {
                eprintln!("HUD click hit-testing disabled: {error}");
                None
            }
        };
        let debug_ui = options.debug_ui;
        let debug_ui_possible = !options.hidden;
        let input_map = InputMapStore::new(options.input_map.clone());
        let gamepad = GamepadAdapter::new();
        // Start on the clip selected by `--model-clip`, or the first clip.
        // `validate_startup_clips` has already rejected bad selectors.
        let model_playback = options
            .model_scene
            .as_ref()
            .and_then(|loaded| loaded.animation.as_ref())
            .and_then(|animation| {
                AnimationPlayback::new(animation, startup_clip(&options.clips, None)).ok()
            });
        let mut model_playbacks = BTreeMap::new();
        for model in &options.models {
            if let Some(animation) = model.loaded.animation.as_ref() {
                if let Ok(playback) =
                    AnimationPlayback::new(animation, startup_clip(&options.clips, Some(&model.id)))
                {
                    model_playbacks.insert(model.id.clone(), playback);
                }
            }
        }
        let model_state_machine = options.scene_state_machine.clone();
        let model_state_machines = options.state_machines.clone();
        Self {
            size: [options.width.max(1), options.height.max(1)],
            ui_scale: 1.0,
            middle_dragging: false,
            map2d_dragging: false,
            preview_renderer: None,
            preview_last: None,
            last_cursor_x: None,
            last_cursor_y: None,
            demo: options.demo.clone(),
            options,
            host,
            port,
            protocol,
            window: None,
            renderer: None,
            session: NativeSession::new(),
            client: None,
            camera,
            map2d,
            model_playback,
            model_playbacks,
            model_state_machine,
            model_state_machines,
            model_orbit,
            last_view: None,
            selection: None,
            scene_pick,
            scene_edit,
            gizmo_drag: None,
            gizmo_mode: GizmoMode::Translate,
            ui_document,
            ui_screen,
            ui_external,
            ui_interaction: UiInteractionState::new(),
            ui_clipboard: String::new(),
            input: {
                let mut input = InputState::default();
                // Диагностика и захваты: открыть экран корабля при старте.
                input.ship_screen = std::env::var_os("ONCRAFT_SHIP_SCREEN").is_some();
                input
            },
            input_map,
            input_router: InputRouter::new(),
            gamepad,
            race_last_sent: None,
            race_last_input: RaceInput::default(),
            fps_last_sent: None,
            fps_last_input: FpsInput::default(),
            fps_keys: FpsKeyState::default(),
            fps_look_dx: 0.0,
            fps_look_dy: 0.0,
            rpg_last_sent: None,
            rpg_last_input: RpgInput::default(),
            rpg_keys: RpgKeyState::default(),
            rpg_look_dx: 0.0,
            rpg_look_dy: 0.0,
            iron_yard_last_sent: None,
            iron_yard_keys: IronYardKeyState::default(),
            iron_yard_world,
            iron_yard_drag_x: None,
            last_iy_hud_sig: None,
            audio,
            audio_scene: AudioScene::new(),
            hud_atlas,
            hud_motion: HudMotionState::default(),
            hud_clock: None,
            cursor: (0.0, 0.0),
            shift: false,
            alt: false,
            ctrl: false,
            save_status: None,
            started,
            deadline,
            last_connect_attempt: None,
            last_error: None,
            startup_error: None,
            frames: 0,
            pending_acks: Vec::new(),
            floating_origin: FloatingOrigin::default(),
            adapter: None,
            benchmark,
            benchmark_written: None,
            debug: DebugUi::new(debug_ui, debug_ui_possible),
            debug_frame_clock: None,
            control,
        }
    }

    fn connected(&self) -> bool {
        self.client.as_ref().is_some_and(|client| !client.closed())
    }

    /// Public renderer counters for the inspector. Nothing here is a new
    /// renderer API: adapter, size, frame index and timestamp support are
    /// already public.
    fn renderer_info(&self) -> RendererInfo {
        let mut info = RendererInfo::default();
        if let Some(adapter) = &self.adapter {
            info.backend = backend_name(adapter.backend).to_string();
            info.adapter = adapter.name.clone();
            info.device_type = format!("{:?}", adapter.device_type);
        }
        if let Some(renderer) = &self.renderer {
            info.frame_index = renderer.frame_index();
            info.size = renderer.size();
            info.gpu_timers = renderer.gpu_timers_available();
        }
        info
    }

    /// Feed live values to the debug UI. Snapshot data is cloned for display
    /// only; the session and the render contract are untouched.
    fn refresh_debug_data(&mut self) {
        if !self.debug.enabled() {
            self.input_map.cancel_rebind();
            return;
        }
        if !self.debug.state().visible {
            self.input_map.cancel_rebind();
        }
        // The inspector only queues intents; applying them here keeps the
        // input map, its resolver and the vehicle path in one owner.
        let commands = self.debug.state_mut().drain_input_map_commands();
        for command in commands {
            match command {
                InputMapCommand::BeginRebind(action) => {
                    self.input_map.begin_rebind(&action);
                }
                InputMapCommand::CancelRebind => self.input_map.cancel_rebind(),
                InputMapCommand::Reload => self.input_map.reload(),
            }
        }
        let snapshot = self.live_state().map(|state| {
            SnapshotInfo::from_summary(&BridgeSummary::from_snapshot(&state.snapshot))
        });
        self.debug.update_snapshot(snapshot);
        self.debug.update_connection(ConnectionInfo {
            host: self.host.clone(),
            port: self.port,
            protocol: self.protocol.as_str().to_string(),
            connected: self.connected(),
            demo: self.demo.is_some(),
            generation: self.session.generation(),
            received: self.session.received(),
            last_error: self.last_error.clone(),
        });
        self.debug.update_renderer(self.renderer_info());
        self.debug.update_input_map(Some(self.input_map.view()));
    }

    /// True when W/S/A/D/Space/R drive `SET_VEHICLE_INPUT`. Race mode adds race-snapshot
    /// assumptions elsewhere; net-input only needs the generic render transport and works with
    /// any entity/camera snapshot.
    fn vehicle_input_enabled(&self) -> bool {
        self.options.race || self.options.net_input
    }

    /// Подключиться или переподключиться, не блокируя кадр дольше таймаута.
    ///
    /// `connect_timeout` — три секунды на loopback; при отказе окно
    /// продолжает рисовать пустую сцену и повторяет попытку позже.
    fn poll_connection(&mut self) {
        self.poll_acks();
        if self.demo.is_some() || self.options.model_scene.is_some() {
            return;
        }
        if let Some(client) = &self.client {
            if !client.closed() {
                return;
            }
            let error = client.last_error();
            let client = self.client.take().expect("client checked above");
            client.shutdown();
            match &error {
                Some(reason) => eprintln!("bridge connection closed; reconnecting: {reason}"),
                None => eprintln!("bridge connection closed; reconnecting: <no reason recorded>"),
            }
            if let Some(error) = error {
                self.last_error = Some(error);
            }
        }
        if self
            .last_connect_attempt
            .is_some_and(|attempt| attempt.elapsed() < RECONNECT_DELAY)
        {
            return;
        }
        self.last_connect_attempt = Some(Instant::now());
        match self.session.connect_with_protocol(
            &self.host,
            self.port,
            CONNECT_TIMEOUT,
            self.protocol,
        ) {
            Ok(client) => {
                println!(
                    "connected to {}:{} (generation {})",
                    self.host,
                    self.port,
                    client.generation()
                );
                self.last_error = None;
                self.client = Some(client);
            }
            Err(error) => {
                let message = format!("cannot connect to {}:{}: {error}", self.host, self.port);
                // Повтор каждые полсекунды не должен заливать консоль одним
                // и тем же текстом.
                if self.last_error.as_deref() != Some(message.as_str()) {
                    eprintln!("{message}");
                }
                self.last_error = Some(message);
            }
        }
    }

    /// Показать ACK в заголовке: автоматическая приёмка ждёт его как
    /// подтверждение, что команда дошла до моста, а не потерялась в очереди.
    fn poll_acks(&mut self) {
        let Some(client) = self.client.as_ref() else {
            return;
        };
        let mut resolved: Vec<(String, bool, Option<String>)> = Vec::new();
        self.pending_acks
            .retain(|(command_id, label)| match client.take_ack(command_id) {
                Some(ack) => {
                    resolved.push((label.clone(), ack.accepted, ack.code));
                    false
                }
                None => true,
            });
        let Some(window) = &self.window else {
            return;
        };
        let adapter = self
            .adapter
            .as_ref()
            .map(|choice| choice.name.as_str())
            .unwrap_or("unknown");
        for (label, accepted, code) in resolved {
            let verdict = if accepted { "ACCEPTED" } else { "REJECTED" };
            let suffix = code.map(|code| format!(" ({code})")).unwrap_or_default();
            window.set_title(&format!(
                "OnCraft — Rust/wgpu — {adapter} — ACK {label}: {verdict}{suffix}"
            ));
        }
    }

    fn live_state(&self) -> Option<oncraft_client_core::SnapshotState> {
        if let Some(demo) = &self.demo {
            return Some(demo.clone());
        }
        if !self.connected() {
            // IRON YARD runs a continuous scene at 60 Hz: keep showing the last
            // received snapshot during a short reconnect backoff instead of
            // flashing an empty arena without HUD. Fresh connections still have
            // `session.snapshot() == None` until their first snapshot arrives.
            if self.iron_yard_world.is_some() {
                return self.session.snapshot();
            }
            return None;
        }
        self.session.snapshot()
    }

    fn send_actions(&mut self, actions: Vec<oncraft_client_core::Action>) -> usize {
        if actions.is_empty() || self.demo.is_some() {
            return 0;
        }
        let mut sent = 0;
        let mut connection_lost = false;
        if let Some(client) = self.client.as_mut() {
            for action in actions {
                match client.send_action(&action) {
                    Ok(command_id) => {
                        self.pending_acks.push((command_id, action_label(&action)));
                        sent += 1;
                    }
                    Err(SendError::Io(error)) => {
                        self.last_error = Some(format!("send failed: {error}"));
                        connection_lost = true;
                        break;
                    }
                    Err(error) => {
                        // Отказ локальной валидации — не повод рвать связь:
                        // снапшот мог обновиться между нажатием и отправкой.
                        eprintln!("input rejected: {error}");
                    }
                }
            }
        }
        if connection_lost {
            if let Some(client) = self.client.take() {
                client.shutdown();
            }
        }
        sent
    }

    /// Imported animation controls. Returns `true` when the key was consumed,
    /// so preview bindings never fall through to space HUD actions.
    ///
    /// `--model-scene` owns the full set (`[`/`]` clip, Space pause, R restart).
    /// Named `--model` playback only claims `[`/`]`; Space and R stay available
    /// to the live game scene.
    fn handle_animation_key(&mut self, code: KeyCode) -> bool {
        if code == KeyCode::Escape && self.selection.is_some() {
            self.clear_selection();
            self.request_redraw();
            return true;
        }
        let mut consumed = false;
        if let (Some(loaded), Some(playback)) = (
            self.options.model_scene.as_ref(),
            self.model_playback.as_mut(),
        ) {
            if let Some(animation) = loaded.animation.as_ref() {
                match code {
                    KeyCode::BracketRight => {
                        playback.next_clip();
                        consumed = true;
                    }
                    KeyCode::BracketLeft => {
                        playback.previous_clip();
                        consumed = true;
                    }
                    KeyCode::Space => {
                        playback.toggle_pause();
                        consumed = true;
                    }
                    KeyCode::KeyR => {
                        playback.restart();
                        consumed = true;
                    }
                    _ => {}
                }
                if consumed {
                    let clip = playback
                        .clip()
                        .and_then(|index| animation.clips().get(index))
                        .map(|clip| clip.name.as_str())
                        .unwrap_or("bind-pose");
                    println!(
                        "animation: target=model-scene clip={clip} time={:.3} paused={} looping={}",
                        playback.time(),
                        playback.paused,
                        playback.looping
                    );
                }
            }
        }
        if matches!(code, KeyCode::BracketLeft | KeyCode::BracketRight) {
            for model in &self.options.models {
                let Some(animation) = model.loaded.animation.as_ref() else {
                    continue;
                };
                let Some(playback) = self.model_playbacks.get_mut(&model.id) else {
                    continue;
                };
                match code {
                    KeyCode::BracketRight => playback.next_clip(),
                    KeyCode::BracketLeft => playback.previous_clip(),
                    _ => {}
                }
                let clip = playback
                    .clip()
                    .and_then(|index| animation.clips().get(index))
                    .map(|clip| clip.name.as_str())
                    .unwrap_or("bind-pose");
                println!(
                    "animation: target={} clip={clip} time={:.3} looping={}",
                    model.id,
                    playback.time(),
                    playback.looping
                );
                consumed = true;
            }
        }
        if consumed {
            if let Some(window) = &self.window {
                window.request_redraw();
            }
        }
        consumed
    }

    /// Apply an animation control action from the UI document. The payload
    /// optionally names a `--model` id; without it the action targets the
    /// `--model-scene` playback. Returns true when a playback accepted the
    /// action, so the caller can log or redraw accordingly.
    fn handle_animation_ui_action(&mut self, action: &str, target: Option<&str>) -> bool {
        let animation: &ModelAnimation = match target {
            Some(model_id) => match self
                .options
                .models
                .iter()
                .find(|model| model.id == model_id)
                .and_then(|model| model.loaded.animation.as_ref())
            {
                Some(animation) => animation,
                None => return false,
            },
            None => match self
                .options
                .model_scene
                .as_ref()
                .and_then(|loaded| loaded.animation.as_ref())
            {
                Some(animation) => animation,
                None => return false,
            },
        };
        let playback: Option<&mut AnimationPlayback> = match target {
            Some(model_id) => self.model_playbacks.get_mut(model_id),
            None => self.model_playback.as_mut(),
        };
        let Some(playback) = playback else {
            return false;
        };
        match action {
            "next" => playback.next_clip(),
            "previous" => playback.previous_clip(),
            "pause" => playback.toggle_pause(),
            "restart" => playback.restart(),
            "loop" => playback.toggle_loop(),
            "speed" => playback.cycle_speed(),
            _ => return false,
        }
        let clip = playback
            .clip()
            .and_then(|index| animation.clips().get(index))
            .map(|clip| clip.name.as_str())
            .unwrap_or("bind-pose");
        println!(
            "animation: action={action} target={} clip={clip} time={:.3} paused={} looping={} speed={}",
            target.unwrap_or("model-scene"),
            playback.time(),
            playback.paused,
            playback.looping,
            playback.speed,
        );
        if let Some(window) = &self.window {
            window.request_redraw();
        }
        true
    }

    /// Camera-only keys for the bridge-free model scene. `F` frames the
    /// selected draw; `Home` restores the startup view. Both are consumed even
    /// without a selection so they never fall through to game actions.
    fn handle_camera_key(&mut self, code: KeyCode) -> bool {
        if self.model_orbit.is_none() {
            return false;
        }
        match code {
            KeyCode::KeyF => {
                self.focus_selected_draw();
            }
            KeyCode::Home => {
                if let Some(orbit) = self.model_orbit.as_mut() {
                    orbit.reset();
                }
                println!("camera: reset");
            }
            _ => return false,
        }
        self.request_redraw();
        true
    }

    /// Frame the selected draw. Shared by `F` and the UI action.
    fn focus_selected_draw(&mut self) -> bool {
        let Some((center, radius)) = self.selection_camera_target() else {
            return false;
        };
        let Some(orbit) = self.model_orbit.as_mut() else {
            return false;
        };
        orbit.focus(center, radius);
        println!(
            "camera: focus center=({:.3},{:.3},{:.3}) radius={radius:.3}",
            center.x, center.y, center.z
        );
        self.request_redraw();
        true
    }

    /// Frame the whole imported scene. Shared with the `cam-frame` UI
    /// action; unlike `F`, which needs a selection, this works on a bare
    /// `--model-scene` too.
    fn frame_model_scene(&mut self) -> bool {
        let Some(bounds) = self
            .options
            .model_scene
            .as_ref()
            .map(|loaded| loaded.bounds)
        else {
            return false;
        };
        let Some(orbit) = self.model_orbit.as_mut() else {
            return false;
        };
        let center = Vec3::from_array(bounds.center());
        orbit.focus(center, bounds.radius());
        println!(
            "camera: frame center=({:.3},{:.3},{:.3}) radius={:.3}",
            center.x,
            center.y,
            center.z,
            bounds.radius()
        );
        self.request_redraw();
        true
    }

    /// Editor keys: arrows nudge X/Z, PageUp/PageDown nudge Y. Shift is ×10,
    /// Alt is ×0.1. Ctrl+S saves the scene-edit document. The keys are
    /// consumed only while an editable draw is selected, except save.
    fn handle_editor_key(&mut self, code: KeyCode) -> bool {
        if self.model_orbit.is_some() && self.ctrl && code == KeyCode::KeyS {
            self.save_scene();
            return true;
        }
        if self.selected_scene_draw().is_none() {
            return false;
        }
        let mode = match code {
            KeyCode::Digit1 => Some(GizmoMode::Translate),
            KeyCode::Digit2 => Some(GizmoMode::Rotate),
            KeyCode::Digit3 => Some(GizmoMode::Scale),
            _ => None,
        };
        if let Some(mode) = mode {
            self.set_gizmo_mode(mode);
            return true;
        }
        let axis = match code {
            KeyCode::ArrowLeft => -Vec3::X,
            KeyCode::ArrowRight => Vec3::X,
            KeyCode::ArrowDown => -Vec3::Z,
            KeyCode::ArrowUp => Vec3::Z,
            KeyCode::PageDown => -Vec3::Y,
            KeyCode::PageUp => Vec3::Y,
            _ => return false,
        };
        let factor = if self.shift {
            10.0
        } else if self.alt {
            0.1
        } else {
            1.0
        };
        self.nudge_selected_draw(axis, factor);
        true
    }

    /// Switch the gizmo tool; the active drag is cancelled so mode changes
    /// never reinterpret an in-flight gesture.
    fn set_gizmo_mode(&mut self, mode: GizmoMode) {
        if self.gizmo_mode == mode {
            return;
        }
        self.gizmo_mode = mode;
        self.gizmo_drag = None;
        self.request_redraw();
    }

    /// Explicit `--export-scene` target, or the opened edit file, or a
    /// `<stem>.scene-edit.json` next to the base scene.
    fn scene_save_path(&self) -> Option<PathBuf> {
        if let Some(path) = &self.options.scene_export {
            return Some(path.clone());
        }
        let loaded = self.options.model_scene.as_ref()?;
        if loaded.path != loaded.base_path {
            Some(loaded.path.clone())
        } else {
            Some(default_scene_edit_path(&loaded.path))
        }
    }

    fn save_scene(&mut self) -> bool {
        let Some(path) = self.scene_save_path() else {
            return false;
        };
        let Some(loaded) = self.options.model_scene.as_ref() else {
            return false;
        };
        if same_path(&path, &loaded.base_path) {
            let message = format!(
                "save failed: refusing to overwrite the base scene {}",
                loaded.base_path.display()
            );
            eprintln!("editor: {message}");
            self.save_status = Some(message);
            self.request_redraw();
            return false;
        }
        let result = scene_edit::write(loaded, &path);
        match result {
            Ok(stats) => {
                println!(
                    "editor: saved scene={} bytes={} draws={}",
                    path.display(),
                    stats.bytes,
                    stats.draws
                );
                let name = path
                    .file_name()
                    .map(|name| name.to_string_lossy().into_owned())
                    .unwrap_or_else(|| path.display().to_string());
                self.save_status = Some(format!("saved {name} · {} bytes", stats.bytes));
            }
            Err(error) => {
                eprintln!("editor: save failed: {error}");
                self.save_status = Some(format!("save failed: {error}"));
            }
        }
        self.request_redraw();
        true
    }

    /// Full draw index plus its compacted renderer index. `None` render index
    /// means the draw is owned by the skinned animation runtime.
    fn selected_scene_draw(&self) -> Option<(usize, Option<usize>)> {
        let Selection::SceneDraw { index } = self.selection.as_ref()? else {
            return None;
        };
        let edit = self.scene_edit.as_ref()?;
        let render = *edit.render_index.get(*index)?;
        Some((*index, render))
    }

    fn nudge_step(&self) -> f32 {
        self.model_orbit.as_ref().map_or(0.01, |orbit| {
            nudge_step_for(orbit.distance, self.hud_size()[1])
        })
    }

    fn nudge_selected_draw(&mut self, axis: Vec3, factor: f32) -> bool {
        if !axis.is_finite() || !factor.is_finite() {
            return false;
        }
        let Some((full, render)) = self.selected_scene_draw() else {
            return false;
        };
        let step = self.nudge_step();
        let Some(model) = self
            .options
            .model_scene
            .as_ref()
            .and_then(|loaded| loaded.scene.draws.get(full))
            .map(|draw| draw.model)
        else {
            return false;
        };
        let next = Mat4::from_translation(axis * step * factor) * model;
        let moved = self.set_selected_draw_model(full, render, next);
        if moved {
            let origin = next.w_axis.truncate();
            println!(
                "editor: nudge draw={full} position=({:.3},{:.3},{:.3})",
                origin.x, origin.y, origin.z
            );
        }
        moved
    }

    fn reset_selected_draw(&mut self) -> bool {
        let Some((full, render)) = self.selected_scene_draw() else {
            return false;
        };
        let Some(original) = self
            .scene_edit
            .as_ref()
            .and_then(|edit| edit.original.get(full))
            .copied()
        else {
            return false;
        };
        let reset = self.set_selected_draw_model(full, render, original);
        if reset {
            println!("editor: reset draw={full}");
        }
        reset
    }

    /// Write one draw transform to the CPU scene, the pick index and the GPU.
    /// Skinned draws are rejected: their rendered transform comes from the
    /// animation runtime, so editing the bind-pose matrix would be a no-op.
    fn set_selected_draw_model(&mut self, full: usize, render: Option<usize>, model: Mat4) -> bool {
        if !model.is_finite() {
            return false;
        }
        let Some(render_index) = render else {
            println!("editor: draw {full} is skinned; transform edit is unsupported");
            return false;
        };
        if self
            .options
            .model_scene
            .as_ref()
            .and_then(|loaded| loaded.scene.draws.get(full))
            .is_none()
        {
            return false;
        }
        if let Some(renderer) = self.renderer.as_mut() {
            if let Err(error) = renderer.update_model_scene_draw(render_index, model) {
                eprintln!("editor: draw {full} update failed: {error}");
                return false;
            }
        }
        self.save_status = None;
        let aabb = {
            let Some(loaded) = self.options.model_scene.as_mut() else {
                return false;
            };
            let Some(draw) = loaded.scene.draws.get_mut(full) else {
                return false;
            };
            let bounds = loaded.scene.meshes.get(draw.mesh).map(|mesh| mesh.bounds());
            draw.model = model;
            bounds
                .and_then(|(min, max)| Aabb::from_bounds(min, max))
                .map(|aabb| aabb.transformed(model))
        };
        if let (Some(pick), Some(aabb)) = (self.scene_pick.as_mut(), aabb) {
            if let Some(entry) = pick.draws.iter_mut().find(|draw| draw.index == full) {
                entry.aabb = aabb;
            }
        }
        self.request_redraw();
        true
    }

    /// Axis geometry for the selected static draw: full index, compacted
    /// renderer index, world origin and a scene-relative axis length.
    fn editable_gizmo(&self) -> Option<(usize, usize, Vec3, f32)> {
        let (full, render) = self.selected_scene_draw()?;
        let render = render?;
        let loaded = self.options.model_scene.as_ref()?;
        let draw = loaded.scene.draws.get(full)?;
        let (_, radius) = self.selection_camera_target()?;
        let scene_radius = loaded.bounds.radius().max(1.0e-4);
        let length = (radius * 1.4).min(scene_radius * 0.25).max(1.0e-5);
        Some((full, render, draw.model.w_axis.truncate(), length))
    }

    /// Nearest gizmo axis under the cursor, or the axis currently being
    /// dragged. Shared by drawing, hit testing and the drag state.
    fn gizmo_hover_axis(&self, view: &ViewDescription) -> Option<usize> {
        if let Some(drag) = self.gizmo_drag {
            return GIZMO_AXES.iter().position(|(axis, _)| *axis == drag.axis);
        }
        let (_, _, origin, length) = self.editable_gizmo()?;
        let (view_proj, eye) = pick_matrix(view);
        let hud = self.hud_size();
        let width = hud[0].max(1) as f32;
        let height = hud[1].max(1) as f32;
        let (cx, cy) = self.hud_cursor();
        let cursor = Vec2::new(cx, cy);
        let mut best: Option<(f32, usize)> = None;
        if self.gizmo_mode == GizmoMode::Rotate {
            let radius = (length * 0.85).max(1.0e-5);
            for (index, (axis, _)) in GIZMO_AXES.iter().enumerate() {
                let points = ring_points(origin, *axis, radius);
                for pair in points.windows(2) {
                    let (Some(from), Some(to)) = (
                        project_point(view_proj, eye, pair[0], width, height),
                        project_point(view_proj, eye, pair[1], width, height),
                    ) else {
                        continue;
                    };
                    let distance = point_segment_distance(cursor, from, to);
                    if distance <= GIZMO_HIT_RADIUS && best.is_none_or(|(best, _)| distance < best)
                    {
                        best = Some((distance, index));
                    }
                }
            }
        } else {
            let origin_screen = project_point(view_proj, eye, origin, width, height)?;
            for (index, (axis, _)) in GIZMO_AXES.iter().enumerate() {
                let Some(end) =
                    project_point(view_proj, eye, origin + *axis * length, width, height)
                else {
                    continue;
                };
                let distance = point_segment_distance(cursor, origin_screen, end);
                if distance <= GIZMO_HIT_RADIUS && best.is_none_or(|(best, _)| distance < best) {
                    best = Some((distance, index));
                }
            }
        }
        best.map(|(_, index)| index)
    }

    /// Start an axis drag when the left press lands on a gizmo line. Runs after
    /// the UI click and before scene picking, so panels always win.
    fn handle_gizmo_press(&mut self) -> bool {
        let mode = self.gizmo_mode;
        let press = (|| {
            let view = self.last_view.as_ref()?;
            let index = self.gizmo_hover_axis(view)?;
            let (axis, _) = GIZMO_AXES.get(index)?;
            let (full, render, origin, _) = self.editable_gizmo()?;
            let frame = view.custom_frame.as_ref()?;
            let (start_along, start_angle) = match mode {
                GizmoMode::Translate | GizmoMode::Scale => (
                    gizmo_axis_value(frame, origin, *axis, self.hud_cursor(), self.hud_size())?,
                    0.0,
                ),
                GizmoMode::Rotate => {
                    let hud = self.hud_size();
                    let width = hud[0].max(1) as f32;
                    let height = hud[1].max(1) as f32;
                    let (cx, cy) = self.hud_cursor();
                    let origin_screen =
                        project_point(frame.view_proj, frame.eye, origin, width, height)?;
                    (0.0, (cy - origin_screen.y).atan2(cx - origin_screen.x))
                }
            };
            let start_model = self
                .options
                .model_scene
                .as_ref()?
                .scene
                .draws
                .get(full)?
                .model;
            Some((
                full,
                render,
                *axis,
                origin,
                start_model,
                start_along,
                start_angle,
            ))
        })();
        let Some((full, render, axis, origin, start_model, start_along, start_angle)) = press
        else {
            return false;
        };
        self.gizmo_drag = Some(GizmoDrag {
            mode,
            full,
            render,
            axis,
            origin,
            start_model,
            start_along,
            start_angle,
        });
        self.request_redraw();
        true
    }

    /// Continue the active gizmo drag from the current cursor position.
    fn update_gizmo_drag(&mut self) -> bool {
        let Some(drag) = self.gizmo_drag else {
            return false;
        };
        let model = match drag.mode {
            GizmoMode::Translate => {
                let Some(along) = self.gizmo_along(&drag) else {
                    return false;
                };
                Mat4::from_translation(drag.axis * (along - drag.start_along)) * drag.start_model
            }
            GizmoMode::Scale => {
                let Some(along) = self.gizmo_along(&drag) else {
                    return false;
                };
                if drag.start_along.abs() < 1.0e-4 {
                    return false;
                }
                let factor = (along / drag.start_along).clamp(0.01, 100.0);
                scale_about(drag.origin, drag.axis, factor) * drag.start_model
            }
            GizmoMode::Rotate => {
                let angle = (|| {
                    let view = self.last_view.as_ref()?;
                    let frame = view.custom_frame.as_ref()?;
                    let hud = self.hud_size();
                    let width = hud[0].max(1) as f32;
                    let height = hud[1].max(1) as f32;
                    let (cx, cy) = self.hud_cursor();
                    let origin_screen =
                        project_point(frame.view_proj, frame.eye, drag.origin, width, height)?;
                    Some((cy - origin_screen.y).atan2(cx - origin_screen.x))
                })();
                let Some(angle) = angle else {
                    return false;
                };
                let forward = self
                    .last_view
                    .as_ref()
                    .and_then(|view| view.custom_frame.as_ref())
                    .map_or(Vec3::NEG_Z, |frame| frame.forward);
                let delta = rotation_delta(drag.axis, forward, drag.start_angle, angle);
                rotate_about(drag.origin, drag.axis, delta) * drag.start_model
            }
        };
        self.set_selected_draw_model(drag.full, Some(drag.render), model)
    }

    fn gizmo_along(&self, drag: &GizmoDrag) -> Option<f32> {
        let view = self.last_view.as_ref()?;
        let frame = view.custom_frame.as_ref()?;
        gizmo_axis_value(
            frame,
            drag.origin,
            drag.axis,
            self.hud_cursor(),
            self.hud_size(),
        )
    }

    /// Gizmo lines and handles in screen space. The returned solids are drawn
    /// before the UI windows, so a panel always covers the gizmo.
    fn gizmo_overlay(&self, view: &ViewDescription) -> Option<OverlayFrame> {
        let (_, _, origin, length) = self.editable_gizmo()?;
        let (view_proj, eye) = pick_matrix(view);
        build_gizmo_overlay(
            view_proj,
            eye,
            origin,
            length,
            self.gizmo_hover_axis(view),
            self.hud_size(),
            self.gizmo_mode,
        )
    }

    fn clear_selection(&mut self) {
        self.selection = None;
        self.gizmo_drag = None;
    }

    /// Render-space bounds of the selected static draw, used by `F`.
    fn selection_camera_target(&self) -> Option<(Vec3, f32)> {
        let Selection::SceneDraw { index } = self.selection.as_ref()? else {
            return None;
        };
        let draw = self
            .scene_pick
            .as_ref()?
            .draws
            .iter()
            .find(|draw| draw.index == *index)?;
        let radius = ((draw.aabb.max - draw.aabb.min) * 0.5).length().max(1.0e-4);
        Some((draw.aabb.center(), radius))
    }

    fn handle_key(&mut self, code: KeyCode) {
        let Some(key) = key_from_code(code) else {
            return;
        };
        let Some(state) = self.live_state() else {
            return;
        };
        let presentation = PresentationModel::from_state(&state);
        let actions = actions_for_key(key, &state, &presentation, &mut self.input);
        if self.send_actions(actions) > 0 {
            self.audio.apply(&AudioCommand::PlayUi);
        }
    }

    /// Vehicle mode owns the input map: every mapped key updates action state
    /// and may send `SET_VEHICLE_INPUT`. Unmapped keys are swallowed exactly as
    /// before, so race mode never falls through to space HUD actions.
    fn handle_vehicle_key(&mut self, code: KeyCode, pressed: bool) {
        let Some(name) = key_code_name(code) else {
            return;
        };
        let physical = physical_key_name(code);
        let logical_changed = self.input_map.on_key(name, pressed);
        let physical_changed = self.input_map.on_physical_key(&physical, pressed);
        if !logical_changed && !physical_changed {
            return;
        }
        let intent = self.input_map.vehicle_intent();
        if intent.reset || intent.input() != self.race_last_input {
            self.send_race_input(true);
        }
    }

    /// Send the current vehicle input. `force` bypasses the heartbeat window,
    /// so a key change or reset is not delayed by up to one heartbeat period.
    fn send_race_input(&mut self, force: bool) {
        if !self.vehicle_input_enabled() || self.demo.is_some() || !self.connected() {
            return;
        }
        if !force
            && self
                .race_last_sent
                .is_some_and(|last| last.elapsed() < RACE_HEARTBEAT)
        {
            return;
        }
        let intent = self.input_map.vehicle_intent();
        let input = intent.input();
        let reset = intent.reset;
        let result = self
            .client
            .as_mut()
            .map(|client| client.send_vehicle_input(&input, reset));
        match result {
            Some(Ok(_)) => {
                if reset {
                    self.input_map.take_reset();
                }
                self.race_last_sent = Some(Instant::now());
                self.race_last_input = input;
            }
            Some(Err(SendError::Io(error))) => {
                self.last_error = Some(format!("send failed: {error}"));
                if let Some(client) = self.client.take() {
                    client.shutdown();
                }
            }
            Some(Err(error)) => eprintln!("race input rejected: {error}"),
            None => {}
        }
    }

    fn poll_race_input(&mut self) {
        if self.vehicle_input_enabled() && self.demo.is_none() {
            self.send_race_input(false);
        }
    }

    /// FPS mode owns keyboard/mouse input and sends `SET_FPS_INPUT`.
    fn handle_fps_key(&mut self, code: KeyCode, pressed: bool) {
        let Some(key) = key_from_code(code) else {
            return;
        };
        if self.fps_keys.set_key(key, pressed) {
            self.send_fps_input(true);
        }
    }

    fn handle_fps_fire(&mut self, pressed: bool) {
        if self.fps_keys.set_fire(pressed) {
            self.send_fps_input(true);
        }
    }

    /// Send the current FPS input. Look deltas are accumulated mouse counts and
    /// are cleared only after a successful send, so a dropped command does not
    /// lose a mouse movement.
    fn send_fps_input(&mut self, force: bool) {
        if !self.options.fps || self.demo.is_some() || !self.connected() {
            return;
        }
        if !force
            && self
                .fps_last_sent
                .is_some_and(|last| last.elapsed() < RACE_HEARTBEAT)
        {
            return;
        }
        let input = self
            .fps_keys
            .input(f64::from(self.fps_look_dx), -f64::from(self.fps_look_dy));
        let reset = self.fps_keys.reset_pending();
        let result = self
            .client
            .as_mut()
            .map(|client| client.send_fps_input(&input, reset));
        match result {
            Some(Ok(_)) => {
                if reset {
                    self.fps_keys.take_reset();
                }
                self.fps_last_sent = Some(Instant::now());
                self.fps_last_input = input;
                self.fps_look_dx = 0.0;
                self.fps_look_dy = 0.0;
            }
            Some(Err(SendError::Io(error))) => {
                self.last_error = Some(format!("send failed: {error}"));
                if let Some(client) = self.client.take() {
                    client.shutdown();
                }
            }
            Some(Err(error)) => eprintln!("fps input rejected: {error}"),
            None => {}
        }
    }

    fn poll_fps_input(&mut self) {
        if self.options.fps && self.demo.is_none() {
            self.send_fps_input(false);
        }
    }

    /// RPG mode owns keyboard/mouse input and sends `SET_RPG_INPUT`.
    fn handle_rpg_key(&mut self, code: KeyCode, pressed: bool) {
        let Some(key) = key_from_code(code) else {
            return;
        };
        if self.rpg_keys.set_key(key, pressed) {
            self.send_rpg_input(true);
        }
    }

    fn handle_rpg_mouse(&mut self, button: MouseButton, pressed: bool) {
        let pointer = match button {
            MouseButton::Left => Some(PointerButton::Left),
            MouseButton::Right => Some(PointerButton::Right),
            _ => None,
        };
        if let Some(pointer) = pointer {
            if self.rpg_keys.set_mouse(pointer, pressed) {
                self.send_rpg_input(true);
            }
        }
    }

    /// Send the current RPG input. Look deltas are accumulated mouse counts
    /// and are cleared only after a successful send.
    fn send_rpg_input(&mut self, force: bool) {
        if !self.options.rpg || self.demo.is_some() || !self.connected() {
            return;
        }
        if !force
            && self
                .rpg_last_sent
                .is_some_and(|last| last.elapsed() < RACE_HEARTBEAT)
        {
            return;
        }
        let input = self
            .rpg_keys
            .input(f64::from(self.rpg_look_dx), -f64::from(self.rpg_look_dy));
        let reset = self.rpg_keys.take_reset();
        let result = self
            .client
            .as_mut()
            .map(|client| client.send_rpg_input(&input, reset));
        match result {
            Some(Ok(_)) => {
                self.rpg_last_sent = Some(Instant::now());
                self.rpg_last_input = input;
                self.rpg_look_dx = 0.0;
                self.rpg_look_dy = 0.0;
            }
            Some(Err(SendError::Io(error))) => {
                self.last_error = Some(format!("send failed: {error}"));
                if let Some(client) = self.client.take() {
                    client.shutdown();
                }
            }
            Some(Err(error)) => eprintln!("rpg input rejected: {error}"),
            None => {}
        }
    }

    fn poll_rpg_input(&mut self) {
        if self.options.rpg && self.demo.is_none() {
            self.send_rpg_input(false);
        }
    }

    /// IRON YARD mode owns held keys and sends `SET_IRON_YARD_INPUT`. The key
    /// set is always the complete held set, so releases and focus loss clear
    /// stale input on the server.
    fn handle_iron_yard_key(&mut self, code: KeyCode, pressed: bool) {
        let Some(name) = iron_yard_code(code) else {
            return;
        };
        let changed = self.iron_yard_keys.set_key(name, pressed);
        if pressed {
            if let Some(action) = self.iron_yard_key_action(name) {
                self.send_iron_yard_action(&action);
            }
        }
        if changed {
            self.send_iron_yard_input(true);
        }
    }

    /// Contextual UI action for a key press, derived from the last `ironYardHud`.
    /// Driving keys are not turned into actions; only explicit menu verbs are.
    fn iron_yard_key_action(&self, name: &str) -> Option<IronYardAction> {
        let hud = self
            .live_state()
            .and_then(|state| state.snapshot.iron_yard_hud);
        iron_yard_key_action_for(name, hud.as_ref())
    }

    fn send_iron_yard_input(&mut self, force: bool) {
        if !self.options.iron_yard || self.demo.is_some() || !self.connected() {
            return;
        }
        if !force
            && self
                .iron_yard_last_sent
                .is_some_and(|last| last.elapsed() < RACE_HEARTBEAT)
        {
            return;
        }
        let keys = self.iron_yard_keys.keys();
        let result = self
            .client
            .as_mut()
            .map(|client| client.send_iron_yard_input(Some(&keys), None));
        match result {
            Some(Ok(_)) => self.iron_yard_last_sent = Some(Instant::now()),
            Some(Err(SendError::Io(error))) => {
                self.last_error = Some(format!("send failed: {error}"));
                if let Some(client) = self.client.take() {
                    client.shutdown();
                }
            }
            Some(Err(error)) => eprintln!("iron yard input rejected: {error}"),
            None => {}
        }
    }

    /// Hit-test the built-in IRON YARD overlay at the current cursor position.
    fn iron_yard_overlay_action_at_cursor(&self) -> Option<OverlayAction> {
        let state = self.live_state()?;
        let model = PresentationModel::from_state(&state);
        let atlas = self.hud_atlas.as_ref()?;
        let frame = build_overlay(&model, self.hud_size(), atlas);
        let (x, y) = self.hud_cursor();
        hit_test(&frame, x, y).cloned()
    }

    fn handle_iron_yard_mouse_press(&mut self) {
        match self.iron_yard_overlay_action_at_cursor() {
            Some(action @ OverlayAction::UiAction { .. }) => {
                if let Some(iy_action) = iron_yard_action_from_overlay(&action) {
                    self.send_iron_yard_action(&iy_action);
                    let muted = self
                        .live_state()
                        .and_then(|state| state.snapshot.iron_yard_hud)
                        .is_some_and(|hud| hud.muted);
                    if !muted {
                        self.audio.apply(&AudioCommand::PlayUi);
                    }
                }
                self.iron_yard_drag_x = None;
                self.request_redraw();
            }
            Some(_) => {
                self.iron_yard_drag_x = None;
            }
            None => {
                // Click on open 3D space in the shop starts drag-to-rotate.
                let in_shop = self
                    .live_state()
                    .and_then(|state| state.snapshot.iron_yard_hud)
                    .is_some_and(|hud| hud.state == "menu" && hud.mode == "shop");
                self.iron_yard_drag_x = if in_shop {
                    Some(self.hud_cursor().0)
                } else {
                    None
                };
            }
        }
    }

    fn send_iron_yard_action(&mut self, action: &IronYardAction) {
        if !self.options.iron_yard || self.demo.is_some() || !self.connected() {
            return;
        }
        let result = self
            .client
            .as_mut()
            .map(|client| client.send_iron_yard_input(None, Some(action)));
        match result {
            Some(Ok(_)) => self.iron_yard_last_sent = Some(Instant::now()),
            Some(Err(SendError::Io(error))) => {
                self.last_error = Some(format!("send failed: {error}"));
                if let Some(client) = self.client.take() {
                    client.shutdown();
                }
            }
            Some(Err(error)) => eprintln!("iron yard action rejected: {error}"),
            None => {}
        }
    }

    fn poll_iron_yard_input(&mut self) {
        if self.options.iron_yard && self.demo.is_none() {
            self.send_iron_yard_input(false);
        }
    }

    /// Poll the optional gamepad once per frame. A snapshot change is applied
    /// to the shared resolver immediately; in vehicle modes it also bypasses
    /// the heartbeat so a new button/axis value is not delayed.
    fn poll_gamepad(&mut self) {
        let state = self.gamepad.poll();
        if !self.input_map.update_gamepad(state) {
            return;
        }
        if self.vehicle_input_enabled() {
            let intent = self.input_map.vehicle_intent();
            if intent.reset || intent.input() != self.race_last_input {
                self.send_race_input(true);
            }
        }
    }

    /// HUD layout units: CSS-like logical pixels, so the B8 type scale matches
    /// the prototype on a scaled desktop. Clip-space output fills the physical
    /// surface regardless of this size.
    fn hud_size(&self) -> [u32; 2] {
        oncraft_wgpu_renderer::b8::layout_size(self.size, self.ui_scale)
    }

    /// Cursor in HUD layout units; winit reports the physical position.
    fn hud_cursor(&self) -> (f32, f32) {
        oncraft_wgpu_renderer::b8::layout_point(self.cursor, self.ui_scale)
    }

    fn overlay_action(
        &self,
        presentation: &PresentationModel,
    ) -> Option<oncraft_client_core::Action> {
        let atlas = self.hud_atlas.as_ref()?;
        let frame = build_overlay(presentation, self.hud_size(), atlas);
        let (x, y) = self.hud_cursor();
        match hit_test(&frame, x, y)? {
            OverlayAction::ChooseDialogue { choice_id } => {
                Some(oncraft_client_core::Action::ChooseDialogue {
                    choice_id: choice_id.clone(),
                })
            }
            OverlayAction::AcceptActivity { activity_id } => {
                Some(oncraft_client_core::Action::AcceptActivity {
                    activity_id: activity_id.clone(),
                })
            }
            OverlayAction::TurnInActivity { activity_id } => {
                Some(oncraft_client_core::Action::TurnInActivity {
                    activity_id: activity_id.clone(),
                })
            }
            OverlayAction::BuyItem { template_id } => {
                let quantity = if presentation.market_screen_open {
                    self.input.market_quantity.max(1)
                } else {
                    buy_quantity(presentation, template_id, self.shift)
                };
                Some(oncraft_client_core::Action::BuyItem {
                    template_id: template_id.clone(),
                    quantity,
                })
            }
            OverlayAction::SellItem { instance_id } => {
                Some(oncraft_client_core::Action::SellItem {
                    instance_id: instance_id.clone(),
                    quantity: 1,
                })
            }
            OverlayAction::Refuel => Some(oncraft_client_core::Action::Refuel),
            OverlayAction::ContextItem { .. } => None,
            OverlayAction::EnterFacility { facility_id } => {
                Some(oncraft_client_core::Action::EnterFacility {
                    facility_id: facility_id.clone(),
                })
            }
            OverlayAction::Takeoff => Some(oncraft_client_core::Action::Takeoff),
            OverlayAction::SelectSlot { .. }
            | OverlayAction::SelectMarketRow { .. }
            | OverlayAction::MarketQuantity { .. }
            | OverlayAction::SelectionPanel
            | OverlayAction::CloseSelection
            | OverlayAction::ModalBackdrop
            | OverlayAction::UiAction { .. } => None,
        }
    }

    fn handle_click(&mut self, button: PointerButton) {
        let Some(state) = self.live_state() else {
            return;
        };
        let presentation = self.with_context_menu(PresentationModel::from_state(&state));
        // HUD выше сцены: клик по реплике или активности не должен улетать
        // в автопилот под текстом.
        if button == PointerButton::Left {
            if let Some(index) = self.context_item_at(&presentation) {
                if let Some(action) = choose_context_item(&mut self.input, index) {
                    if self.send_actions(vec![action]) > 0 {
                        self.audio.apply(&AudioCommand::PlayUi);
                    }
                }
                return;
            }
            self.input.context_menu = None;
            if let Some(slot) = self.ship_slot_at(&presentation) {
                self.input.selected_slot = Some(slot);
                return;
            }
            if presentation.ship_screen_open {
                return;
            }
            if let Some(local) = self.market_local_at(&presentation) {
                match local {
                    OverlayAction::SelectMarketRow { index } => {
                        self.input.market_selected = index;
                    }
                    OverlayAction::MarketQuantity { delta } => {
                        let stock = presentation
                            .market
                            .as_ref()
                            .and_then(|market| market.offers.get(self.input.market_selected))
                            .and_then(|offer| offer.stock);
                        let cap = stock.unwrap_or(99).clamp(1, 99);
                        self.input.market_quantity =
                            (self.input.market_quantity + delta).clamp(1, cap);
                    }
                    _ => {}
                }
                return;
            }
            if presentation.market_screen_open {
                if let Some(action) = self.overlay_action(&presentation) {
                    if self.send_actions(vec![action]) > 0 {
                        self.audio.apply(&AudioCommand::PlayUi);
                    }
                }
                return;
            }
            if let Some(action) = self.overlay_action(&presentation) {
                if self.send_actions(vec![action]) > 0 {
                    self.audio.apply(&AudioCommand::PlayUi);
                }
                return;
            }
        }
        let camera = self.camera.view();
        let actions = actions_for_click(
            button,
            &state,
            &presentation,
            &camera,
            Click::new(
                self.cursor.0,
                self.cursor.1,
                self.size[0] as f32,
                self.size[1] as f32,
            ),
            &mut self.input,
        );
        if self.send_actions(actions) > 0 {
            self.audio.apply(&AudioCommand::PlayUi);
        }
    }

    /// Открытое контекстное меню — в presentation, чтобы overlay нарисовал и
    /// проверил его пункты тем же кодом, что и остальной HUD. ПКМ приходит в
    /// физических пикселях окна, а меню рисуется в логических единицах HUD.
    fn with_context_menu(&self, mut model: PresentationModel) -> PresentationModel {
        model.context_menu = self.input.context_menu.as_ref().map(|menu| {
            let (x, y) = oncraft_wgpu_renderer::b8::layout_point((menu.x, menu.y), self.ui_scale);
            ContextMenuView {
                x,
                y,
                items: menu_items(&menu.options),
            }
        });
        model.market_screen_open = self.input.market_screen;
        model.market_selected = self.input.market_selected;
        model.market_quantity = self.input.market_quantity.max(1);
        model.ship_screen_open = self.input.ship_screen;
        model.selected_slot = self.input.selected_slot.or_else(|| {
            // При открытии экрана показываем первый слот, а не пустую карточку.
            model
                .ship_screen_open
                .then(|| model.modules.first().map(|module| module.slot_index))
                .flatten()
        });
        model
    }

    /// Локальные клики рынка: выбор строки и количество.
    fn market_local_at(&self, presentation: &PresentationModel) -> Option<OverlayAction> {
        if !presentation.market_screen_open {
            return None;
        }
        let atlas = self.hud_atlas.as_ref()?;
        let frame = build_overlay(presentation, self.hud_size(), atlas);
        let (x, y) = self.hud_cursor();
        match hit_test(&frame, x, y)? {
            OverlayAction::SelectMarketRow { .. } | OverlayAction::MarketQuantity { .. } => {
                hit_test(&frame, x, y).cloned()
            }
            _ => None,
        }
    }

    /// Слот корабля под курсором на открытом экране корабля.
    fn ship_slot_at(&self, presentation: &PresentationModel) -> Option<i32> {
        if !presentation.ship_screen_open {
            return None;
        }
        let atlas = self.hud_atlas.as_ref()?;
        let frame = build_overlay(presentation, self.hud_size(), atlas);
        let (x, y) = self.hud_cursor();
        match hit_test(&frame, x, y)? {
            OverlayAction::SelectSlot { slot_index } => Some(*slot_index),
            _ => None,
        }
    }

    /// Номер пункта контекстного меню под курсором, если он там есть.
    fn context_item_at(&self, presentation: &PresentationModel) -> Option<usize> {
        presentation.context_menu.as_ref()?;
        let atlas = self.hud_atlas.as_ref()?;
        let frame = build_overlay(presentation, self.hud_size(), atlas);
        let (x, y) = self.hud_cursor();
        match hit_test(&frame, x, y)? {
            OverlayAction::ContextItem { index } => Some(*index),
            _ => None,
        }
    }

    fn zoom(&mut self, lines: f32) {
        if lines == 0.0 {
            return;
        }
        if let Some(orbit) = self.model_orbit.as_mut() {
            orbit.zoom(lines);
        } else {
            self.camera.set_zoom(self.camera.zoom * (1.0 - lines * 0.1));
        }
        if let Some(window) = &self.window {
            window.request_redraw();
        }
    }

    fn draw(&mut self, event_loop: &ActiveEventLoop) {
        self.refresh_rtt_preview();
        // Всё, что нужно кадру, собирается до заимствования рендерера:
        // так подготовка состояния и GPU-вызовы не смешиваются в одном borrow.
        let state = self.live_state();
        // Камера хранит зум, поворот и последний фокус; за игроком она
        // следует только когда он есть в снапшоте. Иначе экран без корабля
        // (планета, ангар, пустая система) прыгал бы в (0,0).
        let mut camera = self.camera.view();
        camera.view_width = self.size[0] as f32;
        camera.view_height = self.size[1] as f32;
        if let Some(state) = &state {
            if let Some(player) = state.snapshot.ships.iter().find(|ship| ship.player) {
                camera.focus_x = player.position.x;
                camera.focus_y = player.position.y;
                self.camera.focus_on(camera.focus_x, camera.focus_y);
            }
        }

        // Звук обновляется до заимствования рендерера: сцена выдаёт команды,
        // engine применяет их к устройству или Null. Состояние и звук не
        // смешиваются с GPU-вызовами.
        let now_nanos = self.started.elapsed().as_nanos().min(i64::MAX as u128) as i64;
        if let Some(state) = &state {
            for command in self.audio_scene.update(&state.snapshot, now_nanos) {
                self.audio.apply(&command);
            }
        } else {
            for command in self.audio_scene.clear() {
                self.audio.apply(&command);
            }
        }
        for command in self.audio_scene.sample(now_nanos) {
            self.audio.apply(&command);
        }

        // Floating origin is client-side state: world positions stay in f64,
        // and only a non-zero origin switches the renderer to the relative
        // path. The snapshot may advertise a fixed space unit; without one the
        // legacy arbitrary unit keeps the live image unchanged.
        let space_unit_meters = state
            .as_ref()
            .and_then(|state| state.snapshot.space_unit)
            .unwrap_or(0.0);
        let world_units_per_map_unit = if space_unit_meters > 0.0 {
            space_unit_meters
        } else {
            f64::from(MAP_TO_WORLD)
        };
        if let Some(state) = &state {
            // CHASE scenes are authored in world metres rather than map units:
            // rebase on the chase eye, not on the space camera focus.
            if let Some(eye) = scene_camera_eye_world(state) {
                self.floating_origin.update(eye);
            } else {
                let camera_world = WorldPosition::new(
                    f64::from(camera.focus_x) * world_units_per_map_unit,
                    0.0,
                    -f64::from(camera.focus_y) * world_units_per_map_unit,
                )
                .unwrap_or(WorldPosition::ZERO);
                self.floating_origin.update(camera_world);
            }
        } else {
            self.floating_origin.reset();
        }

        let (frame, presentation) = match &state {
            Some(state) => {
                self.input
                    .reconcile(state, &PresentationModel::from_state(state));
                let pending = pending_assignments(state, &mut self.input);
                self.send_actions(pending);
                (
                    frame_for(state, &camera),
                    Some(PresentationModel::from_state(state)),
                )
            }
            None => (oncraft_client_core::PreparedFrame::default(), None),
        };

        let now = Instant::now();
        let dt_seconds = self
            .hud_clock
            .map_or(0.0, |last| now.duration_since(last).as_secs_f32())
            .min(0.1);
        self.hud_clock = Some(now);
        let elapsed_seconds = self.started.elapsed().as_secs_f32();
        let presentation = presentation.map(|mut model| {
            model.motion = self.hud_motion.advance(&model, dt_seconds, elapsed_seconds);
            model
        });
        let mut presentation = presentation.map(|model| self.with_context_menu(model));

        let mut view = ViewDescription::new(camera, self.size[0], self.size[1]);
        view.elapsed_seconds = elapsed_seconds;
        view.space_unit_meters = space_unit_meters;
        view.render_origin = self.floating_origin.origin();
        let chase = state.as_ref().and_then(|state| {
            scene_camera_frame_for(
                state,
                self.size[0] as f32,
                self.size[1] as f32,
                self.floating_origin.origin(),
            )
        });
        if let Some(frame) = chase {
            view = view.with_camera_frame(frame);
        }
        if let Some(orbit) = &self.model_orbit {
            if let Some(frame) = orbit.frame(self.size[0], self.size[1]) {
                view = view.with_camera_frame(frame);
            }
        }
        if let Some(map2d) = &self.map2d {
            if let Some(frame) = map2d.camera_frame() {
                view = view.with_camera_frame(frame);
            }
        }
        self.last_view = Some(view);
        // Foreground overlays (document modal, context menu, ship/market
        // screen) own the `menu` input context; recompute right after the view
        // exists so action visibility is current for the next input event.
        self.sync_menu_context();
        // Цель под курсором: только в свободном космосе, когда не открыто
        // контекстное меню или полноэкранный экран. Проекция та же, что у
        // рендерера (`SpaceScene` с плавающим началом и активной единицей).
        presentation = presentation.map(|mut model| {
            let active = model.context_menu.is_none()
                && model.screen == Screen::Space
                && !model.ship_screen_open
                && !model.market_screen_open;
            model.hover = match (active, &state) {
                (true, Some(state)) => SpaceScene::new(view.render_origin, view.space_unit_meters)
                    .ok()
                    .and_then(|scene| {
                        hover_target_at(
                            &state.snapshot,
                            &camera,
                            Some(&scene),
                            self.hud_size(),
                            self.hud_cursor(),
                        )
                    }),
                _ => None,
            };
            model
        });
        let ui_frame = self.ui_frame(&view);
        // The built-in HUD is optional; input/context state in `presentation`
        // stays live so race actions and overlays keep working. In `--race`
        // only the race HUD (`raceHud` in the snapshot) may draw: an older
        // snapshot without it must never fall back to the spacecraft cockpit.
        if self.options.iron_yard {
            if let Some(hud) = state
                .as_ref()
                .and_then(|s| s.snapshot.iron_yard_hud.as_ref())
            {
                let sig = (hud.state.clone(), hud.mode.clone(), hud.heat_label.clone());
                if self.last_iy_hud_sig.as_ref() != Some(&sig) {
                    println!(
                        "iron-yard hud-state: state={} mode={} label=\"{}\" message=\"{}\" tick={}",
                        hud.state,
                        hud.mode,
                        hud.heat_label,
                        hud.message,
                        state.as_ref().map_or(0, |s| s.snapshot.tick),
                    );
                    self.last_iy_hud_sig = Some(sig);
                }
            }
        }
        let render_presentation = if self.options.hud {
            presentation.as_ref().filter(|model| {
                if self.options.race {
                    model.race_hud.is_some()
                } else if self.options.rpg {
                    model.rpg_hud.is_some()
                } else if self.options.iron_yard {
                    model.iron_yard_hud.is_some()
                } else {
                    true
                }
            })
        } else {
            None
        };
        let mut pbr = state.as_ref().and_then(|state| pbr_frame_for(state, &view));
        if self.options.fps {
            if let (Some(pbr), Some(frame)) = (pbr.as_mut(), chase) {
                pbr.draws.extend(fps_viewmodel_draws(&frame));
            }
        }
        if self.options.rpg {
            if let (Some(pbr), Some(frame)) = (pbr.as_mut(), chase) {
                let (swing, flash) = render_presentation
                    .as_ref()
                    .and_then(|model| model.rpg_hud.as_ref())
                    .map(|hud| (hud.viewmodel_swing as f32, hud.spell_flash as f32))
                    .unwrap_or((0.0, 0.0));
                pbr.draws.extend(rpg_viewmodel_draws(&frame, swing, flash));
            }
        }
        if let (Some(loaded), Some(playback)) = (
            self.options.model_scene.as_ref(),
            self.model_playback.as_mut(),
        ) {
            if loaded.animation.is_some() {
                playback.advance(dt_seconds);
            }
        }
        for model in &self.options.models {
            if model.loaded.animation.is_some() {
                if let Some(playback) = self.model_playbacks.get_mut(&model.id) {
                    playback.advance(dt_seconds);
                }
            }
        }
        if let Some(machine) = self.model_state_machine.as_mut() {
            if let Err(error) = machine.update(dt_seconds) {
                eprintln!("state-machine update skipped: {error}");
            }
        }
        for machine in self.model_state_machines.values_mut() {
            if let Err(error) = machine.update(dt_seconds) {
                eprintln!("state-machine update skipped: {error}");
            }
        }
        let scene_to_view = imported_scene_model_matrix(&view);
        let imported_skinned = match (
            self.options
                .model_scene
                .as_ref()
                .and_then(|loaded| loaded.animation.as_ref()),
            self.model_playback.as_ref(),
        ) {
            (Some(animation), Some(playback)) => match self.model_state_machine.as_ref() {
                Some(machine) => Some(playback.frame_with_sample(
                    animation,
                    machine.sample(),
                    false,
                    scene_to_view,
                )),
                None => Some(playback.frame_with_model(animation, scene_to_view)),
            },
            _ => None,
        };
        let snapshot_instances = state
            .as_ref()
            .and_then(|state| snapshot_model_instances_for(state, &view));
        let snapshot_static_instances = snapshot_instances.as_ref().map(|frame| {
            ModelInstanceFrame::with_instances(
                frame
                    .instances
                    .iter()
                    .map(|instance| instance.draw.clone())
                    .collect(),
            )
        });
        let named_skinned = animated_snapshot_instances_frame_with_state_machines(
            &self.options.models,
            &self.model_playbacks,
            &self.model_state_machines,
            snapshot_instances.as_ref(),
        );
        let attachment_instances = match (
            self.options
                .model_scene
                .as_ref()
                .and_then(|loaded| loaded.animation.as_ref()),
            self.model_playback.as_ref(),
        ) {
            (Some(animation), Some(playback)) if !self.options.attachments.is_empty() => {
                match self.model_state_machine.as_ref() {
                    Some(machine) => attachment_frame_with_sample(
                        animation,
                        machine.sample(),
                        false,
                        &self.options.attachments,
                    ),
                    None => attachment_frame(animation, playback, &self.options.attachments),
                }
            }
            _ => None,
        };
        let skinned = merge_skinned_frames([
            state
                .as_ref()
                .and_then(|state| skinned_frame_for(state, &view)),
            named_skinned,
            imported_skinned,
        ]);
        let mut model_instances = without_skinned_instances(
            merge_model_instance_frames(snapshot_static_instances, attachment_instances),
            &self.options.models,
        );
        let mut iron_yard_uploads = Vec::new();
        if let Some(iy) = self.iron_yard_world.as_mut() {
            if let Some(cam_frame) = chase {
                let scene = state
                    .as_ref()
                    .and_then(|state| state.snapshot.iron_yard_scene.as_ref());
                let iy_built = iy.build_instances(scene, &cam_frame);
                iron_yard_uploads = iy_built.model_uploads;
                model_instances =
                    merge_model_instance_frames(model_instances, Some(iy_built.model_instances));
            }
        }
        let particle_frame = state.as_ref().and_then(|state| {
            let context = ParticleAttachmentContext {
                models: &self.options.models,
                model_playbacks: &self.model_playbacks,
                model_scene: self.options.model_scene.as_ref(),
                model_scene_playback: self.model_playback.as_ref(),
                attachments: &self.options.attachments,
            };
            particle_frame_for(
                &state.snapshot,
                &self.options.particle_presets,
                state.snapshot.tick,
                &view,
                &context,
                ParticleLod::default(),
            )
        });
        let counts = FrameCounts {
            submitted: frame.input_count() as u64,
            visible: (frame.visible.len() + frame.bodies.len()) as u64,
            culled: frame.culled as u64,
        };

        // Run the egui UI before the renderer is borrowed, then let the
        // renderer hook paint it into the final target. When the UI is hidden
        // or disabled this reports `false` and the old call is used unchanged.
        let inline_ready = match (&self.window, &self.renderer) {
            (Some(window), Some(renderer)) => {
                let format = renderer.target_format();
                let size = renderer.size();
                self.debug.prepare_inline(window.as_ref(), size, format)
            }
            _ => false,
        };
        let frame_options = if particle_frame.is_some() {
            self.options.frame_options.with_particles()
        } else {
            self.options.frame_options
        };

        let render_result = {
            let Some(renderer) = self.renderer.as_mut() else {
                return;
            };
            renderer.set_extra_overlay(ui_frame);
            for (id, model_scene) in &iron_yard_uploads {
                if let Err(error) = renderer.upsert_model_asset(id, model_scene) {
                    eprintln!("iron-yard dynamic mesh upload failed ({id}): {error}");
                }
            }
            let instance_stats = renderer.set_model_instances(model_instances.as_ref());
            if self.frames == 0
                && (instance_stats.instances > 0
                    || instance_stats.skipped_unknown_models > 0
                    || instance_stats.skipped_instances > 0)
            {
                println!(
                    "model-instances: registered={} instances={} draws={} instance_draws={} triangles={} skipped_unknown={} skipped={}",
                    instance_stats.registered_models,
                    instance_stats.instances,
                    instance_stats.draw_calls,
                    instance_stats.instance_draws,
                    instance_stats.triangles,
                    instance_stats.skipped_unknown_models,
                    instance_stats.skipped_instances
                );
            }
            let overlay = if inline_ready {
                self.debug.inline_mut()
            } else {
                None
            };
            if let Some(overlay) = overlay {
                let mut paint = |target: OverlayTarget<'_>| {
                    overlay.paint(target);
                };
                renderer.render_with_presentation_and_pbr_and_skinned_and_overlay_particles_options(
                    &frame,
                    &view,
                    render_presentation,
                    pbr.as_ref(),
                    skinned.as_ref(),
                    particle_frame.as_ref(),
                    frame_options,
                    Some(&mut paint),
                )
            } else if skinned.is_some() {
                renderer.render_with_presentation_and_pbr_and_skinned_particles_options(
                    &frame,
                    &view,
                    render_presentation,
                    pbr.as_ref(),
                    skinned.as_ref(),
                    particle_frame.as_ref(),
                    frame_options,
                )
            } else {
                match pbr.as_ref() {
                    // An empty entity channel keeps the original call and image.
                    Some(pbr) => renderer.render_with_presentation_and_pbr_particles_options(
                        &frame,
                        &view,
                        render_presentation,
                        Some(pbr),
                        particle_frame.as_ref(),
                        frame_options,
                    ),
                    None => renderer.render_with_presentation_particles_options(
                        &frame,
                        &view,
                        render_presentation,
                        particle_frame.as_ref(),
                        frame_options,
                    ),
                }
            }
        };
        match render_result {
            Ok(timings) => {
                self.frames += 1;
                if self.debug.enabled() {
                    let delta = self
                        .debug_frame_clock
                        .map_or(Duration::ZERO, |last| now.saturating_duration_since(last));
                    self.debug_frame_clock = Some(now);
                    let info = self.renderer_info();
                    self.debug.observe_frame(delta, &timings, info);
                }
                if self.frames == 1 {
                    // Capture scripts wait for this line instead of guessing
                    // how long WARP needs to compile shaders and present.
                    eprintln!("window: first frame presented");
                }
                let gpu_ms = timings.gpu_total_ms.or_else(|| {
                    if timings.gpu_pass_ms.is_empty() {
                        None
                    } else {
                        Some(timings.gpu_pass_ms.values().sum())
                    }
                });
                let snapshot = self
                    .benchmark
                    .as_mut()
                    .and_then(|benchmark| benchmark.on_frame(Instant::now(), gpu_ms, counts));
                if let Some(snapshot) = snapshot {
                    self.finish_benchmark(&snapshot, event_loop);
                }
            }
            Err(error) if is_surface_recoverable(&error) => {
                if let Some(renderer) = self.renderer.as_mut() {
                    if let Err(reconfigure) = renderer.reconfigure_surface() {
                        self.startup_error = Some(reconfigure.into());
                        event_loop.exit();
                    } else {
                        // The egui painter may hold pipelines for the old
                        // attachment/extent; rebuild it on the next frame.
                        self.debug.reset_inline_gpu();
                    }
                }
            }
            Err(RenderError::Occluded | RenderError::SurfaceTimeout | RenderError::ZeroSize) => {}
            Err(error) => {
                self.startup_error = Some(error.into());
                event_loop.exit();
            }
        }
    }

    fn finish_benchmark(&mut self, snapshot: &BenchmarkSnapshot, event_loop: &ActiveEventLoop) {
        let Some(settings) = self.options.benchmark.as_ref() else {
            return;
        };
        let requested = self.options.renderer.requested_backend;
        let selection = self
            .adapter
            .as_ref()
            .map(|adapter| BackendSelection::new(requested, adapter.backend));
        let backend = selection
            .as_ref()
            .map(|selection| selection.actual_name().to_string())
            .unwrap_or_else(|| "unknown".to_string());
        let gpu = self
            .adapter
            .as_ref()
            .map(|adapter| adapter.name.clone())
            .unwrap_or_else(|| "unknown".to_string());
        let driver = self
            .adapter
            .as_ref()
            .map(|adapter| adapter.driver.as_str())
            .filter(|driver| !driver.is_empty());
        let fallback_used = selection
            .as_ref()
            .is_some_and(BackendSelection::fallback_used);
        let fallback_capabilities;
        let capabilities = match &self.adapter {
            Some(adapter) => &adapter.capabilities,
            None => {
                fallback_capabilities = BackendCapabilities::minimal();
                &fallback_capabilities
            }
        };
        let os = os_name();
        let meta = BenchmarkMetadata {
            backend: &backend,
            requested_backend: requested,
            scene: &settings.scene,
            seed: settings.seed,
            commit: env!("ONCRAFT_GIT_COMMIT"),
            os: &os,
            gpu: &gpu,
            driver,
            device_uuid: None,
            client_width: self.size[0],
            client_height: self.size[1],
            render_width: self.size[0],
            render_height: self.size[1],
            vsync: self.options.renderer.vsync,
            warmup_ms: settings.warmup.as_millis() as u64,
            capabilities,
            fallback_used,
        };
        match write_report(&settings.report, &meta, snapshot) {
            Ok(()) => {
                println!(
                    "benchmark: wrote {} frames={} durationMs={}",
                    settings.report.display(),
                    snapshot.frames,
                    snapshot.duration_ms
                );
                self.benchmark_written = Some(settings.report.clone());
            }
            Err(error) => self.startup_error = Some(WindowError::Benchmark(error)),
        }
        event_loop.exit();
    }
}

impl ApplicationHandler<ControlWake> for WindowApp {
    fn user_event(&mut self, _event_loop: &ActiveEventLoop, _event: ControlWake) {
        self.drain_control_requests();
    }

    fn suspended(&mut self, _event_loop: &ActiveEventLoop) {
        // Mobile/lifecycle: stop active drags and input on suspend.
        self.map2d_dragging = false;
        self.middle_dragging = false;
    }

    fn resumed(&mut self, event_loop: &ActiveEventLoop) {
        if self.window.is_some() {
            return;
        }
        let attributes = Window::default_attributes()
            .with_title("OnCraft — Rust/wgpu")
            .with_inner_size(PhysicalSize::new(self.options.width, self.options.height))
            .with_min_inner_size(LogicalSize::new(320, 200))
            .with_visible(!self.options.hidden);
        let window = match event_loop.create_window(attributes) {
            Ok(window) => Arc::new(window),
            Err(error) => {
                self.startup_error = Some(WindowError::Window(error.to_string()));
                event_loop.exit();
                return;
            }
        };
        if self.options.fps || self.options.rpg {
            if let Err(error) = window.set_cursor_grab(CursorGrabMode::Locked) {
                eprintln!("first-person cursor grab failed: {error}");
            }
            window.set_cursor_visible(false);
            event_loop.listen_device_events(DeviceEvents::Always);
        }

        let size = window.inner_size();
        let width = size.width.max(1);
        let height = size.height.max(1);
        let mut renderer = match WgpuRenderer::new_with_surface(
            self.options.renderer.clone(),
            window.clone(),
            width,
            height,
        ) {
            Ok(renderer) => renderer,
            Err(error) => {
                self.startup_error = Some(error.into());
                event_loop.exit();
                return;
            }
        };
        // B8 measures type in CSS pixels; the window reports physical pixels.
        // Lay the HUD out in logical units so a 125 % desktop keeps the same
        // type scale as the prototype instead of shrinking every run.
        self.ui_scale = window.scale_factor() as f32;
        renderer.set_ui_scale(self.ui_scale);
        renderer.set_ui_images(&self.options.ui_images);
        if !self.options.ui_images.is_empty() {
            println!(
                "ui-images: count={} bytes={}",
                self.options.ui_images.len(),
                self.options
                    .ui_images
                    .iter()
                    .map(OverlayImage::expected_len)
                    .sum::<u64>()
            );
        }
        if let Some(loaded) = &self.options.model_scene {
            let playback_scene = loaded.playback_scene();
            match renderer.set_model_scene(Some(&playback_scene)) {
                Ok(stats) => {
                    println!(
                        "model-scene: source={} nodes={} draws={} meshes={} materials={} textures={} vertices={} triangles={} texture_bytes={} animated_draws={} animated_vertices={} animated_triangles={} clips={}",
                        loaded.source.as_str(),
                        loaded.summary.source_nodes,
                        stats.draws,
                        stats.meshes,
                        stats.materials,
                        stats.textures,
                        stats.vertices,
                        stats.triangles,
                        stats.texture_bytes,
                        loaded.summary.animated_draws,
                        loaded.summary.animated_vertices,
                        loaded.summary.animated_triangles,
                        loaded.summary.animation_clips
                    );
                    for (index, material) in loaded.scene.materials.iter().enumerate() {
                        let name = loaded
                            .material_names
                            .get(index)
                            .and_then(|name| name.as_deref())
                            .unwrap_or("-");
                        println!(
                            "  material {index}: name={name} alpha={} cutoff={:.3} metallic={:.3} roughness={:.3}",
                            material.alpha_mode.as_str(),
                            material.alpha_cutoff,
                            material.metallic,
                            material.roughness
                        );
                    }
                    if let Some(animation) = &loaded.animation {
                        for (index, clip) in animation.clips().iter().enumerate() {
                            println!(
                                "  clip {index}: name={} duration={:.3}s",
                                clip.name, clip.duration
                            );
                        }
                        println!(
                            "animation controls: [ / ] clip, Space pause, R restart{}",
                            if animation.clips().is_empty() {
                                " (no clips; bind pose)"
                            } else {
                                ""
                            }
                        );
                    }
                }
                Err(error) => {
                    self.startup_error = Some(WindowError::ModelScene(error.to_string()));
                    event_loop.exit();
                    return;
                }
            }
        }

        for named in &self.options.models {
            // Skinned nodes are removed from the static registration: the
            // animation runtime draws them through `SkinnedFrame`, so keeping
            // the bind-pose copy would double-draw every character.
            let static_scene = named.loaded.playback_scene();
            if static_scene.draws.is_empty() {
                println!(
                    "model-asset-upload: id={} skipped (fully skinned; animated draws={})",
                    named.id, named.loaded.summary.animated_draws
                );
                continue;
            }
            match renderer.register_model_asset(&named.id, &static_scene) {
                Ok(stats) => println!(
                    "model-asset-upload: id={} draws={} meshes={} materials={} textures={} vertices={} triangles={}",
                    named.id,
                    stats.draws,
                    stats.meshes,
                    stats.materials,
                    stats.textures,
                    stats.vertices,
                    stats.triangles
                ),
                Err(error) => {
                    self.startup_error = Some(WindowError::ModelScene(error.to_string()));
                    event_loop.exit();
                    return;
                }
            }
        }
        for attachment in &self.options.attachments {
            match renderer
                .register_model_asset(&attachment.model.id, &attachment.model.loaded.scene)
            {
                Ok(stats) => println!(
                    "attachment-upload: bone={} id={} draws={} meshes={} materials={} textures={}",
                    attachment.bone,
                    attachment.model.id,
                    stats.draws,
                    stats.meshes,
                    stats.materials,
                    stats.textures
                ),
                Err(error) => {
                    self.startup_error = Some(WindowError::ModelScene(error.to_string()));
                    event_loop.exit();
                    return;
                }
            }
        }
        let scene_animation = self
            .options
            .model_scene
            .as_ref()
            .is_some_and(|loaded| loaded.animation.is_some());
        let named_animation = self
            .options
            .models
            .iter()
            .any(|model| model.loaded.animation.is_some());
        if scene_animation {
            println!("animation controls: [ / ] clip, Space pause, R restart (model-scene)");
        }
        if named_animation {
            println!("animation controls: [ / ] clip (named models switch together)");
        }

        let adapter = renderer.adapter_choice();
        println!(
            "renderer: backend={} adapter={} type={:?}",
            backend_name(adapter.backend),
            adapter.name,
            adapter.device_type
        );
        window.set_title(&format!(
            "OnCraft — Rust/wgpu {} — {}",
            backend_name(adapter.backend),
            adapter.name
        ));

        self.size = [width, height];
        self.camera.resize(width as f32, height as f32);
        if let Some(map2d) = &mut self.map2d {
            map2d.resize(width as f32, height as f32);
        }
        self.adapter = Some(adapter.clone());
        if let Some(iy) = self.iron_yard_world.as_ref() {
            let assets = iy.model_assets();
            let mut uploaded = 0u32;
            for (id, scene) in &assets {
                if let Err(error) = renderer.register_model_asset(id, scene) {
                    self.startup_error = Some(WindowError::ModelScene(format!(
                        "iron-yard model {id}: {error}"
                    )));
                    event_loop.exit();
                    return;
                }
                uploaded += 1;
            }
            println!("iron-yard: registered {uploaded} model assets for dynamic instances");
        }

        self.renderer = Some(renderer);
        self.window = Some(window.clone());
        if self.debug.enabled() {
            println!(
                "debug-ui: enabled ({} inspector, {DEBUG_TOGGLE_KEY} toggles; Esc hides)",
                if self.debug.uses_inline() {
                    "inline"
                } else {
                    "windowed"
                }
            );
            self.debug.ensure_window(event_loop);
        }
        // Hidden windows are not guaranteed to receive `RedrawRequested` on
        // every platform/compositor. Render one frame synchronously so a
        // hidden smoke run still exercises shaders, buffers and the frame
        // graph before the deadline closes the loop.
        if self.options.hidden {
            self.draw(event_loop);
        } else {
            window.request_redraw();
        }
        self.poll_connection();
    }

    fn device_event(
        &mut self,
        _event_loop: &ActiveEventLoop,
        _device_id: DeviceId,
        event: DeviceEvent,
    ) {
        if let DeviceEvent::MouseMotion { delta } = event {
            if self.options.fps {
                self.fps_look_dx += delta.0 as f32;
                self.fps_look_dy += delta.1 as f32;
            } else if self.options.rpg {
                self.rpg_look_dx += delta.0 as f32;
                self.rpg_look_dy += delta.1 as f32;
            }
        }
    }

    fn window_event(
        &mut self,
        event_loop: &ActiveEventLoop,
        window_id: WindowId,
        event: WindowEvent,
    ) {
        // The inspector has its own window and input stream. It never receives
        // vehicle events, and events it consumes stop there.
        if self.debug.owns_window(window_id) {
            self.debug.handle_event(&event);
            if event == WindowEvent::RedrawRequested {
                self.debug.render();
            }
            return;
        }
        // F1 is the only key the debug UI takes from the main window. It is
        // checked before the action/vehicle layouts so it cannot become a
        // gameplay command.
        if self.debug.enabled() && is_toggle_event(&event) {
            self.debug.toggle(event_loop);
            return;
        }
        // A rebind capture is modal: consume the next key before egui and the
        // vehicle layout, so it can never leak into `SET_VEHICLE_INPUT`.
        if key_owner(self.input_map.capture_pending(), false) == KeyOwner::RebindCapture {
            if let WindowEvent::KeyboardInput { event, .. } = &event {
                if event.state == ElementState::Pressed && !event.repeat {
                    if let PhysicalKey::Code(code) = event.physical_key {
                        if let Some(name) = key_code_name(code) {
                            self.input_map.finish_rebind(name);
                        } else {
                            self.input_map.cancel_rebind();
                        }
                    }
                }
                return;
            }
        }
        // Inline overlay: egui sees every main-window event first and keeps
        // only the ones it consumed (pointer inside a panel, text focus).
        // Unconsumed keys still drive the vehicle/HUD exactly as before.
        if self.debug.uses_inline() {
            if let Some(window) = self.window.clone() {
                let consumed = self.debug.handle_inline_event(window.as_ref(), &event);
                if key_owner(false, consumed) == KeyOwner::DebugUi {
                    return;
                }
            }
        }
        match event {
            WindowEvent::CloseRequested => event_loop.exit(),
            // Focus loss must not leave a held key feeding the car forever.
            WindowEvent::Focused(false) => {
                self.input_map.clear_held();
                self.input_router.focus_lost();
                self.fps_keys.clear_held();
                self.shift = false;
                self.alt = false;
                self.ctrl = false;
                self.middle_dragging = false;
                self.gizmo_drag = None;
                self.last_cursor_x = None;
                self.last_cursor_y = None;
                if self.options.rpg {
                    self.rpg_keys = RpgKeyState::default();
                    self.rpg_look_dx = 0.0;
                    self.rpg_look_dy = 0.0;
                    self.send_rpg_input(true);
                }
                if self.options.iron_yard {
                    // JS blur: release every key, then pause a running race.
                    self.iron_yard_keys = IronYardKeyState::default();
                    self.iron_yard_drag_x = None;
                    self.send_iron_yard_input(true);
                    if self
                        .live_state()
                        .and_then(|state| state.snapshot.iron_yard_hud)
                        .is_some_and(|hud| hud.state == "playing")
                    {
                        self.send_iron_yard_action(&IronYardAction::new("pause", None));
                    }
                }
                self.send_race_input(true);
                self.send_fps_input(true);
            }
            WindowEvent::Resized(size) => {
                let width = size.width.max(1);
                let height = size.height.max(1);
                self.size = [width, height];
                self.camera.resize(width as f32, height as f32);
                if let Some(map2d) = &mut self.map2d {
                    map2d.resize(width as f32, height as f32);
                }
                if let Some(renderer) = self.renderer.as_mut() {
                    if let Err(error) = renderer.resize(width, height) {
                        eprintln!("resize failed: {error}");
                    }
                }
            }
            WindowEvent::ScaleFactorChanged { scale_factor, .. } => {
                self.ui_scale = scale_factor as f32;
                if let Some(renderer) = self.renderer.as_mut() {
                    renderer.set_ui_scale(self.ui_scale);
                }
                if let Some(window) = self.window.as_ref() {
                    window.request_redraw();
                }
            }
            WindowEvent::ModifiersChanged(modifiers) => {
                self.shift = modifiers.state().shift_key();
                self.alt = modifiers.state().alt_key();
                self.ctrl = modifiers.state().control_key();
            }
            WindowEvent::Touch(touch) => {
                let pos = (touch.location.x as f32, touch.location.y as f32);
                let dx = self.last_cursor_x.map(|l| pos.0 - l);
                let dy = self.last_cursor_y.map(|l| pos.1 - l);
                self.cursor = pos;
                match touch.phase {
                    winit::event::TouchPhase::Started => {
                        if self.map2d.is_some() && !self.ui_pointer_state().consumes_press {
                            self.map2d_dragging = true;
                        }
                        self.last_cursor_x = Some(pos.0);
                        self.last_cursor_y = Some(pos.1);
                        self.request_redraw();
                    }
                    winit::event::TouchPhase::Moved => {
                        if self.map2d_dragging {
                            if let (Some(dx), Some(dy)) = (dx, dy) {
                                if let Some(map2d) = &mut self.map2d {
                                    map2d.pan_by_screen(dx, dy);
                                }
                            }
                        }
                        self.last_cursor_x = Some(pos.0);
                        self.last_cursor_y = Some(pos.1);
                        self.request_redraw();
                    }
                    winit::event::TouchPhase::Ended => {
                        if self.map2d_dragging {
                            self.map2d_dragging = false;
                        } else {
                            let _ = self.handle_ui_click();
                        }
                        self.last_cursor_x = Some(pos.0);
                        self.last_cursor_y = Some(pos.1);
                        self.request_redraw();
                    }
                    winit::event::TouchPhase::Cancelled => {
                        self.map2d_dragging = false;
                    }
                }
            }
            WindowEvent::CursorMoved { position, .. } => {
                if self.options.iron_yard {
                    self.cursor = (position.x as f32, position.y as f32);
                    self.last_cursor_x = Some(self.cursor.0);
                    self.last_cursor_y = Some(self.cursor.1);
                    if let Some(mut slider) = self.ui_interaction.active_slider().cloned() {
                        let (hx, _) = self.hud_cursor();
                        let v = Self::slider_value_from_cursor(
                            slider.min,
                            slider.max,
                            slider.step,
                            slider.track_x0,
                            slider.track_x1,
                            hx,
                        );
                        let value = format!("{}", v);
                        if slider.last_value.as_deref() != Some(value.as_str()) {
                            slider.last_value = Some(value.clone());
                            let out = if slider.template.is_empty() {
                                value.clone()
                            } else {
                                slider.template.replace("{value}", &value)
                            };
                            self.ui_interaction.set_active_slider(Some(slider.clone()));
                            self.forward_ui_action_to_host(&slider.action_id, Some(&out));
                        }
                    }
                    if let Some(last_lx) = self.iron_yard_drag_x {
                        let lx = self.hud_cursor().0;
                        let dx = lx - last_lx;
                        if dx.abs() >= 1.5 {
                            if let Some(hud) = self
                                .live_state()
                                .and_then(|state| state.snapshot.iron_yard_hud)
                            {
                                if hud.state == "menu" && hud.mode == "shop" {
                                    let deg = hud.angle_degrees + f64::from(dx) * 0.5;
                                    self.send_iron_yard_action(&IronYardAction::new(
                                        "turn",
                                        Some(deg),
                                    ));
                                }
                            }
                            self.iron_yard_drag_x = Some(lx);
                        }
                    }
                    self.request_redraw();
                    return;
                }
                if self.options.fps || self.options.rpg {
                    return;
                }
                let x = position.x as f32;
                let y = position.y as f32;
                self.cursor = (x, y);
                let dx = self.last_cursor_x.map(|last| x - last);
                let dy = self.last_cursor_y.map(|last| y - last);
                if self.ui_interaction.active_scroll().is_some() {
                    if self.ui_interaction.drag_active_scroll(self.hud_cursor().1) {
                        self.last_cursor_x = Some(x);
                        self.last_cursor_y = Some(y);
                        self.request_redraw();
                        return;
                    }
                }
                if let Some(mut slider) = self.ui_interaction.active_slider().cloned() {
                    let (hx, _) = self.hud_cursor();
                    let v = Self::slider_value_from_cursor(
                        slider.min,
                        slider.max,
                        slider.step,
                        slider.track_x0,
                        slider.track_x1,
                        hx,
                    );
                    let value = format!("{}", v);
                    if slider.last_value.as_deref() != Some(value.as_str()) {
                        slider.last_value = Some(value.clone());
                        let out = if slider.template.is_empty() {
                            value.clone()
                        } else {
                            slider.template.replace("{value}", &value)
                        };
                        self.ui_interaction.set_active_slider(Some(slider.clone()));
                        self.forward_ui_action_to_host(&slider.action_id, Some(&out));
                    }
                    self.last_cursor_x = Some(x);
                    self.last_cursor_y = Some(y);
                    self.request_redraw();
                    return;
                }
                if self.gizmo_drag.is_some() {
                    self.update_gizmo_drag();
                }
                // Right-button orbit starts only after the router's drag
                // threshold; a short press stays a pending context-menu click.
                match self.input_router.right_move((x, y)) {
                    RightMove::BeginDrag | RightMove::Dragging => {
                        if let (Some(dx), Some(dy)) = (dx, dy) {
                            if let Some(map2d) = &mut self.map2d {
                                map2d.pan_by_screen(dx, dy);
                            } else if let Some(orbit) = self.model_orbit.as_mut() {
                                orbit.rotate(dx, dy);
                            } else {
                                self.camera.rotate(dx * 0.01);
                            }
                        }
                    }
                    RightMove::Idle | RightMove::Pending => {}
                }
                if self.middle_dragging || self.map2d_dragging {
                    if let (Some(dx), Some(dy)) = (dx, dy) {
                        if let Some(map2d) = &mut self.map2d {
                            map2d.pan_by_screen(dx, dy);
                        } else if let Some(orbit) = self.model_orbit.as_mut() {
                            orbit.pan(dx, dy, self.size[0], self.size[1]);
                        }
                    }
                }
                self.last_cursor_x = Some(x);
                self.last_cursor_y = Some(y);
            }
            WindowEvent::MouseWheel { delta, .. } => {
                if self.map2d.is_some() {
                    let factor = match delta {
                        MouseScrollDelta::LineDelta(_, y) => {
                            if y > 0.0 {
                                1.1
                            } else {
                                0.9
                            }
                        }
                        MouseScrollDelta::PixelDelta(p) => {
                            if p.y > 0.0 {
                                1.1
                            } else {
                                0.9
                            }
                        }
                    };
                    let (cx, cy) = self.hud_cursor();
                    if let Some(map2d) = &mut self.map2d {
                        let _ = map2d.zoom_at(cx, cy, factor);
                    }
                    self.request_redraw();
                    return;
                }
                if self.options.iron_yard {
                    let step: f64 = match delta {
                        MouseScrollDelta::LineDelta(_, y) => f64::from(y.signum()),
                        MouseScrollDelta::PixelDelta(p) => (p.y / 40.0).signum(),
                    };
                    if step != 0.0 {
                        if let Some(hud) = self
                            .live_state()
                            .and_then(|state| state.snapshot.iron_yard_hud)
                        {
                            if hud.state == "menu" && hud.mode == "shop" {
                                let cur = hud
                                    .options
                                    .iter()
                                    .position(|o| o.chosen)
                                    .map_or(0, |i| i as i32);
                                let next = (cur + step as i32).clamp(0, 9);
                                if next != cur {
                                    self.send_iron_yard_action(&IronYardAction::new(
                                        format!("tune:{}:{}", hud.category, next),
                                        None,
                                    ));
                                }
                            }
                        }
                    }
                    return;
                }
                if self.options.fps || self.options.rpg {
                    return;
                }
                let lines = match delta {
                    MouseScrollDelta::LineDelta(_, y) => y,
                    MouseScrollDelta::PixelDelta(position) => position.y as f32 / 50.0,
                };
                if route_wheel(self.ui_pointer_state()) == InputLayer::Ui {
                    let _ = self.scroll_ui(lines);
                } else {
                    self.zoom(lines);
                }
            }
            WindowEvent::MouseInput { state, button, .. } => {
                if let Some(name) = mouse_button_name(button) {
                    self.input_map
                        .on_mouse_button(name, state == ElementState::Pressed);
                }
                if self.options.fps {
                    if button == MouseButton::Left {
                        self.handle_fps_fire(state == ElementState::Pressed);
                    }
                    return;
                }
                if self.options.rpg {
                    self.handle_rpg_mouse(button, state == ElementState::Pressed);
                    return;
                }
                if self.options.iron_yard {
                    if button == MouseButton::Left {
                        if state == ElementState::Pressed {
                            self.handle_iron_yard_mouse_press();
                        } else {
                            self.iron_yard_drag_x = None;
                            self.ui_interaction.set_active_slider(None);
                            self.ui_interaction.set_active_scroll(None);
                        }
                    }
                    return;
                }
                match button {
                    // Right button: click (context menu) vs drag (orbit) is
                    // separated by the router's movement threshold; a press
                    // over a consuming UI surface is suppressed completely.
                    MouseButton::Right if state == ElementState::Pressed => {
                        let over_ui = self.ui_pointer_state().consumes_press;
                        // The resolver saw the same press just above; only an
                        // active, non-shadowed `context_menu` binding turns a
                        // short right press into a click on release.
                        let context_click = self
                            .input_map
                            .resolver()
                            .action("context_menu")
                            .is_some_and(|action| action.was_pressed);
                        if self
                            .input_router
                            .right_press(self.cursor, over_ui, context_click)
                            == RightPress::Pending
                        {
                            self.gizmo_drag = None;
                            self.last_cursor_x = Some(self.cursor.0);
                            self.last_cursor_y = Some(self.cursor.1);
                        }
                    }
                    MouseButton::Right if state == ElementState::Released => {
                        match self.input_router.right_release() {
                            RightRelease::None => {}
                            RightRelease::Click => self.handle_click(PointerButton::Right),
                            RightRelease::EndDrag => self.request_redraw(),
                        }
                    }
                    // Middle button pans the model scene; in other modes it is
                    // unbound and the event stays free.
                    MouseButton::Middle if self.model_orbit.is_some() => {
                        self.middle_dragging = state == ElementState::Pressed;
                        if self.middle_dragging {
                            self.gizmo_drag = None;
                            self.last_cursor_x = Some(self.cursor.0);
                            self.last_cursor_y = Some(self.cursor.1);
                        }
                    }
                    MouseButton::Left if state == ElementState::Pressed => {
                        let ui = self.ui_pointer_state();
                        let select_pressed = self
                            .input_map
                            .resolver()
                            .action("select")
                            .is_some_and(|action| action.was_pressed);
                        let gizmo_hit = select_pressed
                            && self
                                .last_view
                                .as_ref()
                                .is_some_and(|view| self.gizmo_hover_axis(view).is_some());
                        let scene_pick_hit = select_pressed && self.scene_pick_consumes();
                        if self.map2d.is_some() && !ui.consumes_press {
                            self.map2d_dragging = true;
                            self.last_cursor_x = Some(self.cursor.0);
                            self.last_cursor_y = Some(self.cursor.1);
                        } else {
                            match route_primary_press(PrimaryHit {
                                ui_consumes_press: ui.consumes_press,
                                gizmo_hit,
                                scene_pick_hit,
                            }) {
                                InputLayer::Ui => {
                                    let _ = self.handle_ui_click();
                                }
                                InputLayer::Gizmo => {
                                    let _ = self.handle_gizmo_press();
                                }
                                InputLayer::ScenePick => {
                                    let _ = self.handle_scene_pick();
                                }
                                InputLayer::Hud => {
                                    if select_pressed {
                                        self.handle_click(PointerButton::Left);
                                    }
                                }
                                InputLayer::Camera => {}
                            }
                        }
                    }
                    MouseButton::Left if state == ElementState::Released => {
                        if self.ui_interaction.active_slider().is_some() {
                            self.ui_interaction.set_active_slider(None);
                        }
                        if self.ui_interaction.active_scroll().is_some() {
                            self.ui_interaction.set_active_scroll(None);
                        }
                        self.map2d_dragging = false;
                        if let Some(drag) = self.gizmo_drag.take() {
                            if let Some(origin) = self
                                .options
                                .model_scene
                                .as_ref()
                                .and_then(|loaded| loaded.scene.draws.get(drag.full))
                                .map(|draw| draw.model.w_axis.truncate())
                            {
                                println!(
                                    "editor: gizmo release draw={} position=({:.3},{:.3},{:.3})",
                                    drag.full, origin.x, origin.y, origin.z
                                );
                            }
                            self.request_redraw();
                        }
                    }
                    _ => {}
                }
                // Context menu/ship/market changes can toggle the menu context
                // immediately, without waiting for the next drawn frame.
                self.sync_menu_context();
            }
            WindowEvent::Ime(ime) => {
                if let Some(key) = self.ui_interaction.focused_input().map(str::to_owned) {
                    match ime {
                        winit::event::Ime::Preedit(text, _cursor) => {
                            if text.is_empty() {
                                self.ui_interaction.text_input_clear_preedit(&key);
                            } else {
                                self.ui_interaction.text_input_set_preedit(&key, &text);
                            }
                            self.request_redraw();
                        }
                        winit::event::Ime::Commit(text) => {
                            self.ui_interaction.text_input_clear_preedit(&key);
                            if !text.is_empty() {
                                self.ui_interaction.text_input_insert(&key, &text);
                            }
                            self.request_redraw();
                        }
                        winit::event::Ime::Disabled => {
                            self.ui_interaction.text_input_clear_preedit(&key);
                            self.request_redraw();
                        }
                        _ => {}
                    }
                }
            }
            WindowEvent::KeyboardInput { event, .. } => {
                if event.repeat {
                    return;
                }
                let pressed = event.state == ElementState::Pressed;
                if pressed && self.handle_focused_text_input(&event) {
                    self.sync_menu_context();
                    self.request_redraw();
                    return;
                }
                if let PhysicalKey::Code(code) = event.physical_key {
                    if self.options.fps {
                        self.handle_fps_key(code, pressed);
                    } else if self.options.rpg {
                        self.handle_rpg_key(code, pressed);
                    } else if self.options.iron_yard {
                        self.handle_iron_yard_key(code, pressed);
                    } else if self.vehicle_input_enabled() {
                        self.handle_vehicle_key(code, pressed);
                    } else if pressed
                        && !self.handle_editor_key(code)
                        && !self.handle_camera_key(code)
                        && !self.handle_ui_escape(code)
                        && !self.handle_animation_key(code)
                    {
                        self.handle_key(code);
                    }
                }
                // Escape can close a modal/window through the UI layer.
                self.sync_menu_context();
            }
            WindowEvent::RedrawRequested => self.draw(event_loop),
            _ => {}
        }
    }

    fn about_to_wait(&mut self, event_loop: &ActiveEventLoop) {
        if self
            .deadline
            .is_some_and(|deadline| Instant::now() >= deadline)
        {
            event_loop.exit();
            return;
        }
        self.poll_connection();
        self.poll_gamepad();
        self.poll_race_input();
        self.poll_fps_input();
        self.poll_rpg_input();
        self.poll_iron_yard_input();
        self.refresh_debug_data();
        self.debug.tick(event_loop);
        if let Some(window) = &self.window {
            window.request_redraw();
        }
        event_loop.set_control_flow(ControlFlow::WaitUntil(Instant::now() + FRAME_INTERVAL));
    }
}

/// Сколько экземпляров покупает клик. Shift — единственный ускоритель,
/// и он подписан в HUD. Количество урезается по stock и кредитам, чтобы не
/// отправлять команду, которую клиент заведомо отклонит.
fn buy_quantity(presentation: &PresentationModel, template_id: &str, shift: bool) -> i32 {
    let requested = if shift { 5 } else { 1 };
    let Some(offer) = presentation.market.as_ref().and_then(|market| {
        market
            .offers
            .iter()
            .find(|offer| offer.template_id == template_id)
    }) else {
        return requested;
    };
    let mut quantity = requested;
    if let Some(stock) = offer.stock {
        quantity = quantity.min(stock.max(0));
    }
    if offer.price > 0 {
        if let Some(credits) = presentation.credits {
            quantity = quantity.min((credits / offer.price).max(0) as i32);
        }
    }
    quantity.max(1)
}

/// Map a rendered hit region to the narrow set exposed by the control endpoint.
///
/// Gameplay actions are ignored on purpose; see [`WindowApp::control_listing`].
fn control_action_from_region(region: &HitRegion) -> Option<ControlAction> {
    match &region.action {
        OverlayAction::UiAction { id, payload } => Some(ControlAction {
            id: id.clone(),
            payload: payload.clone(),
            rect: region.rect,
            source: ActionSource::Document,
        }),
        OverlayAction::CloseSelection => Some(ControlAction {
            id: "close-selection".to_string(),
            payload: None,
            rect: region.rect,
            source: ActionSource::Builtin,
        }),
        _ => None,
    }
}

/// winit-клавиша в независимый [`Key`].
fn action_label(action: &oncraft_client_core::Action) -> String {
    use oncraft_client_core::Action;
    match action {
        Action::StartTurn => "START_TURN",
        Action::SetAutopilot { .. } => "SET_AUTOPILOT",
        Action::Hyperjump { .. } => "HYPERJUMP",
        Action::StartCombat { .. } => "START_COMBAT",
        Action::EndCombat => "END_COMBAT",
        Action::SetWeaponTarget { .. } => "SET_WEAPON_TARGET",
        Action::ClearWeaponTarget { .. } => "CLEAR_WEAPON_TARGET",
        Action::RequestLanding { .. } => "REQUEST_LANDING",
        Action::CompleteLanding { .. } => "COMPLETE_LANDING",
        Action::Takeoff => "TAKEOFF",
        Action::EnterFacility { .. } => "ENTER_FACILITY",
        Action::LeaveFacility => "LEAVE_FACILITY",
        Action::StartHubDialogue => "START_HUB_DIALOGUE",
        Action::ChooseDialogue { .. } => "CHOOSE_DIALOGUE",
        Action::CloseDialogue => "CLOSE_DIALOGUE",
        Action::AcceptActivity { .. } => "ACCEPT_ACTIVITY",
        Action::ChooseActivity { .. } => "CHOOSE_ACTIVITY",
        Action::TurnInActivity { .. } => "TURN_IN_ACTIVITY",
        Action::BuyItem { .. } => "BUY_ITEM",
        Action::SellItem { .. } => "SELL_ITEM",
        Action::Refuel => "REFUEL",
    }
    .to_string()
}

fn key_from_code(code: KeyCode) -> Option<Key> {
    match code {
        KeyCode::Space => Some(Key::Space),
        KeyCode::KeyA => Some(Key::A),
        KeyCode::KeyW => Some(Key::W),
        KeyCode::KeyS => Some(Key::S),
        KeyCode::KeyD => Some(Key::D),
        KeyCode::KeyR => Some(Key::R),
        KeyCode::KeyC => Some(Key::C),
        KeyCode::KeyX => Some(Key::X),
        KeyCode::KeyL => Some(Key::L),
        KeyCode::KeyT => Some(Key::T),
        KeyCode::KeyJ => Some(Key::J),
        KeyCode::KeyM => Some(Key::M),
        KeyCode::KeyF => Some(Key::F),
        KeyCode::KeyQ => Some(Key::Q),
        KeyCode::KeyE => Some(Key::E),
        KeyCode::ShiftLeft | KeyCode::ShiftRight => Some(Key::Shift),
        KeyCode::ControlLeft | KeyCode::ControlRight => Some(Key::Control),
        KeyCode::Escape => Some(Key::Escape),
        KeyCode::Enter | KeyCode::NumpadEnter => Some(Key::Enter),
        KeyCode::Tab => Some(Key::Tab),
        KeyCode::ArrowUp => Some(Key::Up),
        KeyCode::ArrowDown => Some(Key::Down),
        KeyCode::ArrowLeft => Some(Key::Left),
        KeyCode::ArrowRight => Some(Key::Right),
        KeyCode::Digit1 => Some(Key::Digit(1)),
        KeyCode::Digit2 => Some(Key::Digit(2)),
        KeyCode::Digit3 => Some(Key::Digit(3)),
        KeyCode::Digit4 => Some(Key::Digit(4)),
        KeyCode::Digit5 => Some(Key::Digit(5)),
        KeyCode::Digit6 => Some(Key::Digit(6)),
        KeyCode::Digit7 => Some(Key::Digit(7)),
        KeyCode::Digit8 => Some(Key::Digit(8)),
        KeyCode::Digit9 => Some(Key::Digit(9)),
        KeyCode::Numpad1 => Some(Key::Digit(1)),
        KeyCode::Numpad2 => Some(Key::Digit(2)),
        KeyCode::Numpad3 => Some(Key::Digit(3)),
        KeyCode::Numpad4 => Some(Key::Digit(4)),
        KeyCode::Numpad5 => Some(Key::Digit(5)),
        KeyCode::Numpad6 => Some(Key::Digit(6)),
        KeyCode::Numpad7 => Some(Key::Digit(7)),
        KeyCode::Numpad8 => Some(Key::Digit(8)),
        KeyCode::Numpad9 => Some(Key::Digit(9)),
        _ => None,
    }
}

/// Map a physical key to the JS `KeyboardEvent.code` string expected by the
/// IRON YARD demo's `SET_IRON_YARD_INPUT` held-key set.
fn iron_yard_code(code: KeyCode) -> Option<&'static str> {
    match code {
        KeyCode::KeyW => Some("KeyW"),
        KeyCode::KeyA => Some("KeyA"),
        KeyCode::KeyS => Some("KeyS"),
        KeyCode::KeyD => Some("KeyD"),
        KeyCode::KeyR => Some("KeyR"),
        KeyCode::KeyP => Some("KeyP"),
        KeyCode::KeyQ => Some("KeyQ"),
        KeyCode::KeyE => Some("KeyE"),
        KeyCode::KeyT => Some("KeyT"),
        KeyCode::KeyB => Some("KeyB"),
        KeyCode::KeyM => Some("KeyM"),
        KeyCode::KeyK => Some("KeyK"),
        KeyCode::Space => Some("Space"),
        KeyCode::ShiftLeft => Some("ShiftLeft"),
        KeyCode::ShiftRight => Some("ShiftRight"),
        KeyCode::ArrowLeft => Some("ArrowLeft"),
        KeyCode::ArrowRight => Some("ArrowRight"),
        KeyCode::ArrowUp => Some("ArrowUp"),
        KeyCode::ArrowDown => Some("ArrowDown"),
        KeyCode::Enter | KeyCode::NumpadEnter => Some("Enter"),
        KeyCode::Escape => Some("Escape"),
        KeyCode::Digit1 => Some("Digit1"),
        KeyCode::Digit2 => Some("Digit2"),
        KeyCode::Digit3 => Some("Digit3"),
        KeyCode::Digit4 => Some("Digit4"),
        KeyCode::Digit5 => Some("Digit5"),
        KeyCode::Digit6 => Some("Digit6"),
        KeyCode::Digit7 => Some("Digit7"),
        KeyCode::Digit8 => Some("Digit8"),
        KeyCode::Digit9 => Some("Digit9"),
        _ => None,
    }
}

/// Zero-based index for `Digit1`..`Digit9`, used by `pick` and `angleTest`.
/// Contextual discrete menu action for a pressed IRON YARD key, derived purely
/// from HUD state. Driving/pause/reset keys that simulation `keyDown` already
/// handles (`KeyP`, `KeyR`) are intentionally not turned into actions here to
/// avoid firing a command twice.
fn iron_yard_key_action_for(
    name: &str,
    hud: Option<&oncraft_protocol::RenderIronYardHud>,
) -> Option<IronYardAction> {
    let state = hud.as_ref().map(|hud| hud.state.as_str()).unwrap_or("");
    let mode = hud.as_ref().map(|hud| hud.mode.as_str()).unwrap_or("");
    match name {
        "KeyM" => Some(IronYardAction::new("sound", None)),
        "KeyK" => Some(IronYardAction::new("kick", None)),
        "KeyQ" if state == "menu" && mode == "shop" => {
            let cat = hud.map_or(0, |h| h.category);
            Some(IronYardAction::new(
                format!("category:{}", (cat + 18) % 19),
                None,
            ))
        }
        "KeyE" if state == "menu" && mode == "shop" => {
            let cat = hud.map_or(0, |h| h.category);
            Some(IronYardAction::new(
                format!("category:{}", (cat + 1) % 19),
                None,
            ))
        }
        "KeyW" | "ArrowUp" if state == "menu" && mode == "shop" => {
            let hud = hud?;
            let cur = hud
                .options
                .iter()
                .position(|o| o.chosen)
                .map_or(0, |i| i as i32);
            let next = (cur + 9) % 10;
            Some(IronYardAction::new(
                format!("tune:{}:{}", hud.category, next),
                None,
            ))
        }
        "KeyS" | "ArrowDown" if state == "menu" && mode == "shop" => {
            let hud = hud?;
            let cur = hud
                .options
                .iter()
                .position(|o| o.chosen)
                .map_or(0, |i| i as i32);
            let next = (cur + 1) % 10;
            Some(IronYardAction::new(
                format!("tune:{}:{}", hud.category, next),
                None,
            ))
        }
        "KeyA" | "ArrowLeft" if state == "menu" && mode == "shop" => {
            let deg = hud.map_or(0.0, |h| h.angle_degrees) - 25.0;
            Some(IronYardAction::new("turn", Some(deg)))
        }
        "KeyD" | "ArrowRight" if state == "menu" && mode == "shop" => {
            let deg = hud.map_or(0.0, |h| h.angle_degrees) + 25.0;
            Some(IronYardAction::new("turn", Some(deg)))
        }
        // Speed and angle controls are drawn in both crash-test ("test") and lab
        // ("inspect") menus; W/Up/Right step speed up, S/Down/Left step down.
        "KeyW" | "ArrowUp" | "ArrowRight" if state == "menu" && mode != "shop" => {
            let speeds = [25, 45, 65, 90];
            let cur_v = hud.map_or(45, |h| h.velocity_kmh);
            let idx = speeds.iter().position(|&v| v == cur_v).unwrap_or(1);
            Some(IronYardAction::new(
                format!("velocity:{}", speeds[(idx + 1) % 4]),
                None,
            ))
        }
        "KeyS" | "ArrowDown" | "ArrowLeft" if state == "menu" && mode != "shop" => {
            let speeds = [25, 45, 65, 90];
            let cur_v = hud.map_or(45, |h| h.velocity_kmh);
            let idx = speeds.iter().position(|&v| v == cur_v).unwrap_or(1);
            Some(IronYardAction::new(
                format!("velocity:{}", speeds[(idx + 3) % 4]),
                None,
            ))
        }
        "Escape" if state == "playing" => Some(IronYardAction::new("pause", None)),
        "Escape" if state == "paused" => Some(IronYardAction::new("again", None)),
        "KeyB" | "Escape" if state == "over" => Some(IronYardAction::new("back", None)),
        "KeyT" if state == "menu" => Some(IronYardAction::new("test", None)),
        "KeyB" | "Escape" if state == "menu" && mode != "shop" => {
            Some(IronYardAction::new("back", None))
        }
        "Enter" => match (state, mode) {
            ("menu", "shop") => Some(IronYardAction::new("go", None)),
            ("menu", _) if hud.is_some_and(|hud| hud.strike_enabled) => {
                Some(IronYardAction::new("strike", None))
            }
            ("over", _) | ("paused", _) => Some(IronYardAction::new("again", None)),
            _ => None,
        },
        name if state == "menu" && mode == "shop" => {
            iron_yard_digit(name).map(|index| IronYardAction::new("pick", Some(f64::from(index))))
        }
        name if state == "menu" && mode != "shop" => iron_yard_digit(name)
            .map(|index| IronYardAction::new("angleTest", Some(f64::from(index)))),
        _ => None,
    }
}

/// Map a clickable overlay action to an IRON YARD UI command.
/// Only `UiAction` with id `"iron_yard"` and a non-empty payload is routed;
/// gameplay keyboard/drive input never travels through this path.
fn iron_yard_action_from_overlay(action: &OverlayAction) -> Option<IronYardAction> {
    if let OverlayAction::UiAction { id, payload } = action {
        if id == "iron_yard" {
            let raw = payload.as_deref()?.trim();
            if !raw.is_empty() {
                return Some(IronYardAction::new(raw.to_string(), None));
            }
        }
    }
    None
}

fn iron_yard_digit(name: &str) -> Option<u32> {
    let digit = name.strip_prefix("Digit")?;
    let n: u32 = digit.parse().ok()?;
    if (1..=9).contains(&n) {
        Some(n - 1)
    } else {
        None
    }
}

/// Разобрать backend из строки CLI.
pub fn parse_backend(value: &str) -> Option<NativeBackend> {
    NativeBackend::parse(value)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn default_window_requests_auto_backend_and_vsync() {
        let options = WindowOptions::default();
        assert_eq!(1280, options.width);
        assert_eq!(720, options.height);
        assert_eq!(NativeBackend::Auto, options.renderer.requested_backend);
        assert!(options.renderer.vsync);
        assert!(!options.renderer.force_fallback_adapter);
        assert!(options.demo.is_none());
        assert!(!options.race);
        assert!(!options.fps);
        assert!(!options.rpg);
        assert!(options.hud);
        assert_eq!(FrameOptions::FXAA, options.frame_options);
        assert_eq!(
            oncraft_wgpu_renderer::SkyMode::Space,
            options.renderer.sky_mode
        );
        assert!(!options.net_input);
        assert!(!options.hidden);
        assert!(options.exit_after.is_none());
        assert!(options.input_map.is_none());
        assert!(options.particle_presets.is_empty());
    }

    #[test]
    fn iron_yard_mode_maps_js_codes() {
        assert_eq!(Some("KeyW"), iron_yard_code(KeyCode::KeyW));
        assert_eq!(Some("ShiftLeft"), iron_yard_code(KeyCode::ShiftLeft));
        assert_eq!(Some("Digit3"), iron_yard_code(KeyCode::Digit3));
        assert_eq!(Some("Enter"), iron_yard_code(KeyCode::NumpadEnter));
        assert_eq!(None, iron_yard_code(KeyCode::F12));
        assert_eq!(Some(0), iron_yard_digit("Digit1"));
        assert_eq!(Some(8), iron_yard_digit("Digit9"));
        assert_eq!(None, iron_yard_digit("Digit0"));
        assert_eq!(None, iron_yard_digit("Key1"));
    }

    #[test]
    fn net_input_options_are_independent_of_race_mode() {
        let options = WindowOptions {
            net_input: true,
            ..WindowOptions::default()
        };
        assert!(options.net_input);
        assert!(!options.race, "net-input must not enable race assumptions");
    }

    #[test]
    fn ui_click_results_never_leak_to_gameplay_except_ignored() {
        assert!(!ui_click_consumed(&UiClickResult::Ignored));
        for result in [
            UiClickResult::Consumed,
            UiClickResult::Action(OverlayAction::SelectionPanel),
            UiClickResult::Action(OverlayAction::ModalBackdrop),
            UiClickResult::Action(OverlayAction::CloseSelection),
            UiClickResult::Action(OverlayAction::UiAction {
                id: "nudge".to_string(),
                payload: None,
            }),
            UiClickResult::Action(OverlayAction::ContextItem { index: 0 }),
        ] {
            assert!(
                ui_click_consumed(&result),
                "{result:?} must remain UI-owned"
            );
        }
    }

    #[test]
    fn control_action_mapping_exposes_document_actions_and_builtin_close_only() {
        let document = HitRegion {
            rect: [1.0, 2.0, 3.0, 4.0],
            action: OverlayAction::UiAction {
                id: "nudge".to_string(),
                payload: Some("x".to_string()),
            },
        };
        let action = control_action_from_region(&document).expect("document action");
        assert_eq!("nudge", action.id);
        assert_eq!(Some("x".to_string()), action.payload);
        assert_eq!([1.0, 2.0, 3.0, 4.0], action.rect);
        assert_eq!(ActionSource::Document, action.source);

        let close = HitRegion {
            rect: [5.0, 6.0, 7.0, 8.0],
            action: OverlayAction::CloseSelection,
        };
        let action = control_action_from_region(&close).expect("builtin close action");
        assert_eq!("close-selection", action.id);
        assert_eq!(None, action.payload);
        assert_eq!([5.0, 6.0, 7.0, 8.0], action.rect);
        assert_eq!(ActionSource::Builtin, action.source);

        let buy = HitRegion {
            rect: [0.0, 0.0, 1.0, 1.0],
            action: OverlayAction::BuyItem {
                template_id: "laser".to_string(),
            },
        };
        assert!(control_action_from_region(&buy).is_none());
    }

    #[test]
    fn key_codes_map_to_the_lwjgl_layout() {
        assert_eq!(Some(Key::Space), key_from_code(KeyCode::Space));
        assert_eq!(Some(Key::A), key_from_code(KeyCode::KeyA));
        assert_eq!(Some(Key::W), key_from_code(KeyCode::KeyW));
        assert_eq!(Some(Key::S), key_from_code(KeyCode::KeyS));
        assert_eq!(Some(Key::D), key_from_code(KeyCode::KeyD));
        assert_eq!(Some(Key::R), key_from_code(KeyCode::KeyR));
        assert_eq!(Some(Key::Digit(5)), key_from_code(KeyCode::Digit5));
        assert_eq!(Some(Key::Digit(5)), key_from_code(KeyCode::Numpad5));
        assert_eq!(Some(Key::Enter), key_from_code(KeyCode::NumpadEnter));
        assert_eq!(Some(Key::Q), key_from_code(KeyCode::KeyQ));
        assert_eq!(Some(Key::E), key_from_code(KeyCode::KeyE));
        assert_eq!(None, key_from_code(KeyCode::KeyZ));
    }

    #[test]
    fn shift_buy_uses_a_visible_stack_size_and_respects_stock_and_credits() {
        use oncraft_client_core::{MarketView, OfferView};

        let model = |stock: Option<i32>, credits: Option<i64>, price: i64| PresentationModel {
            credits,
            market: Some(MarketView {
                offers: vec![OfferView {
                    template_id: "laser".to_string(),
                    kind: "module".to_string(),
                    price,
                    owned_count: 0,
                    can_buy: true,
                    stock,
                    sell_price: 0,
                    sellable_instance_ids: Vec::new(),
                }],
            }),
            ..PresentationModel::default()
        };

        let plenty = model(None, Some(1000), 10);
        assert_eq!(1, buy_quantity(&plenty, "laser", false));
        assert_eq!(5, buy_quantity(&plenty, "laser", true));
        assert_eq!(
            2,
            buy_quantity(&model(Some(2), Some(1000), 10), "laser", true)
        );
        assert_eq!(
            2,
            buy_quantity(&model(Some(10), Some(100), 50), "laser", true)
        );
        assert_eq!(5, buy_quantity(&plenty, "missing", true));
    }

    #[test]
    fn backend_names_are_strictly_validated() {
        assert_eq!(Some(NativeBackend::Dx12), parse_backend("d3d12"));
        assert_eq!(Some(NativeBackend::Gl), parse_backend("opengl"));
        assert_eq!(None, parse_backend("metal"));
    }

    #[test]
    fn embedded_demo_scene_places_the_player_near_earth() {
        let state = load_demo_state(None).expect("embedded demo scene parses");
        let player = state
            .snapshot
            .ships
            .iter()
            .find(|ship| ship.player)
            .expect("demo has a player ship");
        assert_eq!((740.0, 442.0), (player.position.x, player.position.y));
        let earth = state
            .snapshot
            .bodies
            .iter()
            .find(|body| body.id == "earth")
            .expect("demo has Earth");
        assert_eq!((740.0, 500.0), (earth.position.x, earth.position.y));
        assert_eq!(50.0, earth.radius);
    }

    #[test]
    fn scene_pick_index_covers_imported_draws() {
        let path = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../fixtures/model-scene/scene.json");
        let loaded = crate::model_scene::load_model_scene(&path).expect("fixture loads");
        let index = ScenePickIndex::from_loaded(&loaded);
        assert_eq!(loaded.scene.draws.len(), index.draws.len());
        assert!(index.draws.iter().all(|draw| {
            draw.aabb.min.is_finite()
                && draw.aabb.max.is_finite()
                && draw.aabb.min.x <= draw.aabb.max.x
                && draw.aabb.min.y <= draw.aabb.max.y
                && draw.aabb.min.z <= draw.aabb.max.z
        }));
        // The child cube is translated to +2.4 on X, so its AABB centre is
        // clearly to the right of the root cube.
        let root = index.draws[0].aabb.center();
        let child = index.draws[1].aabb.center();
        assert!(child.x > root.x + 1.0);
    }

    #[test]
    fn picking_the_child_cube_centre_returns_its_draw() {
        let path = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../fixtures/model-scene/scene.json");
        let loaded = crate::model_scene::load_model_scene(&path).expect("fixture loads");
        let index = ScenePickIndex::from_loaded(&loaded);
        let camera = ModelSceneCamera::fit(loaded.bounds, None, ModelCameraMode::Orbit, None);
        let frame = camera.frame(1280, 720).expect("frame");
        let child = index.draws[1].aabb;
        let rect = child
            .screen_rect(frame.view_proj, frame.eye, 1280.0, 720.0)
            .expect("child on screen");
        let x = (rect[0] + rect[2]) * 0.5;
        let y = (rect[1] + rect[3]) * 0.5;
        let ray = screen_ray(frame.view_proj, frame.eye, x, y, 1280.0, 720.0).expect("ray");
        let (hit, _) =
            closest(&ray, index.draws.iter().map(|draw| (draw.index, draw.aabb))).expect("hit");
        assert_eq!(1, hit, "the offset child cube wins at its centre");
    }

    #[test]
    fn demo_scene_rejects_non_snapshot_messages_and_missing_files() {
        let command =
            std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/command-v1.json");
        assert!(load_demo_state(Some(&command)).is_err());
        assert!(load_demo_state(Some(std::path::Path::new("missing-scene.json"))).is_err());
    }

    #[test]
    fn model_scene_camera_frames_millimetre_parts() {
        let bounds = ModelSceneBounds {
            min: [-0.02, -0.002, -0.01],
            max: [0.02, 0.002, 0.01],
        };
        let camera = ModelSceneCamera::fit(bounds, None, ModelCameraMode::Orbit, None);
        assert!(
            camera.distance > 0.0 && camera.distance < 0.1,
            "distance {}",
            camera.distance
        );
        let frame = camera.frame(1280, 720).expect("frame");
        assert!(
            frame.near > 0.0 && frame.near < 1.0e-3,
            "near {}",
            frame.near
        );
        assert!(frame.far > frame.near);
        assert!((frame.eye.distance(camera.target) - camera.distance).abs() < 1e-4);
        let clip = frame.view_proj * frame.render_point(camera.target).extend(1.0);
        let ndc = clip.truncate() / clip.w;
        assert!(
            ndc.x.abs() < 1e-4 && ndc.y.abs() < 1e-4,
            "target should be centred: {ndc:?}"
        );
        // Skinned draws use the camera-relative scene matrix; the model-scene
        // renderer applies the same `-eye` translation to world-space draws.
        let view =
            ViewDescription::new(OrbitCamera::default().view(), 1280, 720).with_camera_frame(frame);
        let model = imported_scene_model_matrix(&view);
        assert!(
            (model.w_axis.truncate() + frame.eye).length() < 1e-4,
            "scene translation must match -eye"
        );
    }

    #[test]
    fn model_scene_camera_accepts_large_scenes_and_explicit_distance() {
        let large = ModelSceneBounds {
            min: [-5000.0, -100.0, -5000.0],
            max: [5000.0, 100.0, 5000.0],
        };
        let camera = ModelSceneCamera::fit(large, None, ModelCameraMode::Orbit, None);
        assert!(camera.distance > 10_000.0);
        let frame = camera.frame(800, 600).expect("frame");
        assert!(frame.far > camera.distance);

        let bounds = ModelSceneBounds {
            min: [0.0, 1.0, 0.0],
            max: [2.0, 5.0, 2.0],
        };
        let camera = ModelSceneCamera::fit(bounds, Some(0.5), ModelCameraMode::Orbit, None);
        assert!((camera.distance - 0.5).abs() < 1e-6);
        assert!(
            (camera.target.y - 3.0).abs() < 1e-6,
            "target uses the bounds centre"
        );
    }

    #[test]
    fn model_scene_camera_zoom_uses_scene_relative_limits() {
        let bounds = ModelSceneBounds {
            min: [-1.0, -1.0, -1.0],
            max: [1.0, 1.0, 1.0],
        };
        let mut camera = ModelSceneCamera::fit(bounds, None, ModelCameraMode::Orbit, None);
        for _ in 0..20 {
            camera.zoom(1000.0);
        }
        assert!(
            (camera.distance - camera.radius * 0.02).abs() < 1e-6,
            "min distance {}",
            camera.distance
        );
        for _ in 0..20 {
            camera.zoom(-1000.0);
        }
        assert!(
            (camera.distance - camera.radius * 200.0).abs() < 1e-3,
            "max distance {}",
            camera.distance
        );
        assert!(camera.distance.is_finite() && camera.distance > 0.0);
    }

    #[test]
    fn scene_edit_state_maps_static_and_skinned_draws() {
        let path = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../fixtures/model-scene/scene.json");
        let loaded = crate::model_scene::load_model_scene(&path).expect("fixture loads");
        let edit = SceneEditState::from_loaded(&loaded);
        assert_eq!(loaded.scene.draws.len(), edit.original.len());
        assert_eq!(
            (0..loaded.scene.draws.len()).map(Some).collect::<Vec<_>>(),
            edit.render_index
        );

        let path = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../fixtures/model-scene/skinned-hero.glb");
        let loaded = crate::model_scene::load_model_scene(&path).expect("skinned fixture loads");
        let edit = SceneEditState::from_loaded(&loaded);
        assert_eq!(loaded.scene.draws.len(), edit.render_index.len());
        for index in &loaded.skinned_draws {
            assert!(
                edit.render_index[*index].is_none(),
                "skinned draw {index} must not be a static render target"
            );
        }
        let rendered: Vec<usize> = edit.render_index.iter().flatten().copied().collect();
        assert_eq!(
            (0..rendered.len()).collect::<Vec<_>>(),
            rendered,
            "static render indices stay compact and ordered"
        );
    }

    #[test]
    fn default_scene_edit_path_sits_next_to_the_source() {
        assert_eq!(
            PathBuf::from("models/hero.scene-edit.json"),
            default_scene_edit_path(Path::new("models/hero.json"))
        );
        assert_eq!(
            PathBuf::from("models/hero.scene-edit.json"),
            default_scene_edit_path(Path::new("models/hero.glb"))
        );
        assert!(same_path(
            Path::new("models/hero.json"),
            Path::new("models/hero.json")
        ));
        assert!(!same_path(
            Path::new("models/hero.json"),
            Path::new("models/other.json")
        ));
    }

    #[test]
    fn editor_axis_payloads_are_strict() {
        assert_eq!(Some(Vec3::X), editor_axis("x+"));
        assert_eq!(Some(-Vec3::X), editor_axis("x-"));
        assert_eq!(Some(Vec3::Y), editor_axis("y+"));
        assert_eq!(Some(-Vec3::Z), editor_axis("z-"));
        assert_eq!(None, editor_axis("x"));
        assert_eq!(None, editor_axis("w+"));
        assert_eq!(None, editor_axis(""));
    }

    #[test]
    fn nudge_step_scales_with_the_camera_and_viewport() {
        let near = nudge_step_for(0.05, 720);
        let far = nudge_step_for(5_000.0, 720);
        assert!(near > 0.0 && near < 0.01, "near {near}");
        assert!(far > near, "far {far}");
        let short = nudge_step_for(5.0, 360);
        let tall = nudge_step_for(5.0, 720);
        assert!((short - tall * 2.0).abs() < 1.0e-5, "{short} vs {tall}");
        assert!(nudge_step_for(f32::MIN_POSITIVE, 1).is_finite());
    }

    #[test]
    fn axis_drag_maps_the_cursor_back_to_world_units() {
        let frame = CameraFrame::from_look_at(
            Vec3::new(0.0, 0.0, 5.0),
            Vec3::ZERO,
            CAMERA_FOV_Y,
            0.1,
            100.0,
            800.0,
            600.0,
        )
        .expect("camera");
        let origin = Vec3::ZERO;
        let end = Vec3::new(2.0, 0.0, 0.0);
        let end_screen = project_point(frame.view_proj, frame.eye, end, 800.0, 600.0).expect("end");
        let along = gizmo_axis_value(
            &frame,
            origin,
            Vec3::X,
            (end_screen.x, end_screen.y),
            [800, 600],
        )
        .expect("axis hit");
        assert!((along - 2.0).abs() < 1.0e-4, "along {along}");

        // An axis pointing straight at the camera has no stable drag plane.
        assert!(gizmo_axis_value(
            &frame,
            origin,
            Vec3::Z,
            (end_screen.x, end_screen.y),
            [800, 600],
        )
        .is_none());

        assert_eq!(0.0, point_segment_distance(Vec2::ZERO, Vec2::ZERO, Vec2::X));
        assert!(
            (point_segment_distance(Vec2::new(0.0, 1.0), Vec2::ZERO, Vec2::X) - 1.0).abs() < 1.0e-6
        );
    }

    #[test]
    fn logical_hud_units_keep_marker_and_gizmo_math_scale_invariant() {
        use oncraft_wgpu_renderer::b8::{layout_point, layout_size};

        let scale = 1.25_f32;
        let physical = [1600.0_f32, 900.0_f32];
        let logical = layout_size([1600, 900], scale);
        assert_eq!([1280, 720], logical);

        // Marker projection at logical size equals the physical projection
        // divided by the display scale.
        let frame = CameraFrame::from_look_at(
            Vec3::new(0.0, 0.0, 5.0),
            Vec3::ZERO,
            CAMERA_FOV_Y,
            0.1,
            100.0,
            1280.0,
            720.0,
        )
        .expect("camera");
        let aabb = Aabb::from_bounds([-1.0, -1.0, -1.0], [1.0, 1.0, 1.0]).expect("aabb");
        let logical_marker = aabb
            .screen_rect(frame.view_proj, frame.eye, 1280.0, 720.0)
            .expect("logical marker");
        let physical_marker = aabb
            .screen_rect(frame.view_proj, frame.eye, physical[0], physical[1])
            .expect("physical marker");
        for axis in 0..4 {
            let expected = physical_marker[axis] / scale;
            assert!(
                (logical_marker[axis] - expected).abs() < 0.01,
                "axis {axis}: logical {:?} vs physical {:?}",
                logical_marker,
                physical_marker
            );
        }
        assert!(logical_marker[0] >= 0.0 && logical_marker[2] <= 1280.0);
        assert!(logical_marker[1] >= 0.0 && logical_marker[3] <= 720.0);

        // Gizmo drag math takes logical cursor and logical viewport; feeding
        // the physical cursor mapped through layout_point returns the same axis
        // value as the native drag path.
        let end = Vec3::new(2.0, 0.0, 0.0);
        let end_screen =
            project_point(frame.view_proj, frame.eye, end, 1280.0, 720.0).expect("end");
        let physical_cursor = (end_screen.x * scale, end_screen.y * scale);
        let mapped = layout_point(physical_cursor, scale);
        let along = gizmo_axis_value(&frame, Vec3::ZERO, Vec3::X, mapped, logical)
            .expect("logical axis hit");
        assert!((along - 2.0).abs() < 1.0e-4, "along {along}");

        let overlay = build_gizmo_overlay(
            frame.view_proj,
            frame.eye,
            Vec3::ZERO,
            2.0,
            Some(0),
            logical,
            GizmoMode::Translate,
        )
        .expect("gizmo at logical size");
        assert_eq!(36, overlay.solid.len());
        assert!(overlay
            .solid
            .iter()
            .all(|vertex| vertex.position[0].is_finite() && vertex.position[1].is_finite()));
    }

    #[test]
    fn gizmo_overlay_draws_three_axes_and_highlights_hover() {
        let frame = CameraFrame::from_look_at(
            Vec3::new(0.0, 0.0, 5.0),
            Vec3::ZERO,
            CAMERA_FOV_Y,
            0.1,
            100.0,
            800.0,
            600.0,
        )
        .expect("camera");
        let overlay = build_gizmo_overlay(
            frame.view_proj,
            frame.eye,
            Vec3::ZERO,
            2.0,
            Some(1),
            [800, 600],
            GizmoMode::Translate,
        )
        .expect("gizmo");
        // The Z axis points at this camera, so its line is degenerate but its
        // endpoint handle still ships: three X/Y line+handle pairs, one Z
        // handle and the origin square.
        assert_eq!(36, overlay.solid.len());
        assert_eq!(GIZMO_AXIS_HOT, overlay.solid[12].color);
        assert_eq!([1.0, 1.0, 1.0, 1.0], overlay.solid[30].color);
        assert!(overlay
            .solid
            .iter()
            .all(|vertex| vertex.position[0].is_finite() && vertex.position[1].is_finite()));

        let scale = build_gizmo_overlay(
            frame.view_proj,
            frame.eye,
            Vec3::ZERO,
            2.0,
            None,
            [800, 600],
            GizmoMode::Scale,
        )
        .expect("scale gizmo");
        assert_eq!(36, scale.solid.len());

        let rotate = build_gizmo_overlay(
            frame.view_proj,
            frame.eye,
            Vec3::ZERO,
            2.0,
            Some(1),
            [800, 600],
            GizmoMode::Rotate,
        )
        .expect("rotate gizmo");
        assert_eq!(0, rotate.solid.len() % 6);
        assert!(rotate.solid.len() >= 800, "{}", rotate.solid.len());
        assert_eq!(GIZMO_AXIS_HOT, rotate.solid[GIZMO_RING_SEGMENTS * 6].color);
        assert_eq!(
            [1.0, 1.0, 1.0, 1.0],
            rotate.solid[rotate.solid.len() - 6].color
        );
    }

    #[test]
    fn rotate_and_scale_helpers_work_around_the_draw_origin() {
        let rotated = rotate_about(Vec3::ZERO, Vec3::Z, std::f32::consts::FRAC_PI_2);
        let point = rotated.transform_point3(Vec3::X);
        assert!(point.distance(Vec3::Y) < 1.0e-5, "{point:?}");

        let scaled = scale_about(Vec3::ZERO, Vec3::X, 2.0);
        let point = scaled.transform_point3(Vec3::new(1.0, 1.0, 1.0));
        assert!((point - Vec3::new(2.0, 1.0, 1.0)).length() < 1.0e-5);

        let origin = Vec3::new(2.0, 3.0, 4.0);
        let moved = rotate_about(origin, Vec3::Y, 0.0);
        assert!(moved.transform_point3(origin).distance(origin) < 1.0e-5);

        assert!((wrap_angle(std::f32::consts::PI * 3.0) + std::f32::consts::PI).abs() < 1.0e-5);
        assert!(
            (rotation_delta(Vec3::Z, Vec3::NEG_Z, 0.0, std::f32::consts::FRAC_PI_2)
                + std::f32::consts::FRAC_PI_2)
                .abs()
                < 1.0e-5
        );
        assert!(
            (rotation_delta(Vec3::Z, Vec3::Z, 0.0, std::f32::consts::FRAC_PI_2)
                - std::f32::consts::FRAC_PI_2)
                .abs()
                < 1.0e-5
        );
        assert!(GizmoMode::parse("rotate") == Some(GizmoMode::Rotate));
        assert!(GizmoMode::parse("SCALE") == Some(GizmoMode::Scale));
        assert_eq!(GizmoMode::Scale, GizmoMode::Rotate.next());
        assert_eq!(GizmoMode::Translate, GizmoMode::Scale.next());
    }

    #[test]
    fn model_scene_camera_front_mode_looks_down_negative_z() {
        let bounds = ModelSceneBounds {
            min: [-1.0, -1.0, -1.0],
            max: [1.0, 1.0, 1.0],
        };
        let camera = ModelSceneCamera::fit(bounds, None, ModelCameraMode::Front, None);
        let frame = camera.frame(800, 600).expect("frame");
        let forward = (camera.target - frame.eye).normalize();
        assert!(
            (forward.z + 1.0).abs() < 1e-5,
            "front mode should look down -Z: {forward:?}"
        );
        assert!(forward.y.abs() < 1e-5, "front mode has no elevation");
    }

    #[test]
    fn model_scene_camera_orbit_clamps_pitch_and_pan_keeps_distance() {
        let bounds = ModelSceneBounds {
            min: [-1.0, -1.0, -1.0],
            max: [1.0, 1.0, 1.0],
        };
        let mut camera = ModelSceneCamera::fit(bounds, Some(10.0), ModelCameraMode::Orbit, None);
        let yaw = camera.yaw;
        camera.rotate(100.0, 0.0);
        assert!((camera.yaw - yaw - 1.0).abs() < 1e-4, "yaw follows dx");
        camera.rotate(0.0, -100_000.0);
        assert!((camera.pitch - MODEL_PITCH_LIMIT).abs() < 1e-5);
        assert!(camera.frame(800, 600).is_some());

        let target = camera.target;
        let distance = camera.distance;
        camera.pan(50.0, -25.0, 800, 600);
        assert!(
            (camera.distance - distance).abs() < 1e-6,
            "pan does not zoom"
        );
        assert!((camera.target - target).length() > 0.0, "target moves");
        assert!(camera.target.is_finite());
        assert!(camera.frame(800, 600).is_some());
    }

    #[test]
    fn model_scene_camera_focus_and_home_restore_the_scene() {
        let bounds = ModelSceneBounds {
            min: [-100.0, -100.0, -100.0],
            max: [100.0, 100.0, 100.0],
        };
        let mut camera = ModelSceneCamera::fit(bounds, None, ModelCameraMode::Orbit, None);
        let home = camera.home;
        let center = Vec3::new(10.0, 20.0, 30.0);
        camera.focus(center, 0.5);
        assert_eq!(center, camera.target);
        assert!((camera.radius - 0.5).abs() < 1e-6);
        assert!(camera.distance < home.distance, "focus closes in");
        let frame = camera.frame(800, 600).expect("frame");
        assert!(frame.near <= 0.005, "near follows the focused radius");

        camera.reset();
        assert_eq!(home.target, camera.target);
        assert!((home.distance - camera.distance).abs() < 1e-6);
        assert!((home.radius - camera.radius).abs() < 1e-6);
        assert!((home.yaw - camera.yaw).abs() < 1e-6);
        assert!((home.pitch - camera.pitch).abs() < 1e-6);
    }

    #[test]
    fn iron_yard_overlay_ui_action_maps_only_iron_yard_namespace() {
        let ok = iron_yard_action_from_overlay(&OverlayAction::UiAction {
            id: "iron_yard".to_string(),
            payload: Some("tune:1:4".to_string()),
        })
        .expect("iron yard action");
        assert_eq!(ok.verb, "tune:1:4");
        assert_eq!(ok.value, None);

        assert!(iron_yard_action_from_overlay(&OverlayAction::UiAction {
            id: "nudge".to_string(),
            payload: Some("tune:1:4".to_string()),
        })
        .is_none());
        assert!(iron_yard_action_from_overlay(&OverlayAction::UiAction {
            id: "iron_yard".to_string(),
            payload: Some("   ".to_string()),
        })
        .is_none());
        assert!(iron_yard_action_from_overlay(&OverlayAction::CloseSelection).is_none());
        assert_eq!(iron_yard_code(KeyCode::KeyQ), Some("KeyQ"));
        assert_eq!(iron_yard_code(KeyCode::KeyE), Some("KeyE"));
    }

    #[test]
    fn iron_yard_crash_lab_keys_cover_speed_direction_and_angle_in_test_and_inspect() {
        use oncraft_protocol::RenderIronYardHud;

        for mode in ["test", "inspect"] {
            let hud45 = RenderIronYardHud {
                state: "menu".to_string(),
                mode: mode.to_string(),
                velocity_kmh: 45,
                strike_enabled: true,
                ..Default::default()
            };
            for up in ["KeyW", "ArrowUp", "ArrowRight"] {
                let a = iron_yard_key_action_for(up, Some(&hud45)).unwrap();
                assert_eq!(a.verb, "velocity:65", "{up} must increase speed in {mode}");
            }
            for down in ["KeyS", "ArrowDown", "ArrowLeft"] {
                let a = iron_yard_key_action_for(down, Some(&hud45)).unwrap();
                assert_eq!(
                    a.verb, "velocity:25",
                    "{down} must decrease speed in {mode}"
                );
            }
            let d3 = iron_yard_key_action_for("Digit3", Some(&hud45)).unwrap();
            assert_eq!(d3.verb, "angleTest");
            assert_eq!(
                d3.value,
                Some(2.0),
                "Digit3 selects angle button index 2 in {mode}"
            );
            assert_eq!(
                iron_yard_key_action_for("Enter", Some(&hud45)).map(|a| a.verb),
                Some("strike".to_string())
            );
        }

        // Shop keys keep their garage meaning (no cross-mode leakage).
        let shop = RenderIronYardHud {
            state: "menu".to_string(),
            mode: "shop".to_string(),
            velocity_kmh: 45,
            ..Default::default()
        };
        assert_eq!(
            iron_yard_key_action_for("ArrowRight", Some(&shop)).map(|a| a.verb),
            Some("turn".to_string())
        );
    }

    #[test]
    fn iron_yard_key_action_pure_mapping_covers_menu_play_and_escape() {
        use oncraft_protocol::{RenderIronYardHud, RenderIronYardShopOption};

        let shop_hud = RenderIronYardHud {
            state: "menu".to_string(),
            mode: "shop".to_string(),
            category: 0,
            angle_degrees: 10.0,
            options: (0..10)
                .map(|i| RenderIronYardShopOption {
                    index: i,
                    label: format!("opt{i}"),
                    chosen: i == 0,
                    ..Default::default()
                })
                .collect(),
            ..Default::default()
        };
        assert_eq!(
            iron_yard_key_action_for("KeyW", Some(&shop_hud)).map(|a| a.verb),
            Some("tune:0:9".to_string())
        );
        assert_eq!(
            iron_yard_key_action_for("KeyS", Some(&shop_hud)).map(|a| a.verb),
            Some("tune:0:1".to_string())
        );
        assert_eq!(
            iron_yard_key_action_for("KeyQ", Some(&shop_hud)).map(|a| a.verb),
            Some("category:18".to_string())
        );
        assert_eq!(
            iron_yard_key_action_for("Enter", Some(&shop_hud)).map(|a| a.verb),
            Some("go".to_string())
        );
        let turn_a = iron_yard_key_action_for("KeyA", Some(&shop_hud)).unwrap();
        assert_eq!(turn_a.verb, "turn");
        assert!((turn_a.value.unwrap() - (-15.0)).abs() < 1e-9);

        // Escape pauses active race and resumes paused race (Enter too).
        let playing = RenderIronYardHud {
            state: "playing".to_string(),
            ..Default::default()
        };
        assert_eq!(
            iron_yard_key_action_for("Escape", Some(&playing)).map(|a| a.verb),
            Some("pause".to_string())
        );
        assert_eq!(
            iron_yard_key_action_for("Enter", Some(&playing)).map(|a| a.verb),
            None,
            "Enter must not fire an action mid-race"
        );
        let paused = RenderIronYardHud {
            state: "paused".to_string(),
            ..Default::default()
        };
        assert_eq!(
            iron_yard_key_action_for("Escape", Some(&paused)).map(|a| a.verb),
            Some("again".to_string())
        );
        assert_eq!(
            iron_yard_key_action_for("KeyP", Some(&playing)).map(|a| a.verb),
            None,
            "KeyP is handled once via simulation keyDown, not action"
        );
        let over = RenderIronYardHud {
            state: "over".to_string(),
            ..Default::default()
        };
        assert_eq!(
            iron_yard_key_action_for("Escape", Some(&over)).map(|a| a.verb),
            Some("back".to_string())
        );
        assert_eq!(
            iron_yard_key_action_for("KeyB", Some(&over)).map(|a| a.verb),
            Some("back".to_string())
        );
        assert_eq!(
            iron_yard_key_action_for("Enter", Some(&over)).map(|a| a.verb),
            Some("again".to_string())
        );

        // Crash-test strike gating and digit angle mapping.
        let mut test_hud = RenderIronYardHud {
            state: "menu".to_string(),
            mode: "test".to_string(),
            strike_enabled: false,
            ..Default::default()
        };
        assert_eq!(iron_yard_key_action_for("Enter", Some(&test_hud)), None);
        test_hud.strike_enabled = true;
        assert_eq!(
            iron_yard_key_action_for("Enter", Some(&test_hud)).map(|a| a.verb),
            Some("strike".to_string())
        );
        let digit = iron_yard_key_action_for("Digit3", Some(&test_hud)).unwrap();
        assert_eq!(digit.verb, "angleTest");
        assert_eq!(digit.value, Some(2.0));
    }
}
