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
