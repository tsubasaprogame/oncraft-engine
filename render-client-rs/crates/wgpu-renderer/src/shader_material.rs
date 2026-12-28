//! Runtime validation for user-supplied `oncraft.shader-material` WGSL.
//!
//! The document format itself is parsed by the native client
//! (`native/src/shader_materials.rs`); this module owns the GPU-facing
//! contract: entry points, vertex/instance ABI slots and the bind-group
//! layout a custom material shader is allowed to reference.
//!
//! A custom shader reuses the imported-model ABI:
//!
//! * `@group(0) @binding(0)` — frame uniform (`ModelFrameUniform` in
//!   `model_scene.rs`), `@binding(1)` — CSM depth array, `@binding(2)` —
//!   comparison sampler;
//! * `@group(1) @binding(0..=9)` — five texture/sampler pairs in the
//!   `model_scene.wgsl` order (base colour, normal, metallic-roughness,
//!   occlusion, emissive);
//! * `@group(1) @binding(10)` — `array<vec4<f32>, 4>` material parameters;
//! * one vertex entry point `vs_main` and one fragment entry point
//!   `fs_main`; an optional `fs_depth` fragment entry point may discard
//!   fragments in host-generated depth-only shadow/prepass pipelines. Every
//!   other entry point and every storage/workgroup resource is rejected so the
//!   host pipeline layout stays predictable.
//!
//! Validation is pure CPU work (naga parse + IR validation), so a broken
//! document is rejected before any GPU object is created.

use std::collections::HashSet;

use naga::valid::{Capabilities, ValidationFlags, Validator};
use naga::{AddressSpace, Block, Expression, Function, Handle, Module, ShaderStage, Statement};

/// Required vertex entry point name.
pub const ENTRY_VERTEX: &str = "vs_main";
/// Required fragment entry point name.
pub const ENTRY_FRAGMENT: &str = "fs_main";
/// Optional fragment entry point name used by depth-only pipelines.
pub const ENTRY_DEPTH: &str = "fs_depth";
/// Number of `vec4<f32>` parameter slots exposed to a custom material.
pub const MAX_PARAMETERS: usize = 4;
/// Bind group holding the shared frame uniform, shadow map and sampler.
pub const GROUP_FRAME: u32 = 0;
/// Bind group holding material textures and parameter slots.
pub const GROUP_MATERIAL: u32 = 1;
/// Highest allowed binding in [`GROUP_FRAME`] (frame, depth array, sampler).
pub const FRAME_MAX_BINDING: u32 = 2;
/// Highest binding in [`GROUP_MATERIAL`] (0..=9 texture/sampler pairs).
pub const MATERIAL_TEXTURE_MAX_BINDING: u32 = 9;
/// Binding of the `array<vec4<f32>, 4>` material parameter uniform.
pub const MATERIAL_PARAMS_BINDING: u32 = 10;

/// Reason a custom shader source was rejected.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ShaderMaterialValidationError {
    Parse(String),
    Validation(String),
    MissingEntryPoint(&'static str),
    UnexpectedEntryPoint {
        name: String,
        stage: String,
    },
    DepthEntryPointHasOutput,
    DepthEntryPointUnsupportedBinding {
        group: u32,
        binding: u32,
    },
    UnsupportedBinding {
        group: u32,
        binding: u32,
    },
    NonReadOnlyResource {
        group: u32,
        binding: u32,
    },
    /// `velocity: standard` is incompatible with `fs_depth` because the custom
    /// depth prepass writes depth that does not match the built-in velocity
    /// Equal-depth pass on real GPU.
    VelocityIncompatibleWithDepthEntry,
    /// `fs_depth` is only used by the opaque depth prepass; transparent blend
    /// draws have no depth prepass so the entry would be silently ignored.
    DepthEntryIncompatibleWithTransparentBlend,
}

impl std::fmt::Display for ShaderMaterialValidationError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Parse(detail) => write!(formatter, "shader WGSL parse error: {detail}"),
            Self::Validation(detail) => write!(formatter, "shader WGSL validation error: {detail}"),
            Self::MissingEntryPoint(name) => {
                write!(formatter, "shader is missing required entry point `{name}`")
            }
            Self::UnexpectedEntryPoint { name, stage } => write!(
                formatter,
                "shader entry point `{name}` ({stage}) is not allowed; only `{ENTRY_VERTEX}`, `{ENTRY_FRAGMENT}` and optional `{ENTRY_DEPTH}` are supported"
            ),
            Self::DepthEntryPointHasOutput => write!(
                formatter,
                "shader entry point `{ENTRY_DEPTH}` must not return a value; discard fragments instead of writing color or depth outputs"
            ),
            Self::DepthEntryPointUnsupportedBinding { group, binding } => write!(
                formatter,
                "shader entry point `{ENTRY_DEPTH}` may not use @group({group}) @binding({binding}); depth-only passes expose only the frame uniform and material resources"
            ),
            Self::UnsupportedBinding { group, binding } => write!(
                formatter,
                "shader binding @group({group}) @binding({binding}) is outside the material ABI"
            ),
            Self::NonReadOnlyResource { group, binding } => write!(
                formatter,
                "shader binding @group({group}) @binding({binding}) must be a uniform or texture/sampler, not storage or workgroup memory"
            ),
            Self::VelocityIncompatibleWithDepthEntry => write!(
                formatter,
                "shader velocity 'standard' cannot be combined with fs_depth; depth prepass and velocity must use matching vertex depth output"
            ),
            Self::DepthEntryIncompatibleWithTransparentBlend => write!(
                formatter,
                "shader entry point `{ENTRY_DEPTH}` is not supported for transparent blend modes; transparent draws do not run a depth prepass"
            ),
        }
    }
}

impl std::error::Error for ShaderMaterialValidationError {}

/// Which render path a custom shader targets.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum ShaderMaterialAbi {
    /// Imported model-scene / model-instance path (`model_scene.wgsl` ABI).
    #[default]
    ModelScene,
    /// GPU-skinned path (`skinning.wgsl` ABI).
    Skinned,
}

/// What a validated shader declared, so the host can pick the matching
/// bind-group layout and parameters.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct ShaderMaterialReflection {
    /// Uses `@group(0) @binding(0)` (frame uniform).
    pub uses_frame: bool,
    /// Uses `@group(0) @binding(1)` or `@binding(2)` (shadow map/sampler).
    pub uses_shadow: bool,
    /// Uses `@group(1) @binding(10)` (material parameters).
    pub uses_material_params: bool,
    /// Material texture/sampler bindings in `0..=9` that were declared.
    pub material_bindings: Vec<u32>,
    /// Declares the optional `fs_depth` fragment entry point.
    pub has_depth_entry: bool,
}

/// Face culling for a custom model shader pipeline.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum CustomShaderCull {
    #[default]
    Back,
    Front,
    None,
}

/// Blend mode for a custom model shader pipeline.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum CustomShaderBlend {
    #[default]
    Opaque,
    Alpha,
    /// Additive blending (`SrcAlpha` source, `One` destination); also treated
    /// as transparent for sorting, depth writes, shadows, prepass and velocity.
    Additive,
}

impl CustomShaderBlend {
    /// Whether the mode blends with the destination and therefore behaves as a
    /// transparent draw (no depth write, no shadow/prepass caster, no velocity).
    pub const fn is_transparent(self) -> bool {
        !matches!(self, Self::Opaque)
    }

    /// Color-target blend state, or `None` for an opaque draw.
    pub const fn blend_state(self) -> Option<wgpu::BlendState> {
        match self {
            Self::Opaque => None,
            Self::Alpha => Some(wgpu::BlendState::ALPHA_BLENDING),
            Self::Additive => Some(wgpu::BlendState {
                color: wgpu::BlendComponent {
                    src_factor: wgpu::BlendFactor::SrcAlpha,
                    dst_factor: wgpu::BlendFactor::One,
                    operation: wgpu::BlendOperation::Add,
                },
                // Alpha is not used by the target; `One + One` keeps it finite.
                alpha: wgpu::BlendComponent {
                    src_factor: wgpu::BlendFactor::One,
                    dst_factor: wgpu::BlendFactor::One,
                    operation: wgpu::BlendOperation::Add,
                },
            }),
        }
    }
}

/// Optional motion-vector policy for a custom skinned shader.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum CustomShaderVelocity {
    /// Custom skinned draws emit no velocity instances because the host
    /// cannot reproduce arbitrary vertex displacement.
    #[default]
    Disabled,
    /// Opt-in promise that `vs_main` uses the standard linear-blend skinning
    /// transform (palette * model); the host then reuses the built-in skinned
    /// velocity pipeline for motion vectors.
    StandardSkinned,
}

/// Validated custom WGSL material ready to be compiled into a model pipeline.
///
/// Stored on [`crate::ModelMaterial`] behind an `Arc` so identical materials can
/// share one spec without cloning source text.
#[derive(Debug, Clone, PartialEq)]
pub struct CustomShaderSpec {
    pub name: String,
    pub wgsl: String,
    pub parameters: [[f32; 4]; MAX_PARAMETERS],
    pub blend: CustomShaderBlend,
    pub cull: CustomShaderCull,
    pub reflection: ShaderMaterialReflection,
    pub abi: ShaderMaterialAbi,
    pub velocity: CustomShaderVelocity,
}

impl CustomShaderSpec {
    /// Validate WGSL and build a runtime spec for the model-scene ABI.
    pub fn new(
        name: impl Into<String>,
        wgsl: impl Into<String>,
        parameters: [[f32; 4]; MAX_PARAMETERS],
        blend: CustomShaderBlend,
        cull: CustomShaderCull,
    ) -> Result<Self, ShaderMaterialValidationError> {
        Self::new_with_abi(
            name,
            wgsl,
            parameters,
            blend,
            cull,
            ShaderMaterialAbi::ModelScene,
        )
    }

    /// Validate WGSL and build a runtime spec for the selected ABI.
    pub fn new_with_abi(
        name: impl Into<String>,
        wgsl: impl Into<String>,
        parameters: [[f32; 4]; MAX_PARAMETERS],
        blend: CustomShaderBlend,
        cull: CustomShaderCull,
        abi: ShaderMaterialAbi,
    ) -> Result<Self, ShaderMaterialValidationError> {
        let name = name.into();
        let wgsl = wgsl.into();
        let reflection = validate_shader_source_for_abi(&wgsl, abi)?;
        if reflection.has_depth_entry && blend.is_transparent() {
            return Err(ShaderMaterialValidationError::DepthEntryIncompatibleWithTransparentBlend);
        }
        Ok(Self {
            name,
            wgsl,
            parameters,
            blend,
            cull,
            reflection,
            abi,
            velocity: CustomShaderVelocity::Disabled,
        })
    }

    /// Opt into host-generated velocity vectors for a custom skinned shader.
    ///
    /// Standard velocity is incompatible with `fs_depth`: the custom depth
    /// prepass and the built-in velocity Equal-depth pass can disagree on real
    /// GPU, producing no motion vectors.
    pub fn with_velocity(self, velocity: CustomShaderVelocity) -> Self {
        self.try_with_velocity(velocity)
            .unwrap_or_else(|error| panic!("invalid custom shader velocity: {error}"))
    }

    /// Fallible version of [`Self::with_velocity`].
    pub fn try_with_velocity(
        mut self,
        velocity: CustomShaderVelocity,
    ) -> Result<Self, ShaderMaterialValidationError> {
        if velocity == CustomShaderVelocity::StandardSkinned && self.reflection.has_depth_entry {
            return Err(ShaderMaterialValidationError::VelocityIncompatibleWithDepthEntry);
        }
        self.velocity = velocity;
        Ok(self)
    }
}

fn collect_depth_bindings(
    module: &Module,
    function: &Function,
    visited: &mut HashSet<Handle<Function>>,
    out: &mut Vec<(u32, u32)>,
) {
    for (_, expression) in function.expressions.iter() {
        if let Expression::GlobalVariable(handle) = *expression {
            if let Some(binding) = &module.global_variables[handle].binding {
                out.push((binding.group, binding.binding));
            }
        }
    }
    collect_depth_block(module, &function.body, visited, out);
}

fn collect_depth_block(
    module: &Module,
    block: &Block,
    visited: &mut HashSet<Handle<Function>>,
    out: &mut Vec<(u32, u32)>,
) {
    for statement in block {
        match statement {
            Statement::Block(body) => collect_depth_block(module, body, visited, out),
            Statement::If { accept, reject, .. } => {
                collect_depth_block(module, accept, visited, out);
                collect_depth_block(module, reject, visited, out);
            }
            Statement::Switch { cases, .. } => {
                for case in cases {
                    collect_depth_block(module, &case.body, visited, out);
                }
            }
            Statement::Loop {
                body, continuing, ..
            } => {
                collect_depth_block(module, body, visited, out);
                collect_depth_block(module, continuing, visited, out);
            }
            Statement::Call {
                function: callee, ..
            } => {
                if visited.insert(*callee) {
                    collect_depth_bindings(module, &module.functions[*callee], visited, out);
                }
            }
            _ => {}
        }
    }
}

/// Parse and validate one custom material WGSL module against the shared ABI.
pub fn validate_shader_source(
    source: &str,
) -> Result<ShaderMaterialReflection, ShaderMaterialValidationError> {
    validate_shader_source_for_abi(source, ShaderMaterialAbi::ModelScene)
}

/// Parse and validate one custom material WGSL module against the selected ABI.
pub fn validate_shader_source_for_abi(
    source: &str,
    abi: ShaderMaterialAbi,
) -> Result<ShaderMaterialReflection, ShaderMaterialValidationError> {
    if source.trim().is_empty() {
        return Err(ShaderMaterialValidationError::Parse(
            "shader source is empty".to_string(),
        ));
    }
    let module = naga::front::wgsl::parse_str(source)
        .map_err(|error| ShaderMaterialValidationError::Parse(error.to_string()))?;
    let mut validator = Validator::new(ValidationFlags::all(), Capabilities::all());
    validator
        .validate(&module)
        .map_err(|error| ShaderMaterialValidationError::Validation(error.to_string()))?;

    let mut has_vertex = false;
    let mut has_fragment = false;
    let mut has_depth = false;
    for entry in &module.entry_points {
        match (entry.name.as_str(), entry.stage) {
            (ENTRY_VERTEX, ShaderStage::Vertex) => has_vertex = true,
            (ENTRY_FRAGMENT, ShaderStage::Fragment) => has_fragment = true,
            (ENTRY_DEPTH, ShaderStage::Fragment) => {
                if entry.function.result.is_some() {
                    return Err(ShaderMaterialValidationError::DepthEntryPointHasOutput);
                }
                let mut used = Vec::new();
                let mut visited = HashSet::new();
                collect_depth_bindings(&module, &entry.function, &mut visited, &mut used);
                used.sort_unstable();
                used.dedup();
                for (group, binding) in used {
                    let allowed = (group == GROUP_FRAME && binding == 0)
                        || (group == GROUP_MATERIAL && binding <= MATERIAL_PARAMS_BINDING);
                    if !allowed {
                        return Err(
                            ShaderMaterialValidationError::DepthEntryPointUnsupportedBinding {
                                group,
                                binding,
                            },
                        );
                    }
                }
                has_depth = true;
            }
            (name, stage) => {
                return Err(ShaderMaterialValidationError::UnexpectedEntryPoint {
                    name: name.to_string(),
                    stage: format!("{stage:?}"),
                });
            }
        }
    }
    if !has_vertex {
        return Err(ShaderMaterialValidationError::MissingEntryPoint(
            ENTRY_VERTEX,
        ));
    }
    if !has_fragment {
        return Err(ShaderMaterialValidationError::MissingEntryPoint(
            ENTRY_FRAGMENT,
        ));
    }

    let mut reflection = ShaderMaterialReflection::default();
    for (_, variable) in module.global_variables.iter() {
        let Some(binding) = &variable.binding else {
            continue;
        };
        let (group, binding_slot) = (binding.group, binding.binding);
        let allowed = match (abi, group) {
            (ShaderMaterialAbi::ModelScene, GROUP_FRAME) => binding_slot <= FRAME_MAX_BINDING,
            // Skinned: frame b0, palette storage b1, shadow depth b2, shadow sampler b3.
            (ShaderMaterialAbi::Skinned, GROUP_FRAME) => binding_slot <= 3,
            (_, GROUP_MATERIAL) => binding_slot <= MATERIAL_PARAMS_BINDING,
            _ => false,
        };
        if !allowed {
            return Err(ShaderMaterialValidationError::UnsupportedBinding {
                group,
                binding: binding_slot,
            });
        }
        let read_only_storage = matches!(
            variable.space,
            AddressSpace::Storage { access } if !access.contains(naga::StorageAccess::STORE)
        );
        let skinned_palette = abi == ShaderMaterialAbi::Skinned
            && group == GROUP_FRAME
            && binding_slot == 1
            && read_only_storage;
        if !matches!(variable.space, AddressSpace::Uniform | AddressSpace::Handle)
            && !skinned_palette
        {
            return Err(ShaderMaterialValidationError::NonReadOnlyResource {
                group,
                binding: binding_slot,
            });
        }
        match (group, binding_slot) {
            (GROUP_FRAME, 0) => reflection.uses_frame = true,
            (GROUP_FRAME, 1) if abi == ShaderMaterialAbi::ModelScene => {
                reflection.uses_shadow = true
            }
            (GROUP_FRAME, 2) if abi == ShaderMaterialAbi::ModelScene => {
                reflection.uses_shadow = true
            }
            (GROUP_FRAME, 1) if abi == ShaderMaterialAbi::Skinned => {} // palette
            (GROUP_FRAME, 2) | (GROUP_FRAME, 3) => reflection.uses_shadow = true,
            (GROUP_FRAME, _) => reflection.uses_shadow = true,
            (GROUP_MATERIAL, MATERIAL_PARAMS_BINDING) => reflection.uses_material_params = true,
            (GROUP_MATERIAL, slot) => reflection.material_bindings.push(slot),
            _ => {}
        }
    }
    reflection.material_bindings.sort_unstable();
    reflection.material_bindings.dedup();
    reflection.has_depth_entry = has_depth;
    debug_assert!(reflection
        .material_bindings
        .iter()
        .all(|slot| *slot <= MATERIAL_TEXTURE_MAX_BINDING));
    Ok(reflection)
}

#[cfg(test)]
mod tests {
    use super::*;

    const VALID: &str = r#"
struct Frame {
    view_proj: mat4x4<f32>,
};
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(0) var base_texture: texture_2d<f32>;
@group(1) @binding(1) var base_sampler: sampler;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;

struct VsIn {
    @location(0) position: vec3<f32>,
    @location(2) uv: vec2<f32>,
};

@vertex
fn vs_main(input: VsIn) -> @builtin(position) vec4<f32> {
    return frame.view_proj * vec4<f32>(input.position, 1.0);
}

@fragment
fn fs_main() -> @location(0) vec4<f32> {
    let sample = textureSample(base_texture, base_sampler, vec2<f32>(0.5, 0.5));
    return sample * material_params[0];
}
"#;

    #[test]
    fn accepts_shader_on_shared_abi_and_reflects_bindings() {
        let reflection = validate_shader_source(VALID).expect("valid shader");
        assert!(reflection.uses_frame);
        assert!(!reflection.uses_shadow);
        assert!(reflection.uses_material_params);
        assert_eq!(reflection.material_bindings, vec![0, 1]);
    }

    #[test]
    fn accepts_optional_depth_entry_and_reflects_it() {
        let source = format!(
            "{VALID}\n@fragment fn fs_depth(@builtin(position) pos: vec4<f32>) {{\n    if (pos.x < 0.0) {{ discard; }}\n}}\n"
        );
        let reflection = validate_shader_source(&source).expect("depth entry allowed");
        assert!(reflection.has_depth_entry);
    }

    #[test]
    fn depth_entry_may_use_material_resources_and_calls() {
        let source = format!(
            r#"{VALID}
fn sample_base(uv: vec2<f32>) -> vec4<f32> {{
    return textureSample(base_texture, base_sampler, uv) * material_params[0];
}}
@fragment fn fs_depth(@builtin(position) pos: vec4<f32>) {{
    if (sample_base(pos.xy).a < 0.5) {{ discard; }}
}}
"#
        );
        let reflection = validate_shader_source(&source).expect("depth entry material use allowed");
        assert!(reflection.has_depth_entry);
    }

    #[test]
    fn rejects_depth_entry_using_palette_or_shadow_bindings() {
        let model_shadow = format!(
            r#"{VALID}
@group(0) @binding(1) var shadow_map: texture_depth_2d_array;
@group(0) @binding(2) var shadow_sampler: sampler_comparison;
fn shadow_cutoff() -> f32 {{
    return textureSampleCompareLevel(shadow_map, shadow_sampler, vec2<f32>(0.5), 0, 0.5);
}}
@fragment fn fs_depth() {{
    if (shadow_cutoff() < 0.0) {{ discard; }}
}}
"#
        );
        assert_eq!(
            validate_shader_source(&model_shadow),
            Err(
                ShaderMaterialValidationError::DepthEntryPointUnsupportedBinding {
                    group: 0,
                    binding: 1
                }
            )
        );
        let skinned_palette = r#"
@group(0) @binding(0) var<uniform> frame: Frame;
@group(0) @binding(1) var<storage, read> palette: array<mat4x4<f32>>;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct Frame { view_proj: mat4x4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, };
@vertex fn vs_main(@location(0) position: vec3<f32>) -> VsOut {
    var out: VsOut;
    out.clip = frame.view_proj * vec4<f32>(position, 1.0);
    return out;
}
@fragment fn fs_main() -> @location(0) vec4<f32> { return material_params[0]; }
@fragment fn fs_depth() {
    if (palette[0][0].x < 0.0) { discard; }
}
"#;
        assert_eq!(
            validate_shader_source_for_abi(skinned_palette, ShaderMaterialAbi::Skinned),
            Err(
                ShaderMaterialValidationError::DepthEntryPointUnsupportedBinding {
                    group: 0,
                    binding: 1
                }
            )
        );
    }

    #[test]
    fn rejects_depth_entry_with_output_or_wrong_stage() {
        let with_output = format!(
            "{VALID}\n@fragment fn fs_depth() -> @builtin(frag_depth) f32 {{ return 0.5; }}\n"
        );
        assert_eq!(
            validate_shader_source(&with_output),
            Err(ShaderMaterialValidationError::DepthEntryPointHasOutput)
        );
        let wrong_stage = format!(
            "{VALID}\n@vertex fn fs_depth() -> @builtin(position) vec4<f32> {{ return vec4<f32>(0.0); }}\n"
        );
        assert!(matches!(
            validate_shader_source(&wrong_stage),
            Err(ShaderMaterialValidationError::UnexpectedEntryPoint { ref name, .. }) if name == ENTRY_DEPTH
        ));
    }

    #[test]
    fn accepts_shadow_bindings_in_group_zero() {
        let source = format!(
            "{VALID}\n@group(0) @binding(1) var shadow_map: texture_depth_2d_array;\n@group(0) @binding(2) var shadow_sampler: sampler_comparison;\n"
        );
        let reflection = validate_shader_source(&source).expect("shadow bindings allowed");
        assert!(reflection.uses_shadow);
    }

    #[test]
    fn rejects_empty_and_syntactically_broken_source() {
        assert!(matches!(
            validate_shader_source("   "),
            Err(ShaderMaterialValidationError::Parse(_))
        ));
        assert!(matches!(
            validate_shader_source("@vertex fn vs_main( -> {"),
            Err(ShaderMaterialValidationError::Parse(_))
        ));
    }

    #[test]
    fn rejects_missing_entry_points_and_extra_entries() {
        let vertex_only = r#"
            @vertex fn vs_main() -> @builtin(position) vec4<f32> { return vec4<f32>(0.0); }
        "#;
        assert_eq!(
            validate_shader_source(vertex_only),
            Err(ShaderMaterialValidationError::MissingEntryPoint(
                ENTRY_FRAGMENT
            ))
        );
        let fragment_only = r#"
            @fragment fn fs_main() -> @location(0) vec4<f32> { return vec4<f32>(1.0); }
        "#;
        assert_eq!(
            validate_shader_source(fragment_only),
            Err(ShaderMaterialValidationError::MissingEntryPoint(
                ENTRY_VERTEX
            ))
        );
        let extra_compute = format!("{VALID}\n@compute @workgroup_size(1) fn extra() {{}}\n");
        assert!(matches!(
            validate_shader_source(&extra_compute),
            Err(ShaderMaterialValidationError::UnexpectedEntryPoint { name, .. }) if name == "extra"
        ));
        let extra_fs = format!(
            "{VALID}\n@fragment fn fs_shadow() -> @location(0) vec4<f32> {{ return vec4<f32>(1.0); }}\n"
        );
        assert!(matches!(
            validate_shader_source(&extra_fs),
            Err(ShaderMaterialValidationError::UnexpectedEntryPoint { .. })
        ));
    }

    #[test]
    fn rejects_bindings_outside_the_material_abi() {
        let group_three = VALID.replace(
            "@group(1) @binding(0) var base_texture",
            "@group(3) @binding(0) var base_texture",
        );
        assert_eq!(
            validate_shader_source(&group_three),
            Err(ShaderMaterialValidationError::UnsupportedBinding {
                group: 3,
                binding: 0
            })
        );
        // Bind an out-of-range slot through the only permitted entry points.
        let source = VALID.replace(
            "@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;",
            "@group(1) @binding(11) var<uniform> material_params: array<vec4<f32>, 4>;",
        );
        assert_eq!(
            validate_shader_source(&source),
            Err(ShaderMaterialValidationError::UnsupportedBinding {
                group: 1,
                binding: 11
            })
        );
    }

    #[test]
    fn rejects_storage_resources_in_abi_slots() {
        let storage = VALID.replace(
            "@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;",
            "@group(1) @binding(10) var<storage, read_write> material_params: array<vec4<f32>, 4>;",
        );
        assert_eq!(
            validate_shader_source(&storage),
            Err(ShaderMaterialValidationError::NonReadOnlyResource {
                group: 1,
                binding: 10
            })
        );
    }

    #[test]
    fn blend_mode_transparency_and_state_match_contract() {
        assert!(!CustomShaderBlend::Opaque.is_transparent());
        assert!(CustomShaderBlend::Alpha.is_transparent());
        assert!(CustomShaderBlend::Additive.is_transparent());
        assert!(CustomShaderBlend::Opaque.blend_state().is_none());
        assert_eq!(
            CustomShaderBlend::Alpha.blend_state(),
            Some(wgpu::BlendState::ALPHA_BLENDING)
        );
        let additive = CustomShaderBlend::Additive
            .blend_state()
            .expect("additive blend state");
        assert_eq!(additive.color.src_factor, wgpu::BlendFactor::SrcAlpha);
        assert_eq!(additive.color.dst_factor, wgpu::BlendFactor::One);
        assert_eq!(additive.color.operation, wgpu::BlendOperation::Add);
        assert_eq!(additive.alpha.src_factor, wgpu::BlendFactor::One);
        assert_eq!(additive.alpha.dst_factor, wgpu::BlendFactor::One);
        assert_eq!(additive.alpha.operation, wgpu::BlendOperation::Add);
    }

    #[test]
    fn standard_velocity_rejects_fs_depth_entry() {
        let source = format!("{VALID}\n@fragment fn fs_depth() {{ }}\n");
        let spec = CustomShaderSpec::new_with_abi(
            "depth-velocity",
            source,
            [[0.0; 4]; MAX_PARAMETERS],
            CustomShaderBlend::Opaque,
            CustomShaderCull::Back,
            ShaderMaterialAbi::Skinned,
        )
        .expect("spec builds");
        assert!(spec.reflection.has_depth_entry);
        let err = spec
            .try_with_velocity(CustomShaderVelocity::StandardSkinned)
            .expect_err("fs_depth + standard velocity must be rejected");
        assert_eq!(
            err,
            ShaderMaterialValidationError::VelocityIncompatibleWithDepthEntry
        );
    }

    #[test]
    fn standard_velocity_accepts_opaque_skinned_without_fs_depth() {
        let spec = CustomShaderSpec::new_with_abi(
            "skinned-velocity",
            VALID,
            [[0.0; 4]; MAX_PARAMETERS],
            CustomShaderBlend::Opaque,
            CustomShaderCull::Back,
            ShaderMaterialAbi::Skinned,
        )
        .expect("spec builds")
        .try_with_velocity(CustomShaderVelocity::StandardSkinned)
        .expect("standard velocity should be accepted");
        assert_eq!(spec.velocity, CustomShaderVelocity::StandardSkinned);
        assert!(!spec.reflection.has_depth_entry);
    }

    #[test]
    fn model_scene_spec_accepts_fs_depth_entry() {
        let source = format!("{VALID}\n@fragment fn fs_depth() {{ }}\n");
        let spec = CustomShaderSpec::new_with_abi(
            "model-depth",
            source,
            [[0.0; 4]; MAX_PARAMETERS],
            CustomShaderBlend::Opaque,
            CustomShaderCull::Back,
            ShaderMaterialAbi::ModelScene,
        )
        .expect("model scene spec with fs_depth should build");
        assert!(spec.reflection.has_depth_entry);
        assert_eq!(spec.abi, ShaderMaterialAbi::ModelScene);
    }

    #[test]
    fn transparent_blend_rejects_fs_depth_entry() {
        let source = format!("{VALID}\n@fragment fn fs_depth() {{ }}\n");
        for (blend, label) in [
            (CustomShaderBlend::Alpha, "alpha"),
            (CustomShaderBlend::Additive, "additive"),
        ] {
            let err = CustomShaderSpec::new_with_abi(
                format!("transparent-depth-{label}"),
                source.clone(),
                [[0.0; 4]; MAX_PARAMETERS],
                blend,
                CustomShaderCull::Back,
                ShaderMaterialAbi::Skinned,
            )
            .expect_err("transparent fs_depth must be rejected");
            assert_eq!(
                err,
                ShaderMaterialValidationError::DepthEntryIncompatibleWithTransparentBlend
            );
        }
    }
}
