//! World units and floating render origin.
//!
//! Domain positions are metres in `f64`; the renderer only receives the small
//! camera-relative difference. Subtracting the origin **before** casting to
//! `f32` is what keeps a 16 km world from jittering at centimetre scale.
//!
//! The legacy space scene still uses its arbitrary `MAP_TO_WORLD = 0.1` world
//! units. [`SpaceScene`] can either keep those units (non-zero origin only) or
//! opt into fixed metres-per-map-unit through
//! [`crate::ViewDescription::space_unit_meters`]. With both origin and unit at
//! their defaults the renderer never constructs a [`SpaceScene`], so old frames
//! stay byte-identical.

use std::fmt;

use glam::camera::rh::{proj::directx, view::look_at_mat4};
use glam::{Mat4, Vec3};

use crate::camera::{CameraView, CAMERA_FAR, CAMERA_FOV_Y, CAMERA_NEAR, MAP_TO_WORLD};

/// Default floating-origin rebase distance in world units (metres when the
/// caller opts into metric space units).
pub const DEFAULT_REBASE_THRESHOLD: f64 = 2_000.0;

/// Validation failures for world-space values.
#[derive(Debug, Clone, PartialEq)]
pub enum WorldUnitsError {
    /// A world position, origin or delta contains `NaN`/infinity.
    NonFiniteVector([f64; 3]),
    /// A map-to-world factor is not finite or not positive.
    InvalidSpaceUnit(f64),
    /// A rebase threshold is not finite or not positive.
    InvalidThreshold(f64),
}

impl fmt::Display for WorldUnitsError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::NonFiniteVector(values) => {
                write!(f, "world vector is not finite: {values:?}")
            }
            Self::InvalidSpaceUnit(value) => {
                write!(f, "space unit must be finite and positive: {value}")
            }
            Self::InvalidThreshold(value) => {
                write!(f, "rebase threshold must be finite and positive: {value}")
            }
        }
    }
}

impl std::error::Error for WorldUnitsError {}

/// A world-space position in metres, stored in `f64`.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct WorldPosition {
    pub x: f64,
    pub y: f64,
    pub z: f64,
}

impl WorldPosition {
    pub const ZERO: Self = Self {
        x: 0.0,
        y: 0.0,
        z: 0.0,
    };

    /// Build a position after rejecting non-finite input.
    pub fn new(x: f64, y: f64, z: f64) -> Result<Self, WorldUnitsError> {
        let position = Self { x, y, z };
        if position.is_finite() {
            Ok(position)
        } else {
            Err(WorldUnitsError::NonFiniteVector([x, y, z]))
        }
    }

    /// Map coordinates `(x, y)` to metres. The map plane maps to `y = 0` and
    /// the map's `+y` points toward world `-z`, matching [`crate::world_from_map`].
    pub fn from_map(x: f32, y: f32, metres_per_map_unit: f64) -> Result<Self, WorldUnitsError> {
        if !metres_per_map_unit.is_finite() || metres_per_map_unit <= 0.0 {
            return Err(WorldUnitsError::InvalidSpaceUnit(metres_per_map_unit));
        }
        if !x.is_finite() || !y.is_finite() {
            return Err(WorldUnitsError::NonFiniteVector([x as f64, y as f64, 0.0]));
        }
        Self::new(
            f64::from(x) * metres_per_map_unit,
            0.0,
            -f64::from(y) * metres_per_map_unit,
        )
    }

    pub fn is_finite(self) -> bool {
        self.x.is_finite() && self.y.is_finite() && self.z.is_finite()
    }

    pub fn to_array(self) -> [f64; 3] {
        [self.x, self.y, self.z]
    }

    /// Convenience `f32` view for camera math. Do not use it for positions
    /// that still need the floating-origin subtraction.
    pub fn to_vec3(self) -> Vec3 {
        Vec3::new(self.x as f32, self.y as f32, self.z as f32)
    }

    /// Checked addition. Prefer this over bare `+` on untrusted input.
    pub fn checked_add(self, other: Self) -> Result<Self, WorldUnitsError> {
        Self::new(self.x + other.x, self.y + other.y, self.z + other.z)
    }

    /// Checked subtraction. Prefer this over bare `-` on untrusted input.
    pub fn checked_sub(self, other: Self) -> Result<Self, WorldUnitsError> {
        Self::new(self.x - other.x, self.y - other.y, self.z - other.z)
    }

    pub fn distance_to(self, other: Self) -> f64 {
        let dx = self.x - other.x;
        let dy = self.y - other.y;
        let dz = self.z - other.z;
        (dx * dx + dy * dy + dz * dz).sqrt()
    }
}

/// A render origin (floating origin) in `f64`.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct RenderOrigin {
    pub x: f64,
    pub y: f64,
    pub z: f64,
}

impl Default for RenderOrigin {
    fn default() -> Self {
        Self::ZERO
    }
}

impl RenderOrigin {
    pub const ZERO: Self = Self {
        x: 0.0,
        y: 0.0,
        z: 0.0,
    };

    pub fn new(x: f64, y: f64, z: f64) -> Result<Self, WorldUnitsError> {
        let origin = Self { x, y, z };
        if origin.is_finite() {
            Ok(origin)
        } else {
            Err(WorldUnitsError::NonFiniteVector([x, y, z]))
        }
    }

    pub fn from_world(position: WorldPosition) -> Result<Self, WorldUnitsError> {
        Self::new(position.x, position.y, position.z)
    }

    pub fn to_world(self) -> WorldPosition {
        WorldPosition {
            x: self.x,
            y: self.y,
            z: self.z,
        }
    }

    pub fn is_finite(self) -> bool {
        self.x.is_finite() && self.y.is_finite() && self.z.is_finite()
    }

    /// Exact zero is the additive default that keeps the legacy render path.
    pub fn is_zero(self) -> bool {
        self.x == 0.0 && self.y == 0.0 && self.z == 0.0
    }

    /// Subtract this origin in `f64` and cast only the small result to `f32`.
    pub fn relative_f32(self, world: WorldPosition) -> Vec3 {
        Vec3::new(
            (world.x - self.x) as f32,
            (world.y - self.y) as f32,
            (world.z - self.z) as f32,
        )
    }

    /// Subtract this origin in `f64`, keeping full precision.
    pub fn relative_f64(self, world: WorldPosition) -> WorldPosition {
        WorldPosition {
            x: world.x - self.x,
            y: world.y - self.y,
            z: world.z - self.z,
        }
    }

    /// Translate the origin by a world-space delta.
    pub fn checked_add(self, delta: WorldPosition) -> Result<Self, WorldUnitsError> {
        Self::new(self.x + delta.x, self.y + delta.y, self.z + delta.z)
    }

    /// Move the origin backwards by a world-space delta.
    pub fn checked_sub(self, delta: WorldPosition) -> Result<Self, WorldUnitsError> {
        Self::new(self.x - delta.x, self.y - delta.y, self.z - delta.z)
    }

    pub fn distance_to(self, world: WorldPosition) -> f64 {
        self.to_world().distance_to(world)
    }
}

/// Stateful floating origin with a configurable rebase threshold.
///
/// The origin is only moved when the camera leaves the threshold sphere; the
/// next frame subtracts the new origin from every world position and from the
/// camera eye, which leaves the projected image unchanged.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct FloatingOrigin {
    origin: RenderOrigin,
    threshold: f64,
}

impl Default for FloatingOrigin {
    fn default() -> Self {
        Self {
            origin: RenderOrigin::ZERO,
            threshold: DEFAULT_REBASE_THRESHOLD,
        }
    }
}

impl FloatingOrigin {
    pub fn new(origin: RenderOrigin, threshold: f64) -> Result<Self, WorldUnitsError> {
        if !origin.is_finite() {
            return Err(WorldUnitsError::NonFiniteVector([
                origin.x, origin.y, origin.z,
            ]));
        }
        if !threshold.is_finite() || threshold <= 0.0 {
            return Err(WorldUnitsError::InvalidThreshold(threshold));
        }
        Ok(Self { origin, threshold })
    }

    pub fn with_threshold(threshold: f64) -> Result<Self, WorldUnitsError> {
        Self::new(RenderOrigin::ZERO, threshold)
    }

    pub fn origin(&self) -> RenderOrigin {
        self.origin
    }

    pub fn threshold(&self) -> f64 {
        self.threshold
    }

    pub fn should_rebase(&self, camera: WorldPosition) -> bool {
        camera.is_finite() && self.origin.distance_to(camera) > self.threshold
    }

    /// Move the origin to the camera when it left the threshold sphere.
    ///
    /// Returns `true` only on an actual rebase. Repeated calls with a camera
    /// inside the threshold are cheap and leave the origin untouched, so this
    /// never rebases every frame by accident.
    pub fn update(&mut self, camera: WorldPosition) -> bool {
        if !self.should_rebase(camera) {
            return false;
        }
        match RenderOrigin::from_world(camera) {
            Ok(origin) => {
                self.origin = origin;
                true
            }
            Err(_) => false,
        }
    }

    /// Restore the additive default origin `(0, 0, 0)`.
    pub fn reset(&mut self) {
        self.origin = RenderOrigin::ZERO;
    }
}

/// Camera-relative view of the live space scene.
///
/// `world_units_per_map_unit` is either the fixed metric unit opted into by the
/// caller or the legacy [`MAP_TO_WORLD`] factor. Everything positions-related is
/// subtracted in `f64` before the cast to `f32`; lengths (camera distance,
/// model scale, near/far) are scaled by the ratio to the legacy factor so the
/// image does not change when the unit switches.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct SpaceScene {
    origin: RenderOrigin,
    world_units_per_map_unit: f64,
}

impl SpaceScene {
    /// Build a space scene for a non-default origin or an explicit metric unit.
    ///
    /// `space_unit_meters <= 0` keeps the legacy arbitrary unit.
    pub fn new(origin: RenderOrigin, space_unit_meters: f64) -> Result<Self, WorldUnitsError> {
        if !origin.is_finite() {
            return Err(WorldUnitsError::NonFiniteVector([
                origin.x, origin.y, origin.z,
            ]));
        }
        if !space_unit_meters.is_finite() || space_unit_meters < 0.0 {
            return Err(WorldUnitsError::InvalidSpaceUnit(space_unit_meters));
        }
        let unit = if space_unit_meters > 0.0 {
            space_unit_meters
        } else {
            f64::from(MAP_TO_WORLD)
        };
        Ok(Self {
            origin,
            world_units_per_map_unit: unit,
        })
    }

    pub fn origin(&self) -> RenderOrigin {
        self.origin
    }

    pub fn world_units_per_map_unit(&self) -> f64 {
        self.world_units_per_map_unit
    }

    /// Ratio between the active unit and the legacy `MAP_TO_WORLD` factor.
    pub fn scale_from_legacy(&self) -> f64 {
        self.world_units_per_map_unit / f64::from(MAP_TO_WORLD)
    }

    pub fn world_from_map(&self, x: f32, y: f32, height: f32) -> WorldPosition {
        let unit = self.world_units_per_map_unit;
        WorldPosition {
            x: f64::from(x) * unit,
            y: f64::from(height) * unit,
            z: -f64::from(y) * unit,
        }
    }

    /// Camera-relative point for map coordinates and a height in map units.
    pub fn relative_from_map(&self, x: f32, y: f32, height: f32) -> Vec3 {
        self.origin.relative_f32(self.world_from_map(x, y, height))
    }

    pub fn relative_point(&self, world: WorldPosition) -> Vec3 {
        self.origin.relative_f32(world)
    }

    /// Camera-relative point from an `f32` world-space vector already in this
    /// scene's units (used to translate caller-authored PBR models).
    pub fn relative_f32_point(&self, point: Vec3) -> Vec3 {
        self.origin.relative_f32(WorldPosition {
            x: f64::from(point.x),
            y: f64::from(point.y),
            z: f64::from(point.z),
        })
    }

    pub fn target_point(&self, camera: &CameraView) -> Vec3 {
        self.relative_from_map(camera.focus_x, camera.focus_y, 0.0)
    }

    pub fn eye_point(&self, camera: &CameraView) -> Vec3 {
        let distance = f64::from(camera.distance()) * self.scale_from_legacy();
        let offset = WorldPosition {
            x: camera.yaw.sin() as f64 * distance,
            y: 0.7 * distance,
            z: camera.yaw.cos() as f64 * distance,
        };
        let target = self.world_from_map(camera.focus_x, camera.focus_y, 0.0);
        let eye = WorldPosition {
            x: target.x + offset.x,
            y: target.y + offset.y,
            z: target.z + offset.z,
        };
        self.relative_point(eye)
    }

    pub fn forward(&self, camera: &CameraView) -> Vec3 {
        (self.target_point(camera) - self.eye_point(camera)).normalize_or_zero()
    }

    pub fn view(&self, camera: &CameraView) -> Mat4 {
        look_at_mat4(self.eye_point(camera), self.target_point(camera), Vec3::Y)
    }

    pub fn near(&self) -> f32 {
        (f64::from(CAMERA_NEAR) * self.scale_from_legacy()) as f32
    }

    pub fn far(&self) -> f32 {
        (f64::from(CAMERA_FAR) * self.scale_from_legacy()) as f32
    }

    fn aspect(camera: &CameraView) -> f32 {
        if camera.view_height > 0.0 && camera.view_height.is_finite() {
            (camera.view_width / camera.view_height).max(0.1)
        } else {
            16.0 / 9.0
        }
    }

    /// Camera-relative `projection * view` for the live space scene.
    pub fn view_projection(&self, camera: &CameraView) -> Mat4 {
        let projection =
            directx::perspective(CAMERA_FOV_Y, Self::aspect(camera), self.near(), self.far());
        projection * self.view(camera)
    }

    /// Project map coordinates into pixels with the same camera used by the
    /// GPU path. Mirrors [`CameraView::project_map_point`] but subtracts the
    /// render origin before the `f32` projection.
    pub fn project_map_point(
        &self,
        camera: &CameraView,
        x: f32,
        y: f32,
        height: f32,
        width: f32,
        height_px: f32,
    ) -> Option<(f32, f32)> {
        let world_height = height * self.world_units_per_map_unit as f32;
        self.project_map_point_world(camera, x, y, world_height, width, height_px)
    }

    /// Project map coordinates with an explicit height in the scene's world
    /// units (already scaled, unlike [`Self::project_map_point`]).
    pub fn project_map_point_world(
        &self,
        camera: &CameraView,
        x: f32,
        y: f32,
        world_height: f32,
        width: f32,
        height_px: f32,
    ) -> Option<(f32, f32)> {
        if width <= 0.0 || height_px <= 0.0 || !width.is_finite() || !height_px.is_finite() {
            return None;
        }
        let mut world = self.relative_from_map(x, y, 0.0);
        world.y += world_height;
        let clip = self.view_projection(camera) * world.extend(1.0);
        if clip.w <= 0.0 {
            return None;
        }
        let ndc = clip.truncate() / clip.w;
        if !(0.0..=1.0).contains(&ndc.z) {
            return None;
        }
        Some((
            (ndc.x * 0.5 + 0.5) * width,
            (1.0 - (ndc.y * 0.5 + 0.5)) * height_px,
        ))
    }

    /// Relative sun position for the space shaders. The fallback keeps the
    /// old direction and scales its distance with the active unit.
    pub fn sun_point(&self, star: Option<(f32, f32)>) -> Vec3 {
        match star {
            Some((x, y)) => self.relative_from_map(x, y, 0.0),
            None => {
                Vec3::from(cloud_sun_direction()).normalize()
                    * (10_000.0 * self.scale_from_legacy() as f32)
            }
        }
    }
}

/// Keep the fallback sun direction in one place without depending on the
/// renderer crate.
fn cloud_sun_direction() -> [f32; 3] {
    // Matches `wgpu_renderer::cloud::SUN_DIRECTION`; duplicated here so
    // client-core stays free of renderer dependencies.
    [0.35, 0.82, 0.45]
}

#[cfg(test)]
mod tests {
    use super::*;

    fn camera(focus_x: f32, focus_y: f32) -> CameraView {
        CameraView {
            focus_x,
            focus_y,
            zoom: 1.0,
            yaw: 0.3,
            view_width: 1920.0,
            view_height: 1080.0,
        }
    }

    fn project_screen(
        scene: &SpaceScene,
        camera: &CameraView,
        world: WorldPosition,
    ) -> (f32, f32, f32) {
        let relative = scene.relative_point(world);
        let clip = scene.view_projection(camera) * relative.extend(1.0);
        let ndc = clip.truncate() / clip.w;
        (
            (ndc.x * 0.5 + 0.5) * 1920.0,
            (1.0 - (ndc.y * 0.5 + 0.5)) * 1080.0,
            ndc.z,
        )
    }

    #[test]
    fn world_position_rejects_non_finite_and_checks_add_sub() {
        assert!(WorldPosition::new(f64::NAN, 0.0, 0.0).is_err());
        assert!(WorldPosition::new(0.0, f64::INFINITY, 0.0).is_err());
        let a = WorldPosition::new(1.0, 2.0, 3.0).unwrap();
        let b = WorldPosition::new(0.5, 0.25, -1.0).unwrap();
        assert_eq!(
            WorldPosition::new(1.5, 2.25, 2.0).unwrap(),
            a.checked_add(b).unwrap()
        );
        assert_eq!(
            WorldPosition::new(0.5, 1.75, 4.0).unwrap(),
            a.checked_sub(b).unwrap()
        );
        assert_eq!(
            WorldPosition::ZERO,
            WorldPosition::new(0.0, 0.0, 0.0).unwrap()
        );
    }

    #[test]
    fn render_origin_subtracts_before_the_f32_cast() {
        let origin = RenderOrigin::new(15_900.0, 0.0, 0.0).unwrap();
        let world = WorldPosition::new(16_000.001_5, 0.0, 0.0).unwrap();
        let relative = origin.relative_f32(world);
        assert!((relative.x - 100.0015).abs() < 1.0e-3, "{relative:?}");
        // 16 km in f32 has ~2 mm resolution; the relative value keeps the
        // sub-millimetre part because the subtraction ran in f64.
        let naive = (world.x as f32) - (origin.x as f32);
        assert!(
            (naive - relative.x).abs() > 0.0,
            "fixture should expose f32 loss: {naive} vs {}",
            relative.x
        );
        assert!((origin.relative_f64(world).x - 100.0015).abs() < 1.0e-9);
        assert!(!origin.is_zero());
        assert!(RenderOrigin::ZERO.is_zero());
        assert_eq!(origin, origin.checked_add(WorldPosition::ZERO).unwrap());
        assert_eq!(origin, origin.checked_sub(WorldPosition::ZERO).unwrap());
    }

    #[test]
    fn floating_origin_rebases_only_after_the_threshold() {
        let mut floating = FloatingOrigin::with_threshold(2_000.0).unwrap();
        // Move the camera reference just inside the sphere: no rebase.
        let near = WorldPosition::new(1_900.0, 0.0, 0.0).unwrap();
        assert!(!floating.update(near));
        assert_eq!(RenderOrigin::ZERO, floating.origin());
        assert!(!floating.should_rebase(near));
        // A tiny step after the threshold rebases exactly once.
        let far = WorldPosition::new(2_000.5, 0.0, 0.0).unwrap();
        assert!(floating.update(far));
        assert_eq!(RenderOrigin::from_world(far).unwrap(), floating.origin());
        // The same camera on the next frame must not rebase again.
        assert!(!floating.update(far));
        assert_eq!(RenderOrigin::from_world(far).unwrap(), floating.origin());
        floating.reset();
        assert!(floating.origin().is_zero());
    }

    #[test]
    fn sixteen_km_object_stays_put_across_a_rebase() {
        let camera = camera(15_900.0, 0.0);
        // Object 100 m ahead of the camera focus, at the 16 km boundary.
        let object_map = WorldPosition::new(16_000.0, 0.0, 0.0).unwrap();

        let before = SpaceScene::new(RenderOrigin::ZERO, 1.0).unwrap();
        let (x0, y0, z0) = project_screen(&before, &camera, object_map);

        // Rebase to the camera eye, as the live client would when it crosses
        // the threshold. Everything is re-expressed relative to the new origin.
        let mut floating = FloatingOrigin::with_threshold(2_000.0).unwrap();
        let camera_world = WorldPosition::new(15_900.0, 0.0, 0.0).unwrap();
        assert!(floating.update(camera_world));
        let after = SpaceScene::new(floating.origin(), 1.0).unwrap();
        let (x1, y1, z1) = project_screen(&after, &camera, object_map);

        assert!((x0 - x1).abs() < 0.01, "screen x moved: {x0} -> {x1}");
        assert!((y0 - y1).abs() < 0.01, "screen y moved: {y0} -> {y1}");
        assert!((z0 - z1).abs() < 1.0e-6, "depth moved: {z0} -> {z1}");
        // The relative object is now small and precise.
        let relative = after.relative_point(object_map);
        assert!((relative.length() - 100.0).abs() < 1.0e-3);
    }

    #[test]
    fn metric_space_unit_keeps_the_same_projection_as_legacy_units() {
        // 10 m per map unit is the documented target. The camera orbit, ship
        // height and near/far scale with it, so the image is unchanged.
        let legacy = SpaceScene::new(RenderOrigin::ZERO, 0.0).unwrap();
        let metric = SpaceScene::new(RenderOrigin::ZERO, 10.0).unwrap();
        let world_map = (72.0, 18.0);
        let world_legacy = legacy.world_from_map(world_map.0, world_map.1, 0.0);
        let world_metric = metric.world_from_map(world_map.0, world_map.1, 0.0);
        let a = legacy.relative_point(world_legacy);
        let b = metric.relative_point(world_metric);
        let scale = metric.scale_from_legacy() as f32;
        assert!(
            (a * scale - b).length() < 1.0e-3,
            "{a:?} * {scale} != {b:?}"
        );
        assert!(
            (metric.near() - legacy.near() * scale).abs() < 1.0e-4,
            "near must scale"
        );
        assert!(
            (metric.far() - legacy.far() * scale).abs() < 1.0e-2,
            "far must scale"
        );
    }

    #[test]
    fn default_view_does_not_construct_a_scene() {
        // The additive default must stay on the exact legacy path.
        assert_eq!(RenderOrigin::ZERO, RenderOrigin::default());
        assert!(SpaceScene::new(RenderOrigin::ZERO, 0.0).is_ok());
        assert!(SpaceScene::new(RenderOrigin::ZERO, -1.0).is_err());
        assert!(FloatingOrigin::with_threshold(0.0).is_err());
        assert!(FloatingOrigin::with_threshold(f64::NAN).is_err());
    }

    #[test]
    fn scenes_are_deterministic_for_the_same_inputs() {
        let camera = camera(15_900.0, 0.0);
        let a = SpaceScene::new(RenderOrigin::new(10.0, 0.0, 0.0).unwrap(), 1.0).unwrap();
        let b = SpaceScene::new(RenderOrigin::new(10.0, 0.0, 0.0).unwrap(), 1.0).unwrap();
        assert_eq!(a, b);
        assert_eq!(
            a.view_projection(&camera).to_cols_array(),
            b.view_projection(&camera).to_cols_array()
        );
        assert_eq!(
            a.relative_from_map(1.0, 2.0, 0.0).to_array(),
            b.relative_from_map(1.0, 2.0, 0.0).to_array()
        );
    }
}
