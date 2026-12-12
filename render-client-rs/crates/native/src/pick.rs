//! Screen-ray construction and axis-aligned picking for the native client.
//!
//! The renderer owns the camera matrices; this module only needs the same
//! `view_proj`/eye pair the frame was drawn with. Inputs are in render space:
//! a cardinally placed camera stores `view_proj` for `world - eye`, while a
//! world-space `CameraView::view_projection()` passes `eye = Vec3::ZERO`.
//! Both cases produce a world/render-space ray.
//!
//! Tests cover the slab intersection, transformed bounds and screen
//! projection without a GPU.

use glam::{Mat4, Vec2, Vec3, Vec4};

/// A picking ray in render space.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Ray {
    pub origin: Vec3,
    /// Unit direction.
    pub direction: Vec3,
}

/// Conservative world/render-space box.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Aabb {
    pub min: Vec3,
    pub max: Vec3,
}

impl Aabb {
    /// Build a finite box. Returns `None` for non-finite or inverted bounds.
    pub fn from_bounds(min: [f32; 3], max: [f32; 3]) -> Option<Self> {
        let min = Vec3::from_array(min);
        let max = Vec3::from_array(max);
        if !min.is_finite() || !max.is_finite() || min.cmpgt(max).any() {
            return None;
        }
        Some(Self { min, max })
    }

    /// Transform all eight corners and rebuild a conservative axis-aligned box.
    pub fn transformed(self, model: Mat4) -> Self {
        let mut min = Vec3::splat(f32::INFINITY);
        let mut max = Vec3::splat(f32::NEG_INFINITY);
        for x in [self.min.x, self.max.x] {
            for y in [self.min.y, self.max.y] {
                for z in [self.min.z, self.max.z] {
                    let point = model.transform_point3(Vec3::new(x, y, z));
                    min = min.min(point);
                    max = max.max(point);
                }
            }
        }
        Self { min, max }
    }

    pub fn center(self) -> Vec3 {
        (self.min + self.max) * 0.5
    }

    /// Project the box to a screen-space rectangle `[x0, y0, x1, y1]`.
    ///
    /// Corners behind the camera are ignored; `None` means the whole box is
    /// behind the camera or the projection is not finite. The result is
    /// clamped to the viewport so a marker never escapes the window.
    pub fn screen_rect(
        self,
        view_proj: Mat4,
        eye: Vec3,
        width: f32,
        height: f32,
    ) -> Option<[f32; 4]> {
        if !(width > 0.0 && height > 0.0) || !width.is_finite() || !height.is_finite() {
            return None;
        }
        let mut min = Vec2::splat(f32::INFINITY);
        let mut max = Vec2::splat(f32::NEG_INFINITY);
        let mut visible = false;
        for x in [self.min.x, self.max.x] {
            for y in [self.min.y, self.max.y] {
                for z in [self.min.z, self.max.z] {
                    let clip = view_proj * (Vec3::new(x, y, z) - eye).extend(1.0);
                    if !clip.is_finite() || clip.w <= 1.0e-6 {
                        continue;
                    }
                    let ndc = clip.truncate() / clip.w;
                    if !ndc.is_finite() {
                        return None;
                    }
                    let screen =
                        Vec2::new((ndc.x * 0.5 + 0.5) * width, (0.5 - ndc.y * 0.5) * height);
                    min = min.min(screen);
                    max = max.max(screen);
                    visible = true;
                }
            }
        }
        if !visible {
            return None;
        }
        Some([
            min.x.clamp(0.0, width),
            min.y.clamp(0.0, height),
            max.x.clamp(0.0, width),
            max.y.clamp(0.0, height),
        ])
    }
}

/// Project one render-space point to screen pixels.
///
/// Returns `None` for a point behind the camera, a non-finite projection or an
/// invalid viewport. Unlike [`Aabb::screen_rect`] the result is not clamped:
/// gizmo axes may legitimately leave the viewport.
pub fn project_point(
    view_proj: Mat4,
    eye: Vec3,
    point: Vec3,
    width: f32,
    height: f32,
) -> Option<Vec2> {
    if !(width > 0.0 && height > 0.0) || !width.is_finite() || !height.is_finite() {
        return None;
    }
    let clip = view_proj * (point - eye).extend(1.0);
    if !clip.is_finite() || clip.w <= 1.0e-6 {
        return None;
    }
    let ndc = clip.truncate() / clip.w;
    if !ndc.is_finite() {
        return None;
    }
    Some(Vec2::new(
        (ndc.x * 0.5 + 0.5) * width,
        (0.5 - ndc.y * 0.5) * height,
    ))
}

/// Build a world/render-space ray through one pixel.
///
/// `view_proj` maps `world - eye` (camera-relative) or `world` when `eye` is
/// zero. NDC depth follows wgpu (`0..1`).
pub fn screen_ray(
    view_proj: Mat4,
    eye: Vec3,
    x: f32,
    y: f32,
    width: f32,
    height: f32,
) -> Option<Ray> {
    if !(width > 0.0 && height > 0.0)
        || !width.is_finite()
        || !height.is_finite()
        || !x.is_finite()
        || !y.is_finite()
    {
        return None;
    }
    let inverse = view_proj.inverse();
    if !inverse.is_finite() {
        return None;
    }
    let ndc = Vec2::new(x / width * 2.0 - 1.0, 1.0 - y / height * 2.0);
    let near = inverse * Vec4::new(ndc.x, ndc.y, 0.0, 1.0);
    let far = inverse * Vec4::new(ndc.x, ndc.y, 1.0, 1.0);
    if near.w.abs() <= 1.0e-6 || far.w.abs() <= 1.0e-6 {
        return None;
    }
    let near = near.truncate() / near.w;
    let far = far.truncate() / far.w;
    let direction = far - near;
    if !near.is_finite() || !direction.is_finite() || direction.length_squared() <= 1.0e-12 {
        return None;
    }
    Some(Ray {
        origin: eye + near,
        direction: direction.normalize(),
    })
}

/// Ray/box intersection with the slab method. Returns the entry distance.
pub fn ray_aabb(ray: &Ray, aabb: Aabb) -> Option<f32> {
    if !ray.origin.is_finite()
        || !ray.direction.is_finite()
        || ray.direction.length_squared() <= 1.0e-12
    {
        return None;
    }
    let mut t_min = 0.0f32;
    let mut t_max = f32::INFINITY;
    for axis in 0..3 {
        let origin = ray.origin[axis];
        let direction = ray.direction[axis];
        let min = aabb.min[axis];
        let max = aabb.max[axis];
        if direction.abs() <= 1.0e-9 {
            if origin < min || origin > max {
                return None;
            }
            continue;
        }
        let mut t1 = (min - origin) / direction;
        let mut t2 = (max - origin) / direction;
        if t1 > t2 {
            std::mem::swap(&mut t1, &mut t2);
        }
        t_min = t_min.max(t1);
        t_max = t_max.min(t2);
        if t_min > t_max {
            return None;
        }
    }
    (t_max >= 0.0).then_some(t_min.max(0.0))
}

/// Nearest hit from a candidate list. Ties keep the earlier candidate.
pub fn closest<T>(ray: &Ray, candidates: impl IntoIterator<Item = (T, Aabb)>) -> Option<(T, f32)> {
    let mut best: Option<(T, f32)> = None;
    for (id, aabb) in candidates {
        let Some(distance) = ray_aabb(ray, aabb) else {
            continue;
        };
        if best.as_ref().is_none_or(|(_, current)| distance < *current) {
            best = Some((id, distance));
        }
    }
    best
}

#[cfg(test)]
mod tests {
    use super::*;

    fn camera() -> (Mat4, Vec3) {
        use glam::camera::rh::{proj::directx, view::look_at_mat4};
        let eye = Vec3::new(0.0, 0.0, 5.0);
        // Camera-relative view: the eye is separate, like `CameraFrame`.
        let view = look_at_mat4(Vec3::ZERO, -Vec3::Z, Vec3::Y);
        let projection = directx::perspective(60.0f32.to_radians(), 1.0, 0.1, 100.0);
        (projection * view, eye)
    }

    #[test]
    fn centre_ray_points_at_the_camera_target() {
        let (view_proj, eye) = camera();
        let ray = screen_ray(view_proj, eye, 400.0, 300.0, 800.0, 600.0).expect("ray");
        assert!(
            (ray.origin - eye).length() > 0.0 && (ray.origin - eye).length() < 1.0,
            "ray starts on the near plane: {:?}",
            ray.origin
        );
        assert!(
            (ray.origin - eye).normalize().dot(ray.direction) > 0.99,
            "origin and direction must agree"
        );
        assert!(ray.direction.z < -0.99, "{:?}", ray.direction);
        assert!(ray.direction.x.abs() < 1.0e-4);
        assert!(ray.direction.y.abs() < 1.0e-4);
    }

    #[test]
    fn box_hit_and_miss() {
        let box3 = Aabb::from_bounds([-1.0; 3], [1.0; 3]).expect("box");
        let hit = Ray {
            origin: Vec3::new(0.0, 0.0, 5.0),
            direction: Vec3::new(0.0, 0.0, -1.0),
        };
        let distance = ray_aabb(&hit, box3).expect("hit");
        assert!((distance - 4.0).abs() < 1.0e-5);
        let miss = Ray {
            origin: Vec3::new(5.0, 5.0, 5.0),
            direction: Vec3::new(0.0, 0.0, -1.0),
        };
        assert!(ray_aabb(&miss, box3).is_none());
        let inside = Ray {
            origin: Vec3::ZERO,
            direction: Vec3::new(0.0, 0.0, 1.0),
        };
        assert_eq!(Some(0.0), ray_aabb(&inside, box3));
    }

    #[test]
    fn transformed_bounds_follow_translation_and_rotation() {
        let model = Mat4::from_translation(Vec3::new(10.0, 0.0, 0.0));
        let moved = Aabb::from_bounds([-1.0; 3], [1.0; 3])
            .expect("box")
            .transformed(model);
        assert!((moved.center().x - 10.0).abs() < 1.0e-5);
        let ray = Ray {
            origin: Vec3::new(10.0, 0.0, 5.0),
            direction: Vec3::new(0.0, 0.0, -1.0),
        };
        assert!(ray_aabb(&ray, moved).is_some());

        let rotated = Aabb::from_bounds([-2.0, -0.5, -0.5], [2.0, 0.5, 0.5])
            .expect("box")
            .transformed(Mat4::from_rotation_z(std::f32::consts::FRAC_PI_2));
        assert!((rotated.max.y - 2.0).abs() < 1.0e-5);
        assert!((rotated.max.x - 0.5).abs() < 1.0e-5);
    }

    #[test]
    fn closest_keeps_the_nearest_candidate() {
        let ray = Ray {
            origin: Vec3::new(0.0, 0.0, 5.0),
            direction: Vec3::new(0.0, 0.0, -1.0),
        };
        let near = Aabb::from_bounds([-1.0, -1.0, 0.0], [1.0, 1.0, 1.0]).expect("box");
        let far = Aabb::from_bounds([-1.0, -1.0, -3.0], [1.0, 1.0, -2.0]).expect("box");
        let hit = closest(&ray, [("far", far), ("near", near)]).expect("hit");
        assert_eq!("near", hit.0);
    }

    #[test]
    fn project_point_maps_ndc_to_pixels() {
        let (view_proj, eye) = camera();
        let centre = project_point(view_proj, eye, Vec3::ZERO, 800.0, 600.0).expect("centre");
        assert!((centre.x - 400.0).abs() < 1.0e-3);
        assert!((centre.y - 300.0).abs() < 1.0e-3);
        let above = project_point(view_proj, eye, Vec3::Y, 800.0, 600.0).expect("above");
        assert!(above.y < centre.y);
        assert!(project_point(view_proj, eye, Vec3::ZERO, 0.0, 600.0).is_none());

        use glam::camera::rh::{proj::directx, view::look_at_mat4};
        let eye = Vec3::new(0.0, 0.0, 5.0);
        let away = look_at_mat4(eye, eye + Vec3::Z, Vec3::Y);
        let behind_view = directx::perspective(60.0f32.to_radians(), 1.0, 0.1, 100.0) * away;
        assert!(project_point(behind_view, eye, Vec3::ZERO, 800.0, 600.0).is_none());
    }

    #[test]
    fn screen_rect_projects_and_clamps_to_the_viewport() {
        let (view_proj, eye) = camera();
        let rect = Aabb::from_bounds([-0.5; 3], [0.5; 3])
            .expect("box")
            .screen_rect(view_proj, eye, 800.0, 600.0)
            .expect("rect");
        assert!(rect[0] >= 0.0 && rect[1] >= 0.0);
        assert!(rect[2] <= 800.0 && rect[3] <= 600.0);
        assert!(rect[0] < rect[2] && rect[1] < rect[3]);
        assert!(rect[0] < 400.0 && rect[2] > 400.0);

        let behind = Aabb::from_bounds([-1.0; 3], [1.0; 3])
            .expect("box")
            .screen_rect(
                {
                    use glam::camera::rh::{proj::directx, view::look_at_mat4};
                    let eye = Vec3::new(0.0, 0.0, 5.0);
                    let away = look_at_mat4(eye, eye + Vec3::Z, Vec3::Y);
                    directx::perspective(60.0f32.to_radians(), 1.0, 0.1, 100.0) * away
                },
                Vec3::new(0.0, 0.0, 5.0),
                800.0,
                600.0,
            );
        assert!(behind.is_none());
        assert!(screen_ray(view_proj, eye, 0.0, 0.0, 0.0, 600.0).is_none());
    }
}
