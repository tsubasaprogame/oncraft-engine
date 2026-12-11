// Static imported-model scene: one directional light, metallic/roughness
// factors and an optional base-colour texture. The renderer supplies a
// camera-relative view-projection and a shared depth attachment, so imported
// meshes depth-test against the rest of the frame.

struct Frame {
    view_proj: mat4x4<f32>,
    camera_position: vec4<f32>,
    light_direction: vec4<f32>,
    light_color: vec4<f32>,
    ambient: vec4<f32>,
    // World-space translation applied to every imported draw. The renderer
    // sets `-eye` for a camera-relative `CameraFrame`; the scene stays
    // authored in world space.
    scene_translation: vec4<f32>,
};

@group(0) @binding(0) var<uniform> frame: Frame;

@group(1) @binding(0) var base_texture: texture_2d<f32>;
@group(1) @binding(1) var base_sampler: sampler;

struct VsIn {
    @location(0) position: vec3<f32>,
    @location(1) normal: vec3<f32>,
    @location(2) uv: vec2<f32>,
    @location(4) model_0: vec4<f32>,
    @location(5) model_1: vec4<f32>,
    @location(6) model_2: vec4<f32>,
    @location(7) model_3: vec4<f32>,
    @location(8) normal_0: vec4<f32>,
    @location(9) normal_1: vec4<f32>,
    @location(10) normal_2: vec4<f32>,
    @location(11) base_color: vec4<f32>,
    @location(12) emissive_flags: vec4<f32>,
    @location(13) params: vec4<f32>,
};

struct VsOut {
    @builtin(position) clip: vec4<f32>,
    @location(0) normal: vec3<f32>,
    @location(1) uv: vec2<f32>,
    @location(2) world: vec3<f32>,
    @location(3) base_color: vec4<f32>,
    @location(4) emissive_flags: vec4<f32>,
    @location(5) params: vec4<f32>,
};

@vertex
fn vs_main(input: VsIn) -> VsOut {
    let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3);
    let normal_matrix = mat3x3<f32>(
        input.normal_0.xyz,
        input.normal_1.xyz,
        input.normal_2.xyz,
    );
    let world = model * vec4<f32>(input.position, 1.0);
    let translated = vec4<f32>(
        world.xyz + frame.scene_translation.xyz,
        world.w,
    );
    var out: VsOut;
    out.clip = frame.view_proj * translated;
    out.normal = normal_matrix * input.normal;
    out.uv = input.uv;
    out.world = translated.xyz;
    out.base_color = input.base_color;
    out.emissive_flags = input.emissive_flags;
    out.params = input.params;
    return out;
}

@fragment
fn fs_main(input: VsOut) -> @location(0) vec4<f32> {
    var base = input.base_color;
    if (input.emissive_flags.w > 0.5) {
        base = base * textureSample(base_texture, base_sampler, input.uv);
    }
    let alpha_cutoff = input.params.z;
    if (alpha_cutoff > 0.0 && base.a < alpha_cutoff) {
        discard;
    }

    let normal = normalize(input.normal);
    let light_direction = normalize(frame.light_direction.xyz);
    let view_direction = normalize(frame.camera_position.xyz - input.world);
    let half_vector = normalize(light_direction + view_direction);

    let metallic = clamp(input.params.x, 0.0, 1.0);
    let roughness = clamp(input.params.y, 0.04, 1.0);
    let ndotl = max(dot(normal, light_direction), 0.0);
    let ndoth = max(dot(normal, half_vector), 0.0);
    let specular_power = mix(256.0, 16.0, roughness);
    let specular = pow(ndoth, specular_power) * mix(0.04, 1.0, metallic);

    let diffuse = base.rgb * (1.0 - metallic);
    let direct = frame.light_color.rgb * ndotl;
    let ambient = frame.ambient.rgb * base.rgb;
    let emissive = input.emissive_flags.rgb;
    let color = ambient + direct * (diffuse + vec3<f32>(specular)) + emissive;
    // `params.w` marks blend materials. Opaque and masked fragments write a
    // fully opaque alpha so the colour target stays valid for compositing.
    let alpha = select(1.0, clamp(base.a, 0.0, 1.0), input.params.w > 0.5);
    return vec4<f32>(color, alpha);
}
