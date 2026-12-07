//! Текстурированная планета: дневная карта и ночные огни городов.
//!
//! Свет — от звезды системы: направление считается от центра тела, поэтому
//! терминатор совпадает с видимым положением солнца, а ночные огни городов
//! включаются на действительно теневой стороне.

struct SceneUniforms {
    view_proj: mat4x4<f32>,
    sun_position: vec4<f32>,
};

@group(0) @binding(0)
var<uniform> scene: SceneUniforms;

@group(1) @binding(0)
var base_texture: texture_2d<f32>;
@group(1) @binding(1)
var night_texture: texture_2d<f32>;
@group(1) @binding(2)
var planet_sampler: sampler;

struct VertexInput {
    @location(0) position: vec3<f32>,
    @location(1) normal: vec3<f32>,
    @location(2) uv: vec2<f32>,
    @location(3) center: vec3<f32>,
    @location(4) radius: f32,
    @location(5) color: vec4<f32>,
};

struct VertexOutput {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) normal: vec3<f32>,
    @location(1) uv: vec2<f32>,
    @location(2) center: vec3<f32>,
};

@vertex
fn vs_main(input: VertexInput) -> VertexOutput {
    let world = input.center + input.position * input.radius;
    var output: VertexOutput;
    output.clip_position = scene.view_proj * vec4<f32>(world, 1.0);
    output.normal = normalize(input.normal);
    output.uv = input.uv;
    output.center = input.center;
    return output;
}

@fragment
fn fs_main(input: VertexOutput) -> @location(0) vec4<f32> {
    let base = textureSample(base_texture, planet_sampler, input.uv);
    let night = textureSample(night_texture, planet_sampler, input.uv).r;
    let normal = normalize(input.normal);
    // Направление на светило — от центра планеты: у каждой планеты свой
    // терминатор. Без звезды в системе `sun_position` уходит далеко вдоль
    // прежнего условного направления, и картинка остаётся знакомой.
    let to_sun = scene.sun_position.xyz - input.center;
    // Планета в точке звезды дала бы normalize(0) = NaN: держим fallback.
    var light = normalize(vec3<f32>(0.45, 1.0, 0.3));
    if (length(to_sun) > 1e-3) {
        light = normalize(to_sun);
    }
    let sun = dot(normal, light);
    let diffuse = max(sun, 0.0);
    let daylight = 0.08 + 0.92 * diffuse;
    let night_amount = smoothstep(-0.12, 0.18, -sun);
    var color = base.rgb * daylight;
    color += vec3<f32>(1.0, 0.55, 0.2) * night * night_amount * 2.2 * base.a;
    return vec4<f32>(color, 1.0);
}
