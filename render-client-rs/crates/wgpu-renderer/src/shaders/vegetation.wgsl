// Deterministic instanced alpha-card grass on the GPU terrain.
//
// One procedural tuft is three crossed full quads. Vertices are local to a
// unit-height card; the instance supplies a camera-relative base position, yaw,
// height, width, colour variation and a wind phase. The fragment stage samples
// the procedural grass-cluster card and discards transparent fragments. The
// vertex stage applies a small wind sway driven by `params.x` (elapsed seconds
// from the view frame).
//
// There are no normal maps, shadow-map samples or IBL samples in this slice.
// Output is linear radiance: the sRGB target encodes it and the HDR target
// writes `Rgba16Float` for the existing tonemap. The directional light and
// atmosphere fog colour are the same ones the terrain uses.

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
    // x density, y height falloff, z/w reserved.
    fog_params: vec4<f32>,
};

@group(0) @binding(0)
var<uniform> vegetation: VegetationUniforms;
@group(0) @binding(1)
var grass_card: texture_2d<f32>;
@group(0) @binding(2)
var grass_sampler: sampler;

struct VertexInput {
    // Local unit card: x across the quad, y up in 0..1, z zero.
    @location(0) position: vec3<f32>,
    // Local normal, mostly +Y with a small horizontal tilt.
    @location(1) normal: vec3<f32>,
    // Full card uv; y is also the ground-to-tip gradient.
    @location(2) uv: vec2<f32>,
    // xyz camera-relative base position, w wind phase.
    @location(3) instance_position: vec4<f32>,
    // x yaw, y height, z width, w colour variation.
    @location(4) instance_transform: vec4<f32>,
};

struct VertexOutput {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) normal: vec3<f32>,
    @location(1) gradient: f32,
    @location(2) variation: f32,
    @location(3) relative_position: vec3<f32>,
    @location(4) uv: vec2<f32>,
};

@vertex
fn vs_main(input: VertexInput) -> VertexOutput {
    var output: VertexOutput;

    let yaw = input.instance_transform.x;
    let height = max(input.instance_transform.y, 0.0);
    let width = max(input.instance_transform.z, 0.0);
    let sin_yaw = sin(yaw);
    let cos_yaw = cos(yaw);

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

    // Quadratic sway in local up; only the tip moves. The direction is fixed
    // in camera-relative space, so crossed cards move together.
    let height01 = clamp(input.position.y, 0.0, 1.0);
    let phase = input.instance_position.w;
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
    output.variation = clamp(input.instance_transform.w, 0.0, 1.0);
    output.relative_position = relative;
    output.uv = input.uv;
    output.clip_position = vegetation.view_proj * vec4<f32>(relative, 1.0);
    return output;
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
    let card = textureSample(grass_card, grass_sampler, input.uv);
    // Alpha-tested card: no blending pass and no order dependency.
    if (card.a < clamp(vegetation.params.w, 0.0, 1.0)) {
        discard;
    }

    var normal = vec3<f32>(0.0, 1.0, 0.0);
    let normal_length = length(input.normal);
    if (normal_length > 1e-6) {
        normal = input.normal / normal_length;
    }

    // The card carries per-blade green shading; the shared palette adds the
    // dark-green base to lighter-tip gradient and keeps the material
    // controllable. Most linear radiance stays below the bloom threshold.
    let gradient = clamp(input.gradient, 0.0, 1.0);
    let palette = mix(vegetation.base_color.rgb, vegetation.tip_color.rgb, gradient);
    let albedo = card.rgb * 0.55 + palette * 0.75;

    let variation = (input.variation - 0.5) * 2.0 * vegetation.params.z;
    let tint = clamp(1.0 + variation * 0.25, 0.65, 1.35);
    let colour = albedo * tint;

    let light = normalize(vegetation.light_direction.xyz);
    let n_dot_l = max(dot(normal, light), 0.0);
    // Same sun as terrain; a modest gain keeps the dense foreground grass out
    // of the bloom threshold instead of turning it into white specks.
    let lit = colour * (vegetation.ambient.rgb + vegetation.light_color.rgb * 0.55 * n_dot_l);

    return vec4<f32>(atmosphere_fog(lit, input.relative_position), 1.0);
}
