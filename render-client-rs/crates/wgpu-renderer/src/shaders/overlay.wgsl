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
    // The atlas stores a signed distance field, not coverage: 0.5 is the glyph
    // edge. Thresholding by the screen-space derivative keeps the outline one
    // pixel wide at every size and subpixel position, so letters do not vary in
    // weight or width when the layer is scaled.
    let distance = textureSample(glyph_atlas, glyph_sampler, input.uv).r;
    let width = max(fwidth(distance) * 0.5, 0.0001);
    let coverage = smoothstep(0.5 - width, 0.5 + width, distance);
    return vec4<f32>(input.color.rgb, input.color.a * coverage);
}
