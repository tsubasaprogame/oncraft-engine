// Depth-only alpha-tested vegetation shadow pass.
//
// Vegetation is drawn into the existing terrain self-shadow layers after the
// terrain casters. The vertex stage repeats the exact colour-pass transform
// (yaw, distance-scaled height/width, static lean, wind sway) so the shadow
// silhouette matches the visible card. It also decodes the packed card variant
// so the fragment stage samples the same atlas quadrant. The fragment stage
// samples the shared grass-card atlas with the same sampler and discards below
// `VegetationUniforms.params.w` (alpha cutoff); there is no colour target and
// no buffer is allocated for a second shadow map or light.
//
// Group 0 is the unchanged vegetation uniform/card/sampler group. Group 1 is
// the same per-cascade light view-projection uniform the terrain shadow pass
// uses; the light matrices were built with the eye at the origin, so instance
// positions stay camera-relative.

struct VegetationUniforms {
    view_proj: mat4x4<f32>,
    // World-space camera origin, unused here.
    camera_origin: vec4<f32>,
    light_direction: vec4<f32>,
    light_color: vec4<f32>,
    ambient: vec4<f32>,
    base_color: vec4<f32>,
    tip_color: vec4<f32>,
    // x elapsed seconds, y wind strength, z variation, w alpha cutoff.
    params: vec4<f32>,
    fog_color: vec4<f32>,
    fog_params: vec4<f32>,
};

@group(0) @binding(0)
var<uniform> vegetation: VegetationUniforms;
@group(0) @binding(1)
var grass_card: texture_2d<f32>;
@group(0) @binding(2)
var grass_sampler: sampler;

struct ShadowPassUniform {
    view_proj: mat4x4<f32>,
};

@group(1) @binding(0)
var<uniform> shadow: ShadowPassUniform;

const CARD_VARIANTS: f32 = 4.0;

struct VertexInput {
    @location(0) position: vec3<f32>,
    @location(1) normal: vec3<f32>,
    @location(2) uv: vec2<f32>,
    // xyz camera-relative base position, w wind phase.
    @location(3) instance_position: vec4<f32>,
    // x yaw, y height, z width, w packed variant + hue.
    @location(4) instance_transform: vec4<f32>,
};

struct VertexOutput {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) uv: vec2<f32>,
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

    let appearance = clamp(input.instance_transform.w, 0.0, 1.0 - 1e-5);
    let scaled = appearance * CARD_VARIANTS;
    let variant = min(floor(scaled), CARD_VARIANTS - 1.0);

    let local = vec3<f32>(
        input.position.x * width,
        input.position.y * height,
        input.position.z * width,
    );
    let rotated = vec3<f32>(
        local.x * cos_yaw + local.z * sin_yaw,
        local.y,
        -local.x * sin_yaw + local.z * cos_yaw,
    );
    var relative = rotated + input.instance_position.xyz;

    let height01 = clamp(input.position.y, 0.0, 1.0);
    let phase = input.instance_position.w;

    // Same static lean as the colour shader.
    let lean = 0.06 * height01 * height01 * height;
    relative.x += cos(phase) * lean;
    relative.z += sin(phase) * lean;

    // Same quadratic tip sway as `vegetation.wgsl`, driven by the same
    // elapsed-seconds/wind-strength parameters, so the cast silhouette moves
    // with the visible card.
    let sway = sin(vegetation.params.x * 1.7 + phase + height01 * 2.3)
        * vegetation.params.y
        * 0.25
        * height01
        * height01
        * height;
    relative.x += sway;
    relative.z += sway * 0.35;

    output.uv = card_atlas_uv(input.uv, variant);
    output.clip_position = shadow.view_proj * vec4<f32>(relative, 1.0);
    return output;
}

@fragment
fn fs_main(input: VertexOutput) {
    let card = textureSample(grass_card, grass_sampler, input.uv);
    // Depth-only pass: transparent card texels must not occlude the sun.
    if (card.a < clamp(vegetation.params.w, 0.0, 1.0)) {
        discard;
    }
}
