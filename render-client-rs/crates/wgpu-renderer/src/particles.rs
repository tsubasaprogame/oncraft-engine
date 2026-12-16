//! Opt-in GPU particle system: instanced camera-relative billboards.
//!
//! ## Data model
//!
//! [`ParticleFrame`] is a deterministic, caller-authored frame: a list of
//! [`ParticleEmitter`]s, each with a hard particle budget (`capacity`) and a
//! flat [`Particle`] array. The renderer never integrates motion, never spawns
//! particles and never calls a random number generator: velocity and the
//! age/lifetime pair are carried so the caller can advance them, but the GPU
//! only draws the values it was given.
//!
//! Positions are camera-relative metres, exactly like
//! [`crate::TerrainFrame`] vertices: the caller subtracts the render origin
//! before packing. A 16 km rebase therefore changes neither the particle data
//! nor the camera-relative `view_proj`, so the image stays put.
//!
//! ## Rendering
//!
//! One static six-vertex quad plus a per-instance vertex buffer. Every
//! instance carries its centre, diameter in metres, rotation, linear RGBA,
//! soft depth distance and atlas cell. The vertex shader expands the quad in
//! clip space using the perspective scale from the frame uniform; the fragment
//! shader samples an optional per-emitter atlas (or the built-in procedural
//! soft disc), applies a smoothstep depth fade against the scene depth buffer
//! and writes linear radiance.
//!
//! Both additive and alpha blending are supported. Alpha batches are sorted
//! back-to-front by view depth; additive batches keep the caller order. Batch
//! grouping is `(texture id, atlas columns/rows, blend)` first-seen order, so
//! the output is deterministic for identical input.
//!
//! ## Default path
//!
//! The module adds a `particles` graph node only when the frame opted in via
//! [`crate::FrameOptions::particles`] *and* the supplied [`ParticleFrame`] has
//! at least one drawable particle. Without the opt-in, with an empty frame,
//! with a zero capacity or with all particles dead the node is absent (or
//! encodes no pass), and default frames stay byte-identical.

use std::collections::BTreeMap;

use bytemuck::{Pod, Zeroable};
use glam::Mat4;

use crate::renderer::DEPTH_FORMAT;

/// Side length of the built-in procedural soft-disc texture.
pub const PARTICLE_SOFT_DISC_SIZE: u32 = 64;

/// Largest accepted user texture edge. Bigger textures fall back to the disc.
pub const MAX_PARTICLE_TEXTURE_SIZE: u32 = 8_192;

/// Largest accepted particle diameter in metres. Larger values are clamped.
pub const MAX_PARTICLE_SIZE: f32 = 100_000.0;

/// Largest accepted soft depth distance in metres.
pub const MAX_PARTICLE_SOFTNESS: f32 = 100_000.0;

/// Upper bound for the linear RGB channels; keeps f32 output finite in HDR.
pub const MAX_PARTICLE_COLOR: f32 = 1_000.0;

/// Maximum atlas cells addressed by one particle.
pub const MAX_PARTICLE_ATLAS_CELLS: u32 = 4_096;

/// Bytes per packed GPU particle instance.
pub const PARTICLE_INSTANCE_BYTES: usize = 64;

const INITIAL_PARTICLE_INSTANCES: usize = 256;
const QUAD_VERTEX_COUNT: u32 = 6;

const QUAD_VERTICES: [[f32; 2]; QUAD_VERTEX_COUNT as usize] = [
    [-1.0, -1.0],
    [1.0, -1.0],
    [1.0, 1.0],
    [-1.0, -1.0],
    [1.0, 1.0],
    [-1.0, 1.0],
];

/// How one particle is composited.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub enum ParticleBlend {
    /// Standard `src * alpha + dst * (1 - alpha)`.
    #[default]
    Alpha,
    /// `src * alpha + dst`; order-independent and HDR-friendly.
    Additive,
}

/// One caller-authored particle. All distances are camera-relative metres.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Particle {
    /// Centre relative to the frame's render origin.
    pub position: [f32; 3],
    /// Caller-side velocity in metres per second. The renderer does not
    /// integrate it; it is carried for convenience and ignored by the GPU.
    pub velocity: [f32; 3],
    /// Caller-side age in seconds. Combined with `lifetime` to skip dead
    /// particles. A `lifetime <= 0` means "static / never expires".
    pub age: f32,
    /// Lifetime in seconds. `<= 0` draws the particle regardless of `age`.
    pub lifetime: f32,
    /// Billboard diameter in metres.
    pub size: f32,
    /// Counter-clockwise rotation around the view axis, in radians.
    pub rotation: f32,
    /// Linear RGB tint.
    pub color: [f32; 3],
    /// Linear opacity in `0..=1`.
    pub alpha: f32,
    /// Blend mode for this particle.
    pub blend: ParticleBlend,
    /// Soft depth distance in metres. `0` disables the depth fade.
    pub softness: f32,
    /// Row-major atlas cell index; ignored when the emitter has no texture.
    pub texture_index: u32,
}

impl Default for Particle {
    fn default() -> Self {
        Self {
            position: [0.0; 3],
            velocity: [0.0; 3],
            age: 0.0,
            lifetime: 1.0,
            size: 1.0,
            rotation: 0.0,
            color: [1.0; 3],
            alpha: 1.0,
            blend: ParticleBlend::Alpha,
            softness: 0.0,
            texture_index: 0,
        }
    }
}

impl Particle {
    /// Whether the age/lifetime pair still draws this particle.
    pub fn is_alive(&self) -> bool {
        self.lifetime <= 0.0 || self.age < self.lifetime
    }

    /// Shared validity filter used by both [`ParticleFrame::is_empty`] and
    /// the GPU packing path, so an "empty" frame never encodes a pass.
    fn is_drawable(&self) -> bool {
        self.is_alive()
            && self.position.iter().all(|value| value.is_finite())
            && self.size.is_finite()
            && self.size > 0.0
            && self.alpha.is_finite()
            && self.alpha > 0.0
    }
}

/// One emitter: a hard particle budget plus an optional atlas texture.
#[derive(Clone, Debug, PartialEq)]
pub struct ParticleEmitter {
    /// Maximum number of particles drawn from this emitter. `0` disables it;
    /// particles beyond the budget are deterministically skipped.
    pub capacity: usize,
    /// Caller-authored particles in deterministic order.
    pub particles: Vec<Particle>,
    /// Optional RGBA8 texture or atlas. Without it the built-in procedural
    /// soft disc is used.
    pub texture: Option<ParticleTexture>,
    /// Atlas columns (clamped to at least one when an atlas is supplied).
    pub texture_columns: u32,
    /// Atlas rows (clamped to at least one when an atlas is supplied).
    pub texture_rows: u32,
}

impl ParticleEmitter {
    /// Empty emitter with the supplied hard budget.
    pub fn new(capacity: usize) -> Self {
        Self {
            capacity,
            particles: Vec::new(),
            texture: None,
            texture_columns: 1,
            texture_rows: 1,
        }
    }

    /// Emitter with particles already supplied.
    pub fn with_particles(capacity: usize, particles: Vec<Particle>) -> Self {
        Self {
            particles,
            ..Self::new(capacity)
        }
    }

    /// Attach an RGBA8 atlas and its cell grid. `columns * rows` must be
    /// positive; invalid grids fall back to `1x1`.
    pub fn with_texture(mut self, texture: ParticleTexture, columns: u32, rows: u32) -> Self {
        self.texture = Some(texture);
        self.texture_columns = columns;
        self.texture_rows = rows;
        self
    }

    /// Drawable particles after applying the capacity budget and validity
    /// filter.
    pub fn active_particles(&self) -> impl Iterator<Item = &Particle> {
        self.particles
            .iter()
            .take(self.capacity)
            .filter(|particle| particle.is_drawable())
    }
}

/// One frame of deterministic particle emitters.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct ParticleFrame {
    /// Emitters in caller order.
    pub emitters: Vec<ParticleEmitter>,
}

impl ParticleFrame {
    /// Empty frame.
    pub fn new() -> Self {
        Self::default()
    }

    /// Frame with one emitter appended.
    pub fn with_emitter(mut self, emitter: ParticleEmitter) -> Self {
        self.emitters.push(emitter);
        self
    }

    /// Append an emitter in place.
    pub fn push_emitter(&mut self, emitter: ParticleEmitter) {
        self.emitters.push(emitter);
    }

    /// Sum of emitter budgets; a cheap diagnostic, not a GPU allocation.
    pub fn capacity(&self) -> usize {
        self.emitters.iter().fold(0usize, |total, emitter| {
            total.saturating_add(emitter.capacity)
        })
    }

    /// Number of drawable particles across all emitters.
    pub fn active_particle_count(&self) -> usize {
        self.emitters
            .iter()
            .map(|emitter| emitter.active_particles().count())
            .sum()
    }

    /// `true` when no emitter can draw a single particle.
    pub fn is_empty(&self) -> bool {
        self.emitters
            .iter()
            .all(|emitter| emitter.active_particles().next().is_none())
    }
}

/// Deterministic RGBA8 texture used as a particle sprite or atlas.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ParticleTexture {
    width: u32,
    height: u32,
    pixels: Vec<u8>,
    id: u64,
}

impl ParticleTexture {
    /// Validate and hash a tightly packed RGBA8 image.
    ///
    /// Returns `None` for zero or oversized edges and for a byte length that
    /// does not match `width * height * 4`; a malformed texture is then
    /// replaced by the soft-disc fallback instead of panicking.
    pub fn from_rgba8(width: u32, height: u32, pixels: Vec<u8>) -> Option<Self> {
        if width == 0
            || height == 0
            || width > MAX_PARTICLE_TEXTURE_SIZE
            || height > MAX_PARTICLE_TEXTURE_SIZE
        {
            return None;
        }
        let expected = (width as usize)
            .checked_mul(height as usize)?
            .checked_mul(4)?;
        if pixels.len() != expected {
            return None;
        }
        let id = stable_texture_id(width, height, &pixels);
        Some(Self {
            width,
            height,
            pixels,
            id,
        })
    }

    /// Built-in deterministic soft disc with a white RGB core and a smooth
    /// radial alpha falloff. It is the fallback when an emitter has no
    /// texture, so a meshless emitter still looks like a soft blob.
    pub fn soft_disc(size: u32) -> Self {
        let size = size.clamp(2, MAX_PARTICLE_TEXTURE_SIZE);
        let mut pixels = vec![0u8; (size as usize) * (size as usize) * 4];
        let edge = 0.16;
        for y in 0..size {
            for x in 0..size {
                let u = (x as f32 + 0.5) / size as f32 * 2.0 - 1.0;
                let v = (y as f32 + 0.5) / size as f32 * 2.0 - 1.0;
                let radius = (u * u + v * v).sqrt();
                let linear = ((1.0 - radius) / edge).clamp(0.0, 1.0);
                let coverage = linear * linear * (3.0 - 2.0 * linear);
                let offset = ((y * size + x) * 4) as usize;
                pixels[offset] = 255;
                pixels[offset + 1] = 255;
                pixels[offset + 2] = 255;
                pixels[offset + 3] = (coverage * 255.0).round() as u8;
            }
        }
        Self {
            width: size,
            height: size,
            id: stable_texture_id(size, size, &pixels),
            pixels,
        }
    }

    /// Stable content id. Two identical textures share one GPU upload.
    pub fn id(&self) -> u64 {
        self.id
    }

    /// `[width, height]` in texels.
    pub fn size(&self) -> [u32; 2] {
        [self.width, self.height]
    }

    /// Tightly packed RGBA8 pixels.
    pub fn pixels(&self) -> &[u8] {
        &self.pixels
    }

    /// One atlas cell in normalised UVs (top-left origin). Used by the CPU
    /// mirror tests and callers that want to reason about the atlas.
    pub fn cell_uv(&self, index: u32, columns: u32, rows: u32) -> [f32; 4] {
        let columns = columns.max(1);
        let rows = rows.max(1);
        let index = index % (columns.saturating_mul(rows));
        let column = index % columns;
        let row = index / columns;
        [
            column as f32 / columns as f32,
            row as f32 / rows as f32,
            (column + 1) as f32 / columns as f32,
            (row + 1) as f32 / rows as f32,
        ]
    }
}

fn finite_clamp(value: f32, fallback: f32, maximum: f32) -> f32 {
    if value.is_finite() {
        value.clamp(0.0, maximum)
    } else {
        fallback
    }
}

fn stable_texture_id(width: u32, height: u32, pixels: &[u8]) -> u64 {
    // FNV-1a; deterministic and independent of hash-map state.
    let mut hash: u64 = 0xcbf2_9ce4_8422_2325;
    for byte in width
        .to_le_bytes()
        .iter()
        .chain(height.to_le_bytes().iter())
        .chain(pixels.iter())
    {
        hash ^= u64::from(*byte);
        hash = hash.wrapping_mul(0x0000_0100_0000_01b3);
    }
    hash
}

/// One packed GPU particle instance. 64 bytes, 16-byte aligned.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct ParticleInstance {
    /// `xyz` camera-relative centre in metres, `w` diameter in metres.
    pub position_size: [f32; 4],
    /// Linear RGB tint, `w` linear alpha.
    pub color_alpha: [f32; 4],
    /// `x` rotation radians, `y` soft depth metres, `z` atlas cell index.
    pub params: [f32; 4],
    /// `x` atlas columns, `y` atlas rows.
    pub atlas: [f32; 4],
}

/// Vertex layout of the static billboard quad (location 0).
pub const PARTICLE_QUAD_ATTRIBUTES: [wgpu::VertexAttribute; 1] = [wgpu::VertexAttribute {
    format: wgpu::VertexFormat::Float32x2,
    offset: 0,
    shader_location: 0,
}];

/// Vertex layout of one particle instance (locations 1..=4).
pub const PARTICLE_INSTANCE_ATTRIBUTES: [wgpu::VertexAttribute; 4] = [
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 0,
        shader_location: 1,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 16,
        shader_location: 2,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 32,
        shader_location: 3,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 48,
        shader_location: 4,
    },
];

#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
struct ParticleUniform {
    view_proj: [[f32; 4]; 4],
    /// `x` near, `y` far, `z` horizontal projection scale, `w` vertical one.
    camera: [f32; 4],
    /// `x` viewport width, `y` viewport height.
    params: [f32; 4],
    /// `x` is `1.0` for orthographic frames, `0.0` for perspective.
    flags: [f32; 4],
}

/// Sanitized camera terms shared by instance packing and the particle uniform.
#[derive(Clone, Copy, Debug, PartialEq)]
struct ParticleProjection {
    near: f32,
    far: f32,
    project_x: f32,
    project_y: f32,
    is_ortho: bool,
}

fn particle_projection(
    near: f32,
    far: f32,
    fov_y_radians: f32,
    aspect: f32,
    ortho_half_height: Option<f32>,
) -> ParticleProjection {
    let near = if near.is_finite() {
        near.max(1e-4)
    } else {
        0.01
    };
    let far = if far.is_finite() {
        far.max(near + 1e-3)
    } else {
        near + 1.0
    };
    let aspect = if aspect.is_finite() {
        aspect.max(0.01)
    } else {
        1.0
    };
    let ortho_half_height = ortho_half_height.filter(|value| value.is_finite() && *value > 0.0);
    let (project_x, project_y, is_ortho) = match ortho_half_height {
        Some(half_height) => {
            // Orthographic clip xy = view xy / half-extent; billboards use
            // the same metres-to-NDC scale as the projection matrix.
            let project_y = 1.0 / half_height;
            (project_y / aspect, project_y, true)
        }
        None => {
            let fov = if fov_y_radians.is_finite()
                && fov_y_radians > 0.01
                && fov_y_radians < std::f32::consts::PI - 0.01
            {
                fov_y_radians
            } else {
                std::f32::consts::FRAC_PI_3
            };
            let project_y = 1.0 / (fov * 0.5).tan();
            (project_y / aspect, project_y, false)
        }
    };
    ParticleProjection {
        near,
        far,
        project_x,
        project_y,
        is_ortho,
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord)]
struct BatchKey {
    texture_id: u64,
    columns: u32,
    rows: u32,
    blend: ParticleBlend,
}

struct BatchBuild {
    key: BatchKey,
    /// Instance plus the view-space depth used for back-to-front sorting.
    instances: Vec<(f32, ParticleInstance)>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct ParticleBatch {
    key: BatchKey,
    start: usize,
    count: usize,
}

/// CPU result of packing one frame. Kept separate from the GPU so the batching
/// and camera-relative math are testable without an adapter.
struct PackedParticles {
    instances: Vec<ParticleInstance>,
    batches: Vec<ParticleBatch>,
}

fn pack_particles(
    frame: &ParticleFrame,
    view_proj: Mat4,
    fallback_texture_id: u64,
    is_ortho: bool,
) -> PackedParticles {
    let mut builds: Vec<BatchBuild> = Vec::new();
    let mut total = 0usize;

    for emitter in &frame.emitters {
        if emitter.capacity == 0 {
            continue;
        }
        let (texture_id, columns, rows) = match emitter.texture.as_ref() {
            Some(texture) => (
                texture.id(),
                emitter.texture_columns.max(1),
                emitter.texture_rows.max(1),
            ),
            None => (fallback_texture_id, 1, 1),
        };
        let cells = columns.saturating_mul(rows).max(1);
        for particle in emitter.particles.iter().take(emitter.capacity) {
            if !particle.is_drawable() {
                continue;
            }
            let center = view_proj
                * glam::Vec4::new(
                    particle.position[0],
                    particle.position[1],
                    particle.position[2],
                    1.0,
                );
            // Behind the eye, at the eye plane or non-finite: not drawable.
            // Orthographic clip-w is always 1, so its depth range is the
            // clip-z interval [0, 1] instead.
            let depth_key = if is_ortho {
                if !center.is_finite() || center.w <= 1e-6 || !(0.0..=1.0).contains(&center.z) {
                    continue;
                }
                // Linear clip depth grows with distance, matching the
                // back-to-front ordering of perspective view distance.
                center.z
            } else {
                if !center.w.is_finite() || center.w <= 1e-6 {
                    continue;
                }
                center.w
            };
            let instance = ParticleInstance {
                position_size: [
                    particle.position[0],
                    particle.position[1],
                    particle.position[2],
                    particle.size.clamp(0.0, MAX_PARTICLE_SIZE),
                ],
                color_alpha: [
                    finite_clamp(particle.color[0], 0.0, MAX_PARTICLE_COLOR),
                    finite_clamp(particle.color[1], 0.0, MAX_PARTICLE_COLOR),
                    finite_clamp(particle.color[2], 0.0, MAX_PARTICLE_COLOR),
                    particle.alpha.clamp(0.0, 1.0),
                ],
                params: [
                    if particle.rotation.is_finite() {
                        particle.rotation
                    } else {
                        0.0
                    },
                    if particle.softness.is_finite() {
                        particle.softness.clamp(0.0, MAX_PARTICLE_SOFTNESS)
                    } else {
                        0.0
                    },
                    (particle.texture_index % cells.min(MAX_PARTICLE_ATLAS_CELLS)) as f32,
                    0.0,
                ],
                atlas: [columns as f32, rows as f32, 0.0, 0.0],
            };
            let key = BatchKey {
                texture_id,
                columns,
                rows,
                blend: particle.blend,
            };
            let batch = match builds.iter_mut().find(|batch| batch.key == key) {
                Some(batch) => batch,
                None => {
                    builds.push(BatchBuild {
                        key,
                        instances: Vec::new(),
                    });
                    builds.last_mut().expect("batch was just pushed")
                }
            };
            batch.instances.push((depth_key, instance));
            total += 1;
        }
    }

    // Alpha needs painter order; additive is order-independent and keeps the
    // caller's order. `sort_by` is stable, so equal depths keep input order.
    for batch in builds.iter_mut() {
        if batch.key.blend == ParticleBlend::Alpha {
            batch
                .instances
                .sort_by(|left, right| right.0.total_cmp(&left.0));
        }
    }

    let mut instances = Vec::with_capacity(total);
    let mut batches = Vec::with_capacity(builds.len());
    for build in builds {
        let start = instances.len();
        for (_, instance) in build.instances {
            instances.push(instance);
        }
        batches.push(ParticleBatch {
            key: build.key,
            start,
            count: instances.len() - start,
        });
    }
    PackedParticles { instances, batches }
}

struct GpuParticleTexture {
    _texture: wgpu::Texture,
    bind_group: wgpu::BindGroup,
}

/// GPU particle renderer owned by [`crate::WgpuRenderer`].
pub(crate) struct ParticleRenderer {
    group0_layout: wgpu::BindGroupLayout,
    group1_layout: wgpu::BindGroupLayout,
    sampler: wgpu::Sampler,
    uniform: wgpu::Buffer,
    quad: wgpu::Buffer,
    instances: wgpu::Buffer,
    instance_capacity: usize,
    alpha_pipeline: wgpu::RenderPipeline,
    additive_pipeline: wgpu::RenderPipeline,
    hdr_alpha_pipeline: wgpu::RenderPipeline,
    hdr_additive_pipeline: wgpu::RenderPipeline,
    depth_bind_group: Option<wgpu::BindGroup>,
    textures: BTreeMap<u64, GpuParticleTexture>,
    fallback_texture_id: u64,
    texture_uploads: u64,
    batches: Vec<ParticleBatch>,
    drawn: usize,
}

impl ParticleRenderer {
    pub(crate) fn new(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        color_format: wgpu::TextureFormat,
        hdr_format: wgpu::TextureFormat,
    ) -> Self {
        let group0_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-particles-group0"),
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
                        view_dimension: wgpu::TextureViewDimension::D2,
                        multisampled: false,
                    },
                    count: None,
                },
            ],
        });
        let group1_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-particles-group1"),
            entries: &[
                wgpu::BindGroupLayoutEntry {
                    binding: 0,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Texture {
                        sample_type: wgpu::TextureSampleType::Float { filterable: true },
                        view_dimension: wgpu::TextureViewDimension::D2,
                        multisampled: false,
                    },
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 1,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering),
                    count: None,
                },
            ],
        });
        let sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("oncraft-particles-sampler"),
            address_mode_u: wgpu::AddressMode::ClampToEdge,
            address_mode_v: wgpu::AddressMode::ClampToEdge,
            address_mode_w: wgpu::AddressMode::ClampToEdge,
            mag_filter: wgpu::FilterMode::Linear,
            min_filter: wgpu::FilterMode::Linear,
            mipmap_filter: wgpu::MipmapFilterMode::Nearest,
            ..Default::default()
        });
        let uniform = create_buffer(
            device,
            "oncraft-particles-uniform",
            std::mem::size_of::<ParticleUniform>() as u64,
            wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
        );
        let quad = create_buffer(
            device,
            "oncraft-particles-quad",
            (QUAD_VERTICES.len() * std::mem::size_of::<[f32; 2]>()) as u64,
            wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
        );
        queue.write_buffer(&quad, 0, bytemuck::cast_slice(&QUAD_VERTICES));
        let instances = create_buffer(
            device,
            "oncraft-particles-instances",
            (INITIAL_PARTICLE_INSTANCES * PARTICLE_INSTANCE_BYTES) as u64,
            wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
        );

        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-particles-layout"),
            bind_group_layouts: &[Some(&group0_layout), Some(&group1_layout)],
            immediate_size: 0,
        });
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("oncraft-particles-shader"),
            source: wgpu::ShaderSource::Wgsl(include_str!("shaders/particles.wgsl").into()),
        });

        let alpha_pipeline = create_particle_pipeline(
            device,
            &pipeline_layout,
            &shader,
            color_format,
            wgpu::BlendState::ALPHA_BLENDING,
        );
        let additive_pipeline = create_particle_pipeline(
            device,
            &pipeline_layout,
            &shader,
            color_format,
            additive_blend_state(),
        );
        let hdr_alpha_pipeline = create_particle_pipeline(
            device,
            &pipeline_layout,
            &shader,
            hdr_format,
            wgpu::BlendState::ALPHA_BLENDING,
        );
        let hdr_additive_pipeline = create_particle_pipeline(
            device,
            &pipeline_layout,
            &shader,
            hdr_format,
            additive_blend_state(),
        );

        let fallback = ParticleTexture::soft_disc(PARTICLE_SOFT_DISC_SIZE);
        let fallback_texture_id = fallback.id();
        let mut textures = BTreeMap::new();
        let fallback_gpu = upload_texture(device, queue, &group1_layout, &sampler, &fallback);
        textures.insert(fallback_texture_id, fallback_gpu);

        Self {
            group0_layout,
            group1_layout,
            sampler,
            uniform,
            quad,
            instances,
            instance_capacity: INITIAL_PARTICLE_INSTANCES,
            alpha_pipeline,
            additive_pipeline,
            hdr_alpha_pipeline,
            hdr_additive_pipeline,
            depth_bind_group: None,
            textures,
            fallback_texture_id,
            texture_uploads: 1,
            batches: Vec::new(),
            drawn: 0,
        }
    }

    /// Drop the depth bind group after the shared depth texture was recreated.
    pub(crate) fn invalidate_depth_binding(&mut self) {
        self.depth_bind_group = None;
    }

    /// Number of instances encoded in the last prepared frame.
    pub(crate) fn drawn(&self) -> usize {
        self.drawn
    }

    /// Number of texture uploads performed since construction (diagnostics).
    pub(crate) fn texture_uploads(&self) -> u64 {
        self.texture_uploads
    }

    /// CPU-side packing plus uniform/texture/instance uploads. No pass is
    /// opened here; an empty or absent frame clears the draw list.
    #[allow(clippy::too_many_arguments)]
    pub(crate) fn prepare(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        frame: Option<&ParticleFrame>,
        view_proj: Mat4,
        near: f32,
        far: f32,
        fov_y_radians: f32,
        aspect: f32,
        ortho_half_height: Option<f32>,
        size: [u32; 2],
        depth_view: &wgpu::TextureView,
    ) {
        self.drawn = 0;
        self.batches.clear();
        let Some(frame) = frame else {
            return;
        };
        let projection = particle_projection(near, far, fov_y_radians, aspect, ortho_half_height);
        let packed = pack_particles(
            frame,
            view_proj,
            self.fallback_texture_id,
            projection.is_ortho,
        );
        if packed.instances.is_empty() {
            return;
        }

        let uniform = ParticleUniform {
            view_proj: view_proj.to_cols_array_2d(),
            camera: [
                projection.near,
                projection.far,
                projection.project_x,
                projection.project_y,
            ],
            params: [size[0].max(1) as f32, size[1].max(1) as f32, 0.0, 0.0],
            flags: [if projection.is_ortho { 1.0 } else { 0.0 }, 0.0, 0.0, 0.0],
        };
        queue.write_buffer(&self.uniform, 0, bytemuck::bytes_of(&uniform));

        if self.depth_bind_group.is_none() {
            self.depth_bind_group = Some(create_depth_bind_group(
                device,
                &self.group0_layout,
                &self.uniform,
                depth_view,
            ));
        }

        for batch in &packed.batches {
            if !self.textures.contains_key(&batch.key.texture_id) {
                if let Some(texture) = frame
                    .emitters
                    .iter()
                    .filter_map(|emitter| emitter.texture.as_ref())
                    .find(|texture| texture.id() == batch.key.texture_id)
                {
                    let gpu =
                        upload_texture(device, queue, &self.group1_layout, &self.sampler, texture);
                    self.textures.insert(batch.key.texture_id, gpu);
                    self.texture_uploads += 1;
                }
            }
        }

        self.ensure_instance_capacity(device, packed.instances.len());
        queue.write_buffer(&self.instances, 0, bytemuck::cast_slice(&packed.instances));
        self.batches = packed.batches;
        self.drawn = packed.instances.len();
    }

    /// Encode one payload pass. The depth attachment is read-only because the
    /// fragment shader samples the same texture for the soft fade.
    pub(crate) fn encode(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        color_view: &wgpu::TextureView,
        depth_view: &wgpu::TextureView,
        hdr: bool,
    ) {
        if self.drawn == 0 || self.batches.is_empty() {
            return;
        }
        let Some(depth_bind_group) = self.depth_bind_group.as_ref() else {
            return;
        };
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-particles"),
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
                // Read-only: the shader loads the scene depth it is tested
                // against; particles never write depth.
                depth_ops: None,
                stencil_ops: None,
            }),
            ..Default::default()
        });
        pass.set_bind_group(0, depth_bind_group, &[]);
        pass.set_vertex_buffer(0, self.quad.slice(..));
        pass.set_vertex_buffer(1, self.instances.slice(..));
        for batch in &self.batches {
            if batch.count == 0 {
                continue;
            }
            let Some(texture) = self.textures.get(&batch.key.texture_id) else {
                continue;
            };
            let pipeline = match (hdr, batch.key.blend) {
                (false, ParticleBlend::Alpha) => &self.alpha_pipeline,
                (false, ParticleBlend::Additive) => &self.additive_pipeline,
                (true, ParticleBlend::Alpha) => &self.hdr_alpha_pipeline,
                (true, ParticleBlend::Additive) => &self.hdr_additive_pipeline,
            };
            pass.set_pipeline(pipeline);
            pass.set_bind_group(1, &texture.bind_group, &[]);
            let start = batch.start as u32;
            let end = (batch.start + batch.count) as u32;
            pass.draw(0..QUAD_VERTEX_COUNT, start..end);
        }
    }

    fn ensure_instance_capacity(&mut self, device: &wgpu::Device, needed: usize) {
        if needed <= self.instance_capacity {
            return;
        }
        let mut capacity = self.instance_capacity.max(1);
        while capacity < needed {
            capacity = capacity.saturating_mul(2);
        }
        self.instances = create_buffer(
            device,
            "oncraft-particles-instances",
            (capacity * PARTICLE_INSTANCE_BYTES) as u64,
            wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
        );
        self.instance_capacity = capacity;
    }
}

fn create_buffer(
    device: &wgpu::Device,
    label: &str,
    size: u64,
    usage: wgpu::BufferUsages,
) -> wgpu::Buffer {
    device.create_buffer(&wgpu::BufferDescriptor {
        label: Some(label),
        size,
        usage,
        mapped_at_creation: false,
    })
}

fn additive_blend_state() -> wgpu::BlendState {
    wgpu::BlendState {
        color: wgpu::BlendComponent {
            src_factor: wgpu::BlendFactor::SrcAlpha,
            dst_factor: wgpu::BlendFactor::One,
            operation: wgpu::BlendOperation::Add,
        },
        // Alpha is not used by the target; `One + One` keeps it finite.
        alpha: wgpu::BlendComponent {
            src_factor: wgpu::BlendFactor::One,
            dst_factor: wgpu::BlendFactor::One,
            operation: wgpu::BlendOperation::Add,
        },
    }
}

fn create_particle_pipeline(
    device: &wgpu::Device,
    layout: &wgpu::PipelineLayout,
    shader: &wgpu::ShaderModule,
    format: wgpu::TextureFormat,
    blend: wgpu::BlendState,
) -> wgpu::RenderPipeline {
    const QUAD_ATTRIBUTES: [wgpu::VertexAttribute; 1] = PARTICLE_QUAD_ATTRIBUTES;
    const INSTANCE_ATTRIBUTES: [wgpu::VertexAttribute; 4] = PARTICLE_INSTANCE_ATTRIBUTES;
    let buffers = [
        Some(wgpu::VertexBufferLayout {
            array_stride: (std::mem::size_of::<[f32; 2]>()) as u64,
            step_mode: wgpu::VertexStepMode::Vertex,
            attributes: &QUAD_ATTRIBUTES,
        }),
        Some(wgpu::VertexBufferLayout {
            array_stride: PARTICLE_INSTANCE_BYTES as u64,
            step_mode: wgpu::VertexStepMode::Instance,
            attributes: &INSTANCE_ATTRIBUTES,
        }),
    ];
    device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some("oncraft-particles-pipeline"),
        layout: Some(layout),
        vertex: wgpu::VertexState {
            module: shader,
            entry_point: Some("vs_main"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            buffers: &buffers,
        },
        primitive: wgpu::PrimitiveState {
            topology: wgpu::PrimitiveTopology::TriangleList,
            cull_mode: None,
            ..Default::default()
        },
        depth_stencil: Some(wgpu::DepthStencilState {
            format: DEPTH_FORMAT,
            depth_write_enabled: Some(false),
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
                format,
                blend: Some(blend),
                write_mask: wgpu::ColorWrites::ALL,
            })],
        }),
        multiview_mask: None,
        cache: None,
    })
}

fn create_depth_bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    uniform: &wgpu::Buffer,
    depth_view: &wgpu::TextureView,
) -> wgpu::BindGroup {
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-particles-group0-bg"),
        layout,
        entries: &[
            wgpu::BindGroupEntry {
                binding: 0,
                resource: uniform.as_entire_binding(),
            },
            wgpu::BindGroupEntry {
                binding: 1,
                resource: wgpu::BindingResource::TextureView(depth_view),
            },
        ],
    })
}

fn upload_texture(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    layout: &wgpu::BindGroupLayout,
    sampler: &wgpu::Sampler,
    texture: &ParticleTexture,
) -> GpuParticleTexture {
    let [width, height] = texture.size();
    let gpu_texture = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("oncraft-particles-texture"),
        size: wgpu::Extent3d {
            width,
            height,
            depth_or_array_layers: 1,
        },
        mip_level_count: 1,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format: wgpu::TextureFormat::Rgba8UnormSrgb,
        usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
        view_formats: &[],
    });
    queue.write_texture(
        wgpu::TexelCopyTextureInfo {
            texture: &gpu_texture,
            mip_level: 0,
            origin: wgpu::Origin3d::ZERO,
            aspect: wgpu::TextureAspect::All,
        },
        texture.pixels(),
        wgpu::TexelCopyBufferLayout {
            offset: 0,
            bytes_per_row: Some(width * 4),
            rows_per_image: Some(height),
        },
        wgpu::Extent3d {
            width,
            height,
            depth_or_array_layers: 1,
        },
    );
    let view = gpu_texture.create_view(&wgpu::TextureViewDescriptor::default());
    let bind_group = device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-particles-group1-bg"),
        layout,
        entries: &[
            wgpu::BindGroupEntry {
                binding: 0,
                resource: wgpu::BindingResource::TextureView(&view),
            },
            wgpu::BindGroupEntry {
                binding: 1,
                resource: wgpu::BindingResource::Sampler(sampler),
            },
        ],
    });
    GpuParticleTexture {
        _texture: gpu_texture,
        bind_group,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use glam::Mat4;

    fn camera_relative_view() -> Mat4 {
        let projection = glam::camera::rh::proj::directx::perspective(
            std::f32::consts::FRAC_PI_3,
            4.0 / 3.0,
            0.5,
            50_000.0,
        );
        let view = glam::camera::rh::view::look_at_mat4(
            glam::Vec3::ZERO,
            glam::Vec3::new(-1.0, 0.0, 0.0),
            glam::Vec3::Y,
        );
        projection * view
    }

    fn ortho_relative_view(half_height: f32) -> Mat4 {
        let aspect = 4.0 / 3.0;
        let half_width = half_height * aspect;
        let projection = glam::camera::rh::proj::directx::orthographic(
            -half_width,
            half_width,
            -half_height,
            half_height,
            0.5,
            100.0,
        );
        let view = glam::camera::rh::view::look_at_mat4(
            glam::Vec3::ZERO,
            glam::Vec3::new(-1.0, 0.0, 0.0),
            glam::Vec3::Y,
        );
        projection * view
    }

    #[test]
    fn instance_layout_is_64_bytes_and_16_aligned() {
        assert_eq!(64, std::mem::size_of::<ParticleInstance>());
        assert_eq!(16, std::mem::align_of::<ParticleInstance>());
        assert_eq!(64, PARTICLE_INSTANCE_BYTES);
        assert_eq!(112, std::mem::size_of::<ParticleUniform>());
        assert_eq!(16, std::mem::align_of::<ParticleUniform>());
        assert_eq!(0, std::mem::offset_of!(ParticleUniform, view_proj));
        assert_eq!(64, std::mem::offset_of!(ParticleUniform, camera));
        assert_eq!(80, std::mem::offset_of!(ParticleUniform, params));
        assert_eq!(96, std::mem::offset_of!(ParticleUniform, flags));
    }

    #[test]
    fn ortho_projection_scales_use_half_height_and_perspective_is_unchanged() {
        let ortho = particle_projection(
            0.5,
            100.0,
            std::f32::consts::FRAC_PI_3,
            4.0 / 3.0,
            Some(10.0),
        );
        assert!(ortho.is_ortho);
        assert_eq!(0.5, ortho.near);
        assert_eq!(100.0, ortho.far);
        assert!((0.1 - ortho.project_y).abs() < 1e-6);
        assert!((0.075 - ortho.project_x).abs() < 1e-6);

        let perspective =
            particle_projection(0.5, 100.0, std::f32::consts::FRAC_PI_3, 4.0 / 3.0, None);
        assert!(!perspective.is_ortho);
        let expected_y = 1.0 / (std::f32::consts::FRAC_PI_3 * 0.5).tan();
        assert!((expected_y - perspective.project_y).abs() < 1e-6);
        assert!((expected_y / (4.0 / 3.0) - perspective.project_x).abs() < 1e-6);

        // Invalid half-heights fall back to the perspective lens.
        for bad in [Some(0.0), Some(-4.0), Some(f32::NAN), Some(f32::INFINITY)] {
            let fallback =
                particle_projection(0.5, 100.0, std::f32::consts::FRAC_PI_3, 4.0 / 3.0, bad);
            assert!(!fallback.is_ortho);
            assert_eq!(perspective, fallback);
        }
    }

    #[test]
    fn ortho_particles_sort_back_to_front_and_clip_depth_range() {
        let view_proj = ortho_relative_view(10.0);
        let near = Particle {
            position: [-5.0, 0.0, 0.0],
            lifetime: 0.0,
            ..Particle::default()
        };
        let far = Particle {
            position: [-50.0, 0.0, 0.0],
            lifetime: 0.0,
            ..Particle::default()
        };
        let frame =
            ParticleFrame::new().with_emitter(ParticleEmitter::with_particles(4, vec![near, far]));
        let packed = pack_particles(&frame, view_proj, 1, true);
        assert_eq!(2, packed.instances.len());
        assert_eq!(
            [-50.0, 0.0, 0.0, 1.0],
            packed.instances[0].position_size,
            "far particle must be painted first under ortho"
        );
        assert_eq!([-5.0, 0.0, 0.0, 1.0], packed.instances[1].position_size);

        // Clip-w is 1 in ortho, so near/far culling uses clip z in [0, 1].
        let behind = Particle {
            position: [10.0, 0.0, 0.0],
            lifetime: 0.0,
            ..Particle::default()
        };
        let beyond_far = Particle {
            position: [-200.0, 0.0, 0.0],
            lifetime: 0.0,
            ..Particle::default()
        };
        let before_near = Particle {
            position: [-0.1, 0.0, 0.0],
            lifetime: 0.0,
            ..Particle::default()
        };
        let culled = ParticleFrame::new().with_emitter(ParticleEmitter::with_particles(
            4,
            vec![behind, beyond_far, before_near],
        ));
        let packed = pack_particles(&culled, view_proj, 1, true);
        assert!(packed.instances.is_empty());
        assert!(packed.batches.is_empty());
    }

    #[test]
    fn soft_disc_is_deterministic_symmetric_and_fades() {
        let left = ParticleTexture::soft_disc(32);
        let right = ParticleTexture::soft_disc(32);
        assert_eq!(left, right);
        assert_eq!(left.id(), right.id());
        assert_eq!([32, 32], left.size());
        assert_eq!(32 * 32 * 4, left.pixels().len());

        let alpha = |x: u32, y: u32| left.pixels()[((y * 32 + x) * 4 + 3) as usize];
        assert_eq!(255, alpha(16, 16), "centre must be opaque");
        assert_eq!(0, alpha(0, 0), "corner must be transparent");
        assert_eq!(alpha(10, 16), alpha(21, 16), "disc is mirrored in x");
        assert_eq!(alpha(16, 10), alpha(16, 21), "disc is mirrored in y");
        assert_eq!(255, left.pixels()[((16 * 32 + 16) * 4) as usize]);
    }

    #[test]
    fn malformed_textures_are_rejected() {
        assert!(ParticleTexture::from_rgba8(0, 4, Vec::new()).is_none());
        assert!(ParticleTexture::from_rgba8(4, 0, Vec::new()).is_none());
        assert!(ParticleTexture::from_rgba8(4, 4, vec![0; 63]).is_none());
        assert!(ParticleTexture::from_rgba8(1, 1, vec![255; 4]).is_some());
        assert!(
            ParticleTexture::from_rgba8(MAX_PARTICLE_TEXTURE_SIZE + 1, 1, vec![0; 4]).is_none()
        );
    }

    #[test]
    fn atlas_cells_are_row_major_and_bounded() {
        let texture = ParticleTexture::soft_disc(8);
        assert_eq!([0.0, 0.0, 0.5, 0.5], texture.cell_uv(0, 2, 2));
        assert_eq!([0.5, 0.0, 1.0, 0.5], texture.cell_uv(1, 2, 2));
        assert_eq!([0.0, 0.5, 0.5, 1.0], texture.cell_uv(2, 2, 2));
        assert_eq!([0.5, 0.5, 1.0, 1.0], texture.cell_uv(3, 2, 2));
        // Indexes wrap instead of reading outside the atlas.
        assert_eq!(texture.cell_uv(4, 2, 2), texture.cell_uv(0, 2, 2));
        // A zero grid is treated as one cell.
        assert_eq!([0.0, 0.0, 1.0, 1.0], texture.cell_uv(0, 0, 0));
    }

    #[test]
    fn zero_capacity_empty_and_dead_particles_are_empty() {
        let mut frame = ParticleFrame::new();
        assert!(frame.is_empty());

        frame.push_emitter(ParticleEmitter::with_particles(
            0,
            vec![Particle::default()],
        ));
        assert!(frame.is_empty(), "zero capacity must draw nothing");

        let dead = Particle {
            age: 2.0,
            lifetime: 1.0,
            ..Particle::default()
        };
        frame.push_emitter(ParticleEmitter::with_particles(4, vec![dead]));
        assert!(frame.is_empty(), "dead particles must draw nothing");

        let invalid = Particle {
            alpha: 0.0,
            ..Particle::default()
        };
        frame.push_emitter(ParticleEmitter::with_particles(4, vec![invalid]));
        assert!(frame.is_empty(), "transparent particles must draw nothing");
    }

    #[test]
    fn capacity_truncates_and_static_lifetime_is_alive() {
        let small = Particle {
            size: 0.5,
            ..Particle::default()
        };
        let larger = Particle {
            size: 2.0,
            ..Particle::default()
        };
        let emitter = ParticleEmitter::with_particles(1, vec![small, larger]);
        assert_eq!(1, emitter.active_particles().count());

        let mut frame = ParticleFrame::new().with_emitter(emitter);
        assert!(!frame.is_empty());
        assert_eq!(1, frame.active_particle_count());

        let static_particle = Particle {
            age: 1_000.0,
            lifetime: 0.0,
            ..Particle::default()
        };
        frame = ParticleFrame::new()
            .with_emitter(ParticleEmitter::with_particles(1, vec![static_particle]));
        assert_eq!(1, frame.active_particle_count());
    }

    #[test]
    fn packing_is_deterministic_and_camera_relative() {
        let view_proj = camera_relative_view();
        let particle = Particle {
            position: [-20.0, 0.0, 0.0],
            size: 2.0,
            lifetime: 0.0,
            ..Particle::default()
        };
        let frame = ParticleFrame::new()
            .with_emitter(ParticleEmitter::with_particles(4, vec![particle, particle]));

        let first = pack_particles(&frame, view_proj, 7, false);
        let second = pack_particles(&frame, view_proj, 7, false);
        assert_eq!(first.instances, second.instances);
        assert_eq!(first.batches.len(), second.batches.len());
        assert_eq!(2, first.instances.len());
        assert_eq!(0, first.batches[0].start);
        assert_eq!(2, first.batches[0].count);
        // Camera-relative input is copied verbatim into the instance; the
        // origin is not part of the particle API at all.
        assert_eq!([-20.0, 0.0, 0.0, 2.0], first.instances[0].position_size);
    }

    #[test]
    fn alpha_batches_sort_back_to_front_and_additive_keeps_order() {
        let view_proj = camera_relative_view();
        // Looking down -X from the origin. X = -5 is nearer than X = -50.
        let near = Particle {
            position: [-5.0, 0.0, 0.0],
            lifetime: 0.0,
            ..Particle::default()
        };
        let far = Particle {
            position: [-50.0, 0.0, 0.0],
            lifetime: 0.0,
            ..Particle::default()
        };

        let alpha =
            ParticleFrame::new().with_emitter(ParticleEmitter::with_particles(4, vec![near, far]));
        let packed = pack_particles(&alpha, view_proj, 1, false);
        assert_eq!(
            [-50.0, 0.0, 0.0, 1.0],
            packed.instances[0].position_size,
            "far must be painted first"
        );
        assert_eq!([-5.0, 0.0, 0.0, 1.0], packed.instances[1].position_size);

        let additive_near = Particle {
            blend: ParticleBlend::Additive,
            ..near
        };
        let additive_far = Particle {
            blend: ParticleBlend::Additive,
            ..far
        };
        let additive = ParticleFrame::new().with_emitter(ParticleEmitter::with_particles(
            4,
            vec![additive_near, additive_far],
        ));
        let packed = pack_particles(&additive, view_proj, 1, false);
        assert_eq!(
            [-5.0, 0.0, 0.0, 1.0],
            packed.instances[0].position_size,
            "additive batches keep caller order"
        );
        assert_eq!(ParticleBlend::Additive, packed.batches[0].key.blend);
    }

    #[test]
    fn particles_behind_the_camera_are_dropped() {
        let view_proj = camera_relative_view();
        let behind = Particle {
            position: [10.0, 0.0, 0.0],
            lifetime: 0.0,
            ..Particle::default()
        };
        let frame =
            ParticleFrame::new().with_emitter(ParticleEmitter::with_particles(1, vec![behind]));
        let packed = pack_particles(&frame, view_proj, 1, false);
        assert!(packed.instances.is_empty());
        assert!(packed.batches.is_empty());
    }

    #[test]
    fn atlas_and_blend_form_separate_batches() {
        let view_proj = camera_relative_view();
        let texture = ParticleTexture::soft_disc(8);
        let id = texture.id();
        let first = Particle {
            position: [-10.0, 0.0, 0.0],
            lifetime: 0.0,
            ..Particle::default()
        };
        let second = Particle {
            blend: ParticleBlend::Additive,
            ..first
        };

        let frame = ParticleFrame::new()
            .with_emitter(
                ParticleEmitter::with_particles(2, vec![first]).with_texture(texture.clone(), 2, 1),
            )
            .with_emitter(ParticleEmitter::with_particles(2, vec![second]));
        let packed = pack_particles(&frame, view_proj, 99, false);
        assert_eq!(2, packed.batches.len());
        assert_eq!(id, packed.batches[0].key.texture_id);
        assert_eq!(2, packed.batches[0].key.columns);
        assert_eq!(99, packed.batches[1].key.texture_id);
        assert_eq!(ParticleBlend::Alpha, packed.batches[0].key.blend);
        assert_eq!(ParticleBlend::Additive, packed.batches[1].key.blend);
    }

    #[test]
    fn sanitized_instances_stay_finite() {
        let view_proj = camera_relative_view();
        let particle = Particle {
            position: [-10.0, 0.0, 0.0],
            lifetime: 0.0,
            rotation: f32::NAN,
            softness: f32::INFINITY,
            color: [f32::NAN, 10_000.0, -2.0],
            alpha: 2.0,
            size: 1e12,
            ..Particle::default()
        };
        let frame =
            ParticleFrame::new().with_emitter(ParticleEmitter::with_particles(1, vec![particle]));
        let packed = pack_particles(&frame, view_proj, 1, false);
        let instance = packed.instances[0];
        assert!(instance.position_size.iter().all(|value| value.is_finite()));
        assert_eq!(MAX_PARTICLE_SIZE, instance.position_size[3]);
        assert_eq!(0.0, instance.params[0]);
        assert_eq!(0.0, instance.params[1]);
        assert_eq!(0.0, instance.color_alpha[0]);
        assert_eq!(MAX_PARTICLE_COLOR, instance.color_alpha[1]);
        assert_eq!(0.0, instance.color_alpha[2]);
        assert_eq!(1.0, instance.color_alpha[3]);
    }
}
