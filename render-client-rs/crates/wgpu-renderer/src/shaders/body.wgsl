//! Тела сцены: планета, луна и станция как освещённые сферы.
//!
//! Один меш единичной сферы; инстанс задаёт центр, радиус и цвет.
//! Форму диска больше не режем в fragment shader — глубина и параллакс
//! дают объём, как в LWJGL-эталоне.

struct SceneUniforms {
    view_proj: mat4x4<f32>,
};

@group(0) @binding(0)
var<uniform> scene: SceneUniforms;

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
    @location(1) color: vec4<f32>,
};

@vertex
fn vs_main(input: VertexInput) -> VertexOutput {
    let world = input.center + input.position * input.radius;
    var output: VertexOutput;
    output.clip_position = scene.view_proj * vec4<f32>(world, 1.0);
    output.normal = input.normal;
    output.color = input.color;
    return output;
}

@fragment
fn fs_main(input: VertexOutput) -> @location(0) vec4<f32> {
    let normal = normalize(input.normal);
    let light = normalize(vec3<f32>(0.35, 0.85, 0.45));
    let diffuse = max(dot(normal, light), 0.0);
    // Мягкий терминатор и подсветка края: сфера не выглядит плоским кругом.
    let shade = 0.18 + 0.82 * diffuse;
    let rim = pow(1.0 - abs(normal.z), 2.0) * 0.16;
    return vec4<f32>(input.color.rgb * shade + rim, input.color.a);
}
