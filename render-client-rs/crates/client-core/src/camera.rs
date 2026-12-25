//! Камера: только чистая математика, без окна и GPU.
//!
//! Орбитальная камера вращается вокруг точки интереса. Здесь нет ни GLFW,
//! ни winit: положение камеры — функция от состояния, поэтому её можно
//! проверять обычными тестами.
//!
//! Мир трёхмерный: карта `(x, y)` переходит в `(x/10, 0, -y/10)`, как в
//! LWJGL-эталоне. Камера смотрит на точку фокуса под углом, поэтому планеты
//! рисуются сферами, а не экранными кружками.

use std::fmt;

use glam::camera::rh::{proj::directx, view::look_at_mat4};
use glam::{Mat4, Vec3, Vec4};

use crate::world::{RenderOrigin, WorldPosition};

/// Сколько мировых единиц приходится на одну единицу карты.
pub const MAP_TO_WORLD: f32 = 0.1;
/// Высота корабля над плоскостью карты.
pub const SHIP_WORLD_Y: f32 = 0.65;
/// Дистанция камеры при `zoom = 1`.
///
/// 30 мировых единиц — треть карты в поперечнике: планета радиусом 50
/// единиц карты (5 мировых) занимает заметную часть кадра, а корабль
/// остаётся читаемым. Дальше камера отъезжает колесом до 250.
pub const BASE_CAMERA_DISTANCE: f32 = 30.0;
/// Ближе камера не подходит: иначе корабль закрывает весь экран.
pub const MIN_CAMERA_DISTANCE: f32 = 10.0;
/// Дальше камера не отходит: иначе теряется ориентация в системе.
pub const MAX_CAMERA_DISTANCE: f32 = 250.0;
/// Вертикальный угол обзора, как у LWJGL-эталона.
pub const CAMERA_FOV_Y: f32 = std::f32::consts::FRAC_PI_3;
pub const CAMERA_NEAR: f32 = 0.1;
pub const CAMERA_FAR: f32 = 2000.0;
/// Vertical half-extent in world units used for orthographic frames when the
/// caller/snapshot omits `orthoHalfHeight`.
pub const DEFAULT_ORTHO_HALF_HEIGHT: f32 = 10.0;

/// Projection model used to build a [`CameraFrame`].
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum ProjectionKind {
    /// Perspective projection with a vertical field of view.
    #[default]
    Perspective,
    /// Orthographic projection with a fixed vertical half-extent in world
    /// units, retaining the DirectX/WebGPU `[0, 1]` depth range.
    Orthographic,
}

/// Точка карты в мировые координаты (y — вверх).
pub fn world_from_map(x: f32, y: f32) -> Vec3 {
    Vec3::new(x * MAP_TO_WORLD, 0.0, -y * MAP_TO_WORLD)
}

/// Мировая точка обратно в координаты карты.
pub fn map_from_world(point: Vec3) -> (f32, f32) {
    (point.x / MAP_TO_WORLD, -point.z / MAP_TO_WORLD)
}

/// Куда смотрит камера и что видит.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct CameraView {
    /// Точка, вокруг которой вращается камера.
    pub focus_x: f32,
    pub focus_y: f32,
    /// Насколько близко: меньше — дальше от мира.
    pub zoom: f32,
    /// Поворот в радианах.
    pub yaw: f32,
    /// Ширина и высота окна в пикселях; из них считается aspect.
    pub view_width: f32,
    pub view_height: f32,
}

impl Default for CameraView {
    fn default() -> Self {
        Self {
            focus_x: 0.0,
            focus_y: 0.0,
            zoom: 1.0,
            yaw: 0.0,
            view_width: 1920.0,
            view_height: 1080.0,
        }
    }
}

impl CameraView {
    /// Аппроксимация видимой области на плоскости карты.
    ///
    /// Нужна только для совместимости с 2D-кодом и тестами масштаба.
    /// Отсечение кадра считает [`Self::cull_radius`].
    pub fn visible_rect(&self) -> VisibleRect {
        let zoom = if self.zoom > 0.0 { self.zoom } else { 1.0 };
        let half_width = self.view_width * 0.5 / zoom;
        let half_height = self.view_height * 0.5 / zoom;
        VisibleRect {
            min_x: self.focus_x - half_width,
            max_x: self.focus_x + half_width,
            min_y: self.focus_y - half_height,
            max_y: self.focus_y + half_height,
        }
    }

    /// Дистанция орбиты в мировых единицах.
    pub fn distance(&self) -> f32 {
        let zoom = if self.zoom > 0.0 { self.zoom } else { 1.0 };
        (BASE_CAMERA_DISTANCE / zoom).clamp(MIN_CAMERA_DISTANCE, MAX_CAMERA_DISTANCE)
    }

    /// Точка, на которую смотрит камера, в мире.
    pub fn target(&self) -> Vec3 {
        world_from_map(self.focus_x, self.focus_y)
    }

    /// Положение камеры в мире: сзади и сверху от точки фокуса.
    pub fn eye(&self) -> Vec3 {
        let distance = self.distance();
        self.target()
            + Vec3::new(
                self.yaw.sin() * distance,
                0.7 * distance,
                self.yaw.cos() * distance,
            )
    }

    /// Матрица вида.
    pub fn view(&self) -> Mat4 {
        look_at_mat4(self.eye(), self.target(), Vec3::Y)
    }

    fn aspect(&self) -> f32 {
        if self.view_height > 0.0 && self.view_height.is_finite() {
            (self.view_width / self.view_height).max(0.1)
        } else {
            16.0 / 9.0
        }
    }

    /// Матрица мира → clip с глубиной `0..1`, как требует wgpu.
    pub fn view_projection(&self) -> Mat4 {
        directx::perspective(CAMERA_FOV_Y, self.aspect(), CAMERA_NEAR, CAMERA_FAR) * self.view()
    }

    /// Экранная точка (`x` слева, `y` сверху) в точку на плоскости карты.
    ///
    /// Луч идёт из камеры через пиксель и пересекает `y = 0`. Это нужно для
    /// автопилота: клик по земле должен дать координаты именно на карте.
    pub fn ground_from_screen(
        &self,
        x: f32,
        y: f32,
        width: f32,
        height: f32,
    ) -> Option<(f32, f32)> {
        if width <= 0.0 || height <= 0.0 || !width.is_finite() || !height.is_finite() {
            return None;
        }
        let ndc_x = x / width * 2.0 - 1.0;
        let ndc_y = 1.0 - y / height * 2.0;
        let inverse = self.view_projection().inverse();
        let near = inverse * Vec4::new(ndc_x, ndc_y, 0.0, 1.0);
        let far = inverse * Vec4::new(ndc_x, ndc_y, 1.0, 1.0);
        if near.w.abs() <= f32::EPSILON || far.w.abs() <= f32::EPSILON {
            return None;
        }
        let near = near.truncate() / near.w;
        let far = far.truncate() / far.w;
        let direction = far - near;
        if direction.y.abs() <= 1e-6 {
            return None;
        }
        let distance = -near.y / direction.y;
        if distance < 0.0 {
            return None;
        }
        Some(map_from_world(near + direction * distance))
    }

    /// Точка карты на высоте `height` (мировые единицы) в пиксели экрана.
    ///
    /// `None` означает, что точка за камерой или вне глубины: подпись над
    /// таким объектом рисовать нельзя.
    pub fn project_map_point(
        &self,
        x: f32,
        y: f32,
        height: f32,
        width: f32,
        height_px: f32,
    ) -> Option<(f32, f32)> {
        if width <= 0.0 || height_px <= 0.0 || !width.is_finite() || !height_px.is_finite() {
            return None;
        }
        let world = world_from_map(x, y) + Vec3::Y * height;
        let clip = self.view_projection() * world.extend(1.0);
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

    /// Радиус круга на карте, внутри которого объекты могут быть видны.
    ///
    /// Точный frustum-cull в 3D дороже и пока не нужен: камера смотрит на
    /// фокус, а всё лишнее отсекает GPU по глубине. Круг с запасом сохраняет
    /// инвариант «visible + culled == input» и не теряет объекты у края.
    pub fn cull_radius(&self) -> f32 {
        let distance = self.distance();
        let half_height = distance * (CAMERA_FOV_Y * 0.5).tan();
        let half_width = half_height * self.aspect();
        let diagonal = (half_height * half_height + half_width * half_width).sqrt();
        (diagonal * 2.0 / MAP_TO_WORLD).max(1.0)
    }
}

/// Stable label for a [`CameraFrame`].
///
/// The renderer uses only the numeric fields; the kind exists so callers,
/// diagnostics and tests can name which pipeline produced a frame without
/// inventing string tags. It is deliberately not part of the renderer's
/// behaviour.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum CameraFrameKind {
    /// Generic camera authored by the caller.
    #[default]
    Custom,
    /// The existing space scene camera ([`CameraView`]) reconstructed as a
    /// frame; the live space path itself stays on [`CameraView`].
    Space,
    /// A terrain/acceptance camera in metres.
    Terrain,
}

/// One explicit camera for camera-relative rendering shared by the space scene,
/// PBR and terrain.
///
/// `view_proj` is **camera-relative**: it maps `world - eye` to clip space, so
/// the view matrix has its eye at the origin. `eye` is the corresponding world
/// (render-unit) position and is used as the terrain origin and by callers that
/// keep world-space data. `forward` is a unit direction in world/render space.
///
/// Use [`Self::from_look_at`] when the caller has an eye/target pair; it builds
/// the camera-relative view-projection and the world-space bookkeeping in one
/// step. Convert world-space models with [`Self::render_model`] before feeding
/// them to the PBR path of a custom-frame scene.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct CameraFrame {
    /// Camera-relative `projection * view` matrix (eye at the origin).
    pub view_proj: Mat4,
    /// World/render-unit eye position corresponding to the relative origin.
    pub eye: Vec3,
    /// Unit camera look direction in world/render space.
    pub forward: Vec3,
    /// Vertical field of view used to build the projection, in radians.
    pub fov_y_radians: f32,
    /// Positive near distance in render units.
    pub near: f32,
    /// Far distance in render units; must be greater than [`Self::near`].
    pub far: f32,
    /// Viewport aspect ratio (`view_width / view_height`).
    pub aspect: f32,
    /// Viewport width in pixels.
    pub view_width: f32,
    /// Viewport height in pixels.
    pub view_height: f32,
    /// Diagnostic origin of this camera. Does not affect rendering.
    pub kind: CameraFrameKind,
    /// Floating origin this frame was built against. `(0, 0, 0)` is the
    /// additive default and keeps `eye`/`render_point` semantics unchanged.
    pub render_origin: RenderOrigin,
    /// Projection model used to build `view_proj`.
    pub projection: ProjectionKind,
    /// Vertical half-extent of an orthographic frustum in world/render units.
    /// Always `None` for [`ProjectionKind::Perspective`] and `Some(half)` with
    /// `half > 0` for [`ProjectionKind::Orthographic`].
    pub ortho_half_height: Option<f32>,
}

/// Validation failures for [`CameraFrame`].
#[derive(Debug, Clone, PartialEq)]
pub enum CameraFrameError {
    /// `view_proj` contains `NaN` or infinity.
    NonFiniteViewProjection,
    /// `eye` contains `NaN` or infinity.
    NonFiniteEye,
    /// `forward` is zero, non-finite or too short to normalize.
    InvalidForward,
    /// `fov_y_radians` is outside `(0, PI)` or non-finite.
    InvalidFov(f32),
    /// `near` is non-positive or non-finite.
    InvalidNear(f32),
    /// `far` is non-finite or not greater than `near`.
    InvalidFar { near: f32, far: f32 },
    /// `aspect` is non-positive or non-finite.
    InvalidAspect(f32),
    /// Viewport width or height is non-positive or non-finite.
    InvalidViewSize { width: f32, height: f32 },
    /// `render_origin` contains `NaN` or infinity.
    NonFiniteRenderOrigin,
    /// `up` is zero, non-finite or parallel to the view direction.
    InvalidUp,
    /// Orthographic half-height is non-positive or non-finite.
    InvalidOrthoHalfHeight(f32),
    /// An orthographic frame omitted the required half-height.
    MissingOrthoHalfHeight,
    /// A perspective frame carried an orthographic half-height.
    UnexpectedOrthoHalfHeight(f32),
}

impl fmt::Display for CameraFrameError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::NonFiniteViewProjection => {
                write!(f, "camera frame view-projection is not finite")
            }
            Self::NonFiniteEye => write!(f, "camera frame eye is not finite"),
            Self::InvalidForward => write!(f, "camera frame forward is zero or not finite"),
            Self::InvalidFov(value) => {
                write!(f, "camera frame vertical FOV is invalid: {value}")
            }
            Self::InvalidNear(value) => write!(f, "camera frame near distance is invalid: {value}"),
            Self::InvalidFar { near, far } => {
                write!(f, "camera frame far {far} must be greater than near {near}")
            }
            Self::InvalidAspect(value) => write!(f, "camera frame aspect is invalid: {value}"),
            Self::InvalidViewSize { width, height } => {
                write!(f, "camera frame viewport is invalid: {width}x{height}")
            }
            Self::NonFiniteRenderOrigin => {
                write!(f, "camera frame render origin is not finite")
            }
            Self::InvalidUp => write!(f, "camera frame up vector is invalid"),
            Self::InvalidOrthoHalfHeight(value) => {
                write!(
                    f,
                    "camera frame orthographic half-height is invalid: {value}"
                )
            }
            Self::MissingOrthoHalfHeight => {
                write!(f, "orthographic camera frame requires ortho_half_height")
            }
            Self::UnexpectedOrthoHalfHeight(value) => {
                write!(
                    f,
                    "perspective camera frame must not carry an orthographic half-height: {value}"
                )
            }
        }
    }
}

impl std::error::Error for CameraFrameError {}

impl CameraFrame {
    /// Build a frame from a ready camera-relative view-projection and explicit
    /// lens values. `forward` is normalized; every other field is validated as
    /// supplied.
    #[allow(clippy::too_many_arguments)]
    pub fn new(
        view_proj: Mat4,
        eye: Vec3,
        forward: Vec3,
        fov_y_radians: f32,
        near: f32,
        far: f32,
        aspect: f32,
        view_width: f32,
        view_height: f32,
        kind: CameraFrameKind,
    ) -> Result<Self, CameraFrameError> {
        validate_lens(fov_y_radians, near, far, aspect, view_width, view_height)?;
        let forward = normalized_forward(forward)?;
        let frame = Self {
            view_proj,
            eye,
            forward,
            fov_y_radians,
            near,
            far,
            aspect,
            view_width,
            view_height,
            kind,
            render_origin: RenderOrigin::ZERO,
            projection: ProjectionKind::Perspective,
            ortho_half_height: None,
        };
        frame.validate()?;
        Ok(frame)
    }

    /// Build a camera-relative frame that looks from `eye` toward `target`.
    ///
    /// This is the usual constructor for terrain and acceptance scenes. The
    /// projection uses the supplied `fov_y_radians`, and the view matrix is
    /// built at the origin so the resulting `view_proj` already subtracts
    /// `eye`.
    pub fn from_look_at(
        eye: Vec3,
        target: Vec3,
        fov_y_radians: f32,
        near: f32,
        far: f32,
        view_width: f32,
        view_height: f32,
    ) -> Result<Self, CameraFrameError> {
        Self::from_look_at_with_projection(
            eye,
            target,
            ProjectionKind::Perspective,
            None,
            fov_y_radians,
            near,
            far,
            view_width,
            view_height,
        )
    }

    /// Build a camera-relative frame with an explicit projection model.
    ///
    /// [`ProjectionKind::Perspective`] uses `fov_y_radians` and requires
    /// `ortho_half_height == None`. [`ProjectionKind::Orthographic`] uses
    /// `ortho_half_height` as the vertical half-extent in world/render units
    /// (horizontal half-extent is `ortho_half_height * aspect`) and still keeps
    /// the WebGPU/DirectX `[0, 1]` depth convention. `fov_y_radians` remains a
    /// validated lens field for LOD/diagnostics; it does not affect the
    /// orthographic matrix.
    #[allow(clippy::too_many_arguments)]
    pub fn from_look_at_with_projection(
        eye: Vec3,
        target: Vec3,
        projection: ProjectionKind,
        ortho_half_height: Option<f32>,
        fov_y_radians: f32,
        near: f32,
        far: f32,
        view_width: f32,
        view_height: f32,
    ) -> Result<Self, CameraFrameError> {
        let forward = normalized_forward(target - eye)?;
        let aspect = aspect_from_size(view_width, view_height)?;
        validate_lens(fov_y_radians, near, far, aspect, view_width, view_height)?;
        validate_projection(projection, ortho_half_height)?;
        // A straight-up/straight-down look would make Y-up degenerate.
        let up = if forward.dot(Vec3::Y).abs() > 0.999_9 {
            Vec3::Z
        } else {
            Vec3::Y
        };
        let view = look_at_mat4(Vec3::ZERO, forward, up);
        let projection_matrix = match projection {
            ProjectionKind::Perspective => directx::perspective(fov_y_radians, aspect, near, far),
            ProjectionKind::Orthographic => {
                let half_height = ortho_half_height.expect("orthographic half-height validated");
                let half_width = half_height * aspect;
                directx::orthographic(
                    -half_width,
                    half_width,
                    -half_height,
                    half_height,
                    near,
                    far,
                )
            }
        };
        let frame = Self {
            view_proj: projection_matrix * view,
            eye,
            forward,
            fov_y_radians,
            near,
            far,
            aspect,
            view_width,
            view_height,
            kind: CameraFrameKind::Custom,
            render_origin: RenderOrigin::ZERO,
            projection,
            ortho_half_height,
        };
        frame.validate()?;
        Ok(frame)
    }

    /// Convenience constructor for an orthographic frame looking at `target`.
    #[allow(clippy::too_many_arguments)]
    pub fn from_look_at_orthographic(
        eye: Vec3,
        target: Vec3,
        ortho_half_height: f32,
        near: f32,
        far: f32,
        view_width: f32,
        view_height: f32,
    ) -> Result<Self, CameraFrameError> {
        Self::from_look_at_with_projection(
            eye,
            target,
            ProjectionKind::Orthographic,
            Some(ortho_half_height),
            CAMERA_FOV_Y,
            near,
            far,
            view_width,
            view_height,
        )
    }

    /// Whether this frame uses an orthographic projection.
    pub fn is_orthographic(&self) -> bool {
        self.projection == ProjectionKind::Orthographic
    }

    /// Validate all fields. Construction calls this; callers that assemble a
    /// frame manually can run it before handing the frame to the renderer.
    pub fn validate(&self) -> Result<(), CameraFrameError> {
        if self
            .view_proj
            .to_cols_array()
            .iter()
            .any(|value| !value.is_finite())
        {
            return Err(CameraFrameError::NonFiniteViewProjection);
        }
        if !self.eye.is_finite() {
            return Err(CameraFrameError::NonFiniteEye);
        }
        if !self.forward.is_finite() || self.forward.length_squared() <= 1.0e-12 {
            return Err(CameraFrameError::InvalidForward);
        }
        if !self.render_origin.is_finite() {
            return Err(CameraFrameError::NonFiniteRenderOrigin);
        }
        validate_lens(
            self.fov_y_radians,
            self.near,
            self.far,
            self.aspect,
            self.view_width,
            self.view_height,
        )?;
        validate_projection(self.projection, self.ortho_half_height)
    }

    /// Eye position in the camera-relative render space. Always the origin;
    /// this is the value the PBR frame and CSM must use with [`Self::view_proj`].
    pub fn render_eye(&self) -> Vec3 {
        Vec3::ZERO
    }

    /// Camera-relative view-projection (`world - eye` → clip).
    pub fn camera_relative_view_proj(&self) -> Mat4 {
        self.view_proj
    }

    /// World-space view-projection derived from the same camera. Use it only
    /// for callers that still keep world-space geometry; the shared renderer
    /// path uses [`Self::camera_relative_view_proj`] so PBR and terrain share
    /// one space.
    pub fn world_view_proj(&self) -> Mat4 {
        self.view_proj * Mat4::from_translation(-self.eye)
    }

    /// Convert a world/render-space point into this camera's relative space.
    pub fn render_point(&self, world: Vec3) -> Vec3 {
        world - self.eye
    }

    /// Pre-translate a world-space model matrix into camera-relative space.
    /// Feeding the result to a `PbrDraw` lets PBR share this frame.
    pub fn render_model(&self, model: Mat4) -> Mat4 {
        Mat4::from_translation(-self.eye) * model
    }

    /// Attach the floating origin this frame was built from. Does not change
    /// the already camera-relative `view_proj`.
    pub fn with_render_origin(mut self, origin: RenderOrigin) -> Self {
        self.render_origin = origin;
        self
    }

    /// Camera-relative point from an `f64` world position. The subtraction
    /// happens in `f64`; only the small result is cast to `f32`.
    pub fn render_world_point(&self, world: WorldPosition) -> Vec3 {
        self.render_origin.relative_f32(world)
    }

    /// Recover an `f64` world position from a camera-relative point.
    pub fn world_position(&self, relative: Vec3) -> WorldPosition {
        WorldPosition {
            x: self.render_origin.x + f64::from(relative.x),
            y: self.render_origin.y + f64::from(relative.y),
            z: self.render_origin.z + f64::from(relative.z),
        }
    }

    /// Lens camera for terrain LOD, derived from the same frame.
    pub fn lod_camera(&self) -> crate::terrain::LodCamera {
        crate::terrain::LodCamera {
            position: self.eye,
            fov_y_radians: self.fov_y_radians,
            viewport_height: self.view_height,
        }
    }
}

fn normalized_forward(forward: Vec3) -> Result<Vec3, CameraFrameError> {
    if !forward.is_finite() || forward.length_squared() <= 1.0e-12 {
        Err(CameraFrameError::InvalidForward)
    } else {
        Ok(forward.normalize())
    }
}

fn aspect_from_size(width: f32, height: f32) -> Result<f32, CameraFrameError> {
    if !width.is_finite() || !height.is_finite() || width <= 0.0 || height <= 0.0 {
        return Err(CameraFrameError::InvalidViewSize { width, height });
    }
    Ok((width / height).max(0.1))
}

fn validate_projection(
    projection: ProjectionKind,
    ortho_half_height: Option<f32>,
) -> Result<(), CameraFrameError> {
    match (projection, ortho_half_height) {
        (ProjectionKind::Perspective, None) => Ok(()),
        (ProjectionKind::Perspective, Some(value)) => {
            Err(CameraFrameError::UnexpectedOrthoHalfHeight(value))
        }
        (ProjectionKind::Orthographic, None) => Err(CameraFrameError::MissingOrthoHalfHeight),
        (ProjectionKind::Orthographic, Some(value)) => {
            if !value.is_finite() || value <= 0.0 {
                Err(CameraFrameError::InvalidOrthoHalfHeight(value))
            } else {
                Ok(())
            }
        }
    }
}

fn validate_lens(
    fov_y_radians: f32,
    near: f32,
    far: f32,
    aspect: f32,
    view_width: f32,
    view_height: f32,
) -> Result<(), CameraFrameError> {
    if !fov_y_radians.is_finite() || fov_y_radians <= 0.0 || fov_y_radians >= std::f32::consts::PI {
        return Err(CameraFrameError::InvalidFov(fov_y_radians));
    }
    if !near.is_finite() || near <= 0.0 {
        return Err(CameraFrameError::InvalidNear(near));
    }
    if !far.is_finite() || far <= near {
        return Err(CameraFrameError::InvalidFar { near, far });
    }
    if !aspect.is_finite() || aspect <= 0.0 {
        return Err(CameraFrameError::InvalidAspect(aspect));
    }
    if !view_width.is_finite()
        || !view_height.is_finite()
        || view_width <= 0.0
        || view_height <= 0.0
    {
        return Err(CameraFrameError::InvalidViewSize {
            width: view_width,
            height: view_height,
        });
    }
    Ok(())
}

/// Видимый прямоугольник в мировых координатах.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct VisibleRect {
    pub min_x: f32,
    pub max_x: f32,
    pub min_y: f32,
    pub max_y: f32,
}

impl VisibleRect {
    /// Точка внутри прямоугольника с запасом `margin`.
    ///
    /// Запас нужен объектам с радиусом: тело, чей центр за краем, может
    /// быть частично виден.
    pub fn contains(&self, x: f32, y: f32, margin: f32) -> bool {
        x + margin >= self.min_x
            && x - margin <= self.max_x
            && y + margin >= self.min_y
            && y - margin <= self.max_y
    }
}

/// Орбитальная камера с изменяемым состоянием.
#[derive(Debug, Clone, PartialEq)]
pub struct OrbitCamera {
    pub focus_x: f32,
    pub focus_y: f32,
    pub zoom: f32,
    pub yaw: f32,
    pub view_width: f32,
    pub view_height: f32,
}

impl Default for OrbitCamera {
    fn default() -> Self {
        Self {
            focus_x: 0.0,
            focus_y: 0.0,
            zoom: 1.0,
            yaw: 0.0,
            view_width: 1920.0,
            view_height: 1080.0,
        }
    }
}

impl OrbitCamera {
    /// Текущий вид для подготовки кадра.
    pub fn view(&self) -> CameraView {
        CameraView {
            focus_x: self.focus_x,
            focus_y: self.focus_y,
            zoom: self.zoom,
            yaw: self.yaw,
            view_width: self.view_width,
            view_height: self.view_height,
        }
    }

    /// Повернуть камеру мышью. Дельта — в радианах, как в LWJGL-эталоне:
    /// правая кнопка + горизонтальное движение даёт `dx * 0.01`.
    pub fn rotate(&mut self, delta: f32) {
        if delta.is_finite() {
            self.yaw += delta;
        }
    }

    /// Центрировать на точке — обычно на корабле игрока.
    pub fn focus_on(&mut self, x: f32, y: f32) {
        self.focus_x = x;
        self.focus_y = y;
    }

    /// Новый размер окна. Нулевые размеры игнорируются: свёрнутое окно
    /// не должно обнулять видимую область и отсекать весь мир.
    pub fn resize(&mut self, width: f32, height: f32) {
        if width > 0.0 {
            self.view_width = width;
        }
        if height > 0.0 {
            self.view_height = height;
        }
    }

    /// Масштаб зажимается в разумный диапазон: нулевой дал бы деление на ноль,
    /// а бесконечный — пустой экран без объяснения.
    pub fn set_zoom(&mut self, zoom: f32) {
        self.zoom = zoom.clamp(MIN_ZOOM, MAX_ZOOM);
    }
}

/// Границы масштаба.
///
/// Совпадают с границами дистанции камеры. Иначе после упора колесо
/// продолжает менять `zoom`, но кадр стоит: `distance()` уже зажат, и
/// обратное вращение не сразу возвращает картинку — «зум перестал работать».
pub const MIN_ZOOM: f32 = BASE_CAMERA_DISTANCE / MAX_CAMERA_DISTANCE;
pub const MAX_ZOOM: f32 = BASE_CAMERA_DISTANCE / MIN_CAMERA_DISTANCE;

/// Дистанция CHASE-камеры по умолчанию, метры.
pub const DEFAULT_CHASE_DISTANCE: f64 = 12.0;
/// Высота CHASE-камеры по умолчанию над целью, метры.
pub const DEFAULT_CHASE_HEIGHT: f64 = 4.0;

/// Параметры следящей камеры для не space-сцен.
///
/// Камера ставится за целью по её yaw и смотрит точно в позицию цели. Решение
/// немедленное (без сглаживания): кадр — чистая функция входа, поэтому его
/// можно сравнивать в тестах и между запусками.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct ChaseCameraSpec {
    /// Горизонтальная дистанция до цели, метры.
    pub distance: f64,
    /// Высота над целью, метры.
    pub height: f64,
    /// Базовый yaw (обычно поворот цели) плюс смещение, радианы.
    pub yaw: f64,
    /// Наклон: положительный поднимает камеру над плоскостью высоты.
    pub pitch: f64,
    pub fov_y_radians: f32,
    pub view_width: f32,
    pub view_height: f32,
    /// Perspective (default) or orthographic projection for the frame.
    pub projection: ProjectionKind,
    /// Vertical half-extent for [`ProjectionKind::Orthographic`].
    pub ortho_half_height: Option<f32>,
}

impl ChaseCameraSpec {
    /// Спецификация с детерминированными default-ами.
    pub fn new(yaw: f64) -> Self {
        Self {
            distance: DEFAULT_CHASE_DISTANCE,
            height: DEFAULT_CHASE_HEIGHT,
            yaw,
            pitch: 0.0,
            fov_y_radians: CAMERA_FOV_Y,
            view_width: 1920.0,
            view_height: 1080.0,
            projection: ProjectionKind::Perspective,
            ortho_half_height: None,
        }
    }

    /// Select the projection model used by [`chase_camera_frame`].
    pub fn with_projection(
        mut self,
        projection: ProjectionKind,
        ortho_half_height: Option<f32>,
    ) -> Self {
        self.projection = projection;
        self.ortho_half_height = ortho_half_height;
        self
    }

    /// Заполнить необязательные поля камеры, не подменяя отсутствующие
    /// значения нулями.
    pub fn with_optional(
        mut self,
        distance: Option<f64>,
        height: Option<f64>,
        yaw_offset: f32,
        pitch_offset: f32,
        fov: Option<f32>,
    ) -> Self {
        if let Some(distance) = distance.filter(|value| value.is_finite() && *value > 0.0) {
            self.distance = distance;
        }
        if let Some(height) = height.filter(|value| value.is_finite()) {
            self.height = height;
        }
        if yaw_offset.is_finite() {
            self.yaw += f64::from(yaw_offset);
        }
        if pitch_offset.is_finite() {
            self.pitch += f64::from(pitch_offset);
        }
        if let Some(fov) = fov.filter(|value| value.is_finite() && *value > 0.0) {
            self.fov_y_radians = fov;
        }
        self
    }

    /// Мировая позиция глаза до вычитания render origin.
    pub fn eye_world(&self, target: WorldPosition) -> WorldPosition {
        let horizontal = self.distance * self.pitch.cos();
        WorldPosition {
            x: target.x + self.yaw.sin() * horizontal,
            y: target.y + self.height + self.distance * self.pitch.sin(),
            z: target.z + self.yaw.cos() * horizontal,
        }
    }
}

/// Построить camera-relative кадр CHASE-камеры.
///
/// Вычитание render origin выполняется в `f64`; в `f32` попадает только
/// небольшой относительный вектор. Поэтому цель на 16 км не дёргается.
pub fn chase_camera_frame(
    origin: RenderOrigin,
    target: WorldPosition,
    spec: &ChaseCameraSpec,
) -> Result<CameraFrame, CameraFrameError> {
    if !target.is_finite() {
        return Err(CameraFrameError::NonFiniteEye);
    }
    let eye_world = spec.eye_world(target);
    let eye = origin.relative_f32(eye_world);
    let target_relative = origin.relative_f32(target);
    CameraFrame::from_look_at_with_projection(
        eye,
        target_relative,
        spec.projection,
        spec.ortho_half_height,
        spec.fov_y_radians,
        CAMERA_NEAR,
        CAMERA_FAR,
        spec.view_width,
        spec.view_height,
    )
    .map(|frame| frame.with_render_origin(origin))
}

/// Build a camera frame from the legacy orbit [`CameraView`].
///
/// Used as the deterministic fallback when a snapshot carries entities but no
/// `CHASE` camera: the image stays on the existing space camera instead of
/// inventing a second view. Entity scenes should send `CHASE` explicitly.
pub fn orbit_camera_frame(
    camera: &CameraView,
    view_width: f32,
    view_height: f32,
) -> Result<CameraFrame, CameraFrameError> {
    CameraFrame::from_look_at(
        camera.eye(),
        camera.target(),
        CAMERA_FOV_Y,
        CAMERA_NEAR,
        CAMERA_FAR,
        view_width,
        view_height,
    )
}

/// 2D map camera with independent pan and zoom in map coordinates.
///
/// Screen X grows right like map X, while screen Y grows down and map Y grows
/// up. Zoom is stored directly as pixels per map unit, so it is deliberately
/// **not** tied to the perspective orbit clamp (`MIN_CAMERA_DISTANCE` /
/// `MAX_CAMERA_DISTANCE` / `MIN_ZOOM` / `MAX_ZOOM`): a strategy map can zoom
/// out to whole systems or in to individual tiles without a dead zone.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Map2dCamera {
    /// Map-space X at the centre of the viewport.
    pub center_x: f32,
    /// Map-space Y at the centre of the viewport.
    pub center_y: f32,
    /// Screen pixels per map unit.
    pub pixels_per_unit: f32,
    /// Viewport width in pixels.
    pub view_width: f32,
    /// Viewport height in pixels.
    pub view_height: f32,
}

impl Default for Map2dCamera {
    fn default() -> Self {
        Self {
            center_x: 0.0,
            center_y: 0.0,
            pixels_per_unit: 1.0,
            view_width: 1920.0,
            view_height: 1080.0,
        }
    }
}

impl Map2dCamera {
    /// Whether the camera state can produce screen/map conversions.
    pub fn is_valid(&self) -> bool {
        self.center_x.is_finite()
            && self.center_y.is_finite()
            && self.pixels_per_unit.is_finite()
            && self.pixels_per_unit > 0.0
            && self.view_width.is_finite()
            && self.view_width > 0.0
            && self.view_height.is_finite()
            && self.view_height > 0.0
    }

    /// Convert a map point into screen pixels (`x` right, `y` down).
    pub fn map_to_screen(&self, map_x: f32, map_y: f32) -> Option<(f32, f32)> {
        if !self.is_valid() || !map_x.is_finite() || !map_y.is_finite() {
            return None;
        }
        let sx = (map_x - self.center_x) * self.pixels_per_unit + self.view_width * 0.5;
        let sy = self.view_height * 0.5 - (map_y - self.center_y) * self.pixels_per_unit;
        Some((sx, sy))
    }

    /// Convert screen pixels (`x` right, `y` down) into map coordinates.
    pub fn screen_to_map(&self, screen_x: f32, screen_y: f32) -> Option<(f32, f32)> {
        if !self.is_valid() || !screen_x.is_finite() || !screen_y.is_finite() {
            return None;
        }
        let map_x = self.center_x + (screen_x - self.view_width * 0.5) / self.pixels_per_unit;
        let map_y = self.center_y + (self.view_height * 0.5 - screen_y) / self.pixels_per_unit;
        Some((map_x, map_y))
    }

    /// Pan by a screen-space drag delta, keeping the grabbed map point under
    /// the cursor (content follows the drag).
    pub fn pan_by_screen(&mut self, dx: f32, dy: f32) {
        if !self.is_valid() || !dx.is_finite() || !dy.is_finite() {
            return;
        }
        self.center_x -= dx / self.pixels_per_unit;
        self.center_y += dy / self.pixels_per_unit;
    }

    /// Pan by a map-space delta (positive X right, positive Y up).
    pub fn pan_by_map(&mut self, dx: f32, dy: f32) {
        if !self.is_valid() || !dx.is_finite() || !dy.is_finite() {
            return;
        }
        self.center_x += dx;
        self.center_y += dy;
    }

    /// Zoom by `factor` (multiplicative; `1.0` is unchanged) while keeping the
    /// map point under `(screen_x, screen_y)` fixed on screen.
    ///
    /// No perspective zoom clamp is applied. Non-finite or non-positive
    /// factors/results are ignored.
    pub fn zoom_at(&mut self, screen_x: f32, screen_y: f32, factor: f32) -> bool {
        if !factor.is_finite() || factor <= 0.0 || !screen_x.is_finite() || !screen_y.is_finite() {
            return false;
        }
        let Some((anchor_x, anchor_y)) = self.screen_to_map(screen_x, screen_y) else {
            return false;
        };
        let new_scale = self.pixels_per_unit * factor;
        if !new_scale.is_finite() || new_scale <= 0.0 {
            return false;
        }
        self.pixels_per_unit = new_scale;
        self.center_x = anchor_x - (screen_x - self.view_width * 0.5) / new_scale;
        self.center_y = anchor_y - (self.view_height * 0.5 - screen_y) / new_scale;
        true
    }

    /// Update the viewport size, ignoring zero/non-finite values like
    /// [`OrbitCamera::resize`].
    pub fn resize(&mut self, width: f32, height: f32) {
        if width.is_finite() && width > 0.0 {
            self.view_width = width;
        }
        if height.is_finite() && height > 0.0 {
            self.view_height = height;
        }
    }

    /// Build a top-down orthographic camera frame for this map view.
    pub fn camera_frame(&self) -> Option<CameraFrame> {
        if !self.is_valid() {
            return None;
        }
        let center = world_from_map(self.center_x, self.center_y);
        let eye = center + Vec3::Y * 1000.0;
        let half_h = (self.view_height * 0.5 / self.pixels_per_unit) * MAP_TO_WORLD;
        if !half_h.is_finite() || half_h <= 0.0 {
            return None;
        }
        CameraFrame::from_look_at_orthographic(
            eye,
            center,
            half_h,
            0.1,
            5000.0,
            self.view_width,
            self.view_height,
        )
        .ok()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn camera() -> CameraView {
        CameraView {
            focus_x: 100.0,
            focus_y: -50.0,
            zoom: 2.0,
            yaw: 0.3,
            view_width: 800.0,
            view_height: 600.0,
        }
    }

    #[test]
    fn rotate_turns_the_orbit_and_ignores_non_finite_deltas() {
        let mut orbit = OrbitCamera::default();
        orbit.rotate(0.3);
        assert!((orbit.yaw - 0.3).abs() < 1e-6);
        orbit.rotate(f32::NAN);
        assert!((orbit.yaw - 0.3).abs() < 1e-6, "NaN must not poison yaw");
        orbit.rotate(-0.1);
        assert!((orbit.yaw - 0.2).abs() < 1e-6);
    }

    #[test]
    fn screen_center_projects_to_the_focus() {
        let camera = camera();
        let screen = camera
            .project_map_point(camera.focus_x, camera.focus_y, 0.0, 800.0, 600.0)
            .unwrap();
        assert!((screen.0 - 400.0).abs() < 0.01);
        assert!((screen.1 - 300.0).abs() < 0.01);
    }

    #[test]
    fn screen_center_ray_hits_the_focus_on_the_ground() {
        let camera = camera();
        let ground = camera
            .ground_from_screen(400.0, 300.0, 800.0, 600.0)
            .unwrap();
        assert!((ground.0 - camera.focus_x).abs() < 0.01);
        assert!((ground.1 - camera.focus_y).abs() < 0.1);
    }

    #[test]
    fn ground_projection_round_trips_near_the_focus() {
        let camera = camera();
        for point in [(100.0, -50.0), (60.0, -20.0), (140.0, -80.0)] {
            let screen = camera
                .project_map_point(point.0, point.1, 0.0, 800.0, 600.0)
                .unwrap();
            let back = camera
                .ground_from_screen(screen.0, screen.1, 800.0, 600.0)
                .unwrap();
            assert!(
                (point.0 - back.0).abs() < 0.05,
                "x {} != {}",
                point.0,
                back.0
            );
            assert!(
                (point.1 - back.1).abs() < 0.05,
                "y {} != {}",
                point.1,
                back.1
            );
        }
    }

    #[test]
    fn camera_sits_above_and_behind_the_target() {
        let camera = camera();
        let eye = camera.eye();
        assert!(eye.y > camera.target().y);
        assert!(eye.z > camera.target().z);
    }

    #[test]
    fn a_point_behind_the_camera_has_no_projection() {
        let camera = CameraView {
            yaw: 0.0,
            zoom: 1.0,
            ..CameraView::default()
        };
        // Камера стоит на +Z и смотрит в начало координат; точка дальше по +Z
        // находится за ней. Карта y положительна в сторону -Z.
        let behind = camera.project_map_point(0.0, -2000.0, 0.0, 800.0, 600.0);
        assert!(behind.is_none());
    }

    #[test]
    fn zoom_changes_the_world_span() {
        let mut camera = camera();
        camera.zoom = 4.0;
        let before = camera.cull_radius();
        camera.zoom = 0.5;
        let after = camera.cull_radius();
        assert!(
            before < after,
            "приближение должно уменьшать радиус отсечения"
        );
    }

    #[test]
    fn zoom_limits_match_the_distance_range_without_a_dead_zone() {
        let mut camera = OrbitCamera::default();
        camera.set_zoom(MIN_ZOOM);
        assert!(
            (camera.view().distance() - MAX_CAMERA_DISTANCE).abs() < 1e-3,
            "мин. зум должен давать максимальную дистанцию"
        );
        // Один шаг колеса назад сразу меняет кадр: упор не съедает ввод.
        camera.set_zoom(camera.zoom * 1.1);
        assert!(camera.view().distance() < MAX_CAMERA_DISTANCE);

        camera.set_zoom(MAX_ZOOM);
        assert!(
            (camera.view().distance() - MIN_CAMERA_DISTANCE).abs() < 1e-3,
            "макс. зум должен давать минимальную дистанцию"
        );
        camera.set_zoom(camera.zoom * 0.9);
        assert!(camera.view().distance() > MIN_CAMERA_DISTANCE);
    }

    #[test]
    fn zero_and_non_finite_sizes_have_no_projection() {
        let camera = camera();
        assert!(camera.ground_from_screen(10.0, 10.0, 0.0, 600.0).is_none());
        assert!(camera.ground_from_screen(10.0, 10.0, 800.0, 0.0).is_none());
        assert!(camera
            .project_map_point(10.0, 10.0, 0.0, f32::NAN, 600.0)
            .is_none());
    }

    fn sample_frame() -> CameraFrame {
        let eye = Vec3::new(15_616.0, 420.0, 512.0);
        let target = eye + Vec3::new(0.0, -0.5, -10.0);
        CameraFrame::from_look_at(eye, target, CAMERA_FOV_Y, 0.5, 50_000.0, 800.0, 600.0)
            .expect("valid camera frame")
    }

    #[test]
    fn camera_frame_builds_a_camera_relative_view_at_16_km() {
        let eye = Vec3::new(15_616.0, 420.0, 512.0);
        let target = eye + Vec3::new(0.0, -0.5, -10.0);
        let frame = sample_frame();

        assert_eq!(eye, frame.eye);
        let expected_forward = (target - eye).normalize();
        assert!((frame.forward - expected_forward).length() < 1e-6);
        assert!((frame.aspect - 800.0 / 600.0).abs() < 1e-6);
        assert!((frame.near - 0.5).abs() < 1e-6);
        assert!((frame.far - 50_000.0).abs() < 1e-3);
        assert_eq!(Vec3::ZERO, frame.render_eye());
        assert_eq!(frame.view_proj, frame.camera_relative_view_proj());
        assert!(frame.validate().is_ok());

        // The view matrix is at the origin: a point one step forward from the
        // eye, expressed relative to the eye, projects to the centre.
        let clip = frame.view_proj * (frame.forward * 10.0).extend(1.0);
        assert!(clip.w > 0.0);
        let ndc = clip.truncate() / clip.w;
        assert!(ndc.x.abs() < 1e-5, "centre x {ndc:?}");
        assert!(ndc.y.abs() < 1e-5, "centre y {ndc:?}");
        assert!((0.0..=1.0).contains(&ndc.z), "depth {ndc:?}");
    }

    #[test]
    fn camera_frame_world_helpers_share_the_same_camera() {
        let frame = sample_frame();
        let world = frame.eye + Vec3::new(0.3, -0.2, 5.0);
        let world_clip = frame.world_view_proj() * world.extend(1.0);
        let relative_clip = frame.view_proj * frame.render_point(world).extend(1.0);
        // Both matrices describe the same camera; at a 16 km eye the f32
        // world-space form loses a little mantissa, so compare the projected
        // direction rather than raw clip values.
        let world_ndc = world_clip.truncate() / world_clip.w;
        let relative_ndc = relative_clip.truncate() / relative_clip.w;
        assert!(
            (world_ndc - relative_ndc).length() < 2e-3,
            "{world_ndc:?} != {relative_ndc:?}"
        );

        let model = Mat4::from_rotation_translation(
            glam::Quat::from_rotation_y(0.4),
            Vec3::new(12.0, 3.0, -4.0),
        );
        assert_eq!(
            Mat4::from_translation(-frame.eye) * model,
            frame.render_model(model)
        );
    }

    #[test]
    fn camera_frame_lod_camera_uses_the_same_eye_and_lens() {
        let frame = sample_frame();
        let lod = frame.lod_camera();
        assert_eq!(frame.eye, lod.position);
        assert_eq!(frame.fov_y_radians, lod.fov_y_radians);
        assert_eq!(frame.view_height, lod.viewport_height);
    }

    #[test]
    fn chase_camera_follows_the_target_from_distance_and_height() {
        let origin = RenderOrigin::ZERO;
        let target = WorldPosition::new(10.0, 1.0, -4.0).unwrap();
        let spec = ChaseCameraSpec::new(0.0);
        let frame = chase_camera_frame(origin, target, &spec).expect("chase frame");

        let eye = spec.eye_world(target);
        assert!((eye.x - 10.0).abs() < 1e-9);
        assert!((eye.y - 5.0).abs() < 1e-9, "height 4 above y=1");
        assert!((eye.z - (-4.0 + DEFAULT_CHASE_DISTANCE)).abs() < 1e-9);

        // The camera looks exactly at the target.
        let expected_forward = (target.to_vec3() - eye.to_vec3()).normalize();
        assert!((frame.forward - expected_forward).length() < 1e-5);
        assert!(frame.validate().is_ok());
    }

    #[test]
    fn chase_camera_immediately_follows_a_moving_target() {
        let origin = RenderOrigin::ZERO;
        let spec = ChaseCameraSpec::new(0.0);
        let first =
            chase_camera_frame(origin, WorldPosition::new(0.0, 0.0, 0.0).unwrap(), &spec).unwrap();
        let second =
            chase_camera_frame(origin, WorldPosition::new(0.0, 0.0, -100.0).unwrap(), &spec)
                .unwrap();

        assert!((first.eye.z - second.eye.z).abs() > 99.0);
        assert!((first.forward - second.forward).length() < 1e-5);
    }

    #[test]
    fn chase_camera_is_stable_at_sixteen_km_with_a_rebased_origin() {
        let target = WorldPosition::new(16_000.0, 1.0, -80.0).unwrap();
        let origin = RenderOrigin::new(16_000.0, 0.0, -80.0).unwrap();
        let spec = ChaseCameraSpec::new(0.0);
        let frame = chase_camera_frame(origin, target, &spec).expect("chase frame");

        // Only the camera offset remains relative; the 16 km absolute values
        // were subtracted in f64 before the f32 cast.
        assert!(frame.eye.length() < 100.0, "{:?}", frame.eye);
        assert!(frame.eye.is_finite() && frame.view_proj.is_finite());
        let expected_forward = (Vec3::new(0.0, 1.0, 0.0) - frame.eye).normalize();
        assert!((frame.forward - expected_forward).length() < 1e-5);
    }

    #[test]
    fn chase_camera_offsets_are_optional_and_ignored_when_invalid() {
        let origin = RenderOrigin::ZERO;
        let target = WorldPosition::new(0.0, 0.0, 0.0).unwrap();
        let base = ChaseCameraSpec::new(0.3);
        let tuned = base.with_optional(Some(20.0), Some(7.0), 0.2, -0.1, Some(0.9));

        assert_eq!(20.0, tuned.distance);
        assert_eq!(7.0, tuned.height);
        assert!((tuned.yaw - 0.5).abs() < 1e-6);
        assert!((tuned.pitch + 0.1).abs() < 1e-6);
        assert_eq!(0.9, tuned.fov_y_radians);

        let fallback = base.with_optional(Some(f64::NAN), Some(f64::INFINITY), 0.2, 0.0, None);
        assert_eq!(DEFAULT_CHASE_DISTANCE, fallback.distance);
        assert_eq!(DEFAULT_CHASE_HEIGHT, fallback.height);

        let frame = chase_camera_frame(origin, target, &fallback).expect("valid frame");
        assert!(frame.validate().is_ok());
        assert_eq!(
            Err(CameraFrameError::NonFiniteEye),
            chase_camera_frame(
                origin,
                WorldPosition {
                    x: f64::NAN,
                    y: 0.0,
                    z: 0.0,
                },
                &spec_target(),
            )
        );
    }

    fn spec_target() -> ChaseCameraSpec {
        ChaseCameraSpec::new(0.0)
    }

    #[test]
    fn camera_frame_rejects_invalid_lens_and_basis() {
        let valid = sample_frame();
        assert_eq!(
            Err(CameraFrameError::InvalidForward),
            CameraFrame::from_look_at(
                Vec3::ZERO,
                Vec3::ZERO,
                CAMERA_FOV_Y,
                CAMERA_NEAR,
                CAMERA_FAR,
                800.0,
                600.0,
            )
        );

        let mut non_finite = valid;
        non_finite.view_proj = Mat4::from_cols_array(&[f32::NAN; 16]);
        assert_eq!(
            Err(CameraFrameError::NonFiniteViewProjection),
            non_finite.validate()
        );

        let mut bad_eye = valid;
        bad_eye.eye = Vec3::NAN;
        assert_eq!(Err(CameraFrameError::NonFiniteEye), bad_eye.validate());

        let mut bad_forward = valid;
        bad_forward.forward = Vec3::ZERO;
        assert_eq!(
            Err(CameraFrameError::InvalidForward),
            bad_forward.validate()
        );

        let mut bad_near = valid;
        bad_near.near = 0.0;
        assert_eq!(Err(CameraFrameError::InvalidNear(0.0)), bad_near.validate());

        let mut bad_far = valid;
        bad_far.far = bad_far.near;
        assert_eq!(
            Err(CameraFrameError::InvalidFar {
                near: valid.near,
                far: valid.near,
            }),
            bad_far.validate()
        );

        let mut bad_aspect = valid;
        bad_aspect.aspect = 0.0;
        assert_eq!(
            Err(CameraFrameError::InvalidAspect(0.0)),
            bad_aspect.validate()
        );

        let mut bad_size = valid;
        bad_size.view_width = 0.0;
        assert_eq!(
            Err(CameraFrameError::InvalidViewSize {
                width: 0.0,
                height: valid.view_height,
            }),
            bad_size.validate()
        );

        let mut bad_fov = valid;
        bad_fov.fov_y_radians = 0.0;
        assert_eq!(Err(CameraFrameError::InvalidFov(0.0)), bad_fov.validate());
    }

    #[test]
    fn orthographic_frame_uses_half_height_aspect_and_dx_depth() {
        let frame = CameraFrame::from_look_at_orthographic(
            Vec3::ZERO,
            Vec3::new(0.0, 0.0, -1.0),
            10.0,
            0.5,
            100.0,
            800.0,
            600.0,
        )
        .expect("ortho frame");

        assert_eq!(ProjectionKind::Orthographic, frame.projection);
        assert_eq!(Some(10.0), frame.ortho_half_height);
        assert!(frame.is_orthographic());
        assert!(frame.validate().is_ok());

        // Orthographic clip w stays 1 and vertical extent is half_height.
        let top = frame.view_proj * Vec3::new(0.0, 10.0, -5.0).extend(1.0);
        assert!((top.w - 1.0).abs() < 1e-6, "ortho clip w {}", top.w);
        let top_ndc = top.truncate() / top.w;
        assert!(top_ndc.x.abs() < 1e-6);
        assert!((top_ndc.y - 1.0).abs() < 1e-5, "top y {}", top_ndc.y);

        let aspect = 800.0 / 600.0;
        let right = frame.view_proj * Vec3::new(10.0 * aspect, 0.0, -5.0).extend(1.0);
        let right_ndc = right.truncate() / right.w;
        assert!((right_ndc.x - 1.0).abs() < 1e-5, "right x {}", right_ndc.x);

        // Depth is linear in [0, 1]: 0 at near, 1 at far.
        let near = frame.view_proj * Vec3::new(0.0, 0.0, -0.5).extend(1.0);
        let far = frame.view_proj * Vec3::new(0.0, 0.0, -100.0).extend(1.0);
        let mid = frame.view_proj * Vec3::new(0.0, 0.0, -10.0).extend(1.0);
        assert!(near.z.abs() < 1e-6, "near depth {}", near.z);
        assert!((far.z - 1.0).abs() < 1e-6, "far depth {}", far.z);
        let expected_mid = (10.0 - 0.5) / (100.0 - 0.5);
        assert!(
            (mid.z - expected_mid).abs() < 1e-5,
            "linear depth {} != {}",
            mid.z,
            expected_mid
        );
    }

    #[test]
    fn projection_validation_rejects_mismatched_fields() {
        let perspective = sample_frame();
        assert_eq!(ProjectionKind::Perspective, perspective.projection);
        assert_eq!(None, perspective.ortho_half_height);

        let mut unexpected = perspective;
        unexpected.ortho_half_height = Some(4.0);
        assert_eq!(
            Err(CameraFrameError::UnexpectedOrthoHalfHeight(4.0)),
            unexpected.validate()
        );

        let ortho = CameraFrame::from_look_at_orthographic(
            Vec3::ZERO,
            Vec3::new(0.0, 0.0, -1.0),
            5.0,
            CAMERA_NEAR,
            CAMERA_FAR,
            800.0,
            600.0,
        )
        .expect("ortho frame");
        for bad in [0.0, -1.0, f32::NAN, f32::INFINITY] {
            let mut frame = ortho;
            frame.ortho_half_height = Some(bad);
            match frame.validate() {
                Err(CameraFrameError::InvalidOrthoHalfHeight(value)) => {
                    assert_eq!(bad.to_bits(), value.to_bits());
                }
                other => panic!("expected InvalidOrthoHalfHeight({bad}), got {other:?}"),
            }
        }
        let mut missing = ortho;
        missing.ortho_half_height = None;
        assert_eq!(
            Err(CameraFrameError::MissingOrthoHalfHeight),
            missing.validate()
        );
        assert_eq!(
            Err(CameraFrameError::MissingOrthoHalfHeight),
            CameraFrame::from_look_at_with_projection(
                Vec3::ZERO,
                Vec3::new(0.0, 0.0, -1.0),
                ProjectionKind::Orthographic,
                None,
                CAMERA_FOV_Y,
                CAMERA_NEAR,
                CAMERA_FAR,
                800.0,
                600.0,
            )
        );
    }

    #[test]
    fn ortho_chase_frame_carries_projection_fields() {
        let origin = RenderOrigin::ZERO;
        let target = WorldPosition::new(10.0, 1.0, -4.0).unwrap();
        let spec = ChaseCameraSpec::new(0.0).with_projection(
            ProjectionKind::Orthographic,
            Some(DEFAULT_ORTHO_HALF_HEIGHT),
        );
        let frame = chase_camera_frame(origin, target, &spec).expect("ortho chase frame");
        assert!(frame.is_orthographic());
        assert_eq!(Some(DEFAULT_ORTHO_HALF_HEIGHT), frame.ortho_half_height);
        assert!(frame.validate().is_ok());
        // Orthographic clip w must stay 1 for any point in front.
        let clip = frame.view_proj * (-frame.forward * 5.0).extend(1.0);
        assert!((clip.w - 1.0).abs() < 1e-5);
    }

    #[test]
    fn ortho_ground_from_screen_round_trips_via_inverse_view_projection() {
        // Top-down map camera in world metres over the map origin.
        let frame = CameraFrame::from_look_at_orthographic(
            Vec3::new(0.0, 100.0, 0.0),
            Vec3::ZERO,
            12.0,
            CAMERA_NEAR,
            CAMERA_FAR,
            800.0,
            600.0,
        )
        .expect("ortho map frame");
        let inverse = frame.view_proj.inverse();
        for point in [(50.0, -25.0), (-120.0, 80.0), (0.0, 0.0)] {
            let world = world_from_map(point.0, point.1);
            let relative = frame.render_point(world);
            let clip = frame.view_proj * relative.extend(1.0);
            assert!((clip.w - 1.0).abs() < 1e-4, "ortho w {}", clip.w);
            let ndc = clip.truncate() / clip.w;
            let sx = (ndc.x * 0.5 + 0.5) * 800.0;
            let sy = (1.0 - (ndc.y * 0.5 + 0.5)) * 600.0;
            let ndc_x = sx / 800.0 * 2.0 - 1.0;
            let ndc_y = 1.0 - sy / 600.0 * 2.0;
            let near = inverse * Vec4::new(ndc_x, ndc_y, 0.0, 1.0);
            let far = inverse * Vec4::new(ndc_x, ndc_y, 1.0, 1.0);
            assert!((near.w - 1.0).abs() < 1e-4);
            assert!((far.w - 1.0).abs() < 1e-4);
            let near = near.truncate() / near.w;
            let far = far.truncate() / far.w;
            let direction = far - near;
            assert!(direction.y.abs() > 1e-3);
            // `view_proj` is camera-relative: the world ground plane y=0 is
            // at relative y = -eye.y.
            let distance = (-frame.eye.y - near.y) / direction.y;
            assert!(distance >= 0.0);
            let hit = frame.eye + near + direction * distance;
            let map = map_from_world(hit);
            assert!(
                (map.0 - point.0).abs() < 1e-2 && (map.1 - point.1).abs() < 1e-2,
                "{point:?} != {map:?}"
            );
        }
    }

    #[test]
    fn map2d_camera_round_trips_map_and_screen_coordinates() {
        let camera = Map2dCamera {
            center_x: 40.0,
            center_y: -10.0,
            pixels_per_unit: 2.5,
            ..Map2dCamera::default()
        };
        for point in [(0.0, 0.0), (40.0, -10.0), (-75.0, 130.0)] {
            let screen = camera.map_to_screen(point.0, point.1).unwrap();
            let back = camera.screen_to_map(screen.0, screen.1).unwrap();
            assert!((back.0 - point.0).abs() < 1e-4, "{point:?} -> {back:?}");
            assert!((back.1 - point.1).abs() < 1e-4, "{point:?} -> {back:?}");
        }
        // Screen centre is the camera centre; screen Y is inverted vs map Y.
        let centre = camera.screen_to_map(960.0, 540.0).unwrap();
        assert!((centre.0 - 40.0).abs() < 1e-4);
        assert!((centre.1 + 10.0).abs() < 1e-4);
        let left = camera.screen_to_map(960.0, 540.0).unwrap();
        let up = camera.screen_to_map(960.0, 440.0).unwrap();
        assert!(up.1 > left.1, "pixel above centre must have larger map Y");
    }

    #[test]
    fn map2d_pan_keeps_grabbed_map_point_under_the_cursor() {
        let mut camera = Map2dCamera {
            center_x: 12.0,
            center_y: 7.0,
            pixels_per_unit: 3.0,
            ..Map2dCamera::default()
        };
        let grabbed = camera.screen_to_map(400.0, 250.0).unwrap();
        camera.pan_by_screen(120.0, -45.0);
        let now = camera.map_to_screen(grabbed.0, grabbed.1).unwrap();
        assert!((now.0 - 520.0).abs() < 1e-3, "x {}", now.0);
        assert!((now.1 - 205.0).abs() < 1e-3, "y {}", now.1);

        let before = camera.screen_to_map(500.0, 300.0).unwrap();
        camera.pan_by_map(5.0, -2.0);
        let after = camera.screen_to_map(500.0, 300.0).unwrap();
        assert!((after.0 - before.0 - 5.0).abs() < 1e-4);
        assert!((after.1 - before.1 + 2.0).abs() < 1e-4);
    }

    #[test]
    fn map2d_zoom_is_anchor_stable_and_independent_of_perspective_clamp() {
        let mut camera = Map2dCamera {
            center_x: -20.0,
            center_y: 35.0,
            ..Map2dCamera::default()
        };
        let cursor = (310.0, 740.0);
        let anchor = camera.screen_to_map(cursor.0, cursor.1).unwrap();

        // Far beyond the perspective MIN_ZOOM / MAX_ZOOM range.
        assert!(camera.zoom_at(cursor.0, cursor.1, 0.01));
        assert!((camera.pixels_per_unit - 0.01).abs() < 1e-7);
        assert!(camera.pixels_per_unit < MIN_ZOOM);
        let after_out = camera.screen_to_map(cursor.0, cursor.1).unwrap();
        assert!((after_out.0 - anchor.0).abs() < 1e-3);
        assert!((after_out.1 - anchor.1).abs() < 1e-3);

        assert!(camera.zoom_at(cursor.0, cursor.1, 100.0));
        assert!((camera.pixels_per_unit - 1.0).abs() < 1e-5);
        assert!(camera.zoom_at(cursor.0, cursor.1, 250.0));
        assert!((camera.pixels_per_unit - 250.0).abs() < 1e-3);
        assert!(camera.pixels_per_unit > MAX_ZOOM);
        let after_in = camera.screen_to_map(cursor.0, cursor.1).unwrap();
        assert!((after_in.0 - anchor.0).abs() < 1e-3);
        assert!((after_in.1 - anchor.1).abs() < 1e-3);

        let scale = camera.pixels_per_unit;
        assert!(!camera.zoom_at(cursor.0, cursor.1, 0.0));
        assert!(!camera.zoom_at(cursor.0, cursor.1, -2.0));
        assert!(!camera.zoom_at(cursor.0, cursor.1, f32::NAN));
        assert_eq!(scale, camera.pixels_per_unit);
        assert!(!camera.zoom_at(cursor.0, cursor.1, f32::INFINITY));
        assert_eq!(scale, camera.pixels_per_unit);
    }

    #[test]
    fn map2d_rejects_invalid_sizes_and_ignores_bad_resize() {
        let mut camera = Map2dCamera::default();
        assert!(Map2dCamera {
            pixels_per_unit: 0.0,
            ..camera
        }
        .map_to_screen(0.0, 0.0)
        .is_none());
        assert!(Map2dCamera {
            view_width: f32::NAN,
            ..camera
        }
        .screen_to_map(0.0, 0.0)
        .is_none());
        camera.resize(0.0, -5.0);
        assert_eq!(1920.0, camera.view_width);
        assert_eq!(1080.0, camera.view_height);
        camera.resize(1280.0, 720.0);
        assert_eq!(1280.0, camera.view_width);
        assert_eq!(720.0, camera.view_height);
    }

    #[test]
    fn map2d_camera_frame_builds_top_down_orthographic_view() {
        let camera = Map2dCamera {
            center_x: 100.0,
            center_y: 50.0,
            pixels_per_unit: 2.0,
            view_width: 800.0,
            view_height: 600.0,
        };
        let frame = camera.camera_frame().expect("frame");
        let expected_eye = world_from_map(100.0, 50.0) + Vec3::Y * 1000.0;
        assert!((frame.eye.x - expected_eye.x).abs() < 1e-4);
        assert!((frame.eye.y - expected_eye.y).abs() < 1e-4);
        assert!((frame.eye.z - expected_eye.z).abs() < 1e-4);
        assert!((frame.view_width - 800.0).abs() < 1e-4);
        assert!((frame.view_height - 600.0).abs() < 1e-4);
    }
}
