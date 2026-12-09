//! PBR: Cook-Torrance GGX metallic/roughness, Schlick Fresnel and Smith
//! geometry, one directional light, CSM shadows and opt-in IBL.
//!
//! Material base colours arrive linear. If the material is still sRGB-encoded
//! (`params.z` = 1), the fragment shader decodes it exactly once with
//! `srgb_to_linear`. The shader always outputs linear radiance; the default
//! `Rgba8UnormSrgb` target performs the final sRGB encode when the subresource
//! is written. The opt-in HDR path renders this output into `Rgba16Float` and
//! applies an ACES tonemap. Both paths use the same shadow and IBL groups.
//!
//! Shadows: the frame uniform carries four light view-projections and their
//! view-space split distances. The fragment picks a cascade by linear view
//! depth, projects into the layered depth map and averages a 3×3 comparison
//! PCF. Only direct light is attenuated; ambient and emissive are untouched.
//!
//! IBL: group 1 carries nine L2 SH coefficients for diffuse irradiance and a
//! prefiltered Rgba16Float cubemap. `ibl.params.z` is 0 unless the frame opted
//! in; in that case the original constant-ambient expression is used and the
//! cubemap is never sampled.

struct FrameUniforms {
    view_proj: mat4x4<f32>,
    camera_position: vec4<f32>,
    light_direction: vec4<f32>,
    light_color: vec4<f32>,
    ambient: vec4<f32>,
    light_view_proj: array<mat4x4<f32>, 4>,
    cascade_splits: vec4<f32>,
    // x texel UV, y compare bias, z reserved, w cascade count.
    shadow_params: vec4<f32>,
};

@group(0) @binding(0)
var<uniform> frame: FrameUniforms;

@group(0) @binding(1)
var shadow_map: texture_depth_2d_array;

@group(0) @binding(2)
var shadow_sampler: sampler_comparison;

// Nine L2 coefficients, each in a 16-byte row (`w` is reserved). `params` is
// `(intensity, max cubemap mip, enabled, reserved)`.
struct IblUniforms {
    sh: array<vec4<f32>, 9>,
    params: vec4<f32>,
};

@group(1) @binding(0)
var<uniform> ibl: IblUniforms;

@group(1) @binding(1)
var env_cube: texture_cube<f32>;

@group(1) @binding(2)
var env_sampler: sampler;

struct VertexInput {
    @location(0) position: vec3<f32>,
    @location(1) normal: vec3<f32>,
    @location(2) uv: vec2<f32>,
    @location(3) model_0: vec4<f32>,
    @location(4) model_1: vec4<f32>,
    @location(5) model_2: vec4<f32>,
    @location(6) model_3: vec4<f32>,
    @location(7) normal_0: vec4<f32>,
    @location(8) normal_1: vec4<f32>,
    @location(9) normal_2: vec4<f32>,
    @location(10) base_color: vec4<f32>,
    @location(11) emissive: vec4<f32>,
    @location(12) params: vec4<f32>,
};

struct VertexOutput {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) world: vec3<f32>,
    @location(1) normal: vec3<f32>,
    @location(2) base_color: vec4<f32>,
    @location(3) emissive: vec4<f32>,
    @location(4) params: vec4<f32>,
};

@vertex
fn vs_main(input: VertexInput) -> VertexOutput {
    let model = mat4x4<f32>(
        input.model_0,
        input.model_1,
        input.model_2,
        input.model_3,
    );
    // Normal matrix is packed as columns of inverse-transpose(model.xyz).
    let normal_matrix = mat3x3<f32>(
        input.normal_0.xyz,
        input.normal_1.xyz,
        input.normal_2.xyz,
    );
    let world = model * vec4<f32>(input.position, 1.0);

    var output: VertexOutput;
    output.clip_position = frame.view_proj * world;
    output.world = world.xyz;
    output.normal = normal_matrix * input.normal;
    output.base_color = input.base_color;
    output.emissive = input.emissive;
    output.params = input.params;
    return output;
}

const PI: f32 = 3.141592653589793;

fn srgb_to_linear_channel(value: f32) -> f32 {
    let v = clamp(value, 0.0, 1.0);
    return select(v / 12.92, pow((v + 0.055) / 1.055, 2.4), v > 0.04045);
}

fn srgb_to_linear(rgb: vec3<f32>) -> vec3<f32> {
    return vec3<f32>(
        srgb_to_linear_channel(rgb.x),
        srgb_to_linear_channel(rgb.y),
        srgb_to_linear_channel(rgb.z),
    );
}

/// Trowbridge-Reitz/GGX normal distribution.
fn distribution_ggx(n_dot_h: f32, roughness: f32) -> f32 {
    let alpha = roughness * roughness;
    let alpha_sq = alpha * alpha;
    let denominator = n_dot_h * n_dot_h * (alpha_sq - 1.0) + 1.0;
    return alpha_sq / max(PI * denominator * denominator, 1e-6);
}

/// Schlick-GGX geometry term for one direction.
fn geometry_schlick_ggx(n_dot_direction: f32, roughness: f32) -> f32 {
    let r = roughness + 1.0;
    let k = (r * r) / 8.0;
    return n_dot_direction / max(n_dot_direction * (1.0 - k) + k, 1e-6);
}

/// Smith geometry: view and light terms multiplied.
fn geometry_smith(n_dot_v: f32, n_dot_l: f32, roughness: f32) -> f32 {
    return geometry_schlick_ggx(n_dot_v, roughness)
        * geometry_schlick_ggx(n_dot_l, roughness);
}

/// Schlick Fresnel over the half-vector.
fn fresnel_schlick(cos_theta: f32, f0: vec3<f32>) -> vec3<f32> {
    let one_minus_cos = clamp(1.0 - cos_theta, 0.0, 1.0);
    return f0 + (vec3<f32>(1.0) - f0) * pow(one_minus_cos, 5.0);
}

// Real L2 spherical-harmonic basis constants. Coefficient order matches
// `ibl::Sh9`: Y00, Y1-1(y), Y10(z), Y11(x), Y2-2(xy), Y2-1(yz), Y20,
// Y21(xz), Y22(x²-y²).
const SH_Y00: f32 = 0.2820948;
const SH_Y1: f32 = 0.48860252;
const SH_Y2_XY: f32 = 1.0925484;
const SH_Y2_Z: f32 = 0.31539157;
const SH_Y2_XY2: f32 = 0.5462742;

/// SH9 irradiance for a unit normal: Lambert convolution factors are π for
/// band 0, 2π/3 for band 1 and π/4 for band 2.
fn sh_irradiance(n: vec3<f32>) -> vec3<f32> {
    let x = n.x;
    let y = n.y;
    let z = n.z;
    var result = ibl.sh[0].xyz * (PI * SH_Y00);
    result += ibl.sh[1].xyz * (2.0 * PI / 3.0 * SH_Y1 * y);
    result += ibl.sh[2].xyz * (2.0 * PI / 3.0 * SH_Y1 * z);
    result += ibl.sh[3].xyz * (2.0 * PI / 3.0 * SH_Y1 * x);
    result += ibl.sh[4].xyz * (PI / 4.0 * SH_Y2_XY * x * y);
    result += ibl.sh[5].xyz * (PI / 4.0 * SH_Y2_XY * y * z);
    result += ibl.sh[6].xyz * (PI / 4.0 * SH_Y2_Z * (3.0 * z * z - 1.0));
    result += ibl.sh[7].xyz * (PI / 4.0 * SH_Y2_XY * x * z);
    result += ibl.sh[8].xyz * (PI / 4.0 * SH_Y2_XY2 * (x * x - y * y));
    return max(result, vec3<f32>(0.0));
}

/// Karis analytic split-sum approximation of the environment BRDF. The CPU
/// mirror lives in `ibl::brdf_approx`.
fn brdf_approx(f0: vec3<f32>, roughness: f32, n_dot_v: f32) -> vec3<f32> {
    let c0 = vec4<f32>(-1.0, -0.0275, -0.572, 0.022);
    let c1 = vec4<f32>(1.0, 0.0425, 1.04, -0.04);
    let r = roughness * c0 + c1;
    let a004 = min(r.x * r.x, exp2(-9.28 * n_dot_v)) * r.x + r.y;
    let ab = vec2<f32>(-1.04, 1.04) * a004 + vec2<f32>(r.z, r.w);
    return f0 * ab.x + vec3<f32>(ab.y);
}

/// Cascade whose far split is the first one beyond `view_depth`.
///
/// Returns -1 when shadows are disabled. Unused uniform slots repeat `far`, so
/// the fallback to the last active cascade is always valid.
fn shadow_cascade(view_depth: f32) -> i32 {
    let count = i32(frame.shadow_params.w);
    if (count <= 0) {
        return -1;
    }
    var cascade = count - 1;
    for (var i = 0; i < 4; i = i + 1) {
        if (i < count && view_depth < frame.cascade_splits[i]) {
            cascade = i;
            break;
        }
    }
    return cascade;
}

/// 3x3 comparison PCF at one world position.
///
/// Front-face culling in the depth pass stores back faces; the receiver bias
/// below handles thin/open geometry and grazing light. A point outside the
/// cascade is treated as fully lit so the map edge never darkens the frame.
fn shadow_visibility(world: vec3<f32>, n_dot_l: f32) -> f32 {
    let count = i32(frame.shadow_params.w);
    if (count <= 0) {
        return 1.0;
    }
    // `w` of a DirectX/WebGPU perspective clip position is linear view depth.
    let view_clip = frame.view_proj * vec4<f32>(world, 1.0);
    let cascade = shadow_cascade(view_clip.w);
    if (cascade < 0) {
        return 1.0;
    }
    let light_clip = frame.light_view_proj[cascade] * vec4<f32>(world, 1.0);
    if (light_clip.w <= 1e-6) {
        return 1.0;
    }
    let ndc = light_clip.xyz / light_clip.w;
    let uv = vec2<f32>(ndc.x * 0.5 + 0.5, 0.5 - ndc.y * 0.5);
    if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) {
        return 1.0;
    }
    let texel = frame.shadow_params.x;
    let slope = clamp(1.0 - n_dot_l, 0.0, 1.0);
    let bias = frame.shadow_params.y * (1.0 + 2.0 * slope);
    let reference = ndc.z - bias;
    var sum = 0.0;
    for (var y = -1; y <= 1; y = y + 1) {
        for (var x = -1; x <= 1; x = x + 1) {
            let offset = vec2<f32>(f32(x), f32(y)) * texel;
            sum = sum + textureSampleCompare(
                shadow_map,
                shadow_sampler,
                uv + offset,
                cascade,
                reference,
            );
        }
    }
    return sum / 9.0;
}

@fragment
fn fs_main(input: VertexOutput) -> @location(0) vec4<f32> {
    // Opt-in alpha test. `params.w == 0` keeps the original opaque path
    // byte-identical; the depth prepass uses the same cutoff in `fs_depth`.
    if (input.params.w > 0.0 && input.base_color.a < input.params.w) {
        discard;
    }
    // Linear material colour; decode only when the CPU marked it as sRGB.
    var base = input.base_color;
    if (input.params.z > 0.5) {
        base = vec4<f32>(srgb_to_linear(base.rgb), base.a);
    }
    let albedo = max(base.rgb, vec3<f32>(0.0));
    let metallic = clamp(input.params.x, 0.0, 1.0);
    let roughness = clamp(input.params.y, 0.04, 1.0);

    let normal_length = length(input.normal);
    var n = vec3<f32>(0.0, 1.0, 0.0);
    if (normal_length > 1e-6) {
        n = input.normal / normal_length;
    }
    let to_camera = frame.camera_position.xyz - input.world;
    let view_length = length(to_camera);
    var v = vec3<f32>(0.0, 0.0, 1.0);
    if (view_length > 1e-6) {
        v = to_camera / view_length;
    }
    let l = normalize(frame.light_direction.xyz);
    let h = normalize(v + l);

    let n_dot_l = max(dot(n, l), 0.0);
    let n_dot_v = max(dot(n, v), 1e-4);
    let n_dot_h = max(dot(n, h), 0.0);
    let h_dot_v = max(dot(h, v), 0.0);

    let f0 = mix(vec3<f32>(0.04), albedo, metallic);
    let fresnel = fresnel_schlick(h_dot_v, f0);
    let distribution = distribution_ggx(n_dot_h, roughness);
    let geometry = geometry_smith(n_dot_v, n_dot_l, roughness);
    let specular = (distribution * geometry * fresnel)
        / max(4.0 * n_dot_v * n_dot_l, 1e-4);

    // Energy not reflected specularly is available for diffuse.
    let diffuse_weight = (vec3<f32>(1.0) - fresnel) * (1.0 - metallic);
    let radiance = frame.light_color.rgb;
    let visibility = shadow_visibility(input.world, n_dot_l);
    let direct = (diffuse_weight * albedo / PI + specular) * radiance * n_dot_l * visibility;

    // Opt-in IBL replaces the constant-ambient term. The disabled branch is
    // byte-for-byte the original expression, so callers that never pass an
    // Ibl keep pixel-identical output.
    var ambient = albedo * frame.ambient.rgb;
    if (ibl.params.z > 0.5) {
        let intensity = ibl.params.x;
        let irradiance = sh_irradiance(n) * intensity;
        let fresnel_ibl = fresnel_schlick(n_dot_v, f0);
        let diffuse_weight_ibl = (vec3<f32>(1.0) - fresnel_ibl) * (1.0 - metallic);
        let diffuse_ibl = diffuse_weight_ibl * albedo / PI * irradiance;
        // Roughness selects a prefiltered mip. The CPU bake maps mip 0 to a
        // mirror and the last mip to roughness 1.
        let max_mip = max(ibl.params.y, 0.0);
        let mip = clamp(roughness, 0.04, 1.0) * max_mip;
        let reflected = reflect(-v, n);
        let specular_ibl = textureSampleLevel(env_cube, env_sampler, reflected, mip).rgb
            * brdf_approx(f0, roughness, n_dot_v) * intensity;
        ambient = diffuse_ibl + specular_ibl;
    }
    let color = direct + ambient + max(input.emissive.rgb, vec3<f32>(0.0));

    // Linear output. The sRGB target decides the final encoding; an HDR target
    // plus ACES tonemap is the opt-in path. Both use the same shadow lookup.
    return vec4<f32>(color, 1.0);
}

// Depth-only prepass entry. Same vertex positions and the same alpha cutoff as
// `fs_main`; the pipeline has no colour targets and writes depth with
// `LessEqual`. `params.w == 0` disables the test, so opaque frames match the
// colour pass exactly.
@fragment
fn fs_depth(input: VertexOutput) {
    if (input.params.w > 0.0 && input.base_color.a < input.params.w) {
        discard;
    }
}
