// Depth-only terrain cascaded shadow pass.
//
// One draw per cascade binds the matching camera-relative light view-projection;
// the pipeline is created once with terrain's vertex/instance layouts and no
// culling (a heightfield is a single-sided sheet, so front-face culling used by
// the closed PBR meshes would drop the casters). There is no fragment stage:
// only depth is written.
//
// Positions arrive chunk-local and the instance translation maps them into the
// same camera-relative space the terrain colour shader uses. The light matrices
// are computed with the eye at the origin, so shadow positions never touch an
// absolute world-space f32.

struct ShadowTerrainUniform {
    view_proj: mat4x4<f32>,
};

@group(0) @binding(0)
var<uniform> shadow: ShadowTerrainUniform;

struct VertexInput {
    @location(0) position: vec3<f32>,
    @location(4) translation: vec4<f32>,
};

@vertex
fn vs_main(input: VertexInput) -> @builtin(position) vec4<f32> {
    let relative_position = input.position + input.translation.xyz;
    return shadow.view_proj * vec4<f32>(relative_position, 1.0);
}
