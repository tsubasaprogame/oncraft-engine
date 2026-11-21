//! Текстурированная планета: дневная карта и ночные огни городов.

struct SceneUniforms {
    view_proj: mat4x4<f32>,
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
};

@vertex
fn vs_main(input: VertexInput) -> VertexOutput {
    let world = input.center + input.position * input.radius;
    var output: VertexOutput;
    output.clip_position = scene.view_proj * vec4<f32>(world, 1.0);
    output.normal = normalize(input.normal);
    output.uv = input.uv;
    return output;
}

@fragment
fn fs_main(input: VertexOutput) -> @location(0) vec4<f32> {
    let base = textureSample(base_texture, planet_sampler, input.uv);
    let night = textureSample(night_texture, planet_sampler, input.uv).r;
    let normal = normalize(input.normal);
    // То же солнце, что у LWJGL-эталона: lightDirection = (-0.45, -1, -0.3),
    // в шейдере берётся normalize(-lightDirection). Облака используют этот
    // же вектор через `cloud::SUN_DIRECTION`.
    let light = normalize(vec3<f32>(0.45, 1.0, 0.3));
    let sun = dot(normal, light);
    let diffuse = max(sun, 0.0);
    let daylight = 0.08 + 0.92 * diffuse;
    let night_amount = smoothstep(-0.12, 0.18, -sun);
    var color = base.rgb * daylight;
    color += vec3<f32>(1.0, 0.55, 0.2) * night * night_amount * 2.2 * base.a;
    return vec4<f32>(color, 1.0);
}
