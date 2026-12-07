//! Запекание погодной карты облаков — порт `cloud-weather.frag`.
//!
//! Эталон печёт шесть граней cube-map. Здесь поле считается в
//! equirect-текстуре: направление восстанавливается из UV той же формулой,
//! по которой `cloud.wgsl` сэмплирует карту, поэтому шва по долготе нет.
//! Значения (покрытие, тип облаков) пишутся в RGBA8: R = coverage,
//! G = type.

struct WeatherUniforms {
    time: f32,
    width: f32,
    height: f32,
    cloud_scale: f32,
    seed_offset: vec4<f32>,
};

@group(0) @binding(0)
var<storage, read_write> weather_output: array<u32>;
@group(0) @binding(1)
var<uniform> weather: WeatherUniforms;

const PI: f32 = 3.141592653589793;
const TAU: f32 = 6.283185307179586;

fn hash33(p3: vec3<f32>) -> vec3<f32> {
    var p = fract(p3 * vec3<f32>(0.1031, 0.1030, 0.0973));
    p = p + dot(p, p.yxz + vec3<f32>(33.33));
    return fract((p.xxy + p.yxx) * p.zyx) * 2.0 - 1.0;
}

fn gnoise(x: vec3<f32>) -> f32 {
    let i = floor(x);
    let f = fract(x);
    let u = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
    let va = dot(hash33(i), f);
    let vb = dot(hash33(i + vec3<f32>(1.0, 0.0, 0.0)), f - vec3<f32>(1.0, 0.0, 0.0));
    let vc = dot(hash33(i + vec3<f32>(0.0, 1.0, 0.0)), f - vec3<f32>(0.0, 1.0, 0.0));
    let vd = dot(hash33(i + vec3<f32>(1.0, 1.0, 0.0)), f - vec3<f32>(1.0, 1.0, 0.0));
    let ve = dot(hash33(i + vec3<f32>(0.0, 0.0, 1.0)), f - vec3<f32>(0.0, 0.0, 1.0));
    let vf = dot(hash33(i + vec3<f32>(1.0, 0.0, 1.0)), f - vec3<f32>(1.0, 0.0, 1.0));
    let vg = dot(hash33(i + vec3<f32>(0.0, 1.0, 1.0)), f - vec3<f32>(0.0, 1.0, 1.0));
    let vh = dot(hash33(i + vec3<f32>(1.0, 1.0, 1.0)), f - vec3<f32>(1.0, 1.0, 1.0));
    return mix(
        mix(mix(va, vb, u.x), mix(vc, vd, u.x), u.y),
        mix(mix(ve, vf, u.x), mix(vg, vh, u.x), u.y),
        u.z,
    );
}

fn rotate_octaves(p: vec3<f32>) -> vec3<f32> {
    // GLSL mat3(0,0.8,0.6, -0.8,0.36,-0.48, -0.6,-0.48,0.64) — column-major.
    return vec3<f32>(
        0.0 * p.x - 0.8 * p.y - 0.6 * p.z,
        0.8 * p.x + 0.36 * p.y - 0.48 * p.z,
        0.6 * p.x - 0.48 * p.y + 0.64 * p.z,
    ) * 2.03;
}

fn fbm_n(p_in: vec3<f32>, octaves: i32) -> f32 {
    var p = p_in;
    var sum = 0.0;
    var amplitude = 0.5;
    var normalizer = 0.0;
    for (var i = 0; i < 6; i = i + 1) {
        if (i >= octaves) {
            break;
        }
        sum = sum + amplitude * gnoise(p);
        normalizer = normalizer + amplitude;
        amplitude = amplitude * 0.52;
        p = rotate_octaves(p);
    }
    return sum / normalizer;
}

fn weather_field(p: vec3<f32>, t: f32, e: vec3<f32>) -> f32 {
    let q = vec3<f32>(
        fbm_n(p * 0.55 + e * t, 3),
        fbm_n(p * 0.55 + vec3<f32>(5.2, 1.3, 0.0) - e * t, 3),
        fbm_n(p * 0.55 + vec3<f32>(2.8, 7.7, 0.0) + e * (t * 0.7), 3),
    );
    let pw = p + q * 3.2;
    let f = fbm_n(pw + e * (t * 0.3), 6);
    let fb = 1.0 - abs(fbm_n(
        pw * 0.7 + vec3<f32>(19.1, 7.3, 3.9) - e * (t * 0.2),
        5,
    )) * 5.5;
    return 0.47 + f * 1.6 + max(fb, 0.0) * 0.2;
}

fn quantize(value: f32) -> u32 {
    return u32(clamp(value, 0.0, 1.0) * 255.0 + 0.5);
}

@compute @workgroup_size(8, 8, 1)
fn bake(@builtin(global_invocation_id) id: vec3<u32>) {
    let width = u32(weather.width);
    let height = u32(weather.height);
    if (id.x >= width || id.y >= height) {
        return;
    }
    // Пиксельный центр, как gl_FragCoord.xy.
    let u = (f32(id.x) + 0.5) / weather.width;
    let v = (f32(id.y) + 0.5) / weather.height;
    let longitude = (u - 0.5) * TAU;
    let latitude = (0.5 - v) * PI;
    let d = normalize(vec3<f32>(
        cos(latitude) * cos(longitude),
        sin(latitude),
        cos(latitude) * sin(longitude),
    ));
    let p = d * weather.cloud_scale * vec3<f32>(1.0, 1.7, 1.0)
        + weather.seed_offset.xyz * 0.37;
    let value = weather_field(p, weather.time, vec3<f32>(0.0, 0.0, 1.0));
    let lat = asin(clamp(d.y, -1.0, 1.0));
    let coverage = clamp(value + cos(lat * 6.0) * 0.05, 0.0, 1.0);
    let cloud_type = clamp(
        0.45 + gnoise(p * 1.6 + vec3<f32>(31.0)) * 1.3 + (1.0 - abs(d.y)) * 0.25 - 0.12,
        0.0,
        1.0,
    );
    let index = id.y * width + id.x;
    weather_output[index] = quantize(coverage)
        | (quantize(cloud_type) << 8u)
        | (255u << 24u);
}
