//! Упаковка тел сцены в инстансный буфер.
//!
//! Тело — это квадрат с центром и радиусом; форму диска или кольца режет
//! fragment shader. Так планета, луна, станция и jump point рисуются одним
//! инстансным draw call без отдельных мешей и без texture-атласа.

use bytemuck::{Pod, Zeroable};
use oncraft_client_core::{BodyKind, PreparedBody};

/// Цвет планеты.
pub const PLANET_COLOR: [f32; 4] = [0.30, 0.52, 0.82, 1.0];
/// Цвет луны.
pub const MOON_COLOR: [f32; 4] = [0.62, 0.64, 0.69, 1.0];
/// Цвет станции.
pub const STATION_COLOR: [f32; 4] = [0.86, 0.74, 0.43, 1.0];
/// Цвет jump point (кольцо).
pub const JUMP_COLOR: [f32; 4] = [0.42, 0.90, 1.0, 0.85];

/// Один инстанс тела: центр, радиус, признак кольца и цвет.
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct BodyInstance {
    pub center: [f32; 2],
    pub radius: f32,
    /// 0.0 — диск, 1.0 — кольцо.
    pub ring: f32,
    pub color: [f32; 4],
}

/// Размер инстанса: 8 float = 32 байта.
pub const BODY_INSTANCE_BYTES: usize = std::mem::size_of::<BodyInstance>();

/// Цвет и форма по типу тела.
pub fn style(kind: BodyKind) -> ([f32; 4], f32) {
    match kind {
        BodyKind::Planet => (PLANET_COLOR, 0.0),
        BodyKind::Moon => (MOON_COLOR, 0.0),
        BodyKind::Station => (STATION_COLOR, 0.0),
        BodyKind::JumpPoint => (JUMP_COLOR, 1.0),
    }
}

/// Упаковать тела в порядке, подготовленном client-core.
pub fn pack_bodies(bodies: &[PreparedBody]) -> Vec<BodyInstance> {
    bodies
        .iter()
        .map(|body| {
            let (color, ring) = style(body.kind);
            BodyInstance {
                center: [body.x, body.y],
                radius: body.radius,
                ring,
                color,
            }
        })
        .collect()
}

/// Байты для записи в vertex-буфер.
pub fn as_bytes(instances: &[BodyInstance]) -> &[u8] {
    bytemuck::cast_slice(instances)
}

/// Атрибуты инстанса, совпадающие с `BodyInstance` и `body.wgsl`.
pub const BODY_INSTANCE_ATTRIBUTES: [wgpu::VertexAttribute; 4] = [
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x2,
        offset: 0,
        shader_location: 0,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32,
        offset: 8,
        shader_location: 1,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32,
        offset: 12,
        shader_location: 2,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 16,
        shader_location: 3,
    },
];

#[cfg(test)]
mod tests {
    use super::*;

    fn body(id: &str, kind: BodyKind) -> PreparedBody {
        PreparedBody {
            id: id.to_string(),
            x: 10.0,
            y: -20.0,
            radius: 30.0,
            kind,
        }
    }

    #[test]
    fn layout_is_two_floats_radius_ring_and_color() {
        assert_eq!(32, BODY_INSTANCE_BYTES);
        assert_eq!(0, BODY_INSTANCE_ATTRIBUTES[0].offset);
        assert_eq!(8, BODY_INSTANCE_ATTRIBUTES[1].offset);
        assert_eq!(12, BODY_INSTANCE_ATTRIBUTES[2].offset);
        assert_eq!(16, BODY_INSTANCE_ATTRIBUTES[3].offset);
    }

    #[test]
    fn pack_preserves_order_and_styles_jump_points_as_rings() {
        let instances = pack_bodies(&[
            body("earth", BodyKind::Planet),
            body("luna", BodyKind::Moon),
            body("station", BodyKind::Station),
            body("gate", BodyKind::JumpPoint),
        ]);
        assert_eq!(4, instances.len());
        assert_eq!([10.0, -20.0], instances[0].center);
        assert_eq!(30.0, instances[0].radius);
        assert_eq!(0.0, instances[0].ring);
        assert_eq!(PLANET_COLOR, instances[0].color);
        assert_eq!(MOON_COLOR, instances[1].color);
        assert_eq!(STATION_COLOR, instances[2].color);
        assert_eq!(1.0, instances[3].ring);
        assert_eq!(JUMP_COLOR, instances[3].color);
    }

    #[test]
    fn bytes_match_the_instance_array() {
        let instances = pack_bodies(&[body("earth", BodyKind::Planet)]);
        assert_eq!(BODY_INSTANCE_BYTES, as_bytes(&instances).len());
    }
}
