//! Depth-only alpha-tested skinned caster for the shared CSM.
//!
//! The vertex stage performs the same linear blend skinning as `skinning.wgsl`
//! but uses the per-cascade light view-projection instead of the camera matrix.
//! Group 0 binding 0 is the cascade uniform supplied by
//! `ShadowRenderer::encode_caster_passes`; group 1 binding 1 is the skinned
//! palette storage; group 2 is the shared full-PBR material (five texture /
//! sampler pairs plus the dynamic `PackedModelMaterial` uniform at binding 10).
//!
//! Fragments below the material's mask cutoff and back faces of single-sided
//! materials are discarded, so alpha-tested and double-sided silhouettes cast
//! their true shape. Blend draws are excluded on the CPU.

struct ShadowUniforms {
    view_proj: mat4x4<f32>,
};

@group(0) @binding(0)
var<uniform> shadow: ShadowUniforms;

@group(1) @binding(1)
var<storage, read> bone_palette: array<mat4x4<f32>>;

@group(2) @binding(0)
var base_texture: texture_2d<f32>;

@group(2) @binding(1)
var base_sampler: sampler;

struct MaterialUniforms {
    base_color: vec4<f32>,
    emissive_flags: vec4<f32>,
    params: vec4<f32>,
    texture_flags: vec4<f32>,
    material_params: vec4<f32>,
};

@group(2) @binding(10)
var<uniform> material: MaterialUniforms;

struct VertexInput {
    @location(0) position: vec3<f32>,
    @location(1) normal: vec3<f32>,
    @location(2) uv: vec2<f32>,
    @location(3) joint_indices: vec4<u32>,
    @location(4) weights: vec4<f32>,
    @location(5) model_0: vec4<f32>,
    @location(6) model_1: vec4<f32>,
    @location(7) model_2: vec4<f32>,
    @location(8) model_3: vec4<f32>,
    @location(9) normal_0: vec4<f32>,
    @location(10) normal_1: vec4<f32>,
    @location(11) normal_2: vec4<f32>,
    @location(12) base_color: vec4<f32>,
    @location(13) emissive: vec4<f32>,
    @location(14) params: vec4<f32>,
    // x palette offset, y joint count, z/w reserved.
    @location(15) skin: vec4<u32>,
};

struct VertexOutput {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) uv: vec2<f32>,
};

fn skin_matrix(joints: vec4<u32>, weights: vec4<f32>, offset: u32) -> mat4x4<f32> {
    var result = mat4x4<f32>(
        vec4<f32>(0.0),
        vec4<f32>(0.0),
        vec4<f32>(0.0),
        vec4<f32>(0.0),
    );
    for (var i = 0u; i < 4u; i = i + 1u) {
        let weight = weights[i];
        if (weight > 0.0) {
            result = result + bone_palette[offset + joints[i]] * weight;
        }
    }
    return result;
}

@vertex
fn vs_main(input: VertexInput) -> VertexOutput {
    let model = mat4x4<f32>(
        input.model_0,
        input.model_1,
        input.model_2,
        input.model_3,
    );
    let skin = skin_matrix(input.joint_indices, input.weights, input.skin.x);
    let local = skin * vec4<f32>(input.position, 1.0);
    let world = model * local;

    var output: VertexOutput;
    output.clip_position = shadow.view_proj * world;
    output.uv = input.uv;
    return output;
}

@fragment
fn fs_main(
    input: VertexOutput,
    @builtin(front_facing) front_facing: bool,
) {
    // Sample the base texture unconditionally before any discard or branch so
    // implicit LOD selection stays in uniform control flow.
    let base_sample = textureSample(base_texture, base_sampler, input.uv);
    let double_sided = material.material_params.z > 0.5 || material.material_params.w > 0.5;
    if (!double_sided && !front_facing) {
        discard;
    }
    var base = material.base_color;
    if (material.texture_flags.x > 0.5) {
        base = base * base_sample;
    }
    let alpha_cutoff = material.params.z;
    if (alpha_cutoff > 0.0 && base.a < alpha_cutoff) {
        discard;
    }
}
