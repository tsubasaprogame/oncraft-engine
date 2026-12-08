//! Headless acceptance scenes for the four target games.
//!
//! Four deterministic scenes are built from the public `oncraft-client-core`
//! and `oncraft-wgpu-renderer` APIs only:
//!
//! * **Crysis** — 16 km terrain with albedo/normal maps, CSM self-shadows,
//!   atmosphere + distance fog, PBR + IBL, dense vegetation and water from a
//!   low scenic camera.
//! * **FlatOut 2** — flat track-like strip with eight PBR cube/sphere cars and
//!   HDR post.
//! * **Morrowind** — rolling 16 km terrain with fog/atmosphere, PBR props and
//!   vegetation at the longest camera distance.
//! * **Battlefield** — large terrain with 72 PBR draws, vegetation and water,
//!   the camera looking across the map.
//!
//! Each scene renders a few HDR frames with default post, prints CPU/GPU
//! timings and pass counters, saves 1280×720 PNGs to
//! `render-client-rs/target/acceptance/<scene>.png`, and asserts the frame is
//! readable. After every scene the default sRGB space path must be
//! byte-identical to the first frame, so none of the opt-in passes leak into
//! the default renderer.
//!
//! `#[ignore]`: creates a Vulkan device. Run:
//! `RUST_MIN_STACK=33554432 cargo test -p oncraft-wgpu-renderer --test acceptance_scenes -- --ignored --nocapture --test-threads=1`

use std::io::BufWriter;
use std::path::PathBuf;

use glam::camera::rh::{proj::directx, view::look_at_mat4};
use glam::{Mat4, Quat, Vec3};
use oncraft_client_core::{
    CameraFrame, CameraView, Heightmap, LodCamera, PreparedFrame, Terrain, TerrainConfig,
    ViewDescription, CAMERA_FAR, CAMERA_FOV_Y, CAMERA_NEAR,
};
use oncraft_wgpu_renderer::{
    AtmosphereSettings, CsmSettings, DirectionalLight, HdrPostSettings, Ibl, IblSettings, Material,
    NativeBackend, PbrDraw, PbrFrame, RendererOptions, TerrainFrame, TerrainMaterial,
    TerrainNormalMaps, TerrainShadowCamera, TerrainTextures, VegetationSettings, WaterSettings,
    WgpuRenderer,
};

const WIDTH: u32 = 1280;
const HEIGHT: u32 = 720;
const TOTAL_PIXELS: usize = (WIDTH as usize) * (HEIGHT as usize);

fn output_path(scene: &str) -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../target/acceptance")
        .join(format!("{scene}.png"))
}

fn space_view() -> ViewDescription {
    let camera = CameraView {
        view_width: WIDTH as f32,
        view_height: HEIGHT as f32,
        ..CameraView::default()
    };
    let mut view = ViewDescription::new(camera, WIDTH, HEIGHT);
    view.elapsed_seconds = 1.0;
    view
}

/// A space camera at `distance` world units, looking at the map origin. It is
/// the only public camera that also drives the PBR pass, so mixed PBR + terrain
/// scenes reuse its view-projection for both passes.
fn scene_camera(distance: f32) -> CameraView {
    CameraView {
        zoom: oncraft_client_core::BASE_CAMERA_DISTANCE / distance,
        yaw: 0.0,
        view_width: WIDTH as f32,
        view_height: HEIGHT as f32,
        ..CameraView::default()
    }
}

/// Camera-relative view for a terrain-only scene: the eye is at the origin and
/// only the direction differs, matching the terrain shader convention.
fn relative_view(direction: Vec3, near: f32, far: f32) -> Mat4 {
    let view = look_at_mat4(Vec3::ZERO, direction, Vec3::Y);
    let projection = directx::perspective(
        std::f32::consts::FRAC_PI_3,
        WIDTH as f32 / HEIGHT as f32,
        near,
        far,
    );
    projection * view
}

/// Mixed PBR + terrain scenes use one camera-relative [`CameraFrame`] for the
/// space view, props, terrain, vegetation, shadows and post. The eye matches
/// the old `scene_camera(distance)` orbit position, but PBR models must be
/// converted with `CameraFrame::render_model` because the matrix is relative.
fn scene_frame(distance: f32) -> CameraFrame {
    let eye = Vec3::new(0.0, 0.7 * distance, distance);
    CameraFrame::from_look_at(
        eye,
        Vec3::ZERO,
        CAMERA_FOV_Y,
        CAMERA_NEAR,
        CAMERA_FAR,
        WIDTH as f32,
        HEIGHT as f32,
    )
    .expect("valid acceptance camera frame")
}

/// The `ViewDescription` for a mixed scene: the legacy `CameraView` still
/// drives the HUD/space overlay, while `custom_frame` drives every 3D pass.
fn scene_frame_view(distance: f32, frame: CameraFrame, elapsed_seconds: f32) -> ViewDescription {
    let mut view =
        ViewDescription::new(scene_camera(distance), WIDTH, HEIGHT).with_camera_frame(frame);
    view.elapsed_seconds = elapsed_seconds;
    view
}

/// Convert world-space props into the frame's camera-relative space. This is
/// the public contract for mixed scenes; without it a custom-frame PBR draw
/// would be placed relative to the origin and miss the terrain.
fn relative_draws(frame: &CameraFrame, draws: Vec<PbrDraw>) -> Vec<PbrDraw> {
    draws
        .into_iter()
        .map(|mut draw| {
            draw.model = frame.render_model(draw.model);
            draw
        })
        .collect()
}

fn light() -> DirectionalLight {
    DirectionalLight {
        direction: [0.52, 0.62, 0.36],
        color: [1.0, 0.95, 0.86],
        intensity: 3.1,
        ambient: [0.025, 0.03, 0.04],
    }
}

fn atmosphere() -> AtmosphereSettings {
    AtmosphereSettings {
        sun_direction: [0.52, 0.62, 0.36],
        sun_color: [1.0, 0.94, 0.84],
        sun_intensity: 3.4,
        zenith_color: [0.08, 0.20, 0.52],
        horizon_color: [0.58, 0.70, 0.88],
        ground_color: [0.09, 0.10, 0.08],
        fog_color: [0.56, 0.66, 0.80],
        fog_density: 0.00006,
        fog_height_falloff: 0.00022,
        sun_disk_size: 1.6,
        sky_intensity: 1.0,
    }
}

fn bluish_atmosphere() -> AtmosphereSettings {
    AtmosphereSettings {
        fog_density: 0.00010,
        fog_color: [0.62, 0.70, 0.80],
        horizon_color: [0.64, 0.73, 0.85],
        ..atmosphere()
    }
}

fn ibl_settings() -> IblSettings {
    IblSettings {
        enabled: true,
        sky_color: [0.08, 0.20, 0.52],
        horizon_color: [0.56, 0.68, 0.86],
        ground_color: [0.09, 0.08, 0.05],
        sun_color: [1.0, 0.90, 0.72],
        sun_direction: [0.52, 0.62, 0.36],
        sun_intensity: 10.0,
        intensity: 0.85,
        cubemap_size: 16,
    }
}

fn terrain_material() -> TerrainMaterial {
    TerrainMaterial::new(
        [0.36, 0.31, 0.21],
        [0.10, 0.17, 0.05],
        [0.17, 0.16, 0.14],
        [0.62, 0.66, 0.70],
    )
}

fn grass_settings() -> VegetationSettings {
    VegetationSettings {
        enabled: true,
        tufts_per_chunk: 192,
        max_instances: 65_536,
        min_height: 0.9,
        max_height: 2.2,
        min_width: 0.8,
        max_width: 1.8,
        min_distance: 0.0,
        max_distance: 1_500.0,
        near_radius: 220.0,
        near_density: 2.2,
        far_density: 0.002,
        density_falloff: 110.0,
        far_scale: 0.6,
        alpha_cutoff: 0.35,
        wind_strength: 0.35,
        color_variation: 0.25,
        fog_density: 0.00006,
        fog_height_falloff: 0.00022,
        base_color: [0.02, 0.05, 0.01],
        tip_color: [0.09, 0.20, 0.04],
        ..VegetationSettings::default()
    }
}

fn water_settings(level: f32, radius: f32, grid_quads: u32) -> WaterSettings {
    WaterSettings {
        enabled: true,
        water_level: level,
        radius,
        grid_quads,
        deep_color: [0.003, 0.015, 0.032],
        shallow_color: [0.015, 0.085, 0.130],
        opacity: 0.93,
        wave_amplitude: 1.2,
        wave_frequency: 0.06,
        wave_speed: 1.1,
        fresnel_strength: 0.5,
        sun_specular: 1.2,
        fog_density: 0.00006,
        fog_height_falloff: 0.00022,
        ..WaterSettings::default()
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

fn save_png(path: &PathBuf, width: u32, height: u32, rgba: &[u8]) {
    if let Some(parent) = path.parent() {
        std::fs::create_dir_all(parent).expect("create acceptance directory");
    }
    let file = std::fs::File::create(path).expect("create acceptance png");
    let mut encoder = png::Encoder::new(BufWriter::new(file), width, height);
    encoder.set_color(png::ColorType::Rgba);
    encoder.set_depth(png::BitDepth::Eight);
    let mut writer = encoder.write_header().expect("png header");
    writer.write_image_data(rgba).expect("png image data");
}

fn report_frame(scene: &str, frame: usize, timings: &oncraft_client_core::FrameTimings) {
    match timings.gpu_total_ms {
        Some(total) => {
            let passes = timings
                .gpu_pass_ms
                .iter()
                .map(|(name, ms)| format!("{name} {ms:.2}"))
                .collect::<Vec<_>>()
                .join(", ");
            println!(
                "[{scene}] frame {frame}: cpu submit {:.2} ms, gpu total {total:.2} ms ({passes})",
                timings.cpu_submit_ms
            );
        }
        None => println!(
            "[{scene}] frame {frame}: cpu submit {:.2} ms, gpu n/a (timestamps unavailable)",
            timings.cpu_submit_ms
        ),
    }
}

fn assert_readable(scene: &str, rgba: &[u8], baseline: &[u8]) -> (usize, usize, usize) {
    let non_black = non_black_pixels(rgba);
    let blown_out = blown_out_pixels(rgba);
    let changed = changed_pixels(baseline, rgba, 12);
    println!(
        "[{scene}] non-black {non_black}/{TOTAL_PIXELS}, blown out {blown_out}/{TOTAL_PIXELS}, changed vs space {changed}"
    );
    assert!(
        non_black > TOTAL_PIXELS / 3,
        "{scene}: frame must not be black: {non_black}/{TOTAL_PIXELS}"
    );
    assert!(
        blown_out < TOTAL_PIXELS / 10,
        "{scene}: too many blown-out pixels: {blown_out}/{TOTAL_PIXELS}"
    );
    assert!(
        changed > TOTAL_PIXELS / 50,
        "{scene}: scene must differ from the empty space frame: {changed}/{TOTAL_PIXELS}"
    );
    (non_black, blown_out, changed)
}

/// The default sRGB space path must not be affected by any opt-in scene pass.
fn assert_default_path_identical(
    renderer: &mut WgpuRenderer,
    prepared: &PreparedFrame,
    view: &ViewDescription,
    baseline: &[u8],
    scene: &str,
) {
    renderer.render(prepared, view).expect("default frame");
    let (_, _, rgba) = renderer.read_offscreen_rgba().expect("default readback");
    assert_eq!(
        baseline,
        rgba.as_slice(),
        "{scene}: the default sRGB space path changed after the scene"
    );
}

fn ground_height(terrain: &Terrain, x: f32, z: f32) -> f32 {
    terrain.sample_at(x, z).expect("camera above world") * terrain.config().height_scale
}

fn prop_transform(position: Vec3, scale: Vec3, yaw: f32) -> Mat4 {
    Mat4::from_scale_rotation_translation(scale, Quat::from_rotation_y(yaw), position)
}

/// A track-like strip: a dark asphalt slab, lane dashes, side barriers and
/// eight PBR cube/sphere cars. Large enough to stay readable from the 80 m
/// scene camera.
fn car_draws(terrain: &Terrain) -> Vec<PbrDraw> {
    let height_scale = terrain.config().height_scale;
    let ground_at = |x: f32, z: f32| terrain.sample_at(x, z).unwrap_or(0.1) * height_scale;
    let track_ground = ground_at(0.0, -80.0);
    let mut draws = Vec::new();

    draws.push(PbrDraw::cube(
        prop_transform(
            Vec3::new(0.0, track_ground + 0.06, -80.0),
            Vec3::new(24.0, 0.12, 420.0),
            0.0,
        ),
        Material::from_srgb([0.16, 0.16, 0.17, 1.0], 0.0, 0.88, [0.0; 3]),
    ));
    for index in 0..14 {
        let z = 30.0 - index as f32 * 26.0;
        draws.push(PbrDraw::cube(
            prop_transform(
                Vec3::new(0.0, ground_at(0.0, z) + 0.14, z),
                Vec3::new(0.45, 0.02, 4.0),
                0.0,
            ),
            Material::from_srgb([0.85, 0.82, 0.62, 1.0], 0.0, 0.55, [0.0; 3]),
        ));
    }
    for index in 0..10 {
        for side in [-1.0f32, 1.0] {
            let z = 20.0 - index as f32 * 34.0;
            draws.push(PbrDraw::cube(
                prop_transform(
                    Vec3::new(side * 12.6, ground_at(0.0, z) + 0.7, z),
                    Vec3::new(0.6, 1.4, 7.0),
                    0.0,
                ),
                Material::from_srgb([0.72, 0.72, 0.74, 1.0], 0.0, 0.55, [0.0; 3]),
            ));
        }
    }

    let colors: [[f32; 4]; 8] = [
        [0.85, 0.08, 0.06, 1.0],
        [0.95, 0.50, 0.06, 1.0],
        [0.08, 0.26, 0.82, 1.0],
        [0.90, 0.90, 0.92, 1.0],
        [0.12, 0.62, 0.26, 1.0],
        [0.58, 0.08, 0.68, 1.0],
        [0.06, 0.64, 0.70, 1.0],
        [0.92, 0.74, 0.08, 1.0],
    ];
    for (index, color) in colors.into_iter().enumerate() {
        let x = if index % 2 == 0 { -7.5 } else { 7.5 };
        let z = -18.0 - (index as f32 / 2.0) * 54.0;
        let ground = ground_at(x, z);
        let material = Material::from_srgb(color, 0.55, 0.28, [0.0; 3]);
        let position = Vec3::new(x, ground + 1.02, z);
        if index % 3 == 2 {
            draws.push(PbrDraw::sphere(
                prop_transform(position, Vec3::splat(1.7), 0.0),
                material,
            ));
        } else {
            draws.push(PbrDraw::cube(
                prop_transform(position, Vec3::new(3.0, 1.8, 6.2), 0.02 * index as f32),
                material,
            ));
        }
    }
    draws
}

fn ruin_draws(terrain: &Terrain) -> Vec<PbrDraw> {
    let height_scale = terrain.config().height_scale;
    let mut draws = Vec::new();
    for index in 0..16 {
        let column = (index % 4) as f32;
        let row = (index / 4) as f32;
        let x = (column - 1.5) * 58.0 + (index as f32 * 1.7).sin() * 12.0;
        let z = -60.0 - row * 96.0 - (index as f32 * 0.9).cos() * 14.0;
        let y = terrain.sample_at(x, z).unwrap_or(0.4) * height_scale;
        let stone = if index % 2 == 0 {
            Material::from_srgb([0.62, 0.58, 0.48, 1.0], 0.0, 0.82, [0.0; 3])
        } else {
            Material::from_srgb([0.45, 0.36, 0.24, 1.0], 0.0, 0.70, [0.0; 3])
        };
        if index % 4 == 3 {
            draws.push(PbrDraw::sphere(
                prop_transform(Vec3::new(x, y + 7.0, z), Vec3::splat(7.0), 0.0),
                Material::from_srgb([0.34, 0.46, 0.22, 1.0], 0.0, 0.65, [0.0; 3]),
            ));
        } else {
            let height = 8.0 + (index as f32 * 0.7).cos().abs() * 12.0;
            draws.push(PbrDraw::cube(
                prop_transform(
                    Vec3::new(x, y + height * 0.5, z),
                    Vec3::new(6.5, height, 6.5),
                    0.3 * index as f32,
                ),
                stone,
            ));
        }
    }
    draws
}

fn battlefield_draws(terrain: &Terrain) -> Vec<PbrDraw> {
    let height_scale = terrain.config().height_scale;
    let mut draws = Vec::with_capacity(72);
    for index in 0..72 {
        let column = (index % 12) as f32;
        let row = (index / 12) as f32;
        let x = (column - 5.5) * 56.0 + (index as f32 * 2.3).sin() * 12.0;
        let z = 40.0 - row * 44.0 - (index as f32 * 1.1).cos() * 8.0;
        let y = terrain.sample_at(x, z).unwrap_or(0.3) * height_scale;
        let base = if index % 3 == 0 {
            [0.35, 0.38, 0.30, 1.0]
        } else if index % 3 == 1 {
            [0.26, 0.30, 0.22, 1.0]
        } else {
            [0.55, 0.42, 0.24, 1.0]
        };
        let material =
            Material::from_srgb(base, if index % 5 == 0 { 0.6 } else { 0.1 }, 0.55, [0.0; 3]);
        let tall = 3.5 + (index as f32 * 0.37).sin().abs() * 9.0;
        if index % 4 == 0 {
            draws.push(PbrDraw::sphere(
                prop_transform(Vec3::new(x, y + 3.2, z), Vec3::splat(3.2), 0.0),
                material,
            ));
        } else {
            draws.push(PbrDraw::cube(
                prop_transform(
                    Vec3::new(x, y + tall * 0.5, z),
                    Vec3::new(5.5, tall, 7.0),
                    0.2 * index as f32,
                ),
                material,
            ));
        }
    }
    draws
}

/// 16 km terrain with a lake in front of the camera and a mountain range on the
/// far shore. The heightmap is normalized `0..1`; `height_scale` is 480 m.
fn crysis_heightmap() -> Heightmap {
    Heightmap::from_fn(257, 257, |x, z| {
        let u = x as f32 / 256.0;
        let v = z as f32 / 256.0;
        let ridge = 0.5 + 0.5 * ((u * 13.0).sin() * (v * 11.0).cos());
        let detail = 0.5 + 0.5 * ((u * 41.0 + v * 27.0).sin() * (v * 23.0).cos());
        let beach = smoothstep(0.530, 0.580, v);
        let midland = 1.0 - smoothstep(0.430, 0.470, v);
        let mountain = 1.0 - smoothstep(0.300, 0.380, v);
        let far_ridge = 0.5 + 0.5 * ((u * 7.0 + 0.4).sin() * (v * 5.0).cos());
        let near = 0.02 + beach * (0.10 + 0.12 * ridge + 0.03 * detail);
        let middle = midland * (0.10 + 0.06 * ridge);
        let far = mountain * (0.42 + 0.48 * far_ridge);
        (near + middle + far).clamp(0.015, 1.0)
    })
    .expect("crysis heightmap")
}

fn crysis_terrain() -> Terrain {
    let mut config = TerrainConfig::new(16_384.0, 32, 32, 480.0, 4).expect("crysis terrain config");
    config.base_segments = 4;
    Terrain::new(config, crysis_heightmap()).expect("crysis terrain")
}

fn flatout_terrain() -> Terrain {
    let mut config = TerrainConfig::new(4_096.0, 32, 32, 6.0, 3).expect("flatout terrain config");
    config.base_segments = 4;
    let heightmap = Heightmap::from_fn(65, 65, |x, z| {
        let u = x as f32 / 64.0;
        let v = z as f32 / 64.0;
        0.48 + 0.03 * (u * 18.0).sin() + 0.02 * (v * 14.0).cos()
    })
    .expect("flatout heightmap");
    Terrain::new(config, heightmap).expect("flatout terrain")
}

fn morrowind_heightmap() -> Heightmap {
    Heightmap::from_fn(257, 257, |x, z| {
        let u = x as f32 / 256.0;
        let v = z as f32 / 256.0;
        let ridge = 0.5 + 0.5 * ((u * 9.0 + v * 4.0).sin() * (v * 7.0).cos());
        let detail = 0.5 + 0.5 * (u * 31.0 + v * 23.0).sin();
        (0.24 + 0.34 * ridge + 0.10 * detail).clamp(0.02, 1.0)
    })
    .expect("morrowind heightmap")
}

fn morrowind_terrain() -> Terrain {
    let mut config = TerrainConfig::new(16_384.0, 64, 64, 120.0, 4).expect("morrowind config");
    config.base_segments = 4;
    Terrain::new(config, morrowind_heightmap()).expect("morrowind terrain")
}

fn battlefield_heightmap() -> Heightmap {
    Heightmap::from_fn(257, 257, |x, z| {
        let u = x as f32 / 256.0;
        let v = z as f32 / 256.0;
        let ridge = 0.5 + 0.5 * ((u * 11.0).sin() * (v * 8.0).cos());
        let detail = 0.5 + 0.5 * (u * 37.0 + v * 29.0).sin();
        // Land near the camera, a shallow sea beyond the shoreline; the ramps
        // stay below the sightline so the water surface is actually visible.
        let land = smoothstep(0.455, 0.490, v);
        (0.02 + land * (0.22 + 0.10 * ridge + 0.04 * detail)).clamp(0.015, 1.0)
    })
    .expect("battlefield heightmap")
}

fn battlefield_terrain() -> Terrain {
    let mut config = TerrainConfig::new(16_384.0, 64, 64, 100.0, 4).expect("battlefield config");
    config.base_segments = 4;
    Terrain::new(config, battlefield_heightmap()).expect("battlefield terrain")
}

fn smoothstep(edge0: f32, edge1: f32, value: f32) -> f32 {
    let t = ((value - edge0) / (edge1 - edge0)).clamp(0.0, 1.0);
    t * t * (3.0 - 2.0 * t)
}

#[test]
#[ignore]
fn four_game_acceptance_scenes_render_and_keep_the_default_path() {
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
    let baseline_view = space_view();
    renderer
        .render(&prepared, &baseline_view)
        .expect("baseline frame");
    let baseline = renderer.read_offscreen_rgba().expect("baseline readback").2;

    let textures = TerrainTextures::default();
    let normal_maps = TerrainNormalMaps::default();
    let ibl = Ibl::generate(ibl_settings());
    let light = light();

    // ---------------------------------------------------------------- Crysis
    renderer.clear_terrain_cache();
    let crysis = crysis_terrain();
    let camera_z = 1_200.0;
    let ground = ground_height(&crysis, 0.0, camera_z);
    let camera = Vec3::new(0.0, ground + 20.0, camera_z);
    let target = Vec3::new(0.0, ground + 10.0, 0.0);
    let crysis_view_proj = relative_view(target - camera, 0.5, 50_000.0);
    let crysis_frame = TerrainFrame::new(
        &crysis,
        [
            f64::from(camera.x),
            f64::from(camera.y),
            f64::from(camera.z),
        ],
        crysis_view_proj,
        LodCamera::new(camera),
    )
    .with_max_chunks(1_024)
    .with_material(terrain_material())
    .with_textures(&textures)
    .with_normal_maps(&normal_maps)
    .with_light(light)
    .with_shadows(CsmSettings::default())
    .with_shadow_camera(TerrainShadowCamera {
        far: 4_000.0,
        ..TerrainShadowCamera::from_view_proj(crysis_view_proj)
    })
    .with_atmosphere(atmosphere())
    .with_pbr_lighting(true)
    .with_ibl(ibl.clone())
    .with_vegetation(grass_settings())
    .with_water(water_settings(24.0, 6_000.0, 64));

    let mut crysis_pixels = Vec::new();
    for frame in 0..3 {
        let mut view = space_view();
        view.elapsed_seconds = 2.0 + frame as f32 * 0.5;
        let timings = renderer
            .render_with_terrain_hdr(&prepared, &view, &crysis_frame, HdrPostSettings::default())
            .expect("crysis HDR frame");
        report_frame("crysis", frame, &timings);
        crysis_pixels = renderer.read_offscreen_rgba().expect("crysis readback").2;
    }
    println!(
        "[crysis] counts: terrain draws {}, vegetation {}, water verts {}, water quads {}, shadow cascades {}, textures {}, normals {}, ibl {}, atmosphere {}",
        renderer.terrain_draw_count(),
        renderer.terrain_vegetation_instances(),
        renderer.terrain_water_vertices(),
        renderer.terrain_water_grid_quads(),
        renderer.terrain_shadow_cascades(),
        renderer.terrain_textures_bound(),
        renderer.terrain_normal_maps_bound(),
        renderer.terrain_ibl_active(),
        renderer.terrain_atmosphere_active(),
    );
    assert!(
        renderer.terrain_draw_count() > 0,
        "crysis: no terrain draws"
    );
    assert!(
        renderer.terrain_vegetation_instances() > 1_000,
        "crysis: vegetation is not dense"
    );
    assert!(renderer.terrain_water_active(), "crysis: water missing");
    assert!(
        renderer.terrain_water_vertices() > 0,
        "crysis: water mesh empty"
    );
    assert_eq!(
        4,
        renderer.terrain_shadow_cascades(),
        "crysis: CSM self-shadows missing"
    );
    assert!(
        renderer.terrain_shadow_map_allocated(),
        "crysis: shadow map was not allocated"
    );
    assert!(
        renderer.terrain_textures_bound(),
        "crysis: terrain albedo layers missing"
    );
    assert!(
        renderer.terrain_normal_maps_bound(),
        "crysis: terrain normal maps missing"
    );
    assert!(renderer.terrain_ibl_active(), "crysis: IBL missing");
    assert!(
        renderer.terrain_atmosphere_active(),
        "crysis: atmosphere missing"
    );
    assert_readable("crysis", &crysis_pixels, &baseline);
    let path = output_path("crysis");
    save_png(&path, WIDTH, HEIGHT, &crysis_pixels);
    println!("[crysis] screenshot -> {}", path.display());
    assert_default_path_identical(
        &mut renderer,
        &prepared,
        &baseline_view,
        &baseline,
        "crysis",
    );

    // --------------------------------------------------------------- FlatOut
    renderer.clear_terrain_cache();
    let flatout = flatout_terrain();
    let flatout_frame = scene_frame(80.0);
    let flatout_terrain = TerrainFrame::from_camera_frame(&flatout, &flatout_frame)
        .with_max_chunks(96)
        .with_material(terrain_material())
        .with_textures(&textures)
        .with_normal_maps(&normal_maps)
        .with_light(light)
        .with_shadows(CsmSettings::default())
        .with_atmosphere(bluish_atmosphere())
        .with_pbr_lighting(true)
        .with_ibl(ibl.clone());
    let flatout_cars = relative_draws(&flatout_frame, car_draws(&flatout));
    let flatout_pbr = PbrFrame::with_draws(light, flatout_cars)
        .with_ibl(ibl.clone())
        .with_shadows(true);

    let mut flatout_pixels = Vec::new();
    for frame in 0..3 {
        let view = scene_frame_view(80.0, flatout_frame, 3.0 + frame as f32 * 0.5);
        let timings = renderer
            .render_with_pbr_and_terrain_hdr(
                &prepared,
                &view,
                &flatout_pbr,
                &flatout_terrain,
                HdrPostSettings::default(),
            )
            .expect("flatout HDR frame");
        report_frame("flatout", frame, &timings);
        flatout_pixels = renderer.read_offscreen_rgba().expect("flatout readback").2;
    }
    println!(
        "[flatout] counts: pbr draws {}, terrain draws {}, vegetation {}, shadow cascades {}, shared casters {:?}",
        flatout_pbr.draws.len(),
        renderer.terrain_draw_count(),
        renderer.terrain_vegetation_instances(),
        renderer.terrain_shadow_cascades(),
        renderer.shared_shadow_casters(),
    );
    assert!(
        renderer.terrain_draw_count() > 0,
        "flatout: no terrain draws"
    );
    assert!(
        flatout_pbr.draws.len() >= 8,
        "flatout: expected at least 8 PBR draws"
    );
    assert!(
        renderer.shared_shadow_active(),
        "flatout: mixed scene must use the shared CSM"
    );
    assert_eq!(1, renderer.shared_shadow_map_allocations());
    assert!(
        renderer.shared_shadow_pbr_casters() >= 8,
        "flatout: props must cast into the shared CSM"
    );
    assert!(
        renderer.shared_shadow_terrain_casters() > 0,
        "flatout: terrain must cast into the shared CSM"
    );
    assert_readable("flatout", &flatout_pixels, &baseline);
    let path = output_path("flatout");
    save_png(&path, WIDTH, HEIGHT, &flatout_pixels);
    println!("[flatout] screenshot -> {}", path.display());
    assert_default_path_identical(
        &mut renderer,
        &prepared,
        &baseline_view,
        &baseline,
        "flatout",
    );

    // -------------------------------------------------------------- Morrowind
    renderer.clear_terrain_cache();
    let morrowind = morrowind_terrain();
    let morrowind_camera = scene_frame(250.0);
    let morrowind_frame = TerrainFrame::from_camera_frame(&morrowind, &morrowind_camera)
        .with_max_chunks(192)
        .with_material(terrain_material())
        .with_textures(&textures)
        .with_normal_maps(&normal_maps)
        .with_light(light)
        .with_shadows(CsmSettings::default())
        .with_atmosphere(bluish_atmosphere())
        .with_pbr_lighting(true)
        .with_ibl(ibl.clone())
        .with_vegetation(grass_settings());
    let morrowind_props = PbrFrame::with_draws(
        light,
        relative_draws(&morrowind_camera, ruin_draws(&morrowind)),
    )
    .with_ibl(ibl.clone())
    .with_shadows(true);

    let mut morrowind_pixels = Vec::new();
    for frame in 0..3 {
        let view = scene_frame_view(250.0, morrowind_camera, 4.0 + frame as f32 * 0.5);
        let timings = renderer
            .render_with_pbr_and_terrain_hdr(
                &prepared,
                &view,
                &morrowind_props,
                &morrowind_frame,
                HdrPostSettings::default(),
            )
            .expect("morrowind HDR frame");
        report_frame("morrowind", frame, &timings);
        morrowind_pixels = renderer
            .read_offscreen_rgba()
            .expect("morrowind readback")
            .2;
    }
    println!(
        "[morrowind] counts: pbr draws {}, terrain draws {}, vegetation {}, shadow cascades {}, atmosphere {}, shared casters {:?}",
        morrowind_props.draws.len(),
        renderer.terrain_draw_count(),
        renderer.terrain_vegetation_instances(),
        renderer.terrain_shadow_cascades(),
        renderer.terrain_atmosphere_active(),
        renderer.shared_shadow_casters(),
    );
    assert!(
        renderer.terrain_draw_count() > 0,
        "morrowind: no terrain draws"
    );
    assert_eq!(
        16,
        morrowind_props.draws.len(),
        "morrowind: expected 16 props"
    );
    assert!(
        renderer.terrain_vegetation_instances() > 0,
        "morrowind: vegetation missing"
    );
    assert!(
        renderer.terrain_atmosphere_active(),
        "morrowind: atmosphere missing"
    );
    assert!(renderer.shared_shadow_active(), "morrowind: shared CSM off");
    assert_eq!(1, renderer.shared_shadow_map_allocations());
    assert!(
        renderer.shared_shadow_pbr_casters() > 0 && renderer.shared_shadow_terrain_casters() > 0,
        "morrowind: props and terrain must cast into the shared CSM"
    );
    assert_readable("morrowind", &morrowind_pixels, &baseline);
    let path = output_path("morrowind");
    save_png(&path, WIDTH, HEIGHT, &morrowind_pixels);
    println!("[morrowind] screenshot -> {}", path.display());
    assert_default_path_identical(
        &mut renderer,
        &prepared,
        &baseline_view,
        &baseline,
        "morrowind",
    );

    // ------------------------------------------------------------- Battlefield
    renderer.clear_terrain_cache();
    let battlefield = battlefield_terrain();
    let battlefield_camera = scene_frame(200.0);
    let battlefield_frame = TerrainFrame::from_camera_frame(&battlefield, &battlefield_camera)
        .with_max_chunks(192)
        .with_material(terrain_material())
        .with_textures(&textures)
        .with_normal_maps(&normal_maps)
        .with_light(light)
        .with_shadows(CsmSettings::default())
        .with_atmosphere(bluish_atmosphere())
        .with_pbr_lighting(true)
        .with_ibl(ibl.clone())
        .with_vegetation(grass_settings())
        .with_water(water_settings(10.0, 4_000.0, 64));
    let battlefield_props = PbrFrame::with_draws(
        light,
        relative_draws(&battlefield_camera, battlefield_draws(&battlefield)),
    )
    .with_ibl(ibl.clone())
    .with_shadows(true);

    let mut battlefield_pixels = Vec::new();
    for frame in 0..3 {
        let view = scene_frame_view(200.0, battlefield_camera, 5.0 + frame as f32 * 0.5);
        let timings = renderer
            .render_with_pbr_and_terrain_hdr(
                &prepared,
                &view,
                &battlefield_props,
                &battlefield_frame,
                HdrPostSettings::default(),
            )
            .expect("battlefield HDR frame");
        report_frame("battlefield", frame, &timings);
        battlefield_pixels = renderer
            .read_offscreen_rgba()
            .expect("battlefield readback")
            .2;
    }
    println!(
        "[battlefield] counts: pbr draws {}, terrain draws {}, vegetation {}, water verts {}, shadow cascades {}, shared casters {:?}",
        battlefield_props.draws.len(),
        renderer.terrain_draw_count(),
        renderer.terrain_vegetation_instances(),
        renderer.terrain_water_vertices(),
        renderer.terrain_shadow_cascades(),
        renderer.shared_shadow_casters(),
    );
    assert!(
        renderer.terrain_draw_count() > 0,
        "battlefield: no terrain draws"
    );
    assert!(
        battlefield_props.draws.len() >= 64,
        "battlefield: expected 64+ PBR draws, got {}",
        battlefield_props.draws.len()
    );
    assert!(
        renderer.terrain_vegetation_instances() > 0,
        "battlefield: vegetation missing"
    );
    assert!(
        renderer.terrain_water_active() && renderer.terrain_water_vertices() > 0,
        "battlefield: water missing"
    );
    assert!(
        renderer.shared_shadow_active(),
        "battlefield: shared CSM off"
    );
    assert_eq!(1, renderer.shared_shadow_map_allocations());
    assert!(
        renderer.shared_shadow_pbr_casters() >= 64 && renderer.shared_shadow_terrain_casters() > 0,
        "battlefield: props and terrain must share the map"
    );
    assert_readable("battlefield", &battlefield_pixels, &baseline);
    let path = output_path("battlefield");
    save_png(&path, WIDTH, HEIGHT, &battlefield_pixels);
    println!("[battlefield] screenshot -> {}", path.display());
    assert_default_path_identical(
        &mut renderer,
        &prepared,
        &baseline_view,
        &baseline,
        "battlefield",
    );

    // Final safety net: after all four scenes the default path is still the
    // exact first space frame.
    assert_default_path_identical(&mut renderer, &prepared, &baseline_view, &baseline, "final");
}
