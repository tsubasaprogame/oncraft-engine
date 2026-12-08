//! GPU acceptance probe for the opt-in particle system.
//!
//! The probe covers:
//!
//! * the disabled and empty paths are byte-identical to the pre-particle
//!   reference frame, including zero capacity and zero particles;
//! * additive and alpha billboards change visible pixels, stay non-black and do
//!   not blow out the reference scene outside the emitter area;
//! * the soft depth fade changes pixels where a billboard intersects opaque
//!   geometry (a PBR cube just behind the particle);
//! * the HDR path stays readable and does not regress blown-out counts beyond
//!   the emitter area;
//! * a 16 km camera-relative frame is byte-identical when only the render
//!   origin rebases;
//! * GPU timings contain the `particles` node when timestamp markers exist;
//! * a rejected zero-size resize does not panic the next particle frame.
//!
//! `#[ignore]`: creates a Vulkan device (DX12 device creation is not allowed on
//! the host). Run:
//! `RUST_MIN_STACK=33554432 cargo test -p oncraft-wgpu-renderer --test particles_gpu_probe -- --ignored --nocapture --test-threads=1`

use glam::{Mat4, Quat, Vec3};
use oncraft_client_core::{CameraFrame, CameraView, PreparedFrame, ViewDescription};
use oncraft_wgpu_renderer::{
    DirectionalLight, FrameOptions, HdrPostSettings, Material, NativeBackend, Particle,
    ParticleBlend, ParticleEmitter, ParticleFrame, PbrDraw, PbrFrame, RenderError, RendererOptions,
    WgpuRenderer,
};

const WIDTH: u32 = 640;
const HEIGHT: u32 = 480;
const TOTAL: usize = (WIDTH as usize) * (HEIGHT as usize);

/// Conservative screen rectangle covered by the test billboard (centre of the
/// 640x480 frame, about 200x160 px). Bloom may leak slightly outside it; the
/// sRGB checks expect nothing beyond it.
const EMITTER_LEFT: usize = 110;
const EMITTER_RIGHT: usize = 530;
const EMITTER_TOP: usize = 70;
const EMITTER_BOTTOM: usize = 410;

fn frame_view(frame: CameraFrame) -> ViewDescription {
    let mut view =
        ViewDescription::new(CameraView::default(), WIDTH, HEIGHT).with_camera_frame(frame);
    view.elapsed_seconds = 2.0;
    view
}

fn camera(eye: Vec3) -> CameraFrame {
    CameraFrame::from_look_at(
        eye,
        eye + Vec3::new(-1.0, 0.0, 0.0),
        std::f32::consts::FRAC_PI_3,
        0.5,
        50_000.0,
        WIDTH as f32,
        HEIGHT as f32,
    )
    .expect("valid camera frame")
}

/// One opaque cube ~80-100 m in front of the camera, authored directly in
/// camera-relative space. Its nearest face sits near depth 80, so a billboard at
/// depth 75 is in front of it but within a 20-25 m softness distance.
fn reference_pbr() -> PbrFrame {
    let cube = Mat4::from_scale_rotation_translation(
        Vec3::splat(20.0),
        Quat::from_rotation_y(0.2),
        Vec3::new(-100.0, 0.0, 0.0),
    );
    PbrFrame::with_draws(
        DirectionalLight {
            direction: [0.35, 0.8, 0.5],
            color: [1.0, 0.97, 0.9],
            intensity: 6.0,
            ambient: [0.02, 0.025, 0.03],
        },
        vec![PbrDraw::cube(
            cube,
            Material::new([0.55, 0.38, 0.22, 1.0], 0.0, 0.55, [0.0; 3]),
        )],
    )
    .without_shadows()
}

fn particle_frame(blend: ParticleBlend, softness: f32) -> ParticleFrame {
    let particle = Particle {
        position: [-75.0, 0.0, 0.0],
        velocity: [0.0; 3],
        age: 0.0,
        lifetime: 0.0,
        size: 50.0,
        rotation: 0.0,
        color: [0.18, 0.55, 1.0],
        alpha: 0.8,
        blend,
        softness,
        texture_index: 0,
    };
    ParticleFrame::new().with_emitter(ParticleEmitter::with_particles(8, vec![particle]))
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

fn in_emitter_area(x: usize, y: usize) -> bool {
    (EMITTER_LEFT..EMITTER_RIGHT).contains(&x) && (EMITTER_TOP..EMITTER_BOTTOM).contains(&y)
}

fn changed_inside(left: &[u8], right: &[u8], threshold: i32) -> usize {
    let (left, _) = left.as_chunks::<4>();
    let (right, _) = right.as_chunks::<4>();
    let mut count = 0;
    for y in 0..HEIGHT as usize {
        for x in 0..WIDTH as usize {
            let index = y * WIDTH as usize + x;
            if !in_emitter_area(x, y) {
                continue;
            }
            let difference = (0..3)
                .map(|channel| {
                    (i32::from(left[index][channel]) - i32::from(right[index][channel])).abs()
                })
                .sum::<i32>();
            if difference > threshold {
                count += 1;
            }
        }
    }
    count
}

fn changed_outside(left: &[u8], right: &[u8], threshold: i32) -> usize {
    let (left, _) = left.as_chunks::<4>();
    let (right, _) = right.as_chunks::<4>();
    let mut count = 0;
    for y in 0..HEIGHT as usize {
        for x in 0..WIDTH as usize {
            if in_emitter_area(x, y) {
                continue;
            }
            let index = y * WIDTH as usize + x;
            let difference = (0..3)
                .map(|channel| {
                    (i32::from(left[index][channel]) - i32::from(right[index][channel])).abs()
                })
                .sum::<i32>();
            if difference > threshold {
                count += 1;
            }
        }
    }
    count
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

fn blown_out_outside(rgba: &[u8]) -> usize {
    let (pixels, _) = rgba.as_chunks::<4>();
    let mut count = 0;
    for y in 0..HEIGHT as usize {
        for x in 0..WIDTH as usize {
            if in_emitter_area(x, y) {
                continue;
            }
            let pixel = &pixels[y * WIDTH as usize + x];
            if (0..3).all(|channel| pixel[channel] >= 250) {
                count += 1;
            }
        }
    }
    count
}

fn mean_luma_inside(rgba: &[u8]) -> f64 {
    let (pixels, _) = rgba.as_chunks::<4>();
    let mut sum = 0.0;
    let mut count = 0usize;
    for y in EMITTER_TOP..EMITTER_BOTTOM {
        for x in EMITTER_LEFT..EMITTER_RIGHT {
            let pixel = &pixels[y * WIDTH as usize + x];
            sum += f64::from(pixel[0]) * 0.2126
                + f64::from(pixel[1]) * 0.7152
                + f64::from(pixel[2]) * 0.0722;
            count += 1;
        }
    }
    if count == 0 {
        0.0
    } else {
        sum / count as f64
    }
}

fn render_and_read(
    renderer: &mut WgpuRenderer,
    frame: &PreparedFrame,
    view: &ViewDescription,
    pbr: &PbrFrame,
    particles: &ParticleFrame,
) -> (usize, Vec<u8>) {
    let timings = renderer
        .render_with_pbr_particles(frame, view, pbr, particles)
        .expect("particle frame");
    (
        timings.particles_drawn,
        renderer.read_offscreen_rgba().expect("particle readback").2,
    )
}

#[test]
#[ignore]
fn particles_are_opt_in_depth_aware_and_camera_relative() {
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
    let frame = camera(Vec3::new(-256.0, 0.0, 0.0));
    let view = frame_view(frame);
    let pbr = reference_pbr();

    // 1. Reference: the pre-particle API with the same opaque scene.
    renderer
        .render_with_pbr(&prepared, &view, &pbr)
        .expect("reference frame");
    let reference = renderer
        .read_offscreen_rgba()
        .expect("reference readback")
        .2;

    let additive = particle_frame(ParticleBlend::Additive, 0.0);
    let alpha = particle_frame(ParticleBlend::Alpha, 0.0);
    let soft = particle_frame(ParticleBlend::Alpha, 25.0);

    // 2. The default FrameOptions ignore supplied particle data byte-for-byte.
    let ignored = renderer
        .render_with_pbr_particles_options(
            &prepared,
            &view,
            &pbr,
            &additive,
            FrameOptions::default(),
        )
        .expect("disabled particles");
    let ignored_pixels = renderer.read_offscreen_rgba().expect("disabled readback").2;
    assert_eq!(0, ignored.particles_drawn);
    assert_eq!(0, renderer.particles_drawn());
    assert_eq!(
        reference, ignored_pixels,
        "default FrameOptions must leave the reference frame byte-identical"
    );

    // 3. Empty, zero-capacity and zero-particle frames encode no pass.
    let empty = ParticleFrame::new();
    for (label, particle_frame) in [
        ("empty frame", empty),
        (
            "zero capacity",
            ParticleFrame::new().with_emitter(ParticleEmitter::with_particles(
                0,
                vec![alpha.emitters[0].particles[0]],
            )),
        ),
        (
            "zero particles",
            ParticleFrame::new().with_emitter(ParticleEmitter::with_particles(8, Vec::new())),
        ),
    ] {
        let timings = renderer
            .render_with_pbr_particles(&prepared, &view, &pbr, &particle_frame)
            .expect("empty particle frame");
        let pixels = renderer.read_offscreen_rgba().expect("empty readback").2;
        assert_eq!(0, timings.particles_drawn, "{label}");
        assert_eq!(reference, pixels, "{label} must be byte-identical");
    }

    // 4. Additive billboards change visible pixels and stay inside the area.
    let (additive_drawn, additive_pixels) =
        render_and_read(&mut renderer, &prepared, &view, &pbr, &additive);
    assert_eq!(1, additive_drawn);
    assert_eq!(1, renderer.particles_drawn());
    let additive_changed = changed_inside(&reference, &additive_pixels, 4);
    let additive_outside = changed_outside(&reference, &additive_pixels, 4);
    println!(
        "additive: drawn {additive_drawn}, changed inside {additive_changed}, outside \
         {additive_outside}, non-black {} -> {}, blown-out {} -> {}",
        non_black_pixels(&reference),
        non_black_pixels(&additive_pixels),
        blown_out_pixels(&reference),
        blown_out_pixels(&additive_pixels),
    );
    assert!(
        additive_changed > 1_000,
        "additive particles must change visible pixels, got {additive_changed}"
    );
    assert!(
        additive_outside < TOTAL / 100,
        "additive particles must not repaint the reference scene outside the emitter, \
         got {additive_outside}"
    );
    assert!(
        non_black_pixels(&additive_pixels) >= non_black_pixels(&reference),
        "additive particles must not remove visible scene pixels"
    );

    // 5. Alpha billboards change visible pixels too.
    let (alpha_drawn, alpha_pixels) =
        render_and_read(&mut renderer, &prepared, &view, &pbr, &alpha);
    assert_eq!(1, alpha_drawn);
    let alpha_changed = changed_inside(&reference, &alpha_pixels, 4);
    let alpha_outside = changed_outside(&reference, &alpha_pixels, 4);
    println!(
        "alpha: changed inside {alpha_changed}, outside {alpha_outside}, \
         mean luma {:.2} -> {:.2}",
        mean_luma_inside(&reference),
        mean_luma_inside(&alpha_pixels)
    );
    assert!(
        alpha_changed > 1_000,
        "alpha particles must change visible pixels, got {alpha_changed}"
    );
    assert!(
        alpha_outside < TOTAL / 100,
        "alpha particles must not repaint the reference scene outside the emitter, \
         got {alpha_outside}"
    );

    // 6. Soft depth fade: the same billboard intersecting the cube dims where
    // it approaches the opaque surface.
    let (_, soft_pixels) = render_and_read(&mut renderer, &prepared, &view, &pbr, &soft);
    let soft_changed = changed_inside(&alpha_pixels, &soft_pixels, 2);
    let hard_luma = mean_luma_inside(&alpha_pixels);
    let soft_luma = mean_luma_inside(&soft_pixels);
    println!("soft depth fade: changed {soft_changed}, mean luma {hard_luma:.2} -> {soft_luma:.2}");
    assert!(
        soft_changed > 300,
        "soft depth fade must be visible where the particle intersects geometry, \
         got {soft_changed}"
    );
    assert!(
        soft_luma < hard_luma,
        "soft depth fade must dim the particle near the surface, \
         got {hard_luma:.2} -> {soft_luma:.2}"
    );
    // A zero-softness frame is byte-identical to an explicit hard-alpha frame.
    let (_, hard_again) = render_and_read(&mut renderer, &prepared, &view, &pbr, &alpha);
    assert_eq!(alpha_pixels, hard_again);

    // 7. HDR path: non-black/blown-out counts do not regress outside the
    // emitter area.
    renderer
        .render_with_pbr_hdr_post(&prepared, &view, &pbr, HdrPostSettings::default())
        .expect("HDR reference frame");
    let hdr_reference = renderer.read_offscreen_rgba().expect("HDR readback").2;
    renderer
        .render_with_pbr_hdr_particles(
            &prepared,
            &view,
            &pbr,
            HdrPostSettings::default(),
            &additive,
        )
        .expect("HDR particle frame");
    let hdr_particles = renderer
        .read_offscreen_rgba()
        .expect("HDR particle readback")
        .2;
    let hdr_non_black_before = non_black_pixels(&hdr_reference);
    let hdr_non_black_after = non_black_pixels(&hdr_particles);
    let hdr_blown_before = blown_out_outside(&hdr_reference);
    let hdr_blown_after = blown_out_outside(&hdr_particles);
    println!(
        "HDR: non-black {hdr_non_black_before} -> {hdr_non_black_after}, \
         blown-out outside {hdr_blown_before} -> {hdr_blown_after}"
    );
    assert!(
        hdr_non_black_after >= hdr_non_black_before * 98 / 100,
        "HDR particles must keep the frame readable"
    );
    assert!(
        hdr_blown_after <= hdr_blown_before + 64,
        "HDR particles must not blow out the reference scene outside the emitter"
    );

    // 8. 16 km camera-relative: only the render origin rebases.
    let near_frame = camera(Vec3::new(-256.0, 0.0, 0.0));
    let far_frame = camera(Vec3::new(15_616.0, 0.0, 0.0));
    assert_eq!(near_frame.view_proj, far_frame.view_proj);
    assert_ne!(near_frame.eye, far_frame.eye);
    let near_view = frame_view(near_frame);
    let far_view = frame_view(far_frame);

    for (label, particle_frame) in [("additive", &additive), ("alpha", &alpha)] {
        let (_, near_pixels) =
            render_and_read(&mut renderer, &prepared, &near_view, &pbr, particle_frame);
        let (_, far_pixels) =
            render_and_read(&mut renderer, &prepared, &far_view, &pbr, particle_frame);
        let jitter = changed_pixels(&near_pixels, &far_pixels, 2);
        println!("16 km {label} particle jitter: {jitter}");
        assert_eq!(
            0, jitter,
            "particles must not move when only the render origin rebases"
        );
    }

    // 9. GPU timings contain the particles node when markers are available.
    if renderer.gpu_timers_available() {
        let mut seen = false;
        let mut last = None;
        for _ in 0..12 {
            let timings = renderer
                .render_with_pbr_particles(&prepared, &view, &pbr, &additive)
                .expect("timed particle frame");
            if let Some(ms) = timings.gpu_pass_ms.get("particles") {
                seen = true;
                last = Some(*ms);
            }
        }
        println!("GPU particles timing sample: {last:?} ms");
        assert!(
            seen,
            "gpu_pass_ms must contain the particles node when timestamps are available"
        );
    } else {
        println!("timestamps unavailable on this adapter; particles timing check skipped");
    }

    // 10. Rejected zero-size resize does not poison the next particle frame.
    match renderer.resize(0, HEIGHT) {
        Err(RenderError::ZeroSize) => {}
        other => panic!("zero-size resize must stay an error, got {other:?}"),
    }
    let (drawn, _) = render_and_read(&mut renderer, &prepared, &view, &pbr, &additive);
    assert_eq!(1, drawn);
}
