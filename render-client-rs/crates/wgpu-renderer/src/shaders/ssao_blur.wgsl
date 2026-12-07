//! SSAO post passes: separable 5-tap blur and the multiply composite.
//!
//! `fs_main` is run twice (horizontal, then vertical) into half-res R8Unorm
//! targets. `fs_composite` samples the blurred AO at full-res pixel centres and
//! multiplies it into the HDR colour through a `dst * src` blend, so the HDR
//! target is never sampled and written in the same pass.

struct BlurUniforms {
    // Blur: direction in xy. Composite: full-resolution size in xy.
    params: vec4<f32>,
};

@group(0) @binding(0)
var ao_texture: texture_2d<f32>;

@group(0) @binding(1)
var ao_sampler: sampler;

@group(0) @binding(2)
var<uniform> blur: BlurUniforms;

struct VertexOutput {
    @builtin(position) clip_position: vec4<f32>,
};

@vertex
fn vs_main(@builtin(vertex_index) vertex_index: u32) -> VertexOutput {
    var positions = array<vec2<f32>, 3>(
        vec2<f32>(-1.0, -1.0),
        vec2<f32>(3.0, -1.0),
        vec2<f32>(-1.0, 3.0),
    );
    var output: VertexOutput;
    output.clip_position = vec4<f32>(positions[vertex_index], 0.0, 1.0);
    return output;
}

fn load_ao(coord: vec2<i32>, size: vec2<i32>) -> f32 {
    let clamped = clamp(coord, vec2<i32>(0), size - vec2<i32>(1));
    return textureLoad(ao_texture, clamped, 0).r;
}

@fragment
fn fs_main(input: VertexOutput) -> @location(0) vec4<f32> {
    let size = vec2<i32>(textureDimensions(ao_texture));
    let center = vec2<i32>(input.clip_position.xy);
    let direction = vec2<i32>(blur.params.xy);
    let weights = array<f32, 5>(0.227027, 0.194595, 0.121622, 0.054054, 0.016216);
    var sum = load_ao(center, size) * weights[0];
    for (var i = 1; i < 5; i = i + 1) {
        let offset = direction * i;
        sum = sum
            + (load_ao(center + offset, size) + load_ao(center - offset, size)) * weights[i];
    }
    return vec4<f32>(sum, sum, sum, 1.0);
}

@fragment
fn fs_composite(input: VertexOutput) -> @location(0) vec4<f32> {
    let uv = input.clip_position.xy / max(blur.params.xy, vec2<f32>(1.0));
    let ao = clamp(textureSampleLevel(ao_texture, ao_sampler, uv, 0.0).r, 0.0, 1.0);
    return vec4<f32>(ao, ao, ao, 1.0);
}
