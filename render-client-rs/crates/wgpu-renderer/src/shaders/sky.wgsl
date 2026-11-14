//! Слоистое небо: три туманности одним fullscreen-triangle draw call.
//!
//! Смещения и цвета приходят из `SkyUniform`. Каждый слой заворачивается
//! через `fract`, поэтому при движении не появляется шов на границе UV.

struct SkyUniforms {
    focus: vec2<f32>,
    elapsed: f32,
    aspect: f32,
    layer_offsets: array<vec4<f32>, 3>,
    layer_colors: array<vec4<f32>, 3>,
};

@group(0) @binding(0)
var<uniform> sky: SkyUniforms;

struct SkyOutput {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) uv: vec2<f32>,
};

@vertex
fn vs_main(@builtin(vertex_index) index: u32) -> SkyOutput {
    var positions = array<vec2<f32>, 3>(
        vec2<f32>(-1.0, -1.0),
        vec2<f32>(3.0, -1.0),
        vec2<f32>(-1.0, 3.0),
    );
    let position = positions[index];
    var output: SkyOutput;
    output.clip_position = vec4<f32>(position, 0.0, 1.0);
    output.uv = position * 0.5 + vec2<f32>(0.5, 0.5);
    return output;
}

fn nebula(uv: vec2<f32>, center: vec2<f32>, radius: f32) -> f32 {
    let delta = vec2<f32>((uv.x - center.x) * sky.aspect, uv.y - center.y);
    let falloff = 1.0 - clamp(length(delta) / radius, 0.0, 1.0);
    return falloff * falloff;
}

@fragment
fn fs_main(input: SkyOutput) -> @location(0) vec4<f32> {
    var color = sky.layer_colors[0].rgb;
    for (var index = 1u; index < 3u; index = index + 1u) {
        let offset = sky.layer_offsets[index];
        let layer_uv = fract(input.uv + offset.xy);
        let mask = nebula(layer_uv, offset.zw, 0.65);
        color = mix(color, sky.layer_colors[index].rgb, mask * sky.layer_colors[index].a);
    }
    // Лёгкая виньетка: центр кадра чуть светлее краёв, чтобы HUD читался.
    let edge = distance(input.uv, vec2<f32>(0.5, 0.5));
    color = color * (1.0 - 0.35 * smoothstep(0.45, 0.85, edge));
    return vec4<f32>(color, 1.0);
}
