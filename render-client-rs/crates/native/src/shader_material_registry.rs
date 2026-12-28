use std::collections::BTreeMap;
use std::sync::Arc;

use oncraft_wgpu_renderer::shader_material::{CustomShaderSpec, ShaderMaterialAbi};

use crate::shader_materials::{ShaderMaterialDocument, ShaderMaterialError};

pub const MAX_SHADER_MATERIAL_ID_LEN: usize = 64;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ShaderMaterialRegistryError {
    InvalidId(String),
    DuplicateId(String),
    Document(String),
}

impl std::fmt::Display for ShaderMaterialRegistryError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::InvalidId(id) => write!(f, "invalid shader material id: {id}"),
            Self::DuplicateId(id) => write!(f, "duplicate shader material id: {id}"),
            Self::Document(err) => write!(f, "shader material document: {err}"),
        }
    }
}

impl std::error::Error for ShaderMaterialRegistryError {}

impl From<ShaderMaterialError> for ShaderMaterialRegistryError {
    fn from(value: ShaderMaterialError) -> Self {
        Self::Document(value.to_string())
    }
}

pub fn validate_shader_material_id(id: &str) -> Result<(), ShaderMaterialRegistryError> {
    let ok = !id.is_empty()
        && id.len() <= MAX_SHADER_MATERIAL_ID_LEN
        && id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-');
    if ok {
        Ok(())
    } else {
        Err(ShaderMaterialRegistryError::InvalidId(id.to_string()))
    }
}

/// Local prevalidated shader-material registry. Not wired to network snapshots yet.
#[derive(Debug, Default, Clone)]
pub struct ShaderMaterialRegistry {
    specs: BTreeMap<String, Arc<CustomShaderSpec>>,
}

impl ShaderMaterialRegistry {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn len(&self) -> usize {
        self.specs.len()
    }

    pub fn is_empty(&self) -> bool {
        self.specs.is_empty()
    }

    pub fn register_document(
        &mut self,
        id: &str,
        document: &ShaderMaterialDocument,
    ) -> Result<(), ShaderMaterialRegistryError> {
        validate_shader_material_id(id)?;
        if self.specs.contains_key(id) {
            return Err(ShaderMaterialRegistryError::DuplicateId(id.to_string()));
        }
        let spec = document.to_custom_spec()?;
        self.specs.insert(id.to_string(), Arc::new(spec));
        Ok(())
    }

    /// Resolve by stable ID. Unknown ID or ABI mismatch returns None (deterministic fallback).
    pub fn resolve(
        &self,
        id: &str,
        expected_abi: ShaderMaterialAbi,
    ) -> Option<Arc<CustomShaderSpec>> {
        let spec = self.specs.get(id)?.clone();
        if spec.abi == expected_abi {
            Some(spec)
        } else {
            None
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::shader_materials::ShaderMaterialDocument;

    fn doc_json(abi: &str, blend: &str, wgsl_extra: &str) -> String {
        let wgsl = format!(
            r#"
struct Frame {{ view_proj: mat4x4<f32> }};
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(0) var base_texture: texture_2d<f32>;
@group(1) @binding(1) var base_sampler: sampler;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn {{ @location(0) position: vec3<f32>, @location(2) uv: vec2<f32> }};
@vertex fn vs_main(input: VsIn) -> @builtin(position) vec4<f32> {{ return frame.view_proj * vec4<f32>(input.position, 1.0); }}
@fragment fn fs_main() -> @location(0) vec4<f32> {{ return material_params[0]; }}
{wgsl_extra}
"#
        );
        serde_json::json!({
            "format": "oncraft.shader-material",
            "version": 1,
            "name": format!("mat-{abi}-{blend}"),
            "abi": abi,
            "blend": blend,
            "wgsl": wgsl
        })
        .to_string()
    }

    fn doc(abi: &str, blend: &str, wgsl_extra: &str) -> ShaderMaterialDocument {
        let json = doc_json(abi, blend, wgsl_extra);
        serde_json::from_str::<ShaderMaterialDocument>(&json).expect("doc parse")
    }

    #[test]
    fn registers_two_ids_and_resolves_cached_specs() {
        let mut registry = ShaderMaterialRegistry::new();
        let a = doc("model", "opaque", "");
        let b = doc("skinned", "alpha", "");
        registry
            .register_document("mat_a-1", &a)
            .expect("register a");
        registry
            .register_document("mat_b_2", &b)
            .expect("register b");
        assert_eq!(2, registry.len());
        let r1 = registry
            .resolve("mat_a-1", ShaderMaterialAbi::ModelScene)
            .expect("resolve a");
        let r2 = registry
            .resolve("mat_a-1", ShaderMaterialAbi::ModelScene)
            .expect("resolve a again");
        assert!(Arc::ptr_eq(&r1, &r2));
        assert!(registry
            .resolve("mat_b_2", ShaderMaterialAbi::Skinned)
            .is_some());
    }

    #[test]
    fn rejects_invalid_ids_and_duplicate_without_mutation() {
        let mut registry = ShaderMaterialRegistry::new();
        let a = doc("model", "opaque", "");
        let bad = [
            "",
            " ",
            "bad/id",
            "bad\\id",
            "bad.id",
            "bad:id",
            "bad id",
            "bad\tid",
            "café",
            "../evil",
            "http://x",
            &"a".repeat(MAX_SHADER_MATERIAL_ID_LEN + 1),
        ];
        for id in bad {
            let err = registry
                .register_document(id, &a)
                .expect_err("bad id must fail");
            assert!(matches!(err, ShaderMaterialRegistryError::InvalidId(_)));
        }
        registry.register_document("good-id", &a).expect("register");
        let err = registry
            .register_document("good-id", &a)
            .expect_err("duplicate");
        assert!(matches!(err, ShaderMaterialRegistryError::DuplicateId(_)));
        assert_eq!(1, registry.len());
        assert!(registry
            .resolve("good-id", ShaderMaterialAbi::ModelScene)
            .is_some());
    }

    #[test]
    fn unknown_and_mismatched_abi_return_none() {
        let mut registry = ShaderMaterialRegistry::new();
        registry
            .register_document("model-only", &doc("model", "opaque", ""))
            .expect("register");
        assert!(registry
            .resolve("missing", ShaderMaterialAbi::ModelScene)
            .is_none());
        assert!(registry
            .resolve("model-only", ShaderMaterialAbi::Skinned)
            .is_none());
        assert!(registry
            .resolve("model-only", ShaderMaterialAbi::ModelScene)
            .is_some());
    }

    #[test]
    fn rejects_invalid_shader_document() {
        let mut registry = ShaderMaterialRegistry::new();
        let bad = doc("model", "alpha", "@fragment fn fs_depth() { }");
        let err = registry
            .register_document("bad-depth", &bad)
            .expect_err("invalid shader");
        assert!(matches!(err, ShaderMaterialRegistryError::Document(_)));
        assert!(registry.is_empty());
    }

    #[test]
    fn validates_public_id_contract() {
        assert!(validate_shader_material_id("ok-id_1").is_ok());
        assert!(validate_shader_material_id("").is_err());
        assert!(validate_shader_material_id("bad/id").is_err());
    }
}
