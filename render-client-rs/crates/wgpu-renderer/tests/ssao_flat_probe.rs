//! GPU regression probe: SSAO must not self-occlude a flat terrain.
//!
//! A flat plane has no ambient occlusion. The SSAO kernel reconstructs
//! view-space positions from depth; a fixed metre bias that is large enough for
//! a 20 m cube is too small at kilometre distances, so the pass used to stripe
//! flat terrain with horizontal bands. The shader now scales the bias with view
//! depth. This probe compares the default AO against `intensity = 0` on a flat
//! terrain and requires the two images to be effectively identical.
//!
//! `#[ignore]`: creates a Vulkan device. Run:
//! `cargo test -p oncraft-wgpu-renderer --test ssao_flat_probe -- --ignored --nocapture`

use glam::camera::rh::{proj::directx, view::look_at_mat4};
use glam::Vec3;
use oncraft_client_core::{
    CameraView, Heightmap, LodCamera, PreparedFrame, Terrain, TerrainConfig, ViewDescription,
};
use oncraft_wgpu_renderer::{
    BloomSettings, HdrPostSettings, NativeBackend, RendererOptions, SsaoSettings, TerrainFrame,
    WgpuRenderer,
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

fn flat_terrain() -> Terrain {
    let mut config = TerrainConfig::new(4096.0, 16, 16, 140.0, 3).unwrap();
    config.base_segments = 16;
    let heightmap = Heightmap::flat(257, 257, 0.35).unwrap();
    Terrain::new(config, heightmap).unwrap()
}

fn settings(ssao_intensity: f32) -> HdrPostSettings {
    HdrPostSettings {
        ssao: SsaoSettings {
            intensity: ssao_intensity,
            ..SsaoSettings::default()
        },
        bloom: BloomSettings {
            enabled: false,
            ..BloomSettings::default()
        },
        ..HdrPostSettings::default()
    }
}

fn central_difference(left: &[u8], right: &[u8]) -> (usize, f64) {
    let mut changed = 0usize;
    let mut total = 0i64;
    let mut count = 0usize;
    let x0 = WIDTH / 10;
    let x1 = WIDTH * 9 / 10;
    let y0 = HEIGHT * 2 / 5;
    let y1 = HEIGHT * 9 / 10;
    for y in y0..y1 {
        for x in x0..x1 {
            let offset = ((y * WIDTH + x) * 4) as usize;
            let difference = (0..3)
                .map(|channel| {
                    (i32::from(left[offset + channel]) - i32::from(right[offset + channel])).abs()
                })
                .sum::<i32>();
            if difference > 6 {
                changed += 1;
            }
            total += i64::from(difference);
            count += 1;
        }
    }
    (changed, total as f64 / (count * 3) as f64)
}

#[test]
#[ignore]
fn flat_terrain_ssao_is_not_self_occluding() {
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
    .expect("Vulkan renderer");

    let terrain = flat_terrain();
    let eye = Vec3::new(0.0, 420.0, 720.0);
    let target = Vec3::new(0.0, 49.0, 0.0);
    let view_proj = directx::perspective(
        std::f32::consts::FRAC_PI_3,
        WIDTH as f32 / HEIGHT as f32,
        0.5,
        20_000.0,
    ) * look_at_mat4(Vec3::ZERO, target - eye, Vec3::Y);
    let terrain_frame = TerrainFrame::new(
        &terrain,
        [f64::from(eye.x), f64::from(eye.y), f64::from(eye.z)],
        view_proj,
        LodCamera::new(eye),
    )
    .without_textures()
    .with_max_lod(0)
    .with_max_chunks(256);

    let prepared = PreparedFrame::default();
    let view = view();

    renderer
        .render_with_terrain_hdr(&prepared, &view, &terrain_frame, settings(0.0))
        .expect("flat terrain without AO");
    let reference = renderer
        .read_offscreen_rgba()
        .expect("reference readback")
        .2;

    renderer
        .render_with_terrain_hdr(&prepared, &view, &terrain_frame, settings(1.0))
        .expect("flat terrain with AO");
    let shaded = renderer.read_offscreen_rgba().expect("AO readback").2;

    let (changed, mean) = central_difference(&reference, &shaded);
    let region = (WIDTH * 8 / 10) as usize * (HEIGHT / 2) as usize;
    println!("flat-terrain SSAO: changed {changed}/{region}, mean abs diff {mean:.3}");
    assert!(
        changed < region / 50,
        "flat terrain must not be self-occluded: {changed}/{region} pixels changed"
    );
    assert!(
        mean < 1.0,
        "flat terrain AO must be near zero, mean diff {mean:.3}"
    );

    // The depth-scaled bias must not disable AO on ordinary close geometry.
    // A cube at the same camera distance remains a separate probe; here we only
    // assert that the flat frame is clean.
}
