//! Half-resolution SSAO from the scene depth buffer.
//!
//! The fragment reconstructs view-space positions with the inverse projection,
//! builds a normal from the right/up neighbours, rotates a 24-sample hemisphere
//! kernel with the 4×4 noise texture and writes `1 - occlusion` into R8Unorm.
//! A background depth (1.0) always yields `1.0`, so the sky is never darkened.

struct SsaoUniforms {
    projection: mat4x4<f32>,
    inv_projection: mat4x4<f32>,
    // x radius, y bias, z intensity, w power.
    params: vec4<f32>,
    // x width, y height, z 1/width, w 1/height (full frame).
    screen: vec4<f32>,
    // x is 1.0 for orthographic frames, 0.0 for perspective.
    flags: vec4<f32>,
    kernel: array<vec4<f32>, 24>,
};

@group(0) @binding(0)
var depth_texture: texture_depth_2d;

@group(0) @binding(1)
var noise_texture: texture_2d<f32>;

@group(0) @binding(2)
var<uniform> ssao: SsaoUniforms;

struct VertexOutput {
    @builtin(position) clip_position: vec4<f32>,
};

@vertex
fn vs_main(@builtin(vertex_index) vertex_index: u32) -> VertexOutput {
    var positions = array<vec2<f32>, 3>(
        vec2<f32>(-1.0, -1.0),
        vec2<f32>(3.0, -1.0),
        vec2<f32>(-1.0, 3.0),
    );
    var output: VertexOutput;
    output.clip_position = vec4<f32>(positions[vertex_index], 0.0, 1.0);
    return output;
}

/// Depth at a full-resolution UV. The texture is top-left origin, matching the
/// UVs produced by the projection below.
fn depth_at(uv: vec2<f32>) -> f32 {
    let size = max(ssao.screen.xy, vec2<f32>(1.0));
    let pixel = vec2<i32>(clamp(
        uv * size,
        vec2<f32>(0.0),
        size - vec2<f32>(1.0),
    ));
    return textureLoad(depth_texture, pixel, 0);
}

/// Reconstruct a view-space position from a DirectX-style depth in `0..1`.
fn view_position(uv: vec2<f32>, depth: f32) -> vec3<f32> {
    let ndc = vec2<f32>(uv.x * 2.0 - 1.0, 1.0 - uv.y * 2.0);
    let clip = vec4<f32>(ndc, depth, 1.0);
    let view = ssao.inv_projection * clip;
    if (abs(view.w) < 1e-6) {
        return vec3<f32>(0.0);
    }
    return view.xyz / view.w;
}

@fragment
fn fs_main(input: VertexOutput) -> @location(0) vec4<f32> {
    // The AO target is half-res; map its pixel centre back to full-res UV.
    let ao_size = max(ssao.screen.xy * 0.5, vec2<f32>(1.0));
    let uv = input.clip_position.xy / ao_size;
    let depth = depth_at(uv);
    if (depth >= 0.999999) {
        return vec4<f32>(1.0);
    }

    let center = view_position(uv, depth);
    let right_uv = uv + vec2<f32>(ssao.screen.z, 0.0);
    let up_uv = uv + vec2<f32>(0.0, ssao.screen.w);
    let right_depth = depth_at(right_uv);
    let up_depth = depth_at(up_uv);

    var normal = vec3<f32>(0.0, 0.0, 1.0);
    if (right_depth < 0.999999 && up_depth < 0.999999) {
        let right = view_position(right_uv, right_depth);
        let up = view_position(up_uv, up_depth);
        // Screen +x is view +x and screen +y is view -y; cross(up, right)
        // points toward the camera (+z in view space).
        let candidate = cross(up - center, right - center);
        let length_sq = dot(candidate, candidate);
        if (length_sq > 1e-10) {
            normal = candidate / sqrt(length_sq);
        }
    }

    let pixel = vec2<i32>(input.clip_position.xy);
    let noise = vec3<f32>(
        textureLoad(noise_texture, pixel % vec2<i32>(4, 4), 0).xy * 2.0
            - vec2<f32>(1.0),
        0.0,
    );
    var tangent = noise - normal * dot(noise, normal);
    if (dot(tangent, tangent) < 1e-6) {
        tangent = cross(normal, vec3<f32>(0.0, 1.0, 0.0));
    }
    tangent = normalize(tangent);
    let bitangent = cross(normal, tangent);

    let radius = max(ssao.params.x, 0.0);
    // Depth-reconstruction error grows with view distance: a bias tuned for a
    // 20 m cube self-occludes a flat terrain at 1 km. Keep the full-detail bias
    // for close geometry and scale it only beyond a near-field threshold.
    // Orthographic depth is linear, so reconstruction error does not grow with
    // distance and only the configured bias applies.
    let view_depth = abs(center.z);
    var distance_bias = max(view_depth - 50.0, 0.0) * 0.004;
    if (ssao.flags.x > 0.5) {
        distance_bias = 0.0;
    }
    let bias = max(ssao.params.y, distance_bias);
    var occlusion = 0.0;
    for (var i = 0; i < 24; i = i + 1) {
        let offset = ssao.kernel[i].xyz;
        let sample_view = center
            + (tangent * offset.x + bitangent * offset.y + normal * offset.z) * radius;
        let clip = ssao.projection * vec4<f32>(sample_view, 1.0);
        if (clip.w <= 1e-6) {
            continue;
        }
        let ndc = clip.xyz / clip.w;
        let sample_uv = vec2<f32>(ndc.x * 0.5 + 0.5, 0.5 - ndc.y * 0.5);
        if (sample_uv.x < 0.0 || sample_uv.x > 1.0
            || sample_uv.y < 0.0 || sample_uv.y > 1.0) {
            continue;
        }
        let scene_depth = depth_at(sample_uv);
        if (scene_depth >= 0.999999) {
            continue;
        }
        let scene_view = view_position(sample_uv, scene_depth);
        // Reject occluders outside the sampling radius; a depth jump at a
        // silhouette must not darken the background.
        let range = smoothstep(
            0.0,
            1.0,
            radius / max(abs(center.z - scene_view.z), 1e-4),
        );
        // View-space z is negative in front of the camera: a larger z is
        // closer to the camera than the sample point, i.e. the sample is
        // hidden behind geometry.
        if (scene_view.z >= sample_view.z + bias) {
            occlusion = occlusion + range;
        }
    }

    var ao = 1.0 - (occlusion / 24.0) * ssao.params.z;
    ao = clamp(ao, 0.0, 1.0);
    ao = pow(ao, ssao.params.w);
    return vec4<f32>(ao, ao, ao, 1.0);
}
