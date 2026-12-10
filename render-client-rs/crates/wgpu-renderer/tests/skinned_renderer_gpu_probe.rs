//! GPU acceptance probe for the integrated skinned renderer path.
//!
//! Renders the empty space frame, then the same frame through
//! `render_with_pbr_and_skinned` with one built-in `BAR`. The skinned draw must
//! stay visible and change pixels; an empty/default skinned frame stays a
//! no-op. Vulkan is requested explicitly, matching the other GPU probes.
//!
//! `#[ignore]`: if no Vulkan adapter exists the test would fail at renderer
//! creation instead of silently passing. Run:
//! `cargo test -p oncraft-wgpu-renderer --test skinned_renderer_gpu_probe -- --ignored --nocapture`

use glam::{Mat4, Quat, Vec3};
use oncraft_client_core::{
    CameraFrame, CameraView, Heightmap, PreparedFrame, Terrain, TerrainConfig, ViewDescription,
    CAMERA_FOV_Y,
};
use oncraft_wgpu_renderer::{
    bar_mesh, CsmSettings, DirectionalLight, FrameOptions, HdrPostSettings, Material,
    NativeBackend, PbrFrame, RendererOptions, SkinnedDraw, SkinnedFrame, SkinnedMeshHandle,
    TerrainFrame, WgpuRenderer,
};

const WIDTH: u32 = 640;
const HEIGHT: u32 = 480;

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

fn changed_pixels(left: &[u8], right: &[u8]) -> usize {
    let (left, _) = left.as_chunks::<4>();
    let (right, _) = right.as_chunks::<4>();
    left.iter()
        .zip(right.iter())
        .filter(|(left, right)| {
            let difference = (0..3)
                .map(|channel| (i32::from(left[channel]) - i32::from(right[channel])).abs())
                .sum::<i32>();
            difference > 24
        })
        .count()
}

#[test]
#[ignore]
fn integrated_skinned_bar_is_visible_and_default_path_is_unchanged() {
    let mut renderer = WgpuRenderer::new_headless(
        RendererOptions {
            requested_backend: NativeBackend::Vulkan,
            model_dir: None,
            sky_dir: None,
            ..RendererOptions::default()
        },
        WIDTH,
        HEIGHT,
    )
    .expect("Vulkan headless renderer");

    let frame = PreparedFrame::default();
    let view = view();
    renderer.render(&frame, &view).expect("baseline frame");
    let baseline = renderer.read_offscreen_rgba().expect("baseline readback").2;

    renderer
        .render_with_pbr_and_skinned(&frame, &view, &PbrFrame::default(), None)
        .expect("default path with no skinned frame");
    let unchanged = renderer.read_offscreen_rgba().expect("default readback").2;
    assert_eq!(
        baseline, unchanged,
        "skinned = None must keep the frame byte-identical"
    );
    assert_eq!(0, renderer.skinned_draw_count());

    let skinned = SkinnedFrame::with_content(
        DirectionalLight {
            direction: [0.35, 0.8, 0.5],
            color: [1.0, 0.97, 0.9],
            intensity: 3.5,
            ambient: [0.03, 0.035, 0.045],
        },
        vec![bar_mesh()],
        vec![SkinnedDraw::new(
            "bar",
            SkinnedMeshHandle::new(0),
            Mat4::from_scale_rotation_translation(
                Vec3::new(8.0, 6.0, 8.0),
                glam::Quat::IDENTITY,
                Vec3::new(0.0, -3.0, 0.0),
            ),
            Material::new([0.2, 0.9, 0.4, 1.0], 0.1, 0.4, [0.0; 3]),
            vec![Mat4::IDENTITY, Mat4::IDENTITY],
        )],
    );
    renderer
        .render_with_pbr_and_skinned(&frame, &view, &PbrFrame::default(), Some(&skinned))
        .expect("integrated skinned frame");
    assert_eq!(1, renderer.skinned_draw_count());
    let with_bar = renderer.read_offscreen_rgba().expect("skinned readback").2;

    let changed = changed_pixels(&baseline, &with_bar);
    println!("integrated skinned probe changed pixels: {changed}");
    assert!(
        changed > 500,
        "the skinned BAR must cover a visible area; changed {changed} pixels"
    );
    let total = (WIDTH * HEIGHT) as usize;
    assert!(
        changed < total / 4,
        "the skinned BAR should not rewrite the whole frame: {changed}/{total}"
    );
}

fn flat_terrain() -> Terrain {
    let mut config = TerrainConfig::new(2_048.0, 8, 8, 80.0, 3).unwrap();
    config.base_segments = 4;
    let heightmap = Heightmap::flat(17, 17, 0.2).unwrap();
    Terrain::new(config, heightmap).unwrap()
}

fn shared_light() -> DirectionalLight {
    // Low sun from the left/front so the BAR's shadow falls toward the camera.
    DirectionalLight {
        direction: [-0.45, 0.7, -0.25],
        color: [1.0, 0.96, 0.9],
        intensity: 3.0,
        ambient: [0.03, 0.035, 0.045],
    }
}

fn shared_camera() -> CameraFrame {
    CameraFrame::from_look_at(
        Vec3::new(0.0, 26.0, 96.0),
        Vec3::new(0.0, 9.0, -8.0),
        CAMERA_FOV_Y,
        0.5,
        2_000.0,
        WIDTH as f32,
        HEIGHT as f32,
    )
    .expect("valid shared camera frame")
}

fn shared_view(frame: CameraFrame) -> ViewDescription {
    let mut view =
        ViewDescription::new(CameraView::default(), WIDTH, HEIGHT).with_camera_frame(frame);
    view.elapsed_seconds = 2.0;
    view
}

fn shared_skinned_bar(frame: &CameraFrame) -> SkinnedFrame {
    // A wide BAR slab hovering above the terrain: its CSM shadow is large
    // enough to survive HDR tone mapping while the BAR itself stays visible.
    let world = Mat4::from_scale_rotation_translation(
        Vec3::new(160.0, 4.0, 160.0),
        Quat::from_rotation_y(0.35),
        Vec3::new(0.0, 24.0, -18.0),
    );
    SkinnedFrame::with_content(
        shared_light(),
        vec![bar_mesh()],
        vec![SkinnedDraw::new(
            "bar",
            SkinnedMeshHandle::new(0),
            frame.render_model(world),
            Material::new([0.7, 0.35, 0.12, 1.0], 0.0, 0.5, [0.0; 3]),
            vec![Mat4::IDENTITY; 2],
        )],
    )
}

#[test]
#[ignore]
fn skinned_bar_casts_into_and_samples_the_shared_csm() {
    let renderer = WgpuRenderer::new_headless(
        RendererOptions {
            requested_backend: NativeBackend::Vulkan,
            model_dir: None,
            sky_dir: None,
            ..RendererOptions::default()
        },
        WIDTH,
        HEIGHT,
    );
    let mut renderer = match renderer {
        Ok(renderer) => renderer,
        Err(error) => {
            eprintln!("skipping skinned shared-CSM probe: no Vulkan adapter ({error})");
            return;
        }
    };

    let terrain = flat_terrain();
    let frame = shared_camera();
    let view = shared_view(frame);
    let terrain_frame = TerrainFrame::from_camera_frame(&terrain, &frame)
        .with_max_chunks(32)
        .with_light(shared_light())
        .with_shadows(CsmSettings::default())
        .without_vegetation();
    // Empty PBR keeps the scene to terrain + skinned content; the shared CSM
    // still activates from the custom frame and the non-empty terrain frame.
    let pbr = PbrFrame::default().with_shadows(true);
    let prepared = PreparedFrame::default();
    let shadowed = shared_skinned_bar(&frame);
    let unshadowed = shadowed.clone().without_shadows();

    renderer
        .render_with_pbr_and_terrain_hdr_and_skinned(
            &prepared,
            &view,
            &pbr,
            &terrain_frame,
            HdrPostSettings::default(),
            Some(&shadowed),
        )
        .expect("shadowed skinned frame");
    assert!(renderer.shared_shadow_active());
    assert_eq!(1, renderer.shared_shadow_map_allocations());
    assert_eq!(1, renderer.skinned_draw_count());
    assert_eq!(
        1,
        renderer.shared_shadow_skinned_casters(),
        "the BAR must cast into the shared CSM"
    );
    let with_shadows = renderer.read_offscreen_rgba().expect("shadowed readback").2;

    renderer
        .render_with_pbr_and_terrain_hdr_and_skinned(
            &prepared,
            &view,
            &pbr,
            &terrain_frame,
            HdrPostSettings::default(),
            Some(&unshadowed),
        )
        .expect("unshadowed skinned frame");
    assert_eq!(1, renderer.skinned_draw_count());
    assert_eq!(
        0,
        renderer.shared_shadow_skinned_casters(),
        "shadows=false must not add a skinned caster"
    );
    assert_eq!(1, renderer.shared_shadow_map_allocations());
    let without_shadows = renderer
        .read_offscreen_rgba()
        .expect("unshadowed readback")
        .2;

    let changed = changed_pixels(&with_shadows, &without_shadows);
    let total = (WIDTH * HEIGHT) as usize;
    println!("skinned shared-CSM A/B changed pixels: {changed}/{total}");
    assert!(
        changed > 500,
        "the skinned BAR must cast/sample a visible shadow, changed {changed} pixels"
    );
    assert!(
        changed < total / 2,
        "skinned shadows should not rewrite the whole frame: {changed}/{total}"
    );
}

fn animated_bar(offset_x: f32) -> SkinnedFrame {
    SkinnedFrame::with_content(
        DirectionalLight {
            direction: [0.35, 0.8, 0.5],
            color: [1.0, 0.97, 0.9],
            intensity: 3.5,
            ambient: [0.03, 0.035, 0.045],
        },
        vec![bar_mesh()],
        vec![SkinnedDraw::new(
            "animated-bar",
            SkinnedMeshHandle::new(0),
            Mat4::from_scale_rotation_translation(
                Vec3::new(8.0, 6.0, 8.0),
                Quat::from_rotation_y(0.3),
                Vec3::new(offset_x, -3.0, 0.0),
            ),
            Material::new([0.9, 0.35, 0.12, 1.0], 0.0, 0.45, [0.0; 3]),
            vec![Mat4::IDENTITY, Mat4::IDENTITY],
        )],
    )
}

#[test]
#[ignore]
fn animated_skinned_bar_writes_motion_vectors_and_depth_prepass() {
    let renderer = WgpuRenderer::new_headless(
        RendererOptions {
            requested_backend: NativeBackend::Vulkan,
            model_dir: None,
            sky_dir: None,
            ..RendererOptions::default()
        },
        WIDTH,
        HEIGHT,
    );
    let mut renderer = match renderer {
        Ok(renderer) => renderer,
        Err(error) => {
            eprintln!("skipping skinned motion probe: no Vulkan adapter ({error})");
            return;
        }
    };

    let prepared = PreparedFrame::default();
    let view = view();
    let pbr = PbrFrame::default();
    let options = FrameOptions::TAA.with_motion_vectors().with_depth_prepass();

    // The skinned depth prepass must not change colour for a fixed pose. The
    // colour pass runs `Equal`/no-write over exactly the prepass depth.
    let static_frame = animated_bar(0.0);
    renderer
        .render_with_pbr_and_skinned_options(
            &prepared,
            &view,
            &pbr,
            Some(&static_frame),
            FrameOptions::default(),
        )
        .expect("skinned no-prepass reference");
    let no_prepass = renderer
        .read_offscreen_rgba()
        .expect("no-prepass readback")
        .2;
    renderer
        .render_with_pbr_and_skinned_options(
            &prepared,
            &view,
            &pbr,
            Some(&static_frame),
            FrameOptions::default().with_depth_prepass(),
        )
        .expect("skinned depth-prepass frame");
    assert!(renderer.skinned_depth_prepass_active());
    let prepassed = renderer.read_offscreen_rgba().expect("prepass readback").2;
    assert_eq!(
        no_prepass, prepassed,
        "skinned depth prepass must not change colour for a fixed pose"
    );

    // First appearance: history is absent, so previous == current and every
    // valid skinned velocity must be exactly zero.
    renderer
        .render_with_pbr_and_skinned_options(&prepared, &view, &pbr, Some(&static_frame), options)
        .expect("first animated skinned frame");
    assert_eq!(1, renderer.skinned_draw_count());
    assert!(
        renderer.skinned_depth_prepass_active(),
        "depth_prepass must add the skinned depth-only pass"
    );
    assert_eq!(1, renderer.skinned_velocity_draw_count());
    let (first_width, first_height, first_vectors) = renderer
        .read_velocity_vectors()
        .expect("first velocity readback");
    let first_valid: usize = first_vectors
        .iter()
        .filter(|vector| vector[2] > 0.5)
        .count();
    let first_nonzero: usize = first_vectors
        .iter()
        .filter(|vector| vector[2] > 0.5 && vector[0].abs() + vector[1].abs() > 1.0e-4)
        .count();
    println!(
        "skinned first frame: {first_width}x{first_height}, valid {first_valid}, nonzero {first_nonzero}"
    );
    assert!(first_valid > 0, "the BAR must cover velocity pixels");
    assert_eq!(
        0, first_nonzero,
        "first appearance must produce zero object velocity"
    );

    // Move the model only. The cached previous model/palette must yield a
    // non-zero vector over the same silhouette.
    renderer
        .render_with_pbr_and_skinned_options(
            &prepared,
            &view,
            &pbr,
            Some(&animated_bar(0.8)),
            options,
        )
        .expect("second animated skinned frame");
    assert!(renderer.skinned_depth_prepass_active());
    let (_, _, second_vectors) = renderer
        .read_velocity_vectors()
        .expect("second velocity readback");
    let second_valid: usize = second_vectors
        .iter()
        .filter(|vector| vector[2] > 0.5)
        .count();
    let second_nonzero: usize = second_vectors
        .iter()
        .filter(|vector| vector[2] > 0.5 && vector[0].abs() + vector[1].abs() > 1.0e-4)
        .count();
    let max_component = second_vectors
        .iter()
        .filter(|vector| vector[2] > 0.5)
        .map(|vector| vector[0].abs().max(vector[1].abs()))
        .fold(0.0f32, f32::max);
    println!(
        "skinned second frame: valid {second_valid}, nonzero {second_nonzero}, max component {max_component:.5}"
    );
    assert!(second_valid > 0);
    assert!(
        second_nonzero > 0,
        "model movement must write a non-zero skinned velocity"
    );
    assert!(
        max_component > 1.0e-3,
        "skinned velocity must exceed the half-float noise floor"
    );
}
