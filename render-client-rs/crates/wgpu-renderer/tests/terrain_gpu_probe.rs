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
    HdrPostSettings, NativeBackend, RendererOptions, TerrainFrame, TerrainTextures, WgpuRenderer,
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
