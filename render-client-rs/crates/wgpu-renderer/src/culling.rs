//! Deterministic CPU frustum culling and distance/screen-size LOD for
//! instanced draws.
//!
//! This module is deliberately free of wgpu and of any global state: every
//! function is a pure transform of its inputs, so repeated runs on the same
//! frame produce the same visible list in the same order. It is the shared
//! primitive behind the vegetation, PBR and ship instance paths.
//!
//! ## Frustum planes
//!
//! [`Frustum::from_view_proj`] extracts the six clip-space planes from a
//! camera view-projection using the same `0..1` depth convention as the
//! terrain frustum (clip `z >= 0` is the near plane, `z <= w` the far plane).
//! Plane normals are normalised, so a sphere test is a direct
//! `distance < -radius` comparison. The extraction mirrors
//! [`crate::terrain_render::TerrainFrustum`]; [`Frustum::from_planes`] accepts
//! plane rows from that helper directly, so terrain-style callers do not
//! re-extract the matrix.
//!
//! Degenerate or non-finite planes are never treated as culling planes: any
//! such plane disables the whole frustum ([`Frustum::is_usable`] is `false`),
//! so the tests only ever return [`FrustumClassification::Intersecting`] and
//! nothing is culled. That keeps a bad camera from blanking the whole world.
//!
//! ## Instance bounds
//!
//! Per instance the caller supplies either a world-space (camera-relative for
//! the renderer paths) sphere or AABB through [`InstanceBounds`]. Both tests
//! are conservative: a sphere that merely touches a plane is classified as
//! intersecting, never outside. Non-finite bounds are rejected as
//! [`CullingStats::invalid`] and never reach the GPU.
//!
//! ## LOD
//!
//! [`LodThresholds`] documents the distance bands shared with vegetation:
//! `Near` up to `mid_distance`, `Mid` up to `max_distance`, `Far` outside the
//! configured range. The selection is stateless (no hysteresis, no per-frame
//! cache), so switching bands is reproducible from the frame inputs alone.
//! [`projected_sphere_radius_pixels`] and [`select_screen_size_lod`] offer the
//! same three bands for screen-size driven callers.
//!
//! ## Ordering
//!
//! [`cull_instances`] preserves the input order of visible items. The
//! vegetation placement sorts candidates nearest-first *before* culling, and
//! the PBR/ship batches keep the caller's order; culling therefore does not
//! change the deterministic draw order of the instances that remain.

use glam::{Mat4, Vec3};

/// Number of view-frustum planes.
pub const FRUSTUM_PLANE_COUNT: usize = 6;

/// Number of LOD bands tracked by [`CullingStats`] (`Near`, `Mid`, `Far`).
pub const INSTANCED_LOD_LEVELS: usize = 3;

/// Result of testing one instance against the view frustum.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum FrustumClassification {
    /// Completely outside at least one plane; the instance cannot be seen.
    Outside,
    /// Crosses at least one plane; the instance may be visible.
    Intersecting,
    /// Completely inside every plane.
    Inside,
}

impl FrustumClassification {
    /// `true` for every classification except [`Self::Outside`].
    pub fn is_visible(self) -> bool {
        !matches!(self, Self::Outside)
    }
}

/// Distance bands shared by the instanced LOD paths.
///
/// * `Near` — `distance <= mid_distance`; full detail.
/// * `Mid` — `mid_distance < distance <= max_distance`; reduced detail.
/// * `Far` — outside `min_distance..=max_distance`; vegetation culls these.
///
/// The renderer never applies per-instance hysteresis: the band is a pure
/// function of the frame distance, so a repeated frame always selects the same
/// band and counts. Callers that need temporal smoothing must add it above this
/// layer explicitly.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum InstancedLod {
    Near,
    Mid,
    Far,
}

impl InstancedLod {
    /// Stable array index for [`CullingStats::lod_counts`].
    pub fn index(self) -> usize {
        match self {
            Self::Near => 0,
            Self::Mid => 1,
            Self::Far => 2,
        }
    }
}

/// Default near band end in metres for generic instanced batches.
pub const DEFAULT_LOD_MID_DISTANCE: f32 = 48.0;

/// Default mid band end / distance-cull limit in metres.
pub const DEFAULT_LOD_MAX_DISTANCE: f32 = 1_200.0;

/// Distance thresholds for [`InstancedLod`].
///
/// Values are sanitized by [`Self::sanitized`] so `min <= mid <= max` holds and
/// NaN/infinity fall back to the documented defaults. The vegetation path
/// builds this from [`crate::vegetation::VegetationSettings`], so both share
/// one set of band boundaries.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct LodThresholds {
    /// Instances closer than this are outside the configured range (`Far`).
    pub min_distance: f32,
    /// End of the `Near` band.
    pub mid_distance: f32,
    /// End of the `Mid` band; beyond it the band is `Far`.
    pub max_distance: f32,
}

impl Default for LodThresholds {
    fn default() -> Self {
        Self {
            min_distance: 0.0,
            mid_distance: DEFAULT_LOD_MID_DISTANCE,
            max_distance: DEFAULT_LOD_MAX_DISTANCE,
        }
    }
}

impl LodThresholds {
    /// Build ordered, finite thresholds.
    pub fn new(min_distance: f32, mid_distance: f32, max_distance: f32) -> Self {
        Self {
            min_distance,
            mid_distance,
            max_distance,
        }
        .sanitized()
    }

    /// Clamp to `0..=f32::MAX`, replace non-finite values and order the three
    /// boundaries. A reversed input pair is swapped instead of panicking.
    pub fn sanitized(self) -> Self {
        let default = Self::default();
        let min = finite_or(self.min_distance, default.min_distance).clamp(0.0, f32::MAX);
        let mid = finite_or(self.mid_distance, default.mid_distance).clamp(0.0, f32::MAX);
        let max = finite_or(self.max_distance, default.max_distance).clamp(0.0, f32::MAX);
        let (min, mid) = ordered(min, mid);
        let (mid, max) = ordered(mid, max);
        let (min, mid) = ordered(min, mid);
        Self {
            min_distance: min,
            mid_distance: mid,
            max_distance: max,
        }
    }

    /// Select the band for one camera distance.
    ///
    /// Boundaries are inclusive on the near side (`distance == mid_distance`
    /// is still `Near`). Negative or non-finite distances and distances outside
    /// `min_distance..=max_distance` are `Far`.
    pub fn select(&self, distance: f32) -> InstancedLod {
        if !distance.is_finite() || distance < self.min_distance || distance > self.max_distance {
            return InstancedLod::Far;
        }
        if distance <= self.mid_distance {
            InstancedLod::Near
        } else {
            InstancedLod::Mid
        }
    }
}

/// Select a distance band from sanitized thresholds.
pub fn select_distance_lod(distance: f32, thresholds: LodThresholds) -> InstancedLod {
    thresholds.sanitized().select(distance)
}

/// Default screen radius in pixels where full detail ends.
pub const DEFAULT_LOD_NEAR_PIXELS: f32 = 64.0;

/// Default screen radius in pixels where reduced detail ends.
pub const DEFAULT_LOD_MID_PIXELS: f32 = 8.0;

/// Select a screen-size band from a projected sphere radius in pixels.
///
/// The mapping mirrors [`LodThresholds`]: a radius at or above
/// `near_pixels` is `Near`, at or above `mid_pixels` is `Mid`, everything else
/// (including non-finite or negative radii) is `Far`. Thresholds are ordered so
/// a reversed pair still yields the documented bands.
pub fn select_screen_size_lod(
    radius_pixels: f32,
    near_pixels: f32,
    mid_pixels: f32,
) -> InstancedLod {
    if !radius_pixels.is_finite() || radius_pixels < 0.0 {
        return InstancedLod::Far;
    }
    let near = finite_or(near_pixels, DEFAULT_LOD_NEAR_PIXELS).max(0.0);
    let mid = finite_or(mid_pixels, DEFAULT_LOD_MID_PIXELS).max(0.0);
    let (mid, near) = ordered(mid, near);
    if radius_pixels >= near {
        InstancedLod::Near
    } else if radius_pixels >= mid {
        InstancedLod::Mid
    } else {
        InstancedLod::Far
    }
}

/// Projected radius of a world-space sphere in pixels.
///
/// `view_proj` must be in the same space as `center` (camera-relative for the
/// renderer paths). Returns `None` for non-finite input or a centre at/behind
/// the camera (`w <= 0`), which callers treat as culled.
pub fn projected_sphere_radius_pixels(
    center: Vec3,
    radius: f32,
    view_proj: Mat4,
    viewport_height: f32,
) -> Option<f32> {
    if !center.is_finite() || !radius.is_finite() || radius < 0.0 {
        return None;
    }
    if !view_proj.is_finite() || !viewport_height.is_finite() || viewport_height <= 0.0 {
        return None;
    }
    let clip = view_proj * glam::Vec4::new(center.x, center.y, center.z, 1.0);
    if !clip.is_finite() || clip.w <= 0.0 {
        return None;
    }
    // `view_proj.y_axis.y` is the vertical projection scale for a symmetric
    // perspective matrix; the half-height scale maps world radius to pixels.
    let scale = view_proj.y_axis.y.abs() * 0.5 * viewport_height;
    let pixels = scale * radius / clip.w;
    if pixels.is_finite() {
        Some(pixels.max(0.0))
    } else {
        None
    }
}

/// One instance's conservative bounds.
#[derive(Clone, Copy, Debug, PartialEq)]
pub enum InstanceBounds {
    Sphere { center: Vec3, radius: f32 },
    Aabb { min: Vec3, max: Vec3 },
}

impl InstanceBounds {
    /// World-space (camera-relative for renderer paths) sphere.
    pub fn sphere(center: Vec3, radius: f32) -> Self {
        Self::Sphere {
            center,
            radius: radius.max(0.0),
        }
    }

    /// World-space (camera-relative for renderer paths) axis-aligned box.
    pub fn aabb(min: Vec3, max: Vec3) -> Self {
        Self::Aabb {
            min: Vec3::new(min.x.min(max.x), min.y.min(max.y), min.z.min(max.z)),
            max: Vec3::new(min.x.max(max.x), min.y.max(max.y), min.z.max(max.z)),
        }
    }

    /// `false` when any component is NaN or infinite. Invalid bounds are
    /// culled and counted by [`cull_instances`].
    pub fn is_finite(&self) -> bool {
        match *self {
            Self::Sphere { center, radius } => center.is_finite() && radius.is_finite(),
            Self::Aabb { min, max } => min.is_finite() && max.is_finite(),
        }
    }

    /// Classify against a frustum. Invalid bounds are always outside.
    pub fn classify(&self, frustum: &Frustum) -> FrustumClassification {
        if !self.is_finite() {
            return FrustumClassification::Outside;
        }
        match *self {
            Self::Sphere { center, radius } => frustum.classify_sphere(center, radius),
            Self::Aabb { min, max } => frustum.classify_aabb(min, max),
        }
    }
}

/// One instance's bounds plus its LOD band for statistics.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct InstanceCull {
    pub bounds: InstanceBounds,
    pub lod: InstancedLod,
}

impl InstanceCull {
    pub fn new(bounds: InstanceBounds, lod: InstancedLod) -> Self {
        Self { bounds, lod }
    }

    pub fn sphere(center: Vec3, radius: f32) -> Self {
        Self::new(InstanceBounds::sphere(center, radius), InstancedLod::Near)
    }

    pub fn aabb(min: Vec3, max: Vec3) -> Self {
        Self::new(InstanceBounds::aabb(min, max), InstancedLod::Near)
    }

    pub fn with_lod(mut self, lod: InstancedLod) -> Self {
        self.lod = lod;
        self
    }
}

/// Counters produced by one culling pass.
///
/// Invariants: `visible + culled == input`, `culled >= invalid`, and
/// `lod_counts` sums to `visible`. `culled` includes the `invalid` entries.
/// Per-LOD counts index [`InstancedLod::index`].
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct CullingStats {
    /// Instances inspected.
    pub input: usize,
    /// Instances kept for the draw. Includes off-frustum instances retained by
    /// [`cull_instances_with_retention`], because they are part of the returned
    /// list (for example vegetation tufts kept as shadow casters).
    pub visible: usize,
    /// Instances rejected (frustum or invalid bounds).
    pub culled: usize,
    /// Instances with NaN/infinite bounds; always culled.
    pub invalid: usize,
    /// Visible instances per [`InstancedLod`] band.
    pub lod_counts: [usize; INSTANCED_LOD_LEVELS],
}

/// Visible instances and the counters of one culling pass.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct CullingResult<T> {
    pub instances: Vec<T>,
    pub stats: CullingStats,
}

/// Cull instances against an optional frustum, preserving input order.
///
/// `frustum == None` disables frustum culling (for example
/// [`crate::terrain_render::TerrainFrame::without_frustum`]) but still rejects
/// non-finite bounds and still fills the LOD counters, so diagnostics stay
/// meaningful. `describe` is called exactly once per instance.
pub fn cull_instances<T, F>(
    frustum: Option<&Frustum>,
    instances: &[T],
    describe: F,
) -> CullingResult<T>
where
    T: Copy,
    F: FnMut(&T) -> InstanceCull,
{
    cull_instances_with_retention(frustum, instances, describe, |_| false)
}

/// Cull instances but let a caller keep selected off-frustum instances.
///
/// `retain` is consulted only for instances the frustum rejected (invalid
/// bounds are always rejected) and returning `true` keeps the instance as if it
/// were visible. This is the shadow-caster escape hatch: the vegetation path
/// keeps tufts inside `shadow_caster_distance` so they can still cast into the
/// shared CSM even when the colour camera no longer sees them.
///
/// Retained instances are reported in [`CullingStats::visible`] and in the
/// per-LOD counters, because they are part of the returned draw list. The order
/// of the input is preserved exactly like [`cull_instances`].
pub fn cull_instances_with_retention<T, F, K>(
    frustum: Option<&Frustum>,
    instances: &[T],
    mut describe: F,
    mut retain: K,
) -> CullingResult<T>
where
    T: Copy,
    F: FnMut(&T) -> InstanceCull,
    K: FnMut(&T) -> bool,
{
    let mut stats = CullingStats {
        input: instances.len(),
        ..CullingStats::default()
    };
    let mut visible = Vec::with_capacity(instances.len());
    for instance in instances {
        let item = describe(instance);
        if !item.bounds.is_finite() {
            stats.invalid += 1;
            stats.culled += 1;
            continue;
        }
        if let Some(frustum) = frustum {
            if !item.bounds.classify(frustum).is_visible() && !retain(instance) {
                stats.culled += 1;
                continue;
            }
        }
        stats.lod_counts[item.lod.index()] += 1;
        visible.push(*instance);
    }
    stats.visible = visible.len();
    CullingResult {
        instances: visible,
        stats,
    }
}

/// Six camera-relative view-frustum planes with normalised normals.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Frustum {
    planes: [[f32; 4]; FRUSTUM_PLANE_COUNT],
    usable: bool,
}

impl Frustum {
    /// Extract the six planes from a camera view-projection.
    ///
    /// Uses the wgpu `0..1` depth range (`z >= 0`, `z <= w`). A non-finite
    /// matrix or a degenerate plane yields a frustum that classifies
    /// everything as [`FrustumClassification::Intersecting`].
    pub fn from_view_proj(view_proj: Mat4) -> Self {
        Self::from_planes(extract_planes(view_proj))
    }

    /// Normalise and validate six plane rows, for example
    /// [`crate::terrain_render::TerrainFrustum::planes`].
    pub fn from_planes(planes: [[f32; 4]; FRUSTUM_PLANE_COUNT]) -> Self {
        let mut usable = true;
        let mut normalized = [[0.0f32; 4]; FRUSTUM_PLANE_COUNT];
        for (index, plane) in planes.iter().enumerate() {
            if !plane.iter().all(|value| value.is_finite()) {
                usable = false;
                normalized[index] = *plane;
                continue;
            }
            let length = (plane[0] * plane[0] + plane[1] * plane[1] + plane[2] * plane[2]).sqrt();
            if length > 1e-12 && length.is_finite() {
                normalized[index] = [
                    plane[0] / length,
                    plane[1] / length,
                    plane[2] / length,
                    plane[3] / length,
                ];
            } else {
                // A lengthless plane means the matrix is not a usable view
                // frustum (for example `Mat4::IDENTITY`). Disable the whole
                // pass instead of rejecting the world from a partial matrix.
                usable = false;
                normalized[index] = *plane;
            }
        }
        Self {
            planes: normalized,
            usable,
        }
    }

    /// Raw normalised planes in left/right/bottom/top/near/far order.
    pub fn planes(&self) -> &[[f32; 4]; FRUSTUM_PLANE_COUNT] {
        &self.planes
    }

    /// `false` when the source matrix contained NaN/infinity or any plane was
    /// degenerate. Such a frustum culls nothing.
    pub fn is_usable(&self) -> bool {
        self.usable
    }

    /// Classify a sphere. A sphere touching a plane is `Intersecting`.
    pub fn classify_sphere(&self, center: Vec3, radius: f32) -> FrustumClassification {
        if !center.is_finite() || !radius.is_finite() || radius < 0.0 {
            return FrustumClassification::Outside;
        }
        if !self.usable {
            return FrustumClassification::Intersecting;
        }
        let mut inside = true;
        for plane in self.planes {
            let length_squared = plane[0] * plane[0] + plane[1] * plane[1] + plane[2] * plane[2];
            if !length_squared.is_finite() || length_squared < 1e-24 {
                continue;
            }
            let distance =
                plane[0] * center.x + plane[1] * center.y + plane[2] * center.z + plane[3];
            if distance < -radius {
                return FrustumClassification::Outside;
            }
            if distance < radius {
                inside = false;
            }
        }
        if inside {
            FrustumClassification::Inside
        } else {
            FrustumClassification::Intersecting
        }
    }

    /// Classify an axis-aligned box using the positive/negative vertex test.
    pub fn classify_aabb(&self, min: Vec3, max: Vec3) -> FrustumClassification {
        if !min.is_finite() || !max.is_finite() || min.x > max.x || min.y > max.y || min.z > max.z {
            return FrustumClassification::Outside;
        }
        if !self.usable {
            return FrustumClassification::Intersecting;
        }
        let mut inside = true;
        for plane in self.planes {
            let length_squared = plane[0] * plane[0] + plane[1] * plane[1] + plane[2] * plane[2];
            if !length_squared.is_finite() || length_squared < 1e-24 {
                continue;
            }
            let positive = Vec3::new(
                if plane[0] >= 0.0 { max.x } else { min.x },
                if plane[1] >= 0.0 { max.y } else { min.y },
                if plane[2] >= 0.0 { max.z } else { min.z },
            );
            let negative = Vec3::new(
                if plane[0] >= 0.0 { min.x } else { max.x },
                if plane[1] >= 0.0 { min.y } else { max.y },
                if plane[2] >= 0.0 { min.z } else { max.z },
            );
            let near =
                plane[0] * positive.x + plane[1] * positive.y + plane[2] * positive.z + plane[3];
            if near < 0.0 {
                return FrustumClassification::Outside;
            }
            let far =
                plane[0] * negative.x + plane[1] * negative.y + plane[2] * negative.z + plane[3];
            if far < 0.0 {
                inside = false;
            }
        }
        if inside {
            FrustumClassification::Inside
        } else {
            FrustumClassification::Intersecting
        }
    }

    /// Classify any [`InstanceBounds`] value.
    pub fn classify(&self, bounds: InstanceBounds) -> FrustumClassification {
        bounds.classify(self)
    }
}

/// Extract clip-space planes; the same arithmetic as
/// [`crate::terrain_render::TerrainFrustum::from_view_proj`].
fn extract_planes(view_proj: Mat4) -> [[f32; 4]; FRUSTUM_PLANE_COUNT] {
    let columns = view_proj.to_cols_array_2d();
    let row = |index: usize| {
        [
            columns[0][index],
            columns[1][index],
            columns[2][index],
            columns[3][index],
        ]
    };
    let r0 = row(0);
    let r1 = row(1);
    let r2 = row(2);
    let r3 = row(3);
    let add = |left: [f32; 4], right: [f32; 4]| {
        [
            left[0] + right[0],
            left[1] + right[1],
            left[2] + right[2],
            left[3] + right[3],
        ]
    };
    let sub = |left: [f32; 4], right: [f32; 4]| {
        [
            left[0] - right[0],
            left[1] - right[1],
            left[2] - right[2],
            left[3] - right[3],
        ]
    };
    [
        add(r3, r0),
        sub(r3, r0),
        add(r3, r1),
        sub(r3, r1),
        r2,
        sub(r3, r2),
    ]
}

fn finite_or(value: f32, fallback: f32) -> f32 {
    if value.is_finite() {
        value
    } else {
        fallback
    }
}

fn ordered(left: f32, right: f32) -> (f32, f32) {
    if left <= right {
        (left, right)
    } else {
        (right, left)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const WIDTH: f32 = 1280.0;
    const HEIGHT: f32 = 720.0;

    fn camera_view_proj() -> Mat4 {
        use glam::camera::rh::{proj::directx, view::look_at_mat4};
        let view = look_at_mat4(Vec3::ZERO, Vec3::NEG_Z, Vec3::Y);
        let projection =
            directx::perspective(std::f32::consts::FRAC_PI_3, WIDTH / HEIGHT, 0.1, 1_000.0);
        projection * view
    }

    fn frustum() -> Frustum {
        Frustum::from_view_proj(camera_view_proj())
    }

    #[test]
    fn extraction_has_six_plane_normals() {
        let frustum = frustum();
        assert!(frustum.is_usable());
        assert_eq!(FRUSTUM_PLANE_COUNT, frustum.planes().len());
        for plane in frustum.planes() {
            let length = (plane[0] * plane[0] + plane[1] * plane[1] + plane[2] * plane[2]).sqrt();
            assert!(
                (length - 1.0).abs() < 1e-4,
                "plane normal must be unit length: {plane:?} -> {length}"
            );
            assert!(plane.iter().all(|value| value.is_finite()));
        }
    }

    #[test]
    fn sphere_classification_covers_inside_intersecting_and_outside() {
        let frustum = frustum();
        // 10 m in front of the camera, centre of the view.
        let inside = frustum.classify_sphere(Vec3::new(0.0, 0.0, -10.0), 1.0);
        assert_eq!(FrustumClassification::Inside, inside);
        // Just behind the near plane but overlapping it from the camera side.
        let intersecting = frustum.classify_sphere(Vec3::new(0.0, 0.0, 0.05), 0.5);
        assert_eq!(
            FrustumClassification::Intersecting,
            intersecting,
            "a sphere crossing the near plane must stay visible"
        );
        // Far behind the camera.
        assert_eq!(
            FrustumClassification::Outside,
            frustum.classify_sphere(Vec3::new(0.0, 0.0, 20.0), 1.0)
        );
        // Far to the side of a narrow view.
        assert_eq!(
            FrustumClassification::Outside,
            frustum.classify_sphere(Vec3::new(1_000.0, 0.0, -10.0), 1.0)
        );
        // Beyond the far plane.
        assert_eq!(
            FrustumClassification::Outside,
            frustum.classify_sphere(Vec3::new(0.0, 0.0, -2_000.0), 1.0)
        );
    }

    #[test]
    fn sphere_helpers_are_visible_only_outside_is_hidden() {
        assert!(FrustumClassification::Inside.is_visible());
        assert!(FrustumClassification::Intersecting.is_visible());
        assert!(!FrustumClassification::Outside.is_visible());
    }

    #[test]
    fn aabb_classification_matches_the_sphere_cases() {
        let frustum = frustum();
        // Small box around the view centre.
        assert_eq!(
            FrustumClassification::Inside,
            frustum.classify_aabb(Vec3::new(-1.0, -1.0, -11.0), Vec3::new(1.0, 1.0, -9.0))
        );
        // Box crossing the near plane.
        assert_eq!(
            FrustumClassification::Intersecting,
            frustum.classify_aabb(Vec3::new(-1.0, -1.0, -1.0), Vec3::new(1.0, 1.0, 1.0))
        );
        // Box fully behind the camera.
        assert_eq!(
            FrustumClassification::Outside,
            frustum.classify_aabb(Vec3::new(-1.0, -1.0, 5.0), Vec3::new(1.0, 1.0, 7.0))
        );
        // Box beyond the far plane.
        assert_eq!(
            FrustumClassification::Outside,
            frustum.classify_aabb(
                Vec3::new(-1.0, -1.0, -2_100.0),
                Vec3::new(1.0, 1.0, -2_000.0)
            )
        );
    }

    #[test]
    fn invalid_bounds_are_outside_and_never_panic() {
        let frustum = frustum();
        let nan = Vec3::new(f32::NAN, 0.0, 0.0);
        assert_eq!(
            FrustumClassification::Outside,
            frustum.classify_sphere(nan, 1.0)
        );
        assert_eq!(
            FrustumClassification::Outside,
            frustum.classify_sphere(Vec3::ZERO, f32::INFINITY)
        );
        assert_eq!(
            FrustumClassification::Outside,
            frustum.classify_sphere(Vec3::ZERO, -1.0)
        );
        assert_eq!(
            FrustumClassification::Outside,
            frustum.classify_aabb(nan, Vec3::ONE)
        );
        assert_eq!(
            FrustumClassification::Outside,
            frustum.classify_aabb(Vec3::new(1.0, 0.0, 0.0), Vec3::ZERO)
        );
    }

    #[test]
    fn non_finite_view_projection_culls_nothing() {
        let mut matrix = camera_view_proj();
        matrix.w_axis.x = f32::NAN;
        let frustum = Frustum::from_view_proj(matrix);
        assert!(!frustum.is_usable());
        assert_eq!(
            FrustumClassification::Intersecting,
            frustum.classify_sphere(Vec3::new(0.0, 0.0, -10.0), 1.0)
        );
        assert_eq!(
            FrustumClassification::Intersecting,
            frustum.classify_sphere(Vec3::new(1.0e9, 0.0, 1.0e9), 1.0)
        );
    }

    #[test]
    fn degenerate_view_projection_is_unusable_and_culls_nothing() {
        // All six rows are zero: no usable half-space, so the pass must stay
        // disabled instead of rejecting the world.
        let frustum = Frustum::from_view_proj(Mat4::ZERO);
        assert!(!frustum.is_usable());
        assert_eq!(
            FrustumClassification::Intersecting,
            frustum.classify_sphere(Vec3::new(100.0, -50.0, 42.0), 1.0)
        );
        assert_eq!(
            FrustumClassification::Intersecting,
            frustum.classify_aabb(Vec3::new(100.0, -50.0, 42.0), Vec3::new(101.0, -49.0, 43.0))
        );
    }

    #[test]
    fn identity_is_a_valid_orthographic_box() {
        // Mat4::IDENTITY is the unit clip box, not a broken camera: x/y span
        // `-1..=1` and the `0..1` depth range spans `0..=1`.
        let frustum = Frustum::from_view_proj(Mat4::IDENTITY);
        assert!(frustum.is_usable());
        assert_eq!(
            FrustumClassification::Inside,
            frustum.classify_sphere(Vec3::new(0.0, 0.0, 0.5), 0.2)
        );
        assert_eq!(
            FrustumClassification::Outside,
            frustum.classify_sphere(Vec3::new(100.0, 0.0, 0.5), 1.0)
        );
    }

    #[test]
    fn cull_instances_preserves_order_and_counts_lods() {
        let frustum = frustum();
        let instances = [
            (Vec3::new(0.0, 0.0, -10.0), InstancedLod::Near),
            (Vec3::new(0.0, 0.0, 30.0), InstancedLod::Near),
            (Vec3::new(0.0, 0.0, -20.0), InstancedLod::Mid),
            (Vec3::new(500.0, 0.0, -10.0), InstancedLod::Mid),
            (Vec3::new(0.0, 0.0, -30.0), InstancedLod::Near),
        ];
        let result = cull_instances(Some(&frustum), &instances, |(center, lod)| {
            InstanceCull::new(InstanceBounds::sphere(*center, 1.0), *lod)
        });
        assert_eq!(5, result.stats.input);
        assert_eq!(3, result.stats.visible);
        assert_eq!(2, result.stats.culled);
        assert_eq!(0, result.stats.invalid);
        assert_eq!([2, 1, 0], result.stats.lod_counts);
        let kept: Vec<Vec3> = result.instances.iter().map(|(center, _)| *center).collect();
        assert_eq!(
            vec![
                Vec3::new(0.0, 0.0, -10.0),
                Vec3::new(0.0, 0.0, -20.0),
                Vec3::new(0.0, 0.0, -30.0)
            ],
            kept,
            "visible instances must keep their relative input order"
        );
    }

    #[test]
    fn retention_keeps_rejected_instances_and_counts_them_visible() {
        let frustum = frustum();
        let behind = Vec3::new(0.0, 0.0, 20.0);
        let side = Vec3::new(1_000.0, 0.0, -10.0);
        let front = Vec3::new(0.0, 0.0, -10.0);
        let instances = [front, behind, side];
        let result = cull_instances_with_retention(
            Some(&frustum),
            &instances,
            |center| InstanceCull::new(InstanceBounds::sphere(*center, 1.0), InstancedLod::Near),
            |center| *center == behind,
        );
        assert_eq!(3, result.stats.input);
        assert_eq!(2, result.stats.visible);
        assert_eq!(1, result.stats.culled);
        assert_eq!(0, result.stats.invalid);
        assert_eq!(vec![front, behind], result.instances);
        assert_eq!([2, 0, 0], result.stats.lod_counts);
        // Only the retained instance is consulted; the visible one never is.
        let mut consulted = Vec::new();
        let _ = cull_instances_with_retention(
            Some(&frustum),
            &instances,
            |center| InstanceCull::new(InstanceBounds::sphere(*center, 1.0), InstancedLod::Near),
            |center| {
                consulted.push(*center);
                true
            },
        );
        assert_eq!(vec![behind, side], consulted);
    }

    #[test]
    fn cull_instances_handles_empty_and_none_frustum() {
        let empty: [(Vec3, InstancedLod); 0] = [];
        let result = cull_instances(None, &empty, |_| InstanceCull::sphere(Vec3::ZERO, 1.0));
        assert_eq!(CullingStats::default(), result.stats);
        assert!(result.instances.is_empty());

        let behind = [(Vec3::new(0.0, 0.0, 50.0), InstancedLod::Mid)];
        let result = cull_instances(None, &behind, |(center, lod)| {
            InstanceCull::new(InstanceBounds::sphere(*center, 1.0), *lod)
        });
        assert_eq!(1, result.stats.visible);
        assert_eq!(0, result.stats.culled);
        assert_eq!([0, 1, 0], result.stats.lod_counts);
    }

    #[test]
    fn cull_instances_rejects_nan_transforms_without_panicking() {
        let frustum = frustum();
        let nan = Vec3::new(f32::NAN, 0.0, -10.0);
        let instances = [
            (nan, InstancedLod::Near),
            (Vec3::new(0.0, 0.0, -10.0), InstancedLod::Near),
        ];
        let result = cull_instances(Some(&frustum), &instances, |(center, lod)| {
            InstanceCull::new(InstanceBounds::sphere(*center, 1.0), *lod)
        });
        assert_eq!(2, result.stats.input);
        assert_eq!(1, result.stats.visible);
        assert_eq!(1, result.stats.culled);
        assert_eq!(1, result.stats.invalid);
        assert_eq!(1, result.instances.len());
        // Repeatable.
        let repeated = cull_instances(Some(&frustum), &instances, |(center, lod)| {
            InstanceCull::new(InstanceBounds::sphere(*center, 1.0), *lod)
        });
        assert_eq!(result, repeated);
    }

    #[test]
    fn repeated_culls_are_byte_stable() {
        let frustum = frustum();
        let instances: Vec<(Vec3, InstancedLod)> = (0..64)
            .map(|index| {
                let x = ((index * 37) % 41) as f32 - 20.0;
                let z = -(((index * 53) % 37) as f32) - 2.0;
                let lod = match index % 3 {
                    0 => InstancedLod::Near,
                    1 => InstancedLod::Mid,
                    _ => InstancedLod::Far,
                };
                (Vec3::new(x, 0.0, z), lod)
            })
            .collect();
        let first = cull_instances(Some(&frustum), &instances, |(center, lod)| {
            InstanceCull::new(InstanceBounds::sphere(*center, 1.0), *lod)
        });
        for _ in 0..5 {
            let again = cull_instances(Some(&frustum), &instances, |(center, lod)| {
                InstanceCull::new(InstanceBounds::sphere(*center, 1.0), *lod)
            });
            assert_eq!(first, again);
        }
        assert_eq!(first.stats.input, first.stats.visible + first.stats.culled);
        assert_eq!(
            first.stats.visible,
            first.stats.lod_counts.iter().sum::<usize>()
        );
    }

    #[test]
    fn lod_thresholds_are_sanitized_and_boundaries_are_inclusive() {
        let thresholds = LodThresholds::new(10.0, 50.0, 100.0);
        assert_eq!(InstancedLod::Far, thresholds.select(9.999));
        assert_eq!(InstancedLod::Near, thresholds.select(10.0));
        assert_eq!(InstancedLod::Near, thresholds.select(50.0));
        assert_eq!(InstancedLod::Mid, thresholds.select(50.001));
        assert_eq!(InstancedLod::Mid, thresholds.select(100.0));
        assert_eq!(InstancedLod::Far, thresholds.select(100.001));
        assert_eq!(InstancedLod::Far, thresholds.select(f32::NAN));
        assert_eq!(InstancedLod::Far, thresholds.select(-1.0));

        let reversed = LodThresholds {
            min_distance: 100.0,
            mid_distance: 50.0,
            max_distance: 10.0,
        }
        .sanitized();
        assert_eq!(10.0, reversed.min_distance);
        assert_eq!(100.0, reversed.max_distance);
        assert!(reversed.min_distance <= reversed.mid_distance);
        assert!(reversed.mid_distance <= reversed.max_distance);

        let fallback = LodThresholds {
            min_distance: f32::NAN,
            mid_distance: f32::INFINITY,
            max_distance: f32::NEG_INFINITY,
        }
        .sanitized();
        assert_eq!(LodThresholds::default(), fallback);
    }

    #[test]
    fn screen_size_lod_uses_ordered_inclusive_thresholds() {
        assert_eq!(InstancedLod::Near, select_screen_size_lod(64.0, 64.0, 8.0));
        assert_eq!(InstancedLod::Mid, select_screen_size_lod(63.9, 64.0, 8.0));
        assert_eq!(InstancedLod::Mid, select_screen_size_lod(8.0, 64.0, 8.0));
        assert_eq!(InstancedLod::Far, select_screen_size_lod(7.9, 64.0, 8.0));
        assert_eq!(
            InstancedLod::Far,
            select_screen_size_lod(f32::NAN, 64.0, 8.0)
        );
        // Reversed thresholds are ordered, not rejected.
        assert_eq!(InstancedLod::Near, select_screen_size_lod(64.0, 8.0, 64.0));
    }

    #[test]
    fn projected_radius_shrinks_with_distance_and_rejects_behind_camera() {
        let view_proj = camera_view_proj();
        let near =
            projected_sphere_radius_pixels(Vec3::new(0.0, 0.0, -5.0), 1.0, view_proj, HEIGHT)
                .expect("in front");
        let far =
            projected_sphere_radius_pixels(Vec3::new(0.0, 0.0, -50.0), 1.0, view_proj, HEIGHT)
                .expect("in front");
        assert!(near > far, "{near} should be larger than {far}");
        assert!(near > 0.0);
        assert_eq!(
            None,
            projected_sphere_radius_pixels(Vec3::new(0.0, 0.0, 5.0), 1.0, view_proj, HEIGHT)
        );
        assert_eq!(
            None,
            projected_sphere_radius_pixels(Vec3::ZERO, f32::NAN, view_proj, HEIGHT)
        );
    }

    #[test]
    fn plane_extraction_matches_the_terrain_frustum() {
        let view_proj = camera_view_proj();
        let ours = Frustum::from_view_proj(view_proj);
        let terrain = crate::terrain_render::TerrainFrustum::from_view_proj(view_proj);
        // Same extraction: every terrain plane row, once normalised, matches.
        let from_terrain = Frustum::from_planes(*terrain.planes());
        for (left, right) in ours.planes().iter().zip(from_terrain.planes()) {
            for channel in 0..4 {
                assert!(
                    (left[channel] - right[channel]).abs() < 1e-5,
                    "{left:?} != {right:?}"
                );
            }
        }
    }
}
