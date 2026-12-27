//! NOOP coverage for the shared PBR/terrain/vegetation CSM.
//!
//! A custom `CameraFrame` scene with a matching non-empty terrain frame must
//! use exactly one shadow map for all three caster families and for all three
//! receivers. The NOOP backend validates the shared bind groups, the terrain
//! and vegetation caster pipelines built against the PBR pass layout, and every
//! render pass without creating pixels.

use std::sync::Arc;

use glam::{Mat4, Vec3};
use oncraft_client_core::{
    CameraFrame, CameraView, Heightmap, PreparedFrame, Terrain, TerrainConfig, ViewDescription,
    CAMERA_FAR, CAMERA_FOV_Y, CAMERA_NEAR,
};
use oncraft_wgpu_renderer::shader_material::{
    CustomShaderBlend, CustomShaderCull, CustomShaderSpec, ShaderMaterialAbi,
};
use oncraft_wgpu_renderer::{
    bar_mesh, CsmSettings, DirectionalLight, FrameOptions, HdrPostSettings, Material, PbrDraw,
    PbrFrame, RendererOptions, SkinnedDraw, SkinnedFrame, SkinnedMeshHandle, SkinnedPbrMaterial,
    TerrainFrame, VegetationSettings, WgpuRenderer, SHARED_CASTER_ORDER,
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

/// Sparse near field plus a larger budget so the caster list covers the whole
/// selected terrain instead of only the few nearest tufts.
fn wide_grass() -> VegetationSettings {
    VegetationSettings {
        enabled: true,
        tufts_per_chunk: 64,
        max_instances: 8_192,
        max_distance: 4_096.0,
        near_radius: 256.0,
        near_density: 0.005,
        far_density: 0.5,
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

#[test]
fn noop_shared_csm_caster_culling_is_per_cascade_and_deterministic() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer with shared CSM");
    let terrain = terrain();
    let frame = camera();
    let view = custom_view(frame);
    let terrain_frame = TerrainFrame::from_camera_frame(&terrain, &frame)
        .with_max_chunks(16)
        .with_shadows(CsmSettings::default())
        .with_vegetation(wide_grass());
    let pbr_frame = pbr(&frame);
    let prepared = PreparedFrame::default();

    renderer
        .render_with_pbr_and_terrain(&prepared, &view, &pbr_frame, &terrain_frame)
        .expect("shared CSM culling frame");
    let first = renderer.shared_shadow_culling_stats();
    assert!(first.is_active());
    assert_eq!(4, first.active_cascades);
    assert_eq!(1, renderer.shared_shadow_pbr_casters());
    assert_eq!(4, first.totals.pbr.input);
    assert_eq!(
        first.totals.pbr.input,
        first.totals.pbr.visible + first.totals.pbr.culled
    );
    assert!(
        first.totals.pbr.culled > 0,
        "the cube is behind the first cascades and must be culled there"
    );
    assert!(first.totals.vegetation.input > 0);
    assert_eq!(
        first.totals.vegetation.input,
        first.totals.vegetation.visible + first.totals.vegetation.culled
    );
    assert!(first.totals.vegetation.culled > 0);
    for cascade in 0..first.active_cascades as usize {
        let stats = first.cascade(cascade).expect("active cascade stats");
        assert_eq!(1, stats.pbr.input);
        assert_eq!(
            stats.pbr.input,
            stats.pbr.visible + stats.pbr.culled,
            "cascade {cascade} PBR invariants"
        );
        assert_eq!(
            renderer.shared_shadow_terrain_casters(),
            stats.terrain.input
        );
        assert_eq!(0, stats.terrain.culled);
        assert_eq!(
            renderer.shared_shadow_vegetation_casters(),
            stats.vegetation.input
        );
        assert_eq!(
            stats.vegetation.input,
            stats.vegetation.visible + stats.vegetation.culled
        );
        assert_eq!(0, stats.skinned.culled);
    }
    let total = first.total_counts();
    assert_eq!(total.input, total.visible + total.culled);

    // Repeating the same frame reproduces the exact same counters.
    renderer
        .render_with_pbr_and_terrain(&prepared, &view, &pbr_frame, &terrain_frame)
        .expect("repeated shared CSM culling frame");
    assert_eq!(first, renderer.shared_shadow_culling_stats());

    // A caster 1,000 km away is still an input (PBR colour culling is off) but
    // is outside every cascade light frustum, so it is culled from all four.
    let mut with_far = pbr_frame.clone();
    with_far.push(PbrDraw::cube(
        Mat4::from_scale_rotation_translation(
            Vec3::splat(8.0),
            glam::Quat::from_rotation_y(0.4),
            Vec3::new(1_000_000.0, 0.0, 0.0),
        ),
        Material::new([0.8, 0.5, 0.2, 1.0], 0.0, 0.5, [0.0; 3]),
    ));
    renderer
        .render_with_pbr_and_terrain(&prepared, &view, &with_far, &terrain_frame)
        .expect("shared CSM frame with a far caster");
    let second = renderer.shared_shadow_culling_stats();
    assert_eq!(first.totals.pbr.input + 4, second.totals.pbr.input);
    assert_eq!(first.totals.pbr.visible, second.totals.pbr.visible);
    assert_eq!(first.totals.pbr.culled + 4, second.totals.pbr.culled);
    assert_eq!(
        first.totals.vegetation, second.totals.vegetation,
        "an unchanged vegetation list must produce identical caster counters"
    );
    // The pre-selection diagnostic still counts every PBR caster.
    assert_eq!(2, renderer.shared_shadow_pbr_casters());
    assert_eq!(1, renderer.shared_shadow_map_allocations());

    // Returning to the default path clears the shared counters.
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
        .render(&prepared, &space_view)
        .expect("default frame after culling");
    assert_eq!(
        oncraft_wgpu_renderer::SharedShadowCullingStats::default(),
        renderer.shared_shadow_culling_stats()
    );
}

fn skinned_bar() -> SkinnedFrame {
    SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![bar_mesh()],
        vec![SkinnedDraw::new(
            "bar",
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
        .render_with_pbr_and_terrain_hdr_and_skinned_options(
            &prepared,
            &view,
            &pbr_frame,
            &terrain_frame,
            HdrPostSettings::default(),
            Some(&skinned),
            FrameOptions::default().with_depth_prepass(),
        )
        .expect("skinned shared CSM frame");
    assert!(renderer.shared_shadow_active());
    assert_eq!(1, renderer.skinned_draw_count());
    assert!(
        renderer.skinned_depth_prepass_active(),
        "shared-CSM prepass must also build the skinned Equal/no-write variant"
    );
    assert_eq!(1, renderer.shared_shadow_skinned_casters());
    assert_eq!(1, renderer.shared_shadow_map_allocations());
    let stats = renderer.shared_shadow_culling_stats();
    assert_eq!(4, stats.totals.skinned.input);
    assert_eq!(4, stats.totals.skinned.visible);
    assert_eq!(
        0, stats.totals.skinned.culled,
        "skinned casters stay unculled"
    );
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
    assert_eq!(
        0,
        renderer.shared_shadow_culling_stats().totals.skinned.input
    );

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

const CUSTOM_SKINNED_SHADOW_WGSL: &str = r#"
struct Frame {
    view_proj: mat4x4<f32>,
    camera_position: vec4<f32>,
    light_direction: vec4<f32>,
    light_color: vec4<f32>,
    ambient: vec4<f32>,
    light_view_proj: array<mat4x4<f32>, 4>,
    cascade_splits: vec4<f32>,
    shadow_params: vec4<f32>,
};
@group(0) @binding(0) var<uniform> frame: Frame;
@group(0) @binding(1) var<storage, read> palette: array<mat4x4<f32>>;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;

struct VsIn {
    @location(0) position: vec3<f32>,
    @location(3) joint_indices: vec4<u32>,
    @location(4) weights: vec4<f32>,
    @location(5) model_0: vec4<f32>,
    @location(6) model_1: vec4<f32>,
    @location(7) model_2: vec4<f32>,
    @location(8) model_3: vec4<f32>,
    @location(15) skin: vec4<u32>,
};
struct VsOut {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) color: vec4<f32>,
};
@vertex fn vs_main(input: VsIn) -> VsOut {
    var blended = mat4x4<f32>(
        vec4<f32>(0.0), vec4<f32>(0.0), vec4<f32>(0.0), vec4<f32>(0.0),
    );
    for (var i = 0u; i < 4u; i = i + 1u) {
        let weight = input.weights[i];
        if (weight > 0.0) {
            blended = blended + palette[input.skin.x + input.joint_indices[i]] * weight;
        }
    }
    let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3);
    let local = blended * vec4<f32>(input.position, 1.0);
    var out: VsOut;
    out.clip_position = frame.view_proj * (model * local);
    out.color = material_params[0];
    return out;
}
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> {
    return input.color;
}
@fragment fn fs_depth(input: VsOut, @builtin(front_facing) front_facing: bool) {
    if (!front_facing && material_params[0].a < 0.5) {
        discard;
    }
}
"#;

#[test]
fn noop_shared_csm_custom_skinned_shader_casts_from_vs_main() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer with custom skinned shared CSM");
    let terrain = terrain();
    let frame = camera();
    let view = custom_view(frame);
    let terrain_frame = TerrainFrame::from_camera_frame(&terrain, &frame)
        .with_max_chunks(16)
        .with_shadows(CsmSettings::default());
    let pbr_frame = pbr(&frame);
    let prepared = PreparedFrame::default();
    let spec = CustomShaderSpec::new_with_abi(
        "skinned-shadow-caster",
        CUSTOM_SKINNED_SHADOW_WGSL,
        [[0.3, 0.7, 0.9, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Opaque,
        CustomShaderCull::Back,
        ShaderMaterialAbi::Skinned,
    )
    .expect("valid skinned custom shader");
    assert!(spec.reflection.has_depth_entry);
    let draw = SkinnedDraw::new(
        "custom-bar",
        SkinnedMeshHandle::new(0),
        Mat4::from_scale_rotation_translation(
            Vec3::new(8.0, 16.0, 8.0),
            glam::Quat::IDENTITY,
            Vec3::new(0.0, 4.0, -12.0),
        ),
        Material::new([0.2, 0.8, 0.4, 1.0], 0.0, 0.5, [0.0; 3]),
        vec![Mat4::IDENTITY; 2],
    )
    .with_pbr(Some(SkinnedPbrMaterial {
        custom_shader: Some(Arc::new(spec)),
        ..SkinnedPbrMaterial::default()
    }));
    let skinned =
        SkinnedFrame::with_content(DirectionalLight::default(), vec![bar_mesh()], vec![draw]);
    renderer
        .render_with_pbr_and_terrain_hdr_and_skinned_options(
            &prepared,
            &view,
            &pbr_frame,
            &terrain_frame,
            HdrPostSettings::default(),
            Some(&skinned),
            FrameOptions::default().with_depth_prepass(),
        )
        .expect("custom skinned shared CSM frame");
    assert_eq!(1, renderer.skinned_draw_count());
    assert!(renderer.skinned_depth_prepass_active());
    assert_eq!(1, renderer.shared_shadow_skinned_casters());
    assert_eq!(1, renderer.shared_shadow_map_allocations());
}

const CUSTOM_SKINNED_SHADOW_SAMPLING_WGSL: &str = r#"
struct Frame {
    view_proj: mat4x4<f32>,
    camera_position: vec4<f32>,
    light_direction: vec4<f32>,
    light_color: vec4<f32>,
    ambient: vec4<f32>,
    light_view_proj: array<mat4x4<f32>, 4>,
    cascade_splits: vec4<f32>,
    shadow_params: vec4<f32>,
};
@group(0) @binding(0) var<uniform> frame: Frame;
@group(0) @binding(1) var<storage, read> palette: array<mat4x4<f32>>;
@group(0) @binding(2) var shadow_map: texture_depth_2d_array;
@group(0) @binding(3) var shadow_sampler: sampler_comparison;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;

struct VsIn {
    @location(0) position: vec3<f32>,
    @location(3) joint_indices: vec4<u32>,
    @location(4) weights: vec4<f32>,
    @location(5) model_0: vec4<f32>,
    @location(6) model_1: vec4<f32>,
    @location(7) model_2: vec4<f32>,
    @location(8) model_3: vec4<f32>,
    @location(15) skin: vec4<u32>,
};
struct VsOut {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) uv: vec2<f32>,
};
@vertex fn vs_main(input: VsIn) -> VsOut {
    var blended = mat4x4<f32>(
        vec4<f32>(0.0), vec4<f32>(0.0), vec4<f32>(0.0), vec4<f32>(0.0),
    );
    for (var i = 0u; i < 4u; i = i + 1u) {
        let weight = input.weights[i];
        if (weight > 0.0) {
            blended = blended + palette[input.skin.x + input.joint_indices[i]] * weight;
        }
    }
    let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3);
    var out: VsOut;
    out.clip_position = frame.view_proj * (model * (blended * vec4<f32>(input.position, 1.0)));
    out.uv = vec2<f32>(0.5, 0.5);
    return out;
}
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> {
    let lit = textureSampleCompareLevel(shadow_map, shadow_sampler, input.uv, 0, 0.5);
    return material_params[0] * lit;
}
"#;

#[test]
fn noop_shared_csm_custom_skinned_shadow_sampling_with_prepass_falls_back_to_builtin_caster() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer with custom shadow-sampling skinned shared CSM");
    let terrain = terrain();
    let frame = camera();
    let view = custom_view(frame);
    let terrain_frame = TerrainFrame::from_camera_frame(&terrain, &frame)
        .with_max_chunks(16)
        .with_shadows(CsmSettings::default());
    let pbr_frame = pbr(&frame);
    let prepared = PreparedFrame::default();
    let spec = CustomShaderSpec::new_with_abi(
        "skinned-shadow-sampling",
        CUSTOM_SKINNED_SHADOW_SAMPLING_WGSL,
        [[0.4, 0.6, 0.8, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Opaque,
        CustomShaderCull::Back,
        ShaderMaterialAbi::Skinned,
    )
    .expect("valid skinned shadow-sampling shader");
    let draw = SkinnedDraw::new(
        "custom-shadow-receiver",
        SkinnedMeshHandle::new(0),
        Mat4::from_scale_rotation_translation(
            Vec3::new(8.0, 16.0, 8.0),
            glam::Quat::IDENTITY,
            Vec3::new(0.0, 4.0, -12.0),
        ),
        Material::new([0.2, 0.8, 0.4, 1.0], 0.0, 0.5, [0.0; 3]),
        vec![Mat4::IDENTITY; 2],
    )
    .with_pbr(Some(SkinnedPbrMaterial {
        custom_shader: Some(Arc::new(spec)),
        ..SkinnedPbrMaterial::default()
    }));
    let skinned =
        SkinnedFrame::with_content(DirectionalLight::default(), vec![bar_mesh()], vec![draw]);
    renderer
        .render_with_pbr_and_terrain_hdr_and_skinned_options(
            &prepared,
            &view,
            &pbr_frame,
            &terrain_frame,
            HdrPostSettings::default(),
            Some(&skinned),
            FrameOptions::default().with_depth_prepass(),
        )
        .expect("custom shadow-sampling skinned shared CSM frame");
    assert_eq!(1, renderer.skinned_draw_count());
    assert!(renderer.skinned_depth_prepass_active());
    assert_eq!(1, renderer.shared_shadow_skinned_casters());
    assert_eq!(1, renderer.shared_shadow_map_allocations());
}
