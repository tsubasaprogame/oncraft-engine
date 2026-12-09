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

use crate::camera::{CameraFrame, CameraView};
use crate::interpolation::VisualShip;
use crate::world::{RenderOrigin, SpaceScene};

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
    /// Optional explicit camera for camera-relative scenes (terrain, PBR and
    /// acceptance scenes). `None` is the default and keeps the existing space
    /// [`CameraView`] path byte-for-byte; the live space scene does not set it.
    pub custom_frame: Option<CameraFrame>,
    pub render_size: [u32; 2],
    pub display_size: [u32; 2],
    pub frame_index: u64,
    pub history_reset: bool,
    /// Время с начала работы клиента: нужно для независимого движения слоёв неба.
    pub elapsed_seconds: f32,
    /// Floating render origin in world units. `(0, 0, 0)` (the additive
    /// default) keeps the legacy space path byte-identical.
    pub render_origin: RenderOrigin,
    /// Fixed metres per map unit for the space scene. `0` keeps the legacy
    /// `MAP_TO_WORLD = 0.1` arbitrary units; positive values opt into metres.
    pub space_unit_meters: f64,
}

impl ViewDescription {
    pub fn new(camera: CameraView, width: u32, height: u32) -> Self {
        Self {
            current: camera,
            previous: camera,
            custom_frame: None,
            render_size: [width, height],
            display_size: [width, height],
            frame_index: 0,
            history_reset: false,
            elapsed_seconds: 0.0,
            render_origin: RenderOrigin::ZERO,
            space_unit_meters: 0.0,
        }
    }

    /// Opt into a shared camera-relative camera for PBR, terrain, sky and post.
    ///
    /// A terrain frame rendered with this `ViewDescription` must be built from
    /// the same camera (for example with
    /// `oncraft_wgpu_renderer::TerrainFrame::from_camera_frame`); the renderer
    /// rejects a mismatched terrain camera instead of silently using two views.
    pub fn with_camera_frame(mut self, frame: CameraFrame) -> Self {
        self.custom_frame = Some(frame);
        self
    }

    /// Drop the explicit frame and return to the existing [`CameraView`] path.
    pub fn without_camera_frame(mut self) -> Self {
        self.custom_frame = None;
        self
    }

    /// Opt into a floating render origin for the space scene.
    pub fn with_render_origin(mut self, origin: RenderOrigin) -> Self {
        self.render_origin = origin;
        self
    }

    /// Opt into a fixed metres-per-map-unit factor for the space scene.
    pub fn with_space_unit_meters(mut self, metres_per_map_unit: f64) -> Self {
        self.space_unit_meters = metres_per_map_unit;
        self
    }

    /// Camera-relative space scene when the frame opted in.
    ///
    /// `None` is the legacy path: old callers get the same `CameraView` view
    /// projection and the same `MAP_TO_WORLD` packing, with no f64 round-trip.
    /// `custom_frame` owns the camera already, so it takes precedence.
    pub fn space_scene(&self) -> Option<SpaceScene> {
        if self.custom_frame.is_some() {
            return None;
        }
        if self.render_origin.is_zero() && self.space_unit_meters <= 0.0 {
            return None;
        }
        SpaceScene::new(self.render_origin, self.space_unit_meters).ok()
    }
}

/// Тайминги кадра.
///
/// `gpu_pass_ms` и `gpu_total_ms` пусты, пока нет таймеров: отсутствующее
/// значение не подменяется нулём — ноль выглядит как честное измерение.
/// GPU-замер приходит асинхронно и поэтому относится к одному из предыдущих
/// кадров, а не обязательно к этому.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct FrameTimings {
    pub cpu_submit_ms: f64,
    /// Полный интервал GPU между первой и последней меткой кадра.
    pub gpu_total_ms: Option<f64>,
    /// Время каждого узла графа в миллисекундах, в порядке выполнения.
    pub gpu_pass_ms: BTreeMap<String, f64>,
    /// Пиксели, обработанные opt-in FXAA-проходом в этом кадре. `0`, когда
    /// FXAA выключен или формат цели не поддерживается. FXAA работает только
    /// по LDR/tonemapped изображению и не читает HDR-буферы.
    pub fxaa_pixels: usize,
    /// Инстансы, закодированные opt-in узлом `particles` в этом кадре. `0`,
    /// когда частицы выключены, кадр пуст или все частицы отсечены.
    pub particles_drawn: usize,
    /// Пиксели, обработанные opt-in TAA-проходом в этом кадре. `0`, когда TAA
    /// выключен, формат цели не поддерживается или кадр не закодирован.
    pub taa_pixels: usize,
    /// Пиксели, покрытые opt-in `velocity`-узлом (per-object motion vectors
    /// для PBR-инстансов). `0`, когда motion vectors выключены.
    pub motion_vectors_pixels: usize,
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

#[cfg(test)]
mod tests {
    use super::*;
    use crate::camera::{CameraFrame, CAMERA_FAR, CAMERA_FOV_Y, CAMERA_NEAR};
    use glam::Vec3;

    #[test]
    fn view_description_defaults_to_the_existing_camera_view() {
        let view = ViewDescription::new(CameraView::default(), 800, 600);
        assert_eq!(None, view.custom_frame);
        assert_eq!(CameraView::default(), view.current);
    }

    #[test]
    fn view_description_can_opt_into_and_out_of_a_custom_frame() {
        let frame = CameraFrame::from_look_at(
            Vec3::new(0.0, 10.0, 20.0),
            Vec3::ZERO,
            CAMERA_FOV_Y,
            CAMERA_NEAR,
            CAMERA_FAR,
            800.0,
            600.0,
        )
        .expect("valid frame");
        let view = ViewDescription::new(CameraView::default(), 800, 600).with_camera_frame(frame);
        assert_eq!(Some(frame), view.custom_frame);

        let view = view.without_camera_frame();
        assert_eq!(None, view.custom_frame);
    }

    #[test]
    fn default_view_keeps_the_legacy_space_path() {
        let view = ViewDescription::new(CameraView::default(), 800, 600);
        assert!(view.render_origin.is_zero());
        assert_eq!(0.0, view.space_unit_meters);
        assert_eq!(None, view.space_scene());
    }

    #[test]
    fn render_origin_or_space_unit_opts_into_the_relative_path() {
        let origin = crate::world::RenderOrigin::new(15_900.0, 0.0, 0.0).unwrap();
        let view = ViewDescription::new(CameraView::default(), 800, 600).with_render_origin(origin);
        assert!(view.space_scene().is_some());

        let view =
            ViewDescription::new(CameraView::default(), 800, 600).with_space_unit_meters(10.0);
        assert!(view.space_scene().is_some());

        // A custom frame owns the camera; the space origin is not applied twice.
        let frame = CameraFrame::from_look_at(
            Vec3::new(0.0, 10.0, 20.0),
            Vec3::ZERO,
            CAMERA_FOV_Y,
            CAMERA_NEAR,
            CAMERA_FAR,
            800.0,
            600.0,
        )
        .unwrap();
        let view = view.with_camera_frame(frame);
        assert_eq!(None, view.space_scene());
    }
}
