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
//! ## Opt-in GPU culling
//!
//! [`PbrFrame::gpu_culling`] (default `false`) uploads every candidate instance
//! of both PBR batches (cube and sphere, the meshes behind the generic
//! BOX/SPHERE/CAPSULE entities) and lets `pbr_culling.wgsl` compact them with
//! three compute dispatches per non-empty batch. The colour and depth-prepass
//! draws then use the compact buffer with `draw_indexed_indirect`. The compute
//! pass mirrors [`pbr_cull_item`] exactly, so
//! [`PbrFrame::frustum_culling`] remains the visibility switch: with it off the
//! GPU keeps the whole input in order, with it on the GPU list matches the CPU
//! reference. Shadows keep the existing per-cascade CPU selection and are fed
//! by the unculled CPU batch, so the GPU list stays colour-only. Motion vectors
//! currently force the CPU path because the velocity buffer is not compacted.
//!
//! ## Exact next step
//!
//! The opt-in HDR path, CSM and IBL now share the frame uniform/graph. Next is
//! SSAO and bloom; CSM quality still needs bias tuning against real terrain
//! geometry.

use bytemuck::{Pod, Zeroable};
use glam::{Mat3, Mat4, Vec3};

use crate::culling::{
    cull_instances, CullingStats, Frustum, InstanceBounds, InstanceCull, InstancedLod,
};
use crate::hiz::{sanitize_depth_bias, DEFAULT_HIZ_DEPTH_BIAS};
use crate::ibl::{
    create_ibl_bind_group_layout, create_ibl_sampler, sync_ibl_gpu, Ibl, IblGpu, IblSettings,
};
use crate::renderer::DEPTH_FORMAT;
use crate::scene::{self, Vertex, VERTEX_BYTES};
use crate::shadow::{cull_casters_by, CsmFrame, ShadowCasterCounts, ShadowRenderer, CASCADE_COUNT};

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
    /// Opt-in alpha test cutoff in `0..=1`. `0` disables the test and keeps the
    /// original opaque path byte-identical. The depth prepass uses the same
    /// cutoff, so alpha-tested silhouettes cut identically in both passes.
    pub alpha_cutoff: f32,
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
            alpha_cutoff: 0.0,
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
            alpha_cutoff: 0.0,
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
            alpha_cutoff: 0.0,
        }
    }

    /// Opt into alpha-tested opacity: fragments whose base alpha is below
    /// `cutoff` are discarded in both the colour and depth-only prepass
    /// pipelines. `0` restores the opaque path. The cutoff is packed into the
    /// reserved `params.w` lane, so the instance layout does not change.
    pub fn with_alpha_cutoff(mut self, cutoff: f32) -> Self {
        self.alpha_cutoff = cutoff.clamp(0.0, 1.0);
        self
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
                self.alpha_cutoff.clamp(0.0, 1.0),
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
            alpha_cutoff: 0.0,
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

/// Conservative render-space bounds of one PBR draw.
///
/// The cube mesh spans `[-1, 1]` on every axis and the sphere mesh is a unit
/// sphere, so the transformed bounds come from the model matrix columns. A
/// non-finite matrix yields non-finite bounds, which [`cull_instances`]
/// records as invalid instead of passing NaN to the GPU.
fn pbr_cull_item(draw: &PbrDraw) -> InstanceCull {
    let model = draw.model;
    let center = model.w_axis.truncate();
    let x = model.x_axis.truncate().abs();
    let y = model.y_axis.truncate().abs();
    let z = model.z_axis.truncate().abs();
    let extent = match draw.mesh {
        PbrMesh::Cube => x + y + z,
        PbrMesh::Sphere => Vec3::new(x.length(), y.length(), z.length()),
    };
    InstanceCull::new(
        InstanceBounds::aabb(center - extent, center + extent),
        InstancedLod::Near,
    )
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
    /// Opt-in CPU frustum culling for the instanced PBR draws.
    ///
    /// `false` (the default) keeps every draw because the same instance buffer
    /// also feeds the shared CSM caster pass: culling by the colour camera
    /// would drop shadows cast into view from just off screen. When enabled,
    /// the visible list keeps the caller's order and the velocity history
    /// indices, but off-screen props no longer cast into the CSM either.
    pub frustum_culling: bool,
    /// Opt-in GPU-driven culling for the instanced PBR batches.
    ///
    /// `false` (the default) is the existing CPU path and stays byte-compatible.
    /// When enabled and the adapter offers compute + indirect draws, both the
    /// cube and sphere batches upload every candidate and let the compute pass
    /// compact the visible list in input order; the colour and depth-prepass
    /// passes then draw it with `draw_indexed_indirect`. The shader mirrors
    /// [`pbr_cull_item`], so [`Self::frustum_culling`] still decides whether
    /// anything is culled. Shadows keep the existing per-cascade CPU path and
    /// the CPU batch, so they are not affected by the camera-culled GPU list.
    /// Motion vectors keep the CPU path because the velocity buffer is not
    /// compacted. See [`crate::renderer::WgpuRenderer::pbr_gpu_culling_stats`].
    pub gpu_culling: bool,
    /// Opt-in Hi-Z occlusion culling inside the PBR GPU cull. `false` (the
    /// default) keeps the exact frustum-only compact path. Only takes effect
    /// together with [`Self::gpu_culling`]; it shares the vegetation pyramid
    /// and is skipped when the GPU path is unavailable.
    pub occlusion_culling: bool,
    /// Normalized-depth safety margin for the PBR Hi-Z test. Sanitized to
    /// `0..=0.25`; non-finite values use [`DEFAULT_HIZ_DEPTH_BIAS`].
    pub occlusion_depth_bias: f32,
    /// Allow the PBR Hi-Z test to reproject the previous depth into the current
    /// view when the camera moved. `false` keeps the stale-camera fallback to
    /// the exact frustum-only GPU path.
    pub occlusion_reprojection: bool,
}

impl Default for PbrFrame {
    fn default() -> Self {
        Self {
            light: DirectionalLight::default(),
            draws: Vec::new(),
            shadows: true,
            ibl: None,
            frustum_culling: false,
            gpu_culling: false,
            occlusion_culling: false,
            occlusion_depth_bias: DEFAULT_HIZ_DEPTH_BIAS,
            occlusion_reprojection: false,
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
            frustum_culling: false,
            gpu_culling: false,
            occlusion_culling: false,
            occlusion_depth_bias: DEFAULT_HIZ_DEPTH_BIAS,
            occlusion_reprojection: false,
        }
    }

    pub fn with_draws(light: DirectionalLight, draws: Vec<PbrDraw>) -> Self {
        Self {
            light,
            draws,
            shadows: true,
            ibl: None,
            frustum_culling: false,
            gpu_culling: false,
            occlusion_culling: false,
            occlusion_depth_bias: DEFAULT_HIZ_DEPTH_BIAS,
            occlusion_reprojection: false,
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

    /// Opt into CPU frustum culling for the instanced PBR draws.
    ///
    /// The transparent path is not affected; see the field docs for the CSM
    /// caster caveat. Frames without a valid view-projection cull nothing.
    pub fn with_frustum_culling(mut self, enabled: bool) -> Self {
        self.frustum_culling = enabled;
        self
    }

    /// Opt into GPU-driven culling for the instanced PBR batches.
    ///
    /// The adapter must support compute shaders and indirect draws; otherwise
    /// the renderer keeps the CPU path, logs the reason once and reports it in
    /// [`PbrGpuCullingStats`]. [`Self::frustum_culling`] remains the switch
    /// that decides whether the compute pass culls anything.
    pub fn with_gpu_culling(mut self, enabled: bool) -> Self {
        self.gpu_culling = enabled;
        self
    }

    /// Opt into Hi-Z occlusion culling inside the PBR GPU cull.
    ///
    /// Requires [`Self::gpu_culling`]. The pyramid comes from the previous
    /// depth frame shared with the vegetation cull; a camera change falls back
    /// to the frustum-only GPU list unless [`Self::with_occlusion_reprojection`]
    /// is also enabled.
    pub fn with_occlusion_culling(mut self, enabled: bool) -> Self {
        self.occlusion_culling = enabled;
        self
    }

    /// Override the normalized-depth safety margin of the PBR Hi-Z test.
    pub fn with_occlusion_depth_bias(mut self, bias: f32) -> Self {
        self.occlusion_depth_bias = sanitize_depth_bias(bias);
        self
    }

    /// Allow camera reprojection of the previous depth for the PBR Hi-Z test.
    pub fn with_occlusion_reprojection(mut self, enabled: bool) -> Self {
        self.occlusion_reprojection = enabled;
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

/// Candidates processed by one PBR GPU-culling workgroup. The shader hard-codes
/// the same `256`; keep the two in sync.
pub const PBR_CULLING_WORKGROUP_SIZE: u32 = 256;

/// Size of the indexed-indirect arguments written by the compute pass.
pub const PBR_INDIRECT_ARGS_BYTES: usize = 20;

/// Bytes in [`PbrCullingUniform`].
pub const PBR_CULLING_UNIFORM_BYTES: usize = 144;

/// What the adapter actually offers for the opt-in PBR GPU path.
///
/// Both flags come from `AdapterChoice::capabilities` (compute shaders and
/// indirect execution). They are captured once at renderer creation; a device
/// that lacks either keeps the CPU path for the whole session.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct PbrGpuSupport {
    /// Compute shaders can be created.
    pub compute: bool,
    /// Indirect draw execution is available.
    pub indirect: bool,
}

impl PbrGpuSupport {
    /// Both compute and indirect draws are required for the full path.
    pub fn supported(self) -> bool {
        self.compute && self.indirect
    }

    /// Stable diagnostic text for the CPU fallback, or `None` when supported.
    pub fn fallback_reason(self) -> Option<&'static str> {
        if !self.compute {
            Some("adapter lacks compute shaders")
        } else if !self.indirect {
            Some("adapter lacks indirect draws")
        } else {
            None
        }
    }
}

/// Diagnostics for the opt-in GPU-driven PBR culling path.
///
/// `requested` mirrors [`PbrFrame::gpu_culling`] for the last prepared frame.
/// `active` is `true` only when the path was requested, the adapter supports it,
/// motion vectors did not force the CPU path and non-empty candidates were
/// uploaded, so tests can distinguish "not requested" from "fell back". The GPU
/// writes the compact instance counts into the per-batch indirect buffers; this
/// struct deliberately reports CPU-side counts and dispatch status without a
/// mandatory readback.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct PbrGpuCullingStats {
    /// [`PbrFrame::gpu_culling`] for the last frame.
    pub requested: bool,
    /// Device supports compute shaders and indirect draws.
    pub supported: bool,
    /// Compute passes and indirect draws were encoded for the last frame.
    pub active: bool,
    /// Why the requested path is unavailable; `None` when supported or not
    /// requested.
    pub fallback_reason: Option<&'static str>,
    /// Candidates uploaded for both GPU batches; `0` when inactive.
    pub candidate_count: usize,
    /// Cube-batch candidates uploaded (all finite draws before culling).
    pub cube_candidates: usize,
    /// Sphere-batch candidates uploaded.
    pub sphere_candidates: usize,
    /// Workgroups dispatched by the cull/compact passes; `0` when inactive.
    pub dispatch_workgroups: u32,
    /// The colour and depth-prepass draws used `draw_indexed_indirect`.
    pub indirect_draw: bool,
    /// Instance slots across both compact output buffers.
    pub output_capacity: usize,
    /// CPU reference visible count (also the shadow-caster source).
    pub cpu_visible: usize,
    /// CPU reference culled count.
    pub cpu_culled: usize,
    /// [`PbrFrame::occlusion_culling`] was requested together with the GPU path.
    pub occlusion_requested: bool,
    /// The shared Hi-Z pyramid was built and tested by the PBR cull shader.
    pub occlusion_active: bool,
    /// Why a requested PBR Hi-Z path is unavailable for this frame.
    pub occlusion_fallback_reason: Option<&'static str>,
    /// Frustum-visible PBR candidates that reached the Hi-Z test (last readback).
    pub occlusion_tested: usize,
    /// Additional candidates the Hi-Z test rejected (last readback), separate
    /// from [`Self::cpu_culled`].
    pub occlusion_culled: usize,
    /// The active PBR Hi-Z frame used camera reprojection.
    pub occlusion_reprojection: bool,
}

/// Debug-only readback of the compact PBR GPU lists. Each argument array is the
/// indexed-indirect block written by `scan_chunks`: `[index_count,
/// instance_count, first_index, base_vertex, first_instance]`. The compact
/// vectors hold exactly `instance_count` entries in deterministic input order.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct PbrGpuVisible {
    pub cube: Vec<PbrInstance>,
    pub cube_args: [u32; 5],
    pub sphere: Vec<PbrInstance>,
    pub sphere_args: [u32; 5],
}

/// Uniform consumed by `pbr_culling.wgsl`. Six normalised planes plus three
/// `vec4`s keep the Rust and WGSL layouts 16-byte aligned (144 bytes).
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct PbrCullingUniform {
    /// Normalised frustum planes in the batch's space.
    pub planes: [[f32; 4]; 6],
    /// `x` min distance, `y` max distance, `z` sphere-mesh flag,
    /// `w` frustum usable.
    pub params: [f32; 4],
    /// Render-space camera position in the same space as the model matrices.
    pub eye: [f32; 4],
    /// `x` candidate count, `y` instance budget, `z` index count, `w` reserved.
    pub limits: [u32; 4],
}

impl PbrCullingUniform {
    fn new(
        frustum: Option<&Frustum>,
        eye: Vec3,
        sphere: bool,
        candidate_count: usize,
        index_count: u32,
    ) -> Self {
        let usable = frustum.filter(|frustum| frustum.is_usable());
        let mut planes = [[0.0f32; 4]; 6];
        if let Some(frustum) = usable {
            planes = *frustum.planes();
        }
        let count = candidate_count.min(u32::MAX as usize) as u32;
        Self {
            planes,
            // PBR has no CPU distance cull, so the band is effectively open and
            // the shader matches `cull_instances` exactly.
            params: [
                0.0,
                f32::MAX,
                f32::from(u8::from(sphere)),
                u32::from(usable.is_some()) as f32,
            ],
            eye: [eye.x, eye.y, eye.z, 1.0],
            limits: [count, count, index_count, 0],
        }
    }
}

/// Per-instance block for the dedicated velocity pass: the current and the
/// previous render-space model matrix plus the alpha-test inputs. It is
/// uploaded only when [`crate::FrameOptions::motion_vectors`] is enabled, so
/// the default path allocates nothing extra.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct VelocityInstance {
    pub model: [[f32; 4]; 4],
    pub prev_model: [[f32; 4]; 4],
    /// Linear RGBA base colour; only alpha participates in the test.
    pub base_color: [f32; 4],
    /// `w` is the alpha cutoff, matching `MaterialUniform::params.w`.
    pub params: [f32; 4],
}

pub const VELOCITY_INSTANCE_BYTES: usize = std::mem::size_of::<VelocityInstance>();

/// Uniform shared by every velocity draw: the current and previous jittered
/// render-space view-projections.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
struct VelocityUniform {
    current_view_proj: [[f32; 4]; 4],
    previous_view_proj: [[f32; 4]; 4],
}

const VELOCITY_INSTANCE_ATTRIBUTES: [wgpu::VertexAttribute; 10] = [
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

pub(crate) fn velocity_instance_layout() -> wgpu::VertexBufferLayout<'static> {
    wgpu::VertexBufferLayout {
        array_stride: VELOCITY_INSTANCE_BYTES as u64,
        step_mode: wgpu::VertexStepMode::Instance,
        attributes: &VELOCITY_INSTANCE_ATTRIBUTES,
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

/// Depth behaviour for a PBR colour pipeline. The default path writes depth
/// with `LessEqual`; a depth-prepass frame switches to `Equal` without writes
/// so the prepass depth is authoritative and the colour pass never changes it.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum PbrDepthMode {
    Write,
    EqualNoWrite,
}

/// One PBR colour pipeline for a concrete target format. The default sRGB path
/// and the opt-in HDR path use identical state except for the attachment
/// format, which wgpu requires to match the render pass exactly.
fn create_pbr_pipeline(
    device: &wgpu::Device,
    shader: &wgpu::ShaderModule,
    layout: &wgpu::PipelineLayout,
    color_format: wgpu::TextureFormat,
    label: &str,
    depth_mode: PbrDepthMode,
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
            depth_write_enabled: Some(depth_mode == PbrDepthMode::Write),
            depth_compare: Some(match depth_mode {
                PbrDepthMode::Write => wgpu::CompareFunction::LessEqual,
                PbrDepthMode::EqualNoWrite => wgpu::CompareFunction::Equal,
            }),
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

/// Depth-only PBR pipeline used by the opt-in prepass. It shares the colour
/// vertex shader (and therefore the exact same clip positions) and uses the
/// `fs_depth` alpha-test entry, so alpha-tested silhouettes cut identically.
fn create_pbr_depth_pipeline(
    device: &wgpu::Device,
    shader: &wgpu::ShaderModule,
    layout: &wgpu::PipelineLayout,
) -> wgpu::RenderPipeline {
    device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some("oncraft-pbr-depth-prepass-pipeline"),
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
            entry_point: Some("fs_depth"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            targets: &[],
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

struct InstanceBuffer {
    buffer: wgpu::Buffer,
    capacity: usize,
    stride: usize,
}

impl InstanceBuffer {
    const INITIAL_CAPACITY: usize = 64;

    fn new(device: &wgpu::Device, label: &str, stride: usize) -> Self {
        Self {
            buffer: Self::create(device, label, Self::INITIAL_CAPACITY, stride),
            capacity: Self::INITIAL_CAPACITY,
            stride,
        }
    }

    fn create(device: &wgpu::Device, label: &str, capacity: usize, stride: usize) -> wgpu::Buffer {
        device.create_buffer(&wgpu::BufferDescriptor {
            label: Some(label),
            size: (capacity.max(1) * stride) as u64,
            usage: wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        })
    }

    fn ensure(&mut self, device: &wgpu::Device, label: &str, needed: usize) {
        if needed <= self.capacity {
            return;
        }
        self.capacity = needed.next_power_of_two().max(Self::INITIAL_CAPACITY);
        self.buffer = Self::create(device, label, self.capacity, self.stride);
    }
}

/// One PBR caster retained for per-cascade shadow selection. The packed
/// instance is the same block the colour pass uploads, so a cascade subset is
/// a straight copy with no re-packing.
#[derive(Clone, Copy)]
struct ShadowCasterInstance {
    bounds: InstanceBounds,
    instance: PbrInstance,
}

fn pbr_storage_entry(binding: u32, read_only: bool, min_size: u64) -> wgpu::BindGroupLayoutEntry {
    wgpu::BindGroupLayoutEntry {
        binding,
        visibility: wgpu::ShaderStages::COMPUTE,
        ty: wgpu::BindingType::Buffer {
            ty: wgpu::BufferBindingType::Storage { read_only },
            has_dynamic_offset: false,
            min_binding_size: wgpu::BufferSize::new(min_size),
        },
        count: None,
    }
}

/// One mesh batch's GPU-culling resources: uniform, candidate/compact buffers,
/// per-workgroup scan buffers and the indexed-indirect arguments.
struct PbrGpuBatch {
    label: &'static str,
    uniform: wgpu::Buffer,
    bind_group: wgpu::BindGroup,
    candidates: wgpu::Buffer,
    candidate_capacity: usize,
    visible: wgpu::Buffer,
    output_capacity: usize,
    chunk_counts: wgpu::Buffer,
    chunk_offsets: wgpu::Buffer,
    chunk_capacity: usize,
    indirect: wgpu::Buffer,
    index_count: u32,
    sphere: bool,
    active: bool,
    candidate_count: usize,
    dispatch_workgroups: u32,
    /// Group 1: shared Hi-Z uniform/pyramid/statistics. Always bound when the
    /// GPU path is active so the shader layout is static; the disabled uniform
    /// keeps the exact frustum-only arithmetic.
    hiz_bind_group: Option<wgpu::BindGroup>,
}

impl PbrGpuBatch {
    fn new(
        device: &wgpu::Device,
        layout: &wgpu::BindGroupLayout,
        label: &'static str,
        index_count: u32,
        sphere: bool,
    ) -> Self {
        let uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some(match label {
                "oncraft-pbr-cull-cube" => "oncraft-pbr-cull-cube-uniform",
                _ => "oncraft-pbr-cull-sphere-uniform",
            }),
            size: PBR_CULLING_UNIFORM_BYTES as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        let candidate_capacity = 256;
        let candidates = create_pbr_candidate_buffer(device, label, candidate_capacity);
        let visible = create_pbr_output_buffer(device, label, candidate_capacity);
        let chunk_capacity = pbr_chunk_capacity(candidate_capacity);
        let (chunk_counts, chunk_offsets) = create_pbr_chunk_buffers(device, label, chunk_capacity);
        let indirect = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some(match label {
                "oncraft-pbr-cull-cube" => "oncraft-pbr-cull-cube-indirect",
                _ => "oncraft-pbr-cull-sphere-indirect",
            }),
            size: PBR_INDIRECT_ARGS_BYTES as u64,
            usage: wgpu::BufferUsages::INDIRECT
                | wgpu::BufferUsages::STORAGE
                | wgpu::BufferUsages::COPY_SRC
                | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        let bind_group = create_pbr_cull_bind_group(
            device,
            layout,
            &uniform,
            &candidates,
            &chunk_counts,
            &chunk_offsets,
            &visible,
            &indirect,
        );
        Self {
            label,
            uniform,
            bind_group,
            candidates,
            candidate_capacity,
            visible,
            output_capacity: candidate_capacity,
            chunk_counts,
            chunk_offsets,
            chunk_capacity,
            indirect,
            index_count,
            sphere,
            active: false,
            candidate_count: 0,
            dispatch_workgroups: 0,
            hiz_bind_group: None,
        }
    }

    fn ensure_capacity(
        &mut self,
        device: &wgpu::Device,
        layout: &wgpu::BindGroupLayout,
        needed: usize,
    ) {
        if needed <= self.candidate_capacity {
            return;
        }
        let capacity = needed.next_power_of_two().max(256);
        self.candidates = create_pbr_candidate_buffer(device, self.label, capacity);
        self.visible = create_pbr_output_buffer(device, self.label, capacity);
        self.candidate_capacity = capacity;
        self.output_capacity = capacity;
        let chunks = pbr_chunk_capacity(capacity);
        if chunks > self.chunk_capacity {
            let (counts, offsets) = create_pbr_chunk_buffers(device, self.label, chunks);
            self.chunk_counts = counts;
            self.chunk_offsets = offsets;
            self.chunk_capacity = chunks;
        }
        // Bind groups reference whole buffers; reallocation invalidates them.
        self.bind_group = create_pbr_cull_bind_group(
            device,
            layout,
            &self.uniform,
            &self.candidates,
            &self.chunk_counts,
            &self.chunk_offsets,
            &self.visible,
            &self.indirect,
        );
    }

    #[allow(clippy::too_many_arguments)]
    fn prepare(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        layout: &wgpu::BindGroupLayout,
        frustum: Option<&Frustum>,
        eye: Vec3,
        instances: &[PbrInstance],
        hiz_bind_group: Option<&wgpu::BindGroup>,
    ) {
        self.active = false;
        self.candidate_count = 0;
        self.dispatch_workgroups = 0;
        self.hiz_bind_group = hiz_bind_group.cloned();
        if instances.is_empty() || self.hiz_bind_group.is_none() {
            return;
        }
        self.ensure_capacity(device, layout, instances.len());
        queue.write_buffer(&self.candidates, 0, bytemuck::cast_slice(instances));
        queue.write_buffer(
            &self.uniform,
            0,
            bytemuck::bytes_of(&PbrCullingUniform::new(
                frustum,
                eye,
                self.sphere,
                instances.len(),
                self.index_count,
            )),
        );
        self.candidate_count = instances.len();
        self.dispatch_workgroups = (instances.len() as u32).div_ceil(PBR_CULLING_WORKGROUP_SIZE);
        self.active = true;
    }

    fn read_visible(
        &self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
    ) -> Option<(Vec<PbrInstance>, [u32; 5])> {
        if !self.active || self.candidate_count == 0 {
            return None;
        }
        let args = read_pbr_buffer_bytes(
            device,
            queue,
            &self.indirect,
            0,
            PBR_INDIRECT_ARGS_BYTES as u64,
        )?;
        let args: [u32; 5] = bytemuck::pod_read_unaligned(&args);
        let count = (args[1] as usize).min(self.output_capacity);
        if count == 0 {
            return Some((Vec::new(), args));
        }
        let bytes = read_pbr_buffer_bytes(
            device,
            queue,
            &self.visible,
            0,
            (count * PBR_INSTANCE_BYTES) as u64,
        )?;
        let visible: Vec<PbrInstance> = bytemuck::cast_slice::<u8, PbrInstance>(&bytes).to_vec();
        Some((visible, args))
    }
}

/// GPU resources shared by the two PBR batches. The compute pipelines are
/// batch-agnostic; only the uniform (sphere flag + index count) and buffers
/// differ.
struct PbrGpuCulling {
    pipelines: [wgpu::ComputePipeline; 3],
    bind_group_layout: wgpu::BindGroupLayout,
    cube: PbrGpuBatch,
    sphere: PbrGpuBatch,
    active: bool,
    candidate_count: usize,
    cube_candidates: usize,
    sphere_candidates: usize,
    dispatch_workgroups: u32,
}

impl PbrGpuCulling {
    fn new(
        device: &wgpu::Device,
        cube_index_count: u32,
        sphere_index_count: u32,
        hiz_layout: &wgpu::BindGroupLayout,
    ) -> Self {
        let bind_group_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-pbr-cull-bgl"),
            entries: &[
                wgpu::BindGroupLayoutEntry {
                    binding: 0,
                    visibility: wgpu::ShaderStages::COMPUTE,
                    ty: wgpu::BindingType::Buffer {
                        ty: wgpu::BufferBindingType::Uniform,
                        has_dynamic_offset: false,
                        min_binding_size: wgpu::BufferSize::new(PBR_CULLING_UNIFORM_BYTES as u64),
                    },
                    count: None,
                },
                pbr_storage_entry(1, true, PBR_INSTANCE_BYTES as u64),
                pbr_storage_entry(2, false, 4),
                pbr_storage_entry(3, false, 4),
                pbr_storage_entry(4, false, PBR_INSTANCE_BYTES as u64),
                pbr_storage_entry(5, false, PBR_INDIRECT_ARGS_BYTES as u64),
            ],
        });
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-pbr-cull-layout"),
            bind_group_layouts: &[Some(&bind_group_layout), Some(hiz_layout)],
            immediate_size: 0,
        });
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("oncraft-pbr-cull-shader"),
            source: wgpu::ShaderSource::Wgsl(include_str!("shaders/pbr_culling.wgsl").into()),
        });
        let pipelines = std::array::from_fn(|index| {
            let entry = ["prepare_candidates", "scan_chunks", "compact_instances"][index];
            device.create_compute_pipeline(&wgpu::ComputePipelineDescriptor {
                label: Some(match index {
                    0 => "oncraft-pbr-cull-prepare",
                    1 => "oncraft-pbr-cull-scan",
                    _ => "oncraft-pbr-cull-compact",
                }),
                layout: Some(&pipeline_layout),
                module: &shader,
                entry_point: Some(entry),
                compilation_options: wgpu::PipelineCompilationOptions::default(),
                cache: None,
            })
        });
        let cube = PbrGpuBatch::new(
            device,
            &bind_group_layout,
            "oncraft-pbr-cull-cube",
            cube_index_count,
            false,
        );
        let sphere = PbrGpuBatch::new(
            device,
            &bind_group_layout,
            "oncraft-pbr-cull-sphere",
            sphere_index_count,
            true,
        );
        Self {
            pipelines,
            bind_group_layout,
            cube,
            sphere,
            active: false,
            candidate_count: 0,
            cube_candidates: 0,
            sphere_candidates: 0,
            dispatch_workgroups: 0,
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn prepare(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        frustum: Option<&Frustum>,
        eye: Vec3,
        cube: &[PbrInstance],
        sphere: &[PbrInstance],
        hiz_bind_group: Option<&wgpu::BindGroup>,
    ) {
        self.cube.prepare(
            device,
            queue,
            &self.bind_group_layout,
            frustum,
            eye,
            cube,
            hiz_bind_group,
        );
        self.sphere.prepare(
            device,
            queue,
            &self.bind_group_layout,
            frustum,
            eye,
            sphere,
            hiz_bind_group,
        );
        self.cube_candidates = self.cube.candidate_count;
        self.sphere_candidates = self.sphere.candidate_count;
        self.candidate_count = self.cube_candidates + self.sphere_candidates;
        self.dispatch_workgroups = self.cube.dispatch_workgroups + self.sphere.dispatch_workgroups;
        self.active = self.cube.active || self.sphere.active;
    }

    fn encode(&self, encoder: &mut wgpu::CommandEncoder) {
        for batch in [&self.cube, &self.sphere] {
            if !batch.active {
                continue;
            }
            let Some(hiz_bind_group) = batch.hiz_bind_group.as_ref() else {
                continue;
            };
            // One dispatch per compute pass: wgpu inserts the storage-buffer
            // barriers between passes, so the ordered scan and the compact
            // scatter always observe the previous stage on every device.
            for (index, workgroups) in [
                (0usize, batch.dispatch_workgroups),
                (1, 1),
                (2, batch.dispatch_workgroups),
            ] {
                let mut pass = encoder.begin_compute_pass(&wgpu::ComputePassDescriptor {
                    label: Some(match index {
                        0 => "oncraft-pbr-cull-prepare",
                        1 => "oncraft-pbr-cull-scan",
                        _ => "oncraft-pbr-cull-compact",
                    }),
                    timestamp_writes: None,
                });
                pass.set_bind_group(0, &batch.bind_group, &[]);
                pass.set_bind_group(1, hiz_bind_group, &[]);
                pass.set_pipeline(&self.pipelines[index]);
                pass.dispatch_workgroups(workgroups, 1, 1);
            }
        }
    }

    fn output_capacity(&self) -> usize {
        self.cube.output_capacity + self.sphere.output_capacity
    }
}

// The six buffer bindings mirror the shader's group-0 layout; grouping them
// into a struct would only add indirection at the two call sites.
#[allow(clippy::too_many_arguments)]
fn create_pbr_cull_bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    uniform: &wgpu::Buffer,
    candidates: &wgpu::Buffer,
    chunk_counts: &wgpu::Buffer,
    chunk_offsets: &wgpu::Buffer,
    visible: &wgpu::Buffer,
    indirect: &wgpu::Buffer,
) -> wgpu::BindGroup {
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-pbr-cull-bg"),
        layout,
        entries: &[
            wgpu::BindGroupEntry {
                binding: 0,
                resource: uniform.as_entire_binding(),
            },
            wgpu::BindGroupEntry {
                binding: 1,
                resource: candidates.as_entire_binding(),
            },
            wgpu::BindGroupEntry {
                binding: 2,
                resource: chunk_counts.as_entire_binding(),
            },
            wgpu::BindGroupEntry {
                binding: 3,
                resource: chunk_offsets.as_entire_binding(),
            },
            wgpu::BindGroupEntry {
                binding: 4,
                resource: visible.as_entire_binding(),
            },
            wgpu::BindGroupEntry {
                binding: 5,
                resource: indirect.as_entire_binding(),
            },
        ],
    })
}

fn pbr_chunk_capacity(candidate_capacity: usize) -> usize {
    candidate_capacity
        .div_ceil(PBR_CULLING_WORKGROUP_SIZE as usize)
        .max(1)
}

fn create_pbr_candidate_buffer(
    device: &wgpu::Device,
    label: &'static str,
    capacity: usize,
) -> wgpu::Buffer {
    device.create_buffer(&wgpu::BufferDescriptor {
        label: Some(label),
        size: (capacity.max(1) * PBR_INSTANCE_BYTES) as u64,
        usage: wgpu::BufferUsages::STORAGE | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    })
}

fn create_pbr_output_buffer(
    device: &wgpu::Device,
    label: &'static str,
    capacity: usize,
) -> wgpu::Buffer {
    device.create_buffer(&wgpu::BufferDescriptor {
        label: Some(label),
        size: (capacity.max(1) * PBR_INSTANCE_BYTES) as u64,
        usage: wgpu::BufferUsages::STORAGE
            | wgpu::BufferUsages::VERTEX
            | wgpu::BufferUsages::COPY_SRC,
        mapped_at_creation: false,
    })
}

fn create_pbr_chunk_buffers(
    device: &wgpu::Device,
    label: &'static str,
    capacity: usize,
) -> (wgpu::Buffer, wgpu::Buffer) {
    let size = (capacity.max(1) * std::mem::size_of::<u32>()) as u64;
    let counts = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some(label),
        size,
        usage: wgpu::BufferUsages::STORAGE | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    });
    let offsets = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some(label),
        size,
        usage: wgpu::BufferUsages::STORAGE | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    });
    (counts, offsets)
}

/// Debug-only synchronous buffer readback used by acceptance probes. The render
/// path never calls this, so a normal frame performs no GPU readback.
fn read_pbr_buffer_bytes(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    buffer: &wgpu::Buffer,
    offset: u64,
    size: u64,
) -> Option<Vec<u8>> {
    let staging = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-pbr-cull-readback"),
        size: size.max(4),
        usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ,
        mapped_at_creation: false,
    });
    let mut encoder = device.create_command_encoder(&wgpu::CommandEncoderDescriptor {
        label: Some("oncraft-pbr-cull-readback"),
    });
    encoder.copy_buffer_to_buffer(buffer, offset, &staging, 0, size);
    queue.submit(Some(encoder.finish()));
    let slice = staging.slice(..);
    slice.map_async(wgpu::MapMode::Read, |_| {});
    device.poll(wgpu::PollType::wait_indefinitely()).ok()?;
    let mapped = slice.get_mapped_range().ok()?;
    let bytes = mapped[..size as usize].to_vec();
    drop(mapped);
    staging.unmap();
    Some(bytes)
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
    /// `depth_compare = Equal`, no depth writes. Used when the depth prepass
    /// already wrote this frame's PBR depth.
    equal_pipeline: wgpu::RenderPipeline,
    hdr_equal_pipeline: wgpu::RenderPipeline,
    /// Depth-only prepass pipeline (`fs_depth` + same alpha test).
    depth_pipeline: wgpu::RenderPipeline,
    cube: GpuMesh,
    sphere: GpuMesh,
    cube_instances: InstanceBuffer,
    sphere_instances: InstanceBuffer,
    cube_count: u32,
    sphere_count: u32,
    /// Previous render-space model matrices, indexed by the upload order of
    /// each mesh batch. Empty when the last frame had no draws, which makes the
    /// next frame's velocity zero instead of jumping from stale data.
    prev_cube_models: Vec<Mat4>,
    prev_sphere_models: Vec<Mat4>,
    velocity_uniform: wgpu::Buffer,
    velocity_bind_group: wgpu::BindGroup,
    velocity_pipeline: wgpu::RenderPipeline,
    velocity_cube_instances: InstanceBuffer,
    velocity_sphere_instances: InstanceBuffer,
    velocity_prepared: bool,
    /// Frustum-culling counters for the last prepared PBR list.
    culling: CullingStats,
    /// Opt-in GPU culling resources; `None` when the adapter lacks compute or
    /// indirect support. `gpu_fallback_reason` then explains the CPU fallback.
    gpu: Option<PbrGpuCulling>,
    gpu_fallback_reason: Option<&'static str>,
    /// Emit the CPU-fallback reason at most once per renderer.
    gpu_fallback_logged: bool,
    /// [`PbrFrame::gpu_culling`] for the last prepared frame.
    gpu_requested: bool,
    /// Whether the compute passes and indirect draws were encoded.
    gpu_active: bool,
    /// Frame-level reason why a requested GPU path stayed on the CPU (for
    /// example motion vectors), or `None`.
    gpu_frame_fallback: Option<&'static str>,
    /// [`PbrFrame::occlusion_culling`] was requested for the last frame.
    occlusion_requested: bool,
    /// The frame opted into camera reprojection for the Hi-Z test.
    occlusion_reprojection: bool,
    /// Frame-level reason the requested Hi-Z test stayed frustum-only.
    occlusion_frame_fallback: Option<&'static str>,
    gpu_candidate_count: usize,
    gpu_cube_candidates: usize,
    gpu_sphere_candidates: usize,
    gpu_dispatch_workgroups: u32,
    /// Visible PBR casters split by mesh, in the same order the shadow pass
    /// draws them (all cubes, then all spheres).
    shadow_cube_casters: Vec<ShadowCasterInstance>,
    shadow_sphere_casters: Vec<ShadowCasterInstance>,
    /// Per-cascade instance subsets, uploaded when the shared CSM is prepared.
    /// The default PBR-only shadow path keeps using the full colour batches.
    shadow_cube_instances: [InstanceBuffer; CASCADE_COUNT],
    shadow_sphere_instances: [InstanceBuffer; CASCADE_COUNT],
    shadow_cube_counts: [u32; CASCADE_COUNT],
    shadow_sphere_counts: [u32; CASCADE_COUNT],
    /// Culling counters per cascade for diagnostics.
    shadow_cascade_stats: [ShadowCasterCounts; CASCADE_COUNT],
}

impl PbrRenderer {
    pub(crate) fn new(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        color_format: wgpu::TextureFormat,
        hdr_color_format: wgpu::TextureFormat,
        shadow: &ShadowRenderer,
        gpu_support: PbrGpuSupport,
        hiz_layout: Option<&wgpu::BindGroupLayout>,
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
        let ibl_bgl = create_ibl_bind_group_layout(device, "oncraft-pbr-ibl-bgl");
        let ibl_sampler = create_ibl_sampler(device, "oncraft-ibl-sampler");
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
            PbrDepthMode::Write,
        );
        let hdr_pipeline = create_pbr_pipeline(
            device,
            &shader,
            &pipeline_layout,
            hdr_color_format,
            "oncraft-pbr-hdr-pipeline",
            PbrDepthMode::Write,
        );
        let equal_pipeline = create_pbr_pipeline(
            device,
            &shader,
            &pipeline_layout,
            color_format,
            "oncraft-pbr-prepass-pipeline",
            PbrDepthMode::EqualNoWrite,
        );
        let hdr_equal_pipeline = create_pbr_pipeline(
            device,
            &shader,
            &pipeline_layout,
            hdr_color_format,
            "oncraft-pbr-hdr-prepass-pipeline",
            PbrDepthMode::EqualNoWrite,
        );
        let depth_pipeline = create_pbr_depth_pipeline(device, &shader, &pipeline_layout);

        // Dedicated velocity pass resources. The pipeline is built eagerly but
        // only bound when `FrameOptions::motion_vectors` is set; the default
        // path records no pass and leaves the target unbound.
        let velocity_bgl = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-velocity-bgl"),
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
        let velocity_uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-velocity-uniform"),
            size: std::mem::size_of::<VelocityUniform>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        let velocity_bind_group = device.create_bind_group(&wgpu::BindGroupDescriptor {
            label: Some("oncraft-velocity-bg"),
            layout: &velocity_bgl,
            entries: &[wgpu::BindGroupEntry {
                binding: 0,
                resource: velocity_uniform.as_entire_binding(),
            }],
        });
        let velocity_shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("oncraft-velocity-shader"),
            source: wgpu::ShaderSource::Wgsl(include_str!("shaders/velocity.wgsl").into()),
        });
        let velocity_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-velocity-layout"),
            bind_group_layouts: &[Some(&velocity_bgl)],
            immediate_size: 0,
        });
        let velocity_pipeline = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some("oncraft-velocity-pipeline"),
            layout: Some(&velocity_layout),
            vertex: wgpu::VertexState {
                module: &velocity_shader,
                entry_point: Some("vs_main"),
                compilation_options: wgpu::PipelineCompilationOptions::default(),
                buffers: &[Some(pbr_vertex_layout()), Some(velocity_instance_layout())],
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
                depth_write_enabled: Some(false),
                depth_compare: Some(wgpu::CompareFunction::Equal),
                stencil: wgpu::StencilState::default(),
                bias: wgpu::DepthBiasState::default(),
            }),
            multisample: wgpu::MultisampleState::default(),
            fragment: Some(wgpu::FragmentState {
                module: &velocity_shader,
                entry_point: Some("fs_main"),
                compilation_options: wgpu::PipelineCompilationOptions::default(),
                targets: &[Some(wgpu::ColorTargetState {
                    format: wgpu::TextureFormat::Rgba16Float,
                    blend: None,
                    write_mask: wgpu::ColorWrites::ALL,
                })],
            }),
            multiview_mask: None,
            cache: None,
        });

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
        let gpu = hiz_layout
            .filter(|_| gpu_support.supported())
            .map(|hiz_layout| {
                PbrGpuCulling::new(device, cube.index_count, sphere.index_count, hiz_layout)
            });
        Self {
            frame_uniform,
            frame_bind_group,
            ibl_bgl,
            ibl_sampler,
            ibl,
            pipeline,
            hdr_pipeline,
            equal_pipeline,
            hdr_equal_pipeline,
            depth_pipeline,
            cube,
            sphere,
            cube_instances: InstanceBuffer::new(
                device,
                "oncraft-pbr-cube-instances",
                PBR_INSTANCE_BYTES,
            ),
            sphere_instances: InstanceBuffer::new(
                device,
                "oncraft-pbr-sphere-instances",
                PBR_INSTANCE_BYTES,
            ),
            cube_count: 0,
            sphere_count: 0,
            prev_cube_models: Vec::new(),
            prev_sphere_models: Vec::new(),
            velocity_uniform,
            velocity_bind_group,
            velocity_pipeline,
            velocity_cube_instances: InstanceBuffer::new(
                device,
                "oncraft-velocity-cube-instances",
                VELOCITY_INSTANCE_BYTES,
            ),
            velocity_sphere_instances: InstanceBuffer::new(
                device,
                "oncraft-velocity-sphere-instances",
                VELOCITY_INSTANCE_BYTES,
            ),
            velocity_prepared: false,
            culling: CullingStats::default(),
            gpu,
            gpu_fallback_reason: gpu_support.fallback_reason().or(
                if gpu_support.supported() && hiz_layout.is_none() {
                    Some("hi-z cull layout unavailable")
                } else {
                    None
                },
            ),
            gpu_fallback_logged: false,
            gpu_requested: false,
            gpu_active: false,
            gpu_frame_fallback: None,
            occlusion_requested: false,
            occlusion_reprojection: false,
            occlusion_frame_fallback: None,
            gpu_candidate_count: 0,
            gpu_cube_candidates: 0,
            gpu_sphere_candidates: 0,
            gpu_dispatch_workgroups: 0,
            shadow_cube_casters: Vec::new(),
            shadow_sphere_casters: Vec::new(),
            shadow_cube_instances: std::array::from_fn(|_| {
                InstanceBuffer::new(
                    device,
                    "oncraft-pbr-shadow-cube-instances",
                    PBR_INSTANCE_BYTES,
                )
            }),
            shadow_sphere_instances: std::array::from_fn(|_| {
                InstanceBuffer::new(
                    device,
                    "oncraft-pbr-shadow-sphere-instances",
                    PBR_INSTANCE_BYTES,
                )
            }),
            shadow_cube_counts: [0; CASCADE_COUNT],
            shadow_sphere_counts: [0; CASCADE_COUNT],
            shadow_cascade_stats: [ShadowCasterCounts::default(); CASCADE_COUNT],
        }
    }

    pub(crate) fn clear(&mut self) {
        self.cube_count = 0;
        self.sphere_count = 0;
        self.prev_cube_models.clear();
        self.prev_sphere_models.clear();
        self.velocity_prepared = false;
        self.culling = CullingStats::default();
        self.gpu_requested = false;
        self.gpu_active = false;
        self.gpu_frame_fallback = None;
        self.occlusion_requested = false;
        self.occlusion_reprojection = false;
        self.occlusion_frame_fallback = None;
        self.gpu_candidate_count = 0;
        self.gpu_cube_candidates = 0;
        self.gpu_sphere_candidates = 0;
        self.gpu_dispatch_workgroups = 0;
        self.shadow_cube_casters.clear();
        self.shadow_sphere_casters.clear();
        self.shadow_cube_counts = [0; CASCADE_COUNT];
        self.shadow_sphere_counts = [0; CASCADE_COUNT];
        self.shadow_cascade_stats = [ShadowCasterCounts::default(); CASCADE_COUNT];
    }

    /// Number of instances the last prepare uploaded for both meshes. Used by
    /// the shared-CSM diagnostics to report how many PBR casters were drawn.
    pub(crate) fn instance_count(&self) -> usize {
        self.cube_count as usize + self.sphere_count as usize
    }

    /// Frustum-culling counters for the last prepared PBR list.
    pub(crate) fn culling_stats(&self) -> CullingStats {
        self.culling
    }

    /// Whether the adapter created the opt-in PBR GPU cull resources.
    pub(crate) fn gpu_supported(&self) -> bool {
        self.gpu.is_some()
    }

    /// Diagnostics for the opt-in GPU-driven PBR path.
    pub(crate) fn gpu_culling_stats(&self) -> PbrGpuCullingStats {
        let supported = self.gpu.is_some();
        let fallback_reason = if self.gpu_requested && !supported {
            self.gpu_fallback_reason
        } else if self.gpu_requested && !self.gpu_active {
            self.gpu_frame_fallback
        } else {
            None
        };
        PbrGpuCullingStats {
            requested: self.gpu_requested,
            supported,
            active: self.gpu_requested && self.gpu_active,
            fallback_reason,
            candidate_count: self.gpu_candidate_count,
            cube_candidates: self.gpu_cube_candidates,
            sphere_candidates: self.gpu_sphere_candidates,
            dispatch_workgroups: self.gpu_dispatch_workgroups,
            indirect_draw: self.gpu_active,
            output_capacity: self.gpu.as_ref().map_or(0, |gpu| gpu.output_capacity()),
            cpu_visible: self.culling.visible,
            cpu_culled: self.culling.culled,
            occlusion_requested: self.occlusion_requested,
            occlusion_active: false,
            occlusion_fallback_reason: self.occlusion_frame_fallback,
            occlusion_tested: 0,
            occlusion_culled: 0,
            occlusion_reprojection: self.occlusion_reprojection,
        }
    }

    /// Debug/acceptance readback of the GPU-written per-batch indirect
    /// arguments and compact visible prefixes. Production frames never call
    /// this; the render path itself does not depend on a readback.
    pub(crate) fn read_gpu_visible(
        &self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
    ) -> Option<PbrGpuVisible> {
        if !self.gpu_active {
            return None;
        }
        let gpu = self.gpu.as_ref()?;
        let (cube, cube_args) = if gpu.cube.active {
            gpu.cube.read_visible(device, queue)?
        } else {
            (Vec::new(), [0; 5])
        };
        let (sphere, sphere_args) = if gpu.sphere.active {
            gpu.sphere.read_visible(device, queue)?
        } else {
            (Vec::new(), [0; 5])
        };
        Some(PbrGpuVisible {
            cube,
            cube_args,
            sphere,
            sphere_args,
        })
    }

    fn log_gpu_fallback_once(&mut self) {
        if self.gpu_fallback_logged {
            return;
        }
        eprintln!(
            "PBR GPU culling unavailable: {}; using the CPU path",
            self.gpu_fallback_reason
                .unwrap_or("compute or indirect support missing")
        );
        self.gpu_fallback_logged = true;
    }

    /// Per-cascade caster counters from the last
    /// [`Self::prepare_cascade_casters`] call.
    pub(crate) fn shadow_cascade_stats(&self) -> [ShadowCasterCounts; CASCADE_COUNT] {
        self.shadow_cascade_stats
    }

    /// Select the visible PBR casters for every active cascade and upload the
    /// per-cascade instance subsets.
    ///
    /// Called only for a shared PBR/terrain/vegetation CSM. The default PBR-only
    /// shadow path keeps drawing the full colour batches, so this method is the
    /// single behavioural difference between the modes. Casters are tested
    /// against the same light matrix the cascade pass uses; invalid bounds stay
    /// visible, and the input order (cubes, then spheres) is preserved.
    pub(crate) fn prepare_cascade_casters(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        csm: &CsmFrame,
    ) {
        self.shadow_cascade_stats = [ShadowCasterCounts::default(); CASCADE_COUNT];
        self.shadow_cube_counts = [0; CASCADE_COUNT];
        self.shadow_sphere_counts = [0; CASCADE_COUNT];
        let active = (csm.cascade_count as usize).min(CASCADE_COUNT);
        for cascade in 0..active {
            let Some(frustum) = csm.cascade_frustum(cascade) else {
                continue;
            };
            let cube_selection =
                cull_casters_by(&frustum, self.shadow_cube_casters.len(), |index| {
                    self.shadow_cube_casters[index].bounds
                });
            let sphere_selection =
                cull_casters_by(&frustum, self.shadow_sphere_casters.len(), |index| {
                    self.shadow_sphere_casters[index].bounds
                });
            let cube_count = cube_selection.indices.len();
            let sphere_count = sphere_selection.indices.len();
            if cube_count > 0 {
                let mut selected = Vec::with_capacity(cube_count);
                for &index in &cube_selection.indices {
                    selected.push(self.shadow_cube_casters[index].instance);
                }
                self.shadow_cube_instances[cascade].ensure(
                    device,
                    "oncraft-pbr-shadow-cube-instances",
                    cube_count,
                );
                queue.write_buffer(
                    &self.shadow_cube_instances[cascade].buffer,
                    0,
                    bytemuck::cast_slice(&selected),
                );
            }
            if sphere_count > 0 {
                let mut selected = Vec::with_capacity(sphere_count);
                for &index in &sphere_selection.indices {
                    selected.push(self.shadow_sphere_casters[index].instance);
                }
                self.shadow_sphere_instances[cascade].ensure(
                    device,
                    "oncraft-pbr-shadow-sphere-instances",
                    sphere_count,
                );
                queue.write_buffer(
                    &self.shadow_sphere_instances[cascade].buffer,
                    0,
                    bytemuck::cast_slice(&selected),
                );
            }
            let mut counts = cube_selection.counts;
            counts.add(sphere_selection.counts);
            self.shadow_cube_counts[cascade] = cube_count as u32;
            self.shadow_sphere_counts[cascade] = sphere_count as u32;
            self.shadow_cascade_stats[cascade] = counts;
        }
    }

    /// Upload the frame uniform and instances. Called before the command
    /// encoder; `queue.write_buffer` lands before the submitted pass.
    #[allow(clippy::too_many_arguments)]
    pub(crate) fn prepare(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        view_proj: Mat4,
        previous_view_proj: Mat4,
        eye: Vec3,
        frame: &PbrFrame,
        csm: Option<&CsmFrame>,
        space: Option<&oncraft_client_core::SpaceScene>,
        motion_vectors: bool,
        hiz_bind_group: Option<&wgpu::BindGroup>,
    ) {
        let requested = frame.gpu_culling;
        let occlusion_requested = requested && frame.occlusion_culling;
        if frame.draws.is_empty() {
            self.clear();
            self.gpu_requested = requested;
            self.occlusion_requested = occlusion_requested;
            self.occlusion_reprojection = occlusion_requested && frame.occlusion_reprojection;
            self.occlusion_frame_fallback = occlusion_requested.then_some("empty PBR frame");
            if requested && self.gpu.is_none() {
                self.log_gpu_fallback_once();
                self.gpu_frame_fallback = self.gpu_fallback_reason;
            }
            return;
        }
        self.gpu_requested = requested;
        self.occlusion_requested = occlusion_requested;
        self.occlusion_reprojection = occlusion_requested && frame.occlusion_reprojection;
        self.occlusion_frame_fallback = None;
        self.gpu_active = false;
        self.gpu_frame_fallback = None;
        self.gpu_candidate_count = 0;
        self.gpu_cube_candidates = 0;
        self.gpu_sphere_candidates = 0;
        self.gpu_dispatch_workgroups = 0;
        if requested && self.gpu.is_none() {
            self.log_gpu_fallback_once();
        }
        let uniform = match csm {
            Some(csm) if frame.shadows => {
                PbrFrameUniform::with_csm(view_proj, eye, &frame.light, csm)
            }
            _ => PbrFrameUniform::new(view_proj, eye, &frame.light),
        };
        queue.write_buffer(&self.frame_uniform, 0, bytemuck::bytes_of(&uniform));
        self.sync_ibl(device, queue, frame.ibl.as_ref());
        // Convert world-space callers into the render space first; the frustum
        // and the draw bounds must share the same space. Frames that are
        // already render-space and not culled keep borrowing `frame.draws`.
        let converted: Vec<PbrDraw>;
        let draws: &[PbrDraw] = match space {
            Some(space) => {
                converted = frame
                    .draws
                    .iter()
                    .map(|draw| {
                        let mut draw = *draw;
                        // The space scene opted into a floating origin.
                        // Callers keep authoring PBR in world space; only the
                        // small relative translation is cast to f32.
                        let translation = draw.model.w_axis;
                        let relative = space.relative_f32_point(Vec3::new(
                            translation.x,
                            translation.y,
                            translation.z,
                        ));
                        draw.model.w_axis =
                            glam::Vec4::new(relative.x, relative.y, relative.z, translation.w);
                        draw
                    })
                    .collect();
                &converted
            }
            None => &frame.draws,
        };
        // `frustum_culling` is the single visibility switch for both paths. The
        // compute shader receives the same planes and mirrors `pbr_cull_item`,
        // so the CPU reference and the GPU compact list agree.
        let frustum = frame
            .frustum_culling
            .then(|| Frustum::from_view_proj(view_proj));
        let culled: crate::culling::CullingResult<PbrDraw>;
        let cpu_visible: &[PbrDraw] = if let Some(frustum) = frustum.as_ref() {
            culled = cull_instances(Some(frustum), draws, pbr_cull_item);
            self.culling = culled.stats;
            &culled.instances
        } else {
            self.culling = CullingStats {
                input: draws.len(),
                visible: draws.len(),
                culled: 0,
                invalid: 0,
                lod_counts: [draws.len(), 0, 0],
            };
            draws
        };
        // The GPU path compacts the colour list, but shadows keep the existing
        // per-cascade CPU selection and therefore the unculled CPU batch. When
        // the path is unavailable (or motion vectors need the candidate-order
        // velocity buffer) the existing CPU list is uploaded unchanged.
        let use_gpu = requested && self.gpu.is_some() && !motion_vectors;
        self.gpu_frame_fallback = if use_gpu {
            None
        } else if requested && self.gpu.is_none() {
            self.gpu_fallback_reason
        } else if requested && motion_vectors {
            Some("motion vectors keep the PBR CPU path")
        } else {
            None
        };
        let upload: &[PbrDraw] = if use_gpu { draws } else { cpu_visible };
        // Every draw lands in exactly one mesh batch; the shadow caster list is
        // the same length as the instance list. Motion-vector instances are
        // built only when the frame actually asks for them, so the default
        // path no longer formats a velocity record per draw and throws it away.
        let capacity = upload.len();
        let motion_capacity = if motion_vectors { capacity } else { 0 };
        let mut cube = Vec::with_capacity(capacity);
        let mut sphere = Vec::with_capacity(capacity);
        let mut cube_models = Vec::with_capacity(capacity);
        let mut sphere_models = Vec::with_capacity(capacity);
        let mut velocity_cube = Vec::with_capacity(motion_capacity);
        let mut velocity_sphere = Vec::with_capacity(motion_capacity);
        let mut shadow_cube = Vec::with_capacity(capacity);
        let mut shadow_sphere = Vec::with_capacity(capacity);
        for draw in upload {
            let draw = *draw;
            let instance = PbrInstance::from_draw(&draw);
            let caster = ShadowCasterInstance {
                bounds: pbr_cull_item(&draw).bounds,
                instance,
            };
            match draw.mesh {
                PbrMesh::Cube => {
                    if motion_vectors {
                        let previous = self
                            .prev_cube_models
                            .get(cube_models.len())
                            .copied()
                            .unwrap_or(draw.model);
                        let material = draw.material.uniform();
                        velocity_cube.push(VelocityInstance {
                            model: draw.model.to_cols_array_2d(),
                            prev_model: previous.to_cols_array_2d(),
                            base_color: material.base_color,
                            params: material.params,
                        });
                    }
                    cube_models.push(draw.model);
                    cube.push(instance);
                    shadow_cube.push(caster);
                }
                PbrMesh::Sphere => {
                    if motion_vectors {
                        let previous = self
                            .prev_sphere_models
                            .get(sphere_models.len())
                            .copied()
                            .unwrap_or(draw.model);
                        let material = draw.material.uniform();
                        velocity_sphere.push(VelocityInstance {
                            model: draw.model.to_cols_array_2d(),
                            prev_model: previous.to_cols_array_2d(),
                            base_color: material.base_color,
                            params: material.params,
                        });
                    }
                    sphere_models.push(draw.model);
                    sphere.push(instance);
                    shadow_sphere.push(caster);
                }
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

        // Opt-in GPU path: upload every candidate (including off-screen props)
        // for both mesh batches and let the compute pass compact it. The CPU
        // buffers above remain the shadow-caster source and the fallback.
        if use_gpu {
            if let Some(gpu) = self.gpu.as_mut() {
                gpu.prepare(
                    device,
                    queue,
                    frustum.as_ref(),
                    eye,
                    &cube,
                    &sphere,
                    hiz_bind_group,
                );
                if gpu.active {
                    self.gpu_active = true;
                    self.gpu_candidate_count = gpu.candidate_count;
                    self.gpu_cube_candidates = gpu.cube_candidates;
                    self.gpu_sphere_candidates = gpu.sphere_candidates;
                    self.gpu_dispatch_workgroups = gpu.dispatch_workgroups;
                }
            }
        }
        if occlusion_requested {
            if !use_gpu {
                self.occlusion_frame_fallback = Some(if requested {
                    "PBR GPU culling unavailable"
                } else {
                    "PBR GPU culling not requested"
                });
            } else if hiz_bind_group.is_none() {
                self.occlusion_frame_fallback = Some("hi-z cull layout unavailable");
            } else if !self.gpu_active {
                self.occlusion_frame_fallback = Some("no PBR candidates");
            }
        }

        if motion_vectors {
            let uniform = VelocityUniform {
                current_view_proj: view_proj.to_cols_array_2d(),
                previous_view_proj: previous_view_proj.to_cols_array_2d(),
            };
            queue.write_buffer(&self.velocity_uniform, 0, bytemuck::bytes_of(&uniform));
            self.velocity_cube_instances.ensure(
                device,
                "oncraft-velocity-cube-instances",
                velocity_cube.len(),
            );
            self.velocity_sphere_instances.ensure(
                device,
                "oncraft-velocity-sphere-instances",
                velocity_sphere.len(),
            );
            if !velocity_cube.is_empty() {
                queue.write_buffer(
                    &self.velocity_cube_instances.buffer,
                    0,
                    bytemuck::cast_slice(&velocity_cube),
                );
            }
            if !velocity_sphere.is_empty() {
                queue.write_buffer(
                    &self.velocity_sphere_instances.buffer,
                    0,
                    bytemuck::cast_slice(&velocity_sphere),
                );
            }
            self.velocity_prepared = true;
        } else {
            self.velocity_prepared = false;
        }
        self.prev_cube_models = cube_models;
        self.prev_sphere_models = sphere_models;
        self.shadow_cube_casters = shadow_cube;
        self.shadow_sphere_casters = shadow_sphere;
        // The shared path recomputes these in `prepare_cascade_casters`; a
        // default PBR-only frame must not expose a previous frame's counters.
        self.shadow_cube_counts = [0; CASCADE_COUNT];
        self.shadow_sphere_counts = [0; CASCADE_COUNT];
        self.shadow_cascade_stats = [ShadowCasterCounts::default(); CASCADE_COUNT];
    }

    /// Upload IBL resources only when the caller's bake differs from the one
    /// already on the GPU. Turning IBL off restores the fallback bind group,
    /// so a later frame without IBL is bit-identical to the pre-IBL path.
    fn sync_ibl(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, ibl: Option<&Ibl>) {
        let _ = sync_ibl_gpu(
            &mut self.ibl,
            device,
            queue,
            &self.ibl_bgl,
            &self.ibl_sampler,
            ibl,
        );
    }

    /// Draw the two mesh batches with the PBR pipeline. No pass is opened if
    /// the frame has no PBR draws, so existing visuals stay identical.
    ///
    /// `depth_prepass` selects the `Equal`/no-write variants: the prepass has
    /// already written exactly this geometry's depth.
    pub(crate) fn encode(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        color_view: &wgpu::TextureView,
        depth_view: &wgpu::TextureView,
        hdr: bool,
        depth_prepass: bool,
    ) {
        if self.cube_count == 0 && self.sphere_count == 0 {
            return;
        }
        // The colour pass reads the compact buffer and indirect arguments, so
        // the compute passes must finish first. When a depth prepass runs it
        // already encoded the same chain; do not dispatch it twice.
        if self.gpu_active && !depth_prepass {
            if let Some(gpu) = &self.gpu {
                gpu.encode(encoder);
            }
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
        pass.set_pipeline(match (hdr, depth_prepass) {
            (false, false) => &self.pipeline,
            (true, false) => &self.hdr_pipeline,
            (false, true) => &self.equal_pipeline,
            (true, true) => &self.hdr_equal_pipeline,
        });
        pass.set_bind_group(0, &self.frame_bind_group, &[]);
        pass.set_bind_group(1, self.ibl.bind_group(), &[]);
        self.draw_batches(&mut pass);
    }

    /// Encode the opt-in depth-only prepass. It loads the existing scene depth
    /// (so sky/terrain occlusion still applies), draws the opaque PBR batches
    /// with the same vertex shader and alpha test, and stores depth. The
    /// following colour pass runs `Equal` without writes.
    pub(crate) fn encode_depth_prepass(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        depth_view: &wgpu::TextureView,
    ) {
        if self.cube_count == 0 && self.sphere_count == 0 {
            return;
        }
        // The colour pass runs `Equal` against this depth and must read the same
        // compact list, so encode the GPU cull chain before the prepass.
        if self.gpu_active {
            if let Some(gpu) = &self.gpu {
                gpu.encode(encoder);
            }
        }
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-depth-prepass"),
            color_attachments: &[],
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
        self.encode_depth_into(&mut pass);
    }

    fn encode_depth_into(&self, pass: &mut wgpu::RenderPass<'_>) {
        pass.set_pipeline(&self.depth_pipeline);
        pass.set_bind_group(0, &self.frame_bind_group, &[]);
        pass.set_bind_group(1, self.ibl.bind_group(), &[]);
        self.draw_batches(pass);
    }

    /// Draw the prepared PBR motion vectors into an already-open velocity pass.
    ///
    /// The caller clears the target once and binds `depth_compare = Equal`
    /// through this pipeline, so only surfaces that won the colour depth test
    /// write a vector. When no PBR draw was prepared this is a no-op; the
    /// caller's clear still invalidates every texel so TAA falls back to
    /// camera-only reprojection instead of reading a stale object vector.
    pub(crate) fn encode_velocity_into(&self, pass: &mut wgpu::RenderPass<'_>) {
        if !self.velocity_prepared {
            return;
        }
        pass.set_pipeline(&self.velocity_pipeline);
        pass.set_bind_group(0, &self.velocity_bind_group, &[]);
        if self.cube_count > 0 {
            pass.set_vertex_buffer(0, self.cube.vertices.slice(..));
            pass.set_vertex_buffer(1, self.velocity_cube_instances.buffer.slice(..));
            pass.set_index_buffer(self.cube.indices.slice(..), wgpu::IndexFormat::Uint32);
            pass.draw_indexed(0..self.cube.index_count, 0, 0..self.cube_count);
        }
        if self.sphere_count > 0 {
            pass.set_vertex_buffer(0, self.sphere.vertices.slice(..));
            pass.set_vertex_buffer(1, self.velocity_sphere_instances.buffer.slice(..));
            pass.set_index_buffer(self.sphere.indices.slice(..), wgpu::IndexFormat::Uint32);
            pass.draw_indexed(0..self.sphere.index_count, 0, 0..self.sphere_count);
        }
    }

    fn draw_batches(&self, pass: &mut wgpu::RenderPass<'_>) {
        if self.cube_count > 0 {
            pass.set_vertex_buffer(0, self.cube.vertices.slice(..));
            pass.set_index_buffer(self.cube.indices.slice(..), wgpu::IndexFormat::Uint32);
            if let Some(gpu) = self
                .gpu
                .as_ref()
                .filter(|_| self.gpu_active && self.gpu_cube_active())
            {
                pass.set_vertex_buffer(1, gpu.cube.visible.slice(..));
                pass.draw_indexed_indirect(&gpu.cube.indirect, 0);
            } else {
                pass.set_vertex_buffer(1, self.cube_instances.buffer.slice(..));
                pass.draw_indexed(0..self.cube.index_count, 0, 0..self.cube_count);
            }
        }
        if self.sphere_count > 0 {
            pass.set_vertex_buffer(0, self.sphere.vertices.slice(..));
            pass.set_index_buffer(self.sphere.indices.slice(..), wgpu::IndexFormat::Uint32);
            if let Some(gpu) = self
                .gpu
                .as_ref()
                .filter(|_| self.gpu_active && self.gpu_sphere_active())
            {
                pass.set_vertex_buffer(1, gpu.sphere.visible.slice(..));
                pass.draw_indexed_indirect(&gpu.sphere.indirect, 0);
            } else {
                pass.set_vertex_buffer(1, self.sphere_instances.buffer.slice(..));
                pass.draw_indexed(0..self.sphere.index_count, 0, 0..self.sphere_count);
            }
        }
    }

    fn gpu_cube_active(&self) -> bool {
        self.gpu.as_ref().is_some_and(|gpu| gpu.cube.active)
    }

    fn gpu_sphere_active(&self) -> bool {
        self.gpu.as_ref().is_some_and(|gpu| gpu.sphere.active)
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
        shadow.encode_caster_passes(encoder, frame.cascade_count, "oncraft-shadow", |pass, _| {
            self.encode_shadow_into(pass, shadow.pipeline());
        });
    }

    /// Draw the PBR cube/sphere batches into an already-open cascade pass.
    ///
    /// The caller has bound group 0 to the cascade light matrix. A shared CSM
    /// pass calls this first, then terrain and vegetation casters, so closed
    /// PBR meshes keep their front-face culling and cover the same layer.
    pub(crate) fn encode_shadow_into(
        &self,
        pass: &mut wgpu::RenderPass<'_>,
        pipeline: &wgpu::RenderPipeline,
    ) {
        pass.set_pipeline(pipeline);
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

    /// Draw the per-cascade PBR subset into an already-open shared CSM pass.
    ///
    /// [`Self::prepare_cascade_casters`] uploaded the visible cube/sphere
    /// instances for this cascade. Cube order still precedes sphere order, so
    /// the documented family/order guarantees are unchanged; only casters
    /// clearly outside the cascade were omitted.
    pub(crate) fn encode_shadow_cascade_into(
        &self,
        pass: &mut wgpu::RenderPass<'_>,
        pipeline: &wgpu::RenderPipeline,
        cascade: usize,
    ) {
        pass.set_pipeline(pipeline);
        let cube_count = self.shadow_cube_counts.get(cascade).copied().unwrap_or(0);
        if cube_count > 0 {
            pass.set_vertex_buffer(0, self.cube.vertices.slice(..));
            pass.set_vertex_buffer(1, self.shadow_cube_instances[cascade].buffer.slice(..));
            pass.set_index_buffer(self.cube.indices.slice(..), wgpu::IndexFormat::Uint32);
            pass.draw_indexed(0..self.cube.index_count, 0, 0..cube_count);
        }
        let sphere_count = self.shadow_sphere_counts.get(cascade).copied().unwrap_or(0);
        if sphere_count > 0 {
            pass.set_vertex_buffer(0, self.sphere.vertices.slice(..));
            pass.set_vertex_buffer(1, self.shadow_sphere_instances[cascade].buffer.slice(..));
            pass.set_index_buffer(self.sphere.indices.slice(..), wgpu::IndexFormat::Uint32);
            pass.draw_indexed(0..self.sphere.index_count, 0, 0..sphere_count);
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
    fn alpha_cutoff_uses_the_reserved_params_lane() {
        let opaque = Material::default().uniform();
        assert_eq!(0.0, opaque.params[3], "opaque path keeps params.w at zero");

        let tested = Material::default().with_alpha_cutoff(0.5).uniform();
        assert_eq!(0.5, tested.params[3]);
        let clamped = Material::default().with_alpha_cutoff(2.0).uniform();
        assert_eq!(1.0, clamped.params[3]);
        let negative = Material::default().with_alpha_cutoff(-1.0).uniform();
        assert_eq!(0.0, negative.params[3]);
    }

    #[test]
    fn velocity_instance_layout_matches_the_rust_struct() {
        assert_eq!(160, VELOCITY_INSTANCE_BYTES);
        assert_eq!(16, std::mem::align_of::<VelocityInstance>());
        assert_eq!(0, std::mem::offset_of!(VelocityInstance, model));
        assert_eq!(64, std::mem::offset_of!(VelocityInstance, prev_model));
        assert_eq!(128, std::mem::offset_of!(VelocityInstance, base_color));
        assert_eq!(144, std::mem::offset_of!(VelocityInstance, params));
        let layout = velocity_instance_layout();
        assert_eq!(VELOCITY_INSTANCE_BYTES as u64, layout.array_stride);
        assert_eq!(wgpu::VertexStepMode::Instance, layout.step_mode);
        let offsets: Vec<u64> = VELOCITY_INSTANCE_ATTRIBUTES
            .iter()
            .map(|attribute| attribute.offset)
            .collect();
        assert_eq!(vec![0, 16, 32, 48, 64, 80, 96, 112, 128, 144], offsets);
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
            shadow_strength: 1.0,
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
    fn gpu_culling_is_opt_in_and_keeps_the_cpu_default() {
        assert!(!PbrFrame::default().gpu_culling);
        assert!(!PbrFrame::new(DirectionalLight::default()).gpu_culling);
        assert!(!PbrFrame::with_draws(DirectionalLight::default(), Vec::new()).gpu_culling);
        assert!(PbrFrame::default().with_gpu_culling(true).gpu_culling);
    }

    #[test]
    fn occlusion_culling_is_opt_in_and_sanitizes_the_bias() {
        let default = PbrFrame::default();
        assert!(!default.occlusion_culling);
        assert!(!default.occlusion_reprojection);
        assert_eq!(DEFAULT_HIZ_DEPTH_BIAS, default.occlusion_depth_bias);
        let frame = PbrFrame::default()
            .with_occlusion_culling(true)
            .with_occlusion_reprojection(true)
            .with_occlusion_depth_bias(1.0);
        assert!(frame.occlusion_culling);
        assert!(frame.occlusion_reprojection);
        assert_eq!(crate::hiz::MAX_HIZ_DEPTH_BIAS, frame.occlusion_depth_bias);
        let sanitized = PbrFrame::default().with_occlusion_depth_bias(f32::NAN);
        assert_eq!(DEFAULT_HIZ_DEPTH_BIAS, sanitized.occlusion_depth_bias);
    }

    #[test]
    fn gpu_support_requires_compute_and_indirect() {
        let full = PbrGpuSupport {
            compute: true,
            indirect: true,
        };
        assert!(full.supported());
        assert_eq!(None, full.fallback_reason());
        assert_eq!(
            Some("adapter lacks compute shaders"),
            PbrGpuSupport {
                compute: false,
                indirect: true
            }
            .fallback_reason()
        );
        assert_eq!(
            Some("adapter lacks indirect draws"),
            PbrGpuSupport {
                compute: true,
                indirect: false
            }
            .fallback_reason()
        );
    }

    #[test]
    fn culling_uniform_layout_matches_the_wgsl_struct() {
        assert_eq!(144, std::mem::size_of::<PbrCullingUniform>());
        assert_eq!(16, std::mem::align_of::<PbrCullingUniform>());
        assert_eq!(0, std::mem::offset_of!(PbrCullingUniform, planes));
        assert_eq!(96, std::mem::offset_of!(PbrCullingUniform, params));
        assert_eq!(112, std::mem::offset_of!(PbrCullingUniform, eye));
        assert_eq!(128, std::mem::offset_of!(PbrCullingUniform, limits));
        assert_eq!(
            PBR_CULLING_UNIFORM_BYTES,
            std::mem::size_of::<PbrCullingUniform>()
        );

        let uniform = PbrCullingUniform::new(None, Vec3::new(1.0, 2.0, 3.0), true, 7, 36);
        assert_eq!([1.0, 2.0, 3.0, 1.0], uniform.eye);
        assert_eq!([0.0, f32::MAX, 1.0, 0.0], uniform.params);
        assert_eq!([7, 7, 36, 0], uniform.limits);
        assert_eq!([[0.0; 4]; 6], uniform.planes);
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
