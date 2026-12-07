//! Слоистое звёздное небо: порт `render-lwjgl/.../render/sky.frag`.
//!
//! Эталон рисует небо fullscreen-треугольником в режиме LAYERED: четыре
//! PNG-слоя туманностей (far-haze, main-emission, dust, near-filaments),
//! галактика и три процедурных слоя звёзд. Порядок композиции приходит из
//! профиля (`layered_order`), направление луча восстанавливается из
//! обратной view-projection.
//!
//! Отличия от GLSL — только синтаксис: `textureGrad` называется
//! `textureSampleGrad`, `mod(x, 1.0)` — `fract`, `atan(y, x)` — `atan2`.
//! Математика `spatialDirection`, `layeredUv`, `layeredSample`,
//! `spatialStarLayer` и `hash31` сохранена один в один.

struct SkyUniforms {
    inverse_view_projection: mat4x4<f32>,
    camera_position: vec4<f32>,
    time_seconds: f32,
    sky_seed: f32,
    star_intensity: f32,
    parallax_strength: f32,
    palette: array<vec4<f32>, 7>,
    layered_a: array<vec4<f32>, 4>,
    layered_b: array<vec4<f32>, 4>,
    layered_order: array<vec4<i32>, 2>,
    star_a: array<vec4<f32>, 3>,
    star_b: array<vec4<f32>, 3>,
    star_c: array<vec4<f32>, 3>,
    galaxy_a: vec4<f32>,
    galaxy_b: vec4<f32>,
    galaxy_c: vec4<f32>,
    galaxy_d: vec4<f32>,
    galaxy_e: vec4<f32>,
};

@group(0) @binding(0)
var<uniform> sky: SkyUniforms;
@group(0) @binding(1)
var background_texture: texture_2d<f32>;
@group(0) @binding(2)
var nebula0_texture: texture_2d<f32>;
@group(0) @binding(3)
var nebula1_texture: texture_2d<f32>;
@group(0) @binding(4)
var nebula2_texture: texture_2d<f32>;
@group(0) @binding(5)
var galaxy_texture: texture_2d<f32>;
@group(0) @binding(6)
var layered_sampler: sampler;
@group(0) @binding(7)
var galaxy_sampler: sampler;

const PI: f32 = 3.141592653589793;
const TAU: f32 = 6.283185307179586;

struct SkyOutput {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) ndc: vec2<f32>,
};

@vertex
fn vs_main(@builtin(vertex_index) index: u32) -> SkyOutput {
    var positions = array<vec2<f32>, 3>(
        vec2<f32>(-1.0, -1.0),
        vec2<f32>(3.0, -1.0),
        vec2<f32>(-1.0, 3.0),
    );
    let position = positions[index];
    var output: SkyOutput;
    output.clip_position = vec4<f32>(position, 0.0, 1.0);
    output.ndc = position;
    return output;
}

fn rotate_y(value: vec3<f32>, angle: f32) -> vec3<f32> {
    let c = cos(angle);
    let s = sin(angle);
    return vec3<f32>(c * value.x + s * value.z, value.y, -s * value.x + c * value.z);
}

fn hash_uint(value: u32) -> u32 {
    var v = value;
    v = v ^ (v >> 16u);
    v = v * 0x7feb352du;
    v = v ^ (v >> 15u);
    v = v * 0x846ca68bu;
    return v ^ (v >> 16u);
}

fn hash31(point: vec3<f32>) -> f32 {
    let cell = vec3<i32>(floor(point));
    let hash = u32(cell.x) * 0x8da6b343u
        ^ u32(cell.y) * 0xd8163841u
        ^ u32(cell.z) * 0xcb1ab31fu
        ^ u32(i32(sky.sky_seed)) * 0x9e3779b9u;
    return f32(hash_uint(hash)) * (1.0 / 4294967295.0);
}

fn over(background: vec3<f32>, layer: vec4<f32>) -> vec3<f32> {
    return background * (1.0 - layer.a) + layer.rgb;
}

fn spatial_direction(direction: vec3<f32>, depth: f32, rotation: f32, drift: vec3<f32>) -> vec3<f32> {
    var point = direction
        + sky.camera_position.xyz * sky.parallax_strength * 0.0008 / max(depth, 0.01);
    point = rotate_y(point, radians(rotation) * sky.time_seconds);
    return normalize(point + drift * sky.time_seconds);
}

fn layered_uv(direction: vec3<f32>, index: u32) -> vec2<f32> {
    let a = sky.layered_a[index];
    let point = spatial_direction(direction, a.x, a.z, sky.layered_b[index].xyz);
    return vec2<f32>(
        atan2(point.z, point.x) / TAU + 0.5,
        0.5 - asin(clamp(point.y, -1.0, 1.0)) / PI,
    );
}

fn layered_sample(
    image: texture_2d<f32>,
    uv: vec2<f32>,
    opacity: f32,
    additive: bool,
) -> vec4<f32> {
    var dx = dpdx(uv);
    var dy = dpdy(uv);
    dx.x = fract(dx.x + 0.5) - 0.5;
    dy.x = fract(dy.x + 0.5) - 0.5;
    let texel = textureSampleGrad(image, layered_sampler, uv, dx, dy);
    let alpha = clamp(texel.a * opacity, 0.0, 1.0);
    return vec4<f32>(texel.rgb * alpha, select(alpha, 0.0, additive));
}

fn sample_layered_galaxy(direction: vec3<f32>) -> vec4<f32> {
    if (sky.galaxy_a.w < 0.5) {
        return vec4<f32>(0.0);
    }
    let normal = spatial_direction(
        normalize(sky.galaxy_a.xyz),
        sky.galaxy_b.x,
        0.0,
        sky.galaxy_e.xyz,
    );
    let facing = dot(direction, normal);
    if (facing <= 0.01) {
        return vec4<f32>(0.0);
    }
    let right = normalize(cross(vec3<f32>(0.0, 1.0, 0.0), normal));
    let up = normalize(cross(normal, right));
    var point = vec2<f32>(dot(direction, right), dot(direction, up)) / facing;
    let roll = radians(sky.galaxy_c.x) + radians(sky.galaxy_d.z) * sky.time_seconds;
    let c = cos(roll);
    let s = sin(roll);
    point = vec2<f32>(c * point.x + s * point.y, -s * point.x + c * point.y);
    point.y = point.y / max(0.12, sin(radians(sky.galaxy_b.w)));
    let uv = point / (2.0 * max(tan(radians(sky.galaxy_b.z) * 0.5), 0.001)) + vec2<f32>(0.5);
    if (any(uv < vec2<f32>(0.0)) || any(uv > vec2<f32>(1.0))) {
        return vec4<f32>(0.0);
    }
    var dx = dpdx(uv);
    var dy = dpdy(uv);
    dx.x = fract(dx.x + 0.5) - 0.5;
    dy.x = fract(dy.x + 0.5) - 0.5;
    let texel = textureSampleGrad(galaxy_texture, galaxy_sampler, uv, dx, dy);
    let alpha = clamp(texel.a * sky.galaxy_c.w, 0.0, 1.0);
    return vec4<f32>(texel.rgb * alpha, 0.0);
}

fn spatial_star_cell(
    cell: vec3<f32>,
    point: vec3<f32>,
    a: vec4<f32>,
    b: vec4<f32>,
    cells: f32,
    radius: f32,
    nebula_presence: f32,
) -> vec3<f32> {
    let offset = vec3<f32>(b.z * 0.071, b.z * 0.113, b.z * 0.137);
    let presence = hash31(cell + offset);
    let star_position = vec3<f32>(0.25) + 0.5 * vec3<f32>(
        hash31(cell + offset + 11.3),
        hash31(cell + offset + 37.7),
        hash31(cell + offset + 73.1),
    );
    let local_delta = (point - cell - star_position) / cells;
    let distance_to_star = length(local_delta);
    let antialias = max(length(fwidth(point)) / cells, 0.00001);
    if (presence > a.x * 0.17 * mix(0.025, 1.0, nebula_presence)) {
        return vec3<f32>(0.0);
    }
    let star_direction = normalize(cell + star_position);
    let reference_up = select(
        vec3<f32>(0.0, 1.0, 0.0),
        vec3<f32>(1.0, 0.0, 0.0),
        abs(star_direction.y) > 0.95,
    );
    let star_right = normalize(cross(reference_up, star_direction));
    let star_up = normalize(cross(star_direction, star_right));
    let delta = vec2<f32>(dot(local_delta, star_right), dot(local_delta, star_up));
    let filtered_radius = max(radius, antialias * 0.75);
    let energy = clamp(
        radius * radius / max(filtered_radius * filtered_radius, 0.0000000001),
        0.0,
        1.0,
    );
    let core = (1.0 - smoothstep(
        filtered_radius * 0.30,
        filtered_radius + antialias,
        distance_to_star,
    )) * energy;
    let compact_support = 1.0 - smoothstep(0.14 / cells, 0.22 / cells, distance_to_star);
    let glow = exp(-distance_to_star * distance_to_star / max(radius * radius * 5.0, 0.0000000001))
        * 0.22 * compact_support;
    // Качество HIGH: у ярких звёзд есть лучи.
    var rays = 0.0;
    if (a.y > 2.0) {
        let ray_length = min(radius * 4.5, 0.20 / cells);
        let horizontal = (1.0 - smoothstep(0.0, radius * 0.20 + antialias * 0.25, abs(delta.y)))
            * (1.0 - smoothstep(radius, ray_length, abs(delta.x)));
        let vertical = (1.0 - smoothstep(0.0, radius * 0.20 + antialias * 0.25, abs(delta.x)))
            * (1.0 - smoothstep(radius, ray_length, abs(delta.y)));
        rays = (horizontal + vertical) * 0.24 * compact_support;
    }
    let temperature = mix(sky.palette[5].rgb, sky.palette[6].rgb, hash31(cell + offset + 101.9));
    return temperature * (core + glow + rays) * a.z * sky.star_intensity;
}

fn spatial_star_layer(index: u32, direction: vec3<f32>, emission_alpha: f32) -> vec3<f32> {
    let a = sky.star_a[index];
    let b = sky.star_b[index];
    if (b.w < 0.5 || a.x <= 0.0 || a.z <= 0.0) {
        return vec3<f32>(0.0);
    }
    var point = spatial_direction(direction, a.w, b.y, sky.star_c[index].xyz);
    let cells = 19.0 + 15.0 / max(a.y, 0.25);
    point = point * cells;
    let base_cell = floor(point) + step(vec3<f32>(0.5), fract(point)) - vec3<f32>(1.0);
    let radius = mix(0.018, 0.075, clamp(a.y / 3.0, 0.0, 1.0)) / cells;
    let nebula_presence = smoothstep(0.025, 0.32, emission_alpha);
    var color = vec3<f32>(0.0);
    for (var z = 0; z <= 1; z = z + 1) {
        for (var y = 0; y <= 1; y = y + 1) {
            for (var x = 0; x <= 1; x = x + 1) {
                let cell = base_cell + vec3<f32>(f32(x), f32(y), f32(z));
                color = color + spatial_star_cell(cell, point, a, b, cells, radius, nebula_presence);
            }
        }
    }
    return color;
}

fn layered_color(direction: vec3<f32>) -> vec3<f32> {
    var color = sky.palette[0].rgb;
    let emission_alpha = layered_sample(nebula0_texture, layered_uv(direction, 1u), 1.0, false).a;
    for (var order_index = 0u; order_index < 8u; order_index = order_index + 1u) {
        let packed = sky.layered_order[order_index / 4u];
        let id = packed[order_index % 4u];
        if (id == 0) {
            color = over(color, sample_layered_galaxy(direction));
        } else if (id >= 1 && id <= 3) {
            color = color + spatial_star_layer(u32(id - 1), direction, emission_alpha);
        } else if (id >= 4) {
            let index = u32(id - 4);
            let a = sky.layered_a[index];
            if (a.w < 0.5) {
                continue;
            }
            let uv = layered_uv(direction, index);
            let additive = sky.layered_b[index].w > 0.5;
            var layer: vec4<f32>;
            if (index == 0u) {
                layer = layered_sample(background_texture, uv, a.y, additive);
            } else if (index == 1u) {
                layer = layered_sample(nebula0_texture, uv, a.y, additive);
            } else if (index == 2u) {
                layer = layered_sample(nebula1_texture, uv, a.y, additive);
            } else {
                layer = layered_sample(nebula2_texture, uv, a.y, additive);
            }
            color = over(color, layer);
        }
    }
    return vec3<f32>(1.0) - exp(-color * 1.18);
}

@fragment
fn fs_main(input: SkyOutput) -> @location(0) vec4<f32> {
    let near_point = sky.inverse_view_projection * vec4<f32>(input.ndc, 0.0, 1.0);
    let far_point = sky.inverse_view_projection * vec4<f32>(input.ndc, 1.0, 1.0);
    var direction = normalize(far_point.xyz / far_point.w - near_point.xyz / near_point.w);
    direction = rotate_y(direction, -sky.time_seconds * TAU / 2400.0);
    let color = layered_color(direction);
    let luminance = dot(color, vec3<f32>(0.2126, 0.7152, 0.0722));
    // Яркость и насыщенность эталона равны 1; держим их константами.
    return vec4<f32>(luminance + (color - luminance) * 1.0, 1.0);
}
