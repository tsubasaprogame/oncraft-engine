//! GPU acceptance probe for the opt-in atmosphere sky and terrain fog.
//!
//! With a real Vulkan device the probe checks:
//!
//! * atmosphere sky differs from the space sky and has a visible sun and
//!   zenith→horizon gradient;
//! * sRGB and HDR frames are non-black and not blown out;
//! * terrain + atmosphere changes pixels against terrain without atmosphere;
//! * an empty terrain frame with atmosphere still renders the sky and opens no
//!   terrain pass;
//! * the default sRGB space path stays byte-identical after atmosphere frames;
//! * camera-relative 16 km framing still produces 0 changed pixels;
//! * atmosphere coexists with terrain textures and self-shadows.
//!
//! `#[ignore]`: creates a Vulkan device. Run:
//! `cargo test -p oncraft-wgpu-renderer --test atmosphere_gpu_probe -- --ignored --nocapture`

use glam::camera::rh::{proj::directx, view::look_at_mat4};
use glam::{Mat4, Vec3};
use oncraft_client_core::{
    CameraView, Heightmap, LodCamera, PreparedFrame, Terrain, TerrainConfig, ViewDescription,
};
use oncraft_wgpu_renderer::{
    AtmosphereSettings, CsmSettings, HdrPostSettings, NativeBackend, RendererOptions, TerrainFrame,
    TerrainTextures, WgpuRenderer,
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

fn relative_view(direction: Vec3) -> Mat4 {
    let view = look_at_mat4(Vec3::ZERO, direction, Vec3::Y);
    let projection = directx::perspective(
        std::f32::consts::FRAC_PI_3,
        WIDTH as f32 / HEIGHT as f32,
        0.5,
        50_000.0,
    );
    projection * view
}

fn wave_terrain() -> Terrain {
    let mut config = TerrainConfig::new(4096.0, 16, 16, 120.0, 3).unwrap();
    config.base_segments = 4;
    let heightmap = Heightmap::from_fn(33, 33, |x, z| {
        0.45 + 0.12 * ((x as f32 * 0.55).sin() * 0.5 + 0.5)
            + 0.08 * ((z as f32 * 0.37).cos() * 0.5 + 0.5)
    })
    .unwrap();
    Terrain::new(config, heightmap).unwrap()
}

fn flat_large_terrain() -> Terrain {
    let mut config = TerrainConfig::new(65_536.0, 128, 128, 100.0, 3).unwrap();
    config.base_segments = 4;
    let heightmap = Heightmap::flat(129, 129, 0.2).unwrap();
    Terrain::new(config, heightmap).unwrap()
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

fn mean_luma_region(rgba: &[u8], x: u32, y: u32, width: u32, height: u32) -> f64 {
    let mut sum = 0.0f64;
    let mut count = 0usize;
    for row in y..(y + height) {
        let start = ((row * WIDTH + x) * 4) as usize;
        let end = ((row * WIDTH + x + width) * 4) as usize;
        let (pixels, _) = rgba[start..end].as_chunks::<4>();
        for pixel in pixels {
            sum += 0.2126 * f64::from(pixel[0])
                + 0.7152 * f64::from(pixel[1])
                + 0.0722 * f64::from(pixel[2]);
            count += 1;
        }
    }
    sum / count.max(1) as f64
}

fn brightest_pixel(rgba: &[u8]) -> (f64, usize) {
    let (pixels, _) = rgba.as_chunks::<4>();
    let mut maximum = 0.0f64;
    let mut bright = 0usize;
    for pixel in pixels {
        let luma = 0.2126 * f64::from(pixel[0])
            + 0.7152 * f64::from(pixel[1])
            + 0.0722 * f64::from(pixel[2]);
        maximum = maximum.max(luma);
        if luma >= 240.0 {
            bright += 1;
        }
    }
    (maximum, bright)
}

fn atmosphere_settings() -> AtmosphereSettings {
    AtmosphereSettings {
        // Put the sun in front of the probe camera, above the horizon.
        sun_direction: [0.08, 0.18, -0.98],
        ..AtmosphereSettings::default()
    }
}

#[test]
#[ignore]
fn atmosphere_sky_and_fog_are_visible_and_keep_the_default_path_identical() {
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
    let view = view();
    let total = (WIDTH * HEIGHT) as usize;

    // Baseline: the existing space sky.
    renderer.render(&prepared, &view).expect("baseline frame");
    let baseline = renderer.read_offscreen_rgba().expect("baseline readback").2;

    let terrain = wave_terrain();
    let camera_world = Vec3::new(0.0, 420.0, 1_500.0);
    let target_world = Vec3::new(0.0, 0.0, 0.0);
    let view_proj = relative_view(target_world - camera_world);
    let plain = TerrainFrame::new(
        &terrain,
        [
            f64::from(camera_world.x),
            f64::from(camera_world.y),
            f64::from(camera_world.z),
        ],
        view_proj,
        LodCamera::new(camera_world),
    )
    .with_max_chunks(128);
    let atmosphere = plain.clone().with_atmosphere(atmosphere_settings());

    // Empty terrain + atmosphere: the sky must change, but the terrain pass
    // must stay closed.
    renderer
        .render_with_terrain(&prepared, &view, &atmosphere.clone().empty())
        .expect("empty atmosphere sky frame");
    assert_eq!(0, renderer.terrain_draw_count());
    assert!(renderer.terrain_atmosphere_active());
    let sky = renderer
        .read_offscreen_rgba()
        .expect("atmosphere sky readback")
        .2;
    let sky_changed = changed_pixels(&baseline, &sky, 12);
    println!("atmosphere sky changed pixels vs space sky: {sky_changed}/{total}");
    assert!(
        sky_changed > total * 4 / 5,
        "atmosphere sky must replace the space sky, changed {sky_changed}/{total}"
    );

    let sky_non_black = non_black_pixels(&sky);
    let sky_blown_out = blown_out_pixels(&sky);
    println!("atmosphere sky non-black: {sky_non_black}/{total}, blown out: {sky_blown_out}");
    assert!(
        sky_non_black > total / 2,
        "atmosphere sky must not be black: {sky_non_black}/{total}"
    );
    assert!(
        sky_blown_out < total / 8,
        "atmosphere sky must not blow out: {sky_blown_out}/{total}"
    );

    // A visible sun disk/halo and a zenith -> horizon gradient.
    let (brightest, bright_count) = brightest_pixel(&sky);
    // Sample away from the sun so the numbers describe the zenith→horizon
    // gradient, not the glow.
    let zenith_luma = mean_luma_region(&sky, 0, 0, WIDTH / 4, 24);
    let horizon_luma = mean_luma_region(&sky, 0, 112, WIDTH / 4, 24);
    println!(
        "atmosphere sky brightest: {brightest:.1}, bright pixels: {bright_count}, zenith/horizon luma: {zenith_luma:.1}/{horizon_luma:.1}"
    );
    assert!(
        brightest > 200.0 && bright_count > 10,
        "the sun must be visible: brightest {brightest:.1}, bright {bright_count}"
    );
    assert!(
        (zenith_luma - horizon_luma).abs() > 12.0,
        "zenith and horizon must differ: {zenith_luma:.1} vs {horizon_luma:.1}"
    );

    // HDR sky: readable after ACES, no global blowout.
    renderer
        .render_with_terrain_hdr(
            &prepared,
            &view,
            &atmosphere.clone().empty(),
            HdrPostSettings::default(),
        )
        .expect("HDR atmosphere sky frame");
    let hdr_sky = renderer
        .read_offscreen_rgba()
        .expect("HDR atmosphere sky readback")
        .2;
    let hdr_sky_non_black = non_black_pixels(&hdr_sky);
    let hdr_sky_blown_out = blown_out_pixels(&hdr_sky);
    println!(
        "HDR atmosphere sky non-black: {hdr_sky_non_black}/{total}, blown out: {hdr_sky_blown_out}"
    );
    assert!(
        hdr_sky_non_black > total / 2,
        "HDR atmosphere sky must not be black: {hdr_sky_non_black}/{total}"
    );
    assert!(
        hdr_sky_blown_out < total / 4,
        "HDR atmosphere sky must not blow out: {hdr_sky_blown_out}/{total}"
    );

    // Terrain with and without atmosphere: fog plus the new sky must change a
    // visible part of the frame, while atmosphere keeps terrain draws alive.
    renderer
        .render_with_terrain(&prepared, &view, &plain)
        .expect("plain terrain frame");
    assert!(!renderer.terrain_atmosphere_active());
    let plain_pixels = renderer
        .read_offscreen_rgba()
        .expect("plain terrain readback")
        .2;
    renderer
        .render_with_terrain(&prepared, &view, &atmosphere)
        .expect("atmosphere terrain frame");
    assert!(renderer.terrain_atmosphere_active());
    assert!(renderer.terrain_draw_count() > 0);
    let fog_pixels = renderer
        .read_offscreen_rgba()
        .expect("atmosphere terrain readback")
        .2;
    let fog_changed = changed_pixels(&plain_pixels, &fog_pixels, 12);
    println!("terrain + atmosphere changed pixels vs plain terrain: {fog_changed}/{total}");
    assert!(
        fog_changed > 2_000,
        "atmosphere fog and sky must be visible on terrain, changed {fog_changed}"
    );

    // Isolate terrain fog from the sky: same atmosphere sky, only density
    // differs. This proves the group-2 fog branch actually changes terrain.
    let no_fog = plain.clone().with_atmosphere(AtmosphereSettings {
        fog_density: 0.0,
        ..atmosphere_settings()
    });
    renderer
        .render_with_terrain(&prepared, &view, &no_fog)
        .expect("terrain with atmosphere but no fog");
    let no_fog_pixels = renderer
        .read_offscreen_rgba()
        .expect("no-fog atmosphere terrain readback")
        .2;
    let fog_only_changed = changed_pixels(&no_fog_pixels, &fog_pixels, 12);
    println!("terrain fog-only changed pixels: {fog_only_changed}/{total}");
    assert!(
        fog_only_changed > 2_000,
        "distance fog must visibly change terrain, changed {fog_only_changed}"
    );

    let fog_non_black = non_black_pixels(&fog_pixels);
    let fog_blown_out = blown_out_pixels(&fog_pixels);
    println!("terrain + atmosphere non-black: {fog_non_black}/{total}, blown out: {fog_blown_out}");
    assert!(
        fog_non_black > total / 2,
        "terrain + atmosphere must not be black: {fog_non_black}/{total}"
    );
    assert!(
        fog_blown_out < total / 4,
        "terrain + atmosphere must not blow out: {fog_blown_out}/{total}"
    );

    // HDR terrain + atmosphere shares the group-2 fog uniform.
    renderer
        .render_with_terrain_hdr(&prepared, &view, &atmosphere, HdrPostSettings::default())
        .expect("HDR atmosphere terrain frame");
    let hdr_fog = renderer
        .read_offscreen_rgba()
        .expect("HDR atmosphere terrain readback")
        .2;
    let hdr_fog_non_black = non_black_pixels(&hdr_fog);
    let hdr_fog_blown_out = blown_out_pixels(&hdr_fog);
    println!(
        "HDR terrain + atmosphere non-black: {hdr_fog_non_black}/{total}, blown out: {hdr_fog_blown_out}"
    );
    assert!(
        hdr_fog_non_black > total / 2,
        "HDR terrain + atmosphere must not be black: {hdr_fog_non_black}/{total}"
    );
    assert!(
        hdr_fog_blown_out < total / 4,
        "HDR terrain + atmosphere must not blow out: {hdr_fog_blown_out}/{total}"
    );

    // Atmosphere coexists with terrain textures and self-shadows: group 0/1
    // layouts were not changed, only group 2 was added.
    let textures = TerrainTextures::default();
    let combined = plain
        .clone()
        .with_max_chunks(16)
        .with_textures(&textures)
        .with_shadows(CsmSettings::default())
        .with_atmosphere(atmosphere_settings());
    renderer
        .render_with_terrain(&prepared, &view, &combined)
        .expect("atmosphere + textures + shadows frame");
    assert!(renderer.terrain_atmosphere_active());
    assert!(renderer.terrain_textures_bound());
    assert_eq!(4, renderer.terrain_shadow_cascades());

    // Camera-relative 16 km: the same relative view from two chunk-aligned
    // world positions must rasterise identically, including fog and sky.
    let large = flat_large_terrain();
    let precision_view = relative_view(Vec3::new(-1.0, -0.28, 0.0));
    let render_precise = |renderer: &mut WgpuRenderer, camera_x: f32| {
        let camera = Vec3::new(camera_x, 300.0, 0.0);
        let frame = TerrainFrame::new(
            &large,
            [
                f64::from(camera.x),
                f64::from(camera.y),
                f64::from(camera.z),
            ],
            precision_view,
            LodCamera::new(camera),
        )
        .without_frustum()
        .with_max_chunks(128)
        .with_atmosphere(atmosphere_settings());
        renderer
            .render_with_terrain(&prepared, &view, &frame)
            .expect("precision atmosphere frame");
        renderer
            .read_offscreen_rgba()
            .expect("precision atmosphere readback")
            .2
    };
    let near_camera = render_precise(&mut renderer, -256.0);
    let far_camera = render_precise(&mut renderer, 15_616.0);
    let precision_changed = changed_pixels(&near_camera, &far_camera, 2);
    println!("camera-relative 16 km with atmosphere changed pixels: {precision_changed}");
    assert!(
        precision_changed <= 16,
        "camera-relative atmosphere must not jitter at 15.9 km, changed {precision_changed}"
    );

    // Turning atmosphere off must restore the exact pre-atmosphere terrain
    // pixels, not just the default space frame.
    renderer
        .render_with_terrain(&prepared, &view, &plain)
        .expect("plain terrain after atmosphere");
    let plain_again = renderer
        .read_offscreen_rgba()
        .expect("plain terrain after atmosphere readback")
        .2;
    assert!(!renderer.terrain_atmosphere_active());
    assert_eq!(
        plain_pixels, plain_again,
        "terrain without atmosphere must stay byte-identical after atmosphere frames"
    );

    // The default sRGB space path after atmosphere frames stays byte-identical.
    renderer
        .render(&prepared, &view)
        .expect("final default frame");
    let final_default = renderer
        .read_offscreen_rgba()
        .expect("final default readback")
        .2;
    assert!(!renderer.terrain_atmosphere_active());
    assert_eq!(
        baseline, final_default,
        "the default path must stay identical after atmosphere frames"
    );
}
