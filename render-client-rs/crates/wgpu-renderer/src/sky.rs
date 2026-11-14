//! Слоистое процедурное небо.
//!
//! ## Почему слои, а не одна текстура
//!
//! Туманности двигаются с разной скоростью относительно камеры: ближний
//! слой быстрее, дальний почти стоит. Это даёт ощущение глубины без
//! геометрии. Baseline — три слоя одним draw call: каждый слой считается
//! в одном фрагментном шейдере, а не отдельным вызовом.
//!
//! ## Шов
//!
//! Смещение слоя заворачивается в `[0, 1)`. Без `fract` на границе
//! появлялся бы шов — полоса, где слой обрывается вместо продолжения.
//! `wrap01` и его тесты фиксируют это поведение.

use bytemuck::{Pod, Zeroable};
use oncraft_client_core::CameraView;

/// Сколько слоёв неба рисуется в baseline.
pub const SKY_LAYER_COUNT: usize = 3;

/// Uniform неба. Layout совпадает с `sky.wgsl`:
/// `vec2 + f32 + f32` = 16 байт, затем два массива `vec4` по 48.
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct SkyUniform {
    pub focus: [f32; 2],
    pub elapsed: f32,
    pub aspect: f32,
    pub layer_offsets: [[f32; 4]; SKY_LAYER_COUNT],
    pub layer_colors: [[f32; 4]; SKY_LAYER_COUNT],
}

/// Размер uniform-а: 112 байт, кратно 16 для uniform-выравнивания.
pub const SKY_UNIFORM_BYTES: usize = std::mem::size_of::<SkyUniform>();

/// Скорость слоя по X и Y (в единицах UV на секунду).
const LAYER_SPEEDS: [[f32; 2]; SKY_LAYER_COUNT] = [[0.004, 0.0], [0.009, 0.001], [0.016, 0.003]];

/// Цвет слоя в линейном RGB плюс вес `a`.
const LAYER_COLORS: [[f32; 4]; SKY_LAYER_COUNT] = [
    [0.03, 0.04, 0.09, 1.0],
    [0.11, 0.06, 0.19, 0.55],
    [0.05, 0.13, 0.16, 0.35],
];

/// Завернуть значение в `[0, 1)`, корректно и для отрицательных чисел.
pub fn wrap01(value: f32) -> f32 {
    value - value.floor()
}

/// Смещение слоя за `elapsed` секунд.
pub fn layer_offset(elapsed: f32, speed: f32) -> f32 {
    wrap01(elapsed * speed)
}

/// Собрать uniform неба для кадра.
pub fn sky_uniform(camera: &CameraView, elapsed: f32) -> SkyUniform {
    let elapsed = elapsed.max(0.0);
    let mut layer_offsets = [[0.0f32; 4]; SKY_LAYER_COUNT];
    for (index, offset) in layer_offsets.iter_mut().enumerate() {
        let speed = LAYER_SPEEDS[index];
        offset[0] = layer_offset(elapsed, speed[0]);
        offset[1] = layer_offset(elapsed, speed[1]);
        // Центр пятна слоя тоже движется, но медленнее: иначе все туманности
        // шли бы строем.
        offset[2] = wrap01(0.35 + elapsed * speed[0] * 0.35);
        offset[3] = wrap01(0.62 - elapsed * speed[1] * 0.2);
    }
    SkyUniform {
        focus: [camera.focus_x, camera.focus_y],
        elapsed,
        aspect: aspect_ratio(camera),
        layer_offsets,
        layer_colors: LAYER_COLORS,
    }
}

fn aspect_ratio(camera: &CameraView) -> f32 {
    if camera.view_height > 0.0 {
        camera.view_width / camera.view_height
    } else {
        1.0
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn wrap_is_always_half_open() {
        for value in [-3.25f32, -0.001, 0.0, 0.5, 0.999, 1.0, 7.75] {
            let wrapped = wrap01(value);
            assert!(
                (0.0..1.0).contains(&wrapped),
                "{value} wrapped to {wrapped}"
            );
        }
        assert!((wrap01(1.25) - 0.25).abs() < 1e-6);
        assert!((wrap01(-0.25) - 0.75).abs() < 1e-6);
    }

    #[test]
    fn layers_move_independently() {
        let first = layer_offset(10.0, 0.004);
        let second = layer_offset(10.0, 0.009);
        assert!(
            (first - second).abs() > 1e-4,
            "layers must not share motion"
        );
    }

    #[test]
    fn uniform_layout_is_112_bytes() {
        assert_eq!(112, SKY_UNIFORM_BYTES);
        assert_eq!(3, SKY_LAYER_COUNT);
    }

    #[test]
    fn uniform_offsets_wrap_and_focus_follows_camera() {
        let camera = CameraView {
            focus_x: 42.0,
            focus_y: -7.0,
            ..CameraView::default()
        };
        let uniform = sky_uniform(&camera, 123.0);
        assert_eq!([42.0, -7.0], uniform.focus);
        assert!(uniform.aspect > 1.0);
        for offset in uniform.layer_offsets {
            for value in offset {
                assert!((0.0..1.0).contains(&value), "offset {value} not wrapped");
            }
        }
    }

    #[test]
    fn negative_elapsed_is_clamped_not_wrapped_backwards() {
        let uniform = sky_uniform(&CameraView::default(), -5.0);
        assert_eq!(0.0, uniform.elapsed);
    }
}
