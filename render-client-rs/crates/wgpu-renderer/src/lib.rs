//! `oncraft-wgpu-renderer` — единственный crate с wgpu.
//!
//! Границы (план Task 5):
//! * окно, TCP и ввод живут в `oncraft-native`; здесь device/queue/surface,
//!   пайплайны, WGSL и GPU-ресурсы;
//! * игровых правил нет: рендерер получает `PreparedFrame` из client-core;
//! * ни одного `unsafe` и ни одного vendor-расширения в baseline.

pub mod atmosphere;
pub mod b8;
pub mod bloom;
pub mod body_batch;
mod city_background;
pub mod cloud;
pub mod cloud2d;
pub mod culling;
pub mod device;
pub mod error;
pub mod fxaa;
pub mod gpu_timing;
mod hdr;
pub mod hiz;
pub mod ibl;
pub mod instance_batch;
pub mod iron_yard_scene;
pub mod model_asset;
pub mod model_scene;
pub mod overlay;
pub mod particles;
pub mod pbr;
mod post;
pub mod render_graph;
pub mod renderer;
pub mod scene;
pub mod shadow;
pub mod shader_material;
pub mod skinning;
pub mod sky;
pub mod sprite_batch;
mod ssao;
pub mod taa;
pub mod terrain_render;
mod terrain_texture;
pub mod text;
mod tonemap;
pub mod ui_kit;
#[cfg(test)]
mod ui_preview;
pub mod vegetation;
pub mod water;

pub use atmosphere::{
    AtmosphereFrame, AtmosphereSettings, AtmosphereUniform, ATMOSPHERE_UNIFORM_BYTES,
    MAX_ATMOSPHERE_COLOR, MAX_ATMOSPHERE_SKY_INTENSITY, MAX_ATMOSPHERE_SUN_INTENSITY,
};
pub use bloom::{bloom_mip_extent, BloomSettings, BLOOM_MIP_COUNT};
pub use body_batch::{
    as_bytes as body_bytes, pack_bodies, BodyInstance, BODY_INSTANCE_ATTRIBUTES,
    BODY_INSTANCE_BYTES, JUMP_COLOR, MOON_COLOR, PLANET_COLOR, STATION_COLOR,
};
pub use cloud::CloudUniform;
pub use cloud2d::Cloud2dUniform;
pub use culling::{
    cull_instances, cull_instances_with_retention, projected_sphere_radius_pixels,
    select_distance_lod, select_screen_size_lod, CullingResult, CullingStats, Frustum,
    FrustumClassification, InstanceBounds, InstanceCull, InstancedLod, LodThresholds,
    DEFAULT_LOD_MAX_DISTANCE, DEFAULT_LOD_MID_DISTANCE, DEFAULT_LOD_MID_PIXELS,
    DEFAULT_LOD_NEAR_PIXELS, FRUSTUM_PLANE_COUNT, INSTANCED_LOD_LEVELS,
};
pub use device::{
    backend_name, capabilities_from, create_instance, AdapterChoice, BackendSelection,
    NativeBackend, RendererOptions, SkyMode,
};
pub use error::{is_surface_recoverable, RenderError};
pub use fxaa::{fxaa_format_supported, FrameOptions};
pub use gpu_timing::{
    pass_timings, percentile, query_base_for_slot, timestamp_feature_request, GpuPassTiming,
    GpuTimers, TimestampSupport, TimingSummary, FRAME_BUDGET_MS, GPU_BUDGET_MS, MAX_TIMED_PASSES,
    REQUIRED_TIMESTAMP_FEATURES, TIMING_RING_SLOTS,
};
pub use hdr::HDR_FORMAT;
pub use hiz::{
    hiz_mip_for_rect, hiz_occluded_cpu, reduce_max_2x2, HiZBuildUniform, HiZFrameSource, HiZLevel,
    HiZOcclusionStats, HiZOcclusionUniform, HiZPyramidLayout, HiZSupport, DEFAULT_HIZ_DEPTH_BIAS,
    HIZ_BUILD_UNIFORM_BYTES, HIZ_BUILD_WORKGROUP, HIZ_OCCLUSION_UNIFORM_BYTES, HIZ_VIEW_EPSILON,
    MAX_HIZ_DEPTH_BIAS, MAX_HIZ_LEVELS,
};
pub use ibl::{
    brdf_approx, cubemap_direction, f32_to_f16_bits, generate_cubemap, sanitize_cubemap_size,
    sh_uniform_rows, CubemapMip, Ibl, IblCubemap, IblEnvironment, IblSettings, IblUniform, Sh9,
    DEFAULT_IBL_CUBEMAP_SIZE, MAX_IBL_CUBEMAP_SIZE, MIN_IBL_CUBEMAP_SIZE, PREFILTER_SAMPLES,
    SH_COEFFICIENT_COUNT, SH_PROJECTION_SAMPLES,
};
pub use instance_batch::{
    cull_ship_instances, ship_instance_bounds, ShipInstance, NPC_COLOR, PLAYER_COLOR,
    SHIP_INSTANCE_BYTES,
};
pub use iron_yard_scene::{
    decode_iron_yard_payload, decode_iron_yard_scene, IronYardGeometry, IronYardObject,
    IronYardSceneAsset, IronYardSceneError, MAX_IRON_YARD_GEOMETRIES, MAX_IRON_YARD_INDICES,
    MAX_IRON_YARD_OBJECTS, MAX_IRON_YARD_SCENE_BYTES, MAX_IRON_YARD_VERTICES,
};
pub use model_asset::{
    default_layered_sky_dir, default_models_dir, load_earth, load_layered_sky, EarthAsset,
    ModelAsset, TextureAsset, SKY_TEXTURE_FILES,
};
pub use model_scene::{
    ModelAlphaMode, ModelDraw, ModelFilter, ModelInstanceDraw, ModelInstanceFrame,
    ModelInstanceStats, ModelMaterial, ModelMesh, ModelScene, ModelSceneError, ModelSceneStats,
    ModelTexture, ModelWrap, MAX_MODEL_DRAWS, MAX_MODEL_INDICES, MAX_MODEL_INSTANCES,
    MAX_MODEL_VERTICES,
};
pub use overlay::{
    build_body_labels, build_overlay, build_selection_overlay, build_space_hud, hit_test,
    HitRegion, OverlayAction, OverlayFrame, OverlayImage, OverlayImageQuad, OverlayVertex,
    SelectionView, SolidVertex, OVERLAY_VERTEX_BYTES, SOLID_VERTEX_BYTES,
};
pub use particles::{
    Particle, ParticleBlend, ParticleEmitter, ParticleFrame, ParticleInstance, ParticleTexture,
    MAX_PARTICLE_ATLAS_CELLS, MAX_PARTICLE_COLOR, MAX_PARTICLE_SIZE, MAX_PARTICLE_SOFTNESS,
    MAX_PARTICLE_TEXTURE_SIZE, PARTICLE_INSTANCE_ATTRIBUTES, PARTICLE_INSTANCE_BYTES,
    PARTICLE_QUAD_ATTRIBUTES, PARTICLE_SOFT_DISC_SIZE,
};
pub use pbr::{
    cube_mesh, sphere_mesh, srgb_to_linear_channel, DirectionalLight, Material, MaterialUniform,
    PbrCullingUniform, PbrDraw, PbrFrame, PbrFrameUniform, PbrGpuCullingStats, PbrGpuSupport,
    PbrGpuVisible, PbrInstance, PbrMesh, PBR_CULLING_UNIFORM_BYTES, PBR_CULLING_WORKGROUP_SIZE,
    PBR_INDIRECT_ARGS_BYTES, PBR_INSTANCE_BYTES,
};
pub use post::HdrPostSettings;
pub use render_graph::{
    GraphError, NodeId, PlannedNode, RenderGraphBuilder, RenderGraphPlan, RenderNode, ResourceDesc,
    ResourceId, ResourceKind, ResourceLifetime, ResourceLifetimeSpan, TextureExtent,
};
pub use renderer::{OverlayCallback, OverlayTarget, RenderLifecycle, WgpuRenderer};
pub use scene::{SceneUniform, Vertex, VERTEX_BYTES};
pub use shadow::{
    cull_casters_by, cull_casters_in_cascade, practical_splits, CascadeCasterStats,
    CasterSelection, CsmFrame, CsmSettings, ShadowCasterCounts, SharedCasterFamily,
    SharedShadowCullingStats, CASCADE_COUNT, DEFAULT_DEPTH_BIAS, DEFAULT_SHADOW_RESOLUTION,
    DEFAULT_SHADOW_STRENGTH, DEFAULT_SPLIT_LAMBDA, SHARED_CASTER_FAMILY_COUNT, SHARED_CASTER_ORDER,
};
pub use skinning::{
    bar_mesh, bone_palette_from_local, capsule_mesh, compose_bone_palette,
    compose_world_transforms, SkinnedDraw, SkinnedFrame, SkinnedInstance, SkinnedMesh,
    SkinnedMeshHandle, SkinnedPbrMaterial, SkinnedVelocityInstance, SkinnedVertex, SkinningError,
    SkinningFrameOptions, SkinningFrameUniform, SkinningRenderer, BAR_MESH_JOINTS,
    CAPSULE_MESH_JOINTS, MAX_SKIN_INFLUENCES, MAX_SKIN_JOINTS, SKINNED_INSTANCE_BYTES,
    SKINNED_VELOCITY_INSTANCE_BYTES, SKINNED_VERTEX_BYTES, SKINNING_FRAME_UNIFORM_BYTES,
    SKINNING_SHADOW_FRAME_UNIFORM_BYTES, WEIGHT_SUM_EPSILON,
};
pub use sky::SkyUniform;
pub use sprite_batch::{
    as_bytes as sprite_bytes, AtlasId, PixelRect, SpriteBatch, SpriteBatches, SpriteDrawBatch,
    SpriteInstance, UvRect, SPRITE_INSTANCE_ATTRIBUTES, SPRITE_INSTANCE_BYTES,
    SPRITE_QUAD_VERTICES,
};
pub use ssao::{
    ssao_half_extent, ssao_kernel, ssao_noise_texels, SsaoSettings, SSAO_KERNEL_SAMPLES,
    SSAO_NOISE_SIZE,
};
pub use taa::{
    camera_relative_view_proj, halton, jittered_view_proj, sanitize_velocity, taa_format_supported,
    taa_jitter, HISTORY_WEIGHT, MAX_CAMERA_CUT_FOV_DELTA, MAX_CAMERA_CUT_LENS_CHANGE,
    MAX_CAMERA_CUT_TRANSLATION, MAX_VELOCITY_UV, MIN_CAMERA_CUT_FORWARD_DOT,
};
pub use terrain_render::{
    camera_relative_position, pack_terrain_vertices, TerrainCacheKey, TerrainDrawPlan,
    TerrainFrame, TerrainFrameError, TerrainFrameUniform, TerrainFrustum, TerrainLodState,
    TerrainMaterial, TerrainRenderError, TerrainShadowCamera, TerrainShadowUniform, TerrainVertex,
    DEFAULT_MAX_TERRAIN_CHUNKS, DEFAULT_TERRAIN_CACHE_MESHES, TERRAIN_INSTANCE_BYTES,
    TERRAIN_VERTEX_BYTES,
};
pub use terrain_texture::{
    TerrainNormalMaps, TerrainNormalMip, TerrainTextureError, TerrainTextureMip, TerrainTextures,
    DEFAULT_TERRAIN_NORMAL_SIZE, DEFAULT_TERRAIN_TEXTURE_SIZE, TERRAIN_NORMAL_LAYERS,
    TERRAIN_TEXTURE_LAYERS,
};
pub use text::{GlyphAtlas, GlyphInfo, TextError, TextQuad};
pub use vegetation::{
    decode_vegetation_appearance, place_vegetation, place_vegetation_with_cache,
    place_vegetation_with_cache_and_frustum, vegetation_appearance, vegetation_hash,
    vegetation_lod_band, vegetation_mesh, vegetation_variant, VegetationCard, VegetationCardAtlas,
    VegetationCellCache, VegetationCullingUniform, VegetationGpuCullingStats, VegetationGpuSupport,
    VegetationInstance, VegetationLodBand, VegetationPlacement, VegetationPlacementStats,
    VegetationSettings, VegetationUniform, VegetationVertex, DEFAULT_MAX_VEGETATION_INSTANCES,
    DEFAULT_VEGETATION_ALPHA_CUTOFF, DEFAULT_VEGETATION_DENSITY_FALLOFF,
    DEFAULT_VEGETATION_FAR_DENSITY, DEFAULT_VEGETATION_FAR_SCALE, DEFAULT_VEGETATION_FOG_COLOR,
    DEFAULT_VEGETATION_MID_DENSITY_SCALE, DEFAULT_VEGETATION_MID_DISTANCE,
    DEFAULT_VEGETATION_NEAR_DENSITY, DEFAULT_VEGETATION_NEAR_RADIUS,
    DEFAULT_VEGETATION_SHADOW_CASTER_DISTANCE, DEFAULT_VEGETATION_TUFTS_PER_CHUNK,
    GRASS_CARD_ATLAS_SIZE, GRASS_CARD_BLADES, GRASS_CARD_SIZE, GRASS_CARD_VARIANTS,
    GRASS_CARD_VARIANT_BLADES, GRASS_CLUMP_CELLS, MAX_VEGETATION_COLOR, MAX_VEGETATION_DENSITY,
    MAX_VEGETATION_DENSITY_FALLOFF, MAX_VEGETATION_INSTANCES, MAX_VEGETATION_NEAR_CELLS,
    MAX_VEGETATION_NEAR_RADIUS, MAX_VEGETATION_SIZE_METERS, MAX_VEGETATION_TUFTS_PER_CHUNK,
    MAX_VEGETATION_WIND, VEGETATION_CULLING_UNIFORM_BYTES, VEGETATION_CULLING_WORKGROUP_SIZE,
    VEGETATION_INDEX_COUNT, VEGETATION_INDIRECT_ARGS_BYTES, VEGETATION_INSTANCE_BYTES,
    VEGETATION_MIN_NORMAL_Y, VEGETATION_VERTEX_BYTES, VEGETATION_VERTEX_COUNT,
};
pub use water::{
    build_water_mesh, build_water_vertices, water_depth_fade, water_foam_amount, water_foam_noise,
    water_grid_index_count, water_grid_indices, water_grid_vertex_count, water_thickness,
    water_wave, WaterDepthUniform, WaterFrame, WaterMesh, WaterSettings, WaterUniform, WaterVertex,
    DEFAULT_WATER_FOG_COLOR, DEFAULT_WATER_GRID_QUADS, DEFAULT_WATER_RADIUS,
    DEFAULT_WATER_SKY_HORIZON, DEFAULT_WATER_SKY_ZENITH, MAX_WATER_COLOR, MAX_WATER_FOAM_THICKNESS,
    MAX_WATER_FRESNEL, MAX_WATER_FRESNEL_POWER, MAX_WATER_GRID_QUADS, MAX_WATER_LEVEL_ABS,
    MAX_WATER_RADIUS, MAX_WATER_REFLECTION_STRENGTH, MAX_WATER_REFRACTION_DEPTH,
    MAX_WATER_SUN_SPECULAR, MAX_WATER_THICKNESS, MAX_WATER_WAVE_AMPLITUDE,
    MAX_WATER_WAVE_FREQUENCY, MAX_WATER_WAVE_SPEED, MIN_WATER_REFRACTION_DEPTH,
    WATER_DEPTH_UNIFORM_BYTES, WATER_UNIFORM_BYTES, WATER_VERTEX_BYTES,
};
