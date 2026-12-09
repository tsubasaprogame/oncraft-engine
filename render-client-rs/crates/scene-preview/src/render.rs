//! One-frame headless rendering of a [`PreviewPlan`].
//!
//! No window or surface is created: the existing `WgpuRenderer` headless path
//! draws into its offscreen colour target and this module reads those pixels.

use std::f32::consts::{FRAC_PI_3, TAU};

use glam::Vec3;
use oncraft_client_core::{
    CameraFrame, CameraView, Heightmap, PreparedFrame, Terrain, TerrainConfig, ViewDescription,
};
use oncraft_wgpu_renderer::{
    AtmosphereSettings, CsmSettings, DirectionalLight, HdrPostSettings, Material, NativeBackend,
    PbrDraw, PbrFrame, RendererOptions, TerrainFrame, TerrainMaterial, WaterSettings, WgpuRenderer,
};

use crate::cli::CameraSpec;
use crate::scene::{MarkerSpec, PreviewPlan, SkySpec, TerrainSpec, WaterSpec};

/// Largest accepted preview dimension. Larger requests are reported as a
/// render error instead of risking an unbounded GPU allocation.
pub const MAX_PREVIEW_DIMENSION: u32 = 16_384;

const CAMERA_FOV_Y: f32 = FRAC_PI_3;
const CAMERA_NEAR: f32 = 0.5;
const CAMERA_FAR: f32 = 50_000.0;
const DEFAULT_OVERVIEW_YAW_DEGREES: f32 = 45.0;
const DEFAULT_OVERVIEW_PITCH_DEGREES: f32 = -38.0;
const MAX_TERRAIN_CHUNKS: usize = 128;
const HEIGHTMAP_SAMPLES: u32 = 513;

/// Camera expressed as an eye position plus a look-at target. The persistent
/// session protocol uses this form because the editor already owns an orbit
/// camera and can compute both points without duplicating yaw conventions.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct LookAtCamera {
    pub position: [f64; 3],
    pub target: [f64; 3],
    /// Vertical field of view in degrees. `None` keeps the preview default.
    pub fov_y: Option<f32>,
}

/// Camera source accepted by [`HeadlessPreview::render`].
#[derive(Debug, Clone, Copy)]
pub enum PreviewCamera<'a> {
    /// One-shot CLI angles; `None` selects the deterministic overview camera.
    Angles(Option<&'a CameraSpec>),
    LookAt(&'a LookAtCamera),
}

/// Reusable headless renderer: one wgpu device and one offscreen target.
///
/// The one-shot CLI creates one of these per process. The persistent session
/// keeps it alive across requests; camera-only changes only rebuild the view
/// and frame descriptions, while a size change resizes the existing targets.
pub struct HeadlessPreview {
    renderer: WgpuRenderer,
    width: u32,
    height: u32,
}

impl HeadlessPreview {
    /// Create the device, pipelines and offscreen targets for `width`x`height`.
    pub fn new(width: u32, height: u32) -> Result<Self, String> {
        validate_render_size(width, height)?;
        Ok(Self {
            renderer: create_headless_renderer(width, height)?,
            width,
            height,
        })
    }

    /// Current offscreen target size.
    pub fn size(&self) -> (u32, u32) {
        (self.width, self.height)
    }

    /// Render one frame and read it back as tightly packed RGBA8 pixels.
    pub fn render(
        &mut self,
        plan: &PreviewPlan,
        width: u32,
        height: u32,
        camera: &PreviewCamera<'_>,
    ) -> Result<Vec<u8>, String> {
        validate_render_size(width, height)?;
        if width != self.width || height != self.height {
            self.renderer
                .resize(width, height)
                .map_err(|error| format!("renderer resize failed: {error}"))?;
            self.width = width;
            self.height = height;
        }

        let (terrain, terrain_spec) = build_terrain(plan)?;
        let camera_frame = build_camera_frame(plan, width, height, camera)?;
        let mut view = ViewDescription::new(CameraView::default(), width, height)
            .with_camera_frame(camera_frame);
        view.elapsed_seconds = 0.0;
        view.frame_index = 0;

        let light = DirectionalLight {
            direction: plan.lighting.sun_direction,
            color: plan.lighting.sun_color,
            intensity: plan.lighting.sun_intensity,
            ambient: [0.07, 0.075, 0.09],
        };
        let csm = CsmSettings {
            cascade_count: plan.lighting.cascade_count,
            resolution: plan.lighting.shadow_resolution,
            lambda: plan.lighting.shadow_split_lambda,
            depth_bias: plan.lighting.shadow_depth_bias,
            shadow_strength: plan.lighting.shadow_strength,
        }
        .sanitized();

        let mut terrain_frame = TerrainFrame::from_camera_frame(&terrain, &camera_frame)
            .with_light(light)
            .with_shadows(csm)
            .with_material(TerrainMaterial::new(
                // SceneDocument v1 has no splat settings, so the preview uses a
                // neutral ground palette instead of the engine's scenario data.
                [0.12, 0.14, 0.08],
                [0.05, 0.13, 0.03],
                [0.11, 0.11, 0.10],
                [0.46, 0.50, 0.57],
            ))
            .with_max_chunks(MAX_TERRAIN_CHUNKS)
            .with_atmosphere(atmosphere_settings(plan));
        if let Some(water) = &plan.water {
            terrain_frame = terrain_frame.with_water(water_settings(water, &terrain_spec));
        }

        let pbr = PbrFrame::with_draws(light, marker_draws(&camera_frame, &plan.markers))
            .with_shadows(true);
        let post = HdrPostSettings {
            exposure: plan.lighting.exposure,
            ..HdrPostSettings::default()
        };

        self.renderer
            .render_with_pbr_and_terrain_hdr(
                &PreparedFrame::default(),
                &view,
                &pbr,
                &terrain_frame,
                post,
            )
            .map_err(|error| format!("render failed: {error}"))?;
        let (read_width, read_height, rgba) = self
            .renderer
            .read_offscreen_rgba()
            .map_err(|error| format!("readback failed: {error}"))?;
        if read_width != width || read_height != height {
            return Err(format!(
                "readback returned {read_width}x{read_height}, expected {width}x{height}"
            ));
        }
        Ok(rgba)
    }
}

fn validate_render_size(width: u32, height: u32) -> Result<(), String> {
    if width == 0 || height == 0 {
        return Err("render size must be non-zero".to_string());
    }
    if width > MAX_PREVIEW_DIMENSION || height > MAX_PREVIEW_DIMENSION {
        return Err(format!(
            "requested {width}x{height} exceeds the {MAX_PREVIEW_DIMENSION} pixel preview limit"
        ));
    }
    Ok(())
}

/// Render a planned scene into tightly packed top-down RGBA8 pixels using the
/// frozen one-shot camera contract (yaw/pitch angles or the overview default).
pub fn render_to_rgba(
    plan: &PreviewPlan,
    width: u32,
    height: u32,
    camera: Option<&CameraSpec>,
) -> Result<Vec<u8>, String> {
    let mut preview = HeadlessPreview::new(width, height)?;
    preview.render(plan, width, height, &PreviewCamera::Angles(camera))
}

/// Render a planned scene with an explicit eye/target camera (session mode).
pub fn render_to_rgba_look_at(
    plan: &PreviewPlan,
    width: u32,
    height: u32,
    camera: &LookAtCamera,
) -> Result<Vec<u8>, String> {
    let mut preview = HeadlessPreview::new(width, height)?;
    preview.render(plan, width, height, &PreviewCamera::LookAt(camera))
}

fn create_headless_renderer(width: u32, height: u32) -> Result<WgpuRenderer, String> {
    let mut errors = Vec::new();
    for backend in [
        NativeBackend::Auto,
        NativeBackend::Vulkan,
        NativeBackend::Dx12,
        NativeBackend::Gl,
    ] {
        let options = RendererOptions {
            requested_backend: backend,
            vsync: false,
            model_dir: None,
            sky_dir: None,
            ..RendererOptions::default()
        };
        match WgpuRenderer::new_headless(options, width, height) {
            Ok(renderer) => return Ok(renderer),
            Err(error) => errors.push(format!("{}: {error}", backend.name())),
        }
    }
    Err(format!(
        "no headless wgpu adapter/device available ({})",
        errors.join("; ")
    ))
}

fn build_camera_frame(
    plan: &PreviewPlan,
    width: u32,
    height: u32,
    camera: &PreviewCamera<'_>,
) -> Result<CameraFrame, String> {
    let target = Vec3::new(
        plan.camera_target[0] as f32,
        plan.camera_target[1] as f32,
        plan.camera_target[2] as f32,
    );
    let (eye, look_target, fov_y) = match camera {
        PreviewCamera::Angles(camera) => {
            if let Some(camera) = camera {
                let eye = Vec3::from(camera.eye);
                let forward = forward_from_angles(camera.yaw_degrees, camera.pitch_degrees);
                (eye, eye + forward, CAMERA_FOV_Y)
            } else {
                let distance = overview_distance(plan);
                let forward = forward_from_angles(
                    DEFAULT_OVERVIEW_YAW_DEGREES,
                    DEFAULT_OVERVIEW_PITCH_DEGREES,
                );
                (target - forward * distance, target, CAMERA_FOV_Y)
            }
        }
        PreviewCamera::LookAt(camera) => {
            let eye = Vec3::new(
                camera.position[0] as f32,
                camera.position[1] as f32,
                camera.position[2] as f32,
            );
            let target = Vec3::new(
                camera.target[0] as f32,
                camera.target[1] as f32,
                camera.target[2] as f32,
            );
            let fov_y = camera
                .fov_y
                .map(fov_degrees_to_radians)
                .transpose()?
                .unwrap_or(CAMERA_FOV_Y);
            (eye, target, fov_y)
        }
    };
    if !eye.is_finite() || !look_target.is_finite() || (look_target - eye).length_squared() < 1.0e-8
    {
        return Err("camera is degenerate".to_string());
    }
    CameraFrame::from_look_at(
        eye,
        look_target,
        fov_y,
        CAMERA_NEAR,
        CAMERA_FAR,
        width as f32,
        height as f32,
    )
    .map_err(|error| format!("invalid camera: {error}"))
}

fn fov_degrees_to_radians(degrees: f32) -> Result<f32, String> {
    if !degrees.is_finite() || !(0.1..180.0).contains(&degrees) {
        return Err(format!(
            "camera fovY must be in 0.1..180 degrees, got {degrees}"
        ));
    }
    Ok(degrees.to_radians())
}

fn overview_distance(plan: &PreviewPlan) -> f32 {
    let terrain_distance = plan
        .terrain
        .as_ref()
        .map(|terrain| f64::from(terrain.world_size_meters) * 0.03)
        .unwrap_or(0.0);
    let spread_distance = plan.camera_spread * 1.5;
    let distance = 160.0_f64
        .max(spread_distance)
        .max(terrain_distance)
        .min(20_000.0);
    distance as f32
}

/// Yaw `0` looks toward `-Z`, `+90` toward `+X`; positive pitch looks up.
fn forward_from_angles(yaw_degrees: f32, pitch_degrees: f32) -> Vec3 {
    let yaw = yaw_degrees.to_radians();
    let pitch = pitch_degrees.to_radians();
    Vec3::new(
        pitch.cos() * yaw.sin(),
        pitch.sin(),
        -pitch.cos() * yaw.cos(),
    )
    .normalize_or_zero()
}

fn build_terrain(plan: &PreviewPlan) -> Result<(Terrain, TerrainSpec), String> {
    let spec = plan.terrain.clone().unwrap_or(TerrainSpec {
        world_size_meters: 4_096.0,
        chunks_x: 32,
        chunks_z: 32,
        height_scale_meters: 1.0,
        max_lod_levels: 4,
        base_segments: 16,
        lod_screen_error_pixels: 16.0,
        lod_hysteresis: 0.1,
        skirt_depth_meters: 8.0,
    });
    let mut config = TerrainConfig::new(
        spec.world_size_meters,
        spec.chunks_x,
        spec.chunks_z,
        spec.height_scale_meters,
        spec.max_lod_levels,
    )
    .map_err(|error| format!("invalid preview terrain config: {error}"))?;
    config.base_segments = spec.base_segments;
    config.lod_hysteresis = spec.lod_hysteresis;
    config.skirt_depth_meters = spec.skirt_depth_meters;
    let heightmap = if plan.terrain.is_some() {
        Heightmap::from_fn(HEIGHTMAP_SAMPLES, HEIGHTMAP_SAMPLES, |x, z| {
            preview_height(x, z, HEIGHTMAP_SAMPLES)
        })
    } else {
        // Neutral ground for scenes that do not declare terrain.
        Heightmap::flat(129, 129, 0.0)
    }
    .map_err(|error| format!("cannot build preview heightmap: {error}"))?;
    let terrain = Terrain::new(config, heightmap)
        .map_err(|error| format!("cannot build terrain: {error}"))?;
    Ok((terrain, spec))
}

/// Deterministic multi-frequency relief for authoring previews. SceneDocument
/// v1 carries terrain settings but no height samples, so this is preview-only
/// geometry, not game terrain.
fn preview_height(x: u32, z: u32, samples: u32) -> f32 {
    let u = x as f32 / (samples - 1) as f32;
    let v = z as f32 / (samples - 1) as f32;
    let waves = 0.16 * (u * TAU * 7.0).sin()
        + 0.13 * (v * TAU * 5.0).cos()
        + 0.09 * ((u + v) * TAU * 13.0).sin()
        + 0.14 * ((u - v) * TAU * 41.0).sin()
        + 0.10 * ((u * 1.3 + v * 0.7) * TAU * 120.0).sin()
        + 0.08 * ((u * 0.4 - v * 1.1) * TAU * 73.0).cos();
    let noise = (0.45 + waves).clamp(0.0, 1.0);
    0.005 + 0.14 * noise
}

fn atmosphere_settings(plan: &PreviewPlan) -> AtmosphereSettings {
    let sky: &SkySpec = &plan.sky;
    AtmosphereSettings {
        sun_direction: plan.lighting.sun_direction,
        sun_color: plan.lighting.sun_color,
        sun_intensity: plan.lighting.sun_intensity,
        zenith_color: sky.zenith_color,
        horizon_color: sky.horizon_color,
        ground_color: sky.ground_color,
        fog_color: sky.fog_color,
        fog_density: sky.fog_density,
        fog_height_falloff: sky.fog_height_falloff,
        sun_disk_size: sky.sun_disk_size,
        sky_intensity: sky.sky_intensity,
    }
    .sanitized()
}

fn water_settings(water: &WaterSpec, terrain: &TerrainSpec) -> WaterSettings {
    let world_size = terrain.world_size_meters.max(1.0);
    let scale = water.mesh_scale.clamp(0.01, 16.0);
    let radius = (world_size * 0.15 * scale).clamp(16.0, 65_536.0);
    let outer_radius = (world_size * 0.5 * scale).clamp(radius, 65_536.0);
    WaterSettings {
        enabled: true,
        water_level: water.water_level,
        radius,
        outer_radius,
        lod_rings: 4,
        grid_quads: 128,
        opacity: water.opacity,
        wave_amplitude: water.wave_amplitude,
        wave_frequency: water.wave_frequency,
        // The preview has no authored foam/screen-space settings; a light
        // shoreline band reads better than the engine's full-strength default.
        foam_strength: 0.25,
        foam_thickness: 1.2,
        ..WaterSettings::default()
    }
    .sanitized()
}

fn marker_draws(camera: &CameraFrame, markers: &[MarkerSpec]) -> Vec<PbrDraw> {
    markers
        .iter()
        .map(|marker| {
            let material = Material::new(
                [marker.color[0], marker.color[1], marker.color[2], 1.0],
                0.0,
                0.42,
                [0.01, 0.01, 0.012],
            );
            let model = camera.render_model(marker.model);
            if marker.sphere {
                PbrDraw::sphere(model, material)
            } else {
                PbrDraw::cube(model, material)
            }
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn camera_angles_follow_the_documented_convention() {
        let forward = forward_from_angles(0.0, 0.0);
        assert!((forward - Vec3::new(0.0, 0.0, -1.0)).length() < 1.0e-5);
        let right = forward_from_angles(90.0, 0.0);
        assert!((right - Vec3::new(1.0, 0.0, 0.0)).length() < 1.0e-5);
        let up = forward_from_angles(0.0, 90.0);
        assert!((up - Vec3::new(0.0, 1.0, 0.0)).length() < 1.0e-5);
    }

    #[test]
    fn heightmap_relief_stays_normalized_and_deterministic() {
        let samples = HEIGHTMAP_SAMPLES;
        let first = preview_height(10, 20, samples);
        let second = preview_height(10, 20, samples);
        assert_eq!(first, second);
        for z in (0..samples).step_by(17) {
            for x in (0..samples).step_by(13) {
                let value = preview_height(x, z, samples);
                assert!(value.is_finite());
                assert!((0.0..=1.0).contains(&value));
            }
        }
    }

    #[test]
    fn preview_heightmap_has_visible_relief_at_camera_scale() {
        let path = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("tests/fixtures/verdant-basin.scene.json");
        let json = std::fs::read_to_string(path).expect("fixture is readable");
        let scene = crate::scene::SceneDocument::from_json(&json).expect("fixture parses");
        let plan = crate::scene::PreviewPlan::from_scene(&scene);
        let terrain = plan.terrain.as_ref().expect("fixture terrain");
        assert_eq!(512.0, terrain.height_scale_meters);
        let (terrain, _) = build_terrain(&plan).expect("preview terrain");
        let center = terrain.height_at(120.0, -48.0).expect("height");
        let mut minimum = center;
        let mut maximum = center;
        for x in (-300..=300).step_by(25) {
            for z in (-300..=300).step_by(25) {
                let height = terrain
                    .height_at(120.0 + x as f32, -48.0 + z as f32)
                    .expect("height");
                minimum = minimum.min(height);
                maximum = maximum.max(height);
            }
        }
        assert!(
            maximum - minimum > 5.0,
            "expected visible preview relief, got {minimum}..{maximum}"
        );
    }

    #[test]
    fn zero_and_oversized_dimensions_are_rejected_before_gpu_work() {
        let plan = crate::scene::PreviewPlan {
            terrain: None,
            water: None,
            lighting: Default::default(),
            sky: Default::default(),
            markers: Vec::new(),
            camera_target: [0.0; 3],
            camera_spread: 0.0,
            marker_size: 8.0,
            warnings: Vec::new(),
        };
        assert!(render_to_rgba(&plan, 0, 10, None).is_err());
        assert!(render_to_rgba(&plan, 10, 0, None).is_err());
        assert!(render_to_rgba(&plan, MAX_PREVIEW_DIMENSION + 1, 10, None).is_err());
    }
}
