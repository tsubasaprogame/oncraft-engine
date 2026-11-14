//! Тела сцены: диск планеты/луны/станции и кольцо jump point.
//!
//! Один квадрат на инстанс. Форму режет fragment shader по локальным
//! координатам, поэтому отдельные меши и текстуры для baseline не нужны.

struct SceneUniforms {
    view_proj: mat4x4<f32>,
};

@group(0) @binding(0)
var<uniform> scene: SceneUniforms;

struct BodyInstance {
    @location(0) center: vec2<f32>,
    @location(1) radius: f32,
    @location(2) ring: f32,
    @location(3) color: vec4<f32>,
};

struct VertexOutput {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) local: vec2<f32>,
    @location(1) ring: f32,
    @location(2) color: vec4<f32>,
};

@vertex
fn vs_main(@builtin(vertex_index) index: u32, body: BodyInstance) -> VertexOutput {
    var corners = array<vec2<f32>, 6>(
        vec2<f32>(-1.0, -1.0),
        vec2<f32>(1.0, -1.0),
        vec2<f32>(-1.0, 1.0),
        vec2<f32>(-1.0, 1.0),
        vec2<f32>(1.0, -1.0),
        vec2<f32>(1.0, 1.0),
    );
    let corner = corners[index];
    let world = body.center + corner * body.radius;
    var output: VertexOutput;
    // Тела дальше кораблей: корабль в z=0 всегда перекрывает планету.
    output.clip_position = scene.view_proj * vec4<f32>(world, 0.5, 1.0);
    output.local = corner;
    output.ring = body.ring;
    output.color = body.color;
    return output;
}

@fragment
fn fs_main(input: VertexOutput) -> @location(0) vec4<f32> {
    let d = length(input.local);
    var alpha: f32;
    var shade: f32;
    if (input.ring > 0.5) {
        let band = smoothstep(0.78, 0.86, d) * (1.0 - smoothstep(0.96, 1.0, d));
        alpha = band * input.color.a;
        shade = 1.0;
    } else {
        alpha = (1.0 - smoothstep(0.94, 1.0, d)) * input.color.a;
        // Мягкий объём: центр светлее края, край подсвечен.
        shade = 0.78 + 0.22 * clamp(1.0 - d, 0.0, 1.0);
        shade = shade + smoothstep(0.78, 0.98, d) * 0.18;
    }
    if (alpha <= 0.01) {
        discard;
    }
    return vec4<f32>(input.color.rgb * shade, alpha);
}
