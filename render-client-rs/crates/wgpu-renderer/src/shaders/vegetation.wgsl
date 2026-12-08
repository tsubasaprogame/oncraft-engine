// Deterministic instanced alpha-card grass on the GPU terrain.
//
// One procedural tuft is three crossed full quads. Vertices are local to a
// unit-height card; the instance supplies a camera-relative base position, yaw,
// height, width, a packed card-variant/hue value and a wind phase. The fragment
// stage samples one of four grass-card variants from a 2x2 atlas and discards
// transparent fragments. The vertex stage applies a small static lean plus a
// wind sway driven by `params.x` (elapsed seconds from the view frame).
//
// Group 1 reuses the terrain self-shadow map: the same four camera-relative
// light view-projections, splits, forward axis, texel/bias/cascade-count
// uniform and comparison sampler. The cascade is selected from camera-relative
// view depth and a 3x3 comparison PCF attenuates direct light only; ambient
// stays unshadowed. With `cascade_count = 0` the group binds the 1x1x1 fallback
// and visibility is 1, so the unshadowed arithmetic is unchanged.
//
// Leaf detail is a cheap card-lighting effect, not a second normal-map texture:
// luminance derivatives tilt the interpolated card normal and a small
// two-sided term adds light through thin blades. `fog_params.z` scales it and
// `0` restores the flat card normal. Output is linear radiance: the sRGB target
// encodes it and the HDR target writes `Rgba16Float` for the existing tonemap.
// The directional light and atmosphere fog colour are the same ones the terrain
// uses.

struct VegetationUniforms {
    view_proj: mat4x4<f32>,
    // World-space camera origin; y drives the fog height term.
    camera_origin: vec4<f32>,
    light_direction: vec4<f32>,
    light_color: vec4<f32>,
    ambient: vec4<f32>,
    base_color: vec4<f32>,
    tip_color: vec4<f32>,
    // x elapsed seconds, y wind strength, z colour variation, w alpha cutoff.
    params: vec4<f32>,
    fog_color: vec4<f32>,
    // x density, y height falloff, z leaf/card lighting detail, w reserved.
    fog_params: vec4<f32>,
};

@group(0) @binding(0)
var<uniform> vegetation: VegetationUniforms;
@group(0) @binding(1)
var grass_card: texture_2d<f32>;
@group(0) @binding(2)
var grass_sampler: sampler;

const CARD_VARIANTS: f32 = 4.0;

// Terrain self-shadow cascade data. Layout matches `TerrainShadowUniform`:
// four light view-projections, one split vector, the camera-relative forward
// axis, then `(texel_uv, depth_bias, reserved, cascade_count)`.
struct TerrainShadowUniforms {
    light_view_proj: array<mat4x4<f32>, 4>,
    cascade_splits: vec4<f32>,
    forward: vec4<f32>,
    params: vec4<f32>,
};

@group(1) @binding(0)
var<uniform> vegetation_shadow: TerrainShadowUniforms;
@group(1) @binding(1)
var vegetation_shadow_map: texture_depth_2d_array;
@group(1) @binding(2)
var vegetation_shadow_sampler: sampler_comparison;

struct VertexInput {
    // Local unit card: x across the quad, y up in 0..1, z zero.
    @location(0) position: vec3<f32>,
    // Local normal, mostly +Y with a small horizontal tilt.
    @location(1) normal: vec3<f32>,
    // Full card uv; y is also the ground-to-tip gradient.
    @location(2) uv: vec2<f32>,
    // xyz camera-relative base position, w wind phase.
    @location(3) instance_position: vec4<f32>,
    // x yaw, y height, z width, w packed variant + hue.
    @location(4) instance_transform: vec4<f32>,
};

struct VertexOutput {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) normal: vec3<f32>,
    @location(1) gradient: f32,
    @location(2) hue: f32,
    @location(3) relative_position: vec3<f32>,
    @location(4) uv: vec2<f32>,
    @location(5) variant: f32,
};

/// Map one card uv into the 2x2 atlas quadrant for `variant`.
fn card_atlas_uv(uv: vec2<f32>, variant: f32) -> vec2<f32> {
    let index = u32(clamp(variant, 0.0, CARD_VARIANTS - 1.0) + 0.5);
    let col = f32(index % 2u);
    let row = f32(index / 2u);
    return (vec2<f32>(col, row) + uv) * 0.5;
}

@vertex
fn vs_main(input: VertexInput) -> VertexOutput {
    var output: VertexOutput;

    let yaw = input.instance_transform.x;
    let height = max(input.instance_transform.y, 0.0);
    let width = max(input.instance_transform.z, 0.0);
    let sin_yaw = sin(yaw);
    let cos_yaw = cos(yaw);

    // `transform.w` stores `(variant + hue) / 4`; decode without changing the
    // 32-byte instance layout or adding a second vertex buffer.
    let appearance = clamp(input.instance_transform.w, 0.0, 1.0 - 1e-5);
    let scaled = appearance * CARD_VARIANTS;
    let variant = min(floor(scaled), CARD_VARIANTS - 1.0);
    let hue = clamp(scaled - variant, 0.0, 1.0);

    let local = vec3<f32>(
        input.position.x * width,
        input.position.y * height,
        input.position.z * width,
    );
    // Yaw around +Y in camera-relative space.
    let rotated = vec3<f32>(
        local.x * cos_yaw + local.z * sin_yaw,
        local.y,
        -local.x * sin_yaw + local.z * cos_yaw,
    );
    var relative = rotated + input.instance_position.xyz;

    let height01 = clamp(input.position.y, 0.0, 1.0);
    let phase = input.instance_position.w;

    // A subtle, stable lean keeps the crossed cards from standing perfectly
    // upright. It is derived from the per-instance phase, so it costs no extra
    // instance data and differs from tuft to tuft.
    let lean = 0.06 * height01 * height01 * height;
    relative.x += cos(phase) * lean;
    relative.z += sin(phase) * lean;

    // Quadratic sway in local up; only the tip moves. The direction is fixed
    // in camera-relative space, so crossed cards move together.
    let sway = sin(vegetation.params.x * 1.7 + phase + height01 * 2.3)
        * vegetation.params.y
        * 0.25
        * height01
        * height01
        * height;
    relative.x += sway;
    relative.z += sway * 0.35;

    let local_normal = input.normal;
    output.normal = vec3<f32>(
        local_normal.x * cos_yaw + local_normal.z * sin_yaw,
        local_normal.y,
        -local_normal.x * sin_yaw + local_normal.z * cos_yaw,
    );
    output.gradient = clamp(input.uv.y, 0.0, 1.0);
    output.hue = hue;
    output.relative_position = relative;
    output.uv = input.uv;
    output.variant = variant;
    output.clip_position = vegetation.view_proj * vec4<f32>(relative, 1.0);
    return output;
}

/// Cascade whose far split is the first one beyond `view_depth`.
///
/// Returns -1 when sampling is disabled (`count == 0`), the fragment is behind
/// the camera, or it lies beyond the last split, matching `terrain.wgsl`.
fn shadow_cascade(view_depth: f32) -> i32 {
    let count = i32(vegetation_shadow.params.w);
    if (count <= 0) {
        return -1;
    }
    if (view_depth < 0.0 || view_depth > vegetation_shadow.cascade_splits[count - 1]) {
        return -1;
    }
    for (var i = 0; i < 4; i = i + 1) {
        if (i < count && view_depth < vegetation_shadow.cascade_splits[i]) {
            return i;
        }
    }
    return -1;
}

/// 3x3 comparison PCF against the shared terrain CSM depth array.
///
/// The light matrices were built with the eye at the origin, so the same
/// camera-relative position used by the colour shader is the correct input.
/// Outside the cascade/UV/light depth the fragment is fully lit.
fn shadow_visibility(relative_position: vec3<f32>, n_dot_l: f32) -> f32 {
    let count = i32(vegetation_shadow.params.w);
    if (count <= 0) {
        return 1.0;
    }
    let view_depth = dot(relative_position, vegetation_shadow.forward.xyz);
    let cascade = shadow_cascade(view_depth);
    if (cascade < 0) {
        return 1.0;
    }
    let light_clip = vegetation_shadow.light_view_proj[cascade] * vec4<f32>(relative_position, 1.0);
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
    let texel = vegetation_shadow.params.x;
    let slope = clamp(1.0 - n_dot_l, 0.0, 1.0);
    let bias = vegetation_shadow.params.y * (1.0 + 2.0 * slope);
    let reference = ndc.z - bias;
    var sum = 0.0;
    for (var y = -1; y <= 1; y = y + 1) {
        for (var x = -1; x <= 1; x = x + 1) {
            let offset = vec2<f32>(f32(x), f32(y)) * texel;
            sum = sum + textureSampleCompare(
                vegetation_shadow_map,
                vegetation_shadow_sampler,
                uv + offset,
                cascade,
                reference,
            );
        }
    }
    let sampled = sum / 9.0;
    // Group-1 `params.z` is the shared CSM shadow strength. It is 1.0 for a
    // full shadow; lower values retain a visible but non-crushing grass shadow.
    return mix(1.0, sampled, clamp(vegetation_shadow.params.z, 0.0, 1.0));
}

/// Exponential height fog matching `terrain.wgsl`. The eye is at the origin in
/// camera-relative space; `fog_params.x = 0` returns the input unchanged.
fn atmosphere_fog(color: vec3<f32>, relative_position: vec3<f32>) -> vec3<f32> {
    let density = max(vegetation.fog_params.x, 0.0);
    if (density <= 0.0) {
        return color;
    }
    let falloff = max(vegetation.fog_params.y, 0.0);
    let camera_height = vegetation.camera_origin.y;
    let world_height = camera_height + relative_position.y;
    let density_at_camera = exp(-falloff * max(camera_height, 0.0));
    let density_at_fragment = exp(-falloff * max(world_height, 0.0));
    let optical_depth = density
        * length(relative_position)
        * 0.5
        * (density_at_camera + density_at_fragment);
    let fog_amount = clamp(1.0 - exp(-max(optical_depth, 0.0)), 0.0, 1.0);
    return mix(color, vegetation.fog_color.rgb, fog_amount);
}

@fragment
fn fs_main(input: VertexOutput) -> @location(0) vec4<f32> {
    let card = textureSample(grass_card, grass_sampler, card_atlas_uv(input.uv, input.variant));

    // Keep the derivative in uniform control flow: it is evaluated for every
    // helper lane before the alpha test discards transparent fragments.
    let card_luma = dot(card.rgb, vec3<f32>(0.299, 0.587, 0.114));
    let bump = clamp(
        vec2<f32>(dpdx(card_luma), dpdy(card_luma)) * 6.0,
        vec2<f32>(-1.0, -1.0),
        vec2<f32>(1.0, 1.0),
    );

    // Alpha-tested card: no blending pass and no order dependency.
    if (card.a < clamp(vegetation.params.w, 0.0, 1.0)) {
        discard;
    }

    var normal = vec3<f32>(0.0, 1.0, 0.0);
    let normal_length = length(input.normal);
    if (normal_length > 1e-6) {
        normal = input.normal / normal_length;
    }
    let view_dir = normalize(-input.relative_position + vec3<f32>(0.0, 0.0, 1e-4));
    let detail = clamp(vegetation.fog_params.z, 0.0, 1.0);

    // Cheap card-lighting detail: tilt the interpolated normal by the painted
    // blade gradient. This reads as leaf facets without a normal-map binding.
    if (detail > 0.0) {
        var tangent = cross(normal, view_dir);
        let tangent_length = length(tangent);
        if (tangent_length > 1e-4) {
            tangent = tangent / tangent_length;
            let bitangent = cross(normal, tangent);
            normal = normalize(
                normal + (tangent * bump.x + bitangent * bump.y) * (0.35 * detail)
            );
        }
    }

    // The card carries per-blade/variant green shading; the shared palette adds
    // the dark-green base to lighter-tip gradient and keeps the material
    // controllable. Per-instance hue also pushes a few tufts toward dry yellow.
    let gradient = clamp(input.gradient, 0.0, 1.0);
    let palette = mix(vegetation.base_color.rgb, vegetation.tip_color.rgb, gradient);
    var albedo = card.rgb * 0.55 + palette * 0.75;
    let hue = clamp(input.hue, 0.0, 1.0);
    let variation = (hue - 0.5) * 2.0 * vegetation.params.z;
    let tint = clamp(1.0 + variation * 0.25, 0.65, 1.35);
    let dry = smoothstep(0.55, 1.0, hue) * vegetation.params.z;
    let hue_tint = mix(vec3<f32>(1.0, 1.0, 1.0), vec3<f32>(1.18, 1.02, 0.62), dry * 0.65);
    albedo = albedo * tint * hue_tint;

    let light = normalize(vegetation.light_direction.xyz);
    let wrap = 0.18 * detail;
    let n_dot_l = clamp(
        (dot(normal, light) + wrap) / (1.0 + wrap),
        0.0,
        1.0,
    );
    // Thin blades transmit a little light; the term is view-dependent and
    // modest so dense foreground grass stays below the bloom threshold.
    let back_light = pow(clamp(dot(-view_dir, light), 0.0, 1.0), 3.0) * 0.15 * detail;
    // Same sun as terrain; only the direct term is attenuated by the shared CSM.
    var direct = vegetation.light_color.rgb * 0.55 * (n_dot_l + back_light);
    if (vegetation_shadow.params.w > 0.0) {
        direct = direct * shadow_visibility(input.relative_position, n_dot_l);
    }
    let root_ao = mix(0.62, 1.0, gradient);
    let lit = albedo * (vegetation.ambient.rgb * root_ao + direct);

    return vec4<f32>(atmosphere_fog(lit, input.relative_position), 1.0);
}
