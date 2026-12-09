//! Per-object motion vectors for PBR instances.
//!
//! The pass is drawn after the PBR colour pass with `depth_compare = Equal`,
//! so only visible PBR surfaces write a vector. Both matrices are the exact
//! jittered matrices the colour pass and TAA use. The output is
//! `(prev_uv - cur_uv, valid, 0)` in UV units: TAA samples history at
//! `uv + velocity`, which is the pixel the previous frame actually rendered.
//!
//! A clip position behind either camera, a non-finite value or an
//! alpha-tested fragment writes `(0, 0, 0, 0)` instead. TAA treats a zero
//! validity lane as "no object vector" and falls back to camera-only
//! reprojection, so an invalid vector can never pull history from a random
//! location.

struct VelocityFrame {
    current_view_proj: mat4x4<f32>,
    previous_view_proj: mat4x4<f32>,
};

@group(0) @binding(0)
var<uniform> frame: VelocityFrame;

struct VertexInput {
    @location(0) position: vec3<f32>,
    @location(1) normal: vec3<f32>,
    @location(2) uv: vec2<f32>,
    @location(3) model_0: vec4<f32>,
    @location(4) model_1: vec4<f32>,
    @location(5) model_2: vec4<f32>,
    @location(6) model_3: vec4<f32>,
    @location(7) prev_model_0: vec4<f32>,
    @location(8) prev_model_1: vec4<f32>,
    @location(9) prev_model_2: vec4<f32>,
    @location(10) prev_model_3: vec4<f32>,
    @location(11) base_color: vec4<f32>,
    @location(12) params: vec4<f32>,
};

struct VertexOutput {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) current_clip: vec4<f32>,
    @location(1) previous_clip: vec4<f32>,
    @location(2) base_color: vec4<f32>,
    @location(3) params: vec4<f32>,
};

@vertex
fn vs_main(input: VertexInput) -> VertexOutput {
    let model = mat4x4<f32>(
        input.model_0,
        input.model_1,
        input.model_2,
        input.model_3,
    );
    let previous_model = mat4x4<f32>(
        input.prev_model_0,
        input.prev_model_1,
        input.prev_model_2,
        input.prev_model_3,
    );
    let position = vec4<f32>(input.position, 1.0);
    let current = frame.current_view_proj * (model * position);
    let previous = frame.previous_view_proj * (previous_model * position);

    var output: VertexOutput;
    output.clip_position = current;
    output.current_clip = current;
    output.previous_clip = previous;
    output.base_color = input.base_color;
    output.params = input.params;
    return output;
}

fn finite(value: f32) -> bool {
    return value == value && abs(value) < 1.0e6;
}

@fragment
fn fs_main(input: VertexOutput) -> @location(0) vec4<f32> {
    if (input.params.w > 0.0 && input.base_color.a < input.params.w) {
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
