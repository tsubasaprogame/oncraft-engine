//! Versioned custom WGSL material document (`oncraft.shader-material` v1).
//!
//! A custom material replaces the built-in PBR shading of a model draw with
//! user-authored WGSL while reusing the shared imported-model ABI: frame and
//! shadow bindings in group 0, material textures and a `vec4<f32>` parameter
//! array in group 1. The WGSL is parsed and validated on the CPU through
//! `oncraft_wgpu_renderer::shader_material` before any GPU object is created.
//!
//! ```json
//! {
//!   "format": "oncraft.shader-material",
//!   "version": 1,
//!   "name": "unlit-rim",
//!   "wgsl": "@group(0) @binding(0) var<uniform> frame: Frame; ...",
//!   "parameters": [[1.0, 0.2, 0.1, 1.0]],
//!   "blend": "opaque",
//!   "cull": "back"
//! }
//! ```
//!
//! Parameters are padded with zero rows to four `vec4<f32>` slots.

use std::path::Path;

use oncraft_wgpu_renderer::shader_material::{ShaderMaterialReflection, MAX_PARAMETERS};
use serde::Deserialize;

pub const FORMAT: &str = "oncraft.shader-material";
pub const VERSION: u32 = 1;
const MAX_NAME_LENGTH: usize = 128;

/// Error while reading or validating a custom shader material.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ShaderMaterialError {
    Io(String),
    Json(String),
    Unsupported(String),
    Invalid(String),
}

impl std::fmt::Display for ShaderMaterialError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Io(detail) => write!(formatter, "shader material I/O: {detail}"),
            Self::Json(detail) => write!(formatter, "shader material JSON: {detail}"),
            Self::Unsupported(detail) => write!(formatter, "unsupported shader material: {detail}"),
            Self::Invalid(detail) => write!(formatter, "invalid shader material: {detail}"),
        }
    }
}

impl std::error::Error for ShaderMaterialError {}

/// Shader ABI target.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum ShaderMaterialAbi {
    #[default]
    Model,
    Skinned,
}

/// Blend mode requested for the material pipeline.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum ShaderMaterialBlend {
    #[default]
    Opaque,
    Alpha,
    Additive,
}

impl ShaderMaterialBlend {
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::Opaque => "opaque",
            Self::Alpha => "alpha",
            Self::Additive => "additive",
        }
    }
}

/// Motion-vector policy requested for an `abi: "skinned"` material.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum ShaderMaterialVelocity {
    #[default]
    #[serde(rename = "none")]
    Off,
    Standard,
}

impl ShaderMaterialVelocity {
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::Off => "none",
            Self::Standard => "standard",
        }
    }
}

/// Face culling requested for the material pipeline.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum ShaderMaterialCull {
    #[default]
    Back,
    Front,
    None,
}

impl ShaderMaterialCull {
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::Back => "back",
            Self::Front => "front",
            Self::None => "none",
        }
    }
}

/// Parsed v1 `oncraft.shader-material` document.
#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct ShaderMaterialDocument {
    pub format: String,
    pub version: u32,
    pub name: String,
    pub wgsl: String,
    #[serde(default)]
    pub parameters: Vec<[f32; 4]>,
    #[serde(default)]
    pub blend: ShaderMaterialBlend,
    #[serde(default)]
    pub cull: ShaderMaterialCull,
    #[serde(default)]
    pub abi: ShaderMaterialAbi,
    #[serde(default)]
    pub velocity: ShaderMaterialVelocity,
}

/// Read and validate a shader material file.
pub fn load_shader_material(path: &Path) -> Result<ShaderMaterialDocument, ShaderMaterialError> {
    ShaderMaterialDocument::load(path)
}

/// Parse a shader material document from JSON and validate it.
pub fn parse_shader_material(json: &str) -> Result<ShaderMaterialDocument, ShaderMaterialError> {
    let document: ShaderMaterialDocument =
        serde_json::from_str(json).map_err(|error| ShaderMaterialError::Json(error.to_string()))?;
    document.validate()?;
    Ok(document)
}

impl ShaderMaterialDocument {
    pub fn load(path: &Path) -> Result<Self, ShaderMaterialError> {
        let bytes = std::fs::read(path)
            .map_err(|error| ShaderMaterialError::Io(format!("{}: {error}", path.display())))?;
        let document: Self = serde_json::from_slice(&bytes)
            .map_err(|error| ShaderMaterialError::Json(format!("{}: {error}", path.display())))?;
        document.validate()?;
        Ok(document)
    }

    /// Validate document fields and run WGSL parse/IR validation.
    pub fn validate(&self) -> Result<ShaderMaterialReflection, ShaderMaterialError> {
        Ok(self.to_custom_spec()?.reflection.clone())
    }

    /// Validate and convert this document into a cached runtime spec.
    pub fn to_custom_spec(
        &self,
    ) -> Result<oncraft_wgpu_renderer::shader_material::CustomShaderSpec, ShaderMaterialError> {
        if self.format != FORMAT {
            return Err(ShaderMaterialError::Unsupported(format!(
                "format '{}', expected '{FORMAT}'",
                self.format
            )));
        }
        if self.version != VERSION {
            return Err(ShaderMaterialError::Unsupported(format!(
                "schema version {}, expected {VERSION}",
                self.version
            )));
        }
        if self.name.trim().is_empty() {
            return Err(ShaderMaterialError::Invalid(
                "name must not be empty".to_string(),
            ));
        }
        if self.name.len() > MAX_NAME_LENGTH
            || self.name.chars().any(|character| character.is_control())
        {
            return Err(ShaderMaterialError::Invalid(format!(
                "name must be at most {MAX_NAME_LENGTH} printable characters"
            )));
        }
        if self.parameters.len() > MAX_PARAMETERS {
            return Err(ShaderMaterialError::Invalid(format!(
                "at most {MAX_PARAMETERS} parameters are supported, got {}",
                self.parameters.len()
            )));
        }
        for (index, row) in self.parameters.iter().enumerate() {
            if !row.iter().all(|value| value.is_finite()) {
                return Err(ShaderMaterialError::Invalid(format!(
                    "parameters[{index}] must contain only finite numbers"
                )));
            }
        }
        let abi = match self.abi {
            ShaderMaterialAbi::Model => {
                oncraft_wgpu_renderer::shader_material::ShaderMaterialAbi::ModelScene
            }
            ShaderMaterialAbi::Skinned => {
                oncraft_wgpu_renderer::shader_material::ShaderMaterialAbi::Skinned
            }
        };
        let blend = match self.blend {
            ShaderMaterialBlend::Opaque => {
                oncraft_wgpu_renderer::shader_material::CustomShaderBlend::Opaque
            }
            ShaderMaterialBlend::Alpha => {
                oncraft_wgpu_renderer::shader_material::CustomShaderBlend::Alpha
            }
            ShaderMaterialBlend::Additive => {
                oncraft_wgpu_renderer::shader_material::CustomShaderBlend::Additive
            }
        };
        let cull = match self.cull {
            ShaderMaterialCull::Back => {
                oncraft_wgpu_renderer::shader_material::CustomShaderCull::Back
            }
            ShaderMaterialCull::Front => {
                oncraft_wgpu_renderer::shader_material::CustomShaderCull::Front
            }
            ShaderMaterialCull::None => {
                oncraft_wgpu_renderer::shader_material::CustomShaderCull::None
            }
        };
        if self.velocity == ShaderMaterialVelocity::Standard {
            if self.abi != ShaderMaterialAbi::Skinned {
                return Err(ShaderMaterialError::Invalid(format!(
                    "velocity '{}' requires abi 'skinned'",
                    self.velocity.as_str()
                )));
            }
            if self.blend != ShaderMaterialBlend::Opaque {
                return Err(ShaderMaterialError::Invalid(format!(
                    "velocity '{}' cannot be combined with blend '{}'",
                    self.velocity.as_str(),
                    self.blend.as_str()
                )));
            }
        }
        let spec = oncraft_wgpu_renderer::shader_material::CustomShaderSpec::new_with_abi(
            self.name.clone(),
            self.wgsl.clone(),
            self.parameters_uniform(),
            blend,
            cull,
            abi,
        )
        .map_err(|error| ShaderMaterialError::Invalid(format!("wgsl: {error}")))?;
        match self.velocity {
            ShaderMaterialVelocity::Off => Ok(spec),
            ShaderMaterialVelocity::Standard => spec
                .try_with_velocity(
                    oncraft_wgpu_renderer::shader_material::CustomShaderVelocity::StandardSkinned,
                )
                .map_err(|error| ShaderMaterialError::Invalid(format!("wgsl: {error}"))),
        }
    }

    /// Parameter rows padded to the fixed four-slot uniform.
    pub fn parameters_uniform(&self) -> [[f32; 4]; MAX_PARAMETERS] {
        let mut rows = [[0.0; 4]; MAX_PARAMETERS];
        for (target, source) in rows.iter_mut().zip(self.parameters.iter()) {
            *target = *source;
        }
        rows
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const WGSL: &str = r#"
struct Frame {
    view_proj: mat4x4<f32>,
};
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(0) var base_texture: texture_2d<f32>;
@group(1) @binding(1) var base_sampler: sampler;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;

struct VsIn {
    @location(0) position: vec3<f32>,
};

@vertex
fn vs_main(input: VsIn) -> @builtin(position) vec4<f32> {
    return frame.view_proj * vec4<f32>(input.position, 1.0);
}

@fragment
fn fs_main() -> @location(0) vec4<f32> {
    return textureSample(base_texture, base_sampler, vec2<f32>(0.0)) * material_params[0];
}
"#;

    fn document_json(extra: &str) -> String {
        let wgsl = serde_json::to_string(WGSL).expect("escape wgsl");
        format!(
            r#"{{"format":"oncraft.shader-material","version":1,"name":"unlit-rim","wgsl":{wgsl}{extra}}}"#
        )
    }

    #[test]
    fn parses_and_validates_document_with_defaults() {
        let document = parse_shader_material(&document_json("")).expect("valid document");
        assert_eq!(document.name, "unlit-rim");
        assert_eq!(document.blend, ShaderMaterialBlend::Opaque);
        assert_eq!(document.cull, ShaderMaterialCull::Back);
        assert_eq!(document.abi, ShaderMaterialAbi::Model);
        assert_eq!(document.velocity, ShaderMaterialVelocity::Off);
        assert!(document.parameters.is_empty());
        assert_eq!(document.parameters_uniform(), [[0.0; 4]; MAX_PARAMETERS]);
        let reflection = document.validate().expect("validates again");
        assert!(reflection.uses_frame);
        assert!(reflection.uses_material_params);
        assert_eq!(reflection.material_bindings, vec![0, 1]);
    }

    #[test]
    fn parses_blend_cull_and_pads_parameters() {
        let document = parse_shader_material(&document_json(
            r#","parameters":[[0.5,0.25,0.125,1.0]],"blend":"alpha","cull":"none""#,
        ))
        .expect("valid document");
        assert_eq!(document.blend, ShaderMaterialBlend::Alpha);
        assert_eq!(document.cull, ShaderMaterialCull::None);
        let rows = document.parameters_uniform();
        assert_eq!(rows[0], [0.5, 0.25, 0.125, 1.0]);
        assert_eq!(rows[1], [0.0; 4]);
        assert_eq!(rows[3], [0.0; 4]);

        let front =
            parse_shader_material(&document_json(r#","cull":"front""#)).expect("valid front cull");
        assert_eq!(front.cull, ShaderMaterialCull::Front);
        assert_eq!(front.cull.as_str(), "front");
    }

    #[test]
    fn parses_standard_velocity_for_skinned_documents() {
        let document =
            parse_shader_material(&document_json(r#","abi":"skinned","velocity":"standard""#))
                .expect("valid skinned velocity document");
        assert_eq!(document.abi, ShaderMaterialAbi::Skinned);
        assert_eq!(document.velocity, ShaderMaterialVelocity::Standard);
        let explicit_none =
            parse_shader_material(&document_json(r#","abi":"skinned","velocity":"none""#))
                .expect("explicit none velocity");
        assert_eq!(explicit_none.velocity, ShaderMaterialVelocity::Off);
    }

    #[test]
    fn parses_additive_blend_and_rejects_velocity_with_it() {
        let document = parse_shader_material(&document_json(r#","blend":"additive""#))
            .expect("valid additive document");
        assert_eq!(document.blend, ShaderMaterialBlend::Additive);
        assert_eq!(document.blend.as_str(), "additive");

        let velocity =
            document_json(r#","abi":"skinned","velocity":"standard","blend":"additive""#);
        let error =
            parse_shader_material(&velocity).expect_err("additive cannot opt into velocity");
        assert!(matches!(error, ShaderMaterialError::Invalid(_)));
        assert!(error.to_string().contains("blend 'additive'"), "{error}");
    }

    #[test]
    fn rejects_standard_velocity_without_skinned_opaque_contract() {
        let model_abi = document_json(r#","velocity":"standard""#);
        let error = parse_shader_material(&model_abi).expect_err("velocity requires skinned abi");
        assert!(matches!(error, ShaderMaterialError::Invalid(_)));
        assert!(error.to_string().contains("abi 'skinned'"), "{error}");

        let alpha_blend =
            document_json(r#","abi":"skinned","velocity":"standard","blend":"alpha""#);
        let error = parse_shader_material(&alpha_blend).expect_err("blend cannot opt in");
        assert!(matches!(error, ShaderMaterialError::Invalid(_)));
        assert!(error.to_string().contains("blend 'alpha'"), "{error}");
    }

    #[test]
    fn rejects_standard_velocity_when_fs_depth_is_present() {
        let wgsl = format!("{WGSL}\n@fragment fn fs_depth() {{ }}\n");
        let wgsl = serde_json::to_string(&wgsl).expect("escape wgsl");
        let json = format!(
            r#"{{"format":"oncraft.shader-material","version":1,"name":"depth-velocity","abi":"skinned","velocity":"standard","wgsl":{wgsl}}}"#
        );
        let error = parse_shader_material(&json).expect_err("fs_depth + velocity must fail");
        assert!(matches!(error, ShaderMaterialError::Invalid(_)));
        assert!(error.to_string().contains("fs_depth"), "{error}");
    }

    #[test]
    fn rejects_format_version_and_unknown_fields() {
        let wrong_format = document_json("").replace(FORMAT, "oncraft.material");
        assert!(matches!(
            parse_shader_material(&wrong_format),
            Err(ShaderMaterialError::Unsupported(_))
        ));
        let wrong_version = document_json("").replace(r#""version":1"#, r#""version":2"#);
        assert!(matches!(
            parse_shader_material(&wrong_version),
            Err(ShaderMaterialError::Unsupported(_))
        ));
        let unknown = document_json(r#","extra":true"#);
        assert!(matches!(
            parse_shader_material(&unknown),
            Err(ShaderMaterialError::Json(_))
        ));
        let bad_cull = document_json(r#","cull":"sideways""#);
        assert!(matches!(
            parse_shader_material(&bad_cull),
            Err(ShaderMaterialError::Json(_))
        ));
        let bad_velocity = document_json(r#","abi":"skinned","velocity":"fast""#);
        assert!(matches!(
            parse_shader_material(&bad_velocity),
            Err(ShaderMaterialError::Json(_))
        ));
    }

    #[test]
    fn rejects_bad_name_and_parameter_rows() {
        let empty_name = document_json("").replace(r#""name":"unlit-rim""#, r#""name":"  ""#);
        assert!(matches!(
            parse_shader_material(&empty_name),
            Err(ShaderMaterialError::Invalid(_))
        ));
        let long_name = document_json("").replace(
            r#""name":"unlit-rim""#,
            &format!(r#""name":"{}""#, "a".repeat(MAX_NAME_LENGTH + 1)),
        );
        assert!(matches!(
            parse_shader_material(&long_name),
            Err(ShaderMaterialError::Invalid(_))
        ));
        let too_many =
            document_json(r#","parameters":[[0,0,0,0],[0,0,0,0],[0,0,0,0],[0,0,0,0],[0,0,0,0]]"#);
        assert!(matches!(
            parse_shader_material(&too_many),
            Err(ShaderMaterialError::Invalid(_))
        ));
        // Out-of-range numeric literal fails JSON parsing or the finite check.
        let huge = document_json(r#","parameters":[[1.0,1.0,1.0,1.0]]"#)
            .replace("[1.0,1.0,1.0,1.0]", "[1.0,1e400,1.0,1.0]");
        assert!(parse_shader_material(&huge).is_err());
    }

    #[test]
    fn surfaces_wgsl_validation_errors() {
        let broken = document_json("").replace("fn vs_main", "fn vs_renamed");
        let error = parse_shader_material(&broken).expect_err("missing vs_main");
        assert!(matches!(error, ShaderMaterialError::Invalid(_)));
        assert!(error.to_string().contains("vs_main"), "{error}");
        let wrong_binding = document_json("").replace(
            "@group(1) @binding(10) var<uniform> material_params",
            "@group(1) @binding(10) var<storage, read_write> material_params",
        );
        let error = parse_shader_material(&wrong_binding).expect_err("storage rejected");
        assert!(matches!(error, ShaderMaterialError::Invalid(_)));
        assert!(error.to_string().contains("uniform"), "{error}");
    }

    #[test]
    fn parse_rejects_fs_depth_for_transparent_blends_but_allows_opaque() {
        let wgsl = format!("{WGSL}\n@fragment fn fs_depth() {{ }}\n");
        let wgsl = serde_json::to_string(&wgsl).expect("escape wgsl");
        for blend in ["alpha", "additive"] {
            let json = format!(
                r#"{{"format":"oncraft.shader-material","version":1,"name":"t-depth","blend":"{blend}","wgsl":{wgsl}}}"#
            );
            let error =
                parse_shader_material(&json).expect_err("transparent+fs_depth must be rejected");
            assert!(matches!(error, ShaderMaterialError::Invalid(_)));
            assert!(error.to_string().contains("fs_depth"), "{error}");
        }

        let opaque = format!(
            r#"{{"format":"oncraft.shader-material","version":1,"name":"opaque-depth","blend":"opaque","wgsl":{wgsl}}}"#
        );
        parse_shader_material(&opaque).expect("opaque+fs_depth is valid");

        let no_depth = document_json(r#","blend":"alpha""#);
        parse_shader_material(&no_depth).expect("transparent without fs_depth is valid");
    }
    #[test]
    fn parse_load_matrix_covers_both_abis_and_transparent_fs_depth_contract() {
        let wgsl_depth = serde_json::to_string(&format!("{WGSL}\n@fragment fn fs_depth() {{ }}\n"))
            .expect("escape wgsl");
        let plain = serde_json::to_string(WGSL).expect("escape wgsl");
        let cases = [
            ("model", "opaque", wgsl_depth.clone(), true),
            ("model", "alpha", wgsl_depth.clone(), false),
            ("model", "additive", wgsl_depth.clone(), false),
            ("model", "alpha", plain.clone(), true),
            ("skinned", "opaque", wgsl_depth.clone(), true),
            ("skinned", "alpha", wgsl_depth.clone(), false),
            ("skinned", "additive", wgsl_depth.clone(), false),
            ("skinned", "additive", plain.clone(), true),
        ];
        for (idx, (abi, blend, wgsl, ok)) in cases.into_iter().enumerate() {
            let json = format!(
                r#"{{"format":"oncraft.shader-material","version":1,"name":"m-{idx}","abi":"{abi}","blend":"{blend}","wgsl":{wgsl}}}"#
            );
            let parsed = parse_shader_material(&json);
            assert_eq!(
                ok,
                parsed.is_ok(),
                "parse abi={abi} blend={blend} ok={ok} err={parsed:?}"
            );
            let path = std::env::temp_dir().join(format!(
                "oncraft-shader-matrix-{abi}-{blend}-{idx}-{ok}.json"
            ));
            std::fs::write(&path, &json).expect("write temp shader doc");
            let loaded = ShaderMaterialDocument::load(&path);
            assert_eq!(
                ok,
                loaded.is_ok(),
                "load abi={abi} blend={blend} ok={ok} err={loaded:?}"
            );
            let _ = std::fs::remove_file(&path);
        }
    }
}
