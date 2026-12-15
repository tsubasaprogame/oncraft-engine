//! End-to-end проверка рендерера на NOOP-бэкенде.
//!
//! NOOP не создаёт GPU-устройство, но прогоняет wgpu-core validation:
//! шейдеры, layouts, пайплайны, привязки и render pass. Это единственный
//! способ проверить весь путь на хосте, где создание D3D12 device запрещено.
//! Пиксели здесь не проверяются: их проверка — GPU-приёмка в песочнице.

use glam::{Mat4, Vec3};
use oncraft_client_core::{
    BodyKind, CameraView, PreparedBody, PreparedFrame, PreparedShip, PresentationModel,
    ViewDescription,
};
use oncraft_protocol::{decode_server_line, RenderServerMessage};
use oncraft_wgpu_renderer::{
    DirectionalLight, IblSettings, Material, OverlayFrame, OverlayImage, OverlayImageQuad,
    OverlayVertex, PbrDraw, PbrFrame, RenderError, RendererOptions, WgpuRenderer, HDR_FORMAT,
};

fn ship(id: &str, x: f32, y: f32, player: bool) -> PreparedShip {
    PreparedShip {
        id: id.to_string(),
        x,
        y,
        heading: 0.5,
        model_id: "mk1".to_string(),
        player,
    }
}

fn body(id: &str, x: f32, y: f32, radius: f32, kind: BodyKind) -> PreparedBody {
    PreparedBody {
        id: id.to_string(),
        x,
        y,
        radius,
        kind,
        model_id: "test".to_string(),
        orbit_radius: None,
        orbit_parent_id: None,
        orbit_center: None,
    }
}

fn frame(ships: Vec<PreparedShip>) -> PreparedFrame {
    PreparedFrame {
        visible: ships,
        bodies: Vec::new(),
        culled: 0,
        star_position: None,
    }
}

fn view(width: u32, height: u32) -> ViewDescription {
    let mut view = ViewDescription::new(CameraView::default(), width, height);
    view.elapsed_seconds = 1.5;
    view
}

fn fixture_model() -> PresentationModel {
    let path = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../fixtures/snapshot-v1.json");
    let text = std::fs::read_to_string(path).unwrap();
    let snapshot = match decode_server_line(text.trim_end()).unwrap() {
        RenderServerMessage::Snapshot(snapshot) => snapshot,
        other => panic!("expected snapshot, got {other:?}"),
    };
    PresentationModel::from_snapshot(&snapshot)
}

#[test]
fn noop_renderer_creates_the_hdr_target_at_the_frame_extent() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer with HDR target");

    assert_eq!(wgpu::TextureFormat::Rgba16Float, HDR_FORMAT);
    assert_eq!([320, 200], renderer.hdr_target_size());

    renderer.resize(640, 360).expect("resize with HDR target");
    assert_eq!([640, 360], renderer.hdr_target_size());
    assert_eq!([640, 360], renderer.size());
}

#[test]
fn noop_renderer_constructs_hdr_tonemap_and_draws() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");

    let pbr = PbrFrame::with_draws(
        DirectionalLight {
            intensity: 8.0,
            ..DirectionalLight::default()
        },
        vec![PbrDraw::cube(
            Mat4::from_scale(Vec3::splat(2.5)),
            Material::new([1.0, 0.9, 0.8, 1.0], 0.0, 0.35, [0.0; 3]),
        )],
    );

    renderer
        .render_with_pbr_hdr(
            &frame(vec![ship("player", 0.0, 0.0, true)]),
            &view(320, 200),
            &pbr,
        )
        .expect("HDR frame with PBR");
    // HUD stays on the final sRGB target after tonemap.
    renderer
        .render_with_presentation_and_pbr_hdr(
            &frame(vec![ship("player", 0.0, 0.0, true)]),
            &view(320, 200),
            Some(&fixture_model()),
            &pbr,
        )
        .expect("HDR frame with PBR and overlay");
    // The default path must keep working and stay on the sRGB graph.
    renderer
        .render_with_pbr(
            &frame(vec![ship("player", 0.0, 0.0, true)]),
            &view(320, 200),
            &pbr,
        )
        .expect("default frame after HDR");
}

#[test]
fn noop_renderer_constructs_fxaa_and_keeps_the_default_path_disabled() {
    use oncraft_wgpu_renderer::{fxaa_format_supported, FrameOptions};

    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer with FXAA");
    assert!(renderer.fxaa_supported());
    assert_eq!([320, 200], renderer.fxaa_target_size());
    assert!(fxaa_format_supported(wgpu::TextureFormat::Rgba8UnormSrgb));
    assert!(!fxaa_format_supported(HDR_FORMAT));

    let pbr = PbrFrame::with_draws(
        DirectionalLight {
            intensity: 8.0,
            ..DirectionalLight::default()
        },
        vec![PbrDraw::cube(
            Mat4::from_scale(Vec3::splat(2.5)),
            Material::new([1.0, 0.9, 0.8, 1.0], 0.0, 0.35, [0.0; 3]),
        )],
    );

    let disabled = renderer
        .render_with_pbr_options(
            &frame(vec![ship("player", 0.0, 0.0, true)]),
            &view(320, 200),
            &pbr,
            FrameOptions::default(),
        )
        .expect("default options keep the old graph");
    assert_eq!(0, disabled.fxaa_pixels);

    let enabled = renderer
        .render_with_pbr_options(
            &frame(vec![ship("player", 0.0, 0.0, true)]),
            &view(320, 200),
            &pbr,
            FrameOptions::FXAA,
        )
        .expect("FXAA-enabled sRGB frame");
    assert_eq!(320 * 200, enabled.fxaa_pixels);

    let presentation_pbr = renderer
        .render_with_presentation_and_pbr_options(
            &frame(vec![ship("player", 0.0, 0.0, true)]),
            &view(320, 200),
            None,
            Some(&pbr),
            FrameOptions::FXAA,
        )
        .expect("FXAA-enabled presentation + PBR frame");
    assert_eq!(320 * 200, presentation_pbr.fxaa_pixels);

    let overlay_options = renderer
        .render_with_presentation_and_pbr_and_skinned_and_overlay_options(
            &frame(vec![ship("player", 0.0, 0.0, true)]),
            &view(320, 200),
            None,
            Some(&pbr),
            None,
            FrameOptions::FXAA,
            None,
        )
        .expect("FXAA-enabled presentation + PBR + overlay frame");
    assert_eq!(320 * 200, overlay_options.fxaa_pixels);

    // The HDR graph also supports the node, and the default HDR call must not
    // report any FXAA pixels.
    let hdr_plain = renderer
        .render_with_pbr_hdr(&frame(vec![]), &view(320, 200), &PbrFrame::default())
        .expect("HDR frame without FXAA");
    assert_eq!(0, hdr_plain.fxaa_pixels);
    let hdr_fxaa = renderer
        .render_with_pbr_hdr_options(
            &frame(vec![]),
            &view(320, 200),
            &pbr,
            Default::default(),
            FrameOptions::FXAA,
        )
        .expect("HDR frame with FXAA");
    assert_eq!(320 * 200, hdr_fxaa.fxaa_pixels);

    renderer.resize(640, 360).expect("resize with FXAA target");
    assert_eq!([640, 360], renderer.fxaa_target_size());
}

#[test]
fn noop_renderer_runs_taa_alone_and_before_fxaa() {
    use oncraft_wgpu_renderer::{taa_format_supported, FrameOptions};

    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer with TAA");
    assert!(renderer.taa_supported());
    assert_eq!([320, 200], renderer.taa_history_size());
    assert!(taa_format_supported(wgpu::TextureFormat::Rgba8UnormSrgb));
    assert!(!taa_format_supported(HDR_FORMAT));

    let pbr = PbrFrame::with_draws(
        DirectionalLight {
            intensity: 8.0,
            ..DirectionalLight::default()
        },
        vec![PbrDraw::cube(
            Mat4::from_scale(Vec3::splat(2.5)),
            Material::new([1.0, 0.9, 0.8, 1.0], 0.0, 0.35, [0.0; 3]),
        )],
    );

    let disabled = renderer
        .render_with_pbr_options(
            &frame(vec![ship("player", 0.0, 0.0, true)]),
            &view(320, 200),
            &pbr,
            FrameOptions::default(),
        )
        .expect("default options keep the old graph");
    assert_eq!(0, disabled.taa_pixels);

    let taa = renderer
        .render_with_pbr_options(
            &frame(vec![ship("player", 0.0, 0.0, true)]),
            &view(320, 200),
            &pbr,
            FrameOptions::TAA,
        )
        .expect("TAA-enabled sRGB frame");
    assert_eq!(320 * 200, taa.taa_pixels);
    assert!(renderer.taa_history_resets() >= 1);

    // TAA + FXAA: TAA runs first, FXAA reads its history target.
    let both = renderer
        .render_with_pbr_options(
            &frame(vec![ship("player", 0.0, 0.0, true)]),
            &view(320, 200),
            &pbr,
            FrameOptions::TAA.with_fxaa(),
        )
        .expect("TAA and FXAA frame");
    assert_eq!(320 * 200, both.taa_pixels);
    assert_eq!(320 * 200, both.fxaa_pixels);

    // The HDR graph also runs the resolve after tonemap.
    let hdr = renderer
        .render_with_pbr_hdr_options(
            &frame(vec![]),
            &view(320, 200),
            &pbr,
            Default::default(),
            FrameOptions::TAA,
        )
        .expect("HDR frame with TAA");
    assert_eq!(320 * 200, hdr.taa_pixels);

    renderer.resize(640, 360).expect("resize with TAA history");
    assert_eq!([640, 360], renderer.taa_history_size());
}

#[test]
fn noop_renderer_draws_pbr_cube_and_sphere_batches() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");

    let mut pbr = PbrFrame::new(DirectionalLight::default());
    // Больше начальной ёмкости инстансов PBR (64): путь роста тоже.
    for index in 0..70 {
        pbr.draws.push(PbrDraw::cube(
            Mat4::from_translation(Vec3::new(index as f32 * 0.1, 0.0, 0.0))
                * Mat4::from_scale(Vec3::splat(1.5)),
            Material::default(),
        ));
    }
    pbr.draws.push(PbrDraw::sphere(
        Mat4::from_translation(Vec3::new(0.0, 0.0, 4.0)),
        Material {
            metallic: 1.0,
            roughness: 0.2,
            ..Material::default()
        },
    ));

    renderer
        .render_with_pbr(&frame(vec![]), &view(320, 200), &pbr)
        .expect("frame with PBR geometry");

    // Следующий кадр без PBR не должен пытаться рисовать старые инстансы.
    renderer
        .render(&frame(vec![]), &view(320, 200))
        .expect("frame without PBR geometry");
}

#[test]
fn noop_renderer_draws_the_text_overlay() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 640, 360)
        .expect("noop renderer");
    let model = fixture_model();

    let timings = renderer
        .render_with_presentation(
            &frame(vec![ship("player", 0.0, 0.0, true)]),
            &view(640, 360),
            Some(&model),
        )
        .expect("frame with overlay");
    assert!(timings.cpu_submit_ms >= 0.0);

    // Следующий кадр без модели не должен рисовать старый текст.
    renderer
        .render(&frame(vec![]), &view(640, 360))
        .expect("frame without overlay");
}

#[test]
fn noop_renderer_draws_the_race_hud_overlay_without_space_cockpit() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 640, 360)
        .expect("noop renderer");
    let model = PresentationModel {
        screen: oncraft_client_core::Screen::Space,
        system_id: "race-demo".to_string(),
        race_hud: Some(oncraft_client_core::RaceHudView {
            speed_mps: 10.0,
            next_checkpoint_id: Some("cp-2".to_string()),
            laps_completed: 1,
            lap_count: 3,
            phase: oncraft_client_core::RacePhaseView::Racing,
            countdown_remaining_ticks: 0,
            last_lap_ticks: Some(5400),
            best_lap_ticks: Some(5100),
            player_finished: false,
            position: 2,
            total_cars: 3,
        }),
        ..Default::default()
    };
    let timings = renderer
        .render_with_presentation(
            &frame(vec![ship("player", 0.0, 0.0, true)]),
            &view(640, 360),
            Some(&model),
        )
        .expect("race HUD overlay frame");
    assert!(timings.cpu_submit_ms >= 0.0);
    let overlay = oncraft_wgpu_renderer::overlay::build_overlay(
        &model,
        [640, 360],
        &oncraft_wgpu_renderer::text::GlyphAtlas::embedded(
            oncraft_wgpu_renderer::text::DEFAULT_FONT_PX,
        )
        .expect("atlas"),
    );
    assert!(overlay.lines.iter().any(|line| line == "36"));
    assert!(!overlay.lines.iter().any(|line| line == "КОРПУС"));
}

#[test]
fn noop_renderer_draws_empty_and_populated_frames() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");

    assert!(
        !renderer.gpu_timers_available(),
        "NOOP exposes no timestamp features; the renderer must take the fallback"
    );

    let empty = renderer
        .render(&frame(vec![]), &view(320, 200))
        .expect("empty frame");
    assert!(empty.cpu_submit_ms >= 0.0);
    // GPU-метрик нет: отсутствие не подменяется нулём.
    assert!(empty.gpu_pass_ms.is_empty());
    assert_eq!(None, empty.gpu_total_ms);

    let populated = renderer
        .render(
            &frame(vec![
                ship("player", 0.0, 0.0, true),
                ship("npc", 100.0, 40.0, false),
            ]),
            &view(320, 200),
        )
        .expect("populated frame");
    assert!(populated.cpu_submit_ms >= 0.0);
    assert!(populated.gpu_pass_ms.is_empty());
    assert_eq!(None, populated.gpu_total_ms);
    assert_eq!(2, renderer.frame_index());
}

#[test]
fn noop_renderer_draws_bodies_behind_ships_and_grows_the_buffer() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 640, 360)
        .expect("noop renderer");

    // Больше начальной ёмкости тел (64): путь роста буфера тоже проверяется.
    let mut bodies: Vec<PreparedBody> = (0..100)
        .map(|index| {
            body(
                &format!("planet-{index}"),
                index as f32,
                0.0,
                20.0,
                BodyKind::Planet,
            )
        })
        .collect();
    bodies.push(body("gate", 0.0, 0.0, 30.0, BodyKind::JumpPoint));

    let prepared = PreparedFrame {
        visible: vec![ship("player", 0.0, 0.0, true)],
        bodies,
        culled: 0,
        star_position: None,
    };
    let timings = renderer
        .render_with_presentation(&prepared, &view(640, 360), Some(&fixture_model()))
        .expect("frame with bodies");
    assert!(timings.cpu_submit_ms >= 0.0);
}

#[test]
fn noop_renderer_draws_body_labels_without_a_hud_model() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 640, 360)
        .expect("noop renderer");
    let prepared = PreparedFrame {
        visible: vec![ship("player", 0.0, 0.0, true)],
        bodies: vec![body("earth", 0.0, 0.0, 40.0, BodyKind::Planet)],
        culled: 0,
        star_position: None,
    };

    renderer
        .render(&prepared, &view(640, 360))
        .expect("frame with body labels and no HUD");
}

#[test]
fn noop_renderer_draws_the_imported_earth_model() {
    let models = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../../render-lwjgl/src/main/resources/models");
    if !models.is_dir() {
        return;
    }
    let mut renderer = WgpuRenderer::new_headless(
        RendererOptions {
            model_dir: Some(models),
            ..RendererOptions::headless_for_tests()
        },
        640,
        360,
    )
    .expect("noop renderer with earth");

    let prepared = PreparedFrame {
        visible: vec![ship("player", 0.0, 0.0, true)],
        bodies: vec![PreparedBody {
            id: "earth".to_string(),
            x: 0.0,
            y: 0.0,
            radius: 100.0,
            kind: BodyKind::Planet,
            model_id: "habitable".to_string(),
            orbit_radius: None,
            orbit_parent_id: None,
            orbit_center: None,
        }],
        culled: 0,
        star_position: None,
    };
    renderer
        .render(&prepared, &view(640, 360))
        .expect("frame with textured earth");
}

#[test]
fn noop_renderer_draws_the_layered_sky_with_real_atlases() {
    let Some(sky_directory) = oncraft_wgpu_renderer::default_layered_sky_dir() else {
        return;
    };
    let mut renderer = WgpuRenderer::new_headless(
        RendererOptions {
            sky_dir: Some(sky_directory),
            ..RendererOptions::headless_for_tests()
        },
        640,
        360,
    )
    .expect("noop renderer with layered sky");

    // Первый кадр проверяет мип-цепи, восемь привязок неба и живой WGSL.
    renderer
        .render(
            &frame(vec![ship("player", 0.0, 0.0, true)]),
            &view(640, 360),
        )
        .expect("frame with layered sky atlases");
}

#[test]
fn noop_renderer_builds_the_csm_pipeline_and_both_pbr_paths() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer with CSM");

    let light = DirectionalLight::default();
    let draws = vec![
        // Broad floor plus a floating occluder: the shadow pass has real
        // geometry to write in every cascade.
        PbrDraw::cube(
            Mat4::from_translation(Vec3::new(0.0, -2.0, 0.0))
                * Mat4::from_scale(Vec3::new(12.0, 1.0, 12.0)),
            Material::default(),
        ),
        PbrDraw::cube(
            Mat4::from_translation(Vec3::new(0.0, 2.0, 0.0)) * Mat4::from_scale(Vec3::splat(3.0)),
            Material::new([0.9, 0.55, 0.2, 1.0], 0.0, 0.45, [0.0; 3]),
        ),
    ];
    let with_shadows = PbrFrame::with_draws(light, draws);
    let without_shadows = with_shadows.clone().without_shadows();

    renderer
        .render_with_pbr(&frame(vec![]), &view(320, 200), &with_shadows)
        .expect("sRGB frame with CSM");
    renderer
        .render_with_pbr_hdr(&frame(vec![]), &view(320, 200), &with_shadows)
        .expect("HDR frame with CSM");
    renderer
        .render_with_pbr(&frame(vec![]), &view(320, 200), &without_shadows)
        .expect("sRGB frame with CSM disabled");

    // An empty frame must not dispatch the shadow pass or touch the PBR path.
    renderer
        .render_with_pbr(&frame(vec![]), &view(320, 200), &PbrFrame::default())
        .expect("empty PBR frame with CSM node present");
}

#[test]
fn noop_renderer_builds_the_ibl_resources_and_restores_the_legacy_path() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer with IBL");

    let settings = IblSettings {
        enabled: true,
        cubemap_size: 16,
        ..IblSettings::default()
    };
    let pbr = PbrFrame::with_draws(
        DirectionalLight::default(),
        vec![PbrDraw::cube(
            Mat4::from_scale(Vec3::splat(2.5)),
            Material::default(),
        )],
    )
    .with_ibl_settings(settings);
    renderer
        .render_with_pbr(&frame(vec![]), &view(320, 200), &pbr)
        .expect("sRGB frame with IBL");
    renderer
        .render_with_pbr_hdr(&frame(vec![]), &view(320, 200), &pbr)
        .expect("HDR frame with IBL");

    // Dropping IBL must return to the fallback bind group, and a disabled
    // bake must be treated as absent rather than sampling a zero cube.
    renderer
        .render_with_pbr(&frame(vec![]), &view(320, 200), &pbr.clone().without_ibl())
        .expect("frame after IBL");
    renderer
        .render_with_pbr(
            &frame(vec![]),
            &view(320, 200),
            &pbr.with_ibl_settings(IblSettings::default()),
        )
        .expect("disabled IBL settings");
}

#[test]
fn noop_renderer_survives_resize_and_growth() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 64, 64)
        .expect("noop renderer");

    // Больше, чем начальная ёмкость инстансного буфера (64).
    let ships: Vec<PreparedShip> = (0..200)
        .map(|index| ship(&format!("npc-{index}"), index as f32, 0.0, false))
        .collect();
    let mut view = view(64, 64);
    view.render_size = [800, 600];
    view.display_size = [800, 600];
    renderer
        .render(&frame(ships), &view)
        .expect("render after implicit resize");
    assert_eq!([800, 600], renderer.size());

    renderer.resize(1024, 768).expect("explicit resize");
    assert_eq!([1024, 768], renderer.size());
}

#[test]
fn ui_image_quads_upload_and_draw_through_the_noop_backend() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 100, 100)
        .expect("noop renderer");
    renderer.set_ui_images(&[
        OverlayImage {
            key: "icons/checker.png".to_string(),
            width: 2,
            height: 2,
            rgba: vec![
                255, 0, 0, 255, 0, 255, 0, 255, 0, 0, 255, 255, 255, 255, 0, 255,
            ],
        },
        // Malformed payloads are skipped instead of reaching wgpu validation.
        OverlayImage {
            key: "icons/broken.png".to_string(),
            width: 2,
            height: 2,
            rgba: vec![0, 0, 0, 255],
        },
    ]);
    let positions = [
        [0.0, 0.0],
        [20.0, 0.0],
        [20.0, 20.0],
        [0.0, 0.0],
        [20.0, 20.0],
        [0.0, 20.0],
    ];
    let uvs = [
        [0.0, 0.0],
        [1.0, 0.0],
        [1.0, 1.0],
        [0.0, 0.0],
        [1.0, 1.0],
        [0.0, 1.0],
    ];
    let quad: [OverlayVertex; 6] = positions
        .into_iter()
        .zip(uvs)
        .map(|(position, uv)| OverlayVertex {
            position,
            uv,
            color: [1.0, 1.0, 1.0, 1.0],
        })
        .collect::<Vec<_>>()
        .try_into()
        .expect("six vertices");
    let mut ui_frame = OverlayFrame::default();
    ui_frame.images.push(OverlayImageQuad {
        texture: "icons/checker.png".to_string(),
        vertices: quad,
    });
    ui_frame.images.push(OverlayImageQuad {
        texture: "icons/broken.png".to_string(),
        vertices: quad,
    });
    renderer.set_extra_overlay(Some(ui_frame));
    renderer
        .render(&frame(vec![]), &view(100, 100))
        .expect("frame with UI image quads");
}

#[test]
fn zero_size_target_is_an_error_not_a_panic() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 100, 100)
        .expect("noop renderer");
    match renderer.resize(0, 100) {
        Err(RenderError::ZeroSize) => {}
        other => panic!("expected ZeroSize, got {other:?}"),
    }
}

#[test]
fn shutdown_is_idempotent_and_stops_rendering() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 100, 100)
        .expect("noop renderer");
    renderer.shutdown();
    assert!(renderer.is_shut_down());
    renderer.shutdown();
    assert!(renderer.is_shut_down());
    match renderer.render(&frame(vec![]), &view(100, 100)) {
        Err(RenderError::Shutdown) => {}
        other => panic!("expected Shutdown, got {other:?}"),
    }
}

#[test]
fn noop_adapter_reports_conservative_capabilities() {
    let renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 100, 100)
        .expect("noop renderer");
    let choice = renderer.adapter_choice();
    assert_eq!(wgpu::Backend::Noop, choice.backend);
    assert!(choice.capabilities.instancing);
    assert!(
        !choice.capabilities.occlusion,
        "occlusion is not promised before a proven HZB path"
    );
    assert!(
        !choice.capabilities.gpu_timestamps,
        "noop exposes no timestamp queries; the capability must stay false"
    );
}
