//! Per-object motion vectors for GPU-skinned draws.
//!
//! This entry point is drawn into the same `velocity` target and render pass as
//! `velocity.wgsl` (PBR), with `depth_compare = Equal` and no depth writes. It
//! recomputes both the current and the previous skinned vertex position:
//!
//! ```text
//! current_local  = skin(current_palette,  position)
//! previous_local = skin(previous_palette, position)
//! current_clip   = current_view_proj  * (current_model  * current_local)
//! previous_clip  = previous_view_proj * (previous_model * previous_local)
//! velocity       = uv(previous_clip) - uv(current_clip)
//! ```
//!
//! Both view-projections are the jittered camera-relative matrices TAA uses,
//! and both models are in that same camera-relative render space. The two
//! palettes therefore carry only pose motion; camera translation, jitter and
//! floating-origin handling stay in the matrices, matching the PBR velocity
//! convention exactly.
//!
//! Alpha masking uses the same shared material group as the colour and depth
//! pipelines: the base-colour texture is sampled once in uniform control flow
//! and tested against the packed mask cutoff. Blend draws are excluded on the
//! CPU and therefore never reach this pipeline.
//!
//! A first appearance or missing id is uploaded with `previous_* == current_*`
//! by the CPU, so its object velocity is a valid zero. A clip position behind
//! either camera, a non-finite value or an alpha-tested fragment writes
//! `(0, 0, 0, 0)` and TAA falls back to camera-only reprojection.

struct VelocityFrame {
    current_view_proj: mat4x4<f32>,
    previous_view_proj: mat4x4<f32>,
};

@group(0) @binding(0)
var<uniform> frame: VelocityFrame;

// Current and previous palettes are ranges in the same storage buffer. Each
// velocity instance carries their absolute starting offsets.
@group(0) @binding(1)
var<storage, read> current_palette: array<mat4x4<f32>>;

@group(0) @binding(2)
var<storage, read> previous_palette: array<mat4x4<f32>>;

@group(1) @binding(0)
var base_texture: texture_2d<f32>;

@group(1) @binding(1)
var base_sampler: sampler;

struct MaterialUniforms {
    base_color: vec4<f32>,
    emissive_flags: vec4<f32>,
    params: vec4<f32>,
    texture_flags: vec4<f32>,
    material_params: vec4<f32>,
};

@group(1) @binding(10)
var<uniform> material: MaterialUniforms;

struct VertexInput {
    @location(0) position: vec3<f32>,
    @location(1) normal: vec3<f32>,
    @location(2) uv: vec2<f32>,
    @location(3) joint_indices: vec4<u32>,
    @location(4) weights: vec4<f32>,
    // SkinnedVelocityInstance.
    @location(5) current_model_0: vec4<f32>,
    @location(6) current_model_1: vec4<f32>,
    @location(7) current_model_2: vec4<f32>,
    @location(8) current_model_3: vec4<f32>,
    @location(9) previous_model_0: vec4<f32>,
    @location(10) previous_model_1: vec4<f32>,
    @location(11) previous_model_2: vec4<f32>,
    @location(12) previous_model_3: vec4<f32>,
    // Legacy alpha lanes remain in the 160-byte instance layout; the packed
    // material uniform is authoritative.
    @location(13) alpha: vec4<f32>,
    // x current palette offset, y previous palette offset, z joint count.
    @location(14) skin: vec4<u32>,
};

struct VertexOutput {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) current_clip: vec4<f32>,
    @location(1) previous_clip: vec4<f32>,
    @location(2) uv: vec2<f32>,
};

fn current_skin_matrix(joints: vec4<u32>, weights: vec4<f32>, offset: u32) -> mat4x4<f32> {
    var result = mat4x4<f32>(
        vec4<f32>(0.0),
        vec4<f32>(0.0),
        vec4<f32>(0.0),
        vec4<f32>(0.0),
    );
    for (var i = 0u; i < 4u; i = i + 1u) {
        let weight = weights[i];
        if (weight > 0.0) {
            result = result + current_palette[offset + joints[i]] * weight;
        }
    }
    return result;
}

fn previous_skin_matrix(joints: vec4<u32>, weights: vec4<f32>, offset: u32) -> mat4x4<f32> {
    var result = mat4x4<f32>(
        vec4<f32>(0.0),
        vec4<f32>(0.0),
        vec4<f32>(0.0),
        vec4<f32>(0.0),
    );
    for (var i = 0u; i < 4u; i = i + 1u) {
        let weight = weights[i];
        if (weight > 0.0) {
            result = result + previous_palette[offset + joints[i]] * weight;
        }
    }
    return result;
}

@vertex
fn vs_main(input: VertexInput) -> VertexOutput {
    let current_model = mat4x4<f32>(
        input.current_model_0,
        input.current_model_1,
        input.current_model_2,
        input.current_model_3,
    );
    let previous_model = mat4x4<f32>(
        input.previous_model_0,
        input.previous_model_1,
        input.previous_model_2,
        input.previous_model_3,
    );
    let position = vec4<f32>(input.position, 1.0);
    let current_local = current_skin_matrix(input.joint_indices, input.weights, input.skin.x)
        * position;
    let previous_local = previous_skin_matrix(input.joint_indices, input.weights, input.skin.y)
        * position;
    let current = frame.current_view_proj * (current_model * current_local);
    let previous = frame.previous_view_proj * (previous_model * previous_local);

    var output: VertexOutput;
    output.clip_position = current;
    output.current_clip = current;
    output.previous_clip = previous;
    output.uv = input.uv;
    return output;
}

fn finite(value: f32) -> bool {
    return value == value && abs(value) < 1.0e6;
}

@fragment
fn fs_main(input: VertexOutput) -> @location(0) vec4<f32> {
    // Uniform sampling before any discard, matching the colour/prepass mask.
    let base_sample = textureSample(base_texture, base_sampler, input.uv);
    var base = material.base_color;
    if (material.texture_flags.x > 0.5) {
        base = base * base_sample;
    }
    let alpha_cutoff = material.params.z;
    if (alpha_cutoff > 0.0 && base.a < alpha_cutoff) {
        discard;
    }
    if (input.current_clip.w <= 1.0e-6 || input.previous_clip.w <= 1.0e-6) {
        return vec4<f32>(0.0, 0.0, 0.0, 0.0);
    }
    let current_ndc = input.current_clip.xyz / input.current_clip.w;
    let previous_ndc = input.previous_clip.xyz / input.previous_clip.w;
    let current_uv = vec2<f32>(
        current_ndc.x * 0.5 + 0.5,
        0.5 - current_ndc.y * 0.5,
    );
    let previous_uv = vec2<f32>(
        previous_ndc.x * 0.5 + 0.5,
        0.5 - previous_ndc.y * 0.5,
    );
    let velocity = previous_uv - current_uv;
    if (!finite(velocity.x) || !finite(velocity.y)) {
        return vec4<f32>(0.0, 0.0, 0.0, 0.0);
    }
    return vec4<f32>(velocity, 1.0, 0.0);
}
