//! Орбиты тел: тонкие круги в плоскости XZ.
//!
//! Геометрия — `scene::circle_line_mesh` (line-list единичной окружности),
//! инстанс задаёт центр, радиус орбиты и цвет с прозрачностью. Круг планеты
//! центрируется на звезде, круг луны — на её планете; глубина только
//! читается, чтобы линия корректно пряталась за телами.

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
    @location(0) color: vec4<f32>,
};

@vertex
fn vs_main(input: VertexInput) -> VertexOutput {
    let world = input.center + input.position * input.radius;
    var output: VertexOutput;
    output.clip_position = scene.view_proj * vec4<f32>(world, 1.0);
    output.color = input.color;
    return output;
}

@fragment
fn fs_main(input: VertexOutput) -> @location(0) vec4<f32> {
    return input.color;
}
