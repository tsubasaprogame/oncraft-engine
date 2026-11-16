//! Звезда системы: эмиссивное ядро с лимбовым потемнением и аддитивный
//! ореол.
//!
//! Ядро рисуется непрозрачной сферой с записью глубины, ореол — чуть
//! большей сферой (`vs_glow`, радиус ×1.9) с аддитивным смешиванием и без
//! записи глубины. Камера нужна шейдеру для лимбового потемнения: центр
//! диска ярче края.

struct SceneUniforms {
    view_proj: mat4x4<f32>,
};

@group(0) @binding(0)
var<uniform> scene: SceneUniforms;

struct StarUniforms {
    camera: vec4<f32>,
};

@group(1) @binding(0)
var<uniform> star: StarUniforms;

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
    @location(0) world: vec3<f32>,
    @location(1) normal: vec3<f32>,
    @location(2) color: vec4<f32>,
};

fn place(input: VertexInput, scale: f32) -> vec4<f32> {
    return scene.view_proj
        * vec4<f32>(input.center + input.position * input.radius * scale, 1.0);
}

@vertex
fn vs_main(input: VertexInput) -> VertexOutput {
    var output: VertexOutput;
    output.clip_position = place(input, 1.0);
    output.world = input.center + input.position * input.radius;
    output.normal = input.position;
    output.color = input.color;
    return output;
}

@vertex
fn vs_glow(input: VertexInput) -> VertexOutput {
    var output: VertexOutput;
    output.clip_position = place(input, 2.4);
    output.world = input.center + input.position * input.radius * 2.4;
    output.normal = input.position;
    output.color = input.color;
    return output;
}

fn view_amount(input: VertexOutput) -> f32 {
    let view_direction = normalize(star.camera.xyz - input.world);
    return clamp(dot(normalize(input.normal), view_direction), 0.0, 1.0);
}

@fragment
fn fs_main(input: VertexOutput) -> @location(0) vec4<f32> {
    let mu = view_amount(input);
    // Лимбовое потемнение фотосферы: край теплее и чуть темнее центра,
    // но без провала в тёмное кольцо между ядром и ореолом.
    let intensity = mix(0.88, 1.2, pow(mu, 0.5));
    return vec4<f32>(input.color.rgb * intensity, 1.0);
}

@fragment
fn fs_glow(input: VertexOutput) -> @location(0) vec4<f32> {
    let mu = view_amount(input);
    // Толщина ореола вдоль луча максимальна у центра сферы и нулевая на её
    // силуэте: получается мягкое свечение вокруг ядра, а не отдельное кольцо.
    let alpha = pow(mu, 2.2) * 0.5;
    let warm = mix(input.color.rgb, vec3<f32>(1.0, 0.72, 0.38), 0.45);
    return vec4<f32>(warm * alpha, alpha);
}
