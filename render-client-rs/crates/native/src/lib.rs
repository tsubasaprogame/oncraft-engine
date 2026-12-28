#![recursion_limit = "256"]

//! `oncraft-native` — TCP-клиент и winit-окно к `:render-bridge`.
//!
//! Транспорт (`bridge`), CLI и раскладка ввода (`input`) не содержат GPU-типов
//! и проверяются без устройства. Оконный модуль `window` связывает их с
//! `oncraft-wgpu-renderer`: на хосте он компилируется и тестируется, но живой
//! surface создаётся только в Windows Sandbox (см. правило `dxgmms2.sys`).
//!
//! Границы:
//! * игровых правил здесь нет — только транспорт, очередь команд и ввод;
//! * `:render-lwjgl` и `render-dx12` остаются рабочими эталонами.

pub mod audio;
pub mod bake;
pub mod benchmark;
pub mod bridge;
pub mod cli;
pub mod debug_ui;
pub mod gamepad;
pub mod input;
pub mod input_map;
pub mod input_router;
pub mod iron_yard;
pub mod material_overrides;
pub mod model_animation;
pub mod model_scene;
pub mod particle_presets;
pub mod pick;
pub mod render_loop;
pub mod scene_edit;
pub mod screenshot;
pub mod shader_material_registry;
pub mod shader_materials;
pub mod state_machine;
pub mod ui;
pub mod ui_control;
pub mod window;

pub use bake::{bake_scene, BakeError, BakeFormat, BakeStats};
pub use benchmark::{
    build_report, percentile, write_report, BenchmarkMetadata, BenchmarkOptions, BenchmarkRecorder,
    BenchmarkSnapshot, FrameCounts,
};
pub use bridge::{
    read_snapshot, read_snapshot_file, write_snapshot_file, BridgeClient, BridgeSummary,
    NativeSession, PlayerSummary, SendError, CONNECT_TIMEOUT,
};
pub use cli::{parse, Args, CliAction, CliError, ClipSpec, ProtocolMode, StateMachineSpec, USAGE};
pub use input::{
    actions_for_click, actions_for_key, nearest_landable, pending_assignments, pick_ship, Click,
    InputState, Key, PointerButton, PICK_RADIUS_PX,
};
pub use material_overrides::{
    load_material_overrides, MaterialOverrideError, MaterialOverrides, OverrideReport,
};
pub use model_animation::{
    AnimationClip, AnimationInstance, AnimationLoadError, AnimationPlayback, ModelAnimation,
    CLIP_FADE_SECONDS,
};
pub use model_scene::{
    animated_instances_frame, animated_snapshot_instances_frame,
    animated_snapshot_instances_frame_with_state_machines, attachment_frame,
    attachment_frame_with_sample, load_bone_attachments, load_model_scene,
    load_model_scene_with_options, load_named_models, merge_skinned_frames,
    without_skinned_instances, BoneAttachmentSpec, LoadedBoneAttachment, LoadedModelScene,
    LoadedNamedModel, ModelSceneBounds, ModelSceneLoadError, ModelSceneSummary, NamedModelSpec,
    SceneLoadOptions, SceneSource, MAX_MODEL_ID_LEN, SCENE_ENTRY_ID,
};
pub use particle_presets::{load_particle_presets, ParticlePresetLoadError};
pub use pick::{closest, ray_aabb, screen_ray, Aabb, Ray};
pub use render_loop::{
    camera_following_player, frame_for, model_instance_frame_for,
    model_instance_frame_for_with_registry, model_instance_world_model, particle_frame_for,
    pbr_frame_for, skinned_frame_for, visual_bodies, visual_entities, visual_ships,
    ParticleAttachmentContext,
};
pub use shader_materials::{
    load_shader_material, parse_shader_material, ShaderMaterialAbi, ShaderMaterialBlend,
    ShaderMaterialCull, ShaderMaterialDocument, ShaderMaterialError, ShaderMaterialVelocity,
};
pub use state_machine::{AnimationState, ParameterSet, StateMachine, StateMachineDocument};
pub use ui::{
    build_overlay as build_ui_overlay, build_overlay_with_state as build_ui_overlay_with_state,
    UiAction, UiAnchor, UiClickResult, UiData, UiDocument, UiDocumentError, UiFrameOptions,
    UiInteractionState, UiOverlay, UiScreen, UiScreenSnapshot, UiStyle, UiWidget, UiWidgetSnapshot,
    UiWindow, UiWindowSnapshot, FORMAT as UI_FORMAT, SELECTION_SCREEN as UI_SELECTION_SCREEN,
    SUPPORTED_VERSIONS as UI_SUPPORTED_VERSIONS, VERSION as UI_VERSION,
};
pub use ui_control::{
    resolve_action as resolve_ui_action, ActionExpectation, ActionSource, ClientState,
    ControlAction, ControlError, ControlListing, ControlRequest, OverlaySnapshot, UiControlOptions,
    UiControlServer, DEFAULT_PORT as UI_CONTROL_DEFAULT_PORT,
    MAX_LINE_BYTES as UI_CONTROL_MAX_LINE_BYTES,
};
