//! Tent-композит облачного low-res буфера — порт `cloud-composite.frag`.
//!
//! Источник — sRGB-текстура с линейным цветом и alpha; сэмпл декодируется
//! в линейный цвет, а sRGB-target кодирует его при записи. Поэтому в WGSL
//! нет ручного `linearToSrgb`, который был в GLSL: аппаратное кодирование
//! даёт тот же байт на экране.
//!
//! UV переворачивается по V: в wgpu `v = 0` — верхняя строка текстуры,
//! а NDC `y = +1` — верх кадра.

struct CompositeUniforms {
    low_texel: vec4<f32>,
};

@group(0) @binding(0)
var low_texture: texture_2d<f32>;
@group(0) @binding(1)
var low_sampler: sampler;
@group(0) @binding(2)
var<uniform> composite: CompositeUniforms;

struct CompositeOutput {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) uv: vec2<f32>,
};

@vertex
fn vs_main(@builtin(vertex_index) index: u32) -> CompositeOutput {
    var positions = array<vec2<f32>, 3>(
        vec2<f32>(-1.0, -1.0),
        vec2<f32>(3.0, -1.0),
        vec2<f32>(-1.0, 3.0),
    );
    let position = positions[index];
    var output: CompositeOutput;
    output.clip_position = vec4<f32>(position, 0.0, 1.0);
    output.uv = vec2<f32>(position.x * 0.5 + 0.5, 0.5 - position.y * 0.5);
    return output;
}

@fragment
fn fs_main(input: CompositeOutput) -> @location(0) vec4<f32> {
    // Tent upsample 3×3: центр 0.36, четыре диагонали по 0.16 из 1.0.
    let offset = composite.low_texel.xy * 0.75;
    var sum = textureSample(low_texture, low_sampler, input.uv) * 0.36;
    var weight = 0.36;
    for (var k = 0u; k < 4u; k = k + 1u) {
        let sign = vec2<f32>(
            select(-1.0, 1.0, k == 0u || k == 2u),
            select(-1.0, 1.0, k < 2u),
        );
        sum = sum + textureSample(low_texture, low_sampler, input.uv + offset * sign) * 0.16;
        weight = weight + 0.16;
    }
    return sum / weight;
}
