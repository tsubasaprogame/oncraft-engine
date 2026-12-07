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

use std::collections::BTreeMap;

use crate::camera::CameraView;
use crate::interpolation::VisualShip;

/// Как отсекать невидимое.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum CullingMode {
    /// Отсечение на CPU в client-core: baseline для всех бэкендов.
    #[default]
    Cpu,
    /// GPU-отсечение: только после capability check и same-session A/B.
    Compute,
}

/// Как отправлять геометрию.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum SubmissionMode {
    /// Инстансинг: baseline, работает и на WebGL2.
    #[default]
    Instanced,
    /// Indirect: только при поддержке `INDIRECT_EXECUTION` и после A/B.
    Indirect,
}

/// Что рисовать на кадре и в каком размере.
///
/// `render_size` может отличаться от `display_size` при upscale; baseline
/// рисует один к одному, но поле нужно, чтобы временные технологии не
/// пришлось придумывать заново.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct ViewDescription {
    pub current: CameraView,
    pub previous: CameraView,
    pub render_size: [u32; 2],
    pub display_size: [u32; 2],
    pub frame_index: u64,
    pub history_reset: bool,
    /// Время с начала работы клиента: нужно для независимого движения слоёв неба.
    pub elapsed_seconds: f32,
}

impl ViewDescription {
    pub fn new(camera: CameraView, width: u32, height: u32) -> Self {
        Self {
            current: camera,
            previous: camera,
            render_size: [width, height],
            display_size: [width, height],
            frame_index: 0,
            history_reset: false,
            elapsed_seconds: 0.0,
        }
    }
}

/// Тайминги кадра.
///
/// `gpu_pass_ms` пуст, пока нет таймеров: отсутствующее значение не
/// подменяется нулём — ноль выглядит как честное измерение.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct FrameTimings {
    pub cpu_submit_ms: f64,
    pub gpu_pass_ms: BTreeMap<String, f64>,
}

/// Вход для подготовки кадра.
#[derive(Debug, Clone, Default)]
pub struct FrameInput {
    /// Корабли в визуальном состоянии на этот кадр.
    pub ships: Vec<VisualShip>,
    /// Тела, станции и jump points в визуальном состоянии на этот кадр.
    pub bodies: Vec<VisualBody>,
}

/// Тип тела в сцене. Не зависит от протокола: рендерер получает готовый вид.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub enum BodyKind {
    /// Звезда системы: эмиссивная сфера с ореолом, а не Lambert-тело.
    Star,
    Planet,
    Moon,
    Station,
    JumpPoint,
}

impl BodyKind {
    /// Порядок отрисовки: сначала крупные тела, jump points поверх них.
    pub fn draw_order(self) -> u8 {
        match self {
            Self::Star => 0,
            Self::Planet => 1,
            Self::Moon => 2,
            Self::Station => 3,
            Self::JumpPoint => 4,
        }
    }
}

/// Тело в визуальном состоянии: позиция уже в мировых единицах.
#[derive(Debug, Clone, PartialEq)]
pub struct VisualBody {
    pub id: String,
    pub position_x: f32,
    pub position_y: f32,
    pub radius: f32,
    pub kind: BodyKind,
    /// Идентификатор модели из снапшота: `habitable`, `moon`, `station`.
    pub model_id: String,
    /// Радиус орбиты в единицах карты; `None` — орбиты нет.
    pub orbit_radius: Option<f32>,
    /// Для луны — id планеты-родителя; `None` — центр орбиты звезда.
    pub orbit_parent_id: Option<String>,
    /// Центр круга орбиты в координатах карты; `None` — старый расчёт.
    pub orbit_center: Option<(f32, f32)>,
}

/// Тело, готовое к отрисовке.
#[derive(Debug, Clone, PartialEq)]
pub struct PreparedBody {
    pub id: String,
    pub x: f32,
    pub y: f32,
    pub radius: f32,
    pub kind: BodyKind,
    pub model_id: String,
    /// Радиус орбиты в единицах карты; `None` — орбиты нет.
    pub orbit_radius: Option<f32>,
    /// Для луны — id планеты-родителя; `None` — центр орбиты звезда.
    pub orbit_parent_id: Option<String>,
    /// Центр круга орбиты в координатах карты; `None` — старый расчёт.
    pub orbit_center: Option<(f32, f32)>,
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
    /// Видимые тела в стабильном порядке отрисовки.
    pub bodies: Vec<PreparedBody>,
    /// Сколько отсечено. Нужно для инварианта и для отчёта.
    pub culled: usize,
    /// Позиция звезды системы в координатах карты.
    ///
    /// Считается до отсечения: свет от светила нужен и тогда, когда сама
    /// звезда за кадром. `None` — звезды в системе нет.
    pub star_position: Option<(f32, f32)>,
}

impl PreparedFrame {
    /// Сколько объектов было на входе. Совпадает с
    /// `visible + bodies + culled`.
    pub fn input_count(&self) -> usize {
        self.visible.len() + self.bodies.len() + self.culled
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
    // 3D-камера смотрит на фокус; объекты вне круга вокруг него заведомо
    // не попадают в кадр. Точный frustum-cull оставлен GPU.
    let cull_radius = camera.cull_radius();
    let in_view = |x: f32, y: f32, margin: f32| {
        let dx = x - camera.focus_x;
        let dy = y - camera.focus_y;
        let limit = cull_radius + margin;
        dx * dx + dy * dy <= limit * limit
    };

    let mut visible: Vec<PreparedShip> = Vec::with_capacity(input.ships.len());
    let mut culled = 0usize;

    for ship in &input.ships {
        // Корабль без модели рисовать нечем: это отсечение по данным,
        // а не по геометрии, но учитывается в том же счётчике.
        if ship.model_id.is_empty() {
            culled += 1;
            continue;
        }
        if !in_view(ship.position_x, ship.position_y, SHIP_CULL_MARGIN) {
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

    let mut bodies: Vec<PreparedBody> = Vec::with_capacity(input.bodies.len());
    // Звезда — источник света для всей системы, поэтому её позиция нужна
    // даже когда она сама отсечена камерой.
    let star_position = input
        .bodies
        .iter()
        .find(|body| body.kind == BodyKind::Star)
        .map(|star| (star.position_x, star.position_y));
    for body in &input.bodies {
        // Нечисловая геометрия не должна попадать в буфер: NaN в позиции
        // отравил бы матрицу и сделал бы кадр чёрным без объяснения.
        if !body.position_x.is_finite()
            || !body.position_y.is_finite()
            || !body.radius.is_finite()
            || body.radius < 0.0
        {
            culled += 1;
            continue;
        }
        if !in_view(body.position_x, body.position_y, body.radius) {
            culled += 1;
            continue;
        }
        bodies.push(PreparedBody {
            id: body.id.clone(),
            x: body.position_x,
            y: body.position_y,
            radius: body.radius,
            kind: body.kind,
            model_id: body.model_id.clone(),
            orbit_radius: body.orbit_radius,
            orbit_parent_id: body.orbit_parent_id.clone(),
            orbit_center: body.orbit_center,
        });
    }
    bodies.sort_by(|a, b| {
        a.kind
            .draw_order()
            .cmp(&b.kind.draw_order())
            .then_with(|| a.id.cmp(&b.id))
    });

    PreparedFrame {
        visible,
        bodies,
        culled,
        star_position,
    }
}
