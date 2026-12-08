//! NOOP coverage for the terrain path.
//!
//! The GPU is emulated by wgpu's NOOP backend: shaders, bind groups, vertex
//! layouts, pipelines and render passes are validated, but no pixels exist.
//! This is the host-side complement to `terrain_gpu_probe.rs`.

use glam::{Mat4, Vec3};
use oncraft_client_core::{
    CameraView, Heightmap, LodCamera, PreparedFrame, Terrain, TerrainConfig, ViewDescription,
};
use oncraft_wgpu_renderer::{
    CsmSettings, HdrPostSettings, IblSettings, RendererOptions, TerrainFrame, TerrainNormalMaps,
    TerrainShadowCamera, TerrainTextures, VegetationSettings, WaterSettings, WgpuRenderer,
};

const WIDTH: u32 = 320;
const HEIGHT: u32 = 200;

fn terrain() -> Terrain {
    let mut config = TerrainConfig::new(1024.0, 4, 4, 100.0, 3).unwrap();
    config.base_segments = 4;
    let heightmap = Heightmap::flat(9, 9, 0.5).unwrap();
    Terrain::new(config, heightmap).unwrap()
}

fn view() -> ViewDescription {
    let camera = CameraView {
        view_width: WIDTH as f32,
        view_height: HEIGHT as f32,
        ..CameraView::default()
    };
    let mut view = ViewDescription::new(camera, WIDTH, HEIGHT);
    view.elapsed_seconds = 1.0;
    view
}

fn frame(terrain: &Terrain, camera: [f64; 3]) -> TerrainFrame<'_> {
    TerrainFrame::new(
        terrain,
        camera,
        Mat4::IDENTITY,
        LodCamera::new(Vec3::new(
            camera[0] as f32,
            camera[1] as f32,
            camera[2] as f32,
        )),
    )
    .without_frustum()
}

#[test]
fn noop_renderer_constructs_terrain_pipelines_and_reuses_cached_meshes() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer with terrain pipelines");
    let terrain = terrain();
    let prepared = PreparedFrame::default();
    let view = view();

    // All 16 chunks are selected; every mesh is built once.
    let near = frame(&terrain, [0.0, 0.0, 0.0]).with_max_chunks(16);
    renderer
        .render_with_terrain(&prepared, &view, &near)
        .expect("near terrain frame");
    assert_eq!(16, renderer.terrain_draw_count());
    assert_eq!(16, renderer.terrain_mesh_builds());
    assert_eq!(16, renderer.terrain_cache_len());

    // Same camera and LOD: no uploads, same draw count.
    renderer
        .render_with_terrain(&prepared, &view, &near)
        .expect("cached terrain frame");
    assert_eq!(16, renderer.terrain_draw_count());
    assert_eq!(16, renderer.terrain_mesh_builds());

    // Far camera changes LOD 0 -> 2; new (chunk, lod) keys rebuild only the
    // four chunks selected by this frame's budget.
    let far = frame(&terrain, [10_000.0, 0.0, 0.0]).with_max_chunks(4);
    renderer
        .render_with_terrain(&prepared, &view, &far)
        .expect("far terrain frame");
    assert_eq!(4, renderer.terrain_draw_count());
    assert_eq!(20, renderer.terrain_mesh_builds());
    assert_eq!(20, renderer.terrain_cache_len());

    // Repeated far frame is a cache hit again.
    renderer
        .render_with_terrain(&prepared, &view, &far)
        .expect("cached far terrain frame");
    assert_eq!(20, renderer.terrain_mesh_builds());

    // An empty frame opens no pass and keeps the cache for later frames.
    renderer
        .render_with_terrain(&prepared, &view, &near.clone().empty())
        .expect("empty terrain frame");
    assert_eq!(0, renderer.terrain_draw_count());
    assert_eq!(20, renderer.terrain_cache_len());

    // Explicit invalidation is the documented way to swap heightmaps.
    renderer.clear_terrain_cache();
    assert_eq!(0, renderer.terrain_cache_len());
    renderer
        .render_with_terrain(&prepared, &view, &near)
        .expect("terrain frame after cache clear");
    assert_eq!(16, renderer.terrain_draw_count());
    assert_eq!(36, renderer.terrain_mesh_builds());
}

#[test]
fn noop_terrain_self_shadows_allocate_lazily_and_only_when_enabled() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer with terrain shadow pipeline layout");
    let terrain = terrain();
    let prepared = PreparedFrame::default();
    let view = view();

    // Default frames carry no shadow settings: no map, no cascades.
    let plain = frame(&terrain, [0.0, 0.0, 0.0]).with_max_chunks(4);
    renderer
        .render_with_terrain(&prepared, &view, &plain)
        .expect("unshadowed terrain frame");
    assert_eq!(0, renderer.terrain_shadow_cascades());
    assert!(!renderer.terrain_shadow_map_allocated());
    assert_eq!(0, renderer.terrain_shadow_map_allocations());

    // First shadowed non-empty frame creates the depth array and its pass
    // pipeline; all four cascades are active.
    let shadowed = plain.clone().with_shadows(CsmSettings::default());
    renderer
        .render_with_terrain(&prepared, &view, &shadowed)
        .expect("shadowed terrain frame");
    assert_eq!(4, renderer.terrain_shadow_cascades());
    assert!(renderer.terrain_shadow_map_allocated());
    assert_eq!(1, renderer.terrain_shadow_map_allocations());

    // Stable settings reuse the same map.
    renderer
        .render_with_terrain(&prepared, &view, &shadowed)
        .expect("cached shadowed terrain frame");
    assert_eq!(1, renderer.terrain_shadow_map_allocations());

    // An empty frame with shadows enabled opens no pass and reports no active
    // cascades, but the already allocated map stays cached for a later frame.
    renderer
        .render_with_terrain(&prepared, &view, &shadowed.clone().empty())
        .expect("empty shadowed terrain frame");
    assert_eq!(0, renderer.terrain_shadow_cascades());
    assert_eq!(1, renderer.terrain_shadow_map_allocations());

    // Invalid camera input disables cascades instead of allocating/NaN.
    let invalid = plain
        .clone()
        .with_shadows(CsmSettings::default())
        .with_shadow_camera(TerrainShadowCamera {
            forward: Vec3::NAN,
            ..TerrainShadowCamera::default()
        });
    renderer
        .render_with_terrain(&prepared, &view, &invalid)
        .expect("invalid shadow camera frame");
    assert_eq!(0, renderer.terrain_shadow_cascades());

    // Toggling shadows off keeps the map but disables the pass.
    renderer
        .render_with_terrain(&prepared, &view, &plain)
        .expect("shadows disabled again");
    assert_eq!(0, renderer.terrain_shadow_cascades());
    assert!(renderer.terrain_shadow_map_allocated());

    // A different resolution rebuilds once.
    renderer
        .render_with_terrain(
            &prepared,
            &view,
            &plain.clone().with_shadows(CsmSettings {
                resolution: 512,
                ..CsmSettings::default()
            }),
        )
        .expect("resized shadow map");
    assert_eq!(2, renderer.terrain_shadow_map_allocations());

    // HDR shares the same prepared cascades and shadow group.
    renderer
        .render_with_terrain_hdr(&prepared, &view, &shadowed, HdrPostSettings::default())
        .expect("HDR shadowed terrain frame");
    assert_eq!(4, renderer.terrain_shadow_cascades());
}

#[test]
fn noop_terrain_texture_cache_reuses_and_rebuilds_by_id() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer with terrain textures");
    let terrain = terrain();
    let prepared = PreparedFrame::default();
    let view = view();
    let textures = TerrainTextures::default();
    let textured = frame(&terrain, [0.0, 0.0, 0.0])
        .with_max_chunks(4)
        .with_textures(&textures);

    renderer
        .render_with_terrain(&prepared, &view, &textured)
        .expect("first textured terrain frame");
    assert_eq!(1, renderer.terrain_texture_uploads());
    assert_eq!(Some(textures.id()), renderer.terrain_texture_id());
    assert!(renderer.terrain_textures_bound());

    // Same id: no upload, even for a different TerrainTextures value.
    let cloned = textures.clone();
    renderer
        .render_with_terrain(
            &prepared,
            &view,
            &frame(&terrain, [0.0, 0.0, 0.0])
                .with_max_chunks(4)
                .with_textures(&cloned),
        )
        .expect("cached textured terrain frame");
    assert_eq!(1, renderer.terrain_texture_uploads());

    // Same pixels with a new id must rebuild the GPU array.
    let layers = textures.mip(0).unwrap().layers().to_owned();
    let new_id = textures.id().wrapping_add(1);
    let renamed =
        TerrainTextures::from_rgba8(textures.width(), textures.height(), layers, new_id).unwrap();
    renderer
        .render_with_terrain(
            &prepared,
            &view,
            &frame(&terrain, [0.0, 0.0, 0.0])
                .with_max_chunks(4)
                .with_textures(&renamed),
        )
        .expect("new-id textured terrain frame");
    assert_eq!(2, renderer.terrain_texture_uploads());
    assert_eq!(Some(new_id), renderer.terrain_texture_id());

    // The untextured path selects the white fallback but keeps the cache.
    renderer
        .render_with_terrain(
            &prepared,
            &view,
            &frame(&terrain, [0.0, 0.0, 0.0]).with_max_chunks(4),
        )
        .expect("untextured terrain frame");
    assert_eq!(2, renderer.terrain_texture_uploads());
    assert_eq!(Some(new_id), renderer.terrain_texture_id());
    assert!(!renderer.terrain_textures_bound());

    // HDR reuses the same id without another upload.
    renderer
        .render_with_terrain_hdr(
            &prepared,
            &view,
            &frame(&terrain, [0.0, 0.0, 0.0])
                .with_max_chunks(4)
                .with_textures(&renamed),
            HdrPostSettings::default(),
        )
        .expect("HDR textured terrain frame");
    assert_eq!(2, renderer.terrain_texture_uploads());
    assert!(renderer.terrain_textures_bound());
}

#[test]
fn noop_terrain_pbr_ibl_pipelines_upload_and_cache_by_settings() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer with the terrain IBL group");
    let terrain = terrain();
    let prepared = PreparedFrame::default();
    let view = view();
    let plain = frame(&terrain, [0.0, 0.0, 0.0]).with_max_chunks(4);

    // The default frame keeps the simplified shader branch and the fallback
    // group 3; no IBL bake is uploaded.
    renderer
        .render_with_terrain(&prepared, &view, &plain)
        .expect("default terrain frame with group-3 fallback");
    assert_eq!(0, renderer.terrain_ibl_uploads());
    assert!(!renderer.terrain_ibl_active());

    // PBR lighting without IBL is valid and still uploads nothing.
    let pbr = plain.clone().with_pbr_lighting(true);
    renderer
        .render_with_terrain(&prepared, &view, &pbr)
        .expect("PBR terrain frame without IBL");
    assert_eq!(0, renderer.terrain_ibl_uploads());
    assert!(!renderer.terrain_ibl_active());

    // The first enabled bake uploads once.
    let settings = IblSettings {
        enabled: true,
        cubemap_size: 8,
        ..IblSettings::default()
    };
    let lit = pbr.clone().with_ibl_settings(settings);
    renderer
        .render_with_terrain(&prepared, &view, &lit)
        .expect("PBR + IBL terrain frame");
    assert_eq!(1, renderer.terrain_ibl_uploads());
    assert!(renderer.terrain_ibl_active());

    // Same sanitized settings, even from a new bake, reuse the GPU resources.
    renderer
        .render_with_terrain(&prepared, &view, &pbr.clone().with_ibl_settings(settings))
        .expect("cached PBR + IBL terrain frame");
    assert_eq!(1, renderer.terrain_ibl_uploads());

    // A different intensity changes the settings and rebuilds once.
    let changed = pbr.clone().with_ibl_settings(IblSettings {
        intensity: 0.5,
        ..settings
    });
    renderer
        .render_with_terrain(&prepared, &view, &changed)
        .expect("rebuilt IBL terrain frame");
    assert_eq!(2, renderer.terrain_ibl_uploads());

    // Attaching IBL without the PBR flag must bind the fallback and leave the
    // default arithmetic untouched; re-enabling PBR uploads again.
    renderer
        .render_with_terrain(&prepared, &view, &plain.clone().with_ibl_settings(settings))
        .expect("IBL attached without the PBR flag");
    assert!(!renderer.terrain_ibl_active());
    renderer
        .render_with_terrain(&prepared, &view, &lit)
        .expect("PBR + IBL after fallback");
    assert_eq!(3, renderer.terrain_ibl_uploads());
    assert!(renderer.terrain_ibl_active());

    // Empty frames open no pass and do not touch the IBL cache.
    renderer
        .render_with_terrain(&prepared, &view, &lit.clone().empty())
        .expect("empty PBR + IBL terrain frame");
    assert_eq!(0, renderer.terrain_draw_count());
    assert_eq!(3, renderer.terrain_ibl_uploads());

    // HDR shares the same group 3 and prepared bake.
    renderer
        .render_with_terrain_hdr(&prepared, &view, &lit, HdrPostSettings::default())
        .expect("HDR PBR + IBL terrain frame");
    assert_eq!(3, renderer.terrain_ibl_uploads());
    assert!(renderer.terrain_ibl_active());

    // The default path after all IBL work is still accepted.
    renderer
        .render(&prepared, &view)
        .expect("default frame after terrain IBL");
    assert_eq!(0, renderer.terrain_draw_count());
}

#[test]
fn noop_vegetation_pipeline_prepares_instances_and_empty_opens_no_pass() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer with vegetation pipelines");
    let terrain = terrain();
    let prepared = PreparedFrame::default();
    let view = view();
    let plain = frame(&terrain, [0.0, 0.0, 0.0]).with_max_chunks(4);

    // Default terrain: vegetation pipelines exist but nothing is prepared.
    renderer
        .render_with_terrain(&prepared, &view, &plain)
        .expect("terrain frame without vegetation");
    assert!(!renderer.terrain_vegetation_active());
    assert_eq!(0, renderer.terrain_vegetation_instances());

    // Four selected chunks, eight far-field candidates each, flat terrain:
    // all accepted. The near field is disabled here so this verifies the
    // chunk path's exact count.
    let settings = VegetationSettings {
        enabled: true,
        tufts_per_chunk: 8,
        max_instances: 64,
        near_radius: 0.0,
        near_density: 1.0,
        far_density: 1.0,
        density_falloff: 0.0,
        ..VegetationSettings::default()
    };
    let vegetated = plain.clone().with_vegetation(settings);
    renderer
        .render_with_terrain(&prepared, &view, &vegetated)
        .expect("vegetated terrain frame");
    assert!(renderer.terrain_vegetation_active());
    assert_eq!(32, renderer.terrain_vegetation_instances());

    // HDR selects the second vegetation pipeline without rebuilding resources.
    renderer
        .render_with_terrain_hdr(&prepared, &view, &vegetated, HdrPostSettings::default())
        .expect("HDR vegetated terrain frame");
    assert!(renderer.terrain_vegetation_active());
    assert_eq!(32, renderer.terrain_vegetation_instances());

    // Disabled settings on an otherwise valid frame open no pass.
    let disabled = plain.clone().with_vegetation(VegetationSettings {
        enabled: false,
        ..settings
    });
    renderer
        .render_with_terrain(&prepared, &view, &disabled)
        .expect("disabled vegetation frame");
    assert!(!renderer.terrain_vegetation_active());
    assert_eq!(0, renderer.terrain_vegetation_instances());

    // Removing vegetation and the default path both leave the draw list empty.
    renderer
        .render_with_terrain(&prepared, &view, &vegetated.clone().without_vegetation())
        .expect("vegetation removed");
    assert!(!renderer.terrain_vegetation_active());
    renderer
        .render(&prepared, &view)
        .expect("default frame after vegetation");
    assert!(!renderer.terrain_vegetation_active());
    assert_eq!(0, renderer.terrain_draw_count());
}

#[test]
fn noop_vegetation_casts_into_the_existing_terrain_csm() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer with vegetation shadow caster");
    let terrain = terrain();
    let prepared = PreparedFrame::default();
    let view = view();
    let plain = frame(&terrain, [0.0, 0.0, 0.0]).with_max_chunks(4);
    let settings = VegetationSettings {
        enabled: true,
        tufts_per_chunk: 8,
        max_instances: 64,
        near_radius: 0.0,
        near_density: 1.0,
        far_density: 1.0,
        density_falloff: 0.0,
        ..VegetationSettings::default()
    };
    let vegetated = plain.clone().with_vegetation(settings);

    // Vegetation without shadows: instances are prepared but the shadow map
    // (and therefore the vegetation caster pipeline) is not allocated.
    renderer
        .render_with_terrain(&prepared, &view, &vegetated)
        .expect("vegetated terrain without shadows");
    assert!(renderer.terrain_vegetation_active());
    assert_eq!(32, renderer.terrain_vegetation_instances());
    assert_eq!(0, renderer.terrain_shadow_cascades());
    assert!(!renderer.terrain_shadow_map_allocated());
    assert_eq!(0, renderer.terrain_shadow_map_allocations());

    // The same instance list is reused by the caster: enabling shadows adds no
    // second instance upload or shadow map, only the existing CSM pass.
    let shadowed = vegetated.clone().with_shadows(CsmSettings::default());
    renderer
        .render_with_terrain(&prepared, &view, &shadowed)
        .expect("vegetated terrain with terrain CSM");
    assert!(renderer.terrain_vegetation_active());
    assert_eq!(32, renderer.terrain_vegetation_instances());
    assert_eq!(4, renderer.terrain_shadow_cascades());
    assert!(renderer.terrain_shadow_map_allocated());
    assert_eq!(1, renderer.terrain_shadow_map_allocations());

    // Stable frame reuses the map and cascades.
    renderer
        .render_with_terrain(&prepared, &view, &shadowed)
        .expect("cached vegetated shadowed terrain");
    assert_eq!(1, renderer.terrain_shadow_map_allocations());

    // HDR shares the same prepared instances and CSM group.
    renderer
        .render_with_terrain_hdr(&prepared, &view, &shadowed, HdrPostSettings::default())
        .expect("HDR vegetated terrain with CSM");
    assert!(renderer.terrain_vegetation_active());
    assert_eq!(4, renderer.terrain_shadow_cascades());

    // Shadows back off: vegetation still draws, but no CSM sampling.
    renderer
        .render_with_terrain(&prepared, &view, &vegetated)
        .expect("vegetated terrain after shadows off");
    assert!(renderer.terrain_vegetation_active());
    assert_eq!(0, renderer.terrain_shadow_cascades());

    // Empty vegetation with shadows must not change the shadowed terrain-only
    // preparation: no vegetation pass, but the CSM still runs.
    renderer
        .render_with_terrain(&prepared, &view, &shadowed.clone().empty())
        .expect("empty shadowed terrain");
    assert!(!renderer.terrain_vegetation_active());
    assert_eq!(0, renderer.terrain_shadow_cascades());
}

#[test]
fn noop_terrain_normal_maps_upload_cache_and_stay_optional() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer with terrain normal-map bindings");
    let terrain = terrain();
    let prepared = PreparedFrame::default();
    let view = view();
    let plain = frame(&terrain, [0.0, 0.0, 0.0]).with_max_chunks(4);

    // Default frames bind the flat fallback and upload nothing.
    renderer
        .render_with_terrain(&prepared, &view, &plain)
        .expect("terrain frame without normal maps");
    assert_eq!(0, renderer.terrain_normal_map_uploads());
    assert_eq!(None, renderer.terrain_normal_map_id());
    assert!(!renderer.terrain_normal_maps_bound());
    assert!(!renderer.terrain_textures_bound());

    // Detail normals alone are valid and use the white albedo fallback.
    let normals = TerrainNormalMaps::default();
    let with_normals = plain.clone().with_normal_maps(&normals);
    renderer
        .render_with_terrain(&prepared, &view, &with_normals)
        .expect("normal-mapped terrain frame");
    assert_eq!(1, renderer.terrain_normal_map_uploads());
    assert_eq!(Some(normals.id()), renderer.terrain_normal_map_id());
    assert!(renderer.terrain_normal_maps_bound());
    assert!(!renderer.terrain_textures_bound());
    assert_eq!(0, renderer.terrain_texture_uploads());

    // Same id reuses the GPU array.
    let cloned = normals.clone();
    renderer
        .render_with_terrain(&prepared, &view, &plain.clone().with_normal_maps(&cloned))
        .expect("cached normal-mapped terrain frame");
    assert_eq!(1, renderer.terrain_normal_map_uploads());

    // Adding albedo uploads only the albedo array and keeps the normals.
    let textures = TerrainTextures::default();
    let both = plain
        .clone()
        .with_textures(&textures)
        .with_normal_maps(&normals);
    renderer
        .render_with_terrain(&prepared, &view, &both)
        .expect("textured and normal-mapped terrain frame");
    assert_eq!(1, renderer.terrain_texture_uploads());
    assert_eq!(1, renderer.terrain_normal_map_uploads());
    assert!(renderer.terrain_textures_bound());
    assert!(renderer.terrain_normal_maps_bound());

    // Changing only the normal id must not re-upload the albedo array.
    let layers = normals.mip(0).unwrap().layers().to_owned();
    let renamed = TerrainNormalMaps::from_rgba8(
        normals.width(),
        normals.height(),
        layers,
        normals.id().wrapping_add(1),
    )
    .unwrap();
    renderer
        .render_with_terrain(
            &prepared,
            &view,
            &plain
                .clone()
                .with_textures(&textures)
                .with_normal_maps(&renamed),
        )
        .expect("new normal id with unchanged albedo");
    assert_eq!(1, renderer.terrain_texture_uploads());
    assert_eq!(2, renderer.terrain_normal_map_uploads());
    assert_eq!(Some(renamed.id()), renderer.terrain_normal_map_id());

    // Removing normals keeps the cache and binds the flat fallback again.
    renderer
        .render_with_terrain(&prepared, &view, &plain.clone().with_textures(&textures))
        .expect("albedo without detail normals");
    assert_eq!(2, renderer.terrain_normal_map_uploads());
    assert_eq!(Some(renamed.id()), renderer.terrain_normal_map_id());
    assert!(!renderer.terrain_normal_maps_bound());
    assert!(renderer.terrain_textures_bound());

    // HDR shares the same material group without another upload.
    let hdr_frame = plain
        .clone()
        .with_textures(&textures)
        .with_normal_maps(&renamed);
    renderer
        .render_with_terrain_hdr(&prepared, &view, &hdr_frame, HdrPostSettings::default())
        .expect("HDR textured and normal-mapped terrain frame");
    assert_eq!(1, renderer.terrain_texture_uploads());
    assert_eq!(2, renderer.terrain_normal_map_uploads());

    // Empty frames open no pass and do not touch either cache.
    renderer
        .render_with_terrain(&prepared, &view, &both.clone().empty())
        .expect("empty normal-mapped terrain frame");
    assert_eq!(0, renderer.terrain_draw_count());
    assert_eq!(1, renderer.terrain_texture_uploads());
    assert_eq!(2, renderer.terrain_normal_map_uploads());

    // The default space path still constructs and draws after the group grew.
    renderer
        .render(&prepared, &view)
        .expect("default frame after normal maps");
    assert_eq!(0, renderer.terrain_draw_count());
}

#[test]
fn noop_water_pipeline_prepares_a_camera_grid_and_empty_opens_no_pass() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer with water pipelines");
    let terrain = terrain();
    let prepared = PreparedFrame::default();
    let view = view();
    let plain = frame(&terrain, [0.0, 0.0, 0.0]).with_max_chunks(4);

    // Default terrain: the water pipelines exist but nothing is prepared.
    renderer
        .render_with_terrain(&prepared, &view, &plain)
        .expect("terrain frame without water");
    assert!(!renderer.terrain_water_active());
    assert_eq!(0, renderer.terrain_water_vertices());
    assert_eq!(0, renderer.terrain_water_indices());
    assert_eq!(0, renderer.terrain_water_grid_quads());

    // Enabled water builds the camera-centred grid with the documented counts.
    let settings = WaterSettings {
        enabled: true,
        water_level: 25.0,
        radius: 512.0,
        grid_quads: 8,
        ..WaterSettings::default()
    };
    let watered = plain.clone().with_water(settings);
    renderer
        .render_with_terrain(&prepared, &view, &watered)
        .expect("watered terrain frame");
    assert!(renderer.terrain_water_active());
    assert_eq!(81, renderer.terrain_water_vertices());
    assert_eq!(384, renderer.terrain_water_indices());
    assert_eq!(8, renderer.terrain_water_grid_quads());

    // HDR selects the second water pipeline without rebuilding the grid.
    renderer
        .render_with_terrain_hdr(&prepared, &view, &watered, HdrPostSettings::default())
        .expect("HDR watered terrain frame");
    assert!(renderer.terrain_water_active());
    assert_eq!(81, renderer.terrain_water_vertices());

    // Disabled/inert settings and an empty terrain frame open no pass.
    renderer
        .render_with_terrain(
            &prepared,
            &view,
            &plain.clone().with_water(WaterSettings {
                enabled: false,
                ..settings
            }),
        )
        .expect("disabled water frame");
    assert!(!renderer.terrain_water_active());
    assert_eq!(0, renderer.terrain_water_vertices());

    renderer
        .render_with_terrain(&prepared, &view, &watered.clone().empty())
        .expect("empty watered terrain frame");
    assert!(!renderer.terrain_water_active());
    assert_eq!(0, renderer.terrain_draw_count());

    // Removing water and the default space path both leave the pass closed.
    renderer
        .render_with_terrain(&prepared, &view, &watered.clone().without_water())
        .expect("water removed");
    assert!(!renderer.terrain_water_active());
    renderer
        .render(&prepared, &view)
        .expect("default frame after water");
    assert!(!renderer.terrain_water_active());
}

#[test]
fn noop_renderer_draws_terrain_on_both_hdr_and_srgb_paths() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer with terrain pipelines");
    let terrain = terrain();
    let prepared = PreparedFrame::default();
    let view = view();
    let terrain_frame = frame(&terrain, [0.0, 0.0, 0.0]).with_max_chunks(8);

    renderer
        .render_with_terrain(&prepared, &view, &terrain_frame)
        .expect("sRGB terrain frame");
    renderer
        .render_with_terrain_hdr(&prepared, &view, &terrain_frame, HdrPostSettings::default())
        .expect("HDR terrain frame");

    // The default path after HDR still works and does not inherit terrain.
    renderer
        .render(&prepared, &view)
        .expect("default frame after terrain");
    assert_eq!(0, renderer.terrain_draw_count());
}
