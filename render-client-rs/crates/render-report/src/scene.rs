//! Deterministic acceptance scene definitions used by the report and goldens.
//!
//! The builders mirror `crates/wgpu-renderer/tests/acceptance_scenes.rs` with the
//! same public `oncraft-client-core`/`oncraft-wgpu-renderer` APIs. Keeping a
//! library copy lets the CLI and the golden tool share one definition instead of
//! depending on test-only code. Scene content is fixed; only the viewport size
//! and the measured frame count are configurable.

use glam::camera::rh::{proj::directx, view::look_at_mat4};
use glam::{Mat4, Quat, Vec3};
use oncraft_client_core::{
    CameraFrame, CameraView, FrameTimings, Heightmap, LodCamera, PreparedFrame, Terrain,
    TerrainConfig, ViewDescription, BASE_CAMERA_DISTANCE, CAMERA_FAR, CAMERA_FOV_Y, CAMERA_NEAR,
};
use oncraft_wgpu_renderer::{
    AtmosphereSettings, CsmSettings, DirectionalLight, HdrPostSettings, Ibl, Material, PbrDraw,
    PbrFrame, RenderError, TerrainFrame, TerrainMaterial, TerrainNormalMaps, TerrainShadowCamera,
    TerrainTextures, VegetationSettings, WaterSettings, WgpuRenderer,
};

use crate::report::{SceneCounts, ShadowCasters};

/// Canonical scene categories exposed by `--scene`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub enum SceneKind {
    /// Empty sRGB space frame; the default renderer path and pixel baseline.
    Space,
    /// Crysis-like 16 km terrain with vegetation, water, CSM and atmosphere.
    Terrain,
    /// Morrowind-like terrain with PBR props, vegetation and the shared CSM.
    Mixed,
    /// FlatOut-like track with PBR cars, terrain and shared shadows.
    Race,
}

impl SceneKind {
    /// Deterministic report order.
    pub const ALL: [SceneKind; 4] = [
        SceneKind::Space,
        SceneKind::Terrain,
        SceneKind::Mixed,
        SceneKind::Race,
    ];

    pub fn name(self) -> &'static str {
        match self {
            SceneKind::Space => "space",
            SceneKind::Terrain => "terrain",
            SceneKind::Mixed => "mixed",
            SceneKind::Race => "race",
        }
    }

    pub fn parse(value: &str) -> Option<Self> {
        match value {
            "space" => Some(SceneKind::Space),
            "terrain" => Some(SceneKind::Terrain),
            "mixed" => Some(SceneKind::Mixed),
            "race" => Some(SceneKind::Race),
            _ => None,
        }
    }

    fn base_elapsed(self) -> f32 {
        match self {
            SceneKind::Space => 1.0,
            SceneKind::Terrain => 2.0,
            SceneKind::Mixed => 4.0,
            SceneKind::Race => 3.0,
        }
    }
}

enum SceneData {
    Space,
    Terrain {
        terrain: Terrain,
        camera: Vec3,
        view_proj: Mat4,
    },
    Mixed {
        terrain: Terrain,
        camera: CameraFrame,
        props: PbrFrame,
    },
    Race {
        terrain: Terrain,
        camera: CameraFrame,
        props: PbrFrame,
    },
}

/// One prepared acceptance scene. Rendering a frame borrows the owned terrain
/// and texture data to build a [`TerrainFrame`]; nothing is rebuilt on the GPU
/// unless the renderer's own cache misses.
pub struct SceneRunner {
    kind: SceneKind,
    width: u32,
    height: u32,
    prepared: PreparedFrame,
    textures: TerrainTextures,
    normal_maps: TerrainNormalMaps,
    light: DirectionalLight,
    ibl: Ibl,
    data: SceneData,
}

impl SceneRunner {
    pub fn new(kind: SceneKind, width: u32, height: u32, ibl: &Ibl) -> Self {
        let light = light();
        let data = match kind {
            SceneKind::Space => SceneData::Space,
            SceneKind::Terrain => {
                let terrain = crysis_terrain();
                let camera_z = 1_200.0;
                let ground = ground_height(&terrain, 0.0, camera_z);
                let camera = Vec3::new(0.0, ground + 20.0, camera_z);
                let target = Vec3::new(0.0, ground + 10.0, 0.0);
                let view_proj = relative_view(width, height, target - camera, 0.5, 50_000.0);
                SceneData::Terrain {
                    terrain,
                    camera,
                    view_proj,
                }
            }
            SceneKind::Mixed => {
                let terrain = morrowind_terrain();
                let camera = scene_frame(width, height, 250.0);
                let props =
                    PbrFrame::with_draws(light, relative_draws(&camera, ruin_draws(&terrain)))
                        .with_ibl(ibl.clone())
                        .with_shadows(true);
                SceneData::Mixed {
                    terrain,
                    camera,
                    props,
                }
            }
            SceneKind::Race => {
                let terrain = flatout_terrain();
                let camera = scene_frame(width, height, 80.0);
                let props =
                    PbrFrame::with_draws(light, relative_draws(&camera, car_draws(&terrain)))
                        .with_ibl(ibl.clone())
                        .with_shadows(true);
                SceneData::Race {
                    terrain,
                    camera,
                    props,
                }
            }
        };

        Self {
            kind,
            width,
            height,
            prepared: PreparedFrame::default(),
            textures: TerrainTextures::default(),
            normal_maps: TerrainNormalMaps::default(),
            light,
            ibl: ibl.clone(),
            data,
        }
    }

    pub fn kind(&self) -> SceneKind {
        self.kind
    }

    /// Render measured frame `frame_index`. The elapsed time advances by a fixed
    /// step so the scene is animated between frames but fully deterministic.
    pub fn render(
        &self,
        renderer: &mut WgpuRenderer,
        frame_index: usize,
    ) -> Result<FrameTimings, RenderError> {
        let elapsed = self.kind.base_elapsed() + frame_index as f32 * 0.05;
        let view = self.view(elapsed);
        match &self.data {
            SceneData::Space => renderer.render(&self.prepared, &view),
            SceneData::Terrain {
                terrain,
                camera,
                view_proj,
            } => {
                let frame = TerrainFrame::new(
                    terrain,
                    [
                        f64::from(camera.x),
                        f64::from(camera.y),
                        f64::from(camera.z),
                    ],
                    *view_proj,
                    LodCamera::new(*camera),
                )
                // Keep the chunk count below the default terrain cache so a
                // debug build does not thrash the LRU and inflate CPU submit.
                .with_max_chunks(220)
                .with_material(terrain_material())
                .with_textures(&self.textures)
                .with_normal_maps(&self.normal_maps)
                .with_light(self.light)
                .with_shadows(CsmSettings::default())
                .with_shadow_camera(TerrainShadowCamera {
                    far: 4_000.0,
                    ..TerrainShadowCamera::from_view_proj(*view_proj)
                })
                .with_atmosphere(atmosphere())
                .with_pbr_lighting(true)
                .with_ibl(self.ibl.clone())
                .with_vegetation(grass_settings())
                .with_water(water_settings(24.0, 6_000.0, 64));
                renderer.render_with_terrain_hdr(
                    &self.prepared,
                    &view,
                    &frame,
                    HdrPostSettings::default(),
                )
            }
            SceneData::Mixed {
                terrain,
                camera,
                props,
            } => {
                let frame = TerrainFrame::from_camera_frame(terrain, camera)
                    .with_max_chunks(192)
                    .with_material(terrain_material())
                    .with_textures(&self.textures)
                    .with_normal_maps(&self.normal_maps)
                    .with_light(self.light)
                    .with_shadows(CsmSettings::default())
                    .with_atmosphere(bluish_atmosphere())
                    .with_pbr_lighting(true)
                    .with_ibl(self.ibl.clone())
                    .with_vegetation(grass_settings());
                renderer.render_with_pbr_and_terrain_hdr(
                    &self.prepared,
                    &view,
                    props,
                    &frame,
                    HdrPostSettings::default(),
                )
            }
            SceneData::Race {
                terrain,
                camera,
                props,
            } => {
                let frame = TerrainFrame::from_camera_frame(terrain, camera)
                    .with_max_chunks(96)
                    .with_material(terrain_material())
                    .with_textures(&self.textures)
                    .with_normal_maps(&self.normal_maps)
                    .with_light(self.light)
                    .with_shadows(CsmSettings::default())
                    .with_atmosphere(bluish_atmosphere())
                    .with_pbr_lighting(true)
                    .with_ibl(self.ibl.clone());
                renderer.render_with_pbr_and_terrain_hdr(
                    &self.prepared,
                    &view,
                    props,
                    &frame,
                    HdrPostSettings::default(),
                )
            }
        }
    }

    /// Draw/instance/pass counters of the last rendered frame.
    pub fn counts(&self, renderer: &WgpuRenderer) -> SceneCounts {
        let mut counts = SceneCounts::default();
        let pbr_draws = match &self.data {
            SceneData::Mixed { props, .. } | SceneData::Race { props, .. } => props.draws.len(),
            _ => 0,
        };
        counts.pbr_draws = pbr_draws;
        if matches!(
            self.kind,
            SceneKind::Terrain | SceneKind::Mixed | SceneKind::Race
        ) {
            counts.terrain_draws = renderer.terrain_draw_count();
            counts.vegetation_instances = renderer.terrain_vegetation_instances();
            counts.water_vertices = renderer.terrain_water_vertices();
            counts.shadow_cascades = renderer.terrain_shadow_cascades();
        }
        if matches!(self.kind, SceneKind::Mixed | SceneKind::Race) {
            let [pbr, terrain, vegetation] = renderer.shared_shadow_casters();
            counts.shared_shadow_casters = ShadowCasters {
                pbr,
                terrain,
                vegetation,
            };
        }
        counts
    }

    fn view(&self, elapsed_seconds: f32) -> ViewDescription {
        match &self.data {
            SceneData::Space | SceneData::Terrain { .. } => {
                space_view(self.width, self.height, elapsed_seconds)
            }
            SceneData::Mixed { camera, .. } => {
                scene_frame_view(self.width, self.height, 250.0, *camera, elapsed_seconds)
            }
            SceneData::Race { camera, .. } => {
                scene_frame_view(self.width, self.height, 80.0, *camera, elapsed_seconds)
            }
        }
    }
}

fn space_view(width: u32, height: u32, elapsed_seconds: f32) -> ViewDescription {
    let camera = CameraView {
        view_width: width as f32,
        view_height: height as f32,
        ..CameraView::default()
    };
    let mut view = ViewDescription::new(camera, width, height);
    view.elapsed_seconds = elapsed_seconds;
    view
}

fn scene_camera(width: u32, height: u32, distance: f32) -> CameraView {
    CameraView {
        zoom: BASE_CAMERA_DISTANCE / distance,
        yaw: 0.0,
        view_width: width as f32,
        view_height: height as f32,
        ..CameraView::default()
    }
}

fn relative_view(width: u32, height: u32, direction: Vec3, near: f32, far: f32) -> Mat4 {
    let view = look_at_mat4(Vec3::ZERO, direction, Vec3::Y);
    let projection = directx::perspective(
        std::f32::consts::FRAC_PI_3,
        width as f32 / height as f32,
        near,
        far,
    );
    projection * view
}

fn scene_frame(width: u32, height: u32, distance: f32) -> CameraFrame {
    let eye = Vec3::new(0.0, 0.7 * distance, distance);
    CameraFrame::from_look_at(
        eye,
        Vec3::ZERO,
        CAMERA_FOV_Y,
        CAMERA_NEAR,
        CAMERA_FAR,
        width as f32,
        height as f32,
    )
    .expect("valid acceptance camera frame")
}

fn scene_frame_view(
    width: u32,
    height: u32,
    distance: f32,
    frame: CameraFrame,
    elapsed_seconds: f32,
) -> ViewDescription {
    let mut view = ViewDescription::new(scene_camera(width, height, distance), width, height)
        .with_camera_frame(frame);
    view.elapsed_seconds = elapsed_seconds;
    view
}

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

fn ground_height(terrain: &Terrain, x: f32, z: f32) -> f32 {
    terrain.sample_at(x, z).expect("camera above world") * terrain.config().height_scale
}

fn prop_transform(position: Vec3, scale: Vec3, yaw: f32) -> Mat4 {
    Mat4::from_scale_rotation_translation(scale, Quat::from_rotation_y(yaw), position)
}

fn smoothstep(edge0: f32, edge1: f32, value: f32) -> f32 {
    let t = ((value - edge0) / (edge1 - edge0)).clamp(0.0, 1.0);
    t * t * (3.0 - 2.0 * t)
}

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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn scene_names_round_trip_in_stable_order() {
        for scene in SceneKind::ALL {
            assert_eq!(Some(scene), SceneKind::parse(scene.name()));
        }
        assert_eq!(None, SceneKind::parse("battlefield"));
        let names: Vec<&str> = SceneKind::ALL.iter().map(|scene| scene.name()).collect();
        assert_eq!(vec!["space", "terrain", "mixed", "race"], names);
    }

    #[test]
    fn scene_builders_are_pure_and_deterministic() {
        // The CPU-side scene data must not need a GPU; repeated builds produce
        // the same terrain samples and prop transforms.
        let first = crysis_terrain();
        let second = crysis_terrain();
        for (x, z) in [(0.0, 1200.0), (-300.0, 400.0), (120.0, -80.0)] {
            assert_eq!(first.sample_at(x, z), second.sample_at(x, z));
        }
        let race = flatout_terrain();
        let first_cars = car_draws(&race);
        let second_cars = car_draws(&race);
        assert_eq!(first_cars.len(), second_cars.len());
        assert_eq!(43, first_cars.len());
        let morrowind = morrowind_terrain();
        assert_eq!(16, ruin_draws(&morrowind).len());
    }
}
