//! GPU acceptance probe for opt-in camera-only TAA.
//!
//! The probe covers:
//!
//! * the disabled path is byte-identical to the pre-change renderer;
//! * enabled TAA lowers high-contrast edge shimmer on a deterministic
//!   moving-camera sequence and does not blur a static frame into black;
//! * camera cuts, resize/rebase and the explicit history reset discard history
//!   instead of showing a stale image;
//! * a 16 km camera-relative PBR+terrain sequence stays stable and identical at
//!   two origins;
//! * the HDR path keeps non-black/blown-out pixels readable;
//! * GPU timings contain `taa`; zero-size resizes degrade gracefully.
//!
//! `#[ignore]`: creates a Vulkan device (DX12 device creation is not allowed on
//! the host). Run:
//! `RUST_MIN_STACK=33554432 cargo test -p oncraft-wgpu-renderer --test taa_gpu_probe -- --ignored --nocapture --test-threads=1`

use glam::{Mat4, Quat, Vec3};
use oncraft_client_core::{
    CameraFrame, CameraView, Heightmap, PreparedFrame, RenderOrigin, Terrain, TerrainConfig,
    ViewDescription,
};
use oncraft_wgpu_renderer::{
    taa_format_supported, CsmSettings, DirectionalLight, FrameOptions, HdrPostSettings, Material,
    NativeBackend, PbrDraw, PbrFrame, RenderError, RendererOptions, TerrainFrame, WgpuRenderer,
};

const WIDTH: u32 = 640;
const HEIGHT: u32 = 480;
const TOTAL: usize = (WIDTH as usize) * (HEIGHT as usize);
const LOOK: Vec3 = Vec3::new(-1.0, -0.28, 0.0);
/// Frames accumulated before the moving-sequence edge comparison.
const WARMUP_FRAMES: usize = 6;
const SEQUENCE_FRAMES: usize = 12;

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

/// Deterministic camera motion: small yaw and focus drift per frame.
fn moving_view(frame: usize) -> ViewDescription {
    let step = frame as f32;
    let camera = CameraView {
        focus_x: step * 1.5,
        focus_y: step * 0.6,
        yaw: 0.0035 * step,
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

/// Flat 64 km terrain with 128 chunks of 512 m. Both precision cameras sit at
/// the same relative position inside a chunk.
fn flat_large_terrain() -> Terrain {
    let mut config = TerrainConfig::new(65_536.0, 128, 128, 100.0, 3).unwrap();
    config.base_segments = 4;
    let heightmap = Heightmap::flat(129, 129, 0.2).unwrap();
    Terrain::new(config, heightmap).unwrap()
}

fn camera(eye: Vec3) -> CameraFrame {
    CameraFrame::from_look_at(
        eye,
        eye + LOOK,
        std::f32::consts::FRAC_PI_3,
        0.5,
        50_000.0,
        WIDTH as f32,
        HEIGHT as f32,
    )
    .expect("valid camera frame")
}

/// A bright rotated cube, a sphere and a ground slab. Without MSAA the
/// silhouettes are aliased, which is what TAA must stabilise.
fn edge_pbr() -> PbrFrame {
    let cube = Mat4::from_scale_rotation_translation(
        Vec3::splat(3.4),
        Quat::from_rotation_y(0.41) * Quat::from_rotation_x(0.33) * Quat::from_rotation_z(0.17),
        Vec3::new(0.0, 0.4, 0.0),
    );
    let sphere = Mat4::from_scale_rotation_translation(
        Vec3::splat(2.2),
        Quat::IDENTITY,
        Vec3::new(4.4, 0.8, -1.0),
    );
    PbrFrame::with_draws(
        DirectionalLight {
            direction: [0.35, 0.8, 0.5],
            color: [1.0, 0.97, 0.9],
            intensity: 8.0,
            ambient: [0.02, 0.025, 0.03],
        },
        vec![
            PbrDraw::cube(
                cube,
                Material::new([1.0, 0.92, 0.85, 1.0], 0.0, 0.3, [0.4, 0.35, 0.3]),
            ),
            PbrDraw::sphere(
                sphere,
                Material::new([0.2, 0.55, 0.95, 1.0], 0.35, 0.25, [0.0; 3]),
            ),
            PbrDraw::cube(
                Mat4::from_translation(Vec3::new(0.0, -4.0, 0.0))
                    * Mat4::from_scale(Vec3::new(9.0, 0.1, 9.0)),
                Material::new([0.32, 0.34, 0.38, 1.0], 0.0, 0.9, [0.0; 3]),
            ),
        ],
    )
}

/// A dark, far-away scene used to prove a cut did not leave the bright history.
fn cut_pbr() -> PbrFrame {
    PbrFrame::with_draws(
        DirectionalLight {
            direction: [-0.4, 0.6, -1.0],
            color: [0.4, 0.5, 0.7],
            intensity: 0.5,
            ambient: [0.0, 0.0, 0.0],
        },
        vec![PbrDraw::sphere(
            Mat4::from_translation(Vec3::new(20.0, 0.0, 0.0)) * Mat4::from_scale(Vec3::splat(0.6)),
            Material::new([0.05, 0.06, 0.08, 1.0], 0.0, 0.8, [0.0; 3]),
        )],
    )
}

/// The same geometry through a camera-relative frame, pre-translated into the
/// frame's relative space.
fn edge_pbr_in_frame(frame: &CameraFrame) -> PbrFrame {
    let cube_world = Mat4::from_scale_rotation_translation(
        Vec3::splat(70.0),
        Quat::from_rotation_y(0.41) * Quat::from_rotation_x(0.33),
        frame.eye + Vec3::new(-360.0, -70.0, 180.0),
    );
    let sphere_world = Mat4::from_scale_rotation_translation(
        Vec3::splat(55.0),
        Quat::IDENTITY,
        frame.eye + Vec3::new(-620.0, -60.0, -160.0),
    );
    PbrFrame::with_draws(
        DirectionalLight {
            direction: [0.45, 1.0, 0.3],
            color: [1.0, 0.96, 0.9],
            intensity: 3.0,
            ambient: [0.03, 0.035, 0.045],
        },
        vec![
            PbrDraw::cube(
                frame.render_model(cube_world),
                Material::new([0.75, 0.35, 0.12, 1.0], 0.0, 0.55, [0.0; 3]),
            ),
            PbrDraw::sphere(
                frame.render_model(sphere_world),
                Material::new([0.2, 0.55, 0.85, 1.0], 0.4, 0.3, [0.0; 3]),
            ),
        ],
    )
    .with_shadows(true)
}

fn terrain_frame<'a>(terrain: &'a Terrain, frame: &CameraFrame) -> TerrainFrame<'a> {
    TerrainFrame::from_camera_frame(terrain, frame)
        .without_frustum()
        .with_max_chunks(128)
        .with_shadows(CsmSettings::default())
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

fn mean_luma(rgba: &[u8]) -> f64 {
    let pixels = rgba.as_chunks::<4>().0;
    pixels
        .iter()
        .map(|pixel| f64::from(luma(pixel)))
        .sum::<f64>()
        / pixels.len() as f64
}

/// Pixels whose sum of right/down luma differences exceeds `threshold`.
fn high_contrast_edges(rgba: &[u8], threshold: i32) -> usize {
    let (pixels, _) = rgba.as_chunks::<4>();
    let mut edges = 0;
    for y in 0..HEIGHT as usize {
        for x in 0..WIDTH as usize {
            let index = y * WIDTH as usize + x;
            let centre = luma(&pixels[index]);
            let mut difference = 0;
            if x + 1 < WIDTH as usize {
                difference += (centre - luma(&pixels[index + 1])).abs();
            }
            if y + 1 < HEIGHT as usize {
                difference += (centre - luma(&pixels[index + WIDTH as usize])).abs();
            }
            if difference > threshold {
                edges += 1;
            }
        }
    }
    edges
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

fn read(renderer: &WgpuRenderer) -> Vec<u8> {
    renderer
        .read_offscreen_rgba()
        .expect("offscreen readback")
        .2
}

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

#[test]
#[ignore]
fn taa_is_opt_in_reprojects_history_and_keeps_hdr_and_16_km_frames_stable() {
    let mut renderer = renderer();
    assert!(renderer.taa_supported(), "offscreen LDR must support TAA");
    assert_eq!([WIDTH, HEIGHT], renderer.taa_history_size());
    assert!(
        !taa_format_supported(wgpu::TextureFormat::Rgba16Float),
        "the HDR format must not be accepted as an LDR TAA input"
    );

    let prepared = PreparedFrame::default();
    let edge = edge_pbr();
    let plain_view = view();

    // 1. Default-path parity: the existing call is the pre-change reference.
    renderer
        .render_with_pbr(&prepared, &plain_view, &edge)
        .expect("pre-change reference frame");
    let reference = read(&renderer);

    let disabled = renderer
        .render_with_pbr_options(&prepared, &plain_view, &edge, FrameOptions::default())
        .expect("disabled TAA frame");
    let disabled_pixels = read(&renderer);
    assert_eq!(0, disabled.taa_pixels);
    assert_eq!(
        reference, disabled_pixels,
        "default FrameOptions must be byte-identical to the pre-change renderer"
    );

    // 2. Static scene, many frames: convergence must not turn the frame black.
    let reference_non_black = non_black_pixels(&reference);
    let reference_black = black_pixels(&reference);
    let reference_luma = mean_luma(&reference);
    for _ in 0..16 {
        renderer
            .render_with_pbr_options(&prepared, &plain_view, &edge, FrameOptions::TAA)
            .expect("static TAA frame");
    }
    let static_taa = read(&renderer);
    let static_timings = renderer
        .render_with_pbr_options(&prepared, &plain_view, &edge, FrameOptions::TAA)
        .expect("static TAA timing frame");
    assert_eq!(WIDTH as usize * HEIGHT as usize, static_timings.taa_pixels);
    let static_non_black = non_black_pixels(&static_taa);
    let static_black = black_pixels(&static_taa);
    let static_luma = mean_luma(&static_taa);
    println!(
        "static TAA: non-black {reference_non_black} -> {static_non_black}, \
         black {reference_black} -> {static_black}, mean luma {reference_luma:.1} -> {static_luma:.1}"
    );
    assert!(
        static_non_black >= reference_non_black * 98 / 100,
        "static TAA must not erase the scene"
    );
    assert!(
        static_black <= reference_black + TOTAL / 100,
        "static TAA must not blur the frame to black"
    );
    assert!(
        (static_luma - reference_luma).abs() <= reference_luma.max(1.0) * 0.1,
        "static TAA mean luma drifted: {reference_luma:.1} -> {static_luma:.1}"
    );

    // 3. Deterministic moving camera: compare high-contrast edge energy with
    // and without TAA at the same camera positions.
    let mut edges_without = 0usize;
    let mut edges_with = 0usize;
    for frame in 0..SEQUENCE_FRAMES {
        let moving = moving_view(frame);
        renderer
            .render_with_pbr_options(&prepared, &moving, &edge, FrameOptions::default())
            .expect("moving frame without TAA");
        if frame >= WARMUP_FRAMES {
            edges_without += high_contrast_edges(&read(&renderer), 90);
        }
    }
    renderer.reset_history();
    for frame in 0..SEQUENCE_FRAMES {
        let moving = moving_view(frame);
        renderer
            .render_with_pbr_options(&prepared, &moving, &edge, FrameOptions::TAA)
            .expect("moving frame with TAA");
        if frame >= WARMUP_FRAMES {
            edges_with += high_contrast_edges(&read(&renderer), 90);
        }
    }
    let samples = (SEQUENCE_FRAMES - WARMUP_FRAMES) as f64;
    let average_without = edges_without as f64 / samples;
    let average_with = edges_with as f64 / samples;
    println!("moving camera high-contrast edges: {average_without:.0} -> {average_with:.0}");
    assert!(
        average_with < average_without,
        "TAA must reduce edge shimmer, got {average_without:.0} -> {average_with:.0}"
    );
    let reduction = (average_without - average_with) / average_without.max(1.0);
    println!("edge shimmer reduction: {:.1}%", reduction * 100.0);
    assert!(
        reduction >= 0.05,
        "documented threshold is a >=5% shimmer reduction, got {:.2}%",
        reduction * 100.0
    );

    // 4. Camera cut: history must be discarded instead of ghosting the old
    // bright scene into the new dark one.
    let resets_before_cut = renderer.taa_history_resets();
    for _ in 0..4 {
        renderer
            .render_with_pbr_options(&prepared, &plain_view, &edge, FrameOptions::TAA)
            .expect("history warmup");
    }
    let mut cut_view = view();
    cut_view.current.focus_x = 2_000.0;
    cut_view.current.yaw = 1.2;
    let cut = renderer
        .render_with_pbr_options(&prepared, &cut_view, &cut_pbr(), FrameOptions::TAA)
        .expect("camera-cut TAA frame");
    let cut_pixels = read(&renderer);
    assert_eq!(WIDTH as usize * HEIGHT as usize, cut.taa_pixels);
    assert!(
        renderer.taa_history_resets() > resets_before_cut,
        "camera cut must reset history"
    );
    renderer
        .render_with_pbr_options(&prepared, &cut_view, &cut_pbr(), FrameOptions::default())
        .expect("cut reference frame");
    let cut_reference = read(&renderer);
    let stale = changed_pixels(&cut_pixels, &cut_reference, 24);
    let stale_luma = (mean_luma(&cut_pixels) - mean_luma(&cut_reference)).abs();
    println!("camera cut: stale pixels {stale}/{TOTAL}, luma delta {stale_luma:.2}");
    assert!(
        stale < TOTAL / 25,
        "a reset frame must match the current scene, got {stale} stale pixels"
    );
    assert!(
        stale_luma < 2.0,
        "a reset frame must not keep the old brightness, delta {stale_luma:.2}"
    );

    // 5. Resize and floating-origin rebase reset history and resize targets.
    let resets_before_resize = renderer.taa_history_resets();
    renderer.resize(512, 384).expect("resize with TAA history");
    assert_eq!([512, 384], renderer.taa_history_size());
    let resized_view = ViewDescription::new(
        CameraView {
            view_width: 512.0,
            view_height: 384.0,
            ..CameraView::default()
        },
        512,
        384,
    );
    renderer
        .render_with_pbr_options(&prepared, &resized_view, &edge, FrameOptions::TAA)
        .expect("TAA frame after resize");
    assert!(renderer.taa_pixels() > 0);
    assert!(
        renderer.taa_history_resets() > resets_before_resize,
        "resize must reset history on the next TAA frame"
    );

    let resets_before_rebase = renderer.taa_history_resets();
    let mut rebased = view();
    rebased.render_origin = RenderOrigin {
        x: 16_000.0,
        y: 0.0,
        z: 0.0,
    };
    renderer
        .render_with_pbr_options(&prepared, &rebased, &edge, FrameOptions::TAA)
        .expect("TAA frame after rebase");
    assert!(
        renderer.taa_history_resets() > resets_before_rebase,
        "floating-origin rebase must reset history"
    );

    let resets_before_explicit = renderer.taa_history_resets();
    let mut explicit = view();
    explicit.history_reset = true;
    renderer
        .render_with_pbr_options(&prepared, &explicit, &edge, FrameOptions::TAA)
        .expect("explicit history-reset frame");
    assert!(
        renderer.taa_history_resets() > resets_before_explicit,
        "ViewDescription::history_reset must reset TAA history"
    );

    // Back to the probe extent for the remaining pixel comparisons.
    renderer
        .resize(WIDTH, HEIGHT)
        .expect("restore probe extent");

    // 6. 16 km camera-relative PBR+terrain sequence. Identical relative views
    // at two origins must produce identical pixels after the same number of
    // TAA frames.
    let terrain = flat_large_terrain();
    let near_frame = camera(Vec3::new(-256.0, 300.0, 0.0));
    let far_frame = camera(Vec3::new(15_616.0, 300.0, 0.0));
    assert_eq!(near_frame.view_proj, far_frame.view_proj);
    let near_terrain = terrain_frame(&terrain, &near_frame);
    let far_terrain = terrain_frame(&terrain, &far_frame);
    let near_pbr = edge_pbr_in_frame(&near_frame);
    let far_pbr = edge_pbr_in_frame(&far_frame);
    let near_view = frame_view(near_frame);
    let far_view = frame_view(far_frame);

    renderer.reset_history();
    for _ in 0..SEQUENCE_FRAMES {
        renderer
            .render_with_pbr_and_terrain_options(
                &prepared,
                &far_view,
                &far_pbr,
                &far_terrain,
                FrameOptions::TAA,
            )
            .expect("16 km TAA frame");
    }
    let far_taa = read(&renderer);
    let far_non_black = non_black_pixels(&far_taa);
    let far_black = black_pixels(&far_taa);
    println!("16 km TAA: non-black {far_non_black}, black {far_black}");
    assert!(
        far_non_black >= TOTAL / 2,
        "16 km TAA frame must stay readable"
    );
    assert!(
        far_black <= TOTAL / 4,
        "16 km TAA frame must not turn black"
    );

    renderer.reset_history();
    for _ in 0..SEQUENCE_FRAMES {
        renderer
            .render_with_pbr_and_terrain_options(
                &prepared,
                &near_view,
                &near_pbr,
                &near_terrain,
                FrameOptions::TAA,
            )
            .expect("16 km near TAA frame");
    }
    let near_taa = read(&renderer);
    assert_eq!(
        far_taa, near_taa,
        "camera-relative TAA must be identical at 16 km"
    );

    // 6b. Moving camera-relative frame: reprojection must follow the world eye,
    // not the render-space origin used by PBR/CSM.
    let mut custom_edges_without = 0usize;
    let mut custom_edges_with = 0usize;
    for frame in 0..SEQUENCE_FRAMES {
        let camera = camera(Vec3::new(
            -256.0 + frame as f32 * 1.5,
            300.0 + frame as f32 * 0.2,
            frame as f32 * 1.0,
        ));
        let terrain_view = terrain_frame(&terrain, &camera);
        let pbr = edge_pbr_in_frame(&camera);
        renderer
            .render_with_pbr_and_terrain_options(
                &prepared,
                &frame_view(camera),
                &pbr,
                &terrain_view,
                FrameOptions::default(),
            )
            .expect("moving custom frame without TAA");
        if frame >= WARMUP_FRAMES {
            custom_edges_without += high_contrast_edges(&read(&renderer), 90);
        }
    }
    renderer.reset_history();
    for frame in 0..SEQUENCE_FRAMES {
        let camera = camera(Vec3::new(
            -256.0 + frame as f32 * 1.5,
            300.0 + frame as f32 * 0.2,
            frame as f32 * 1.0,
        ));
        let terrain_view = terrain_frame(&terrain, &camera);
        let pbr = edge_pbr_in_frame(&camera);
        renderer
            .render_with_pbr_and_terrain_options(
                &prepared,
                &frame_view(camera),
                &pbr,
                &terrain_view,
                FrameOptions::TAA,
            )
            .expect("moving custom frame with TAA");
        if frame >= WARMUP_FRAMES {
            custom_edges_with += high_contrast_edges(&read(&renderer), 90);
        }
    }
    let custom_without = custom_edges_without as f64 / samples;
    let custom_with = custom_edges_with as f64 / samples;
    println!("moving custom camera edges: {custom_without:.0} -> {custom_with:.0}");
    assert!(
        custom_with < custom_without,
        "custom-frame TAA must reproject the moving camera, got {custom_without:.0} -> {custom_with:.0}"
    );

    // 7. HDR: TAA runs after tonemap, so the readable range must survive.
    renderer.reset_history();
    renderer
        .render_with_pbr_hdr_options(
            &prepared,
            &plain_view,
            &edge,
            HdrPostSettings::default(),
            FrameOptions::default(),
        )
        .expect("HDR reference frame");
    let hdr_reference = read(&renderer);
    for _ in 0..SEQUENCE_FRAMES {
        renderer
            .render_with_pbr_hdr_options(
                &prepared,
                &plain_view,
                &edge,
                HdrPostSettings::default(),
                FrameOptions::TAA,
            )
            .expect("HDR TAA frame");
    }
    let hdr_taa = read(&renderer);
    let non_black_before = non_black_pixels(&hdr_reference);
    let non_black_after = non_black_pixels(&hdr_taa);
    let blown_before = blown_out_pixels(&hdr_reference);
    let blown_after = blown_out_pixels(&hdr_taa);
    let hdr_black_before = black_pixels(&hdr_reference);
    let hdr_black_after = black_pixels(&hdr_taa);
    println!(
        "HDR TAA: non-black {non_black_before} -> {non_black_after}, \
         blown-out {blown_before} -> {blown_after}, black {hdr_black_before} -> {hdr_black_after}"
    );
    assert!(non_black_after >= non_black_before * 98 / 100);
    assert!(blown_after <= blown_before + TOTAL / 100);
    assert!(hdr_black_after <= hdr_black_before + TOTAL / 100);

    // 8. TAA + FXAA run in that order in the same frame.
    let combined = renderer
        .render_with_pbr_options(&prepared, &plain_view, &edge, FrameOptions::TAA.with_fxaa())
        .expect("TAA + FXAA frame");
    assert_eq!(WIDTH as usize * HEIGHT as usize, combined.taa_pixels);
    assert_eq!(WIDTH as usize * HEIGHT as usize, combined.fxaa_pixels);

    // 9. GPU timings contain the taa node when the adapter supports markers.
    if renderer.gpu_timers_available() {
        let mut seen_taa = false;
        let mut last_taa_ms = None;
        for _ in 0..12 {
            let timings = renderer
                .render_with_pbr_options(&prepared, &plain_view, &edge, FrameOptions::TAA)
                .expect("timed TAA frame");
            if let Some(ms) = timings.gpu_pass_ms.get("taa") {
                seen_taa = true;
                last_taa_ms = Some(*ms);
            }
        }
        println!("GPU taa timing sample: {last_taa_ms:?} ms");
        assert!(
            seen_taa,
            "gpu_pass_ms must contain the taa node when timestamps are available"
        );
    } else {
        println!("timestamps unavailable on this adapter; taa timing check skipped");
    }

    // 10. Zero-size resize is rejected and the next TAA frame still works.
    match renderer.resize(0, HEIGHT) {
        Err(RenderError::ZeroSize) => {}
        other => panic!("zero-size resize must stay an error, got {other:?}"),
    }
    renderer
        .render_with_pbr_options(&prepared, &plain_view, &edge, FrameOptions::TAA)
        .expect("TAA frame after a rejected zero-size resize");
    assert!(renderer.taa_pixels() > 0);
}
