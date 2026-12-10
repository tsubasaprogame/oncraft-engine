//! Кольца газового гиганта: плоский аннулус с радиальными полосами.
//!
//! Геометрия — `scene::annulus_mesh`: UV.x задаёт долю радиуса от
//! внутреннего края к внешнему, UV.y — угол. Кольцо полупрозрачное,
//! пишется без глубины, поэтому передняя дуга перекрывает планету, а
//! задняя корректно прячется за ней по depth-тесту.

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
    @location(3) center: vec3<f32>,
    @location(4) radius: f32,
    @location(5) color: vec4<f32>,
};

struct VertexOutput {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) radial: f32,
    @location(1) color: vec4<f32>,
    @location(2) shade: f32,
};

@vertex
fn vs_main(input: VertexInput) -> VertexOutput {
    let world = input.center + input.position * input.radius;
    // Кольцо лежит в плоскости XZ: яркость зависит от высоты солнца над
    // ней. Ночная сторона газового гиганта не обязана светиться так же,
    // как дневная.
    let to_sun = scene.sun_position.xyz - input.center;
    var shade = 1.0;
    if (length(to_sun) > 1e-3) {
        shade = 0.35 + 0.65 * abs(normalize(to_sun).y);
    }
    var output: VertexOutput;
    output.clip_position = scene.view_proj * vec4<f32>(world, 1.0);
    output.radial = input.uv.x;
    output.color = input.color;
    output.shade = shade;
    return output;
}

fn band(value: f32) -> f32 {
    return 0.5 + 0.5 * sin(value);
}

@fragment
fn fs_main(input: VertexOutput) -> @location(0) vec4<f32> {
    let r = clamp(input.radial, 0.0, 1.0);
    // Кромки мягкие: у планеты кольцо истончается, снаружи растворяется.
    let edge = smoothstep(0.0, 0.06, r) * (1.0 - smoothstep(0.92, 1.0, r));
    // Крупные зоны + мелкая рябь; деление Кассини — тёмный разрыв.
    var density = 0.55 + 0.25 * band(r * 34.0) + 0.18 * band(r * 91.0 + 1.7);
    density = density * (1.0 - 0.75 * smoothstep(0.58, 0.60, r) * (1.0 - smoothstep(0.67, 0.69, r)));
    let alpha = edge * density * 0.78;
    if (alpha <= 0.002) {
        discard;
    }
    let tint = input.color.rgb * (0.95 + 0.12 * band(r * 60.0)) * input.shade;
    return vec4<f32>(tint, alpha);
}
