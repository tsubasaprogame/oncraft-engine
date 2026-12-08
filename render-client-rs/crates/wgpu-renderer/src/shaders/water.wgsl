// Opt-in camera-centred water plane for terrain scenes.
//
// Vertex positions and normals are camera-relative metres produced by the CPU
// grid build (`water.rs`): positions are world - camera_origin computed in f64,
// normals already include the deterministic three-component vertex wave. This
// shader therefore only applies the shared camera-relative view-projection; it
// never reconstructs an absolute f32 world position.
//
// Group 0 is one uniform (304 bytes). Group 1 is the depth-aware block: the
// camera-relative inverse view-projection, the shared scene `Depth32Float`
// texture (bound read-only as the same pass's depth attachment) and a
// non-filtering sampler. Group 2 is the resolved scene colour copied by the
// renderer before this pass plus a linear clamp sampler; water samples that
// copy, never the colour attachment it writes. There is no second camera, light
// or render target. Terrain group 0/1/2/3 and the vegetation groups are
// untouched: water has its own pipeline and bind groups.
//
// The fragment reconstructs the scene position under the water fragment,
// computes the vertical water column `surface_y - scene_y`, and uses it for a
// shallow tint, a transparent-to-opaque alpha ramp and a deterministic foam
// band at the shoreline. Background depth (1.0) and degenerate reconstructions
// fall back to the deep-water column, so no NaN reaches the colour. Two
// normal-driven screen-space samples add SSR: a Fresnel-weighted reflection
// from the resolved colour (validated against UV bounds and depth, falling back
// to the sky/sun gradient) and a thin-water refraction tint. A Blinn-Phong sun
// highlight and the same exponential height fog as terrain follow. The far edge
// of the graded LOD mesh fades out over the last third of its outer radius.
// Output is linear radiance plus the depth-dependent alpha; the pipeline uses
// alpha blending, tests against the shared depth buffer with LessEqual and
// writes no depth.
//
// There are no planar reflections, a second camera/light, underwater rendering
// or water shadows in this slice.

struct WaterUniforms {
    view_proj: mat4x4<f32>,
    // World-space camera origin. Also used for the fog height term and to
    // recover world XZ for the foam noise.
    camera_origin: vec4<f32>,
    // xyz unit direction toward the shared directional light, w reserved.
    light_direction: vec4<f32>,
    // Linear RGB light colour premultiplied by intensity.
    light_color: vec4<f32>,
    deep_color: vec4<f32>,
    shallow_color: vec4<f32>,
    foam_color: vec4<f32>,
    sky_zenith: vec4<f32>,
    sky_horizon: vec4<f32>,
    fog_color: vec4<f32>,
    // x water level, y opacity, z Fresnel strength, w sun specular.
    params0: vec4<f32>,
    // x wave amplitude, y wave frequency, z wave speed, w reserved.
    params1: vec4<f32>,
    // x fog density, y height falloff, z outer LOD radius, w enabled.
    params2: vec4<f32>,
    // x refraction depth, y refraction strength, z foam thickness,
    // w foam strength.
    params3: vec4<f32>,
    // x Fresnel F0, y Schlick exponent, z reflection strength,
    // w elapsed seconds for foam noise.
    params4: vec4<f32>,
    // x scene-reflection strength, y scene-refraction strength, z reserved,
    // w resolved-scene-colour flag.
    params5: vec4<f32>,
};

struct WaterDepthUniforms {
    inverse_view_proj: mat4x4<f32>,
};

@group(0) @binding(0)
var<uniform> water: WaterUniforms;

@group(1) @binding(0)
var<uniform> water_depth: WaterDepthUniforms;

@group(1) @binding(1)
var scene_depth: texture_depth_2d;

@group(1) @binding(2)
var scene_depth_sampler: sampler;

@group(2) @binding(0)
var scene_color: texture_2d<f32>;

@group(2) @binding(1)
var scene_color_sampler: sampler;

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

/// `value` when finite, otherwise `fallback`. WGSL has no `isNan`/`isInf`;
/// `value == value` rejects NaN and the magnitude bound rejects infinity.
fn finite_or(value: f32, fallback: f32) -> f32 {
    if (value == value && abs(value) < 1.0e9) {
        return value;
    }
    return fallback;
}

/// Reconstruct a camera-relative scene position from the shared depth buffer.
///
/// The projection is DirectX-style with depth in `0..1`; `uv` is top-left, so
/// NDC y flips. A degenerate `w` returns the origin rather than dividing by
/// zero; every component is then sanitized by the caller.
fn reconstruct_scene(uv: vec2<f32>, depth: f32) -> vec3<f32> {
    let ndc = vec2<f32>(uv.x * 2.0 - 1.0, 1.0 - uv.y * 2.0);
    let clip = vec4<f32>(ndc, depth, 1.0);
    let homogeneous = water_depth.inverse_view_proj * clip;
    let w = homogeneous.w;
    if (!(abs(w) > 1.0e-6) || !(abs(w) < 1.0e9)) {
        return vec3<f32>(0.0);
    }
    let point = homogeneous.xyz / w;
    return vec3<f32>(
        finite_or(point.x, 0.0),
        finite_or(point.y, 0.0),
        finite_or(point.z, 0.0),
    );
}

/// Smoothstep with safe edges: non-finite inputs and inverted edges return 0.
fn safe_smoothstep(edge0: f32, edge1: f32, value: f32) -> f32 {
    if (!(edge1 > edge0) || !(value == value)) {
        return 0.0;
    }
    let t = clamp((value - edge0) / (edge1 - edge0), 0.0, 1.0);
    return t * t * (3.0 - 2.0 * t);
}

/// True when the UV is finite and strictly inside the screen guard. Mirrors
/// `water_screen_uv_in_bounds` on the CPU.
fn screen_uv_valid(uv: vec2<f32>) -> bool {
    return uv.x == uv.x && uv.y == uv.y
        && uv.x >= 0.001 && uv.x <= 0.999
        && uv.y >= 0.001 && uv.y <= 0.999;
}

/// Normal-driven screen-space distortion. Mirrors
/// `water_distorted_screen_uv`; the caller validates bounds.
fn distorted_screen_uv(
    fragment_uv: vec2<f32>,
    normal: vec3<f32>,
    strength: f32,
    scale: f32,
) -> vec2<f32> {
    let offset = vec2<f32>(normal.x, normal.z) * clamp(strength, 0.0, 1.0) * scale;
    return fragment_uv + offset;
}

/// Distance fade over the last third of the graded LOD mesh. Hides the outer
/// edge instead of ending the water plane at a hard radius.
fn water_distance_fade(relative_position: vec3<f32>) -> f32 {
    let outer = max(water.params2.z, 1.0);
    let distance = length(relative_position.xz);
    return 1.0 - safe_smoothstep(outer * 0.66, outer, distance);
}

/// Deterministic two-octave wave noise for the foam band, `0..=1`.
///
/// Mirrors `water_foam_noise` on the CPU with world XZ and elapsed seconds.
/// There is no RNG and no screen-space term, so the same shore gives the same
/// foam at the same time.
fn foam_noise(world_x: f32, world_z: f32, elapsed: f32) -> f32 {
    let cross = sin(world_x * 0.9 + elapsed * 0.8) * cos(world_z * 1.1 - elapsed * 0.6);
    let diagonal = sin((world_x + world_z) * 1.9 - elapsed * 1.3);
    let first = 0.5 + 0.5 * cross;
    let second = 0.5 + 0.5 * diagonal;
    return clamp(0.65 * first + 0.35 * second, 0.0, 1.0);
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

    // --- Depth-aware refraction -------------------------------------------------
    let screen = vec2<f32>(textureDimensions(scene_depth));
    let screen_size = max(screen, vec2<f32>(1.0));
    let fragment_uv = clamp(input.clip_position.xy / screen_size, vec2<f32>(0.0), vec2<f32>(1.0));

    // A normal-driven displacement makes the sampled depth follow the wave
    // surface. The same UV also feeds the screen-space refraction sample.
    // Flat water has zero XZ normal, so the offset vanishes and camera-relative
    // precision is unaffected.
    let refraction_strength = clamp(water.params3.y, 0.0, 1.0);
    let refraction_uv = distorted_screen_uv(fragment_uv, normal, refraction_strength, 0.012);
    let sample_uv = clamp(refraction_uv, vec2<f32>(0.001), vec2<f32>(0.999));

    let scene_depth_value = textureSampleLevel(scene_depth, scene_depth_sampler, sample_uv, 0);
    let background = !(scene_depth_value < 0.999999);
    let deep_thickness = max(water.params3.x, 0.05);
    var thickness = deep_thickness;
    if (!background) {
        let scene_relative = reconstruct_scene(sample_uv, scene_depth_value);
        let raw = input.relative_position.y - scene_relative.y;
        thickness = clamp(finite_or(raw, deep_thickness), 0.0, 1.0e6);
    }

    let depth_fade = safe_smoothstep(0.0, deep_thickness, thickness);
    let resolve_active = water.params5.w > 0.5;
    let scene_reflection_strength = clamp(water.params5.x, 0.0, 1.0);
    let scene_refraction_strength = clamp(water.params5.y, 0.0, 1.0);

    // --- Screen-space colour refraction ----------------------------------------
    // Thin water shows the resolved scene colour; deep water keeps its body
    // colour. The sample is skipped outside the screen and the deep fallback is
    // used instead, so no out-of-bounds texture read can reach the colour.
    var refracted = vec3<f32>(0.0);
    var refraction_valid = false;
    if (resolve_active && scene_refraction_strength > 0.0 && screen_uv_valid(refraction_uv)) {
        refracted = textureSampleLevel(scene_color, scene_color_sampler, refraction_uv, 0).rgb;
        refraction_valid = true;
    }

    // Thin water is lighter and more transparent; deep water keeps the
    // configured opacity so it reads as water.
    let angle_mix = clamp(1.0 - n_dot_v, 0.0, 1.0) * 0.65;
    let body_deep = mix(water.deep_color.rgb, water.shallow_color.rgb, angle_mix);
    var body = mix(water.shallow_color.rgb, body_deep, depth_fade);
    if (refraction_valid) {
        let refraction_weight = clamp(scene_refraction_strength * (1.0 - depth_fade), 0.0, 1.0);
        body = mix(body, refracted, refraction_weight);
    }
    var alpha = clamp(water.params0.y, 0.0, 1.0);
    alpha = clamp(alpha * (1.0 - refraction_strength * (1.0 - depth_fade)), 0.0, 1.0);

    // --- Deterministic shoreline foam ------------------------------------------
    let world_x = water.camera_origin.x + input.relative_position.x;
    let world_z = water.camera_origin.z + input.relative_position.z;
    let noise = foam_noise(world_x, world_z, max(water.params4.w, 0.0));
    let foam_thickness = max(water.params3.z, 0.0);
    let foam_strength = clamp(water.params3.w, 0.0, 1.0);
    var foam = 0.0;
    if (foam_thickness > 0.0 && foam_strength > 0.0) {
        let band = 1.0 - safe_smoothstep(foam_thickness * 0.5, foam_thickness, thickness);
        foam = clamp(band * foam_strength * (0.35 + 0.65 * noise), 0.0, 1.0);
    }
    body = mix(body, water.foam_color.rgb, foam);
    alpha = clamp(max(alpha, foam * 0.9), 0.0, 1.0);

    // --- Physically shaped sky reflection --------------------------------------
    // The reflected ray selects the atmosphere zenith/horizon colour; grazing
    // view angles see more horizon and receive a stronger Schlick term.
    let reflected = reflect(-view, normal);
    let up = clamp(reflected.y, 0.0, 1.0);
    var sky = mix(water.sky_horizon.rgb, water.sky_zenith.rgb, pow(up, 0.5));
    let sun_alignment = clamp(dot(reflected, light), 0.0, 1.0);
    let sun_glow = 0.6 * pow(sun_alignment, 96.0) + 0.08 * pow(sun_alignment, 8.0);
    sky = (sky + water.light_color.rgb * sun_glow) * max(water.params4.z, 0.0);

    // --- Screen-space colour reflection ---------------------------------------
    // Validate the distorted UV and the resolved depth before trusting the
    // sample; out-of-screen or background depth keeps the sky/sun fallback.
    var reflection = sky;
    if (resolve_active && scene_reflection_strength > 0.0) {
        let reflection_uv = distorted_screen_uv(
            fragment_uv,
            normal,
            0.5 + 0.5 * clamp(1.0 - n_dot_v, 0.0, 1.0),
            0.050,
        );
        if (screen_uv_valid(reflection_uv)) {
            let reflection_depth =
                textureSampleLevel(scene_depth, scene_depth_sampler, reflection_uv, 0);
            if (reflection_depth == reflection_depth
                && reflection_depth >= 0.0
                && reflection_depth < 0.999999) {
                let reflected_scene =
                    textureSampleLevel(scene_color, scene_color_sampler, reflection_uv, 0).rgb;
                reflection = mix(sky, reflected_scene, scene_reflection_strength);
            }
        }
    }

    // Schlick: F0 + (1 - F0) * (1 - N.V)^power, with the caller's grazing
    // multiplier. Water is dielectric, so the default F0 is 0.02.
    let f0 = clamp(water.params4.x, 0.0, 1.0);
    let exponent = max(water.params4.y, 1.0);
    let fresnel = clamp(
        f0 + (1.0 - f0) * pow(1.0 - n_dot_v, exponent) * max(water.params0.z, 0.0),
        0.0,
        1.0,
    );
    var color = mix(body, reflection, fresnel);

    // Blinn-Phong sun highlight.
    let half_vector = normalize(view + light);
    let n_dot_l = max(dot(normal, light), 0.0);
    let highlight = pow(max(dot(normal, half_vector), 0.0), 512.0);
    color = color + water.light_color.rgb * highlight * water.params0.w * n_dot_l;

    // Fade the graded LOD mesh out before its outer edge so the plane does not
    // visibly end at a hard radius.
    alpha = clamp(alpha * water_distance_fade(input.relative_position), 0.0, 1.0);

    color = water_fog(color, input.relative_position);
    return vec4<f32>(max(color, vec3<f32>(0.0)), alpha);
}
