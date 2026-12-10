//! Deterministic, camera-centred alpha-card grass on top of the GPU terrain.
//!
//! The slice stays deliberately small: one procedural crossed-card mesh, a 2x2
//! atlas of four deterministic grass-card variants, one instance per tuft and
//! one instanced draw call for the whole frame. Vegetation also casts an
//! alpha-tested silhouette into the existing terrain CSM layers and samples
//! that same map at group 1; there are no second shadow maps or lights. There
//! are no normal-map textures and no IBL samples. The deterministic frustum
//! cull and the distance LOD run on the CPU by default; an opt-in compute path
//! can move the colour-pass cull to the GPU, and leaf lighting detail is a cheap
//! shader-side normal tilt.
//!
//! ## Placement
//!
//! Two deterministic sources feed one nearest-first list:
//!
//! * **Near field** — a world-aligned square grid around `camera_origin`.
//!   The cell size is derived from `near_density` (instances per m²), so a
//!   camera turn is stable: every world cell always owns the same tuft. Cells
//!   outside `near_radius`, outside the world or on a slope steeper than
//!   [`VEGETATION_MIN_NORMAL_Y`] are rejected.
//! * **Far field** — the existing per-chunk candidates from
//!   [`TerrainDrawPlan`]. Each selected chunk tries `tufts_per_chunk` points;
//!   acceptance decays from `near_density` toward `far_density` over
//!   `density_falloff` metres, so far chunks are sparse without popping.
//!
//! The near grid is resident in [`VegetationCellCache`]: cells are rebuilt only
//! when sanitized settings change or the camera crosses a near-cell boundary.
//! Moving inside one cell reuses the same world-anchored tufts and does not
//! sample the heightmap again. A low-frequency clump mask thins some cells and
//! adds a smaller sibling in dense patches, so spacing is irregular while the
//! expected density stays close to `near_density`. Candidate attributes come
//! from [`vegetation_hash`] / an integer cell hash. There is no RNG state and no
//! wall clock: the same terrain, draw list and settings always produce the same
//! instances. Every accepted candidate is sampled with [`Terrain::sample_at`] /
//! [`Terrain::normal_at`], converted to camera-relative metres with an `f64`
//! subtraction and sorted by distance (ties broken by a stable ordinal) before
//! [`VegetationSettings::max_instances`] truncates the list.
//!
//! Distance LOD has three bands ([`VegetationLodBand`]): near cards keep full
//! size and density, mid cards shrink toward `far_scale` and are thinned by
//! `mid_density_scale`, and far cards beyond `max_distance` are skipped. This
//! runs on the CPU by default.
//!
//! ## GPU culling (opt-in)
//!
//! [`VegetationSettings::gpu_culling`] (default `false`) uploads the full
//! nearest-first candidate list, including tufts the CPU frustum would reject,
//! and runs `vegetation_culling.wgsl` before the colour pass:
//!
//! 1. `prepare_candidates` tests each candidate against the same padded card
//!    sphere, the six camera planes and the distance range, then stores one
//!    visible count per 256-candidate workgroup.
//! 2. `scan_chunks` turns those counts into ordered offsets and writes the
//!    indexed-indirect arguments; the visible total is clamped to
//!    `max_instances`, so the compact list is the CPU's nearest-first prefix.
//! 3. `compact_instances` scatters survivors in ascending input order.
//!
//! [`VegetationSettings::occlusion_culling`] (default `false`) adds a
//! conservative Hi-Z test to step 1/3: the renderer builds a max-depth pyramid
//! from the previous frame's depth (see [`crate::hiz`]) and a frustum-visible
//! card is rejected only when its padded screen-space box is fully behind the
//! pyramid maximum plus a bias. The pyramid is used only while the un-jittered
//! camera is unchanged; otherwise the frame reports a fallback reason and stays
//! frustum-only. Zero/invalid depth never culls.
//!
//! The scan and the per-workgroup ordering avoid global atomics, so the
//! compact list is deterministic and byte-identical to the CPU placement list.
//! The colour pass binds the compact buffer as the instance stream and calls
//! `draw_indexed_indirect`; there is no readback and no extra full-screen
//! target. A tuft inside `shadow_caster_distance` is retained even when the
//! colour frustum rejects it, matching the CPU rule. The CPU reference list is
//! still built and uploaded: shadow casters keep the existing per-cascade CPU
//! selection (`prepare_shared_casters`), so the default per-cascade semantics
//! are untouched. If the adapter lacks compute shaders or indirect draws the
//! CPU path is used for the whole session and
//! [`VegetationGpuCullingStats::fallback_reason`] records why.
//!
//! Since frustum culling runs before the instance budget, off-screen tufts
//! never consume slots, with one deliberate exception: tufts within
//! [`VegetationSettings::shadow_caster_distance`] stay in the list even when
//! the colour frustum rejects them, because the same nearest-first prefix is
//! drawn into the shared CSM and a tuft just outside the view can still cast a
//! visible shadow. The cull uses the terrain frame's frustum
//! ([`crate::culling::Frustum`]) and a per-tuft card sphere padded for the
//! shader's lean and wind sway; the surviving list keeps the same nearest-first
//! order, sizes and card appearance. Counters are exposed through
//! [`VegetationPlacement::culling`] and the renderer getters.
//!
//! ## Geometry and texture
//!
//! [`vegetation_mesh`] builds three crossed quads at 0°, 60° and 120°. Each
//! quad is a full card with `uv` covering the whole texture.
//! [`VegetationCard::generate_variant`] rasterises 9–17 deterministic tapered
//! blades with a transparent background, a dark green base and a lighter tip,
//! then builds an alpha-aware mip chain. [`VegetationCardAtlas`] packs four
//! variants into a 2x2 atlas so the single `texture_2d` binding and its layout
//! stay unchanged; transparent card margins keep quadrant seams clean through
//! the mip chain. The fragment shader samples the variant selected by a stable
//! hash and `discard`s below `alpha_cutoff`. The mesh has 12 vertices and 18
//! indices; `cull_mode: None` keeps both sides visible.
//!
//! ## GPU layout
//!
//! ```text
//! VegetationVertex: 32 bytes, align 16
//!   offset  0  position vec3<f32>   location 0
//!   offset 12  normal   vec3<f32>   location 1
//!   offset 24  uv       vec2<f32>   location 2  (card uv)
//!
//! VegetationInstance: 32 bytes, align 16
//!   offset  0  position  vec4<f32>  location 3  (xyz camera-relative, w phase)
//!   offset 16  transform vec4<f32>  location 4  (yaw, height, width, packed variant+hue)
//! ```
//!
//! [`VegetationUniform`] is 208 bytes: a `mat4x4<f32>` followed by nine
//! `vec4` rows. It carries the same terrain camera, directional light and
//! atmosphere fog colour; there is no second camera or light. Group 0 keeps
//! binding 0 as the uniform and adds binding 1 (the card texture) and binding 2
//! (a filtering sampler). Group 1 is the terrain self-shadow block (light
//! view-projections/splits/forward/texel/bias/cascade count, depth array,
//! comparison sampler); `cascade_count = 0` binds the 1x1x1 fallback and keeps
//! the unshadowed arithmetic.
//!
//! ## Shadow caster
//!
//! When terrain self-shadows are enabled the existing per-cascade depth-only
//! pass draws the nearest-first prefix of the same selected vegetation instance
//! buffer after the terrain casters into the same layers.
//! `shadow_vegetation.wgsl` repeats the colour vertex transform/wind and
//! discards card texels below `alpha_cutoff` in a fragment stage with no colour
//! target. `VegetationSettings::shadow_caster_distance` bounds the prefix;
//! `CsmSettings::shadow_strength` softens the receiver term. The pipeline reuses
//! group 0 and the per-cascade light uniform; disabling shadows creates neither
//! the map nor the caster pipeline.
//!
//! ## Draw order
//!
//! The renderer prepares the instances from the terrain camera and draw list
//! and encodes them as a second pass **inside** the `terrain` graph node,
//! after the terrain colour pass. Both colour and depth use `LoadOp::Load`, so
//! vegetation is depth-tested against the terrain and an empty list opens no
//! pass at all.

use bytemuck::{Pod, Zeroable};
use glam::{Mat4, Vec3};

use oncraft_client_core::Terrain;

use crate::culling::{
    cull_instances_with_retention, CullingStats, Frustum, InstanceBounds, InstanceCull,
    InstancedLod, LodThresholds, INSTANCED_LOD_LEVELS,
};
use crate::hiz::{DEFAULT_HIZ_DEPTH_BIAS, MAX_HIZ_DEPTH_BIAS};
use crate::pbr::DirectionalLight;
use crate::renderer::DEPTH_FORMAT;
use crate::shadow::{cull_casters_by, CsmFrame, ShadowCasterCounts, CASCADE_COUNT};
use crate::terrain_render::{camera_relative_position, TerrainDrawPlan, TerrainFrame};

/// Bytes per packed procedural vegetation vertex.
pub const VEGETATION_VERTEX_BYTES: usize = 32;

/// Bytes per vegetation instance.
pub const VEGETATION_INSTANCE_BYTES: usize = 32;

/// Vertices in one procedural tuft (three crossed quads, four vertices each).
pub const VEGETATION_VERTEX_COUNT: usize = 12;

/// Triangle indices in one procedural tuft (three quads, two triangles each).
pub const VEGETATION_INDEX_COUNT: usize = 18;

/// Side length of one deterministic procedural grass card.
pub const GRASS_CARD_SIZE: u32 = 128;

/// Number of distinct deterministic grass-card variants packed into the atlas.
/// Four variants live in a 2x2 atlas so each variant keeps clean mips.
pub const GRASS_CARD_VARIANTS: u32 = 4;

/// Side length of the 2x2 grass-card atlas (`2 * GRASS_CARD_SIZE`).
pub const GRASS_CARD_ATLAS_SIZE: u32 = GRASS_CARD_SIZE * 2;

/// Blades rasterised into the default (variant 0) grass card.
pub const GRASS_CARD_BLADES: usize = 12;

/// Blades rasterised into each atlas variant. Different blade counts, heights
/// and hues break the repeated-card carpet without a second draw call.
pub const GRASS_CARD_VARIANT_BLADES: [usize; GRASS_CARD_VARIANTS as usize] = [12, 15, 9, 17];

/// World cells per clump when the near field thins gaps and adds siblings.
/// Larger values make broader patches; `3` keeps clumps a few metres wide.
pub const GRASS_CLUMP_CELLS: i64 = 3;

/// Default candidates per selected far chunk.
pub const DEFAULT_VEGETATION_TUFTS_PER_CHUNK: u32 = 64;

/// Default total instance budget for one frame.
pub const DEFAULT_MAX_VEGETATION_INSTANCES: usize = 32_768;

/// Default radius of the dense camera-centred near field, in metres.
pub const DEFAULT_VEGETATION_NEAR_RADIUS: f32 = 96.0;

/// Default near-field target density in instances per square metre.
pub const DEFAULT_VEGETATION_NEAR_DENSITY: f32 = 0.75;

/// Default far-field target density in instances per square metre.
pub const DEFAULT_VEGETATION_FAR_DENSITY: f32 = 0.0004;

/// Default distance in metres over which far density decays.
pub const DEFAULT_VEGETATION_DENSITY_FALLOFF: f32 = 48.0;

/// Default size multiplier at `max_distance` (near cards are 1.0).
pub const DEFAULT_VEGETATION_FAR_SCALE: f32 = 0.55;

/// Default distance where the near LOD band ends and the mid band begins.
pub const DEFAULT_VEGETATION_MID_DISTANCE: f32 = 48.0;

/// Default fraction of mid-band near-field cells kept. `1.0` keeps the full
/// near density; `0.0` renders only the full-detail near band.
pub const DEFAULT_VEGETATION_MID_DENSITY_SCALE: f32 = 0.6;

/// Default camera distance beyond which tufts stop writing into the shared
/// terrain CSM. Near tufts still cast; distant cards only shade themselves.
pub const DEFAULT_VEGETATION_SHADOW_CASTER_DISTANCE: f32 = 96.0;

/// Default alpha-test cutoff for the grass card.
pub const DEFAULT_VEGETATION_ALPHA_CUTOFF: f32 = 0.35;

/// Upper bound accepted by [`VegetationSettings::sanitized`] for
/// `tufts_per_chunk`.
pub const MAX_VEGETATION_TUFTS_PER_CHUNK: u32 = 4_096;

/// Upper bound accepted by [`VegetationSettings::sanitized`] for
/// `max_instances`.
pub const MAX_VEGETATION_INSTANCES: usize = 1_000_000;

/// Largest accepted tuft height/width in metres.
pub const MAX_VEGETATION_SIZE_METERS: f32 = 32.0;

/// Largest accepted wind amplitude multiplier.
pub const MAX_VEGETATION_WIND: f32 = 16.0;

/// Largest accepted linear colour channel.
pub const MAX_VEGETATION_COLOR: f32 = 16.0;

/// Largest accepted near-field radius in metres.
pub const MAX_VEGETATION_NEAR_RADIUS: f32 = 4_096.0;

/// Largest accepted vegetation density in instances per square metre.
pub const MAX_VEGETATION_DENSITY: f32 = 8.0;

/// Largest accepted density falloff distance in metres.
pub const MAX_VEGETATION_DENSITY_FALLOFF: f32 = 4_096.0;

/// Hard cap on near-field grid cells inspected per frame. Very large radii
/// raise the cell size instead of freezing the frame.
pub const MAX_VEGETATION_NEAR_CELLS: usize = 65_536;

/// A terrain normal needs at least this `y` component for vegetation to grow.
/// This rejects cliffs and very steep hills without an extra slope texture.
pub const VEGETATION_MIN_NORMAL_Y: f32 = 0.72;

/// Default fog colour used when the frame has no atmosphere. When atmosphere
/// is present its `fog_color` is reused instead.
pub const DEFAULT_VEGETATION_FOG_COLOR: [f32; 3] = [0.62, 0.72, 0.82];

/// Deterministic vegetation parameters. `Copy` and free of runtime state.
///
/// [`Self::default`] is safely disabled: no frame draws vegetation until a
/// caller passes `enabled = true` (or uses [`TerrainFrame::with_vegetation`]).
/// [`Self::sanitized`] clamps every scalar, orders the min/max pairs and
/// replaces NaN/infinity with the documented defaults.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct VegetationSettings {
    /// Master switch. `false` opens no vegetation pass and keeps terrain pixels
    /// identical.
    pub enabled: bool,
    /// Candidates generated per selected chunk. LOD/height sampling may reject
    /// some of them.
    pub tufts_per_chunk: u32,
    /// Total instances allowed in one frame. Placed nearest-first.
    pub max_instances: usize,
    /// Minimum tuft height in metres.
    pub min_height: f32,
    /// Maximum tuft height in metres.
    pub max_height: f32,
    /// Minimum tuft width in metres.
    pub min_width: f32,
    /// Maximum tuft width in metres.
    pub max_width: f32,
    /// Instances closer than this camera distance are skipped.
    pub min_distance: f32,
    /// Instances farther than this camera distance are skipped.
    pub max_distance: f32,
    /// Radius of the dense camera-centred near field in metres.
    pub near_radius: f32,
    /// Near-field target density in instances per square metre.
    pub near_density: f32,
    /// Far-field target density in instances per square metre.
    pub far_density: f32,
    /// Distance in metres over which far acceptance decays toward
    /// `far_density`.
    pub density_falloff: f32,
    /// Distance in metres where the full-detail near band ends and the mid LOD
    /// band starts.
    pub mid_distance: f32,
    /// Fraction of mid-band cells kept, `0..=1`. The far field still uses
    /// `far_density` / `density_falloff`; this only thins the near-field grid.
    pub mid_density_scale: f32,
    /// Height/width multiplier at `max_distance`; near cards use `1.0`.
    pub far_scale: f32,
    /// Camera distance in metres beyond which tufts stop casting into the
    /// shared terrain CSM. `0` disables grass casters.
    pub shadow_caster_distance: f32,
    /// Fragments with card alpha below this value are discarded.
    pub alpha_cutoff: f32,
    /// Deterministic CPU frustum culling for this frame. `true` (the default)
    /// drops tufts whose animated card sphere misses the terrain frame's
    /// frustum before the instance budget is applied, except that tufts within
    /// `shadow_caster_distance` are retained so they can still cast into the
    /// shared CSM. `false` restores the pre-culling behaviour, which is useful
    /// for A/B probes; a frame built with
    /// [`TerrainFrame::without_frustum`] also disables culling.
    pub frustum_culling: bool,
    /// Opt-in GPU-driven culling. `false` (the default) keeps the CPU
    /// frustum/budget path byte-for-byte. When `true` the full nearest-first
    /// candidate list is uploaded, a compute pass tests the same card spheres
    /// and writes a compact instance buffer plus indexed-indirect arguments,
    /// and the colour pass draws that buffer. If the adapter lacks compute
    /// shaders or indirect draws the CPU path is used and the reason is
    /// reported through
    /// [`crate::renderer::WgpuRenderer::terrain_vegetation_gpu_culling_stats`].
    /// Shadows always keep the per-cascade CPU selection.
    pub gpu_culling: bool,
    /// Opt-in Hi-Z occlusion culling inside the GPU vegetation cull. `false`
    /// (the default) keeps the frustum-only compute path byte-for-byte. When
    /// enabled together with [`Self::gpu_culling`], the renderer builds a
    /// conservative max-depth pyramid from the previous frame's depth and the
    /// cull shader rejects frustum-visible cards whose padded card box lies
    /// behind the pyramid. By default the pyramid is only used while the
    /// un-jittered camera view-projection is unchanged, so a moving camera
    /// falls back to frustum-only for that frame; set
    /// [`Self::occlusion_reprojection`] to allow reprojection instead. See
    /// [`crate::hiz`].
    pub occlusion_culling: bool,
    /// Normalized-depth bias subtracted from the candidate's nearest depth
    /// before comparing with the pyramid maximum. Larger values under-cull more
    /// (safer near contact). Defaults to
    /// [`crate::hiz::DEFAULT_HIZ_DEPTH_BIAS`].
    pub occlusion_depth_bias: f32,
    /// Opt-in camera reprojection for the vegetation Hi-Z test. When the
    /// camera moved, the previous depth is reprojected into the current view;
    /// only a candidate confidently behind the reprojected occluder depth is
    /// culled. `false` keeps the exact stale-camera fallback.
    pub occlusion_reprojection: bool,
    /// Wind sway amplitude multiplier. `0` disables motion.
    pub wind_strength: f32,
    /// Per-instance colour variation in `0..=1`.
    pub color_variation: f32,
    /// Strength of the cheap per-fragment leaf/card lighting detail in
    /// `0..=1`. `0` keeps the flat card normal; higher values add a subtle
    /// procedural bump and two-sided translucency to the blades.
    pub leaf_detail: f32,
    /// Exponential fog density in inverse metres.
    pub fog_density: f32,
    /// Exponential height falloff in inverse metres. `0` makes fog uniform.
    pub fog_height_falloff: f32,
    /// Linear RGB colour at the base of a blade.
    pub base_color: [f32; 3],
    /// Linear RGB colour at the tip of a blade.
    pub tip_color: [f32; 3],
}

impl VegetationSettings {
    /// Clamp and order all values so placement and the GPU never receive NaN,
    /// negative sizes, a reversed distance range or an out-of-range colour.
    pub fn sanitized(self) -> Self {
        let default = Self::default();
        let (min_height, max_height) = sanitize_range(
            self.min_height,
            self.max_height,
            default.min_height,
            default.max_height,
            MAX_VEGETATION_SIZE_METERS,
        );
        let (min_width, max_width) = sanitize_range(
            self.min_width,
            self.max_width,
            default.min_width,
            default.max_width,
            MAX_VEGETATION_SIZE_METERS,
        );
        let (min_distance, max_distance) = sanitize_range(
            self.min_distance,
            self.max_distance,
            default.min_distance,
            default.max_distance,
            f32::MAX,
        );
        Self {
            enabled: self.enabled,
            tufts_per_chunk: self.tufts_per_chunk.min(MAX_VEGETATION_TUFTS_PER_CHUNK),
            max_instances: self.max_instances.min(MAX_VEGETATION_INSTANCES),
            min_height,
            max_height,
            min_width,
            max_width,
            min_distance,
            max_distance,
            near_radius: sanitize_scalar(
                self.near_radius,
                default.near_radius,
                0.0,
                MAX_VEGETATION_NEAR_RADIUS,
            ),
            near_density: sanitize_scalar(
                self.near_density,
                default.near_density,
                0.0,
                MAX_VEGETATION_DENSITY,
            ),
            far_density: sanitize_scalar(
                self.far_density,
                default.far_density,
                0.0,
                MAX_VEGETATION_DENSITY,
            ),
            density_falloff: sanitize_scalar(
                self.density_falloff,
                default.density_falloff,
                0.0,
                MAX_VEGETATION_DENSITY_FALLOFF,
            ),
            mid_distance: sanitize_scalar(
                self.mid_distance,
                default.mid_distance,
                min_distance,
                max_distance,
            ),
            mid_density_scale: sanitize_scalar(
                self.mid_density_scale,
                default.mid_density_scale,
                0.0,
                1.0,
            ),
            far_scale: sanitize_scalar(self.far_scale, default.far_scale, 0.0, 1.0),
            shadow_caster_distance: sanitize_scalar(
                self.shadow_caster_distance,
                default.shadow_caster_distance,
                0.0,
                max_distance,
            ),
            alpha_cutoff: sanitize_scalar(self.alpha_cutoff, default.alpha_cutoff, 0.0, 1.0),
            frustum_culling: self.frustum_culling,
            gpu_culling: self.gpu_culling,
            occlusion_culling: self.occlusion_culling,
            occlusion_depth_bias: sanitize_scalar(
                self.occlusion_depth_bias,
                default.occlusion_depth_bias,
                0.0,
                MAX_HIZ_DEPTH_BIAS,
            ),
            occlusion_reprojection: self.occlusion_reprojection,
            wind_strength: sanitize_scalar(
                self.wind_strength,
                default.wind_strength,
                0.0,
                MAX_VEGETATION_WIND,
            ),
            color_variation: sanitize_scalar(
                self.color_variation,
                default.color_variation,
                0.0,
                1.0,
            ),
            leaf_detail: sanitize_scalar(self.leaf_detail, default.leaf_detail, 0.0, 1.0),
            fog_density: sanitize_scalar(self.fog_density, default.fog_density, 0.0, 1.0),
            fog_height_falloff: sanitize_scalar(
                self.fog_height_falloff,
                default.fog_height_falloff,
                0.0,
                1.0,
            ),
            base_color: sanitize_color(self.base_color, default.base_color),
            tip_color: sanitize_color(self.tip_color, default.tip_color),
        }
    }

    /// `true` when this settings value can produce at least one instance.
    pub fn is_effective(&self) -> bool {
        let settings = self.sanitized();
        let near_possible = settings.near_radius > 0.0 && settings.near_density > 0.0;
        let far_possible = settings.tufts_per_chunk > 0 && settings.far_density > 0.0;
        settings.enabled
            && settings.max_instances > 0
            && settings.max_distance >= settings.min_distance
            && (near_possible || far_possible)
    }

    /// Distance bands used by placement and the culling counters.
    ///
    /// `min_distance`/`max_distance` are the instance range, `mid_distance`
    /// ends the full-detail band. The thresholds are sanitized, so a reversed
    /// or non-finite range never reaches placement.
    pub fn lod_thresholds(&self) -> LodThresholds {
        LodThresholds::new(self.min_distance, self.mid_distance, self.max_distance)
    }
}

impl Default for VegetationSettings {
    fn default() -> Self {
        Self {
            enabled: false,
            tufts_per_chunk: DEFAULT_VEGETATION_TUFTS_PER_CHUNK,
            max_instances: DEFAULT_MAX_VEGETATION_INSTANCES,
            min_height: 0.8,
            max_height: 1.4,
            min_width: 0.75,
            max_width: 1.3,
            min_distance: 0.0,
            max_distance: 1_200.0,
            near_radius: DEFAULT_VEGETATION_NEAR_RADIUS,
            near_density: DEFAULT_VEGETATION_NEAR_DENSITY,
            far_density: DEFAULT_VEGETATION_FAR_DENSITY,
            density_falloff: DEFAULT_VEGETATION_DENSITY_FALLOFF,
            mid_distance: DEFAULT_VEGETATION_MID_DISTANCE,
            mid_density_scale: DEFAULT_VEGETATION_MID_DENSITY_SCALE,
            far_scale: DEFAULT_VEGETATION_FAR_SCALE,
            shadow_caster_distance: DEFAULT_VEGETATION_SHADOW_CASTER_DISTANCE,
            alpha_cutoff: DEFAULT_VEGETATION_ALPHA_CUTOFF,
            frustum_culling: true,
            gpu_culling: false,
            occlusion_culling: false,
            occlusion_depth_bias: DEFAULT_HIZ_DEPTH_BIAS,
            occlusion_reprojection: false,
            wind_strength: 0.35,
            color_variation: 0.25,
            leaf_detail: 0.55,
            fog_density: 0.00035,
            fog_height_falloff: 0.0009,
            base_color: [0.035, 0.11, 0.025],
            tip_color: [0.20, 0.38, 0.09],
        }
    }
}

fn sanitize_range(
    min: f32,
    max: f32,
    default_min: f32,
    default_max: f32,
    maximum: f32,
) -> (f32, f32) {
    let low = if min.is_finite() {
        min.clamp(0.0, maximum)
    } else {
        default_min
    };
    let high = if max.is_finite() {
        max.clamp(0.0, maximum)
    } else {
        default_max
    };
    if low <= high {
        (low, high)
    } else {
        (high, low)
    }
}

fn sanitize_scalar(value: f32, fallback: f32, minimum: f32, maximum: f32) -> f32 {
    if value.is_finite() {
        value.clamp(minimum, maximum)
    } else {
        fallback.clamp(minimum, maximum)
    }
}

fn sanitize_color(value: [f32; 3], fallback: [f32; 3]) -> [f32; 3] {
    std::array::from_fn(|index| {
        if value[index].is_finite() {
            value[index].clamp(0.0, MAX_VEGETATION_COLOR)
        } else {
            fallback[index]
        }
    })
}

/// One packed procedural tuft vertex.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct VegetationVertex {
    /// Local tuft position: `x` across the blade, `y` up (`0..1`), `z` zero.
    pub position: [f32; 3],
    /// Local tuft normal (mostly `+Y`, tilted toward the quad facing).
    pub normal: [f32; 3],
    /// `x` side coordinate, `y` gradient from ground (`0`) to tip (`1`).
    pub uv: [f32; 2],
}

/// One instanced vegetation tuft.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct VegetationInstance {
    /// Camera-relative base position in metres, `w` = wind phase in radians.
    pub position: [f32; 4],
    /// `x` yaw radians, `y` height metres, `z` width metres, `w` packed card
    /// variant + hue in `0..=1` (see [`vegetation_appearance`]).
    pub transform: [f32; 4],
}

const VEGETATION_VERTEX_ATTRIBUTES: [wgpu::VertexAttribute; 3] = [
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

const VEGETATION_INSTANCE_ATTRIBUTES: [wgpu::VertexAttribute; 2] = [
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
];

fn vegetation_vertex_layout() -> wgpu::VertexBufferLayout<'static> {
    wgpu::VertexBufferLayout {
        array_stride: VEGETATION_VERTEX_BYTES as u64,
        step_mode: wgpu::VertexStepMode::Vertex,
        attributes: &VEGETATION_VERTEX_ATTRIBUTES,
    }
}

fn vegetation_instance_layout() -> wgpu::VertexBufferLayout<'static> {
    wgpu::VertexBufferLayout {
        array_stride: VEGETATION_INSTANCE_BYTES as u64,
        step_mode: wgpu::VertexStepMode::Instance,
        attributes: &VEGETATION_INSTANCE_ATTRIBUTES,
    }
}

/// Build the deterministic 12-vertex/18-index alpha-card tuft.
///
/// Three full quads at 0°, 60° and 120° cross at the base and each maps the
/// whole grass-card texture. The normals point mostly up with a small
/// horizontal tilt so every card is readable under the one directional light
/// even though the pipeline draws both faces. Blade silhouette and transparency
/// come from the card's alpha channel, not from tapered vertices.
pub fn vegetation_mesh() -> (Vec<VegetationVertex>, Vec<u16>) {
    const ANGLES: [f32; 3] = [
        0.0,
        std::f32::consts::FRAC_PI_3,
        2.0 * std::f32::consts::FRAC_PI_3,
    ];
    const HALF_WIDTH: f32 = 0.5;

    let mut vertices = Vec::with_capacity(VEGETATION_VERTEX_COUNT);
    let mut indices = Vec::with_capacity(VEGETATION_INDEX_COUNT);
    for angle in ANGLES {
        let (sin, cos) = angle.sin_cos();
        let right = Vec3::new(cos, 0.0, sin);
        let facing = Vec3::new(-sin, 0.0, cos);
        let normal = (Vec3::Y * 0.85 + facing * 0.25).normalize();
        let base = vertices.len() as u16;
        let corners = [
            (-right * HALF_WIDTH, [0.0, 0.0]),
            (right * HALF_WIDTH, [1.0, 0.0]),
            (right * HALF_WIDTH + Vec3::Y, [1.0, 1.0]),
            (-right * HALF_WIDTH + Vec3::Y, [0.0, 1.0]),
        ];
        for (position, uv) in corners {
            vertices.push(VegetationVertex {
                position: position.to_array(),
                normal: normal.to_array(),
                uv,
            });
        }
        indices.extend_from_slice(&[base, base + 1, base + 2, base, base + 2, base + 3]);
    }
    (vertices, indices)
}

/// Deterministic per-variant card style. Explicit constants (not a runtime RNG)
/// keep every variant stable across runs and platforms.
#[derive(Clone, Copy)]
struct CardVariantStyle {
    seed: u32,
    blades: usize,
    height_scale: f32,
    width_scale: f32,
    spread: f32,
    bend_bias: f32,
    base: [f32; 3],
    tip: [f32; 3],
}

const CARD_VARIANTS: [CardVariantStyle; GRASS_CARD_VARIANTS as usize] = [
    // Balanced medium tuft: the original silhouette.
    CardVariantStyle {
        seed: 0xC0FF_EE00,
        blades: GRASS_CARD_VARIANT_BLADES[0],
        height_scale: 1.0,
        width_scale: 1.0,
        spread: 0.38,
        bend_bias: 0.0,
        base: [0.045, 0.135, 0.028],
        tip: [0.34, 0.56, 0.14],
    },
    // Tall, fine, darker tuft for depth between clumps.
    CardVariantStyle {
        seed: 0x51A7_2201,
        blades: GRASS_CARD_VARIANT_BLADES[1],
        height_scale: 1.08,
        width_scale: 0.90,
        spread: 0.36,
        bend_bias: -0.03,
        base: [0.028, 0.100, 0.026],
        tip: [0.22, 0.47, 0.10],
    },
    // Short, broad, dry yellow-green tuft.
    CardVariantStyle {
        seed: 0x9E37_79B9,
        blades: GRASS_CARD_VARIANT_BLADES[2],
        height_scale: 0.84,
        width_scale: 1.12,
        spread: 0.41,
        bend_bias: 0.04,
        base: [0.060, 0.145, 0.022],
        tip: [0.43, 0.53, 0.13],
    },
    // Dense, fine, light-green tuft.
    CardVariantStyle {
        seed: 0x7F4A_7C15,
        blades: GRASS_CARD_VARIANT_BLADES[3],
        height_scale: 1.03,
        width_scale: 0.78,
        spread: 0.37,
        bend_bias: 0.01,
        base: [0.050, 0.150, 0.040],
        tip: [0.38, 0.63, 0.18],
    },
];

/// Deterministic RGBA8 grass-cluster card with a full alpha-aware mip chain.
///
/// Pixel level 0 is `size * size * 4` tightly packed RGBA8. The RGB channels
/// are already sRGB-encoded (the GPU texture uses `Rgba8UnormSrgb`), while
/// alpha is linear coverage. Mips keep the silhouette by compositing alpha
/// (`1 - product(1 - a)`) and normalise colour by alpha, so a downsampled card
/// does not fade into a dark or transparent smear.
///
/// Row `0` is the top of the stored image and maps to card `v = 0`, i.e. the
/// base of the blades. This matches WebGPU's top-left texture origin, so the
/// dark roots sit on the ground and the lighter tips reach the top of the quad.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct VegetationCard {
    size: u32,
    mips: Vec<Vec<u8>>,
}

impl VegetationCard {
    /// Rasterise the default (variant 0) card at [`GRASS_CARD_SIZE`].
    pub fn generate() -> Self {
        Self::generate_variant(0)
    }

    /// Rasterise one deterministic card variant. `variant` is clamped to the
    /// atlas range, so a stale caller can never read outside the style table.
    pub fn generate_variant(variant: u32) -> Self {
        let variant = variant.min(GRASS_CARD_VARIANTS - 1);
        let style = CARD_VARIANTS[variant as usize];
        let size = GRASS_CARD_SIZE;
        let mut pixels = vec![0u8; (size * size * 4) as usize];
        let aa = 2.0 / size as f32;
        // Keep a transparent margin on every atlas quadrant edge: the card base
        // starts slightly above uv 0 and tips stay below uv 1, so linear
        // filtering at a quadrant seam only mixes transparent texels.
        const BASE_INSET: f32 = 0.035;

        for index in 0..style.blades {
            let hash = vegetation_hash(style.seed, variant, 0, index as u32);
            let base_x = -style.spread + 2.0 * style.spread * hash_unit(hash, SALT_X);
            let height = ((0.42 + 0.55 * hash_unit(hash, SALT_HEIGHT)) * style.height_scale)
                .clamp(0.28, 0.94);
            let base_half_width = (0.026 + 0.040 * hash_unit(hash, SALT_WIDTH)) * style.width_scale;
            let tip_half_width = (0.003 + 0.010 * hash_unit(hash, SALT_YAW)) * style.width_scale;
            let bend = -0.20 + 0.40 * hash_unit(hash, SALT_VARIATION) + style.bend_bias;
            let lean = -0.10 + 0.20 * hash_unit(hash, SALT_PHASE);
            let shade = 0.78 + 0.40 * hash_unit(hash, SALT_DISTANCE);

            for y in 0..size {
                // Stored row 0 is the top of the image and samples as card uv 0,
                // which is the ground/base of the tuft.
                let v = (y as f32 + 0.5) / size as f32;
                if v < BASE_INSET || v > BASE_INSET + height {
                    continue;
                }
                let t = ((v - BASE_INSET) / height).clamp(0.0, 1.0);
                let raw_centre_x = base_x + bend * t * t + lean * t;
                let half_width = lerp(base_half_width, tip_half_width, t);
                // Keep every blade inside a transparent side margin so atlas
                // quadrants never touch and the card never reads as a tile.
                const SIDE_MARGIN: f32 = 0.02;
                let limit = 0.5 - half_width - SIDE_MARGIN;
                let centre_x = raw_centre_x.clamp(-limit, limit);
                let linear = [
                    lerp(style.base[0], style.tip[0], t) * shade,
                    lerp(style.base[1], style.tip[1], t) * shade,
                    lerp(style.base[2], style.tip[2], t) * shade,
                ];
                let srgb = linear.map(linear_to_srgb_byte);
                for x in 0..size {
                    let u = (x as f32 + 0.5) / size as f32 - 0.5;
                    let distance = (u - centre_x).abs() - half_width;
                    let coverage = ((-distance) / aa + 0.5).clamp(0.0, 1.0);
                    if coverage <= 0.0 {
                        continue;
                    }
                    let offset = ((y * size + x) * 4) as usize;
                    let current = f32::from(pixels[offset + 3]) / 255.0;
                    if coverage > current {
                        pixels[offset] = srgb[0];
                        pixels[offset + 1] = srgb[1];
                        pixels[offset + 2] = srgb[2];
                        pixels[offset + 3] = (coverage * 255.0).round() as u8;
                    }
                }
            }
        }

        let mips = build_card_mips(size, pixels);
        Self { size, mips }
    }

    /// Side length of every mip level (all levels are square).
    pub fn size(&self) -> u32 {
        self.size
    }

    pub fn mip_level_count(&self) -> u32 {
        self.mips.len() as u32
    }

    /// Mip levels from full size down to 1x1, tightly packed RGBA8.
    pub fn mips(&self) -> &[Vec<u8>] {
        &self.mips
    }

    pub fn mip(&self, level: usize) -> Option<&[u8]> {
        self.mips.get(level).map(Vec::as_slice)
    }

    /// Full-resolution RGBA8 pixels.
    pub fn rgba8(&self) -> &[u8] {
        &self.mips[0]
    }
}

impl Default for VegetationCard {
    fn default() -> Self {
        Self::generate()
    }
}

/// A 2x2 atlas of the [`GRASS_CARD_VARIANTS`] cards.
///
/// The atlas keeps the single `texture_2d<f32>` binding (no layout change) and
/// still gives every variant its own clean mip chain: level `L` is a
/// `(2 * card_extent)` square with one variant per quadrant. Cards carry wide
/// transparent margins, so linear filtering at a quadrant seam only mixes
/// transparent texels.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct VegetationCardAtlas {
    card_size: u32,
    size: u32,
    variants: u32,
    mips: Vec<Vec<u8>>,
}

impl VegetationCardAtlas {
    /// Build all variants and pack each mip level into a 2x2 atlas.
    pub fn generate() -> Self {
        let cards: Vec<VegetationCard> = (0..GRASS_CARD_VARIANTS)
            .map(VegetationCard::generate_variant)
            .collect();
        let level_count = cards[0].mip_level_count();
        let size = GRASS_CARD_SIZE * 2;
        let mut mips = Vec::with_capacity(level_count as usize);
        for level in 0..level_count {
            let card_extent = (GRASS_CARD_SIZE >> level).max(1);
            let atlas_extent = card_extent * 2;
            let mut atlas = vec![0u8; (atlas_extent * atlas_extent * 4) as usize];
            for (variant, card) in cards.iter().enumerate() {
                let col = (variant as u32) % 2;
                let row = (variant as u32) / 2;
                let source = card
                    .mip(level as usize)
                    .expect("all variants share the same mip count");
                let row_bytes = (card_extent * 4) as usize;
                for y in 0..card_extent {
                    let src_start = (y * card_extent * 4) as usize;
                    let dst_y = row * card_extent + y;
                    let dst_x = col * card_extent;
                    let dst_start = ((dst_y * atlas_extent + dst_x) * 4) as usize;
                    atlas[dst_start..dst_start + row_bytes]
                        .copy_from_slice(&source[src_start..src_start + row_bytes]);
                }
            }
            mips.push(atlas);
        }
        Self {
            card_size: GRASS_CARD_SIZE,
            size,
            variants: GRASS_CARD_VARIANTS,
            mips,
        }
    }

    /// Side length of the packed atlas (twice the card size).
    pub fn size(&self) -> u32 {
        self.size
    }

    /// Side length of one card inside the atlas.
    pub fn card_size(&self) -> u32 {
        self.card_size
    }

    /// Number of packed card variants.
    pub fn variants(&self) -> u32 {
        self.variants
    }

    pub fn mip_level_count(&self) -> u32 {
        self.mips.len() as u32
    }

    pub fn mips(&self) -> &[Vec<u8>] {
        &self.mips
    }

    pub fn mip(&self, level: usize) -> Option<&[u8]> {
        self.mips.get(level).map(Vec::as_slice)
    }

    /// Full-resolution atlas pixels.
    pub fn rgba8(&self) -> &[u8] {
        &self.mips[0]
    }
}

impl Default for VegetationCardAtlas {
    fn default() -> Self {
        Self::generate()
    }
}

fn linear_to_srgb_byte(value: f32) -> u8 {
    let value = value.clamp(0.0, 1.0);
    let encoded = if value <= 0.003_130_8 {
        12.92 * value
    } else {
        1.055 * value.powf(1.0 / 2.4) - 0.055
    };
    (encoded * 255.0).round().clamp(0.0, 255.0) as u8
}

fn build_card_mips(size: u32, base: Vec<u8>) -> Vec<Vec<u8>> {
    let mut mips = vec![base];
    let mut width = size;
    while width > 1 {
        let half = width / 2;
        let previous = mips.last().expect("level 0 is always present");
        let mut next = vec![0u8; (half * half * 4) as usize];
        for y in 0..half {
            for x in 0..half {
                let mut alpha = 0.0f32;
                let mut colour = [0.0f32; 3];
                for dy in 0..2 {
                    for dx in 0..2 {
                        let source = (((y * 2 + dy) * width + (x * 2 + dx)) * 4) as usize;
                        let sample_alpha = f32::from(previous[source + 3]) / 255.0;
                        colour[0] += f32::from(previous[source]) * sample_alpha;
                        colour[1] += f32::from(previous[source + 1]) * sample_alpha;
                        colour[2] += f32::from(previous[source + 2]) * sample_alpha;
                        alpha += sample_alpha;
                    }
                }
                let target = ((y * half + x) * 4) as usize;
                if alpha > 0.0 {
                    next[target] = (colour[0] / alpha).round().clamp(0.0, 255.0) as u8;
                    next[target + 1] = (colour[1] / alpha).round().clamp(0.0, 255.0) as u8;
                    next[target + 2] = (colour[2] / alpha).round().clamp(0.0, 255.0) as u8;
                }
                // Coverage compositing keeps thin blades alive through mips
                // instead of averaging them below the alpha test threshold.
                let coverage = 1.0 - (1.0 - alpha / 4.0).powi(4);
                next[target + 3] = (coverage * 255.0).round().clamp(0.0, 255.0) as u8;
            }
        }
        mips.push(next);
        width = half;
    }
    mips
}

/// `splitmix64` finalizer; every step is integer-only and deterministic.
fn mix64(mut value: u64) -> u64 {
    value = (value ^ (value >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    value = (value ^ (value >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    value ^ (value >> 31)
}

/// Stable hash for one vegetation candidate.
///
/// The inputs are exactly the selected chunk, LOD and candidate index. The hash
/// is independent of map iteration, time, threads and RNG state.
pub fn vegetation_hash(chunk_x: u32, chunk_z: u32, lod: u32, index: u32) -> u64 {
    let mut state = 0x243F_6A88_85A3_08D3u64;
    state = mix64(state ^ u64::from(chunk_x).wrapping_mul(0x9E37_79B9_7F4A_7C15));
    state = mix64(state ^ u64::from(chunk_z).wrapping_mul(0xC2B2_AE3D_27D4_EB4F));
    state = mix64(state ^ u64::from(lod).wrapping_mul(0x1656_67B1_9E37_79F9));
    state = mix64(state ^ u64::from(index).wrapping_mul(0x85EB_CA6B_27D4_EB2F));
    state
}

fn hash_unit(hash: u64, salt: u64) -> f32 {
    let value = mix64(hash ^ salt.wrapping_mul(0x9E37_79B9_7F4A_7C15));
    // 24 high bits are exact in f32 and strictly below 1.
    ((value >> 40) as f32) * (1.0 / 16_777_216.0)
}

fn lerp(min: f32, max: f32, unit: f32) -> f32 {
    min + (max - min) * unit
}

const SALT_X: u64 = 0x01;
const SALT_Z: u64 = 0x02;
const SALT_YAW: u64 = 0x03;
const SALT_HEIGHT: u64 = 0x04;
const SALT_WIDTH: u64 = 0x05;
const SALT_VARIATION: u64 = 0x06;
const SALT_PHASE: u64 = 0x07;
const SALT_DISTANCE: u64 = 0x08;
const SALT_ACCEPT: u64 = 0x09;
const SALT_VARIANT: u64 = 0x0A;
const SALT_CLUMP_KEEP: u64 = 0x0B;
const SALT_CLUMP_SIBLING: u64 = 0x0C;
const SALT_SIBLING_HASH: u64 = 0x0D;
const SALT_SIBLING_SIZE: u64 = 0x0E;

/// Stable card variant for one candidate hash.
pub fn vegetation_variant(hash: u64) -> u32 {
    let unit = hash_unit(hash, SALT_VARIANT);
    ((unit * GRASS_CARD_VARIANTS as f32) as u32).min(GRASS_CARD_VARIANTS - 1)
}

/// Pack the card variant and the per-instance hue variation into the single
/// `transform.w` slot without changing the 32-byte instance layout.
///
/// The high-level value stays in `0..1`. The shader recovers
/// `variant = floor(value * variants)` and `hue = fract(value * variants)`.
pub fn vegetation_appearance(variant: u32, variation: f32) -> f32 {
    let variant = variant.min(GRASS_CARD_VARIANTS - 1) as f32;
    let variation = if variation.is_finite() {
        variation.clamp(0.0, 1.0 - f32::EPSILON)
    } else {
        0.0
    };
    ((variant + variation) / GRASS_CARD_VARIANTS as f32).min(1.0 - f32::EPSILON)
}

/// Decode [`vegetation_appearance`] into `(variant, hue)`.
pub fn decode_vegetation_appearance(appearance: f32) -> (u32, f32) {
    let value = if appearance.is_finite() {
        appearance.clamp(0.0, 1.0 - f32::EPSILON)
    } else {
        0.0
    };
    let scaled = value * GRASS_CARD_VARIANTS as f32;
    let variant = (scaled.floor() as u32).min(GRASS_CARD_VARIANTS - 1);
    (variant, (scaled - variant as f32).clamp(0.0, 1.0))
}

/// Placement counts for debugging and tests.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct VegetationPlacementStats {
    /// Near- and far-field candidates inspected.
    pub candidates: usize,
    /// Candidates rejected because `normal.y < VEGETATION_MIN_NORMAL_Y`.
    pub rejected_slope: usize,
    /// Candidates whose terrain sample/normal was outside the world.
    pub rejected_out_of_world: usize,
    /// Candidates outside the configured distance range (including far-field
    /// samples that fall inside the near-field ring).
    pub rejected_distance: usize,
    /// Far-field candidates thinned by `far_density` / `density_falloff`.
    pub rejected_density: usize,
    /// Accepted candidates dropped because `max_instances` was reached.
    pub truncated: usize,
    /// Selected instances that came from the camera-centred near field.
    pub near_instances: usize,
    /// Selected instances that came from the far chunk field.
    pub far_instances: usize,
}

/// Deterministic placement result.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct VegetationPlacement {
    pub instances: Vec<VegetationInstance>,
    pub stats: VegetationPlacementStats,
    /// Frustum-culling and LOD counters for [`Self::instances`]. Input counts
    /// every accepted candidate before the frustum test and the instance
    /// budget; `visible` is the final list length and includes shadow-only
    /// tufts retained within `shadow_caster_distance`, so it matches both the
    /// uploaded colour instances and the caster prefix source. `culled`
    /// includes invalid transforms, frustum-rejected tufts beyond the caster
    /// distance and the budget-truncated tail. `lod_counts` counts the visible
    /// near/mid bands (shadow-only tufts included).
    pub culling: CullingStats,
    /// Selected instances that are close enough to cast into the shared
    /// terrain CSM. The list is nearest-first, so this is a prefix of
    /// [`Self::instances`] and the caster pass can draw the same buffer.
    pub shadow_casters: usize,
    /// Full nearest-first candidate list uploaded when
    /// [`VegetationSettings::gpu_culling`] is on, including tufts the CPU
    /// frustum would reject. Empty on the default CPU path. The compute pass
    /// compacts this list into the same visible prefix as [`Self::instances`],
    /// so the two representations stay comparable in tests.
    pub gpu_candidates: Vec<VegetationInstance>,
}

#[derive(Clone, Copy, Debug)]
struct VegetationCandidate {
    distance: f32,
    ordinal: u32,
    near: bool,
    instance: VegetationInstance,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum CachedReject {
    None,
    Slope,
    OutOfWorld,
}

#[derive(Clone, Copy, Debug)]
struct CachedVegetationCell {
    x: f32,
    y: f32,
    z: f32,
    yaw: f32,
    height: f32,
    width: f32,
    /// Packed variant + hue (see [`vegetation_appearance`]).
    appearance: f32,
    phase: f32,
    accept_roll: f32,
    reject: CachedReject,
}

/// Residency cache for the world-anchored near-field cell grid.
///
/// The near field is rebuilt only when the sanitized settings change or the
/// camera crosses a near-cell boundary. Within one cell the exact same cached
/// tufts are reused, so small camera moves do not regenerate grass or re-sample
/// the heightmap. [`Self::clear`] is for a changed heightmap/configuration.
///
/// The grid is centred on the camera cell centre, not the exact camera
/// position, so the cached set is stable until the anchor cell changes. Tufts
/// stay world-anchored: `camera_origin` is only subtracted when an instance is
/// packed for the current frame.
#[derive(Debug, Default)]
pub struct VegetationCellCache {
    settings: Option<VegetationSettings>,
    cell_size: f32,
    anchor: Option<(i64, i64)>,
    cells: Vec<CachedVegetationCell>,
    rebuilds: u64,
}

impl VegetationCellCache {
    /// Number of full near-field rebuilds since creation (or [`Self::clear`]
    /// keeps the counter; a rebuild increments it).
    pub fn rebuilds(&self) -> u64 {
        self.rebuilds
    }

    /// Number of resident near-field tufts, including cells that were rejected
    /// for slope or world bounds (so their counters stay deterministic) and
    /// siblings added by the clump mask.
    pub fn len(&self) -> usize {
        self.cells.len()
    }

    pub fn is_empty(&self) -> bool {
        self.cells.is_empty()
    }

    /// Cell side in metres for the current cached settings; `0` when the near
    /// field is disabled.
    pub fn cell_size(&self) -> f32 {
        self.cell_size
    }

    /// Drop cached cells before a heightmap/configuration change. The rebuild
    /// counter is diagnostic state and is intentionally retained.
    pub fn clear(&mut self) {
        self.cells.clear();
        self.settings = None;
        self.cell_size = 0.0;
        self.anchor = None;
    }

    fn cells(&self) -> &[CachedVegetationCell] {
        &self.cells
    }

    /// Rebuild the cached grid when the anchor cell or settings changed.
    /// Returns `true` when a rebuild happened.
    fn sync(
        &mut self,
        terrain: &Terrain,
        camera_origin: [f64; 3],
        settings: &VegetationSettings,
    ) -> bool {
        let Some(cell_size) = near_cell_size(settings) else {
            self.cells.clear();
            self.settings = Some(*settings);
            self.cell_size = 0.0;
            self.anchor = None;
            return false;
        };
        let cell_f64 = f64::from(cell_size);
        let anchor = (
            (camera_origin[0] / cell_f64).floor() as i64,
            (camera_origin[2] / cell_f64).floor() as i64,
        );
        if self.settings == Some(*settings)
            && self.cell_size == cell_size
            && self.anchor == Some(anchor)
        {
            return false;
        }

        let radius = settings.near_radius.min(settings.max_distance).max(0.0) as f64;
        let center_x = (anchor.0 as f64 + 0.5) * cell_f64;
        let center_z = (anchor.1 as f64 + 0.5) * cell_f64;
        let min_x = ((center_x - radius) / cell_f64).floor() as i64;
        let max_x = ((center_x + radius) / cell_f64).floor() as i64;
        let min_z = ((center_z - radius) / cell_f64).floor() as i64;
        let max_z = ((center_z + radius) / cell_f64).floor() as i64;
        let radius_squared = radius * radius;
        let height_scale = terrain.config().height_scale;
        let mut cells = Vec::new();

        for cell_z in min_z..=max_z {
            for cell_x in min_x..=max_x {
                let hash = cell_hash(cell_x, cell_z);
                let x = (cell_x as f64 + f64::from(hash_unit(hash, SALT_X))) * cell_f64;
                let z = (cell_z as f64 + f64::from(hash_unit(hash, SALT_Z))) * cell_f64;
                let dx = x - center_x;
                let dz = z - center_z;
                if dx * dx + dz * dz > radius_squared {
                    continue;
                }
                // Low-frequency clump mask: thin the gaps, then add a nearby
                // sibling in dense patches. Expected density stays close to the
                // configured near density, but spacing is no longer uniform.
                let clump_hash = clump_hash(cell_x, cell_z);
                let clump = hash_unit(clump_hash, SALT_CLUMP_KEEP);
                let keep_roll = hash_unit(hash, SALT_CLUMP_KEEP);
                let sibling_roll = hash_unit(hash, SALT_CLUMP_SIBLING);
                if clump < 0.30 && keep_roll < 0.58 {
                    continue;
                }
                let base = build_cached_cell(
                    terrain,
                    x as f32,
                    z as f32,
                    hash,
                    settings,
                    height_scale,
                    1.0,
                );
                cells.push(base);

                if clump > 0.62 && sibling_roll < 0.55 {
                    let sibling_hash = mix64(hash ^ SALT_SIBLING_HASH);
                    let angle =
                        f64::from(hash_unit(sibling_hash, SALT_PHASE)) * std::f64::consts::TAU;
                    let offset =
                        cell_f64 * (0.16 + 0.30 * f64::from(hash_unit(sibling_hash, SALT_WIDTH)));
                    let sibling_x = x + angle.cos() * offset;
                    let sibling_z = z + angle.sin() * offset;
                    let sx = sibling_x - center_x;
                    let sz = sibling_z - center_z;
                    if sx * sx + sz * sz > radius_squared {
                        continue;
                    }
                    let sibling = build_cached_cell(
                        terrain,
                        sibling_x as f32,
                        sibling_z as f32,
                        sibling_hash,
                        settings,
                        height_scale,
                        0.82 + 0.18 * hash_unit(sibling_hash, SALT_SIBLING_SIZE),
                    );
                    if sibling.reject == CachedReject::None {
                        cells.push(sibling);
                    }
                }
            }
        }

        self.cells = cells;
        self.settings = Some(*settings);
        self.cell_size = cell_size;
        self.anchor = Some(anchor);
        self.rebuilds = self.rebuilds.saturating_add(1);
        true
    }
}

fn cell_hash(cell_x: i64, cell_z: i64) -> u64 {
    vegetation_hash(
        cell_x as u32,
        cell_z as u32,
        (cell_x >> 32) as u32,
        (cell_z >> 32) as u32,
    )
}

fn clump_hash(cell_x: i64, cell_z: i64) -> u64 {
    cell_hash(
        cell_x.div_euclid(GRASS_CLUMP_CELLS),
        cell_z.div_euclid(GRASS_CLUMP_CELLS),
    )
}

/// Sample one near-field tuft at a world position. `size_scale` lets a clump
/// sibling be slightly younger/smaller without changing any setting.
fn build_cached_cell(
    terrain: &Terrain,
    x: f32,
    z: f32,
    hash: u64,
    settings: &VegetationSettings,
    height_scale: f32,
    size_scale: f32,
) -> CachedVegetationCell {
    let mut cached = CachedVegetationCell {
        x,
        y: 0.0,
        z,
        yaw: 0.0,
        height: 0.0,
        width: 0.0,
        appearance: 0.0,
        phase: 0.0,
        accept_roll: hash_unit(hash, SALT_ACCEPT),
        reject: CachedReject::OutOfWorld,
    };
    let Some(sample) = terrain.sample_at(x, z) else {
        return cached;
    };
    let Some(normal) = terrain.normal_at(x, z) else {
        return cached;
    };
    if normal.y < VEGETATION_MIN_NORMAL_Y {
        cached.reject = CachedReject::Slope;
        return cached;
    }
    let size_scale = if size_scale.is_finite() {
        size_scale.clamp(0.0, 1.0)
    } else {
        1.0
    };
    cached.y = sample * height_scale;
    cached.yaw = hash_unit(hash, SALT_YAW) * std::f32::consts::TAU;
    cached.height = (lerp(
        settings.min_height,
        settings.max_height,
        hash_unit(hash, SALT_HEIGHT),
    ) * size_scale)
        .clamp(settings.min_height, settings.max_height);
    cached.width = (lerp(
        settings.min_width,
        settings.max_width,
        hash_unit(hash, SALT_WIDTH),
    ) * size_scale)
        .clamp(settings.min_width, settings.max_width);
    cached.appearance =
        vegetation_appearance(vegetation_variant(hash), hash_unit(hash, SALT_VARIATION));
    cached.phase = hash_unit(hash, SALT_PHASE) * std::f32::consts::TAU;
    cached.reject = CachedReject::None;
    cached
}

/// Cell size that keeps the near-field square below
/// [`MAX_VEGETATION_NEAR_CELLS`]. Large radii therefore reduce density instead
/// of allocating millions of cells in one frame.
fn near_cell_size(settings: &VegetationSettings) -> Option<f32> {
    let radius = settings.near_radius.min(settings.max_distance);
    if radius <= 0.0 || settings.near_density <= 0.0 {
        return None;
    }
    let requested = 1.0 / settings.near_density.sqrt();
    let cap = 2.0 * radius / (MAX_VEGETATION_NEAR_CELLS as f32).sqrt();
    Some(requested.max(cap).max(0.05))
}

fn density_acceptance(distance: f32, sample_density: f32, settings: &VegetationSettings) -> f32 {
    if sample_density <= f32::EPSILON {
        return 1.0;
    }
    let beyond = (distance - settings.near_radius).max(0.0);
    let decay = if settings.density_falloff <= 0.0 {
        0.0
    } else {
        (-beyond / settings.density_falloff).exp()
    };
    let target = settings.far_density
        + (settings.near_density - settings.far_density) * decay.clamp(0.0, 1.0);
    (target / sample_density).clamp(0.0, 1.0)
}

/// Distance band for one vegetation instance.
///
/// * `Near` — full card, full near density.
/// * `Mid` — reduced card size and thinned near-field density; far-field
///   acceptance also decays toward `far_density`.
/// * `Far` — outside `max_distance`; the instance is skipped. This is the
///   billboard/skip band and keeps one draw call for everything that remains.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum VegetationLodBand {
    Near,
    Mid,
    Far,
}

/// Select the LOD band for a camera distance using sanitized settings.
pub fn vegetation_lod_band(distance: f32, settings: VegetationSettings) -> VegetationLodBand {
    lod_band(distance, &settings.sanitized())
}

fn lod_band(distance: f32, settings: &VegetationSettings) -> VegetationLodBand {
    match settings.lod_thresholds().select(distance) {
        InstancedLod::Near => VegetationLodBand::Near,
        InstancedLod::Mid => VegetationLodBand::Mid,
        InstancedLod::Far => VegetationLodBand::Far,
    }
}

/// Conservative world-space bounds of one packed tuft.
///
/// `position` is camera-relative (the renderer path), so the result is too.
/// The static crossed cards span `width` across and `height` up from the base;
/// a sphere around that box keeps the test conservative and cheap. The radius
/// additionally covers the shader's static lean and the maximum wind sway of the
/// tip, so a tuft whose *animated* blade crosses the frustum edge is not
/// culled while it still contributes visible pixels:
///
/// ```text
/// radius = 0.5 * hypot(height, width)
///        + height * (0.06 + 0.25 * wind_strength)
/// ```
///
/// `0.06 * height` is the `vegetation.wgsl` lean and
/// `0.25 * wind_strength * height` is the largest quadratic sway coefficient;
/// the margin is added radially, so it also covers the shader's smaller `z`
/// sway (`0.35` of `x`). The margin is intentionally conservative and may
/// retain a card just outside the exact static box.
fn vegetation_instance_bounds(
    instance: &VegetationInstance,
    settings: &VegetationSettings,
) -> InstanceBounds {
    let height = instance.transform[1];
    let width = instance.transform[2];
    let center = Vec3::new(
        instance.position[0],
        instance.position[1] + height * 0.5,
        instance.position[2],
    );
    let radius = 0.5 * (height * height + width * width).sqrt();
    InstanceBounds::sphere(
        center,
        radius + vegetation_wind_margin(height, settings.wind_strength),
    )
}

/// Fraction of the card height moved sideways by the shader's static lean
/// (`vegetation.wgsl`: `0.06 * height01^2 * height`).
const VEGETATION_LEAN_HEIGHT_FRACTION: f32 = 0.06;

/// Fraction of the card height moved by one unit of `wind_strength` at the tip
/// (`vegetation.wgsl`: `0.25 * wind_strength * height01^2 * height`).
const VEGETATION_WIND_HEIGHT_FRACTION: f32 = 0.25;

/// Extra card-sphere radius for the shader's lean and wind sway.
fn vegetation_wind_margin(height: f32, wind_strength: f32) -> f32 {
    let height = if height.is_finite() {
        height.max(0.0)
    } else {
        0.0
    };
    let wind = if wind_strength.is_finite() {
        wind_strength.max(0.0)
    } else {
        0.0
    };
    height * (VEGETATION_LEAN_HEIGHT_FRACTION + VEGETATION_WIND_HEIGHT_FRACTION * wind)
}

/// LOD band for the culling counters. Instances are already inside the
/// configured distance range, so only `Near`/`Mid` can be visible.
fn culling_lod(distance: f32, settings: &VegetationSettings) -> InstancedLod {
    match settings.lod_thresholds().select(distance) {
        InstancedLod::Near => InstancedLod::Near,
        _ => InstancedLod::Mid,
    }
}

fn distance_lod_scale(distance: f32, settings: &VegetationSettings) -> f32 {
    let mid = settings
        .mid_distance
        .clamp(settings.min_distance, settings.max_distance);
    let far = settings.max_distance.max(mid);
    if far <= mid || distance <= mid {
        return 1.0;
    }
    let t = ((distance - mid) / (far - mid)).clamp(0.0, 1.0);
    let smooth = t * t * (3.0 - 2.0 * t);
    lerp(1.0, settings.far_scale, smooth)
}

/// Generate deterministic camera-relative tuft instances with a fresh cache.
///
/// This is the stateless convenience wrapper; renderers should call
/// [`place_vegetation_with_cache`] once per frame so the near grid survives
/// small camera moves. Neither wrapper frustum-culls; use
/// [`place_vegetation_with_cache_and_frustum`] when a camera frustum is
/// available.
pub fn place_vegetation(
    terrain: &Terrain,
    plans: &[TerrainDrawPlan],
    camera_origin: [f64; 3],
    settings: VegetationSettings,
) -> VegetationPlacement {
    let mut cache = VegetationCellCache::default();
    place_vegetation_with_cache(terrain, plans, camera_origin, settings, &mut cache)
}

/// Generate deterministic camera-relative tuft instances using a resident
/// near-field cell cache.
///
/// The near field is a world-aligned grid anchored to the camera cell centre;
/// the far field reuses the selected terrain chunks. Both feed one list sorted
/// nearest-first before the budget is applied. No clocks, RNG or GPU resources
/// are involved.
pub fn place_vegetation_with_cache(
    terrain: &Terrain,
    plans: &[TerrainDrawPlan],
    camera_origin: [f64; 3],
    settings: VegetationSettings,
    cache: &mut VegetationCellCache,
) -> VegetationPlacement {
    place_vegetation_with_cache_and_frustum(terrain, plans, camera_origin, settings, cache, None)
}

/// Generate and frustum-cull deterministic camera-relative tuft instances.
///
/// The candidate list is built exactly like [`place_vegetation_with_cache`],
/// then filtered against `frustum` *before* the nearest-first sort and the
/// [`VegetationSettings::max_instances`] budget. Keeping the cull ahead of the
/// budget means off-screen tufts cannot consume slots that a visible tuft
/// needs. Visible instances keep their relative order, sizes and card
/// appearance, so the inside-frustum image is unchanged at the same LOD.
///
/// Shadow casters are the documented exception: a tuft rejected by the colour
/// frustum but within
/// [`VegetationSettings::shadow_caster_distance`] is retained. The caster pass
/// draws the nearest-first prefix of the same buffer, so retaining these tufts
/// prevents grass shadows from popping at the screen edge. They are also drawn
/// by the colour pass (already depth-tested); this is cheap and keeps one
/// instance buffer and one prefix design.
///
/// `frustum == None` only fills the LOD/invalid counters and keeps every
/// candidate; combined with [`VegetationSettings::frustum_culling`] this is the
/// A/B and legacy path. A frame built with
/// [`TerrainFrame::without_frustum`] passes `None` as well.
pub fn place_vegetation_with_cache_and_frustum(
    terrain: &Terrain,
    plans: &[TerrainDrawPlan],
    camera_origin: [f64; 3],
    settings: VegetationSettings,
    cache: &mut VegetationCellCache,
    frustum: Option<&Frustum>,
) -> VegetationPlacement {
    let settings = settings.sanitized();
    let mut placement = VegetationPlacement::default();
    if !settings.is_effective() {
        return placement;
    }
    let height_scale = terrain.config().height_scale;
    let mut candidates: Vec<VegetationCandidate> = Vec::new();
    let mut ordinal = 0u32;

    cache.sync(terrain, camera_origin, &settings);
    for cell in cache.cells() {
        placement.stats.candidates += 1;
        match cell.reject {
            CachedReject::OutOfWorld => {
                placement.stats.rejected_out_of_world += 1;
                continue;
            }
            CachedReject::Slope => {
                placement.stats.rejected_slope += 1;
                continue;
            }
            CachedReject::None => {}
        }
        let relative = camera_relative_position(Vec3::new(cell.x, cell.y, cell.z), camera_origin);
        let distance = Vec3::from(relative).length();
        if !distance.is_finite()
            || distance < settings.min_distance
            || distance > settings.max_distance
        {
            placement.stats.rejected_distance += 1;
            continue;
        }
        let band = lod_band(distance, &settings);
        if band == VegetationLodBand::Far {
            placement.stats.rejected_distance += 1;
            continue;
        }
        if band == VegetationLodBand::Mid && cell.accept_roll > settings.mid_density_scale {
            placement.stats.rejected_density += 1;
            continue;
        }
        let scale = distance_lod_scale(distance, &settings);
        candidates.push(VegetationCandidate {
            distance,
            ordinal,
            near: true,
            instance: VegetationInstance {
                position: [relative[0], relative[1], relative[2], cell.phase],
                transform: [
                    cell.yaw,
                    cell.height * scale,
                    cell.width * scale,
                    cell.appearance,
                ],
            },
        });
        ordinal = ordinal.wrapping_add(1);
    }

    // Sparse far field on the same selected chunks as the terrain draws.
    if settings.tufts_per_chunk > 0 && settings.far_density > 0.0 {
        for plan in plans {
            let bounds = plan.bounds;
            let span_x = bounds.max_x - bounds.min_x;
            let span_z = bounds.max_z - bounds.min_z;
            let area = (span_x * span_z).max(f32::EPSILON);
            let sample_density = settings.tufts_per_chunk as f32 / area;
            for index in 0..settings.tufts_per_chunk {
                placement.stats.candidates += 1;
                let hash = vegetation_hash(plan.chunk.x, plan.chunk.z, plan.lod, index);
                let x = bounds.min_x + span_x * hash_unit(hash, SALT_X);
                let z = bounds.min_z + span_z * hash_unit(hash, SALT_Z);
                let Some(sample) = terrain.sample_at(x, z) else {
                    placement.stats.rejected_out_of_world += 1;
                    continue;
                };
                let Some(normal) = terrain.normal_at(x, z) else {
                    placement.stats.rejected_out_of_world += 1;
                    continue;
                };
                if normal.y < VEGETATION_MIN_NORMAL_Y {
                    placement.stats.rejected_slope += 1;
                    continue;
                }
                let world = Vec3::new(x, sample * height_scale, z);
                let relative = camera_relative_position(world, camera_origin);
                let distance = Vec3::from(relative).length();
                if !distance.is_finite()
                    || distance < settings.min_distance
                    || distance > settings.max_distance
                    || distance <= settings.near_radius
                {
                    placement.stats.rejected_distance += 1;
                    continue;
                }
                if hash_unit(hash, SALT_ACCEPT)
                    > density_acceptance(distance, sample_density, &settings)
                {
                    placement.stats.rejected_density += 1;
                    continue;
                }
                let scale = distance_lod_scale(distance, &settings);
                let yaw = hash_unit(hash, SALT_YAW) * std::f32::consts::TAU;
                let height = lerp(
                    settings.min_height,
                    settings.max_height,
                    hash_unit(hash, SALT_HEIGHT),
                ) * scale;
                let width = lerp(
                    settings.min_width,
                    settings.max_width,
                    hash_unit(hash, SALT_WIDTH),
                ) * scale;
                let appearance = vegetation_appearance(
                    vegetation_variant(hash),
                    hash_unit(hash, SALT_VARIATION),
                );
                let phase = hash_unit(hash, SALT_PHASE) * std::f32::consts::TAU;
                candidates.push(VegetationCandidate {
                    distance,
                    ordinal,
                    near: false,
                    instance: VegetationInstance {
                        position: [relative[0], relative[1], relative[2], phase],
                        transform: [yaw, height, width, appearance],
                    },
                });
                ordinal = ordinal.wrapping_add(1);
            }
        }
    }

    // Sort the accepted candidates nearest-first once. The CPU cull preserves
    // input order, so filtering this sorted list yields exactly the same
    // visible order as the previous cull-then-sort sequence. The GPU path also
    // uploads this full list so its compacted output can match the CPU prefix.
    candidates.sort_unstable_by(|left, right| {
        left.distance
            .total_cmp(&right.distance)
            .then_with(|| left.ordinal.cmp(&right.ordinal))
    });
    if settings.gpu_culling {
        placement.gpu_candidates.reserve(candidates.len());
        placement
            .gpu_candidates
            .extend(candidates.iter().map(|candidate| candidate.instance));
    }

    // Cull before the budget so off-screen tufts do not consume instance
    // slots. Tufts inside the shadow-caster distance are retained even when the
    // colour frustum rejects them: they must still write into the shared CSM,
    // otherwise grass just outside the view would pop out of nearby shadows.
    let shadow_retention = settings.shadow_caster_distance > 0.0;
    let culled = cull_instances_with_retention(
        frustum,
        &candidates,
        |candidate| {
            InstanceCull::new(
                vegetation_instance_bounds(&candidate.instance, &settings),
                culling_lod(candidate.distance, &settings),
            )
        },
        |candidate| shadow_retention && candidate.distance <= settings.shadow_caster_distance,
    );
    placement.culling = culled.stats;
    let mut candidates = culled.instances;

    let accepted = candidates.len();
    if accepted > settings.max_instances {
        candidates.truncate(settings.max_instances);
        placement.stats.truncated = accepted - settings.max_instances;
    }
    placement.instances.reserve(candidates.len());
    placement.culling.lod_counts = [0; INSTANCED_LOD_LEVELS];
    for candidate in candidates {
        if candidate.near {
            placement.stats.near_instances += 1;
        } else {
            placement.stats.far_instances += 1;
        }
        if settings.shadow_caster_distance > 0.0
            && candidate.distance <= settings.shadow_caster_distance
        {
            placement.shadow_casters += 1;
        }
        placement.culling.lod_counts[culling_lod(candidate.distance, &settings).index()] += 1;
        placement.instances.push(candidate.instance);
    }
    // The budget can drop a visible tail; keep `input == visible + culled` and
    // make `visible` match the uploaded instance count.
    placement.culling.visible = placement.instances.len();
    placement.culling.culled = placement
        .culling
        .input
        .saturating_sub(placement.culling.visible);
    placement
}

/// GPU uniform for vegetation. Every member after the matrix is a `vec4`, so
/// the Rust and WGSL layouts stay 16-byte aligned; total size is 208 bytes.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct VegetationUniform {
    /// Camera-relative view-projection.
    pub view_proj: [[f32; 4]; 4],
    /// World-space camera origin in metres, `w` unused.
    pub camera_origin: [f32; 4],
    /// Unit direction toward the light, `w` unused.
    pub light_direction: [f32; 4],
    /// Linear RGB light colour premultiplied by intensity, `w` unused.
    pub light_color: [f32; 4],
    /// Linear RGB ambient irradiance, `w` unused.
    pub ambient: [f32; 4],
    /// Linear RGB blade base colour, `w` unused.
    pub base_color: [f32; 4],
    /// Linear RGB blade tip colour, `w` unused.
    pub tip_color: [f32; 4],
    /// `x` elapsed seconds, `y` wind strength, `z` colour variation,
    /// `w` grass-card alpha cutoff.
    pub params: [f32; 4],
    /// Linear RGB distance-fog colour, `w` unused.
    pub fog_color: [f32; 4],
    /// `x` fog density, `y` height falloff, `z` leaf/card lighting detail
    /// strength, `w` reserved.
    pub fog_params: [f32; 4],
}

impl VegetationUniform {
    /// Pack a sanitized vegetation uniform from the existing terrain frame.
    /// The atmosphere fog colour is reused when present; density and height
    /// falloff come from the vegetation settings.
    pub fn new(frame: &TerrainFrame<'_>, elapsed_seconds: f32) -> Self {
        Self::new_with_view_proj(frame, elapsed_seconds, None)
    }

    fn new_with_view_proj(
        frame: &TerrainFrame<'_>,
        elapsed_seconds: f32,
        view_proj_override: Option<Mat4>,
    ) -> Self {
        let settings = frame.vegetation.unwrap_or_default().sanitized();
        let direction = frame.light.unit_direction();
        let intensity = if frame.light.intensity.is_finite() {
            frame.light.intensity.max(0.0)
        } else {
            0.0
        };
        let light_color = finite_color(frame.light.color);
        let ambient = finite_color(frame.light.ambient);
        let fog_color = frame
            .atmosphere
            .map(|atmosphere| finite_color(atmosphere.sanitized().fog_color))
            .unwrap_or_else(|| finite_color(DEFAULT_VEGETATION_FOG_COLOR));
        let elapsed = if elapsed_seconds.is_finite() {
            elapsed_seconds.max(0.0)
        } else {
            0.0
        };
        Self {
            view_proj: view_proj_override
                .unwrap_or(frame.view_proj)
                .to_cols_array_2d(),
            camera_origin: [
                sanitize_origin_channel(frame.camera_origin[0]),
                sanitize_origin_channel(frame.camera_origin[1]),
                sanitize_origin_channel(frame.camera_origin[2]),
                0.0,
            ],
            light_direction: [direction.x, direction.y, direction.z, 0.0],
            light_color: [
                light_color[0] * intensity,
                light_color[1] * intensity,
                light_color[2] * intensity,
                0.0,
            ],
            ambient: [ambient[0], ambient[1], ambient[2], 0.0],
            base_color: color4(settings.base_color),
            tip_color: color4(settings.tip_color),
            params: [
                elapsed,
                settings.wind_strength,
                settings.color_variation,
                settings.alpha_cutoff,
            ],
            fog_color: color4(fog_color),
            fog_params: [
                settings.fog_density,
                settings.fog_height_falloff,
                settings.leaf_detail,
                0.0,
            ],
        }
    }

    /// Defined zero-ish uniform used before the first frame writes real data.
    pub fn disabled() -> Self {
        let default = VegetationSettings::default();
        let light = DirectionalLight::default();
        let direction = light.unit_direction();
        Self {
            view_proj: Mat4::IDENTITY.to_cols_array_2d(),
            camera_origin: [0.0; 4],
            light_direction: [direction.x, direction.y, direction.z, 0.0],
            light_color: [0.0; 4],
            ambient: [0.0; 4],
            base_color: color4(default.base_color),
            tip_color: color4(default.tip_color),
            params: [0.0; 4],
            fog_color: color4(DEFAULT_VEGETATION_FOG_COLOR),
            fog_params: [0.0; 4],
        }
    }
}

impl Default for VegetationUniform {
    fn default() -> Self {
        Self::disabled()
    }
}

fn sanitize_origin_channel(value: f64) -> f32 {
    if value.is_finite() && value.abs() <= f64::from(f32::MAX) {
        value as f32
    } else {
        0.0
    }
}

fn finite_color(color: [f32; 3]) -> [f32; 3] {
    std::array::from_fn(|index| {
        if color[index].is_finite() {
            color[index].max(0.0)
        } else {
            0.0
        }
    })
}

fn color4(color: [f32; 3]) -> [f32; 4] {
    let color = finite_color(color);
    [color[0], color[1], color[2], 1.0]
}

/// Vertex and instance layouts shared by the colour and shadow-caster
/// pipelines. Both must stay identical so one uploaded instance buffer can be
/// drawn into the terrain CSM without a second packing step.
pub(crate) fn vegetation_vertex_buffers() -> [wgpu::VertexBufferLayout<'static>; 2] {
    [vegetation_vertex_layout(), vegetation_instance_layout()]
}

/// Candidates processed by one GPU-culling workgroup. The shader hard-codes the
/// same `256`; keep the two in sync.
pub const VEGETATION_CULLING_WORKGROUP_SIZE: u32 = 256;

/// Size of the indexed-indirect arguments written by the compute pass.
pub const VEGETATION_INDIRECT_ARGS_BYTES: usize = 20;

/// Bytes in [`VegetationCullingUniform`].
pub const VEGETATION_CULLING_UNIFORM_BYTES: usize = 128;

/// What the adapter actually offers for the opt-in vegetation GPU path.
///
/// Both flags come from `AdapterChoice::capabilities` (compute shaders and
/// indirect execution). They are captured once at renderer creation; a device
/// that lacks either keeps the CPU path for the whole session.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct VegetationGpuSupport {
    /// Compute shaders can be created.
    pub compute: bool,
    /// Indirect draw execution is available.
    pub indirect: bool,
}

impl VegetationGpuSupport {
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

/// Diagnostics for the opt-in GPU vegetation path.
///
/// `requested` mirrors [`VegetationSettings::gpu_culling`] for the last
/// prepared frame. `active` is `true` only when the path was requested, the
/// adapter supports it and non-empty candidates were uploaded, so tests can
/// distinguish "not requested" from "fell back". The GPU writes the compact
/// instance count into the indirect buffer; this struct deliberately reports
/// CPU-side counts and dispatch status without a mandatory readback.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct VegetationGpuCullingStats {
    /// [`VegetationSettings::gpu_culling`] for the last frame.
    pub requested: bool,
    /// Device supports compute shaders and indirect draws.
    pub supported: bool,
    /// Compute pass and indirect draw were encoded for the last frame.
    pub active: bool,
    /// Why the requested path is unavailable; `None` when supported or not
    /// requested.
    pub fallback_reason: Option<&'static str>,
    /// Candidates uploaded for the GPU pass; `0` when inactive.
    pub candidate_count: usize,
    /// Workgroups dispatched by the cull/compact passes; `0` when inactive.
    pub dispatch_workgroups: u32,
    /// The colour pass used `draw_indexed_indirect`.
    pub indirect_draw: bool,
    /// Instance slots in the compact output buffer.
    pub output_capacity: usize,
    /// CPU reference visible count (also the uploaded caster source).
    pub cpu_visible: usize,
    /// CPU reference culled count.
    pub cpu_culled: usize,
    /// Hi-Z occlusion was requested in the same frame.
    pub occlusion_requested: bool,
    /// The Hi-Z pyramid was built and used by the cull shader.
    pub occlusion_active: bool,
    /// Frustum-visible candidates that reached the Hi-Z test (last readback).
    pub occlusion_tested: usize,
    /// Additional candidates the Hi-Z test rejected (last readback), reported
    /// separately from [`Self::cpu_culled`].
    pub occlusion_culled: usize,
}

/// Uniform consumed by `vegetation_culling.wgsl`. Six normalised planes plus
/// two `vec4`s keep the Rust and WGSL layouts 16-byte aligned (128 bytes).
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct VegetationCullingUniform {
    /// Normalised camera-relative frustum planes.
    pub planes: [[f32; 4]; 6],
    /// `x` min distance, `y` max distance, `z` shadow-caster distance,
    /// `w` wind strength.
    pub params: [f32; 4],
    /// `x` candidate count, `y` instance budget, `z` frustum usable,
    /// `w` reserved.
    pub limits: [u32; 4],
}

impl VegetationCullingUniform {
    fn new(
        settings: &VegetationSettings,
        frustum: Option<&Frustum>,
        candidate_count: usize,
    ) -> Self {
        let usable = frustum.filter(|frustum| frustum.is_usable());
        let mut planes = [[0.0f32; 4]; 6];
        if let Some(frustum) = usable {
            planes = *frustum.planes();
        }
        Self {
            planes,
            params: [
                settings.min_distance,
                settings.max_distance,
                settings.shadow_caster_distance,
                settings.wind_strength,
            ],
            limits: [
                candidate_count.min(u32::MAX as usize) as u32,
                settings.max_instances.min(u32::MAX as usize) as u32,
                u32::from(usable.is_some()),
                0,
            ],
        }
    }
}

/// GPU resources for the opt-in vegetation cull.
struct VegetationGpuCulling {
    /// `prepare_candidates`, `scan_chunks`, `compact_instances`.
    pipelines: [wgpu::ComputePipeline; 3],
    bind_group_layout: wgpu::BindGroupLayout,
    bind_group: Option<wgpu::BindGroup>,
    /// Group 1: conservative Hi-Z uniform/pyramid/statistics. Always present so
    /// the shader layout is static; the disabled uniform keeps the exact
    /// frustum-only arithmetic.
    hiz_bind_group: Option<wgpu::BindGroup>,
    uniform: wgpu::Buffer,
    candidates: wgpu::Buffer,
    candidate_capacity: usize,
    visible: wgpu::Buffer,
    output_capacity: usize,
    chunk_counts: wgpu::Buffer,
    chunk_offsets: wgpu::Buffer,
    chunk_capacity: usize,
    indirect: wgpu::Buffer,
    active: bool,
    candidate_count: usize,
    dispatch_workgroups: u32,
}

impl VegetationGpuCulling {
    fn new(device: &wgpu::Device, hiz_layout: &wgpu::BindGroupLayout) -> Self {
        let uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-vegetation-cull-uniform"),
            size: VEGETATION_CULLING_UNIFORM_BYTES as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        let candidate_capacity = 256;
        let candidates = create_culling_candidate_buffer(device, candidate_capacity);
        let visible = create_culling_output_buffer(device, candidate_capacity);
        let chunk_capacity = culling_chunk_capacity(candidate_capacity);
        let (chunk_counts, chunk_offsets) = create_culling_chunk_buffers(device, chunk_capacity);
        let indirect = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-vegetation-indirect"),
            size: VEGETATION_INDIRECT_ARGS_BYTES as u64,
            usage: wgpu::BufferUsages::INDIRECT
                | wgpu::BufferUsages::STORAGE
                | wgpu::BufferUsages::COPY_SRC
                | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        let bind_group_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-vegetation-cull-bgl"),
            entries: &[
                wgpu::BindGroupLayoutEntry {
                    binding: 0,
                    visibility: wgpu::ShaderStages::COMPUTE,
                    ty: wgpu::BindingType::Buffer {
                        ty: wgpu::BufferBindingType::Uniform,
                        has_dynamic_offset: false,
                        min_binding_size: wgpu::BufferSize::new(
                            VEGETATION_CULLING_UNIFORM_BYTES as u64,
                        ),
                    },
                    count: None,
                },
                storage_entry(1, true, VEGETATION_INSTANCE_BYTES as u64),
                storage_entry(2, false, 4),
                storage_entry(3, false, 4),
                storage_entry(4, false, VEGETATION_INSTANCE_BYTES as u64),
                storage_entry(5, false, VEGETATION_INDIRECT_ARGS_BYTES as u64),
            ],
        });
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-vegetation-cull-layout"),
            bind_group_layouts: &[Some(&bind_group_layout), Some(hiz_layout)],
            immediate_size: 0,
        });
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("oncraft-vegetation-cull-shader"),
            source: wgpu::ShaderSource::Wgsl(
                include_str!("shaders/vegetation_culling.wgsl").into(),
            ),
        });
        let pipelines = std::array::from_fn(|index| {
            let entry = ["prepare_candidates", "scan_chunks", "compact_instances"][index];
            device.create_compute_pipeline(&wgpu::ComputePipelineDescriptor {
                label: Some(match index {
                    0 => "oncraft-vegetation-cull-prepare",
                    1 => "oncraft-vegetation-cull-scan",
                    _ => "oncraft-vegetation-cull-compact",
                }),
                layout: Some(&pipeline_layout),
                module: &shader,
                entry_point: Some(entry),
                compilation_options: wgpu::PipelineCompilationOptions::default(),
                cache: None,
            })
        });
        let mut gpu = Self {
            pipelines,
            bind_group_layout,
            bind_group: None,
            hiz_bind_group: None,
            uniform,
            candidates,
            candidate_capacity,
            visible,
            output_capacity: candidate_capacity,
            chunk_counts,
            chunk_offsets,
            chunk_capacity,
            indirect,
            active: false,
            candidate_count: 0,
            dispatch_workgroups: 0,
        };
        gpu.rebuild_bind_group(device);
        gpu
    }

    fn rebuild_bind_group(&mut self, device: &wgpu::Device) {
        self.bind_group = Some(device.create_bind_group(&wgpu::BindGroupDescriptor {
            label: Some("oncraft-vegetation-cull-bg"),
            layout: &self.bind_group_layout,
            entries: &[
                wgpu::BindGroupEntry {
                    binding: 0,
                    resource: self.uniform.as_entire_binding(),
                },
                wgpu::BindGroupEntry {
                    binding: 1,
                    resource: self.candidates.as_entire_binding(),
                },
                wgpu::BindGroupEntry {
                    binding: 2,
                    resource: self.chunk_counts.as_entire_binding(),
                },
                wgpu::BindGroupEntry {
                    binding: 3,
                    resource: self.chunk_offsets.as_entire_binding(),
                },
                wgpu::BindGroupEntry {
                    binding: 4,
                    resource: self.visible.as_entire_binding(),
                },
                wgpu::BindGroupEntry {
                    binding: 5,
                    resource: self.indirect.as_entire_binding(),
                },
            ],
        }));
    }

    fn ensure_capacity(&mut self, device: &wgpu::Device, needed: usize) {
        if needed <= self.candidate_capacity {
            return;
        }
        let capacity = needed.next_power_of_two().max(256);
        self.candidates = create_culling_candidate_buffer(device, capacity);
        self.visible = create_culling_output_buffer(device, capacity);
        self.candidate_capacity = capacity;
        self.output_capacity = capacity;
        let chunks = culling_chunk_capacity(capacity);
        if chunks > self.chunk_capacity {
            let (counts, offsets) = create_culling_chunk_buffers(device, chunks);
            self.chunk_counts = counts;
            self.chunk_offsets = offsets;
            self.chunk_capacity = chunks;
        }
        // Bind groups reference whole buffers; reallocation invalidates them.
        self.rebuild_bind_group(device);
    }

    fn prepare(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        settings: &VegetationSettings,
        frustum: Option<&Frustum>,
        candidates: &[VegetationInstance],
        hiz_bind_group: Option<&wgpu::BindGroup>,
    ) {
        self.active = false;
        self.candidate_count = 0;
        self.dispatch_workgroups = 0;
        self.hiz_bind_group = hiz_bind_group.cloned();
        if candidates.is_empty() || self.hiz_bind_group.is_none() {
            return;
        }
        self.ensure_capacity(device, candidates.len());
        queue.write_buffer(&self.candidates, 0, bytemuck::cast_slice(candidates));
        queue.write_buffer(
            &self.uniform,
            0,
            bytemuck::bytes_of(&VegetationCullingUniform::new(
                settings,
                frustum,
                candidates.len(),
            )),
        );
        self.candidate_count = candidates.len();
        self.dispatch_workgroups =
            (candidates.len() as u32).div_ceil(VEGETATION_CULLING_WORKGROUP_SIZE);
        self.active = true;
    }

    fn encode(&self, encoder: &mut wgpu::CommandEncoder) {
        let Some(bind_group) = &self.bind_group else {
            return;
        };
        let Some(hiz_bind_group) = &self.hiz_bind_group else {
            return;
        };
        // One dispatch per compute pass: wgpu inserts the storage-buffer
        // barriers between passes, so the ordered scan and the compact scatter
        // always observe the previous stage on every device. All three passes
        // still share one command encoder and one submission.
        for (index, workgroups) in [
            (0usize, self.dispatch_workgroups),
            (1, 1),
            (2, self.dispatch_workgroups),
        ] {
            let mut pass = encoder.begin_compute_pass(&wgpu::ComputePassDescriptor {
                label: Some(match index {
                    0 => "oncraft-vegetation-cull-prepare",
                    1 => "oncraft-vegetation-cull-scan",
                    _ => "oncraft-vegetation-cull-compact",
                }),
                timestamp_writes: None,
            });
            pass.set_bind_group(0, bind_group, &[]);
            pass.set_bind_group(1, hiz_bind_group, &[]);
            pass.set_pipeline(&self.pipelines[index]);
            pass.dispatch_workgroups(workgroups, 1, 1);
        }
    }
}

fn storage_entry(binding: u32, read_only: bool, min_size: u64) -> wgpu::BindGroupLayoutEntry {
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

fn culling_chunk_capacity(candidate_capacity: usize) -> usize {
    candidate_capacity
        .div_ceil(VEGETATION_CULLING_WORKGROUP_SIZE as usize)
        .max(1)
}

fn create_culling_candidate_buffer(device: &wgpu::Device, capacity: usize) -> wgpu::Buffer {
    device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-vegetation-cull-candidates"),
        size: (capacity.max(1) * VEGETATION_INSTANCE_BYTES) as u64,
        usage: wgpu::BufferUsages::STORAGE | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    })
}

fn create_culling_output_buffer(device: &wgpu::Device, capacity: usize) -> wgpu::Buffer {
    device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-vegetation-cull-visible"),
        size: (capacity.max(1) * VEGETATION_INSTANCE_BYTES) as u64,
        usage: wgpu::BufferUsages::STORAGE
            | wgpu::BufferUsages::VERTEX
            | wgpu::BufferUsages::COPY_SRC,
        mapped_at_creation: false,
    })
}

fn create_culling_chunk_buffers(
    device: &wgpu::Device,
    capacity: usize,
) -> (wgpu::Buffer, wgpu::Buffer) {
    let size = (capacity.max(1) * std::mem::size_of::<u32>()) as u64;
    let counts = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-vegetation-cull-counts"),
        size,
        usage: wgpu::BufferUsages::STORAGE | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    });
    let offsets = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-vegetation-cull-offsets"),
        size,
        usage: wgpu::BufferUsages::STORAGE | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    });
    (counts, offsets)
}

fn create_pipeline(
    device: &wgpu::Device,
    shader: &wgpu::ShaderModule,
    layout: &wgpu::PipelineLayout,
    color_format: wgpu::TextureFormat,
    label: &str,
) -> wgpu::RenderPipeline {
    let buffers = vegetation_vertex_buffers();
    device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some(label),
        layout: Some(layout),
        vertex: wgpu::VertexState {
            module: shader,
            entry_point: Some("vs_main"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            buffers: &[Some(buffers[0].clone()), Some(buffers[1].clone())],
        },
        primitive: wgpu::PrimitiveState {
            topology: wgpu::PrimitiveTopology::TriangleList,
            strip_index_format: None,
            front_face: wgpu::FrontFace::Ccw,
            // Thin crossed blades are visible from both sides.
            cull_mode: None,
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

/// Depth-only alpha-tested vegetation caster for the terrain CSM.
///
/// The pipeline reuses [`vegetation_vertex_buffers`] and is created only while
/// a terrain shadow map exists, so disabling shadows creates no vegetation
/// shadow resources. Group 0 is the colour pass vegetation bind group (uniform,
/// card and sampler); group 1 carries the same per-cascade light view-projection
/// uniform as the terrain shadow pass. `cull_mode: None` keeps
/// both card faces as casters; transparent texels are discarded in the
/// fragment stage, which writes no colour.
pub(crate) fn create_vegetation_shadow_pipeline(
    device: &wgpu::Device,
    layout: &wgpu::PipelineLayout,
) -> wgpu::RenderPipeline {
    let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
        label: Some("oncraft-vegetation-shadow-shader"),
        source: wgpu::ShaderSource::Wgsl(include_str!("shaders/shadow_vegetation.wgsl").into()),
    });
    let buffers = vegetation_vertex_buffers();
    device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some("oncraft-vegetation-shadow-pipeline"),
        layout: Some(layout),
        vertex: wgpu::VertexState {
            module: &shader,
            entry_point: Some("vs_main"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            buffers: &[Some(buffers[0].clone()), Some(buffers[1].clone())],
        },
        primitive: wgpu::PrimitiveState {
            topology: wgpu::PrimitiveTopology::TriangleList,
            strip_index_format: None,
            front_face: wgpu::FrontFace::Ccw,
            // Crossed alpha cards are visible from both sides.
            cull_mode: None,
            ..Default::default()
        },
        depth_stencil: Some(wgpu::DepthStencilState {
            format: DEPTH_FORMAT,
            depth_write_enabled: Some(true),
            depth_compare: Some(wgpu::CompareFunction::LessEqual),
            stencil: wgpu::StencilState::default(),
            bias: wgpu::DepthBiasState {
                constant: crate::terrain_render::TERRAIN_SHADOW_BIAS_CONSTANT,
                slope_scale: crate::terrain_render::TERRAIN_SHADOW_BIAS_SLOPE,
                clamp: 0.0,
            },
        }),
        multisample: wgpu::MultisampleState::default(),
        // Alpha-tested depth-only: a fragment stage exists to discard
        // transparent texels, but it has no colour target.
        fragment: Some(wgpu::FragmentState {
            module: &shader,
            entry_point: Some("fs_main"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            targets: &[],
        }),
        multiview_mask: None,
        cache: None,
    })
}

fn create_grass_card_texture(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    atlas: &VegetationCardAtlas,
) -> (wgpu::Texture, wgpu::TextureView) {
    let texture = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("oncraft-vegetation-card-atlas"),
        size: wgpu::Extent3d {
            width: atlas.size(),
            height: atlas.size(),
            depth_or_array_layers: 1,
        },
        mip_level_count: atlas.mip_level_count().max(1),
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format: wgpu::TextureFormat::Rgba8UnormSrgb,
        usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
        view_formats: &[],
    });
    let mut width = atlas.size();
    for (level, bytes) in atlas.mips().iter().enumerate() {
        queue.write_texture(
            wgpu::TexelCopyTextureInfo {
                texture: &texture,
                mip_level: level as u32,
                origin: wgpu::Origin3d::ZERO,
                aspect: wgpu::TextureAspect::All,
            },
            bytes,
            wgpu::TexelCopyBufferLayout {
                offset: 0,
                bytes_per_row: Some(width * 4),
                rows_per_image: Some(width),
            },
            wgpu::Extent3d {
                width,
                height: width,
                depth_or_array_layers: 1,
            },
        );
        width = (width / 2).max(1);
    }
    let view = texture.create_view(&wgpu::TextureViewDescriptor::default());
    (texture, view)
}

/// GPU vegetation state: one mesh, one card texture, one instance buffer and
/// sRGB/HDR pipelines.
pub(crate) struct VegetationRenderer {
    pipeline: wgpu::RenderPipeline,
    hdr_pipeline: wgpu::RenderPipeline,
    bind_group_layout: wgpu::BindGroupLayout,
    uniform: wgpu::Buffer,
    bind_group: wgpu::BindGroup,
    _card_texture: wgpu::Texture,
    _card_view: wgpu::TextureView,
    _card_sampler: wgpu::Sampler,
    vertex_buffer: wgpu::Buffer,
    index_buffer: wgpu::Buffer,
    instance_buffer: wgpu::Buffer,
    instance_capacity: usize,
    instance_count: usize,
    /// Nearest-first prefix of the colour instances that casts into the shared
    /// terrain CSM. `0` means no grass caster is drawn.
    caster_count: usize,
    /// Frustum-culling and LOD counters for `instance_count`.
    culling: CullingStats,
    /// Settings used by the last placement; needed to rebuild the animated
    /// card-sphere bounds when the shared CSM is prepared.
    settings: VegetationSettings,
    /// Nearest-first caster prefix kept on the CPU for per-cascade selection.
    shadow_caster_instances: Vec<VegetationInstance>,
    /// Per-cascade caster subsets uploaded for the shared CSM. The colour pass
    /// keeps using the one nearest-first `instance_buffer`.
    shadow_caster_buffers: [wgpu::Buffer; CASCADE_COUNT],
    shadow_caster_capacities: [usize; CASCADE_COUNT],
    shadow_caster_counts: [usize; CASCADE_COUNT],
    shadow_cascade_stats: [ShadowCasterCounts; CASCADE_COUNT],
    /// Resident near-field grid; reused across small camera moves.
    near_cache: VegetationCellCache,
    /// Opt-in GPU culling resources; `None` when the adapter lacks compute or
    /// indirect support. `gpu_fallback_reason` then explains the CPU fallback.
    gpu: Option<VegetationGpuCulling>,
    gpu_fallback_reason: Option<&'static str>,
    /// Whether the last prepared frame encoded the GPU cull.
    gpu_active: bool,
    /// Full nearest-first candidate count uploaded for the GPU pass.
    gpu_candidate_count: usize,
    gpu_dispatch_workgroups: u32,
    gpu_output_capacity: usize,
    /// Emit the CPU-fallback reason at most once per renderer.
    gpu_fallback_logged: bool,
    /// Emit the Hi-Z opt-in note at most once per renderer.
    gpu_occlusion_logged: bool,
    active: bool,
}

impl VegetationRenderer {
    pub(crate) fn new(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        color_format: wgpu::TextureFormat,
        hdr_color_format: wgpu::TextureFormat,
        shadow_layout: &wgpu::BindGroupLayout,
        gpu_support: VegetationGpuSupport,
        hiz_layout: Option<&wgpu::BindGroupLayout>,
    ) -> Self {
        let uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-vegetation-uniform"),
            size: std::mem::size_of::<VegetationUniform>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        queue.write_buffer(
            &uniform,
            0,
            bytemuck::bytes_of(&VegetationUniform::disabled()),
        );
        let bind_group_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-vegetation-bgl"),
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
                        sample_type: wgpu::TextureSampleType::Float { filterable: true },
                        view_dimension: wgpu::TextureViewDimension::D2,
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
        let card = VegetationCardAtlas::generate();
        let (card_texture, card_view) = create_grass_card_texture(device, queue, &card);
        let card_sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("oncraft-vegetation-card-sampler"),
            address_mode_u: wgpu::AddressMode::ClampToEdge,
            address_mode_v: wgpu::AddressMode::ClampToEdge,
            address_mode_w: wgpu::AddressMode::ClampToEdge,
            mag_filter: wgpu::FilterMode::Linear,
            min_filter: wgpu::FilterMode::Linear,
            mipmap_filter: wgpu::MipmapFilterMode::Linear,
            ..Default::default()
        });
        let bind_group = device.create_bind_group(&wgpu::BindGroupDescriptor {
            label: Some("oncraft-vegetation-bg"),
            layout: &bind_group_layout,
            entries: &[
                wgpu::BindGroupEntry {
                    binding: 0,
                    resource: uniform.as_entire_binding(),
                },
                wgpu::BindGroupEntry {
                    binding: 1,
                    resource: wgpu::BindingResource::TextureView(&card_view),
                },
                wgpu::BindGroupEntry {
                    binding: 2,
                    resource: wgpu::BindingResource::Sampler(&card_sampler),
                },
            ],
        });
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-vegetation-layout"),
            bind_group_layouts: &[Some(&bind_group_layout), Some(shadow_layout)],
            immediate_size: 0,
        });
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("oncraft-vegetation-shader"),
            source: wgpu::ShaderSource::Wgsl(include_str!("shaders/vegetation.wgsl").into()),
        });
        let pipeline = create_pipeline(
            device,
            &shader,
            &pipeline_layout,
            color_format,
            "oncraft-vegetation-pipeline",
        );
        let hdr_pipeline = create_pipeline(
            device,
            &shader,
            &pipeline_layout,
            hdr_color_format,
            "oncraft-vegetation-hdr-pipeline",
        );

        let (vertices, indices) = vegetation_mesh();
        let vertex_buffer = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-vegetation-vertices"),
            size: std::mem::size_of_val(vertices.as_slice()) as u64,
            usage: wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        queue.write_buffer(&vertex_buffer, 0, bytemuck::cast_slice(&vertices));
        let index_buffer = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-vegetation-indices"),
            size: std::mem::size_of_val(indices.as_slice()) as u64,
            usage: wgpu::BufferUsages::INDEX | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        queue.write_buffer(&index_buffer, 0, bytemuck::cast_slice(&indices));

        let instance_capacity = 256;
        let instance_buffer = create_instance_buffer(device, instance_capacity);
        Self {
            pipeline,
            hdr_pipeline,
            bind_group_layout,
            uniform,
            bind_group,
            _card_texture: card_texture,
            _card_view: card_view,
            _card_sampler: card_sampler,
            vertex_buffer,
            index_buffer,
            instance_buffer,
            instance_capacity,
            instance_count: 0,
            caster_count: 0,
            culling: CullingStats::default(),
            settings: VegetationSettings::default(),
            shadow_caster_instances: Vec::new(),
            shadow_caster_buffers: std::array::from_fn(|_| create_instance_buffer(device, 256)),
            shadow_caster_capacities: [256; CASCADE_COUNT],
            shadow_caster_counts: [0; CASCADE_COUNT],
            shadow_cascade_stats: [ShadowCasterCounts::default(); CASCADE_COUNT],
            near_cache: VegetationCellCache::default(),
            gpu: gpu_support
                .supported()
                .then_some(hiz_layout)
                .flatten()
                .map(|hiz_layout| VegetationGpuCulling::new(device, hiz_layout)),
            gpu_fallback_reason: gpu_support
                .fallback_reason()
                .or(if gpu_support.supported() {
                    hiz_layout
                        .is_none()
                        .then_some("hi-z cull layout unavailable")
                } else {
                    None
                }),
            gpu_active: false,
            gpu_candidate_count: 0,
            gpu_dispatch_workgroups: 0,
            gpu_output_capacity: 0,
            gpu_fallback_logged: false,
            gpu_occlusion_logged: false,
            active: false,
        }
    }

    /// Place and upload the instances for this frame. Called only from the
    /// terrain prepare path after the draw list is known.
    #[allow(clippy::too_many_arguments)]
    pub(crate) fn prepare(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        frame: &TerrainFrame<'_>,
        plans: &[TerrainDrawPlan],
        elapsed_seconds: f32,
        view_proj_override: Option<Mat4>,
        hiz_bind_group: Option<&wgpu::BindGroup>,
    ) {
        self.active = false;
        self.instance_count = 0;
        self.caster_count = 0;
        self.culling = CullingStats::default();
        self.shadow_caster_instances.clear();
        self.shadow_caster_counts = [0; CASCADE_COUNT];
        self.shadow_cascade_stats = [ShadowCasterCounts::default(); CASCADE_COUNT];
        self.gpu_active = false;
        self.gpu_candidate_count = 0;
        self.gpu_dispatch_workgroups = 0;
        let Some(settings) = frame.vegetation else {
            return;
        };
        let settings = settings.sanitized();
        self.settings = settings;
        if settings.gpu_culling && self.gpu.is_none() && !self.gpu_fallback_logged {
            eprintln!(
                "vegetation GPU culling unavailable: {}; using the CPU path",
                self.gpu_fallback_reason
                    .unwrap_or("compute or indirect support missing")
            );
            self.gpu_fallback_logged = true;
        }
        if settings.occlusion_culling && settings.gpu_culling && !self.gpu_occlusion_logged {
            self.gpu_occlusion_logged = true;
            eprintln!(
                "vegetation Hi-Z occlusion is opt-in and uses the previous frame's depth; \
                 a camera change falls back to frustum-only for that frame"
            );
        }
        if !settings.is_effective() || plans.is_empty() {
            return;
        }
        // Reuse the terrain frame's already-derived frustum. `without_frustum`
        // frames pass `None`, which keeps the legacy uncullable debug path and
        // leaves the existing NOOP expectations untouched.
        let frustum = if settings.frustum_culling {
            frame
                .frustum
                .as_ref()
                .map(|frustum| Frustum::from_planes(*frustum.planes()))
        } else {
            None
        };
        let placement = place_vegetation_with_cache_and_frustum(
            frame.terrain,
            plans,
            frame.camera_origin,
            settings,
            &mut self.near_cache,
            frustum.as_ref(),
        );
        self.culling = placement.culling;

        // Opt-in GPU path: upload the full nearest-first candidate list and let
        // the compute pass compact it. The CPU reference list stays available
        // for the per-cascade shadow selection and diagnostics.
        if settings.gpu_culling && !placement.gpu_candidates.is_empty() {
            if let Some(gpu) = self.gpu.as_mut() {
                gpu.prepare(
                    device,
                    queue,
                    &settings,
                    frustum.as_ref(),
                    &placement.gpu_candidates,
                    hiz_bind_group,
                );
                if gpu.active {
                    self.gpu_active = true;
                    self.gpu_candidate_count = gpu.candidate_count;
                    self.gpu_dispatch_workgroups = gpu.dispatch_workgroups;
                    self.gpu_output_capacity = gpu.output_capacity;
                }
            }
        }

        if placement.instances.is_empty() && !self.gpu_active {
            return;
        }
        // The CPU-visible prefix remains uploaded even on the GPU path: the
        // legacy depth-only caster pass and the shadow-caster source both draw
        // this buffer, so per-cascade shadow selection is unchanged.
        if !placement.instances.is_empty() {
            ensure_instance_capacity(
                device,
                &mut self.instance_buffer,
                &mut self.instance_capacity,
                placement.instances.len(),
            );
            queue.write_buffer(
                &self.instance_buffer,
                0,
                bytemuck::cast_slice(&placement.instances),
            );
            self.instance_count = placement.instances.len();
            self.caster_count = placement.shadow_casters.min(self.instance_count);
            self.shadow_caster_instances
                .extend_from_slice(&placement.instances[..self.caster_count]);
        }
        queue.write_buffer(
            &self.uniform,
            0,
            bytemuck::bytes_of(&VegetationUniform::new_with_view_proj(
                frame,
                elapsed_seconds,
                view_proj_override,
            )),
        );
        self.active = true;
    }

    pub(crate) fn clear(&mut self) {
        self.active = false;
        self.instance_count = 0;
        self.caster_count = 0;
        self.culling = CullingStats::default();
        self.shadow_caster_instances.clear();
        self.shadow_caster_counts = [0; CASCADE_COUNT];
        self.shadow_cascade_stats = [ShadowCasterCounts::default(); CASCADE_COUNT];
        self.gpu_active = false;
        self.gpu_candidate_count = 0;
        self.gpu_dispatch_workgroups = 0;
    }

    /// Drop resident near-field cells after a heightmap/configuration change.
    pub(crate) fn clear_placement_cache(&mut self) {
        self.near_cache.clear();
    }

    pub(crate) fn instance_count(&self) -> usize {
        self.instance_count
    }

    pub(crate) fn caster_count(&self) -> usize {
        self.caster_count
    }

    /// Per-cascade caster counters from the last
    /// [`Self::prepare_shared_casters`] call.
    pub(crate) fn shadow_cascade_stats(&self) -> [ShadowCasterCounts; CASCADE_COUNT] {
        self.shadow_cascade_stats
    }

    /// Per-cascade caster instance buffer and count for the shared shadow pass.
    /// `None` only for a cascade index outside [`CASCADE_COUNT`].
    pub(crate) fn shadow_caster_instance_buffer(
        &self,
        cascade: usize,
    ) -> Option<(&wgpu::Buffer, usize)> {
        let buffer = self.shadow_caster_buffers.get(cascade)?;
        let count = self.shadow_caster_counts.get(cascade).copied().unwrap_or(0);
        Some((buffer, count))
    }

    /// Select the vegetation casters that intersect each active cascade's
    /// light frustum and upload one nearest-first subset per cascade.
    ///
    /// The caster prefix, card-sphere bounds (lean + wind padding) and input
    /// order come from the colour placement, so an in-frustum tuft keeps its
    /// exact position, size, wind phase and relative order. Tufts clearly
    /// outside a cascade are omitted only from that cascade's subset.
    pub(crate) fn prepare_shared_casters(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        csm: &CsmFrame,
    ) {
        self.shadow_caster_counts = [0; CASCADE_COUNT];
        self.shadow_cascade_stats = [ShadowCasterCounts::default(); CASCADE_COUNT];
        let active = (csm.cascade_count as usize).min(CASCADE_COUNT);
        let settings = self.settings;
        for cascade in 0..active {
            let Some(frustum) = csm.cascade_frustum(cascade) else {
                continue;
            };
            let selection =
                cull_casters_by(&frustum, self.shadow_caster_instances.len(), |index| {
                    vegetation_instance_bounds(&self.shadow_caster_instances[index], &settings)
                });
            self.shadow_cascade_stats[cascade] = selection.counts;
            self.shadow_caster_counts[cascade] = selection.indices.len();
            if selection.indices.is_empty() {
                continue;
            }
            let mut selected = Vec::with_capacity(selection.indices.len());
            for &index in &selection.indices {
                selected.push(self.shadow_caster_instances[index]);
            }
            ensure_instance_capacity(
                device,
                &mut self.shadow_caster_buffers[cascade],
                &mut self.shadow_caster_capacities[cascade],
                selected.len(),
            );
            queue.write_buffer(
                &self.shadow_caster_buffers[cascade],
                0,
                bytemuck::cast_slice(&selected),
            );
        }
    }

    /// Frustum-culling and LOD counters for the last prepared frame.
    pub(crate) fn culling_stats(&self) -> CullingStats {
        self.culling
    }

    /// Diagnostics for the opt-in GPU vegetation path.
    pub(crate) fn gpu_culling_stats(&self) -> VegetationGpuCullingStats {
        let requested = self.settings.gpu_culling;
        let supported = self.gpu.is_some();
        VegetationGpuCullingStats {
            requested,
            supported,
            active: requested && self.gpu_active,
            fallback_reason: if requested && !supported {
                self.gpu_fallback_reason
            } else {
                None
            },
            candidate_count: self.gpu_candidate_count,
            dispatch_workgroups: self.gpu_dispatch_workgroups,
            indirect_draw: self.gpu_active,
            output_capacity: self.gpu.as_ref().map_or(0, |gpu| gpu.output_capacity),
            cpu_visible: self.instance_count,
            cpu_culled: self.culling.culled,
            occlusion_requested: requested && self.settings.occlusion_culling,
            occlusion_active: false,
            occlusion_tested: 0,
            occlusion_culled: 0,
        }
    }

    /// Debug/acceptance readback of the GPU-written indirect arguments and the
    /// compact visible prefix. Production frames never call this; the render
    /// path itself does not depend on a readback.
    pub(crate) fn read_gpu_visible(
        &self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
    ) -> Option<(Vec<VegetationInstance>, [u32; 5])> {
        let gpu = self.gpu.as_ref()?;
        if !self.gpu_active || gpu.candidate_count == 0 {
            return None;
        }
        let args = read_buffer_bytes(
            device,
            queue,
            &gpu.indirect,
            0,
            VEGETATION_INDIRECT_ARGS_BYTES as u64,
        )?;
        let args: [u32; 5] = bytemuck::pod_read_unaligned(&args);
        let count = (args[1] as usize).min(gpu.output_capacity);
        if count == 0 {
            return Some((Vec::new(), args));
        }
        let bytes = read_buffer_bytes(
            device,
            queue,
            &gpu.visible,
            0,
            (count * VEGETATION_INSTANCE_BYTES) as u64,
        )?;
        let visible: Vec<VegetationInstance> =
            bytemuck::cast_slice::<u8, VegetationInstance>(&bytes).to_vec();
        Some((visible, args))
    }

    pub(crate) fn near_cache_rebuilds(&self) -> u64 {
        self.near_cache.rebuilds()
    }

    pub(crate) fn near_cache_cells(&self) -> usize {
        self.near_cache.len()
    }

    pub(crate) fn active(&self) -> bool {
        self.active
    }

    /// Group-0 layout (uniform/card/sampler), reused by the shadow caster.
    pub(crate) fn bind_group_layout(&self) -> &wgpu::BindGroupLayout {
        &self.bind_group_layout
    }

    /// Group-0 bind group (uniform/card/sampler) shared with the caster pass.
    pub(crate) fn bind_group(&self) -> &wgpu::BindGroup {
        &self.bind_group
    }

    pub(crate) fn vertex_buffer(&self) -> &wgpu::Buffer {
        &self.vertex_buffer
    }

    pub(crate) fn index_buffer(&self) -> &wgpu::Buffer {
        &self.index_buffer
    }

    pub(crate) fn instance_buffer(&self) -> &wgpu::Buffer {
        &self.instance_buffer
    }

    /// Encode the second pass inside the terrain graph node. No pass is opened
    /// for an empty vegetation list, so the terrain-only pixels stay identical.
    /// `shadow_bind_group` is the terrain group-1 group (or its 1x1x1 fallback);
    /// with `cascade_count = 0` visibility stays 1.
    pub(crate) fn encode(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        color_view: &wgpu::TextureView,
        depth_view: &wgpu::TextureView,
        hdr: bool,
        shadow_bind_group: &wgpu::BindGroup,
    ) {
        if !self.active || (self.instance_count == 0 && !self.gpu_active) {
            return;
        }
        // The compute passes must complete before the colour pass reads the
        // compact buffer and indirect arguments. Same encoder, same queue
        // submission; no readback and no extra full-screen target.
        if self.gpu_active {
            if let Some(gpu) = &self.gpu {
                if gpu.active {
                    gpu.encode(encoder);
                }
            }
        }
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-terrain-vegetation"),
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
        pass.set_bind_group(0, &self.bind_group, &[]);
        pass.set_bind_group(1, shadow_bind_group, &[]);
        pass.set_vertex_buffer(0, self.vertex_buffer.slice(..));
        pass.set_index_buffer(self.index_buffer.slice(..), wgpu::IndexFormat::Uint16);
        if self.gpu_active {
            if let Some(gpu) = &self.gpu {
                pass.set_vertex_buffer(1, gpu.visible.slice(..));
                pass.draw_indexed_indirect(&gpu.indirect, 0);
                return;
            }
        }
        pass.set_vertex_buffer(1, self.instance_buffer.slice(..));
        pass.draw_indexed(
            0..VEGETATION_INDEX_COUNT as u32,
            0,
            0..self.instance_count as u32,
        );
    }
}

fn create_instance_buffer(device: &wgpu::Device, capacity: usize) -> wgpu::Buffer {
    let size = (capacity.max(1) * VEGETATION_INSTANCE_BYTES) as u64;
    device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-vegetation-instances"),
        size,
        usage: wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    })
}

fn ensure_instance_capacity(
    device: &wgpu::Device,
    buffer: &mut wgpu::Buffer,
    capacity: &mut usize,
    needed: usize,
) {
    if needed <= *capacity {
        return;
    }
    let new_capacity = needed.next_power_of_two().max(256);
    *buffer = create_instance_buffer(device, new_capacity);
    *capacity = new_capacity;
}

/// Debug-only synchronous buffer readback used by acceptance probes. The render
/// path never calls this, so a normal frame performs no GPU readback.
fn read_buffer_bytes(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    buffer: &wgpu::Buffer,
    offset: u64,
    size: u64,
) -> Option<Vec<u8>> {
    let staging = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-vegetation-cull-readback"),
        size: size.max(4),
        usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ,
        mapped_at_creation: false,
    });
    let mut encoder = device.create_command_encoder(&wgpu::CommandEncoderDescriptor {
        label: Some("oncraft-vegetation-cull-readback"),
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
    use oncraft_client_core::{Heightmap, LodCamera, TerrainConfig};

    fn terrain_from(heightmap: Heightmap, world: f32, height_scale: f32) -> Terrain {
        let mut config = TerrainConfig::new(world, 4, 4, height_scale, 3).unwrap();
        config.base_segments = 4;
        Terrain::new(config, heightmap).unwrap()
    }

    fn flat_terrain() -> Terrain {
        terrain_from(Heightmap::flat(9, 9, 0.5).unwrap(), 1024.0, 100.0)
    }

    fn plans(terrain: &Terrain) -> Vec<TerrainDrawPlan> {
        let frame = TerrainFrame::new(
            terrain,
            [0.0, 0.0, 0.0],
            Mat4::IDENTITY,
            LodCamera::new(Vec3::new(0.0, 500.0, 0.0)),
        )
        .without_frustum()
        .with_max_chunks(16);
        crate::terrain_render::TerrainLodState::new().plan(&frame)
    }

    fn enabled() -> VegetationSettings {
        VegetationSettings {
            enabled: true,
            ..VegetationSettings::default()
        }
    }

    #[test]
    fn placement_is_deterministic_for_the_same_inputs() {
        let terrain = flat_terrain();
        let plans = plans(&terrain);
        let settings = enabled();
        let left = place_vegetation(&terrain, &plans, [0.0, 0.0, 0.0], settings);
        let right = place_vegetation(&terrain, &plans, [0.0, 0.0, 0.0], settings);
        assert_eq!(left, right);
        assert!(!left.instances.is_empty());
        assert!(left.stats.candidates >= left.instances.len());
        assert!(left.stats.near_instances > 0);
        assert!(left.stats.far_instances > 0);
        for instance in &left.instances {
            assert!(instance.position.iter().all(|value| value.is_finite()));
            assert!(instance.transform.iter().all(|value| value.is_finite()));
            assert!((0.0..1.0).contains(&instance.transform[3]));
            assert!(instance.transform[1] > 0.0);
            assert!(instance.transform[2] > 0.0);
        }
    }

    #[test]
    fn placement_is_camera_relative_at_16_km() {
        let terrain = flat_terrain();
        let plans = plans(&terrain);
        let settings = enabled();
        let settings = VegetationSettings {
            max_distance: 1.0e9,
            // Disable the camera-centred near field and the distance-dependent
            // thinning so both cameras see the same world-anchored far
            // candidates and only the packing differs.
            near_radius: 0.0,
            near_density: 0.0,
            density_falloff: 0.0,
            ..settings
        };
        let near = place_vegetation(&terrain, &plans, [0.0, 0.0, 0.0], settings);
        let far = place_vegetation(&terrain, &plans, [15_900.0, 0.0, 15_900.0], settings);
        assert_eq!(near.instances.len(), far.instances.len());
        // The nearest-first sort order legitimately differs between cameras,
        // so compare the same world tufts by their world-space key.
        let mut near_world: Vec<VegetationInstance> = near.instances.clone();
        near_world.sort_by(|left, right| {
            left.position[0]
                .total_cmp(&right.position[0])
                .then(left.position[2].total_cmp(&right.position[2]))
        });
        let mut far_world: Vec<VegetationInstance> = far.instances.clone();
        far_world.sort_by(|left, right| {
            (left.position[0] + 15_900.0)
                .total_cmp(&(right.position[0] + 15_900.0))
                .then((left.position[2] + 15_900.0).total_cmp(&(right.position[2] + 15_900.0)))
        });
        for (near, far) in near_world.iter().zip(&far_world) {
            // Instance positions are camera-relative: the same world tuft is
            // shifted by exactly the camera origin, with no f32 world rounding.
            let expected_x = near.position[0] - 15_900.0;
            let expected_z = near.position[2] - 15_900.0;
            assert!((far.position[0] - expected_x).abs() < 0.01, "{far:?}");
            assert!((far.position[2] - expected_z).abs() < 0.01, "{far:?}");
            assert_eq!(near.position[1], far.position[1]);
        }
    }

    #[test]
    fn steep_slopes_are_rejected() {
        let flat = flat_terrain();
        let steep = terrain_from(
            Heightmap::from_fn(9, 9, |x, _| x as f32 / 8.0).unwrap(),
            64.0,
            512.0,
        );
        let flat_plan = plans(&flat);
        let steep_plan = plans(&steep);
        let settings = enabled();
        let flat_placement = place_vegetation(&flat, &flat_plan, [0.0, 0.0, 0.0], settings);
        let steep_placement = place_vegetation(&steep, &steep_plan, [0.0, 0.0, 0.0], settings);
        assert!(!flat_placement.instances.is_empty());
        assert!(steep_placement.instances.is_empty());
        assert!(steep_placement.stats.rejected_slope > 0);
    }

    #[test]
    fn max_instances_truncates_the_budget_deterministically() {
        let terrain = flat_terrain();
        let plans = plans(&terrain);
        let settings = VegetationSettings {
            max_instances: 17,
            tufts_per_chunk: 32,
            ..enabled()
        };
        let placement = place_vegetation(&terrain, &plans, [0.0, 0.0, 0.0], settings);
        assert_eq!(17, placement.instances.len());
        assert!(placement.stats.truncated > 0);
        // The budget is applied after the cull, so the counters still match
        // the uploaded list and keep `input == visible + culled`.
        assert_eq!(placement.instances.len(), placement.culling.visible);
        assert_eq!(
            placement.culling.input,
            placement.culling.visible + placement.culling.culled
        );
        assert_eq!(
            placement.culling.visible,
            placement.culling.lod_counts.iter().sum::<usize>()
        );
        let repeated = place_vegetation(&terrain, &plans, [0.0, 0.0, 0.0], settings);
        assert_eq!(placement, repeated);

        let zero = place_vegetation(
            &terrain,
            &plans,
            [0.0, 0.0, 0.0],
            VegetationSettings {
                max_instances: 0,
                ..enabled()
            },
        );
        assert!(zero.instances.is_empty());
    }

    #[test]
    fn near_field_dominates_and_far_density_is_lower() {
        let terrain = flat_terrain();
        let plans = plans(&terrain);
        let settings = enabled();
        let placement = place_vegetation(&terrain, &plans, [0.0, 0.0, 0.0], settings);
        let near = placement.stats.near_instances;
        let far = placement.stats.far_instances;
        assert!(near > 0 && far > 0, "both fields must contribute");
        assert!(
            near > far * 3,
            "near field must dominate the visible budget: near {near}, far {far}"
        );

        let near_area = std::f32::consts::PI * settings.near_radius * settings.near_radius;
        let far_area = std::f32::consts::PI
            * (settings.max_distance * settings.max_distance
                - settings.near_radius * settings.near_radius);
        let near_density = near as f32 / near_area;
        let far_density = far as f32 / far_area;
        assert!(
            near_density > far_density * 8.0,
            "near density {near_density} vs far {far_density}"
        );

        let radius = settings.near_radius + 2.0;
        let within_ring = placement
            .instances
            .iter()
            .filter(|instance| {
                instance.position[0] * instance.position[0]
                    + instance.position[2] * instance.position[2]
                    <= radius * radius
            })
            .count();
        assert!(
            within_ring >= near,
            "every near-field instance stays inside the horizontal ring"
        );
        assert!(within_ring > far, "most visible tufts are near the camera");
    }

    #[test]
    fn distance_lod_shrinks_far_cards_and_budget_is_nearest_first() {
        let terrain = flat_terrain();
        let plans = plans(&terrain);
        let settings = VegetationSettings {
            max_instances: 256,
            ..enabled()
        };
        let placement = place_vegetation(&terrain, &plans, [0.0, 0.0, 0.0], settings);
        assert_eq!(256, placement.instances.len());
        let mut previous = 0.0f32;
        for instance in &placement.instances {
            let distance = Vec3::new(
                instance.position[0],
                instance.position[1],
                instance.position[2],
            )
            .length();
            assert!(
                distance >= previous - 1e-3,
                "budget order must be nearest-first"
            );
            previous = distance;
        }

        let lod_settings = VegetationSettings {
            max_distance: 400.0,
            ..enabled()
        };
        let all = place_vegetation(&terrain, &plans, [0.0, 0.0, 0.0], lod_settings);
        let near_heights: Vec<f32> = all
            .instances
            .iter()
            .filter(|instance| {
                Vec3::new(
                    instance.position[0],
                    instance.position[1],
                    instance.position[2],
                )
                .length()
                    <= settings.near_radius
            })
            .map(|instance| instance.transform[1])
            .collect();
        let near_count = near_heights.len();
        let far_heights: Vec<f32> = all
            .instances
            .iter()
            .filter(|instance| {
                Vec3::new(
                    instance.position[0],
                    instance.position[1],
                    instance.position[2],
                )
                .length()
                    >= 320.0
            })
            .map(|instance| instance.transform[1])
            .collect();
        assert!(near_count > 0 && !far_heights.is_empty());
        let mean = |values: &[f32]| values.iter().sum::<f32>() / values.len() as f32;
        let near_mean = mean(&near_heights);
        let far_mean = mean(&far_heights);
        assert!(
            far_mean < near_mean * 0.8,
            "far cards must be smaller: near {near_mean}, far {far_mean}"
        );
    }

    #[test]
    fn distance_range_culls_instances() {
        let terrain = flat_terrain();
        let plans = plans(&terrain);
        let too_near = place_vegetation(
            &terrain,
            &plans,
            [0.0, 0.0, 0.0],
            VegetationSettings {
                min_distance: 1.0e9,
                ..enabled()
            },
        );
        assert!(too_near.instances.is_empty());
        assert!(too_near.stats.rejected_distance > 0);

        let too_far = place_vegetation(
            &terrain,
            &plans,
            [0.0, 0.0, 0.0],
            VegetationSettings {
                max_distance: 0.0,
                ..enabled()
            },
        );
        assert!(too_far.instances.is_empty());
        assert!(too_far.stats.rejected_distance > 0);
    }

    #[test]
    fn disabled_settings_produce_no_instances_and_no_work() {
        let terrain = flat_terrain();
        let plans = plans(&terrain);
        let placement = place_vegetation(
            &terrain,
            &plans,
            [0.0, 0.0, 0.0],
            VegetationSettings::default(),
        );
        assert!(placement.instances.is_empty());
        assert_eq!(VegetationPlacementStats::default(), placement.stats);
    }

    #[test]
    fn settings_are_sanitized() {
        let sanitized = VegetationSettings {
            enabled: true,
            tufts_per_chunk: u32::MAX,
            max_instances: usize::MAX,
            min_height: f32::NAN,
            max_height: -4.0,
            min_width: 8.0,
            max_width: 2.0,
            min_distance: 100.0,
            max_distance: 10.0,
            near_radius: f32::INFINITY,
            near_density: -3.0,
            far_density: f32::NAN,
            density_falloff: -1.0,
            mid_distance: f32::NAN,
            mid_density_scale: 9.0,
            far_scale: 9.0,
            shadow_caster_distance: f32::NAN,
            alpha_cutoff: f32::NAN,
            wind_strength: f32::INFINITY,
            color_variation: 9.0,
            leaf_detail: f32::NAN,
            fog_density: -1.0,
            fog_height_falloff: f32::NAN,
            base_color: [f32::NAN, -2.0, 1.0],
            tip_color: [100.0, 2.0, 3.0],
            frustum_culling: true,
            gpu_culling: true,
            occlusion_culling: true,
            occlusion_depth_bias: f32::NAN,
            occlusion_reprojection: true,
        }
        .sanitized();
        assert_eq!(MAX_VEGETATION_TUFTS_PER_CHUNK, sanitized.tufts_per_chunk);
        assert_eq!(MAX_VEGETATION_INSTANCES, sanitized.max_instances);
        assert_eq!(
            (0.0, VegetationSettings::default().min_height),
            (sanitized.min_height, sanitized.max_height)
        );
        assert_eq!((2.0, 8.0), (sanitized.min_width, sanitized.max_width));
        assert_eq!(
            (10.0, 100.0),
            (sanitized.min_distance, sanitized.max_distance)
        );
        assert_eq!(
            VegetationSettings::default().near_radius,
            sanitized.near_radius
        );
        assert_eq!(0.0, sanitized.near_density);
        assert_eq!(
            VegetationSettings::default().far_density,
            sanitized.far_density
        );
        assert_eq!(0.0, sanitized.density_falloff);
        assert_eq!(
            VegetationSettings::default().mid_distance,
            sanitized.mid_distance
        );
        assert_eq!(1.0, sanitized.mid_density_scale);
        assert_eq!(1.0, sanitized.far_scale);
        assert_eq!(
            VegetationSettings::default().shadow_caster_distance,
            sanitized.shadow_caster_distance
        );
        assert_eq!(
            VegetationSettings::default().alpha_cutoff,
            sanitized.alpha_cutoff
        );
        assert!(sanitized.wind_strength.is_finite());
        assert_eq!(1.0, sanitized.color_variation);
        assert_eq!(
            VegetationSettings::default().leaf_detail,
            sanitized.leaf_detail
        );
        assert_eq!(0.0, sanitized.fog_density);
        assert!(sanitized.fog_height_falloff.is_finite());
        assert_eq!(
            [VegetationSettings::default().base_color[0], 0.0, 1.0],
            sanitized.base_color
        );
        assert_eq!([MAX_VEGETATION_COLOR, 2.0, 3.0], sanitized.tip_color);
    }

    #[test]
    fn vertex_and_instance_layouts_are_16_byte_aligned() {
        assert_eq!(32, std::mem::size_of::<VegetationVertex>());
        assert_eq!(
            VEGETATION_VERTEX_BYTES,
            std::mem::size_of::<VegetationVertex>()
        );
        assert_eq!(16, std::mem::align_of::<VegetationVertex>());
        assert_eq!(0, std::mem::offset_of!(VegetationVertex, position));
        assert_eq!(12, std::mem::offset_of!(VegetationVertex, normal));
        assert_eq!(24, std::mem::offset_of!(VegetationVertex, uv));

        let layout = vegetation_vertex_layout();
        assert_eq!(VEGETATION_VERTEX_BYTES as u64, layout.array_stride);
        assert_eq!(wgpu::VertexStepMode::Vertex, layout.step_mode);
        assert_eq!(3, layout.attributes.len());
        assert_eq!(
            vec![0, 12, 24],
            layout
                .attributes
                .iter()
                .map(|attribute| attribute.offset)
                .collect::<Vec<_>>()
        );
        assert_eq!(
            vec![0, 1, 2],
            layout
                .attributes
                .iter()
                .map(|attribute| attribute.shader_location)
                .collect::<Vec<_>>()
        );

        assert_eq!(32, std::mem::size_of::<VegetationInstance>());
        assert_eq!(
            VEGETATION_INSTANCE_BYTES,
            std::mem::size_of::<VegetationInstance>()
        );
        assert_eq!(16, std::mem::align_of::<VegetationInstance>());
        assert_eq!(0, std::mem::offset_of!(VegetationInstance, position));
        assert_eq!(16, std::mem::offset_of!(VegetationInstance, transform));

        let instance_layout = vegetation_instance_layout();
        assert_eq!(
            VEGETATION_INSTANCE_BYTES as u64,
            instance_layout.array_stride
        );
        assert_eq!(wgpu::VertexStepMode::Instance, instance_layout.step_mode);
        assert_eq!(2, instance_layout.attributes.len());
        assert_eq!(
            vec![0, 16],
            instance_layout
                .attributes
                .iter()
                .map(|attribute| attribute.offset)
                .collect::<Vec<_>>()
        );
        assert_eq!(
            vec![3, 4],
            instance_layout
                .attributes
                .iter()
                .map(|attribute| attribute.shader_location)
                .collect::<Vec<_>>()
        );

        // Compute uniform and indirect args must match the WGSL layouts.
        assert_eq!(
            VEGETATION_CULLING_UNIFORM_BYTES,
            std::mem::size_of::<VegetationCullingUniform>()
        );
        assert_eq!(16, std::mem::align_of::<VegetationCullingUniform>());
        assert_eq!(0, std::mem::offset_of!(VegetationCullingUniform, planes));
        assert_eq!(96, std::mem::offset_of!(VegetationCullingUniform, params));
        assert_eq!(112, std::mem::offset_of!(VegetationCullingUniform, limits));
        assert_eq!(20, VEGETATION_INDIRECT_ARGS_BYTES);
    }

    #[test]
    fn procedural_mesh_has_three_crossed_full_card_quads() {
        let (vertices, indices) = vegetation_mesh();
        assert_eq!(VEGETATION_VERTEX_COUNT, vertices.len());
        assert_eq!(VEGETATION_INDEX_COUNT, indices.len());
        assert!(indices
            .iter()
            .all(|index| (*index as usize) < vertices.len()));
        assert!(vertices.iter().all(|vertex| {
            vertex.position[1] >= 0.0
                && vertex.position[1] <= 1.0
                && vertex.position[0].abs() <= 0.5
                && vertex.uv[0] >= 0.0
                && vertex.uv[0] <= 1.0
                && vertex.uv[1] >= 0.0
                && vertex.uv[1] <= 1.0
                && (vertex.normal[1] > 0.8)
        }));
    }

    #[test]
    fn grass_card_has_deterministic_blades_alpha_and_mips() {
        let card = VegetationCard::generate();
        assert_eq!(GRASS_CARD_SIZE, card.size());
        assert_eq!(
            GRASS_CARD_SIZE * GRASS_CARD_SIZE * 4,
            card.rgba8().len() as u32
        );
        assert_eq!(8, card.mip_level_count());
        assert_eq!(card, VegetationCard::generate());

        // Transparent corners, opaque blade coverage in the middle band.
        let pixels = card.rgba8();
        let corner_alpha = |x: u32, y: u32| pixels[((y * GRASS_CARD_SIZE + x) * 4 + 3) as usize];
        assert_eq!(0, corner_alpha(0, 0));
        assert_eq!(0, corner_alpha(GRASS_CARD_SIZE - 1, 0));
        assert_eq!(0, corner_alpha(0, GRASS_CARD_SIZE - 1));
        let opaque = pixels
            .as_chunks::<4>()
            .0
            .iter()
            .filter(|pixel| pixel[3] >= 128)
            .count();
        let total = (GRASS_CARD_SIZE * GRASS_CARD_SIZE) as usize;
        assert!(opaque > total / 20, "card needs visible coverage: {opaque}");
        assert!(
            opaque < total * 3 / 5,
            "card needs sky between blades: {opaque}"
        );

        // Every mip halves the extent and keeps non-zero coverage; the 1x1
        // level still carries a blade colour and alpha.
        for (level, mip) in card.mips().iter().enumerate() {
            let extent = (GRASS_CARD_SIZE >> level).max(1);
            assert_eq!((extent * extent * 4) as usize, mip.len());
            assert!(
                mip.as_chunks::<4>().0.iter().any(|pixel| pixel[3] > 0),
                "mip {level} lost all coverage"
            );
        }
        assert!(card.mip(0).is_some());
        assert!(card.mip(card.mips().len()).is_none());
    }

    #[test]
    fn grass_card_variants_are_deterministic_distinct_and_alpha_shaped() {
        assert_eq!(4, GRASS_CARD_VARIANTS);
        assert_eq!(4, GRASS_CARD_VARIANT_BLADES.len());
        let size = GRASS_CARD_SIZE;
        let total = (size * size) as usize;
        let mut cards = Vec::new();
        let mut means = Vec::new();

        for variant in 0..GRASS_CARD_VARIANTS {
            let card = VegetationCard::generate_variant(variant);
            assert_eq!(
                card,
                VegetationCard::generate_variant(variant),
                "variant {variant} must be deterministic"
            );
            assert_eq!(size, card.size());
            assert_eq!(8, card.mip_level_count());
            let pixels = card.rgba8();
            let alpha = |x: u32, y: u32| pixels[((y * size + x) * 4 + 3) as usize];
            // Wide transparent margins keep atlas quadrants clean and make the
            // silhouette read as blades rather than a square tile.
            for x in [0, size / 2, size - 1] {
                assert_eq!(0, alpha(x, 0), "variant {variant} top edge x={x}");
                assert_eq!(0, alpha(x, size - 1), "variant {variant} bottom edge x={x}");
            }
            for y in [0, size / 4, size / 2, 3 * size / 4, size - 1] {
                assert_eq!(0, alpha(0, y), "variant {variant} left edge y={y}");
                assert_eq!(0, alpha(size - 1, y), "variant {variant} right edge y={y}");
            }

            let opaque_rows = |start: u32, end: u32| {
                (start..end)
                    .map(|y| (0..size).filter(|x| alpha(*x, y) >= 128).count())
                    .sum::<usize>()
            };
            let opaque = opaque_rows(0, size);
            assert!(
                opaque > total / 20,
                "variant {variant} needs visible coverage: {opaque}/{total}"
            );
            assert!(
                opaque < total * 3 / 5,
                "variant {variant} needs sky between blades: {opaque}/{total}"
            );
            // Roots occupy more of the card than the thin tips.
            let base = opaque_rows(0, size / 8);
            let tips = opaque_rows(7 * size / 8, size);
            assert!(
                base > tips,
                "variant {variant} must be rooted at v=0: base {base}, tips {tips}"
            );

            let mut mean = [0f32; 3];
            let mut count = 0usize;
            for pixel in pixels.as_chunks::<4>().0 {
                if pixel[3] >= 128 {
                    mean[0] += f32::from(pixel[0]);
                    mean[1] += f32::from(pixel[1]);
                    mean[2] += f32::from(pixel[2]);
                    count += 1;
                }
            }
            assert!(count > 0);
            means.push(mean.map(|channel| channel / count as f32));
            cards.push(card);
        }

        for left in 0..cards.len() {
            for right in left + 1..cards.len() {
                assert_ne!(
                    cards[left].rgba8(),
                    cards[right].rgba8(),
                    "variants {left} and {right} must not be identical"
                );
                let distance = (0..3)
                    .map(|channel| (means[left][channel] - means[right][channel]).abs())
                    .sum::<f32>();
                assert!(
                    distance > 3.0,
                    "variants {left} and {right} need different hues: {distance}"
                );
            }
        }
    }

    #[test]
    fn grass_card_atlas_packs_all_variants_with_clean_mips() {
        let atlas = VegetationCardAtlas::generate();
        assert_eq!(GRASS_CARD_ATLAS_SIZE, atlas.size());
        assert_eq!(GRASS_CARD_SIZE, atlas.card_size());
        assert_eq!(GRASS_CARD_VARIANTS, atlas.variants());
        assert_eq!(8, atlas.mip_level_count());
        assert_eq!(atlas, VegetationCardAtlas::generate());
        let total = (GRASS_CARD_ATLAS_SIZE * GRASS_CARD_ATLAS_SIZE) as usize;
        assert_eq!(total * 4, atlas.rgba8().len());

        for (level, mip) in atlas.mips().iter().enumerate() {
            let extent = (GRASS_CARD_ATLAS_SIZE >> level).max(1);
            assert_eq!((extent * extent * 4) as usize, mip.len());
        }
        for variant in 0..GRASS_CARD_VARIANTS {
            let col = variant % 2;
            let row = variant / 2;
            let mut opaque = 0usize;
            for y in 0..GRASS_CARD_SIZE {
                for x in 0..GRASS_CARD_SIZE {
                    let atlas_x = col * GRASS_CARD_SIZE + x;
                    let atlas_y = row * GRASS_CARD_SIZE + y;
                    let offset = ((atlas_y * GRASS_CARD_ATLAS_SIZE + atlas_x) * 4 + 3) as usize;
                    if atlas.rgba8()[offset] >= 128 {
                        opaque += 1;
                    }
                }
            }
            assert!(
                opaque > (GRASS_CARD_SIZE * GRASS_CARD_SIZE / 20) as usize,
                "atlas quadrant {variant} lost coverage"
            );
        }
        // Every 1x1 quadrant of the final 2x2 mip still carries coverage.
        let last = atlas.mip(atlas.mips().len() - 1).expect("final mip");
        assert_eq!(2 * 2 * 4, last.len());
        assert!(last.as_chunks::<4>().0.iter().all(|pixel| pixel[3] > 0));
    }

    #[test]
    fn card_variant_and_hue_variation_are_stable_and_bounded() {
        let mut seen = [0usize; GRASS_CARD_VARIANTS as usize];
        for index in 0..4_096u32 {
            let hash = vegetation_hash(11, 29, 2, index);
            let variant = vegetation_variant(hash);
            assert_eq!(variant, vegetation_variant(hash));
            assert!(variant < GRASS_CARD_VARIANTS);
            seen[variant as usize] += 1;
            let appearance = vegetation_appearance(variant, 0.37);
            assert!((0.0..1.0).contains(&appearance));
            let (decoded_variant, hue) = decode_vegetation_appearance(appearance);
            assert_eq!(variant, decoded_variant);
            assert!((hue - 0.37).abs() < 1e-5, "decoded hue {hue}");
        }
        assert!(
            seen.iter().all(|count| *count > 0),
            "all variants must be reachable: {seen:?}"
        );

        // Non-finite inputs never escape the documented range.
        assert_eq!((0, 0.0), decode_vegetation_appearance(f32::NAN));
        let (variant, hue) = decode_vegetation_appearance(4.0);
        assert_eq!(GRASS_CARD_VARIANTS - 1, variant);
        assert!(hue > 0.999);
        assert!((0.0..1.0).contains(&vegetation_appearance(GRASS_CARD_VARIANTS - 1, 1.0)));
        assert_eq!(0.0, vegetation_appearance(0, f32::NAN));
    }

    #[test]
    fn placements_use_all_variants_with_varied_sizes_and_hues() {
        let terrain = flat_terrain();
        let plans = plans(&terrain);
        let settings = VegetationSettings {
            near_radius: 30.0,
            near_density: 1.0,
            tufts_per_chunk: 0,
            far_density: 0.0,
            max_instances: 8_192,
            ..enabled()
        };
        let camera = [0.0, 50.0, 0.0];
        let placement = place_vegetation(&terrain, &plans, camera, settings);
        assert!(!placement.instances.is_empty());
        assert_eq!(0, placement.stats.far_instances);

        let mut variants = [0usize; GRASS_CARD_VARIANTS as usize];
        let mut heights = Vec::new();
        let mut widths = Vec::new();
        let mut hues = Vec::new();
        for instance in &placement.instances {
            let (variant, hue) = decode_vegetation_appearance(instance.transform[3]);
            variants[variant as usize] += 1;
            assert!((0.0..1.0).contains(&instance.transform[3]));
            assert!((0.0..std::f32::consts::TAU).contains(&instance.transform[0]));
            assert!(instance.transform[1] >= settings.min_height - 1e-3);
            assert!(instance.transform[1] <= settings.max_height + 1e-3);
            assert!(instance.transform[2] >= settings.min_width - 1e-3);
            assert!(instance.transform[2] <= settings.max_width + 1e-3);
            heights.push(instance.transform[1]);
            widths.push(instance.transform[2]);
            hues.push(hue);
        }
        assert!(
            variants.iter().all(|count| *count > 0),
            "every card variant should appear: {variants:?}"
        );
        let span = |values: &[f32]| {
            values.iter().copied().fold(f32::INFINITY, f32::min)
                ..=values.iter().copied().fold(f32::NEG_INFINITY, f32::max)
        };
        assert!(span(&heights).end() - span(&heights).start() > 0.2);
        assert!(span(&widths).end() - span(&widths).start() > 0.2);
        assert!(span(&hues).end() - span(&hues).start() > 0.5);
    }

    #[test]
    fn near_field_clumps_break_uniform_spacing_deterministically() {
        let terrain = flat_terrain();
        let plans = plans(&terrain);
        let settings = VegetationSettings {
            near_radius: 22.0,
            near_density: 1.0,
            tufts_per_chunk: 0,
            far_density: 0.0,
            ..enabled()
        };
        let camera = [0.0, 50.0, 0.0];
        let mut cache = VegetationCellCache::default();
        let placement = place_vegetation_with_cache(&terrain, &plans, camera, settings, &mut cache);
        assert!(!placement.instances.is_empty());
        assert_eq!(1, cache.rebuilds());
        let cells = cache.cells();
        assert!(cells.len() > 1);

        // Sibling tufts sit inside one clump cell radius. Count close pairs to
        // show spacing is clumped rather than a uniform lattice.
        let cell_size = cache.cell_size();
        let mut close_pairs = 0usize;
        for left in 0..cells.len() {
            for right in left + 1..cells.len() {
                let dx = cells[left].x - cells[right].x;
                let dz = cells[left].z - cells[right].z;
                if dx * dx + dz * dz < (cell_size * 0.5) * (cell_size * 0.5) {
                    close_pairs += 1;
                }
            }
        }
        assert!(
            close_pairs > cells.len() / 50,
            "clump siblings must create close pairs: {close_pairs} of {} cells",
            cells.len()
        );

        let repeated = place_vegetation_with_cache(
            &terrain,
            &plans,
            camera,
            settings,
            &mut VegetationCellCache::default(),
        );
        assert_eq!(placement, repeated);
    }

    #[test]
    fn terrain_frame_vegetation_is_opt_in_and_removable() {
        let terrain = flat_terrain();
        let frame = TerrainFrame::new(
            &terrain,
            [0.0, 0.0, 0.0],
            Mat4::IDENTITY,
            LodCamera::new(Vec3::ZERO),
        );
        assert!(frame.vegetation.is_none());

        let settings = VegetationSettings {
            enabled: true,
            min_height: 9.0,
            max_height: 1.0,
            ..VegetationSettings::default()
        };
        let enabled = frame.clone().with_vegetation(settings);
        let stored = enabled.vegetation.expect("vegetation settings");
        assert_eq!((1.0, 9.0), (stored.min_height, stored.max_height));
        assert!(enabled.without_vegetation().vegetation.is_none());
    }

    #[test]
    fn uniform_is_finite_and_uses_the_terrain_camera() {
        let terrain = flat_terrain();
        let mut frame = TerrainFrame::new(
            &terrain,
            [16_000.0, 200.0, 16_000.0],
            Mat4::IDENTITY,
            LodCamera::new(Vec3::ZERO),
        );
        frame = frame.with_vegetation(VegetationSettings {
            enabled: true,
            ..VegetationSettings::default()
        });
        let uniform = VegetationUniform::new(&frame, 12.5);
        assert_eq!(208, std::mem::size_of::<VegetationUniform>());
        assert_eq!(16, std::mem::align_of::<VegetationUniform>());
        assert_eq!(
            frame.view_proj,
            Mat4::from_cols_array_2d(&uniform.view_proj)
        );
        assert_eq!(16_000.0, uniform.camera_origin[0]);
        assert_eq!(12.5, uniform.params[0]);
        assert_eq!(
            VegetationSettings::default().alpha_cutoff,
            uniform.params[3]
        );
        assert!(uniform
            .light_direction
            .iter()
            .chain(uniform.light_color.iter())
            .chain(uniform.ambient.iter())
            .chain(uniform.base_color.iter())
            .chain(uniform.tip_color.iter())
            .chain(uniform.fog_color.iter())
            .chain(uniform.fog_params.iter())
            .all(|value| value.is_finite()));
    }

    #[test]
    fn lod_bands_select_near_mid_and_far_and_shrink_the_mid_band() {
        let settings = VegetationSettings {
            min_distance: 0.0,
            max_distance: 200.0,
            mid_distance: 50.0,
            far_scale: 0.5,
            ..enabled()
        };
        assert_eq!(VegetationLodBand::Near, vegetation_lod_band(10.0, settings));
        assert_eq!(VegetationLodBand::Mid, vegetation_lod_band(75.0, settings));
        assert_eq!(VegetationLodBand::Far, vegetation_lod_band(250.0, settings));
        assert_eq!(
            VegetationLodBand::Far,
            vegetation_lod_band(f32::NAN, settings)
        );

        assert_eq!(1.0, distance_lod_scale(50.0, &settings));
        let mid = distance_lod_scale(125.0, &settings);
        assert!((0.5..1.0).contains(&mid), "mid band must shrink: {mid}");
        let far = distance_lod_scale(200.0, &settings);
        assert!((far - 0.5).abs() < 1e-5, "far scale at max: {far}");
    }

    #[test]
    fn near_field_cell_cache_reuses_until_boundary_or_settings_change() {
        let terrain = flat_terrain();
        let plans = plans(&terrain);
        let settings = VegetationSettings {
            near_radius: 8.0,
            near_density: 1.0,
            tufts_per_chunk: 0,
            far_density: 0.0,
            ..enabled()
        };
        let mut cache = VegetationCellCache::default();
        let first =
            place_vegetation_with_cache(&terrain, &plans, [0.0, 0.0, 0.0], settings, &mut cache);
        assert!(!first.instances.is_empty());
        assert_eq!(1, cache.rebuilds());
        let cells = cache.len();
        assert!(cells > 0);

        // A sub-cell move reuses the exact cached grid: no rebuild, same count.
        let second =
            place_vegetation_with_cache(&terrain, &plans, [0.2, 0.0, 0.2], settings, &mut cache);
        assert_eq!(1, cache.rebuilds());
        assert_eq!(cells, cache.len());
        assert_eq!(first.instances.len(), second.instances.len());
        let mut near_world: Vec<VegetationInstance> = first.instances.clone();
        near_world.sort_by(|left, right| {
            left.position[0]
                .total_cmp(&right.position[0])
                .then(left.position[2].total_cmp(&right.position[2]))
        });
        let mut far_world: Vec<VegetationInstance> = second.instances.clone();
        far_world.sort_by(|left, right| {
            left.position[0]
                .total_cmp(&right.position[0])
                .then(left.position[2].total_cmp(&right.position[2]))
        });
        for (near, shifted) in near_world.iter().zip(&far_world) {
            assert!((shifted.position[0] - (near.position[0] - 0.2)).abs() < 1e-4);
            assert!((shifted.position[2] - (near.position[2] - 0.2)).abs() < 1e-4);
            assert!((near.position[1] - shifted.position[1]).abs() < 1e-4);
            // Distance LOD may change the last f32 bit of height/width because
            // the camera moved 0.28 m; the world tuft and yaw stay anchored.
            assert!((near.transform[0] - shifted.transform[0]).abs() < 1e-5);
            assert!((near.transform[1] - shifted.transform[1]).abs() < 1e-4);
            assert!((near.transform[2] - shifted.transform[2]).abs() < 1e-4);
            assert!((near.transform[3] - shifted.transform[3]).abs() < 1e-4);
        }

        // Crossing a cell boundary rebuilds once; the same settings and cache
        // still produce deterministic output.
        let _ =
            place_vegetation_with_cache(&terrain, &plans, [3.0, 0.0, 0.0], settings, &mut cache);
        assert_eq!(2, cache.rebuilds());
        let repeated =
            place_vegetation_with_cache(&terrain, &plans, [3.0, 0.0, 0.0], settings, &mut cache);
        assert_eq!(2, cache.rebuilds(), "same cell must not rebuild twice");
        let repeated_again =
            place_vegetation_with_cache(&terrain, &plans, [3.0, 0.0, 0.0], settings, &mut cache);
        assert_eq!(repeated, repeated_again);

        // Settings changes invalidate the resident grid.
        let changed = VegetationSettings {
            near_radius: 12.0,
            ..settings
        };
        let _ = place_vegetation_with_cache(&terrain, &plans, [3.0, 0.0, 0.0], changed, &mut cache);
        assert_eq!(3, cache.rebuilds());
    }

    #[test]
    fn mid_band_density_thinning_is_deterministic() {
        let terrain = flat_terrain();
        let plans = plans(&terrain);
        let base = VegetationSettings {
            near_radius: 40.0,
            near_density: 1.0,
            tufts_per_chunk: 0,
            far_density: 0.0,
            mid_distance: 20.0,
            ..enabled()
        };
        // Camera sits on the flat 50 m ground so the 3D distance is horizontal.
        let camera = [0.0, 50.0, 0.0];
        let full = place_vegetation(
            &terrain,
            &plans,
            camera,
            VegetationSettings {
                mid_density_scale: 1.0,
                ..base
            },
        );
        let thinned = place_vegetation(
            &terrain,
            &plans,
            camera,
            VegetationSettings {
                mid_density_scale: 0.0,
                ..base
            },
        );
        assert!(full.instances.len() > thinned.instances.len());
        assert!(!thinned.instances.is_empty());
        for instance in &thinned.instances {
            let distance = Vec3::new(
                instance.position[0],
                instance.position[1],
                instance.position[2],
            )
            .length();
            assert!(
                distance <= base.mid_distance + 0.5,
                "mid band must be thinned away, got distance {distance}"
            );
        }
        let repeated = place_vegetation(
            &terrain,
            &plans,
            camera,
            VegetationSettings {
                mid_density_scale: 0.0,
                ..base
            },
        );
        assert_eq!(thinned, repeated);
    }

    #[test]
    fn shadow_caster_budget_is_a_nearest_first_prefix() {
        let terrain = flat_terrain();
        let plans = plans(&terrain);
        let settings = VegetationSettings {
            max_instances: 512,
            shadow_caster_distance: 60.0,
            ..enabled()
        };
        let placement = place_vegetation(&terrain, &plans, [0.0, 50.0, 0.0], settings);
        assert!(!placement.instances.is_empty());
        assert!(placement.shadow_casters > 0);
        assert!(placement.shadow_casters <= placement.instances.len());
        for instance in placement.instances.iter().take(placement.shadow_casters) {
            let distance = Vec3::new(
                instance.position[0],
                instance.position[1],
                instance.position[2],
            )
            .length();
            assert!(distance <= settings.shadow_caster_distance + 1e-3);
        }
        if let Some(instance) = placement.instances.get(placement.shadow_casters) {
            let distance = Vec3::new(
                instance.position[0],
                instance.position[1],
                instance.position[2],
            )
            .length();
            assert!(distance > settings.shadow_caster_distance - 1e-3);
        }
    }

    fn ground_frustum(far: f32) -> Frustum {
        use glam::camera::rh::{proj::directx, view::look_at_mat4};
        let view = look_at_mat4(Vec3::ZERO, Vec3::NEG_Z, Vec3::Y);
        let projection = directx::perspective(std::f32::consts::FRAC_PI_3, 16.0 / 9.0, 0.1, far);
        Frustum::from_view_proj(projection * view)
    }

    #[test]
    fn frustum_culling_drops_offscreen_tufts_and_keeps_visible_ones_identical() {
        let terrain = flat_terrain();
        let plans = plans(&terrain);
        // A camera on the flat sheet looking along -Z: tufts behind it and
        // outside the 60-degree view must go, the ones in front must stay.
        let camera = [0.0, 50.0, 0.0];
        let settings = VegetationSettings {
            max_instances: 100_000,
            max_distance: 120.0,
            shadow_caster_distance: 0.0,
            ..enabled()
        };
        let unculled = place_vegetation(&terrain, &plans, camera, settings);
        assert!(!unculled.instances.is_empty());

        let frustum = ground_frustum(120.0);
        let mut cache = VegetationCellCache::default();
        let culled = place_vegetation_with_cache_and_frustum(
            &terrain,
            &plans,
            camera,
            settings,
            &mut cache,
            Some(&frustum),
        );

        assert!(culled.culling.input > 0);
        assert!(culled.culling.visible > 0, "something must stay visible");
        assert!(
            culled.culling.culled > 0,
            "the ground camera must cull grass behind it"
        );
        assert_eq!(
            culled.culling.input,
            culled.culling.visible + culled.culling.culled
        );
        assert_eq!(culled.culling.visible, culled.instances.len());
        assert_eq!(0, culled.culling.invalid);

        // Visible instances are exactly the unculled list filtered by the same
        // frustum, in the same order, with unchanged transforms.
        let expected: Vec<VegetationInstance> = unculled
            .instances
            .iter()
            .copied()
            .filter(|instance| {
                frustum
                    .classify(vegetation_instance_bounds(instance, &settings))
                    .is_visible()
            })
            .collect();
        assert_eq!(expected, culled.instances);

        // Per-LOD counters split the visible list, nothing is in `Far`.
        assert_eq!(
            culled.instances.len(),
            culled.culling.lod_counts[0] + culled.culling.lod_counts[1]
        );
        assert_eq!(0, culled.culling.lod_counts[2]);
        for instance in &culled.instances {
            let distance = Vec3::new(
                instance.position[0],
                instance.position[1],
                instance.position[2],
            )
            .length();
            let band = settings.lod_thresholds().select(distance);
            match band {
                InstancedLod::Near => assert!(
                    distance <= settings.mid_distance,
                    "near band distance {distance}"
                ),
                InstancedLod::Mid => assert!(
                    distance > settings.mid_distance && distance <= settings.max_distance,
                    "mid band distance {distance}"
                ),
                InstancedLod::Far => panic!("visible tuft in the far band: {distance}"),
            }
        }

        // Repeated frames are byte-stable.
        let mut repeated_cache = VegetationCellCache::default();
        let repeated = place_vegetation_with_cache_and_frustum(
            &terrain,
            &plans,
            camera,
            settings,
            &mut repeated_cache,
            Some(&frustum),
        );
        assert_eq!(culled, repeated);

        // Same camera and settings without a frustum: nothing is culled, which
        // is the `without_frustum` / opt-out path.
        let mut unculled_cache = VegetationCellCache::default();
        let unfiltered = place_vegetation_with_cache_and_frustum(
            &terrain,
            &plans,
            camera,
            settings,
            &mut unculled_cache,
            None,
        );
        assert_eq!(unfiltered.culling.visible, unfiltered.instances.len());
        assert_eq!(0, unfiltered.culling.culled);
        assert_eq!(unculled.instances, unfiltered.instances);
    }

    #[test]
    fn shadow_only_tufts_survive_the_colour_frustum_within_the_caster_distance() {
        let terrain = flat_terrain();
        let plans = plans(&terrain);
        let camera = [0.0, 50.0, 0.0];
        let settings = VegetationSettings {
            max_instances: 100_000,
            max_distance: 500.0,
            shadow_caster_distance: 40.0,
            ..enabled()
        };
        let frustum = ground_frustum(500.0);
        let unculled = place_vegetation(&terrain, &plans, camera, settings);
        let retained = place_vegetation_with_cache_and_frustum(
            &terrain,
            &plans,
            camera,
            settings,
            &mut VegetationCellCache::default(),
            Some(&frustum),
        );
        let distance = |instance: &VegetationInstance| {
            Vec3::new(
                instance.position[0],
                instance.position[1],
                instance.position[2],
            )
            .length()
        };
        let in_frustum = |instance: &VegetationInstance| {
            frustum
                .classify(vegetation_instance_bounds(instance, &settings))
                .is_visible()
        };
        let casts =
            |instance: &VegetationInstance| distance(instance) <= settings.shadow_caster_distance;

        // Retention rule: colour-visible OR inside the shadow-caster distance.
        let expected: Vec<VegetationInstance> = unculled
            .instances
            .iter()
            .copied()
            .filter(|instance| in_frustum(instance) || casts(instance))
            .collect();
        assert_eq!(expected, retained.instances);

        // A tuft behind the colour camera but close enough to cast survives.
        let shadow_only: Vec<VegetationInstance> = retained
            .instances
            .iter()
            .filter(|instance| !in_frustum(instance))
            .copied()
            .collect();
        assert!(
            !shadow_only.is_empty(),
            "the ground camera must reject some tufts inside the caster distance"
        );
        for instance in &shadow_only {
            assert!(
                casts(instance),
                "retained off-frustum tuft must be within shadow_caster_distance: {}",
                distance(instance)
            );
        }

        // The single-buffer prefix still draws exactly the retained casters.
        assert!(retained.shadow_casters > 0);
        for (index, instance) in retained.instances.iter().enumerate() {
            assert_eq!(
                casts(instance),
                index < retained.shadow_casters,
                "caster prefix mismatch at {index}"
            );
        }

        // The far off-screen tail must still be culled.
        let far_offscreen: Vec<VegetationInstance> = unculled
            .instances
            .iter()
            .filter(|instance| !in_frustum(instance) && !casts(instance))
            .copied()
            .collect();
        assert!(
            !far_offscreen.is_empty(),
            "the scene must contain off-frustum tufts beyond the caster distance"
        );
        for instance in far_offscreen {
            assert!(!retained.instances.contains(&instance));
        }

        // Counters include the retained casters in `visible`.
        assert_eq!(
            retained.culling.input,
            retained.culling.visible + retained.culling.culled
        );
        assert_eq!(retained.culling.visible, retained.instances.len());
        assert_eq!(
            retained.culling.visible,
            retained.culling.lod_counts.iter().sum::<usize>()
        );
        assert_eq!(0, retained.culling.invalid);
        assert!(retained.culling.culled < retained.culling.input);
    }

    #[test]
    fn gpu_culling_candidates_keep_cpu_visible_prefix_and_order() {
        let terrain = flat_terrain();
        let plans = plans(&terrain);
        let camera = [0.0, 50.0, 0.0];
        let base = VegetationSettings {
            max_instances: 2_048,
            max_distance: 500.0,
            shadow_caster_distance: 40.0,
            ..enabled()
        };
        let frustum = ground_frustum(500.0);
        let cpu = place_vegetation_with_cache_and_frustum(
            &terrain,
            &plans,
            camera,
            base,
            &mut VegetationCellCache::default(),
            Some(&frustum),
        );
        assert!(
            cpu.gpu_candidates.is_empty(),
            "the default path must not build the GPU candidate list"
        );

        let gpu = place_vegetation_with_cache_and_frustum(
            &terrain,
            &plans,
            camera,
            VegetationSettings {
                gpu_culling: true,
                ..base
            },
            &mut VegetationCellCache::default(),
            Some(&frustum),
        );
        assert!(!gpu.gpu_candidates.is_empty());
        assert!(gpu.gpu_candidates.len() >= gpu.instances.len());
        assert_eq!(gpu.culling.input, gpu.gpu_candidates.len());
        assert_eq!(gpu.instances, cpu.instances);
        assert_eq!(gpu.culling, cpu.culling);
        assert!(gpu.culling.culled > 0, "the probe camera must cull tufts");

        let distance = |instance: &VegetationInstance| {
            Vec3::new(
                instance.position[0],
                instance.position[1],
                instance.position[2],
            )
            .length()
        };
        for pair in gpu.gpu_candidates.windows(2) {
            assert!(
                distance(&pair[0]) <= distance(&pair[1]),
                "GPU candidates must be nearest-first"
            );
        }

        // Mirror the compute shader on the CPU: frustum OR shadow retention,
        // then the instance budget. The result must be the CPU visible list.
        let expected: Vec<VegetationInstance> = gpu
            .gpu_candidates
            .iter()
            .copied()
            .filter(|instance| {
                frustum
                    .classify(vegetation_instance_bounds(instance, &base))
                    .is_visible()
                    || distance(instance) <= base.shadow_caster_distance
            })
            .take(base.max_instances)
            .collect();
        assert_eq!(expected, gpu.instances);
    }

    #[test]
    fn gpu_support_reports_missing_features() {
        let both = VegetationGpuSupport {
            compute: true,
            indirect: true,
        };
        assert!(both.supported());
        assert_eq!(None, both.fallback_reason());

        let no_compute = VegetationGpuSupport {
            compute: false,
            indirect: true,
        };
        assert!(!no_compute.supported());
        assert_eq!(
            Some("adapter lacks compute shaders"),
            no_compute.fallback_reason()
        );

        let no_indirect = VegetationGpuSupport {
            compute: true,
            indirect: false,
        };
        assert!(!no_indirect.supported());
        assert_eq!(
            Some("adapter lacks indirect draws"),
            no_indirect.fallback_reason()
        );

        assert!(!VegetationGpuSupport::default().supported());
    }

    #[test]
    fn gpu_culling_renderer_falls_back_without_compute_support() {
        let instance = crate::device::create_instance(crate::device::NativeBackend::Noop);
        let adapter = pollster::block_on(instance.request_adapter(&wgpu::RequestAdapterOptions {
            power_preference: wgpu::PowerPreference::LowPower,
            force_fallback_adapter: false,
            compatible_surface: None,
            apply_limit_buckets: false,
        }))
        .expect("NOOP adapter");
        let (device, queue) = pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
            label: Some("oncraft-vegetation-fallback-test"),
            required_features: wgpu::Features::empty(),
            required_limits: wgpu::Limits::default(),
            experimental_features: wgpu::ExperimentalFeatures::disabled(),
            memory_hints: wgpu::MemoryHints::Performance,
            trace: wgpu::Trace::Off,
        }))
        .expect("NOOP device");
        // Group 1 of `vegetation.wgsl`: light uniform, depth array, comparison
        // sampler. Only the layout is validated here; no frame is encoded.
        let shadow_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-vegetation-fallback-shadow-bgl"),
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
        let mut renderer = VegetationRenderer::new(
            &device,
            &queue,
            wgpu::TextureFormat::Rgba8UnormSrgb,
            wgpu::TextureFormat::Rgba16Float,
            &shadow_layout,
            VegetationGpuSupport {
                compute: false,
                indirect: false,
            },
            None,
        );
        assert!(renderer.gpu.is_none(), "no compute resources on fallback");
        renderer.settings = VegetationSettings {
            gpu_culling: true,
            ..VegetationSettings::default()
        };
        let stats = renderer.gpu_culling_stats();
        assert!(stats.requested);
        assert!(!stats.supported);
        assert!(!stats.active);
        assert_eq!(Some("adapter lacks compute shaders"), stats.fallback_reason);
    }

    #[test]
    fn card_sphere_includes_lean_and_wind_margin() {
        let instance = VegetationInstance {
            position: [0.0, 0.0, 0.0, 0.0],
            transform: [0.0, 2.0, 1.0, 0.0],
        };
        let radius_for =
            |settings: VegetationSettings| match vegetation_instance_bounds(&instance, &settings) {
                InstanceBounds::Sphere { radius, .. } => radius,
                other => panic!("vegetation bounds must be a sphere, got {other:?}"),
            };
        let static_radius = 0.5 * (4.0f32 + 1.0).sqrt();
        let calm = VegetationSettings {
            wind_strength: 0.0,
            ..enabled()
        };
        let breezy = VegetationSettings {
            wind_strength: 2.0,
            ..enabled()
        };
        let calm_radius = radius_for(calm);
        let breezy_radius = radius_for(breezy);
        // Static box + shader lean (`0.06 * height`).
        assert!((calm_radius - (static_radius + 2.0 * 0.06)).abs() < 1e-5);
        // Static box + lean + maximum quadratic sway
        // (`0.25 * wind_strength * height`).
        assert!((breezy_radius - (static_radius + 2.0 * (0.06 + 0.25 * 2.0))).abs() < 1e-5);
        assert!(breezy_radius > calm_radius);

        // The furthest animated tip (widest card edge plus the full horizontal
        // sway budget) still fits inside the sphere.
        let horizontal = 0.5 * instance.transform[2] + 2.0 * (0.06 + 0.25 * 2.0);
        let tip_distance = (horizontal * horizontal + (instance.transform[1] * 0.5).powi(2)).sqrt();
        assert!(
            tip_distance <= breezy_radius + 1e-5,
            "tip {tip_distance} escapes radius {breezy_radius}"
        );
    }

    #[test]
    fn vegetation_bounds_are_finite_for_every_accepting_setting() {
        let terrain = flat_terrain();
        let plans = plans(&terrain);
        let settings = enabled();
        let placement = place_vegetation(&terrain, &plans, [0.0, 50.0, 0.0], settings);
        assert!(!placement.instances.is_empty());
        for instance in &placement.instances {
            let bounds = vegetation_instance_bounds(instance, &settings);
            assert!(bounds.is_finite(), "{bounds:?}");
        }
        assert_eq!(0, placement.culling.invalid);
        assert_eq!(
            placement.culling.visible,
            placement.culling.lod_counts.iter().sum::<usize>()
        );
    }
}
