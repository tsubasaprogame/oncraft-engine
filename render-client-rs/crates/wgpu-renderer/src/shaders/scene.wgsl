//! Шейдер сцены: инстансные корабли.
//!
//! Один треугольник на инстанс; матрица модели приходит четырьмя
//! `vec4`-атрибутами (столбцы), цвет — пятым. Такая раскладка совпадает
//! с `ShipInstance` и проверяется `instance_batch`-тестами.

struct SceneUniforms {
    view_proj: mat4x4<f32>,
};

@group(0) @binding(0)
var<uniform> scene: SceneUniforms;

struct VertexInput {
    @location(0) position: vec2<f32>,
    @location(1) model_0: vec4<f32>,
    @location(2) model_1: vec4<f32>,
    @location(3) model_2: vec4<f32>,
    @location(4) model_3: vec4<f32>,
    @location(5) color: vec4<f32>,
};

struct VertexOutput {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) color: vec4<f32>,
};

@vertex
fn vs_main(input: VertexInput) -> VertexOutput {
    let model = mat4x4<f32>(
        input.model_0,
        input.model_1,
        input.model_2,
        input.model_3,
    );
    let world = model * vec4<f32>(input.position, 0.0, 1.0);
    var output: VertexOutput;
    output.clip_position = scene.view_proj * world;
    output.color = input.color;
    return output;
}

@fragment
fn fs_main(input: VertexOutput) -> @location(0) vec4<f32> {
    return input.color;
}
