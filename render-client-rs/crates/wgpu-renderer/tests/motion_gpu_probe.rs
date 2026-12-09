//! GPU acceptance probe for the opt-in depth prepass and per-object motion
//! vectors.
//!
//! The probe covers:
//!
//! * the disabled path is byte-identical to the pre-change renderer;
//! * a depth prepass produces byte-identical colour output for a fixed PBR
//!   scene (and therefore the same depth);
//! * a fast-moving striped ship ghosts far less with motion vectors than with
//!   the camera-only TAA fallback when compared to the non-temporal reference;
//! * the GPU velocity matches the CPU projection delta;
//! * a static scene and a 16 km camera-relative scene stay stable;
//! * invalid (zero-validity) velocity falls back to camera-only reprojection,
//!   and the sanitizer rejects NaN/infinite vectors;
//! * the HDR readable range is preserved;
//! * GPU timings contain `depth-prepass` and `velocity`, and resize recreates
//!   the velocity target.
//!
//! `#[ignore]`: creates a Vulkan device (DX12 device creation is not allowed on
//! the host). Run:
//! `RUST_MIN_STACK=33554432 cargo test -p oncraft-wgpu-renderer --test motion_gpu_probe -- --ignored --nocapture --test-threads=1`
//!
//! The sections are separate tests so each one owns at most a couple of
//! Vulkan devices; creating ten devices in one process makes the loader drop
//! one of them on the host.

use glam::{Mat4, Quat, Vec3};
use oncraft_client_core::{CameraFrame, CameraView, PreparedFrame, ViewDescription};
use oncraft_wgpu_renderer::{
    sanitize_velocity, scene, DirectionalLight, FrameOptions, HdrPostSettings, Material,
    NativeBackend, PbrDraw, PbrFrame, RendererOptions, WgpuRenderer, MAX_VELOCITY_UV,
};

const WIDTH: u32 = 640;
const HEIGHT: u32 = 480;
const TOTAL: usize = (WIDTH as usize) * (HEIGHT as usize);
const WARMUP_FRAMES: usize = 3;
const SEQUENCE_FRAMES: usize = 14;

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

/// Deterministic moving camera: the camera yaws while the ship moves faster,
/// so camera-only reprojection misaligns the ship.
fn moving_view(frame: usize) -> ViewDescription {
    let step = frame as f32;
    let camera = CameraView {
        focus_x: step * 0.22,
        focus_y: step * 0.05,
        yaw: 0.0022 * step,
        view_width: WIDTH as f32,
        view_height: HEIGHT as f32,
        ..CameraView::default()
    };
    let mut view = ViewDescription::new(camera, WIDTH, HEIGHT);
    view.elapsed_seconds = 1.0 + step * 0.016;
    view
}

fn frame_view(frame: CameraFrame) -> ViewDescription {
    let mut view =
        ViewDescription::new(CameraView::default(), WIDTH, HEIGHT).with_camera_frame(frame);
    view.elapsed_seconds = 3.0;
    view
}

fn camera(eye: Vec3) -> CameraFrame {
    CameraFrame::from_look_at(
        eye,
        eye + Vec3::new(-1.0, -0.25, 0.0),
        std::f32::consts::FRAC_PI_3,
        0.5,
        100_000.0,
        WIDTH as f32,
        HEIGHT as f32,
    )
    .expect("valid camera frame")
}

fn light() -> DirectionalLight {
    DirectionalLight {
        direction: [0.35, 0.8, 0.5],
        color: [1.0, 0.97, 0.9],
        intensity: 6.0,
        ambient: [0.02, 0.025, 0.03],
    }
}

/// Static context plus a bright striped "ship" made of ten small cubes that
/// sweeps across the view. The stripes are much narrower than the ship's
/// per-frame screen displacement, so camera-only reprojection samples a
/// different stripe (same depth) and ghosts; motion vectors sample the
/// corresponding previous stripe.
fn moving_scene(frame: usize) -> PbrFrame {
    let step = frame as f32;
    let group = Mat4::from_translation(Vec3::new(-2.4 + 0.35 * step, 1.5, 12.0));
    let palette = [
        [1.0, 0.08, 0.05, 1.0],
        [0.05, 0.9, 0.15, 1.0],
        [0.08, 0.2, 1.0, 1.0],
        [1.0, 0.85, 0.05, 1.0],
    ];
    let mut draws = Vec::with_capacity(12);
    for index in 0..10 {
        let column = (index % 5) as f32 - 2.0;
        let row = (index / 5) as f32;
        let local = Mat4::from_translation(Vec3::new(column * 0.3, row * 0.3 - 0.15, 0.0))
            * Mat4::from_scale(Vec3::splat(0.14));
        let color = palette[index % palette.len()];
        draws.push(PbrDraw::cube(
            group * local,
            Material::new(
                color,
                0.0,
                0.4,
                [color[0] * 2.0, color[1] * 2.0, color[2] * 2.0],
            ),
        ));
    }
    let anchor = Mat4::from_scale_rotation_translation(
        Vec3::splat(2.2),
        Quat::from_rotation_y(0.3),
        Vec3::new(4.2, -0.4, -9.0),
    );
    draws.push(PbrDraw::cube(
        anchor,
        Material::new([0.15, 0.45, 0.95, 1.0], 0.2, 0.3, [0.0; 3]),
    ));
    draws.push(PbrDraw::cube(
        Mat4::from_translation(Vec3::new(0.0, -3.4, -8.0))
            * Mat4::from_scale(Vec3::new(20.0, 0.2, 20.0)),
        Material::new([0.28, 0.3, 0.34, 1.0], 0.0, 0.9, [0.0; 3]),
    ));
    PbrFrame::with_draws(light(), draws)
}

/// The same geometry without the moving ship, used for the static stability
/// and 16 km rebase checks.
fn static_scene() -> PbrFrame {
    let anchor = Mat4::from_scale_rotation_translation(
        Vec3::splat(2.2),
        Quat::from_rotation_y(0.3),
        Vec3::new(2.4, -0.4, -9.0),
    );
    PbrFrame::with_draws(
        light(),
        vec![
            PbrDraw::cube(
                anchor,
                Material::new([0.15, 0.45, 0.95, 1.0], 0.2, 0.3, [0.0; 3]),
            ),
            PbrDraw::sphere(
                Mat4::from_translation(Vec3::new(-2.0, 0.2, -7.0))
                    * Mat4::from_scale(Vec3::splat(1.4)),
                Material::new([0.9, 0.75, 0.2, 1.0], 0.4, 0.25, [0.0; 3]),
            ),
            PbrDraw::cube(
                Mat4::from_translation(Vec3::new(0.0, -3.4, -8.0))
                    * Mat4::from_scale(Vec3::new(20.0, 0.2, 20.0)),
                Material::new([0.28, 0.3, 0.34, 1.0], 0.0, 0.9, [0.0; 3]),
            ),
        ],
    )
}

/// Camera-relative version at a precision origin.
fn static_scene_in_frame(frame: &CameraFrame) -> PbrFrame {
    let mut pbr = static_scene();
    for draw in &mut pbr.draws {
        draw.model = frame.render_model(draw.model);
    }
    pbr.with_shadows(true)
}

fn read(renderer: &WgpuRenderer) -> Vec<u8> {
    renderer
        .read_offscreen_rgba()
        .expect("offscreen readback")
        .2
}

fn new_renderer() -> WgpuRenderer {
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

fn luma(pixel: &[u8]) -> i32 {
    (i32::from(pixel[0]) * 21 + i32::from(pixel[1]) * 72 + i32::from(pixel[2]) * 7) / 100
}

fn mean_abs_luma_error(left: &[u8], right: &[u8]) -> f64 {
    let (left, _) = left.as_chunks::<4>();
    let (right, _) = right.as_chunks::<4>();
    let sum: i64 = left
        .iter()
        .zip(right.iter())
        .map(|(left, right)| i64::from((luma(left) - luma(right)).abs()))
        .sum();
    sum as f64 / left.len() as f64
}

fn mean_luma(rgba: &[u8]) -> f64 {
    let pixels = rgba.as_chunks::<4>().0;
    pixels
        .iter()
        .map(|pixel| f64::from(luma(pixel)))
        .sum::<f64>()
        / pixels.len() as f64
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

fn black_pixels(rgba: &[u8]) -> usize {
    rgba.as_chunks::<4>()
        .0
        .iter()
        .filter(|pixel| (0..3).all(|channel| pixel[channel] <= 2))
        .count()
}

/// Tight screen box around the moving ship: project the corners of every small
/// cube and add a margin for antialiasing and the trailing edge. This keeps the
/// metric focused on the ship instead of the static background.
fn ship_region(frame: usize) -> (usize, usize, usize, usize) {
    let view = moving_view(frame);
    let view_proj = scene::view_projection(&view.current);
    let group = Vec3::new(-2.4 + 0.35 * frame as f32, 1.5, 12.0);
    let mut min_x = f32::INFINITY;
    let mut min_y = f32::INFINITY;
    let mut max_x = f32::NEG_INFINITY;
    let mut max_y = f32::NEG_INFINITY;
    for index in 0..10 {
        let column = (index % 5) as f32 - 2.0;
        let row = (index / 5) as f32;
        let center = group + Vec3::new(column * 0.3, row * 0.3 - 0.15, 0.0);
        for sx in [-0.14f32, 0.14] {
            for sy in [-0.14f32, 0.14] {
                for sz in [-0.14f32, 0.14] {
                    let clip = view_proj * (center + Vec3::new(sx, sy, sz)).extend(1.0);
                    if clip.w <= 1.0e-6 {
                        continue;
                    }
                    let ndc = Vec3::new(clip.x, clip.y, clip.z) / clip.w;
                    let x = (ndc.x * 0.5 + 0.5) * WIDTH as f32;
                    let y = (0.5 - ndc.y * 0.5) * HEIGHT as f32;
                    min_x = min_x.min(x);
                    max_x = max_x.max(x);
                    min_y = min_y.min(y);
                    max_y = max_y.max(y);
                }
            }
        }
    }
    if !min_x.is_finite() {
        return (0, 0, WIDTH as usize, HEIGHT as usize);
    }
    let margin = 8.0f32;
    (
        (min_x - margin - 12.0).clamp(0.0, WIDTH as f32 - 1.0) as usize,
        (min_y - margin).clamp(0.0, HEIGHT as f32 - 1.0) as usize,
        (max_x + margin).clamp(0.0, WIDTH as f32) as usize,
        (max_y + margin).clamp(0.0, HEIGHT as f32) as usize,
    )
}

fn region_difference(
    left: &[u8],
    right: &[u8],
    region: (usize, usize, usize, usize),
) -> (usize, f64) {
    let (left, _) = left.as_chunks::<4>();
    let (right, _) = right.as_chunks::<4>();
    let mut changed = 0usize;
    let mut luma_sum = 0i64;
    let mut count = 0usize;
    for y in region.1..region.3 {
        for x in region.0..region.2 {
            let index = y * WIDTH as usize + x;
            let difference = (0..3)
                .map(|channel| {
                    (i32::from(left[index][channel]) - i32::from(right[index][channel])).abs()
                })
                .sum::<i32>();
            if difference > 24 {
                changed += 1;
            }
            luma_sum += i64::from((luma(&left[index]) - luma(&right[index])).abs());
            count += 1;
        }
    }
    (changed, luma_sum as f64 / count.max(1) as f64)
}

struct SequenceScore {
    changed: f64,
    luma_error: f64,
    region_changed: f64,
    region_luma_error: f64,
}

fn score_sequence(
    renderer: &mut WgpuRenderer,
    prepared: &PreparedFrame,
    references: &[Vec<u8>],
    options: FrameOptions,
) -> SequenceScore {
    let mut changed = 0usize;
    let mut luma_error = 0.0;
    let mut region_changed = 0usize;
    let mut region_luma_error = 0.0;
    let mut samples = 0usize;
    for (frame, reference) in references.iter().enumerate() {
        renderer
            .render_with_pbr_options(prepared, &moving_view(frame), &moving_scene(frame), options)
            .expect("moving scene frame");
        if frame < WARMUP_FRAMES {
            continue;
        }
        let output = read(renderer);
        changed += changed_pixels(&output, reference, 24);
        luma_error += mean_abs_luma_error(&output, reference);
        let (region_changed_frame, region_luma_error_frame) =
            region_difference(&output, reference, ship_region(frame));
        region_changed += region_changed_frame;
        region_luma_error += region_luma_error_frame;
        samples += 1;
    }
    SequenceScore {
        changed: changed as f64 / samples as f64,
        luma_error: luma_error / samples as f64,
        region_changed: region_changed as f64 / samples as f64,
        region_luma_error: region_luma_error / samples as f64,
    }
}

#[test]
#[ignore]
fn disabled_path_and_depth_prepass_are_byte_identical() {
    let mut renderer = new_renderer();
    let prepared = PreparedFrame::default();
    let scene = static_scene();
    let view = view();

    // Existing call is the pre-change reference.
    renderer
        .render_with_pbr(&prepared, &view, &scene)
        .expect("pre-change reference frame");
    let reference = read(&renderer);

    let disabled = renderer
        .render_with_pbr_options(&prepared, &view, &scene, FrameOptions::default())
        .expect("disabled options frame");
    assert_eq!(0, disabled.motion_vectors_pixels);
    assert_eq!(0, renderer.motion_vectors_pixels());
    assert_eq!(
        reference,
        read(&renderer),
        "default FrameOptions must be byte-identical to the pre-change renderer"
    );

    // Depth prepass: same content, same colour bytes, and therefore the same
    // depth. The colour pass switches to Equal and writes no depth.
    renderer
        .render_with_pbr_options(&prepared, &view, &scene, FrameOptions::default())
        .expect("no-prepass reference frame");
    let no_prepass = read(&renderer);
    renderer
        .render_with_pbr_options(
            &prepared,
            &view,
            &scene,
            FrameOptions::default().with_depth_prepass(),
        )
        .expect("depth-prepass frame");
    let prepassed = read(&renderer);
    let differences = changed_pixels(&no_prepass, &prepassed, 0);
    println!("depth prepass colour differences: {differences}/{TOTAL}");
    assert_eq!(
        no_prepass, prepassed,
        "the depth prepass must not change colour or depth for a fixed PBR scene"
    );
}

#[test]
#[ignore]
fn motion_vectors_reduce_moving_ship_ghosting() {
    let prepared = PreparedFrame::default();

    let mut reference_renderer = new_renderer();
    let mut references = Vec::with_capacity(SEQUENCE_FRAMES);
    for frame in 0..SEQUENCE_FRAMES {
        reference_renderer
            .render_with_pbr(&prepared, &moving_view(frame), &moving_scene(frame))
            .expect("reference frame");
        references.push(read(&reference_renderer));
    }
    drop(reference_renderer);

    let motion_options = FrameOptions::TAA.with_motion_vectors();
    let mut camera_only = new_renderer();
    let camera_only_score =
        score_sequence(&mut camera_only, &prepared, &references, FrameOptions::TAA);
    let mut motion = new_renderer();
    let motion_score = score_sequence(&mut motion, &prepared, &references, motion_options);
    drop(camera_only);
    drop(motion);
    println!(
        "moving ship ghosting: camera-only changed {:.0}, luma {:.3}, region changed {:.0}, \
         region luma {:.3}; motion-vector changed {:.0}, luma {:.3}, region changed {:.0}, \
         region luma {:.3}",
        camera_only_score.changed,
        camera_only_score.luma_error,
        camera_only_score.region_changed,
        camera_only_score.region_luma_error,
        motion_score.changed,
        motion_score.luma_error,
        motion_score.region_changed,
        motion_score.region_luma_error
    );
    assert!(
        motion_score.region_changed < camera_only_score.region_changed,
        "motion vectors must reduce stale pixels near the ship, got {:.0} -> {:.0}",
        camera_only_score.region_changed,
        motion_score.region_changed
    );
    assert!(
        motion_score.region_luma_error < camera_only_score.region_luma_error,
        "motion vectors must reduce the ship-region luma error, got {:.3} -> {:.3}",
        camera_only_score.region_luma_error,
        motion_score.region_luma_error
    );
    let improvement = (camera_only_score.region_luma_error - motion_score.region_luma_error)
        / camera_only_score.region_luma_error.max(1.0e-6);
    println!(
        "ship-region luma-error improvement: {:.1}%",
        improvement * 100.0
    );
    assert!(
        improvement >= 0.10,
        "documented threshold is a >=10% improvement, got {:.1}%",
        improvement * 100.0
    );

    // Direct velocity check: after one motion-vector step, the GPU vector at a
    // ship cube centre must match the CPU projection delta (jitter adds at most
    // half a pixel, i.e. ~0.0008 UV).
    let mut debug = new_renderer();
    debug
        .render_with_pbr_options(&prepared, &moving_view(5), &moving_scene(5), motion_options)
        .expect("velocity debug previous frame");
    debug
        .render_with_pbr_options(&prepared, &moving_view(6), &moving_scene(6), motion_options)
        .expect("velocity debug current frame");
    let (_, height, vectors) = debug.read_velocity_vectors().expect("velocity readback");
    let uv_at = |frame: usize| {
        let view = moving_view(frame);
        let view_proj = scene::view_projection(&view.current);
        let point = Vec3::new(-2.4 + 0.35 * frame as f32, 1.35, 12.0);
        let clip = view_proj * point.extend(1.0);
        let ndc = Vec3::new(clip.x, clip.y, clip.z) / clip.w;
        [ndc.x * 0.5 + 0.5, 0.5 - ndc.y * 0.5]
    };
    let current_uv = uv_at(6);
    let previous_uv = uv_at(5);
    let expected = [
        previous_uv[0] - current_uv[0],
        previous_uv[1] - current_uv[1],
    ];
    let sample_x = (current_uv[0] * WIDTH as f32) as usize;
    let sample_y = (current_uv[1] * height as f32) as usize;
    let sample = vectors
        [sample_y.min(height as usize - 1) * WIDTH as usize + sample_x.min(WIDTH as usize - 1)];
    println!(
        "velocity at ship centre: gpu [{:.5}, {:.5}] valid {:.0}, expected [{:.5}, {:.5}]",
        sample[0], sample[1], sample[2], expected[0], expected[1]
    );
    assert!(sample[2] > 0.5, "the ship centre must carry a valid vector");
    assert!(
        (sample[0] - expected[0]).abs() < 0.002 && (sample[1] - expected[1]).abs() < 0.002,
        "velocity must match the CPU projection delta, got {:?} vs {:?}",
        [sample[0], sample[1]],
        expected
    );
}

#[test]
#[ignore]
fn static_scene_and_16_km_rebase_stay_stable() {
    let prepared = PreparedFrame::default();
    let scene = static_scene();
    let view = view();
    let motion_options = FrameOptions::TAA.with_motion_vectors();

    // Static camera -> valid zero screen-space velocity. The scene must keep
    // its readable range and expose the full-frame velocity counter.
    let mut static_renderer = new_renderer();
    static_renderer
        .render_with_pbr(&prepared, &view, &scene)
        .expect("static reference frame");
    let static_reference = read(&static_renderer);
    for _ in 0..16 {
        static_renderer
            .render_with_pbr_options(&prepared, &view, &scene, motion_options)
            .expect("static motion-vector frame");
    }
    let static_timing = static_renderer
        .render_with_pbr_options(&prepared, &view, &scene, motion_options)
        .expect("static motion-vector timing frame");
    let static_output = read(&static_renderer);
    let static_non_black = non_black_pixels(&static_output);
    let static_black = black_pixels(&static_output);
    let static_luma = mean_luma(&static_output);
    println!(
        "static motion-vector TAA: non-black {} -> {}, black {} -> {}, luma {:.1} -> {:.1}",
        non_black_pixels(&static_reference),
        static_non_black,
        black_pixels(&static_reference),
        static_black,
        mean_luma(&static_reference),
        static_luma
    );
    assert_eq!(TOTAL, static_timing.motion_vectors_pixels);
    assert_eq!(TOTAL, static_renderer.motion_vectors_pixels());
    assert!(static_non_black >= TOTAL / 2, "static scene turned black");
    assert!(
        static_black <= TOTAL / 10,
        "static scene gained black pixels"
    );
    assert!(
        (static_luma - mean_luma(&static_reference)).abs()
            <= mean_luma(&static_reference).max(1.0) * 0.1,
        "static motion-vector luma drifted"
    );
    drop(static_renderer);

    // 16 km camera-relative rebase: identical relative views at two origins
    // must produce identical pixels after the same TAA history warmup.
    let near_frame = camera(Vec3::new(-256.0, 300.0, 0.0));
    let far_frame = camera(Vec3::new(15_616.0, 300.0, 0.0));
    assert_eq!(near_frame.view_proj, far_frame.view_proj);
    let near_pbr = static_scene_in_frame(&near_frame);
    let far_pbr = static_scene_in_frame(&far_frame);
    let near_view = frame_view(near_frame);
    let far_view = frame_view(far_frame);

    let mut rebase_renderer = new_renderer();
    rebase_renderer.reset_history();
    for _ in 0..SEQUENCE_FRAMES {
        rebase_renderer
            .render_with_pbr_options(&prepared, &far_view, &far_pbr, motion_options)
            .expect("16 km far frame");
    }
    let far_taa = read(&rebase_renderer);
    assert!(non_black_pixels(&far_taa) >= TOTAL / 2);
    assert!(black_pixels(&far_taa) <= TOTAL / 4);

    rebase_renderer.reset_history();
    for _ in 0..SEQUENCE_FRAMES {
        rebase_renderer
            .render_with_pbr_options(&prepared, &near_view, &near_pbr, motion_options)
            .expect("16 km near frame");
    }
    let near_taa = read(&rebase_renderer);
    assert_eq!(
        far_taa, near_taa,
        "camera-relative motion-vector TAA must be identical at 16 km"
    );
}

#[test]
#[ignore]
fn invalid_velocity_falls_back_and_hdr_survives() {
    let prepared = PreparedFrame::default();
    let motion_options = FrameOptions::TAA.with_motion_vectors();

    // With an empty PBR frame every velocity texel is invalid. The two
    // renderers must then produce identical bytes for the same sequence.
    let mut fallback_camera = new_renderer();
    let mut fallback_motion = new_renderer();
    for frame in 0..SEQUENCE_FRAMES {
        let moving = moving_view(frame);
        fallback_camera
            .render_with_pbr_options(&prepared, &moving, &PbrFrame::default(), FrameOptions::TAA)
            .expect("camera-only fallback frame");
        fallback_motion
            .render_with_pbr_options(&prepared, &moving, &PbrFrame::default(), motion_options)
            .expect("motion-vector fallback frame");
        assert_eq!(
            read(&fallback_camera),
            read(&fallback_motion),
            "invalid velocity must fall back to camera-only reprojection"
        );
    }
    assert_eq!(TOTAL, fallback_motion.motion_vectors_pixels());
    drop(fallback_camera);
    drop(fallback_motion);

    // Direct sanitizer contract for NaN/infinite/zero vectors.
    assert_eq!(Some([0.0, 0.0]), sanitize_velocity([0.0, 0.0], true));
    assert_eq!(None, sanitize_velocity([f32::NAN, 0.0], true));
    assert_eq!(None, sanitize_velocity([0.0, f32::INFINITY], true));
    assert_eq!(None, sanitize_velocity([MAX_VELOCITY_UV * 2.0, 0.0], true));
    assert_eq!(None, sanitize_velocity([0.1, 0.2], false));

    // HDR readable range survives TAA + motion vectors.
    let scene = static_scene();
    let view = view();
    let mut hdr_renderer = new_renderer();
    hdr_renderer
        .render_with_pbr_hdr_options(
            &prepared,
            &view,
            &scene,
            HdrPostSettings::default(),
            FrameOptions::default(),
        )
        .expect("HDR reference frame");
    let hdr_reference = read(&hdr_renderer);
    for _ in 0..SEQUENCE_FRAMES {
        hdr_renderer
            .render_with_pbr_hdr_options(
                &prepared,
                &view,
                &scene,
                HdrPostSettings::default(),
                motion_options,
            )
            .expect("HDR motion-vector frame");
    }
    let hdr_output = read(&hdr_renderer);
    let non_black_before = non_black_pixels(&hdr_reference);
    let non_black_after = non_black_pixels(&hdr_output);
    let blown_before = blown_out_pixels(&hdr_reference);
    let blown_after = blown_out_pixels(&hdr_output);
    let black_before = black_pixels(&hdr_reference);
    let black_after = black_pixels(&hdr_output);
    println!(
        "HDR motion vectors: non-black {non_black_before} -> {non_black_after}, \
         blown-out {blown_before} -> {blown_after}, black {black_before} -> {black_after}"
    );
    assert!(non_black_after >= non_black_before * 98 / 100);
    assert!(blown_after <= blown_before + TOTAL / 100);
    assert!(black_after <= black_before + TOTAL / 100);
}

#[test]
#[ignore]
fn gpu_markers_and_resize_recreate_the_velocity_target() {
    let prepared = PreparedFrame::default();
    let scene = static_scene();
    let view = view();
    let mut renderer = new_renderer();

    // GPU timings contain the new nodes when markers are available.
    if renderer.gpu_timers_available() {
        let mut seen_prepass = false;
        let mut seen_velocity = false;
        for _ in 0..12 {
            let timings = renderer
                .render_with_pbr_options(
                    &prepared,
                    &view,
                    &scene,
                    FrameOptions::default()
                        .with_depth_prepass()
                        .with_motion_vectors(),
                )
                .expect("timed prepass/velocity frame");
            seen_prepass |= timings.gpu_pass_ms.contains_key("depth-prepass");
            seen_velocity |= timings.gpu_pass_ms.contains_key("velocity");
        }
        println!("GPU markers: depth-prepass {seen_prepass}, velocity {seen_velocity}");
        assert!(seen_prepass, "gpu_pass_ms must contain depth-prepass");
        assert!(seen_velocity, "gpu_pass_ms must contain velocity");
    } else {
        println!("timestamps unavailable on this adapter; marker checks skipped");
    }

    // Prepass + motion vectors + TAA compose, and resize recreates the velocity
    // target without breaking the next frame.
    let combined_options = FrameOptions::TAA.with_depth_prepass().with_motion_vectors();
    let combined = renderer
        .render_with_pbr_options(&prepared, &view, &scene, combined_options)
        .expect("combined frame");
    assert_eq!(TOTAL, combined.taa_pixels);
    assert_eq!(TOTAL, combined.motion_vectors_pixels);
    renderer
        .resize(512, 384)
        .expect("resize with velocity target");
    assert_eq!([512, 384], renderer.motion_vectors_target_size());
    let resized_view = ViewDescription::new(
        CameraView {
            view_width: 512.0,
            view_height: 384.0,
            ..CameraView::default()
        },
        512,
        384,
    );
    let resized = renderer
        .render_with_pbr_options(&prepared, &resized_view, &scene, combined_options)
        .expect("combined frame after resize");
    assert_eq!(512 * 384, resized.taa_pixels);
    assert_eq!(512 * 384, resized.motion_vectors_pixels);
}
