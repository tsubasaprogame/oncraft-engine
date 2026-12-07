//! Сцена: меши, проекция камеры и геометрия тел.
//!
//! Здесь нет wgpu: только данные, которые пойдут в буферы, и математика.
//! Поэтому сцену можно проверять обычными тестами без устройства.
//!
//! Координаты карты `(x, y)` переводятся в мир `(x/10, 0, -y/10)`.
//! Корабль — низкополигональная модель из LWJGL-эталона, тело — единичная
//! сфера, которую инстанс растягивает до нужного радиуса.

use bytemuck::{Pod, Zeroable};
use glam::{Mat4, Vec3, Vec4};
use oncraft_client_core::CameraView;
use std::f32::consts::{PI, TAU};

/// Вершина меша: позиция, нормаль и UV в локальных координатах.
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct Vertex {
    pub position: [f32; 3],
    pub normal: [f32; 3],
    pub uv: [f32; 2],
}

/// Размер вершины: 8 float = 32 байта.
pub const VERTEX_BYTES: usize = std::mem::size_of::<Vertex>();

/// Сколько сегментов у сферы тела по долготе и широте.
pub const SPHERE_SEGMENTS: u32 = 32;
pub const SPHERE_RINGS: u32 = 20;

/// Сколько сегментов у плоского кольца jump point.
pub const RING_SEGMENTS: u32 = 96;

/// Uniform сцены.
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct SceneUniform {
    pub view_proj: [[f32; 4]; 4],
    /// Мировая позиция звезды системы. Шейдеры тел считают направление
    /// света как `normalize(sun_position - центр тела)`, поэтому терминатор
    /// каждой планеты совпадает с видимым положением солнца, а не с
    /// зашитым направлением.
    pub sun_position: [f32; 4],
}

/// Матрица мира → clip с перспективой и глубиной `0..1`.
pub fn view_projection(camera: &CameraView) -> Mat4 {
    camera.view_projection()
}

/// Спроецировать мировую точку в clip-пространство (для тестов и отладки).
pub fn project(point: [f32; 3], camera: &CameraView) -> Vec4 {
    view_projection(camera) * Vec4::new(point[0], point[1], point[2], 1.0)
}

fn push_triangle(vertices: &mut Vec<Vertex>, a: [f32; 3], b: [f32; 3], c: [f32; 3]) {
    let ab = Vec3::from(b) - Vec3::from(a);
    let ac = Vec3::from(c) - Vec3::from(a);
    let normal = ab.cross(ac).normalize_or_zero().to_array();
    for position in [a, b, c] {
        vertices.push(Vertex {
            position,
            normal,
            uv: [0.0, 0.0],
        });
    }
}

/// Меш корабля из LWJGL-эталона: нос, киль, крылья и приподнятые законцовки.
///
/// Все грани плоские, поэтому нормали дублируются вместе с вершинами:
/// индексы не нужны, а силуэт читается с любого ракурса.
pub fn ship_mesh() -> Vec<Vertex> {
    let nose = [0.0, 0.0, 0.85];
    let spine = [0.0, 0.22, -0.25];
    let keel = [0.0, -0.16, -0.30];
    let left = [-0.23, 0.04, 0.15];
    let right = [0.23, 0.04, 0.15];
    let rear_left = [-0.22, 0.02, -0.65];
    let rear_right = [0.22, 0.02, -0.65];

    let mut vertices = Vec::with_capacity(30 * 3);
    push_triangle(&mut vertices, nose, right, spine);
    push_triangle(&mut vertices, nose, spine, left);
    push_triangle(&mut vertices, spine, right, rear_right);
    push_triangle(&mut vertices, spine, rear_left, left);
    push_triangle(&mut vertices, spine, rear_right, rear_left);
    push_triangle(&mut vertices, nose, keel, right);
    push_triangle(&mut vertices, nose, left, keel);
    push_triangle(&mut vertices, keel, rear_right, right);
    push_triangle(&mut vertices, keel, left, rear_left);
    push_triangle(&mut vertices, keel, rear_left, rear_right);

    for side in [-1.0f32, 1.0] {
        let front = [side * 0.20, 0.02, 0.12];
        let tip = [side * 0.85, -0.01, -0.42];
        let back = [side * 0.22, 0.02, -0.63];
        let front_bottom = [front[0], -0.06, front[2]];
        let tip_bottom = [tip[0], -0.06, tip[2]];
        let back_bottom = [back[0], -0.06, back[2]];
        if side > 0.0 {
            push_triangle(&mut vertices, front, tip, back);
            push_triangle(&mut vertices, front_bottom, back_bottom, tip_bottom);
        } else {
            push_triangle(&mut vertices, front, back, tip);
            push_triangle(&mut vertices, front_bottom, tip_bottom, back_bottom);
        }
        push_triangle(&mut vertices, front, front_bottom, tip);
        push_triangle(&mut vertices, tip, front_bottom, tip_bottom);
        push_triangle(&mut vertices, tip, tip_bottom, back);
        push_triangle(&mut vertices, back, tip_bottom, back_bottom);
        push_triangle(&mut vertices, back, back_bottom, front);
        push_triangle(&mut vertices, front, back_bottom, front_bottom);
        let fin = [side * 0.73, 0.15, -0.43];
        push_triangle(&mut vertices, front, tip, fin);
        push_triangle(&mut vertices, tip, back, fin);
    }
    vertices
}

/// Сколько вершин у меша корабля.
pub fn ship_vertex_count() -> u32 {
    ship_mesh().len() as u32
}

/// Единичная сфера с UV для планетных текстур.
///
/// `v = 0` — северный полюс, `v = 1` — южный; `u` идёт по долготе.
/// Индексы соединяют соседние кольца в квады.
pub fn sphere_mesh(segments: u32, rings: u32) -> (Vec<Vertex>, Vec<u32>) {
    let segments = segments.max(3);
    let rings = rings.max(2);
    let mut vertices = Vec::with_capacity(((rings + 1) * (segments + 1)) as usize);
    for ring in 0..=rings {
        let v = ring as f32 / rings as f32;
        let theta = v * PI;
        let sin_theta = theta.sin();
        let cos_theta = theta.cos();
        for segment in 0..=segments {
            let u = segment as f32 / segments as f32;
            let phi = u * TAU;
            let position = [phi.sin() * sin_theta, cos_theta, phi.cos() * sin_theta];
            vertices.push(Vertex {
                position,
                normal: position,
                uv: [u, v],
            });
        }
    }

    let mut indices = Vec::with_capacity((rings * segments * 6) as usize);
    let row = segments + 1;
    for ring in 0..rings {
        for segment in 0..segments {
            let a = ring * row + segment;
            let b = a + 1;
            let c = a + row;
            let d = c + 1;
            indices.extend_from_slice(&[a, c, b, b, c, d]);
        }
    }
    (vertices, indices)
}

/// Плоское кольцо jump point в плоскости XZ.
///
/// Форма — лента от 0.78 до 1.0 радиуса; нормаль направлена вверх, чтобы
/// кольцо не исчезало при взгляде сверху.
pub fn ring_mesh(segments: u32) -> Vec<Vertex> {
    annulus_mesh(segments, 0.78)
}

/// Плоский аннулус в плоскости XZ с настраиваемой шириной.
///
/// `inner_fraction` — внутренний радиус как доля внешнего. UV.x — доля
/// радиуса (0 у внутреннего края, 1 у внешнего), UV.y — угол. Кольца
/// Сатурна используют ту же геометрию, что jump points, но с более
/// широкой лентой и радиальными полосами в шейдере.
pub fn annulus_mesh(segments: u32, inner_fraction: f32) -> Vec<Vertex> {
    let segments = segments.max(8);
    let inner = inner_fraction.clamp(0.01, 0.99);
    let mut vertices = Vec::with_capacity((segments * 6) as usize);
    let mut push = |position: [f32; 3], radial: f32, angle: f32| {
        vertices.push(Vertex {
            position,
            normal: [0.0, 1.0, 0.0],
            uv: [radial, angle],
        });
    };
    for segment in 0..segments {
        let t0 = segment as f32 / segments as f32;
        let t1 = (segment + 1) as f32 / segments as f32;
        let a0 = t0 * TAU;
        let a1 = t1 * TAU;
        let inner0 = [a0.sin() * inner, 0.0, a0.cos() * inner];
        let outer0 = [a0.sin(), 0.0, a0.cos()];
        let inner1 = [a1.sin() * inner, 0.0, a1.cos() * inner];
        let outer1 = [a1.sin(), 0.0, a1.cos()];
        push(inner0, 0.0, t0);
        push(outer0, 1.0, t0);
        push(outer1, 1.0, t1);
        push(inner0, 0.0, t0);
        push(outer1, 1.0, t1);
        push(inner1, 0.0, t1);
    }
    vertices
}

/// Круг орбиты как line-list в плоскости XZ: пары вершин на единичной
/// окружности. Рисуется с `PrimitiveTopology::LineList` и инстансом,
/// задающим центр и радиус; цвет и прозрачность — из инстанса.
pub fn circle_line_mesh(segments: u32) -> Vec<Vertex> {
    let segments = segments.max(8);
    let mut vertices = Vec::with_capacity((segments * 2) as usize);
    for segment in 0..segments {
        for step in [segment, segment + 1] {
            let angle = step as f32 / segments as f32 * TAU;
            vertices.push(Vertex {
                position: [angle.sin(), 0.0, angle.cos()],
                normal: [0.0, 1.0, 0.0],
                uv: [0.0, 0.0],
            });
        }
    }
    vertices
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn camera_target_projects_to_the_centre() {
        let camera = CameraView::default();
        let target = camera.target();
        let clip = project(target.to_array(), &camera);
        assert!(clip.w > 0.0);
        let ndc = clip.truncate() / clip.w;
        assert!(ndc.x.abs() < 1e-6);
        assert!(ndc.y.abs() < 1e-6);
    }

    #[test]
    fn zoom_moves_a_ground_point_to_the_edge() {
        let camera = CameraView {
            zoom: 2.0,
            ..CameraView::default()
        };
        let point = oncraft_client_core::camera::world_from_map(0.0, 40.0);
        let clip = project(point.to_array(), &camera);
        assert!(clip.w > 0.0);
        let ndc = clip.truncate() / clip.w;
        assert!(ndc.y > 0.0, "точка впереди должна быть выше центра");
    }

    #[test]
    fn ship_mesh_has_nose_wings_and_unit_normals() {
        let vertices = ship_mesh();
        assert_eq!(90, vertices.len(), "30 треугольников без индексов");
        for vertex in &vertices {
            let length = Vec3::from(vertex.normal).length();
            assert!((length - 1.0).abs() < 1e-5, "normal {length}");
        }
        let max_x = vertices
            .iter()
            .map(|vertex| vertex.position[0].abs())
            .fold(0.0f32, f32::max);
        let max_z = vertices
            .iter()
            .map(|vertex| vertex.position[2])
            .fold(f32::MIN, f32::max);
        assert!(max_x >= 0.85, "wingtip x {max_x}");
        assert!(max_z >= 0.85, "nose z {max_z}");
    }

    #[test]
    fn circle_line_mesh_is_a_closed_unit_ring_in_xz() {
        let vertices = circle_line_mesh(64);
        assert_eq!(128, vertices.len(), "две вершины на сегмент");
        assert_eq!(0.0, vertices[0].position[1]);
        let first = Vec3::from(vertices[0].position);
        let last = Vec3::from(vertices[vertices.len() - 1].position);
        assert!(
            (first - last).length() < 1e-4,
            "кольцо должно замыкаться: {first:?} != {last:?}"
        );
        for vertex in &vertices {
            let radius = (vertex.position[0] * vertex.position[0]
                + vertex.position[2] * vertex.position[2])
                .sqrt();
            assert!((radius - 1.0).abs() < 1e-5, "радиус {radius}");
            assert_eq!(0.0, vertex.position[1], "орбита лежит в плоскости XZ");
        }
        // Слишком грубая окружность выглядела бы многоугольником.
        assert_eq!(16, circle_line_mesh(1).len());
    }

    #[test]
    fn sphere_mesh_closes_with_valid_indices_and_normals() {
        let (vertices, indices) = sphere_mesh(16, 8);
        assert_eq!((8 + 1) * (16 + 1), vertices.len());
        assert_eq!(8 * 16 * 6, indices.len());
        assert!(indices
            .iter()
            .all(|index| (*index as usize) < vertices.len()));
        for vertex in &vertices {
            let length = Vec3::from(vertex.normal).length();
            assert!((length - 1.0).abs() < 1e-5);
            assert!((0.0..=1.0).contains(&vertex.uv[0]));
            assert!((0.0..=1.0).contains(&vertex.uv[1]));
        }
    }

    #[test]
    fn ring_mesh_is_a_flat_annulus() {
        let vertices = ring_mesh(24);
        assert_eq!(24 * 6, vertices.len());
        for vertex in &vertices {
            assert_eq!(0.0, vertex.position[1]);
            assert!((0.0..=1.0).contains(&vertex.uv[0]));
        }
    }
}
