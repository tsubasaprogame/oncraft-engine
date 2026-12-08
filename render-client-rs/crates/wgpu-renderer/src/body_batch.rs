//! Упаковка тел сцены в инстансный буфер.
//!
//! Тело — единичная сфера с центром, радиусом и цветом; для jump point
//! используется тот же инстанс с плоским кольцом. Один формат инстанса
//! держит все тела, а меш и пайплайн выбираются по типу.

use bytemuck::{Pod, Zeroable};
use oncraft_client_core::camera::world_from_map;
use oncraft_client_core::{BodyKind, PreparedBody, SpaceScene, MAP_TO_WORLD};

/// Цвет планеты.
pub const PLANET_COLOR: [f32; 4] = [0.35, 0.58, 0.85, 1.0];
/// Цвет луны.
pub const MOON_COLOR: [f32; 4] = [0.55, 0.55, 0.62, 1.0];
/// Цвет станции.
pub const STATION_COLOR: [f32; 4] = [0.65, 0.68, 0.72, 1.0];
/// Цвет jump point (кольцо).
pub const JUMP_COLOR: [f32; 4] = [0.42, 0.90, 1.0, 0.85];
/// Цвет звезды по умолчанию (класс G).
pub const STAR_COLOR: [f32; 4] = [1.0, 0.94, 0.72, 1.0];

/// Один инстанс тела: центр в мире, радиус и цвет.
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct BodyInstance {
    pub center: [f32; 3],
    pub radius: f32,
    pub color: [f32; 4],
}

/// Размер инстанса: 8 float = 32 байта.
pub const BODY_INSTANCE_BYTES: usize = std::mem::size_of::<BodyInstance>();

/// Цвет по типу тела.
pub fn color(kind: BodyKind) -> [f32; 4] {
    match kind {
        BodyKind::Star => STAR_COLOR,
        BodyKind::Planet => PLANET_COLOR,
        BodyKind::Moon => MOON_COLOR,
        BodyKind::Station => STATION_COLOR,
        BodyKind::JumpPoint => JUMP_COLOR,
    }
}

/// Цвет планеты по визуальному профилю (`modelId`).
///
/// Тип тела один — `Planet`, а планеты Солнечной системы разные: ржавый
/// Марс, кремовая Венера, голубой Нептун. Профиль приходит из контента и
/// не влияет на правила. `None` — оставить цвет типа.
pub fn model_color(model_id: &str) -> Option<[f32; 4]> {
    Some(match model_id {
        // Классы звёзд: у звезды в modelId лежит спектральный класс.
        "O" | "B" => [0.62, 0.74, 1.0, 1.0],
        "A" => [0.85, 0.90, 1.0, 1.0],
        "F" => [1.0, 0.97, 0.90, 1.0],
        "G" => STAR_COLOR,
        "K" => [1.0, 0.80, 0.52, 1.0],
        "M" => [1.0, 0.62, 0.42, 1.0],
        "mercury" => [0.55, 0.50, 0.45, 1.0],
        "venus" | "greenhouse" => [0.92, 0.82, 0.58, 1.0],
        "mars" | "desert" => [0.72, 0.36, 0.24, 1.0],
        "ceres" => [0.48, 0.44, 0.40, 1.0],
        "jupiter" | "gas_giant" => [0.78, 0.66, 0.50, 1.0],
        "saturn" => [0.85, 0.77, 0.58, 1.0],
        "uranus" | "ice" => [0.55, 0.78, 0.82, 1.0],
        "neptune" => [0.30, 0.45, 0.80, 1.0],
        "pluto" => [0.65, 0.60, 0.55, 1.0],
        "ocean" => [0.25, 0.45, 0.75, 1.0],
        "rocky" => [0.55, 0.50, 0.45, 1.0],
        "lava" => [0.45, 0.22, 0.18, 1.0],
        _ => return None,
    })
}

/// Минимальный радиус в мире: иначе далёкая луна исчезает в пиксель.
pub const MIN_BODY_RADIUS: f32 = 0.15;

/// Упаковать одно тело.
pub fn pack_body(body: &PreparedBody) -> BodyInstance {
    let center = world_from_map(body.x, body.y);
    BodyInstance {
        center: [center.x, center.y, center.z],
        radius: (body.radius * MAP_TO_WORLD).max(MIN_BODY_RADIUS),
        color: model_color(&body.model_id).unwrap_or_else(|| color(body.kind)),
    }
}

/// Pack a body relative to a floating origin / metric space scene.
///
/// The legacy path stays in [`pack_body`] so default frames do not gain an
/// `f64` round-trip. This variant subtracts the origin before the `f32` cast.
pub fn pack_body_in_space(body: &PreparedBody, space: &SpaceScene) -> BodyInstance {
    let center = space.relative_from_map(body.x, body.y, 0.0);
    let scale = space.scale_from_legacy() as f32;
    BodyInstance {
        center: [center.x, center.y, center.z],
        radius: (body.radius * MAP_TO_WORLD * scale).max(MIN_BODY_RADIUS * scale),
        color: model_color(&body.model_id).unwrap_or_else(|| color(body.kind)),
    }
}

/// Упаковать тела в порядке, подготовленном client-core.
pub fn pack_bodies(bodies: &[PreparedBody]) -> Vec<BodyInstance> {
    bodies.iter().map(pack_body).collect()
}

/// Байты для записи в vertex-буфер.
pub fn as_bytes(instances: &[BodyInstance]) -> &[u8] {
    bytemuck::cast_slice(instances)
}

/// Атрибуты инстанса, совпадающие с `BodyInstance` и шейдерами тел.
pub const BODY_INSTANCE_ATTRIBUTES: [wgpu::VertexAttribute; 3] = [
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x3,
        offset: 0,
        shader_location: 3,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32,
        offset: 12,
        shader_location: 4,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 16,
        shader_location: 5,
    },
];

#[cfg(test)]
mod tests {
    use super::*;

    fn body(id: &str, x: f32, y: f32, radius: f32, kind: BodyKind) -> PreparedBody {
        PreparedBody {
            id: id.to_string(),
            x,
            y,
            radius,
            kind,
            model_id: "test".to_string(),
            orbit_radius: None,
            orbit_parent_id: None,
            orbit_center: None,
        }
    }

    #[test]
    fn layout_is_center_radius_and_color() {
        assert_eq!(32, BODY_INSTANCE_BYTES);
        assert_eq!(0, BODY_INSTANCE_ATTRIBUTES[0].offset);
        assert_eq!(12, BODY_INSTANCE_ATTRIBUTES[1].offset);
        assert_eq!(16, BODY_INSTANCE_ATTRIBUTES[2].offset);
    }

    #[test]
    fn pack_maps_map_coordinates_to_world_and_keeps_styles() {
        let instances = pack_bodies(&[
            body("earth", 10.0, -20.0, 30.0, BodyKind::Planet),
            body("luna", 0.0, 0.0, 1.0, BodyKind::Moon),
            body("station", 0.0, 0.0, 10.0, BodyKind::Station),
            body("gate", 0.0, 0.0, 20.0, BodyKind::JumpPoint),
        ]);
        assert_eq!(4, instances.len());
        assert_eq!([1.0, 0.0, 2.0], instances[0].center);
        assert!((instances[0].radius - 3.0).abs() < 1e-6);
        assert_eq!(PLANET_COLOR, instances[0].color);
        assert_eq!(MOON_COLOR, instances[1].color);
        assert_eq!(STATION_COLOR, instances[2].color);
        assert_eq!(JUMP_COLOR, instances[3].color);
        // Мелкая луна не исчезает в один пиксель.
        assert_eq!(MIN_BODY_RADIUS, instances[1].radius);
    }

    #[test]
    fn bytes_match_the_instance_array() {
        let instances = pack_bodies(&[body("earth", 0.0, 0.0, 20.0, BodyKind::Planet)]);
        assert_eq!(BODY_INSTANCE_BYTES, as_bytes(&instances).len());
    }

    #[test]
    fn pack_in_space_subtracts_the_origin_before_the_f32_cast() {
        let origin = oncraft_client_core::RenderOrigin::new(15_900.0, 0.0, 0.0).unwrap();
        let scene = SpaceScene::new(origin, 1.0).unwrap();
        let instance = pack_body_in_space(
            &body("earth", 16_000.0, 0.0, 30.0, BodyKind::Planet),
            &scene,
        );
        assert_eq!([100.0, 0.0, 0.0], instance.center);
        // Radius follows the active metres-per-map-unit factor (30 m here).
        assert!(
            (instance.radius - 30.0).abs() < 1.0e-4,
            "{}",
            instance.radius
        );
    }

    #[test]
    fn star_spectral_classes_get_their_own_colors() {
        // Класс G — цвет звезды по умолчанию, без профиля.
        assert_eq!(Some(STAR_COLOR), model_color("G"));
        assert_eq!(STAR_COLOR, color(BodyKind::Star));
        let mut sun = body("sun", 0.0, 0.0, 90.0, BodyKind::Star);
        sun.model_id = "G".to_string();
        assert_eq!(STAR_COLOR, pack_body(&sun).color);
        // Горячие звёзды синее, холодные краснее.
        let blue = model_color("B").unwrap();
        let red = model_color("M").unwrap();
        assert!(blue[2] > blue[0]);
        assert!(red[0] > red[2]);
    }

    #[test]
    fn solar_system_profiles_give_planets_their_own_colors() {
        let mut mars = body("mars", 0.0, 0.0, 34.0, BodyKind::Planet);
        mars.model_id = "mars".to_string();
        let mut neptune = body("neptune", 0.0, 0.0, 50.0, BodyKind::Planet);
        neptune.model_id = "neptune".to_string();
        let packed = pack_bodies(&[mars, neptune]);
        assert_eq!(model_color("mars"), Some(packed[0].color));
        assert_eq!(model_color("neptune"), Some(packed[1].color));
        assert_ne!(packed[0].color, packed[1].color);
        // Неизвестный профиль остаётся с цветом типа.
        let plain = body("rock", 0.0, 0.0, 10.0, BodyKind::Planet);
        assert_eq!(PLANET_COLOR, pack_body(&plain).color);
        // Луны не перекрашиваются профилем планеты.
        assert_eq!(None, model_color("moon"));
    }
}
