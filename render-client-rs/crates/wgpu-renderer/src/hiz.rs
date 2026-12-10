//! Opt-in hierarchical-depth (Hi-Z) occlusion culling on top of the existing
//! GPU frustum cull.
//!
//! ## What it does
//!
//! The renderer keeps the last completed depth buffer alive in the frame depth
//! target. At the start of the next frame a compute pass reads that depth
//! texture through [`textureLoad`](https://www.w3.org/TR/WGSL/#textureload) and
//! builds a conservative max-depth pyramid:
//!
//! ```text
//! depth N x M  --2x2 max-->  mip0 ceil(N/2) x ceil(M/2)
//! mip0         --2x2 max-->  mip1 ceil(w/2)  x ceil(h/2)
//! ...                        until 1 x 1 (at most MAX_HIZ_LEVELS)
//! ```
//!
//! Every texel stores the maximum (farthest) depth of all covered source
//! texels, so a single fetch bounds a whole footprint. Odd and non-power-of-two
//! sizes are handled by `ceil` division and by ignoring source texels outside
//! the source rect.
//!
//! The vegetation and PBR GPU culls sample that pyramid for every candidate
//! whose padded box/sphere passes the frustum test. The projected box becomes a
//! conservative screen-space rect; the coarsest mip whose footprint stays at
//! or below two texels is selected, the footprint is padded by one texel, and
//! the candidate is culled only when its *nearest* depth is farther than the
//! summed maximum depth plus the sanitized depth bias (and plus a
//! sphere-radius depth margin). Because the pyramid stores maxima, a conservative
//! fetch can only under-cull, never over-cull.
//!
//! ## One-frame latency and camera reprojection
//!
//! The pyramid is built from the previous frame's depth and is one frame old.
//! With `occlusion_reprojection = false` it is only used when the un-jittered
//! camera view-projection is unchanged from the frame that produced that depth
//! (sub-pixel TAA jitter is ignored; the rect padding absorbs it). A moved
//! camera then reports `fallback_reason = Some("camera view changed")` for that
//! family and falls back to the exact frustum-only GPU path.
//!
//! With reprojection enabled, a moved camera still uses the pyramid. Each
//! candidate is first tested in the *previous* view that produced the depth
//! (previous screen rect, previous nearest depth vs the previous max-depth
//! footprint). The occluder depth at the previous footprint corners/centre is
//! then unprojected through the previous inverse view-projection and projected
//! into the current view. The candidate is culled only when it is also behind
//! the farthest of those reprojected depths. Invalid depth, an out-of-range
//! current depth, a point behind the current camera or a missing/non-invertible
//! matrix all return "visible".
//!
//! Reprojection assumes the previous occluder surface is still present; it is
//! opt-in, not a substitute for two-phase culling against the current frame's
//! depth.
//!
//! Zero or non-finite depth never culls: the shader treats a zero footprint
//! maximum as "no occluder" and ignores NaN in the reduction.
//!
//! ## Opt-in and fallback
//!
//! [`crate::vegetation::VegetationSettings::occlusion_culling`] and
//! [`crate::pbr::PbrFrame::occlusion_culling`] (both default `false`) select the
//! path and only take effect together with the family's `gpu_culling`. When the
//! adapter lacks compute shaders no Hi-Z resources at all are created, no extra
//! dispatch is recorded and [`HiZOcclusionStats::fallback_reason`] explains why.
//! Vegetation and PBR share one pyramid but keep separate counters:
//! vegetation writes stats slots 0/1, PBR writes 2/3.

use bytemuck::{Pod, Zeroable};
use glam::Mat4;

/// Largest mip count tracked by the uniform. A 32k-wide depth buffer still
/// needs only 15 halvings to reach 1x1.
pub const MAX_HIZ_LEVELS: usize = 16;

/// Compute workgroup edge in texels for the pyramid build.
pub const HIZ_BUILD_WORKGROUP: u32 = 8;

/// Byte size of [`HiZBuildUniform`].
pub const HIZ_BUILD_UNIFORM_BYTES: usize = 32;

/// Byte size of [`HiZOcclusionUniform`]: 16 level records (256), the depth and
/// current view-projections plus the inverse depth projection (192), and four
/// `vec4`s (64).
pub const HIZ_OCCLUSION_UNIFORM_BYTES: usize = MAX_HIZ_LEVELS * 16 + 3 * 64 + 4 * 16;

/// Default normalized-depth bias subtracted from the candidate's nearest depth.
pub const DEFAULT_HIZ_DEPTH_BIAS: f32 = 1.0e-4;

/// Largest accepted normalized-depth bias.
pub const MAX_HIZ_DEPTH_BIAS: f32 = 0.25;

/// Absolute per-element tolerance for the "camera did not move" gate.
pub const HIZ_VIEW_EPSILON: f32 = 1.0e-5;

/// Which depth buffer the pyramid was built from.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum HiZFrameSource {
    /// No pyramid was built for this frame.
    #[default]
    None,
    /// The previous completed frame's depth target.
    PreviousFrame,
}

impl HiZFrameSource {
    /// Stable diagnostic text.
    pub fn as_str(self) -> &'static str {
        match self {
            Self::None => "none",
            Self::PreviousFrame => "previous-frame",
        }
    }
}

/// What the adapter offers for the Hi-Z path.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct HiZSupport {
    /// Compute shaders can be created. Storage buffers and depth `textureLoad`
    /// are part of the same feature level, so no second flag is kept.
    pub compute: bool,
}

impl HiZSupport {
    pub fn supported(self) -> bool {
        self.compute
    }

    /// Stable diagnostic text for the fallback, or `None` when supported.
    pub fn fallback_reason(self) -> Option<&'static str> {
        if self.compute {
            None
        } else {
            Some("adapter lacks compute shaders")
        }
    }
}

/// Diagnostics for the opt-in Hi-Z path.
///
/// The configuration fields are live for the last prepared frame. Counters are
/// GPU atomics and are only filled by
/// [`crate::renderer::WgpuRenderer::read_hiz_occlusion_stats`]/probe readback;
/// production frames never read them back. Vegetation and PBR share one
/// pyramid but keep separate counters (`vegetation_*`, `pbr_*`); `tested` and
/// `culled` are their sums.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct HiZOcclusionStats {
    /// At least one family asked for Hi-Z occlusion this frame.
    pub requested: bool,
    /// The adapter can create the build pipelines.
    pub supported: bool,
    /// A pyramid was built and consumed by at least one family.
    pub active: bool,
    /// Why no requested path is available for this frame.
    pub fallback_reason: Option<&'static str>,
    /// The vegetation GPU cull asked for Hi-Z.
    pub vegetation_requested: bool,
    /// The vegetation cull shader consumed the pyramid this frame.
    pub vegetation_active: bool,
    /// Vegetation-specific fallback text.
    pub vegetation_fallback_reason: Option<&'static str>,
    /// The PBR instanced GPU cull asked for Hi-Z.
    pub pbr_requested: bool,
    /// The PBR cull shader consumed the pyramid this frame.
    pub pbr_active: bool,
    /// PBR-specific fallback text.
    pub pbr_fallback_reason: Option<&'static str>,
    /// At least one requesting family opted into camera reprojection.
    pub reprojection_requested: bool,
    /// A moved camera actually used reprojection this frame.
    pub reprojection_active: bool,
    /// The un-jittered camera view-projection changed since the depth frame.
    pub camera_moved: bool,
    /// Mip-0 width in texels.
    pub pyramid_width: u32,
    /// Mip-0 height in texels.
    pub pyramid_height: u32,
    /// Number of generated mip levels including mip 0.
    pub mip_count: u32,
    /// Which depth buffer the last pyramid came from.
    pub frame_source: HiZFrameSource,
    /// Total compute workgroups dispatched by the build passes.
    pub build_workgroups: u32,
    /// Vegetation-visible candidates that reached the Hi-Z test (last readback).
    pub tested: u32,
    /// Candidates the Hi-Z test rejected (last readback).
    pub culled: u32,
    /// Vegetation-specific tested counter (last readback).
    pub vegetation_tested: u32,
    /// Vegetation-specific culled counter (last readback).
    pub vegetation_culled: u32,
    /// PBR-specific tested counter (last readback).
    pub pbr_tested: u32,
    /// PBR-specific culled counter (last readback).
    pub pbr_culled: u32,
}

/// One generated mip level.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct HiZLevel {
    pub width: u32,
    pub height: u32,
    /// First texel index in the packed pyramid buffer.
    pub offset: u32,
}

/// Deterministic pyramid dimensions and packed texel offsets.
///
/// The layout only depends on the depth texture size. It is recomputed when the
/// frame size changes, which is also when the GPU buffers are reallocated; no
/// per-frame allocation happens.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct HiZPyramidLayout {
    depth_width: u32,
    depth_height: u32,
    levels: Vec<HiZLevel>,
}

impl HiZPyramidLayout {
    /// Build the 2x2-reduction chain for a depth buffer. Zero-sized input is
    /// treated as a single texel so the layout never contains an empty level.
    pub fn new(depth_width: u32, depth_height: u32) -> Self {
        let depth_width = depth_width.max(1);
        let depth_height = depth_height.max(1);
        let mut levels = Vec::new();
        let mut width = depth_width.div_ceil(2).max(1);
        let mut height = depth_height.div_ceil(2).max(1);
        let mut offset = 0u32;
        loop {
            let texels = width.saturating_mul(height);
            levels.push(HiZLevel {
                width,
                height,
                offset,
            });
            offset = offset.saturating_add(texels);
            if (width == 1 && height == 1) || levels.len() >= MAX_HIZ_LEVELS {
                break;
            }
            width = width.div_ceil(2).max(1);
            height = height.div_ceil(2).max(1);
        }
        Self {
            depth_width,
            depth_height,
            levels,
        }
    }

    pub fn depth_size(&self) -> [u32; 2] {
        [self.depth_width, self.depth_height]
    }

    pub fn levels(&self) -> &[HiZLevel] {
        &self.levels
    }

    pub fn level_count(&self) -> u32 {
        self.levels.len() as u32
    }

    /// Mip-0 dimensions.
    pub fn base_size(&self) -> [u32; 2] {
        self.levels
            .first()
            .map_or([1, 1], |level| [level.width, level.height])
    }

    /// Packed texel count across every level.
    pub fn total_texels(&self) -> u32 {
        self.levels.last().map_or(1, |level| {
            level.offset.saturating_add(level.width * level.height)
        })
    }

    pub fn buffer_bytes(&self) -> u64 {
        u64::from(self.total_texels()) * 4
    }
}

/// CPU reference for one 2x2 max-reduction step.
///
/// Mirrors `hiz_build.wgsl`: source texels outside `src_width`/`src_height` are
/// ignored, a zero destination texel is written when a footprint contains no
/// source texel, and NaN never wins a comparison (so it never culls).
pub fn reduce_max_2x2(
    src: &[f32],
    src_width: u32,
    src_height: u32,
    dst_width: u32,
    dst_height: u32,
) -> Vec<f32> {
    let dst_len = (dst_width as usize).saturating_mul(dst_height as usize);
    let mut dst = vec![0.0f32; dst_len];
    if src_width == 0 || src_height == 0 || dst_width == 0 || dst_height == 0 {
        return dst;
    }
    for y in 0..dst_height {
        for x in 0..dst_width {
            let mut maximum = 0.0f32;
            for dy in 0..2u32 {
                for dx in 0..2u32 {
                    let sx = (x * 2 + dx).min(src_width - 1);
                    let sy = (y * 2 + dy).min(src_height - 1);
                    let index = (sy as usize) * (src_width as usize) + sx as usize;
                    if let Some(value) = src.get(index) {
                        // NaN comparisons are false, so it is ignored.
                        if *value > maximum {
                            maximum = *value;
                        }
                    }
                }
            }
            dst[(y as usize) * (dst_width as usize) + x as usize] = maximum;
        }
    }
    dst
}

/// Conservative mip selection for a projected rect of `width` x `height`
/// pixels. Picks the coarsest level whose footprint stays at or below two
/// texels; mip 0 covers 2x2 source pixels, mip `n` covers `2^(n+1)`.
pub fn hiz_mip_for_rect(width_pixels: f32, height_pixels: f32, level_count: u32) -> u32 {
    let levels = level_count.max(1);
    if !width_pixels.is_finite() || !height_pixels.is_finite() {
        return 0;
    }
    let span = width_pixels.max(height_pixels).max(0.0);
    let mut level = 0u32;
    while level + 1 < levels {
        let covered = span / f32::exp2((level + 1) as f32);
        if covered <= 2.0 {
            break;
        }
        level += 1;
    }
    level.min(levels - 1)
}

/// Conservative CPU reference of the shader occlusion rule.
///
/// Returns `true` only when `nearest_depth` is strictly greater than the
/// maximum depth in the padded footprint plus `bias`. A zero footprint maximum
/// (invalid depth history) returns `false`.
pub fn hiz_occluded_cpu(
    layout: &HiZPyramidLayout,
    pyramid: &[f32],
    min_rect: [f32; 2],
    max_rect: [f32; 2],
    nearest_depth: f32,
    bias: f32,
) -> bool {
    if !nearest_depth.is_finite() || nearest_depth <= 0.0 {
        return false;
    }
    let level_index = hiz_mip_for_rect(
        max_rect[0] - min_rect[0],
        max_rect[1] - min_rect[1],
        layout.level_count(),
    ) as usize;
    let Some(level) = layout.levels().get(level_index) else {
        return false;
    };
    let scale = f32::exp2((level_index + 1) as f32);
    let x0 = (min_rect[0] / scale).floor().max(0.0) as u32;
    let y0 = (min_rect[1] / scale).floor().max(0.0) as u32;
    let x1 = ((max_rect[0] / scale).ceil() as u32)
        .saturating_add(1)
        .min(level.width.saturating_sub(1));
    let y1 = ((max_rect[1] / scale).ceil() as u32)
        .saturating_add(1)
        .min(level.height.saturating_sub(1));
    let mut maximum = 0.0f32;
    for y in y0..=y1 {
        for x in x0..=x1 {
            let index = level.offset as usize + (y as usize) * (level.width as usize) + x as usize;
            if let Some(value) = pyramid.get(index) {
                if *value > maximum {
                    maximum = *value;
                }
            }
        }
    }
    if maximum <= 0.0 {
        return false;
    }
    nearest_depth > maximum + bias.max(0.0)
}

/// One family's request for the shared Hi-Z pyramid.
///
/// Vegetation and the PBR instanced batches have independent opt-in flags and
/// depth biases but share the same previous-depth pyramid. `reproject` allows
/// the family to use the pyramid after the camera moved by reprojecting the
/// previous depth into the current view; when it is `false` a moved camera
/// falls back to the exact frustum-only path for that family.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub(crate) struct HiZFamily {
    /// The family asked for occlusion culling this frame.
    pub requested: bool,
    /// Normalized-depth bias (sanitized before use).
    pub depth_bias: f32,
    /// Use camera reprojection instead of the stale-camera fallback.
    pub reproject: bool,
}

impl HiZFamily {
    pub(crate) fn disabled() -> Self {
        Self {
            requested: false,
            depth_bias: DEFAULT_HIZ_DEPTH_BIAS,
            reproject: false,
        }
    }
}

/// Everything [`HiZRenderer::prepare`] needs for one frame.
#[derive(Clone, Copy, Debug)]
pub(crate) struct HiZFrameRequest {
    /// Opt-in state and bias for the vegetation GPU cull.
    pub vegetation: HiZFamily,
    /// Opt-in state and bias for the PBR GPU cull.
    pub pbr: HiZFamily,
    /// Un-jittered current camera matrix used for the "camera did not move"
    /// gate and for the stale-camera fallback.
    pub view_proj: Mat4,
    /// Actual matrix the current frame renders with (TAA jitter included).
    pub render_view_proj: Mat4,
}

/// Whether a candidate family can use the pyramid for this frame.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
struct HiZFamilyState {
    requested: bool,
    active: bool,
    reproject: bool,
    fallback_reason: Option<&'static str>,
}

/// Result of reprojecting one previous-depth sample into the current view.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct ReprojectedDepth {
    /// Current-view screen position in pixels (x right, y down).
    pub pixel: [f32; 2],
    /// Current-view normalized depth in `0..=1`.
    pub depth: f32,
}

/// Reconstruct a previous-view world point from a depth-buffer UV/depth pair
/// and project it with the current view-projection.
///
/// `previous_depth_uv` is in `0..=1` with the depth-texture convention (`y = 0`
/// is the top row). `previous_depth` is the normalized depth stored by the
/// DirectX-style projection used by the renderer. Returns `None` for invalid
/// depth (`0`, `1`, NaN, infinite), a non-invertible previous matrix, or a point
/// behind the current camera / outside the `0..=1` depth range. The reprojection
/// test never culls when this returns `None`.
pub fn reproject_depth_sample(
    previous_view_proj: Mat4,
    current_view_proj: Mat4,
    previous_depth_uv: [f32; 2],
    previous_depth: f32,
) -> Option<ReprojectedDepth> {
    if !previous_depth.is_finite() || !(0.0 < previous_depth && previous_depth < 1.0) {
        return None;
    }
    if !previous_depth_uv[0].is_finite() || !previous_depth_uv[1].is_finite() {
        return None;
    }
    let previous_inverse = previous_view_proj.inverse();
    if !previous_inverse.is_finite() {
        return None;
    }
    let ndc = glam::Vec3::new(
        previous_depth_uv[0] * 2.0 - 1.0,
        1.0 - previous_depth_uv[1] * 2.0,
        previous_depth,
    );
    let previous_clip = previous_inverse * ndc.extend(1.0);
    if !previous_clip.is_finite() || previous_clip.w.abs() <= 1.0e-6 {
        return None;
    }
    let world = previous_clip.truncate() / previous_clip.w;
    if !world.is_finite() {
        return None;
    }
    let current_clip = current_view_proj * world.extend(1.0);
    if !current_clip.is_finite() || current_clip.w <= 0.0 {
        return None;
    }
    let ndc_current = current_clip.truncate() / current_clip.w;
    let depth = ndc_current.z;
    if !depth.is_finite() || !(0.0 < depth && depth < 1.0) {
        return None;
    }
    Some(ReprojectedDepth {
        pixel: [ndc_current.x * 0.5 + 0.5, 0.5 - ndc_current.y * 0.5],
        depth,
    })
}

/// CPU reference of the shader's reprojected-occluder query.
///
/// The shader samples the padded previous footprint at its corners and centre
/// at `previous_max_depth`, maps each sample through the previous inverse
/// view-projection into the current view and returns the farthest current-view
/// depth. This helper does the same for tests. `None` means at least one
/// sample was invalid, so the candidate must stay visible.
pub fn reprojected_occluder_depth_cpu(
    previous_view_proj: Mat4,
    current_view_proj: Mat4,
    previous_min_px: [f32; 2],
    previous_max_px: [f32; 2],
    previous_depth_size: [f32; 2],
    previous_max_depth: f32,
) -> Option<f32> {
    if previous_depth_size[0] <= 0.0 || previous_depth_size[1] <= 0.0 {
        return None;
    }
    let samples = [
        previous_min_px,
        [previous_max_px[0], previous_min_px[1]],
        previous_max_px,
        [previous_min_px[0], previous_max_px[1]],
        [
            (previous_min_px[0] + previous_max_px[0]) * 0.5,
            (previous_min_px[1] + previous_max_px[1]) * 0.5,
        ],
    ];
    let mut farthest = 0.0f32;
    for pixel in samples {
        let sample = reproject_depth_sample(
            previous_view_proj,
            current_view_proj,
            [
                pixel[0] / previous_depth_size[0],
                pixel[1] / previous_depth_size[1],
            ],
            previous_max_depth,
        )?;
        farthest = farthest.max(sample.depth);
    }
    (farthest > 0.0).then_some(farthest)
}

/// Per-level compute uniform for `hiz_build.wgsl`.
#[repr(C)]
#[derive(Clone, Copy, Debug, Default, PartialEq, Pod, Zeroable)]
pub struct HiZBuildUniform {
    pub src_width: u32,
    pub src_height: u32,
    pub dst_width: u32,
    pub dst_height: u32,
    pub src_offset: u32,
    pub dst_offset: u32,
    /// `1` reads the depth texture, `0` reads the previous pyramid level.
    pub from_depth: u32,
    pub padding: u32,
}

/// Uniform consumed by the vegetation and PBR cull shaders at group 1.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct HiZOcclusionUniform {
    /// Per level: `x` width, `y` height, `z` packed texel offset, `w` unused.
    pub levels: [[u32; 4]; MAX_HIZ_LEVELS],
    /// The view-projection the pyramid's depth was rendered with.
    pub depth_view_proj: [[f32; 4]; 4],
    /// The view-projection of the frame that consumes the pyramid.
    pub current_view_proj: [[f32; 4]; 4],
    /// Inverse of [`Self::depth_view_proj`], used to reproject depth samples.
    pub depth_inv_view_proj: [[f32; 4]; 4],
    /// `x` depth bias, `y` reproject enabled, `z` camera moved, `w` enabled.
    pub params: [f32; 4],
    /// `x` depth width, `y` depth height, `z` level count, `w` unused.
    pub screen: [f32; 4],
    /// Unit camera forward of the depth camera.
    pub forward: [f32; 4],
    /// Unit camera forward of the current camera.
    pub current_forward: [f32; 4],
}

impl Default for HiZOcclusionUniform {
    fn default() -> Self {
        Self {
            levels: [[0; 4]; MAX_HIZ_LEVELS],
            depth_view_proj: Mat4::IDENTITY.to_cols_array_2d(),
            current_view_proj: Mat4::IDENTITY.to_cols_array_2d(),
            depth_inv_view_proj: Mat4::IDENTITY.to_cols_array_2d(),
            params: [0.0, 0.0, 0.0, 0.0],
            screen: [0.0, 0.0, 0.0, 0.0],
            forward: [0.0, 0.0, -1.0, 0.0],
            current_forward: [0.0, 0.0, -1.0, 0.0],
        }
    }
}

impl HiZOcclusionUniform {
    fn from_layout(
        layout: &HiZPyramidLayout,
        depth_view_proj: Mat4,
        current_view_proj: Mat4,
        enabled: bool,
        reproject: bool,
        camera_moved: bool,
        depth_bias: f32,
    ) -> Self {
        let mut levels = [[0u32; 4]; MAX_HIZ_LEVELS];
        for (index, level) in layout.levels().iter().enumerate().take(MAX_HIZ_LEVELS) {
            levels[index] = [level.width, level.height, level.offset, 0];
        }
        let forward = camera_forward(depth_view_proj);
        let current_forward = camera_forward(current_view_proj);
        let inverse = depth_view_proj.inverse();
        Self {
            levels,
            depth_view_proj: depth_view_proj.to_cols_array_2d(),
            current_view_proj: current_view_proj.to_cols_array_2d(),
            depth_inv_view_proj: if inverse.is_finite() {
                inverse.to_cols_array_2d()
            } else {
                Mat4::IDENTITY.to_cols_array_2d()
            },
            params: [
                sanitize_depth_bias(depth_bias),
                f32::from(u8::from(reproject)),
                f32::from(u8::from(camera_moved)),
                f32::from(u8::from(enabled)),
            ],
            screen: [
                layout.depth_size()[0] as f32,
                layout.depth_size()[1] as f32,
                layout.level_count() as f32,
                0.0,
            ],
            forward: [forward.x, forward.y, forward.z, 0.0],
            current_forward: [current_forward.x, current_forward.y, current_forward.z, 0.0],
        }
    }
}

/// Unit camera forward reconstructed from a camera-relative view-projection.
/// Falls back to `-Z` when the matrix is not invertible.
pub fn camera_forward(view_proj: Mat4) -> glam::Vec3 {
    let inverse = view_proj.inverse();
    if !inverse.is_finite() {
        return glam::Vec3::NEG_Z;
    }
    let near = inverse.project_point3(glam::Vec3::new(0.0, 0.0, 0.0));
    let far = inverse.project_point3(glam::Vec3::new(0.0, 0.0, 1.0));
    let direction = far - near;
    if direction.is_finite() && direction.length_squared() > 1e-12 {
        direction.normalize()
    } else {
        glam::Vec3::NEG_Z
    }
}

/// Clamp a caller-supplied normalized-depth bias to the accepted range.
/// Non-finite input falls back to [`DEFAULT_HIZ_DEPTH_BIAS`].
pub fn sanitize_depth_bias(bias: f32) -> f32 {
    if bias.is_finite() {
        bias.clamp(0.0, MAX_HIZ_DEPTH_BIAS)
    } else {
        DEFAULT_HIZ_DEPTH_BIAS
    }
}

/// GPU resources for the pyramid and the per-family occlusion bind groups.
pub(crate) struct HiZRenderer {
    support: HiZSupport,
    requested: bool,
    active: bool,
    fallback_reason: Option<&'static str>,
    vegetation: HiZFamilyState,
    pbr: HiZFamilyState,
    reprojection_requested: bool,
    reprojection_active: bool,
    camera_moved: bool,
    layout: Option<HiZPyramidLayout>,
    build_bgl: Option<wgpu::BindGroupLayout>,
    culling_bgl: Option<wgpu::BindGroupLayout>,
    build_pipeline: Option<wgpu::ComputePipeline>,
    level_uniforms: Vec<wgpu::Buffer>,
    level_bind_groups: Vec<wgpu::BindGroup>,
    pyramid: Option<wgpu::Buffer>,
    stats: Option<wgpu::Buffer>,
    vegetation_uniform: Option<wgpu::Buffer>,
    vegetation_bind_group: Option<wgpu::BindGroup>,
    pbr_uniform: Option<wgpu::Buffer>,
    pbr_bind_group: Option<wgpu::BindGroup>,
    build_pending: bool,
    history_valid: bool,
    gate_view_proj: Option<Mat4>,
    gate_render_view_proj: Option<Mat4>,
    build_workgroups: u32,
    last_vegetation_tested: u32,
    last_vegetation_culled: u32,
    last_pbr_tested: u32,
    last_pbr_culled: u32,
    fallback_logged: bool,
}

impl HiZRenderer {
    pub(crate) fn new(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        support: HiZSupport,
        depth_view: &wgpu::TextureView,
        size: [u32; 2],
    ) -> Self {
        let mut renderer = Self {
            support,
            requested: false,
            active: false,
            fallback_reason: support.fallback_reason(),
            vegetation: HiZFamilyState::default(),
            pbr: HiZFamilyState::default(),
            reprojection_requested: false,
            reprojection_active: false,
            camera_moved: false,
            layout: None,
            build_bgl: None,
            culling_bgl: None,
            build_pipeline: None,
            level_uniforms: Vec::new(),
            level_bind_groups: Vec::new(),
            pyramid: None,
            stats: None,
            vegetation_uniform: None,
            vegetation_bind_group: None,
            pbr_uniform: None,
            pbr_bind_group: None,
            build_pending: false,
            history_valid: false,
            gate_view_proj: None,
            gate_render_view_proj: None,
            build_workgroups: 0,
            last_vegetation_tested: 0,
            last_vegetation_culled: 0,
            last_pbr_tested: 0,
            last_pbr_culled: 0,
            fallback_logged: false,
        };
        if !support.supported() {
            return renderer;
        }
        renderer.create_pipelines(device);
        renderer.rebuild(device, queue, depth_view, size);
        renderer
    }

    fn create_pipelines(&mut self, device: &wgpu::Device) {
        let build_bgl = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-hiz-build-bgl"),
            entries: &[
                wgpu::BindGroupLayoutEntry {
                    binding: 0,
                    visibility: wgpu::ShaderStages::COMPUTE,
                    ty: wgpu::BindingType::Buffer {
                        ty: wgpu::BufferBindingType::Uniform,
                        has_dynamic_offset: false,
                        min_binding_size: wgpu::BufferSize::new(HIZ_BUILD_UNIFORM_BYTES as u64),
                    },
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 1,
                    visibility: wgpu::ShaderStages::COMPUTE,
                    ty: wgpu::BindingType::Texture {
                        sample_type: wgpu::TextureSampleType::Depth,
                        view_dimension: wgpu::TextureViewDimension::D2,
                        multisampled: false,
                    },
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 2,
                    visibility: wgpu::ShaderStages::COMPUTE,
                    ty: wgpu::BindingType::Buffer {
                        ty: wgpu::BufferBindingType::Storage { read_only: false },
                        has_dynamic_offset: false,
                        min_binding_size: wgpu::BufferSize::new(4),
                    },
                    count: None,
                },
            ],
        });
        let culling_bgl = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-hiz-occlusion-bgl"),
            entries: &[
                wgpu::BindGroupLayoutEntry {
                    binding: 0,
                    visibility: wgpu::ShaderStages::COMPUTE,
                    ty: wgpu::BindingType::Buffer {
                        ty: wgpu::BufferBindingType::Uniform,
                        has_dynamic_offset: false,
                        min_binding_size: wgpu::BufferSize::new(HIZ_OCCLUSION_UNIFORM_BYTES as u64),
                    },
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 1,
                    visibility: wgpu::ShaderStages::COMPUTE,
                    ty: wgpu::BindingType::Buffer {
                        ty: wgpu::BufferBindingType::Storage { read_only: true },
                        has_dynamic_offset: false,
                        min_binding_size: wgpu::BufferSize::new(4),
                    },
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 2,
                    visibility: wgpu::ShaderStages::COMPUTE,
                    ty: wgpu::BindingType::Buffer {
                        ty: wgpu::BufferBindingType::Storage { read_only: false },
                        has_dynamic_offset: false,
                        min_binding_size: wgpu::BufferSize::new(16),
                    },
                    count: None,
                },
            ],
        });
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-hiz-build-layout"),
            bind_group_layouts: &[Some(&build_bgl)],
            immediate_size: 0,
        });
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("oncraft-hiz-build-shader"),
            source: wgpu::ShaderSource::Wgsl(include_str!("shaders/hiz_build.wgsl").into()),
        });
        let build_pipeline = device.create_compute_pipeline(&wgpu::ComputePipelineDescriptor {
            label: Some("oncraft-hiz-build"),
            layout: Some(&pipeline_layout),
            module: &shader,
            entry_point: Some("build_level"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            cache: None,
        });
        self.build_bgl = Some(build_bgl);
        self.culling_bgl = Some(culling_bgl);
        self.build_pipeline = Some(build_pipeline);
    }

    fn rebuild(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        depth_view: &wgpu::TextureView,
        size: [u32; 2],
    ) {
        let Some(build_bgl) = self.build_bgl.as_ref() else {
            return;
        };
        let Some(culling_bgl) = self.culling_bgl.as_ref() else {
            return;
        };
        let layout = HiZPyramidLayout::new(size[0], size[1]);
        let pyramid = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-hiz-pyramid"),
            size: layout.buffer_bytes().max(4),
            usage: wgpu::BufferUsages::STORAGE | wgpu::BufferUsages::COPY_SRC,
            mapped_at_creation: false,
        });
        let stats = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-hiz-stats"),
            size: 16,
            usage: wgpu::BufferUsages::STORAGE
                | wgpu::BufferUsages::COPY_SRC
                | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        let uniform = |label: &'static str| {
            let buffer = device.create_buffer(&wgpu::BufferDescriptor {
                label: Some(label),
                size: HIZ_OCCLUSION_UNIFORM_BYTES as u64,
                usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
                mapped_at_creation: false,
            });
            queue.write_buffer(
                &buffer,
                0,
                bytemuck::bytes_of(&HiZOcclusionUniform::from_layout(
                    &layout,
                    Mat4::IDENTITY,
                    Mat4::IDENTITY,
                    false,
                    false,
                    false,
                    DEFAULT_HIZ_DEPTH_BIAS,
                )),
            );
            buffer
        };
        let vegetation_uniform = uniform("oncraft-hiz-vegetation-uniform");
        let pbr_uniform = uniform("oncraft-hiz-pbr-uniform");

        let mut level_uniforms = Vec::with_capacity(layout.levels().len());
        let mut level_bind_groups = Vec::with_capacity(layout.levels().len());
        for (index, level) in layout.levels().iter().enumerate() {
            let (src_width, src_height, src_offset) = if index == 0 {
                (layout.depth_size()[0], layout.depth_size()[1], 0)
            } else {
                let previous = layout.levels()[index - 1];
                (previous.width, previous.height, previous.offset)
            };
            let uniform = device.create_buffer(&wgpu::BufferDescriptor {
                label: Some("oncraft-hiz-build-uniform"),
                size: HIZ_BUILD_UNIFORM_BYTES as u64,
                usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
                mapped_at_creation: false,
            });
            queue.write_buffer(
                &uniform,
                0,
                bytemuck::bytes_of(&HiZBuildUniform {
                    src_width,
                    src_height,
                    dst_width: level.width,
                    dst_height: level.height,
                    src_offset,
                    dst_offset: level.offset,
                    from_depth: u32::from(index == 0),
                    padding: 0,
                }),
            );
            let bind_group = device.create_bind_group(&wgpu::BindGroupDescriptor {
                label: Some("oncraft-hiz-build-bg"),
                layout: build_bgl,
                entries: &[
                    wgpu::BindGroupEntry {
                        binding: 0,
                        resource: uniform.as_entire_binding(),
                    },
                    wgpu::BindGroupEntry {
                        binding: 1,
                        resource: wgpu::BindingResource::TextureView(depth_view),
                    },
                    wgpu::BindGroupEntry {
                        binding: 2,
                        resource: pyramid.as_entire_binding(),
                    },
                ],
            });
            level_uniforms.push(uniform);
            level_bind_groups.push(bind_group);
        }
        let bind_group = |label: &'static str, uniform: &wgpu::Buffer| {
            device.create_bind_group(&wgpu::BindGroupDescriptor {
                label: Some(label),
                layout: culling_bgl,
                entries: &[
                    wgpu::BindGroupEntry {
                        binding: 0,
                        resource: uniform.as_entire_binding(),
                    },
                    wgpu::BindGroupEntry {
                        binding: 1,
                        resource: pyramid.as_entire_binding(),
                    },
                    wgpu::BindGroupEntry {
                        binding: 2,
                        resource: stats.as_entire_binding(),
                    },
                ],
            })
        };
        let vegetation_bind_group = bind_group("oncraft-hiz-vegetation-bg", &vegetation_uniform);
        let pbr_bind_group = bind_group("oncraft-hiz-pbr-bg", &pbr_uniform);
        self.layout = Some(layout);
        self.pyramid = Some(pyramid);
        self.stats = Some(stats);
        self.vegetation_uniform = Some(vegetation_uniform);
        self.vegetation_bind_group = Some(vegetation_bind_group);
        self.pbr_uniform = Some(pbr_uniform);
        self.pbr_bind_group = Some(pbr_bind_group);
        self.level_uniforms = level_uniforms;
        self.level_bind_groups = level_bind_groups;
        self.history_valid = false;
        self.gate_view_proj = None;
        self.gate_render_view_proj = None;
        self.build_pending = false;
        self.build_workgroups = 0;
    }

    /// Whether the Hi-Z cull group-1 layout exists. `None` when the adapter
    /// lacks compute, in which case vegetation and PBR keep the CPU path.
    pub(crate) fn bind_group_layout(&self) -> Option<&wgpu::BindGroupLayout> {
        self.culling_bgl.as_ref()
    }

    /// Group-1 bind group for the vegetation cull pipeline.
    pub(crate) fn vegetation_bind_group(&self) -> Option<&wgpu::BindGroup> {
        self.vegetation_bind_group.as_ref()
    }

    /// Group-1 bind group for the PBR cull pipelines.
    pub(crate) fn pbr_bind_group(&self) -> Option<&wgpu::BindGroup> {
        self.pbr_bind_group.as_ref()
    }

    /// Prepare the shared pyramid for this frame.
    ///
    /// `request.view_proj` is the un-jittered camera projection used for the
    /// stability gate, `request.render_view_proj` is the (possibly TAA-jittered)
    /// matrix the current frame renders with. The previous frame's render
    /// matrix is kept from [`Self::finish_frame`] and used as the depth camera
    /// for reprojection.
    pub(crate) fn prepare(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        depth_view: &wgpu::TextureView,
        size: [u32; 2],
        request: &HiZFrameRequest,
    ) {
        self.requested = request.vegetation.requested || request.pbr.requested;
        self.reprojection_requested = (request.vegetation.requested
            && request.vegetation.reproject)
            || (request.pbr.requested && request.pbr.reproject);
        self.active = false;
        self.reprojection_active = false;
        self.camera_moved = false;
        self.vegetation = HiZFamilyState::default();
        self.pbr = HiZFamilyState::default();
        self.build_pending = false;
        self.build_workgroups = 0;
        if !self.support.supported() {
            self.fallback_reason = self.support.fallback_reason();
            if self.requested && !self.fallback_logged {
                eprintln!(
                    "Hi-Z occlusion unavailable: {}; using the frustum-only/CPU path",
                    self.fallback_reason
                        .unwrap_or("compute shader support missing")
                );
                self.fallback_logged = true;
            }
            // Every requested family reports the capability failure.
            self.vegetation = HiZFamilyState {
                requested: request.vegetation.requested,
                active: false,
                reproject: false,
                fallback_reason: if request.vegetation.requested {
                    self.fallback_reason
                } else {
                    None
                },
            };
            self.pbr = HiZFamilyState {
                requested: request.pbr.requested,
                active: false,
                reproject: false,
                fallback_reason: if request.pbr.requested {
                    self.fallback_reason
                } else {
                    None
                },
            };
            return;
        }
        self.fallback_reason = None;
        let needs_rebuild = self
            .layout
            .as_ref()
            .is_none_or(|layout| layout.depth_size() != [size[0].max(1), size[1].max(1)]);
        if needs_rebuild {
            self.rebuild(device, queue, depth_view, size);
        }
        let camera_moved = self.history_valid
            && self
                .gate_view_proj
                .is_some_and(|previous| !view_proj_matches(previous, request.view_proj));
        self.camera_moved = camera_moved;
        let depth_view_proj = self
            .gate_render_view_proj
            .unwrap_or(request.render_view_proj);
        let reprojection_ready = matrices_usable(
            depth_view_proj,
            request.render_view_proj,
            self.gate_render_view_proj,
        );
        self.vegetation = plan_family(
            request.vegetation,
            self.history_valid,
            camera_moved,
            reprojection_ready,
        );
        self.pbr = plan_family(
            request.pbr,
            self.history_valid,
            camera_moved,
            reprojection_ready,
        );
        self.active = self.vegetation.active || self.pbr.active;
        self.reprojection_active = (self.vegetation.active && self.vegetation.reproject)
            || (self.pbr.active && self.pbr.reproject);
        self.fallback_reason = if self.active {
            None
        } else {
            self.vegetation.fallback_reason.or(self.pbr.fallback_reason)
        };
        let Some(layout) = self.layout.as_ref() else {
            self.active = false;
            return;
        };
        let write_uniform = |uniform: Option<&wgpu::Buffer>, state: &HiZFamilyState, bias: f32| {
            if let Some(uniform) = uniform {
                queue.write_buffer(
                    uniform,
                    0,
                    bytemuck::bytes_of(&HiZOcclusionUniform::from_layout(
                        layout,
                        depth_view_proj,
                        request.render_view_proj,
                        state.active,
                        state.active && state.reproject,
                        camera_moved,
                        bias,
                    )),
                );
            }
        };
        write_uniform(
            self.vegetation_uniform.as_ref(),
            &self.vegetation,
            request.vegetation.depth_bias,
        );
        write_uniform(self.pbr_uniform.as_ref(), &self.pbr, request.pbr.depth_bias);
        if let Some(stats) = self.stats.as_ref() {
            // Atomic counters belong to one frame. The write is ordered before
            // the submitted encoder, so every candidate pass sees zeros.
            queue.write_buffer(stats, 0, bytemuck::bytes_of(&[0u32; 4]));
        }
        if self.active {
            self.build_pending = true;
            self.build_workgroups = layout
                .levels()
                .iter()
                .map(|level| {
                    level.width.div_ceil(HIZ_BUILD_WORKGROUP)
                        * level.height.div_ceil(HIZ_BUILD_WORKGROUP)
                })
                .sum();
        }
    }

    /// Encode one compute pass per mip, coarse levels last. Separate passes
    /// give wgpu an explicit storage-buffer barrier between levels.
    pub(crate) fn encode(&mut self, encoder: &mut wgpu::CommandEncoder) {
        if !self.build_pending {
            return;
        }
        let Some(pipeline) = self.build_pipeline.as_ref() else {
            return;
        };
        let Some(layout) = self.layout.as_ref() else {
            return;
        };
        for (index, level) in layout.levels().iter().enumerate() {
            let Some(bind_group) = self.level_bind_groups.get(index) else {
                continue;
            };
            let mut pass = encoder.begin_compute_pass(&wgpu::ComputePassDescriptor {
                label: Some("oncraft-hiz-build"),
                timestamp_writes: None,
            });
            pass.set_pipeline(pipeline);
            pass.set_bind_group(0, bind_group, &[]);
            pass.dispatch_workgroups(
                level.width.div_ceil(HIZ_BUILD_WORKGROUP),
                level.height.div_ceil(HIZ_BUILD_WORKGROUP),
                1,
            );
        }
        self.build_pending = false;
    }

    /// Record the camera whose depth the completed frame left in the target.
    /// The next frame may build a pyramid from it when the view is unchanged,
    /// or reproject it into a moved view when the family opts in.
    pub(crate) fn finish_frame(&mut self, view_proj: Mat4, render_view_proj: Mat4) {
        if self.support.supported() {
            self.history_valid = true;
            self.gate_view_proj = Some(view_proj);
            self.gate_render_view_proj = Some(render_view_proj);
        }
    }

    pub(crate) fn invalidate_history(&mut self) {
        self.history_valid = false;
        self.gate_view_proj = None;
        self.gate_render_view_proj = None;
        self.build_pending = false;
    }

    pub(crate) fn stats(&self) -> HiZOcclusionStats {
        let tested = self
            .last_vegetation_tested
            .saturating_add(self.last_pbr_tested);
        let culled = self
            .last_vegetation_culled
            .saturating_add(self.last_pbr_culled);
        HiZOcclusionStats {
            requested: self.requested,
            supported: self.support.supported(),
            active: self.active,
            fallback_reason: self.fallback_reason,
            vegetation_requested: self.vegetation.requested,
            vegetation_active: self.vegetation.active,
            vegetation_fallback_reason: self.vegetation.fallback_reason,
            pbr_requested: self.pbr.requested,
            pbr_active: self.pbr.active,
            pbr_fallback_reason: self.pbr.fallback_reason,
            reprojection_requested: self.reprojection_requested,
            reprojection_active: self.reprojection_active,
            camera_moved: self.camera_moved,
            pyramid_width: self
                .layout
                .as_ref()
                .map_or(0, |layout| layout.base_size()[0]),
            pyramid_height: self
                .layout
                .as_ref()
                .map_or(0, |layout| layout.base_size()[1]),
            mip_count: self
                .layout
                .as_ref()
                .map_or(0, HiZPyramidLayout::level_count),
            frame_source: if self.active {
                HiZFrameSource::PreviousFrame
            } else {
                HiZFrameSource::None
            },
            build_workgroups: self.build_workgroups,
            tested,
            culled,
            vegetation_tested: self.last_vegetation_tested,
            vegetation_culled: self.last_vegetation_culled,
            pbr_tested: self.last_pbr_tested,
            pbr_culled: self.last_pbr_culled,
        }
    }

    /// Debug/probe readback of the GPU atomic counters in the order
    /// `[vegetation tested, vegetation culled, PBR tested, PBR culled]`.
    /// Production never calls this. The returned values also become the
    /// per-family counters of [`Self::stats`].
    pub(crate) fn read_stats(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
    ) -> Option<[u32; 4]> {
        let stats = self.stats.as_ref()?;
        let bytes = read_buffer_bytes(device, queue, stats, 0, 16)?;
        let counters: [u32; 4] = bytemuck::pod_read_unaligned(&bytes);
        self.last_vegetation_tested = counters[0];
        self.last_vegetation_culled = counters[1];
        self.last_pbr_tested = counters[2];
        self.last_pbr_culled = counters[3];
        Some(counters)
    }
}

fn plan_family(
    family: HiZFamily,
    history_valid: bool,
    camera_moved: bool,
    reprojection_ready: bool,
) -> HiZFamilyState {
    if !family.requested {
        return HiZFamilyState::default();
    }
    if !history_valid {
        return HiZFamilyState {
            requested: true,
            active: false,
            reproject: false,
            fallback_reason: Some("no depth history"),
        };
    }
    if !camera_moved {
        return HiZFamilyState {
            requested: true,
            active: true,
            reproject: false,
            fallback_reason: None,
        };
    }
    if family.reproject {
        return if reprojection_ready {
            HiZFamilyState {
                requested: true,
                active: true,
                reproject: true,
                fallback_reason: None,
            }
        } else {
            HiZFamilyState {
                requested: true,
                active: false,
                reproject: false,
                fallback_reason: Some("camera reprojection unavailable"),
            }
        };
    }
    HiZFamilyState {
        requested: true,
        active: false,
        reproject: false,
        fallback_reason: Some("camera view changed"),
    }
}

/// Reprojection needs both camera matrices and the recorded depth matrix to be
/// finite and invertible. Anything else keeps the family on frustum-only.
fn matrices_usable(depth_view_proj: Mat4, current_view_proj: Mat4, recorded: Option<Mat4>) -> bool {
    depth_view_proj.is_finite()
        && current_view_proj.is_finite()
        && recorded.is_some_and(|matrix| matrix.is_finite())
        && depth_view_proj.inverse().is_finite()
        && current_view_proj.inverse().is_finite()
}

fn view_proj_matches(left: Mat4, right: Mat4) -> bool {
    let left = left.to_cols_array();
    let right = right.to_cols_array();
    left.iter()
        .zip(right.iter())
        .all(|(left, right)| (left - right).abs() <= HIZ_VIEW_EPSILON)
}

fn read_buffer_bytes(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    buffer: &wgpu::Buffer,
    offset: u64,
    size: u64,
) -> Option<Vec<u8>> {
    let staging = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-hiz-readback"),
        size: size.max(4),
        usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ,
        mapped_at_creation: false,
    });
    let mut encoder = device.create_command_encoder(&wgpu::CommandEncoderDescriptor {
        label: Some("oncraft-hiz-readback"),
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pyramid_dimensions_halve_until_one_texel() {
        let layout = HiZPyramidLayout::new(640, 480);
        assert_eq!([320, 240], layout.base_size());
        assert_eq!([640, 480], layout.depth_size());
        let dims: Vec<[u32; 2]> = layout
            .levels()
            .iter()
            .map(|level| [level.width, level.height])
            .collect();
        assert_eq!(
            vec![
                [320, 240],
                [160, 120],
                [80, 60],
                [40, 30],
                [20, 15],
                [10, 8],
                [5, 4],
                [3, 2],
                [2, 1],
                [1, 1],
            ],
            dims
        );
        assert_eq!(10, layout.level_count());
        let last = layout.levels().last().expect("last level");
        assert_eq!(
            layout.total_texels(),
            last.offset + last.width * last.height
        );
        assert_eq!(u64::from(layout.total_texels()) * 4, layout.buffer_bytes());
    }

    #[test]
    fn odd_and_non_power_of_two_sizes_ceil() {
        let layout = HiZPyramidLayout::new(1, 1);
        assert_eq!([1, 1], layout.base_size());
        assert_eq!(1, layout.level_count());
        let layout = HiZPyramidLayout::new(3, 5);
        assert_eq!([2, 3], layout.base_size());
        assert_eq!(
            vec![[2, 3], [1, 2], [1, 1]],
            layout
                .levels()
                .iter()
                .map(|level| [level.width, level.height])
                .collect::<Vec<_>>()
        );
        let layout = HiZPyramidLayout::new(1279, 719);
        assert_eq!([640, 360], layout.base_size());
        assert_eq!(11, layout.level_count());
        assert_eq!([1, 1], {
            let last = layout.levels().last().expect("level");
            [last.width, last.height]
        });
        // Zero-sized input is clamped to one texel, never an empty layout.
        let layout = HiZPyramidLayout::new(0, 0);
        assert_eq!([1, 1], layout.base_size());
        assert_eq!(1, layout.total_texels());
    }

    #[test]
    fn levels_are_capped_deterministically() {
        let layout = HiZPyramidLayout::new(65_535, 65_535);
        assert_eq!(MAX_HIZ_LEVELS as u32, layout.level_count());
        let offsets: Vec<u32> = layout.levels().iter().map(|level| level.offset).collect();
        assert!(offsets.windows(2).all(|pair| pair[0] < pair[1]));
    }

    #[test]
    fn two_by_two_max_reduction_covers_odd_edges() {
        let src = [
            0.1, 0.4, 0.2, //
            0.3, 0.9, 0.5, //
            0.2, 0.1, 0.6,
        ];
        let dst = reduce_max_2x2(&src, 3, 3, 2, 2);
        // The odd right/bottom edges reuse the last valid texel, so every
        // destination texel still gets the maximum of its covered texels.
        assert_eq!(vec![0.9, 0.5, 0.2, 0.6], dst);
    }

    #[test]
    fn reduction_ignores_nan_and_invalid_depth() {
        let src = [f32::NAN, 0.0, 0.5, f32::INFINITY];
        let dst = reduce_max_2x2(&src, 2, 2, 1, 1);
        assert_eq!(vec![f32::INFINITY], dst);
        let src = [f32::NAN, 0.0, 0.0, f32::NAN];
        let dst = reduce_max_2x2(&src, 2, 2, 1, 1);
        assert_eq!(vec![0.0], dst, "NaN never wins and zero stays zero");
        let empty = reduce_max_2x2(&[], 0, 0, 1, 1);
        assert_eq!(vec![0.0], empty);
    }

    #[test]
    fn chained_reduction_matches_direct_max() {
        let width = 7u32;
        let height = 5u32;
        let src: Vec<f32> = (0..width * height)
            .map(|index| (index as f32 * 0.013).sin().abs())
            .collect();
        let layout = HiZPyramidLayout::new(width, height);
        let mut pyramid = Vec::new();
        let mut previous = src.clone();
        let mut previous_size = [width, height];
        for level in layout.levels() {
            let next = reduce_max_2x2(
                &previous,
                previous_size[0],
                previous_size[1],
                level.width,
                level.height,
            );
            pyramid.extend_from_slice(&next);
            previous = next;
            previous_size = [level.width, level.height];
        }
        assert_eq!(layout.total_texels() as usize, pyramid.len());
        let global_max = src.iter().copied().fold(0.0f32, f32::max);
        let root = layout.levels().last().expect("root");
        assert_eq!(
            global_max, pyramid[root.offset as usize],
            "the 1x1 root is the maximum of the whole depth buffer"
        );
    }

    #[test]
    fn mip_selection_uses_coarsest_two_texel_footprint() {
        // 640x480 -> 10 levels.
        assert_eq!(0, hiz_mip_for_rect(1.0, 1.0, 10));
        assert_eq!(0, hiz_mip_for_rect(4.0, 4.0, 10));
        assert_eq!(1, hiz_mip_for_rect(8.0, 8.0, 10));
        assert_eq!(2, hiz_mip_for_rect(16.0, 16.0, 10));
        assert_eq!(9, hiz_mip_for_rect(4096.0, 4096.0, 10));
        assert_eq!(0, hiz_mip_for_rect(f32::NAN, 1.0, 10));
    }

    #[test]
    fn conservative_rule_uses_the_padded_maximum() {
        let layout = HiZPyramidLayout::new(4, 4);
        // mip0 is 2x2, mip1 is 1x1.
        let mut pyramid = vec![0.0f32; layout.total_texels() as usize];
        // mip0: [0.2, 0.4, 0.6, 0.8], root: 0.8.
        pyramid[0] = 0.2;
        pyramid[1] = 0.4;
        pyramid[2] = 0.6;
        pyramid[3] = 0.8;
        let root = layout.levels()[1];
        pyramid[root.offset as usize] = 0.8;
        // Full-screen rect selects mip1 (1x1) and sees 0.8.
        assert!(!hiz_occluded_cpu(
            &layout,
            &pyramid,
            [0.0, 0.0],
            [4.0, 4.0],
            0.7,
            0.0,
        ));
        assert!(hiz_occluded_cpu(
            &layout,
            &pyramid,
            [0.0, 0.0],
            [4.0, 4.0],
            0.9,
            0.0,
        ));
        // Small rect selects mip0. The padded footprint still includes the
        // neighbouring 0.8 texel, so a 0.7 candidate is not culled.
        assert!(!hiz_occluded_cpu(
            &layout,
            &pyramid,
            [0.0, 0.0],
            [2.0, 2.0],
            0.7,
            0.0,
        ));
        assert!(hiz_occluded_cpu(
            &layout,
            &pyramid,
            [0.0, 0.0],
            [2.0, 2.0],
            0.9,
            0.05,
        ));
        // Zero depth never culls.
        let zero = vec![0.0f32; pyramid.len()];
        assert!(!hiz_occluded_cpu(
            &layout,
            &zero,
            [0.0, 0.0],
            [4.0, 4.0],
            0.99,
            0.0,
        ));
    }

    #[test]
    fn family_planner_reports_the_fallback_reason() {
        let requested = HiZFamily {
            requested: true,
            depth_bias: 1.0e-4,
            reproject: false,
        };
        assert_eq!(
            HiZFamilyState::default(),
            plan_family(HiZFamily::disabled(), true, false, true)
        );
        let no_history = plan_family(requested, false, false, true);
        assert!(!no_history.active);
        assert_eq!(Some("no depth history"), no_history.fallback_reason);
        let stable = plan_family(requested, true, false, false);
        assert!(stable.active);
        assert_eq!(None, stable.fallback_reason);
        let moved = plan_family(requested, true, true, true);
        assert!(!moved.active);
        assert_eq!(Some("camera view changed"), moved.fallback_reason);
        let reprojected = plan_family(
            HiZFamily {
                reproject: true,
                ..requested
            },
            true,
            true,
            true,
        );
        assert!(reprojected.active);
        assert!(reprojected.reproject);
        let unavailable = plan_family(
            HiZFamily {
                reproject: true,
                ..requested
            },
            true,
            true,
            false,
        );
        assert!(!unavailable.active);
        assert_eq!(
            Some("camera reprojection unavailable"),
            unavailable.fallback_reason
        );
    }

    #[test]
    fn uniform_layout_matches_wgsl() {
        assert_eq!(512, std::mem::size_of::<HiZOcclusionUniform>());
        assert_eq!(32, std::mem::size_of::<HiZBuildUniform>());
        assert_eq!(512, HIZ_OCCLUSION_UNIFORM_BYTES);
        assert_eq!(32, HIZ_BUILD_UNIFORM_BYTES);
        assert_eq!(0, std::mem::offset_of!(HiZOcclusionUniform, levels));
        assert_eq!(
            256,
            std::mem::offset_of!(HiZOcclusionUniform, depth_view_proj)
        );
        assert_eq!(
            320,
            std::mem::offset_of!(HiZOcclusionUniform, current_view_proj)
        );
        assert_eq!(
            384,
            std::mem::offset_of!(HiZOcclusionUniform, depth_inv_view_proj)
        );
        assert_eq!(448, std::mem::offset_of!(HiZOcclusionUniform, params));
        assert_eq!(480, std::mem::offset_of!(HiZOcclusionUniform, forward));
        assert_eq!(
            496,
            std::mem::offset_of!(HiZOcclusionUniform, current_forward)
        );
        let layout = HiZPyramidLayout::new(320, 200);
        let uniform = HiZOcclusionUniform::from_layout(
            &layout,
            Mat4::IDENTITY,
            Mat4::IDENTITY,
            true,
            true,
            true,
            1.0e-4,
        );
        assert_eq!([160, 100], [uniform.levels[0][0], uniform.levels[0][1]]);
        assert_eq!(1.0, uniform.params[3]);
        assert_eq!(1.0, uniform.params[1], "reproject flag");
        assert_eq!(1.0, uniform.params[2], "camera moved flag");
        assert_eq!(layout.level_count() as f32, uniform.screen[2]);
        // Mat4::IDENTITY unprojects NDC z 0 -> 1 along +Z.
        assert!((uniform.forward[2] - 1.0).abs() < 1e-5);
        assert!((uniform.current_forward[2] - 1.0).abs() < 1e-5);
    }

    fn test_camera(eye: glam::Vec3, target: glam::Vec3) -> Mat4 {
        use glam::camera::rh::{proj::directx, view::look_at_mat4};
        let view = look_at_mat4(eye, target, glam::Vec3::Y);
        let projection = directx::perspective(1.0, 1.5, 0.1, 1_000.0);
        projection * view
    }

    fn project(view_proj: Mat4, point: glam::Vec3) -> ReprojectedDepth {
        let clip = view_proj * point.extend(1.0);
        let ndc = clip.truncate() / clip.w;
        ReprojectedDepth {
            pixel: [ndc.x * 0.5 + 0.5, 0.5 - ndc.y * 0.5],
            depth: ndc.z,
        }
    }

    #[test]
    fn reprojection_identity_preserves_screen_position_and_depth() {
        let view_proj = test_camera(glam::Vec3::ZERO, glam::Vec3::NEG_Z);
        let point = glam::Vec3::new(0.3, -0.2, -6.0);
        let previous = project(view_proj, point);
        let reprojected =
            reproject_depth_sample(view_proj, view_proj, previous.pixel, previous.depth)
                .expect("identity reprojection");
        assert!((reprojected.pixel[0] - previous.pixel[0]).abs() < 1e-5);
        assert!((reprojected.pixel[1] - previous.pixel[1]).abs() < 1e-5);
        assert!((reprojected.depth - previous.depth).abs() < 1e-5);
    }

    #[test]
    fn reprojection_translation_moves_the_sample_in_screen_space() {
        let previous_vp = test_camera(glam::Vec3::ZERO, glam::Vec3::NEG_Z);
        let current_vp = test_camera(
            glam::Vec3::new(1.0, 0.0, 0.0),
            glam::Vec3::new(1.0, 0.0, -1.0),
        );
        let point = glam::Vec3::new(0.0, 0.0, -6.0);
        let previous = project(previous_vp, point);
        let current = project(current_vp, point);
        let reprojected =
            reproject_depth_sample(previous_vp, current_vp, previous.pixel, previous.depth)
                .expect("translated reprojection");
        assert!(
            reprojected.pixel[0] < previous.pixel[0] - 0.01,
            "point must move left when the camera moves right: {} -> {}",
            previous.pixel[0],
            reprojected.pixel[0]
        );
        assert!((reprojected.pixel[0] - current.pixel[0]).abs() < 1e-4);
        assert!((reprojected.pixel[1] - current.pixel[1]).abs() < 1e-4);
        assert!((reprojected.depth - current.depth).abs() < 1e-4);
    }

    #[test]
    fn reprojection_rotation_changes_the_sample() {
        let previous_vp = test_camera(glam::Vec3::ZERO, glam::Vec3::NEG_Z);
        let current_vp = test_camera(glam::Vec3::ZERO, glam::Vec3::new(0.2, 0.0, -1.0));
        let point = glam::Vec3::new(0.0, 0.0, -6.0);
        let previous = project(previous_vp, point);
        let current = project(current_vp, point);
        let reprojected =
            reproject_depth_sample(previous_vp, current_vp, previous.pixel, previous.depth)
                .expect("rotated reprojection");
        assert!(
            (reprojected.pixel[0] - previous.pixel[0]).abs() > 0.01,
            "yaw must move a centred point in screen space"
        );
        assert!((reprojected.pixel[0] - current.pixel[0]).abs() < 1e-4);
        assert!((reprojected.depth - current.depth).abs() < 1e-4);
    }

    #[test]
    fn reprojection_rejects_points_behind_the_current_camera() {
        let previous_vp = test_camera(glam::Vec3::ZERO, glam::Vec3::NEG_Z);
        let current_vp = test_camera(glam::Vec3::ZERO, glam::Vec3::Z);
        let point = glam::Vec3::new(0.0, 0.0, -6.0);
        let previous = project(previous_vp, point);
        assert!(
            reproject_depth_sample(previous_vp, current_vp, previous.pixel, previous.depth)
                .is_none(),
            "a point behind the current camera never reprojects"
        );
    }

    #[test]
    fn reprojection_rejects_invalid_or_out_of_range_depth() {
        let view_proj = test_camera(glam::Vec3::ZERO, glam::Vec3::NEG_Z);
        for depth in [0.0, 1.0, f32::NAN, f32::INFINITY, -0.5] {
            assert!(
                reproject_depth_sample(view_proj, view_proj, [0.5, 0.5], depth).is_none(),
                "depth {depth} must not reproject"
            );
        }
        assert!(reproject_depth_sample(view_proj, view_proj, [f32::NAN, 0.5], 0.5).is_none());
        // A point beyond the current far plane is outside normalized depth.
        use glam::camera::rh::{proj::directx, view::look_at_mat4};
        let current_vp = directx::perspective(1.0, 1.5, 0.1, 5.0)
            * look_at_mat4(glam::Vec3::ZERO, glam::Vec3::NEG_Z, glam::Vec3::Y);
        let point = glam::Vec3::new(0.0, 0.0, -6.0);
        let previous = project(view_proj, point);
        assert!(
            reproject_depth_sample(view_proj, current_vp, previous.pixel, previous.depth).is_none(),
            "out-of-range current depth must not reproject"
        );
    }

    #[test]
    fn reprojected_occluder_depth_takes_the_farthest_sample() {
        let previous_vp = test_camera(glam::Vec3::ZERO, glam::Vec3::NEG_Z);
        let current_vp = test_camera(glam::Vec3::ZERO, glam::Vec3::NEG_Z);
        let depth_size = [320.0, 200.0];
        let depth = 0.02;
        let farthest = reprojected_occluder_depth_cpu(
            previous_vp,
            current_vp,
            [100.0, 80.0],
            [140.0, 120.0],
            depth_size,
            depth,
        )
        .expect("valid reprojected occluder");
        assert!(farthest > 0.0 && farthest <= 1.0);
        assert!(
            reprojected_occluder_depth_cpu(
                previous_vp,
                current_vp,
                [100.0, 80.0],
                [140.0, 120.0],
                depth_size,
                0.0
            )
            .is_none(),
            "zero depth never reprojects"
        );
    }

    #[test]
    fn camera_forward_follows_the_view_matrix() {
        use glam::camera::rh::{proj::directx, view::look_at_mat4};
        let view = look_at_mat4(glam::Vec3::ZERO, glam::Vec3::NEG_Z, glam::Vec3::Y);
        let projection = directx::perspective(1.0, 1.5, 0.1, 1_000.0);
        let forward = camera_forward(projection * view);
        assert!((forward - glam::Vec3::NEG_Z).length() < 1e-5, "{forward:?}");
    }

    #[test]
    fn unsupported_renderer_creates_no_resources_and_reports_reason() {
        let instance = crate::device::create_instance(crate::device::NativeBackend::Noop);
        let adapter = pollster::block_on(instance.request_adapter(&wgpu::RequestAdapterOptions {
            power_preference: wgpu::PowerPreference::LowPower,
            force_fallback_adapter: false,
            compatible_surface: None,
            apply_limit_buckets: false,
        }))
        .expect("NOOP adapter");
        let (device, queue) = pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
            label: Some("oncraft-hiz-fallback-test"),
            required_features: wgpu::Features::empty(),
            required_limits: wgpu::Limits::default(),
            experimental_features: wgpu::ExperimentalFeatures::disabled(),
            memory_hints: wgpu::MemoryHints::Performance,
            trace: wgpu::Trace::Off,
        }))
        .expect("NOOP device");
        let depth = device.create_texture(&wgpu::TextureDescriptor {
            label: Some("oncraft-hiz-depth-test"),
            size: wgpu::Extent3d {
                width: 64,
                height: 64,
                depth_or_array_layers: 1,
            },
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format: crate::renderer::DEPTH_FORMAT,
            usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::TEXTURE_BINDING,
            view_formats: &[],
        });
        let view = depth.create_view(&wgpu::TextureViewDescriptor::default());
        let mut hiz = HiZRenderer::new(
            &device,
            &queue,
            HiZSupport { compute: false },
            &view,
            [64, 64],
        );
        assert!(hiz.bind_group_layout().is_none());
        assert!(hiz.vegetation_bind_group().is_none());
        assert!(hiz.pbr_bind_group().is_none());
        hiz.prepare(
            &device,
            &queue,
            &view,
            [64, 64],
            &HiZFrameRequest {
                vegetation: HiZFamily {
                    requested: true,
                    depth_bias: 1.0e-4,
                    reproject: false,
                },
                pbr: HiZFamily::disabled(),
                view_proj: Mat4::IDENTITY,
                render_view_proj: Mat4::IDENTITY,
            },
        );
        let stats = hiz.stats();
        assert!(stats.requested);
        assert!(!stats.supported);
        assert!(!stats.active);
        assert!(stats.vegetation_requested);
        assert!(!stats.vegetation_active);
        assert_eq!(Some("adapter lacks compute shaders"), stats.fallback_reason);
        assert_eq!(
            Some("adapter lacks compute shaders"),
            stats.vegetation_fallback_reason
        );
        assert_eq!(0, stats.mip_count);
        let mut encoder = device.create_command_encoder(&wgpu::CommandEncoderDescriptor {
            label: Some("oncraft-hiz-fallback-test"),
        });
        hiz.encode(&mut encoder);
        queue.submit(Some(encoder.finish()));
    }

    #[test]
    fn support_fallback_is_stable_text() {
        let unsupported = HiZSupport { compute: false };
        assert!(!unsupported.supported());
        assert_eq!(
            Some("adapter lacks compute shaders"),
            unsupported.fallback_reason()
        );
        let supported = HiZSupport { compute: true };
        assert!(supported.supported());
        assert_eq!(None, supported.fallback_reason());
    }

    #[test]
    fn frame_source_names_are_stable() {
        assert_eq!("none", HiZFrameSource::None.as_str());
        assert_eq!("previous-frame", HiZFrameSource::PreviousFrame.as_str());
    }
}
