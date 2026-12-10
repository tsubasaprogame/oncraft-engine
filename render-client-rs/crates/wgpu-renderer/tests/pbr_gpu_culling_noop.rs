//! NOOP coverage for the opt-in GPU-driven PBR culling path.
//!
//! The NOOP adapter advertises the downlevel compute and indirect flags, so the
//! renderer builds the three compute pipelines, both per-mesh bind groups and
//! the indirect draws while validating every descriptor. Compute is not
//! executed, so these tests assert dispatch/fallback bookkeeping rather than
//! GPU output; the real-adapter probe compares the compact lists and pixels.

use glam::{Mat4, Vec3};
use oncraft_client_core::{CameraView, PreparedFrame, ViewDescription};
use oncraft_wgpu_renderer::{
    FrameOptions, Material, PbrDraw, PbrFrame, RendererOptions, WgpuRenderer,
    PBR_CULLING_WORKGROUP_SIZE,
};

const WIDTH: u32 = 320;
const HEIGHT: u32 = 200;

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
    Material::new([0.5, 0.5, 0.5, 1.0], 0.0, 0.6, [0.0; 3])
}

/// A visible cube/sphere in front of the camera plus props behind the eye.
fn scene() -> PbrFrame {
    let view = view();
    let camera = &view.current;
    let target = camera.target();
    let eye = camera.eye();
    let forward = (target - eye).normalize_or_zero();
    let behind = eye - forward * 120.0;
    let side = target + Vec3::X * 60.0;
    PbrFrame::with_draws(
        Default::default(),
        vec![
            PbrDraw::cube(Mat4::from_translation(target), material()),
            PbrDraw::cube(Mat4::from_translation(behind), material()),
            PbrDraw::sphere(Mat4::from_translation(side), material()),
            PbrDraw::sphere(Mat4::from_translation(behind), material()),
        ],
    )
    .with_frustum_culling(true)
}

fn gpu_frame() -> PbrFrame {
    scene().with_gpu_culling(true)
}

#[test]
fn gpu_culling_prepares_compute_and_indirect_on_noop() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer");
    renderer
        .render_with_pbr(&PreparedFrame::default(), &view(), &gpu_frame())
        .expect("GPU-culled PBR frame");

    let stats = renderer.pbr_gpu_culling_stats();
    let culling = renderer.pbr_culling_stats();
    println!("pbr gpu culling stats: {stats:?}");
    assert!(stats.requested, "settings asked for the GPU path");
    assert!(stats.supported, "NOOP advertises compute + indirect");
    assert!(stats.active, "a non-empty frame must use the GPU path");
    assert_eq!(None, stats.fallback_reason);
    assert!(stats.candidate_count > 0);
    assert_eq!(
        stats.candidate_count,
        stats.cube_candidates + stats.sphere_candidates
    );
    assert_eq!(
        culling.input, stats.candidate_count,
        "every CPU candidate is uploaded for the GPU cull"
    );
    assert_eq!(
        stats.dispatch_workgroups,
        (stats.cube_candidates as u32).div_ceil(PBR_CULLING_WORKGROUP_SIZE)
            + (stats.sphere_candidates as u32).div_ceil(PBR_CULLING_WORKGROUP_SIZE)
    );
    assert!(stats.indirect_draw);
    assert!(stats.output_capacity >= stats.candidate_count);
    assert!(stats.cube_candidates > 0);
    assert!(stats.sphere_candidates > 0);
    assert_eq!(stats.cpu_visible, culling.visible);
    assert_eq!(stats.cpu_culled, culling.culled);
    assert!(culling.culled > 0, "props behind the eye must be culled");
}

#[test]
fn gpu_culling_empty_input_opens_no_pass() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer");
    let frame = PbrFrame::default()
        .with_frustum_culling(true)
        .with_gpu_culling(true);
    renderer
        .render_with_pbr(&PreparedFrame::default(), &view(), &frame)
        .expect("empty GPU PBR frame");

    let stats = renderer.pbr_gpu_culling_stats();
    assert!(stats.requested);
    assert!(stats.supported);
    assert!(!stats.active, "no candidates means no compute dispatch");
    assert_eq!(0, stats.candidate_count);
    assert_eq!(0, stats.dispatch_workgroups);
    assert!(!stats.indirect_draw);
    assert!(renderer.read_pbr_gpu_visible().is_none());
}

#[test]
fn gpu_culling_keeps_the_cpu_path_for_motion_vectors() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer");
    renderer
        .render_with_pbr_options(
            &PreparedFrame::default(),
            &view(),
            &gpu_frame(),
            FrameOptions::NONE.with_motion_vectors(),
        )
        .expect("motion-vector PBR frame on the CPU path");

    let stats = renderer.pbr_gpu_culling_stats();
    println!("motion fallback stats: {stats:?}");
    assert!(stats.requested);
    assert!(stats.supported);
    assert!(!stats.active, "velocity needs the candidate-order buffer");
    assert_eq!(
        Some("motion vectors keep the PBR CPU path"),
        stats.fallback_reason
    );
    assert!(!stats.indirect_draw);
    assert_eq!(0, stats.candidate_count);
    // The CPU frustum path is still the reference for the frame.
    assert_eq!(stats.cpu_visible, renderer.pbr_culling_stats().visible);
}

#[test]
fn gpu_culling_is_off_by_default_and_cpu_path_is_unchanged() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer");
    let cpu_frame = scene();
    renderer
        .render_with_pbr(&PreparedFrame::default(), &view(), &cpu_frame)
        .expect("CPU PBR frame");

    let stats = renderer.pbr_gpu_culling_stats();
    assert!(!stats.requested);
    assert!(!stats.active);
    assert_eq!(None, stats.fallback_reason);
    assert_eq!(0, stats.candidate_count);
    assert_eq!(0, stats.dispatch_workgroups);
    assert!(!stats.indirect_draw);
    let culling = renderer.pbr_culling_stats();
    assert_eq!(4, culling.input);
    assert!(culling.visible < culling.input);
    assert!(renderer.read_pbr_gpu_visible().is_none());
}
