//! Запекание объёмов облачного шума — порт `cloud-noise.frag`.
//!
//! Эталон рендерит каждый слой 64³-объёма fullscreen-квадом в слой 3D-
//! текстуры. Здесь тот же расчёт выполняется compute-шейдером: результат
//! пишется в storage-буфер, откуда `copy_buffer_to_texture` переносит его
//! в 3D-текстуру. Математика (hash33, worleyTile, gradTile, worleyFbm)
//! сохранена один в один.
//!
//! Раскладка: R — `low` (worley fbm), G — `perlin-worley`; для эрозии
//! используется только R. Значения квантуются в RGBA8 так же, как GL при
//! записи float в GL_RG8/GL_R8.

const SIZE: f32 = 64.0;
const SIZE_U: u32 = 64u;

@group(0) @binding(0)
var<storage, read_write> noise_output: array<u32>;
@group(0) @binding(1)
var<storage, read_write> erosion_output: array<u32>;

fn hash33(p3: vec3<f32>) -> vec3<f32> {
    var p = fract(p3 * vec3<f32>(0.1031, 0.1030, 0.0973));
    p = p + dot(p, p.yxz + vec3<f32>(33.33));
    return fract((p.xxy + p.yxx) * p.zyx);
}

fn modv(value: vec3<f32>, period: f32) -> vec3<f32> {
    return value - floor(value / period) * period;
}

fn worley_tile(p: vec3<f32>, f: f32) -> f32 {
    let q = p * f;
    let i = floor(q);
    let fr = fract(q);
    var d = 1.0;
    for (var z = -1; z <= 1; z = z + 1) {
        for (var y = -1; y <= 1; y = y + 1) {
            for (var x = -1; x <= 1; x = x + 1) {
                let g = vec3<f32>(f32(x), f32(y), f32(z));
                let o = hash33(modv(i + g, f) + vec3<f32>(13.7));
                let r = g + o - fr;
                d = min(d, dot(r, r));
            }
        }
    }
    return 1.0 - clamp(sqrt(d), 0.0, 1.0);
}

fn corner(i: vec3<f32>, f: f32, c: vec3<f32>, fr: vec3<f32>) -> f32 {
    return dot(hash33(modv(i + c, f)) * 2.0 - 1.0, fr - c);
}

fn grad_tile(p: vec3<f32>, f: f32) -> f32 {
    let q = p * f;
    let i = floor(q);
    let fr = fract(q);
    let u = fr * fr * fr * (fr * (fr * 6.0 - 15.0) + 10.0);
    let v000 = corner(i, f, vec3<f32>(0.0, 0.0, 0.0), fr);
    let v100 = corner(i, f, vec3<f32>(1.0, 0.0, 0.0), fr);
    let v010 = corner(i, f, vec3<f32>(0.0, 1.0, 0.0), fr);
    let v110 = corner(i, f, vec3<f32>(1.0, 1.0, 0.0), fr);
    let v001 = corner(i, f, vec3<f32>(0.0, 0.0, 1.0), fr);
    let v101 = corner(i, f, vec3<f32>(1.0, 0.0, 1.0), fr);
    let v011 = corner(i, f, vec3<f32>(0.0, 1.0, 1.0), fr);
    let v111 = corner(i, f, vec3<f32>(1.0, 1.0, 1.0), fr);
    return mix(
        mix(mix(v000, v100, u.x), mix(v010, v110, u.x), u.y),
        mix(mix(v001, v101, u.x), mix(v011, v111, u.x), u.y),
        u.z,
    );
}

fn worley_fbm(p: vec3<f32>, f: f32) -> f32 {
    return worley_tile(p, f) * 0.625
        + worley_tile(p, f * 2.0) * 0.25
        + worley_tile(p, f * 4.0) * 0.125;
}

fn quantize(value: f32) -> u32 {
    return u32(clamp(value, 0.0, 1.0) * 255.0 + 0.5);
}

fn pack_rgba(r: f32, g: f32, b: f32, a: f32) -> u32 {
    return quantize(r) | (quantize(g) << 8u) | (quantize(b) << 16u) | (quantize(a) << 24u);
}

@compute @workgroup_size(4, 4, 4)
fn bake(@builtin(global_invocation_id) id: vec3<u32>) {
    if (id.x >= SIZE_U || id.y >= SIZE_U || id.z >= SIZE_U) {
        return;
    }
    let p = (vec3<f32>(id) + vec3<f32>(0.5)) / SIZE;
    let perlin = grad_tile(p, 4.0) + 0.5 * grad_tile(p, 8.0) + 0.25 * grad_tile(p, 16.0);
    let perlin_clamped = clamp(0.5 + perlin * 0.75, 0.0, 1.0);
    let w1 = worley_fbm(p, 4.0);
    let pw = clamp((perlin_clamped - (w1 - 1.0)) / (2.0 - w1), 0.0, 1.0);
    let low = w1 * 0.625 + worley_fbm(p, 8.0) * 0.25 + worley_fbm(p, 16.0) * 0.125;
    let index = id.z * SIZE_U * SIZE_U + id.y * SIZE_U + id.x;
    noise_output[index] = pack_rgba(low, pw, 0.0, 1.0);
    erosion_output[index] = pack_rgba(low, 0.0, 0.0, 1.0);
}
