//! Городской фон станционного экрана: один квад с текстурой.

struct VertexIn {
    @location(0) position: vec2<f32>,
    @location(1) uv: vec2<f32>,
};

struct VertexOut {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) uv: vec2<f32>,
};

@vertex
fn vs_main(input: VertexIn) -> VertexOut {
    var output: VertexOut;
    output.clip_position = vec4<f32>(input.position, 1.0, 1.0);
    output.uv = input.uv;
    return output;
}

@group(0) @binding(0)
var city_texture: texture_2d<f32>;

@group(0) @binding(1)
var city_sampler: sampler;

@fragment
fn fs_main(input: VertexOut) -> @location(0) vec4<f32> {
    return textureSample(city_texture, city_sampler, input.uv);
}
