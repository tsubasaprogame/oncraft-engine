//! Сцена: геометрия корабля и проекция камеры.
//!
//! Здесь нет wgpu: только данные, которые пойдут в буферы, и математика.
//! Поэтому сцену можно проверять обычными тестами без устройства.

use bytemuck::{Pod, Zeroable};
use glam::camera::rh::proj::directx;
use glam::{Mat4, Vec4};
use oncraft_client_core::CameraView;

/// Вершина меша корабля: только позиция в локальных координатах.
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct Vertex {
    pub position: [f32; 2],
}

/// Треугольник-стрелка: нос и два крыла.
///
/// Один треугольник — baseline Task 5. Он даёт заметную ориентацию по курсу
/// и не тянет за собой индексный буфер; детальная модель придёт с ассетами.
pub const SHIP_VERTICES: [Vertex; 3] = [
    Vertex {
        position: [0.0, 1.4],
    },
    Vertex {
        position: [-0.8, -0.9],
    },
    Vertex {
        position: [0.8, -0.9],
    },
];

/// Сколько вершин рисовать на инстанс.
pub const SHIP_VERTEX_COUNT: u32 = SHIP_VERTICES.len() as u32;

/// Высота и ширина вершины — для валидации layout-а в тестах.
pub const VERTEX_BYTES: usize = std::mem::size_of::<Vertex>();

/// Uniform сцены.
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct SceneUniform {
    pub view_proj: [[f32; 4]; 4],
}

/// Матрица мира → clip для 2D-камеры.
///
/// `directx`-конвенция glam — это NDC с глубиной `0..1`, как ждёт wgpu.
/// Центр видимой области попадает в `(0, 0)`, правый верхний угол — в `(1, 1)`.
pub fn view_projection(camera: &CameraView) -> Mat4 {
    let rect = camera.visible_rect();
    directx::orthographic(rect.min_x, rect.max_x, rect.min_y, rect.max_y, -1.0, 1.0)
}

/// Спроецировать точку мира в clip-пространство (для тестов и отладки).
pub fn project(point: [f32; 2], camera: &CameraView) -> Vec4 {
    view_projection(camera) * Vec4::new(point[0], point[1], 0.0, 1.0)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn camera_centre_maps_to_zero() {
        let camera = CameraView::default();
        let clip = project([0.0, 0.0], &camera);
        assert!((clip.x - 0.0).abs() < 1e-6);
        assert!((clip.y - 0.0).abs() < 1e-6);
        assert!((clip.w - 1.0).abs() < 1e-6);
    }

    #[test]
    fn camera_corners_map_to_clip_edges() {
        let camera = CameraView::default();
        let right_top = project([camera.view_width * 0.5, camera.view_height * 0.5], &camera);
        assert!((right_top.x - 1.0).abs() < 1e-6);
        assert!((right_top.y - 1.0).abs() < 1e-6);
        let left_bottom = project(
            [-camera.view_width * 0.5, -camera.view_height * 0.5],
            &camera,
        );
        assert!((left_bottom.x + 1.0).abs() < 1e-6);
        assert!((left_bottom.y + 1.0).abs() < 1e-6);
    }

    #[test]
    fn zoom_shrinks_the_visible_area() {
        let camera = CameraView {
            zoom: 2.0,
            ..CameraView::default()
        };
        // При zoom 2 край видимой области — половина прежней: 480, не 960.
        let edge = project([camera.view_width * 0.25, 0.0], &camera);
        assert!((edge.x - 1.0).abs() < 1e-6, "480 is the new edge at zoom 2");
        let beyond = project([camera.view_width * 0.5, 0.0], &camera);
        assert!(
            (beyond.x - 2.0).abs() < 1e-6,
            "960 is now twice the half-extent"
        );
    }

    #[test]
    fn focus_moves_the_projection() {
        let camera = CameraView {
            focus_x: 100.0,
            focus_y: -50.0,
            ..CameraView::default()
        };
        let clip = project([100.0, -50.0], &camera);
        assert!(clip.x.abs() < 1e-6);
        assert!(clip.y.abs() < 1e-6);
    }

    #[test]
    fn ship_mesh_has_a_nose_above_the_wings() {
        assert_eq!(3, SHIP_VERTEX_COUNT);
        assert!(SHIP_VERTICES[0].position[1] > SHIP_VERTICES[1].position[1]);
        assert_eq!(8, VERTEX_BYTES);
    }
}
