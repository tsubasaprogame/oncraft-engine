//! GPU probe for the shared PBR/terrain/vegetation cascaded shadow map.
//!
//! One `CameraFrame` and one `CsmFrame` drive the PBR map, terrain chunks and
//! alpha-tested vegetation cards: PBR props cast onto terrain, terrain and
//! grass cast onto props/grass, and the whole scene stays camera-relative at
//! 16 km. The probe also proves the default space path is byte-identical and
//! that the HDR frame stays readable.
//!
//! `#[ignore]`: creates a Vulkan device. Run:
//! `RUST_MIN_STACK=33554432 cargo test -p oncraft-wgpu-renderer --test shared_shadow_gpu_probe -- --ignored --nocapture --test-threads=1`

use std::sync::Arc;

use glam::{Mat4, Quat, Vec3};
use oncraft_client_core::{
    CameraFrame, CameraView, Heightmap, PreparedFrame, Terrain, TerrainConfig, ViewDescription,
    CAMERA_FOV_Y,
};
use oncraft_wgpu_renderer::shader_material::{
    CustomShaderBlend, CustomShaderCull, CustomShaderSpec, ShaderMaterialAbi,
};
use oncraft_wgpu_renderer::{
    bar_mesh, CsmSettings, DirectionalLight, FrameOptions, HdrPostSettings, Material, ModelDraw,
    ModelMaterial, ModelMesh, ModelScene, NativeBackend, PbrDraw, PbrFrame, RendererOptions,
    SkinnedDraw, SkinnedFrame, SkinnedMeshHandle, SkinnedPbrMaterial, TerrainFrame,
    VegetationSettings, Vertex, WgpuRenderer, SHARED_CASTER_ORDER,
};

const WIDTH: u32 = 640;
const HEIGHT: u32 = 480;
const TOTAL: usize = (WIDTH as usize) * (HEIGHT as usize);

fn renderer() -> WgpuRenderer {
    WgpuRenderer::new_headless(
        RendererOptions {
            requested_backend: NativeBackend::Vulkan,
            model_dir: None,
            sky_dir: None,
            ..RendererOptions::default()
        },
        WIDTH,
        HEIGHT,
    )
    .expect("Vulkan headless renderer")
}

/// 64 km, 128 chunks of 512 m, flat at 20 m. Two origins 15,872 m apart (31
/// chunks) sit in identical relative positions, so LOD/chunk selection matches.
fn terrain() -> Terrain {
    let mut config = TerrainConfig::new(65_536.0, 128, 128, 100.0, 3).unwrap();
    config.base_segments = 4;
    let heightmap = Heightmap::flat(129, 129, 0.2).unwrap();
    Terrain::new(config, heightmap).unwrap()
}

fn camera(eye: Vec3, target: Vec3, far: f32) -> CameraFrame {
    CameraFrame::from_look_at(
        eye,
        target,
        CAMERA_FOV_Y,
        0.5,
        far,
        WIDTH as f32,
        HEIGHT as f32,
    )
    .expect("valid camera frame")
}

fn view(frame: CameraFrame, elapsed_seconds: f32) -> ViewDescription {
    let mut view =
        ViewDescription::new(CameraView::default(), WIDTH, HEIGHT).with_camera_frame(frame);
    view.elapsed_seconds = elapsed_seconds;
    view
}

fn light() -> DirectionalLight {
    // Low sun from the left/front: prop shadows fall toward the camera.
    DirectionalLight {
        direction: [-0.45, 0.7, -0.25],
        color: [1.0, 0.96, 0.9],
        intensity: 3.0,
        ambient: [0.03, 0.035, 0.045],
    }
}

fn pbr(frame: &CameraFrame, camera_relative_target: Vec3) -> PbrFrame {
    let cube_world = Mat4::from_scale_rotation_translation(
        Vec3::splat(12.0),
        Quat::from_rotation_y(0.4),
        frame.eye + camera_relative_target,
    );
    PbrFrame::with_draws(
        light(),
        vec![
            PbrDraw::cube(
                frame.render_model(cube_world),
                Material::new([0.75, 0.35, 0.12, 1.0], 0.0, 0.55, [0.0; 3]),
            ),
            PbrDraw::sphere(
                frame.render_model(Mat4::from_scale_rotation_translation(
                    Vec3::splat(7.0),
                    Quat::IDENTITY,
                    frame.eye + camera_relative_target + Vec3::new(-38.0, -4.0, 6.0),
                )),
                Material::new([0.2, 0.55, 0.85, 1.0], 0.4, 0.3, [0.0; 3]),
            ),
        ],
    )
}

fn grass() -> VegetationSettings {
    VegetationSettings {
        enabled: true,
        tufts_per_chunk: 24,
        max_instances: 32_768,
        min_height: 0.9,
        max_height: 2.4,
        min_width: 0.8,
        max_width: 1.8,
        max_distance: 600.0,
        near_radius: 96.0,
        near_density: 0.9,
        far_density: 0.02,
        density_falloff: 48.0,
        shadow_caster_distance: 600.0,
        ..VegetationSettings::default()
    }
}

fn changed_pixels(left: &[u8], right: &[u8], threshold: i32) -> usize {
    let (left, _) = left.as_chunks::<4>();
    let (right, _) = right.as_chunks::<4>();
    left.iter()
        .zip(right.iter())
        .filter(|(left, right)| {
            let difference = (0..3)
                .map(|channel| (i32::from(left[channel]) - i32::from(right[channel])).abs())
                .sum::<i32>();
            difference > threshold
        })
        .count()
}

fn average_luma(rgba: &[u8]) -> f64 {
    let (pixels, _) = rgba.as_chunks::<4>();
    let sum: f64 = pixels
        .iter()
        .map(|pixel| {
            0.2126 * f64::from(pixel[0])
                + 0.7152 * f64::from(pixel[1])
                + 0.0722 * f64::from(pixel[2])
        })
        .sum();
    sum / pixels.len() as f64
}

fn non_black_pixels(rgba: &[u8]) -> usize {
    rgba.as_chunks::<4>()
        .0
        .iter()
        .filter(|pixel| (0..3).map(|channel| pixel[channel] as u32).sum::<u32>() > 30)
        .count()
}

fn blown_out_pixels(rgba: &[u8]) -> usize {
    rgba.as_chunks::<4>()
        .0
        .iter()
        .filter(|pixel| (0..3).all(|channel| pixel[channel] >= 250))
        .count()
}

#[test]
#[ignore]
fn shared_csm_casts_props_terrain_and_vegetation_into_one_map() {
    let mut renderer = renderer();
    let prepared = PreparedFrame::default();
    let mut default_view = ViewDescription::new(CameraView::default(), WIDTH, HEIGHT);
    default_view.elapsed_seconds = 1.0;

    renderer
        .render(&prepared, &default_view)
        .expect("baseline space frame");
    let baseline = renderer.read_offscreen_rgba().expect("baseline readback").2;

    let terrain = terrain();
    let frame = camera(
        Vec3::new(0.0, 24.0, 160.0),
        Vec3::new(0.0, 20.0, 0.0),
        2_000.0,
    );
    let scene_view = view(frame, 2.0);
    let terrain_frame = TerrainFrame::from_camera_frame(&terrain, &frame)
        .with_max_chunks(96)
        .with_light(light())
        .with_vegetation(grass());
    let shadowed_pbr = pbr(&frame, Vec3::new(0.0, 20.0, -100.0));
    let unshadowed_pbr = shadowed_pbr.clone().without_shadows();
    let unshadowed_terrain = terrain_frame.clone().without_shadows();

    // A/B: same camera and geometry, no CSM at all versus the shared CSM.
    renderer
        .render_with_pbr_and_terrain(&prepared, &scene_view, &unshadowed_pbr, &unshadowed_terrain)
        .expect("unshadowed mixed frame");
    let unshadowed = renderer
        .read_offscreen_rgba()
        .expect("unshadowed readback")
        .2;

    renderer
        .render_with_pbr_and_terrain(&prepared, &scene_view, &shadowed_pbr, &terrain_frame)
        .expect("shared CSM mixed frame");
    let shadowed = renderer.read_offscreen_rgba().expect("shadowed readback").2;

    assert!(renderer.shared_shadow_active(), "shared CSM must be active");
    assert!(renderer.shared_shadow_map_allocated());
    assert_eq!(1, renderer.shared_shadow_map_allocations());
    assert_eq!(4, renderer.shared_shadow_cascade_count());
    assert_eq!(["pbr", "terrain", "vegetation"], SHARED_CASTER_ORDER);
    let [pbr_casters, terrain_casters, vegetation_casters] = renderer.shared_shadow_casters();
    println!(
        "shared casters: pbr {pbr_casters}, terrain {terrain_casters}, vegetation {vegetation_casters}"
    );
    assert_eq!(2, pbr_casters);
    assert!(terrain_casters > 0, "terrain must cast into the shared map");
    assert!(
        vegetation_casters > 0,
        "vegetation must cast into the shared map"
    );
    // The terrain-only map is never allocated in shared mode.
    assert!(!renderer.terrain_shadow_map_allocated());
    assert_eq!(0, renderer.terrain_shadow_map_allocations());

    let changed = changed_pixels(&unshadowed, &shadowed, 8);
    let unshadowed_luma = average_luma(&unshadowed);
    let shadowed_luma = average_luma(&shadowed);
    println!(
        "shared shadows changed {changed}/{TOTAL} pixels; luma {unshadowed_luma:.3} -> {shadowed_luma:.3}"
    );
    assert!(
        changed > 500,
        "shared shadows must visibly change the frame, changed {changed}"
    );
    assert!(
        shadowed_luma < unshadowed_luma,
        "shadows must darken the frame: {unshadowed_luma:.3} -> {shadowed_luma:.3}"
    );

    // HDR shares the same map/bindings and stays readable.
    renderer
        .render_with_pbr_and_terrain_hdr(
            &prepared,
            &scene_view,
            &shadowed_pbr,
            &terrain_frame,
            HdrPostSettings::default(),
        )
        .expect("shared CSM HDR frame");
    let hdr = renderer.read_offscreen_rgba().expect("HDR readback").2;
    let non_black = non_black_pixels(&hdr);
    let blown_out = blown_out_pixels(&hdr);
    println!("shared CSM HDR non-black: {non_black}/{TOTAL}, blown out: {blown_out}");
    assert!(non_black > TOTAL / 4);
    assert!(blown_out < TOTAL / 4);
    assert_eq!(1, renderer.shared_shadow_map_allocations());

    // 16 km camera-relative pair. Same relative geometry and relative view,
    // no vegetation (world-anchored grass deliberately differs between world
    // points); terrain and PBR props must produce identical pixels.
    let near = camera(
        Vec3::new(0.0, 320.0, 0.0),
        Vec3::new(0.0, 20.0, -2_000.0),
        50_000.0,
    );
    let far = camera(
        Vec3::new(15_872.0, 320.0, 0.0),
        Vec3::new(15_872.0, 20.0, -2_000.0),
        50_000.0,
    );
    assert_eq!(near.view_proj, far.view_proj);
    assert_ne!(near.eye, far.eye);
    let near_terrain = TerrainFrame::from_camera_frame(&terrain, &near)
        .with_max_chunks(64)
        .with_light(light())
        .with_shadows(CsmSettings::default())
        .without_vegetation();
    let far_terrain = TerrainFrame::from_camera_frame(&terrain, &far)
        .with_max_chunks(64)
        .with_light(light())
        .with_shadows(CsmSettings::default())
        .without_vegetation();
    let near_pbr = pbr(&near, Vec3::new(0.0, 30.0, -120.0));
    let far_pbr = pbr(&far, Vec3::new(0.0, 30.0, -120.0));
    let near_view = view(near, 3.0);
    let far_view = view(far, 3.0);

    renderer
        .render_with_pbr_and_terrain(&prepared, &near_view, &near_pbr, &near_terrain)
        .expect("16 km near frame");
    let near_pixels = renderer.read_offscreen_rgba().expect("near readback").2;
    renderer
        .render_with_pbr_and_terrain(&prepared, &far_view, &far_pbr, &far_terrain)
        .expect("16 km far frame");
    let far_pixels = renderer.read_offscreen_rgba().expect("far readback").2;
    let jitter = changed_pixels(&near_pixels, &far_pixels, 2);
    println!("camera-relative 16 km shared CSM changed pixels: {jitter}");
    assert_eq!(0, jitter, "shared CSM must not jitter at 16 km");

    // Default path after every shared frame stays byte-identical.
    renderer
        .render(&prepared, &default_view)
        .expect("final default frame");
    let final_default = renderer
        .read_offscreen_rgba()
        .expect("final default readback")
        .2;
    assert_eq!(
        baseline, final_default,
        "the default sRGB space path must stay byte-identical after shared CSM frames"
    );
}

/// PBR cubes spanning the whole CSM range. The extra draw is a caster one
/// million metres away: it is outside every cascade light frustum and outside
/// the colour camera, so culling must drop it from all four cascades while the
/// rendered shadow image stays byte-identical.
fn culling_pbr(frame: &CameraFrame, include_outside: bool) -> PbrFrame {
    let mut draws = Vec::new();
    for (index, offset) in [
        Vec3::new(0.0, 2.0, -60.0),
        Vec3::new(30.0, 2.0, -180.0),
        Vec3::new(-40.0, 2.0, -320.0),
        Vec3::new(10.0, 2.0, -700.0),
    ]
    .into_iter()
    .enumerate()
    {
        let world = Mat4::from_scale_rotation_translation(
            Vec3::splat(5.0),
            Quat::from_rotation_y(index as f32 * 0.3),
            frame.eye + offset,
        );
        draws.push(PbrDraw::cube(
            frame.render_model(world),
            Material::new([0.65, 0.4, 0.2, 1.0], 0.0, 0.55, [0.0; 3]),
        ));
    }
    if include_outside {
        draws.push(PbrDraw::cube(
            Mat4::from_scale_rotation_translation(
                Vec3::splat(5.0),
                Quat::IDENTITY,
                Vec3::new(1_000_000.0, 0.0, 0.0),
            ),
            Material::new([0.2, 0.8, 0.4, 1.0], 0.0, 0.5, [0.0; 3]),
        ));
    }
    PbrFrame::with_draws(light(), draws)
}

#[test]
#[ignore]
fn shared_csm_caster_culling_drops_outside_casters_without_pixel_changes() {
    let mut renderer = match WgpuRenderer::new_headless(
        RendererOptions {
            requested_backend: NativeBackend::Vulkan,
            model_dir: None,
            sky_dir: None,
            ..RendererOptions::default()
        },
        WIDTH,
        HEIGHT,
    ) {
        Ok(renderer) => renderer,
        Err(error) => {
            eprintln!("skipping shared caster culling probe: no Vulkan adapter ({error})");
            return;
        }
    };
    let prepared = PreparedFrame::default();
    let terrain = terrain();
    let frame = camera(
        Vec3::new(0.0, 24.0, 160.0),
        Vec3::new(0.0, 20.0, 0.0),
        2_000.0,
    );
    let scene_view = view(frame, 2.0);
    let terrain_frame = TerrainFrame::from_camera_frame(&terrain, &frame)
        .with_max_chunks(96)
        .with_light(light())
        .with_vegetation(grass());
    let control = culling_pbr(&frame, false);
    let with_outside = culling_pbr(&frame, true);

    renderer
        .render_with_pbr_and_terrain(&prepared, &scene_view, &control, &terrain_frame)
        .expect("control shared CSM frame");
    let control_pixels = renderer.read_offscreen_rgba().expect("control readback").2;
    let control_stats = renderer.shared_shadow_culling_stats();
    assert!(control_stats.is_active());
    assert_eq!(4, control_stats.active_cascades);
    assert_eq!(4 * 4, control_stats.totals.pbr.input);
    assert!(
        control_stats.totals.pbr.culled > 0,
        "the four in-range cubes must be culled from at least some cascades"
    );
    assert_eq!(
        control_stats.totals.pbr.input,
        control_stats.totals.pbr.visible + control_stats.totals.pbr.culled
    );
    assert_eq!(
        control_stats.totals.vegetation.input,
        control_stats.totals.vegetation.visible + control_stats.totals.vegetation.culled
    );

    renderer
        .render_with_pbr_and_terrain(&prepared, &scene_view, &with_outside, &terrain_frame)
        .expect("shared CSM frame with an outside caster");
    let outside_pixels = renderer
        .read_offscreen_rgba()
        .expect("outside-caster readback")
        .2;
    let outside_stats = renderer.shared_shadow_culling_stats();
    let changed = changed_pixels(&control_pixels, &outside_pixels, 0);
    println!(
        "caster culling: pbr {:?} -> {:?}; changed {changed}/{TOTAL} pixels",
        control_stats.totals.pbr, outside_stats.totals.pbr
    );
    assert_eq!(
        0, changed,
        "a caster outside every cascade must not change the shadowed image"
    );
    assert_eq!(
        control_stats.totals.pbr.input + 4,
        outside_stats.totals.pbr.input
    );
    assert_eq!(
        control_stats.totals.pbr.visible,
        outside_stats.totals.pbr.visible
    );
    assert_eq!(
        control_stats.totals.pbr.culled + 4,
        outside_stats.totals.pbr.culled
    );
    assert_eq!(
        control_stats.totals.vegetation,
        outside_stats.totals.vegetation
    );
    assert_eq!(1, renderer.shared_shadow_map_allocations());

    // Repeating the exact frame reproduces both pixels and counters.
    renderer
        .render_with_pbr_and_terrain(&prepared, &scene_view, &with_outside, &terrain_frame)
        .expect("repeated shared CSM frame");
    let repeated_pixels = renderer.read_offscreen_rgba().expect("repeated readback").2;
    assert_eq!(outside_pixels, repeated_pixels);
    assert_eq!(outside_stats, renderer.shared_shadow_culling_stats());
}

const CUSTOM_GPU_SHADOW_WGSL: &str = r#"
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
    var out: VsOut;
    out.clip_position = frame.view_proj * (model * (blended * vec4<f32>(input.position, 1.0)));
    out.color = material_params[0];
    return out;
}
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> {
    return input.color;
}
@fragment fn fs_depth(input: VsOut, @builtin(front_facing) front_facing: bool) {
    if (!front_facing && material_params[0].a < 0.0) {
        discard;
    }
}
"#;

#[test]
#[ignore]
fn custom_skinned_shader_shadow_from_vs_main_darkens_ground() {
    let mut renderer = renderer();
    let prepared = PreparedFrame::default();
    let terrain = terrain();
    let frame = camera(
        Vec3::new(0.0, 24.0, 160.0),
        Vec3::new(0.0, 20.0, 0.0),
        2_000.0,
    );
    let scene_view = view(frame, 2.0);
    let terrain_frame = TerrainFrame::from_camera_frame(&terrain, &frame)
        .with_max_chunks(96)
        .with_light(light())
        .with_shadows(CsmSettings::default())
        .without_vegetation();
    let pbr_frame = pbr(&frame, Vec3::new(0.0, 20.0, -100.0));
    let spec = CustomShaderSpec::new_with_abi(
        "gpu-custom-shadow-bar",
        CUSTOM_GPU_SHADOW_WGSL,
        [[0.85, 0.3, 0.15, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Opaque,
        CustomShaderCull::Back,
        ShaderMaterialAbi::Skinned,
    )
    .expect("valid custom skinned shadow shader");
    let draw = SkinnedDraw::new(
        "custom-shadow-bar",
        SkinnedMeshHandle::new(0),
        Mat4::from_scale_rotation_translation(
            Vec3::new(16.0, 24.0, 16.0),
            Quat::IDENTITY,
            Vec3::new(0.0, 0.0, -40.0),
        ),
        Material::default(),
        vec![Mat4::IDENTITY; 2],
    )
    .with_pbr(Some(SkinnedPbrMaterial {
        custom_shader: Some(Arc::new(spec)),
        ..SkinnedPbrMaterial::default()
    }));
    let skinned_on = SkinnedFrame::with_content(light(), vec![bar_mesh()], vec![draw.clone()]);
    let skinned_off = skinned_on.clone().without_shadows();

    renderer
        .render_with_pbr_and_terrain_hdr_and_skinned_options(
            &prepared,
            &scene_view,
            &pbr_frame,
            &terrain_frame,
            HdrPostSettings::default(),
            Some(&skinned_on),
            FrameOptions::default(),
        )
        .expect("custom skinned shadow-on frame");
    let with_shadow = renderer
        .read_offscreen_rgba()
        .expect("shadow-on readback")
        .2;
    assert_eq!(1, renderer.skinned_draw_count());
    assert_eq!(1, renderer.shared_shadow_skinned_casters());
    assert_eq!(1, renderer.shared_shadow_map_allocations());

    renderer
        .render_with_pbr_and_terrain_hdr_and_skinned_options(
            &prepared,
            &scene_view,
            &pbr_frame,
            &terrain_frame,
            HdrPostSettings::default(),
            Some(&skinned_off),
            FrameOptions::default(),
        )
        .expect("custom skinned shadow-off frame");
    let without_shadow = renderer
        .read_offscreen_rgba()
        .expect("shadow-off readback")
        .2;
    assert_eq!(1, renderer.skinned_draw_count());
    assert_eq!(0, renderer.shared_shadow_skinned_casters());
    assert_eq!(1, renderer.shared_shadow_map_allocations());

    let additive_spec = CustomShaderSpec::new_with_abi(
        "gpu-custom-shadow-bar-additive",
        CUSTOM_GPU_SHADOW_WGSL,
        [[0.85, 0.3, 0.15, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Additive,
        CustomShaderCull::Back,
        ShaderMaterialAbi::Skinned,
    )
    .expect("valid additive custom skinned shadow shader");
    let additive_draw = draw.clone().with_pbr(Some(SkinnedPbrMaterial {
        custom_shader: Some(Arc::new(additive_spec)),
        ..SkinnedPbrMaterial::default()
    }));
    let additive_frame = SkinnedFrame::with_content(light(), vec![bar_mesh()], vec![additive_draw]);
    renderer
        .render_with_pbr_and_terrain_hdr_and_skinned_options(
            &prepared,
            &scene_view,
            &pbr_frame,
            &terrain_frame,
            HdrPostSettings::default(),
            Some(&additive_frame),
            FrameOptions::default(),
        )
        .expect("additive custom skinned frame");
    assert_eq!(1, renderer.skinned_draw_count());
    assert_eq!(
        0,
        renderer.shared_shadow_skinned_casters(),
        "additive custom skinned draw must not cast shadows"
    );
    assert_eq!(1, renderer.shared_shadow_map_allocations());

    let changed = changed_pixels(&without_shadow, &with_shadow, 8);
    let luma_on = average_luma(&with_shadow);
    let luma_off = average_luma(&without_shadow);
    println!(
        "custom skinned shadow changed {changed}/{TOTAL} pixels; luma {luma_off:.3} -> {luma_on:.3}"
    );
    assert!(
        changed > 500,
        "custom skinned caster must cast a visible shadow, changed {changed}"
    );
    assert!(
        luma_on < luma_off,
        "custom skinned shadow must darken the frame: {luma_off:.3} -> {luma_on:.3}"
    );
}

#[test]
#[ignore]
fn custom_skinned_fs_depth_discard_removes_ground_shadow() {
    let mut renderer = renderer();
    let prepared = PreparedFrame::default();
    let terrain = terrain();
    let frame = camera(
        Vec3::new(0.0, 24.0, 160.0),
        Vec3::new(0.0, 20.0, 0.0),
        2_000.0,
    );
    let scene_view = view(frame, 2.0);
    let terrain_frame = TerrainFrame::from_camera_frame(&terrain, &frame)
        .with_max_chunks(96)
        .with_light(light())
        .with_shadows(CsmSettings::default())
        .without_vegetation();
    let pbr_frame = pbr(&frame, Vec3::new(0.0, 20.0, -100.0));

    let make_frame = |wgsl: &str| {
        let spec = CustomShaderSpec::new_with_abi(
            "gpu-custom-shadow-discard",
            wgsl,
            [[0.85, 0.3, 0.15, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
            CustomShaderBlend::Opaque,
            CustomShaderCull::Back,
            ShaderMaterialAbi::Skinned,
        )
        .expect("valid custom skinned shadow shader");
        let draw = SkinnedDraw::new(
            "custom-shadow-discard",
            SkinnedMeshHandle::new(0),
            Mat4::from_scale_rotation_translation(
                Vec3::new(16.0, 24.0, 16.0),
                Quat::IDENTITY,
                Vec3::new(0.0, 0.0, -40.0),
            ),
            Material::default(),
            vec![Mat4::IDENTITY; 2],
        )
        .with_pbr(Some(SkinnedPbrMaterial {
            custom_shader: Some(Arc::new(spec)),
            ..SkinnedPbrMaterial::default()
        }));
        SkinnedFrame::with_content(light(), vec![bar_mesh()], vec![draw])
    };

    let normal = make_frame(CUSTOM_GPU_SHADOW_WGSL);
    renderer
        .render_with_pbr_and_terrain_hdr_and_skinned_options(
            &prepared,
            &scene_view,
            &pbr_frame,
            &terrain_frame,
            HdrPostSettings::default(),
            Some(&normal),
            FrameOptions::default(),
        )
        .expect("custom skinned shadow-on frame");
    let with_shadow = renderer
        .read_offscreen_rgba()
        .expect("shadow-on readback")
        .2;
    assert_eq!(1, renderer.shared_shadow_skinned_casters());

    let discard_wgsl = CUSTOM_GPU_SHADOW_WGSL.replace(
        "if (!front_facing && material_params[0].a < 0.0) {\n        discard;\n    }",
        "if (front_facing || !front_facing) {\n        discard;\n    }",
    );
    assert_ne!(
        discard_wgsl, CUSTOM_GPU_SHADOW_WGSL,
        "probe WGSL replacement must apply"
    );
    let discarding = make_frame(&discard_wgsl);
    renderer
        .render_with_pbr_and_terrain_hdr_and_skinned_options(
            &prepared,
            &scene_view,
            &pbr_frame,
            &terrain_frame,
            HdrPostSettings::default(),
            Some(&discarding),
            FrameOptions::default(),
        )
        .expect("custom skinned fs_depth discard frame");
    let discarded = renderer
        .read_offscreen_rgba()
        .expect("fs_depth discard readback")
        .2;
    assert_eq!(1, renderer.skinned_draw_count());
    assert_eq!(
        1,
        renderer.shared_shadow_skinned_casters(),
        "depth-only caster pipeline still runs with fs_depth"
    );

    let changed = changed_pixels(&discarded, &with_shadow, 8);
    let luma_on = average_luma(&with_shadow);
    let luma_discarded = average_luma(&discarded);
    let shadow_lift = luma_discarded - luma_on;
    println!(
        "custom skinned fs_depth discard changed {changed}/{TOTAL} pixels; luma {luma_on:.3} -> {luma_discarded:.3}"
    );
    assert!(
        changed > 500,
        "fs_depth discard must remove the custom skinned shadow, changed {changed}"
    );
    assert!(
        shadow_lift > 0.5,
        "discarding caster fragments must brighten ground: {luma_on:.3} -> {luma_discarded:.3}"
    );
}

const CUSTOM_MODEL_SHADOW_WGSL: &str = r#"
struct Frame {
    view_proj: mat4x4<f32>,
    camera_position: vec4<f32>,
    light_direction: vec4<f32>,
    light_color: vec4<f32>,
    ambient: vec4<f32>,
    scene_translation: vec4<f32>,
    light_view_proj: array<mat4x4<f32>, 4>,
    cascade_splits: vec4<f32>,
    shadow_params: vec4<f32>,
};
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn {
    @location(0) position: vec3<f32>,
    @location(4) model_0: vec4<f32>,
    @location(5) model_1: vec4<f32>,
    @location(6) model_2: vec4<f32>,
    @location(7) model_3: vec4<f32>,
};
struct VsOut {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) color: vec4<f32>,
};
@vertex fn vs_main(input: VsIn) -> VsOut {
    let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3);
    let world = model * vec4<f32>(input.position, 1.0);
    let translated = world.xyz + frame.scene_translation.xyz;
    var out: VsOut;
    out.clip_position = frame.view_proj * vec4<f32>(translated, 1.0);
    out.color = material_params[0];
    return out;
}
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> {
    return input.color;
}
@fragment fn fs_depth(input: VsOut, @builtin(front_facing) front_facing: bool) {
    if (!front_facing && material_params[0].a < 0.0) {
        discard;
    }
}
"#;

fn shadow_column_mesh() -> ModelMesh {
    let mut vertices = Vec::with_capacity(8);
    for y in [0.0f32, 1.0] {
        for (x, z) in [(-0.5f32, -0.5f32), (0.5, -0.5), (0.5, 0.5), (-0.5, 0.5)] {
            vertices.push(Vertex {
                position: [x, y, z],
                normal: [0.0, 1.0, 0.0],
                uv: [x + 0.5, y],
            });
        }
    }
    let indices = vec![
        0, 2, 1, 0, 3, 2, 4, 5, 6, 4, 6, 7, 0, 1, 5, 0, 5, 4, 2, 3, 7, 2, 7, 6, 1, 2, 6, 1, 6, 5,
        3, 0, 4, 3, 4, 7,
    ];
    ModelMesh { vertices, indices }
}

fn custom_shadow_scene(blend: CustomShaderBlend) -> ModelScene {
    custom_shadow_scene_from_wgsl(CUSTOM_MODEL_SHADOW_WGSL, blend)
}

fn custom_shadow_scene_from_wgsl(wgsl: &str, blend: CustomShaderBlend) -> ModelScene {
    let spec = CustomShaderSpec::new(
        "model-custom-shadow-caster",
        wgsl,
        [[0.85, 0.3, 0.15, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
        blend,
        CustomShaderCull::None,
    )
    .expect("valid custom model shadow shader");
    ModelScene {
        meshes: vec![shadow_column_mesh()],
        materials: vec![ModelMaterial {
            base_color: [1.0, 1.0, 1.0, 1.0],
            custom_shader: Some(Arc::new(spec)),
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::from_scale_rotation_translation(
                Vec3::new(14.0, 26.0, 14.0),
                Quat::IDENTITY,
                Vec3::new(0.0, 20.0, 100.0),
            ),
        }],
    }
}

#[test]
#[ignore]
fn custom_model_scene_shader_shadow_from_vs_main_darkens_terrain() {
    let mut renderer = renderer();
    let prepared = PreparedFrame::default();
    let terrain = terrain();
    let frame = camera(
        Vec3::new(0.0, 24.0, 160.0),
        Vec3::new(0.0, 20.0, 0.0),
        2_000.0,
    );
    let scene_view = view(frame, 2.0);
    let terrain_frame = TerrainFrame::from_camera_frame(&terrain, &frame)
        .with_max_chunks(96)
        .with_light(light())
        .with_shadows(CsmSettings::default());
    let pbr_frame = PbrFrame::with_draws(light(), Vec::new());

    renderer
        .set_model_scene(Some(&custom_shadow_scene(CustomShaderBlend::Opaque)))
        .expect("custom model shadow caster uploads");
    renderer
        .render_with_pbr_and_terrain_hdr_and_skinned_options(
            &prepared,
            &scene_view,
            &pbr_frame,
            &terrain_frame,
            HdrPostSettings::default(),
            None,
            FrameOptions::default(),
        )
        .expect("custom model shadow-on frame");
    let with_shadow = renderer
        .read_offscreen_rgba()
        .expect("shadow-on readback")
        .2;
    assert_eq!(1, renderer.model_scene_draw_count());
    let casters: u32 = (0..4)
        .map(|cascade| renderer.model_scene_shadow_caster_count(cascade))
        .sum();
    assert!(
        casters > 0,
        "opaque custom model draw must count as a shadow caster in the shared CSM"
    );
    assert!(renderer.shared_shadow_active());
    assert_eq!(1, renderer.shared_shadow_map_allocations());

    renderer
        .set_model_scene(Some(&custom_shadow_scene(CustomShaderBlend::Alpha)))
        .expect("alpha-blended custom model uploads");
    renderer
        .render_with_pbr_and_terrain_hdr_and_skinned_options(
            &prepared,
            &scene_view,
            &pbr_frame,
            &terrain_frame,
            HdrPostSettings::default(),
            None,
            FrameOptions::default(),
        )
        .expect("custom model alpha shadow-off frame");
    let without_shadow = renderer
        .read_offscreen_rgba()
        .expect("alpha shadow-off readback")
        .2;
    assert_eq!(1, renderer.model_scene_draw_count());
    assert_eq!(0, renderer.model_scene_shadow_caster_count(0));
    assert!(renderer.shared_shadow_active());

    renderer
        .set_model_scene(Some(&custom_shadow_scene(CustomShaderBlend::Additive)))
        .expect("additive custom model uploads");
    renderer
        .render_with_pbr_and_terrain_hdr_and_skinned_options(
            &prepared,
            &scene_view,
            &pbr_frame,
            &terrain_frame,
            HdrPostSettings::default(),
            None,
            FrameOptions::default(),
        )
        .expect("custom model additive shadow-off frame");
    assert_eq!(1, renderer.model_scene_draw_count());
    assert_eq!(0, renderer.model_scene_shadow_caster_count(0));
    assert!(renderer.shared_shadow_active());

    let changed = changed_pixels(&without_shadow, &with_shadow, 4);
    let luma_on = average_luma(&with_shadow);
    let luma_off = average_luma(&without_shadow);
    let shadow_drop = luma_off - luma_on;
    println!(
        "custom model shadow changed {changed}/{TOTAL} pixels; luma {luma_off:.3} -> {luma_on:.3}"
    );
    assert!(
        changed > 1000,
        "custom model caster must cast a visible shadow, changed {changed}"
    );
    assert!(
        shadow_drop > 0.5,
        "custom model shadow must darken the frame: {luma_off:.3} -> {luma_on:.3}"
    );
}

#[test]
#[ignore]
fn custom_model_scene_fs_depth_discard_removes_terrain_shadow() {
    let mut renderer = renderer();
    let prepared = PreparedFrame::default();
    let terrain = terrain();
    let frame = camera(
        Vec3::new(0.0, 24.0, 160.0),
        Vec3::new(0.0, 20.0, 0.0),
        2_000.0,
    );
    let scene_view = view(frame, 2.0);
    let terrain_frame = TerrainFrame::from_camera_frame(&terrain, &frame)
        .with_max_chunks(96)
        .with_light(light())
        .with_shadows(CsmSettings::default());
    let pbr_frame = PbrFrame::with_draws(light(), Vec::new());

    renderer
        .set_model_scene(Some(&custom_shadow_scene(CustomShaderBlend::Opaque)))
        .expect("custom model shadow caster uploads");
    renderer
        .render_with_pbr_and_terrain_hdr_and_skinned_options(
            &prepared,
            &scene_view,
            &pbr_frame,
            &terrain_frame,
            HdrPostSettings::default(),
            None,
            FrameOptions::default(),
        )
        .expect("custom model shadow-on frame");
    let with_shadow = renderer
        .read_offscreen_rgba()
        .expect("shadow-on readback")
        .2;
    let casters: u32 = (0..4)
        .map(|cascade| renderer.model_scene_shadow_caster_count(cascade))
        .sum();
    assert!(casters > 0, "opaque custom model draw must cast shadows");

    let discard_wgsl = CUSTOM_MODEL_SHADOW_WGSL.replace(
        "if (!front_facing && material_params[0].a < 0.0) {\n        discard;\n    }",
        "if (front_facing || !front_facing) {\n        discard;\n    }",
    );
    assert_ne!(
        discard_wgsl, CUSTOM_MODEL_SHADOW_WGSL,
        "probe WGSL replacement must apply"
    );
    renderer
        .set_model_scene(Some(&custom_shadow_scene_from_wgsl(
            &discard_wgsl,
            CustomShaderBlend::Opaque,
        )))
        .expect("discarding custom model shadow caster uploads");
    renderer
        .render_with_pbr_and_terrain_hdr_and_skinned_options(
            &prepared,
            &scene_view,
            &pbr_frame,
            &terrain_frame,
            HdrPostSettings::default(),
            None,
            FrameOptions::default(),
        )
        .expect("custom model fs_depth discard frame");
    let discarded = renderer
        .read_offscreen_rgba()
        .expect("fs_depth discard readback")
        .2;
    assert_eq!(1, renderer.model_scene_draw_count());
    let discarded_casters: u32 = (0..4)
        .map(|cascade| renderer.model_scene_shadow_caster_count(cascade))
        .sum();
    assert!(
        discarded_casters > 0,
        "depth-only caster pipeline still runs with fs_depth"
    );
    assert!(renderer.shared_shadow_active());

    let changed = changed_pixels(&discarded, &with_shadow, 4);
    let luma_on = average_luma(&with_shadow);
    let luma_discarded = average_luma(&discarded);
    let shadow_lift = luma_discarded - luma_on;
    println!(
        "custom model fs_depth discard changed {changed}/{TOTAL} pixels; luma {luma_on:.3} -> {luma_discarded:.3}"
    );
    assert!(
        changed > 1000,
        "fs_depth discard must remove the custom model shadow, changed {changed}"
    );
    assert!(
        shadow_lift > 0.5,
        "discarding caster fragments must brighten terrain: {luma_on:.3} -> {luma_discarded:.3}"
    );
}

#[test]
#[ignore]
fn custom_model_scene_additive_blend_accumulates_draws() {
    let mut renderer = renderer();
    let prepared = PreparedFrame::default();
    let frame = camera(Vec3::new(0.0, 0.0, 80.0), Vec3::ZERO, 500.0);
    let scene_view = view(frame, 0.0);
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let spec = Arc::new(
        CustomShaderSpec::new(
            "model-additive",
            wgsl,
            [[0.25, 0.5, 0.75, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
            CustomShaderBlend::Additive,
            CustomShaderCull::None,
        )
        .expect("valid additive model shader"),
    );
    let make_scene = |count: usize| ModelScene {
        meshes: vec![shadow_column_mesh()],
        materials: vec![ModelMaterial {
            base_color: [1.0, 1.0, 1.0, 1.0],
            custom_shader: Some(spec.clone()),
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: (0..count)
            .map(|_| ModelDraw {
                mesh: 0,
                material: 0,
                model: Mat4::from_scale_rotation_translation(
                    Vec3::new(20.0, 20.0, 1.0),
                    Quat::IDENTITY,
                    Vec3::new(0.0, -10.0, -10.0),
                ),
            })
            .collect(),
    };

    renderer
        .set_model_scene(Some(&make_scene(1)))
        .expect("single additive model uploads");
    renderer
        .render(&prepared, &scene_view)
        .expect("single additive model renders");
    let single = renderer.read_offscreen_rgba().expect("single readback").2;
    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 4) as usize;
    let single_pixel = [
        single[center],
        single[center + 1],
        single[center + 2],
        single[center + 3],
    ];

    renderer
        .set_model_scene(Some(&make_scene(2)))
        .expect("double additive model uploads");
    renderer
        .render(&prepared, &scene_view)
        .expect("double additive model renders");
    let double = renderer.read_offscreen_rgba().expect("double readback").2;
    let double_pixel = [
        double[center],
        double[center + 1],
        double[center + 2],
        double[center + 3],
    ];

    println!(
        "model additive center: single {:?}, double {:?}",
        single_pixel, double_pixel
    );
    // Full render() applies tonemapping, so assert accumulation relatively:
    // two identical additive draws must be visibly brighter than one.
    for channel in 0..3 {
        assert!(
            single_pixel[channel] > 40,
            "single additive channel {channel} = {} must be visible",
            single_pixel[channel]
        );
        assert!(
            double_pixel[channel] > single_pixel[channel] + 20,
            "double additive channel {channel} = {} must accumulate over single {}",
            double_pixel[channel],
            single_pixel[channel]
        );
    }
    assert!(single_pixel[3] >= 250, "single alpha = {}", single_pixel[3]);
    assert!(double_pixel[3] >= 250, "double alpha = {}", double_pixel[3]);
}
