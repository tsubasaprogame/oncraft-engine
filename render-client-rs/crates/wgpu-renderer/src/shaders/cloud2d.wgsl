//! 2D-облака дальнего плана: погодная карта на сфере вместо raymarch.
//!
//! Когда диск планеты на экране меньше ~140 px, объёмный raymarch даёт
//! высокочастотную рябь: один пиксель покрывает много облачных деталей.
//! Тогда рисуется та же погодная карта как альбедо на чуть большей сфере:
//! гладкие облачные поля, широтные полосы газового гиганта и его пятно.
//! Слои смешиваются в переходной зоне (`cloud::cloud_layer_weights`).
//!
//! Погодная карта — equirect-текстура `cloud_weather.wgsl` с мип-цепью:
//! сэмплер сам выбирает размытый уровень, поэтому издалека нет алиасинга.
//! Детализация процедурного шума гаснет вместе с размером диска.

struct SceneUniforms {
    view_proj: mat4x4<f32>,
};

@group(0) @binding(0)
var<uniform> scene: SceneUniforms;

struct Cloud2dBody {
    // xyz — центр планеты в мире, w — радиус.
    center_radius: vec4<f32>,
    // Покрытие, мягкость, прозрачность слоя, сила полос.
    params: vec4<f32>,
    // Время, сила зонального дрейфа, радиус диска на экране, резерв.
    motion: vec4<f32>,
    // Направление на солнце (xyz).
    sun: vec4<f32>,
    // Цвет облаков (rgb) и ambient (w).
    tint: vec4<f32>,
    // Пятно: широта, долгота, угловой размер, сила.
    spot: vec4<f32>,
};

@group(1) @binding(0)
var<uniform> body: Cloud2dBody;
@group(1) @binding(1)
var weather_map: texture_2d<f32>;
@group(1) @binding(2)
var weather_sampler: sampler;

const PI: f32 = 3.141592653589793;
const TAU: f32 = 6.283185307179586;

struct VertexInput {
    @location(0) position: vec3<f32>,
    @location(1) normal: vec3<f32>,
    @location(2) uv: vec2<f32>,
};

struct VertexOutput {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) direction: vec3<f32>,
};

@vertex
fn vs_main(input: VertexInput) -> VertexOutput {
    // Оболочка на 0.6% больше твёрдой поверхности: облака не спорят с
    // планетой за глубину, а на лимбе дают тонкую атмосферную кайму.
    let radius = body.center_radius.w * 1.006;
    let world = body.center_radius.xyz + input.position * radius;
    var output: VertexOutput;
    output.clip_position = scene.view_proj * vec4<f32>(world, 1.0);
    output.direction = input.position;
    return output;
}

fn sat(value: f32) -> f32 {
    return clamp(value, 0.0, 1.0);
}

fn hash13(p_in: vec3<f32>) -> f32 {
    var p = fract(p_in * 0.1031);
    p = p + dot(p, p.yzx + vec3<f32>(33.33));
    return fract((p.x + p.y) * p.z);
}

fn value_noise(p: vec3<f32>) -> f32 {
    let i = floor(p);
    let f = fract(p);
    let u = f * f * (3.0 - 2.0 * f);
    let n000 = hash13(i);
    let n100 = hash13(i + vec3<f32>(1.0, 0.0, 0.0));
    let n010 = hash13(i + vec3<f32>(0.0, 1.0, 0.0));
    let n110 = hash13(i + vec3<f32>(1.0, 1.0, 0.0));
    let n001 = hash13(i + vec3<f32>(0.0, 0.0, 1.0));
    let n101 = hash13(i + vec3<f32>(1.0, 0.0, 1.0));
    let n011 = hash13(i + vec3<f32>(0.0, 1.0, 1.0));
    let n111 = hash13(i + vec3<f32>(1.0, 1.0, 1.0));
    return mix(
        mix(mix(n000, n100, u.x), mix(n010, n110, u.x), u.y),
        mix(mix(n001, n101, u.x), mix(n011, n111, u.x), u.y),
        u.z,
    );
}

fn spot_axis() -> vec3<f32> {
    let latitude = body.spot.x;
    let longitude = body.spot.y;
    return vec3<f32>(
        cos(latitude) * cos(longitude),
        sin(latitude),
        cos(latitude) * sin(longitude),
    );
}

// Сила пятна в направлении: гауссово ядро по углу до центра.
fn spot_factor(direction: vec3<f32>) -> f32 {
    let strength = body.spot.w;
    if (strength <= 0.0) {
        return 0.0;
    }
    let size = max(body.spot.z, 0.02);
    // angle² ≈ 2·(1−cos): без acos, ядро пятна остаётся гладким.
    let angle_sq = max(2.0 * (1.0 - dot(direction, spot_axis())), 0.0);
    return strength * exp(-angle_sq / (size * size));
}

@fragment
fn fs_main(input: VertexOutput) -> @location(0) vec4<f32> {
    let opacity = body.params.z;
    if (opacity <= 0.001) {
        discard;
    }
    let original = normalize(input.direction);
    let latitude = asin(clamp(original.y, -1.0, 1.0));
    let bands = body.params.w;
    let spot = spot_factor(original);

    // Пятно живёт своим вихрем: проворачиваем направление сэмпла вокруг
    // его оси со скоростью, не совпадающей с зональными ветрами.
    var sample_direction = original;
    if (spot > 0.0) {
        let axis = spot_axis();
        let angle = spot * (0.8 + body.motion.x * 0.012);
        let cs = cos(angle);
        let sn = sin(angle);
        let along = dot(axis, sample_direction);
        sample_direction = normalize(
            sample_direction * cs
                + cross(axis, sample_direction) * sn
                + axis * (along * (1.0 - cs)),
        );
    }

    // Зональный дрейф: у каждой широты своя скорость вращения, поэтому
    // полосы перемешиваются линиями.
    let wind = body.motion.y * (0.004 + 0.012 * sin(latitude * 7.0));
    let drift = body.motion.x * wind;

    let uv = vec2<f32>(
        atan2(sample_direction.z, sample_direction.x) / TAU + 0.5 + drift / TAU,
        0.5 - asin(clamp(sample_direction.y, -1.0, 1.0)) / PI,
    );
    let weather = textureSample(weather_map, weather_sampler, uv);
    let band = 0.5 + 0.5 * sin(latitude * 14.0 + weather.y * 2.0);

    // Детализация гаснет с размером диска: маленькая планета не рябит.
    let size = sat(body.motion.z / 120.0);
    let detail_frequency = mix(2.0, 6.5, size);
    let detail = value_noise(original * detail_frequency + vec3<f32>(body.motion.x * 0.01, 0.0, 0.0)) - 0.5;
    let cover_factor = mix(1.0, mix(0.45, 1.25, band), bands);
    let coverage_value = weather.x * cover_factor
        + detail * mix(0.05, 0.16, size)
        + spot * 0.4;
    let cut = 1.0 - body.params.x;
    let soft = max(body.params.y, 0.01);
    let alpha = smoothstep(cut - soft, cut + soft, coverage_value) * opacity;
    if (alpha <= 0.002) {
        discard;
    }

    let sun = normalize(body.sun.xyz);
    let lit = smoothstep(-0.18, 0.32, dot(original, sun));
    var color = body.tint.rgb * (0.16 + 1.05 * lit);
    // Полосы газового гиганта различимы и по тону, а не только по
    // покрытию: светлые и тёмные пояса чередуются.
    if (bands > 0.0) {
        color = color * mix(1.0, mix(0.8, 1.12, band), bands);
    }
    // Пятно теплее полос: красная воронка не смешивается с потоком.
    color = mix(color, color * vec3<f32>(1.0, 0.55, 0.42) * 1.12, spot * 0.9);
    return vec4<f32>(color, alpha);
}
