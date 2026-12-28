//! Кадр из состояния клиента: снапшот → `PreparedFrame`.
//!
//! Между `SnapshotState` и рендерером стоит один чистый шаг: собрать
//! визуальные корабли, поставить камеру на игрока и отсечь невидимое.
//! Шаг не знает ни про wgpu, ни про окно, поэтому проверяется на fixture
//! без устройства.
//!
//! ## Почему камера следует за игроком здесь, а не в рендерере
//!
//! Рендерер получает готовый `ViewDescription`; решение «на кого смотреть»
//! — свойство клиента, а не графического API. Так же оно окажется в одном
//! месте, когда появятся свободная камера и зум.

use std::collections::BTreeMap;

use glam::{EulerRot, Mat4, Quat, Vec3};
use oncraft_client_core::{
    chase_camera_frame, evaluate_particle_emitters, orbit_camera_frame, prepare_entities,
    prepare_frame, BodyKind, CameraFrame, CameraView, ChaseCameraSpec, EntityMesh,
    EvaluatedParticle, EvaluatedParticleFrame, FrameInput, ParticleBlend as EvaluatedParticleBlend,
    ParticleLod, ParticlePresetLibrary, PreparedEntity, PreparedFrame, ProjectionKind,
    RenderOrigin, SnapshotState, ViewDescription, VisualBody, VisualEntity, VisualShip,
    WorldPosition, CAMERA_FAR, CAMERA_FOV_Y, CAMERA_NEAR, DEFAULT_ORTHO_HALF_HEIGHT,
};
use oncraft_protocol::{
    RenderBodyKind, RenderCamera, RenderCameraMode, RenderCameraProjection, RenderEntity,
    RenderMeshKind, RenderModelInstance, RenderParticleEmitter, RenderSkinnedEntity,
    RenderSkinnedMeshKind, RenderSnapshot, RenderVector3,
};
use oncraft_wgpu_renderer::{
    bar_mesh, capsule_mesh, srgb_to_linear_channel, DirectionalLight, Material, ModelInstanceDraw,
    ModelInstanceFrame, Particle as RendererParticle, ParticleBlend as RendererParticleBlend,
    ParticleEmitter as RendererParticleEmitter, ParticleFrame as RendererParticleFrame,
    ParticleTexture, PbrDraw, PbrFrame, PbrMesh, SkinnedDraw, SkinnedFrame, SkinnedMesh,
    SkinnedMeshHandle, BAR_MESH_JOINTS, CAPSULE_MESH_JOINTS, MAX_SKIN_JOINTS,
    PARTICLE_SOFT_DISC_SIZE,
};

use crate::model_animation::AnimationPlayback;
use crate::model_scene::{LoadedBoneAttachment, LoadedModelScene, LoadedNamedModel};

/// Визуальные корабли из авторитетного состояния.
pub fn visual_ships(state: &SnapshotState) -> Vec<VisualShip> {
    state
        .snapshot
        .ships
        .iter()
        .map(|ship| VisualShip {
            id: ship.id.clone(),
            position_x: ship.position.x,
            position_y: ship.position.y,
            heading: ship.heading,
            speed: ship.speed,
            player: ship.player,
            model_id: ship.model_id.clone(),
        })
        .collect()
}

/// Тела, станции и jump points из авторитетного состояния.
pub fn visual_bodies(state: &SnapshotState) -> Vec<VisualBody> {
    let bodies = state.snapshot.bodies.iter().map(|body| VisualBody {
        id: body.id.clone(),
        position_x: body.position.x,
        position_y: body.position.y,
        radius: body.radius,
        kind: match body.kind {
            RenderBodyKind::Planet => BodyKind::Planet,
            RenderBodyKind::Moon => BodyKind::Moon,
            RenderBodyKind::Station => BodyKind::Station,
        },
        model_id: body.model_id.clone(),
        orbit_radius: body.orbit_radius,
        orbit_parent_id: body.orbit_parent_id.clone(),
        orbit_center: body
            .orbit_center
            .as_ref()
            .map(|center| (center.x, center.y)),
    });
    // Звезда системы: эмиссивная сфера в центре карты.
    let star = state.snapshot.star.iter().map(|star| VisualBody {
        id: "star".to_string(),
        position_x: star.position.x,
        position_y: star.position.y,
        radius: star.radius,
        kind: BodyKind::Star,
        model_id: star.star_class.clone(),
        orbit_radius: None,
        orbit_parent_id: None,
        orbit_center: None,
    });
    let jumps = state.snapshot.jump_points.iter().map(|jump| VisualBody {
        id: jump.id.clone(),
        position_x: jump.position.x,
        position_y: jump.position.y,
        radius: jump.radius,
        kind: BodyKind::JumpPoint,
        model_id: "jump-point".to_string(),
        orbit_radius: None,
        orbit_parent_id: None,
        orbit_center: None,
    });
    bodies.chain(star).chain(jumps).collect()
}

/// Generic entities in deterministic `id` order.
///
/// The protocol channel is optional; absent means an empty vec. Positions stay
/// in `f64` world metres until the floating origin is subtracted.
pub fn visual_entities(state: &SnapshotState) -> Vec<VisualEntity> {
    let mut entities: Vec<VisualEntity> = state
        .snapshot
        .entities
        .iter()
        .map(|entity| VisualEntity {
            id: entity.id.clone(),
            mesh: entity_mesh(entity.mesh),
            position: WorldPosition {
                x: entity.position.x,
                y: entity.position.y,
                z: entity.position.z,
            },
            rotation: [entity.rotation.x, entity.rotation.y, entity.rotation.z],
            scale: [entity.scale.x, entity.scale.y, entity.scale.z],
            base_color: [
                entity.base_color.r,
                entity.base_color.g,
                entity.base_color.b,
                entity.base_color.a,
            ],
            metallic: entity.metallic,
            roughness: entity.roughness,
            emissive: entity
                .emissive
                .map_or([0.0; 3], |color| [color.r, color.g, color.b]),
            layer: entity.layer.clone(),
        })
        .collect();
    entities.sort_by(|left, right| left.id.cmp(&right.id));
    entities
}

fn entity_mesh(mesh: RenderMeshKind) -> EntityMesh {
    match mesh {
        RenderMeshKind::Box => EntityMesh::Box,
        RenderMeshKind::Sphere => EntityMesh::Sphere,
        RenderMeshKind::Capsule => EntityMesh::Capsule,
    }
}

fn entity_world_position(entity: &RenderEntity) -> WorldPosition {
    WorldPosition {
        x: entity.position.x,
        y: entity.position.y,
        z: entity.position.z,
    }
}

/// Deterministic chase spec for a camera + target pair.
///
/// The target's yaw is the base; `yawOffset` and `pitchOffset` are additive.
/// Immediate follow (no smoothing) keeps the frame a pure function of input.
///
/// Entity yaw points the model's local +Z forward, while [`ChaseCameraSpec`] places
/// the eye along the yaw direction. Add half a turn so the camera sits *behind* the
/// target instead of on its nose; otherwise W drives toward the viewer and A/D look
/// mirrored.
fn chase_spec(camera: &RenderCamera, target: &RenderEntity) -> ChaseCameraSpec {
    ChaseCameraSpec::new(target.rotation.y + std::f64::consts::PI).with_optional(
        camera.distance,
        camera.height,
        camera.yaw_offset,
        camera.pitch_offset,
        camera.fov,
    )
}

/// Resolve the protocol projection fields into a client-core projection.
///
/// Perspective ignores `orthoHalfHeight`. Orthographic uses a positive finite
/// half-height or falls back to [`DEFAULT_ORTHO_HALF_HEIGHT`], matching the
/// deterministic fallback used for invalid optional lens fields.
fn projection_from_camera(camera: &RenderCamera) -> (ProjectionKind, Option<f32>) {
    match camera.projection {
        RenderCameraProjection::Perspective => (ProjectionKind::Perspective, None),
        RenderCameraProjection::Orthographic => {
            let half_height = camera
                .ortho_half_height
                .filter(|value| value.is_finite() && *value > 0.0)
                .unwrap_or(DEFAULT_ORTHO_HALF_HEIGHT);
            (ProjectionKind::Orthographic, Some(half_height))
        }
    }
}

/// Camera-relative chase frame for the snapshot, if it asks for one.
///
/// Returns `None` for ORBIT, for a missing target id, or for an unknown target
/// entity. The caller then keeps the existing space camera path unchanged.
pub fn chase_frame_for(
    state: &SnapshotState,
    view_width: f32,
    view_height: f32,
    origin: RenderOrigin,
) -> Option<CameraFrame> {
    let camera = state.snapshot.camera.as_ref()?;
    if camera.mode != RenderCameraMode::Chase {
        return None;
    }
    let target_id = camera.target_id.as_deref()?;
    let target = state
        .snapshot
        .entities
        .iter()
        .find(|entity| entity.id == target_id)?;
    let mut spec = chase_spec(camera, target);
    spec.view_width = view_width;
    spec.view_height = view_height;
    let (projection, ortho_half_height) = projection_from_camera(camera);
    spec = spec.with_projection(projection, ortho_half_height);
    chase_camera_frame(origin, entity_world_position(target), &spec).ok()
}

/// World-space camera eye of the chase camera, for floating-origin rebasing.
///
/// `None` when the snapshot does not request a resolvable CHASE camera.
pub fn chase_eye_world(state: &SnapshotState) -> Option<WorldPosition> {
    let camera = state.snapshot.camera.as_ref()?;
    if camera.mode != RenderCameraMode::Chase {
        return None;
    }
    let target_id = camera.target_id.as_deref()?;
    let target = state
        .snapshot
        .entities
        .iter()
        .find(|entity| entity.id == target_id)?;
    Some(chase_spec(camera, target).eye_world(entity_world_position(target)))
}

/// World-space eye of a FIRST_PERSON camera.
///
/// The eye comes from `eyePosition` when present, otherwise from
/// `targetId + eyeHeight`. `None` for other modes or a missing target.
pub fn first_person_eye_world(state: &SnapshotState) -> Option<WorldPosition> {
    let camera = state.snapshot.camera.as_ref()?;
    if camera.mode != RenderCameraMode::FirstPerson {
        return None;
    }
    if let Some(eye) = camera.eye_position {
        return Some(WorldPosition {
            x: eye.x,
            y: eye.y,
            z: eye.z,
        });
    }
    let target_id = camera.target_id.as_deref()?;
    let target = state
        .snapshot
        .entities
        .iter()
        .find(|entity| entity.id == target_id)?;
    let eye_height = camera
        .eye_height
        .filter(|value| value.is_finite())
        .unwrap_or(1.62);
    Some(WorldPosition {
        x: target.position.x,
        y: target.position.y + eye_height,
        z: target.position.z,
    })
}

/// Camera-relative FIRST_PERSON frame for the snapshot, if it asks for one.
///
/// Yaw 0 looks along +Z; positive pitch looks up. The frame is a pure function
/// of the snapshot and render origin, so it is deterministic across runs.
pub fn first_person_frame_for(
    state: &SnapshotState,
    view_width: f32,
    view_height: f32,
    origin: RenderOrigin,
) -> Option<CameraFrame> {
    let camera = state.snapshot.camera.as_ref()?;
    if camera.mode != RenderCameraMode::FirstPerson {
        return None;
    }
    let eye_world = first_person_eye_world(state)?;
    let eye = origin.relative_f32(eye_world);
    let yaw = f64::from(camera.yaw.unwrap_or(0.0));
    let pitch = f64::from(camera.pitch.unwrap_or(0.0));
    let cos_pitch = pitch.cos();
    let forward = Vec3::new(
        (yaw.sin() * cos_pitch) as f32,
        pitch.sin() as f32,
        (yaw.cos() * cos_pitch) as f32,
    );
    let fov = camera
        .fov
        .filter(|value| value.is_finite() && *value > 0.0)
        .unwrap_or(CAMERA_FOV_Y);
    let (projection, ortho_half_height) = projection_from_camera(camera);
    CameraFrame::from_look_at_with_projection(
        eye,
        eye + forward,
        projection,
        ortho_half_height,
        fov,
        CAMERA_NEAR,
        CAMERA_FAR,
        view_width,
        view_height,
    )
    .ok()
    .map(|frame| frame.with_render_origin(origin))
}

/// Frame for the snapshot's CHASE or FIRST_PERSON camera; ORBIT falls back.
pub fn scene_camera_frame_for(
    state: &SnapshotState,
    view_width: f32,
    view_height: f32,
    origin: RenderOrigin,
) -> Option<CameraFrame> {
    match state.snapshot.camera.as_ref()?.mode {
        RenderCameraMode::Chase => chase_frame_for(state, view_width, view_height, origin),
        RenderCameraMode::FirstPerson => {
            first_person_frame_for(state, view_width, view_height, origin)
        }
        RenderCameraMode::Orbit => None,
    }
}

/// World-space eye for the snapshot's CHASE or FIRST_PERSON camera.
pub fn scene_camera_eye_world(state: &SnapshotState) -> Option<WorldPosition> {
    match state.snapshot.camera.as_ref()?.mode {
        RenderCameraMode::Chase => chase_eye_world(state),
        RenderCameraMode::FirstPerson => first_person_eye_world(state),
        RenderCameraMode::Orbit => None,
    }
}

/// Camera-relative first-person viewmodel: a simple gun box and a centre dot.
///
/// The draws use the existing PBR path with camera-relative model matrices, so
/// no protocol or renderer change is required. This is a placeholder for an
/// imported weapon model.
pub fn fps_viewmodel_draws(frame: &CameraFrame) -> Vec<PbrDraw> {
    let forward = frame.forward;
    let right = Vec3::new(forward.z, 0.0, -forward.x).normalize_or_zero();
    let up = forward.cross(right).normalize_or_zero();
    let gun_model = Mat4::from_cols(
        (right * 0.07).extend(0.0),
        (up * 0.07).extend(0.0),
        (forward * 0.3).extend(0.0),
        (right * 0.22 + up * -0.18 + forward * 0.55).extend(1.0),
    );
    let gun = PbrDraw::cube(
        gun_model,
        Material::from_srgb([0.16, 0.18, 0.22, 1.0], 0.6, 0.35, [0.0, 0.0, 0.0]),
    );
    let dot_model = Mat4::from_translation(forward * 0.5) * Mat4::from_scale(Vec3::splat(0.004));
    let dot = PbrDraw::sphere(
        dot_model,
        Material::from_srgb([1.0, 1.0, 1.0, 1.0], 0.0, 1.0, [1.0, 1.0, 1.0]),
    );
    vec![gun, dot]
}

/// Camera-relative first-person RPG viewmodel: an original steel sword and a
/// focus crystal, with no FPS gun reuse.
///
/// `swing` (0..=1) drives the slash arc and `spell_flash` (0..=1) brightens
/// the focus crystal. Both come from the additive `rpgHud` snapshot fields, so
/// no protocol or renderer change is required.
pub fn rpg_viewmodel_draws(frame: &CameraFrame, swing: f32, spell_flash: f32) -> Vec<PbrDraw> {
    let forward = frame.forward;
    let right = Vec3::new(forward.z, 0.0, -forward.x).normalize_or_zero();
    let up = forward.cross(right).normalize_or_zero();
    let swing = if swing.is_finite() {
        swing.clamp(0.0, 1.0)
    } else {
        0.0
    };
    let flash = if spell_flash.is_finite() {
        spell_flash.clamp(0.0, 1.0)
    } else {
        0.0
    };

    let grip = right * 0.30 + up * -0.34 + forward * 0.56;
    // Slash from upper-right to lower-left around the view axis.
    let angle = 0.55 + swing * 1.9;
    let blade_dir =
        (forward * 0.45 + up * angle.cos() * 0.85 - right * angle.sin() * 0.85).normalize_or_zero();
    let side = (right - blade_dir * right.dot(blade_dir)).normalize_or_zero();
    let thickness = blade_dir.cross(side).normalize_or_zero();

    let steel = Material::from_srgb([0.78, 0.80, 0.84, 1.0], 0.85, 0.28, [0.0, 0.0, 0.0]);
    let brass = Material::from_srgb([0.56, 0.42, 0.20, 1.0], 0.75, 0.38, [0.0, 0.0, 0.0]);
    let leather = Material::from_srgb([0.20, 0.13, 0.09, 1.0], 0.05, 0.85, [0.0, 0.0, 0.0]);

    let oriented = |center: Vec3, along: f32, across: f32, flat: f32| {
        Mat4::from_cols(
            (side * across).extend(0.0),
            (blade_dir * along).extend(0.0),
            (thickness * flat).extend(0.0),
            center.extend(1.0),
        )
    };

    let blade_center = grip + blade_dir * 0.60;
    let blade = PbrDraw::cube(oriented(blade_center, 0.50, 0.026, 0.008), steel);
    let tip_center = grip + blade_dir * 1.12;
    let tip = PbrDraw::cube(oriented(tip_center, 0.05, 0.012, 0.006), steel);
    let guard = PbrDraw::cube(oriented(grip + blade_dir * 0.09, 0.025, 0.13, 0.022), brass);
    let handle = PbrDraw::cube(
        oriented(grip - blade_dir * 0.03, 0.085, 0.022, 0.022),
        leather,
    );
    let pommel = PbrDraw::cube(oriented(grip - blade_dir * 0.14, 0.03, 0.035, 0.03), brass);

    let focus_center = right * -0.30 + up * (-0.30 + flash * 0.06) + forward * 0.64;
    let focus_radius = 0.045 + flash * 0.075;
    let focus = PbrDraw::sphere(
        Mat4::from_translation(focus_center) * Mat4::from_scale(Vec3::splat(focus_radius)),
        Material::from_srgb(
            [0.50, 0.72, 1.0, 1.0],
            0.0,
            0.2,
            [flash * 2.8, flash * 3.4, flash * 4.2],
        ),
    );

    vec![blade, tip, guard, handle, pommel, focus]
}

/// Map one prepared entity onto the renderer's PBR mesh material.
///
/// `CAPSULE` currently uses the sphere mesh with the entity transform: the
/// renderer has no capsule mesh yet, so a capsule is drawn as an ellipsoid.
/// This is an explicit approximation until a capsule mesh is added.
fn entity_draw(entity: &PreparedEntity) -> PbrDraw {
    let mesh = match entity.mesh {
        EntityMesh::Box => PbrMesh::Cube,
        EntityMesh::Sphere | EntityMesh::Capsule => PbrMesh::Sphere,
    };
    PbrDraw {
        mesh,
        model: entity.model,
        material: Material::from_srgb(
            entity.base_color,
            entity.metallic,
            entity.roughness,
            entity.emissive,
        ),
    }
}

/// Camera frame shared by entity and skinned preparation.
///
/// A snapshot CHASE frame wins; otherwise the current orbit camera is
/// reconstructed as a camera-relative frame.
fn camera_frame_for_view(view: &ViewDescription) -> Option<CameraFrame> {
    match view.custom_frame {
        Some(frame) => Some(frame),
        None => orbit_camera_frame(
            &view.current,
            view.current.view_width,
            view.current.view_height,
        )
        .ok(),
    }
}

/// Build the PBR frame for a snapshot, or `None` when it has no entities.
///
/// An empty entity list returns `None`, so the live space path never gains an
/// empty PBR pass and existing frames stay byte-identical. The camera is the
/// snapshot's CHASE frame when present, otherwise the current orbit camera
/// reconstructed as a camera-relative frame.
pub fn pbr_frame_for(state: &SnapshotState, view: &ViewDescription) -> Option<PbrFrame> {
    let entities = visual_entities(state);
    if entities.is_empty() {
        return None;
    }
    let frame = camera_frame_for_view(view)?;
    let prepared = prepare_entities(&entities, view.render_origin, &frame);
    if prepared.is_empty() {
        return None;
    }
    let draws = prepared.iter().map(entity_draw).collect();
    Some(PbrFrame::with_draws(DirectionalLight::default(), draws))
}

/// Parse a flat column-major palette into per-bone [`Mat4`] values.
///
/// The contract is 16 `f64` per bone, 1..=128 bones. Every value must be
/// finite. Invalid input is a recoverable error: the caller logs it and skips
/// the entity instead of panicking.
pub fn palette_from_flat_doubles(palette: &[f64]) -> Result<Vec<Mat4>, String> {
    if palette.is_empty() {
        return Err("palette is empty".to_string());
    }
    if !palette.len().is_multiple_of(16) {
        return Err(format!(
            "palette length {} is not a multiple of 16",
            palette.len()
        ));
    }
    let joints = palette.len() / 16;
    if joints > MAX_SKIN_JOINTS {
        return Err(format!("palette has {joints} bones, max {MAX_SKIN_JOINTS}"));
    }
    let mut matrices = Vec::with_capacity(joints);
    for (joint, chunk) in palette.as_chunks::<16>().0.iter().enumerate() {
        if !chunk.iter().all(|value| value.is_finite()) {
            return Err(format!("palette bone {joint} is not finite"));
        }
        let mut columns = [0.0f32; 16];
        for (target, value) in columns.iter_mut().zip(chunk) {
            *target = *value as f32;
        }
        matrices.push(Mat4::from_cols_array(&columns));
    }
    Ok(matrices)
}

/// Built-in mesh and joint count for a protocol skinned mesh kind.
fn skinned_mesh_for(kind: RenderSkinnedMeshKind) -> (SkinnedMesh, u32) {
    match kind {
        RenderSkinnedMeshKind::Bar => (bar_mesh(), BAR_MESH_JOINTS),
        RenderSkinnedMeshKind::Capsule => (capsule_mesh(), CAPSULE_MESH_JOINTS),
    }
}

/// Convert one protocol skinned entity into a renderer draw.
///
/// All supported meshes are two-bone, so the palette must contain exactly two
/// joints. Returns the reason as a `String` when the entity cannot be
/// represented; the caller logs and skips that entity.
fn skinned_draw(
    entity: &RenderSkinnedEntity,
    frame: &CameraFrame,
    mesh: SkinnedMeshHandle,
    expected_joints: u32,
) -> Result<SkinnedDraw, String> {
    if !entity.position.x.is_finite()
        || !entity.position.y.is_finite()
        || !entity.position.z.is_finite()
        || !entity.rotation.x.is_finite()
        || !entity.rotation.y.is_finite()
        || !entity.rotation.z.is_finite()
        || !entity.scale.x.is_finite()
        || !entity.scale.y.is_finite()
        || !entity.scale.z.is_finite()
    {
        return Err("transform contains a non-finite value".to_string());
    }
    let palette = palette_from_flat_doubles(&entity.palette)?;
    if palette.len() != expected_joints as usize {
        return Err(format!(
            "{:?} needs {expected_joints} bones, palette has {}",
            entity.mesh,
            palette.len()
        ));
    }
    let rotation = Quat::from_euler(
        EulerRot::YXZ,
        entity.rotation.y as f32,
        entity.rotation.x as f32,
        entity.rotation.z as f32,
    );
    let scale = Vec3::new(
        entity.scale.x as f32,
        entity.scale.y as f32,
        entity.scale.z as f32,
    );
    let relative_translation = Vec3::new(
        (entity.position.x - frame.render_origin.x) as f32,
        (entity.position.y - frame.render_origin.y) as f32,
        (entity.position.z - frame.render_origin.z) as f32,
    );
    let world_model = Mat4::from_scale_rotation_translation(scale, rotation, relative_translation);
    Ok(SkinnedDraw::new(
        entity.id.clone(),
        mesh,
        frame.render_model(world_model),
        Material::from_srgb(
            [
                entity.base_color.r,
                entity.base_color.g,
                entity.base_color.b,
                entity.base_color.a,
            ],
            entity.metallic,
            entity.roughness,
            [0.0; 3],
        ),
        palette,
    ))
}

/// Build the skinned frame for a snapshot, or `None` when it has no skinned
/// entities or none of them can be converted.
///
/// Meshes are uploaded lazily in first-use order, so a BAR-only frame keeps
/// the single-mesh layout and only CAPSULE scenes gain a second handle. Invalid
/// palettes are logged per entity and skipped, so a malformed entity never
/// takes down the frame or panics.
pub fn skinned_frame_for(state: &SnapshotState, view: &ViewDescription) -> Option<SkinnedFrame> {
    if state.snapshot.skinned_entities.is_empty() {
        return None;
    }
    let frame = camera_frame_for_view(view)?;
    let mut kinds: Vec<RenderSkinnedMeshKind> = Vec::new();
    let mut meshes: Vec<SkinnedMesh> = Vec::new();
    let mut draws = Vec::new();
    for entity in &state.snapshot.skinned_entities {
        let handle = match kinds.iter().position(|kind| *kind == entity.mesh) {
            Some(index) => index,
            None => {
                let (mesh, _) = skinned_mesh_for(entity.mesh);
                meshes.push(mesh);
                kinds.push(entity.mesh);
                meshes.len() - 1
            }
        };
        let expected_joints = match entity.mesh {
            RenderSkinnedMeshKind::Bar => BAR_MESH_JOINTS,
            RenderSkinnedMeshKind::Capsule => CAPSULE_MESH_JOINTS,
        };
        match skinned_draw(
            entity,
            &frame,
            SkinnedMeshHandle::new(handle as u32),
            expected_joints,
        ) {
            Ok(draw) => draws.push(draw),
            Err(reason) => eprintln!("skinned entity '{}' skipped: {reason}", entity.id),
        }
    }
    if draws.is_empty() {
        return None;
    }
    Some(SkinnedFrame::with_content(
        DirectionalLight::default(),
        meshes,
        draws,
    ))
}

/// Build the dynamic model-instance frame for a snapshot.
///
/// Transforms use the same world-metre / Euler-YXZ / scale convention as
/// `RenderEntity`: the render origin is subtracted in `f64`, then the matrix is
/// pre-translated into the shared camera frame. `RenderColor.tint` is sRGB and
/// is converted to linear before it multiplies the model material; `emissive`
/// is additive linear RGB. Invalid transforms are logged per instance and
/// skipped. Unknown model ids are left for the renderer, which logs once per
/// id and skips those instances without failing the frame.
/// World/render-space model matrix for one snapshot `modelInstance`.
///
/// The position is converted from f64 world metres after subtracting the
/// floating origin; rotation uses the same YXZ Euler order as the renderer.
/// Returns `None` for non-finite transforms.
pub fn model_instance_world_model(
    instance: &RenderModelInstance,
    render_origin: RenderOrigin,
) -> Option<Mat4> {
    if !instance.position.x.is_finite()
        || !instance.position.y.is_finite()
        || !instance.position.z.is_finite()
        || !instance.rotation.x.is_finite()
        || !instance.rotation.y.is_finite()
        || !instance.rotation.z.is_finite()
        || !instance.scale.x.is_finite()
        || !instance.scale.y.is_finite()
        || !instance.scale.z.is_finite()
    {
        return None;
    }
    let rotation = Quat::from_euler(
        EulerRot::YXZ,
        instance.rotation.y as f32,
        instance.rotation.x as f32,
        instance.rotation.z as f32,
    );
    let scale = Vec3::new(
        instance.scale.x as f32,
        instance.scale.y as f32,
        instance.scale.z as f32,
    );
    let translation = Vec3::new(
        (instance.position.x - render_origin.x) as f32,
        (instance.position.y - render_origin.y) as f32,
        (instance.position.z - render_origin.z) as f32,
    );
    Some(Mat4::from_scale_rotation_translation(
        scale,
        rotation,
        translation,
    ))
}

pub fn model_instance_frame_for(
    state: &SnapshotState,
    view: &ViewDescription,
) -> Option<ModelInstanceFrame> {
    model_instance_frame_for_with_registry(state, view, None)
}

pub fn model_instance_frame_for_with_registry(
    state: &SnapshotState,
    view: &ViewDescription,
    shader_registry: Option<&crate::shader_material_registry::ShaderMaterialRegistry>,
) -> Option<ModelInstanceFrame> {
    if state.snapshot.model_instances.is_empty() {
        return None;
    }
    let frame = camera_frame_for_view(view)?;
    let mut instances = Vec::with_capacity(state.snapshot.model_instances.len());
    for instance in &state.snapshot.model_instances {
        let Some(world_model) = model_instance_world_model(instance, frame.render_origin) else {
            eprintln!(
                "model instance '{}' skipped: transform contains a non-finite value",
                instance.id
            );
            continue;
        };
        let mut draw = ModelInstanceDraw::new(
            instance.id.clone(),
            instance.model_id.clone(),
            frame.render_model(world_model),
        );
        if let Some(tint) = instance.tint {
            draw.tint = [
                srgb_to_linear_channel(tint.r),
                srgb_to_linear_channel(tint.g),
                srgb_to_linear_channel(tint.b),
                tint.a,
            ];
        }
        if let Some(emissive) = instance.emissive {
            draw.emissive = [emissive.r, emissive.g, emissive.b];
        }
        if let (Some(registry), Some(id)) =
            (shader_registry, instance.shader_material_id.as_deref())
        {
            draw.custom_shader = registry.resolve(
                id,
                oncraft_wgpu_renderer::shader_material::ShaderMaterialAbi::ModelScene,
            );
        }
        instances.push(draw);
    }
    if instances.is_empty() {
        return None;
    }
    Some(ModelInstanceFrame::with_instances(instances))
}

/// One snapshot `modelInstance` with additive per-instance animation fields
/// and bone attachments, converted to render space.
///
/// Static rendering only needs [`Self::draw`]; the skinned path consumes the
/// animation fields and resolves attachments against registered child models.
#[derive(Debug, Clone, PartialEq)]
pub struct SnapshotModelInstance {
    pub draw: ModelInstanceDraw,
    pub clip: Option<String>,
    pub clip_time: Option<f32>,
    pub next_clip: Option<String>,
    pub next_clip_time: Option<f32>,
    pub blend_weight: Option<f32>,
    pub attachments: Vec<SnapshotBoneAttachment>,
}

/// One bone attachment of a [`SnapshotModelInstance`]. `position`, `rotation`
/// (Euler YXZ radians) and `scale` are the local offset relative to the bone.
#[derive(Debug, Clone, PartialEq)]
pub struct SnapshotBoneAttachment {
    pub bone: String,
    pub model_id: String,
    pub position: [f32; 3],
    pub rotation: [f32; 3],
    pub scale: [f32; 3],
    pub clip: Option<String>,
    pub clip_time: Option<f32>,
    pub next_clip: Option<String>,
    pub next_clip_time: Option<f32>,
    pub blend_weight: Option<f32>,
}

impl SnapshotBoneAttachment {
    /// Local offset matrix in bone space: scale * rotation(YXZ) * translation.
    pub fn local_offset(&self) -> Mat4 {
        let rotation = Quat::from_euler(
            EulerRot::YXZ,
            self.rotation[1],
            self.rotation[0],
            self.rotation[2],
        );
        Mat4::from_scale_rotation_translation(
            Vec3::from_array(self.scale),
            rotation,
            Vec3::from_array(self.position),
        )
    }
}

/// Render-space model instances from a snapshot, including additive animation
/// metadata. Returns `None` when there are no valid instances.
#[derive(Debug, Clone, PartialEq)]
pub struct SnapshotModelInstanceFrame {
    pub instances: Vec<SnapshotModelInstance>,
}

fn optional_time_seconds(value: Option<f64>) -> Option<f32> {
    value.map(|value| {
        if value.is_finite() && (value as f32).is_finite() {
            value as f32
        } else {
            f32::NAN
        }
    })
}

fn finite_offset_component(value: f64) -> Option<f32> {
    let value = value as f32;
    value.is_finite().then_some(value)
}

/// Convert snapshot `modelInstances` with additive animation fields into
/// render-space instances. Invalid transforms/attachment offsets are logged
/// and skipped.
pub fn snapshot_model_instances_for(
    state: &SnapshotState,
    view: &ViewDescription,
) -> Option<SnapshotModelInstanceFrame> {
    snapshot_model_instances_for_with_registry(state, view, None)
}

pub fn snapshot_model_instances_for_with_registry(
    state: &SnapshotState,
    view: &ViewDescription,
    shader_registry: Option<&crate::shader_material_registry::ShaderMaterialRegistry>,
) -> Option<SnapshotModelInstanceFrame> {
    if state.snapshot.model_instances.is_empty() {
        return None;
    }
    let frame = camera_frame_for_view(view)?;
    let mut instances = Vec::with_capacity(state.snapshot.model_instances.len());
    for instance in &state.snapshot.model_instances {
        let Some(world_model) = model_instance_world_model(instance, frame.render_origin) else {
            eprintln!(
                "model instance '{}' skipped: transform contains a non-finite value",
                instance.id
            );
            continue;
        };
        let mut draw = ModelInstanceDraw::new(
            instance.id.clone(),
            instance.model_id.clone(),
            frame.render_model(world_model),
        );
        if let Some(tint) = instance.tint {
            draw.tint = [
                srgb_to_linear_channel(tint.r),
                srgb_to_linear_channel(tint.g),
                srgb_to_linear_channel(tint.b),
                tint.a,
            ];
        }
        if let Some(emissive) = instance.emissive {
            draw.emissive = [emissive.r, emissive.g, emissive.b];
        }
        if let (Some(registry), Some(id)) =
            (shader_registry, instance.shader_material_id.as_deref())
        {
            draw.custom_shader = registry.resolve(
                id,
                oncraft_wgpu_renderer::shader_material::ShaderMaterialAbi::ModelScene,
            );
        }
        let mut attachments = Vec::with_capacity(instance.attachments.len());
        for attachment in &instance.attachments {
            let position = [
                finite_offset_component(attachment.position.x),
                finite_offset_component(attachment.position.y),
                finite_offset_component(attachment.position.z),
            ];
            let rotation = [
                finite_offset_component(attachment.rotation.x),
                finite_offset_component(attachment.rotation.y),
                finite_offset_component(attachment.rotation.z),
            ];
            let scale = [
                finite_offset_component(attachment.scale.x),
                finite_offset_component(attachment.scale.y),
                finite_offset_component(attachment.scale.z),
            ];
            if position
                .iter()
                .chain(rotation.iter())
                .chain(scale.iter())
                .any(|value| value.is_none())
            {
                eprintln!(
                    "bone attachment '{}' on instance '{}' skipped: transform contains a non-finite value",
                    attachment.bone, instance.id
                );
                continue;
            }
            attachments.push(SnapshotBoneAttachment {
                bone: attachment.bone.clone(),
                model_id: attachment.model_id.clone(),
                position: position.map(|value| value.unwrap_or(0.0)),
                rotation: rotation.map(|value| value.unwrap_or(0.0)),
                scale: scale.map(|value| value.unwrap_or(1.0)),
                clip: attachment.clip.clone(),
                clip_time: optional_time_seconds(attachment.clip_time),
                next_clip: attachment.next_clip.clone(),
                next_clip_time: optional_time_seconds(attachment.next_clip_time),
                blend_weight: optional_time_seconds(attachment.blend_weight),
            });
        }
        instances.push(SnapshotModelInstance {
            draw,
            clip: instance.clip.clone(),
            clip_time: optional_time_seconds(instance.clip_time),
            next_clip: instance.next_clip.clone(),
            next_clip_time: optional_time_seconds(instance.next_clip_time),
            blend_weight: optional_time_seconds(instance.blend_weight),
            attachments,
        });
    }
    if instances.is_empty() {
        return None;
    }
    Some(SnapshotModelInstanceFrame { instances })
}

/// Native scene resources used to resolve `attachId`/`attachBone` emitters.
#[derive(Clone, Copy)]
pub struct ParticleAttachmentContext<'a> {
    pub models: &'a [LoadedNamedModel],
    pub model_playbacks: &'a BTreeMap<String, AnimationPlayback>,
    pub model_scene: Option<&'a LoadedModelScene>,
    pub model_scene_playback: Option<&'a AnimationPlayback>,
    pub attachments: &'a [LoadedBoneAttachment],
}

#[derive(Debug, Clone, Copy)]
struct AttachmentTransform {
    /// Transform from emitter-local coordinates into the target's surrounding
    /// space (a bone matrix inside a model, or identity for root targets).
    local: Mat4,
    /// Base target translation in `f64` world metres.
    translation: [f64; 3],
    /// Base rotation/scale applied after `local`.
    rotation: Quat,
    scale: Vec3,
    /// Combined target orientation used to rotate local emitter rotation.
    orientation: Quat,
}

impl AttachmentTransform {
    fn from_trs(
        position: &RenderVector3,
        rotation_euler: &RenderVector3,
        scale: &RenderVector3,
    ) -> Option<Self> {
        if !vector_is_finite(position)
            || !vector_is_finite(rotation_euler)
            || !vector_is_finite(scale)
        {
            return None;
        }
        let rotation = Quat::from_euler(
            EulerRot::YXZ,
            rotation_euler.y as f32,
            rotation_euler.x as f32,
            rotation_euler.z as f32,
        );
        let scale = Vec3::new(scale.x as f32, scale.y as f32, scale.z as f32);
        if !quat_is_finite(rotation) || !scale.is_finite() {
            return None;
        }
        Some(Self {
            local: Mat4::IDENTITY,
            translation: [position.x, position.y, position.z],
            rotation,
            scale,
            orientation: rotation,
        })
    }

    fn from_model_instance(
        instance: &RenderModelInstance,
        bone: Option<&str>,
        context: &ParticleAttachmentContext<'_>,
    ) -> Option<Self> {
        let base = Self::from_trs(&instance.position, &instance.rotation, &instance.scale)?;
        let Some(bone) = bone else {
            return Some(base);
        };
        let model = context
            .models
            .iter()
            .find(|model| model.id == instance.model_id)?;
        let animation = model.loaded.animation.as_ref()?;
        let node = animation.node_index(bone)?;
        let playback = context.model_playbacks.get(&model.id)?;
        let worlds = playback.world_matrices(animation);
        let bone_world = *worlds.get(node)?;
        if !mat4_is_finite(bone_world) {
            return None;
        }
        let (bone_scale, bone_rotation, _) = bone_world.to_scale_rotation_translation();
        if !bone_scale.is_finite() || !quat_is_finite(bone_rotation) {
            return None;
        }
        let orientation = (base.rotation * bone_rotation).normalize();
        if !quat_is_finite(orientation) {
            return None;
        }
        Some(Self {
            local: bone_world,
            orientation,
            ..base
        })
    }

    fn from_scene_matrix(matrix: Mat4) -> Option<Self> {
        if !mat4_is_finite(matrix) {
            return None;
        }
        let (scale, rotation, translation) = matrix.to_scale_rotation_translation();
        if !scale.is_finite() || !quat_is_finite(rotation) || !translation.is_finite() {
            return None;
        }
        Some(Self {
            local: Mat4::from_scale_rotation_translation(scale, rotation, Vec3::ZERO),
            translation: [
                f64::from(translation.x),
                f64::from(translation.y),
                f64::from(translation.z),
            ],
            rotation: Quat::IDENTITY,
            scale: Vec3::ONE,
            orientation: rotation,
        })
    }

    fn world_position(&self, local_point: &RenderVector3) -> Option<WorldPosition> {
        if !vector_is_finite(local_point) {
            return None;
        }
        let local = Vec3::new(
            local_point.x as f32,
            local_point.y as f32,
            local_point.z as f32,
        );
        if !local.is_finite() {
            return None;
        }
        let transformed = self.local.transform_point3(local);
        let offset = self.rotation * (transformed * self.scale);
        if !transformed.is_finite() || !offset.is_finite() {
            return None;
        }
        WorldPosition::new(
            self.translation[0] + f64::from(offset.x),
            self.translation[1] + f64::from(offset.y),
            self.translation[2] + f64::from(offset.z),
        )
        .ok()
    }
}

fn vector_is_finite(vector: &RenderVector3) -> bool {
    vector.x.is_finite() && vector.y.is_finite() && vector.z.is_finite()
}

fn quat_is_finite(rotation: Quat) -> bool {
    rotation.is_finite() && rotation.length_squared() > 1.0e-12
}

fn mat4_is_finite(matrix: Mat4) -> bool {
    matrix.to_cols_array().iter().all(|value| value.is_finite())
}

fn resolve_scene_node(
    attach_id: &str,
    bone: Option<&str>,
    context: &ParticleAttachmentContext<'_>,
) -> Option<usize> {
    let scene = context.model_scene?;
    context.model_scene_playback?;
    let animation = scene.animation.as_ref()?;
    match bone {
        None => animation.node_index(attach_id),
        Some(bone) if attach_id == "model-scene" || attach_id == "scene" || attach_id == bone => {
            animation.node_index(bone)
        }
        Some(_) => None,
    }
}

fn resolve_attachment_transform(
    attach_id: &str,
    bone: Option<&str>,
    snapshot: &RenderSnapshot,
    context: &ParticleAttachmentContext<'_>,
) -> Option<AttachmentTransform> {
    if let Some(instance) = snapshot
        .model_instances
        .iter()
        .find(|instance| instance.id == attach_id)
    {
        return AttachmentTransform::from_model_instance(instance, bone, context);
    }
    if let Some(entity) = snapshot
        .entities
        .iter()
        .find(|entity| entity.id == attach_id)
    {
        if bone.is_some() {
            return None;
        }
        return AttachmentTransform::from_trs(&entity.position, &entity.rotation, &entity.scale);
    }
    if let Some(entity) = snapshot
        .skinned_entities
        .iter()
        .find(|entity| entity.id == attach_id)
    {
        if bone.is_some() {
            return None;
        }
        return AttachmentTransform::from_trs(&entity.position, &entity.rotation, &entity.scale);
    }
    if let Some(node) = resolve_scene_node(attach_id, bone, context) {
        let scene = context.model_scene?;
        let playback = context.model_scene_playback?;
        let animation = scene.animation.as_ref()?;
        let worlds = playback.world_matrices(animation);
        if let Some(world) = worlds.get(node) {
            if let Some(transform) = AttachmentTransform::from_scene_matrix(*world) {
                return Some(transform);
            }
        }
    }
    if let Some(attachment) = context
        .attachments
        .iter()
        .find(|attachment| attachment.model.id == attach_id || attachment.bone == attach_id)
    {
        if let Some(bone) = bone {
            if bone != attachment.bone {
                return None;
            }
        }
        let scene = context.model_scene?;
        let playback = context.model_scene_playback?;
        let animation = scene.animation.as_ref()?;
        let worlds = playback.world_matrices(animation);
        if let Some(world) = worlds.get(attachment.node) {
            return AttachmentTransform::from_scene_matrix(*world);
        }
        return None;
    }
    if let Some(model) = context.models.iter().find(|model| model.id == attach_id) {
        let animation = model.loaded.animation.as_ref()?;
        if let Some(bone) = bone {
            let node = animation.node_index(bone)?;
            let worlds = match context.model_playbacks.get(&model.id) {
                Some(playback) => playback.world_matrices(animation),
                None => animation.world_matrices(None, 0.0, false),
            };
            return AttachmentTransform::from_scene_matrix(*worlds.get(node)?);
        }
        return Some(AttachmentTransform {
            local: Mat4::IDENTITY,
            translation: [0.0, 0.0, 0.0],
            rotation: Quat::IDENTITY,
            scale: Vec3::ONE,
            orientation: Quat::IDENTITY,
        });
    }
    None
}

/// Resolve one emitter's world transform; attached emitters use
/// `attach_id`/`attach_bone` and treat `position`/`rotation` as local offsets.
fn resolve_particle_emitter(
    emitter: &RenderParticleEmitter,
    snapshot: &RenderSnapshot,
    context: &ParticleAttachmentContext<'_>,
) -> Option<RenderParticleEmitter> {
    let Some(attach_id) = emitter.attach_id.as_deref().filter(|id| !id.is_empty()) else {
        return Some(emitter.clone());
    };
    if !vector_is_finite(&emitter.rotation) {
        return None;
    }
    let bone = emitter
        .attach_bone
        .as_deref()
        .filter(|bone| !bone.is_empty());
    let target = resolve_attachment_transform(attach_id, bone, snapshot, context)?;
    let position = target.world_position(&emitter.position)?;
    let local_rotation = Quat::from_euler(
        EulerRot::YXZ,
        emitter.rotation.y as f32,
        emitter.rotation.x as f32,
        emitter.rotation.z as f32,
    );
    if !quat_is_finite(local_rotation) {
        return None;
    }
    let combined = (target.orientation * local_rotation).normalize();
    if !quat_is_finite(combined) {
        return None;
    }
    let (y, x, z) = combined.to_euler(EulerRot::YXZ);
    if !x.is_finite() || !y.is_finite() || !z.is_finite() {
        return None;
    }
    let mut resolved = emitter.clone();
    resolved.position = RenderVector3 {
        x: position.x,
        y: position.y,
        z: position.z,
    };
    resolved.rotation = RenderVector3 {
        x: f64::from(x),
        y: f64::from(y),
        z: f64::from(z),
    };
    Some(resolved)
}

/// Build the renderer particle frame for snapshot `particleEmitters`.
///
/// Returns `None` when there are no emitters, no loaded presets, no drawable
/// particles or all attached emitters fail to resolve. Evaluation is stateless
/// and deterministic from `(seed, age_seconds, tick)`. Positions are
/// origin-relative metres; custom camera frames subtract `frame.eye` to match
/// the renderer's camera-relative `view_proj`.
pub fn particle_frame_for(
    snapshot: &RenderSnapshot,
    presets: &ParticlePresetLibrary,
    tick: i64,
    view: &ViewDescription,
    context: &ParticleAttachmentContext<'_>,
    lod: ParticleLod,
) -> Option<RendererParticleFrame> {
    if snapshot.particle_emitters.is_empty() || presets.is_empty() {
        return None;
    }
    let resolved: Vec<RenderParticleEmitter> = snapshot
        .particle_emitters
        .iter()
        .filter_map(|emitter| resolve_particle_emitter(emitter, snapshot, context))
        .collect();
    if resolved.is_empty() {
        return None;
    }
    let evaluated = evaluate_particle_emitters(presets, &resolved, tick, view.render_origin, lod);
    if evaluated.is_empty() {
        return None;
    }
    Some(renderer_particle_frame(
        &evaluated,
        view.custom_frame.as_ref(),
    ))
}

fn renderer_particle_frame(
    evaluated: &EvaluatedParticleFrame,
    custom_frame: Option<&CameraFrame>,
) -> RendererParticleFrame {
    let eye = custom_frame.map(|frame| frame.eye);
    let mut frame = RendererParticleFrame::new();
    let mut atlas_texture: Option<ParticleTexture> = None;
    for emitter in &evaluated.emitters {
        let particles: Vec<RendererParticle> = emitter
            .particles
            .iter()
            .map(|particle| renderer_particle(particle, eye))
            .collect();
        if particles.is_empty() {
            continue;
        }
        let mut renderer_emitter =
            RendererParticleEmitter::with_particles(emitter.capacity, particles);
        if emitter.atlas_columns.saturating_mul(emitter.atlas_rows) > 1 {
            let texture = atlas_texture
                .get_or_insert_with(|| ParticleTexture::soft_disc(PARTICLE_SOFT_DISC_SIZE))
                .clone();
            renderer_emitter = renderer_emitter.with_texture(
                texture,
                emitter.atlas_columns.max(1),
                emitter.atlas_rows.max(1),
            );
        }
        frame.push_emitter(renderer_emitter);
    }
    frame
}

fn renderer_particle(particle: &EvaluatedParticle, eye: Option<Vec3>) -> RendererParticle {
    let position = match eye {
        Some(eye) => [
            particle.position[0] - eye.x,
            particle.position[1] - eye.y,
            particle.position[2] - eye.z,
        ],
        None => particle.position,
    };
    RendererParticle {
        position,
        velocity: particle.velocity,
        age: particle.age,
        lifetime: particle.lifetime,
        size: particle.size,
        rotation: particle.rotation,
        color: particle.color,
        alpha: particle.alpha,
        blend: match particle.blend {
            EvaluatedParticleBlend::Alpha => RendererParticleBlend::Alpha,
            EvaluatedParticleBlend::Additive => RendererParticleBlend::Additive,
        },
        softness: particle.softness,
        texture_index: particle.texture_index,
    }
}

/// Камера, сфокусированная на корабле игрока.
///
/// Если игрока в снапшоте нет, камера остаётся в начале координат: пустой
/// кадр лучше, чем паника на переходном состоянии.
pub fn camera_following_player(
    state: &SnapshotState,
    view_width: f32,
    view_height: f32,
) -> CameraView {
    let focus = state
        .snapshot
        .ships
        .iter()
        .find(|ship| ship.player)
        .map(|ship| (ship.position.x, ship.position.y))
        .unwrap_or((0.0, 0.0));
    CameraView {
        focus_x: focus.0,
        focus_y: focus.1,
        view_width,
        view_height,
        ..CameraView::default()
    }
}

/// Собрать кадр для рендерера.
pub fn frame_for(state: &SnapshotState, camera: &CameraView) -> PreparedFrame {
    prepare_frame(
        &FrameInput {
            ships: visual_ships(state),
            bodies: visual_bodies(state),
        },
        camera,
    )
}

#[cfg(test)]
mod tests {
    use super::*;
    use oncraft_protocol::{
        decode_frame, decode_server_line, payload_from_envelope, EnvelopePayload, RenderColor,
        RenderJumpPoint, RenderMessageType, RenderModelInstance, RenderPoint, RenderServerMessage,
        RenderSnapshot, RenderVector3, RenderWorldPhase, RENDER_SCHEMA_VERSION,
    };
    use oncraft_wgpu_renderer::{capsule_mesh, PbrMesh, CAPSULE_MESH_JOINTS};
    use std::path::PathBuf;

    fn fixture_state() -> SnapshotState {
        let path = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../../fixtures/snapshot-v1.json");
        let line = std::fs::read_to_string(path).unwrap();
        match decode_server_line(line.trim_end()).unwrap() {
            RenderServerMessage::Snapshot(snapshot) => SnapshotState::from_full(snapshot),
            other => panic!("fixture must be a snapshot, got {other:?}"),
        }
    }

    #[test]
    fn camera_follows_the_player_ship() {
        let state = fixture_state();
        let camera = camera_following_player(&state, 1920.0, 1080.0);
        assert_eq!(0.0, camera.focus_x);
        assert_eq!(0.0, camera.focus_y);
        assert_eq!(1920.0, camera.view_width);
    }

    #[test]
    fn player_is_visible_and_keeps_its_identity() {
        let state = fixture_state();
        let camera = camera_following_player(&state, 1920.0, 1080.0);
        let frame = frame_for(&state, &camera);
        assert_eq!(15, frame.input_count());
        assert_eq!(1, frame.visible.len());
        let ship = &frame.visible[0];
        assert!(ship.player);
        assert_eq!("starter_ship", ship.model_id);
        assert_eq!("219bcf81-0113-4b73-9ffd-52d1bf36eecc", ship.id);
    }

    #[test]
    fn a_far_ship_is_culled_not_dropped_silently() {
        let mut state = fixture_state();
        let mut extra = state.snapshot.ships[0].clone();
        extra.id = "far-away".to_string();
        extra.player = false;
        extra.position.x = 50_000.0;
        state.snapshot.ships.push(extra);

        let mut camera = camera_following_player(&state, 1920.0, 1080.0);
        // Отсечение проверяем на обзорной камере: при рабочем зуме часть
        // системы заведомо за кадром, и «дальний корабль» не отличить от
        // планет на краю.
        camera.zoom = 0.3;
        let frame = frame_for(&state, &camera);
        assert_eq!(16, frame.input_count(), "visible + culled == input");
        assert_eq!(1, frame.visible.len());
        // Дальний корабль за пределами круга отсечения; тела системы видны.
        assert_eq!(1, frame.culled);
    }

    #[test]
    fn bodies_are_prepared_with_kinds_and_culled_by_camera() {
        let state = fixture_state();
        assert_eq!(14, visual_bodies(&state).len());

        let mut camera = camera_following_player(&state, 1920.0, 1080.0);
        camera.zoom = 0.3;
        let frame = frame_for(&state, &camera);

        // 1 корабль + 11 тел + 3 jump points.
        assert_eq!(15, frame.input_count());
        assert_eq!(14, frame.bodies.len());
        assert_eq!(0, frame.culled);
        assert_eq!(
            vec![
                "earth",
                "jupiter",
                "mars",
                "callisto",
                "deimos",
                "europa",
                "ganymede",
                "io",
                "luna",
                "phobos",
                "earth_station",
                "jp_ac",
                "jp_ironhold",
                "jp_sirius"
            ],
            frame
                .bodies
                .iter()
                .map(|body| body.id.as_str())
                .collect::<Vec<_>>(),
            "планеты, луны, станция, затем jump points"
        );
        assert_eq!(BodyKind::Planet, frame.bodies[0].kind);
        assert_eq!(BodyKind::Moon, frame.bodies[3].kind);
        assert_eq!(BodyKind::Station, frame.bodies[10].kind);
        assert_eq!(BodyKind::JumpPoint, frame.bodies[11].kind);
    }

    #[test]
    fn jump_points_are_rendered_as_the_last_body_kind() {
        let mut state = fixture_state();
        state.snapshot.jump_points.push(RenderJumpPoint {
            id: "sol-gate".to_string(),
            target_system_id: "alpha-centauri".to_string(),
            position: RenderPoint { x: 100.0, y: 0.0 },
            radius: 25.0,
        });

        let camera = camera_following_player(&state, 1920.0, 1080.0);
        let frame = frame_for(&state, &camera);

        let gate = frame
            .bodies
            .iter()
            .find(|body| body.id == "sol-gate")
            .expect("jump point in frame");
        assert_eq!(BodyKind::JumpPoint, gate.kind);
        assert_eq!(25.0, gate.radius);
        assert_eq!("sol-gate", frame.bodies.last().unwrap().id);
    }

    #[test]
    fn an_empty_snapshot_yields_an_empty_frame_without_panicking() {
        let mut state = fixture_state();
        state.snapshot.ships.clear();
        state.snapshot.bodies.clear();
        state.snapshot.jump_points.clear();
        let camera = camera_following_player(&state, 800.0, 600.0);
        let frame = frame_for(&state, &camera);
        assert!(frame.visible.is_empty());
        assert_eq!(0, frame.culled);
    }

    fn render_entity(
        id: &str,
        mesh: RenderMeshKind,
        x: f64,
        y: f64,
        z: f64,
        yaw: f64,
    ) -> RenderEntity {
        RenderEntity {
            id: id.to_string(),
            mesh,
            position: RenderVector3 { x, y, z },
            rotation: RenderVector3 {
                x: 0.0,
                y: yaw,
                z: 0.0,
            },
            scale: RenderVector3 {
                x: 3.0,
                y: 1.2,
                z: 6.0,
            },
            base_color: RenderColor {
                r: 0.8,
                g: 0.1,
                b: 0.05,
                a: 1.0,
            },
            metallic: 0.55,
            roughness: 0.28,
            emissive: None,
            layer: Some("cars".to_string()),
        }
    }

    fn entity_snapshot(mode: RenderCameraMode) -> SnapshotState {
        let car = render_entity(
            "b-car",
            RenderMeshKind::Box,
            25.0,
            0.5,
            100.0,
            std::f64::consts::FRAC_PI_2,
        );
        let prop = render_entity("a-prop", RenderMeshKind::Capsule, 0.0, 5.0, 0.0, 0.0);
        let snapshot = RenderSnapshot {
            schema_version: RENDER_SCHEMA_VERSION,
            sequence: 41,
            tick: 7,
            system_id: "race".to_string(),
            world_phase: RenderWorldPhase::Planning,
            ships: Vec::new(),
            bodies: Vec::new(),
            combat: None,
            location: Default::default(),
            interaction: None,
            jump_points: Vec::new(),
            star: None,
            r#type: RenderMessageType::Snapshot,
            render_origin: Some(oncraft_protocol::RenderOrigin {
                x: 0.0,
                y: 0.0,
                z: 0.0,
            }),
            space_unit: None,
            entities: vec![car, prop],
            camera: Some(RenderCamera {
                mode,
                target_id: Some("b-car".to_string()),
                distance: Some(12.0),
                height: Some(4.0),
                yaw_offset: 0.0,
                pitch_offset: 0.0,
                fov: None,
                ..Default::default()
            }),
            skinned_entities: Vec::new(),
            model_instances: Vec::new(),
            particle_emitters: Vec::new(),
            race_hud: None,
            rpg_hud: None,
            iron_yard_hud: None,
            iron_yard_scene: None,
        };
        SnapshotState::from_full(snapshot)
    }

    fn view_with(frame: CameraFrame, width: f32, height: f32) -> ViewDescription {
        let camera = CameraView {
            view_width: width,
            view_height: height,
            ..CameraView::default()
        };
        ViewDescription::new(camera, width as u32, height as u32)
            .with_camera_frame(frame)
            .with_render_origin(frame.render_origin)
    }

    #[test]
    fn first_person_camera_uses_eye_position_and_look_angles() {
        let mut state = entity_snapshot(RenderCameraMode::FirstPerson);
        {
            let camera = state.snapshot.camera.as_mut().expect("camera");
            camera.target_id = None;
            camera.eye_position = Some(oncraft_protocol::RenderVector3 {
                x: 1.0,
                y: 2.0,
                z: 3.0,
            });
            camera.yaw = Some(0.0);
            camera.pitch = Some(0.0);
            camera.fov = Some(1.0);
        }

        let frame = first_person_frame_for(&state, 1280.0, 720.0, RenderOrigin::ZERO)
            .expect("first-person frame");
        assert!((frame.eye - Vec3::new(1.0, 2.0, 3.0)).length() < 1e-5);
        assert!((frame.forward - Vec3::new(0.0, 0.0, 1.0)).length() < 1e-5);
        assert!((frame.fov_y_radians - 1.0).abs() < 1e-6);
    }

    #[test]
    fn first_person_camera_can_follow_a_target_entity() {
        let mut state = entity_snapshot(RenderCameraMode::FirstPerson);
        {
            let camera = state.snapshot.camera.as_mut().expect("camera");
            camera.target_id = Some("b-car".to_string());
            camera.eye_position = None;
            camera.eye_height = Some(1.62);
            camera.yaw = Some(std::f32::consts::FRAC_PI_2);
            camera.pitch = Some(0.0);
        }

        let eye = first_person_eye_world(&state).expect("eye");
        assert!((eye.x - 25.0).abs() < 1e-6);
        assert!((eye.y - (0.5 + 1.62)).abs() < 1e-6);
        assert!((eye.z - 100.0).abs() < 1e-6);

        let frame = first_person_frame_for(&state, 1280.0, 720.0, RenderOrigin::ZERO)
            .expect("first-person frame");
        assert!((frame.forward - Vec3::new(1.0, 0.0, 0.0)).length() < 1e-5);
    }

    #[test]
    fn scene_camera_dispatches_between_chase_and_first_person() {
        let chase = entity_snapshot(RenderCameraMode::Chase);
        assert!(scene_camera_frame_for(&chase, 800.0, 600.0, RenderOrigin::ZERO).is_some());
        assert!(scene_camera_eye_world(&chase).is_some());

        let first_person = entity_snapshot(RenderCameraMode::FirstPerson);
        assert!(scene_camera_frame_for(&first_person, 800.0, 600.0, RenderOrigin::ZERO).is_some());
        assert!(scene_camera_eye_world(&first_person).is_some());

        let orbit = entity_snapshot(RenderCameraMode::Orbit);
        assert!(scene_camera_frame_for(&orbit, 800.0, 600.0, RenderOrigin::ZERO).is_none());
        assert!(scene_camera_eye_world(&orbit).is_none());
    }

    #[test]
    fn chase_camera_propagates_orthographic_projection() {
        let mut state = entity_snapshot(RenderCameraMode::Chase);
        {
            let camera = state.snapshot.camera.as_mut().expect("camera");
            camera.projection = RenderCameraProjection::Orthographic;
            camera.ortho_half_height = Some(7.5);
        }
        let frame =
            chase_frame_for(&state, 1280.0, 720.0, RenderOrigin::ZERO).expect("ortho chase");
        assert_eq!(ProjectionKind::Orthographic, frame.projection);
        assert_eq!(Some(7.5), frame.ortho_half_height);
        assert!(frame.is_orthographic());
        assert!(frame.validate().is_ok());
        let clip = frame.view_proj * (frame.forward * 5.0).extend(1.0);
        assert!((clip.w - 1.0).abs() < 1e-5, "ortho clip w {}", clip.w);
        let ndc = clip.truncate() / clip.w;
        assert!(ndc.x.abs() < 1e-4 && ndc.y.abs() < 1e-4);
        assert!((0.0..=1.0).contains(&ndc.z));
    }

    #[test]
    fn first_person_camera_propagates_orthographic_and_defaults_half_height() {
        let mut state = entity_snapshot(RenderCameraMode::FirstPerson);
        {
            let camera = state.snapshot.camera.as_mut().expect("camera");
            camera.projection = RenderCameraProjection::Orthographic;
            camera.ortho_half_height = None;
        }
        let frame = scene_camera_frame_for(&state, 800.0, 600.0, RenderOrigin::ZERO)
            .expect("ortho first person");
        assert_eq!(ProjectionKind::Orthographic, frame.projection);
        assert_eq!(Some(DEFAULT_ORTHO_HALF_HEIGHT), frame.ortho_half_height);
        assert!(frame.validate().is_ok());

        // Invalid explicit half-heights fall back to the deterministic default.
        for bad in [Some(0.0), Some(-2.0), Some(f32::NAN), Some(f32::INFINITY)] {
            let camera = state.snapshot.camera.as_mut().expect("camera");
            camera.ortho_half_height = bad;
            let frame = scene_camera_frame_for(&state, 800.0, 600.0, RenderOrigin::ZERO)
                .expect("ortho first person");
            assert_eq!(Some(DEFAULT_ORTHO_HALF_HEIGHT), frame.ortho_half_height);
        }
    }

    #[test]
    fn perspective_camera_ignores_ortho_half_height() {
        let mut state = entity_snapshot(RenderCameraMode::Chase);
        state
            .snapshot
            .camera
            .as_mut()
            .expect("camera")
            .ortho_half_height = Some(12.0);
        let frame =
            chase_frame_for(&state, 1280.0, 720.0, RenderOrigin::ZERO).expect("perspective chase");
        assert_eq!(ProjectionKind::Perspective, frame.projection);
        assert_eq!(None, frame.ortho_half_height);
        assert!(frame.validate().is_ok());
    }

    #[test]
    fn chase_camera_and_two_entities_produce_two_pbr_draws() {
        let state = entity_snapshot(RenderCameraMode::Chase);
        let entities = visual_entities(&state);
        assert_eq!(
            vec!["a-prop", "b-car"],
            entities
                .iter()
                .map(|item| item.id.as_str())
                .collect::<Vec<_>>(),
            "entities are ordered by id, not by input order"
        );

        let frame =
            chase_frame_for(&state, 1280.0, 720.0, RenderOrigin::ZERO).expect("chase frame");
        let view = view_with(frame, 1280.0, 720.0);
        let pbr = pbr_frame_for(&state, &view).expect("entity PBR frame");

        assert_eq!(2, pbr.draws.len());
        assert_eq!(PbrMesh::Sphere, pbr.draws[0].mesh, "capsule fallback");
        assert_eq!(PbrMesh::Cube, pbr.draws[1].mesh, "b-car is a box");

        // The camera looks exactly at the target.
        let target = WorldPosition::new(25.0, 0.5, 100.0).unwrap();
        let target_relative = RenderOrigin::ZERO.relative_f32(target);
        let expected_forward = (target_relative - frame.eye).normalize();
        assert!((frame.forward - expected_forward).length() < 1e-5);

        // Both transforms match the origin-relative target minus the eye.
        for (draw, entity) in pbr.draws.iter().zip(entities.iter()) {
            let relative = RenderOrigin::ZERO.relative_f32(entity.position);
            let expected = relative - frame.eye;
            assert!(
                (draw.model.w_axis.truncate() - expected).length() < 1e-4,
                "{}: {:?} != {expected:?}",
                entity.id,
                draw.model.w_axis
            );
        }
    }

    #[test]
    fn chase_camera_sits_behind_the_target_facing_direction() {
        let state = entity_snapshot(RenderCameraMode::Chase);
        let frame =
            chase_frame_for(&state, 1280.0, 720.0, RenderOrigin::ZERO).expect("chase frame");

        // The fixture car is at x=25, faces +X (yaw = pi/2), so its rear is at x=13.
        assert!(
            (frame.eye.x - 13.0).abs() < 1e-4,
            "camera must be 12 m behind the car: {:?}",
            frame.eye
        );
        assert!((frame.eye.z - 100.0).abs() < 1e-4, "{:?}", frame.eye);
        assert!(frame.eye.x < 25.0, "camera landed in front of the car");
    }

    #[test]
    fn chase_camera_follows_a_moving_target() {
        let mut state = entity_snapshot(RenderCameraMode::Chase);
        let first = chase_frame_for(&state, 1280.0, 720.0, RenderOrigin::ZERO).unwrap();
        state.snapshot.entities[0].position.z += 200.0;
        let second = chase_frame_for(&state, 1280.0, 720.0, RenderOrigin::ZERO).unwrap();

        assert!((second.eye - first.eye).length() > 199.0);
        let target = WorldPosition::new(25.0, 0.5, 300.0).unwrap();
        let target_relative = RenderOrigin::ZERO.relative_f32(target);
        let expected_forward = (target_relative - second.eye).normalize();
        assert!((second.forward - expected_forward).length() < 1e-5);
    }

    #[test]
    fn chase_camera_and_entity_transforms_are_stable_at_sixteen_km() {
        let mut state = entity_snapshot(RenderCameraMode::Chase);
        let origin = RenderOrigin::new(16_000.0, 0.0, 0.0).unwrap();
        // Car at x = 16025, i.e. 25 m from the rebased origin.
        state.snapshot.entities[0].position.x = 16_025.0;
        state.snapshot.entities[1].position.x = 16_000.0;

        let frame = chase_frame_for(&state, 1280.0, 720.0, origin).expect("chase frame");
        assert!(frame.eye.length() < 200.0, "{:?}", frame.eye);

        let view = view_with(frame, 1280.0, 720.0);
        let pbr = pbr_frame_for(&state, &view).expect("entity PBR frame");
        assert_eq!(2, pbr.draws.len());

        let target = WorldPosition::new(16_025.0, 0.5, 100.0).unwrap();
        let expected_translation = origin.relative_f32(target) - frame.eye;
        // Sorted order is a-prop then b-car.
        assert!(
            (pbr.draws[1].model.w_axis.truncate() - expected_translation).length() < 1e-4,
            "{:?} != {expected_translation:?}",
            pbr.draws[1].model.w_axis
        );
        assert!(pbr.draws.iter().all(|draw| draw.model.is_finite()));
    }

    #[test]
    fn orbit_and_missing_chase_target_fall_back_to_the_space_camera() {
        let orbit = entity_snapshot(RenderCameraMode::Orbit);
        assert!(chase_frame_for(&orbit, 800.0, 600.0, RenderOrigin::ZERO).is_none());

        let camera = camera_following_player(&orbit, 800.0, 600.0);
        let view = ViewDescription::new(camera, 800, 600);
        let pbr = pbr_frame_for(&orbit, &view).expect("orbit fallback still draws entities");
        assert_eq!(2, pbr.draws.len());

        let mut missing = entity_snapshot(RenderCameraMode::Chase);
        missing.snapshot.camera.as_mut().unwrap().target_id = Some("nope".to_string());
        assert!(chase_frame_for(&missing, 800.0, 600.0, RenderOrigin::ZERO).is_none());
        assert!(pbr_frame_for(&missing, &view).is_some());
    }

    #[test]
    fn snapshots_without_entities_keep_the_legacy_frame_path() {
        let state = fixture_state();
        assert!(visual_entities(&state).is_empty());
        let camera = camera_following_player(&state, 800.0, 600.0);
        let view = ViewDescription::new(camera, 800, 600);
        assert!(pbr_frame_for(&state, &view).is_none());
    }

    fn identity_palette() -> Vec<f64> {
        let mut palette = Vec::with_capacity(32);
        for _ in 0..2 {
            palette.extend_from_slice(&[
                1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0,
            ]);
        }
        palette
    }

    fn skinned_entity(id: &str) -> RenderSkinnedEntity {
        RenderSkinnedEntity {
            id: id.to_string(),
            mesh: oncraft_protocol::RenderSkinnedMeshKind::Bar,
            position: RenderVector3 {
                x: 25.0,
                y: 0.0,
                z: 100.0,
            },
            rotation: RenderVector3 {
                x: 0.0,
                y: std::f64::consts::FRAC_PI_2,
                z: 0.0,
            },
            scale: RenderVector3 {
                x: 1.0,
                y: 2.0,
                z: 1.0,
            },
            base_color: RenderColor {
                r: 0.2,
                g: 0.9,
                b: 0.4,
                a: 1.0,
            },
            metallic: 0.1,
            roughness: 0.35,
            palette: identity_palette(),
        }
    }

    fn skinned_snapshot(entities: Vec<RenderSkinnedEntity>) -> SnapshotState {
        let mut state = entity_snapshot(RenderCameraMode::Chase);
        state.snapshot.skinned_entities = entities;
        state
    }

    #[test]
    fn bar_mesh_is_two_bones_twelve_triangles_with_normalised_weights() {
        let mesh = bar_mesh();
        assert!(mesh.vertices.len() >= 8);
        assert_eq!(12, mesh.triangle_count());
        assert_eq!(BAR_MESH_JOINTS, mesh.joint_count);
        for vertex in &mesh.vertices {
            assert!((vertex.weights.iter().sum::<f32>() - 1.0).abs() < 1e-6);
            let joint = vertex.joint_indices[0];
            assert!(joint < BAR_MESH_JOINTS);
            if vertex.position[1] == 0.0 {
                assert_eq!(0, joint, "base vertices belong to joint 0");
            } else {
                assert_eq!(1, joint, "top vertices belong to joint 1");
            }
        }
    }

    #[test]
    fn skinned_entity_becomes_one_camera_relative_bar_draw() {
        let state = skinned_snapshot(vec![skinned_entity("bar-1")]);
        let frame = chase_frame_for(&state, 1280.0, 720.0, RenderOrigin::ZERO).expect("chase");
        let view = view_with(frame, 1280.0, 720.0);
        let skinned = skinned_frame_for(&state, &view).expect("skinned frame");

        assert_eq!(1, skinned.meshes.len());
        assert_eq!(1, skinned.draws.len());
        assert_eq!(12, skinned.meshes[0].triangle_count());
        let draw = &skinned.draws[0];
        assert_eq!(BAR_MESH_JOINTS as usize, draw.bone_palette.len());
        assert_eq!(Mat4::IDENTITY, draw.bone_palette[0]);

        let expected = RenderOrigin::ZERO
            .relative_f32(WorldPosition::new(25.0, 0.0, 100.0).unwrap())
            - frame.eye;
        assert!(
            (draw.model.w_axis.truncate() - expected).length() < 1e-4,
            "{:?} != {expected:?}",
            draw.model.w_axis
        );
        assert!((draw.material.base_color[3] - 1.0).abs() < 1e-6);
        assert!((draw.material.metallic - 0.1).abs() < 1e-6);
        assert!(draw.model.is_finite());
    }

    #[test]
    fn invalid_palettes_are_skipped_without_panicking() {
        let short = RenderSkinnedEntity {
            palette: vec![1.0, 0.0, 0.0],
            ..skinned_entity("short")
        };
        let non_finite = RenderSkinnedEntity {
            palette: {
                let mut palette = identity_palette();
                palette[3] = f64::NAN;
                palette
            },
            ..skinned_entity("nan")
        };
        let valid = skinned_entity("valid");

        let state = skinned_snapshot(vec![short, non_finite, valid]);
        let frame = chase_frame_for(&state, 1280.0, 720.0, RenderOrigin::ZERO).expect("chase");
        let view = view_with(frame, 1280.0, 720.0);
        let skinned = skinned_frame_for(&state, &view).expect("one valid draw survives");
        assert_eq!(1, skinned.draws.len());
        assert_eq!(2, skinned.draws[0].bone_palette.len());

        let only_invalid = skinned_snapshot(vec![RenderSkinnedEntity {
            palette: Vec::new(),
            ..skinned_entity("empty")
        }]);
        assert!(skinned_frame_for(&only_invalid, &view).is_none());
    }

    #[test]
    fn capsule_entity_becomes_a_two_bone_capsule_draw() {
        let capsule = RenderSkinnedEntity {
            mesh: RenderSkinnedMeshKind::Capsule,
            ..skinned_entity("capsule-1")
        };
        let state = skinned_snapshot(vec![capsule]);
        let frame = chase_frame_for(&state, 1280.0, 720.0, RenderOrigin::ZERO).expect("chase");
        let view = view_with(frame, 1280.0, 720.0);
        let skinned = skinned_frame_for(&state, &view).expect("capsule frame");

        assert_eq!(1, skinned.meshes.len());
        assert_eq!(1, skinned.draws.len());
        assert_eq!(CAPSULE_MESH_JOINTS, skinned.meshes[0].joint_count);
        assert!(skinned.meshes[0].triangle_count() >= 12);
        assert_eq!(0, skinned.draws[0].mesh.index());
        assert_eq!(2, skinned.draws[0].bone_palette.len());
        assert!(skinned.draws[0].model.is_finite());

        let expected = capsule_mesh();
        assert_eq!(expected, skinned.meshes[0]);
    }

    #[test]
    fn mixed_bar_and_capsule_upload_two_meshes_in_first_use_order() {
        let bar = skinned_entity("bar-1");
        let capsule = RenderSkinnedEntity {
            mesh: RenderSkinnedMeshKind::Capsule,
            ..skinned_entity("capsule-1")
        };
        let state = skinned_snapshot(vec![bar, capsule]);
        let frame = chase_frame_for(&state, 1280.0, 720.0, RenderOrigin::ZERO).expect("chase");
        let view = view_with(frame, 1280.0, 720.0);
        let skinned = skinned_frame_for(&state, &view).expect("mixed frame");

        assert_eq!(2, skinned.meshes.len());
        assert_eq!(2, skinned.draws.len());
        assert_eq!(0, skinned.draws[0].mesh.index());
        assert_eq!(1, skinned.draws[1].mesh.index());
        assert_eq!(bar_mesh(), skinned.meshes[0]);
        assert_eq!(capsule_mesh(), skinned.meshes[1]);
    }

    #[test]
    fn json_and_binary_skinned_fixtures_build_the_same_frame() {
        let fixtures = PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
        let json_line = std::fs::read_to_string(fixtures.join("skinned-snapshot-v1.json"))
            .expect("skinned JSON fixture");
        let RenderServerMessage::Snapshot(from_json) =
            decode_server_line(json_line.trim_end()).expect("JSON skinned fixture")
        else {
            panic!("skinned JSON fixture must be a snapshot");
        };

        let bytes = std::fs::read(fixtures.join("skinned-envelope-v2.bin"))
            .expect("skinned binary fixture");
        let envelope = decode_frame(&bytes).expect("skinned envelope frame");
        let EnvelopePayload::Snapshot(from_bin) =
            payload_from_envelope(&envelope).expect("skinned envelope payload")
        else {
            panic!("skinned binary fixture must be a snapshot");
        };

        assert_eq!(from_json.skinned_entities, from_bin.skinned_entities);
        assert_eq!(2, from_json.skinned_entities.len());

        let mut json_state = entity_snapshot(RenderCameraMode::Chase);
        json_state.snapshot.skinned_entities = from_json.skinned_entities.clone();
        let mut bin_state = entity_snapshot(RenderCameraMode::Chase);
        bin_state.snapshot.skinned_entities = from_bin.skinned_entities;
        let frame = chase_frame_for(&json_state, 1280.0, 720.0, RenderOrigin::ZERO).expect("chase");
        let view = view_with(frame, 1280.0, 720.0);

        let json_frame = skinned_frame_for(&json_state, &view);
        let bin_frame = skinned_frame_for(&bin_state, &view);
        assert_eq!(json_frame, bin_frame);
        assert_eq!(2, json_frame.expect("skinned frame").meshes.len());
    }

    #[test]
    fn empty_skinned_channel_keeps_the_old_frame_path() {
        let state = fixture_state();
        let camera = camera_following_player(&state, 800.0, 600.0);
        let view = ViewDescription::new(camera, 800, 600);
        assert!(skinned_frame_for(&state, &view).is_none());
    }

    #[test]
    fn flat_palette_rejects_bad_length_and_non_finite_values() {
        assert!(palette_from_flat_doubles(&[]).is_err());
        assert!(palette_from_flat_doubles(&[1.0; 15]).is_err());
        assert!(palette_from_flat_doubles(&[f64::INFINITY; 16]).is_err());
        let matrices = palette_from_flat_doubles(&identity_palette()).expect("identity palette");
        assert_eq!(2, matrices.len());
        assert_eq!(Mat4::IDENTITY, matrices[0]);
    }

    fn model_instance_state(instances: Vec<RenderModelInstance>) -> SnapshotState {
        let mut state = entity_snapshot(RenderCameraMode::Chase);
        state.snapshot.model_instances = instances;
        state
    }

    #[test]
    fn model_instance_frame_resolves_shader_material_id_from_registry() {
        let mut registry = crate::shader_material_registry::ShaderMaterialRegistry::new();
        let doc: crate::shader_materials::ShaderMaterialDocument = serde_json::from_str(r#"{
            "format":"oncraft.shader-material","version":1,"name":"m","abi":"model","blend":"opaque",
            "wgsl":"struct Frame{view_proj:mat4x4<f32>};@group(0)@binding(0)var<uniform> frame:Frame;@group(1)@binding(0)var base_texture:texture_2d<f32>;@group(1)@binding(1)var base_sampler:sampler;@group(1)@binding(10)var<uniform> material_params:array<vec4<f32>,4>;struct VsIn{@location(0)position:vec3<f32>,@location(2)uv:vec2<f32>};@vertex fn vs_main(input:VsIn)->@builtin(position) vec4<f32>{return frame.view_proj*vec4<f32>(input.position,1.0);} @fragment fn fs_main()->@location(0) vec4<f32>{return material_params[0];}"
        }"#).expect("doc");
        registry.register_document("mat_a", &doc).expect("register");

        let view = flat_view(1280.0, 720.0);
        let state = model_instance_state(vec![RenderModelInstance {
            id: "ship-1".to_string(),
            model_id: "frigate".to_string(),
            position: RenderVector3 {
                x: 16_003.0,
                y: 1.0,
                z: -7.0,
            },
            rotation: RenderVector3::default(),
            scale: RenderVector3 {
                x: 1.0,
                y: 1.0,
                z: 1.0,
            },
            tint: None,
            emissive: None,
            layer: None,
            clip: None,
            clip_time: None,
            next_clip: None,
            next_clip_time: None,
            blend_weight: None,
            attachments: vec![],
            shader_material_id: Some("mat_a".to_string()),
        }]);
        let frame =
            model_instance_frame_for_with_registry(&state, &view, Some(&registry)).expect("frame");
        assert!(frame.instances[0].custom_shader.is_some());

        let unresolved =
            model_instance_frame_for_with_registry(&state, &view, None).expect("frame");
        assert!(unresolved.instances[0].custom_shader.is_none());

        let mut unknown_state = state.clone();
        unknown_state.snapshot.model_instances[0].shader_material_id = Some("missing".to_string());
        let unknown =
            model_instance_frame_for_with_registry(&unknown_state, &view, Some(&registry))
                .expect("frame");
        assert!(unknown.instances[0].custom_shader.is_none());
    }

    #[test]
    fn snapshot_model_instances_for_resolves_shader_material_id_from_registry() {
        let mut registry = crate::shader_material_registry::ShaderMaterialRegistry::new();
        let doc: crate::shader_materials::ShaderMaterialDocument = serde_json::from_str(r#"{
            "format":"oncraft.shader-material","version":1,"name":"m","abi":"model","blend":"opaque",
            "wgsl":"struct Frame{view_proj:mat4x4<f32>};@group(0)@binding(0)var<uniform> frame:Frame;@group(1)@binding(0)var base_texture:texture_2d<f32>;@group(1)@binding(1)var base_sampler:sampler;@group(1)@binding(10)var<uniform> material_params:array<vec4<f32>,4>;struct VsIn{@location(0)position:vec3<f32>,@location(2)uv:vec2<f32>};@vertex fn vs_main(input:VsIn)->@builtin(position) vec4<f32>{return frame.view_proj*vec4<f32>(input.position,1.0);} @fragment fn fs_main()->@location(0) vec4<f32>{return material_params[0];}"
        }"#).expect("doc");
        registry.register_document("mat_a", &doc).expect("register");

        let view = flat_view(1280.0, 720.0);
        let state = model_instance_state(vec![RenderModelInstance {
            id: "ship-1".to_string(),
            model_id: "frigate".to_string(),
            position: RenderVector3 {
                x: 16_003.0,
                y: 1.0,
                z: -7.0,
            },
            rotation: RenderVector3::default(),
            scale: RenderVector3 {
                x: 1.0,
                y: 1.0,
                z: 1.0,
            },
            tint: None,
            emissive: None,
            layer: None,
            clip: None,
            clip_time: None,
            next_clip: None,
            next_clip_time: None,
            blend_weight: None,
            attachments: vec![],
            shader_material_id: Some("mat_a".to_string()),
        }]);

        let frame = snapshot_model_instances_for_with_registry(&state, &view, Some(&registry))
            .expect("frame");
        assert!(frame.instances[0].draw.custom_shader.is_some());

        let unresolved =
            snapshot_model_instances_for_with_registry(&state, &view, None).expect("frame");
        assert!(unresolved.instances[0].draw.custom_shader.is_none());
    }

    #[test]
    fn model_instances_use_the_entity_transform_convention() {
        let origin = RenderOrigin::new(16_000.0, 0.0, 0.0).unwrap();
        let state = model_instance_state(vec![RenderModelInstance {
            id: "ship-1".to_string(),
            model_id: "frigate".to_string(),
            position: RenderVector3 {
                x: 16_003.0,
                y: 1.0,
                z: -7.0,
            },
            rotation: RenderVector3 {
                x: 0.0,
                y: std::f64::consts::FRAC_PI_2,
                z: 0.0,
            },
            scale: RenderVector3 {
                x: 2.0,
                y: 2.0,
                z: 2.0,
            },
            tint: Some(RenderColor {
                r: 0.5,
                g: 0.25,
                b: 1.0,
                a: 0.75,
            }),
            emissive: Some(RenderColor {
                r: 0.1,
                g: 0.2,
                b: 0.3,
                a: 1.0,
            }),
            layer: Some("ships".to_string()),
            clip: None,
            clip_time: None,
            next_clip: None,
            next_clip_time: None,
            blend_weight: None,
            attachments: Vec::new(),
            shader_material_id: None,
        }]);
        // Keep the snapshot camera target present.
        let frame = chase_frame_for(&state, 1280.0, 720.0, origin).expect("chase");
        let view = view_with(frame, 1280.0, 720.0);
        let used = camera_frame_for_view(&view).expect("camera frame");
        let instances = model_instance_frame_for(&state, &view).expect("instance frame");
        assert_eq!(1, instances.instances.len());
        let draw = &instances.instances[0];
        assert_eq!("ship-1", draw.id);
        assert_eq!("frigate", draw.model_id);

        let relative = Vec3::new(
            (16_003.0 - used.render_origin.x) as f32,
            (1.0 - used.render_origin.y) as f32,
            (-7.0 - used.render_origin.z) as f32,
        );
        let expected = used.render_model(Mat4::from_scale_rotation_translation(
            Vec3::splat(2.0),
            Quat::from_euler(EulerRot::YXZ, std::f32::consts::FRAC_PI_2, 0.0, 0.0),
            relative,
        ));
        assert!(
            (draw.model.w_axis.truncate() - expected.w_axis.truncate()).length() < 1e-4,
            "{:?} != {:?}",
            draw.model.w_axis,
            expected.w_axis
        );
        assert!((draw.tint[0] - srgb_to_linear_channel(0.5)).abs() < 1e-6);
        assert!((draw.tint[1] - srgb_to_linear_channel(0.25)).abs() < 1e-6);
        assert_eq!(0.75, draw.tint[3]);
        assert_eq!([0.1, 0.2, 0.3], draw.emissive);

        // An absent channel keeps the legacy frame path.
        let empty = model_instance_state(Vec::new());
        assert!(model_instance_frame_for(&empty, &view).is_none());
    }

    #[test]
    fn non_finite_model_instances_are_skipped_without_failing_the_frame() {
        let mut state = model_instance_state(vec![RenderModelInstance {
            id: "bad".to_string(),
            model_id: "rock".to_string(),
            position: RenderVector3 {
                x: f64::NAN,
                y: 0.0,
                z: 0.0,
            },
            rotation: RenderVector3::default(),
            scale: RenderVector3 {
                x: 1.0,
                y: 1.0,
                z: 1.0,
            },
            tint: None,
            emissive: None,
            layer: None,
            clip: None,
            clip_time: None,
            next_clip: None,
            next_clip_time: None,
            blend_weight: None,
            attachments: Vec::new(),
            shader_material_id: None,
        }]);
        let frame = chase_frame_for(&state, 800.0, 600.0, RenderOrigin::ZERO).expect("chase");
        let view = view_with(frame, 800.0, 600.0);
        assert!(model_instance_frame_for(&state, &view).is_none());

        let mut good = state.snapshot.model_instances[0].clone();
        good.id = "good".to_string();
        good.position.x = 1.0;
        state.snapshot.model_instances.push(good);
        let instances = model_instance_frame_for(&state, &view).expect("one valid instance");
        assert_eq!(1, instances.instances.len());
        assert_eq!("good", instances.instances[0].id);
    }

    #[test]
    fn rpg_viewmodel_builds_six_camera_relative_draws_and_clamps_inputs() {
        let frame = CameraFrame::from_look_at(
            Vec3::new(1.0, 2.0, 3.0),
            Vec3::new(1.0, 2.0, 4.0),
            1.0,
            0.1,
            100.0,
            1280.0,
            720.0,
        )
        .expect("camera frame");

        let rest = rpg_viewmodel_draws(&frame, 0.0, 0.0);
        assert_eq!(6, rest.len());
        assert!(rest[..5].iter().all(|draw| draw.mesh == PbrMesh::Cube));
        assert_eq!(PbrMesh::Sphere, rest[5].mesh);
        assert!(rest.iter().all(|draw| draw.model.is_finite()));
        // Camera-relative: every draw sits close to the eye.
        assert!(rest
            .iter()
            .all(|draw| draw.model.w_axis.truncate().length() < 2.0));
        assert_eq!([0.0, 0.0, 0.0], rest[5].material.emissive);

        // Swing changes the blade pose; flash grows and lights the focus crystal.
        let swung = rpg_viewmodel_draws(&frame, 1.0, 1.0);
        assert!(swung[0].model != rest[0].model, "swing must move the blade");
        assert!(swung[5].material.emissive[0] > 2.0);
        assert!(
            swung[5].model.x_axis.truncate().length() > rest[5].model.x_axis.truncate().length(),
            "spell flash must grow the focus crystal"
        );

        // Out-of-range and non-finite inputs clamp instead of producing NaNs.
        assert_eq!(rest, rpg_viewmodel_draws(&frame, f32::NAN, -1.0));
        assert_eq!(swung, rpg_viewmodel_draws(&frame, 2.0, 3.0));
    }

    fn particle_test_library() -> ParticlePresetLibrary {
        let mut library = ParticlePresetLibrary::new();
        library
            .insert_json(
                r#"{
                    "schema": "oncraft.particle-preset",
                    "version": 1,
                    "id": "thruster",
                    "capacity": 32,
                    "lifetime": { "min": 4.0, "max": 5.0 },
                    "rate": 20.0,
                    "speed": { "min": 1.0, "max": 2.0 },
                    "sizeCurve": [
                        { "t": 0.0, "value": 0.25 },
                        { "t": 1.0, "value": 0.0 }
                    ],
                    "colorStart": [1.0, 0.8, 0.4, 1.0],
                    "colorEnd": [0.5, 0.1, 0.05, 0.0],
                    "atlas": { "columns": 2, "rows": 2 }
                }"#,
            )
            .expect("thruster preset");
        library
            .insert_json(
                r#"{
                    "schema": "oncraft.particle-preset",
                    "version": 1,
                    "id": "smoke",
                    "capacity": 8,
                    "lifetime": { "min": 1.5, "max": 2.5 },
                    "rate": 4.0,
                    "speed": { "min": 0.5, "max": 0.5 },
                    "sizeCurve": [
                        { "t": 0.0, "value": 0.5 },
                        { "t": 1.0, "value": 0.0 }
                    ],
                    "colorStart": [0.5, 0.5, 0.5, 1.0],
                    "colorEnd": [0.5, 0.5, 0.5, 0.0]
                }"#,
            )
            .expect("smoke preset");
        library
    }

    fn test_emitter(
        id: &str,
        preset_id: &str,
        seed: i64,
        age_seconds: f64,
    ) -> RenderParticleEmitter {
        RenderParticleEmitter {
            id: id.to_string(),
            preset_id: preset_id.to_string(),
            seed,
            age_seconds,
            position: RenderVector3 {
                x: 10.0,
                y: 2.0,
                z: -3.0,
            },
            rotation: RenderVector3::default(),
            attach_id: None,
            attach_bone: None,
            scale: None,
            tint: None,
        }
    }

    fn empty_particle_context<'a>(
        models: &'a [LoadedNamedModel],
        playbacks: &'a BTreeMap<String, AnimationPlayback>,
        attachments: &'a [LoadedBoneAttachment],
    ) -> ParticleAttachmentContext<'a> {
        ParticleAttachmentContext {
            models,
            model_playbacks: playbacks,
            model_scene: None,
            model_scene_playback: None,
            attachments,
        }
    }

    fn flat_view(width: f32, height: f32) -> ViewDescription {
        let camera = CameraView {
            view_width: width,
            view_height: height,
            ..CameraView::default()
        };
        ViewDescription::new(camera, width as u32, height as u32)
    }

    #[test]
    fn particle_frame_requires_emitters_presets_and_known_presets() {
        let mut state = entity_snapshot(RenderCameraMode::Orbit);
        let view = flat_view(800.0, 600.0);
        let models = Vec::new();
        let playbacks = BTreeMap::new();
        let attachments = Vec::new();
        let context = empty_particle_context(&models, &playbacks, &attachments);
        let presets = particle_test_library();

        assert!(particle_frame_for(
            &state.snapshot,
            &presets,
            7,
            &view,
            &context,
            ParticleLod::High
        )
        .is_none());

        state.snapshot.particle_emitters = vec![test_emitter("p", "thruster", 1, 1.0)];
        assert!(particle_frame_for(
            &state.snapshot,
            &ParticlePresetLibrary::new(),
            7,
            &view,
            &context,
            ParticleLod::High
        )
        .is_none());

        state.snapshot.particle_emitters = vec![test_emitter("p", "unknown", 1, 1.0)];
        assert!(particle_frame_for(
            &state.snapshot,
            &presets,
            7,
            &view,
            &context,
            ParticleLod::High
        )
        .is_none());

        state.snapshot.particle_emitters = vec![test_emitter("p", "thruster", 1, -1.0)];
        assert!(particle_frame_for(
            &state.snapshot,
            &presets,
            7,
            &view,
            &context,
            ParticleLod::High
        )
        .is_none());
    }

    #[test]
    fn particle_frame_is_deterministic_seeded_and_lod_limited() {
        let mut state = entity_snapshot(RenderCameraMode::Orbit);
        state.snapshot.tick = 120;
        state.snapshot.particle_emitters = vec![test_emitter("p", "thruster", 42, 1.0)];
        let view = flat_view(800.0, 600.0);
        let models = Vec::new();
        let playbacks = BTreeMap::new();
        let attachments = Vec::new();
        let context = empty_particle_context(&models, &playbacks, &attachments);
        let presets = particle_test_library();

        let first = particle_frame_for(
            &state.snapshot,
            &presets,
            120,
            &view,
            &context,
            ParticleLod::High,
        )
        .expect("particle frame");
        let second = particle_frame_for(
            &state.snapshot,
            &presets,
            120,
            &view,
            &context,
            ParticleLod::High,
        )
        .expect("particle frame");
        assert_eq!(first, second);

        assert_eq!(1, first.emitters.len());
        let emitter = &first.emitters[0];
        assert_eq!(32, emitter.capacity);
        assert!(emitter.particles.len() > 8);
        assert!(emitter.particles.len() <= 32);
        assert!(emitter.texture.is_some());
        assert_eq!(2, emitter.texture_columns);
        assert_eq!(2, emitter.texture_rows);
        assert!(emitter
            .particles
            .iter()
            .all(|particle| particle.texture_index < 4));

        let mut reseeded = state.snapshot.clone();
        reseeded.particle_emitters[0].seed = 43;
        let other_seed =
            particle_frame_for(&reseeded, &presets, 120, &view, &context, ParticleLod::High)
                .expect("particle frame");
        assert_ne!(first, other_seed);

        let later_tick = particle_frame_for(
            &state.snapshot,
            &presets,
            121,
            &view,
            &context,
            ParticleLod::High,
        )
        .expect("particle frame");
        assert_ne!(first, later_tick);

        let low = particle_frame_for(
            &state.snapshot,
            &presets,
            120,
            &view,
            &context,
            ParticleLod::Low,
        )
        .expect("low lod frame");
        assert_eq!(8, low.emitters[0].capacity);
        assert!(low.emitters[0].particles.len() <= 8);
        assert!(low.emitters[0].particles.len() < first.emitters[0].particles.len());
    }

    #[test]
    fn particle_frame_uses_render_origin_and_subtracts_custom_camera_eye() {
        let mut state = entity_snapshot(RenderCameraMode::Orbit);
        let mut emitter = test_emitter("p", "smoke", 9, 0.75);
        emitter.position = RenderVector3 {
            x: 20.0,
            y: 3.0,
            z: -4.0,
        };
        state.snapshot.particle_emitters = vec![emitter];
        let models = Vec::new();
        let playbacks = BTreeMap::new();
        let attachments = Vec::new();
        let context = empty_particle_context(&models, &playbacks, &attachments);
        let presets = particle_test_library();

        let base_view = flat_view(800.0, 600.0);
        let base = particle_frame_for(
            &state.snapshot,
            &presets,
            30,
            &base_view,
            &context,
            ParticleLod::High,
        )
        .expect("base frame");
        assert!(!base.emitters[0].particles.is_empty());

        let origin = RenderOrigin::new(5.0, 1.0, -2.0).expect("origin");
        let origin_view = flat_view(800.0, 600.0).with_render_origin(origin);
        let shifted = particle_frame_for(
            &state.snapshot,
            &presets,
            30,
            &origin_view,
            &context,
            ParticleLod::High,
        )
        .expect("shifted frame");
        assert_eq!(
            base.emitters[0].particles.len(),
            shifted.emitters[0].particles.len()
        );
        for (before, after) in base.emitters[0]
            .particles
            .iter()
            .zip(&shifted.emitters[0].particles)
        {
            assert!((after.position[0] - (before.position[0] - 5.0)).abs() < 1e-4);
            assert!((after.position[1] - (before.position[1] - 1.0)).abs() < 1e-4);
            assert!((after.position[2] - (before.position[2] + 2.0)).abs() < 1e-4);
        }

        let eye = Vec3::new(2.0, 3.0, 4.0);
        let camera_frame = CameraFrame::from_look_at(
            eye,
            eye + Vec3::new(0.0, 0.0, 10.0),
            CAMERA_FOV_Y,
            CAMERA_NEAR,
            CAMERA_FAR,
            800.0,
            600.0,
        )
        .expect("camera");
        let custom_view = flat_view(800.0, 600.0).with_camera_frame(camera_frame);
        let custom = particle_frame_for(
            &state.snapshot,
            &presets,
            30,
            &custom_view,
            &context,
            ParticleLod::High,
        )
        .expect("custom frame");
        for (before, after) in base.emitters[0]
            .particles
            .iter()
            .zip(&custom.emitters[0].particles)
        {
            assert!((after.position[0] - (before.position[0] - eye.x)).abs() < 1e-4);
            assert!((after.position[1] - (before.position[1] - eye.y)).abs() < 1e-4);
            assert!((after.position[2] - (before.position[2] - eye.z)).abs() < 1e-4);
        }
    }

    #[test]
    fn particle_emitter_attaches_to_entity_with_local_transform() {
        let mut state = entity_snapshot(RenderCameraMode::Orbit);
        let entity = state
            .snapshot
            .entities
            .iter_mut()
            .find(|entity| entity.id == "b-car")
            .expect("car entity");
        entity.position = RenderVector3 {
            x: 25.0,
            y: 0.5,
            z: 100.0,
        };
        entity.rotation = RenderVector3 {
            x: 0.0,
            y: std::f64::consts::FRAC_PI_2,
            z: 0.0,
        };
        entity.scale = RenderVector3 {
            x: 2.0,
            y: 2.0,
            z: 2.0,
        };

        let local = RenderVector3 {
            x: 1.0,
            y: 0.0,
            z: 0.0,
        };
        let mut attached = test_emitter("p", "thruster", 3, 0.0);
        attached.position = local;
        attached.attach_id = Some("b-car".to_string());
        state.snapshot.particle_emitters = vec![attached];

        let world = Vec3::new(25.0, 0.5, 100.0)
            + Quat::from_euler(EulerRot::YXZ, std::f32::consts::FRAC_PI_2, 0.0, 0.0)
                * (Vec3::new(local.x as f32, local.y as f32, local.z as f32) * 2.0);
        let models = Vec::new();
        let playbacks = BTreeMap::new();
        let attachments = Vec::new();
        let context = empty_particle_context(&models, &playbacks, &attachments);
        let presets = particle_test_library();
        let view = flat_view(800.0, 600.0);

        let attached_frame = particle_frame_for(
            &state.snapshot,
            &presets,
            7,
            &view,
            &context,
            ParticleLod::High,
        )
        .expect("attached frame");
        assert_eq!(1, attached_frame.emitters[0].particles.len());
        let actual = attached_frame.emitters[0].particles[0].position;
        assert!(
            (actual[0] - world.x).abs() < 1e-4,
            "{actual:?} != {world:?}"
        );
        assert!(
            (actual[1] - world.y).abs() < 1e-4,
            "{actual:?} != {world:?}"
        );
        assert!(
            (actual[2] - world.z).abs() < 1e-4,
            "{actual:?} != {world:?}"
        );

        // Unknown ids and bones on plain entities fail; unresolved emitters
        // are dropped without failing resolvable siblings.
        let mut unknown = test_emitter("missing", "thruster", 3, 0.0);
        unknown.attach_id = Some("does-not-exist".to_string());
        let mut bone_on_entity = test_emitter("bone", "thruster", 3, 0.0);
        bone_on_entity.attach_id = Some("b-car".to_string());
        bone_on_entity.attach_bone = Some("hand".to_string());
        state.snapshot.particle_emitters = vec![bone_on_entity, unknown];
        assert!(particle_frame_for(
            &state.snapshot,
            &presets,
            7,
            &view,
            &context,
            ParticleLod::High
        )
        .is_none());

        let mut valid = test_emitter("valid", "thruster", 3, 0.0);
        valid.attach_id = Some("b-car".to_string());
        let mut unresolved = test_emitter("missing", "thruster", 3, 0.0);
        unresolved.attach_id = Some("does-not-exist".to_string());
        state.snapshot.particle_emitters = vec![valid, unresolved];
        let mixed = particle_frame_for(
            &state.snapshot,
            &presets,
            7,
            &view,
            &context,
            ParticleLod::High,
        )
        .expect("one resolvable emitter");
        assert_eq!(1, mixed.emitters.len());
        assert_eq!(1, mixed.emitters[0].particles.len());
    }

    #[test]
    fn particle_emitter_follows_animated_scene_bone_and_attachment() {
        let path = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../../fixtures/model-scene/skinned-hero.glb");
        let scene = crate::model_scene::load_model_scene(&path).expect("skinned fixture");
        let animation = scene.animation.as_ref().expect("animation");
        let node = animation.node_index("hand").expect("hand bone");
        let attachments = crate::model_scene::load_bone_attachments(
            &[crate::model_scene::BoneAttachmentSpec {
                bone: "hand".to_string(),
                path: path.clone(),
            }],
            Some(animation),
        )
        .expect("attachment");
        let mut playback = AnimationPlayback::new(animation, Some("wave")).expect("wave clip");
        playback.toggle_loop();
        let models: Vec<LoadedNamedModel> = Vec::new();
        let playbacks: BTreeMap<String, AnimationPlayback> = BTreeMap::new();
        let presets = particle_test_library();
        let view = flat_view(800.0, 600.0);
        let mut state = entity_snapshot(RenderCameraMode::Orbit);
        let mut emitter = test_emitter("p", "thruster", 11, 0.0);
        emitter.position = RenderVector3::default();
        emitter.attach_id = Some("model-scene".to_string());
        emitter.attach_bone = Some("hand".to_string());
        state.snapshot.particle_emitters = vec![emitter];

        let actual = {
            let context = ParticleAttachmentContext {
                models: &models,
                model_playbacks: &playbacks,
                model_scene: Some(&scene),
                model_scene_playback: Some(&playback),
                attachments: &attachments,
            };
            let frame = particle_frame_for(
                &state.snapshot,
                &presets,
                7,
                &view,
                &context,
                ParticleLod::High,
            )
            .expect("bone emitter");
            let actual = frame.emitters[0].particles[0].position;
            let expected = playback.world_matrices(animation)[node].w_axis.truncate();
            assert!(
                (actual[0] - expected.x).abs() < 1e-4,
                "actual={actual:?} expected={expected:?}"
            );
            assert!(
                (actual[1] - expected.y).abs() < 1e-4,
                "actual={actual:?} expected={expected:?}"
            );
            assert!(
                (actual[2] - expected.z).abs() < 1e-4,
                "actual={actual:?} expected={expected:?}"
            );

            // The `--attach` model id resolves to the same animated bone.
            let mut attached_emitter = test_emitter("p", "thruster", 11, 0.0);
            attached_emitter.position = RenderVector3::default();
            attached_emitter.attach_id = Some("attach:0".to_string());
            state.snapshot.particle_emitters = vec![attached_emitter];
            let attached_frame = particle_frame_for(
                &state.snapshot,
                &presets,
                7,
                &view,
                &context,
                ParticleLod::High,
            )
            .expect("attachment emitter");
            let attached_pos = attached_frame.emitters[0].particles[0].position;
            assert!((attached_pos[0] - expected.x).abs() < 1e-4);
            assert!((attached_pos[1] - expected.y).abs() < 1e-4);
            assert!((attached_pos[2] - expected.z).abs() < 1e-4);

            // A bone name that does not match the attachment fails resolution.
            let mut wrong_bone = test_emitter("p", "thruster", 11, 0.0);
            wrong_bone.position = RenderVector3::default();
            wrong_bone.attach_id = Some("attach:0".to_string());
            wrong_bone.attach_bone = Some("not-a-bone".to_string());
            state.snapshot.particle_emitters = vec![wrong_bone];
            assert!(particle_frame_for(
                &state.snapshot,
                &presets,
                7,
                &view,
                &context,
                ParticleLod::High
            )
            .is_none());
            actual
        };

        // Advancing the clip moves the hand bone and the emitter with it.
        playback.advance(0.5);
        let context = ParticleAttachmentContext {
            models: &models,
            model_playbacks: &playbacks,
            model_scene: Some(&scene),
            model_scene_playback: Some(&playback),
            attachments: &attachments,
        };
        let mut emitter = test_emitter("p", "thruster", 11, 0.0);
        emitter.position = RenderVector3::default();
        emitter.attach_id = Some("model-scene".to_string());
        emitter.attach_bone = Some("hand".to_string());
        state.snapshot.particle_emitters = vec![emitter];
        let moved = particle_frame_for(
            &state.snapshot,
            &presets,
            7,
            &view,
            &context,
            ParticleLod::High,
        )
        .expect("moved bone emitter");
        let moved_pos = moved.emitters[0].particles[0].position;
        let moved_expected = playback.world_matrices(animation)[node].w_axis.truncate();
        assert!((moved_pos[1] - moved_expected.y).abs() < 1e-4);
        assert!(
            (moved_pos[1] - actual[1]).abs() > 1e-3,
            "hand bone should move mid-clip"
        );
    }

    #[test]
    fn particle_emitter_follows_model_instance_bone() {
        let path = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../../fixtures/model-scene/skinned-hero.glb");
        let loaded = crate::model_scene::load_model_scene(&path).expect("skinned fixture");
        let models = vec![LoadedNamedModel {
            id: "hero".to_string(),
            loaded,
        }];
        let animation = models[0].loaded.animation.as_ref().expect("animation");
        let node = animation.node_index("hand").expect("hand bone");
        let mut playback = AnimationPlayback::new(animation, Some("wave")).expect("wave clip");
        playback.toggle_loop();
        let bone = playback.world_matrices(animation)[node];
        let mut playbacks = BTreeMap::new();
        playbacks.insert("hero".to_string(), playback);

        let mut state = entity_snapshot(RenderCameraMode::Orbit);
        state.snapshot.model_instances = vec![RenderModelInstance {
            id: "inst-1".to_string(),
            model_id: "hero".to_string(),
            position: RenderVector3 {
                x: 10.0,
                y: 20.0,
                z: 30.0,
            },
            rotation: RenderVector3::default(),
            scale: RenderVector3 {
                x: 1.0,
                y: 1.0,
                z: 1.0,
            },
            tint: None,
            emissive: None,
            layer: None,
            clip: None,
            clip_time: None,
            next_clip: None,
            next_clip_time: None,
            blend_weight: None,
            attachments: Vec::new(),
            shader_material_id: None,
        }];
        let mut emitter = test_emitter("p", "thruster", 5, 0.0);
        emitter.position = RenderVector3::default();
        emitter.attach_id = Some("inst-1".to_string());
        emitter.attach_bone = Some("hand".to_string());
        state.snapshot.particle_emitters = vec![emitter];

        let presets = particle_test_library();
        let view = flat_view(800.0, 600.0);
        let attachments: Vec<LoadedBoneAttachment> = Vec::new();
        let context = ParticleAttachmentContext {
            models: &models,
            model_playbacks: &playbacks,
            model_scene: None,
            model_scene_playback: None,
            attachments: &attachments,
        };
        let frame = particle_frame_for(
            &state.snapshot,
            &presets,
            7,
            &view,
            &context,
            ParticleLod::High,
        )
        .expect("instance bone emitter");
        let actual = frame.emitters[0].particles[0].position;
        let expected = Vec3::new(10.0, 20.0, 30.0) + bone.w_axis.truncate();
        assert!(
            (actual[0] - expected.x).abs() < 1e-4,
            "actual={actual:?} expected={expected:?} bone={bone:?}"
        );
        assert!(
            (actual[1] - expected.y).abs() < 1e-4,
            "actual={actual:?} expected={expected:?}"
        );
        assert!(
            (actual[2] - expected.z).abs() < 1e-4,
            "actual={actual:?} expected={expected:?}"
        );

        // Without a per-model playback the skinned bone cannot be resolved.
        let no_playbacks = BTreeMap::new();
        let no_playback_context = ParticleAttachmentContext {
            models: &models,
            model_playbacks: &no_playbacks,
            model_scene: None,
            model_scene_playback: None,
            attachments: &attachments,
        };
        assert!(particle_frame_for(
            &state.snapshot,
            &presets,
            7,
            &view,
            &no_playback_context,
            ParticleLod::High
        )
        .is_none());
    }
}
