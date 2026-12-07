//! Depth-only cascaded shadow pass.
//!
//! One draw per cascade binds the matching light view-projection; the pipeline
//! is created once with front-face culling and slope-scaled depth bias. There
//! is no fragment stage: only the depth attachment is written.
//!
//! PBR instances use the same vertex/instance layouts as `pbr.wgsl`, so the
//! shadow pass can reuse the already uploaded mesh and instance buffers.

struct ShadowUniform {
    view_proj: mat4x4<f32>,
};

@group(0) @binding(0)
var<uniform> shadow: ShadowUniform;

struct VertexInput {
    @location(0) position: vec3<f32>,
    @location(3) model_0: vec4<f32>,
    @location(4) model_1: vec4<f32>,
    @location(5) model_2: vec4<f32>,
    @location(6) model_3: vec4<f32>,
};

@vertex
fn vs_main(input: VertexInput) -> @builtin(position) vec4<f32> {
    // Model columns arrive in the same order as `PbrInstance::model`.
    let model = mat4x4<f32>(
        input.model_0,
        input.model_1,
        input.model_2,
        input.model_3,
    );
    return shadow.view_proj * model * vec4<f32>(input.position, 1.0);
}
