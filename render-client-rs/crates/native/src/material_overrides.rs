//! Versioned runtime material overrides for an imported model scene.
//!
//! Cooking a GLB is expensive and often owned by another machine. This module
//! lets a run tweak material factors, alpha mode, alpha cutoff, texture
//! strengths and sidedness without touching the source asset. Overrides match
//! either a source material
//! (`index` or exact `name`) or every draw of a source node (`objects[].name`);
//! node overrides clone the material so one object can differ from its
//! siblings.
//!
//! The file is deliberately small and strict:
//!
//! ```json
//! {
//!   "format": "oncraft.model-material-overrides",
//!   "version": 1,
//!   "materials": [
//!     { "index": 0, "patch": { "roughness": 0.35, "alphaMode": "mask" } }
//!   ],
//!   "objects": [
//!     { "name": "CockpitGlass", "patch": { "alphaMode": "blend", "baseColor": [0.4, 0.7, 1.0, 0.3] } }
//!   ]
//! }
//! ```
//!
//! Overrides are applied once at load time, before the scene is uploaded, so
//! they stay deterministic and have no per-frame cost.

use std::collections::BTreeSet;
use std::path::{Path, PathBuf};

use oncraft_render_import::schema::AlphaMode;
use oncraft_wgpu_renderer::ModelAlphaMode;
use serde::Deserialize;

use crate::model_scene::{LoadedBoneAttachment, LoadedModelScene, LoadedNamedModel};

pub const FORMAT: &str = "oncraft.model-material-overrides";
pub const VERSION: u32 = 1;

/// Error while reading or applying an override file.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum MaterialOverrideError {
    Io(String),
    Json(String),
    Unsupported(String),
    Invalid(String),
}

impl std::fmt::Display for MaterialOverrideError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Io(detail) => write!(formatter, "material overrides I/O: {detail}"),
            Self::Json(detail) => write!(formatter, "material overrides JSON: {detail}"),
            Self::Unsupported(detail) => {
                write!(formatter, "unsupported material overrides: {detail}")
            }
            Self::Invalid(detail) => write!(formatter, "invalid material overrides: {detail}"),
        }
    }
}

impl std::error::Error for MaterialOverrideError {}

/// A partial material. Missing fields keep the imported value.
#[derive(Debug, Clone, Default, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct MaterialPatch {
    #[serde(default)]
    pub base_color: Option<[f32; 4]>,
    #[serde(default)]
    pub metallic: Option<f32>,
    #[serde(default)]
    pub roughness: Option<f32>,
    #[serde(default)]
    pub emissive: Option<[f32; 3]>,
    #[serde(default)]
    pub alpha_mode: Option<AlphaMode>,
    #[serde(default)]
    pub alpha_cutoff: Option<f32>,
    /// glTF `normalTexture.scale`; applied when the material samples a normal
    /// map.
    #[serde(default)]
    pub normal_scale: Option<f32>,
    /// Ambient-occlusion strength in `0..=1`.
    #[serde(default)]
    pub occlusion_strength: Option<f32>,
    /// Render both faces of the material.
    #[serde(default)]
    pub double_sided: Option<bool>,
    /// Two-sided foliage shading: both faces keep the same normal and use
    /// wrapped diffuse lighting.
    #[serde(default)]
    pub foliage: Option<bool>,
    /// Path to an `oncraft.shader-material` v1 JSON document. Resolved relative
    /// to the overrides file directory, then CWD. When set, the validated shader
    /// replaces built-in PBR for the material (static model-scene path).
    #[serde(default)]
    pub shader_material: Option<String>,
    /// Optional parameter rows (up to 4 `vec4<f32>`) passed to the custom
    /// shader. When omitted, the shader document's own parameters are used.
    #[serde(default)]
    pub shader_parameters: Option<Vec<[f32; 4]>>,
}

impl MaterialPatch {
    fn is_empty(&self) -> bool {
        self.base_color.is_none()
            && self.metallic.is_none()
            && self.roughness.is_none()
            && self.emissive.is_none()
            && self.alpha_mode.is_none()
            && self.alpha_cutoff.is_none()
            && self.normal_scale.is_none()
            && self.occlusion_strength.is_none()
            && self.double_sided.is_none()
            && self.foliage.is_none()
            && self
                .shader_material
                .as_deref()
                .is_none_or(|value| value.trim().is_empty())
            && self.shader_parameters.is_none()
    }

    fn validate(&self, context: &str) -> Result<(), MaterialOverrideError> {
        if self.is_empty() {
            return Err(MaterialOverrideError::Invalid(format!(
                "{context}: patch has no fields"
            )));
        }
        if let Some(base) = self.base_color {
            if !base.iter().all(|value| value.is_finite()) {
                return Err(MaterialOverrideError::Invalid(format!(
                    "{context}: baseColor must be finite"
                )));
            }
        }
        if let Some(emissive) = self.emissive {
            if !emissive.iter().all(|value| value.is_finite()) {
                return Err(MaterialOverrideError::Invalid(format!(
                    "{context}: emissive must be finite"
                )));
            }
        }
        for (name, value) in [
            ("metallic", self.metallic),
            ("roughness", self.roughness),
            ("alphaCutoff", self.alpha_cutoff),
            ("normalScale", self.normal_scale),
            ("occlusionStrength", self.occlusion_strength),
        ] {
            if let Some(value) = value {
                if !value.is_finite() {
                    return Err(MaterialOverrideError::Invalid(format!(
                        "{context}: {name} must be finite"
                    )));
                }
            }
        }
        if let Some(params) = &self.shader_parameters {
            if params.len() > 4 {
                return Err(MaterialOverrideError::Invalid(format!(
                    "{context}: shaderParameters supports at most 4 rows"
                )));
            }
            for (index, row) in params.iter().enumerate() {
                if !row.iter().all(|value| value.is_finite()) {
                    return Err(MaterialOverrideError::Invalid(format!(
                        "{context}: shaderParameters[{index}] must be finite"
                    )));
                }
            }
        }
        if let Some(path) = &self.shader_material {
            if path.trim().is_empty() {
                return Err(MaterialOverrideError::Invalid(format!(
                    "{context}: shaderMaterial must not be empty"
                )));
            }
        }
        Ok(())
    }

    fn apply(
        &self,
        material: &mut oncraft_wgpu_renderer::ModelMaterial,
        base_dir: Option<&Path>,
    ) -> Result<(), MaterialOverrideError> {
        if let Some(base) = self.base_color {
            material.base_color = [
                base[0].clamp(0.0, 1.0),
                base[1].clamp(0.0, 1.0),
                base[2].clamp(0.0, 1.0),
                base[3].clamp(0.0, 1.0),
            ];
        }
        if let Some(metallic) = self.metallic {
            material.metallic = metallic.clamp(0.0, 1.0);
        }
        if let Some(roughness) = self.roughness {
            material.roughness = roughness.clamp(0.04, 1.0);
        }
        if let Some(emissive) = self.emissive {
            material.emissive = [
                emissive[0].max(0.0),
                emissive[1].max(0.0),
                emissive[2].max(0.0),
            ];
        }
        if let Some(mode) = self.alpha_mode {
            material.alpha_mode = match mode {
                AlphaMode::Opaque => ModelAlphaMode::Opaque,
                AlphaMode::Mask => ModelAlphaMode::Mask,
                AlphaMode::Blend => ModelAlphaMode::Blend,
            };
            // A mask needs a meaningful cutoff; glTF's default is 0.5.
            if material.alpha_mode == ModelAlphaMode::Mask
                && self.alpha_cutoff.is_none()
                && material.alpha_cutoff <= 0.0
            {
                material.alpha_cutoff = 0.5;
            }
        }
        if let Some(cutoff) = self.alpha_cutoff {
            material.alpha_cutoff = cutoff.clamp(0.0, 1.0);
        }
        if let Some(scale) = self.normal_scale {
            material.normal_scale = scale;
        }
        if let Some(strength) = self.occlusion_strength {
            material.occlusion_strength = strength.clamp(0.0, 1.0);
        }
        if let Some(double_sided) = self.double_sided {
            material.double_sided = double_sided;
        }
        if let Some(foliage) = self.foliage {
            material.foliage = foliage;
        }
        if let Some(shader_path) = &self.shader_material {
            let path = PathBuf::from(shader_path);
            let resolved = if path.is_absolute() {
                path
            } else if let Some(base) = base_dir {
                base.join(&path)
            } else {
                path
            };
            let doc = crate::shader_materials::load_shader_material(&resolved).map_err(|e| {
                MaterialOverrideError::Invalid(format!(
                    "shaderMaterial {}: {e}",
                    resolved.display()
                ))
            })?;
            let mut parameters = doc.parameters_uniform();
            if let Some(overrides) = &self.shader_parameters {
                for (i, row) in overrides.iter().enumerate() {
                    if i < parameters.len() {
                        parameters[i] = *row;
                    }
                }
            }
            let blend = match doc.blend {
                crate::shader_materials::ShaderMaterialBlend::Opaque => {
                    oncraft_wgpu_renderer::shader_material::CustomShaderBlend::Opaque
                }
                crate::shader_materials::ShaderMaterialBlend::Alpha => {
                    oncraft_wgpu_renderer::shader_material::CustomShaderBlend::Alpha
                }
                crate::shader_materials::ShaderMaterialBlend::Additive => {
                    oncraft_wgpu_renderer::shader_material::CustomShaderBlend::Additive
                }
            };
            let cull = match doc.cull {
                crate::shader_materials::ShaderMaterialCull::Back => {
                    oncraft_wgpu_renderer::shader_material::CustomShaderCull::Back
                }
                crate::shader_materials::ShaderMaterialCull::Front => {
                    oncraft_wgpu_renderer::shader_material::CustomShaderCull::Front
                }
                crate::shader_materials::ShaderMaterialCull::None => {
                    oncraft_wgpu_renderer::shader_material::CustomShaderCull::None
                }
            };
            let abi = match doc.abi {
                crate::shader_materials::ShaderMaterialAbi::Model => {
                    oncraft_wgpu_renderer::shader_material::ShaderMaterialAbi::ModelScene
                }
                crate::shader_materials::ShaderMaterialAbi::Skinned => {
                    oncraft_wgpu_renderer::shader_material::ShaderMaterialAbi::Skinned
                }
            };
            let velocity = match doc.velocity {
                crate::shader_materials::ShaderMaterialVelocity::Off => {
                    oncraft_wgpu_renderer::shader_material::CustomShaderVelocity::Disabled
                }
                crate::shader_materials::ShaderMaterialVelocity::Standard => {
                    oncraft_wgpu_renderer::shader_material::CustomShaderVelocity::StandardSkinned
                }
            };
            let spec = oncraft_wgpu_renderer::shader_material::CustomShaderSpec::new_with_abi(
                doc.name, doc.wgsl, parameters, blend, cull, abi,
            )
            .map_err(|e| {
                MaterialOverrideError::Invalid(format!(
                    "shaderMaterial {}: {e}",
                    resolved.display()
                ))
            })?
            .try_with_velocity(velocity)
            .map_err(|e| {
                MaterialOverrideError::Invalid(format!(
                    "shaderMaterial {}: {e}",
                    resolved.display()
                ))
            })?;
            material.custom_shader = Some(std::sync::Arc::new(spec));
        }
        Ok(())
    }
}

/// Override one source material by index or exact name.
///
/// `modelId` selects a named `--model` asset or an `attach:N` attachment;
/// omitted (or `null`) targets `--model-scene`.
#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct MaterialOverride {
    #[serde(default)]
    pub model_id: Option<String>,
    #[serde(default)]
    pub index: Option<u32>,
    #[serde(default)]
    pub name: Option<String>,
    pub patch: MaterialPatch,
}

/// Override every draw created from a source node name.
///
/// `modelId` has the same targeting semantics as [`MaterialOverride::model_id`].
#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct ObjectOverride {
    #[serde(default)]
    pub model_id: Option<String>,
    pub name: String,
    pub patch: MaterialPatch,
}

/// Parsed v1 override document.
#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct MaterialOverrides {
    pub format: String,
    pub version: u32,
    #[serde(default)]
    pub materials: Vec<MaterialOverride>,
    #[serde(default)]
    pub objects: Vec<ObjectOverride>,
    #[serde(skip)]
    base_dir: Option<PathBuf>,
}

/// What one application changed.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct OverrideReport {
    pub materials: u32,
    pub objects: u32,
    pub draw_materials: u32,
}

/// Read and structurally validate an override file.
pub fn load_material_overrides(path: &Path) -> Result<MaterialOverrides, MaterialOverrideError> {
    MaterialOverrides::load(path)
}

impl MaterialOverrides {
    /// Read and structurally validate an override file.
    pub fn load(path: &Path) -> Result<Self, MaterialOverrideError> {
        let bytes = std::fs::read(path)
            .map_err(|error| MaterialOverrideError::Io(format!("{}: {error}", path.display())))?;
        let mut document: Self = serde_json::from_slice(&bytes)
            .map_err(|error| MaterialOverrideError::Json(format!("{}: {error}", path.display())))?;
        document.validate()?;
        document.base_dir = path.parent().map(Path::to_path_buf);
        Ok(document)
    }

    fn validate(&self) -> Result<(), MaterialOverrideError> {
        if self.format != FORMAT {
            return Err(MaterialOverrideError::Unsupported(format!(
                "format '{}', expected '{FORMAT}'",
                self.format
            )));
        }
        if self.version != VERSION {
            return Err(MaterialOverrideError::Unsupported(format!(
                "schema version {}, expected {VERSION}",
                self.version
            )));
        }
        let mut seen = BTreeSet::new();
        for (index, entry) in self.materials.iter().enumerate() {
            let context = format!("materials[{index}]");
            let scope = validate_model_id(entry.model_id.as_deref(), &context)?;
            match (&entry.index, &entry.name) {
                (Some(_), Some(_)) => {
                    return Err(MaterialOverrideError::Invalid(format!(
                        "{context}: set either index or name, not both"
                    )));
                }
                (None, None) => {
                    return Err(MaterialOverrideError::Invalid(format!(
                        "{context}: index or name is required"
                    )));
                }
                (Some(target), None) => {
                    if !seen.insert((scope.to_string(), format!("index:{target}"))) {
                        return Err(MaterialOverrideError::Invalid(format!(
                            "{context}: duplicate override for material index {target}"
                        )));
                    }
                }
                (None, Some(target)) => {
                    if target.trim().is_empty() {
                        return Err(MaterialOverrideError::Invalid(format!(
                            "{context}: name must not be empty"
                        )));
                    }
                    if !seen.insert((scope.to_string(), format!("name:{target}"))) {
                        return Err(MaterialOverrideError::Invalid(format!(
                            "{context}: duplicate override for material name '{target}'"
                        )));
                    }
                }
            }
            entry.patch.validate(&context)?;
        }
        for (index, entry) in self.objects.iter().enumerate() {
            let context = format!("objects[{index}]");
            validate_model_id(entry.model_id.as_deref(), &context)?;
            if entry.name.trim().is_empty() {
                return Err(MaterialOverrideError::Invalid(format!(
                    "{context}: name must not be empty"
                )));
            }
            entry.patch.validate(&context)?;
        }
        Ok(())
    }

    /// Apply entries without `modelId` to one loaded scene. This is the
    /// backward-compatible `--model-scene` entry point; entries that name a
    /// `modelId` are rejected because no such target is provided.
    pub fn apply(
        &self,
        loaded: &mut LoadedModelScene,
    ) -> Result<OverrideReport, MaterialOverrideError> {
        self.apply_many(Some(loaded), &mut [], &mut [])
    }

    /// Apply entries to the `--model-scene`, named `--model` assets and
    /// `attach:N` attachments in one validated pass. Entries without
    /// `modelId` target the model scene; entries with `modelId` must match a
    /// registered model or attachment id.
    pub fn apply_many(
        &self,
        model_scene: Option<&mut LoadedModelScene>,
        models: &mut [LoadedNamedModel],
        attachments: &mut [LoadedBoneAttachment],
    ) -> Result<OverrideReport, MaterialOverrideError> {
        self.validate()?;
        let available: BTreeSet<&str> = models
            .iter()
            .map(|model| model.id.as_str())
            .chain(
                attachments
                    .iter()
                    .map(|attachment| attachment.model.id.as_str()),
            )
            .collect();
        let mut targets_scene = false;
        for model_id in self
            .materials
            .iter()
            .map(|entry| entry.model_id.as_deref())
            .chain(self.objects.iter().map(|entry| entry.model_id.as_deref()))
        {
            match model_id {
                Some(id) => {
                    if !available.contains(id) {
                        return Err(MaterialOverrideError::Invalid(format!(
                            "modelId '{id}' does not match any --model or attachment; available targets: {}",
                            if available.is_empty() {
                                "(none)".to_string()
                            } else {
                                available.iter().copied().collect::<Vec<_>>().join(", ")
                            }
                        )));
                    }
                }
                None => targets_scene = true,
            }
        }
        if targets_scene && model_scene.is_none() {
            return Err(MaterialOverrideError::Invalid(
                "material overrides without modelId target --model-scene, which is not loaded; add modelId for a named --model".to_string(),
            ));
        }
        let mut report = OverrideReport::default();
        if let Some(scene) = model_scene {
            if targets_scene {
                add_report(&mut report, self.apply_scope(None, scene)?);
            }
        }
        for model in models.iter_mut() {
            if self.has_scope(Some(&model.id)) {
                add_report(
                    &mut report,
                    self.apply_scope(Some(&model.id), &mut model.loaded)?,
                );
            }
        }
        for attachment in attachments.iter_mut() {
            if self.has_scope(Some(&attachment.model.id)) {
                add_report(
                    &mut report,
                    self.apply_scope(Some(&attachment.model.id), &mut attachment.model.loaded)?,
                );
            }
        }
        Ok(report)
    }

    fn has_scope(&self, target: Option<&str>) -> bool {
        self.materials
            .iter()
            .any(|entry| entry.model_id.as_deref() == target)
            || self
                .objects
                .iter()
                .any(|entry| entry.model_id.as_deref() == target)
    }

    fn apply_scope(
        &self,
        target: Option<&str>,
        loaded: &mut LoadedModelScene,
    ) -> Result<OverrideReport, MaterialOverrideError> {
        if loaded.material_names.len() != loaded.scene.materials.len() {
            return Err(MaterialOverrideError::Invalid(
                "loaded scene material name list is out of sync".to_string(),
            ));
        }
        if loaded.draw_names.len() != loaded.scene.draws.len() {
            return Err(MaterialOverrideError::Invalid(
                "loaded scene draw name list is out of sync".to_string(),
            ));
        }
        let mut report = OverrideReport::default();
        for entry in self
            .materials
            .iter()
            .filter(|entry| entry.model_id.as_deref() == target)
        {
            let index = self.resolve_material(loaded, entry)?;
            entry
                .patch
                .apply(&mut loaded.scene.materials[index], self.base_dir.as_deref())?;
            report.materials += 1;
        }
        for entry in self
            .objects
            .iter()
            .filter(|entry| entry.model_id.as_deref() == target)
        {
            let draws: Vec<usize> = loaded
                .draw_names
                .iter()
                .enumerate()
                .filter_map(|(index, name)| {
                    (name.as_deref() == Some(entry.name.as_str())).then_some(index)
                })
                .collect();
            if draws.is_empty() {
                return Err(MaterialOverrideError::Invalid(format!(
                    "object '{}' does not match any draw; available nodes: {}",
                    entry.name,
                    available_draw_names(loaded)
                )));
            }
            for draw_index in draws {
                let base = loaded.scene.materials[loaded.scene.draws[draw_index].material].clone();
                let mut material = base;
                entry.patch.apply(&mut material, self.base_dir.as_deref())?;
                let material_index = loaded.scene.materials.len();
                loaded.scene.materials.push(material);
                loaded.material_names.push(Some(entry.name.clone()));
                loaded.scene.draws[draw_index].material = material_index;
                report.draw_materials += 1;
            }
            report.objects += 1;
        }
        loaded
            .scene
            .validate()
            .map_err(|error| MaterialOverrideError::Invalid(error.to_string()))?;
        if let Some(animation) = loaded.animation.as_mut() {
            animation
                .sync_materials(&loaded.scene, &loaded.skinned_draws)
                .map_err(|error| MaterialOverrideError::Invalid(error.to_string()))?;
        }
        Ok(report)
    }

    fn resolve_material(
        &self,
        loaded: &LoadedModelScene,
        entry: &MaterialOverride,
    ) -> Result<usize, MaterialOverrideError> {
        if let Some(index) = entry.index {
            let index = index as usize;
            if index >= loaded.scene.materials.len() {
                return Err(MaterialOverrideError::Invalid(format!(
                    "material index {index} is out of range; the scene has {} materials",
                    loaded.scene.materials.len()
                )));
            }
            return Ok(index);
        }
        let name = entry.name.as_deref().unwrap_or_default();
        let matches: Vec<usize> = loaded
            .material_names
            .iter()
            .enumerate()
            .filter_map(|(index, candidate)| (candidate.as_deref() == Some(name)).then_some(index))
            .collect();
        match matches.as_slice() {
            [index] => Ok(*index),
            [] => Err(MaterialOverrideError::Invalid(format!(
                "material name '{name}' does not exist; available materials: {}",
                available_material_names(loaded)
            ))),
            _ => Err(MaterialOverrideError::Invalid(format!(
                "material name '{name}' is ambiguous ({} matches); use index instead",
                matches.len()
            ))),
        }
    }
}

fn validate_model_id<'a>(
    model_id: Option<&'a str>,
    context: &str,
) -> Result<&'a str, MaterialOverrideError> {
    match model_id {
        Some(id) if id.trim().is_empty() => Err(MaterialOverrideError::Invalid(format!(
            "{context}: modelId must not be empty"
        ))),
        Some(id) => Ok(id),
        None => Ok(""),
    }
}

fn add_report(total: &mut OverrideReport, report: OverrideReport) {
    total.materials += report.materials;
    total.objects += report.objects;
    total.draw_materials += report.draw_materials;
}

fn available_material_names(loaded: &LoadedModelScene) -> String {
    let names: Vec<String> = loaded
        .material_names
        .iter()
        .enumerate()
        .filter_map(|(index, name)| name.as_ref().map(|name| format!("{index}:{name}")))
        .collect();
    if names.is_empty() {
        "(none)".to_string()
    } else {
        names.join(", ")
    }
}

fn available_draw_names(loaded: &LoadedModelScene) -> String {
    let names: Vec<&str> = loaded
        .draw_names
        .iter()
        .filter_map(|name| name.as_deref())
        .collect();
    if names.is_empty() {
        "(none)".to_string()
    } else {
        names.join(", ")
    }
}

#[cfg(test)]
mod tests {
    use std::path::PathBuf;

    use glam::Mat4;
    use oncraft_wgpu_renderer::{ModelAlphaMode, ModelDraw, ModelMaterial, ModelScene};

    use super::*;
    use crate::model_scene::{ModelSceneBounds, ModelSceneSummary, SceneSource};

    fn loaded_scene() -> LoadedModelScene {
        LoadedModelScene {
            scene: ModelScene {
                meshes: vec![oncraft_wgpu_renderer::ModelMesh {
                    vertices: vec![
                        oncraft_wgpu_renderer::Vertex {
                            position: [0.0, 0.0, 0.0],
                            normal: [0.0, 1.0, 0.0],
                            uv: [0.0, 0.0],
                        },
                        oncraft_wgpu_renderer::Vertex {
                            position: [1.0, 0.0, 0.0],
                            normal: [0.0, 1.0, 0.0],
                            uv: [1.0, 0.0],
                        },
                        oncraft_wgpu_renderer::Vertex {
                            position: [0.0, 0.0, 1.0],
                            normal: [0.0, 1.0, 0.0],
                            uv: [0.0, 1.0],
                        },
                    ],
                    indices: vec![0, 1, 2],
                }],
                materials: vec![
                    ModelMaterial::default(),
                    ModelMaterial {
                        base_color: [0.2, 0.4, 0.6, 1.0],
                        ..ModelMaterial::default()
                    },
                ],
                textures: Vec::new(),
                draws: Vec::new(),
            },
            material_names: vec![Some("Body".to_string()), Some("Glass".to_string())],
            draw_names: Vec::new(),
            animation: None,
            skinned_draws: Vec::new(),
            summary: ModelSceneSummary::default(),
            bounds: ModelSceneBounds {
                min: [0.0; 3],
                max: [1.0; 3],
            },
            source: SceneSource::Json,
            path: PathBuf::from("fixture.json"),
            base_path: PathBuf::from("fixture.json"),
            warnings: Vec::new(),
        }
    }

    fn with_draws(loaded: &mut LoadedModelScene) {
        loaded.scene.draws = vec![
            ModelDraw {
                mesh: 0,
                material: 0,
                model: Mat4::IDENTITY,
            },
            ModelDraw {
                mesh: 0,
                material: 1,
                model: Mat4::IDENTITY,
            },
        ];
        loaded.draw_names = vec![Some("Hull".to_string()), Some("GlassNode".to_string())];
    }

    fn parse(json: &str) -> MaterialOverrides {
        serde_json::from_str(json).expect("override JSON parses")
    }

    #[test]
    fn applies_material_patch_by_index_and_name() {
        let mut loaded = loaded_scene();
        let overrides = parse(
            r#"{
              "format": "oncraft.model-material-overrides",
              "version": 1,
              "materials": [
                {"index": 0, "patch": {"metallic": 0.75, "roughness": 0.2}},
                {"name": "Glass", "patch": {"alphaMode": "blend", "baseColor": [0.3, 0.6, 1.0, 0.25]}}
              ]
            }"#,
        );
        overrides.validate().expect("valid");
        let report = overrides.apply(&mut loaded).expect("applies");
        assert_eq!(
            report,
            OverrideReport {
                materials: 2,
                objects: 0,
                draw_materials: 0
            }
        );
        assert_eq!(0.75, loaded.scene.materials[0].metallic);
        assert_eq!(0.2, loaded.scene.materials[0].roughness);
        assert_eq!(ModelAlphaMode::Blend, loaded.scene.materials[1].alpha_mode);
        assert_eq!([0.3, 0.6, 1.0, 0.25], loaded.scene.materials[1].base_color);
    }

    #[test]
    fn applies_extended_texture_strength_and_sidedness_patches() {
        let mut loaded = loaded_scene();
        let overrides = parse(
            r#"{
              "format": "oncraft.model-material-overrides",
              "version": 1,
              "materials": [
                {
                  "index": 0,
                  "patch": {
                    "normalScale": 0.25,
                    "occlusionStrength": 2.5,
                    "doubleSided": true,
                    "foliage": true
                  }
                }
              ]
            }"#,
        );
        overrides.apply(&mut loaded).expect("applies");
        let material = loaded.scene.materials[0].clone();
        assert_eq!(0.25, material.normal_scale);
        assert_eq!(1.0, material.occlusion_strength);
        assert!(material.double_sided);
        assert!(material.foliage);
        let bad = MaterialPatch {
            normal_scale: Some(f32::INFINITY),
            ..MaterialPatch::default()
        };
        assert!(bad.validate("test").is_err());
        let bad = MaterialPatch {
            occlusion_strength: Some(f32::NAN),
            ..MaterialPatch::default()
        };
        assert!(bad.validate("test").is_err());
    }

    #[test]
    fn object_override_clones_its_material() {
        let mut loaded = loaded_scene();
        with_draws(&mut loaded);
        let overrides = parse(
            r#"{
              "format": "oncraft.model-material-overrides",
              "version": 1,
              "objects": [
                {"name": "GlassNode", "patch": {"alphaMode": "mask", "alphaCutoff": 0.3}}
              ]
            }"#,
        );
        let report = overrides.apply(&mut loaded).expect("applies");
        assert_eq!(1, report.objects);
        assert_eq!(1, report.draw_materials);
        assert_eq!(3, loaded.scene.materials.len());
        let material = loaded.scene.materials[loaded.scene.draws[1].material].clone();
        assert_eq!(ModelAlphaMode::Mask, material.alpha_mode);
        assert_eq!(0.3, material.alpha_cutoff);
        // The source material and the unrelated draw are untouched.
        assert_eq!(ModelAlphaMode::Opaque, loaded.scene.materials[1].alpha_mode);
        assert_eq!(0, loaded.scene.draws[0].material);
    }

    #[test]
    fn mask_without_cutoff_uses_the_gltf_default() {
        let mut loaded = loaded_scene();
        let overrides = parse(
            r#"{
              "format": "oncraft.model-material-overrides",
              "version": 1,
              "materials": [{"index": 0, "patch": {"alphaMode": "mask"}}]
            }"#,
        );
        overrides.apply(&mut loaded).expect("applies");
        assert_eq!(0.5, loaded.scene.materials[0].alpha_cutoff);
    }

    #[test]
    fn unmatched_names_are_reported_with_available_entries() {
        let mut loaded = loaded_scene();
        with_draws(&mut loaded);
        let overrides = parse(
            r#"{
              "format": "oncraft.model-material-overrides",
              "version": 1,
              "objects": [{"name": "Missing", "patch": {"roughness": 0.4}}]
            }"#,
        );
        let error = overrides.apply(&mut loaded).expect_err("unknown node");
        let message = error.to_string();
        assert!(message.contains("Missing"), "{message}");
        assert!(message.contains("GlassNode"), "{message}");
    }

    #[test]
    fn non_finite_and_empty_patches_are_rejected() {
        let mut loaded = loaded_scene();
        let overrides = MaterialOverrides {
            format: FORMAT.to_string(),
            version: VERSION,
            materials: vec![MaterialOverride {
                model_id: None,
                index: Some(0),
                name: None,
                patch: MaterialPatch {
                    metallic: Some(f32::NAN),
                    ..MaterialPatch::default()
                },
            }],
            objects: Vec::new(),
            base_dir: None,
        };
        assert!(overrides
            .apply(&mut loaded)
            .expect_err("non-finite")
            .to_string()
            .contains("finite"));
        let overrides = MaterialOverrides {
            format: FORMAT.to_string(),
            version: VERSION,
            materials: vec![MaterialOverride {
                model_id: None,
                index: Some(0),
                name: None,
                patch: MaterialPatch::default(),
            }],
            objects: Vec::new(),
            base_dir: None,
        };
        assert!(overrides
            .apply(&mut loaded)
            .expect_err("empty patch")
            .to_string()
            .contains("no fields"));
    }

    #[test]
    fn format_version_and_unknown_fields_are_strict() {
        let json = r#"{
          "format": "oncraft.model-material-overrides",
          "version": 2,
          "materials": []
        }"#;
        assert!(serde_json::from_str::<MaterialOverrides>(json)
            .expect("struct parses")
            .validate()
            .is_err());
        let unknown = r#"{
          "format": "oncraft.model-material-overrides",
          "version": 1,
          "materials": [],
          "extra": true
        }"#;
        assert!(serde_json::from_str::<MaterialOverrides>(unknown).is_err());
        let both = r#"{
          "format": "oncraft.model-material-overrides",
          "version": 1,
          "materials": [{"index": 0, "name": "Body", "patch": {"metallic": 0.5}}]
        }"#;
        let document = serde_json::from_str::<MaterialOverrides>(both).expect("struct parses");
        assert!(document.validate().is_err());
    }

    #[test]
    fn model_id_selects_named_models_and_attachments() {
        let mut scene = loaded_scene();
        let mut models = vec![LoadedNamedModel {
            id: "hero".to_string(),
            loaded: loaded_scene(),
        }];
        let mut attachments = vec![LoadedBoneAttachment {
            bone: "hand".to_string(),
            node: 0,
            model: LoadedNamedModel {
                id: "attach:0".to_string(),
                loaded: loaded_scene(),
            },
        }];
        let overrides = parse(
            r#"{
              "format": "oncraft.model-material-overrides",
              "version": 1,
              "materials": [
                {"modelId": "hero", "index": 0, "patch": {"metallic": 0.75}},
                {"modelId": "attach:0", "name": "Glass", "patch": {"roughness": 0.2}},
                {"name": "Body", "patch": {"metallic": 0.1}}
              ]
            }"#,
        );
        let report = overrides
            .apply_many(Some(&mut scene), &mut models, &mut attachments)
            .expect("scoped overrides apply");
        assert_eq!(3, report.materials);
        assert_eq!(0.75, models[0].loaded.scene.materials[0].metallic);
        assert_eq!(0.0, models[0].loaded.scene.materials[1].metallic);
        assert_eq!(
            0.2,
            attachments[0].model.loaded.scene.materials[1].roughness
        );
        assert_eq!(0.1, scene.scene.materials[0].metallic);
        assert_eq!(0.0, scene.scene.materials[1].metallic);

        // `apply` has no named targets, so any `modelId` is rejected.
        let scoped = parse(
            r#"{
              "format": "oncraft.model-material-overrides",
              "version": 1,
              "materials": [
                {"modelId": "hero", "index": 0, "patch": {"metallic": 0.75}}
              ]
            }"#,
        );
        let message = scoped
            .apply(&mut loaded_scene())
            .expect_err("no named target")
            .to_string();
        assert!(
            message.contains("modelId 'hero' does not match"),
            "{message}"
        );
        assert!(message.contains("(none)"), "{message}");

        let unknown = parse(
            r#"{
              "format": "oncraft.model-material-overrides",
              "version": 1,
              "materials": [
                {"modelId": "ghost", "index": 0, "patch": {"metallic": 0.75}}
              ]
            }"#,
        );
        let message = unknown
            .apply_many(None, &mut models, &mut attachments)
            .expect_err("unknown target")
            .to_string();
        assert!(message.contains("modelId 'ghost'"), "{message}");
        assert!(
            message.contains("available targets: attach:0, hero"),
            "{message}"
        );

        let unscoped = parse(
            r#"{
              "format": "oncraft.model-material-overrides",
              "version": 1,
              "objects": [
                {"name": "Hull", "patch": {"metallic": 0.75}}
              ]
            }"#,
        );
        let message = unscoped
            .apply_many(None, &mut models, &mut attachments)
            .expect_err("model scene missing")
            .to_string();
        assert!(
            message.contains("without modelId target --model-scene, which is not loaded"),
            "{message}"
        );
    }

    #[test]
    fn model_id_validation_and_scopes_are_checked() {
        let empty = r#"{
          "format": "oncraft.model-material-overrides",
          "version": 1,
          "materials": [
            {"modelId": "  ", "index": 0, "patch": {"metallic": 0.5}}
          ]
        }"#;
        let message = parse(empty)
            .validate()
            .expect_err("empty modelId")
            .to_string();
        assert_eq!(
            "invalid material overrides: materials[0]: modelId must not be empty",
            message
        );

        let empty_object = r#"{
          "format": "oncraft.model-material-overrides",
          "version": 1,
          "objects": [
            {"modelId": "", "name": "Hull", "patch": {"metallic": 0.5}}
          ]
        }"#;
        let message = parse(empty_object)
            .validate()
            .expect_err("empty object modelId")
            .to_string();
        assert_eq!(
            "invalid material overrides: objects[0]: modelId must not be empty",
            message
        );

        // Same material name in different scopes is valid; repeating a scope is not.
        let scoped = parse(
            r#"{
              "format": "oncraft.model-material-overrides",
              "version": 1,
              "materials": [
                {"index": 0, "patch": {"metallic": 0.1}},
                {"modelId": "hero", "index": 0, "patch": {"metallic": 0.2}},
                {"modelId": null, "name": "Body", "patch": {"metallic": 0.3}}
              ]
            }"#,
        );
        scoped.validate().expect("distinct scopes");
        assert_eq!(None, scoped.materials[2].model_id);

        let duplicate = parse(
            r#"{
              "format": "oncraft.model-material-overrides",
              "version": 1,
              "materials": [
                {"modelId": "hero", "index": 0, "patch": {"metallic": 0.1}},
                {"modelId": "hero", "index": 0, "patch": {"metallic": 0.2}}
              ]
            }"#,
        );
        assert!(duplicate.validate().is_err());
        let duplicate_unscoped = parse(
            r#"{
              "format": "oncraft.model-material-overrides",
              "version": 1,
              "materials": [
                {"name": "Body", "patch": {"metallic": 0.1}},
                {"modelId": null, "name": "Body", "patch": {"metallic": 0.2}}
              ]
            }"#,
        );
        assert!(duplicate_unscoped.validate().is_err());
    }

    #[test]
    fn apply_many_refreshes_the_skinned_animation_and_maps_sync_errors() {
        let fixture = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../../fixtures/model-scene/skinned-hero.glb");
        let mut models = vec![LoadedNamedModel {
            id: "hero".to_string(),
            loaded: crate::model_scene::load_model_scene(&fixture).expect("fixture loads"),
        }];
        let overrides = parse(
            r#"{
              "format": "oncraft.model-material-overrides",
              "version": 1,
              "materials": [
                {"modelId": "hero", "name": "skin-mat", "patch": {"roughness": 0.25}}
              ],
              "objects": [
                {"modelId": "hero", "name": "hero", "patch": {"alphaMode": "blend"}}
              ]
            }"#,
        );
        let report = overrides
            .apply_many(None, &mut models, &mut [])
            .expect("applies");
        assert_eq!(
            OverrideReport {
                materials: 1,
                objects: 1,
                draw_materials: 1,
            },
            report
        );
        let loaded = &models[0].loaded;
        let frame = loaded
            .animation
            .as_ref()
            .expect("skinned runtime")
            .frame(Some(0), 0.0, false);
        assert!((frame.draws[0].material.roughness - 0.25).abs() < 1e-6);
        let pbr = frame.draws[0].pbr.as_ref().expect("PBR material");
        assert_eq!(ModelAlphaMode::Blend, pbr.alpha_mode);

        models[0].loaded.skinned_draws = vec![99];
        let message = overrides
            .apply_many(None, &mut models, &mut [])
            .expect_err("broken skinned draw mapping")
            .to_string();
        assert!(
            matches!(
                overrides.apply_many(None, &mut models, &mut []),
                Err(MaterialOverrideError::Invalid(_))
            ),
            "sync error maps to Invalid"
        );
        assert!(message.contains("outside"), "{message}");
    }

    #[test]
    fn load_reads_a_file_and_reports_io_errors() {
        let directory =
            std::env::temp_dir().join(format!("oncraft-material-overrides-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&directory);
        std::fs::create_dir_all(&directory).expect("fixture directory");
        let path = directory.join("overrides.json");
        std::fs::write(
            &path,
            r#"{
              "format": "oncraft.model-material-overrides",
              "version": 1,
              "materials": [{"index": 0, "patch": {"metallic": 0.5}}]
            }"#,
        )
        .expect("fixture write");
        let overrides = MaterialOverrides::load(&path).expect("loads");
        assert_eq!(1, overrides.materials.len());
        let missing = MaterialOverrides::load(&directory.join("missing.json"));
        assert!(matches!(missing, Err(MaterialOverrideError::Io(_))));
        let _ = std::fs::remove_dir_all(&directory);
    }

    #[test]
    fn load_rejects_invalid_document() {
        let directory = std::env::temp_dir().join(format!(
            "oncraft-material-overrides-invalid-{}-{}",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .expect("time")
                .as_nanos()
        ));
        let _ = std::fs::remove_dir_all(&directory);
        std::fs::create_dir_all(&directory).expect("fixture directory");
        let path = directory.join("invalid.json");
        std::fs::write(
            &path,
            r#"{
              "format": "oncraft.model-material-overrides",
              "version": 99,
              "materials": []
            }"#,
        )
        .expect("fixture write");
        let _error = MaterialOverrides::load(&path).expect_err("invalid version must be rejected");
        let _ = std::fs::remove_dir_all(&directory);
    }

    #[test]
    fn load_and_apply_rejects_transparent_shader_with_fs_depth_via_overrides() {
        let directory = std::env::temp_dir().join(format!(
            "oncraft-material-overrides-shader-depth-{}-{}",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .expect("time")
                .as_nanos()
        ));
        let _ = std::fs::remove_dir_all(&directory);
        std::fs::create_dir_all(&directory).expect("fixture directory");
        let wgsl = r#"
struct Frame { view_proj: mat4x4<f32> };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(0) var base_texture: texture_2d<f32>;
@group(1) @binding(1) var base_sampler: sampler;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(2) uv: vec2<f32> };
@vertex fn vs_main(input: VsIn) -> @builtin(position) vec4<f32> { return frame.view_proj * vec4<f32>(input.position, 1.0); }
@fragment fn fs_main() -> @location(0) vec4<f32> { return material_params[0]; }
"#;
        let bad_wgsl = format!("{wgsl}\n@fragment fn fs_depth() {{ }}\n");
        let bad_shader = directory.join("bad.shader.json");
        std::fs::write(
            &bad_shader,
            serde_json::json!({
                "format": "oncraft.shader-material",
                "version": 1,
                "name": "bad-alpha-depth",
                "abi": "model",
                "blend": "alpha",
                "wgsl": bad_wgsl
            })
            .to_string(),
        )
        .expect("bad shader write");
        let overrides_path = directory.join("overrides.json");
        std::fs::write(
            &overrides_path,
            r#"{
              "format": "oncraft.model-material-overrides",
              "version": 1,
              "materials": [{"index": 0, "patch": {"shaderMaterial": "bad.shader.json"}}]
            }"#,
        )
        .expect("overrides write");
        let overrides = MaterialOverrides::load(&overrides_path).expect("overrides load");
        let mut loaded = loaded_scene();
        let error = overrides
            .apply(&mut loaded)
            .expect_err("alpha+fs_depth shader must be rejected");
        let message = error.to_string();
        assert!(message.contains("fs_depth"), "{message}");

        let good_shader = directory.join("good.shader.json");
        std::fs::write(
            &good_shader,
            serde_json::json!({
                "format": "oncraft.shader-material",
                "version": 1,
                "name": "good-alpha",
                "abi": "model",
                "blend": "alpha",
                "wgsl": wgsl
            })
            .to_string(),
        )
        .expect("good shader write");
        let good_path = directory.join("good.json");
        std::fs::write(
            &good_path,
            r#"{
              "format": "oncraft.model-material-overrides",
              "version": 1,
              "materials": [{"index": 0, "patch": {"shaderMaterial": "good.shader.json"}}]
            }"#,
        )
        .expect("good overrides write");
        let good = MaterialOverrides::load(&good_path).expect("good overrides load");
        let mut loaded = loaded_scene();
        good.apply(&mut loaded)
            .expect("alpha without fs_depth is valid");
        let _ = std::fs::remove_dir_all(&directory);
    }
}
