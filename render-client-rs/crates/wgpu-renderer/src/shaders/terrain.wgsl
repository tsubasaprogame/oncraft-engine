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
// Lighting is deliberately simple: the same directional light and ambient
// colour as the PBR frame plus a small roughness-driven specular lobe. Opt-in
// cascaded self-shadows live in group 1: four camera-relative light
// view-projections, view-space splits, a forward axis, texel size, receiver
// bias and the active cascade count. Group 1 is always bound; the unshadowed
// path uses a 1x1x1 fallback with cascade count 0 and keeps the original
// arithmetic byte-for-byte. Only direct light is attenuated; ambient stays
// unshadowed. There is no IBL or SSAO sampling here. Output is linear radiance;
// the default `Rgba8UnormSrgb` target encodes it, while the opt-in HDR path
// writes `Rgba16Float` and lets the existing tonemap handle it.

struct TerrainUniforms {
    view_proj: mat4x4<f32>,
    // World-space camera origin. Only used for a subtle height tint.
    camera_origin: vec4<f32>,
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
    return sum / 9.0;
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
    var normal = vec3<f32>(0.0, 1.0, 0.0);
    let normal_length = length(input.normal);
    if (normal_length > 1e-6) {
        normal = input.normal / normal_length;
    }

    // Four linear splat colours. Weights are normalized by terrain core.
    // Sampling happens outside the branch so derivatives are uniform even if a
    // backend does not see the uniform-buffer flag as uniform control flow.
    let weights = input.splat;
    let sand_sample = textureSample(terrain_albedo, terrain_albedo_sampler, input.uv, 0).rgb;
    let grass_sample = textureSample(terrain_albedo, terrain_albedo_sampler, input.uv, 1).rgb;
    let rock_sample = textureSample(terrain_albedo, terrain_albedo_sampler, input.uv, 2).rgb;
    let snow_sample = textureSample(terrain_albedo, terrain_albedo_sampler, input.uv, 3).rgb;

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
        let weight_total = weights.x + weights.y + weights.z + weights.w;
        albedo = textured / max(weight_total, 1e-6);
    }

    let light = normalize(terrain.light_direction.xyz);
    let n_dot_l = max(dot(normal, light), 0.0);
    var direct = albedo * terrain.light_color.rgb * n_dot_l;
    let ambient = albedo * terrain.ambient.rgb;

    // Camera-relative positions put the eye at the origin. A small Blinn
    // specular keeps wet rock/snow from looking completely flat; roughness
    // only changes the exponent and strength.
    let to_camera = -input.relative_position;
    let view_length = length(to_camera);
    var view = vec3<f32>(0.0, 0.0, 1.0);
    if (view_length > 1e-6) {
        view = to_camera / view_length;
    }
    let half_vector = normalize(view + light);
    let gloss = 1.0 - clamp(terrain.params.x, 0.04, 1.0);
    let specular_power = 8.0 + 56.0 * gloss;
    let specular_strength = (0.015 + 0.035 * gloss) * n_dot_l;
    var specular = terrain.light_color.rgb
        * pow(max(dot(normal, half_vector), 0.0), specular_power)
        * specular_strength;

    // Only direct light is attenuated. Ambient stays unshadowed, matching the
    // PBR shader. The disabled branch is exactly the old expression, so frames
    // without shadows stay pixel-identical.
    if (terrain_shadow.params.w > 0.0) {
        let visibility = shadow_visibility(input.relative_position, n_dot_l);
        direct = direct * visibility;
        specular = specular * visibility;
    }

    // Subtle slope/height shaping: steeper faces darken a little, high ground
    // picks up a faint uplift. This is not a second lighting model and does
    // not replace the splat weights; it only breaks up flat single-colour
    // chunks until textures and real CSM/SSAO land.
    let slope = clamp(1.0 - normal.y, 0.0, 1.0);
    let height_scale = max(terrain.params.z, 1.0);
    let world_height = input.relative_position.y + terrain.camera_origin.y;
    let height01 = clamp(world_height / height_scale, 0.0, 1.0);
    let slope_shade = 1.0 - 0.18 * slope;
    let height_shade = 0.95 + 0.05 * smoothstep(0.0, 1.0, height01);

    let color = (direct + ambient + specular) * slope_shade * height_shade;
    return vec4<f32>(atmosphere_fog(color, input.relative_position), 1.0);
}
