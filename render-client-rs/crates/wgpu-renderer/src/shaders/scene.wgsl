//! Шейдер сцены: инстансные корабли с плоскими нормалями.
//!
//! Один меш на все корабли; матрица модели приходит четырьмя `vec4`
//! (столбцы), цвет — отдельным атрибутом. Нормали уже в мировом масштабе
//! после матрицы, поэтому без отдельной normal-matrix для baseline.

struct SceneUniforms {
    view_proj: mat4x4<f32>,
    sun_position: vec4<f32>,
};

@group(0) @binding(0)
var<uniform> scene: SceneUniforms;

struct VertexInput {
    @location(0) position: vec3<f32>,
    @location(1) normal: vec3<f32>,
    @location(2) uv: vec2<f32>,
    @location(3) model_0: vec4<f32>,
    @location(4) model_1: vec4<f32>,
    @location(5) model_2: vec4<f32>,
    @location(6) model_3: vec4<f32>,
    @location(7) color: vec4<f32>,
};

struct VertexOutput {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) normal: vec3<f32>,
    @location(1) color: vec4<f32>,
    @location(2) world: vec3<f32>,
};

@vertex
fn vs_main(input: VertexInput) -> VertexOutput {
    let model = mat4x4<f32>(
        input.model_0,
        input.model_1,
        input.model_2,
        input.model_3,
    );
    let world = model * vec4<f32>(input.position, 1.0);
    var output: VertexOutput;
    output.clip_position = scene.view_proj * world;
    output.normal = normalize((model * vec4<f32>(input.normal, 0.0)).xyz);
    output.color = input.color;
    output.world = world.xyz;
    return output;
}

@fragment
fn fs_main(input: VertexOutput) -> @location(0) vec4<f32> {
    // Свет от звезды системы: корабль рядом с планетой освещён с той же
    // стороны, что и она, а не отдельным зашитым направлением.
    let to_sun = scene.sun_position.xyz - input.world;
    var light = normalize(vec3<f32>(0.45, 1.0, 0.3));
    if (length(to_sun) > 1e-3) {
        light = normalize(to_sun);
    }
    let diffuse = max(dot(normalize(input.normal), light), 0.0);
    let shade = 0.34 + 0.66 * diffuse;
    return vec4<f32>(input.color.rgb * shade, input.color.a);
}
