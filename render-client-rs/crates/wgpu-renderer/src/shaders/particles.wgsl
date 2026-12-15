// Opt-in GPU particles: instanced camera-relative billboards with a soft
// depth fade against the scene depth buffer.
//
// Group 0 carries the frame uniform and the shared Depth32Float texture.
// Group 1 carries the emitter atlas (or the built-in soft disc) and a linear
// clamp sampler. The depth texture is also the pass's read-only attachment, so
// the shader loads the same samples the depth test used.
//
// Output is linear radiance: the sRGB target encodes it once, while the
// Rgba16Float HDR path passes it through SSAO/bloom/tonemap.

struct ParticleUniform {
    view_proj: mat4x4<f32>,
    // x near, y far, z horizontal projection scale, w vertical one.
    camera: vec4<f32>,
    // x viewport width, y viewport height.
    params: vec4<f32>,
    // x is 1.0 for orthographic frames, 0.0 for perspective.
    flags: vec4<f32>,
};

@group(0) @binding(0) var<uniform> frame: ParticleUniform;
@group(0) @binding(1) var scene_depth: texture_depth_2d;

@group(1) @binding(0) var particle_texture: texture_2d<f32>;
@group(1) @binding(1) var particle_sampler: sampler;

struct VertexInput {
    @location(0) corner: vec2<f32>,
    @location(1) position_size: vec4<f32>,
    @location(2) color_alpha: vec4<f32>,
    // x rotation radians, y soft depth metres, z atlas cell index.
    @location(3) params: vec4<f32>,
    // x atlas columns, y atlas rows.
    @location(4) atlas: vec4<f32>,
};

struct VertexOutput {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) uv: vec2<f32>,
    @location(1) color: vec3<f32>,
    @location(2) alpha: f32,
    // softness metres, particle linear view depth metres.
    @location(3) softness_depth: vec2<f32>,
};

fn linear_depth(depth: f32) -> f32 {
    let near = max(frame.camera.x, 0.0001);
    let far = max(frame.camera.y, near + 0.001);
    let clamped = clamp(depth, 0.0, 1.0);
    // Orthographic DirectX-style [0, 1] depth is already linear in view
    // distance; perspective depth needs the reciprocal unprojection.
    if (frame.flags.x > 0.5) {
        return near + clamped * (far - near);
    }
    // DirectX-style [0, 1] depth (glam `perspective_rh` / client-core
    // `directx::perspective`), inverted to a positive view distance.
    return (near * far) / max(far - clamped * (far - near), 0.0001);
}

@vertex
fn vs_main(input: VertexInput) -> VertexOutput {
    var out: VertexOutput;

    let center = frame.view_proj * vec4<f32>(input.position_size.xyz, 1.0);
    let view_depth = max(center.w, 0.0001);

    // Rotate the unit quad in the billboard plane, then scale by the world
    // diameter and the projection. `frame.camera.zw` already includes the
    // viewport aspect (and the orthographic half-height when `flags.x` is
    // set), so the quad stays circular in metres. Orthographic clip-w is 1,
    // which makes the perspective divide below a no-op.
    let angle = input.params.x;
    let c = cos(angle);
    let s = sin(angle);
    let rotated = vec2<f32>(
        input.corner.x * c - input.corner.y * s,
        input.corner.x * s + input.corner.y * c,
    );
    let half_size = max(input.position_size.w, 0.0) * 0.5;
    let ndc_offset = rotated * half_size * frame.camera.zw / view_depth;
    out.clip_position = vec4<f32>(
        center.xy + ndc_offset * center.w,
        center.z,
        center.w,
    );

    // top-left texture origin: flip V so the quad's +Y is texture-up.
    let local_uv = vec2<f32>(
        input.corner.x * 0.5 + 0.5,
        0.5 - input.corner.y * 0.5,
    );
    let columns = max(input.atlas.x, 1.0);
    let rows = max(input.atlas.y, 1.0);
    let cell_index = max(input.params.z, 0.0);
    let column = cell_index - floor(cell_index / columns) * columns;
    let row = floor(cell_index / columns);
    out.uv = (local_uv + vec2<f32>(column, row)) / vec2<f32>(columns, rows);

    out.color = input.color_alpha.rgb;
    out.alpha = input.color_alpha.a;
    let particle_depth = center.z / max(center.w, 0.0001);
    out.softness_depth = vec2<f32>(
        max(input.params.y, 0.0),
        linear_depth(particle_depth),
    );
    return out;
}

@fragment
fn fs_main(input: VertexOutput) -> @location(0) vec4<f32> {
    let texel = textureSample(particle_texture, particle_sampler, input.uv);
    var alpha = input.alpha * texel.a;
    if (alpha <= 0.001) {
        discard;
    }

    // Soft particles: fade the sprite as its depth approaches opaque geometry.
    // The quad shares the centre depth, so only the depth-tested part that is
    // in front of the scene is shaded; `softness` makes that edge dissolve.
    let softness = input.softness_depth.x;
    var fade = 1.0;
    if (softness > 0.0) {
        let max_pixel = vec2<i32>(
            max(frame.params.xy - vec2<f32>(1.0), vec2<f32>(0.0)),
        );
        let pixel = clamp(
            vec2<i32>(floor(input.clip_position.xy)),
            vec2<i32>(0, 0),
            max_pixel,
        );
        let scene_linear = linear_depth(textureLoad(scene_depth, pixel, 0));
        let edge = clamp(
            (scene_linear - input.softness_depth.y) / softness,
            0.0,
            1.0,
        );
        fade = edge * edge * (3.0 - 2.0 * edge);
    }

    alpha = alpha * fade;
    if (alpha <= 0.0) {
        discard;
    }
    return vec4<f32>(input.color * texel.rgb, alpha);
}
