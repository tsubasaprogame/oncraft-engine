// Terrain splat shading for the first GPU terrain slice.
//
// Vertex positions are chunk-local metres. Each draw supplies a camera-relative
// translation (chunk origin minus camera origin) as an instance attribute; the
// vertex shader adds it before applying the camera-relative view-projection.
// The shader never reconstructs an absolute world-space f32 position, so a
// 16 km world does not lose precision in the vertex stage.
//
// Albedo can come from four tiling RGBA8 sRGB layers in one texture array.
// `params.w` selects that path; when it is 0 the shader uses the original
// colour-only splat formula. The texture array is always bound: without a
// caller material it is a white 1x1x4 fallback, so the bind group stays valid
// and the colour-only result is unchanged.
//
// Optional RGBA8 tangent-space normal maps occupy the same four layers and are
// sampled with the same tiled UV. `terrain.ambient.w = 1` enables the
// perturbation; the tangent frame is derived from screen-space derivatives of
// the camera-relative position and UV, so the 48-byte vertex layout is
// unchanged. When the flag is 0 the geometric normal is used exactly and the
// original arithmetic is preserved. There is no SSAO sampling here.
//
// Lighting has two branches. The default (`light_direction.w = 0`) is the
// original simplified model: one directional light, constant ambient and a
// small roughness-driven Blinn specular. With `light_direction.w = 1` the
// fragment uses the same Cook-Torrance GGX/Schlick/Smith direct light as
// `pbr.wgsl`, SH9 diffuse ambient and, when group 3 carries an enabled bake,
// prefiltered specular with the Karis analytic BRDF. Group 3 is always bound;
// without IBL it is a zero uniform plus a 1x1x6 zero cubemap.
//
// Opt-in cascaded self-shadows live in group 1: four camera-relative light
// view-projections, view-space splits, a forward axis, texel size, receiver
// bias and the active cascade count. Group 1 is always bound; the unshadowed
// path uses a 1x1x1 fallback with cascade count 0 and keeps the original
// arithmetic. Only direct light is attenuated; ambient stays unshadowed. There
// is no SSAO sampling here. Output is linear radiance; the
// default `Rgba8UnormSrgb` target encodes it, while the opt-in HDR path writes
// `Rgba16Float` and lets the existing tonemap handle it.

struct TerrainUniforms {
    view_proj: mat4x4<f32>,
    // World-space camera origin. Only used for a subtle height tint.
    camera_origin: vec4<f32>,
    // xyz light direction, w = 1 when the PBR lighting branch is selected.
    light_direction: vec4<f32>,
    light_color: vec4<f32>,
    ambient: vec4<f32>,
    sand: vec4<f32>,
    grass: vec4<f32>,
    rock: vec4<f32>,
    snow: vec4<f32>,
    // x roughness, y uv scale, z height scale in metres, w texture flag.
    params: vec4<f32>,
};

@group(0) @binding(0)
var<uniform> terrain: TerrainUniforms;

// Layers: sand, grass, rock, snow. The sampler repeats and filters linearly.
@group(0) @binding(1)
var terrain_albedo: texture_2d_array<f32>;
@group(0) @binding(2)
var terrain_albedo_sampler: sampler;

// Optional tangent-space detail normals, same sand/grass/rock/snow order as
// the albedo array. The group is always complete: without caller normal maps
// the renderer binds a flat 1x1x4 array and `terrain.ambient.w = 0` keeps the
// geometric normal exactly.
@group(0) @binding(3)
var terrain_normals: texture_2d_array<f32>;
@group(0) @binding(4)
var terrain_normal_sampler: sampler;

// Terrain self-shadow cascade data. The layout matches `TerrainShadowUniform`:
// four light view-projection matrices, one split vec4, the camera-relative
// forward axis, then `(texel_uv, depth_bias, reserved, cascade_count)`.
struct TerrainShadowUniforms {
    light_view_proj: array<mat4x4<f32>, 4>,
    cascade_splits: vec4<f32>,
    forward: vec4<f32>,
    params: vec4<f32>,
};

@group(1) @binding(0)
var<uniform> terrain_shadow: TerrainShadowUniforms;
@group(1) @binding(1)
var terrain_shadow_map: texture_depth_2d_array;
@group(1) @binding(2)
var terrain_shadow_sampler: sampler_comparison;

// Opt-in outdoor atmosphere. The renderer always binds this group; when
// `params.w = 0` the fog branch returns the pre-atmosphere colour unchanged.
// Layout matches `AtmosphereUniform` in `atmosphere.rs`.
struct AtmosphereUniforms {
    inverse_view_projection: mat4x4<f32>,
    camera_origin: vec4<f32>,
    sun_direction: vec4<f32>,
    sun_color: vec4<f32>,
    zenith_color: vec4<f32>,
    horizon_color: vec4<f32>,
    ground_color: vec4<f32>,
    fog_color: vec4<f32>,
    // x fog density, y height falloff, z sky intensity, w enabled.
    params: vec4<f32>,
};

@group(2) @binding(0)
var<uniform> atmosphere: AtmosphereUniforms;

// Group 3 is the same IBL block PBR binds in its group 1. `params` is
// `(intensity, max cubemap mip, enabled, reserved)`. Without a caller bake the
// renderer binds a zero block and a 1x1x6 zero cubemap, so `params.z = 0`
// keeps the constant-ambient branch and the cubemap is never sampled.
struct IblUniforms {
    sh: array<vec4<f32>, 9>,
    params: vec4<f32>,
};

@group(3) @binding(0)
var<uniform> terrain_ibl: IblUniforms;
@group(3) @binding(1)
var terrain_env_cube: texture_cube<f32>;
@group(3) @binding(2)
var terrain_env_sampler: sampler;

struct VertexInput {
    @location(0) position: vec3<f32>,
    @location(1) normal: vec3<f32>,
    @location(2) uv: vec2<f32>,
    @location(3) splat: vec4<f32>,
    @location(4) translation: vec4<f32>,
};

struct VertexOutput {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) normal: vec3<f32>,
    @location(1) uv: vec2<f32>,
    @location(2) splat: vec4<f32>,
    @location(3) relative_position: vec3<f32>,
};

@vertex
fn vs_main(input: VertexInput) -> VertexOutput {
    var output: VertexOutput;
    let relative_position = input.position + input.translation.xyz;
    output.clip_position = terrain.view_proj * vec4<f32>(relative_position, 1.0);
    output.normal = input.normal;
    output.uv = input.uv * terrain.params.y;
    output.splat = max(input.splat, vec4<f32>(0.0));
    output.relative_position = relative_position;
    return output;
}

const PI: f32 = 3.141592653589793;

// Cook-Torrance terms below mirror `pbr.wgsl` exactly; keep them in sync when
// tuning the PBR baseline.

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
// Y21(xz), Y22(x²-y²). The convolution factors are the same as `pbr.wgsl`.
const SH_Y00: f32 = 0.2820948;
const SH_Y1: f32 = 0.48860252;
const SH_Y2_XY: f32 = 1.0925484;
const SH_Y2_Z: f32 = 0.31539157;
const SH_Y2_XY2: f32 = 0.5462742;

/// SH9 irradiance for a unit normal.
fn sh_irradiance(n: vec3<f32>) -> vec3<f32> {
    let x = n.x;
    let y = n.y;
    let z = n.z;
    var result = terrain_ibl.sh[0].xyz * (PI * SH_Y00);
    result += terrain_ibl.sh[1].xyz * (2.0 * PI / 3.0 * SH_Y1 * y);
    result += terrain_ibl.sh[2].xyz * (2.0 * PI / 3.0 * SH_Y1 * z);
    result += terrain_ibl.sh[3].xyz * (2.0 * PI / 3.0 * SH_Y1 * x);
    result += terrain_ibl.sh[4].xyz * (PI / 4.0 * SH_Y2_XY * x * y);
    result += terrain_ibl.sh[5].xyz * (PI / 4.0 * SH_Y2_XY * y * z);
    result += terrain_ibl.sh[6].xyz * (PI / 4.0 * SH_Y2_Z * (3.0 * z * z - 1.0));
    result += terrain_ibl.sh[7].xyz * (PI / 4.0 * SH_Y2_XY * x * z);
    result += terrain_ibl.sh[8].xyz * (PI / 4.0 * SH_Y2_XY2 * (x * x - y * y));
    return max(result, vec3<f32>(0.0));
}

/// Karis analytic split-sum approximation of the environment BRDF. Mirrors
/// `pbr.wgsl` and `ibl::brdf_approx`.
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
/// Returns -1 when sampling is disabled (`count == 0`), the fragment is behind
/// the camera, or it lies beyond the last split. Unused uniform slots repeat the
/// final split, so the loop stays bounded by the same four entries as PBR.
fn shadow_cascade(view_depth: f32) -> i32 {
    let count = i32(terrain_shadow.params.w);
    if (count <= 0) {
        return -1;
    }
    if (view_depth < 0.0 || view_depth > terrain_shadow.cascade_splits[count - 1]) {
        return -1;
    }
    for (var i = 0; i < 4; i = i + 1) {
        if (i < count && view_depth < terrain_shadow.cascade_splits[i]) {
            return i;
        }
    }
    return -1;
}

/// 3x3 comparison PCF at one camera-relative position.
///
/// The light matrix was built with the eye at the origin, so the same relative
/// position used by the colour shader is the correct input here. A point
/// outside the cascade is fully lit so the map edge never darkens the frame.
fn shadow_visibility(relative_position: vec3<f32>, n_dot_l: f32) -> f32 {
    let count = i32(terrain_shadow.params.w);
    if (count <= 0) {
        return 1.0;
    }
    let view_depth = dot(relative_position, terrain_shadow.forward.xyz);
    let cascade = shadow_cascade(view_depth);
    if (cascade < 0) {
        return 1.0;
    }
    let light_clip = terrain_shadow.light_view_proj[cascade] * vec4<f32>(relative_position, 1.0);
    if (light_clip.w <= 1e-6) {
        return 1.0;
    }
    let ndc = light_clip.xyz / light_clip.w;
    let uv = vec2<f32>(ndc.x * 0.5 + 0.5, 0.5 - ndc.y * 0.5);
    if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) {
        return 1.0;
    }
    if (ndc.z < 0.0 || ndc.z > 1.0) {
        return 1.0;
    }
    let texel = terrain_shadow.params.x;
    let slope = clamp(1.0 - n_dot_l, 0.0, 1.0);
    let bias = terrain_shadow.params.y * (1.0 + 2.0 * slope);
    let reference = ndc.z - bias;
    var sum = 0.0;
    for (var y = -1; y <= 1; y = y + 1) {
        for (var x = -1; x <= 1; x = x + 1) {
            let offset = vec2<f32>(f32(x), f32(y)) * texel;
            sum = sum + textureSampleCompare(
                terrain_shadow_map,
                terrain_shadow_sampler,
                uv + offset,
                cascade,
                reference,
            );
        }
    }
    let sampled = sum / 9.0;
    // `params.z` scales how much direct light a fully shadowed receiver loses.
    // Defaults to 1.0; lower values keep the shadow visible without crushing
    // the scene. Ambient is never attenuated.
    return mix(1.0, sampled, clamp(terrain_shadow.params.z, 0.0, 1.0));
}

/// Decode an RGBA8 tangent-space normal sample: `0.5 + 0.5 * n -> n`.
fn decode_tangent_normal(sample: vec3<f32>) -> vec3<f32> {
    return sample * 2.0 - vec3<f32>(1.0);
}

/// Build a world-axis-aligned tangent frame from screen-space derivatives.
///
/// Terrain has no vertex tangents and the vertex layout stays 48 bytes. The
/// position and UV are linear across a triangle, so `dp/dx`, `dp/dy`, `duv/dx`
/// and `duv/dy` recover the tangent and bitangent without new attributes.
/// Degenerate UVs or a normal-parallel tangent fall back to an arbitrary but
/// stable frame; callers guard the final perturbed normal against NaN.
fn tangent_basis(normal: vec3<f32>, position: vec3<f32>, uv: vec2<f32>) -> mat3x3<f32> {
    let position_dx = dpdx(position);
    let position_dy = dpdy(position);
    let uv_dx = dpdx(uv);
    let uv_dy = dpdy(uv);
    let determinant = uv_dx.x * uv_dy.y - uv_dy.x * uv_dx.y;
    if (abs(determinant) > 1e-10) {
        let tangent_raw = (position_dx * uv_dy.y - position_dy * uv_dx.y) / determinant;
        let tangent_length = length(tangent_raw);
        if (tangent_length > 1e-8) {
            let tangent_unit = tangent_raw / tangent_length;
            // Gram-Schmidt against the geometric normal keeps the frame
            // orthonormal even when the UV tangent is not exactly tangential.
            let projected = tangent_unit - normal * dot(normal, tangent_unit);
            let projected_length = length(projected);
            if (projected_length > 1e-8) {
                let tangent = projected / projected_length;
                return mat3x3<f32>(tangent, cross(normal, tangent), normal);
            }
        }
    }
    let reference = select(
        vec3<f32>(0.0, 1.0, 0.0),
        vec3<f32>(1.0, 0.0, 0.0),
        abs(normal.y) > 0.99,
    );
    let tangent = normalize(cross(reference, normal));
    return mat3x3<f32>(tangent, cross(normal, tangent), normal);
}

/// Exponential height fog toward the atmosphere fog colour.
///
/// `relative_position` is camera-relative metres, so its length is the camera
/// distance and the eye sits at the origin. Density is evaluated at the camera
/// and at the fragment using the same settings; `params.w = 0` returns the
/// input colour untouched, which keeps frames without atmosphere identical to
/// the original shader.
fn atmosphere_fog(color: vec3<f32>, relative_position: vec3<f32>) -> vec3<f32> {
    if (atmosphere.params.w < 0.5) {
        return color;
    }
    let distance = length(relative_position);
    let density = max(atmosphere.params.x, 0.0);
    let falloff = max(atmosphere.params.y, 0.0);
    let camera_height = atmosphere.camera_origin.y;
    let world_height = camera_height + relative_position.y;
    let density_at_camera = exp(-falloff * max(camera_height, 0.0));
    let density_at_fragment = exp(-falloff * max(world_height, 0.0));
    let average_density = 0.5 * (density_at_camera + density_at_fragment);
    let optical_depth = density * distance * average_density;
    let fog_amount = clamp(1.0 - exp(-max(optical_depth, 0.0)), 0.0, 1.0);
    return mix(color, atmosphere.fog_color.rgb, fog_amount);
}

@fragment
fn fs_main(input: VertexOutput) -> @location(0) vec4<f32> {
    var geometric_normal = vec3<f32>(0.0, 1.0, 0.0);
    let normal_length = length(input.normal);
    if (normal_length > 1e-6) {
        geometric_normal = input.normal / normal_length;
    }

    // Four linear splat colours. Weights are normalized by terrain core.
    // Sampling happens outside the branch so derivatives are uniform even if a
    // backend does not see the uniform-buffer flag as uniform control flow.
    let weights = input.splat;
    let weight_total = weights.x + weights.y + weights.z + weights.w;
    let sand_sample = textureSample(terrain_albedo, terrain_albedo_sampler, input.uv, 0).rgb;
    let grass_sample = textureSample(terrain_albedo, terrain_albedo_sampler, input.uv, 1).rgb;
    let rock_sample = textureSample(terrain_albedo, terrain_albedo_sampler, input.uv, 2).rgb;
    let snow_sample = textureSample(terrain_albedo, terrain_albedo_sampler, input.uv, 3).rgb;
    // Normal samples stay in the same order and tiling as the albedo layers.
    let sand_normal = decode_tangent_normal(
        textureSample(terrain_normals, terrain_normal_sampler, input.uv, 0).rgb,
    );
    let grass_normal = decode_tangent_normal(
        textureSample(terrain_normals, terrain_normal_sampler, input.uv, 1).rgb,
    );
    let rock_normal = decode_tangent_normal(
        textureSample(terrain_normals, terrain_normal_sampler, input.uv, 2).rgb,
    );
    let snow_normal = decode_tangent_normal(
        textureSample(terrain_normals, terrain_normal_sampler, input.uv, 3).rgb,
    );

    var albedo = terrain.sand.rgb * weights.x
        + terrain.grass.rgb * weights.y
        + terrain.rock.rgb * weights.z
        + terrain.snow.rgb * weights.w;
    if (terrain.params.w >= 0.5) {
        // Apply the matching tint per layer, blend by splat weight and
        // normalize by the total weight. Splat weights normally sum to one;
        // normalization keeps the result stable if a mesh is packed with a
        // different convention.
        let textured = sand_sample * terrain.sand.rgb * weights.x
            + grass_sample * terrain.grass.rgb * weights.y
            + rock_sample * terrain.rock.rgb * weights.z
            + snow_sample * terrain.snow.rgb * weights.w;
        albedo = textured / max(weight_total, 1e-6);
    }

    // Detail normals are opt-in. `ambient.w = 0` keeps the geometric normal
    // exactly, so the default pixel arithmetic is unchanged. The blended
    // tangent-space normal is decoded per layer, normalized, transformed into
    // the camera-relative/world frame and guarded against NaN/zero length.
    var shading_normal = geometric_normal;
    if (terrain.ambient.w > 0.5) {
        let blended_normal = sand_normal * weights.x
            + grass_normal * weights.y
            + rock_normal * weights.z
            + snow_normal * weights.w;
        let tangent_normal_raw = blended_normal / max(weight_total, 1e-6);
        let tangent_normal_length = length(tangent_normal_raw);
        var tangent_normal = vec3<f32>(0.0, 0.0, 1.0);
        if (tangent_normal_length > 1e-6 && tangent_normal_length < 1e6) {
            tangent_normal = tangent_normal_raw / tangent_normal_length;
        }
        let basis = tangent_basis(geometric_normal, input.relative_position, input.uv);
        let perturbed = basis * tangent_normal;
        let perturbed_length = length(perturbed);
        if (perturbed_length > 1e-6 && perturbed_length < 1e6) {
            shading_normal = perturbed / perturbed_length;
        }
    }

    let light = normalize(terrain.light_direction.xyz);
    let n_dot_l = max(dot(shading_normal, light), 0.0);
    let to_camera = -input.relative_position;
    let view_length = length(to_camera);
    var view = vec3<f32>(0.0, 0.0, 1.0);
    if (view_length > 1e-6) {
        view = to_camera / view_length;
    }

    var color: vec3<f32>;
    if (terrain.light_direction.w > 0.5) {
        // PBR branch: Cook-Torrance direct light, then constant ambient or IBL.
        // The light colour is already premultiplied by intensity on the CPU.
        let roughness = clamp(terrain.params.x, 0.04, 1.0);
        let n_dot_v = max(dot(shading_normal, view), 1e-4);
        let half_vector = normalize(view + light);
        let n_dot_h = max(dot(shading_normal, half_vector), 0.0);
        let h_dot_v = max(dot(half_vector, view), 0.0);
        let f0 = vec3<f32>(0.04);
        let fresnel = fresnel_schlick(h_dot_v, f0);
        let distribution = distribution_ggx(n_dot_h, roughness);
        let geometry = geometry_smith(n_dot_v, n_dot_l, roughness);
        let specular = (distribution * geometry * fresnel)
            / max(4.0 * n_dot_v * n_dot_l, 1e-4);
        let diffuse_weight = vec3<f32>(1.0) - fresnel;
        var direct = (diffuse_weight * albedo / PI + specular)
            * terrain.light_color.rgb * n_dot_l;

        // Terrain self-shadow visibility attenuates direct light only,
        // matching PBR. Ambient and IBL stay unshadowed.
        if (terrain_shadow.params.w > 0.0) {
            let visibility = shadow_visibility(input.relative_position, n_dot_l);
            direct = direct * visibility;
        }

        var ambient = albedo * terrain.ambient.rgb;
        if (terrain_ibl.params.z > 0.5) {
            let intensity = terrain_ibl.params.x;
            let irradiance = sh_irradiance(shading_normal) * intensity;
            let fresnel_ibl = fresnel_schlick(n_dot_v, f0);
            let diffuse_weight_ibl = vec3<f32>(1.0) - fresnel_ibl;
            let diffuse_ibl = diffuse_weight_ibl * albedo / PI * irradiance;
            // Roughness selects a prefiltered mip; the CPU bake maps mip 0 to
            // a mirror and the last mip to roughness 1.
            let max_mip = max(terrain_ibl.params.y, 0.0);
            let mip = roughness * max_mip;
            let reflected = reflect(-view, shading_normal);
            let specular_ibl = textureSampleLevel(
                terrain_env_cube,
                terrain_env_sampler,
                reflected,
                mip,
            ).rgb * brdf_approx(f0, roughness, n_dot_v) * intensity;
            ambient = diffuse_ibl + specular_ibl;
        }
        color = direct + ambient;
    } else {
        // Original simplified lighting. Keep this branch byte-for-byte
        // equivalent to the pre-IBL shader; only direct light is shadowed.
        var direct = albedo * terrain.light_color.rgb * n_dot_l;
        let ambient = albedo * terrain.ambient.rgb;

        // A small Blinn specular keeps wet rock/snow from looking completely
        // flat; roughness only changes the exponent and strength.
        let half_vector = normalize(view + light);
        let gloss = 1.0 - clamp(terrain.params.x, 0.04, 1.0);
        let specular_power = 8.0 + 56.0 * gloss;
        let specular_strength = (0.015 + 0.035 * gloss) * n_dot_l;
        var specular = terrain.light_color.rgb
            * pow(max(dot(shading_normal, half_vector), 0.0), specular_power)
            * specular_strength;

        if (terrain_shadow.params.w > 0.0) {
            let visibility = shadow_visibility(input.relative_position, n_dot_l);
            direct = direct * visibility;
            specular = specular * visibility;
        }

        // Subtle slope/height shaping: steeper faces darken a little, high
        // ground picks up a faint uplift. This is not a second lighting model
        // and does not replace the splat weights.
        let slope = clamp(1.0 - geometric_normal.y, 0.0, 1.0);
        let height_scale = max(terrain.params.z, 1.0);
        let world_height = input.relative_position.y + terrain.camera_origin.y;
        let height01 = clamp(world_height / height_scale, 0.0, 1.0);
        let slope_shade = 1.0 - 0.18 * slope;
        let height_shade = 0.95 + 0.05 * smoothstep(0.0, 1.0, height01);
        color = (direct + ambient + specular) * slope_shade * height_shade;
    }

    return vec4<f32>(atmosphere_fog(color, input.relative_position), 1.0);
}
