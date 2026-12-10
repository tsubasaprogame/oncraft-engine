//! NOOP coverage for the shared PBR/terrain/vegetation CSM.
//!
//! A custom `CameraFrame` scene with a matching non-empty terrain frame must
//! use exactly one shadow map for all three caster families and for all three
//! receivers. The NOOP backend validates the shared bind groups, the terrain
//! and vegetation caster pipelines built against the PBR pass layout, and every
//! render pass without creating pixels.

use glam::{Mat4, Vec3};
use oncraft_client_core::{
    CameraFrame, CameraView, Heightmap, PreparedFrame, Terrain, TerrainConfig, ViewDescription,
    CAMERA_FAR, CAMERA_FOV_Y, CAMERA_NEAR,
};
use oncraft_wgpu_renderer::{
    bar_mesh, CsmSettings, DirectionalLight, HdrPostSettings, Material, PbrDraw, PbrFrame,
    RendererOptions, SkinnedDraw, SkinnedFrame, SkinnedMeshHandle, TerrainFrame,
    VegetationSettings, WgpuRenderer, SHARED_CASTER_ORDER,
};

const WIDTH: u32 = 320;
const HEIGHT: u32 = 200;

fn terrain() -> Terrain {
    let mut config = TerrainConfig::new(2_048.0, 8, 8, 80.0, 3).unwrap();
    config.base_segments = 4;
    let heightmap = Heightmap::flat(17, 17, 0.4).unwrap();
    Terrain::new(config, heightmap).unwrap()
}

fn camera() -> CameraFrame {
    CameraFrame::from_look_at(
        Vec3::new(256.0, 120.0, 512.0),
        Vec3::new(256.0, 80.0, 0.0),
        CAMERA_FOV_Y,
        CAMERA_NEAR,
        CAMERA_FAR,
        WIDTH as f32,
        HEIGHT as f32,
    )
    .expect("valid camera frame")
}

fn custom_view(frame: CameraFrame) -> ViewDescription {
    let mut view = ViewDescription::new(
        CameraView {
            view_width: WIDTH as f32,
            view_height: HEIGHT as f32,
            ..CameraView::default()
        },
        WIDTH,
        HEIGHT,
    )
    .with_camera_frame(frame);
    view.elapsed_seconds = 2.0;
    view
}

fn pbr(frame: &CameraFrame) -> PbrFrame {
    let world = Mat4::from_scale_rotation_translation(
        Vec3::splat(8.0),
        glam::Quat::from_rotation_y(0.4),
        Vec3::new(256.0, 90.0, 8.0),
    );
    PbrFrame::with_draws(
        DirectionalLight::default(),
        vec![PbrDraw::cube(
            frame.render_model(world),
            Material::new([0.8, 0.5, 0.2, 1.0], 0.0, 0.5, [0.0; 3]),
        )],
    )
}

fn grass() -> VegetationSettings {
    VegetationSettings {
        enabled: true,
        tufts_per_chunk: 8,
        max_instances: 256,
        max_distance: 4_096.0,
        near_radius: 256.0,
        near_density: 0.5,
        far_density: 0.25,
        density_falloff: 0.0,
        shadow_caster_distance: 4_096.0,
        ..VegetationSettings::default()
    }
}

#[test]
fn noop_shared_csm_uses_one_map_and_ordered_casters() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer with shared CSM");
    let terrain = terrain();
    let frame = camera();
    let view = custom_view(frame);
    let terrain_frame = TerrainFrame::from_camera_frame(&terrain, &frame)
        .with_max_chunks(16)
        .with_shadows(CsmSettings::default())
        .with_vegetation(grass());
    let pbr_frame = pbr(&frame);
    let prepared = PreparedFrame::default();

    renderer
        .render_with_pbr_and_terrain(&prepared, &view, &pbr_frame, &terrain_frame)
        .expect("shared CSM sRGB frame");

    assert!(renderer.shared_shadow_active());
    assert!(renderer.shared_shadow_map_allocated());
    assert_eq!(1, renderer.shared_shadow_map_allocations());
    assert_eq!(4, renderer.shared_shadow_cascade_count());
    assert_eq!(["pbr", "terrain", "vegetation"], SHARED_CASTER_ORDER);
    assert_eq!(1, renderer.shared_shadow_pbr_casters());
    assert!(renderer.shared_shadow_terrain_casters() > 0);
    assert!(renderer.shared_shadow_vegetation_casters() > 0);
    assert_eq!(
        [
            renderer.shared_shadow_pbr_casters(),
            renderer.shared_shadow_terrain_casters(),
            renderer.shared_shadow_vegetation_casters()
        ],
        renderer.shared_shadow_casters()
    );
    // The shared map is the eager PBR map; terrain never allocates its own.
    assert!(!renderer.terrain_shadow_map_allocated());
    assert_eq!(0, renderer.terrain_shadow_map_allocations());
    assert_eq!(4, renderer.terrain_shadow_cascades());

    // HDR shares the same map, casters and binding.
    renderer
        .render_with_pbr_and_terrain_hdr(
            &prepared,
            &view,
            &pbr_frame,
            &terrain_frame,
            HdrPostSettings::default(),
        )
        .expect("shared CSM HDR frame");
    assert!(renderer.shared_shadow_active());
    assert_eq!(1, renderer.shared_shadow_map_allocations());
    assert_eq!(0, renderer.terrain_shadow_map_allocations());
}

fn skinned_bar() -> SkinnedFrame {
    SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![bar_mesh()],
        vec![SkinnedDraw::new(
            SkinnedMeshHandle::new(0),
            Mat4::from_scale_rotation_translation(
                Vec3::new(8.0, 16.0, 8.0),
                glam::Quat::IDENTITY,
                Vec3::new(0.0, 4.0, -12.0),
            ),
            Material::new([0.2, 0.8, 0.4, 1.0], 0.0, 0.5, [0.0; 3]),
            vec![Mat4::IDENTITY; 2],
        )],
    )
}

#[test]
fn noop_shared_csm_skinned_caster_is_opt_in() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer with skinned shared CSM");
    let terrain = terrain();
    let frame = camera();
    let view = custom_view(frame);
    let terrain_frame = TerrainFrame::from_camera_frame(&terrain, &frame)
        .with_max_chunks(16)
        .with_shadows(CsmSettings::default());
    let pbr_frame = pbr(&frame);
    let prepared = PreparedFrame::default();
    let skinned = skinned_bar();

    // Shadows on: the skinned draws join the existing shared casters and the
    // colour pass samples the same map. NOOP validates every pipeline/bind
    // group and the additional draw calls inside the existing cascade passes.
    renderer
        .render_with_pbr_and_terrain_hdr_and_skinned(
            &prepared,
            &view,
            &pbr_frame,
            &terrain_frame,
            HdrPostSettings::default(),
            Some(&skinned),
        )
        .expect("skinned shared CSM frame");
    assert!(renderer.shared_shadow_active());
    assert_eq!(1, renderer.skinned_draw_count());
    assert_eq!(1, renderer.shared_shadow_skinned_casters());
    assert_eq!(1, renderer.shared_shadow_map_allocations());
    assert_eq!(
        [
            renderer.shared_shadow_pbr_casters(),
            renderer.shared_shadow_terrain_casters(),
            renderer.shared_shadow_vegetation_casters()
        ],
        renderer.shared_shadow_casters(),
        "the base three-caster diagnostic must stay unchanged"
    );

    // Shadows off: the same non-empty frame still draws through the original
    // unshadowed pipeline but contributes no caster.
    let unshadowed = skinned.clone().without_shadows();
    renderer
        .render_with_pbr_and_terrain_hdr_and_skinned(
            &prepared,
            &view,
            &pbr_frame,
            &terrain_frame,
            HdrPostSettings::default(),
            Some(&unshadowed),
        )
        .expect("skinned shared CSM frame without skinned shadows");
    assert!(renderer.shared_shadow_active());
    assert_eq!(1, renderer.skinned_draw_count());
    assert_eq!(0, renderer.shared_shadow_skinned_casters());
    assert_eq!(1, renderer.shared_shadow_map_allocations());

    // No skinned content: no skinned caster and an unchanged shared map.
    renderer
        .render_with_pbr_and_terrain_hdr_and_skinned(
            &prepared,
            &view,
            &pbr_frame,
            &terrain_frame,
            HdrPostSettings::default(),
            None,
        )
        .expect("shared CSM frame without skinned content");
    assert_eq!(0, renderer.skinned_draw_count());
    assert_eq!(0, renderer.shared_shadow_skinned_casters());
    assert_eq!(1, renderer.shared_shadow_map_allocations());
}

#[test]
fn noop_shared_csm_leaves_default_and_partial_paths_alone() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer with shared CSM");
    let terrain = terrain();
    let frame = camera();
    let prepared = PreparedFrame::default();
    let pbr_frame = pbr(&frame);

    // Space PBR: the default path keeps its own CSM and never touches terrain.
    let space_view = ViewDescription::new(
        CameraView {
            view_width: WIDTH as f32,
            view_height: HEIGHT as f32,
            ..CameraView::default()
        },
        WIDTH,
        HEIGHT,
    );
    renderer
        .render_with_pbr(
            &prepared,
            &space_view,
            &PbrFrame::with_draws(
                DirectionalLight::default(),
                vec![PbrDraw::cube(
                    Mat4::from_scale(Vec3::splat(4.0)),
                    Material::default(),
                )],
            ),
        )
        .expect("default space PBR frame");
    assert!(!renderer.shared_shadow_active());
    assert_eq!(0, renderer.shared_shadow_map_allocations());
    assert_eq!([0; 3], renderer.shared_shadow_casters());

    // Custom frame without terrain: PBR-only behavior.
    renderer
        .render_with_pbr(&prepared, &custom_view(frame), &pbr_frame)
        .expect("custom-frame PBR-only frame");
    assert!(!renderer.shared_shadow_active());
    assert_eq!(0, renderer.shared_shadow_map_allocations());

    // Custom frame with an empty terrain frame: no terrain caster, no terrain
    // map, and the shared mode stays off so the frame is PBR-only.
    let empty = TerrainFrame::from_camera_frame(&terrain, &frame)
        .with_shadows(CsmSettings::default())
        .empty();
    renderer
        .render_with_pbr_and_terrain(&prepared, &custom_view(frame), &pbr_frame, &empty)
        .expect("custom-frame PBR + empty terrain");
    assert!(!renderer.shared_shadow_active());
    assert_eq!(0, renderer.shared_shadow_map_allocations());
    assert_eq!(0, renderer.terrain_shadow_map_allocations());

    // A completing shared frame enables the mode, and returning to the default
    // path clears the per-frame diagnostics without releasing the map.
    let shared = TerrainFrame::from_camera_frame(&terrain, &frame)
        .with_max_chunks(16)
        .with_shadows(CsmSettings::default());
    renderer
        .render_with_pbr_and_terrain(&prepared, &custom_view(frame), &pbr_frame, &shared)
        .expect("shared frame");
    assert!(renderer.shared_shadow_active());
    assert_eq!(1, renderer.shared_shadow_map_allocations());

    renderer
        .render(&prepared, &space_view)
        .expect("default space frame after shared CSM");
    assert!(!renderer.shared_shadow_active());
    assert_eq!([0; 3], renderer.shared_shadow_casters());
    assert_eq!(1, renderer.shared_shadow_map_allocations());
    assert_eq!(0, renderer.terrain_shadow_map_allocations());
}
