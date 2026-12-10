//! GPU acceptance probe for the terrain slice.
//!
//! The probe checks, with a real Vulkan device in the sandbox:
//!
//! * a generated terrain draws visible pixels against an empty frame;
//! * an empty terrain frame is pixel-identical to no terrain at all;
//! * the same relative view at camera 0 and camera 15.9 km produces the same
//!   image (camera-relative metres, no jitter);
//! * the HDR terrain frame is readable (not black, not blown out) and the
//!   default sRGB path still works afterwards.
//!
//! `#[ignore]`: creates a Vulkan device (DX12 device creation is not allowed on
//! the host). Run:
//! `cargo test -p oncraft-wgpu-renderer --test terrain_gpu_probe -- --ignored --nocapture`

use glam::camera::rh::{proj::directx, view::look_at_mat4};
use glam::{Mat4, Vec3};
use oncraft_client_core::{
    CameraView, Heightmap, LodCamera, PreparedFrame, Terrain, TerrainConfig, ViewDescription,
};
use oncraft_wgpu_renderer::{
    decode_vegetation_appearance, place_vegetation, CsmSettings, DirectionalLight, HdrPostSettings,
    IblSettings, NativeBackend, RendererOptions, TerrainFrame, TerrainNormalMaps,
    TerrainShadowCamera, TerrainTextures, VegetationCardAtlas, VegetationSettings, WaterSettings,
    WgpuRenderer, GRASS_CARD_VARIANTS,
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

/// Camera-relative view: the eye is always at the origin and only the target
/// direction differs. This mirrors what the terrain frame expects.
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
    // 64 km across, 128 chunks of 512 m. Both precision cameras sit exactly at
    // chunk centres and stay far from the world edge in the view direction.
    let mut config = TerrainConfig::new(65_536.0, 128, 128, 100.0, 3).unwrap();
    config.base_segments = 4;
    // Flat so two chunk-aligned camera origins must produce the same image.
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

#[test]
#[ignore]
fn terrain_is_visible_precise_at_16_km_and_hdr_is_readable() {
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

    // Baseline space frame without terrain.
    renderer.render(&prepared, &view).expect("baseline frame");
    let baseline = renderer.read_offscreen_rgba().expect("baseline readback").2;

    let terrain = wave_terrain();
    let camera_world = Vec3::new(0.0, 420.0, 1_500.0);
    let target_world = Vec3::new(0.0, 0.0, 0.0);
    let view_proj = relative_view(target_world - camera_world);
    let terrain_frame = TerrainFrame::new(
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
    assert!(terrain_frame.validate().is_ok());

    // Empty terrain: the graph variant is selected, but no pass may open.
    renderer
        .render_with_terrain(&prepared, &view, &terrain_frame.clone().empty())
        .expect("empty terrain frame");
    let empty = renderer
        .read_offscreen_rgba()
        .expect("empty terrain readback")
        .2;
    assert_eq!(
        baseline, empty,
        "an empty terrain frame must not change a single pixel"
    );

    // Real terrain covers a visible area and changes only that area.
    renderer
        .render_with_terrain(&prepared, &view, &terrain_frame)
        .expect("terrain frame");
    let with_terrain = renderer.read_offscreen_rgba().expect("terrain readback").2;
    let changed = changed_pixels(&baseline, &with_terrain, 24);
    println!("terrain changed pixels: {changed}/{total}");
    assert!(
        changed > 2_000,
        "terrain must cover a visible area, changed {changed}"
    );
    assert!(
        changed < total * 9 / 10,
        "terrain should leave the sky alone, changed {changed}/{total}"
    );

    // Texturing: four tiling albedo layers must change the terrain interior,
    // stay visible and not blow out in the default sRGB path.
    let textures = TerrainTextures::default();
    let textured_frame = terrain_frame.clone().with_textures(&textures);
    renderer
        .render_with_terrain(&prepared, &view, &textured_frame)
        .expect("textured terrain frame");
    let textured = renderer.read_offscreen_rgba().expect("textured readback").2;
    let texture_changed = changed_pixels(&with_terrain, &textured, 12);
    println!("textured terrain changed pixels vs untextured: {texture_changed}/{total}");
    assert!(
        texture_changed > 2_000,
        "splat textures must visibly alter the terrain, changed {texture_changed}"
    );
    assert!(
        texture_changed < total * 9 / 10,
        "texturing must not repaint the whole frame, changed {texture_changed}/{total}"
    );
    let textured_non_black = non_black_pixels(&textured);
    let textured_blown_out = blown_out_pixels(&textured);
    println!(
        "textured terrain non-black: {textured_non_black}/{total}, blown out: {textured_blown_out}"
    );
    assert!(
        textured_non_black > total / 4,
        "textured terrain frame must not be black: {textured_non_black}/{total}"
    );
    assert!(
        textured_blown_out < total / 4,
        "textured terrain frame must not be blown out: {textured_blown_out}/{total}"
    );
    assert_eq!(
        1,
        renderer.terrain_texture_uploads(),
        "the first textured frame uploads one array"
    );
    assert_eq!(Some(textures.id()), renderer.terrain_texture_id());

    // The same id on the next frame reuses the GPU array.
    renderer
        .render_with_terrain(&prepared, &view, &textured_frame)
        .expect("cached textured terrain frame");
    assert_eq!(
        1,
        renderer.terrain_texture_uploads(),
        "unchanged texture id must not re-upload"
    );

    // A white array through the textured branch reproduces the untextured
    // albedo; any difference must be at most rounding noise.
    let white_layers =
        std::array::from_fn(|_| vec![255u8; (textures.width() * textures.height() * 4) as usize]);
    let white = TerrainTextures::from_rgba8(
        textures.width(),
        textures.height(),
        white_layers,
        textures.id().wrapping_add(1),
    )
    .unwrap();
    renderer
        .render_with_terrain(
            &prepared,
            &view,
            &terrain_frame.clone().with_textures(&white),
        )
        .expect("white-textured terrain frame");
    let white_textured = renderer.read_offscreen_rgba().expect("white readback").2;
    let white_changed = changed_pixels(&with_terrain, &white_textured, 2);
    println!("white texture changed pixels vs untextured: {white_changed}/{total}");
    assert!(
        white_changed <= 64,
        "a white texture must keep the untextured result, changed {white_changed}"
    );

    // Empty terrain stays pixel-identical even when a texture material and the
    // textured shader branch are selected.
    renderer
        .render_with_terrain(
            &prepared,
            &view,
            &terrain_frame.clone().with_textures(&textures).empty(),
        )
        .expect("empty textured terrain frame");
    let empty_textured = renderer
        .read_offscreen_rgba()
        .expect("empty textured readback")
        .2;
    assert_eq!(
        baseline, empty_textured,
        "an empty textured terrain frame must not change a single pixel"
    );

    // HDR terrain frame: non-black and not blown out after ACES.
    renderer
        .render_with_terrain_hdr(&prepared, &view, &terrain_frame, HdrPostSettings::default())
        .expect("HDR terrain frame");
    let hdr = renderer.read_offscreen_rgba().expect("HDR readback").2;
    let non_black = non_black_pixels(&hdr);
    let blown_out = blown_out_pixels(&hdr);
    println!("HDR terrain non-black: {non_black}/{total}, blown out: {blown_out}");
    assert!(
        non_black > total / 4,
        "HDR terrain frame must not be black: {non_black}/{total}"
    );
    assert!(
        blown_out < total / 4,
        "HDR terrain frame must not be blown out: {blown_out}/{total}"
    );

    // HDR + textures: the albedo layers survive ACES without going black or
    // clipping.
    renderer
        .render_with_terrain_hdr(
            &prepared,
            &view,
            &textured_frame,
            HdrPostSettings::default(),
        )
        .expect("HDR textured terrain frame");
    let hdr_textured = renderer
        .read_offscreen_rgba()
        .expect("HDR textured readback")
        .2;
    let hdr_textured_non_black = non_black_pixels(&hdr_textured);
    let hdr_textured_blown_out = blown_out_pixels(&hdr_textured);
    println!(
        "HDR textured non-black: {hdr_textured_non_black}/{total}, blown out: {hdr_textured_blown_out}"
    );
    assert!(
        hdr_textured_non_black > total / 4,
        "HDR textured frame must not be black: {hdr_textured_non_black}/{total}"
    );
    assert!(
        hdr_textured_blown_out < total / 4,
        "HDR textured frame must not be blown out: {hdr_textured_blown_out}/{total}"
    );

    // Camera-relative precision: the same relative view from two chunk-aligned
    // world positions 15.9 km apart must rasterise identically. The terrain is
    // flat, both cameras sit at chunk centres and use the same relative matrix,
    // so any difference is float jitter from world-space vertices.
    let large = flat_large_terrain();
    let direction = Vec3::new(-1.0, -0.28, 0.0);
    let precision_view = relative_view(direction);
    let (near_camera, far_camera) = {
        let mut render_at = |camera_x: f32| {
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
            .with_max_chunks(128);
            renderer
                .render_with_terrain(&prepared, &view, &frame)
                .expect("precision terrain frame");
            renderer
                .read_offscreen_rgba()
                .expect("precision readback")
                .2
        };
        (render_at(-256.0), render_at(15_616.0))
    };
    let precision_changed = changed_pixels(&near_camera, &far_camera, 2);
    println!("camera-relative 16 km changed pixels: {precision_changed}");
    assert!(
        precision_changed <= 16,
        "camera-relative rendering must not jitter at 15.9 km, changed {precision_changed}"
    );

    // Cache reuse: moving the camera must update the per-draw translation, not
    // rebuild the chunk mesh or leave it stuck at the old camera origin. A
    // wavy single chunk under a top-down view makes the translation visible.
    renderer.clear_terrain_cache();
    let builds_before = renderer.terrain_mesh_builds();
    let cache_view = relative_view(Vec3::new(0.2, -1.0, 0.2));
    let render_same_chunk = |renderer: &mut WgpuRenderer, camera_x: f32| {
        let camera = Vec3::new(camera_x, 500.0, camera_x);
        let frame = TerrainFrame::new(
            &terrain,
            [
                f64::from(camera.x),
                f64::from(camera.y),
                f64::from(camera.z),
            ],
            cache_view,
            LodCamera::new(camera),
        )
        .without_frustum()
        .with_max_lod(0)
        .with_max_chunks(1);
        renderer
            .render_with_terrain(&prepared, &view, &frame)
            .expect("cached terrain frame");
        renderer
            .read_offscreen_rgba()
            .expect("cached terrain readback")
            .2
    };
    let before_move = render_same_chunk(&mut renderer, 40.0);
    let builds_after_first = renderer.terrain_mesh_builds();
    let after_move = render_same_chunk(&mut renderer, 80.0);
    let builds_after_second = renderer.terrain_mesh_builds();
    assert_eq!(
        builds_before + 1,
        builds_after_first,
        "the first frame must upload exactly one chunk mesh"
    );
    assert_eq!(
        builds_after_first, builds_after_second,
        "camera movement must reuse the cached chunk mesh"
    );
    let moved_changed = changed_pixels(&before_move, &after_move, 2);
    println!("camera moved 40 m, changed pixels: {moved_changed}");
    assert!(
        moved_changed > 0,
        "camera movement must shift the chunk through the instance translation"
    );

    // Switching back to the default path after all terrain/HDR work must still
    // be the original space frame.
    renderer
        .render(&prepared, &view)
        .expect("final default frame");
    let final_default = renderer
        .read_offscreen_rgba()
        .expect("final default readback")
        .2;
    assert_eq!(
        baseline, final_default,
        "the default path must stay identical after terrain frames"
    );
}

/// Tall, bright grass makes the instanced pass easy to see at probe distance
/// without touching the production defaults.
fn vegetation_settings() -> VegetationSettings {
    VegetationSettings {
        enabled: true,
        tufts_per_chunk: 256,
        max_instances: 65_536,
        min_height: 0.8,
        max_height: 1.4,
        min_width: 0.9,
        max_width: 1.5,
        min_distance: 0.0,
        max_distance: 600.0,
        near_radius: 110.0,
        near_density: 1.0,
        far_density: 0.001,
        density_falloff: 60.0,
        mid_distance: 70.0,
        mid_density_scale: 0.65,
        far_scale: 0.6,
        shadow_caster_distance: 200.0,
        alpha_cutoff: 0.35,
        wind_strength: 0.4,
        color_variation: 0.35,
        leaf_detail: 0.55,
        fog_density: 0.0002,
        fog_height_falloff: 0.0009,
        base_color: [0.035, 0.11, 0.025],
        tip_color: [0.20, 0.38, 0.09],
        // The probe is a fixed appearance capture; keep its unculled list.
        frustum_culling: false,
        gpu_culling: false,
        occlusion_culling: false,
        ..VegetationSettings::default()
    }
}

#[test]
#[ignore]
fn terrain_vegetation_is_visible_and_keeps_default_paths_identical() {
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

    renderer.render(&prepared, &view).expect("baseline frame");
    let baseline = renderer.read_offscreen_rgba().expect("baseline readback").2;

    let terrain = wave_terrain();
    // Low camera: about 2 m above the local terrain, looking just below the
    // horizon so the foreground is grass rather than a bird's-eye texture.
    let ground = terrain
        .sample_at(0.0, 250.0)
        .expect("camera above the world")
        * terrain.config().height_scale;
    let camera = Vec3::new(0.0, ground + 2.0, 250.0);
    let target = Vec3::new(0.0, ground + 0.5, 150.0);
    let view_proj = relative_view(target - camera);
    let plain = TerrainFrame::new(
        &terrain,
        [
            f64::from(camera.x),
            f64::from(camera.y),
            f64::from(camera.z),
        ],
        view_proj,
        LodCamera::new(camera),
    )
    .with_max_chunks(64);
    let vegetated = plain.clone().with_vegetation(vegetation_settings());

    // Terrain-only reference.
    renderer
        .render_with_terrain(&prepared, &view, &plain)
        .expect("terrain frame without vegetation");
    let terrain_only = renderer
        .read_offscreen_rgba()
        .expect("terrain-only readback")
        .2;
    assert!(!renderer.terrain_vegetation_active());
    assert_eq!(0, renderer.terrain_vegetation_instances());

    // The instanced pass is visible and uses the selected chunk/LOD list.
    renderer
        .render_with_terrain(&prepared, &view, &vegetated)
        .expect("vegetated terrain frame");
    let with_vegetation = renderer
        .read_offscreen_rgba()
        .expect("vegetation readback")
        .2;
    assert!(renderer.terrain_vegetation_active());
    let instances = renderer.terrain_vegetation_instances();
    println!("vegetation instances: {instances}");
    assert!(instances > 0, "vegetation must upload non-empty instances");
    let changed = changed_pixels(&terrain_only, &with_vegetation, 8);
    println!("vegetation changed pixels: {changed}/{total}");
    assert!(
        changed > 50_000,
        "dense grass must cover a meaningful part of the lower frame, changed {changed}"
    );
    let changed_from_space = changed_pixels(&baseline, &with_vegetation, 8);
    assert!(
        changed_from_space > 50_000,
        "a vegetated terrain frame must differ from the space baseline"
    );

    // HDR shares the same instances and stays readable.
    renderer
        .render_with_terrain_hdr(&prepared, &view, &vegetated, HdrPostSettings::default())
        .expect("HDR vegetated terrain frame");
    let hdr = renderer.read_offscreen_rgba().expect("HDR readback").2;
    let non_black = non_black_pixels(&hdr);
    let blown_out = blown_out_pixels(&hdr);
    println!("HDR vegetation non-black: {non_black}/{total}, blown out: {blown_out}");
    assert!(
        non_black > total / 4,
        "HDR vegetation frame must not be black: {non_black}/{total}"
    );
    assert!(
        blown_out < total / 4,
        "HDR vegetation frame must not be blown out: {blown_out}/{total}"
    );

    // Empty vegetation (with the same settings) opens no pass at all.
    renderer
        .render_with_terrain(&prepared, &view, &vegetated.clone().empty())
        .expect("empty vegetated terrain frame");
    let empty = renderer
        .read_offscreen_rgba()
        .expect("empty vegetation readback")
        .2;
    assert_eq!(
        baseline, empty,
        "empty vegetation must not change a single pixel"
    );
    assert!(!renderer.terrain_vegetation_active());

    // Camera-relative terrain precision is unchanged. Tufts are world-anchored
    // by chunk hash, so two different 16 km locations legitimately carry
    // different grass; the CPU placement test covers their camera-relative
    // packing. The terrain-only precision pair must stay exactly 0 differences.
    let large = flat_large_terrain();
    let direction = Vec3::new(-1.0, -0.28, 0.0);
    let precision_view = relative_view(direction);
    let render_precision = |renderer: &mut WgpuRenderer, camera_x: f32| {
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
        .with_max_chunks(128);
        renderer
            .render_with_terrain(&prepared, &view, &frame)
            .expect("precision terrain frame");
        renderer
            .read_offscreen_rgba()
            .expect("precision readback")
            .2
    };
    let near_camera = render_precision(&mut renderer, -256.0);
    let far_camera = render_precision(&mut renderer, 15_616.0);
    let precision_changed = changed_pixels(&near_camera, &far_camera, 2);
    println!("camera-relative 16 km changed pixels: {precision_changed}");
    assert_eq!(
        0, precision_changed,
        "camera-relative terrain must not jitter at 16 km"
    );

    // The default sRGB space path after all vegetation frames is unchanged.
    renderer
        .render(&prepared, &view)
        .expect("final default frame");
    let final_default = renderer
        .read_offscreen_rgba()
        .expect("final default readback")
        .2;
    assert_eq!(
        baseline, final_default,
        "the default path must stay identical after vegetation frames"
    );
    assert!(!renderer.terrain_vegetation_active());
    assert_eq!(0, renderer.terrain_vegetation_instances());
}

/// Vegetation LOD/streaming probe: the mid band must visibly remove distant
/// cards, the near-field cell cache must survive sub-cell camera moves, crossing
/// a boundary must rebuild it, and empty/default/HDR paths must stay safe.
#[test]
#[ignore]
fn terrain_vegetation_lod_changes_distance_and_reuses_near_cells() {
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

    renderer.render(&prepared, &view).expect("baseline frame");
    let baseline = renderer.read_offscreen_rgba().expect("baseline readback").2;

    let terrain = wave_terrain();
    let ground = terrain
        .sample_at(0.0, 250.0)
        .expect("camera above the world")
        * terrain.config().height_scale;
    let camera = Vec3::new(0.0, ground + 2.0, 250.0);
    let target = Vec3::new(0.0, ground + 0.5, 150.0);
    let view_proj = relative_view(target - camera);
    let plain = TerrainFrame::new(
        &terrain,
        [
            f64::from(camera.x),
            f64::from(camera.y),
            f64::from(camera.z),
        ],
        view_proj,
        LodCamera::new(camera),
    )
    .with_max_chunks(64);
    let settings = vegetation_settings();
    let vegetated = plain.clone().with_vegetation(settings);

    renderer
        .render_with_terrain(&prepared, &view, &plain)
        .expect("terrain frame without vegetation");
    let terrain_only = renderer
        .read_offscreen_rgba()
        .expect("terrain-only readback")
        .2;

    renderer
        .render_with_terrain(&prepared, &view, &vegetated)
        .expect("vegetated frame");
    let with_vegetation = renderer
        .read_offscreen_rgba()
        .expect("vegetated readback")
        .2;
    let instances = renderer.terrain_vegetation_instances();
    let rebuilds = renderer.terrain_vegetation_cache_rebuilds();
    let cells = renderer.terrain_vegetation_cache_cells();
    println!("vegetation LOD instances: {instances}, cache rebuilds: {rebuilds}, cells: {cells}");
    assert!(instances > 0);
    assert!(cells > 0);
    assert_eq!(1, rebuilds);

    // A sub-cell camera move must not regenerate the near grid.
    let moved_camera = Vec3::new(0.2, ground + 2.0, 250.2);
    let moved = TerrainFrame::new(
        &terrain,
        [
            f64::from(moved_camera.x),
            f64::from(moved_camera.y),
            f64::from(moved_camera.z),
        ],
        view_proj,
        LodCamera::new(moved_camera),
    )
    .with_max_chunks(64)
    .with_vegetation(settings);
    renderer
        .render_with_terrain(&prepared, &view, &moved)
        .expect("sub-cell moved vegetated frame");
    assert_eq!(
        rebuilds,
        renderer.terrain_vegetation_cache_rebuilds(),
        "sub-cell camera move must reuse the near-field cache"
    );
    assert_eq!(
        cells,
        renderer.terrain_vegetation_cache_cells(),
        "sub-cell camera move must keep the same resident cells"
    );

    // Crossing a cell boundary invalidates the near grid exactly once.
    let crossed = TerrainFrame::new(
        &terrain,
        [2.5, f64::from(ground + 2.0), 250.0],
        view_proj,
        LodCamera::new(Vec3::new(2.5, ground + 2.0, 250.0)),
    )
    .with_max_chunks(64)
    .with_vegetation(settings);
    renderer
        .render_with_terrain(&prepared, &view, &crossed)
        .expect("cell-crossed vegetated frame");
    assert!(
        renderer.terrain_vegetation_cache_rebuilds() > rebuilds,
        "crossing a near cell boundary must rebuild the cache"
    );

    // Removing the mid band visibly changes distant grass while keeping one
    // instanced draw call for the remaining near cards.
    let lod_off = VegetationSettings {
        mid_distance: 0.5,
        mid_density_scale: 0.0,
        ..settings
    };
    let near_only = plain.clone().with_vegetation(lod_off);
    renderer
        .render_with_terrain(&prepared, &view, &near_only)
        .expect("near-band-only vegetated frame");
    let near_only_pixels = renderer
        .read_offscreen_rgba()
        .expect("near-band-only readback")
        .2;
    let lod_instances = renderer.terrain_vegetation_instances();
    let lod_changed = changed_pixels(&with_vegetation, &near_only_pixels, 8);
    println!(
        "vegetation LOD instances: full {instances}, mid-off {lod_instances}, changed {lod_changed}/{total}"
    );
    assert!(lod_instances < instances);
    assert!(
        lod_changed > 1_000,
        "distance LOD must change visible pixels, changed {lod_changed}"
    );

    // Empty vegetation stays pixel-identical to the same terrain frame.
    let empty = plain.clone().with_vegetation(VegetationSettings {
        max_instances: 0,
        ..settings
    });
    renderer
        .render_with_terrain(&prepared, &view, &empty)
        .expect("empty vegetation frame");
    let empty_pixels = renderer
        .read_offscreen_rgba()
        .expect("empty vegetation readback")
        .2;
    assert_eq!(
        terrain_only, empty_pixels,
        "empty vegetation must not change the terrain frame"
    );
    assert!(!renderer.terrain_vegetation_active());

    // HDR shares the same LOD instances and stays readable.
    renderer
        .render_with_terrain_hdr(&prepared, &view, &vegetated, HdrPostSettings::default())
        .expect("HDR vegetated LOD frame");
    let hdr = renderer.read_offscreen_rgba().expect("HDR readback").2;
    let non_black = non_black_pixels(&hdr);
    let blown_out = blown_out_pixels(&hdr);
    println!("HDR vegetation LOD non-black: {non_black}/{total}, blown out: {blown_out}");
    assert!(non_black > total / 4);
    assert!(blown_out < total / 4);

    // The default sRGB space path is byte-identical after LOD frames.
    renderer
        .render(&prepared, &view)
        .expect("final default frame");
    let final_default = renderer
        .read_offscreen_rgba()
        .expect("final default readback")
        .2;
    assert_eq!(
        baseline, final_default,
        "the default path must stay identical after vegetation LOD frames"
    );
}

/// Cardinality and coverage per 2x2 atlas quadrant. A square-tile card would
/// have near-full coverage with almost no variation between variants.
fn card_coverage_stats() -> (Vec<f32>, f32) {
    let atlas = VegetationCardAtlas::generate();
    let card = atlas.card_size();
    let mut coverage = Vec::new();
    for variant in 0..GRASS_CARD_VARIANTS {
        let col = variant % 2;
        let row = variant / 2;
        let mut opaque = 0usize;
        for y in 0..card {
            for x in 0..card {
                let ax = col * card + x;
                let ay = row * card + y;
                let offset = ((ay * atlas.size() + ax) * 4 + 3) as usize;
                if atlas.rgba8()[offset] >= 128 {
                    opaque += 1;
                }
            }
        }
        coverage.push(opaque as f32 / (card * card) as f32);
    }
    let mean = coverage.iter().sum::<f32>() / coverage.len() as f32;
    let variance = coverage
        .iter()
        .map(|value| (value - mean) * (value - mean))
        .sum::<f32>()
        / coverage.len() as f32;
    (coverage, variance.sqrt() / mean.max(1e-4))
}

/// Fraction of changed pixels whose vegetation pixel is green-dominant, plus
/// the standard deviation of red-minus-green in that set. Using the absolute
/// pixel (not only the delta) works for dark blades that occlude a brighter
/// terrain base.
fn grass_colour_metrics(
    terrain_only: &[u8],
    vegetation: &[u8],
    threshold: i32,
) -> (usize, f64, f64) {
    let mut changed = 0usize;
    let mut green = 0usize;
    let mut hue_sum = 0f64;
    let mut hue_sq = 0f64;
    for (left, right) in terrain_only
        .as_chunks::<4>()
        .0
        .iter()
        .zip(vegetation.as_chunks::<4>().0)
    {
        let difference = (0..3)
            .map(|channel| (i32::from(left[channel]) - i32::from(right[channel])).abs())
            .sum::<i32>();
        if difference <= threshold {
            continue;
        }
        changed += 1;
        let red = i32::from(right[0]);
        let green_channel = i32::from(right[1]);
        let blue = i32::from(right[2]);
        if green_channel > red + 2 && green_channel > blue + 2 {
            green += 1;
            let hue = f64::from(right[0]) - f64::from(right[1]);
            hue_sum += hue;
            hue_sq += hue * hue;
        }
    }
    if green == 0 {
        return (changed, 0.0, 0.0);
    }
    let mean = hue_sum / green as f64;
    let variance = (hue_sq / green as f64 - mean * mean).max(0.0);
    (changed, green as f64 / changed as f64, variance.sqrt())
}

/// Low-camera probe for the natural-grass slice: card variants and per-instance
/// hue/size variation must produce visible coverage with grass-coloured gaps,
/// the atlas must keep blade-like (not square) alpha coverage, and the existing
/// HDR/empty/default/16 km invariants must stay intact.
#[test]
#[ignore]
fn terrain_vegetation_variants_look_natural_at_low_camera() {
    use oncraft_wgpu_renderer::terrain_render::TerrainLodState;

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

    renderer.render(&prepared, &view).expect("baseline frame");
    let baseline = renderer.read_offscreen_rgba().expect("baseline readback").2;

    // Atlas metric: all four variants keep thin-blade coverage in a sane band
    // and differ enough that the atlas is not one repeated square card.
    let (coverage, coverage_cv) = card_coverage_stats();
    println!("grass card coverage: {coverage:?}, variation cv: {coverage_cv:.4}");
    assert_eq!(GRASS_CARD_VARIANTS as usize, coverage.len());
    assert!(
        coverage.iter().all(|value| (0.08..0.60).contains(value)),
        "each variant must keep blade coverage: {coverage:?}"
    );
    assert!(
        coverage_cv > 0.05,
        "variants must differ in silhouette/coverage: cv {coverage_cv:.4}"
    );

    let terrain = wave_terrain();
    let ground = terrain
        .sample_at(0.0, 250.0)
        .expect("camera above the world")
        * terrain.config().height_scale;
    // Close to the blades (~1.2 m eye height) so individual cards, not a
    // distant tint, fill the lower frame.
    let camera = Vec3::new(0.0, ground + 1.2, 250.0);
    let target = Vec3::new(0.0, ground + 0.35, 150.0);
    let view_proj = relative_view(target - camera);
    let plain = TerrainFrame::new(
        &terrain,
        [
            f64::from(camera.x),
            f64::from(camera.y),
            f64::from(camera.z),
        ],
        view_proj,
        LodCamera::new(camera),
    )
    .with_max_chunks(64);
    let settings = vegetation_settings();
    let vegetated = plain.clone().with_vegetation(settings);

    // The GPU draws the same nearest-first list; inspect it to prove every card
    // variant and the per-instance hue range reach the frame.
    let plans = TerrainLodState::new().plan(&plain);
    let placement = place_vegetation(
        &terrain,
        &plans,
        [
            f64::from(camera.x),
            f64::from(camera.y),
            f64::from(camera.z),
        ],
        settings,
    );
    assert!(
        placement.instances.len() > 1_000,
        "low camera needs dense near grass: {}",
        placement.instances.len()
    );
    let mut variants = [0usize; GRASS_CARD_VARIANTS as usize];
    let mut hue_min = f32::INFINITY;
    let mut hue_max = f32::NEG_INFINITY;
    for instance in &placement.instances {
        let (variant, hue) = decode_vegetation_appearance(instance.transform[3]);
        variants[variant as usize] += 1;
        hue_min = hue_min.min(hue);
        hue_max = hue_max.max(hue);
    }
    println!(
        "low-camera instances: {}, variants: {variants:?}, hue span: {:.3}",
        placement.instances.len(),
        hue_max - hue_min
    );
    assert!(
        variants.iter().all(|count| *count > 0),
        "all card variants must be visible: {variants:?}"
    );
    assert!(
        hue_max - hue_min > 0.5,
        "per-instance hue must span the range"
    );

    renderer
        .render_with_terrain(&prepared, &view, &plain)
        .expect("terrain frame without vegetation");
    let terrain_only = renderer
        .read_offscreen_rgba()
        .expect("terrain-only readback")
        .2;

    renderer
        .render_with_terrain(&prepared, &view, &vegetated)
        .expect("vegetated terrain frame");
    let with_vegetation = renderer
        .read_offscreen_rgba()
        .expect("vegetation readback")
        .2;
    let instances = renderer.terrain_vegetation_instances();
    println!("GPU vegetation instances: {instances}");
    assert!(instances > 0);

    let changed = changed_pixels(&terrain_only, &with_vegetation, 8);
    let (metric_changed, green_fraction, hue_std) =
        grass_colour_metrics(&terrain_only, &with_vegetation, 8);
    println!(
        "low-camera vegetation changed: {changed}/{total}, metric {metric_changed}, green {:.3}, hue std {:.3}",
        green_fraction, hue_std
    );
    assert_eq!(changed, metric_changed);
    assert!(
        changed > 50_000,
        "close grass must cover the lower frame, changed {changed}/{total}"
    );
    assert!(
        green_fraction > 0.30,
        "most vegetation pixels must add green rather than a grey/white tile: {green_fraction:.3}"
    );
    assert!(
        hue_std > 1.0,
        "per-variant/per-instance hue must vary on screen: {hue_std:.3}"
    );

    // HDR shares the same instances and stays readable.
    renderer
        .render_with_terrain_hdr(&prepared, &view, &vegetated, HdrPostSettings::default())
        .expect("HDR vegetated terrain frame");
    let hdr = renderer.read_offscreen_rgba().expect("HDR readback").2;
    let non_black = non_black_pixels(&hdr);
    let blown_out = blown_out_pixels(&hdr);
    println!("HDR low-camera vegetation non-black: {non_black}/{total}, blown out: {blown_out}");
    assert!(non_black > total / 4);
    assert!(blown_out < total / 4);

    // Empty vegetation opens no pass and matches the space baseline.
    renderer
        .render_with_terrain(&prepared, &view, &vegetated.clone().empty())
        .expect("empty vegetated terrain frame");
    let empty = renderer
        .read_offscreen_rgba()
        .expect("empty vegetation readback")
        .2;
    assert_eq!(
        baseline, empty,
        "empty vegetation must not change a single pixel"
    );

    // Camera-relative terrain precision stays exact at 16 km. Grass is
    // world-anchored, so this pair intentionally uses terrain-only frames.
    let large = flat_large_terrain();
    let direction = Vec3::new(-1.0, -0.28, 0.0);
    let precision_view = relative_view(direction);
    let render_precision = |renderer: &mut WgpuRenderer, camera_x: f32| {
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
        .with_max_chunks(128);
        renderer
            .render_with_terrain(&prepared, &view, &frame)
            .expect("precision terrain frame");
        renderer
            .read_offscreen_rgba()
            .expect("precision readback")
            .2
    };
    let near_camera = render_precision(&mut renderer, -256.0);
    let far_camera = render_precision(&mut renderer, 15_616.0);
    let precision_changed = changed_pixels(&near_camera, &far_camera, 2);
    println!("camera-relative 16 km changed pixels: {precision_changed}");
    assert_eq!(0, precision_changed);

    // The default sRGB space path after vegetation frames is byte-identical.
    renderer
        .render(&prepared, &view)
        .expect("final default frame");
    let final_default = renderer
        .read_offscreen_rgba()
        .expect("final default readback")
        .2;
    assert_eq!(
        baseline, final_default,
        "the default path must stay identical after low-camera vegetation"
    );
}

fn flat_shadow_terrain() -> Terrain {
    let mut config = TerrainConfig::new(4096.0, 16, 16, 100.0, 3).unwrap();
    config.base_segments = 4;
    let heightmap = Heightmap::flat(33, 33, 0.25).unwrap();
    Terrain::new(config, heightmap).unwrap()
}

/// Tall, dense grass under a grazing sun. The low camera sits ~2.5 m above the
/// flat sheet and looks along the shadow direction, so blades paint long
/// shadows over the ground even though no terrain caster exists.
fn tall_shadow_vegetation() -> VegetationSettings {
    VegetationSettings {
        enabled: true,
        tufts_per_chunk: 256,
        max_instances: 65_536,
        min_height: 2.0,
        max_height: 3.5,
        min_width: 1.0,
        max_width: 1.8,
        min_distance: 0.0,
        max_distance: 120.0,
        near_radius: 90.0,
        near_density: 2.5,
        far_density: 0.002,
        density_falloff: 45.0,
        mid_distance: 32.0,
        mid_density_scale: 0.75,
        far_scale: 0.6,
        shadow_caster_distance: 70.0,
        alpha_cutoff: 0.35,
        wind_strength: 0.0,
        color_variation: 0.25,
        leaf_detail: 0.55,
        fog_density: 0.0,
        fog_height_falloff: 0.0,
        base_color: [0.035, 0.11, 0.025],
        tip_color: [0.20, 0.38, 0.09],
        // The probe is a fixed appearance capture; keep its unculled list.
        frustum_culling: false,
        gpu_culling: false,
        occlusion_culling: false,
        ..VegetationSettings::default()
    }
}

/// Vegetation is a caster in the existing terrain CSM: dense tall cards under a
/// grazing sun must darken the flat ground against the same scene with shadows
/// off. Empty vegetation is pixel-identical, the default sRGB path stays
/// byte-identical, HDR stays readable and the 16 km camera-relative terrain
/// pair stays at 0 changed pixels.
#[test]
#[ignore]
fn terrain_vegetation_shadows_are_visible_and_keep_default_paths_identical() {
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

    renderer.render(&prepared, &view).expect("baseline frame");
    let baseline = renderer.read_offscreen_rgba().expect("baseline readback").2;

    let terrain = flat_shadow_terrain();
    // Flat height 0.25 * height_scale 100 = 25 m.
    let ground = 25.0;
    let camera = Vec3::new(0.0, ground + 2.5, 250.0);
    let target = Vec3::new(0.0, ground + 1.0, 120.0);
    let view_proj = relative_view(target - camera);
    let shadow_camera = TerrainShadowCamera {
        far: 400.0,
        ..TerrainShadowCamera::from_view_proj(view_proj)
    };
    let base = TerrainFrame::new(
        &terrain,
        [
            f64::from(camera.x),
            f64::from(camera.y),
            f64::from(camera.z),
        ],
        view_proj,
        LodCamera::new(camera),
    )
    .with_max_chunks(64)
    .with_light(DirectionalLight {
        // ~9 degrees above the horizon from +X: long grass shadows across the
        // ground, and no terrain self-shadow because the sheet is flat.
        direction: [1.0, 0.16, 0.0],
        color: [1.0, 0.97, 0.92],
        intensity: 3.2,
        ambient: [0.06, 0.07, 0.08],
    })
    .with_shadow_camera(shadow_camera);
    let vegetated = base.clone().with_vegetation(tall_shadow_vegetation());
    // The grass caster fills the shared terrain CSM. A partial strength keeps
    // the long blades readable instead of replacing ~60% of the mean luma; the
    // caster distance lives in the vegetation settings and limits how far
    // tufts can write into the map.
    let shadow_settings = CsmSettings {
        shadow_strength: 0.3,
        ..CsmSettings::default()
    };
    let shadowed = vegetated.clone().with_shadows(shadow_settings);

    // Reference: same vegetation, shadows off.
    renderer
        .render_with_terrain(&prepared, &view, &vegetated)
        .expect("vegetated frame without shadows");
    let without_shadows = renderer
        .read_offscreen_rgba()
        .expect("vegetated readback")
        .2;
    let instances = renderer.terrain_vegetation_instances();
    let casters = renderer.terrain_vegetation_shadow_casters();
    println!("vegetation shadow caster instances: {instances}, casters: {casters}");
    assert!(instances > 0, "vegetation must upload caster instances");
    assert!(casters > 0, "near vegetation must cast");
    assert!(casters <= instances, "caster count must be a prefix");
    assert_eq!(0, renderer.terrain_shadow_cascades());

    // Shadows on: the same instances are casters and the ground/grass darkens.
    renderer
        .render_with_terrain(&prepared, &view, &shadowed)
        .expect("vegetated frame with terrain CSM");
    assert_eq!(4, renderer.terrain_shadow_cascades());
    assert!(renderer.terrain_shadow_map_allocated());
    let with_shadows = renderer
        .read_offscreen_rgba()
        .expect("vegetated shadowed readback")
        .2;
    let changed = changed_pixels(&without_shadows, &with_shadows, 8);
    println!("vegetation shadow changed pixels: {changed}/{total}");
    assert!(
        changed > 1_000,
        "dense tall grass must cast visible shadows, changed {changed}"
    );
    assert!(
        changed < total * 9 / 10,
        "vegetation shadows must leave some sky/ground unshadowed, changed {changed}/{total}"
    );

    let (mut darker, mut lighter, mut before_sum, mut after_sum) = (0usize, 0usize, 0f64, 0f64);
    for (left, right) in without_shadows
        .as_chunks::<4>()
        .0
        .iter()
        .zip(with_shadows.as_chunks::<4>().0)
    {
        let difference = (0..3)
            .map(|channel| (i32::from(left[channel]) - i32::from(right[channel])).abs())
            .sum::<i32>();
        if difference <= 8 {
            continue;
        }
        let before =
            0.2126 * f64::from(left[0]) + 0.7152 * f64::from(left[1]) + 0.0722 * f64::from(left[2]);
        let after = 0.2126 * f64::from(right[0])
            + 0.7152 * f64::from(right[1])
            + 0.0722 * f64::from(right[2]);
        before_sum += before;
        after_sum += after;
        if after + 1.0 < before {
            darker += 1;
        } else if before + 1.0 < after {
            lighter += 1;
        }
    }
    println!(
        "vegetation shadow pixels darker: {darker}, lighter: {lighter}, mean before/after: {:.2}/{:.2}",
        before_sum / changed.max(1) as f64,
        after_sum / changed.max(1) as f64
    );
    let mean_drop = (before_sum - after_sum) / before_sum.max(1.0);
    println!("vegetation shadow mean luma drop: {:.3}", mean_drop);
    assert!(darker > 800, "vegetation shadows must darken: {darker}");
    assert_eq!(0, lighter, "vegetation shadows must never brighten pixels");
    assert!(
        darker > lighter * 2,
        "vegetation shadow pixels must mostly darken: {darker} darker vs {lighter} lighter"
    );
    assert!(
        (0.10..=0.25).contains(&mean_drop),
        "vegetation shadows must be plausible, mean luma drop {mean_drop:.3}"
    );
    assert!(
        after_sum < before_sum,
        "the changed set must be darker with vegetation shadows"
    );

    // Empty vegetation (max_instances = 0) must be pixel-identical to the same
    // shadowed terrain frame without any vegetation settings.
    renderer
        .render_with_terrain(
            &prepared,
            &view,
            &base.clone().with_shadows(shadow_settings),
        )
        .expect("shadowed terrain without vegetation");
    let shadowed_terrain = renderer
        .read_offscreen_rgba()
        .expect("shadowed terrain readback")
        .2;
    let empty_settings = VegetationSettings {
        max_instances: 0,
        ..tall_shadow_vegetation()
    };
    renderer
        .render_with_terrain(
            &prepared,
            &view,
            &base
                .clone()
                .with_vegetation(empty_settings)
                .with_shadows(shadow_settings),
        )
        .expect("shadowed empty vegetation frame");
    let empty = renderer
        .read_offscreen_rgba()
        .expect("empty vegetation readback")
        .2;
    assert!(!renderer.terrain_vegetation_active());
    assert_eq!(
        shadowed_terrain, empty,
        "empty vegetation must not change the shadowed terrain frame"
    );

    // HDR shares the same CSM and caster instance buffer.
    renderer
        .render_with_terrain_hdr(&prepared, &view, &shadowed, HdrPostSettings::default())
        .expect("HDR vegetated shadowed frame");
    let hdr = renderer.read_offscreen_rgba().expect("HDR readback").2;
    let non_black = non_black_pixels(&hdr);
    let blown_out = blown_out_pixels(&hdr);
    println!("HDR vegetation shadow non-black: {non_black}/{total}, blown out: {blown_out}");
    assert!(
        non_black > total / 4,
        "HDR vegetation shadow frame must not be black: {non_black}/{total}"
    );
    assert!(
        blown_out < total / 4,
        "HDR vegetation shadow frame must not be blown out: {blown_out}/{total}"
    );

    // Camera-relative terrain precision with shadows on stays at 0 changed
    // pixels. Grass is world-anchored and the near field is camera-centred, so
    // this pair intentionally uses terrain-only frames.
    let large = flat_large_terrain();
    let direction = Vec3::new(-1.0, -0.28, 0.0);
    let precision_view = relative_view(direction);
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
        .with_shadows(CsmSettings::default());
        renderer
            .render_with_terrain(&prepared, &view, &frame)
            .expect("precision shadowed terrain frame");
        renderer
            .read_offscreen_rgba()
            .expect("precision shadowed readback")
            .2
    };
    let near_camera = render_precise(&mut renderer, -256.0);
    let far_camera = render_precise(&mut renderer, 15_616.0);
    let precision_changed = changed_pixels(&near_camera, &far_camera, 2);
    println!("camera-relative 16 km with vegetation shadows changed: {precision_changed}");
    assert_eq!(
        0, precision_changed,
        "camera-relative terrain under vegetation shadows must not jitter at 16 km"
    );

    // The default sRGB space path after all vegetation-shadow frames is
    // byte-identical to the first frame.
    renderer
        .render(&prepared, &view)
        .expect("final default frame");
    let final_default = renderer
        .read_offscreen_rgba()
        .expect("final default readback")
        .2;
    assert_eq!(
        baseline, final_default,
        "the default sRGB path must stay identical after vegetation shadows"
    );
}

/// Opt-in PBR + IBL terrain at the same camera as the first probe. Every
/// invariant compares against the simplified terrain or the default space
/// frame, which must stay byte-identical.
fn terrain_ibl_settings() -> IblSettings {
    IblSettings {
        enabled: true,
        sky_color: [0.12, 0.22, 0.42],
        horizon_color: [0.48, 0.52, 0.56],
        ground_color: [0.08, 0.06, 0.04],
        sun_color: [1.0, 0.9, 0.72],
        sun_direction: [0.45, 1.0, 0.3],
        sun_intensity: 10.0,
        intensity: 1.0,
        cubemap_size: 16,
    }
}

#[test]
#[ignore]
fn terrain_pbr_ibl_changes_pixels_and_keeps_default_paths_identical() {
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

    renderer.render(&prepared, &view).expect("baseline frame");
    let baseline = renderer.read_offscreen_rgba().expect("baseline readback").2;

    let terrain = wave_terrain();
    let camera_world = Vec3::new(0.0, 420.0, 1_500.0);
    let view_proj = relative_view(Vec3::ZERO - camera_world);
    let frame = TerrainFrame::new(
        &terrain,
        [
            f64::from(camera_world.x),
            f64::from(camera_world.y),
            f64::from(camera_world.z),
        ],
        view_proj,
        LodCamera::new(camera_world),
    )
    .with_max_chunks(128)
    .with_light(DirectionalLight {
        direction: [0.45, 1.0, 0.3],
        color: [1.0, 0.97, 0.92],
        intensity: 3.5,
        ambient: [0.03, 0.035, 0.045],
    });
    assert!(!frame.pbr_lighting);
    assert!(frame.ibl.is_none());

    // Reference: the original simplified lighting.
    renderer
        .render_with_terrain(&prepared, &view, &frame)
        .expect("simplified terrain frame");
    let simplified = renderer
        .read_offscreen_rgba()
        .expect("simplified readback")
        .2;

    // Merely attaching an IBL bake must not change the default path.
    renderer
        .render_with_terrain(
            &prepared,
            &view,
            &frame.clone().with_ibl_settings(terrain_ibl_settings()),
        )
        .expect("IBL without the PBR flag");
    let ibl_without_pbr = renderer
        .read_offscreen_rgba()
        .expect("IBL-without-PBR readback")
        .2;
    assert_eq!(
        simplified, ibl_without_pbr,
        "IBL must be ignored until with_pbr_lighting(true)"
    );
    assert_eq!(0, renderer.terrain_ibl_uploads());
    assert!(!renderer.terrain_ibl_active());

    // The PBR direct-light branch must visibly differ from the simplified
    // model even without IBL.
    let pbr = frame.clone().with_pbr_lighting(true);
    renderer
        .render_with_terrain(&prepared, &view, &pbr)
        .expect("PBR terrain frame");
    let pbr_pixels = renderer.read_offscreen_rgba().expect("PBR readback").2;
    let pbr_changed = changed_pixels(&simplified, &pbr_pixels, 12);
    println!("PBR terrain changed pixels vs simplified: {pbr_changed}/{total}");
    assert!(
        pbr_changed > 2_000,
        "PBR lighting must visibly change terrain; changed {pbr_changed}"
    );
    assert_eq!(0, renderer.terrain_ibl_uploads());
    assert!(!renderer.terrain_ibl_active());

    // Adding IBL must change the PBR frame again and keep the same bake
    // cached across frames.
    let lit = pbr.clone().with_ibl_settings(terrain_ibl_settings());
    renderer
        .render_with_terrain(&prepared, &view, &lit)
        .expect("PBR + IBL terrain frame");
    let ibl_pixels = renderer
        .read_offscreen_rgba()
        .expect("PBR + IBL readback")
        .2;
    let ibl_changed = changed_pixels(&pbr_pixels, &ibl_pixels, 12);
    let ibl_vs_simplified = changed_pixels(&simplified, &ibl_pixels, 12);
    println!("terrain IBL changed pixels vs PBR: {ibl_changed}/{total}");
    println!("terrain IBL changed pixels vs simplified: {ibl_vs_simplified}/{total}");
    assert!(
        ibl_changed > 500,
        "IBL must visibly change PBR terrain; changed {ibl_changed}"
    );
    assert!(
        ibl_vs_simplified > 2_000,
        "PBR + IBL terrain must differ from simplified terrain; changed {ibl_vs_simplified}"
    );
    assert_eq!(1, renderer.terrain_ibl_uploads());
    assert!(renderer.terrain_ibl_active());

    renderer
        .render_with_terrain(&prepared, &view, &lit)
        .expect("cached PBR + IBL terrain frame");
    assert_eq!(1, renderer.terrain_ibl_uploads());

    // sRGB frame readability: not black, not blown out.
    let non_black = non_black_pixels(&ibl_pixels);
    let blown_out = blown_out_pixels(&ibl_pixels);
    println!("PBR + IBL terrain non-black: {non_black}/{total}, blown out: {blown_out}");
    assert!(
        non_black > total / 4,
        "PBR + IBL terrain must not be black: {non_black}/{total}"
    );
    assert!(
        blown_out < total / 4,
        "PBR + IBL terrain must not be blown out: {blown_out}/{total}"
    );

    // The HDR path shares group 3 and must stay readable after ACES.
    renderer
        .render_with_terrain_hdr(&prepared, &view, &lit, HdrPostSettings::default())
        .expect("HDR PBR + IBL terrain frame");
    let hdr = renderer
        .read_offscreen_rgba()
        .expect("HDR PBR + IBL readback")
        .2;
    let hdr_non_black = non_black_pixels(&hdr);
    let hdr_blown_out = blown_out_pixels(&hdr);
    println!(
        "HDR PBR + IBL terrain non-black: {hdr_non_black}/{total}, blown out: {hdr_blown_out}"
    );
    assert!(
        hdr_non_black > total / 4,
        "HDR PBR + IBL terrain must not be black: {hdr_non_black}/{total}"
    );
    assert!(
        hdr_blown_out < total / 4,
        "HDR PBR + IBL terrain must not be blown out: {hdr_blown_out}/{total}"
    );
    assert_eq!(1, renderer.terrain_ibl_uploads());

    // PBR + IBL still attenuates direct light with terrain self-shadows. Use
    // the ridge scene from the CSM probe and clear the mesh cache afterwards:
    // the cache key is (chunk, lod) and assumes one stable terrain.
    let ridge = ridge_terrain();
    let ridge_camera = Vec3::new(-850.0, 300.0, 350.0);
    let ridge_view_proj = relative_view(Vec3::new(0.0, 60.0, 0.0) - ridge_camera);
    let ridge_frame = TerrainFrame::new(
        &ridge,
        [
            f64::from(ridge_camera.x),
            f64::from(ridge_camera.y),
            f64::from(ridge_camera.z),
        ],
        ridge_view_proj,
        LodCamera::new(ridge_camera),
    )
    .with_max_chunks(256)
    .with_light(DirectionalLight {
        direction: [1.0, 0.28, 0.12],
        color: [1.0, 0.97, 0.92],
        intensity: 3.2,
        ambient: [0.06, 0.07, 0.08],
    })
    .with_pbr_lighting(true)
    .with_ibl_settings(terrain_ibl_settings());
    renderer
        .render_with_terrain(&prepared, &view, &ridge_frame)
        .expect("PBR + IBL ridge frame");
    let ridge_unshadowed = renderer
        .read_offscreen_rgba()
        .expect("PBR + IBL ridge readback")
        .2;
    renderer
        .render_with_terrain(
            &prepared,
            &view,
            &ridge_frame.clone().with_shadows(CsmSettings::default()),
        )
        .expect("PBR + IBL shadowed ridge frame");
    let ridge_shadowed = renderer
        .read_offscreen_rgba()
        .expect("PBR + IBL shadowed ridge readback")
        .2;
    let shadow_changed = changed_pixels(&ridge_unshadowed, &ridge_shadowed, 8);
    let mut shadow_darker = 0;
    for (before, after) in ridge_unshadowed
        .as_chunks::<4>()
        .0
        .iter()
        .zip(ridge_shadowed.as_chunks::<4>().0)
    {
        let difference = (0..3)
            .map(|channel| (i32::from(before[channel]) - i32::from(after[channel])).abs())
            .sum::<i32>();
        if difference <= 8 {
            continue;
        }
        let before_luma = 0.2126 * f64::from(before[0])
            + 0.7152 * f64::from(before[1])
            + 0.0722 * f64::from(before[2]);
        let after_luma = 0.2126 * f64::from(after[0])
            + 0.7152 * f64::from(after[1])
            + 0.0722 * f64::from(after[2]);
        if after_luma + 1.0 < before_luma {
            shadow_darker += 1;
        }
    }
    println!("PBR + IBL shadow changed pixels: {shadow_changed}/{total}, darker: {shadow_darker}");
    assert!(
        shadow_changed > 200,
        "terrain shadows must remain visible with PBR + IBL; changed {shadow_changed}"
    );
    assert!(
        shadow_darker > shadow_changed / 2,
        "PBR + IBL shadow must mostly darken: {shadow_darker}/{shadow_changed}"
    );
    renderer.clear_terrain_cache();

    // Empty terrain with IBL selects the graph variant but opens no pass.
    renderer
        .render_with_terrain(&prepared, &view, &lit.clone().empty())
        .expect("empty PBR + IBL terrain frame");
    let empty = renderer
        .read_offscreen_rgba()
        .expect("empty PBR + IBL readback")
        .2;
    assert_eq!(
        baseline, empty,
        "an empty terrain frame with IBL must not change a single pixel"
    );

    // Returning to the default terrain path must reproduce the simplified
    // frame byte-for-byte and restore the group-3 fallback.
    renderer
        .render_with_terrain(&prepared, &view, &frame)
        .expect("simplified terrain after IBL");
    let simplified_again = renderer
        .read_offscreen_rgba()
        .expect("simplified readback after IBL")
        .2;
    assert_eq!(
        simplified, simplified_again,
        "the default terrain path must stay byte-identical after IBL frames"
    );
    assert!(!renderer.terrain_ibl_active());
    assert_eq!(1, renderer.terrain_ibl_uploads());

    // And the default space path stays identical too.
    renderer
        .render(&prepared, &view)
        .expect("final default frame");
    let final_default = renderer
        .read_offscreen_rgba()
        .expect("final default readback")
        .2;
    assert_eq!(
        baseline, final_default,
        "the default sRGB space path must stay identical after terrain IBL"
    );
}

fn ridge_terrain() -> Terrain {
    let mut config = TerrainConfig::new(4096.0, 16, 16, 150.0, 3).unwrap();
    config.base_segments = 4;
    // A 300 m wide ridge runs along Z with ripples so the grazing sun produces
    // a long, visible shadow on its west slope.
    let heightmap = Heightmap::from_fn(129, 129, |x, z| {
        let distance = (x as f32 - 64.0) / 10.0;
        let ridge = (-distance * distance).exp();
        let ripple = 0.012 * ((x as f32 * 0.7).sin() + (z as f32 * 0.31).cos());
        (0.28 + 0.55 * ridge + ripple).clamp(0.0, 1.0)
    })
    .unwrap();
    Terrain::new(config, heightmap).unwrap()
}

/// Opt-in terrain self-shadows: a ridge under a grazing sun must darken its
/// west slope, empty/disabled frames must stay pixel-identical, and the HDR,
/// camera-relative precision and mesh-cache guarantees must survive.
#[test]
#[ignore]
fn terrain_self_shadows_are_visible_and_keep_the_default_path_identical() {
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

    renderer.render(&prepared, &view).expect("baseline frame");
    let baseline = renderer.read_offscreen_rgba().expect("baseline readback").2;

    let terrain = ridge_terrain();
    let camera_world = Vec3::new(-850.0, 300.0, 350.0);
    let target_world = Vec3::new(0.0, 60.0, 0.0);
    let view_proj = relative_view(target_world - camera_world);
    let base_frame = TerrainFrame::new(
        &terrain,
        [
            f64::from(camera_world.x),
            f64::from(camera_world.y),
            f64::from(camera_world.z),
        ],
        view_proj,
        LodCamera::new(camera_world),
    )
    .with_max_chunks(256)
    .with_light(DirectionalLight {
        // Light comes from +X at ~16 degrees above the horizon: a grazing sun
        // that throws the ridge shadow onto the side facing the camera.
        direction: [1.0, 0.28, 0.12],
        color: [1.0, 0.97, 0.92],
        intensity: 3.2,
        ambient: [0.06, 0.07, 0.08],
    });
    let shadowed = base_frame.clone().with_shadows(CsmSettings::default());
    assert!(base_frame.shadows.is_none());
    assert_eq!(4, shadowed.shadow_csm_frame().unwrap().cascade_count);

    // Empty terrain with shadows enabled selects the graph variant but opens
    // no pass and must leave every pixel untouched.
    renderer
        .render_with_terrain(&prepared, &view, &shadowed.clone().empty())
        .expect("empty shadowed terrain frame");
    let empty = renderer
        .read_offscreen_rgba()
        .expect("empty shadowed readback")
        .2;
    assert_eq!(
        baseline, empty,
        "an empty terrain frame with shadows must not change a single pixel"
    );

    // Unshadowed and shadowed ridge, same light and camera.
    renderer
        .render_with_terrain(&prepared, &view, &base_frame)
        .expect("unshadowed ridge frame");
    let unshadowed = renderer
        .read_offscreen_rgba()
        .expect("unshadowed ridge readback")
        .2;
    renderer
        .render_with_terrain(&prepared, &view, &shadowed)
        .expect("shadowed ridge frame");
    let with_shadows = renderer
        .read_offscreen_rgba()
        .expect("shadowed ridge readback")
        .2;
    let shadow_changed = changed_pixels(&unshadowed, &with_shadows, 8);
    println!("terrain self-shadow changed pixels: {shadow_changed}/{total}");
    assert!(
        shadow_changed > 500,
        "the ridge shadow must be visible; changed {shadow_changed} pixels"
    );
    assert!(
        shadow_changed < total / 2,
        "terrain shadows must stay local; changed {shadow_changed}/{total}"
    );

    // On the pixels that changed, the shadowed image must be darker: count
    // per-pixel luminance changes and compare the means of the changed set.
    let (mut darker, mut lighter, mut before_sum, mut after_sum) = (0usize, 0usize, 0f64, 0f64);
    for (left, right) in unshadowed
        .as_chunks::<4>()
        .0
        .iter()
        .zip(with_shadows.as_chunks::<4>().0)
    {
        let difference = (0..3)
            .map(|channel| (i32::from(left[channel]) - i32::from(right[channel])).abs())
            .sum::<i32>();
        if difference <= 8 {
            continue;
        }
        let before =
            0.2126 * f64::from(left[0]) + 0.7152 * f64::from(left[1]) + 0.0722 * f64::from(left[2]);
        let after = 0.2126 * f64::from(right[0])
            + 0.7152 * f64::from(right[1])
            + 0.0722 * f64::from(right[2]);
        before_sum += before;
        after_sum += after;
        if after + 1.0 < before {
            darker += 1;
        } else if before + 1.0 < after {
            lighter += 1;
        }
    }
    println!(
        "shadow pixels darker: {darker}, lighter: {lighter}, mean before/after: {:.2}/{:.2}",
        before_sum / shadow_changed.max(1) as f64,
        after_sum / shadow_changed.max(1) as f64
    );
    assert!(darker > 300, "the shadowed side must darken: {darker}");
    assert!(
        darker > lighter * 2,
        "shadow pixels must mostly darken: {darker} darker vs {lighter} lighter"
    );
    assert!(
        after_sum < before_sum,
        "the changed set must be darker with shadows"
    );

    // HDR path uses the same shadow group and must stay readable.
    renderer
        .render_with_terrain_hdr(&prepared, &view, &shadowed, HdrPostSettings::default())
        .expect("HDR shadowed ridge frame");
    let hdr = renderer
        .read_offscreen_rgba()
        .expect("HDR shadow readback")
        .2;
    let non_black = non_black_pixels(&hdr);
    let blown_out = blown_out_pixels(&hdr);
    println!("HDR shadowed terrain non-black: {non_black}/{total}, blown out: {blown_out}");
    assert!(
        non_black > total / 4,
        "HDR shadowed terrain must not be black: {non_black}/{total}"
    );
    assert!(
        blown_out < total / 4,
        "HDR shadowed terrain must not be blown out: {blown_out}"
    );

    // Camera-relative 16 km precision with shadows enabled: identical relative
    // view from two chunk-aligned cameras must rasterise identically.
    let large = flat_large_terrain();
    let direction = Vec3::new(-1.0, -0.28, 0.0);
    let precision_view = relative_view(direction);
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
        .with_shadows(CsmSettings::default());
        renderer
            .render_with_terrain(&prepared, &view, &frame)
            .expect("precision shadowed terrain frame");
        renderer
            .read_offscreen_rgba()
            .expect("precision shadowed readback")
            .2
    };
    let near_camera = render_precise(&mut renderer, -256.0);
    let far_camera = render_precise(&mut renderer, 15_616.0);
    let precision_changed = changed_pixels(&near_camera, &far_camera, 2);
    println!("camera-relative 16 km with shadows changed pixels: {precision_changed}");
    assert!(
        precision_changed <= 16,
        "camera-relative shadows must not jitter at 15.9 km, changed {precision_changed}"
    );

    // Camera movement must still reuse cached chunk meshes when shadows are on.
    renderer.clear_terrain_cache();
    let builds_before = renderer.terrain_mesh_builds();
    let cache_view = relative_view(Vec3::new(0.2, -1.0, 0.2));
    let render_moved = |renderer: &mut WgpuRenderer, camera_x: f32| {
        let camera = Vec3::new(camera_x, 500.0, camera_x);
        let frame = TerrainFrame::new(
            &terrain,
            [
                f64::from(camera.x),
                f64::from(camera.y),
                f64::from(camera.z),
            ],
            cache_view,
            LodCamera::new(camera),
        )
        .without_frustum()
        .with_max_lod(0)
        .with_max_chunks(1)
        .with_shadows(CsmSettings::default());
        renderer
            .render_with_terrain(&prepared, &view, &frame)
            .expect("moved shadowed terrain frame");
        renderer
            .read_offscreen_rgba()
            .expect("moved shadowed readback")
            .2
    };
    let _ = render_moved(&mut renderer, 40.0);
    let builds_after_first = renderer.terrain_mesh_builds();
    let _ = render_moved(&mut renderer, 80.0);
    let builds_after_second = renderer.terrain_mesh_builds();
    assert_eq!(
        builds_before + 1,
        builds_after_first,
        "the first moved shadowed frame uploads exactly one chunk mesh"
    );
    assert_eq!(
        builds_after_first, builds_after_second,
        "camera movement must reuse the cached chunk mesh with shadows enabled"
    );

    // The default path after terrain + HDR + shadows stays byte-identical.
    renderer
        .render(&prepared, &view)
        .expect("final default frame");
    let final_default = renderer
        .read_offscreen_rgba()
        .expect("final default readback")
        .2;
    assert_eq!(
        baseline, final_default,
        "the default path must stay identical after shadowed terrain frames"
    );
}

/// Optional detail normal maps: they must visibly perturb both lighting
/// branches, keep the default terrain/space frames byte-identical, stay
/// readable in HDR and preserve camera-relative precision at 16 km.
#[test]
#[ignore]
fn terrain_normal_maps_change_pixels_and_keep_defaults_identical() {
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

    renderer.render(&prepared, &view).expect("baseline frame");
    let baseline = renderer.read_offscreen_rgba().expect("baseline readback").2;

    let terrain = wave_terrain();
    let camera_world = Vec3::new(0.0, 420.0, 1_500.0);
    let view_proj = relative_view(Vec3::ZERO - camera_world);
    let frame = TerrainFrame::new(
        &terrain,
        [
            f64::from(camera_world.x),
            f64::from(camera_world.y),
            f64::from(camera_world.z),
        ],
        view_proj,
        LodCamera::new(camera_world),
    )
    .with_max_chunks(128)
    .with_material(oncraft_wgpu_renderer::TerrainMaterial {
        // Larger texels than the default make the detail normals visible at
        // the probe distance without touching production settings.
        uv_scale: 4.0,
        ..oncraft_wgpu_renderer::TerrainMaterial::default()
    })
    .with_light(DirectionalLight {
        direction: [0.35, 1.0, 0.25],
        color: [1.0, 0.97, 0.92],
        intensity: 3.0,
        ambient: [0.05, 0.06, 0.07],
    });
    assert!(frame.normal_maps.is_none());

    // Reference: the default terrain uses the geometric normal.
    renderer
        .render_with_terrain(&prepared, &view, &frame)
        .expect("terrain without normal maps");
    let plain = renderer.read_offscreen_rgba().expect("plain readback").2;
    assert_eq!(0, renderer.terrain_normal_map_uploads());
    assert!(!renderer.terrain_normal_maps_bound());

    // Detail normals must visibly change the simplified lighting branch.
    let normals = TerrainNormalMaps::default();
    let normal_frame = frame.clone().with_normal_maps(&normals);
    renderer
        .render_with_terrain(&prepared, &view, &normal_frame)
        .expect("normal-mapped terrain frame");
    let lit = renderer
        .read_offscreen_rgba()
        .expect("normal-mapped readback")
        .2;
    let changed = changed_pixels(&plain, &lit, 10);
    println!("normal maps changed pixels vs plain: {changed}/{total}");
    assert!(
        changed > 2_000,
        "detail normals must visibly change simplified terrain; changed {changed}"
    );
    assert!(
        changed < total * 9 / 10,
        "detail normals must stay local to terrain; changed {changed}/{total}"
    );
    assert_eq!(1, renderer.terrain_normal_map_uploads());
    assert_eq!(Some(normals.id()), renderer.terrain_normal_map_id());
    assert!(renderer.terrain_normal_maps_bound());

    // Same id reuses the GPU array.
    renderer
        .render_with_terrain(&prepared, &view, &normal_frame)
        .expect("cached normal-mapped terrain frame");
    assert_eq!(1, renderer.terrain_normal_map_uploads());

    // PBR branch uses the perturbed normal too.
    let pbr = frame.clone().with_pbr_lighting(true);
    renderer
        .render_with_terrain(&prepared, &view, &pbr)
        .expect("PBR terrain without normal maps");
    let pbr_plain = renderer
        .read_offscreen_rgba()
        .expect("PBR plain readback")
        .2;
    let pbr_normal = pbr.clone().with_normal_maps(&normals);
    renderer
        .render_with_terrain(&prepared, &view, &pbr_normal)
        .expect("PBR terrain with normal maps");
    let pbr_lit = renderer
        .read_offscreen_rgba()
        .expect("PBR normal readback")
        .2;
    let pbr_changed = changed_pixels(&pbr_plain, &pbr_lit, 10);
    println!("normal maps changed PBR pixels: {pbr_changed}/{total}");
    assert!(
        pbr_changed > 2_000,
        "detail normals must visibly change PBR terrain; changed {pbr_changed}"
    );

    // Albedo + normal maps coexist without re-uploading the shared arrays and
    // remain readable in the default sRGB path.
    let textures = TerrainTextures::default();
    let combined = normal_frame.clone().with_textures(&textures);
    renderer
        .render_with_terrain(&prepared, &view, &combined)
        .expect("textured and normal-mapped terrain frame");
    let combined_pixels = renderer.read_offscreen_rgba().expect("combined readback").2;
    let combined_non_black = non_black_pixels(&combined_pixels);
    let combined_blown_out = blown_out_pixels(&combined_pixels);
    println!(
        "textured + normal terrain non-black: {combined_non_black}/{total}, blown out: {combined_blown_out}"
    );
    assert!(
        combined_non_black > total / 4,
        "textured + normal terrain must not be black: {combined_non_black}/{total}"
    );
    assert!(
        combined_blown_out < total / 4,
        "textured + normal terrain must not be blown out: {combined_blown_out}"
    );
    assert_eq!(1, renderer.terrain_texture_uploads());
    assert_eq!(1, renderer.terrain_normal_map_uploads());

    // HDR with detail normals stays readable after ACES.
    renderer
        .render_with_terrain_hdr(&prepared, &view, &combined, HdrPostSettings::default())
        .expect("HDR textured and normal-mapped terrain frame");
    let hdr = renderer
        .read_offscreen_rgba()
        .expect("HDR normal readback")
        .2;
    let hdr_non_black = non_black_pixels(&hdr);
    let hdr_blown_out = blown_out_pixels(&hdr);
    println!("HDR normal terrain non-black: {hdr_non_black}/{total}, blown out: {hdr_blown_out}");
    assert!(
        hdr_non_black > total / 4,
        "HDR normal terrain must not be black: {hdr_non_black}/{total}"
    );
    assert!(
        hdr_blown_out < total / 4,
        "HDR normal terrain must not be blown out: {hdr_blown_out}"
    );
    assert_eq!(1, renderer.terrain_normal_map_uploads());

    // An empty frame with normal maps opens no pass.
    renderer
        .render_with_terrain(&prepared, &view, &combined.clone().empty())
        .expect("empty normal-mapped terrain frame");
    let empty = renderer
        .read_offscreen_rgba()
        .expect("empty normal readback")
        .2;
    assert_eq!(
        baseline, empty,
        "an empty terrain frame with normal maps must not change a single pixel"
    );

    // Camera-relative precision with normal maps: the same relative view at
    // two chunk-aligned 16 km positions must rasterise identically.
    let large = flat_large_terrain();
    let direction = Vec3::new(-1.0, -0.28, 0.0);
    let precision_view = relative_view(direction);
    let tiny_normals = TerrainNormalMaps::default();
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
        .with_normal_maps(&tiny_normals);
        renderer
            .render_with_terrain(&prepared, &view, &frame)
            .expect("precision normal terrain frame");
        renderer
            .read_offscreen_rgba()
            .expect("precision normal readback")
            .2
    };
    let near_camera = render_precise(&mut renderer, -256.0);
    let far_camera = render_precise(&mut renderer, 15_616.0);
    let precision_changed = changed_pixels(&near_camera, &far_camera, 2);
    println!("camera-relative 16 km with normal maps changed pixels: {precision_changed}");
    assert_eq!(
        0, precision_changed,
        "camera-relative detail normals must not jitter at 16 km"
    );

    // The default terrain frame without normal maps is still byte-identical,
    // and so is the default space path.
    renderer
        .render_with_terrain(&prepared, &view, &frame)
        .expect("plain terrain after normal maps");
    let plain_again = renderer
        .read_offscreen_rgba()
        .expect("plain readback after normal maps")
        .2;
    assert_eq!(
        plain, plain_again,
        "the default terrain path must stay byte-identical after normal maps"
    );
    assert!(!renderer.terrain_normal_maps_bound());

    renderer
        .render(&prepared, &view)
        .expect("final default frame");
    let final_default = renderer
        .read_offscreen_rgba()
        .expect("final default readback")
        .2;
    assert_eq!(
        baseline, final_default,
        "the default space path must stay identical after normal maps"
    );
}

/// Water probe settings: a low plane that covers the valleys of `wave_terrain`
/// but is occluded by its ridges, plus moderate waves and the default colours.
fn water_settings() -> WaterSettings {
    WaterSettings {
        enabled: true,
        water_level: 60.0,
        radius: 1_024.0,
        outer_radius: 16_384.0,
        lod_rings: 4,
        grid_quads: 128,
        deep_color: [0.012, 0.055, 0.095],
        shallow_color: [0.055, 0.24, 0.28],
        refraction_depth: 6.0,
        refraction_strength: 0.8,
        foam_thickness: 3.0,
        foam_strength: 0.6,
        foam_color: [0.80, 0.88, 0.92],
        opacity: 0.85,
        wave_amplitude: 0.8,
        wave_frequency: 0.08,
        wave_speed: 1.2,
        fresnel_strength: 1.0,
        fresnel_base: 0.02,
        fresnel_power: 5.0,
        reflection_strength: 1.15,
        sun_specular: 1.5,
        scene_reflection_strength: 0.85,
        scene_refraction_strength: 0.6,
        fog_density: 0.00035,
        fog_height_falloff: 0.0009,
    }
}

/// The same water without the new depth-aware response: no thin-water alpha
/// ramp, no shallow tint fade and no foam. Used to prove the effects change
/// pixels relative to plain water.
fn plain_water_settings() -> WaterSettings {
    WaterSettings {
        refraction_strength: 0.0,
        foam_strength: 0.0,
        ..water_settings()
    }
}

/// The same water without screen-space colour reflection/refraction. The
/// resolve copy still runs (so the bind layout is identical); only the shader
/// weights are zero. Used to prove SSR changes pixels.
fn ssr_off_water_settings() -> WaterSettings {
    WaterSettings {
        scene_reflection_strength: 0.0,
        scene_refraction_strength: 0.0,
        ..water_settings()
    }
}

/// Old-style single uniform ring ending at 1 km, for the LOD comparison.
fn short_lod_water_settings() -> WaterSettings {
    WaterSettings {
        radius: 512.0,
        outer_radius: 512.0,
        lod_rings: 1,
        ..water_settings()
    }
}

/// The opt-in water pass must change visible terrain pixels, be occluded when
/// the plane is below the ground, stay readable in HDR, leave disabled/empty
/// frames pixel-identical, preserve the default sRGB space path and keep the
/// camera-relative 16 km pair at 0 changed pixels (flat water isolates geometry
/// precision from world-anchored wave phases).
#[test]
#[ignore]
fn terrain_water_changes_pixels_and_keeps_default_paths_identical() {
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

    renderer.render(&prepared, &view).expect("baseline frame");
    let baseline = renderer.read_offscreen_rgba().expect("baseline readback").2;

    let terrain = wave_terrain();
    // World coordinates span [-2048, 2048]; keep the camera and the 1 km water
    // radius inside the world.
    let camera = Vec3::new(0.0, 420.0, 1_500.0);
    let target = Vec3::new(0.0, 0.0, 500.0);
    let view_proj = relative_view(target - camera);
    let plain = TerrainFrame::new(
        &terrain,
        [
            f64::from(camera.x),
            f64::from(camera.y),
            f64::from(camera.z),
        ],
        view_proj,
        LodCamera::new(camera),
    )
    .without_frustum()
    .with_max_chunks(256);

    // Terrain-only reference.
    renderer
        .render_with_terrain(&prepared, &view, &plain)
        .expect("terrain frame without water");
    let terrain_only = renderer
        .read_offscreen_rgba()
        .expect("terrain-only readback")
        .2;
    assert!(!renderer.terrain_water_active());
    assert_eq!(0, renderer.terrain_water_vertices());

    // Partial water: valleys are covered, ridges stay above the surface.
    let watered = plain.clone().with_water(water_settings());
    renderer
        .render_with_terrain(&prepared, &view, &watered)
        .expect("watered terrain frame");
    let with_water = renderer.read_offscreen_rgba().expect("water readback").2;
    assert!(renderer.terrain_water_active());
    let vertices = renderer.terrain_water_vertices();
    let indices = renderer.terrain_water_indices();
    let quads = renderer.terrain_water_grid_quads();
    println!("water grid: {quads}x{quads} quads, {vertices} vertices, {indices} indices");
    assert_eq!(16_641, vertices);
    assert_eq!(98_304, indices);
    assert_eq!(128, quads);
    let changed = changed_pixels(&terrain_only, &with_water, 8);
    println!("water changed pixels: {changed}/{total}");
    assert!(
        changed > 2_000,
        "water must cover visible low ground, changed {changed}"
    );

    // Depth-aware refraction/foam must be visible against the same plane with
    // the old constant-opacity response.
    let plain_water = plain.clone().with_water(plain_water_settings());
    renderer
        .render_with_terrain(&prepared, &view, &plain_water)
        .expect("plain water frame");
    let plain_water_pixels = renderer
        .read_offscreen_rgba()
        .expect("plain water readback")
        .2;
    let refracted_changed = changed_pixels(&plain_water_pixels, &with_water, 8);
    println!("depth-aware refraction/foam changed pixels vs plain water: {refracted_changed}");
    assert!(
        refracted_changed > 1_000,
        "depth-aware refraction/foam must change visible water, changed {refracted_changed}"
    );

    // Below-ground plane: the shared depth buffer hides every fragment.
    let hidden = plain.clone().with_water(WaterSettings {
        water_level: 10.0,
        radius: 1_024.0,
        outer_radius: 1_024.0,
        ..water_settings()
    });
    renderer
        .render_with_terrain(&prepared, &view, &hidden)
        .expect("subterranean water frame");
    let hidden_pixels = renderer.read_offscreen_rgba().expect("hidden readback").2;
    assert!(renderer.terrain_water_active());
    let hidden_changed = changed_pixels(&terrain_only, &hidden_pixels, 2);
    println!("water below terrain changed pixels: {hidden_changed}");
    assert_eq!(
        0, hidden_changed,
        "water below the terrain must be fully occluded"
    );

    // Above-ground plane: water is in front of the terrain and changes it.
    let flooded = plain.clone().with_water(WaterSettings {
        water_level: 200.0,
        radius: 1_024.0,
        outer_radius: 1_024.0,
        ..water_settings()
    });
    renderer
        .render_with_terrain(&prepared, &view, &flooded)
        .expect("flooded terrain frame");
    let flooded_pixels = renderer.read_offscreen_rgba().expect("flooded readback").2;
    let flooded_changed = changed_pixels(&terrain_only, &flooded_pixels, 8);
    println!("water above terrain changed pixels: {flooded_changed}");
    assert!(
        flooded_changed > 20_000,
        "water above the terrain must visibly cover it, changed {flooded_changed}"
    );

    // HDR uses the second water pipeline and stays readable.
    renderer
        .render_with_terrain_hdr(&prepared, &view, &watered, HdrPostSettings::default())
        .expect("HDR watered terrain frame");
    let hdr = renderer
        .read_offscreen_rgba()
        .expect("HDR water readback")
        .2;
    let non_black = non_black_pixels(&hdr);
    let blown_out = blown_out_pixels(&hdr);
    println!("HDR water non-black: {non_black}/{total}, blown out: {blown_out}");
    assert!(
        non_black > total / 4,
        "HDR water frame must not be black: {non_black}/{total}"
    );
    assert!(
        blown_out < total / 4,
        "HDR water frame must not be blown out: {blown_out}/{total}"
    );

    // Disabled water and an empty water-enabled terrain frame are identical.
    renderer
        .render_with_terrain(
            &prepared,
            &view,
            &plain.clone().with_water(WaterSettings {
                enabled: false,
                ..water_settings()
            }),
        )
        .expect("disabled water frame");
    let disabled = renderer
        .read_offscreen_rgba()
        .expect("disabled water readback")
        .2;
    assert_eq!(
        terrain_only, disabled,
        "disabled water must not change a single pixel"
    );
    assert!(!renderer.terrain_water_active());

    renderer
        .render_with_terrain(&prepared, &view, &watered.clone().empty())
        .expect("empty watered frame");
    let empty = renderer
        .read_offscreen_rgba()
        .expect("empty water readback")
        .2;
    assert_eq!(
        baseline, empty,
        "empty terrain with water must not change a single pixel"
    );

    // Camera-relative precision: flat water (amplitude 0) at two 16 km camera
    // positions must be byte-identical. Waves are world-anchored, so their
    // phase legitimately changes between distant worlds; the geometry packing
    // is covered separately by the CPU test.
    let large = flat_large_terrain();
    let precision_view = relative_view(Vec3::new(-1.0, -0.28, 0.0));
    let flat_water = WaterSettings {
        enabled: true,
        water_level: 25.0,
        radius: 1_024.0,
        grid_quads: 32,
        // Foam is world-anchored like the waves, so two different 16 km worlds
        // legitimately show different foam. Disable it here to isolate the
        // camera-relative geometry/depth reconstruction.
        wave_amplitude: 0.0,
        foam_strength: 0.0,
        ..WaterSettings::default()
    };
    let render_precision = |renderer: &mut WgpuRenderer, camera_x: f32| {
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
        .with_water(flat_water);
        renderer
            .render_with_terrain(&prepared, &view, &frame)
            .expect("precision water frame");
        renderer
            .read_offscreen_rgba()
            .expect("precision water readback")
            .2
    };
    let near_camera = render_precision(&mut renderer, -256.0);
    let far_camera = render_precision(&mut renderer, 15_616.0);
    let precision_changed = changed_pixels(&near_camera, &far_camera, 2);
    println!("camera-relative 16 km water changed pixels: {precision_changed}");
    assert_eq!(
        0, precision_changed,
        "camera-relative water must not jitter at 16 km"
    );

    // The default sRGB space path after all water frames is unchanged.
    renderer
        .render(&prepared, &view)
        .expect("final default frame");
    let final_default = renderer
        .read_offscreen_rgba()
        .expect("final default readback")
        .2;
    assert_eq!(
        baseline, final_default,
        "the default path must stay identical after water frames"
    );
    assert!(!renderer.terrain_water_active());
}

/// SSR/refraction and graded LOD probe.
///
/// Proves the resolved scene colour changes water pixels against the same water
/// with zero SSR weights, that the LOD mesh extends the plane beyond the old
/// hard radius without changing topology counts, and re-checks the occlusion,
/// HDR, disabled/empty, 16 km and default-path invariants with SSR enabled.
#[test]
#[ignore]
fn terrain_water_ssr_refraction_and_lod_change_pixels_without_feedback() {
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

    renderer.render(&prepared, &view).expect("baseline frame");
    let baseline = renderer.read_offscreen_rgba().expect("baseline readback").2;

    let terrain = wave_terrain();
    let camera = Vec3::new(0.0, 420.0, 1_500.0);
    let target = Vec3::new(0.0, 0.0, 500.0);
    let view_proj = relative_view(target - camera);
    let plain = TerrainFrame::new(
        &terrain,
        [
            f64::from(camera.x),
            f64::from(camera.y),
            f64::from(camera.z),
        ],
        view_proj,
        LodCamera::new(camera),
    )
    .without_frustum()
    .with_max_chunks(256);

    renderer
        .render_with_terrain(&prepared, &view, &plain)
        .expect("terrain-only frame");
    let terrain_only = renderer
        .read_offscreen_rgba()
        .expect("terrain-only readback")
        .2;

    // Same plane with SSR weights off. The resolve copy still runs, which keeps
    // the bind layout identical; only the colour contribution differs.
    renderer
        .render_with_terrain(
            &prepared,
            &view,
            &plain.clone().with_water(ssr_off_water_settings()),
        )
        .expect("plain water frame");
    let plain_water = renderer
        .read_offscreen_rgba()
        .expect("plain water readback")
        .2;
    assert!(renderer.terrain_water_active());
    assert!(
        renderer.terrain_water_scene_resolve_active(),
        "the sRGB scene colour must resolve before water"
    );
    assert_eq!([WIDTH, HEIGHT], renderer.terrain_water_scene_resolve_size());

    let ssr = plain.clone().with_water(water_settings());
    renderer
        .render_with_terrain(&prepared, &view, &ssr)
        .expect("SSR water frame");
    let ssr_pixels = renderer.read_offscreen_rgba().expect("SSR readback").2;
    assert!(renderer.terrain_water_active());
    assert!(renderer.terrain_water_scene_resolve_active());
    let ssr_changed = changed_pixels(&plain_water, &ssr_pixels, 8);
    println!("SSR/refraction changed pixels vs plain water: {ssr_changed}/{total}");
    assert!(
        ssr_changed > 1_000,
        "SSR/refraction must visibly change water, changed {ssr_changed}"
    );

    // Graded LOD extends the same 128×128 topology far past the old 1 km edge.
    let short = plain.clone().with_water(short_lod_water_settings());
    renderer
        .render_with_terrain(&prepared, &view, &short)
        .expect("short LOD water frame");
    let short_pixels = renderer
        .read_offscreen_rgba()
        .expect("short LOD readback")
        .2;
    let lod_changed = changed_pixels(&short_pixels, &ssr_pixels, 8);
    println!("graded water LOD changed pixels vs a 1 km uniform ring: {lod_changed}/{total}");
    assert!(
        lod_changed > 2_000,
        "the graded mesh must extend water beyond the old radius, changed {lod_changed}"
    );
    assert_eq!(16_641, renderer.terrain_water_vertices());
    assert_eq!(98_304, renderer.terrain_water_indices());
    assert_eq!(128, renderer.terrain_water_grid_quads());

    // Below-ground plane constrained to the old radius: the shared depth buffer
    // hides every fragment, including with SSR on.
    renderer
        .render_with_terrain(
            &prepared,
            &view,
            &plain.clone().with_water(WaterSettings {
                water_level: 10.0,
                radius: 1_024.0,
                outer_radius: 1_024.0,
                ..water_settings()
            }),
        )
        .expect("subterranean SSR water frame");
    let hidden = renderer.read_offscreen_rgba().expect("hidden readback").2;
    let hidden_changed = changed_pixels(&terrain_only, &hidden, 2);
    println!("SSR water below terrain changed pixels: {hidden_changed}");
    assert_eq!(
        0, hidden_changed,
        "water below the terrain must stay fully occluded with SSR"
    );

    // Above-ground plane: water is in front of the terrain and changes it.
    renderer
        .render_with_terrain(
            &prepared,
            &view,
            &plain.clone().with_water(WaterSettings {
                water_level: 200.0,
                radius: 1_024.0,
                outer_radius: 1_024.0,
                ..water_settings()
            }),
        )
        .expect("flooded SSR water frame");
    let flooded = renderer.read_offscreen_rgba().expect("flooded readback").2;
    let flooded_changed = changed_pixels(&terrain_only, &flooded, 8);
    println!("SSR water above terrain changed pixels: {flooded_changed}");
    assert!(
        flooded_changed > 20_000,
        "water above the terrain must visibly cover it, changed {flooded_changed}"
    );

    // HDR resolves Rgba16Float and stays readable.
    renderer
        .render_with_terrain_hdr(&prepared, &view, &ssr, HdrPostSettings::default())
        .expect("HDR SSR water frame");
    let hdr = renderer.read_offscreen_rgba().expect("HDR readback").2;
    let non_black = non_black_pixels(&hdr);
    let blown_out = blown_out_pixels(&hdr);
    println!("HDR SSR water non-black: {non_black}/{total}, blown out: {blown_out}");
    assert!(
        non_black > total / 4,
        "HDR SSR water frame must not be black: {non_black}/{total}"
    );
    assert!(
        blown_out < total / 4,
        "HDR SSR water frame must not be blown out: {blown_out}/{total}"
    );

    // Disabled water and an empty water-enabled terrain frame stay identical.
    renderer
        .render_with_terrain(
            &prepared,
            &view,
            &plain.clone().with_water(WaterSettings {
                enabled: false,
                ..water_settings()
            }),
        )
        .expect("disabled SSR water frame");
    let disabled = renderer.read_offscreen_rgba().expect("disabled readback").2;
    assert_eq!(
        terrain_only, disabled,
        "disabled water must not change a single pixel"
    );
    assert!(!renderer.terrain_water_active());

    renderer
        .render_with_terrain(&prepared, &view, &ssr.clone().empty())
        .expect("empty SSR water frame");
    let empty = renderer.read_offscreen_rgba().expect("empty readback").2;
    assert_eq!(
        baseline, empty,
        "empty terrain with SSR water must not change a single pixel"
    );

    // Camera-relative 16 km: flat water with SSR on is byte-identical between
    // two distant cameras with the same relative view.
    let large = flat_large_terrain();
    let precision_view = relative_view(Vec3::new(-1.0, -0.28, 0.0));
    let flat_water = WaterSettings {
        enabled: true,
        water_level: 25.0,
        radius: 1_024.0,
        outer_radius: 8_192.0,
        grid_quads: 32,
        wave_amplitude: 0.0,
        foam_strength: 0.0,
        scene_reflection_strength: 0.85,
        scene_refraction_strength: 0.6,
        ..WaterSettings::default()
    };
    let render_precision = |renderer: &mut WgpuRenderer, camera_x: f32| {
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
        .with_water(flat_water);
        renderer
            .render_with_terrain(&prepared, &view, &frame)
            .expect("precision SSR water frame");
        renderer
            .read_offscreen_rgba()
            .expect("precision SSR readback")
            .2
    };
    let near_camera = render_precision(&mut renderer, -256.0);
    let far_camera = render_precision(&mut renderer, 15_616.0);
    let precision_changed = changed_pixels(&near_camera, &far_camera, 2);
    println!("camera-relative 16 km SSR water changed pixels: {precision_changed}");
    assert_eq!(
        0, precision_changed,
        "camera-relative SSR water must not jitter at 16 km"
    );

    // The default sRGB space path after all SSR water frames is unchanged.
    renderer
        .render(&prepared, &view)
        .expect("final default frame");
    let final_default = renderer
        .read_offscreen_rgba()
        .expect("final default readback")
        .2;
    assert_eq!(
        baseline, final_default,
        "the default path must stay identical after SSR water frames"
    );
    assert!(!renderer.terrain_water_active());
}
