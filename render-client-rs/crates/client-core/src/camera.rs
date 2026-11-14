//! Камера: только чистая математика, без окна и GPU.
//!
//! Орбитальная камера вращается вокруг точки интереса. Здесь нет ни GLFW,
//! ни winit: положение камеры — функция от состояния, поэтому её можно
//! проверять обычными тестами.
//!
//! Единицы — мировые, пиксели на метр задаются отдельно при подготовке
//! кадра: рендер решает, во что превратится мир, камера только говорит,
//! что видно.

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
    /// Ширина и высота видимой области в мировых единицах.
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
    /// Прямоугольник видимой области с учётом масштаба.
    ///
    /// Отсечение работает именно по этому прямоугольнику: камера без
    /// масштаба отсекала бы не то, что видит игрок.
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

    /// Экранная точка (`x` слева, `y` сверху) в мировые координаты.
    ///
    /// Возвращает `None` для нулевого размера окна: обратной проекции без
    /// экрана не существует, и подставлять центр вместо клика нельзя —
    /// игрок отправил бы автопилот не туда, куда нажал.
    pub fn world_from_screen(&self, x: f32, y: f32, width: f32, height: f32) -> Option<(f32, f32)> {
        if width <= 0.0 || height <= 0.0 || !width.is_finite() || !height.is_finite() {
            return None;
        }
        let rect = self.visible_rect();
        let u = x / width;
        let v = y / height;
        Some((
            rect.min_x + u * (rect.max_x - rect.min_x),
            rect.max_y - v * (rect.max_y - rect.min_y),
        ))
    }

    /// Мировая точка в экранные координаты (`x` слева, `y` сверху).
    ///
    /// Обратна [`Self::world_from_screen`] при том же размере окна.
    pub fn screen_from_world(&self, x: f32, y: f32, width: f32, height: f32) -> Option<(f32, f32)> {
        if width <= 0.0 || height <= 0.0 || !width.is_finite() || !height.is_finite() {
            return None;
        }
        let rect = self.visible_rect();
        let span_x = rect.max_x - rect.min_x;
        let span_y = rect.max_y - rect.min_y;
        if span_x <= 0.0 || span_y <= 0.0 {
            return None;
        }
        Some((
            (x - rect.min_x) / span_x * width,
            (rect.max_y - y) / span_y * height,
        ))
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
pub const MIN_ZOOM: f32 = 0.05;
pub const MAX_ZOOM: f32 = 20.0;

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
    fn screen_center_is_the_focus() {
        let camera = camera();
        let world = camera.world_from_screen(400.0, 300.0, 800.0, 600.0);
        assert_eq!(Some((100.0, -50.0)), world);
    }

    #[test]
    fn screen_origin_is_the_top_left_world_corner() {
        let camera = camera();
        // zoom=2 ⇒ видимая область 400×300, от (100,-50) это x∈[-100,300], y∈[-200,100].
        let world = camera.world_from_screen(0.0, 0.0, 800.0, 600.0);
        assert_eq!(Some((-100.0, 100.0)), world);
        let world = camera.world_from_screen(800.0, 600.0, 800.0, 600.0);
        assert_eq!(Some((300.0, -200.0)), world);
    }

    #[test]
    fn world_and_screen_are_inverse() {
        let camera = camera();
        for point in [(-100.0, 100.0), (0.0, 0.0), (250.0, -175.0), (100.0, -50.0)] {
            let screen = camera
                .screen_from_world(point.0, point.1, 800.0, 600.0)
                .unwrap();
            let back = camera
                .world_from_screen(screen.0, screen.1, 800.0, 600.0)
                .unwrap();
            assert!((point.0 - back.0).abs() < 0.001);
            assert!((point.1 - back.1).abs() < 0.001);
        }
    }

    #[test]
    fn zoom_changes_the_world_span() {
        let mut camera = camera();
        camera.zoom = 4.0;
        let (left, _) = camera.world_from_screen(0.0, 0.0, 800.0, 600.0).unwrap();
        assert!((left - 0.0).abs() < 0.001, "half width is 100 at zoom 4");
    }

    #[test]
    fn zero_and_non_finite_sizes_have_no_projection() {
        let camera = camera();
        assert!(camera.world_from_screen(10.0, 10.0, 0.0, 600.0).is_none());
        assert!(camera.world_from_screen(10.0, 10.0, 800.0, 0.0).is_none());
        assert!(camera
            .screen_from_world(10.0, 10.0, f32::NAN, 600.0)
            .is_none());
    }
}
