//! Текст HUD: атлас альфы и цвет вершины.
//!
//! Один draw call на весь оверлей. Текстура `R8Unorm`: важен только канал
//! альфы, цвет приходит с вершинами.

struct OverlayVertexIn {
    @location(0) position: vec2<f32>,
    @location(1) uv: vec2<f32>,
    @location(2) color: vec4<f32>,
};

struct OverlayVertexOut {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) uv: vec2<f32>,
    @location(1) color: vec4<f32>,
};

@vertex
fn vs_main(input: OverlayVertexIn) -> OverlayVertexOut {
    var output: OverlayVertexOut;
    output.clip_position = vec4<f32>(input.position, 0.0, 1.0);
    output.uv = input.uv;
    output.color = input.color;
    return output;
}

@group(0) @binding(0)
var glyph_atlas: texture_2d<f32>;

@group(0) @binding(1)
var glyph_sampler: sampler;

@fragment
fn fs_main(input: OverlayVertexOut) -> @location(0) vec4<f32> {
    let coverage = textureSample(glyph_atlas, glyph_sampler, input.uv).r;
    return vec4<f32>(input.color.rgb, input.color.a * coverage);
}
