//! PBR baseline: metallic/roughness material, one directional light and a
//! small set of CPU-authored meshes.
//!
//! ## Color pipeline
//!
//! [`Material::base_color`] is linear RGBA. Colours authored in sRGB must be
//! decoded once, before they reach the GPU: use [`Material::from_srgb`]. The
//! shader also carries an explicit `srgb_to_linear` branch for data that is
//! still sRGB-encoded (`Material::srgb_encoded`); its flag is part of the
//! packed material parameters. The fragment shader outputs linear radiance.
//! The current target (`Rgba8UnormSrgb`) performs the sRGB encode on write.
//!
//! ## Lighting
//!
//! One directional light (linear colour, intensity, unit direction toward the
//! light) plus a constant linear ambient term. The frame uniform also carries
//! four CSM light matrices and split distances; `pbr.wgsl` samples the
//! layered depth map with a 3×3 comparison-sampler PCF. Directional light is
//! attenuated by that visibility; ambient and emissive stay unshadowed.
//!
//! ## IBL
//!
//! [`PbrFrame::ibl`] is an optional [`Ibl`] baked by [`crate::ibl`]. When it is
//! absent or disabled, the shader keeps the constant-ambient branch and the
//! frame stays pixel-identical to the pre-IBL path. When enabled, ambient uses
//! SH9 irradiance and specular adds the prefiltered cubemap scaled by the
//! analytic split-sum approximation.
//!
//! ## Exact next step
//!
//! The opt-in HDR path, CSM and IBL now share the frame uniform/graph. Next is
//! SSAO and bloom; CSM quality still needs bias tuning against real terrain
//! geometry.

use bytemuck::{Pod, Zeroable};
use glam::{Mat3, Mat4, Vec3};

use crate::ibl::{f32_to_f16_bits, Ibl, IblSettings, IblUniform};
use crate::renderer::DEPTH_FORMAT;
use crate::scene::{self, Vertex, VERTEX_BYTES};
use crate::shadow::{CsmFrame, ShadowRenderer, CASCADE_COUNT};

/// One directional light for the PBR baseline.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct DirectionalLight {
    /// Unit direction from the surface toward the light. Normalized again
    /// when packed; a zero vector falls back to [`Self::DEFAULT_DIRECTION`].
    pub direction: [f32; 3],
    /// Linear RGB light colour.
    pub color: [f32; 3],
    /// Radiant intensity multiplier. The baseline is not physically
    /// calibrated; 3.0 keeps a white material readable on the sRGB target.
    pub intensity: f32,
    /// Linear RGB ambient irradiance added to every surface.
    pub ambient: [f32; 3],
}

impl DirectionalLight {
    pub const DEFAULT_DIRECTION: [f32; 3] = [0.45, 1.0, 0.3];

    /// Normalized direction toward the light, with a stable fallback.
    pub fn unit_direction(&self) -> Vec3 {
        let direction = Vec3::from(self.direction);
        if direction.length_squared() > 1e-8 {
            direction.normalize()
        } else {
            Vec3::from(Self::DEFAULT_DIRECTION).normalize()
        }
    }
}

impl Default for DirectionalLight {
    fn default() -> Self {
        Self {
            direction: Self::DEFAULT_DIRECTION,
            color: [1.0, 0.96, 0.9],
            intensity: 3.0,
            ambient: [0.025, 0.03, 0.04],
        }
    }
}

/// Convert one sRGB channel to linear. Values outside `0..1` are clamped:
/// they are not valid sRGB and would otherwise produce NaN in `pow`.
pub fn srgb_to_linear_channel(value: f32) -> f32 {
    let value = value.clamp(0.0, 1.0);
    if value <= 0.04045 {
        value / 12.92
    } else {
        ((value + 0.055) / 1.055).powf(2.4)
    }
}

/// CPU-side metallic/roughness material.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Material {
    /// Linear RGBA base colour. Alpha is preserved but the baseline pipeline
    /// is opaque, so alpha is not blended.
    pub base_color: [f32; 4],
    /// 0 — dielectric, 1 — metal.
    pub metallic: f32,
    /// Perceptual roughness in `0.04..=1`; clamped when packed.
    pub roughness: f32,
    /// Linear RGB emissive radiance added after direct and ambient light.
    pub emissive: [f32; 3],
    /// `true` only when `base_color.rgb` is still sRGB-encoded and the shader
    /// must decode it. [`Material::from_srgb`] decodes on the CPU and leaves
    /// this `false`.
    pub base_color_is_srgb: bool,
}

impl Material {
    /// Linear-colour constructor.
    pub fn new(base_color: [f32; 4], metallic: f32, roughness: f32, emissive: [f32; 3]) -> Self {
        Self {
            base_color,
            metallic,
            roughness,
            emissive,
            base_color_is_srgb: false,
        }
    }

    /// Decode an sRGB base colour to linear once, on the CPU.
    pub fn from_srgb(
        base_color_srgb: [f32; 4],
        metallic: f32,
        roughness: f32,
        emissive: [f32; 3],
    ) -> Self {
        Self {
            base_color: [
                srgb_to_linear_channel(base_color_srgb[0]),
                srgb_to_linear_channel(base_color_srgb[1]),
                srgb_to_linear_channel(base_color_srgb[2]),
                base_color_srgb[3],
            ],
            metallic,
            roughness,
            emissive,
            base_color_is_srgb: false,
        }
    }

    /// Keep the supplied base colour sRGB-encoded and let the shader decode
    /// it. Prefer [`Self::from_srgb`] when the CPU already owns the data.
    pub fn srgb_encoded(
        base_color_srgb: [f32; 4],
        metallic: f32,
        roughness: f32,
        emissive: [f32; 3],
    ) -> Self {
        Self {
            base_color: base_color_srgb,
            metallic,
            roughness,
            emissive,
            base_color_is_srgb: true,
        }
    }

    /// Pack into the GPU-facing material block used by [`PbrInstance`].
    pub fn uniform(&self) -> MaterialUniform {
        MaterialUniform {
            base_color: self.base_color,
            emissive: [
                self.emissive[0].max(0.0),
                self.emissive[1].max(0.0),
                self.emissive[2].max(0.0),
                0.0,
            ],
            params: [
                self.metallic.clamp(0.0, 1.0),
                self.roughness.clamp(0.04, 1.0),
                if self.base_color_is_srgb { 1.0 } else { 0.0 },
                0.0,
            ],
        }
    }
}

impl Default for Material {
    fn default() -> Self {
        Self {
            base_color: [0.82, 0.82, 0.84, 1.0],
            metallic: 0.0,
            roughness: 0.55,
            emissive: [0.0, 0.0, 0.0],
            base_color_is_srgb: false,
        }
    }
}

/// GPU-facing material block. Every member is 16-byte aligned, matching the
/// WGSL uniform/vertex layout used by `pbr.wgsl`.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct MaterialUniform {
    /// Linearly encoded RGBA base colour.
    pub base_color: [f32; 4],
    /// Linear RGB emissive, `w` reserved.
    pub emissive: [f32; 4],
    /// `x` metallic, `y` roughness, `z` base colour is sRGB, `w` reserved.
    pub params: [f32; 4],
}

impl Default for MaterialUniform {
    fn default() -> Self {
        Material::default().uniform()
    }
}

/// Per-frame PBR uniform: camera, one directional light, ambient and CSM.
///
/// Existing fields keep their offsets. Shadow data is appended:
/// `light_view_proj` at 128, `cascade_splits` at 384, `shadow_params` at 400.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct PbrFrameUniform {
    pub view_proj: [[f32; 4]; 4],
    /// World-space camera position, `w` unused.
    pub camera_position: [f32; 4],
    /// Unit direction toward the light, `w` unused.
    pub light_direction: [f32; 4],
    /// Linear RGB colour premultiplied by intensity, `w` unused.
    pub light_color: [f32; 4],
    /// Linear RGB ambient irradiance, `w` unused.
    pub ambient: [f32; 4],
    /// Light view-projection per cascade, columns of each matrix.
    pub light_view_proj: [[[f32; 4]; 4]; CASCADE_COUNT],
    /// Far view-space distance of each cascade, `w` unused.
    pub cascade_splits: [f32; 4],
    /// `x` shadow texel in UV, `y` compare bias, `z` reserved,
    /// `w` active cascade count (`0` disables sampling).
    pub shadow_params: [f32; 4],
}

impl PbrFrameUniform {
    /// Pack the view and lighting for one frame without shadows.
    pub fn new(view_proj: Mat4, eye: Vec3, light: &DirectionalLight) -> Self {
        let direction = light.unit_direction();
        let intensity = light.intensity.max(0.0);
        Self {
            view_proj: view_proj.to_cols_array_2d(),
            camera_position: [eye.x, eye.y, eye.z, 1.0],
            light_direction: [direction.x, direction.y, direction.z, 0.0],
            light_color: [
                light.color[0].max(0.0) * intensity,
                light.color[1].max(0.0) * intensity,
                light.color[2].max(0.0) * intensity,
                0.0,
            ],
            ambient: [
                light.ambient[0].max(0.0),
                light.ambient[1].max(0.0),
                light.ambient[2].max(0.0),
                0.0,
            ],
            light_view_proj: [Mat4::IDENTITY.to_cols_array_2d(); CASCADE_COUNT],
            cascade_splits: [0.0; 4],
            shadow_params: [0.0; 4],
        }
    }

    /// Pack the same frame plus the cascades used by `pbr.wgsl`.
    pub fn with_csm(view_proj: Mat4, eye: Vec3, light: &DirectionalLight, csm: &CsmFrame) -> Self {
        let mut uniform = Self::new(view_proj, eye, light);
        for (target, matrix) in uniform
            .light_view_proj
            .iter_mut()
            .zip(csm.light_view_proj.iter())
        {
            *target = matrix.to_cols_array_2d();
        }
        uniform.cascade_splits = csm.splits;
        uniform.shadow_params = [csm.texel_uv, csm.depth_bias, 0.0, csm.cascade_count as f32];
        uniform
    }
}

impl Default for PbrFrameUniform {
    fn default() -> Self {
        Self::new(Mat4::IDENTITY, Vec3::ZERO, &DirectionalLight::default())
    }
}

/// Mesh selected by a [`PbrDraw`]. Both meshes use [`Vertex`] and 32-bit
/// indices.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum PbrMesh {
    Cube,
    Sphere,
}

/// One CPU-authored PBR draw. The renderer batches these by mesh into one
/// instanced draw per mesh; there is no per-object bind group.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct PbrDraw {
    pub mesh: PbrMesh,
    pub model: Mat4,
    pub material: Material,
}

impl PbrDraw {
    pub fn cube(model: Mat4, material: Material) -> Self {
        Self {
            mesh: PbrMesh::Cube,
            model,
            material,
        }
    }

    pub fn sphere(model: Mat4, material: Material) -> Self {
        Self {
            mesh: PbrMesh::Sphere,
            model,
            material,
        }
    }
}

/// One frame of PBR content. The renderer draws nothing when `draws` is empty,
/// so callers that do not use PBR keep the existing frame path untouched.
#[derive(Clone, Debug, PartialEq)]
pub struct PbrFrame {
    pub light: DirectionalLight,
    pub draws: Vec<PbrDraw>,
    /// Render the CSM depth pass and sample it in the PBR shader. Disable it
    /// for A/B probes or debug views; an empty frame is always a no-op.
    pub shadows: bool,
    /// Opt-in image-based lighting. `None` keeps the constant-ambient shader
    /// path exactly as it was before IBL existed.
    pub ibl: Option<Ibl>,
}

impl Default for PbrFrame {
    fn default() -> Self {
        Self {
            light: DirectionalLight::default(),
            draws: Vec::new(),
            shadows: true,
            ibl: None,
        }
    }
}

impl PbrFrame {
    pub fn new(light: DirectionalLight) -> Self {
        Self {
            light,
            draws: Vec::new(),
            shadows: true,
            ibl: None,
        }
    }

    pub fn with_draws(light: DirectionalLight, draws: Vec<PbrDraw>) -> Self {
        Self {
            light,
            draws,
            shadows: true,
            ibl: None,
        }
    }

    /// Turn CSM sampling on or off for this frame.
    pub fn with_shadows(mut self, enabled: bool) -> Self {
        self.shadows = enabled;
        self
    }

    /// Shorthand for [`Self::with_shadows`] with `false`.
    pub fn without_shadows(self) -> Self {
        self.with_shadows(false)
    }

    /// Attach a prebuilt IBL bake. Generate it once with [`Ibl::generate`] and
    /// reuse it across frames; the renderer uploads the texture only when the
    /// settings change.
    pub fn with_ibl(mut self, ibl: Ibl) -> Self {
        self.ibl = Some(ibl);
        self
    }

    /// Bake and attach IBL from settings. This is CPU work, so prefer
    /// [`Self::with_ibl`] when the settings are stable across frames.
    pub fn with_ibl_settings(self, settings: IblSettings) -> Self {
        self.with_ibl(Ibl::generate(settings))
    }

    /// Remove IBL and restore the constant-ambient path.
    pub fn without_ibl(mut self) -> Self {
        self.ibl = None;
        self
    }

    pub fn is_empty(&self) -> bool {
        self.draws.is_empty()
    }

    pub fn push(&mut self, draw: PbrDraw) -> &mut Self {
        self.draws.push(draw);
        self
    }
}

/// GPU instance block. Model and normal matrices are stored as columns, the
/// same convention as `scene.wgsl` and `glam::Mat4::to_cols_array_2d`.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct PbrInstance {
    pub model: [[f32; 4]; 4],
    /// Columns of the inverse-transpose upper-left 3x3, `w` unused.
    pub normal: [[f32; 4]; 3],
    pub material: MaterialUniform,
}

pub const PBR_INSTANCE_BYTES: usize = std::mem::size_of::<PbrInstance>();

impl PbrInstance {
    /// Pack one draw. A singular model matrix falls back to an identity
    /// normal matrix instead of producing NaNs.
    pub fn from_draw(draw: &PbrDraw) -> Self {
        let linear = Mat3::from_mat4(draw.model);
        let normal = if linear.determinant().abs() > 1e-8 {
            linear.inverse().transpose()
        } else {
            Mat3::IDENTITY
        };
        let normal = normal.to_cols_array_2d();
        Self {
            model: draw.model.to_cols_array_2d(),
            normal: [
                [normal[0][0], normal[0][1], normal[0][2], 0.0],
                [normal[1][0], normal[1][1], normal[1][2], 0.0],
                [normal[2][0], normal[2][1], normal[2][2], 0.0],
            ],
            material: draw.material.uniform(),
        }
    }
}

const PBR_VERTEX_ATTRIBUTES: [wgpu::VertexAttribute; 3] = [
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x3,
        offset: 0,
        shader_location: 0,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x3,
        offset: 12,
        shader_location: 1,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x2,
        offset: 24,
        shader_location: 2,
    },
];

const PBR_INSTANCE_ATTRIBUTES: [wgpu::VertexAttribute; 10] = [
    // model columns
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 0,
        shader_location: 3,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 16,
        shader_location: 4,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 32,
        shader_location: 5,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 48,
        shader_location: 6,
    },
    // normal-matrix columns
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 64,
        shader_location: 7,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 80,
        shader_location: 8,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 96,
        shader_location: 9,
    },
    // material
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 112,
        shader_location: 10,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 128,
        shader_location: 11,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 144,
        shader_location: 12,
    },
];

pub(crate) fn pbr_vertex_layout() -> wgpu::VertexBufferLayout<'static> {
    wgpu::VertexBufferLayout {
        array_stride: VERTEX_BYTES as u64,
        step_mode: wgpu::VertexStepMode::Vertex,
        attributes: &PBR_VERTEX_ATTRIBUTES,
    }
}

pub(crate) fn pbr_instance_layout() -> wgpu::VertexBufferLayout<'static> {
    wgpu::VertexBufferLayout {
        array_stride: PBR_INSTANCE_BYTES as u64,
        step_mode: wgpu::VertexStepMode::Instance,
        attributes: &PBR_INSTANCE_ATTRIBUTES,
    }
}

/// One PBR pipeline for a concrete color target format. The default sRGB path
/// and the opt-in HDR path use identical state except for the attachment
/// format, which wgpu requires to match the render pass exactly.
fn create_pbr_pipeline(
    device: &wgpu::Device,
    shader: &wgpu::ShaderModule,
    layout: &wgpu::PipelineLayout,
    color_format: wgpu::TextureFormat,
    label: &str,
) -> wgpu::RenderPipeline {
    device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some(label),
        layout: Some(layout),
        vertex: wgpu::VertexState {
            module: shader,
            entry_point: Some("vs_main"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            buffers: &[Some(pbr_vertex_layout()), Some(pbr_instance_layout())],
        },
        primitive: wgpu::PrimitiveState {
            topology: wgpu::PrimitiveTopology::TriangleList,
            strip_index_format: None,
            front_face: wgpu::FrontFace::Ccw,
            cull_mode: Some(wgpu::Face::Back),
            ..Default::default()
        },
        depth_stencil: Some(wgpu::DepthStencilState {
            format: DEPTH_FORMAT,
            depth_write_enabled: Some(true),
            depth_compare: Some(wgpu::CompareFunction::LessEqual),
            stencil: wgpu::StencilState::default(),
            bias: wgpu::DepthBiasState::default(),
        }),
        multisample: wgpu::MultisampleState::default(),
        fragment: Some(wgpu::FragmentState {
            module: shader,
            entry_point: Some("fs_main"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            targets: &[Some(wgpu::ColorTargetState {
                format: color_format,
                blend: None,
                write_mask: wgpu::ColorWrites::ALL,
            })],
        }),
        multiview_mask: None,
        cache: None,
    })
}

/// Cube with per-face normals and UVs. Winding is CCW seen from outside, so
/// the PBR pipeline can cull back faces.
pub fn cube_mesh() -> (Vec<Vertex>, Vec<u32>) {
    let mut vertices = Vec::with_capacity(24);
    let mut indices = Vec::with_capacity(36);
    // Unit vectors in the face plane; cross(u, v) is the outward normal.
    let faces: [([f32; 3], [f32; 3], [f32; 3]); 6] = [
        ([1.0, 0.0, 0.0], [0.0, 0.0, -1.0], [0.0, 1.0, 0.0]),
        ([-1.0, 0.0, 0.0], [0.0, 0.0, 1.0], [0.0, 1.0, 0.0]),
        ([0.0, 1.0, 0.0], [1.0, 0.0, 0.0], [0.0, 0.0, -1.0]),
        ([0.0, -1.0, 0.0], [1.0, 0.0, 0.0], [0.0, 0.0, 1.0]),
        ([0.0, 0.0, 1.0], [1.0, 0.0, 0.0], [0.0, 1.0, 0.0]),
        ([0.0, 0.0, -1.0], [-1.0, 0.0, 0.0], [0.0, 1.0, 0.0]),
    ];
    for (normal, u, v) in faces {
        let base = vertices.len() as u32;
        let normal = Vec3::from(normal);
        let u = Vec3::from(u);
        let v = Vec3::from(v);
        let uvs = [[0.0, 1.0], [1.0, 1.0], [1.0, 0.0], [0.0, 0.0]];
        for (index, uv) in uvs.into_iter().enumerate() {
            let sign_u = if index == 1 || index == 2 { 1.0 } else { -1.0 };
            let sign_v = if index < 2 { -1.0 } else { 1.0 };
            let position = normal + u * sign_u + v * sign_v;
            vertices.push(Vertex {
                position: position.to_array(),
                normal: normal.to_array(),
                uv,
            });
        }
        indices.extend_from_slice(&[base, base + 1, base + 2, base, base + 2, base + 3]);
    }
    (vertices, indices)
}

/// Unit UV sphere reusing the planet mesh. Winding matches the existing
/// spheres and is CCW from outside.
pub fn sphere_mesh() -> (Vec<Vertex>, Vec<u32>) {
    scene::sphere_mesh(scene::SPHERE_SEGMENTS, scene::SPHERE_RINGS)
}

struct GpuMesh {
    vertices: wgpu::Buffer,
    indices: wgpu::Buffer,
    index_count: u32,
}

impl GpuMesh {
    fn new(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        label: &str,
        vertices: &[Vertex],
        indices: &[u32],
    ) -> Self {
        let vertex_buffer = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some(label),
            size: (vertices.len() * VERTEX_BYTES).max(4) as u64,
            usage: wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        if !vertices.is_empty() {
            queue.write_buffer(&vertex_buffer, 0, bytemuck::cast_slice(vertices));
        }
        let index_buffer = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some(label),
            size: std::mem::size_of_val(indices).max(4) as u64,
            usage: wgpu::BufferUsages::INDEX | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        if !indices.is_empty() {
            queue.write_buffer(&index_buffer, 0, bytemuck::cast_slice(indices));
        }
        Self {
            vertices: vertex_buffer,
            indices: index_buffer,
            index_count: indices.len() as u32,
        }
    }
}

/// GPU IBL resources: SH/parameter uniform, prefiltered cubemap, bind group
/// and the settings that produced them.
///
/// While IBL is absent the bind group points at a 1×1×6 zero cubemap and a
/// zero uniform. Group 1 is therefore always valid and the pipeline layout
/// does not depend on whether the caller opted in.
struct IblGpu {
    _uniform: wgpu::Buffer,
    _texture: wgpu::Texture,
    bind_group: wgpu::BindGroup,
    settings: Option<IblSettings>,
}

impl IblGpu {
    fn fallback(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        layout: &wgpu::BindGroupLayout,
        sampler: &wgpu::Sampler,
    ) -> Self {
        let uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-ibl-uniform"),
            size: std::mem::size_of::<IblUniform>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        queue.write_buffer(&uniform, 0, bytemuck::bytes_of(&IblUniform::disabled()));

        let texture = create_ibl_cube(device, 1, 1);
        // Six 1×1 RGBA16F texels: 6 * 8 bytes.
        let zeros = [0_u8; 6 * 8];
        queue.write_texture(
            wgpu::TexelCopyTextureInfo {
                texture: &texture,
                mip_level: 0,
                origin: wgpu::Origin3d::ZERO,
                aspect: wgpu::TextureAspect::All,
            },
            &zeros,
            wgpu::TexelCopyBufferLayout {
                offset: 0,
                bytes_per_row: Some(8),
                rows_per_image: Some(1),
            },
            wgpu::Extent3d {
                width: 1,
                height: 1,
                depth_or_array_layers: 6,
            },
        );
        let view = texture.create_view(&wgpu::TextureViewDescriptor {
            label: Some("oncraft-ibl-cube-view"),
            dimension: Some(wgpu::TextureViewDimension::Cube),
            ..Default::default()
        });
        let bind_group = create_ibl_bind_group(device, layout, sampler, &uniform, &view);
        Self {
            _uniform: uniform,
            _texture: texture,
            bind_group,
            settings: None,
        }
    }

    fn upload(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        layout: &wgpu::BindGroupLayout,
        sampler: &wgpu::Sampler,
        ibl: &Ibl,
    ) -> Self {
        let mip_count = ibl.cubemap.mips.len() as u32;
        if mip_count == 0 {
            return Self::fallback(device, queue, layout, sampler);
        }
        let uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-ibl-uniform"),
            size: std::mem::size_of::<IblUniform>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        queue.write_buffer(&uniform, 0, bytemuck::bytes_of(&ibl.uniform()));

        let size = ibl.cubemap.size.max(1);
        let texture = create_ibl_cube(device, size, mip_count);
        for (level, mip) in ibl.cubemap.mips.iter().enumerate() {
            let level_size = mip.size.max(1);
            debug_assert_eq!((level_size * level_size) as usize, mip.faces[0].len());
            for (face, texels) in mip.faces.iter().enumerate() {
                let mut bytes = Vec::with_capacity(texels.len() * 8);
                for texel in texels {
                    for channel in texel {
                        bytes.extend_from_slice(&f32_to_f16_bits(*channel).to_le_bytes());
                    }
                }
                queue.write_texture(
                    wgpu::TexelCopyTextureInfo {
                        texture: &texture,
                        mip_level: level as u32,
                        origin: wgpu::Origin3d {
                            x: 0,
                            y: 0,
                            z: face as u32,
                        },
                        aspect: wgpu::TextureAspect::All,
                    },
                    &bytes,
                    wgpu::TexelCopyBufferLayout {
                        offset: 0,
                        bytes_per_row: Some(level_size * 8),
                        rows_per_image: Some(level_size),
                    },
                    wgpu::Extent3d {
                        width: level_size,
                        height: level_size,
                        depth_or_array_layers: 1,
                    },
                );
            }
        }
        let view = texture.create_view(&wgpu::TextureViewDescriptor {
            label: Some("oncraft-ibl-cube-view"),
            dimension: Some(wgpu::TextureViewDimension::Cube),
            ..Default::default()
        });
        let bind_group = create_ibl_bind_group(device, layout, sampler, &uniform, &view);
        Self {
            _uniform: uniform,
            _texture: texture,
            bind_group,
            settings: Some(ibl.settings),
        }
    }
}

fn create_ibl_cube(device: &wgpu::Device, size: u32, mip_count: u32) -> wgpu::Texture {
    device.create_texture(&wgpu::TextureDescriptor {
        label: Some("oncraft-ibl-cube"),
        size: wgpu::Extent3d {
            width: size,
            height: size,
            depth_or_array_layers: 6,
        },
        mip_level_count: mip_count.max(1),
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format: wgpu::TextureFormat::Rgba16Float,
        usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
        view_formats: &[],
    })
}

fn create_ibl_bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    sampler: &wgpu::Sampler,
    uniform: &wgpu::Buffer,
    view: &wgpu::TextureView,
) -> wgpu::BindGroup {
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-ibl-bg"),
        layout,
        entries: &[
            wgpu::BindGroupEntry {
                binding: 0,
                resource: uniform.as_entire_binding(),
            },
            wgpu::BindGroupEntry {
                binding: 1,
                resource: wgpu::BindingResource::TextureView(view),
            },
            wgpu::BindGroupEntry {
                binding: 2,
                resource: wgpu::BindingResource::Sampler(sampler),
            },
        ],
    })
}

struct InstanceBuffer {
    buffer: wgpu::Buffer,
    capacity: usize,
}

impl InstanceBuffer {
    const INITIAL_CAPACITY: usize = 64;

    fn new(device: &wgpu::Device, label: &str) -> Self {
        Self {
            buffer: Self::create(device, label, Self::INITIAL_CAPACITY),
            capacity: Self::INITIAL_CAPACITY,
        }
    }

    fn create(device: &wgpu::Device, label: &str, capacity: usize) -> wgpu::Buffer {
        device.create_buffer(&wgpu::BufferDescriptor {
            label: Some(label),
            size: (capacity.max(1) * PBR_INSTANCE_BYTES) as u64,
            usage: wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        })
    }

    fn ensure(&mut self, device: &wgpu::Device, label: &str, needed: usize) {
        if needed <= self.capacity {
            return;
        }
        self.capacity = needed.next_power_of_two().max(Self::INITIAL_CAPACITY);
        self.buffer = Self::create(device, label, self.capacity);
    }
}

/// GPU part of the PBR baseline. It owns the frame uniform, the pipeline and
/// the two built-in meshes; the renderer only calls [`Self::prepare`] and
/// [`Self::encode`].
pub(crate) struct PbrRenderer {
    frame_uniform: wgpu::Buffer,
    frame_bind_group: wgpu::BindGroup,
    ibl_bgl: wgpu::BindGroupLayout,
    ibl_sampler: wgpu::Sampler,
    ibl: IblGpu,
    pipeline: wgpu::RenderPipeline,
    hdr_pipeline: wgpu::RenderPipeline,
    cube: GpuMesh,
    sphere: GpuMesh,
    cube_instances: InstanceBuffer,
    sphere_instances: InstanceBuffer,
    cube_count: u32,
    sphere_count: u32,
}

impl PbrRenderer {
    pub(crate) fn new(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        color_format: wgpu::TextureFormat,
        hdr_color_format: wgpu::TextureFormat,
        shadow: &ShadowRenderer,
    ) -> Self {
        let frame_uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-pbr-frame-uniform"),
            size: std::mem::size_of::<PbrFrameUniform>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        let frame_bgl = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-pbr-frame-bgl"),
            entries: &[
                wgpu::BindGroupLayoutEntry {
                    binding: 0,
                    visibility: wgpu::ShaderStages::VERTEX_FRAGMENT,
                    ty: wgpu::BindingType::Buffer {
                        ty: wgpu::BufferBindingType::Uniform,
                        has_dynamic_offset: false,
                        min_binding_size: None,
                    },
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 1,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Texture {
                        sample_type: wgpu::TextureSampleType::Depth,
                        view_dimension: wgpu::TextureViewDimension::D2Array,
                        multisampled: false,
                    },
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 2,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Comparison),
                    count: None,
                },
            ],
        });
        let frame_bind_group = device.create_bind_group(&wgpu::BindGroupDescriptor {
            label: Some("oncraft-pbr-frame-bg"),
            layout: &frame_bgl,
            entries: &[
                wgpu::BindGroupEntry {
                    binding: 0,
                    resource: frame_uniform.as_entire_binding(),
                },
                wgpu::BindGroupEntry {
                    binding: 1,
                    resource: wgpu::BindingResource::TextureView(shadow.view()),
                },
                wgpu::BindGroupEntry {
                    binding: 2,
                    resource: wgpu::BindingResource::Sampler(shadow.sampler()),
                },
            ],
        });
        // IBL lives in group 1 so the legacy shadow/frame group 0 stays
        // untouched. A zero cubemap + zero SH block make group 1 valid even
        // when no frame opts in.
        let ibl_bgl = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-pbr-ibl-bgl"),
            entries: &[
                wgpu::BindGroupLayoutEntry {
                    binding: 0,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Buffer {
                        ty: wgpu::BufferBindingType::Uniform,
                        has_dynamic_offset: false,
                        min_binding_size: None,
                    },
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 1,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Texture {
                        sample_type: wgpu::TextureSampleType::Float { filterable: true },
                        view_dimension: wgpu::TextureViewDimension::Cube,
                        multisampled: false,
                    },
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 2,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering),
                    count: None,
                },
            ],
        });
        let ibl_sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("oncraft-ibl-sampler"),
            address_mode_u: wgpu::AddressMode::ClampToEdge,
            address_mode_v: wgpu::AddressMode::ClampToEdge,
            address_mode_w: wgpu::AddressMode::ClampToEdge,
            mag_filter: wgpu::FilterMode::Linear,
            min_filter: wgpu::FilterMode::Linear,
            mipmap_filter: wgpu::MipmapFilterMode::Linear,
            lod_min_clamp: 0.0,
            lod_max_clamp: 16.0,
            ..Default::default()
        });
        let ibl = IblGpu::fallback(device, queue, &ibl_bgl, &ibl_sampler);
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-pbr-layout"),
            bind_group_layouts: &[Some(&frame_bgl), Some(&ibl_bgl)],
            immediate_size: 0,
        });
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("oncraft-pbr-shader"),
            source: wgpu::ShaderSource::Wgsl(include_str!("shaders/pbr.wgsl").into()),
        });
        let pipeline = create_pbr_pipeline(
            device,
            &shader,
            &pipeline_layout,
            color_format,
            "oncraft-pbr-pipeline",
        );
        let hdr_pipeline = create_pbr_pipeline(
            device,
            &shader,
            &pipeline_layout,
            hdr_color_format,
            "oncraft-pbr-hdr-pipeline",
        );
        let (cube_vertices, cube_indices) = cube_mesh();
        let cube = GpuMesh::new(
            device,
            queue,
            "oncraft-pbr-cube",
            &cube_vertices,
            &cube_indices,
        );
        let (sphere_vertices, sphere_indices) = sphere_mesh();
        let sphere = GpuMesh::new(
            device,
            queue,
            "oncraft-pbr-sphere",
            &sphere_vertices,
            &sphere_indices,
        );
        Self {
            frame_uniform,
            frame_bind_group,
            ibl_bgl,
            ibl_sampler,
            ibl,
            pipeline,
            hdr_pipeline,
            cube,
            sphere,
            cube_instances: InstanceBuffer::new(device, "oncraft-pbr-cube-instances"),
            sphere_instances: InstanceBuffer::new(device, "oncraft-pbr-sphere-instances"),
            cube_count: 0,
            sphere_count: 0,
        }
    }

    pub(crate) fn clear(&mut self) {
        self.cube_count = 0;
        self.sphere_count = 0;
    }

    /// Upload the frame uniform and instances. Called before the command
    /// encoder; `queue.write_buffer` lands before the submitted pass.
    pub(crate) fn prepare(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        view_proj: Mat4,
        eye: Vec3,
        frame: &PbrFrame,
        csm: Option<&CsmFrame>,
    ) {
        if frame.draws.is_empty() {
            self.clear();
            return;
        }
        let uniform = match csm {
            Some(csm) if frame.shadows => {
                PbrFrameUniform::with_csm(view_proj, eye, &frame.light, csm)
            }
            _ => PbrFrameUniform::new(view_proj, eye, &frame.light),
        };
        queue.write_buffer(&self.frame_uniform, 0, bytemuck::bytes_of(&uniform));
        self.sync_ibl(device, queue, frame.ibl.as_ref());
        let mut cube = Vec::new();
        let mut sphere = Vec::new();
        for draw in &frame.draws {
            let instance = PbrInstance::from_draw(draw);
            match draw.mesh {
                PbrMesh::Cube => cube.push(instance),
                PbrMesh::Sphere => sphere.push(instance),
            }
        }
        self.cube_instances
            .ensure(device, "oncraft-pbr-cube-instances", cube.len());
        self.sphere_instances
            .ensure(device, "oncraft-pbr-sphere-instances", sphere.len());
        if !cube.is_empty() {
            queue.write_buffer(&self.cube_instances.buffer, 0, bytemuck::cast_slice(&cube));
        }
        if !sphere.is_empty() {
            queue.write_buffer(
                &self.sphere_instances.buffer,
                0,
                bytemuck::cast_slice(&sphere),
            );
        }
        self.cube_count = cube.len() as u32;
        self.sphere_count = sphere.len() as u32;
    }

    /// Upload IBL resources only when the caller's bake differs from the one
    /// already on the GPU. Turning IBL off restores the fallback bind group,
    /// so a later frame without IBL is bit-identical to the pre-IBL path.
    fn sync_ibl(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, ibl: Option<&Ibl>) {
        match ibl {
            Some(ibl) if ibl.is_enabled() => {
                if self.ibl.settings != Some(ibl.settings) {
                    self.ibl = IblGpu::upload(device, queue, &self.ibl_bgl, &self.ibl_sampler, ibl);
                }
            }
            _ => {
                if self.ibl.settings.is_some() {
                    self.ibl = IblGpu::fallback(device, queue, &self.ibl_bgl, &self.ibl_sampler);
                }
            }
        }
    }

    /// Draw the two mesh batches with the PBR pipeline. No pass is opened if
    /// the frame has no PBR draws, so existing visuals stay identical.
    pub(crate) fn encode(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        color_view: &wgpu::TextureView,
        depth_view: &wgpu::TextureView,
        hdr: bool,
    ) {
        if self.cube_count == 0 && self.sphere_count == 0 {
            return;
        }
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-pbr"),
            color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                view: color_view,
                depth_slice: None,
                resolve_target: None,
                ops: wgpu::Operations {
                    load: wgpu::LoadOp::Load,
                    store: wgpu::StoreOp::Store,
                },
            })],
            depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                view: depth_view,
                depth_ops: Some(wgpu::Operations {
                    load: wgpu::LoadOp::Load,
                    store: wgpu::StoreOp::Store,
                }),
                stencil_ops: None,
            }),
            ..Default::default()
        });
        pass.set_pipeline(if hdr {
            &self.hdr_pipeline
        } else {
            &self.pipeline
        });
        pass.set_bind_group(0, &self.frame_bind_group, &[]);
        pass.set_bind_group(1, &self.ibl.bind_group, &[]);
        if self.cube_count > 0 {
            pass.set_vertex_buffer(0, self.cube.vertices.slice(..));
            pass.set_vertex_buffer(1, self.cube_instances.buffer.slice(..));
            pass.set_index_buffer(self.cube.indices.slice(..), wgpu::IndexFormat::Uint32);
            pass.draw_indexed(0..self.cube.index_count, 0, 0..self.cube_count);
        }
        if self.sphere_count > 0 {
            pass.set_vertex_buffer(0, self.sphere.vertices.slice(..));
            pass.set_vertex_buffer(1, self.sphere_instances.buffer.slice(..));
            pass.set_index_buffer(self.sphere.indices.slice(..), wgpu::IndexFormat::Uint32);
            pass.draw_indexed(0..self.sphere.index_count, 0, 0..self.sphere_count);
        }
    }

    /// Encode one depth-only pass per active cascade using the light matrices
    /// prepared for this frame. Reuses the PBR mesh and instance buffers; the
    /// caller must have uploaded them with [`Self::prepare`].
    pub(crate) fn encode_shadow(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        shadow: &ShadowRenderer,
        frame: &CsmFrame,
    ) {
        if frame.cascade_count == 0 {
            return;
        }
        for cascade in 0..frame.cascade_count as usize {
            let (Some(depth_view), Some(bind_group)) = (
                shadow.layer_view(cascade),
                shadow.cascade_bind_group(cascade),
            ) else {
                continue;
            };
            let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                label: Some("oncraft-shadow"),
                color_attachments: &[],
                depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                    view: depth_view,
                    depth_ops: Some(wgpu::Operations {
                        load: wgpu::LoadOp::Clear(1.0),
                        store: wgpu::StoreOp::Store,
                    }),
                    stencil_ops: None,
                }),
                ..Default::default()
            });
            pass.set_pipeline(shadow.pipeline());
            pass.set_bind_group(0, bind_group, &[]);
            if self.cube_count > 0 {
                pass.set_vertex_buffer(0, self.cube.vertices.slice(..));
                pass.set_vertex_buffer(1, self.cube_instances.buffer.slice(..));
                pass.set_index_buffer(self.cube.indices.slice(..), wgpu::IndexFormat::Uint32);
                pass.draw_indexed(0..self.cube.index_count, 0, 0..self.cube_count);
            }
            if self.sphere_count > 0 {
                pass.set_vertex_buffer(0, self.sphere.vertices.slice(..));
                pass.set_vertex_buffer(1, self.sphere_instances.buffer.slice(..));
                pass.set_index_buffer(self.sphere.indices.slice(..), wgpu::IndexFormat::Uint32);
                pass.draw_indexed(0..self.sphere.index_count, 0, 0..self.sphere_count);
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn material_uniform_is_packed_and_aligned_for_wgsl() {
        assert_eq!(48, std::mem::size_of::<MaterialUniform>());
        assert_eq!(16, std::mem::align_of::<MaterialUniform>());
        assert_eq!(0, std::mem::offset_of!(MaterialUniform, base_color));
        assert_eq!(16, std::mem::offset_of!(MaterialUniform, emissive));
        assert_eq!(32, std::mem::offset_of!(MaterialUniform, params));
    }

    #[test]
    fn default_material_is_safe_and_linear() {
        let material = Material::default();
        assert_eq!([0.82, 0.82, 0.84, 1.0], material.base_color);
        assert_eq!(0.0, material.metallic);
        assert!((material.roughness - 0.55).abs() < 1e-6);
        assert_eq!([0.0, 0.0, 0.0], material.emissive);
        assert!(!material.base_color_is_srgb);

        let packed = material.uniform();
        assert_eq!(material.base_color, packed.base_color);
        assert_eq!([0.0, 0.0, 0.0, 0.0], packed.emissive);
        assert_eq!([0.0, 0.55, 0.0, 0.0], packed.params);
    }

    #[test]
    fn material_packing_clamps_pbr_parameters() {
        let packed = Material::new([0.5, 0.4, 0.3, 1.0], 2.0, -1.0, [-1.0, 2.0, 0.0]).uniform();
        assert_eq!([0.5, 0.4, 0.3, 1.0], packed.base_color);
        assert_eq!([0.0, 2.0, 0.0, 0.0], packed.emissive);
        assert_eq!([1.0, 0.04, 0.0, 0.0], packed.params);
    }

    #[test]
    fn srgb_authoring_decodes_once() {
        let material = Material::from_srgb([0.5, 1.0, 0.0, 1.0], 0.0, 0.5, [0.0; 3]);
        assert!((material.base_color[0] - 0.214_041_14).abs() < 1e-5);
        assert_eq!(1.0, material.base_color[1]);
        assert_eq!(0.0, material.base_color[2]);
        assert!(
            !material.base_color_is_srgb,
            "CPU decoded, shader must not decode twice"
        );

        let encoded = Material::srgb_encoded([0.5, 0.5, 0.5, 1.0], 0.0, 0.5, [0.0; 3]);
        assert!(encoded.base_color_is_srgb);
        assert_eq!(1.0, encoded.uniform().params[2]);
    }

    #[test]
    fn frame_uniform_packs_camera_light_ambient_and_csm_slots() {
        assert_eq!(416, std::mem::size_of::<PbrFrameUniform>());
        assert_eq!(16, std::mem::align_of::<PbrFrameUniform>());
        assert_eq!(0, std::mem::offset_of!(PbrFrameUniform, view_proj));
        assert_eq!(64, std::mem::offset_of!(PbrFrameUniform, camera_position));
        assert_eq!(80, std::mem::offset_of!(PbrFrameUniform, light_direction));
        assert_eq!(96, std::mem::offset_of!(PbrFrameUniform, light_color));
        assert_eq!(112, std::mem::offset_of!(PbrFrameUniform, ambient));
        assert_eq!(128, std::mem::offset_of!(PbrFrameUniform, light_view_proj));
        assert_eq!(384, std::mem::offset_of!(PbrFrameUniform, cascade_splits));
        assert_eq!(400, std::mem::offset_of!(PbrFrameUniform, shadow_params));

        let light = DirectionalLight {
            direction: [0.0, 2.0, 0.0],
            color: [1.0, 0.5, 0.25],
            intensity: 2.0,
            ambient: [0.1, 0.2, 0.3],
        };
        let packed = PbrFrameUniform::new(Mat4::IDENTITY, Vec3::new(1.0, 2.0, 3.0), &light);
        assert_eq!([0.0, 1.0, 0.0, 0.0], packed.light_direction);
        assert_eq!([2.0, 1.0, 0.5, 0.0], packed.light_color);
        assert_eq!([0.1, 0.2, 0.3, 0.0], packed.ambient);
        assert_eq!([1.0, 2.0, 3.0, 1.0], packed.camera_position);
        // `new` is the no-shadow packing: the shader sees cascade count 0.
        assert_eq!([0.0; 4], packed.cascade_splits);
        assert_eq!([0.0; 4], packed.shadow_params);
    }

    #[test]
    fn frame_uniform_appends_csm_fields_without_moving_existing_ones() {
        let csm = CsmFrame {
            light_view_proj: std::array::from_fn(|index| {
                Mat4::from_translation(Vec3::splat(index as f32))
            }),
            splits: [10.0, 20.0, 40.0, 80.0],
            texel_uv: 1.0 / 2048.0,
            depth_bias: 0.002,
            cascade_count: 4,
        };
        let packed = PbrFrameUniform::with_csm(
            Mat4::IDENTITY,
            Vec3::ZERO,
            &DirectionalLight::default(),
            &csm,
        );
        assert_eq!(
            Mat4::from_translation(Vec3::splat(2.0)).to_cols_array_2d(),
            packed.light_view_proj[2]
        );
        assert_eq!([10.0, 20.0, 40.0, 80.0], packed.cascade_splits);
        assert_eq!([1.0 / 2048.0, 0.002, 0.0, 4.0], packed.shadow_params);
        assert_eq!(416, std::mem::size_of_val(&packed));
    }

    #[test]
    fn zero_light_direction_falls_back_to_default() {
        let light = DirectionalLight {
            direction: [0.0, 0.0, 0.0],
            ..DirectionalLight::default()
        };
        let direction = light.unit_direction();
        let expected = Vec3::from(DirectionalLight::DEFAULT_DIRECTION).normalize();
        assert!((direction - expected).length() < 1e-6);
    }

    #[test]
    fn pbr_frames_enable_shadows_by_default_and_allow_an_ab_toggle() {
        assert!(PbrFrame::default().shadows);
        assert!(PbrFrame::new(DirectionalLight::default()).shadows);
        assert!(!PbrFrame::default().without_shadows().shadows);
        assert!(!PbrFrame::default().with_shadows(false).shadows);
    }

    #[test]
    fn pbr_frames_opt_into_ibl_without_changing_the_default() {
        assert!(PbrFrame::default().ibl.is_none());
        assert!(PbrFrame::new(DirectionalLight::default()).ibl.is_none());

        let settings = IblSettings {
            enabled: true,
            cubemap_size: 8,
            ..IblSettings::default()
        };
        let frame = PbrFrame::default().with_ibl_settings(settings);
        let ibl = frame.ibl.as_ref().expect("IBL bake");
        assert!(ibl.is_enabled());
        assert_eq!(8, ibl.cubemap.size);
        assert!(frame.clone().without_ibl().ibl.is_none());
    }

    #[test]
    fn instance_layout_matches_the_rust_struct() {
        assert_eq!(160, PBR_INSTANCE_BYTES);
        assert_eq!(16, std::mem::align_of::<PbrInstance>());
        assert_eq!(0, std::mem::offset_of!(PbrInstance, model));
        assert_eq!(64, std::mem::offset_of!(PbrInstance, normal));
        assert_eq!(112, std::mem::offset_of!(PbrInstance, material));

        let layout = pbr_instance_layout();
        assert_eq!(PBR_INSTANCE_BYTES as u64, layout.array_stride);
        assert_eq!(wgpu::VertexStepMode::Instance, layout.step_mode);
        let offsets: Vec<u64> = PBR_INSTANCE_ATTRIBUTES
            .iter()
            .map(|attribute| attribute.offset)
            .collect();
        assert_eq!(vec![0, 16, 32, 48, 64, 80, 96, 112, 128, 144], offsets);
        let locations: Vec<u32> = PBR_INSTANCE_ATTRIBUTES
            .iter()
            .map(|attribute| attribute.shader_location)
            .collect();
        assert_eq!(vec![3, 4, 5, 6, 7, 8, 9, 10, 11, 12], locations);
    }

    #[test]
    fn instance_packs_model_normal_matrix_and_material() {
        let material = Material::new([0.8, 0.7, 0.6, 1.0], 0.25, 0.4, [0.0, 0.0, 0.0]);
        let draw = PbrDraw::cube(Mat4::from_translation(Vec3::new(3.0, 4.0, 5.0)), material);
        let instance = PbrInstance::from_draw(&draw);
        assert_eq!(draw.model, Mat4::from_cols_array_2d(&instance.model));
        assert_eq!([1.0, 0.0, 0.0, 0.0], instance.normal[0]);
        assert_eq!([0.0, 1.0, 0.0, 0.0], instance.normal[1]);
        assert_eq!([0.0, 0.0, 1.0, 0.0], instance.normal[2]);
        assert_eq!(material.base_color, instance.material.base_color);
        assert_eq!(material.uniform(), instance.material);
    }

    #[test]
    fn singular_model_gets_identity_normal_matrix() {
        let draw = PbrDraw::cube(Mat4::from_scale(Vec3::ZERO), Material::default());
        let instance = PbrInstance::from_draw(&draw);
        assert_eq!([1.0, 0.0, 0.0, 0.0], instance.normal[0]);
        assert_eq!([0.0, 1.0, 0.0, 0.0], instance.normal[1]);
        assert_eq!([0.0, 0.0, 1.0, 0.0], instance.normal[2]);
    }

    #[test]
    fn cube_mesh_has_outward_ccw_faces() {
        let (vertices, indices) = cube_mesh();
        assert_eq!(24, vertices.len());
        assert_eq!(36, indices.len());
        assert!(indices
            .iter()
            .all(|index| (*index as usize) < vertices.len()));

        for triangle in indices.chunks(3) {
            let a = Vec3::from(vertices[triangle[0] as usize].position);
            let b = Vec3::from(vertices[triangle[1] as usize].position);
            let c = Vec3::from(vertices[triangle[2] as usize].position);
            let normal = (b - a).cross(c - a).normalize();
            let expected = Vec3::from(vertices[triangle[0] as usize].normal);
            assert!(
                normal.dot(expected) > 0.99,
                "triangle must wind CCW around its outward normal: {normal:?} vs {expected:?}"
            );
        }
        for vertex in &vertices {
            let normal = Vec3::from(vertex.normal);
            assert!((normal.length() - 1.0).abs() < 1e-6);
            assert!(
                (vertex.position[0] * normal.x
                    + vertex.position[1] * normal.y
                    + vertex.position[2] * normal.z)
                    .abs()
                    > 0.99,
                "cube vertex must lie on the face plane"
            );
        }
    }

    #[test]
    fn sphere_mesh_is_uv_sphere_with_valid_indices() {
        let (vertices, indices) = sphere_mesh();
        assert_eq!(
            ((scene::SPHERE_RINGS + 1) * (scene::SPHERE_SEGMENTS + 1)) as usize,
            vertices.len()
        );
        assert!(indices
            .iter()
            .all(|index| (*index as usize) < vertices.len()));
        for vertex in &vertices {
            let position = Vec3::from(vertex.position);
            assert!((position.length() - 1.0).abs() < 1e-5);
            assert!((position.normalize() - Vec3::from(vertex.normal)).length() < 1e-5);
        }
        for triangle in indices.chunks(3) {
            let a = Vec3::from(vertices[triangle[0] as usize].position);
            let b = Vec3::from(vertices[triangle[1] as usize].position);
            let c = Vec3::from(vertices[triangle[2] as usize].position);
            let face = (b - a).cross(c - a);
            if face.length_squared() < 1e-12 {
                continue; // degenerate triangles at the poles
            }
            let outward = Vec3::from(vertices[triangle[0] as usize].normal);
            assert!(
                face.normalize().dot(outward) > 0.0,
                "sphere must wind CCW from outside for back-face culling"
            );
        }
    }
}
