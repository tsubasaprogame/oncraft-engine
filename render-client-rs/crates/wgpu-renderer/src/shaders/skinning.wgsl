//! Skeletal skinning forward shader: linear blend skinning (up to four
//! influences), one directional light and a metallic/roughness PBR surface.
//!
//! The palette is a read-only storage buffer of column-major `mat4x4<f32>`
//! entries. `skin.x` is the first palette index for the current draw; the
//! four per-vertex joint indices are relative to that offset. Weights are
//! validated on the CPU and sum to one, so the shader can accumulate without
//! a final divide.
//!
//! `fs_main` is the original unshadowed path: linear base colour (optionally
//! sRGB-decoded), GGX/Smith/Schlick direct light, constant ambient and
//! emissive. `fs_main_shadow` adds the shared CSM visibility lookup with the
//! exact split/bias/PCF conventions of `pbr.wgsl`; with cascade count zero it
//! returns one and reproduces the unshadowed direct term.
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
    @location(2) base_color: vec4<f32>,
    @location(3) emissive: vec4<f32>,
    @location(4) params: vec4<f32>,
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

@fragment
fn fs_main(input: VertexOutput) -> @location(0) vec4<f32> {
    // Same opt-in alpha test as `pbr.wgsl`; `params.w == 0` is opaque.
    if (input.params.w > 0.0 && input.base_color.a < input.params.w) {
        discard;
    }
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
    let diffuse_weight = (vec3<f32>(1.0) - fresnel) * (1.0 - metallic);
    let radiance = frame.light_color.rgb;
    let direct = (diffuse_weight * albedo / PI + specular) * radiance * n_dot_l;

    let ambient = albedo * frame.ambient.rgb;
    let color = direct + ambient + max(input.emissive.rgb, vec3<f32>(0.0));
    return vec4<f32>(color, 1.0);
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
fn fs_main_shadow(input: VertexOutput) -> @location(0) vec4<f32> {
    if (input.params.w > 0.0 && input.base_color.a < input.params.w) {
        discard;
    }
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
    let diffuse_weight = (vec3<f32>(1.0) - fresnel) * (1.0 - metallic);
    let radiance = frame.light_color.rgb;
    let visibility = shadow_visibility(input.world, n_dot_l);
    let direct = (diffuse_weight * albedo / PI + specular) * radiance * n_dot_l * visibility;

    let ambient = albedo * frame.ambient.rgb;
    let color = direct + ambient + max(input.emissive.rgb, vec3<f32>(0.0));
    return vec4<f32>(color, 1.0);
}

/// Depth-only prepass entry. The vertex stage is the same `vs_main`, so the
/// clip positions and the alpha cutoff match `fs_main` exactly. The pipeline
/// has no colour targets and writes depth with `LessEqual`.
@fragment
fn fs_depth(input: VertexOutput) {
    if (input.params.w > 0.0 && input.base_color.a < input.params.w) {
        discard;
    }
}
