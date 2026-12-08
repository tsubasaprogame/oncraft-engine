// Analytic outdoor atmosphere sky for terrain frames.
//
// The ray is reconstructed from the camera-relative inverse view-projection
// (eye at the origin), exactly like the space sky. The colour is a three-stop
// gradient (zenith -> horizon -> ground) with a horizon haze band, a sun disk
// and a glow driven by simple Rayleigh and Henyey-Greenstein/Mie phase terms.
// No textures, no stars and no external crates. Output is linear radiance; the
// default `Rgba8UnormSrgb` target encodes it, while the HDR path writes
// `Rgba16Float` and lets the existing ACES tonemap handle it.

struct AtmosphereUniforms {
    inverse_view_projection: mat4x4<f32>,
    // World-space camera origin, w unused.
    camera_origin: vec4<f32>,
    // xyz direction toward the sun; w = cosine of the sun disk radius.
    sun_direction: vec4<f32>,
    // Linear RGB sun colour premultiplied by intensity.
    sun_color: vec4<f32>,
    zenith_color: vec4<f32>,
    horizon_color: vec4<f32>,
    ground_color: vec4<f32>,
    fog_color: vec4<f32>,
    // x fog density, y height falloff, z sky intensity, w enabled.
    params: vec4<f32>,
};

@group(0) @binding(0)
var<uniform> atmosphere: AtmosphereUniforms;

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

/// Camera-relative view ray. Degenerate matrices and NaNs fall back to +Z so
/// the fragment stage never propagates a non-finite direction.
fn view_ray(ndc: vec2<f32>) -> vec3<f32> {
    let near_point = atmosphere.inverse_view_projection * vec4<f32>(ndc, 0.0, 1.0);
    let far_point = atmosphere.inverse_view_projection * vec4<f32>(ndc, 1.0, 1.0);
    if (abs(near_point.w) < 1e-6 || abs(far_point.w) < 1e-6) {
        return vec3<f32>(0.0, 0.0, 1.0);
    }
    let direction = far_point.xyz / far_point.w - near_point.xyz / near_point.w;
    let length_squared = dot(direction, direction);
    if (!(length_squared > 1e-12) || !(length_squared < 3.0e38)) {
        return vec3<f32>(0.0, 0.0, 1.0);
    }
    return direction * inverseSqrt(length_squared);
}

/// Rayleigh phase, normalized so the integral over the sphere is 1.
fn rayleigh_phase(cos_theta: f32) -> f32 {
    return 0.75 * (1.0 + cos_theta * cos_theta);
}

/// Henyey-Greenstein phase used as a stand-in for Mie scattering. `g = 0.76`
/// gives the forward lobe typical of aerosols around the sun.
fn mie_phase(cos_theta: f32) -> f32 {
    let g = 0.76;
    let g2 = g * g;
    let denominator = max(1.0 + g2 - 2.0 * g * cos_theta, 1e-4);
    return (1.0 - g2) / (12.566370614 * denominator * sqrt(denominator));
}

fn sky_gradient(direction: vec3<f32>) -> vec3<f32> {
    let up = clamp(direction.y, -1.0, 1.0);
    let zenith = atmosphere.zenith_color.rgb;
    let horizon = atmosphere.horizon_color.rgb;
    let ground = atmosphere.ground_color.rgb;

    // Rayleigh-like brightening toward the horizon.
    let up_t = pow(1.0 - max(up, 0.0), 4.0);
    var color = mix(zenith, horizon, up_t);
    if (up < 0.0) {
        // Compress the ground transition so the horizon stays crisp.
        let down_t = smoothstep(0.0, 0.35, -up);
        color = mix(color, ground, down_t);
    }
    // Thin haze band hugging the horizon. A higher camera sees through a
    // slightly wider band, so the terrain camera height is reused here.
    let camera_height = max(atmosphere.camera_origin.y, 0.0);
    let haze_falloff = mix(14.0, 10.0, clamp(camera_height / 4000.0, 0.0, 1.0));
    let haze = exp(-abs(up) * haze_falloff);
    color = mix(color, horizon, haze * 0.30);
    return color * max(atmosphere.params.z, 0.0);
}

fn sun_radiance(direction: vec3<f32>) -> vec3<f32> {
    let sun_raw = atmosphere.sun_direction.xyz;
    let sun_length_squared = dot(sun_raw, sun_raw);
    var sun_direction = vec3<f32>(0.0, 1.0, 0.0);
    if (sun_length_squared > 1e-12 && sun_length_squared < 3.0e38) {
        sun_direction = sun_raw * inverseSqrt(sun_length_squared);
    }
    let cos_theta = clamp(dot(direction, sun_direction), -1.0, 1.0);
    let phase = 0.35 * rayleigh_phase(cos_theta) + 0.8 * mie_phase(cos_theta);

    let disk_cos = clamp(atmosphere.sun_direction.w, -1.0, 1.0);
    let disk = smoothstep(disk_cos - 0.0008, disk_cos + 0.0008, cos_theta);
    // A narrow bright core plus a wider, weaker halo. Keeping the halo well
    // below the sRGB clipping point leaves the disk as the only saturated area.
    let glow = 0.18 * pow(max(cos_theta, 0.0), 24.0)
        + 0.35 * pow(max(cos_theta, 0.0), 512.0);

    // Low sun warms the glow without changing the disk colour.
    let horizon_fade = smoothstep(-0.05, 0.35, sun_direction.y);
    let tint = mix(vec3<f32>(1.0, 0.45, 0.22), vec3<f32>(1.0), horizon_fade);
    return atmosphere.sun_color.rgb * tint * (disk + glow * phase * 1.2);
}

@fragment
fn fs_main(input: SkyOutput) -> @location(0) vec4<f32> {
    let direction = view_ray(input.ndc);
    let color = sky_gradient(direction) + sun_radiance(direction);
    return vec4<f32>(max(color, vec3<f32>(0.0)), 1.0);
}
