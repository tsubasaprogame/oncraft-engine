//! Skeletal skinning forward shader: linear blend skinning (up to four
//! influences), one directional light and the full glTF metallic-roughness
//! material shared with the static model-scene path.
//!
//! The palette is a read-only storage buffer of column-major `mat4x4<f32>`
//! entries. `skin.x` is the first palette index for the current draw; the
//! four per-vertex joint indices are relative to that offset. Weights are
//! validated on the CPU and sum to one, so the shader can accumulate without
//! a final divide.
//!
//! Group 1 is the per-draw material: five texture/sampler pairs for base
//! colour, normal, metallic-roughness, occlusion and emissive, plus the
//! dynamic-offset `PackedModelMaterial` uniform at binding 10. The material
//! lanes and evaluation order match `model_scene.wgsl`: base colour with
//! alpha mode/cutoff, double-sided normal flip, tangent-space normal map,
//! metallic/roughness map, occlusion strength and emissive map.
//!
//! `fs_main` is the original unshadowed path: GGX/Smith/Schlick direct light,
//! ambient and emissive. `fs_main_shadow` adds the shared CSM visibility
//! lookup with the exact split/bias/PCF conventions of `pbr.wgsl`; with
//! cascade count zero it returns one and reproduces the unshadowed direct
//! term.
//!
//! The uniform block is the full `PbrFrameUniform` layout so the shadow entry
//! point can read the same cascade data. The unshadowed pipeline writes only
//! the original five-field prefix and uses the shorter binding layout.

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
var<storage, read> bone_palette: array<mat4x4<f32>>;

@group(0) @binding(2)
var shadow_map: texture_depth_2d_array;

@group(0) @binding(3)
var shadow_sampler: sampler_comparison;

@group(1) @binding(0)
var base_texture: texture_2d<f32>;

@group(1) @binding(1)
var base_sampler: sampler;

@group(1) @binding(2)
var normal_texture: texture_2d<f32>;

@group(1) @binding(3)
var normal_sampler: sampler;

@group(1) @binding(4)
var metallic_roughness_texture: texture_2d<f32>;

@group(1) @binding(5)
var metallic_roughness_sampler: sampler;

@group(1) @binding(6)
var occlusion_texture: texture_2d<f32>;

@group(1) @binding(7)
var occlusion_sampler: sampler;

@group(1) @binding(8)
var emissive_texture: texture_2d<f32>;

@group(1) @binding(9)
var emissive_sampler: sampler;

// Dynamic-offset material uniform populated from the shared model-material
// packing helper on the CPU.
struct MaterialUniforms {
    base_color: vec4<f32>,
    emissive_flags: vec4<f32>,
    params: vec4<f32>,
    texture_flags: vec4<f32>,
    material_params: vec4<f32>,
};

@group(1) @binding(10)
var<uniform> material: MaterialUniforms;

struct VertexInput {
    @location(0) position: vec3<f32>,
    @location(1) normal: vec3<f32>,
    @location(2) uv: vec2<f32>,
    @location(3) joint_indices: vec4<u32>,
    @location(4) weights: vec4<f32>,
    @location(5) model_0: vec4<f32>,
    @location(6) model_1: vec4<f32>,
    @location(7) model_2: vec4<f32>,
    @location(8) model_3: vec4<f32>,
    @location(9) normal_0: vec4<f32>,
    @location(10) normal_1: vec4<f32>,
    @location(11) normal_2: vec4<f32>,
    // Legacy per-instance material lanes stay in the instance layout for
    // source/buffer compatibility; the fragment shader reads group 1 instead.
    @location(12) base_color: vec4<f32>,
    @location(13) emissive: vec4<f32>,
    @location(14) params: vec4<f32>,
    // x palette offset, y joint count, z/w reserved.
    @location(15) skin: vec4<u32>,
};

struct VertexOutput {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) world: vec3<f32>,
    @location(1) normal: vec3<f32>,
    @location(2) uv: vec2<f32>,
};

/// Linear blend of up to four palette matrices.
fn skin_matrix(joints: vec4<u32>, weights: vec4<f32>, offset: u32) -> mat4x4<f32> {
    var result = mat4x4<f32>(
        vec4<f32>(0.0),
        vec4<f32>(0.0),
        vec4<f32>(0.0),
        vec4<f32>(0.0),
    );
    for (var i = 0u; i < 4u; i = i + 1u) {
        let weight = weights[i];
        if (weight > 0.0) {
            result = result + bone_palette[offset + joints[i]] * weight;
        }
    }
    return result;
}

@vertex
fn vs_main(input: VertexInput) -> VertexOutput {
    let model = mat4x4<f32>(
        input.model_0,
        input.model_1,
        input.model_2,
        input.model_3,
    );
    let normal_matrix = mat3x3<f32>(
        input.normal_0.xyz,
        input.normal_1.xyz,
        input.normal_2.xyz,
    );
    let skin = skin_matrix(input.joint_indices, input.weights, input.skin.x);
    let skin_normal = mat3x3<f32>(skin[0].xyz, skin[1].xyz, skin[2].xyz);
    let local = skin * vec4<f32>(input.position, 1.0);
    let world = model * local;

    var output: VertexOutput;
    output.clip_position = frame.view_proj * world;
    output.world = world.xyz;
    // Rotation/scale of the blended bone matrix plus the model normal matrix.
    output.normal = normal_matrix * (skin_normal * input.normal);
    output.uv = input.uv;
    return output;
}

const PI: f32 = 3.141592653589793;

fn normalize_or_zero(value: vec3<f32>) -> vec3<f32> {
    let length_squared = dot(value, value);
    if (length_squared > 1e-12) {
        return value * inverseSqrt(length_squared);
    }
    return vec3<f32>(0.0, 1.0, 0.0);
}

/// Derivative-based tangent frame matching `model_scene.wgsl`. Derivatives are
/// passed in from the uniform-control-flow sample block.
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

struct SurfaceSamples {
    base: vec4<f32>,
    normal: vec3<f32>,
    metallic_roughness: vec4<f32>,
    occlusion: f32,
    emissive: vec3<f32>,
    dp1: vec3<f32>,
    dp2: vec3<f32>,
    duv1: vec2<f32>,
    duv2: vec2<f32>,
};

/// Sample every texture and take every screen-space derivative before any
/// discard or non-uniform branch, so implicit LOD selection stays in uniform
/// control flow (WGSL uniformity requirement).
fn sample_surface(input: VertexOutput) -> SurfaceSamples {
    var samples: SurfaceSamples;
    samples.base = textureSample(base_texture, base_sampler, input.uv);
    samples.normal = textureSample(normal_texture, normal_sampler, input.uv).xyz
        * 2.0
        - vec3<f32>(1.0);
    samples.metallic_roughness = textureSample(
        metallic_roughness_texture,
        metallic_roughness_sampler,
        input.uv,
    );
    samples.occlusion = textureSample(occlusion_texture, occlusion_sampler, input.uv).r;
    samples.emissive = textureSample(emissive_texture, emissive_sampler, input.uv).rgb;
    samples.dp1 = dpdx(input.world);
    samples.dp2 = dpdy(input.world);
    samples.duv1 = dpdx(input.uv);
    samples.duv2 = dpdy(input.uv);
    return samples;
}

struct Surface {
    albedo: vec3<f32>,
    metallic: f32,
    roughness: f32,
    normal: vec3<f32>,
    occlusion: f32,
    emissive: vec3<f32>,
    alpha: f32,
    visible: bool,
    foliage: bool,
};

/// Decode the packed material lanes and sampled textures exactly like the
/// static `model_scene.wgsl` path. Returns `visible = false` instead of
/// discarding so callers perform the discard after all sampling is complete.
fn decode_surface(
    input: VertexOutput,
    samples: SurfaceSamples,
    front_facing: bool,
) -> Surface {
    let double_sided = material.material_params.z > 0.5;
    let foliage = material.material_params.w > 0.5;
    let alpha_cutoff = material.params.z;
    var base = material.base_color;
    if (material.texture_flags.x > 0.5) {
        base = base * samples.base;
    }
    var visible = true;
    if (!double_sided && !front_facing) {
        visible = false;
    }
    if (alpha_cutoff > 0.0 && base.a < alpha_cutoff) {
        visible = false;
    }

    var normal = normalize_or_zero(input.normal);
    if (!front_facing && !foliage) {
        normal = -normal;
    }
    if (material.texture_flags.y > 0.5) {
        let scale = material.material_params.x;
        let tangent_normal = vec3<f32>(
            samples.normal.x * scale,
            samples.normal.y * scale,
            samples.normal.z,
        );
        let tbn = cotangent_frame(normal, samples.dp1, samples.dp2, samples.duv1, samples.duv2);
        normal = normalize_or_zero(tbn * tangent_normal);
    }

    var metallic = material.params.x;
    var roughness = material.params.y;
    if (material.texture_flags.z > 0.5) {
        roughness = roughness * samples.metallic_roughness.g;
        metallic = metallic * samples.metallic_roughness.b;
    }
    metallic = clamp(metallic, 0.0, 1.0);
    roughness = clamp(roughness, 0.04, 1.0);

    var occlusion = 1.0;
    if (material.texture_flags.w > 0.5) {
        occlusion = mix(1.0, samples.occlusion, clamp(material.material_params.y, 0.0, 1.0));
    }

    var emissive = max(material.emissive_flags.rgb, vec3<f32>(0.0));
    if (material.emissive_flags.w > 0.5) {
        emissive = emissive * samples.emissive;
    }

    var surface: Surface;
    surface.albedo = max(base.rgb, vec3<f32>(0.0));
    surface.metallic = metallic;
    surface.roughness = roughness;
    surface.normal = normal;
    surface.occlusion = occlusion;
    surface.emissive = emissive;
    // Opaque and masked surfaces write a fully opaque alpha so the colour
    // target stays valid for compositing; only blend draws emit base alpha.
    surface.alpha = select(1.0, clamp(base.a, 0.0, 1.0), material.params.w > 0.5);
    surface.visible = visible;
    surface.foliage = foliage;
    return surface;
}

fn distribution_ggx(n_dot_h: f32, roughness: f32) -> f32 {
    let alpha = roughness * roughness;
    let alpha_sq = alpha * alpha;
    let denominator = n_dot_h * n_dot_h * (alpha_sq - 1.0) + 1.0;
    return alpha_sq / max(PI * denominator * denominator, 1e-6);
}

fn geometry_schlick_ggx(n_dot_direction: f32, roughness: f32) -> f32 {
    let r = roughness + 1.0;
    let k = (r * r) / 8.0;
    return n_dot_direction / max(n_dot_direction * (1.0 - k) + k, 1e-6);
}

fn geometry_smith(n_dot_v: f32, n_dot_l: f32, roughness: f32) -> f32 {
    return geometry_schlick_ggx(n_dot_v, roughness)
        * geometry_schlick_ggx(n_dot_l, roughness);
}

fn fresnel_schlick(cos_theta: f32, f0: vec3<f32>) -> vec3<f32> {
    let one_minus_cos = clamp(1.0 - cos_theta, 0.0, 1.0);
    return f0 + (vec3<f32>(1.0) - f0) * pow(one_minus_cos, 5.0);
}

fn shade_surface(input: VertexOutput, surface: Surface, visibility: f32) -> vec3<f32> {
    let albedo = surface.albedo;
    let metallic = surface.metallic;
    let roughness = surface.roughness;
    let n = surface.normal;

    let to_camera = frame.camera_position.xyz - input.world;
    let view_length = length(to_camera);
    var v = vec3<f32>(0.0, 0.0, 1.0);
    if (view_length > 1e-6) {
        v = to_camera / view_length;
    }
    let l = normalize(frame.light_direction.xyz);
    let h = normalize(v + l);

    let raw_ndot_l = dot(n, l);
    let n_dot_l = select(max(raw_ndot_l, 0.0), abs(raw_ndot_l), surface.foliage);
    let raw_ndot_v = dot(n, v);
    let n_dot_v = max(select(raw_ndot_v, abs(raw_ndot_v), surface.foliage), 1e-4);
    let n_dot_h = max(dot(n, h), 0.0);
    let h_dot_v = max(dot(h, v), 0.0);

    let f0 = mix(vec3<f32>(0.04), albedo, metallic);
    let fresnel = fresnel_schlick(h_dot_v, f0);
    let distribution = distribution_ggx(n_dot_h, roughness);
    let geometry = geometry_smith(n_dot_v, n_dot_l, roughness);
    let specular = (distribution * geometry * fresnel)
        / max(4.0 * n_dot_v * n_dot_l, 1e-4);
    let diffuse_weight = (vec3<f32>(1.0) - fresnel) * (1.0 - metallic);
    let radiance = frame.light_color.rgb;
    let direct = (diffuse_weight * albedo / PI + specular)
        * radiance
        * n_dot_l
        * visibility;

    let ambient = albedo * frame.ambient.rgb * surface.occlusion;
    return direct + ambient + surface.emissive;
}

@fragment
fn fs_main(
    input: VertexOutput,
    @builtin(front_facing) front_facing: bool,
) -> @location(0) vec4<f32> {
    // Uniform sampling/derivative block runs before any discard or branch.
    let samples = sample_surface(input);
    let surface = decode_surface(input, samples, front_facing);
    if (!surface.visible) {
        discard;
    }
    let color = shade_surface(input, surface, 1.0);
    return vec4<f32>(color, surface.alpha);
}

/// Cascade whose far split is the first one beyond `view_depth`; mirrors
/// `pbr.wgsl`. Returns -1 when shadows are disabled.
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

/// 3x3 comparison PCF at one world position, using the same receiver bias and
/// out-of-cascade fallback as `pbr.wgsl`.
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

/// Shadow-aware variant of `fs_main`: identical material decode and BRDF, but
/// direct sun is attenuated by the shared CSM visibility. Ambient and emissive
/// stay unshadowed, matching PBR/terrain/vegetation.
@fragment
fn fs_main_shadow(
    input: VertexOutput,
    @builtin(front_facing) front_facing: bool,
) -> @location(0) vec4<f32> {
    let samples = sample_surface(input);
    let surface = decode_surface(input, samples, front_facing);
    if (!surface.visible) {
        discard;
    }
    let light_direction = normalize(frame.light_direction.xyz);
    let n_dot_l = max(dot(surface.normal, light_direction), 0.0);
    let visibility = shadow_visibility(input.world, n_dot_l);
    let color = shade_surface(input, surface, visibility);
    return vec4<f32>(color, surface.alpha);
}

/// Depth-only prepass entry. The vertex stage is the same `vs_main`, so the
/// clip positions, double-sided discard and alpha cutoff match `fs_main`
/// exactly. The pipeline has no colour targets and writes depth with
/// `LessEqual`.
@fragment
fn fs_depth(
    input: VertexOutput,
    @builtin(front_facing) front_facing: bool,
) {
    let samples = sample_surface(input);
    let double_sided = material.material_params.z > 0.5 || material.material_params.w > 0.5;
    var base = material.base_color;
    if (material.texture_flags.x > 0.5) {
        base = base * samples.base;
    }
    let alpha_cutoff = material.params.z;
    if (!double_sided && !front_facing) {
        discard;
    }
    if (alpha_cutoff > 0.0 && base.a < alpha_cutoff) {
        discard;
    }
}
