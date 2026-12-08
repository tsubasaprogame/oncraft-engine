//! ACES tonemap: fullscreen triangle sampling the linear HDR target.
//!
//! Input is linear radiance from the `Rgba16Float` target. Exposure is applied
//! first, then the Narkowicz ACES filmic fit. The shader returns linear values:
//! the final `Rgba8UnormSrgb` target performs the only sRGB encode on write.
//! Overlay/UI is drawn after this pass and therefore stays un-tonemapped.

struct TonemapUniforms {
    // x — exposure, yzw reserved.
    params: vec4<f32>,
};

@group(0) @binding(0)
var hdr_texture: texture_2d<f32>;

@group(0) @binding(1)
var hdr_sampler: sampler;

@group(0) @binding(2)
var<uniform> tonemap: TonemapUniforms;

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

/// Narkowicz ACES filmic curve. The fit maps `0` to `0` and asymptotically
/// approaches `1`, so HDR values above one are compressed instead of clipped
/// by the UNORM target.
fn aces_filmic(color: vec3<f32>) -> vec3<f32> {
    let a = 2.51;
    let b = 0.03;
    let c = 2.43;
    let d = 0.59;
    let e = 0.14;
    return clamp(
        (color * (a * color + vec3<f32>(b)))
            / (color * (c * color + vec3<f32>(d)) + vec3<f32>(e)),
        vec3<f32>(0.0),
        vec3<f32>(1.0),
    );
}

@fragment
fn fs_main(input: VertexOutput) -> @location(0) vec4<f32> {
    let hdr = max(textureSample(hdr_texture, hdr_sampler, input.uv).rgb, vec3<f32>(0.0));
    let exposed = hdr * max(tonemap.params.x, 0.0);
    // Linear output; the sRGB target encodes it exactly once.
    return vec4<f32>(aces_filmic(exposed), 1.0);
}
