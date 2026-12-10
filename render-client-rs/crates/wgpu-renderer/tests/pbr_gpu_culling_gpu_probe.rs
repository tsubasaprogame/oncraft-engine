//! Real-adapter probe for the opt-in GPU-driven PBR culling path.
//!
//! Renders the same deterministic cube/sphere scene twice — once with the CPU
//! frustum path and once with the compute cull + indexed-indirect draw — and
//! checks:
//!
//! * the GPU path is active and dispatches the expected workgroup count;
//! * the GPU-written indirect arguments are plausible per batch
//!   (`index_count` matches the cube/sphere meshes, counts inside the budget);
//! * both compact lists contain exactly the CPU-visible instance count;
//! * the two frames differ by at most the documented rounding tolerance;
//! * the CPU path is byte-identical when rendered again afterwards.
//!
//! `#[ignore]`: requires a real Vulkan adapter. Run:
//! `cargo test -p oncraft-wgpu-renderer --test pbr_gpu_culling_gpu_probe -- --ignored --nocapture`

use glam::{Mat4, Vec3};
use oncraft_client_core::{CameraView, PreparedFrame, ViewDescription};
use oncraft_wgpu_renderer::{
    cube_mesh, sphere_mesh, Material, NativeBackend, PbrDraw, PbrFrame, RendererOptions,
    WgpuRenderer, PBR_CULLING_WORKGROUP_SIZE,
};

const WIDTH: u32 = 640;
const HEIGHT: u32 = 480;

/// Documented GPU/CPU tolerance. The compact list is byte-identical and both
/// frames use the same pipeline, so this only absorbs driver-level rasterisation
/// rounding between `draw_indexed` and `draw_indexed_indirect`.
const PIXEL_TOLERANCE: usize = 8;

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

fn material() -> Material {
    Material::new([0.55, 0.5, 0.7, 1.0], 0.1, 0.55, [0.0; 3])
}

/// Deterministic mixed cube/sphere props: a grid around the target plus a row
/// behind the eye so the frustum has something to reject.
fn scene() -> PbrFrame {
    let camera = &view().current;
    let target = camera.target();
    let eye = camera.eye();
    let forward = (target - eye).normalize_or_zero();
    let right = forward.cross(Vec3::Y).normalize_or_zero();
    let mut draws = Vec::new();
    for row in 0..8 {
        for column in 0..8 {
            let offset = right * (column as f32 - 3.5) * 2.5
                + Vec3::Y * (row as f32 - 3.5) * 1.5
                + Vec3::Z * (row as f32 * 0.1);
            let position = target + offset;
            if (row + column) % 2 == 0 {
                draws.push(PbrDraw::cube(
                    Mat4::from_translation(position) * Mat4::from_scale(Vec3::splat(0.7)),
                    material(),
                ));
            } else {
                draws.push(PbrDraw::sphere(
                    Mat4::from_translation(position) * Mat4::from_scale(Vec3::splat(0.7)),
                    material(),
                ));
            }
        }
    }
    for index in 0..16 {
        let position = eye - forward * (80.0 + index as f32 * 3.0) + right * index as f32;
        draws.push(PbrDraw::cube(
            Mat4::from_translation(position) * Mat4::from_scale(Vec3::splat(0.7)),
            material(),
        ));
    }
    PbrFrame::with_draws(Default::default(), draws).with_frustum_culling(true)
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

#[test]
#[ignore]
fn gpu_pbr_culling_matches_cpu_visibility_and_pixels() {
    let Ok(mut renderer) = WgpuRenderer::new_headless(
        RendererOptions {
            requested_backend: NativeBackend::Vulkan,
            model_dir: None,
            sky_dir: None,
            ..RendererOptions::default()
        },
        WIDTH,
        HEIGHT,
    ) else {
        println!("skipping GPU PBR culling probe: no Vulkan adapter");
        return;
    };

    let prepared = PreparedFrame::default();
    let view = view();

    // CPU reference frame.
    let cpu_frame = scene();
    renderer
        .render_with_pbr(&prepared, &view, &cpu_frame)
        .expect("CPU-culled PBR frame");
    let cpu_pixels = renderer.read_offscreen_rgba().expect("CPU PBR readback").2;
    let cpu_visible = renderer.pbr_culling_stats().visible;
    let cpu_culling = renderer.pbr_culling_stats();
    assert!(cpu_visible > 0, "the probe camera must see props");
    assert!(
        cpu_culling.culled > 0,
        "the probe camera must reject props behind it"
    );
    assert_eq!(
        false,
        renderer.pbr_gpu_culling_stats().requested,
        "the CPU reference must not request the GPU path"
    );

    // GPU path with the same scene and settings.
    let gpu_frame = scene().with_gpu_culling(true);
    renderer
        .render_with_pbr(&prepared, &view, &gpu_frame)
        .expect("GPU-culled PBR frame");
    let gpu_pixels = renderer.read_offscreen_rgba().expect("GPU PBR readback").2;

    let stats = renderer.pbr_gpu_culling_stats();
    println!("pbr gpu culling stats: {stats:?}");
    assert!(stats.requested);
    assert!(
        stats.supported,
        "Vulkan adapter must support compute + indirect"
    );
    assert!(stats.active, "GPU path must be active: {stats:?}");
    assert_eq!(None, stats.fallback_reason);
    assert_eq!(
        stats.candidate_count, cpu_culling.input,
        "all accepted candidates are uploaded for the GPU cull"
    );
    assert!(stats.indirect_draw);
    assert_eq!(
        stats.dispatch_workgroups,
        (stats.cube_candidates as u32).div_ceil(PBR_CULLING_WORKGROUP_SIZE)
            + (stats.sphere_candidates as u32).div_ceil(PBR_CULLING_WORKGROUP_SIZE)
    );

    // Indirect arguments and compact prefixes.
    let visible = renderer
        .read_pbr_gpu_visible()
        .expect("GPU PBR culling readback");
    println!(
        "cube args: {:?}, cube compact: {}; sphere args: {:?}, sphere compact: {}",
        visible.cube_args,
        visible.cube.len(),
        visible.sphere_args,
        visible.sphere.len()
    );
    let cube_index_count = cube_mesh().1.len() as u32;
    let sphere_index_count = sphere_mesh().1.len() as u32;
    assert_eq!(cube_index_count, visible.cube_args[0]);
    assert_eq!(sphere_index_count, visible.sphere_args[0]);
    for args in [visible.cube_args, visible.sphere_args] {
        assert_eq!(0, args[2], "first_index");
        assert_eq!(0, args[3], "base_vertex");
        assert_eq!(0, args[4], "first_instance");
    }
    assert_eq!(visible.cube_args[1] as usize, visible.cube.len());
    assert_eq!(visible.sphere_args[1] as usize, visible.sphere.len());
    let drawn = visible.cube.len() + visible.sphere.len();
    assert!(drawn > 0, "GPU path must draw visible props");
    assert_eq!(
        drawn, cpu_visible,
        "GPU visible count must match the CPU reference"
    );
    assert_eq!(stats.cpu_visible, cpu_visible);

    // The two frames draw the same instances through the same pipeline.
    let changed = changed_pixels(&cpu_pixels, &gpu_pixels, 2);
    println!("CPU vs GPU PBR changed pixels: {changed}");
    assert!(
        changed <= PIXEL_TOLERANCE,
        "GPU culling must preserve the CPU image, changed {changed}"
    );

    // Re-render the CPU path: a previous GPU frame must not leak state.
    let cpu_again = scene();
    renderer
        .render_with_pbr(&prepared, &view, &cpu_again)
        .expect("CPU PBR frame after GPU frames");
    let again_pixels = renderer
        .read_offscreen_rgba()
        .expect("CPU PBR readback after GPU")
        .2;
    assert_eq!(
        cpu_pixels, again_pixels,
        "the CPU path must stay identical after GPU culling frames"
    );
}
