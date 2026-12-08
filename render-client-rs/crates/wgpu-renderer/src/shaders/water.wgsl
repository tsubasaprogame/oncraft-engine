// Opt-in camera-centred water plane for terrain scenes.
//
// Vertex positions and normals are camera-relative metres produced by the CPU
// grid build (`water.rs`): positions are world - camera_origin computed in f64,
// normals already include the deterministic three-component vertex wave. This
// shader therefore only applies the shared camera-relative view-projection; it
// never reconstructs an absolute f32 world position.
//
// Group 0 is one uniform (240 bytes). There are no textures and no second
// camera/light. Terrain group 0/1/2/3 and the vegetation groups are untouched:
// water has its own pipeline and bind group.
//
// The fragment mixes deep/shallow water with an approximate sky reflection
// (atmosphere zenith/horizon plus a sun glow), adds a Blinn-Phong sun highlight
// and applies the same exponential height fog as terrain. Output is linear
// radiance plus the settings opacity; the pipeline uses alpha blending, tests
// against the shared depth buffer with LessEqual and writes no depth. There are
// no screen-space reflections, refraction, foam, underwater or water shadows in
// this slice.

struct WaterUniforms {
    view_proj: mat4x4<f32>,
    // World-space camera origin. Also used for the fog height term.
    camera_origin: vec4<f32>,
    // xyz unit direction toward the shared directional light, w reserved.
    light_direction: vec4<f32>,
    // Linear RGB light colour premultiplied by intensity.
    light_color: vec4<f32>,
    deep_color: vec4<f32>,
    shallow_color: vec4<f32>,
    sky_zenith: vec4<f32>,
    sky_horizon: vec4<f32>,
    fog_color: vec4<f32>,
    // x water level, y opacity, z Fresnel strength, w sun specular.
    params0: vec4<f32>,
    // x wave amplitude, y wave frequency, z wave speed, w reserved.
    params1: vec4<f32>,
    // x fog density, y height falloff, z grid radius, w enabled.
    params2: vec4<f32>,
};

@group(0) @binding(0)
var<uniform> water: WaterUniforms;

struct VertexInput {
    @location(0) position: vec3<f32>,
    @location(1) normal: vec3<f32>,
    @location(2) uv: vec2<f32>,
};

struct VertexOutput {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) normal: vec3<f32>,
    @location(1) relative_position: vec3<f32>,
    @location(2) uv: vec2<f32>,
};

@vertex
fn vs_main(input: VertexInput) -> VertexOutput {
    var output: VertexOutput;
    output.clip_position = water.view_proj * vec4<f32>(input.position, 1.0);
    var normal = vec3<f32>(0.0, 1.0, 0.0);
    let normal_length = length(input.normal);
    if (normal_length > 1e-6 && normal_length < 1e6) {
        normal = input.normal / normal_length;
    }
    output.normal = normal;
    output.relative_position = input.position;
    output.uv = input.uv;
    return output;
}

/// Exponential height fog toward the atmosphere/fog colour.
///
/// Mirrors `terrain.wgsl`: density falls off with world height, and the optical
/// depth uses the average of the camera and fragment densities. Distances are
/// camera-relative metres, so the eye sits at the origin.
fn water_fog(color: vec3<f32>, relative_position: vec3<f32>) -> vec3<f32> {
    let distance = length(relative_position);
    let density = max(water.params2.x, 0.0);
    let falloff = max(water.params2.y, 0.0);
    let camera_height = water.camera_origin.y;
    let world_height = camera_height + relative_position.y;
    let density_at_camera = exp(-falloff * max(camera_height, 0.0));
    let density_at_fragment = exp(-falloff * max(world_height, 0.0));
    let average_density = 0.5 * (density_at_camera + density_at_fragment);
    let optical_depth = density * distance * average_density;
    let fog_amount = clamp(1.0 - exp(-max(optical_depth, 0.0)), 0.0, 1.0);
    return mix(color, water.fog_color.rgb, fog_amount);
}

@fragment
fn fs_main(input: VertexOutput) -> @location(0) vec4<f32> {
    var normal = vec3<f32>(0.0, 1.0, 0.0);
    let normal_length = length(input.normal);
    if (normal_length > 1e-6 && normal_length < 1e6) {
        normal = input.normal / normal_length;
    }

    let to_camera = -input.relative_position;
    let view_length = length(to_camera);
    var view = vec3<f32>(0.0, 0.0, 1.0);
    if (view_length > 1e-6) {
        view = to_camera / view_length;
    }
    let n_dot_v = clamp(dot(normal, view), 0.0, 1.0);
    let light = normalize(water.light_direction.xyz);

    // Deep water dominates at steep view angles, shallow water near grazing.
    let body = mix(
        water.deep_color.rgb,
        water.shallow_color.rgb,
        clamp(1.0 - n_dot_v, 0.0, 1.0) * 0.65,
    );

    // Approximate sky reflection: zenith/horizon gradient plus a warm sun glow.
    let reflected = reflect(-view, normal);
    let up = clamp(reflected.y, 0.0, 1.0);
    var sky = mix(water.sky_horizon.rgb, water.sky_zenith.rgb, pow(up, 0.5));
    let sun_alignment = clamp(dot(reflected, light), 0.0, 1.0);
    let sun_glow = 0.6 * pow(sun_alignment, 96.0) + 0.08 * pow(sun_alignment, 8.0);
    sky = sky + water.light_color.rgb * sun_glow;

    // Schlick-style Fresnel: a small base reflectivity plus a grazing term
    // scaled by the caller's strength.
    let fresnel = clamp(
        0.02 + water.params0.z * pow(1.0 - n_dot_v, 5.0),
        0.0,
        1.0,
    );
    var color = mix(body, sky, fresnel);

    // Blinn-Phong sun highlight.
    let half_vector = normalize(view + light);
    let n_dot_l = max(dot(normal, light), 0.0);
    let highlight = pow(max(dot(normal, half_vector), 0.0), 512.0);
    color = color + water.light_color.rgb * highlight * water.params0.w * n_dot_l;

    color = water_fog(color, input.relative_position);
    let alpha = clamp(water.params0.y, 0.0, 1.0);
    return vec4<f32>(max(color, vec3<f32>(0.0)), alpha);
}
