//! Depth-only alpha-tested caster for imported static/dynamic model-scene
//! draws in the shared CSM.
//!
//! The vertex stage applies the per-draw model matrix and the same
//! `scene_translation` the colour shader uses (the camera-relative `-eye`
//! offset for custom frames) before projecting with the cascade light matrix.
//! Group 0 binding 0 is the per-cascade uniform owned by
//! `ModelSceneRenderer`; group 1 is the same material bind group as
//! `model_scene.wgsl`, but only the base texture and sampler are read.
//!
//! Fragments below the mask cutoff and back faces of single-sided non-foliage
//! materials are discarded. Blend draws are excluded on the CPU.

struct ShadowFrame {
    view_proj: mat4x4<f32>,
    scene_translation: vec4<f32>,
};

@group(0) @binding(0)
var<uniform> shadow: ShadowFrame;

@group(1) @binding(0)
var base_texture: texture_2d<f32>;

@group(1) @binding(1)
var base_sampler: sampler;

struct VertexInput {
    @location(0) position: vec3<f32>,
    @location(2) uv: vec2<f32>,
    @location(4) model_0: vec4<f32>,
    @location(5) model_1: vec4<f32>,
    @location(6) model_2: vec4<f32>,
    @location(7) model_3: vec4<f32>,
    @location(11) base_color: vec4<f32>,
    // x metallic, y roughness, z alpha cutoff, w `1.0` for blend.
    @location(13) params: vec4<f32>,
    // x base texture present, y normal, z metallic-roughness, w occlusion.
    @location(14) texture_flags: vec4<f32>,
    // x normal scale, y occlusion strength, z double-sided || foliage,
    // w foliage.
    @location(15) material_params: vec4<f32>,
};

struct VertexOutput {
    @builtin(position) clip: vec4<f32>,
    @location(0) uv: vec2<f32>,
    @location(1) @interpolate(flat) base_color: vec4<f32>,
    @location(2) @interpolate(flat) params: vec4<f32>,
    @location(3) @interpolate(flat) texture_flags: vec4<f32>,
    @location(4) @interpolate(flat) material_params: vec4<f32>,
};

@vertex
fn vs_main(input: VertexInput) -> VertexOutput {
    let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3);
    let world = model * vec4<f32>(input.position, 1.0);
    let translated = vec4<f32>(
        world.xyz + shadow.scene_translation.xyz,
        world.w,
    );
    var out: VertexOutput;
    out.clip = shadow.view_proj * translated;
    out.uv = input.uv;
    out.base_color = input.base_color;
    out.params = input.params;
    out.texture_flags = input.texture_flags;
    out.material_params = input.material_params;
    return out;
}

@fragment
fn fs_main(
    input: VertexOutput,
    @builtin(front_facing) front_facing: bool,
) {
    // Sample the base texture before any discard or branch so implicit LOD
    // selection stays in uniform control flow.
    let base_sample = textureSample(base_texture, base_sampler, input.uv);
    let double_sided = input.material_params.z > 0.5 || input.material_params.w > 0.5;
    if (!double_sided && !front_facing) {
        discard;
    }
    var base = input.base_color;
    if (input.texture_flags.x > 0.5) {
        base = base * base_sample;
    }
    let alpha_cutoff = input.params.z;
    if (alpha_cutoff > 0.0 && base.a < alpha_cutoff) {
        discard;
    }
}
