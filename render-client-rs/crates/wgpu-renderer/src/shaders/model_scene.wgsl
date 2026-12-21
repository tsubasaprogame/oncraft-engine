// Static imported-model scene: one directional light and the core glTF
// metallic-roughness material (base-colour, normal, metallic-roughness,
// occlusion and emissive textures) with opaque/mask/blend alpha and
// double-sided rendering. The renderer supplies a camera-relative
// view-projection and a shared depth attachment, so imported meshes
// depth-test against the rest of the frame.

struct Frame {
    view_proj: mat4x4<f32>,
    camera_position: vec4<f32>,
    light_direction: vec4<f32>,
    light_color: vec4<f32>,
    ambient: vec4<f32>,
    // World-space translation applied to every imported draw. The renderer
    // sets `-eye` for a camera-relative `CameraFrame`; the scene stays
    // authored in world space.
    scene_translation: vec4<f32>,
    // Shared CSM cascades in the same render space as `view_proj`.
    light_view_proj: array<mat4x4<f32>, 4>,
    cascade_splits: vec4<f32>,
    // x texel in UV units, y receiver compare bias, z reserved, w active
    // cascade count (`0` disables sampling).
    shadow_params: vec4<f32>,
};

@group(0) @binding(0) var<uniform> frame: Frame;
@group(0) @binding(1) var shadow_map: texture_depth_2d_array;
@group(0) @binding(2) var shadow_sampler: sampler_comparison;

@group(1) @binding(0) var base_texture: texture_2d<f32>;
@group(1) @binding(1) var base_sampler: sampler;
@group(1) @binding(2) var normal_texture: texture_2d<f32>;
@group(1) @binding(3) var normal_sampler: sampler;
@group(1) @binding(4) var metallic_roughness_texture: texture_2d<f32>;
@group(1) @binding(5) var metallic_roughness_sampler: sampler;
@group(1) @binding(6) var occlusion_texture: texture_2d<f32>;
@group(1) @binding(7) var occlusion_sampler: sampler;
@group(1) @binding(8) var emissive_texture: texture_2d<f32>;
@group(1) @binding(9) var emissive_sampler: sampler;

struct VsIn {
    @location(0) position: vec3<f32>,
    @location(1) normal: vec3<f32>,
    @location(2) uv: vec2<f32>,
    @location(4) model_0: vec4<f32>,
    @location(5) model_1: vec4<f32>,
    @location(6) model_2: vec4<f32>,
    @location(7) model_3: vec4<f32>,
    @location(8) normal_0: vec4<f32>,
    @location(9) normal_1: vec4<f32>,
    @location(10) normal_2: vec4<f32>,
    @location(11) base_color: vec4<f32>,
    @location(12) emissive_flags: vec4<f32>,
    @location(13) params: vec4<f32>,
    @location(14) texture_flags: vec4<f32>,
    @location(15) material_params: vec4<f32>,
};

struct VsOut {
    @builtin(position) clip: vec4<f32>,
    @location(0) normal: vec3<f32>,
    @location(1) uv: vec2<f32>,
    @location(2) world: vec3<f32>,
    @location(3) base_color: vec4<f32>,
    @location(4) emissive_flags: vec4<f32>,
    @location(5) params: vec4<f32>,
    @location(6) texture_flags: vec4<f32>,
    @location(7) material_params: vec4<f32>,
};

@vertex
fn vs_main(input: VsIn) -> VsOut {
    let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3);
    let normal_matrix = mat3x3<f32>(
        input.normal_0.xyz,
        input.normal_1.xyz,
        input.normal_2.xyz,
    );
    let world = model * vec4<f32>(input.position, 1.0);
    let translated = vec4<f32>(
        world.xyz + frame.scene_translation.xyz,
        world.w,
    );
    var out: VsOut;
    out.clip = frame.view_proj * translated;
    out.normal = normal_matrix * input.normal;
    out.uv = input.uv;
    out.world = translated.xyz;
    out.base_color = input.base_color;
    out.emissive_flags = input.emissive_flags;
    out.params = input.params;
    out.texture_flags = input.texture_flags;
    out.material_params = input.material_params;
    return out;
}

fn normalize_or_zero(value: vec3<f32>) -> vec3<f32> {
    let length_squared = dot(value, value);
    if (length_squared > 1e-12) {
        return value * inverseSqrt(length_squared);
    }
    return vec3<f32>(0.0, 1.0, 0.0);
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

/// 3x3 comparison PCF at one render-space position, matching `pbr.wgsl`.
///
/// Disabled frames report full visibility. A point outside the active cascade
/// is treated as fully lit so the map edge never darkens the frame.
fn shadow_visibility(world: vec3<f32>, n_dot_l: f32) -> f32 {
    let count = i32(frame.shadow_params.w);
    if (count <= 0) {
        return 1.0;
    }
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

/// Derivative-based tangent frame so normal maps do not require a per-vertex
/// tangent attribute on the shared scene vertex layout. Derivatives are taken
/// by the caller in uniform control flow and passed in.
fn cotangent_frame(
    n: vec3<f32>,
    dp1: vec3<f32>,
    dp2: vec3<f32>,
    duv1: vec2<f32>,
    duv2: vec2<f32>,
) -> mat3x3<f32> {
    let dp2perp = cross(dp2, n);
    let dp1perp = cross(n, dp1);
    let t = dp2perp * duv1.x + dp1perp * duv2.x;
    let b = dp2perp * duv1.y + dp1perp * duv2.y;
    let max_len = max(dot(t, t), dot(b, b));
    if (max_len > 1e-12) {
        let scale = inverseSqrt(max_len);
        return mat3x3<f32>(t * scale, b * scale, n);
    }
    let helper = select(
        vec3<f32>(1.0, 0.0, 0.0),
        vec3<f32>(0.0, 1.0, 0.0),
        abs(n.x) > 0.9,
    );
    let tangent = normalize(cross(helper, n));
    let bitangent = cross(n, tangent);
    return mat3x3<f32>(tangent, bitangent, n);
}

@fragment
fn fs_main(
    input: VsOut,
    @builtin(front_facing) front_facing: bool,
) -> @location(0) vec4<f32> {
    // Sample every slot and take the UV/world derivatives before any discard
    // or branch so implicit LOD selection and derivatives stay in uniform
    // control flow (WGSL uniformity requirement).
    let base_sample = textureSample(base_texture, base_sampler, input.uv);
    let normal_sample = textureSample(normal_texture, normal_sampler, input.uv).xyz
        * 2.0
        - vec3<f32>(1.0);
    let mr_sample = textureSample(
        metallic_roughness_texture,
        metallic_roughness_sampler,
        input.uv,
    );
    let occlusion_sample = textureSample(occlusion_texture, occlusion_sampler, input.uv).r;
    let emissive_sample = textureSample(emissive_texture, emissive_sampler, input.uv).rgb;
    let dp1 = dpdx(input.world);
    let dp2 = dpdy(input.world);
    let duv1 = dpdx(input.uv);
    let duv2 = dpdy(input.uv);

    let double_sided = input.material_params.z > 0.5;
    let foliage = input.material_params.w > 0.5;
    if (!double_sided && !front_facing) {
        discard;
    }

    var base = input.base_color;
    if (input.texture_flags.x > 0.5) {
        base = base * base_sample;
    }
    let alpha_cutoff = input.params.z;
    if (alpha_cutoff > 0.0 && base.a < alpha_cutoff) {
        discard;
    }

    var normal = normalize_or_zero(input.normal);
    if (!front_facing && !foliage) {
        normal = -normal;
    }
    if (input.texture_flags.y > 0.5) {
        let scale = input.material_params.x;
        let tangent_normal = vec3<f32>(
            normal_sample.x * scale,
            normal_sample.y * scale,
            normal_sample.z,
        );
        let tbn = cotangent_frame(normal, dp1, dp2, duv1, duv2);
        normal = normalize_or_zero(tbn * tangent_normal);
    }

    var metallic = input.params.x;
    var roughness = input.params.y;
    if (input.texture_flags.z > 0.5) {
        roughness = roughness * mr_sample.g;
        metallic = metallic * mr_sample.b;
    }
    metallic = clamp(metallic, 0.0, 1.0);
    roughness = clamp(roughness, 0.04, 1.0);

    var occlusion = 1.0;
    if (input.texture_flags.w > 0.5) {
        occlusion = mix(1.0, occlusion_sample, clamp(input.material_params.y, 0.0, 1.0));
    }

    var emissive = max(input.emissive_flags.rgb, vec3<f32>(0.0));
    if (input.emissive_flags.w > 0.5) {
        emissive = emissive * emissive_sample;
    }

    let light_direction = normalize(frame.light_direction.xyz);
    let view_direction = normalize(frame.camera_position.xyz - input.world);
    let half_vector = normalize(light_direction + view_direction);
    let raw_ndotl = dot(normal, light_direction);
    let ndotl = select(max(raw_ndotl, 0.0), abs(raw_ndotl), foliage);
    let ndoth = max(dot(normal, half_vector), 0.0);
    let specular_power = mix(256.0, 16.0, roughness);
    let specular = pow(ndoth, specular_power) * mix(0.04, 1.0, metallic);

    let diffuse = base.rgb * (1.0 - metallic);
    let visibility = shadow_visibility(input.world, ndotl);
    let direct = frame.light_color.rgb * ndotl * visibility;
    let ambient = frame.ambient.rgb * base.rgb * occlusion;
    let color = ambient + direct * (diffuse + vec3<f32>(specular)) + emissive;
    // `params.w` marks blend materials. Opaque and masked fragments write a
    // fully opaque alpha so the colour target stays valid for compositing.
    let alpha = select(1.0, clamp(base.a, 0.0, 1.0), input.params.w > 0.5);
    return vec4<f32>(color, alpha);
}
