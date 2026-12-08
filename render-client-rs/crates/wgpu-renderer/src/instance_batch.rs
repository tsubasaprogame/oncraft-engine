//! Упаковка кораблей в инстансный буфер.
//!
//! ## Зачем своя структура, а не `Mat4` из glam
//!
//! `glam::Mat4` — тип для вычислений, его layout не обязан совпадать
//! с тем, что ждёт GPU. На провод к GPU уходит `[[f32; 4]; 4]` в порядке
//! столбцов × 4 плюс цвет. Тест фиксирует и порядок, и размер: сдвиг
//! на один float здесь выглядит как «корабли разъехались» и ищется долго.
//!
//! `Pod` из bytemuck даёт безопасное приведение к байтам без `unsafe`
//! в нашем коде: структура без padding-а, все поля `f32`.

use bytemuck::{Pod, Zeroable};
use glam::{Mat4, Vec3};
use oncraft_client_core::camera::world_from_map;
use oncraft_client_core::{PreparedShip, SpaceScene, SHIP_WORLD_Y};

/// Цвет корабля игрока.
pub const PLAYER_COLOR: [f32; 4] = [0.43, 0.78, 1.0, 1.0];
/// Цвет NPC.
pub const NPC_COLOR: [f32; 4] = [0.93, 0.62, 0.34, 1.0];

/// Один инстанс корабля: матрица модели и цвет.
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct ShipInstance {
    /// Матрица модели по столбцам: 16 float.
    pub model: [[f32; 4]; 4],
    /// Линейный RGBA.
    pub color: [f32; 4],
}

/// Сколько float занимает один инстанс.
pub const SHIP_INSTANCE_FLOATS: usize = 20;
/// Сколько байт занимает один инстанс.
pub const SHIP_INSTANCE_BYTES: usize = SHIP_INSTANCE_FLOATS * 4;

/// Матрица корабля: перенос в мир, поворот вокруг вертикали и масштаб.
///
/// Курс приходит в радианах; модель низкая и вытянутая по курсу, как в
/// LWJGL-эталоне.
pub fn ship_model_matrix(x: f32, y: f32, heading: f64) -> Mat4 {
    let translation = world_from_map(x, y) + Vec3::Y * SHIP_WORLD_Y;
    Mat4::from_translation(translation)
        * Mat4::from_rotation_y(heading as f32)
        * Mat4::from_scale(Vec3::new(1.2, 0.5, 2.0))
}

/// Упаковать видимые корабли в порядке `PreparedFrame`.
///
/// Порядок не сортируется повторно: `prepare_frame` уже дал стабильный
/// порядок (игрок первым, остальные по id), и второй сорт только разошёлся
/// бы с ним.
pub fn pack_ships(ships: &[PreparedShip]) -> Vec<ShipInstance> {
    ships
        .iter()
        .map(|ship| ShipInstance {
            model: ship_model_matrix(ship.x, ship.y, ship.heading).to_cols_array_2d(),
            color: if ship.player { PLAYER_COLOR } else { NPC_COLOR },
        })
        .collect()
}

/// Ship model matrix relative to a floating origin / metric space scene.
///
/// Translation, height and model scale are derived in `f64`/scaled units, then
/// only the small camera-relative result is cast to `f32`.
pub fn ship_model_matrix_in_space(x: f32, y: f32, heading: f64, space: &SpaceScene) -> Mat4 {
    let scale = space.scale_from_legacy() as f32;
    let mut translation = space.relative_from_map(x, y, 0.0);
    translation.y += SHIP_WORLD_Y * scale;
    Mat4::from_translation(translation)
        * Mat4::from_rotation_y(heading as f32)
        * Mat4::from_scale(Vec3::new(1.2, 0.5, 2.0) * scale)
}

/// Pack visible ships relative to a floating origin / metric space scene.
pub fn pack_ships_in_space(ships: &[PreparedShip], space: &SpaceScene) -> Vec<ShipInstance> {
    ships
        .iter()
        .map(|ship| ShipInstance {
            model: ship_model_matrix_in_space(ship.x, ship.y, ship.heading, space)
                .to_cols_array_2d(),
            color: if ship.player { PLAYER_COLOR } else { NPC_COLOR },
        })
        .collect()
}

/// Байты для `queue.write_buffer`.
pub fn as_bytes(instances: &[ShipInstance]) -> &[u8] {
    bytemuck::cast_slice(instances)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ship(id: &str, x: f32, y: f32, heading: f64, player: bool) -> PreparedShip {
        PreparedShip {
            id: id.to_string(),
            x,
            y,
            heading,
            model_id: "mk1".to_string(),
            player,
        }
    }

    #[test]
    fn instance_layout_is_twenty_floats_and_eighty_bytes() {
        assert_eq!(20, SHIP_INSTANCE_FLOATS);
        assert_eq!(80, SHIP_INSTANCE_BYTES);
        assert_eq!(SHIP_INSTANCE_BYTES, std::mem::size_of::<ShipInstance>());
        assert_eq!(4, std::mem::align_of::<ShipInstance>());
    }

    #[test]
    fn translation_lands_in_the_last_column_with_ship_height() {
        let matrix = ship_model_matrix(10.0, -4.0, 0.0);
        let columns = matrix.to_cols_array_2d();
        assert_eq!([1.0, 0.65, 0.4, 1.0], columns[3]);
        // Без поворота остаётся масштаб LWJGL: 1.2 × 0.5 × 2.0.
        assert_eq!([1.2, 0.0, 0.0, 0.0], columns[0]);
        assert_eq!([0.0, 0.5, 0.0, 0.0], columns[1]);
        assert_eq!([0.0, 0.0, 2.0, 0.0], columns[2]);
    }

    #[test]
    fn quarter_turn_rotates_forward_into_x() {
        let matrix = ship_model_matrix(0.0, 0.0, std::f64::consts::FRAC_PI_2);
        let rotated = matrix * glam::Vec4::new(0.0, 0.0, 1.0, 0.0);
        assert!((rotated.x - 2.0).abs() < 1e-5);
        assert!(rotated.z.abs() < 1e-5);
    }

    #[test]
    fn pack_preserves_order_and_assigns_colors() {
        let ships = vec![
            ship("player", 1.0, 2.0, 0.0, true),
            ship("npc", 3.0, 4.0, 0.0, false),
        ];
        let packed = pack_ships(&ships);
        assert_eq!(2, packed.len());
        assert_eq!(PLAYER_COLOR, packed[0].color);
        assert_eq!(NPC_COLOR, packed[1].color);
        assert_eq!([0.3, 0.65, -0.4, 1.0], packed[1].model[3]);
    }

    #[test]
    fn pack_in_space_keeps_small_relative_translation_at_16_km() {
        let origin = oncraft_client_core::RenderOrigin::new(15_900.0, 0.0, 0.0).unwrap();
        let scene = SpaceScene::new(origin, 1.0).unwrap();
        let matrix = ship_model_matrix_in_space(16_000.0, 0.0, 0.0, &scene);
        let columns = matrix.to_cols_array_2d();
        assert!((columns[3][0] - 100.0).abs() < 1.0e-3, "{:?}", columns[3]);
        // Metric unit scales the legacy model (0.1 units/map unit → 1 m/unit).
        assert!((columns[0][0] - 12.0).abs() < 1.0e-4, "{:?}", columns[0]);
        assert!((columns[3][1] - 6.5).abs() < 1.0e-4, "{:?}", columns[3]);
    }

    #[test]
    fn bytes_are_exactly_the_instance_array() {
        let packed = pack_ships(&[ship("a", 0.0, 0.0, 0.0, false)]);
        let bytes = as_bytes(&packed);
        assert_eq!(SHIP_INSTANCE_BYTES, bytes.len());
    }
}
