//! `oncraft-client-core` — состояние клиента без GPU.
//!
//! Задача crate — превратить поток серверных сообщений в то, что рендерер
//! рисует на этом кадре: сборка состояния из снапшота и дельт, интерполяция
//! между двумя состояниями и отсечение невидимого.
//!
//! Границы:
//! * нет `wgpu`, `winit` и любых GPU/аудио-устройств — всё проверяется без
//!   железа: звуковая сцена выдаёт команды, устройство подключает native-слой;
//! * нет решений правил игры: чей ход и что можно нажимать, решает ядро
//!   на Kotlin, клиент только показывает;
//! * авторитетные поля (id, hull, модули) интерполяция не трогает: сглаживается
//!   только то, что видит глаз, — позиция, курс, скорость.

pub mod animation;
pub mod audio;
pub mod camera;
pub mod capabilities;
pub mod commands;
pub mod context;
pub mod entities;
pub mod frame;
pub mod hover;
pub mod input;
pub mod interpolation;
pub mod iron_yard_audio;
pub mod motion;
pub mod particles;
pub mod presentation;
pub mod runtime;
pub mod terrain;
pub mod world;

pub use animation::{AnimationError, AnimationPlayer, AnimationSample, ClipInfo};
pub use audio::{
    AudioCommand, AudioCue, AudioEngine, AudioPosition, AudioScene, MusicTrack, NullAudioEngine,
    AUDIO_WORLD_SCALE, DEFAULT_TICK_NANOS, IMPACT_TICKS, MAX_NPC_ENGINE_LOOPS,
};
pub use camera::{
    chase_camera_frame, map_from_world, orbit_camera_frame, world_from_map, CameraFrame,
    CameraFrameError, CameraFrameKind, CameraView, ChaseCameraSpec, Map2dCamera, OrbitCamera,
    ProjectionKind, BASE_CAMERA_DISTANCE, CAMERA_FAR, CAMERA_FOV_Y, CAMERA_NEAR,
    DEFAULT_CHASE_DISTANCE, DEFAULT_CHASE_HEIGHT, DEFAULT_ORTHO_HALF_HEIGHT, MAP_TO_WORLD,
    MAX_CAMERA_DISTANCE, MAX_ZOOM, MIN_CAMERA_DISTANCE, MIN_ZOOM, SHIP_WORLD_Y,
};
pub use capabilities::BackendCapabilities;
pub use commands::{CommandRuntime, PendingCommand, SubmitError, MAX_PENDING_COMMANDS};
pub use context::{
    context_options, menu_items, ContextCommand, ContextItemView, ContextMenuView, ContextOption,
    ContextTarget,
};
pub use entities::{prepare_entities, EntityMesh, PreparedEntity, VisualEntity};
pub use frame::{
    prepare_frame, BodyKind, CullingMode, FrameInput, FrameTimings, PreparedBody, PreparedFrame,
    PreparedShip, SubmissionMode, ViewDescription, VisualBody,
};
pub use hover::{hover_target_at, HoverKind, HoverTargetView, HOVER_RADIUS_PX};
pub use input::{command_for, Action, InputError};
pub use interpolation::{interpolate, SnapshotState, VisualShip, VisualState};
pub use motion::{pulse, HudMotionState, SmoothValue};
pub use particles::{
    evaluate_particle_emitter, evaluate_particle_emitters, evaluate_size_curve, particle_seed,
    splitmix64_mix, EvaluatedParticle, EvaluatedParticleEmitter, EvaluatedParticleFrame,
    ParticleBlend, ParticleBudget, ParticleLod, ParticlePreset, ParticlePresetError,
    ParticlePresetLibrary, ParticleSizeKey, SplitMix64, MAX_FRAME_PARTICLES,
    PARTICLE_PRESET_SCHEMA, PARTICLE_PRESET_VERSION, PARTICLE_TICKS_PER_SECOND,
};
pub use presentation::{
    ActivityView, CargoView, ChoiceView, CombatView, DialogueView, FacilityView, FuelView,
    HudMotion, MarketView, ModuleView, OfferView, PresentationModel, RaceHudView, RacePhaseView,
    RichTextSegmentView, RichTextToken, RichTextView, RpgHudView, RpgPhaseView, Screen,
    ShipStatusView, WeaponView,
};
pub use runtime::{ActionError, ClientRuntime, RuntimeEvent};
pub use terrain::{
    screen_error_pixels, ChunkBounds, Heightmap, LodCamera, SplatWeights, Terrain, TerrainChunk,
    TerrainConfig, TerrainError, TerrainMesh, DEFAULT_BASE_SEGMENTS, DEFAULT_CHUNKS,
    DEFAULT_HEIGHT_SCALE_METERS, DEFAULT_LOD_HYSTERESIS, DEFAULT_LOD_SCREEN_ERROR_PIXELS,
    DEFAULT_MAX_LOD_LEVELS, DEFAULT_SKIRT_DEPTH_RATIO, DEFAULT_WORLD_SIZE_METERS,
    LOD_REFERENCE_FOV_Y, LOD_REFERENCE_VIEWPORT_HEIGHT, SPLAT_GRASS, SPLAT_ROCK, SPLAT_SAND,
    SPLAT_SNOW, TERRAIN_SPLAT_LAYERS,
};
pub use world::{
    FloatingOrigin, RenderOrigin, SpaceScene, WorldPosition, WorldUnitsError,
    DEFAULT_REBASE_THRESHOLD,
};
