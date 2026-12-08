//! HDR bloom: soft-knee threshold, 4-tap downsample, tent upsample and an
//! additive composite. All targets are linear `Rgba16Float`; the ACES tonemap
//! runs after the composite, so bloom never touches the final sRGB target or
//! the HUD.
//!
//! `fs_main` writes bloom mip 0 from the full-res HDR colour. The next passes
//! read the previous mip and write the next smaller one. The upsample chain
//! runs from the smallest mip back to mip 0 with additive blending, then
//! `fs_composite` adds the largest mip into `hdr-color`.

struct BloomUniforms {
    // x threshold, y soft knee, z intensity, w reserved.
    params: vec4<f32>,
};

@group(0) @binding(0)
var source_texture: texture_2d<f32>;

@group(0) @binding(1)
var source_sampler: sampler;

@group(0) @binding(2)
var<uniform> bloom: BloomUniforms;

struct VertexOutput {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) uv: vec2<f32>,
};

@vertex
fn vs_main(@builtin(vertex_index) vertex_index: u32) -> VertexOutput {
    // Oversized triangle; UVs are flipped on Y because texture space starts
    // at the top-left while NDC starts at the bottom-left.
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

fn soft_threshold(color: vec3<f32>) -> vec3<f32> {
    let threshold = max(bloom.params.x, 0.0);
    let knee = max(bloom.params.y, 0.0) * threshold;
    let brightness = max(color.r, max(color.g, color.b));
    let soft = clamp(brightness - threshold + knee, 0.0, 2.0 * knee);
    let soft_sq = soft * soft;
    let contribution = max(
        soft_sq / max(4.0 * knee + 1e-4, 1e-4),
        brightness - threshold,
    );
    return color * (contribution / max(brightness, 1e-4));
}

@fragment
fn fs_main(input: VertexOutput) -> @location(0) vec4<f32> {
    let color = max(
        textureSample(source_texture, source_sampler, input.uv).rgb,
        vec3<f32>(0.0),
    );
    return vec4<f32>(soft_threshold(color), 1.0);
}

@fragment
fn fs_downsample(input: VertexOutput) -> @location(0) vec4<f32> {
    let texel = 1.0 / vec2<f32>(textureDimensions(source_texture));
    let color = textureSample(
        source_texture,
        source_sampler,
        input.uv + vec2<f32>(-0.5, -0.5) * texel,
    ).rgb
        + textureSample(
            source_texture,
            source_sampler,
            input.uv + vec2<f32>(0.5, -0.5) * texel,
        ).rgb
        + textureSample(
            source_texture,
            source_sampler,
            input.uv + vec2<f32>(-0.5, 0.5) * texel,
        ).rgb
        + textureSample(
            source_texture,
            source_sampler,
            input.uv + vec2<f32>(0.5, 0.5) * texel,
        ).rgb;
    return vec4<f32>(color * 0.25, 1.0);
}

@fragment
fn fs_upsample(input: VertexOutput) -> @location(0) vec4<f32> {
    let texel = 1.0 / vec2<f32>(textureDimensions(source_texture));
    // 3x3 tent: centre 4, edges 2, corners 1 (total 16).
    var color = textureSample(source_texture, source_sampler, input.uv).rgb * 4.0;
    color += textureSample(
        source_texture,
        source_sampler,
        input.uv + vec2<f32>(-1.0, 0.0) * texel,
    ).rgb * 2.0;
    color += textureSample(
        source_texture,
        source_sampler,
        input.uv + vec2<f32>(1.0, 0.0) * texel,
    ).rgb * 2.0;
    color += textureSample(
        source_texture,
        source_sampler,
        input.uv + vec2<f32>(0.0, -1.0) * texel,
    ).rgb * 2.0;
    color += textureSample(
        source_texture,
        source_sampler,
        input.uv + vec2<f32>(0.0, 1.0) * texel,
    ).rgb * 2.0;
    color += textureSample(
        source_texture,
        source_sampler,
        input.uv + vec2<f32>(-1.0, -1.0) * texel,
    ).rgb;
    color += textureSample(
        source_texture,
        source_sampler,
        input.uv + vec2<f32>(1.0, -1.0) * texel,
    ).rgb;
    color += textureSample(
        source_texture,
        source_sampler,
        input.uv + vec2<f32>(-1.0, 1.0) * texel,
    ).rgb;
    color += textureSample(
        source_texture,
        source_sampler,
        input.uv + vec2<f32>(1.0, 1.0) * texel,
    ).rgb;
    return vec4<f32>(color / 16.0, 1.0);
}

@fragment
fn fs_composite(input: VertexOutput) -> @location(0) vec4<f32> {
    let color = max(
        textureSample(source_texture, source_sampler, input.uv).rgb,
        vec3<f32>(0.0),
    );
    // Additive blend into hdr-color; alpha 0 leaves the destination alpha.
    return vec4<f32>(color * max(bloom.params.z, 0.0), 0.0);
}
