//! GPU probe for the optional shared `CameraFrame`.
//!
//! The probe renders PBR and terrain through one camera-relative frame at two
//! camera origins 15.9 km apart. With the same relative view and relative PBR
//! models, the two images must be exactly identical: no vertex, shadow or
//! depth jitter. It also checks that the default `CameraView` path stays
//! byte-identical before and after the custom-frame work.
//!
//! `#[ignore]`: creates a Vulkan device. Run:
//! `RUST_MIN_STACK=33554432 cargo test -p oncraft-wgpu-renderer --test camera_frame_gpu_probe -- --ignored --nocapture --test-threads=1`

use glam::{Mat4, Quat, Vec3};
use oncraft_client_core::{
    CameraFrame, CameraView, Heightmap, PreparedFrame, Terrain, TerrainConfig, ViewDescription,
};
use oncraft_wgpu_renderer::{
    CsmSettings, DirectionalLight, HdrPostSettings, Material, NativeBackend, PbrDraw, PbrFrame,
    RendererOptions, TerrainFrame, WgpuRenderer,
};

const WIDTH: u32 = 640;
const HEIGHT: u32 = 480;
const TOTAL: usize = (WIDTH as usize) * (HEIGHT as usize);
const LOOK: Vec3 = Vec3::new(-1.0, -0.28, 0.0);

fn frame_view(frame: CameraFrame) -> ViewDescription {
    let mut view =
        ViewDescription::new(CameraView::default(), WIDTH, HEIGHT).with_camera_frame(frame);
    view.elapsed_seconds = 3.0;
    view
}

fn default_view() -> ViewDescription {
    let camera = CameraView {
        view_width: WIDTH as f32,
        view_height: HEIGHT as f32,
        ..CameraView::default()
    };
    let mut view = ViewDescription::new(camera, WIDTH, HEIGHT);
    view.elapsed_seconds = 1.0;
    view
}

/// 64 km, 128 flat chunks of 512 m. Both chosen camera origins sit in the same
/// relative position inside a chunk, so LOD/chunk selection is identical.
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

fn pbr_frame(frame: &CameraFrame) -> PbrFrame {
    // A world-space cube and sphere converted into the frame's relative space;
    // this is the public way a caller keeps world data and shares the camera.
    let cube_world = Mat4::from_scale_rotation_translation(
        Vec3::new(70.0, 70.0, 70.0),
        Quat::from_rotation_y(0.4),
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

#[test]
#[ignore]
fn custom_camera_frame_keeps_pbr_and_terrain_precise_at_16_km() {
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

    let prepared = PreparedFrame::default();
    let base_view = default_view();
    renderer
        .render(&prepared, &base_view)
        .expect("baseline frame");
    let baseline = renderer.read_offscreen_rgba().expect("baseline readback").2;

    let terrain = flat_large_terrain();

    // Two camera origins 15,872 m apart. Both sit in the same relative position
    // inside a 512 m chunk and share an identical camera-relative view.
    let near_frame = camera(Vec3::new(-256.0, 300.0, 0.0));
    let far_frame = camera(Vec3::new(15_616.0, 300.0, 0.0));
    assert_eq!(near_frame.view_proj, far_frame.view_proj);
    assert_ne!(near_frame.eye, far_frame.eye);

    let near_terrain = terrain_frame(&terrain, &near_frame);
    let far_terrain = terrain_frame(&terrain, &far_frame);
    assert_eq!(near_terrain.view_proj, near_frame.view_proj);
    assert_eq!(far_terrain.view_proj, far_frame.view_proj);
    assert_eq!(
        [
            f64::from(near_frame.eye.x),
            f64::from(near_frame.eye.y),
            f64::from(near_frame.eye.z)
        ],
        near_terrain.camera_origin
    );
    assert_eq!(
        [
            f64::from(far_frame.eye.x),
            f64::from(far_frame.eye.y),
            f64::from(far_frame.eye.z)
        ],
        far_terrain.camera_origin
    );

    let near_view = frame_view(near_frame);
    let far_view = frame_view(far_frame);
    let near_pbr = pbr_frame(&near_frame);
    let far_pbr = pbr_frame(&far_frame);

    // Terrain-only reference at the near origin: the PBR pass must add real
    // geometry on top of it.
    renderer
        .render_with_terrain(&prepared, &near_view, &near_terrain)
        .expect("near terrain-only frame");
    let terrain_only = renderer.read_offscreen_rgba().expect("terrain readback").2;

    renderer
        .render_with_pbr_and_terrain(&prepared, &near_view, &near_pbr, &near_terrain)
        .expect("near PBR + terrain frame");
    assert_eq!(4, renderer.terrain_shadow_cascades());
    let near_pixels = renderer.read_offscreen_rgba().expect("near readback").2;
    let pbr_changed = changed_pixels(&terrain_only, &near_pixels, 12);
    println!("PBR changed pixels over terrain: {pbr_changed}/{TOTAL}");
    assert!(
        pbr_changed > 1_000,
        "PBR geometry must be visible in the custom frame, changed {pbr_changed}"
    );

    renderer
        .render_with_pbr_and_terrain(&prepared, &far_view, &far_pbr, &far_terrain)
        .expect("far PBR + terrain frame");
    let far_pixels = renderer.read_offscreen_rgba().expect("far readback").2;

    let jitter = changed_pixels(&near_pixels, &far_pixels, 2);
    println!("camera-relative 16 km PBR+terrain changed pixels: {jitter}");
    assert_eq!(
        0, jitter,
        "PBR and terrain sharing one camera must not jitter at 16 km"
    );

    // HDR uses the same frame and stays readable.
    renderer
        .render_with_pbr_and_terrain_hdr(
            &prepared,
            &far_view,
            &far_pbr,
            &far_terrain,
            HdrPostSettings::default(),
        )
        .expect("far HDR PBR + terrain frame");
    let hdr = renderer.read_offscreen_rgba().expect("HDR readback").2;
    let non_black = non_black_pixels(&hdr);
    let blown_out = blown_out_pixels(&hdr);
    println!("HDR custom frame non-black: {non_black}/{TOTAL}, blown out: {blown_out}");
    assert!(non_black > TOTAL / 4);
    assert!(blown_out < TOTAL / 4);

    // Dropping the custom frame restores the exact original space bytes.
    renderer
        .render(&prepared, &base_view)
        .expect("final default frame");
    let final_default = renderer
        .read_offscreen_rgba()
        .expect("final default readback")
        .2;
    assert_eq!(
        baseline, final_default,
        "the default CameraView path must stay byte-identical after custom-frame frames"
    );
}
