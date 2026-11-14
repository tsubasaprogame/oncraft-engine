//! Подготовка кадра: отсечение и порядок отрисовки.
//!
//! ## Что здесь решается
//!
//! Рендерер получает готовый список того, что видно, в правильном порядке.
//! Сортировка и отсечение живут здесь, а не в шейдере: одинаковый порядок
//! на всех бэкендах делает кадры сопоставимыми между DX12, Vulkan и GL.
//!
//! ## Инвариант
//!
//! `visible + culled == input` — обязательно. Если объект потерялся между
//! отсечением и отрисовкой, это баг конвейера, и он должен всплывать в тесте,
//! а не выглядеть как «на картинке чего-то не хватает».

use crate::camera::CameraView;
use crate::interpolation::VisualShip;

/// Вход для подготовки кадра.
#[derive(Debug, Clone, Default)]
pub struct FrameInput {
    /// Корабли в визуальном состоянии на этот кадр.
    pub ships: Vec<VisualShip>,
}

/// Корабль, готовый к отрисовке.
#[derive(Debug, Clone, PartialEq)]
pub struct PreparedShip {
    pub id: String,
    pub x: f32,
    pub y: f32,
    pub heading: f64,
    pub model_id: String,
    pub player: bool,
}

/// Результат подготовки.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct PreparedFrame {
    /// Видимые корабли в стабильном порядке отрисовки.
    pub visible: Vec<PreparedShip>,
    /// Сколько отсечено. Нужно для инварианта и для отчёта.
    pub culled: usize,
}

impl PreparedFrame {
    /// Сколько объектов было на входе. Совпадает с `visible + culled`.
    pub fn input_count(&self) -> usize {
        self.visible.len() + self.culled
    }
}

/// Радиус, на который расширяется область отсечения.
///
/// Корабль считается видимым, если его центр попал в прямоугольник с запасом:
/// объект у края частично виден, и отсекать его рано.
pub const SHIP_CULL_MARGIN: f32 = 24.0;

/// Отсечь невидимое и упорядочить видимое.
///
/// Порядок: сначала корабль игрока, затем остальные по идентификатору.
/// Игрок первым — чтобы его не перекрывали другие при равной глубине;
/// остальные по `id` — чтобы порядок не зависел от порядка в снапшоте
/// и кадры совпадали между запусками.
pub fn prepare_frame(input: &FrameInput, camera: &CameraView) -> PreparedFrame {
    let rect = camera.visible_rect();

    let mut visible: Vec<PreparedShip> = Vec::with_capacity(input.ships.len());
    let mut culled = 0usize;

    for ship in &input.ships {
        // Корабль без модели рисовать нечем: это отсечение по данным,
        // а не по геометрии, но учитывается в том же счётчике.
        if ship.model_id.is_empty() {
            culled += 1;
            continue;
        }
        if !rect.contains(ship.position_x, ship.position_y, SHIP_CULL_MARGIN) {
            culled += 1;
            continue;
        }
        visible.push(PreparedShip {
            id: ship.id.clone(),
            x: ship.position_x,
            y: ship.position_y,
            heading: ship.heading,
            model_id: ship.model_id.clone(),
            player: ship.player,
        });
    }

    visible.sort_by(|a, b| b.player.cmp(&a.player).then_with(|| a.id.cmp(&b.id)));

    PreparedFrame { visible, culled }
}
