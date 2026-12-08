//! GPU acceptance probe for the opt-in LDR FXAA pass.
//!
//! The probe covers:
//!
//! * the disabled path is byte-identical to the pre-change renderer (the
//!   existing `render_with_pbr` call is the reference);
//! * enabled FXAA changes an aliased PBR scene and lowers the count of
//!   high-contrast neighbouring pixels;
//! * the HDR frame stays readable (non-black and blown-out counts do not
//!   regress) because FXAA runs after tonemap and never reads `hdr-color`;
//! * a 16 km camera-relative PBR+terrain frame stays stable and identical at
//!   two camera origins, with FXAA itself changing a reasonable number of
//!   pixels and never producing a black/NaN frame;
//! * GPU timings contain the `fxaa` node when timestamps are available;
//! * unsupported LDR formats and zero-size resizes degrade gracefully.
//!
//! `#[ignore]`: creates a Vulkan device (DX12 device creation is not allowed on
//! the host). Run:
//! `RUST_MIN_STACK=33554432 cargo test -p oncraft-wgpu-renderer --test fxaa_gpu_probe -- --ignored --nocapture --test-threads=1`

use glam::{Mat4, Quat, Vec3};
use oncraft_client_core::{
    CameraFrame, CameraView, Heightmap, PreparedFrame, Terrain, TerrainConfig, ViewDescription,
};
use oncraft_wgpu_renderer::{
    fxaa_format_supported, CsmSettings, DirectionalLight, FrameOptions, HdrPostSettings, Material,
    NativeBackend, PbrDraw, PbrFrame, RenderError, RendererOptions, TerrainFrame, WgpuRenderer,
};

const WIDTH: u32 = 640;
const HEIGHT: u32 = 480;
const TOTAL: usize = (WIDTH as usize) * (HEIGHT as usize);
const LOOK: Vec3 = Vec3::new(-1.0, -0.28, 0.0);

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
/// silhouettes are aliased, which is what FXAA must smooth.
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

/// Pixels whose sum of right/down luma differences exceeds `threshold`.
/// Hard silhouettes and jaggies contribute many pixels; FXAA must reduce the
/// count because it blends across the edge.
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

#[test]
#[ignore]
fn fxaa_is_opt_in_smooths_edges_and_keeps_hdr_and_16_km_frames_stable() {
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

    assert!(renderer.fxaa_supported(), "offscreen LDR must support FXAA");
    assert_eq!([WIDTH, HEIGHT], renderer.fxaa_target_size());
    assert!(
        !fxaa_format_supported(wgpu::TextureFormat::Rgba16Float),
        "the HDR format must not be accepted as an LDR post input"
    );

    let prepared = PreparedFrame::default();
    let edge = edge_pbr();
    let plain_view = view();

    // 1. Default-path parity: the existing call is the pre-change reference.
    renderer
        .render_with_pbr(&prepared, &plain_view, &edge)
        .expect("pre-change reference frame");
    let reference = renderer
        .read_offscreen_rgba()
        .expect("reference readback")
        .2;

    let disabled = renderer
        .render_with_pbr_options(&prepared, &plain_view, &edge, FrameOptions::default())
        .expect("disabled FXAA frame");
    let disabled_pixels = renderer.read_offscreen_rgba().expect("disabled readback").2;
    assert_eq!(0, disabled.fxaa_pixels);
    assert_eq!(
        reference, disabled_pixels,
        "default FrameOptions must be byte-identical to the pre-change renderer"
    );

    // 2. Enable FXAA on the same aliased scene.
    let enabled = renderer
        .render_with_pbr_options(&prepared, &plain_view, &edge, FrameOptions::FXAA)
        .expect("FXAA sRGB frame");
    assert_eq!(WIDTH as usize * HEIGHT as usize, enabled.fxaa_pixels);
    let fxaa_pixels = renderer.read_offscreen_rgba().expect("FXAA readback").2;

    let changed = changed_pixels(&reference, &fxaa_pixels, 2);
    let changed_strong = changed_pixels(&reference, &fxaa_pixels, 12);
    let edges_before = high_contrast_edges(&reference, 90);
    let edges_after = high_contrast_edges(&fxaa_pixels, 90);
    println!(
        "sRGB FXAA: changed {changed}/{TOTAL} (>12: {changed_strong}), \
         high-contrast edges {edges_before} -> {edges_after}"
    );
    assert!(
        changed > 500,
        "FXAA must change visible edge pixels, got {changed}"
    );
    assert!(
        edges_after < edges_before,
        "FXAA must lower the high-contrast edge count, got {edges_before} -> {edges_after}"
    );
    let reduction = (edges_before - edges_after) as f64 / edges_before.max(1) as f64;
    println!("high-contrast edge reduction: {:.1}%", reduction * 100.0);
    assert!(
        reduction >= 0.05,
        "documented threshold is a >=5% reduction of high-contrast edge pixels, got {:.2}%",
        reduction * 100.0
    );

    // 3. Turning FXAA off again restores the reference exactly.
    let again = renderer
        .render_with_pbr_options(&prepared, &plain_view, &edge, FrameOptions::default())
        .expect("FXAA disabled again");
    let again_pixels = renderer
        .read_offscreen_rgba()
        .expect("re-disabled readback")
        .2;
    assert_eq!(0, again.fxaa_pixels);
    assert_eq!(
        reference, again_pixels,
        "disabling FXAA must restore the previous bytes"
    );

    // 4. HDR path: FXAA runs after tonemap and leaves HDR readability intact.
    renderer
        .render_with_pbr_hdr_options(
            &prepared,
            &plain_view,
            &edge,
            HdrPostSettings::default(),
            FrameOptions::default(),
        )
        .expect("HDR reference frame");
    let hdr_reference = renderer.read_offscreen_rgba().expect("HDR readback").2;

    renderer
        .render_with_pbr_hdr_options(
            &prepared,
            &plain_view,
            &edge,
            HdrPostSettings::default(),
            FrameOptions::FXAA,
        )
        .expect("HDR FXAA frame");
    let hdr_fxaa = renderer.read_offscreen_rgba().expect("HDR FXAA readback").2;

    let hdr_changed = changed_pixels(&hdr_reference, &hdr_fxaa, 6);
    let non_black_before = non_black_pixels(&hdr_reference);
    let non_black_after = non_black_pixels(&hdr_fxaa);
    let blown_before = blown_out_pixels(&hdr_reference);
    let blown_after = blown_out_pixels(&hdr_fxaa);
    let black_before = black_pixels(&hdr_reference);
    let black_after = black_pixels(&hdr_fxaa);
    println!(
        "HDR FXAA: changed {hdr_changed}/{TOTAL}, non-black {non_black_before} -> {non_black_after}, \
         blown-out {blown_before} -> {blown_after}, black {black_before} -> {black_after}"
    );
    assert!(hdr_changed > 500, "HDR FXAA must change edge pixels");
    assert!(
        non_black_after >= non_black_before * 98 / 100,
        "FXAA must preserve the HDR non-black ratio"
    );
    assert!(
        blown_after <= blown_before,
        "FXAA must not create blown-out pixels"
    );
    assert!(
        black_after <= black_before + TOTAL / 100,
        "FXAA must not black out the HDR frame"
    );

    // 5. 16 km camera-relative PBR+terrain frame.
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

    renderer
        .render_with_pbr_and_terrain_options(
            &prepared,
            &far_view,
            &far_pbr,
            &far_terrain,
            FrameOptions::default(),
        )
        .expect("16 km reference frame");
    let far_reference = renderer
        .read_offscreen_rgba()
        .expect("16 km reference readback")
        .2;

    let far_timings = renderer
        .render_with_pbr_and_terrain_options(
            &prepared,
            &far_view,
            &far_pbr,
            &far_terrain,
            FrameOptions::FXAA,
        )
        .expect("16 km FXAA frame");
    assert_eq!(WIDTH as usize * HEIGHT as usize, far_timings.fxaa_pixels);
    let far_fxaa = renderer
        .read_offscreen_rgba()
        .expect("16 km FXAA readback")
        .2;
    let far_changed = changed_pixels(&far_reference, &far_fxaa, 4);
    let far_non_black_before = non_black_pixels(&far_reference);
    let far_non_black_after = non_black_pixels(&far_fxaa);
    let far_black = black_pixels(&far_fxaa);
    println!(
        "16 km FXAA: changed {far_changed}/{TOTAL}, non-black \
         {far_non_black_before} -> {far_non_black_after}, black {far_black}"
    );
    assert!(
        far_changed > 0,
        "FXAA must be active on the 16 km frame, got {far_changed}"
    );
    assert!(
        far_changed < TOTAL / 2,
        "FXAA must not repaint most of the 16 km frame, got {far_changed}"
    );
    assert!(
        far_non_black_after >= far_non_black_before * 98 / 100,
        "the 16 km frame must stay readable"
    );
    assert!(
        far_black <= TOTAL / 4,
        "the 16 km frame must not turn black"
    );

    // The same relative view at two origins must remain byte-identical with
    // FXAA enabled; the pass must not reintroduce absolute-position jitter.
    renderer
        .render_with_pbr_and_terrain_options(
            &prepared,
            &near_view,
            &near_pbr,
            &near_terrain,
            FrameOptions::FXAA,
        )
        .expect("16 km near FXAA frame");
    let near_fxaa = renderer
        .read_offscreen_rgba()
        .expect("16 km near FXAA readback")
        .2;
    assert_eq!(
        far_fxaa, near_fxaa,
        "FXAA must keep identical camera-relative images identical at 16 km"
    );

    // 6. GPU timings contain the fxaa node when the adapter supports markers.
    if renderer.gpu_timers_available() {
        let mut seen_fxaa = false;
        let mut last_fxaa_ms = None;
        for _ in 0..12 {
            let timings = renderer
                .render_with_pbr_options(&prepared, &plain_view, &edge, FrameOptions::FXAA)
                .expect("timed FXAA frame");
            if let Some(ms) = timings.gpu_pass_ms.get("fxaa") {
                seen_fxaa = true;
                last_fxaa_ms = Some(*ms);
            }
        }
        println!("GPU fxaa timing sample: {last_fxaa_ms:?} ms");
        assert!(
            seen_fxaa,
            "gpu_pass_ms must contain the fxaa node when timestamps are available"
        );
    } else {
        println!("timestamps unavailable on this adapter; fxaa timing check skipped");
    }

    // 7. Unsupported/zero-size paths degrade without panicking.
    match renderer.resize(0, HEIGHT) {
        Err(RenderError::ZeroSize) => {}
        other => panic!("zero-size resize must stay an error, got {other:?}"),
    }
    renderer
        .render_with_options(&prepared, &plain_view, FrameOptions::FXAA)
        .expect("FXAA-enabled empty frame after a rejected zero-size resize");
    assert!(renderer.fxaa_pixels() > 0);
}
