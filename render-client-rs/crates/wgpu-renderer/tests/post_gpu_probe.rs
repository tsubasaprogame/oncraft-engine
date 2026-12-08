//! GPU acceptance probe for the opt-in HDR post chain (SSAO + bloom).
//!
//! The probe renders a bright cube resting on a ground slab and compares the
//! HDR frame with SSAO/bloom independently enabled against the same frame with
//! both stages off:
//!
//! * SSAO must darken the contact seam and never touch the empty sky;
//! * bloom must spread light outside the cube footprint;
//! * the default sRGB path must stay pixel-identical;
//! * the final HDR frame must stay readable (not black, not blown out).
//!
//! `#[ignore]`: creates a Vulkan device (DX12 device creation is not allowed on
//! the host). Run:
//! `cargo test -p oncraft-wgpu-renderer --test post_gpu_probe -- --ignored --nocapture`

use glam::{Mat4, Vec3};
use oncraft_client_core::{CameraView, PreparedFrame, ViewDescription};
use oncraft_wgpu_renderer::{
    BloomSettings, DirectionalLight, HdrPostSettings, Material, NativeBackend, PbrDraw, PbrFrame,
    RendererOptions, SsaoSettings, WgpuRenderer,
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

fn post(ssao: bool, bloom: bool) -> HdrPostSettings {
    HdrPostSettings {
        exposure: 1.0,
        ssao: SsaoSettings {
            enabled: ssao,
            ..SsaoSettings::default()
        },
        bloom: BloomSettings {
            enabled: bloom,
            ..BloomSettings::default()
        },
    }
}

/// A bright cube sitting exactly on a matte ground slab, so the contact seam
/// is a concave crease for SSAO to find.
fn contact_pbr() -> PbrFrame {
    PbrFrame::with_draws(
        DirectionalLight {
            direction: [0.35, 0.8, 0.5],
            color: [1.0, 0.97, 0.9],
            intensity: 8.0,
            ambient: [0.02, 0.025, 0.03],
        },
        vec![
            PbrDraw::cube(
                Mat4::from_scale(Vec3::splat(3.5)),
                Material::new([1.0, 0.92, 0.85, 1.0], 0.0, 0.3, [0.4, 0.35, 0.3]),
            ),
            PbrDraw::cube(
                Mat4::from_translation(Vec3::new(0.0, -3.6, 0.0))
                    * Mat4::from_scale(Vec3::new(7.0, 0.1, 7.0)),
                Material::new([0.35, 0.36, 0.38, 1.0], 0.0, 0.9, [0.0, 0.0, 0.0]),
            ),
        ],
    )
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

fn changed_mask(left: &[u8], right: &[u8], threshold: i32) -> Vec<bool> {
    let (left, _) = left.as_chunks::<4>();
    let (right, _) = right.as_chunks::<4>();
    left.iter()
        .zip(right.iter())
        .map(|(left, right)| {
            let difference = (0..3)
                .map(|channel| (i32::from(left[channel]) - i32::from(right[channel])).abs())
                .sum::<i32>();
            difference > threshold
        })
        .collect()
}

fn luminance(rgba: &[u8]) -> u64 {
    rgba.as_chunks::<4>()
        .0
        .iter()
        .map(|pixel| pixel[0] as u64 * 21 + pixel[1] as u64 * 72 + pixel[2] as u64 * 7)
        .sum()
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
fn ssao_darkens_contact_and_bloom_spreads_bright_light() {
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

    let frame = PreparedFrame::default();
    let view = view();
    let pbr = contact_pbr();

    // The legacy sRGB path is the control: it must not change after any HDR
    // post-processing call.
    renderer
        .render_with_pbr(&frame, &view, &pbr)
        .expect("default bright PBR frame");
    let default_scene = renderer
        .read_offscreen_rgba()
        .expect("default scene readback")
        .2;

    // HDR without post is the reference for both A/B comparisons.
    renderer
        .render_with_pbr_hdr_post(&frame, &view, &pbr, post(false, false))
        .expect("HDR scene without post");
    let hdr_plain = renderer
        .read_offscreen_rgba()
        .expect("HDR plain readback")
        .2;

    renderer
        .render_with_pbr_hdr_post(&frame, &view, &PbrFrame::default(), post(false, false))
        .expect("empty HDR without post");
    let hdr_empty = renderer
        .read_offscreen_rgba()
        .expect("empty HDR readback")
        .2;

    renderer
        .render_with_pbr_hdr_post(&frame, &view, &PbrFrame::default(), post(false, true))
        .expect("empty HDR with bloom");
    let hdr_empty_bloom = renderer
        .read_offscreen_rgba()
        .expect("empty HDR bloom readback")
        .2;
    let empty_bloom_changed = changed_pixels(&hdr_empty, &hdr_empty_bloom, 6);
    println!("empty sky changed by bloom: {empty_bloom_changed}");
    assert_eq!(
        0, empty_bloom_changed,
        "bloom must leave the empty sky pixel-identical"
    );

    // SSAO alone: it must not touch the sky (depth == 1 clears to AO 1), but
    // it must darken the cube/ground contact.
    renderer
        .render_with_pbr_hdr_post(&frame, &view, &PbrFrame::default(), post(true, false))
        .expect("empty HDR with SSAO");
    let hdr_empty_ssao = renderer
        .read_offscreen_rgba()
        .expect("empty HDR SSAO readback")
        .2;
    let empty_ssao_changed = changed_pixels(&hdr_empty, &hdr_empty_ssao, 6);
    println!("empty sky changed by SSAO: {empty_ssao_changed}");
    assert_eq!(
        0, empty_ssao_changed,
        "SSAO must leave the sky pixel-identical"
    );

    renderer
        .render_with_pbr_hdr_post(&frame, &view, &pbr, post(true, false))
        .expect("HDR scene with SSAO");
    let hdr_ssao = renderer.read_offscreen_rgba().expect("HDR SSAO readback").2;
    let ssao_changed = changed_pixels(&hdr_plain, &hdr_ssao, 6);
    println!("scene pixels changed by SSAO: {ssao_changed}");
    assert!(
        ssao_changed > 50,
        "SSAO must visibly darken the contact seam, got {ssao_changed} pixels"
    );
    assert!(
        luminance(&hdr_ssao) < luminance(&hdr_plain),
        "SSAO must be a darkening operator"
    );

    // Bloom alone: the bright cube must bleed into pixels outside its own
    // silhouette. The silhouette is the set of pixels changed when the scene
    // is drawn without post.
    renderer
        .render_with_pbr_hdr_post(&frame, &view, &pbr, post(false, true))
        .expect("HDR scene with bloom");
    let hdr_bloom = renderer
        .read_offscreen_rgba()
        .expect("HDR bloom readback")
        .2;
    let footprint = changed_mask(&hdr_empty, &hdr_plain, 12);
    let bloom_changed = changed_pixels(&hdr_plain, &hdr_bloom, 6);
    let bloom_outside = footprint
        .iter()
        .enumerate()
        .filter(|(index, inside)| {
            !**inside && {
                let offset = index * 4;
                let difference = (0..3)
                    .map(|channel| {
                        (i32::from(hdr_plain[offset + channel])
                            - i32::from(hdr_bloom[offset + channel]))
                        .abs()
                    })
                    .sum::<i32>();
                difference > 6
            }
        })
        .count();
    println!("scene pixels changed by bloom: {bloom_changed}, outside footprint: {bloom_outside}");
    assert!(
        bloom_changed > 500,
        "bloom must visibly change the frame, got {bloom_changed} pixels"
    );
    assert!(
        bloom_outside > 100,
        "bloom must spread outside the cube footprint, got {bloom_outside} pixels"
    );

    let total = (WIDTH * HEIGHT) as usize;
    let non_black = non_black_pixels(&hdr_bloom);
    let blown_out = blown_out_pixels(&hdr_bloom);
    println!("HDR post frame: non-black {non_black}/{total}, blown-out {blown_out}/{total}");
    assert!(non_black > total / 2, "the HDR frame must not be black");
    assert!(
        blown_out < total / 10,
        "the HDR frame must not be blown out"
    );

    // Rendering with HDR post must not touch the legacy sRGB path.
    renderer
        .render_with_pbr(&frame, &view, &pbr)
        .expect("default bright PBR frame after HDR post");
    let default_again = renderer
        .read_offscreen_rgba()
        .expect("default scene readback after HDR post")
        .2;
    assert_eq!(
        default_scene, default_again,
        "HDR post-processing must not change default-path pixels"
    );
}
