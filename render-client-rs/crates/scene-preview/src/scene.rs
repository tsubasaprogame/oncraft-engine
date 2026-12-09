//! Read-only SceneDocument v1 parsing, validation and preview planning.
//!
//! The preview deliberately understands only authoring data from
//! `docs/SCENE_FORMAT.md`. It never invents gameplay state: unsupported
//! components are reported to the caller and skipped.

use std::collections::{BTreeMap, BTreeSet};
use std::fmt;

use glam::{EulerRot, Mat4, Quat, Vec3};
use serde::Deserialize;

/// Current SceneDocument container version understood by the preview.
pub const SCENE_FORMAT_VERSION: u32 = 1;

/// Component ids that represent environment content instead of a scene prop.
const ENVIRONMENT_COMPONENTS: [&str; 5] = ["lighting", "sky", "terrain", "water", "vegetation"];

/// A scene parse/validation failure. The CLI maps this to exit code 3.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SceneError(pub String);

impl fmt::Display for SceneError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        formatter.write_str(&self.0)
    }
}

impl std::error::Error for SceneError {}

impl SceneError {
    fn new(message: impl Into<String>) -> Self {
        Self(message.into())
    }
}

/// A tagged scene property value (`FLOAT`, `INT`, `BOOL`, `STRING`, `ENUM`,
/// `VECTOR3`, `ASSET`).
#[derive(Debug, Clone, Deserialize, PartialEq)]
#[serde(tag = "type", content = "value")]
pub enum PropertyValue {
    #[serde(rename = "FLOAT")]
    Float(f64),
    #[serde(rename = "INT")]
    Int(i64),
    #[serde(rename = "BOOL")]
    Bool(bool),
    #[serde(rename = "STRING")]
    String(String),
    #[serde(rename = "ENUM")]
    Enum(String),
    #[serde(rename = "VECTOR3")]
    Vector3(SceneVector),
    #[serde(rename = "ASSET")]
    Asset(SceneAssetRef),
}

impl PropertyValue {
    pub fn as_f32(&self) -> Option<f32> {
        match self {
            Self::Float(value) => Some(*value as f32),
            Self::Int(value) => Some(*value as f32),
            _ => None,
        }
    }

    pub fn as_i64(&self) -> Option<i64> {
        match self {
            Self::Int(value) => Some(*value),
            Self::Float(value) if value.fract() == 0.0 => Some(*value as i64),
            _ => None,
        }
    }

    pub fn as_bool(&self) -> Option<bool> {
        match self {
            Self::Bool(value) => Some(*value),
            _ => None,
        }
    }

    pub fn as_vector3(&self) -> Option<SceneVector> {
        match self {
            Self::Vector3(value) => Some(*value),
            _ => None,
        }
    }

    fn is_finite(&self) -> bool {
        match self {
            Self::Float(value) => value.is_finite(),
            Self::Vector3(value) => value.is_finite(),
            _ => true,
        }
    }
}

#[derive(Debug, Clone, Copy, Deserialize, PartialEq)]
pub struct SceneVector {
    #[serde(default)]
    pub x: f64,
    #[serde(default)]
    pub y: f64,
    #[serde(default)]
    pub z: f64,
}

impl Default for SceneVector {
    fn default() -> Self {
        Self {
            x: 0.0,
            y: 0.0,
            z: 0.0,
        }
    }
}

impl SceneVector {
    pub const ZERO: Self = Self {
        x: 0.0,
        y: 0.0,
        z: 0.0,
    };
    pub const ONE: Self = Self {
        x: 1.0,
        y: 1.0,
        z: 1.0,
    };

    pub fn is_finite(self) -> bool {
        self.x.is_finite() && self.y.is_finite() && self.z.is_finite()
    }

    pub fn to_vec3(self) -> Vec3 {
        Vec3::new(self.x as f32, self.y as f32, self.z as f32)
    }

    pub fn to_array_f32(self) -> [f32; 3] {
        [self.x as f32, self.y as f32, self.z as f32]
    }
}

#[derive(Debug, Clone, Deserialize, PartialEq)]
pub struct SceneAssetRef {
    #[serde(default)]
    pub custom: Option<String>,
    #[serde(default)]
    pub standard: Option<String>,
}

#[derive(Debug, Clone, Deserialize, PartialEq)]
pub struct SceneTransform {
    #[serde(default)]
    pub position: SceneVector,
    #[serde(default)]
    pub rotation: SceneVector,
    #[serde(default = "SceneVector::one")]
    pub scale: SceneVector,
}

impl SceneVector {
    const fn one() -> Self {
        Self::ONE
    }
}

impl Default for SceneTransform {
    fn default() -> Self {
        Self {
            position: SceneVector::ZERO,
            rotation: SceneVector::ZERO,
            scale: SceneVector::ONE,
        }
    }
}

impl SceneTransform {
    pub fn local_matrix(&self) -> Mat4 {
        let rotation = Quat::from_euler(
            EulerRot::XYZ,
            self.rotation.x.to_radians() as f32,
            self.rotation.y.to_radians() as f32,
            self.rotation.z.to_radians() as f32,
        );
        Mat4::from_scale_rotation_translation(
            self.scale.to_vec3(),
            rotation,
            self.position.to_vec3(),
        )
    }
}

#[derive(Debug, Clone, Deserialize, PartialEq)]
pub struct SceneComponent {
    #[serde(default = "default_true")]
    pub enabled: bool,
    #[serde(default)]
    pub properties: BTreeMap<String, PropertyValue>,
}

fn default_true() -> bool {
    true
}

impl SceneComponent {
    pub fn property(&self, name: &str) -> Option<&PropertyValue> {
        self.properties.get(name)
    }

    pub fn f32_property(&self, name: &str) -> Option<f32> {
        self.property(name).and_then(PropertyValue::as_f32)
    }

    pub fn i64_property(&self, name: &str) -> Option<i64> {
        self.property(name).and_then(PropertyValue::as_i64)
    }

    pub fn bool_property(&self, name: &str) -> Option<bool> {
        self.property(name).and_then(PropertyValue::as_bool)
    }

    pub fn vector_property(&self, name: &str) -> Option<SceneVector> {
        self.property(name).and_then(PropertyValue::as_vector3)
    }
}

#[derive(Debug, Clone, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct SceneEntity {
    #[serde(default)]
    pub id: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub parent_id: Option<String>,
    #[serde(default)]
    pub order: i64,
    #[serde(default = "default_true")]
    pub active: bool,
    #[serde(default)]
    pub layer: Option<String>,
    #[serde(default)]
    pub tags: Vec<String>,
    #[serde(default)]
    pub transform: SceneTransform,
    #[serde(default)]
    pub components: BTreeMap<String, SceneComponent>,
}

#[derive(Debug, Clone, Deserialize, Default, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct SceneMetadata {
    #[serde(default)]
    pub description: Option<String>,
    #[serde(default)]
    pub author: Option<String>,
    #[serde(default)]
    pub player_start_entity_id: Option<String>,
}

#[derive(Debug, Clone, Deserialize, PartialEq)]
pub struct SceneDocument {
    pub version: u32,
    #[serde(default)]
    pub id: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub metadata: SceneMetadata,
    #[serde(default)]
    pub entities: Vec<SceneEntity>,
}

/// Largest absolute transform channel the preview accepts. This is far beyond
/// the scene-format ranges but keeps f32 composition finite.
const MAX_TRANSFORM_CHANNEL: f64 = 1.0e9;

fn transform_is_preview_safe(transform: &SceneTransform) -> bool {
    let safe = |value: SceneVector| {
        [value.x, value.y, value.z]
            .iter()
            .all(|channel| channel.is_finite() && channel.abs() <= MAX_TRANSFORM_CHANNEL)
    };
    safe(transform.position) && safe(transform.rotation) && safe(transform.scale)
}

/// Parsed, validated scene plus every entity's world matrix.
#[derive(Debug, Clone)]
pub struct ValidatedScene {
    pub document: SceneDocument,
    pub world_matrices: BTreeMap<String, Mat4>,
}

impl SceneDocument {
    /// Parse JSON and run the SceneDocument v1 structural checks this preview
    /// relies on (ids, parents, cycles, finite transforms/properties).
    pub fn from_json(json: &str) -> Result<ValidatedScene, SceneError> {
        let document: SceneDocument = serde_json::from_str(json)
            .map_err(|error| SceneError::new(format!("invalid scene JSON: {error}")))?;
        Self::validate(document)
    }

    pub fn validate(document: SceneDocument) -> Result<ValidatedScene, SceneError> {
        if document.version != SCENE_FORMAT_VERSION {
            return Err(SceneError::new(format!(
                "unsupported scene version {}; this preview supports version {}",
                document.version, SCENE_FORMAT_VERSION
            )));
        }
        if document.id.trim().is_empty() {
            return Err(SceneError::new("scene document id is blank"));
        }

        let mut by_id: BTreeMap<String, &SceneEntity> = BTreeMap::new();
        for entity in &document.entities {
            if entity.id.trim().is_empty() {
                return Err(SceneError::new("scene entity has a blank id"));
            }
            if by_id.insert(entity.id.clone(), entity).is_some() {
                return Err(SceneError::new(format!(
                    "duplicate scene entity id '{}'",
                    entity.id
                )));
            }
            if !entity.transform.position.is_finite()
                || !entity.transform.rotation.is_finite()
                || !entity.transform.scale.is_finite()
                || !transform_is_preview_safe(&entity.transform)
            {
                return Err(SceneError::new(format!(
                    "entity '{}' has a non-finite or out-of-range transform",
                    entity.id
                )));
            }
            for (component_id, component) in &entity.components {
                for (property, value) in &component.properties {
                    if !value.is_finite() {
                        return Err(SceneError::new(format!(
                            "entity '{}' component '{}' property '{}' is not finite",
                            entity.id, component_id, property
                        )));
                    }
                }
            }
        }
        for entity in &document.entities {
            if let Some(parent_id) = &entity.parent_id {
                if !by_id.contains_key(parent_id) {
                    return Err(SceneError::new(format!(
                        "entity '{}' references missing parent '{}'",
                        entity.id, parent_id
                    )));
                }
            }
        }
        if let Some(player_start) = &document.metadata.player_start_entity_id {
            if !by_id.contains_key(player_start) {
                return Err(SceneError::new(format!(
                    "metadata.playerStartEntityId references missing entity '{}'",
                    player_start
                )));
            }
        }

        // Iterative parent-chain walk: no recursion, so a long chain cannot
        // overflow the stack. `visiting` detects cycles before composing.
        for entity in &document.entities {
            let mut visiting = BTreeSet::new();
            let mut current = Some(entity);
            while let Some(node) = current {
                if !visiting.insert(node.id.clone()) {
                    return Err(SceneError::new(format!(
                        "parent cycle through entity '{}'",
                        node.id
                    )));
                }
                current = node
                    .parent_id
                    .as_ref()
                    .and_then(|parent_id| by_id.get(parent_id).copied());
            }
        }

        let mut world_matrices = BTreeMap::new();
        for entity in &document.entities {
            let mut chain = Vec::new();
            let mut current = Some(entity);
            while let Some(node) = current {
                chain.push(node);
                current = node
                    .parent_id
                    .as_ref()
                    .and_then(|parent_id| by_id.get(parent_id).copied());
            }
            let mut matrix = Mat4::IDENTITY;
            for node in chain.iter().rev() {
                matrix *= node.transform.local_matrix();
            }
            if !matrix.is_finite() {
                return Err(SceneError::new(format!(
                    "entity '{}' transform composition overflows",
                    entity.id
                )));
            }
            world_matrices.insert(entity.id.clone(), matrix);
        }

        Ok(ValidatedScene {
            document,
            world_matrices,
        })
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct LightingSpec {
    pub sun_direction: [f32; 3],
    pub sun_color: [f32; 3],
    pub sun_intensity: f32,
    pub sun_disk_size: f32,
    pub cascade_count: u32,
    pub shadow_resolution: u32,
    pub shadow_split_lambda: f32,
    pub shadow_depth_bias: f32,
    pub shadow_strength: f32,
    pub exposure: f32,
}

impl Default for LightingSpec {
    fn default() -> Self {
        Self {
            sun_direction: [0.45, 1.0, 0.3],
            sun_color: [1.0, 0.96, 0.9],
            sun_intensity: 3.0,
            sun_disk_size: 1.1,
            cascade_count: 4,
            shadow_resolution: 2048,
            shadow_split_lambda: 0.6,
            shadow_depth_bias: 0.0015,
            shadow_strength: 1.0,
            exposure: 1.0,
        }
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct SkySpec {
    pub sky_intensity: f32,
    pub zenith_color: [f32; 3],
    pub horizon_color: [f32; 3],
    pub ground_color: [f32; 3],
    pub fog_color: [f32; 3],
    pub fog_density: f32,
    pub fog_height_falloff: f32,
    pub sun_disk_size: f32,
    pub star_intensity: f32,
    pub seed: i32,
}

impl Default for SkySpec {
    fn default() -> Self {
        Self {
            sky_intensity: 1.0,
            zenith_color: [0.10, 0.26, 0.62],
            horizon_color: [0.62, 0.76, 0.92],
            ground_color: [0.13, 0.14, 0.12],
            fog_color: [0.62, 0.72, 0.82],
            fog_density: 0.00035,
            fog_height_falloff: 0.0009,
            sun_disk_size: 1.1,
            star_intensity: 1.6,
            seed: 1337,
        }
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct TerrainSpec {
    pub world_size_meters: f32,
    pub chunks_x: u32,
    pub chunks_z: u32,
    pub height_scale_meters: f32,
    pub max_lod_levels: u32,
    pub base_segments: u32,
    pub lod_screen_error_pixels: f32,
    pub lod_hysteresis: f32,
    pub skirt_depth_meters: f32,
}

impl Default for TerrainSpec {
    fn default() -> Self {
        Self {
            world_size_meters: 16_384.0,
            chunks_x: 64,
            chunks_z: 64,
            height_scale_meters: 512.0,
            max_lod_levels: 4,
            base_segments: 32,
            lod_screen_error_pixels: 16.0,
            lod_hysteresis: 0.1,
            skirt_depth_meters: 64.0,
        }
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct WaterSpec {
    pub water_level: f32,
    pub wave_amplitude: f32,
    pub wave_frequency: f32,
    pub opacity: f32,
    /// Entity scale used to size the preview water plane.
    pub mesh_scale: f32,
}

impl Default for WaterSpec {
    fn default() -> Self {
        Self {
            water_level: 0.0,
            wave_amplitude: 0.6,
            wave_frequency: 0.08,
            opacity: 0.85,
            mesh_scale: 1.0,
        }
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct MarkerSpec {
    pub entity_id: String,
    pub kind: String,
    pub model: Mat4,
    pub color: [f32; 3],
    pub sphere: bool,
}

#[derive(Debug, Clone)]
pub struct PreviewPlan {
    pub terrain: Option<TerrainSpec>,
    pub water: Option<WaterSpec>,
    pub lighting: LightingSpec,
    pub sky: SkySpec,
    pub markers: Vec<MarkerSpec>,
    pub camera_target: [f64; 3],
    pub camera_spread: f64,
    pub marker_size: f32,
    pub warnings: Vec<String>,
}

impl PreviewPlan {
    pub fn from_scene(scene: &ValidatedScene) -> Self {
        let document = &scene.document;
        let mut warnings = Vec::new();
        let mut warn = |message: String| {
            if !warnings.iter().any(|existing| existing == &message) {
                warnings.push(message);
            }
        };

        let lighting = Self::read_lighting(scene, &mut warn);
        let (mut sky, sky_declares_sun_disk) = Self::read_sky(scene, &mut warn);
        let terrain = Self::read_terrain(scene, &mut warn);
        let water = Self::read_water(scene, &mut warn);
        Self::report_unsupported_components(scene, &mut warn);

        if !sky_declares_sun_disk {
            sky.sun_disk_size = lighting.sun_disk_size;
        }

        let children: BTreeSet<&str> = document
            .entities
            .iter()
            .filter_map(|entity| entity.parent_id.as_deref())
            .collect();

        let mut markers = Vec::new();
        for entity in &document.entities {
            if entity.parent_id.is_none() {
                continue;
            }
            if !entity.active {
                warn(format!(
                    "entity '{}' is inactive; it has no preview marker",
                    entity.id
                ));
                continue;
            }
            if children.contains(entity.id.as_str()) {
                warn(format!(
                    "entity '{}' is a container; it has no preview marker",
                    entity.id
                ));
                continue;
            }
            if entity
                .components
                .keys()
                .any(|component| ENVIRONMENT_COMPONENTS.contains(&component.as_str()))
            {
                // Represented by the terrain/water/sky paths (or explicitly
                // reported above when unsupported).
                continue;
            }

            let unknown_component = entity
                .components
                .keys()
                .find(|component| !ENVIRONMENT_COMPONENTS.contains(&component.as_str()))
                .cloned();
            if let Some(component) = &unknown_component {
                warn(format!(
                    "component '{}' on entity '{}' is not represented in the scene preview; drawing an entity marker",
                    component, entity.id
                ));
            }
            let kind = unknown_component.unwrap_or_else(|| "entity".to_string());
            let matrix = scene
                .world_matrices
                .get(&entity.id)
                .copied()
                .unwrap_or(Mat4::IDENTITY);
            markers.push(MarkerSpec::new(&entity.id, &kind, matrix));
        }

        let spread = marker_spread(&markers);
        let marker_size = (spread as f32 * 0.02).clamp(8.0, 400.0);
        for marker in &mut markers {
            marker.model = MarkerSpec::marker_model(marker.model, marker_size);
        }

        let mut target = marker_centroid(&markers).unwrap_or_else(|| {
            let y = terrain
                .as_ref()
                .map(|terrain| terrain.height_scale_meters as f64 * 0.25)
                .unwrap_or(0.0);
            [0.0, y, 0.0]
        });
        if let Some(matrix) = document
            .metadata
            .player_start_entity_id
            .as_ref()
            .and_then(|id| document.entities.iter().find(|entity| &entity.id == id))
            .filter(|entity| entity.parent_id.is_some() && entity.active)
            .and_then(|entity| scene.world_matrices.get(&entity.id))
        {
            let (_, _, translation) = matrix.to_scale_rotation_translation();
            target = [
                translation.x as f64,
                translation.y as f64,
                translation.z as f64,
            ];
        }

        Self {
            terrain,
            water,
            lighting,
            sky,
            markers,
            camera_target: target,
            camera_spread: spread,
            marker_size,
            warnings,
        }
    }

    fn read_lighting(scene: &ValidatedScene, warn: &mut impl FnMut(String)) -> LightingSpec {
        let mut spec = LightingSpec::default();
        for entity in &scene.document.entities {
            let Some(component) = entity.components.get("lighting") else {
                continue;
            };
            if !entity.active || !component.enabled {
                warn(format!(
                    "lighting on inactive/disabled entity '{}' is ignored",
                    entity.id
                ));
                continue;
            }
            if let Some(value) = component.vector_property("sunDirection") {
                spec.sun_direction = value.to_array_f32();
            }
            if let Some(value) = component.vector_property("sunColor") {
                spec.sun_color = value.to_array_f32();
            }
            if let Some(value) = component.f32_property("sunIntensity") {
                spec.sun_intensity = value.clamp(0.0, 64.0);
            }
            if let Some(value) = component.f32_property("sunDiskSize") {
                spec.sun_disk_size = value.clamp(0.05, 20.0);
            }
            if let Some(value) = component.i64_property("cascadeCount") {
                spec.cascade_count = value.clamp(1, 4) as u32;
            }
            if let Some(value) = component.i64_property("shadowResolution") {
                spec.shadow_resolution = value.clamp(16, 8192) as u32;
            }
            if let Some(value) = component.f32_property("shadowSplitLambda") {
                spec.shadow_split_lambda = value.clamp(0.0, 1.0);
            }
            if let Some(value) = component.f32_property("shadowDepthBias") {
                spec.shadow_depth_bias = value.clamp(0.0, 1.0);
            }
            if let Some(value) = component.f32_property("shadowStrength") {
                spec.shadow_strength = value.clamp(0.0, 1.0);
            }
            if let Some(value) = component.f32_property("exposure") {
                spec.exposure = value.clamp(0.0, 64.0);
            }
            break;
        }
        spec
    }

    fn read_sky(scene: &ValidatedScene, warn: &mut impl FnMut(String)) -> (SkySpec, bool) {
        let mut spec = SkySpec::default();
        let mut found_sky = false;
        let mut declares_sun_disk = false;
        for entity in &scene.document.entities {
            let Some(component) = entity.components.get("sky") else {
                continue;
            };
            if !entity.active || !component.enabled {
                warn(format!(
                    "sky on inactive/disabled entity '{}' is ignored",
                    entity.id
                ));
                continue;
            }
            found_sky = true;
            if let Some(value) = component.f32_property("skyIntensity") {
                spec.sky_intensity = value;
            }
            if let Some(value) = component.vector_property("zenithColor") {
                spec.zenith_color = value.to_array_f32();
            }
            if let Some(value) = component.vector_property("horizonColor") {
                spec.horizon_color = value.to_array_f32();
            }
            if let Some(value) = component.vector_property("groundColor") {
                spec.ground_color = value.to_array_f32();
            }
            if let Some(value) = component.vector_property("fogColor") {
                spec.fog_color = value.to_array_f32();
            }
            if let Some(value) = component.f32_property("fogDensity") {
                spec.fog_density = value;
            }
            if let Some(value) = component.f32_property("fogHeightFalloff") {
                spec.fog_height_falloff = value;
            }
            if let Some(value) = component.f32_property("sunDiskSize") {
                spec.sun_disk_size = value;
                declares_sun_disk = true;
            }
            if let Some(value) = component.i64_property("seed") {
                spec.seed = value.clamp(i64::from(i32::MIN), i64::from(i32::MAX)) as i32;
            }
            if let Some(value) = component.f32_property("starIntensity") {
                spec.star_intensity = value;
            }
            break;
        }
        if found_sky && spec.star_intensity > 0.0 {
            warn(
                "sky.starIntensity/seed are not represented by the atmosphere sky; stars are skipped"
                    .to_string(),
            );
        }
        (spec, declares_sun_disk)
    }

    fn read_terrain(scene: &ValidatedScene, warn: &mut impl FnMut(String)) -> Option<TerrainSpec> {
        let mut spec = TerrainSpec::default();
        let mut found = false;
        for entity in &scene.document.entities {
            let Some(component) = entity.components.get("terrain") else {
                continue;
            };
            if !entity.active || !component.enabled {
                warn(format!(
                    "terrain on inactive/disabled entity '{}' is skipped",
                    entity.id
                ));
                continue;
            }
            if found {
                warn("multiple terrain components; only the first is used".to_string());
                break;
            }
            found = true;
            if let Some(value) = component.f32_property("worldSizeMeters") {
                spec.world_size_meters = value.clamp(100.0, 1_000_000.0);
            }
            if let Some(value) = component.i64_property("chunksX") {
                spec.chunks_x = value.clamp(1, 1024) as u32;
            }
            if let Some(value) = component.i64_property("chunksZ") {
                spec.chunks_z = value.clamp(1, 1024) as u32;
            }
            if let Some(value) = component.f32_property("heightScaleMeters") {
                spec.height_scale_meters = value.clamp(0.001, 100_000.0);
            }
            if let Some(value) = component.i64_property("maxLodLevels") {
                spec.max_lod_levels = value.clamp(1, 8) as u32;
            }
            if let Some(value) = component.i64_property("baseSegments") {
                spec.base_segments = value.clamp(1, 256) as u32;
            }
            if let Some(value) = component.f32_property("lodScreenErrorPixels") {
                spec.lod_screen_error_pixels = value.clamp(0.1, 256.0);
            }
            if let Some(value) = component.f32_property("lodHysteresis") {
                spec.lod_hysteresis = value.clamp(0.0, 1.0);
            }
            if let Some(value) = component.f32_property("skirtDepthMeters") {
                spec.skirt_depth_meters = value.clamp(0.0, 10_000.0);
            }
            let matrix = scene
                .world_matrices
                .get(&entity.id)
                .copied()
                .unwrap_or(Mat4::IDENTITY);
            let (_, _, translation) = matrix.to_scale_rotation_translation();
            if translation.length_squared() > 1.0e-6 {
                warn(format!(
                    "terrain entity '{}' translation is not represented by the preview terrain",
                    entity.id
                ));
            }
        }
        found.then_some(spec)
    }

    fn read_water(scene: &ValidatedScene, warn: &mut impl FnMut(String)) -> Option<WaterSpec> {
        let mut spec = WaterSpec::default();
        let mut found = false;
        for entity in &scene.document.entities {
            let Some(component) = entity.components.get("water") else {
                continue;
            };
            if !entity.active || !component.enabled {
                warn(format!(
                    "water on inactive/disabled entity '{}' is skipped",
                    entity.id
                ));
                continue;
            }
            if found {
                warn("multiple water components; only the first is used".to_string());
                break;
            }
            if component.bool_property("enabled") == Some(false) {
                warn(format!(
                    "water on entity '{}' is disabled by its enabled property",
                    entity.id
                ));
                continue;
            }
            found = true;
            if let Some(value) = component.f32_property("waterLevel") {
                spec.water_level = value;
            } else {
                let matrix = scene
                    .world_matrices
                    .get(&entity.id)
                    .copied()
                    .unwrap_or(Mat4::IDENTITY);
                let (_, _, translation) = matrix.to_scale_rotation_translation();
                spec.water_level = translation.y;
            }
            if let Some(value) = component.f32_property("waveAmplitude") {
                spec.wave_amplitude = value;
            }
            if let Some(value) = component.f32_property("waveFrequency") {
                spec.wave_frequency = value;
            }
            if let Some(value) = component.f32_property("opacity") {
                spec.opacity = value;
            }
            let matrix = scene
                .world_matrices
                .get(&entity.id)
                .copied()
                .unwrap_or(Mat4::IDENTITY);
            let (scale, _, _) = matrix.to_scale_rotation_translation();
            let average_scale = (scale.x.abs() + scale.y.abs() + scale.z.abs()) / 3.0;
            if average_scale.is_finite() && average_scale > 0.0 {
                spec.mesh_scale = average_scale;
            }
            break;
        }
        found.then_some(spec)
    }

    /// Report components that this first preview slice cannot draw.
    pub fn report_unsupported_components(scene: &ValidatedScene, warn: &mut impl FnMut(String)) {
        for entity in &scene.document.entities {
            for component in entity.components.keys() {
                if component == "vegetation" {
                    warn(format!(
                        "component 'vegetation' on entity '{}' is not represented in the scene preview; skipped",
                        entity.id
                    ));
                }
            }
        }
    }
}

impl MarkerSpec {
    fn new(entity_id: &str, kind: &str, world: Mat4) -> Self {
        Self {
            entity_id: entity_id.to_string(),
            kind: kind.to_string(),
            model: world,
            color: deterministic_color(entity_id, kind),
            sphere: kind != "entity",
        }
    }

    fn marker_model(world: Mat4, base_size: f32) -> Mat4 {
        let (mut scale, mut rotation, mut translation) = world.to_scale_rotation_translation();
        if !scale.is_finite() {
            scale = Vec3::ONE;
        }
        if !rotation.is_finite() {
            rotation = Quat::IDENTITY;
        }
        if !translation.is_finite() {
            translation = Vec3::ZERO;
        }
        let average_scale = ((scale.x.abs() + scale.y.abs() + scale.z.abs()) / 3.0).max(0.01);
        let size = (base_size * average_scale).clamp(0.25, 4_000.0);
        Mat4::from_scale_rotation_translation(
            Vec3::splat(size),
            rotation,
            translation + Vec3::Y * size * 0.5,
        )
    }
}

fn marker_centroid(markers: &[MarkerSpec]) -> Option<[f64; 3]> {
    if markers.is_empty() {
        return None;
    }
    let mut sum = Vec3::ZERO;
    for marker in markers {
        let (_, _, translation) = marker.model.to_scale_rotation_translation();
        sum += translation;
    }
    let center = sum / markers.len() as f32;
    Some([center.x as f64, center.y as f64, center.z as f64])
}

fn marker_spread(markers: &[MarkerSpec]) -> f64 {
    let Some(center) = marker_centroid(markers) else {
        return 0.0;
    };
    let center = Vec3::new(center[0] as f32, center[1] as f32, center[2] as f32);
    markers
        .iter()
        .map(|marker| {
            let (_, _, translation) = marker.model.to_scale_rotation_translation();
            (translation - center).length()
        })
        .fold(0.0, f32::max) as f64
}

/// Stable FNV-1a seed for entity/component pairs.
fn stable_hash(value: &str) -> u64 {
    let mut hash = 0xcbf2_9ce4_8422_2325_u64;
    for byte in value.as_bytes() {
        hash ^= u64::from(*byte);
        hash = hash.wrapping_mul(0x0000_0100_0000_01b3);
    }
    hash
}

fn deterministic_color(entity_id: &str, kind: &str) -> [f32; 3] {
    let hash = stable_hash(entity_id) ^ stable_hash(kind).rotate_left(17);
    let hue = (hash % 360) as f32 / 360.0;
    let saturation = 0.62 + ((hash >> 9) % 24) as f32 / 100.0;
    let value = 0.82 + ((hash >> 17) % 12) as f32 / 100.0;
    let rgb = hsv_to_srgb(hue, saturation, value.min(1.0));
    [
        srgb_to_linear(rgb[0]),
        srgb_to_linear(rgb[1]),
        srgb_to_linear(rgb[2]),
    ]
}

fn hsv_to_srgb(hue: f32, saturation: f32, value: f32) -> [f32; 3] {
    let hue = (hue.fract() + 1.0).fract() * 6.0;
    let sector = hue.floor();
    let fraction = hue - sector;
    let p = value * (1.0 - saturation);
    let q = value * (1.0 - saturation * fraction);
    let t = value * (1.0 - saturation * (1.0 - fraction));
    match sector as i32 % 6 {
        0 => [value, t, p],
        1 => [q, value, p],
        2 => [p, value, t],
        3 => [p, q, value],
        4 => [t, p, value],
        _ => [value, p, q],
    }
}

fn srgb_to_linear(value: f32) -> f32 {
    oncraft_wgpu_renderer::srgb_to_linear_channel(value)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn tiny_scene(json: &str) -> Result<ValidatedScene, SceneError> {
        SceneDocument::from_json(json)
    }

    #[test]
    fn parses_the_bundled_fixture_and_finds_environment_components() {
        let path = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../../editor/src/main/resources/scenes/verdant-basin.scene.json");
        let json = std::fs::read_to_string(path).expect("fixture is readable");
        let scene = tiny_scene(&json).expect("fixture parses");
        assert_eq!(1, scene.document.version);
        assert_eq!("verdant-basin", scene.document.id);
        assert_eq!(7, scene.document.entities.len());
        let plan = PreviewPlan::from_scene(&scene);
        assert!(plan.terrain.is_some());
        assert!(plan.water.is_some());
        assert_eq!(1, plan.markers.len(), "only the active player start");
        assert_eq!("entities/player-start", plan.markers[0].entity_id);
        assert!(plan.camera_target[1] > 20.0);
    }

    #[test]
    fn future_and_old_versions_are_rejected() {
        let future = tiny_scene(r#"{"version":2,"id":"x","entities":[]}"#)
            .expect_err("future version must fail");
        assert!(future.0.contains("version 2"));
        let old = tiny_scene(r#"{"version":0,"id":"x","entities":[]}"#)
            .expect_err("old version must fail");
        assert!(old.0.contains("version 0"));
    }

    #[test]
    fn structural_checks_match_the_scene_format() {
        let duplicate = tiny_scene(r#"{"version":1,"id":"x","entities":[{"id":"a"},{"id":"a"}]}"#)
            .expect_err("duplicate ids");
        assert!(duplicate.0.contains("duplicate"));
        let missing_parent =
            tiny_scene(r#"{"version":1,"id":"x","entities":[{"id":"a","parentId":"b"}]}"#)
                .expect_err("missing parent");
        assert!(missing_parent.0.contains("missing parent"));
        let cycle = tiny_scene(
            r#"{"version":1,"id":"x","entities":[{"id":"a","parentId":"b"},{"id":"b","parentId":"a"}]}"#,
        )
        .expect_err("parent cycle");
        assert!(cycle.0.contains("cycle"));
        let missing_start = tiny_scene(
            r#"{"version":1,"id":"x","metadata":{"playerStartEntityId":"nope"},"entities":[{"id":"a"}]}"#,
        )
        .expect_err("missing player start");
        assert!(missing_start.0.contains("playerStartEntityId"));
        let non_finite = tiny_scene(
            r#"{"version":1,"id":"x","entities":[{"id":"a","transform":{"position":{"x":0,"y":0,"z":0},"rotation":{"x":0,"y":0,"z":0},"scale":{"x":0,"y":0,"z":0}}}]}"#,
        );
        // JSON cannot encode NaN, so this scene is valid; a blank id is not.
        assert!(non_finite.is_ok());
        let blank =
            tiny_scene(r#"{"version":1,"id":"","entities":[]}"#).expect_err("blank document id");
        assert!(blank.0.contains("blank"));
    }

    #[test]
    fn marker_colors_are_stable_and_kind_specific() {
        let first = deterministic_color("entities/a", "entity");
        let second = deterministic_color("entities/a", "entity");
        let other = deterministic_color("entities/b", "entity");
        assert_eq!(first, second);
        assert_ne!(first, other);
        assert!(first.iter().all(|channel| channel.is_finite()));
    }

    #[test]
    fn unknown_components_are_reported_and_get_markers() {
        let scene = tiny_scene(
            r#"{"version":1,"id":"x","entities":[
                {"id":"world"},
                {"id":"a","parentId":"world","transform":{"position":{"x":1,"y":2,"z":3}},"components":{"script":{"properties":{}}}}
            ]}"#,
        )
        .expect("scene parses");
        let plan = PreviewPlan::from_scene(&scene);
        assert_eq!(1, plan.markers.len());
        assert!(plan.markers[0].sphere);
        assert!(plan
            .warnings
            .iter()
            .any(|warning| warning.contains("script")));
    }
}
