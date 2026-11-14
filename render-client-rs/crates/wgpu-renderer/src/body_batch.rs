//! Упаковка тел сцены в инстансный буфер.
//!
//! Тело — единичная сфера с центром, радиусом и цветом; для jump point
//! используется тот же инстанс с плоским кольцом. Один формат инстанса
//! держит все тела, а меш и пайплайн выбираются по типу.

use bytemuck::{Pod, Zeroable};
use oncraft_client_core::camera::world_from_map;
use oncraft_client_core::{BodyKind, PreparedBody, MAP_TO_WORLD};

/// Цвет планеты.
pub const PLANET_COLOR: [f32; 4] = [0.35, 0.58, 0.85, 1.0];
/// Цвет луны.
pub const MOON_COLOR: [f32; 4] = [0.55, 0.55, 0.62, 1.0];
/// Цвет станции.
pub const STATION_COLOR: [f32; 4] = [0.65, 0.68, 0.72, 1.0];
/// Цвет jump point (кольцо).
pub const JUMP_COLOR: [f32; 4] = [0.42, 0.90, 1.0, 0.85];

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
        BodyKind::Planet => PLANET_COLOR,
        BodyKind::Moon => MOON_COLOR,
        BodyKind::Station => STATION_COLOR,
        BodyKind::JumpPoint => JUMP_COLOR,
    }
}

/// Минимальный радиус в мире: иначе далёкая луна исчезает в пиксель.
pub const MIN_BODY_RADIUS: f32 = 0.15;

/// Упаковать одно тело.
pub fn pack_body(body: &PreparedBody) -> BodyInstance {
    let center = world_from_map(body.x, body.y);
    BodyInstance {
        center: [center.x, center.y, center.z],
        radius: (body.radius * MAP_TO_WORLD).max(MIN_BODY_RADIUS),
        color: color(body.kind),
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
}
