//! Объёмные облака планет: построчный порт `cloud.frag` из LWJGL-эталона,
//! обобщённый на профили.
//!
//! Ray-march идёт по облачной оболочке между `cloud_bottom()` и
//! `cloud_top()` в локальных координатах планеты. Покрытие берётся из
//! погодной карты, форма — из запечённых 3D-объёмов шума (`cloud_noise.wgsl`),
//! эрозия — из второго объёма. Свет: пять шагов к солнцу, двойной фазовый
//! Хеньи-Гринштейна, ambient от неба. Композит — отдельным проходом с tent-
//! фильтром (`cloud_composite.wgsl`).
//!
//! Профиль планеты приходит из uniform: покрытие, плотность, границы слоя,
//! цвет и сила широтных полос. Для земного профиля числа совпадают с
//! `VolumetricCloudRenderer.setSourceUniforms` (coverage 0.42, softness 0.24,
//! density 0.75, towering 0.55); частоты шума выводятся из толщины слоя, и
//! при толщине 0.025 получаются ровно константы эталона (41.6667 и т.д.).
//! Газовый гигант добавляет зональное растяжение шума и модуляцию покрытия
//! по широте — полосы вместо земных клубов.

struct CloudUniforms {
    inverse_view_projection: mat4x4<f32>,
    camera_local: vec4<f32>,
    sun_direction: vec4<f32>,
    wind_time: vec4<f32>,
    params: vec4<f32>,
    params2: vec4<f32>,
    params3: vec4<f32>,
    tint: vec4<f32>,
    sky_tint: vec4<f32>,
    params4: vec4<f32>,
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
const GROUND_RADIUS: f32 = 1.0;
const TOP_JITTER: f32 = 0.09;

const SUN_LIGHT: vec3<f32> = vec3<f32>(6.0, 5.64, 4.92);
const SKY_TOP: vec3<f32> = vec3<f32>(0.22, 0.28, 0.37);
const SKY_BOTTOM: vec3<f32> = vec3<f32>(0.16, 0.19, 0.26);

// Геометрия слоя приходит из профиля планеты (Земля: 1.008..1.033).
fn cloud_bottom() -> f32 {
    return clouds.params3.z;
}

fn cloud_top() -> f32 {
    return clouds.params3.w;
}

fn cloud_thickness() -> f32 {
    return max(cloud_top() - cloud_bottom(), 0.001);
}

// Частоты шума эталон выводил из толщины 0.025; для газового гиганта слой
// толще, поэтому считаем их из фактической толщины (setSourceUniforms).
fn shape_freq() -> f32 {
    let billow = sqrt(cloud_thickness() * 0.009);
    return 1.0 / (billow * 1.6);
}

fn detail_freq() -> f32 {
    return shape_freq() * 4.1;
}

fn cell_freq() -> f32 {
    return 0.33 / (cloud_thickness() * 1.6);
}

fn shear_amount() -> f32 {
    return 0.25 * cloud_thickness() * 2.2;
}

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
    let cut = 1.0 - clouds.params2.x;
    let soft = max(clouds.params2.y, 0.01);
    return smoothstep(cut - soft * 0.15, cut + soft + 0.05, weather.x);
}

// Широтные полосы газового гиганта: модулируют покрытие и тип облаков.
// Для Земли `params3.y == 0`, функция возвращает вход без изменений.
fn apply_bands(weather: vec2<f32>, direction: vec3<f32>) -> vec2<f32> {
    let strength = clouds.params3.y;
    if (strength <= 0.0) {
        return weather;
    }
    let latitude = asin(clamp(direction.y, -1.0, 1.0));
    let band = 0.5 + 0.5 * sin(latitude * 14.0 + weather.x * 2.0);
    let cover_factor = mix(1.0, mix(0.45, 1.25, band), strength);
    let type_factor = mix(1.0, mix(0.6, 1.15, band), strength);
    return vec2<f32>(
        clamp(weather.x * cover_factor, 0.0, 1.0),
        clamp(weather.y * type_factor, 0.0, 1.0),
    );
}

fn cloud_gradient(cloud_type: f32, coverage: f32) -> vec4<f32> {
    let tt = sat(cloud_type * (0.4 + 1.2 * clouds.params3.x));
    let top = mix(0.3, 1.0, sat(tt * 0.75 + coverage * 0.45));
    return vec4<f32>(0.0, 0.07, top * mix(0.3, 0.15, tt), top);
}

fn cloud_column_gradient(weather: vec4<f32>) -> vec4<f32> {
    var gradient = cloud_gradient(weather.y, weather.x);
    let tt = sat(weather.y * (0.4 + 1.2 * clouds.params3.x));
    gradient.w = min(gradient.w * mix(1.0, mix(0.62, 1.18, weather.w), 0.3 + 0.7 * tt), 1.0);
    gradient.z = min(gradient.z, gradient.w * 0.8);
    return gradient;
}

// Зональное растяжение газового гиганта: координата по широте сжимается,
// поэтому шум вытягивается вдоль долготы в полосы, а не в «земные» клубы.
// Для Земли (`params3.y == 0`) направление не меняется.
fn zonal_stretch(direction: vec3<f32>) -> vec3<f32> {
    let bands = clouds.params3.y;
    if (bands <= 0.0) {
        return direction;
    }
    let latitude_scale = mix(1.0, 2.8, bands);
    return normalize(vec3<f32>(direction.x, direction.y * latitude_scale, direction.z));
}

// sin(7·asin(y)) полиномом Чебышёва: 7y − 56y³ + 112y⁵ − 64y⁷.
// Нужен для профиля зональных ветров без asin/sin на каждый шаг луча.
fn sin7_of_latitude(y: f32) -> f32 {
    let y2 = y * y;
    return y * (7.0 + y2 * (-56.0 + y2 * (112.0 - 64.0 * y2)));
}

// Зональные ветры газового гиганта: каждая широта вращается со своей
// скоростью, поэтому полосы перемешиваются линиями, а не дышат целиком.
//
// Угол считается один раз на фрагмент по средней точке луча (оболочка
// тонкая, широта вдоль луча почти не меняется). Иначе asin и две триго-
// нометрии на каждый шаг съедают больше, чем сам raymarch.
var<private> wind_cos: f32 = 1.0;
var<private> wind_sin: f32 = 0.0;
var<private> atmosphere_spot: f32 = 0.0;

fn prepare_atmosphere(hint: vec3<f32>) {
    let strength = clouds.params3.y;
    if (strength > 0.0) {
        let angle = clouds.wind_time.w
            * (0.004 + 0.012 * sin7_of_latitude(clamp(hint.y, -1.0, 1.0)))
            * strength;
        wind_cos = cos(angle);
        wind_sin = sin(angle);
    }
    atmosphere_spot = spot_factor(hint);
}

fn zonal_rotate(direction: vec3<f32>) -> vec3<f32> {
    let strength = clouds.params3.y;
    if (strength <= 0.0) {
        return direction;
    }
    return vec3<f32>(
        direction.x * wind_cos - direction.z * wind_sin,
        direction.y,
        direction.x * wind_sin + direction.z * wind_cos,
    );
}

fn spot_center() -> vec3<f32> {
    let latitude = clouds.params4.x;
    let longitude = clouds.params4.y;
    return vec3<f32>(
        cos(latitude) * cos(longitude),
        sin(latitude),
        cos(latitude) * sin(longitude),
    );
}

// Сила большого пятна в направлении: гауссово ядро по углу до центра.
fn spot_factor(direction: vec3<f32>) -> f32 {
    let strength = clouds.params4.w;
    if (strength <= 0.0) {
        return 0.0;
    }
    let size = max(clouds.params4.z, 0.02);
    // angle² ≈ 2·(1−cos), спад Лоренца вместо exp: без acos и без
    // экспоненты в горячем цикле шага луча.
    let t = max(2.0 * (1.0 - dot(direction, spot_center())), 0.0) / (size * size);
    return strength / (1.0 + t * t);
}

// Вихрь пятна вращает шум вокруг собственной оси со своей скоростью,
// независимой от зональных ветров.
fn spot_swirl(direction: vec3<f32>) -> vec3<f32> {
    let factor = spot_factor(direction);
    if (factor <= 0.0) {
        return direction;
    }
    // Снос по касательной к окружности вокруг оси пятна — первый порядок
    // поворота, локализованный фактором. Без cos/sin на каждый шаг.
    let tangent = normalize(cross(spot_center(), direction));
    let amount = factor * (0.8 + clouds.wind_time.w * 0.012);
    return normalize(direction + tangent * amount);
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
    return vec3<f32>(-direction.z, 0.0, direction.x) * (s * shear_amount() * height_fraction);
}

fn cloud_up(p: vec3<f32>) -> vec3<f32> {
    return normalize(p);
}

fn height_fraction(p: vec3<f32>) -> f32 {
    return (length(p) - cloud_bottom()) / cloud_thickness();
}

fn cloud_weather(p: vec3<f32>, height_fraction_value: f32) -> vec4<f32> {
    let d = spot_swirl(zonal_rotate(normalize(p)));
    var w = weather_rotated(cloud_rotate(d + shear_offset(d, height_fraction_value)));
    w = apply_bands(w, d);
    // Пятно поднимает покрытие и делает облака плотнее; вихрь уже
    // провернул шум вокруг своей оси.
    let spot = atmosphere_spot;
    w.x = clamp(w.x + spot * 0.35, 0.0, 1.0);
    w.y = mix(w.y, 0.85, spot);
    return vec4<f32>(cloud_cover(w), w.y, 0.0, -1.0);
}

fn cloud_weather_light(p: vec3<f32>, height_fraction_value: f32) -> vec4<f32> {
    var w = cloud_weather(p, height_fraction_value);
    w.w = 0.5;
    return w;
}

fn billow_position(p: vec3<f32>, height_fraction_value: f32) -> vec3<f32> {
    let r = length(p);
    let d = zonal_stretch(spot_swirl(zonal_rotate(p / r)));
    return cloud_rotate(d + shear_offset(d, 0.3) * height_fraction_value) * r;
}

fn column_noise(p: vec3<f32>, height_fraction_value: f32) -> f32 {
    let d = zonal_stretch(spot_swirl(zonal_rotate(normalize(p))));
    let point = cloud_rotate(d + shear_offset(d, height_fraction_value)) * cloud_bottom() * cell_freq()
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
    let noise_point = pr * shape_freq() + clouds.wind_time.xyz * 0.35;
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
        pr * detail_freq() + clouds.wind_time.xyz,
        0.0,
    ).r;
    let mask = mix(erosion, 1.0 - erosion, sat(height_fraction_value * 4.0));
    return sat(remap(density, mask * 0.8 * clouds.params2.w * detail, 1.0, 0.0, 1.0));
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
    let opacity = clouds.sky_tint.w;
    if (opacity <= 0.001) {
        discard;
    }
    let ro = clouds.camera_local.xyz;
    let near_point = clouds.inverse_view_projection * vec4<f32>(input.ndc, 0.0, 1.0);
    let far_point = clouds.inverse_view_projection * vec4<f32>(input.ndc, 1.0, 1.0);
    // Модель планеты — перенос и равномерный масштаб, поэтому направление
    // луча в локальных координатах совпадает с мировым.
    let rd = normalize(far_point.xyz / far_point.w - near_point.xyz / near_point.w);
    let thickness = cloud_thickness();
    var t0 = 0.0;
    var t1 = -1.0;
    let camera_radius = length(ro);
    let outside = ray_sphere(ro, rd, cloud_top());
    let inside = ray_sphere(ro, rd, cloud_bottom());
    let hits_inner = inside.x < inside.y && inside.x > 0.0;
    if (outside.x < outside.y && outside.y > 0.0) {
        if (camera_radius > cloud_top()) {
            t0 = outside.x;
            t1 = select(outside.y, inside.x, hits_inner);
        } else if (camera_radius > cloud_bottom()) {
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
    let sigma = 14.0 / thickness * clouds.params2.z;
    let cos_theta = dot(rd, clouds.sun_direction.xyz);
    let tint = srgb_to_linear(clouds.tint.rgb);
    let ambient_tint = srgb_to_linear(clouds.sky_tint.rgb);
    let multi_scatter = vec3<f32>(
        mix(phase_hg(cos_theta, 0.7), phase_hg(cos_theta, -0.25), 0.4)
            + phase_hg(cos_theta, 0.88) * 0.3 * clouds.tint.w,
        mix(phase_hg(cos_theta, 0.35), phase_hg(cos_theta, -0.125), 0.4) * 0.5,
        mix(phase_hg(cos_theta, 0.175), phase_hg(cos_theta, -0.0625), 0.4) * 0.25,
    );
    let powder_view = 1.0 - 0.7 * sat(cos_theta);
    // Широтный ветер и пятно считаем один раз на фрагмент по средней
    // точке луча: оболочка тонкая, вдоль луча они почти не меняются.
    prepare_atmosphere(normalize(ro + rd * (t0 + t1) * 0.5));
    let spot_hint = atmosphere_spot;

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
                let detail_weight = sat(2.0 - ds * detail_freq() * 4.0);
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
                // Пятно теплее остальных полос: красная воронка не
                // смешивается с зональным потоком и живёт своим цветом.
                // Гасим только зелёный и синий, яркость сохраняем: иначе
                // пятно читается как чёрная дыра.
                let step_tint = tint
                    * mix(vec3<f32>(1.0), vec3<f32>(1.0, 0.55, 0.42), spot_hint * 0.8);
                let scattering = (
                    sun_color * multi_scatter_light
                        * mix(1.0, mix(0.45, 1.0, powder), powder_view) * 2.8
                    + ambient * 1.1
                    + bounce
                ) * step_tint;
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
    return vec4<f32>(color, alpha * opacity);
}
