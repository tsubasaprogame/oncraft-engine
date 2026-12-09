//! Temporal anti-aliasing resolve (LDR history, camera + motion vectors).
//!
//! The pass reads the current jittered LDR image (already tonemapped in the
//! HDR graph) and the previous resolved history, reprojects history with
//! either a per-object motion vector or the camera matrices, clamps it to the
//! current 3x3 neighbourhood and blends with a stable history weight. It
//! writes the next history colour and a linear-depth history pixel. See
//! docs/RENDER-TAA.md and docs/RENDER-MOTION.md for the exact rules.

struct TaaUniform {
    inv_view_proj: mat4x4<f32>,
    prev_view_proj: mat4x4<f32>,
    eye_delta: vec4<f32>,
    params: vec4<f32>,
    // x/y size, z motion-vectors enabled, w reserved.
    size: vec4<f32>,
};

@group(0) @binding(0) var current_color: texture_2d<f32>;
@group(0) @binding(1) var history_color: texture_2d<f32>;
@group(0) @binding(2) var history_sampler: sampler;
@group(0) @binding(3) var scene_depth: texture_depth_2d;
@group(0) @binding(4) var history_depth: texture_2d<f32>;
@group(0) @binding(5) var<uniform> uniforms: TaaUniform;
// rg = prev_uv - cur_uv in UV units, b = validity, a reserved.
@group(0) @binding(6) var velocity_texture: texture_2d<f32>;

struct VertexOut {
    @builtin(position) position: vec4<f32>,
};

struct FragmentOut {
    @location(0) color: vec4<f32>,
    @location(1) linear_depth: vec4<f32>,
};

struct FragmentOutFrame {
    @location(0) color: vec4<f32>,
    @location(1) linear_depth: vec4<f32>,
    @location(2) frame: vec4<f32>,
};

@vertex
fn vs_main(@builtin(vertex_index) index: u32) -> VertexOut {
    var positions = array<vec2<f32>, 3>(
        vec2<f32>(-1.0, -1.0),
        vec2<f32>(3.0, -1.0),
        vec2<f32>(-1.0, 3.0),
    );
    var out: VertexOut;
    out.position = vec4<f32>(positions[index], 0.0, 1.0);
    return out;
}

fn linear_depth(depth: f32, near: f32, far: f32) -> f32 {
    return (near * far) / max(far - depth * (far - near), 1.0e-6);
}

fn pixel_size() -> vec2<i32> {
    return vec2<i32>(i32(uniforms.size.x), i32(uniforms.size.y));
}

fn load_color(coord: vec2<i32>) -> vec3<f32> {
    let limit = pixel_size() - vec2<i32>(1, 1);
    let clamped = clamp(coord, vec2<i32>(0, 0), limit);
    return textureLoad(current_color, clamped, 0).rgb;
}

fn resolve(frag: vec2<f32>) -> FragmentOut {
    let pixel = vec2<i32>(frag);
    let depth = textureLoad(scene_depth, pixel, 0);
    let current_linear = linear_depth(depth, uniforms.params.x, uniforms.params.y);
    let center = textureLoad(current_color, pixel, 0).rgb;

    var lower = center;
    var upper = center;
    for (var oy = -1; oy <= 1; oy = oy + 1) {
        for (var ox = -1; ox <= 1; ox = ox + 1) {
            if (ox == 0 && oy == 0) {
                continue;
            }
            let neighbour = load_color(pixel + vec2<i32>(ox, oy));
            lower = min(lower, neighbour);
            upper = max(upper, neighbour);
        }
    }

    var color = center;
    let history_weight = uniforms.params.z;
    let valid = uniforms.params.w;
    if (valid > 0.5 && history_weight > 0.0) {
        let uv = (frag + vec2<f32>(0.5, 0.5)) / uniforms.size.xy;
        var previous_uv = vec2<f32>(0.0, 0.0);
        var from_velocity = false;
        var has_previous = false;

        // Per-object motion vectors (PBR instances) take priority. A zero
        // validity lane, a non-finite component or an absurd magnitude falls
        // back to the camera path. Zero vector with valid=1 is legal: the
        // surface did not move on screen.
        if (uniforms.size.z > 0.5) {
            let velocity = textureLoad(velocity_texture, pixel, 0);
            let finite = (velocity.x == velocity.x)
                && (velocity.y == velocity.y)
                && (abs(velocity.x) < 1.0e6)
                && (abs(velocity.y) < 1.0e6);
            if (velocity.z > 0.5 && finite) {
                previous_uv = uv + velocity.xy;
                from_velocity = true;
                has_previous = true;
            }
        }

        var expected_linear = 0.0;
        if (!has_previous) {
            let ndc = vec2<f32>(uv.x * 2.0 - 1.0, 1.0 - uv.y * 2.0);
            let relative = uniforms.inv_view_proj * vec4<f32>(ndc, depth, 1.0);
            if (abs(relative.w) > 1.0e-6) {
                let rel = relative.xyz / relative.w;
                let previous = uniforms.prev_view_proj * vec4<f32>(rel + uniforms.eye_delta.xyz, 1.0);
                if (previous.w > 1.0e-6) {
                    let previous_ndc = previous.xyz / previous.w;
                    previous_uv = vec2<f32>(
                        previous_ndc.x * 0.5 + 0.5,
                        0.5 - previous_ndc.y * 0.5,
                    );
                    expected_linear =
                        linear_depth(previous_ndc.z, uniforms.params.x, uniforms.params.y);
                    has_previous = true;
                }
            }
        }

        if (has_previous
            && all(previous_uv >= vec2<f32>(0.0, 0.0))
            && all(previous_uv <= vec2<f32>(1.0, 1.0)))
        {
            let limit = pixel_size() - vec2<i32>(1, 1);
            let previous_pixel = clamp(
                vec2<i32>(previous_uv * uniforms.size.xy),
                vec2<i32>(0, 0),
                limit,
            );
            var history_ok = true;
            // Both paths reject depth discontinuities. The camera path knows
            // the expected previous linear depth; the motion-vector path uses
            // the current depth, which is valid because the vector points at
            // the same surface in the previous frame. A moving object whose
            // depth changed a lot is rejected instead of ghosting.
            var expected = expected_linear;
            if (from_velocity) {
                expected = current_linear;
            }
            let stored_linear = textureLoad(history_depth, previous_pixel, 0).r;
            let tolerance = 0.02 * expected + 0.05;
            history_ok = abs(stored_linear - expected) <= tolerance;
            if (history_ok) {
                let history = textureSampleLevel(
                    history_color,
                    history_sampler,
                    previous_uv,
                    0.0,
                ).rgb;
                color = mix(center, clamp(history, lower, upper), history_weight);
            }
        }
    }

    var out: FragmentOut;
    out.color = vec4<f32>(color, 1.0);
    out.linear_depth = vec4<f32>(current_linear, 0.0, 0.0, 0.0);
    return out;
}

@fragment
fn fs_main(@builtin(position) frag: vec4<f32>) -> FragmentOut {
    return resolve(frag.xy);
}

// Variant used when FXAA is disabled: the resolved image also goes directly to
// the final frame target, so overlay does not need a copy.
@fragment
fn fs_frame(@builtin(position) frag: vec4<f32>) -> FragmentOutFrame {
    let resolved = resolve(frag.xy);
    var out: FragmentOutFrame;
    out.color = resolved.color;
    out.linear_depth = resolved.linear_depth;
    out.frame = resolved.color;
    return out;
}
