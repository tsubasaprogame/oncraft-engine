//! Камера: только чистая математика, без окна и GPU.
//!
//! Орбитальная камера вращается вокруг точки интереса. Здесь нет ни GLFW,
//! ни winit: положение камеры — функция от состояния, поэтому её можно
//! проверять обычными тестами.
//!
//! Мир трёхмерный: карта `(x, y)` переходит в `(x/10, 0, -y/10)`, как в
//! LWJGL-эталоне. Камера смотрит на точку фокуса под углом, поэтому планеты
//! рисуются сферами, а не экранными кружками.

use glam::camera::rh::{proj::directx, view::look_at_mat4};
use glam::{Mat4, Vec3, Vec4};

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
}
