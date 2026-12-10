//! Cascaded shadow maps for the single directional PBR light.
//!
//! ## Cascades
//!
//! Four 2048×2048 `Depth32Float` layers live in one `D2Array` texture. The
//! split distances come from the practical split scheme: a `lambda`-weighted
//! mix of logarithmic and uniform slicing over the camera near/far range.
//! Splits are strictly increasing and the last one is exactly `far`.
//!
//! Each cascade encloses the bounding sphere of its camera frustum slice. The
//! sphere radius depends only on the vertical FOV, aspect ratio and the slice
//! near/far distances, so it does not wobble with camera translation. The light
//! rotation is derived from the light direction alone.
//!
//! ## Stability
//!
//! The light-space eye is snapped to whole shadow texels before building the
//! view matrix: `eye_ls.xy = round(eye_ls.xy / texel_world) * texel_world`.
//! Camera motion smaller than half a texel therefore produces the same
//! projection; the map shifts in whole-texel steps instead of shimmering.
//! Cascade extents are padded by half a texel so a snapped frame still covers
//! the whole slice.
//!
//! ## Acne
//!
//! The depth pass culls front faces (`Face::Front`) for the closed PBR cube
//! and sphere: the map records back-face depth, so a lit front face is never
//! compared against its own depth. A small slope-scaled pipeline bias plus a
//! receiver-space compare bias in `pbr.wgsl` cover thin or open geometry.
//! Peter-panning is the accepted cost for this baseline.
//!
//! ## Sampling
//!
//! `pbr.wgsl` selects the cascade by linear view depth and performs a 3×3
//! comparison-sampler PCF. A fragment outside every cascade is treated as
//! fully lit, which keeps the shadow edge from darkening the sky or meshes
//! behind the camera.
//!
//! ## Shared mode
//!
//! A custom-frame scene with a matching non-empty terrain frame reuses this
//! map for PBR, terrain and vegetation. [`ShadowRenderer::encode_caster_passes`]
//! opens one cleared pass per cascade and the renderer draws the three caster
//! families in [`SHARED_CASTER_ORDER`], then optional GPU-skinned draws whose
//! frame opted into shadows. The terrain, vegetation and skinned pipelines
//! reuse [`ShadowRenderer::pass_bind_group_layout`], so the same cascade bind
//! groups work for every caster. The default space path still draws only PBR
//! meshes into this map.
//!
//! ## Per-cascade caster culling
//!
//! PBR draws and vegetation cards are culled per cascade against that
//! cascade's light view-projection ([`CsmFrame::cascade_frustum`] over
//! [`crate::culling::Frustum`]) before the pass is encoded. A caster is kept
//! when its conservative bounds are inside or intersecting the light frustum
//! and dropped only when the whole bound is outside. Bounds that are not finite
//! are kept, because a bad bound cannot prove a caster is outside. Terrain
//! chunks were already selected by the terrain LOD path and stay unculled;
//! GPU-skinned draws are also left unculled because their palette deformation
//! has no conservative per-draw bound here. The resulting per-cascade counters
//! are exposed by [`SharedShadowCullingStats`].

use bytemuck::{Pod, Zeroable};
use glam::camera::rh::{proj::directx, view::look_at_mat4};
use glam::{Mat3, Mat4, Vec3};
use oncraft_client_core::CAMERA_FOV_Y;

use crate::culling::{Frustum, InstanceBounds};
use crate::pbr::{pbr_instance_layout, pbr_vertex_layout};
use crate::renderer::DEPTH_FORMAT;

/// Number of CSM layers. The WGSL frame uniform hard-codes the same count.
pub const CASCADE_COUNT: usize = 4;
/// Default shadow-map edge length. Every cascade uses the same resolution.
pub const DEFAULT_SHADOW_RESOLUTION: u32 = 2048;
/// Default practical-split weight: 0 — uniform, 1 — logarithmic.
pub const DEFAULT_SPLIT_LAMBDA: f32 = 0.6;
/// Default receiver-space depth bias in normalized light depth.
pub const DEFAULT_DEPTH_BIAS: f32 = 0.0015;
/// Default fraction of direct light a fully shadowed receiver loses. `1.0`
/// keeps the historical hard shadow; lower values soften every CSM consumer
/// without introducing a second light or shadow map.
pub const DEFAULT_SHADOW_STRENGTH: f32 = 1.0;
/// Distance from the slice centre to the light eye, on top of its radius.
const LIGHT_EYE_MARGIN: f32 = 1.0;

/// Caster order inside every layer of the shared PBR/terrain/vegetation CSM.
///
/// A custom-frame scene with a matching terrain frame draws all three caster
/// families into one map: closed PBR meshes first, then terrain chunks, then
/// alpha-tested vegetation cards. The order is fixed so the pass encoding and
/// its unit tests cannot drift apart; the depth test itself is order
/// independent, so this is a determinism guarantee, not a visual one.
pub const SHARED_CASTER_ORDER: [&str; 3] = ["pbr", "terrain", "vegetation"];

/// Number of caster families tracked by the shared-CSM statistics. The first
/// three mirror [`SHARED_CASTER_ORDER`]; skinned draws follow them in the pass.
pub const SHARED_CASTER_FAMILY_COUNT: usize = 4;

/// Caster family in shared-CSM draw order.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SharedCasterFamily {
    /// Closed PBR cube/sphere meshes.
    Pbr,
    /// Terrain chunks selected by the terrain LOD path.
    Terrain,
    /// Alpha-tested vegetation cards.
    Vegetation,
    /// GPU-skinned draws appended after the three base families.
    Skinned,
}

impl SharedCasterFamily {
    /// All families in draw order.
    pub const ALL: [Self; SHARED_CASTER_FAMILY_COUNT] =
        [Self::Pbr, Self::Terrain, Self::Vegetation, Self::Skinned];

    /// Stable index used by [`CascadeCasterStats::counts`].
    pub fn index(self) -> usize {
        match self {
            Self::Pbr => 0,
            Self::Terrain => 1,
            Self::Vegetation => 2,
            Self::Skinned => 3,
        }
    }

    /// Stable diagnostic label.
    pub fn label(self) -> &'static str {
        match self {
            Self::Pbr => "pbr",
            Self::Terrain => "terrain",
            Self::Vegetation => "vegetation",
            Self::Skinned => "skinned",
        }
    }
}

/// Input/visible/culled counts for one caster family in one cascade.
///
/// `visible + culled == input` always holds. `input` is the number of casters
/// that would be encoded without culling, so totals across cascades count the
/// same caster once per cascade it was tested against.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct ShadowCasterCounts {
    /// Casters tested against the cascade.
    pub input: usize,
    /// Casters kept for the cascade draw.
    pub visible: usize,
    /// Casters rejected as clearly outside the cascade.
    pub culled: usize,
}

impl ShadowCasterCounts {
    /// Counts for a family that is always encoded into every cascade.
    pub fn unculled(count: usize) -> Self {
        Self {
            input: count,
            visible: count,
            culled: 0,
        }
    }

    /// Sum another count set into this one.
    pub fn add(&mut self, other: Self) {
        self.input = self.input.saturating_add(other.input);
        self.visible = self.visible.saturating_add(other.visible);
        self.culled = self.culled.saturating_add(other.culled);
    }
}

/// Per-cascade caster counters in [`SharedCasterFamily::ALL`] order.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct CascadeCasterStats {
    pub pbr: ShadowCasterCounts,
    pub terrain: ShadowCasterCounts,
    pub vegetation: ShadowCasterCounts,
    pub skinned: ShadowCasterCounts,
}

impl CascadeCasterStats {
    /// Counts for one family.
    pub fn counts(&self, family: SharedCasterFamily) -> ShadowCasterCounts {
        match family {
            SharedCasterFamily::Pbr => self.pbr,
            SharedCasterFamily::Terrain => self.terrain,
            SharedCasterFamily::Vegetation => self.vegetation,
            SharedCasterFamily::Skinned => self.skinned,
        }
    }

    /// Sum every family of this cascade.
    pub fn total(&self) -> ShadowCasterCounts {
        let mut total = ShadowCasterCounts::default();
        for family in SharedCasterFamily::ALL {
            total.add(self.counts(family));
        }
        total
    }

    /// Add every family of `other` into this cascade.
    pub fn add(&mut self, other: Self) {
        self.pbr.add(other.pbr);
        self.terrain.add(other.terrain);
        self.vegetation.add(other.vegetation);
        self.skinned.add(other.skinned);
    }
}

/// Deterministic shared-CSM caster counters for the last prepared frame.
///
/// Only the first [`Self::active_cascades`] entries of [`Self::cascades`] are
/// meaningful; the rest are zero. [`Self::totals`] sums the active cascades, so
/// a family encoded into every cascade reports `input = cascades * casters`.
/// The renderer returns a zeroed value when no shared CSM is active.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct SharedShadowCullingStats {
    /// Active cascades in the shared map for the frame.
    pub active_cascades: u32,
    /// Per-cascade counters indexed by cascade.
    pub cascades: [CascadeCasterStats; CASCADE_COUNT],
    /// Sum of the active cascade entries.
    pub totals: CascadeCasterStats,
}

impl SharedShadowCullingStats {
    /// `true` when at least one shared cascade was prepared.
    pub fn is_active(&self) -> bool {
        self.active_cascades > 0
    }

    /// Counters for an active cascade, or `None` for an unused slot.
    pub fn cascade(&self, cascade: usize) -> Option<&CascadeCasterStats> {
        if cascade < self.active_cascades as usize {
            self.cascades.get(cascade)
        } else {
            None
        }
    }

    /// Sum of every family across the active cascades.
    pub fn total_counts(&self) -> ShadowCasterCounts {
        self.totals.total()
    }
}

/// Casters kept for one cascade, in input order, plus their counters.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct CasterSelection {
    /// Indices of casters to encode, ascending.
    pub indices: Vec<usize>,
    /// Input/visible/culled counts for this selection.
    pub counts: ShadowCasterCounts,
}

/// Cull a list of conservative bounds against one cascade light frustum.
///
/// Order is preserved. Only bounds fully outside a plane are rejected;
/// intersecting bounds stay visible. Non-finite bounds cannot prove the caster
/// is outside and are kept, so a bad model matrix never removes a shadow.
pub fn cull_casters_in_cascade(frustum: &Frustum, bounds: &[InstanceBounds]) -> CasterSelection {
    cull_casters_by(frustum, bounds.len(), |index| bounds[index])
}

/// Cull `count` casters whose bounds come from `bounds` against one cascade.
///
/// Same rule and ordering as [`cull_casters_in_cascade`], but avoids building a
/// temporary bounds slice when the caller already stores bounds next to packed
/// GPU instances.
pub fn cull_casters_by<F>(frustum: &Frustum, count: usize, bounds: F) -> CasterSelection
where
    F: Fn(usize) -> InstanceBounds,
{
    let mut selection = CasterSelection {
        indices: Vec::with_capacity(count),
        counts: ShadowCasterCounts {
            input: count,
            ..ShadowCasterCounts::default()
        },
    };
    for index in 0..count {
        let bound = bounds(index);
        if !bound.is_finite() || bound.classify(frustum).is_visible() {
            selection.indices.push(index);
        }
    }
    selection.counts.visible = selection.indices.len();
    selection.counts.culled = count.saturating_sub(selection.counts.visible);
    selection
}

/// CPU-side CSM configuration. Values are sanitized in
/// [`CsmSettings::sanitized`] before they reach GPU resources.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct CsmSettings {
    /// Active cascades, clamped to `1..=4`. Disable shadows on the frame
    /// ([`crate::pbr::PbrFrame::without_shadows`]) instead of requesting zero
    /// cascades.
    pub cascade_count: u32,
    /// Edge length of every shadow-map layer, clamped to `16..=8192`.
    pub resolution: u32,
    /// Practical split weight in `0..=1`.
    pub lambda: f32,
    /// Constant receiver bias in normalized light depth, `0..=1`.
    pub depth_bias: f32,
    /// How much direct light a fully shadowed receiver loses, `0..=1`.
    /// `1.0` is a full shadow; `0.0` would sample the map but keep the
    /// unshadowed arithmetic. Applies to both the simplified and PBR terrain
    /// branches and to vegetation; ambient is never attenuated.
    pub shadow_strength: f32,
}

impl Default for CsmSettings {
    fn default() -> Self {
        Self {
            cascade_count: CASCADE_COUNT as u32,
            resolution: DEFAULT_SHADOW_RESOLUTION,
            lambda: DEFAULT_SPLIT_LAMBDA,
            depth_bias: DEFAULT_DEPTH_BIAS,
            shadow_strength: DEFAULT_SHADOW_STRENGTH,
        }
    }
}

impl CsmSettings {
    /// Clamp every field into the range the GPU resources and shader support.
    /// Reused by other shadow consumers (terrain) so they allocate exactly the
    /// map the [`CsmFrame`] math uses.
    pub fn sanitized(self) -> Self {
        let cascade_count = self.cascade_count.clamp(1, CASCADE_COUNT as u32);
        let resolution = self.resolution.clamp(16, 8192);
        let lambda = if self.lambda.is_finite() {
            self.lambda.clamp(0.0, 1.0)
        } else {
            DEFAULT_SPLIT_LAMBDA
        };
        let depth_bias = if self.depth_bias.is_finite() {
            self.depth_bias.clamp(0.0, 1.0)
        } else {
            DEFAULT_DEPTH_BIAS
        };
        let shadow_strength = if self.shadow_strength.is_finite() {
            self.shadow_strength.clamp(0.0, 1.0)
        } else {
            DEFAULT_SHADOW_STRENGTH
        };
        Self {
            cascade_count,
            resolution,
            lambda,
            depth_bias,
            shadow_strength,
        }
    }
}

/// Per-frame cascade data shared by the shadow pass and the PBR uniform.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct CsmFrame {
    /// Light view-projection for each active cascade. Unused slots are
    /// identity.
    pub light_view_proj: [Mat4; CASCADE_COUNT],
    /// Far view-space distance of each cascade. Unused slots repeat `far`.
    pub splits: [f32; CASCADE_COUNT],
    /// One shadow texel in UV units (`1 / resolution`).
    pub texel_uv: f32,
    /// Receiver-space compare bias in normalized light depth.
    pub depth_bias: f32,
    /// Fraction of direct light lost at full shadow visibility, `0..=1`.
    pub shadow_strength: f32,
    /// Number of active cascades; `0` means "sampling disabled".
    pub cascade_count: u32,
}

impl Default for CsmFrame {
    fn default() -> Self {
        Self {
            light_view_proj: [Mat4::IDENTITY; CASCADE_COUNT],
            splits: [0.0; CASCADE_COUNT],
            texel_uv: 1.0 / DEFAULT_SHADOW_RESOLUTION as f32,
            depth_bias: DEFAULT_DEPTH_BIAS,
            shadow_strength: DEFAULT_SHADOW_STRENGTH,
            cascade_count: 0,
        }
    }
}

/// Per-frame camera and light inputs for a CSM cascade fit.
///
/// Bundling the six values keeps [`ShadowRenderer::prepare`] readable and
/// avoids a long positional argument list. The values are exactly the inputs
/// [`CsmFrame::compute`] consumes.
#[derive(Clone, Copy, Debug)]
pub(crate) struct CsmCamera {
    pub eye: Vec3,
    pub forward: Vec3,
    pub light_direction: Vec3,
    pub aspect: f32,
    pub near: f32,
    pub far: f32,
}

impl CsmFrame {
    /// Compute splits and light matrices for the current camera and light.
    ///
    /// `forward` is the camera look direction, `near`/`far` are positive view
    /// distances, and `aspect` is width/height. Invalid inputs fall back to a
    /// disabled frame instead of producing NaN matrices.
    pub fn compute(
        eye: Vec3,
        forward: Vec3,
        light_direction: Vec3,
        aspect: f32,
        near: f32,
        far: f32,
        settings: CsmSettings,
    ) -> Self {
        let settings = settings.sanitized();
        let resolution = settings.resolution as f32;
        let aspect = if aspect.is_finite() && aspect > 0.0 {
            aspect.max(0.1)
        } else {
            16.0 / 9.0
        };
        let valid = eye.is_finite()
            && forward.is_finite()
            && forward.length_squared() > 1e-12
            && light_direction.is_finite()
            && light_direction.length_squared() > 1e-12
            && near.is_finite()
            && far.is_finite()
            && near > 0.0
            && far > near;
        if !valid {
            return Self {
                texel_uv: 1.0 / resolution,
                depth_bias: settings.depth_bias,
                shadow_strength: settings.shadow_strength,
                cascade_count: 0,
                ..Self::default()
            };
        }

        let forward = forward.normalize();
        let light_direction = light_direction.normalize();
        let splits = practical_splits(settings.cascade_count as usize, settings.lambda, near, far);
        // The light's up vector is fixed by the light direction alone; a light
        // parallel to world Y uses Z to avoid a degenerate look-at.
        let up = if light_direction.dot(Vec3::Y).abs() > 0.99 {
            Vec3::Z
        } else {
            Vec3::Y
        };

        let mut light_view_proj = [Mat4::IDENTITY; CASCADE_COUNT];
        for (index, matrix) in light_view_proj
            .iter_mut()
            .enumerate()
            .take(settings.cascade_count as usize)
        {
            let slice_near = if index == 0 { near } else { splits[index - 1] };
            let slice_far = splits[index];
            let radius = cascade_radius(slice_near, slice_far, aspect);
            let extent = if resolution > 1.0 {
                radius / (1.0 - 1.0 / resolution)
            } else {
                radius
            };
            let texel_world = (2.0 * extent / resolution).max(1e-6);
            let center = eye + forward * (0.5 * (slice_near + slice_far));
            let light_eye = center + light_direction * (radius + LIGHT_EYE_MARGIN);

            // Rotation-only light basis; the translation is replaced by a
            // texel-snapped projection of the light eye.
            let rotation = Mat3::from_mat4(look_at_mat4(light_eye, center, up));
            let eye_ls = rotation * light_eye;
            let snapped_x = (eye_ls.x / texel_world).round() * texel_world;
            let snapped_y = (eye_ls.y / texel_world).round() * texel_world;
            let view = Mat4::from_translation(Vec3::new(-snapped_x, -snapped_y, -eye_ls.z))
                * Mat4::from_mat3(rotation);
            let depth_far = 2.0 * (radius + LIGHT_EYE_MARGIN) + 1.0;
            let projection =
                directx::orthographic(-extent, extent, -extent, extent, 0.01, depth_far);
            *matrix = projection * view;
        }

        Self {
            light_view_proj,
            splits,
            texel_uv: 1.0 / resolution,
            depth_bias: settings.depth_bias,
            shadow_strength: settings.shadow_strength,
            cascade_count: settings.cascade_count,
        }
    }

    /// True when the frame carries at least one usable cascade.
    pub fn is_enabled(&self) -> bool {
        self.cascade_count > 0
    }

    /// Light-frustum culling volume for one active cascade.
    ///
    /// Returns `None` for an unused slot. The matrix is the same one uploaded
    /// to the shadow pass, so culling and rasterization share a frustum.
    pub fn cascade_frustum(&self, cascade: usize) -> Option<Frustum> {
        if cascade >= self.cascade_count as usize {
            return None;
        }
        Some(Frustum::from_view_proj(*self.light_view_proj.get(cascade)?))
    }
}

/// Practical split scheme: `lambda = 0` is uniform, `lambda = 1` is
/// logarithmic. Returns `CASCADE_COUNT` entries; only the first `count` are
/// meaningful, the rest repeat `far` so the array stays monotonic.
pub fn practical_splits(count: usize, lambda: f32, near: f32, far: f32) -> [f32; CASCADE_COUNT] {
    let mut splits = [far; CASCADE_COUNT];
    if !(near.is_finite() && far.is_finite() && near > 0.0 && far > near) {
        return [0.0; CASCADE_COUNT];
    }
    let count = count.clamp(1, CASCADE_COUNT);
    let lambda = if lambda.is_finite() {
        lambda.clamp(0.0, 1.0)
    } else {
        DEFAULT_SPLIT_LAMBDA
    };
    let ratio = far / near;
    for (index, split) in splits.iter_mut().take(count).enumerate() {
        let p = (index + 1) as f32 / count as f32;
        let logarithmic = near * ratio.powf(p);
        let uniform = near + (far - near) * p;
        *split = logarithmic * lambda + uniform * (1.0 - lambda);
    }
    // Guard against a rounding drift at the last split; the shader uses the
    // final value as the boundary of the last cascade.
    splits[count - 1] = far;
    // Unused entries mirror the final split to keep the array non-decreasing.
    splits[count..].fill(far);
    splits
}

/// Radius of the bounding sphere around a camera frustum slice.
fn cascade_radius(near: f32, far: f32, aspect: f32) -> f32 {
    let tan_half_v = (CAMERA_FOV_Y * 0.5).tan();
    let tan_half_h = tan_half_v * aspect;
    let half_depth = 0.5 * (far - near);
    let far_corner_sq = far * far * (tan_half_v * tan_half_v + tan_half_h * tan_half_h);
    (half_depth * half_depth + far_corner_sq).sqrt()
}

/// One uniform per cascade: a depth-only pass binds the matrix it draws with.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, Pod, Zeroable)]
struct ShadowUniform {
    view_proj: [[f32; 4]; 4],
}

/// GPU CSM resources: the layered depth map, comparison sampler, depth-only
/// pipeline and one small uniform/bind group per cascade.
pub(crate) struct ShadowRenderer {
    settings: CsmSettings,
    _texture: wgpu::Texture,
    view: wgpu::TextureView,
    layer_views: Vec<wgpu::TextureView>,
    sampler: wgpu::Sampler,
    pass_layout: wgpu::BindGroupLayout,
    pipeline: wgpu::RenderPipeline,
    uniforms: Vec<wgpu::Buffer>,
    cascade_bind_groups: Vec<wgpu::BindGroup>,
    /// Full map allocations. The map is created with the renderer, so this is
    /// always `1`; it exists so diagnostics can distinguish the single shared
    /// map from the lazily allocated terrain self-shadow map.
    allocations: u64,
}

impl ShadowRenderer {
    pub(crate) fn new(device: &wgpu::Device, settings: CsmSettings) -> Self {
        let settings = settings.sanitized();
        let layers = settings.cascade_count;
        let texture = device.create_texture(&wgpu::TextureDescriptor {
            label: Some("oncraft-shadow-map"),
            size: wgpu::Extent3d {
                width: settings.resolution,
                height: settings.resolution,
                depth_or_array_layers: layers,
            },
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format: DEPTH_FORMAT,
            usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::TEXTURE_BINDING,
            view_formats: &[],
        });
        let view = texture.create_view(&wgpu::TextureViewDescriptor {
            label: Some("oncraft-shadow-map-view"),
            dimension: Some(wgpu::TextureViewDimension::D2Array),
            ..Default::default()
        });
        let layer_views = (0..layers)
            .map(|layer| {
                texture.create_view(&wgpu::TextureViewDescriptor {
                    label: Some("oncraft-shadow-layer"),
                    dimension: Some(wgpu::TextureViewDimension::D2),
                    base_array_layer: layer,
                    array_layer_count: Some(1),
                    ..Default::default()
                })
            })
            .collect();
        let sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("oncraft-shadow-sampler"),
            address_mode_u: wgpu::AddressMode::ClampToEdge,
            address_mode_v: wgpu::AddressMode::ClampToEdge,
            address_mode_w: wgpu::AddressMode::ClampToEdge,
            mag_filter: wgpu::FilterMode::Nearest,
            min_filter: wgpu::FilterMode::Nearest,
            mipmap_filter: wgpu::MipmapFilterMode::Nearest,
            compare: Some(wgpu::CompareFunction::LessEqual),
            ..Default::default()
        });
        let pass_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-shadow-pass-bgl"),
            entries: &[wgpu::BindGroupLayoutEntry {
                binding: 0,
                visibility: wgpu::ShaderStages::VERTEX,
                ty: wgpu::BindingType::Buffer {
                    ty: wgpu::BufferBindingType::Uniform,
                    has_dynamic_offset: false,
                    min_binding_size: None,
                },
                count: None,
            }],
        });
        let pipeline = create_shadow_pipeline(device, &pass_layout);
        let mut uniforms = Vec::with_capacity(layers as usize);
        let mut cascade_bind_groups = Vec::with_capacity(layers as usize);
        for _ in 0..layers {
            let uniform = device.create_buffer(&wgpu::BufferDescriptor {
                label: Some("oncraft-shadow-cascade-uniform"),
                size: std::mem::size_of::<ShadowUniform>() as u64,
                usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
                mapped_at_creation: false,
            });
            let bind_group = device.create_bind_group(&wgpu::BindGroupDescriptor {
                label: Some("oncraft-shadow-cascade-bg"),
                layout: &pass_layout,
                entries: &[wgpu::BindGroupEntry {
                    binding: 0,
                    resource: uniform.as_entire_binding(),
                }],
            });
            uniforms.push(uniform);
            cascade_bind_groups.push(bind_group);
        }

        Self {
            settings,
            _texture: texture,
            view,
            layer_views,
            sampler,
            pass_layout,
            pipeline,
            uniforms,
            cascade_bind_groups,
            allocations: 1,
        }
    }

    pub(crate) fn settings(&self) -> CsmSettings {
        self.settings
    }

    /// Number of full shadow maps created by this renderer. The PBR map is
    /// allocated eagerly, so a shared-map scene reports exactly `1`.
    pub(crate) fn allocations(&self) -> u64 {
        self.allocations
    }

    /// Per-cascade light-matrix bind group layout. Terrain and vegetation
    /// shadow pipelines reuse it verbatim when they draw into this map, so the
    /// bind groups stay compatible without a second map or pipeline family.
    pub(crate) fn pass_bind_group_layout(&self) -> &wgpu::BindGroupLayout {
        &self.pass_layout
    }

    pub(crate) fn view(&self) -> &wgpu::TextureView {
        &self.view
    }

    pub(crate) fn sampler(&self) -> &wgpu::Sampler {
        &self.sampler
    }

    pub(crate) fn pipeline(&self) -> &wgpu::RenderPipeline {
        &self.pipeline
    }

    pub(crate) fn cascade_bind_group(&self, cascade: usize) -> Option<&wgpu::BindGroup> {
        self.cascade_bind_groups.get(cascade)
    }

    /// Open one cleared depth-only pass per active cascade and let the caller
    /// draw all caster families into the same layer.
    ///
    /// This is the single encoding point for both shadow modes. The default
    /// path draws only PBR meshes; a shared custom-frame scene calls the same
    /// method and draws PBR, terrain and vegetation in `SHARED_CASTER_ORDER`
    /// inside the pass, so one map, one sampler and one set of cascade
    /// matrices serve every receiver.
    pub(crate) fn encode_caster_passes<F>(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        cascade_count: u32,
        label: &str,
        mut encode: F,
    ) where
        F: FnMut(&mut wgpu::RenderPass<'_>, usize),
    {
        if cascade_count == 0 {
            return;
        }
        for cascade in 0..(cascade_count as usize).min(CASCADE_COUNT) {
            let (Some(layer_view), Some(bind_group)) = (
                self.layer_views.get(cascade),
                self.cascade_bind_groups.get(cascade),
            ) else {
                continue;
            };
            let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                label: Some(label),
                color_attachments: &[],
                depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                    view: layer_view,
                    depth_ops: Some(wgpu::Operations {
                        load: wgpu::LoadOp::Clear(1.0),
                        store: wgpu::StoreOp::Store,
                    }),
                    stencil_ops: None,
                }),
                ..Default::default()
            });
            pass.set_bind_group(0, bind_group, &[]);
            encode(&mut pass, cascade);
        }
    }

    /// Recompute cascades for the camera and upload one matrix per cascade.
    /// Called once per frame before the command encoder is opened.
    pub(crate) fn prepare(&mut self, queue: &wgpu::Queue, camera: CsmCamera) -> CsmFrame {
        let frame = CsmFrame::compute(
            camera.eye,
            camera.forward,
            camera.light_direction,
            camera.aspect,
            camera.near,
            camera.far,
            self.settings,
        );
        for (cascade, buffer) in self.uniforms.iter().enumerate() {
            let uniform = ShadowUniform {
                view_proj: frame.light_view_proj[cascade].to_cols_array_2d(),
            };
            queue.write_buffer(buffer, 0, bytemuck::bytes_of(&uniform));
        }
        frame
    }
}

fn create_shadow_pipeline(
    device: &wgpu::Device,
    pass_layout: &wgpu::BindGroupLayout,
) -> wgpu::RenderPipeline {
    let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
        label: Some("oncraft-shadow-shader"),
        source: wgpu::ShaderSource::Wgsl(include_str!("shaders/shadow.wgsl").into()),
    });
    let layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
        label: Some("oncraft-shadow-layout"),
        bind_group_layouts: &[Some(pass_layout)],
        immediate_size: 0,
    });
    device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some("oncraft-shadow-pipeline"),
        layout: Some(&layout),
        vertex: wgpu::VertexState {
            module: &shader,
            entry_point: Some("vs_main"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            buffers: &[Some(pbr_vertex_layout()), Some(pbr_instance_layout())],
        },
        primitive: wgpu::PrimitiveState {
            topology: wgpu::PrimitiveTopology::TriangleList,
            strip_index_format: None,
            front_face: wgpu::FrontFace::Ccw,
            // Closed meshes: store back faces so a lit front face never
            // compares against its own depth.
            cull_mode: Some(wgpu::Face::Front),
            ..Default::default()
        },
        depth_stencil: Some(wgpu::DepthStencilState {
            format: DEPTH_FORMAT,
            depth_write_enabled: Some(true),
            depth_compare: Some(wgpu::CompareFunction::LessEqual),
            stencil: wgpu::StencilState::default(),
            bias: wgpu::DepthBiasState {
                constant: 2,
                slope_scale: 2.0,
                clamp: 0.0,
            },
        }),
        multisample: wgpu::MultisampleState::default(),
        // Depth-only: no fragment stage and no color targets.
        fragment: None,
        multiview_mask: None,
        cache: None,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::culling::{FrustumClassification, FRUSTUM_PLANE_COUNT};
    use oncraft_client_core::{CameraFrame, CAMERA_FAR, CAMERA_FOV_Y, CAMERA_NEAR};

    fn camera() -> (Vec3, Vec3, f32) {
        let eye = Vec3::new(0.0, 21.0, 30.0);
        let target = Vec3::ZERO;
        (eye, (target - eye).normalize(), 4.0 / 3.0)
    }

    fn light() -> Vec3 {
        Vec3::new(0.45, 1.0, 0.3).normalize()
    }

    fn slice_corners(eye: Vec3, forward: Vec3, aspect: f32, near: f32, far: f32) -> Vec<Vec3> {
        let right = forward.cross(Vec3::Y).normalize();
        let up = right.cross(forward).normalize();
        let tan_half_v = (CAMERA_FOV_Y * 0.5).tan();
        let tan_half_h = tan_half_v * aspect;
        let mut corners = Vec::with_capacity(8);
        for depth in [near, far] {
            for sx in [-1.0_f32, 1.0] {
                for sy in [-1.0_f32, 1.0] {
                    corners.push(
                        eye + forward * depth
                            + right * (depth * tan_half_h * sx)
                            + up * (depth * tan_half_v * sy),
                    );
                }
            }
        }
        corners
    }

    fn project(matrix: Mat4, point: Vec3) -> Vec3 {
        let clip = matrix * point.extend(1.0);
        clip.truncate() / clip.w
    }

    #[test]
    fn practical_splits_are_monotonic_and_within_near_far() {
        let near = 0.1;
        let far = 2000.0;
        for count in 1..=CASCADE_COUNT {
            for lambda in [0.0, 0.25, 0.6, 1.0] {
                let splits = practical_splits(count, lambda, near, far);
                assert!(splits[0] > near, "first split must be beyond near");
                assert_eq!(far, splits[count - 1]);
                for pair in splits[..count].windows(2) {
                    assert!(
                        pair[1] >= pair[0],
                        "splits must not decrease: {splits:?} ({count}, {lambda})"
                    );
                }
                for split in &splits[..count] {
                    assert!(
                        *split >= near && *split <= far,
                        "split {split} outside {near}..{far}"
                    );
                }
                for split in &splits[count..] {
                    assert_eq!(far, *split, "unused splits repeat far");
                }
            }
        }
    }

    #[test]
    fn light_matrices_are_finite_and_cover_each_slice() {
        let (eye, forward, aspect) = camera();
        let settings = CsmSettings::default();
        let frame = CsmFrame::compute(
            eye,
            forward,
            light(),
            aspect,
            CAMERA_NEAR,
            CAMERA_FAR,
            settings,
        );
        assert_eq!(CASCADE_COUNT as u32, frame.cascade_count);
        assert!(frame.is_enabled());

        for (index, matrix) in frame.light_view_proj.iter().enumerate() {
            assert!(matrix.is_finite(), "cascade {index} matrix must be finite");
            let slice_near = if index == 0 {
                CAMERA_NEAR
            } else {
                frame.splits[index - 1]
            };
            let slice_far = frame.splits[index];
            for corner in slice_corners(eye, forward, aspect, slice_near, slice_far) {
                let ndc = project(*matrix, corner);
                assert!(
                    ndc.x >= -1.001 && ndc.x <= 1.001,
                    "cascade {index} x={} outside clip",
                    ndc.x
                );
                assert!(
                    ndc.y >= -1.001 && ndc.y <= 1.001,
                    "cascade {index} y={} outside clip",
                    ndc.y
                );
                assert!(
                    ndc.z >= -0.001 && ndc.z <= 1.001,
                    "cascade {index} z={} outside depth range",
                    ndc.z
                );
            }
        }
    }

    #[test]
    fn texel_snapping_keeps_a_static_camera_stable() {
        let (eye, forward, aspect) = camera();
        let settings = CsmSettings::default();
        let first = CsmFrame::compute(
            eye,
            forward,
            light(),
            aspect,
            CAMERA_NEAR,
            CAMERA_FAR,
            settings,
        );
        let second = CsmFrame::compute(
            eye,
            forward,
            light(),
            aspect,
            CAMERA_NEAR,
            CAMERA_FAR,
            settings,
        );
        assert_eq!(first, second, "identical input must be deterministic");

        // A sub-texel camera move must not shift the projection of a fixed
        // world point: the light eye snaps to the same texel.
        let moved_eye = eye + Vec3::new(1e-3, 0.0, 0.0);
        let moved = CsmFrame::compute(
            moved_eye,
            forward,
            light(),
            aspect,
            CAMERA_NEAR,
            CAMERA_FAR,
            settings,
        );
        let center = eye + forward * 0.5 * (CAMERA_NEAR + first.splits[0]);
        for cascade in 0..CASCADE_COUNT {
            let before = project(first.light_view_proj[cascade], center);
            let after = project(moved.light_view_proj[cascade], center);
            assert!(
                (before.x - after.x).abs() < 1e-4 && (before.y - after.y).abs() < 1e-4,
                "sub-texel move changed cascade {cascade} uv: {before} vs {after}"
            );
        }
    }

    #[test]
    fn invalid_input_disables_sampling_instead_of_producing_nan() {
        let frame = CsmFrame::compute(
            Vec3::NAN,
            Vec3::NEG_Z,
            light(),
            1.0,
            CAMERA_NEAR,
            CAMERA_FAR,
            CsmSettings::default(),
        );
        assert!(!frame.is_enabled());
        assert!(frame
            .light_view_proj
            .iter()
            .all(|matrix| matrix.is_finite()));
    }

    #[test]
    fn shared_caster_order_is_pbr_then_terrain_then_vegetation() {
        assert_eq!(["pbr", "terrain", "vegetation"], SHARED_CASTER_ORDER);
    }

    #[test]
    fn one_csm_frame_is_derived_from_a_shared_camera_frame() {
        // A custom-frame scene must not recompute the cascades from a second
        // camera: the render eye is the origin and the lens comes from the
        // `CameraFrame`. This mirrors how the renderer prepares the shared map.
        let eye = Vec3::new(15_616.0, 420.0, 512.0);
        let camera = CameraFrame::from_look_at(
            eye,
            eye + Vec3::new(-10.0, -4.0, 0.0),
            CAMERA_FOV_Y,
            0.5,
            50_000.0,
            800.0,
            600.0,
        )
        .expect("valid camera frame");
        assert_eq!(Vec3::ZERO, camera.render_eye());

        let shared = CsmFrame::compute(
            camera.render_eye(),
            camera.forward,
            light(),
            camera.aspect,
            camera.near,
            camera.far,
            CsmSettings::default(),
        );
        let repeated = CsmFrame::compute(
            camera.render_eye(),
            camera.forward,
            light(),
            camera.aspect,
            camera.near,
            camera.far,
            CsmSettings::default(),
        );
        assert_eq!(shared, repeated, "one frame must be deterministic");
        assert_eq!(CASCADE_COUNT as u32, shared.cascade_count);
        assert_eq!(camera.far, shared.splits[CASCADE_COUNT - 1]);
        assert!(shared
            .light_view_proj
            .iter()
            .all(|matrix| matrix.is_finite()));
    }

    #[test]
    fn default_settings_match_the_documented_csm_baseline() {
        let settings = CsmSettings::default();
        assert_eq!(4, settings.cascade_count);
        assert_eq!(2048, settings.resolution);
        assert_eq!(0.6, settings.lambda);
        assert_eq!(0.0015, settings.depth_bias);
        assert_eq!(DEFAULT_SHADOW_STRENGTH, settings.shadow_strength);
    }

    #[test]
    fn cascade_frustums_are_extracted_from_the_uploaded_light_matrices() {
        let (eye, forward, aspect) = camera();
        let frame = CsmFrame::compute(
            eye,
            forward,
            light(),
            aspect,
            CAMERA_NEAR,
            CAMERA_FAR,
            CsmSettings::default(),
        );
        assert_eq!(CASCADE_COUNT as u32, frame.cascade_count);
        for cascade in 0..CASCADE_COUNT {
            let frustum = frame
                .cascade_frustum(cascade)
                .expect("active cascade has a frustum");
            assert!(
                frustum.is_usable(),
                "cascade {cascade} light matrix must yield six usable planes"
            );
            assert_eq!(FRUSTUM_PLANE_COUNT, frustum.planes().len());
            for plane in frustum.planes() {
                let length =
                    (plane[0] * plane[0] + plane[1] * plane[1] + plane[2] * plane[2]).sqrt();
                assert!((length - 1.0).abs() < 1e-4);
            }
        }
        assert!(frame.cascade_frustum(CASCADE_COUNT).is_none());
        assert!(!CsmFrame::default().is_enabled());
        assert!(CsmFrame::default().cascade_frustum(0).is_none());
    }

    #[test]
    fn cascade_frustum_contains_its_slice_centre_and_rejects_a_distant_point() {
        let (eye, forward, aspect) = camera();
        let frame = CsmFrame::compute(
            eye,
            forward,
            light(),
            aspect,
            CAMERA_NEAR,
            CAMERA_FAR,
            CsmSettings::default(),
        );
        let slice_far = frame.splits[0];
        let center = eye + forward * (0.5 * (CAMERA_NEAR + slice_far));
        let radius = cascade_radius(CAMERA_NEAR, slice_far, aspect);
        let frustum = frame.cascade_frustum(0).expect("cascade 0");
        assert_eq!(
            FrustumClassification::Inside,
            frustum.classify_sphere(center, 0.5),
            "the cascade bounding-sphere centre must be inside its own light box"
        );
        assert_eq!(
            FrustumClassification::Outside,
            frustum.classify_sphere(center + Vec3::X * (radius * 4.0 + 1_000.0), 1.0),
            "a caster far to the side of the light box must be rejected"
        );
    }

    #[test]
    fn caster_culling_covers_inside_intersecting_outside_and_empty() {
        let frustum = Frustum::from_view_proj(Mat4::IDENTITY);
        let bounds = [
            InstanceBounds::sphere(Vec3::new(0.0, 0.0, 0.5), 0.1),
            InstanceBounds::sphere(Vec3::new(1.1, 0.0, 0.5), 0.2),
            InstanceBounds::sphere(Vec3::new(5.0, 0.0, 0.5), 0.1),
        ];
        let selection = cull_casters_in_cascade(&frustum, &bounds);
        assert_eq!(vec![0, 1], selection.indices);
        assert_eq!(
            ShadowCasterCounts {
                input: 3,
                visible: 2,
                culled: 1,
            },
            selection.counts
        );
        assert_eq!(
            CasterSelection::default(),
            cull_casters_in_cascade(&frustum, &[])
        );
    }

    #[test]
    fn invalid_caster_bounds_are_kept_because_they_cannot_prove_outside() {
        let frustum = Frustum::from_view_proj(Mat4::IDENTITY);
        let bounds = [
            InstanceBounds::aabb(Vec3::NAN, Vec3::ONE),
            InstanceBounds::sphere(Vec3::ZERO, f32::INFINITY),
        ];
        let selection = cull_casters_in_cascade(&frustum, &bounds);
        assert_eq!(vec![0, 1], selection.indices);
        assert_eq!(2, selection.counts.visible);
        assert_eq!(0, selection.counts.culled);
    }

    #[test]
    fn unusable_frustum_keeps_every_caster_in_input_order() {
        let frustum = Frustum::from_view_proj(Mat4::ZERO);
        assert!(!frustum.is_usable());
        let bounds: Vec<InstanceBounds> = (0..8)
            .map(|index| InstanceBounds::sphere(Vec3::splat(index as f32 * 100.0), 1.0))
            .collect();
        let selection = cull_casters_in_cascade(&frustum, &bounds);
        assert_eq!((0..8).collect::<Vec<_>>(), selection.indices);
        assert_eq!(0, selection.counts.culled);
    }

    #[test]
    fn caster_culling_is_deterministic_and_preserves_order() {
        let frustum = Frustum::from_view_proj(Mat4::IDENTITY);
        // Alternating outside/inside bounds: the kept list must keep the input
        // order rather than grouping or sorting.
        let bounds: Vec<InstanceBounds> = (0..10)
            .map(|index| {
                let x = if index % 2 == 0 { 0.0 } else { 5.0 };
                InstanceBounds::sphere(Vec3::new(x, 0.0, 0.5), 0.05)
            })
            .collect();
        let first = cull_casters_in_cascade(&frustum, &bounds);
        let second = cull_casters_in_cascade(&frustum, &bounds);
        assert_eq!(first, second);
        assert_eq!(vec![0, 2, 4, 6, 8], first.indices);
        assert_eq!(5, first.counts.visible);
        assert_eq!(5, first.counts.culled);
        assert_eq!(
            first.counts.input,
            first.counts.visible + first.counts.culled
        );
    }

    #[test]
    fn stats_total_family_counts_and_family_order() {
        let mut stats = SharedShadowCullingStats::default();
        assert!(!stats.is_active());
        assert_eq!(0, stats.active_cascades);
        stats.active_cascades = 2;
        let mut cascade = CascadeCasterStats::default();
        for (index, family) in SharedCasterFamily::ALL.iter().enumerate() {
            let counts = ShadowCasterCounts {
                input: index + 1,
                visible: index,
                culled: 1,
            };
            match family {
                SharedCasterFamily::Pbr => cascade.pbr = counts,
                SharedCasterFamily::Terrain => cascade.terrain = counts,
                SharedCasterFamily::Vegetation => cascade.vegetation = counts,
                SharedCasterFamily::Skinned => cascade.skinned = counts,
            }
            assert_eq!(index, family.index());
        }
        for slot in stats.cascades.iter_mut().take(2) {
            *slot = cascade;
            stats.totals.add(cascade);
        }
        assert!(stats.is_active());
        assert_eq!(Some(&cascade), stats.cascade(0));
        assert!(stats.cascade(2).is_none());
        assert_eq!(2, stats.totals.pbr.input);
        assert_eq!(4, stats.totals.vegetation.visible);
        assert_eq!(
            ["pbr", "terrain", "vegetation", "skinned"],
            SharedCasterFamily::ALL.map(SharedCasterFamily::label)
        );
        assert_eq!(20, stats.total_counts().input);
    }

    #[test]
    fn settings_are_clamped_to_supported_ranges() {
        let settings = CsmSettings {
            cascade_count: 9,
            resolution: 0,
            lambda: f32::NAN,
            depth_bias: -1.0,
            shadow_strength: f32::NAN,
        }
        .sanitized();
        assert_eq!(CASCADE_COUNT as u32, settings.cascade_count);
        assert_eq!(16, settings.resolution);
        assert_eq!(DEFAULT_SPLIT_LAMBDA, settings.lambda);
        assert_eq!(0.0, settings.depth_bias);
        assert_eq!(DEFAULT_SHADOW_STRENGTH, settings.shadow_strength);
    }
}
