//! Generic scene entities: cars, track pieces and props.
//!
//! The space path draws ships, planets and stations from grid coordinates. This
//! module is the additive non-space channel: a snapshot may carry a flat list
//! of entities in **world metres** plus an optional camera. Nothing here knows
//! about wgpu; the native frame builder converts [`PreparedEntity`] into PBR
//! draws.
//!
//! ## Units and precision
//!
//! Entity positions are `f64` world metres. [`prepare_entities`] subtracts the
//! floating render origin in `f64` and only then casts the small relative value
//! to `f32`, so a 16 km scene keeps sub-millimetre relative precision. The
//! camera-relative translation is produced with the same [`CameraFrame`] the
//! renderer uses, which is why PBR and the scene never disagree about the eye.

use glam::{EulerRot, Mat4, Quat, Vec3};

use crate::camera::CameraFrame;
use crate::world::{RenderOrigin, WorldPosition};

/// Primitive used to draw a generic entity.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub enum EntityMesh {
    /// Unit cube; the model matrix supplies size.
    #[default]
    Box,
    /// Unit sphere; the model matrix supplies size.
    Sphere,
    /// Capsule-like prop. The CPU mesh is currently a vertically stretched
    /// sphere; see [`PreparedEntity::mesh`] and the renderer limit notes.
    Capsule,
}

/// One entity in visual state, before camera-relative conversion.
#[derive(Debug, Clone, PartialEq)]
pub struct VisualEntity {
    pub id: String,
    pub mesh: EntityMesh,
    /// Absolute world position in metres (`y` up).
    pub position: WorldPosition,
    /// Euler radians in `Y`, `X`, `Z` order (yaw, pitch, roll).
    pub rotation: [f64; 3],
    pub scale: [f64; 3],
    /// sRGB base colour in `0..1`.
    pub base_color: [f32; 4],
    pub metallic: f32,
    pub roughness: f32,
    /// Linear RGB emissive radiance; `[0, 0, 0]` for non-emissive props.
    pub emissive: [f32; 3],
    pub layer: Option<String>,
}

/// Entity ready for the renderer: model matrix is camera-relative (eye at the
/// origin) and matches [`CameraFrame::camera_relative_view_proj`].
#[derive(Debug, Clone, PartialEq)]
pub struct PreparedEntity {
    pub id: String,
    pub mesh: EntityMesh,
    /// Camera-relative model matrix.
    pub model: Mat4,
    pub base_color: [f32; 4],
    pub metallic: f32,
    pub roughness: f32,
    pub emissive: [f32; 3],
    pub layer: Option<String>,
}

/// Convert entities to camera-relative models in deterministic `id` order.
///
/// Invalid (non-finite) entities are dropped instead of poisoning a matrix.
/// The sort is stable, so duplicate ids keep their input order and frames stay
/// reproducible across runs.
pub fn prepare_entities(
    entities: &[VisualEntity],
    origin: RenderOrigin,
    frame: &CameraFrame,
) -> Vec<PreparedEntity> {
    let mut prepared: Vec<PreparedEntity> = entities
        .iter()
        .filter_map(|entity| {
            if !entity.position.is_finite()
                || !entity.rotation.iter().all(|value| value.is_finite())
                || !entity.scale.iter().all(|value| value.is_finite())
            {
                return None;
            }
            let relative_translation = origin.relative_f32(entity.position);
            let rotation = Quat::from_euler(
                EulerRot::YXZ,
                entity.rotation[1] as f32,
                entity.rotation[0] as f32,
                entity.rotation[2] as f32,
            );
            let scale = Vec3::new(
                entity.scale[0] as f32,
                entity.scale[1] as f32,
                entity.scale[2] as f32,
            );
            let world_model =
                Mat4::from_scale_rotation_translation(scale, rotation, relative_translation);
            Some(PreparedEntity {
                id: entity.id.clone(),
                mesh: entity.mesh,
                model: frame.render_model(world_model),
                base_color: entity.base_color,
                metallic: entity.metallic,
                roughness: entity.roughness,
                emissive: entity.emissive,
                layer: entity.layer.clone(),
            })
        })
        .collect();
    prepared.sort_by(|left, right| left.id.cmp(&right.id));
    prepared
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::camera::{CAMERA_FAR, CAMERA_FOV_Y, CAMERA_NEAR};
    use glam::Vec3;

    fn entity(id: &str, position: WorldPosition) -> VisualEntity {
        VisualEntity {
            id: id.to_string(),
            mesh: EntityMesh::Box,
            position,
            rotation: [0.0, 0.0, 0.0],
            scale: [1.0, 1.0, 1.0],
            base_color: [1.0, 1.0, 1.0, 1.0],
            metallic: 0.0,
            roughness: 0.5,
            emissive: [0.0; 3],
            layer: None,
        }
    }

    fn frame(eye: Vec3, target: Vec3) -> CameraFrame {
        CameraFrame::from_look_at(
            eye,
            target,
            CAMERA_FOV_Y,
            CAMERA_NEAR,
            CAMERA_FAR,
            800.0,
            600.0,
        )
        .expect("valid frame")
    }

    #[test]
    fn entities_are_ordered_by_id_not_input_order() {
        let origin = RenderOrigin::ZERO;
        let camera = frame(Vec3::new(0.0, 5.0, 10.0), Vec3::ZERO);
        let input = [
            entity("z", WorldPosition::new(0.0, 0.0, 0.0).unwrap()),
            entity("a", WorldPosition::new(2.0, 0.0, 0.0).unwrap()),
            entity("m", WorldPosition::new(1.0, 0.0, 0.0).unwrap()),
        ];

        let prepared = prepare_entities(&input, origin, &camera);

        assert_eq!(
            vec!["a", "m", "z"],
            prepared
                .iter()
                .map(|item| item.id.as_str())
                .collect::<Vec<_>>()
        );
    }

    #[test]
    fn model_conversion_matches_the_camera_and_scale_rotation() {
        let origin = RenderOrigin::ZERO;
        let camera = frame(Vec3::new(0.0, 5.0, 10.0), Vec3::ZERO);
        let mut car = entity("car", WorldPosition::new(2.0, 0.5, -3.0).unwrap());
        car.rotation = [0.0, std::f64::consts::FRAC_PI_2, 0.0];
        car.scale = [2.0, 1.0, 4.0];

        let prepared = prepare_entities(&[car], origin, &camera);
        let draw = &prepared[0];
        let world_relative = Vec3::new(2.0, 0.5, -3.0);
        let expected_translation = world_relative - camera.eye;
        assert!(
            (draw.model.w_axis.truncate() - expected_translation).length() < 1e-5,
            "{:?} != {expected_translation:?}",
            draw.model.w_axis
        );

        // A point one unit along the local +X axis is scaled by 2 and rotated
        // 90° about Y, so it points along world -Z.
        let local_x = draw.model.transform_point3(Vec3::X);
        let expected_x = expected_translation + Vec3::new(0.0, 0.0, -2.0);
        assert!(
            (local_x - expected_x).length() < 1e-5,
            "{local_x:?} != {expected_x:?}"
        );
    }

    #[test]
    fn sixteen_km_scene_stays_precise_after_the_origin_is_subtracted() {
        // Camera and cars at the 16 km boundary; the floating origin sits on
        // the camera, exactly like the live client after a rebase.
        let origin = RenderOrigin::new(16_000.0, 0.0, 0.0).unwrap();
        let camera = frame(Vec3::ZERO, Vec3::new(0.0, 0.0, -10.0));
        let mut car = entity("car", WorldPosition::new(16_000.001_5, 0.0, -5.0).unwrap());
        car.rotation = [0.0, 0.0, 0.0];

        let prepared = prepare_entities(&[car], origin, &camera);
        let translation = prepared[0].model.w_axis.truncate();

        assert!(
            (translation - Vec3::new(0.001_5, 0.0, -5.0)).length() < 1e-4,
            "relative translation lost precision at 16 km: {translation:?}"
        );
        assert!(translation.length() < 100.0, "{translation:?}");
    }

    #[test]
    fn non_finite_entities_are_dropped_without_poisoning_the_frame() {
        let origin = RenderOrigin::ZERO;
        let camera = frame(Vec3::new(0.0, 5.0, 10.0), Vec3::ZERO);
        let mut bad = entity("bad", WorldPosition::new(0.0, 0.0, 0.0).unwrap());
        bad.scale = [f64::NAN, 1.0, 1.0];
        let good = entity("good", WorldPosition::new(0.0, 0.0, 0.0).unwrap());

        let prepared = prepare_entities(&[bad, good], origin, &camera);

        assert_eq!(1, prepared.len());
        assert_eq!("good", prepared[0].id);
        assert!(prepared[0].model.is_finite());
    }
}
