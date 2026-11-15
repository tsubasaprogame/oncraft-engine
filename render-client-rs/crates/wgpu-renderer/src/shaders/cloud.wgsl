//! Объёмные облака Земли: построчный порт `cloud.frag` из LWJGL-эталона.
//!
//! Ray-march идёт по облачной оболочке между `CLOUD_BOTTOM` и `CLOUD_TOP`
//! в локальных координатах планеты. Покрытие берётся из погодной карты,
//! форма — из запечённых 3D-объёмов шума (`cloud_noise.wgsl`), эрозия — из
//! второго объёма. Свет: пять шагов к солнцу, двойной фазовый Хеньи-
//! Гринштейна, ambient от неба. Композит — отдельным проходом с tent-
//! фильтром (`cloud_composite.wgsl`).
//!
//! Константы источника совпадают с `VolumetricCloudRenderer.setSourceUniforms`
//! (coverage 0.42, softness 0.24, density 0.75, towering 0.55 и т.д.).

struct CloudUniforms {
    inverse_view_projection: mat4x4<f32>,
    camera_local: vec4<f32>,
    sun_direction: vec4<f32>,
    wind_time: vec4<f32>,
    params: vec4<f32>,
};

@group(0) @binding(0)
var<uniform> clouds: CloudUniforms;
@group(0) @binding(1)
var cloud_noise: texture_3d<f32>;
@group(0) @binding(2)
var cloud_erosion: texture_3d<f32>;
@group(0) @binding(3)
var weather_map: texture_2d<f32>;
@group(0) @binding(4)
var cloud_sampler: sampler;

const PI: f32 = 3.141592653589793;
const TAU: f32 = 6.283185307179586;
const CLOUD_TOP: f32 = 1.033;
const CLOUD_BOTTOM: f32 = 1.008;
const GROUND_RADIUS: f32 = 1.0;
const TOP_JITTER: f32 = 0.09;

// setSourceUniforms: thickness = 0.025.
const SHAPE_FREQ: f32 = 41.666668;
const DETAIL_FREQ: f32 = 170.83334;
const CELL_FREQ: f32 = 8.25;
const SHEAR: f32 = 0.01375;
const COVERAGE: f32 = 0.42;
const SOFTNESS: f32 = 0.24;
const DENSITY: f32 = 0.75;
const DETAIL: f32 = 0.7;
const TOWERING: f32 = 0.55;
const SILVER: f32 = 1.0;

const CLOUD_COLOR: vec3<f32> = vec3<f32>(1.0, 1.0, 1.0);
const SKY_TINT: vec3<f32> = vec3<f32>(0.78, 0.84, 0.95);
const SUN_LIGHT: vec3<f32> = vec3<f32>(6.0, 5.64, 4.92);
const SKY_TOP: vec3<f32> = vec3<f32>(0.22, 0.28, 0.37);
const SKY_BOTTOM: vec3<f32> = vec3<f32>(0.16, 0.19, 0.26);

struct CloudVertexOutput {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) ndc: vec2<f32>,
};

// Fullscreen-треугольник: оболочка планеты нужна только как аналитические
// границы луча (ray_sphere), отдельная геометрия сферы не требуется.
@vertex
fn vs_main(@builtin(vertex_index) index: u32) -> CloudVertexOutput {
    var positions = array<vec2<f32>, 3>(
        vec2<f32>(-1.0, -1.0),
        vec2<f32>(3.0, -1.0),
        vec2<f32>(-1.0, 3.0),
    );
    let position = positions[index];
    var output: CloudVertexOutput;
    output.clip_position = vec4<f32>(position, 0.0, 1.0);
    output.ndc = position;
    return output;
}

fn sat(value: f32) -> f32 {
    return clamp(value, 0.0, 1.0);
}

fn srgb_to_linear(color: vec3<f32>) -> vec3<f32> {
    return pow(max(color, vec3<f32>(0.0)), vec3<f32>(2.2));
}

fn remap(value: f32, low: f32, high: f32, target_low: f32, target_high: f32) -> f32 {
    return target_low + (value - low) / max(high - low, 1e-5) * (target_high - target_low);
}

fn phase_hg(mu: f32, g: f32) -> f32 {
    let g2 = g * g;
    return (1.0 - g2) / (4.0 * PI * pow(max(1.0 + g2 - 2.0 * g * mu, 1e-4), 1.5));
}

fn aces(x: vec3<f32>) -> vec3<f32> {
    let a = 2.51;
    let b = 0.03;
    let c = 2.43;
    let d = 0.59;
    let e = 0.14;
    return clamp((x * (a * x + b)) / (x * (c * x + d) + e), vec3<f32>(0.0), vec3<f32>(1.0));
}

fn ray_sphere(ro: vec3<f32>, rd: vec3<f32>, radius: f32) -> vec2<f32> {
    let b = dot(ro, rd);
    let eye_radius = length(ro);
    let c = (eye_radius - radius) * (eye_radius + radius);
    var h = b * b - c;
    if (h < 0.0) {
        return vec2<f32>(1e20, -1e20);
    }
    h = sqrt(h);
    let q = -b - select(h, -h, b < 0.0);
    let other = select(-b, c / q, abs(q) > 1e-20);
    return vec2<f32>(min(q, other), max(q, other));
}

fn weather_uv(direction: vec3<f32>) -> vec2<f32> {
    return vec2<f32>(
        atan2(direction.z, direction.x) / TAU + 0.5,
        0.5 - asin(clamp(direction.y, -1.0, 1.0)) / PI,
    );
}

fn weather_rotated(direction: vec3<f32>) -> vec2<f32> {
    return textureSampleLevel(weather_map, cloud_sampler, weather_uv(direction), 0.0).rg;
}

fn cloud_cover(weather: vec2<f32>) -> f32 {
    let cut = 1.0 - COVERAGE;
    let soft = max(SOFTNESS, 0.01);
    return smoothstep(cut - soft * 0.15, cut + soft + 0.05, weather.x);
}

fn cloud_gradient(cloud_type: f32, coverage: f32) -> vec4<f32> {
    let tt = sat(cloud_type * (0.4 + 1.2 * TOWERING));
    let top = mix(0.3, 1.0, sat(tt * 0.75 + coverage * 0.45));
    return vec4<f32>(0.0, 0.07, top * mix(0.3, 0.15, tt), top);
}

fn cloud_column_gradient(weather: vec4<f32>) -> vec4<f32> {
    var gradient = cloud_gradient(weather.y, weather.x);
    let tt = sat(weather.y * (0.4 + 1.2 * TOWERING));
    gradient.w = min(gradient.w * mix(1.0, mix(0.62, 1.18, weather.w), 0.3 + 0.7 * tt), 1.0);
    gradient.z = min(gradient.z, gradient.w * 0.8);
    return gradient;
}

fn cloud_rotate(direction: vec3<f32>) -> vec3<f32> {
    let cs = clouds.params.xy;
    return vec3<f32>(
        direction.x * cs.x - direction.z * cs.y,
        direction.y,
        direction.x * cs.y + direction.z * cs.x,
    );
}

fn shear_offset(direction: vec3<f32>, height_fraction: f32) -> vec3<f32> {
    let lat = abs(direction.y);
    let s = mix(-1.0, 1.0, smoothstep(0.42, 0.58, lat)) * (1.0 - smoothstep(0.85, 0.97, lat));
    return vec3<f32>(-direction.z, 0.0, direction.x) * (s * SHEAR * height_fraction);
}

fn cloud_up(p: vec3<f32>) -> vec3<f32> {
    return normalize(p);
}

fn height_fraction(p: vec3<f32>) -> f32 {
    return (length(p) - CLOUD_BOTTOM) / (CLOUD_TOP - CLOUD_BOTTOM);
}

fn cloud_weather(p: vec3<f32>, height_fraction_value: f32) -> vec4<f32> {
    let d = normalize(p);
    let w = weather_rotated(cloud_rotate(d + shear_offset(d, height_fraction_value)));
    return vec4<f32>(cloud_cover(w), w.y, 0.0, -1.0);
}

fn cloud_weather_light(p: vec3<f32>, height_fraction_value: f32) -> vec4<f32> {
    var w = cloud_weather(p, height_fraction_value);
    w.w = 0.5;
    return w;
}

fn billow_position(p: vec3<f32>, height_fraction_value: f32) -> vec3<f32> {
    let r = length(p);
    let d = p / r;
    return cloud_rotate(d + shear_offset(d, 0.3) * height_fraction_value) * r;
}

fn column_noise(p: vec3<f32>, height_fraction_value: f32) -> f32 {
    let d = normalize(p);
    let point = cloud_rotate(d + shear_offset(d, height_fraction_value)) * CLOUD_BOTTOM * CELL_FREQ
        + clouds.wind_time.xyz * 0.2;
    return textureSampleLevel(cloud_noise, cloud_sampler, point, 0.0).r;
}

fn sun_irradiance(p: vec3<f32>) -> vec3<f32> {
    let r = length(p);
    let mu = dot(p / r, clouds.sun_direction.xyz);
    let horizon = -sqrt(max(1.0 - (GROUND_RADIUS * GROUND_RADIUS) / (r * r), 0.0));
    let lit = smoothstep(horizon - 0.035, horizon + 0.012, mu);
    let air = min(1.0 / max(mu - horizon + 0.02, 0.02), 25.0);
    return SUN_LIGHT * lit * exp(-vec3<f32>(0.06, 0.14, 0.32) * air * 0.35);
}

fn sky_irradiance(p: vec3<f32>, height_fraction_value: f32) -> vec3<f32> {
    let mu = dot(normalize(p), clouds.sun_direction.xyz);
    let day = smoothstep(-0.22, 0.35, mu);
    return mix(SKY_BOTTOM, SKY_TOP, sat(height_fraction_value)) * day
        + vec3<f32>(0.004, 0.005, 0.008) * 6.0;
}

fn cloud_shape(
    pr: vec3<f32>,
    height_fraction_value: f32,
    gradient: vec4<f32>,
    coverage: f32,
    detail: f32,
) -> f32 {
    if (height_fraction_value <= 0.0
        || height_fraction_value >= 1.0
        || height_fraction_value >= gradient.w + 1.1 * TOP_JITTER) {
        return 0.0;
    }
    let noise_point = pr * SHAPE_FREQ + clouds.wind_time.xyz * 0.35;
    let n = textureSampleLevel(cloud_noise, cloud_sampler, noise_point, 0.0).rg;
    let height_top = height_fraction_value + (n.x - 0.55) * (2.0 * TOP_JITTER);
    let profile = smoothstep(gradient.x, max(gradient.y, 0.12), height_fraction_value)
        * (1.0 - smoothstep(max(gradient.z, gradient.w * 0.4), gradient.w, height_top));
    if (profile <= 0.0) {
        return 0.0;
    }
    let base = sat(remap(n.y, mix(0.24, 0.38, n.x), 0.82, 0.0, 1.0));
    let density = sat(remap(base * profile, 1.0 - coverage, 1.0, 0.0, 1.0)) * coverage;
    if (detail <= 0.0 || density <= 0.0) {
        return density;
    }
    let erosion = textureSampleLevel(
        cloud_erosion,
        cloud_sampler,
        pr * DETAIL_FREQ + clouds.wind_time.xyz,
        0.0,
    ).r;
    let mask = mix(erosion, 1.0 - erosion, sat(height_fraction_value * 4.0));
    return sat(remap(density, mask * 0.8 * DETAIL * detail, 1.0, 0.0, 1.0));
}

fn cloud_density_at(p: vec3<f32>, detail: f32) -> f32 {
    let hf = height_fraction(p);
    if (hf <= 0.0 || hf >= 1.0) {
        return 0.0;
    }
    var weather = cloud_weather(p, hf);
    if (weather.x <= 0.01) {
        return 0.0;
    }
    weather.w = column_noise(p, hf);
    return cloud_shape(billow_position(p, hf), hf, cloud_column_gradient(weather), weather.x, detail);
}

@fragment
fn fs_main(input: CloudVertexOutput) -> @location(0) vec4<f32> {
    let ro = clouds.camera_local.xyz;
    let near_point = clouds.inverse_view_projection * vec4<f32>(input.ndc, 0.0, 1.0);
    let far_point = clouds.inverse_view_projection * vec4<f32>(input.ndc, 1.0, 1.0);
    // Модель планеты — перенос и равномерный масштаб, поэтому направление
    // луча в локальных координатах совпадает с мировым.
    let rd = normalize(far_point.xyz / far_point.w - near_point.xyz / near_point.w);
    let thickness = CLOUD_TOP - CLOUD_BOTTOM;
    var t0 = 0.0;
    var t1 = -1.0;
    let camera_radius = length(ro);
    let outside = ray_sphere(ro, rd, CLOUD_TOP);
    let inside = ray_sphere(ro, rd, CLOUD_BOTTOM);
    let hits_inner = inside.x < inside.y && inside.x > 0.0;
    if (outside.x < outside.y && outside.y > 0.0) {
        if (camera_radius > CLOUD_TOP) {
            t0 = outside.x;
            t1 = select(outside.y, inside.x, hits_inner);
        } else if (camera_radius > CLOUD_BOTTOM) {
            t0 = 0.0;
            t1 = select(outside.y, inside.x, hits_inner);
        } else {
            t0 = inside.y;
            t1 = outside.y;
        }
    }
    let ground = ray_sphere(ro, rd, GROUND_RADIUS);
    if (ground.x < ground.y && ground.x > 0.0) {
        t1 = min(t1, ground.x);
    }
    if (t1 <= t0) {
        discard;
    }

    let steps = clamp(clouds.params.w, 12.0, 128.0);
    let segment_length = t1 - t0;
    var transmittance = 1.0;
    var luminance = vec3<f32>(0.0);
    let sigma = 14.0 / thickness * DENSITY;
    let cos_theta = dot(rd, clouds.sun_direction.xyz);
    let tint = srgb_to_linear(CLOUD_COLOR);
    let ambient_tint = srgb_to_linear(SKY_TINT);
    let multi_scatter = vec3<f32>(
        mix(phase_hg(cos_theta, 0.7), phase_hg(cos_theta, -0.25), 0.4)
            + phase_hg(cos_theta, 0.88) * 0.3 * SILVER,
        mix(phase_hg(cos_theta, 0.35), phase_hg(cos_theta, -0.125), 0.4) * 0.5,
        mix(phase_hg(cos_theta, 0.175), phase_hg(cos_theta, -0.0625), 0.4) * 0.25,
    );
    let powder_view = 1.0 - 0.7 * sat(cos_theta);

    for (var i = 0u; i < 128u; i = i + 1u) {
        let interval_start = t0 + segment_length * f32(i) / steps;
        if (f32(i) >= steps || transmittance < 0.01) {
            break;
        }
        let ds = segment_length / steps;
        let t = interval_start + ds * 0.5;
        let p = ro + rd * t;
        let hf = height_fraction(p);
        if (hf > 0.0 && hf < 1.0) {
            var weather = cloud_weather(p, hf);
            var density = 0.0;
            var gradient = vec4<f32>(0.0);
            if (weather.x > 0.01) {
                weather.w = column_noise(p, hf);
                gradient = cloud_column_gradient(weather);
                let detail_weight = sat(2.0 - ds * DETAIL_FREQ * 4.0);
                let offset = rd * (ds * 0.288675);
                density = 0.5 * (
                    cloud_density_at(p - offset, detail_weight)
                    + cloud_density_at(p + offset, detail_weight)
                );
            }
            if (density > 0.003) {
                var light_optical_depth = 0.0;
                var light_step = thickness * 0.06;
                var light_point = p;
                for (var j = 0u; j < 5u; j = j + 1u) {
                    light_point = light_point + clouds.sun_direction.xyz * light_step;
                    let hj = height_fraction(light_point);
                    if (hj > 0.0 && hj < 1.0) {
                        var light_weather = cloud_weather_light(light_point, hj);
                        light_weather.w = column_noise(light_point, hj);
                        if (light_weather.x > 0.01) {
                            light_optical_depth = light_optical_depth
                                + cloud_shape(
                                    billow_position(light_point, hj),
                                    hj,
                                    cloud_column_gradient(light_weather),
                                    light_weather.x,
                                    select(0.0, 1.0, j < 2u),
                                ) * light_step;
                        }
                    }
                    light_step = light_step * 1.6;
                }
                light_optical_depth = light_optical_depth * sigma;
                let multi_scatter_light = dot(
                    multi_scatter,
                    exp(-light_optical_depth * vec3<f32>(1.0, 0.55, 0.3025)),
                );
                let powder = 1.0 - exp(-density * sigma * thickness * 0.15);
                let up = cloud_up(p);
                let sun_color = sun_irradiance(p);
                let sky_visibility = mix(0.4, 1.0, sat(hf / max(gradient.w, 0.05)));
                let ambient = sky_irradiance(p, hf) / PI * sky_visibility * ambient_tint;
                let bounce = sun_color
                    * (max(dot(up, clouds.sun_direction.xyz), 0.0) * 0.05 * (1.0 - hf));
                let scattering = (
                    sun_color * multi_scatter_light
                        * mix(1.0, mix(0.45, 1.0, powder), powder_view) * 2.8
                    + ambient * 1.1
                    + bounce
                ) * tint;
                let step_transmittance = exp(-density * sigma * ds);
                luminance = luminance + transmittance * scattering * (1.0 - step_transmittance);
                transmittance = transmittance * step_transmittance;
            }
        }
    }

    let alpha = 1.0 - transmittance;
    if (alpha < 0.003) {
        discard;
    }
    let color = aces(luminance / alpha * clouds.params.z * 0.85);
    return vec4<f32>(color, alpha);
}
