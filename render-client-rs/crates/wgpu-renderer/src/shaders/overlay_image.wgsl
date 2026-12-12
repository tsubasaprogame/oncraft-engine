// Textured UI-document image quads. Positions are already clip-space, exactly
// like `overlay.wgsl`; the glyph atlas uses R8 coverage, while this path samples
// an RGBA8 sRGB texture and multiplies the vertex colour.

struct ImageVertexIn {
    @location(0) position: vec2<f32>,
    @location(1) uv: vec2<f32>,
    @location(2) color: vec4<f32>,
};

struct ImageVertexOut {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) uv: vec2<f32>,
    @location(1) color: vec4<f32>,
};

@vertex
fn vs_main(input: ImageVertexIn) -> ImageVertexOut {
    var output: ImageVertexOut;
    output.clip_position = vec4<f32>(input.position, 0.0, 1.0);
    output.uv = input.uv;
    output.color = input.color;
    return output;
}

@group(0) @binding(0)
var image_texture: texture_2d<f32>;

@group(0) @binding(1)
var image_sampler: sampler;

@fragment
fn fs_main(input: ImageVertexOut) -> @location(0) vec4<f32> {
    let sampled = textureSample(image_texture, image_sampler, input.uv);
    return sampled * input.color;
}
