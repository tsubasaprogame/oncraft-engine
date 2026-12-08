//! Слоистое звёздное небо — порт `render-lwjgl/.../sky.frag`.
//!
//! ## Что переносится
//!
//! Эталон рисует небо из пяти PNG-атласов (far-haze, main-emission, dust,
//! near-filaments, galaxy) и профиля `sky-profile.json`: палитра, четыре
//! туманности с параллаксом, три процедурных слоя звёзд и галактика. Здесь
//! тот же профиль зашит константами (сверяется тестами) и упаковывается в
//! uniform, а WGSL-порт сохраняет математику оригинала: `spatialDirection`,
//! `layeredUv`, `layeredSample`, `spatialStarLayer`, `hash31`.
//!
//! ## Почему uniform такой большой
//!
//! В GLSL профиль передавался отдельными `glUniform4f`-массивами. В WGSL
//! uniform-массивы имеют фиксированную длину, поэтому все массивы профиля
//! лежат рядом в одном `SkyUniform`. `layered_order` — порядок композиции,
//! отсортированный по глубине (дальние объекты первыми).
//!
//! ## Завершение UV
//!
//! Текстуры туманностей повторяются по долготе (`repeat` по U). Швы на
//! границе лечатся `fract` в `layeredSample` — так же, как в эталоне.

use bytemuck::{Pod, Zeroable};
use glam::{Mat4, Vec3};
use oncraft_client_core::CameraView;

/// Сколько слоёв туманностей в профиле.
pub const SKY_LAYER_COUNT: usize = 4;
/// Сколько процедурных слоёв звёзд.
pub const SKY_STAR_COUNT: usize = 3;
/// Сколько цветов в палитре профиля.
pub const SKY_PALETTE_COUNT: usize = 7;
/// Сколько слотов в порядке композиции.
pub const SKY_ORDER_COUNT: usize = 8;

/// Один слой туманности слоистого неба.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct LayeredSkyLayer {
    pub enabled: bool,
    pub depth: f32,
    pub opacity: f32,
    pub rotation_degrees_per_second: f32,
    pub drift_per_second: [f32; 3],
    pub additive: bool,
}

/// Один слой процедурных звёзд.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct StarLayer {
    pub enabled: bool,
    pub density: f32,
    pub size: f32,
    pub brightness: f32,
    pub depth: f32,
    pub parallax: f32,
    pub rotation_degrees_per_second: f32,
    pub seed_offset: i32,
    pub drift_per_second: [f32; 3],
}

/// Галактика на небе.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Galaxy {
    pub enabled: bool,
    pub center: [f32; 3],
    pub depth: f32,
    pub angular_size_degrees: f32,
    pub tilt_degrees: f32,
    pub roll_degrees: f32,
    pub opacity: f32,
    pub rotation_degrees_per_second: f32,
    pub drift_per_second: [f32; 3],
}

/// Профиль неба. Значения совпадают с `render-lwjgl/.../sky-profile.json`
/// (`DEEP`, seed 1337).
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct SkyProfile {
    pub seed: i32,
    pub star_intensity: f32,
    pub animation_speed: f32,
    pub parallax_strength: f32,
    /// RGB в 0..1 плюс неиспользуемый четвёртый компонент.
    pub palette: [[f32; 4]; SKY_PALETTE_COUNT],
    pub layers: [LayeredSkyLayer; SKY_LAYER_COUNT],
    pub stars: [StarLayer; SKY_STAR_COUNT],
    pub galaxy: Galaxy,
}

const fn rgb(red: u32, green: u32, blue: u32) -> [f32; 4] {
    [
        red as f32 / 255.0,
        green as f32 / 255.0,
        blue as f32 / 255.0,
        0.0,
    ]
}

/// Встроенный профиль из `sky-profile.json`.
pub const DEFAULT_PROFILE: SkyProfile = SkyProfile {
    seed: 1337,
    star_intensity: 1.6,
    animation_speed: 1.0,
    parallax_strength: 1.0,
    palette: [
        rgb(0x01, 0x02, 0x08), // void
        rgb(0x02, 0x06, 0x10), // shadow
        rgb(0x0D, 0x49, 0x64), // mid
        rgb(0x8F, 0xE8, 0xF2), // core
        rgb(0x9A, 0x2F, 0x78), // accent
        rgb(0xFF, 0xE1, 0xB5), // starWarm
        rgb(0xC4, 0xDD, 0xFF), // starCool
    ],
    layers: [
        LayeredSkyLayer {
            enabled: true,
            depth: 12.0,
            opacity: 0.75,
            rotation_degrees_per_second: 0.0004,
            drift_per_second: [0.0002, 0.0, 0.0001],
            additive: false,
        },
        LayeredSkyLayer {
            enabled: true,
            depth: 7.0,
            opacity: 0.95,
            rotation_degrees_per_second: -0.0007,
            drift_per_second: [-0.0003, 0.0001, 0.0],
            additive: true,
        },
        LayeredSkyLayer {
            enabled: true,
            depth: 4.0,
            opacity: 0.90,
            rotation_degrees_per_second: 0.0011,
            drift_per_second: [0.0005, -0.0001, 0.0002],
            additive: false,
        },
        LayeredSkyLayer {
            enabled: true,
            depth: 2.0,
            opacity: 0.85,
            rotation_degrees_per_second: -0.0018,
            drift_per_second: [-0.0007, 0.0002, 0.0],
            additive: true,
        },
    ],
    stars: [
        StarLayer {
            enabled: true,
            density: 1.2,
            size: 1.1,
            brightness: 1.0,
            depth: 20.0,
            parallax: 0.0,
            rotation_degrees_per_second: 0.0003,
            seed_offset: 101,
            drift_per_second: [0.0, 0.0, 0.0],
        },
        StarLayer {
            enabled: true,
            density: 0.75,
            size: 1.8,
            brightness: 1.3,
            depth: 9.0,
            parallax: 0.0,
            rotation_degrees_per_second: -0.0006,
            seed_offset: 211,
            drift_per_second: [0.0, 0.0, 0.0],
        },
        StarLayer {
            enabled: true,
            density: 0.25,
            size: 2.8,
            brightness: 1.8,
            depth: 3.0,
            parallax: 0.0,
            rotation_degrees_per_second: 0.001,
            seed_offset: 307,
            drift_per_second: [0.0, 0.0, 0.0],
        },
    ],
    galaxy: Galaxy {
        enabled: true,
        center: [-0.359349, -0.211384, -0.908925],
        depth: 24.0,
        angular_size_degrees: 34.0,
        tilt_degrees: 58.0,
        roll_degrees: -18.0,
        opacity: 0.9,
        rotation_degrees_per_second: 0.001,
        drift_per_second: [0.0, 0.0, 0.0],
    },
};

/// Uniform неба. Layout повторяет `sky_layered.wgsl`; каждое поле начинается
/// с 16-байтной границы.
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct SkyUniform {
    pub inverse_view_projection: [[f32; 4]; 4],
    pub camera_position: [f32; 4],
    pub time_seconds: f32,
    pub sky_seed: f32,
    pub star_intensity: f32,
    pub parallax_strength: f32,
    pub palette: [[f32; 4]; SKY_PALETTE_COUNT],
    pub layered_a: [[f32; 4]; SKY_LAYER_COUNT],
    pub layered_b: [[f32; 4]; SKY_LAYER_COUNT],
    /// Порядок композиции, упакованный по четыре id в `vec4`:
    /// uniform-массивы в WGSL требуют шаг 16 байт.
    pub layered_order: [[i32; 4]; 2],
    pub star_a: [[f32; 4]; SKY_STAR_COUNT],
    pub star_b: [[f32; 4]; SKY_STAR_COUNT],
    pub star_c: [[f32; 4]; SKY_STAR_COUNT],
    pub galaxy_a: [f32; 4],
    pub galaxy_b: [f32; 4],
    pub galaxy_c: [f32; 4],
    pub galaxy_d: [f32; 4],
    pub galaxy_e: [f32; 4],
}

/// Размер uniform-а: 592 байта, кратно 16.
pub const SKY_UNIFORM_BYTES: usize = std::mem::size_of::<SkyUniform>();

/// Порядок композиции: дальние объекты первыми, ближние поверх.
///
/// `0` — галактика, `1..=3` — слои звёзд, `4..` — слои туманностей.
/// Порт `layeredCompositionOrder` из Kotlin-эталона; стабильная сортировка
/// важна при равных глубинах.
pub fn composition_order(profile: &SkyProfile) -> [i32; SKY_ORDER_COUNT] {
    let mut objects: Vec<(i32, f32)> = Vec::new();
    if profile.galaxy.enabled {
        objects.push((0, profile.galaxy.depth));
    }
    for (index, star) in profile.stars.iter().enumerate() {
        if star.enabled {
            objects.push(((index + 1) as i32, star.depth));
        }
    }
    for (index, layer) in profile.layers.iter().enumerate() {
        if layer.enabled {
            objects.push(((index + SKY_STAR_COUNT + 1) as i32, layer.depth));
        }
    }
    objects.sort_by(|left, right| {
        right
            .1
            .partial_cmp(&left.1)
            .unwrap_or(std::cmp::Ordering::Equal)
    });
    let mut order = [-1i32; SKY_ORDER_COUNT];
    for (slot, (id, _)) in objects.into_iter().take(SKY_ORDER_COUNT).enumerate() {
        order[slot] = id;
    }
    order
}

/// Собрать uniform неба для кадра.
///
/// `time_seconds` — игровое время (`tick / 30`), как в LWJGL-эталоне.
pub fn sky_uniform(
    profile: &SkyProfile,
    camera: &CameraView,
    inverse_view_projection: Mat4,
    time_seconds: f32,
) -> SkyUniform {
    sky_uniform_with_eye(profile, camera.eye(), inverse_view_projection, time_seconds)
}

/// Build the sky uniform from an explicit eye position.
///
/// Custom camera frames are camera-relative, so the matching eye is the render
/// origin and [`Mat4`] is the inverse of the camera-relative view-projection.
/// The direction reconstructs the same sky as the world-space path because the
/// eye translation cancels in `inverse * ndc - eye`.
pub fn sky_uniform_with_eye(
    profile: &SkyProfile,
    eye: Vec3,
    inverse_view_projection: Mat4,
    time_seconds: f32,
) -> SkyUniform {
    let time = (time_seconds * profile.animation_speed).max(0.0);

    let mut layered_a = [[0.0f32; 4]; SKY_LAYER_COUNT];
    let mut layered_b = [[0.0f32; 4]; SKY_LAYER_COUNT];
    for (index, layer) in profile.layers.iter().enumerate() {
        layered_a[index] = [
            layer.depth,
            layer.opacity,
            layer.rotation_degrees_per_second,
            if layer.enabled { 1.0 } else { 0.0 },
        ];
        layered_b[index] = [
            layer.drift_per_second[0],
            layer.drift_per_second[1],
            layer.drift_per_second[2],
            if layer.additive { 1.0 } else { 0.0 },
        ];
    }

    let mut star_a = [[0.0f32; 4]; SKY_STAR_COUNT];
    let mut star_b = [[0.0f32; 4]; SKY_STAR_COUNT];
    let mut star_c = [[0.0f32; 4]; SKY_STAR_COUNT];
    for (index, star) in profile.stars.iter().enumerate() {
        star_a[index] = [star.density, star.size, star.brightness, star.depth];
        star_b[index] = [
            star.parallax,
            star.rotation_degrees_per_second,
            star.seed_offset as f32,
            if star.enabled { 1.0 } else { 0.0 },
        ];
        star_c[index] = [
            star.drift_per_second[0],
            star.drift_per_second[1],
            star.drift_per_second[2],
            0.0,
        ];
    }

    let galaxy = &profile.galaxy;
    let order = composition_order(profile);
    SkyUniform {
        inverse_view_projection: inverse_view_projection.to_cols_array_2d(),
        camera_position: [eye.x, eye.y, eye.z, 0.0],
        time_seconds: time,
        sky_seed: profile.seed as f32,
        star_intensity: profile.star_intensity,
        parallax_strength: profile.parallax_strength,
        palette: profile.palette,
        layered_a,
        layered_b,
        layered_order: [
            [order[0], order[1], order[2], order[3]],
            [order[4], order[5], order[6], order[7]],
        ],
        star_a,
        star_b,
        star_c,
        galaxy_a: [
            galaxy.center[0],
            galaxy.center[1],
            galaxy.center[2],
            if galaxy.enabled { 1.0 } else { 0.0 },
        ],
        galaxy_b: [
            galaxy.depth,
            0.0,
            galaxy.angular_size_degrees,
            galaxy.tilt_degrees,
        ],
        galaxy_c: [galaxy.roll_degrees, 0.0, 0.0, galaxy.opacity],
        galaxy_d: [0.0, 0.0, galaxy.rotation_degrees_per_second, 0.0],
        galaxy_e: [
            galaxy.drift_per_second[0],
            galaxy.drift_per_second[1],
            galaxy.drift_per_second[2],
            0.0,
        ],
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn uniform_layout_is_592_bytes() {
        assert_eq!(592, SKY_UNIFORM_BYTES);
        assert_eq!(0, SKY_UNIFORM_BYTES % 16);
    }

    #[test]
    fn default_profile_matches_the_reference_composition_order() {
        // Порядок из LWJGL для глубины 24/20/12/9/7/4/3/2.
        assert_eq!(
            [0, 1, 4, 2, 5, 6, 3, 7],
            composition_order(&DEFAULT_PROFILE)
        );
    }

    #[test]
    fn palette_matches_the_deep_profile() {
        let expected = [
            [1.0 / 255.0, 2.0 / 255.0, 8.0 / 255.0],
            [2.0 / 255.0, 6.0 / 255.0, 16.0 / 255.0],
            [13.0 / 255.0, 73.0 / 255.0, 100.0 / 255.0],
            [143.0 / 255.0, 232.0 / 255.0, 242.0 / 255.0],
            [154.0 / 255.0, 47.0 / 255.0, 120.0 / 255.0],
            [1.0, 225.0 / 255.0, 181.0 / 255.0],
            [196.0 / 255.0, 221.0 / 255.0, 1.0],
        ];
        for (palette, expected) in DEFAULT_PROFILE.palette.iter().zip(expected) {
            for (value, expected) in palette[..3].iter().zip(expected) {
                assert!((value - expected).abs() < 1e-6);
            }
        }
    }

    #[test]
    fn uniform_follows_camera_and_time() {
        let camera = CameraView {
            focus_x: 42.0,
            focus_y: -7.0,
            ..CameraView::default()
        };
        let inverse = camera.view_projection().inverse();
        let uniform = sky_uniform(&DEFAULT_PROFILE, &camera, inverse, 12.0);
        let eye = camera.eye();
        assert_eq!([eye.x, eye.y, eye.z, 0.0], uniform.camera_position);
        assert_eq!(12.0, uniform.time_seconds);
        assert_eq!(1337.0, uniform.sky_seed);
        assert_eq!(1.0, uniform.layered_a[0][3]);
        assert_eq!(0.0, uniform.layered_b[0][3]);
        assert_eq!(1.0, uniform.layered_b[1][3]);
        assert_eq!(1.0, uniform.star_b[0][3]);
        assert_eq!(101.0, uniform.star_b[0][2]);
        // Обратная матрица действительно возвращает направление в мир:
        // камера смотрит от +Z к центру, поэтому дальняя точка уходит в -Z.
        let direction = (inverse * glam::Vec4::new(0.0, 0.0, 1.0, 1.0))
            .truncate()
            .normalize();
        assert!(direction.z < 0.0);
    }

    #[test]
    fn disabled_objects_are_skipped_in_the_order() {
        let mut profile = DEFAULT_PROFILE;
        profile.galaxy.enabled = false;
        profile.stars[0].enabled = false;
        let order = composition_order(&profile);
        // Остались слои 12/9/7/4/3/2 и звёзды 2/3; галактика и star0 выключены.
        assert_eq!([4, 2, 5, 6, 3, 7, -1, -1], order);
    }

    #[test]
    fn negative_time_is_clamped() {
        let camera = CameraView::default();
        let inverse = camera.view_projection().inverse();
        let uniform = sky_uniform(&DEFAULT_PROFILE, &camera, inverse, -5.0);
        assert_eq!(0.0, uniform.time_seconds);
    }

    #[test]
    fn explicit_eye_path_matches_the_camera_view_path() {
        let camera = CameraView {
            focus_x: 12.0,
            focus_y: -3.0,
            zoom: 1.7,
            yaw: 0.2,
            ..CameraView::default()
        };
        let inverse = camera.view_projection().inverse();
        let from_camera = sky_uniform(&DEFAULT_PROFILE, &camera, inverse, 7.0);
        let from_eye = sky_uniform_with_eye(&DEFAULT_PROFILE, camera.eye(), inverse, 7.0);
        assert_eq!(from_camera, from_eye);
    }
}
