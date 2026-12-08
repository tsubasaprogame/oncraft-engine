//! FXAA on the final LDR/tonemapped image.
//!
//! Variant: the compact FXAA 3.11-style quality preset.
//!
//! 1. Sample the 5-tap luma cross and bail out when the local contrast is below
//!    an absolute/relative threshold. Flat regions are copied unchanged.
//! 2. Sample the four diagonal neighbours for the luma gradient that estimates
//!    the edge direction.
//! 3. Resolve along that direction with the standard `rgbA` (two inner taps)
//!    / `rgbB` (two outer taps) pair and keep `rgbB` only when it stays inside
//!    the local luma range, otherwise use the tighter `rgbA`.
//!
//! The sRGB sampler decodes to linear, so the perceptual luma used for edge
//! detection is `dot(pow(rgb, 1/2.2), luma_weights)`. Blending stays linear and
//! the sRGB frame target performs the only encode on write. `textureSampleLevel`
//! is used because the pass has a non-uniform early-out and does not need
//! derivatives for a one-mip LDR image.

struct FxaaUniforms {
    // x = 1/width, y = 1/height, zw reserved.
    texel: vec4<f32>,
};

@group(0) @binding(0)
var ldr_texture: texture_2d<f32>;

@group(0) @binding(1)
var ldr_sampler: sampler;

@group(0) @binding(2)
var<uniform> fxaa: FxaaUniforms;

struct VertexOutput {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) uv: vec2<f32>,
};

@vertex
fn vs_main(@builtin(vertex_index) vertex_index: u32) -> VertexOutput {
    // Oversized triangle covering the viewport. UVs are flipped on Y because
    // texture space starts at the top-left while NDC starts at the bottom-left.
    var positions = array<vec2<f32>, 3>(
        vec2<f32>(-1.0, -1.0),
        vec2<f32>(3.0, -1.0),
        vec2<f32>(-1.0, 3.0),
    );
    var uvs = array<vec2<f32>, 3>(
        vec2<f32>(0.0, 1.0),
        vec2<f32>(2.0, 1.0),
        vec2<f32>(0.0, -1.0),
    );
    var output: VertexOutput;
    output.clip_position = vec4<f32>(positions[vertex_index], 0.0, 1.0);
    output.uv = uvs[vertex_index];
    return output;
}

const FXAA_EDGE_THRESHOLD: f32 = 0.125;
const FXAA_EDGE_THRESHOLD_MIN: f32 = 0.03125;
const FXAA_SPAN_MAX: f32 = 8.0;
const FXAA_REDUCE_MUL: f32 = 0.125;
const FXAA_REDUCE_MIN: f32 = 0.0078125;

fn sample_ldr(uv: vec2<f32>) -> vec3<f32> {
    return max(textureSampleLevel(ldr_texture, ldr_sampler, uv, 0.0).rgb, vec3<f32>(0.0));
}

fn perceptual_luma(color: vec3<f32>) -> f32 {
    let display = pow(max(color, vec3<f32>(0.0)), vec3<f32>(1.0 / 2.2));
    return dot(display, vec3<f32>(0.299, 0.587, 0.114));
}

@fragment
fn fs_main(input: VertexOutput) -> @location(0) vec4<f32> {
    let texel = fxaa.texel.xy;
    let uv = input.uv;

    let rgb_m = sample_ldr(uv);
    let luma_m = perceptual_luma(rgb_m);

    let rgb_n = sample_ldr(uv + vec2<f32>(0.0, -texel.y));
    let rgb_s = sample_ldr(uv + vec2<f32>(0.0, texel.y));
    let rgb_e = sample_ldr(uv + vec2<f32>(texel.x, 0.0));
    let rgb_w = sample_ldr(uv + vec2<f32>(-texel.x, 0.0));
    let luma_n = perceptual_luma(rgb_n);
    let luma_s = perceptual_luma(rgb_s);
    let luma_e = perceptual_luma(rgb_e);
    let luma_w = perceptual_luma(rgb_w);

    let luma_min = min(luma_m, min(min(luma_n, luma_s), min(luma_e, luma_w)));
    let luma_max = max(luma_m, max(max(luma_n, luma_s), max(luma_e, luma_w)));
    let luma_range = luma_max - luma_min;

    // Flat area: copy the centre texel exactly.
    if (luma_range < max(FXAA_EDGE_THRESHOLD_MIN, luma_max * FXAA_EDGE_THRESHOLD)) {
        return vec4<f32>(rgb_m, 1.0);
    }

    let rgb_nw = sample_ldr(uv + vec2<f32>(-texel.x, -texel.y));
    let rgb_ne = sample_ldr(uv + vec2<f32>(texel.x, -texel.y));
    let rgb_sw = sample_ldr(uv + vec2<f32>(-texel.x, texel.y));
    let rgb_se = sample_ldr(uv + vec2<f32>(texel.x, texel.y));
    let luma_nw = perceptual_luma(rgb_nw);
    let luma_ne = perceptual_luma(rgb_ne);
    let luma_sw = perceptual_luma(rgb_sw);
    let luma_se = perceptual_luma(rgb_se);

    // Luma gradient of the 3x3 neighbourhood. The dominant component points
    // across the edge, so the resolve span follows the edge.
    var dir = vec2<f32>(
        -((luma_nw + luma_ne) - (luma_sw + luma_se)),
        (luma_nw + luma_sw) - (luma_ne + luma_se),
    );
    let dir_reduce = max(
        (luma_nw + luma_ne + luma_sw + luma_se) * (0.25 * FXAA_REDUCE_MUL),
        FXAA_REDUCE_MIN,
    );
    let rcp_dir_min = 1.0 / (min(abs(dir.x), abs(dir.y)) + dir_reduce);
    dir = clamp(dir * rcp_dir_min, vec2<f32>(-FXAA_SPAN_MAX), vec2<f32>(FXAA_SPAN_MAX)) * texel;

    let rgb_a = 0.5 * (
        sample_ldr(uv + dir * (1.0 / 3.0 - 0.5))
            + sample_ldr(uv + dir * (2.0 / 3.0 - 0.5))
    );
    let rgb_b = rgb_a * 0.5 + 0.25 * (
        sample_ldr(uv - dir * 0.5) + sample_ldr(uv + dir * 0.5)
    );

    // Keep the wider blend only when it stays inside the local luma range.
    let luma_b = perceptual_luma(rgb_b);
    if (luma_b < luma_min || luma_b > luma_max) {
        return vec4<f32>(rgb_a, 1.0);
    }
    return vec4<f32>(rgb_b, 1.0);
}
