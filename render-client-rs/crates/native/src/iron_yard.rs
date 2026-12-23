//! IRON YARD 3D scene assembly: base `IYS1` asset + snapshot `ironYardScene` overrides.
//!
//! The scene pack (`scene.bin.gz`) stores flat object records in DFS pre-order
//! (a group node immediately precedes its children) with parent-local position,
//! Euler-degree rotation and scale, but no explicit parent indices. This module
//! reconstructs the parent table deterministically, caches base local matrices
//! and per-geometry `ModelScene` assets for GPU registration, and builds one
//! `ModelInstanceFrame` per frame:
//!
//! * overridden objects take their transform/visibility/color from the snapshot
//!   (`rotation` in radians, YXZ like `RenderEntity`), un-overridden objects keep
//!   their base IYS1 local transform and inherit their parent's world matrix;
//! * `marks` (240 quad slots x 4 corners) are drawn with one shared blended quad
//!   mesh, cached across frames because the host resends them only when dirty.
//!
//! Binary schema v2 does not carry `ironYardScene`; the launcher uses JSON Lines.

use std::collections::{HashMap, HashSet};
use std::path::{Path, PathBuf};

use glam::{EulerRot, Mat4, Quat, Vec3};
use oncraft_protocol::{RenderIronYardObject, RenderIronYardScene};
use oncraft_wgpu_renderer::{
    decode_iron_yard_scene, srgb_to_linear_channel, IronYardObject, ModelAlphaMode, ModelDraw,
    ModelInstanceDraw, ModelInstanceFrame, ModelMaterial, ModelMesh, ModelScene, Vertex,
};

use oncraft_client_core::CameraFrame;

/// Default scene pack path relative to the repository root.
pub const DEFAULT_IRON_YARD_SCENE_PATH: &str =
    "iron-yard-demo/src/main/resources/org/oncraft/ironyard/scene.bin.gz";
/// Optional environment override for the scene pack path.
pub const IRON_YARD_SCENE_ENV: &str = "ONCRAFT_IRON_YARD_SCENE";

/// Brake-trail quad slots in the host `marks` buffer.
pub const MARK_SLOTS: usize = 240;
/// Values per mark slot: 4 world-space corners x (x, y, z).
pub const MARK_STRIDE: usize = 12;

const MARK_MODEL_ID: &str = "iron-yard-mark-quad";
const GEOM_MODEL_PREFIX: &str = "iron-yard-geom-";
const GEOM_BLEND_SUFFIX: &str = "-blend";

fn opaque_model_id(geometry: usize) -> String {
    format!("{GEOM_MODEL_PREFIX}{geometry}")
}

fn blend_model_id(geometry: usize) -> String {
    format!("{GEOM_MODEL_PREFIX}{geometry}{GEOM_BLEND_SUFFIX}")
}

fn is_car_root(name: &str, kind: u8) -> bool {
    if kind != 0 || name.len() < 5 {
        return false;
    }
    let bytes = name.as_bytes();
    bytes[0].is_ascii_digit()
        && bytes[1].is_ascii_digit()
        && bytes[2] == b' '
        && bytes[3..].iter().all(|b| b.is_ascii_uppercase())
}

/// Direct children of a car root are part nodes (`D<i>/<key>` with no space in
/// `<key>`, either group or leaf mesh) and the `N2O<i>` bottle mesh.
fn is_direct_car_child(name: &str) -> bool {
    if let Some(rest) = name.strip_prefix('D') {
        let digits = rest.bytes().take_while(|b| b.is_ascii_digit()).count();
        if digits >= 1 {
            if let Some(suffix) = rest[digits..].strip_prefix('/') {
                if !suffix.is_empty() && !suffix.contains(' ') {
                    return true;
                }
            }
        }
    }
    if let Some(rest) = name.strip_prefix("N2O") {
        return !rest.is_empty() && rest.bytes().all(|b| b.is_ascii_digit());
    }
    false
}

/// Reconstruct parent indices for the flat DFS-pre-order `IYS1` object list.
///
/// Every parent index is strictly less than the child index (top-level = `-1`),
/// so a single forward pass computes world matrices without recursion.
pub fn infer_parents(objects: &[IronYardObject]) -> Vec<i32> {
    #[derive(Clone, Copy, PartialEq, Eq)]
    enum Section {
        None,
        Fx,
        Trash,
        Props,
        Stands,
        Ring,
    }

    let mut parents = vec![-1; objects.len()];
    let mut section = Section::None;
    let mut section_group: usize = 0;
    let mut prop_root: Option<usize> = None;
    let mut prop_code = String::new();
    let mut last_piece: Option<usize> = None;
    let mut car_root: Option<usize> = None;
    let mut part_group: Option<usize> = None;

    for (i, obj) in objects.iter().enumerate() {
        let name = obj.name.as_str();
        match name {
            "Arena FX" => {
                section = Section::Fx;
                section_group = i;
                car_root = None;
                prop_root = None;
                continue;
            }
            "Arena Trash" => {
                section = Section::Trash;
                section_group = i;
                car_root = None;
                continue;
            }
            "Arena Props" => {
                section = Section::Props;
                section_group = i;
                car_root = None;
                continue;
            }
            "Трибуны и мачты" => {
                section = Section::Stands;
                section_group = i;
                car_root = None;
                parents[i] = -1;
                continue;
            }
            "Ринг • Отбойник" => {
                section = Section::Ring;
                section_group = i;
                car_root = None;
                parents[i] = -1;
                continue;
            }
            _ => {}
        }
        if is_car_root(name, obj.kind) {
            section = Section::None;
            prop_root = None;
            part_group = None;
            car_root = Some(i);
            parents[i] = -1;
            continue;
        }

        // Standalone arena FX/camera/light nodes never belong to a car or prop.
        let standalone = obj.kind == 2
            || obj.kind == 3
            || name == "BrakeTrails"
            || name == "Подиум арены"
            || name.starts_with("Shards")
            || name.starts_with("Sparks");
        if standalone {
            parents[i] = -1;
            if name == "BrakeTrails" || name == "Подиум арены" {
                section = Section::None;
                car_root = None;
            }
            continue;
        }

        match section {
            Section::Fx => {
                if name.starts_with("FX ") {
                    parents[i] = section_group as i32;
                } else {
                    parents[i] = -1;
                    section = Section::None;
                }
            }
            Section::Trash => {
                if name.starts_with("Trash • ") {
                    parents[i] = section_group as i32;
                } else {
                    parents[i] = -1;
                    section = Section::None;
                }
            }
            Section::Props => {
                let is_prop_group = obj.kind == 0
                    && name.as_bytes().first() == Some(&b'P')
                    && name.len() > 3
                    && name.as_bytes()[1].is_ascii_digit()
                    && name.as_bytes()[2].is_ascii_digit()
                    && name.as_bytes()[3] == b' ';
                if is_prop_group {
                    prop_root = Some(i);
                    prop_code = name[..3].to_string();
                    last_piece = None;
                    parents[i] = section_group as i32;
                } else if let Some(root) = prop_root {
                    if name.starts_with(&(prop_code.clone() + "/")) {
                        parents[i] = root as i32;
                        last_piece = Some(i);
                    } else if name.starts_with(&(prop_code.clone() + " ")) {
                        // Text decals authored in a flattened mesh-local frame
                        // (`P46 board text ...`): attach to the preceding board
                        // piece; their base visibility stays as exported.
                        parents[i] = last_piece.unwrap_or(root) as i32;
                    } else {
                        parents[i] = -1;
                        prop_root = None;
                        section = Section::None;
                    }
                } else {
                    parents[i] = -1;
                    section = Section::None;
                }
            }
            Section::Stands => {
                if obj.kind == 1 && name.starts_with("Трибуны") {
                    parents[i] = section_group as i32;
                } else {
                    parents[i] = -1;
                    section = Section::None;
                }
            }
            Section::Ring => {
                if obj.kind == 1 && name.starts_with("Ринг • ") {
                    parents[i] = section_group as i32;
                } else {
                    parents[i] = -1;
                    section = Section::None;
                }
            }
            Section::None => {
                if let Some(car) = car_root {
                    if is_direct_car_child(name) {
                        parents[i] = car as i32;
                        part_group = if obj.kind == 0 { Some(i) } else { None };
                    } else if obj.kind == 1 {
                        parents[i] = part_group.unwrap_or(i.saturating_sub(1)) as i32;
                    } else {
                        parents[i] = car as i32;
                    }
                } else {
                    parents[i] = -1;
                }
            }
        }
    }

    parents
}

fn parse_hex_srgb(text: &str) -> Option<[f32; 3]> {
    let hex = text.trim().strip_prefix('#')?;
    if hex.len() != 6 || !hex.bytes().all(|b| b.is_ascii_hexdigit()) {
        return None;
    }
    let r = u8::from_str_radix(&hex[0..2], 16).ok()? as f32 / 255.0;
    let g = u8::from_str_radix(&hex[2..4], 16).ok()? as f32 / 255.0;
    let b = u8::from_str_radix(&hex[4..6], 16).ok()? as f32 / 255.0;
    Some([r, g, b])
}

fn srgb_to_linear_rgb(srgb: [f32; 3]) -> [f32; 3] {
    [
        srgb_to_linear_channel(srgb[0]),
        srgb_to_linear_channel(srgb[1]),
        srgb_to_linear_channel(srgb[2]),
    ]
}

fn hex_srgb_or(srgb: &str, fallback: [f32; 3]) -> [f32; 3] {
    parse_hex_srgb(srgb).unwrap_or(fallback)
}

/// Deterministic base sRGB color from an object/material name, mirroring
/// `IronYardPalette` material keywords plus arena surface colors.
fn base_color_srgb(name: &str) -> [f32; 3] {
    if name.starts_with("FX Fire") {
        return hex_srgb_or("#ff7a1f", [1.0, 0.5, 0.1]);
    }
    if name.starts_with("FX Smoke") {
        return hex_srgb_or("#6b6b6b", [0.4, 0.4, 0.4]);
    }
    if name.starts_with("FX Scorch") {
        return hex_srgb_or("#1b1a18", [0.1, 0.1, 0.1]);
    }
    if name.starts_with("FX Oil") {
        return hex_srgb_or("#17191c", [0.1, 0.1, 0.1]);
    }
    let n = name.to_ascii_lowercase();
    let hex = if n.contains("rubber") || n.contains("tire") {
        "#15171a"
    } else if n.contains("grille") || n.contains("intake") || n.contains("mask") {
        "#1c1f22"
    } else if n.contains("graphite") {
        "#2b2f33"
    } else if n.contains("alloy") || n.contains("scrap") {
        "#9aa3ab"
    } else if n.contains("bronze") || n.contains("cans") {
        "#8a6a3f"
    } else if n.contains("ivory") || n.contains("paper") {
        "#f3ead6"
    } else if n.contains("signal") || n.contains("lamp") || n.contains("led") {
        "#ffc128"
    } else if n.contains("amber") || n.contains("turn") {
        "#ffb347"
    } else if n.contains("ice") || n.contains("glass") {
        "#bfe9ff"
    } else if n.contains("bricks") || n.contains("rubble") {
        "#c43421"
    } else if n.contains("tail") || n.contains("brake") {
        "#e0203a"
    } else if n.contains("кромка") {
        "#c43421"
    } else if n.contains("блок") || n.contains("бетон") {
        "#8b8a80"
    } else if n.contains("подиум") {
        "#3c3f3c"
    } else if n.contains("запаска") {
        "#15171a"
    } else {
        "#626f46"
    };
    hex_srgb_or(hex, [0.4, 0.44, 0.27])
}

/// True when a non-overridden part keeps its material/trim color rather than
/// inheriting the owning car's paint color.
fn is_trim_material(name: &str) -> bool {
    let n = name.to_ascii_lowercase();
    [
        "rubber", "tire", "intake", "grille", "alloy", "graphite", "bronze", "ivory", "signal",
        "amber", "ice", "lens", "bezel", "tape", "diode", "pipe", "tip", "glass", "wind", "rear",
        "red", "lamp", "led", "badge", "trim", "mask", "frame",
    ]
    .iter()
    .any(|key| n.contains(key))
}

fn override_local_matrix(o: &RenderIronYardObject) -> Option<Mat4> {
    let pos = [o.position.x, o.position.y, o.position.z];
    let rot = [o.rotation.x, o.rotation.y, o.rotation.z];
    let scale = [o.scale.x, o.scale.y, o.scale.z];
    if !pos.iter().all(|v| v.is_finite())
        || !rot.iter().all(|v| v.is_finite())
        || !scale.iter().all(|v| v.is_finite())
    {
        return None;
    }
    Some(Mat4::from_scale_rotation_translation(
        Vec3::new(scale[0] as f32, scale[1] as f32, scale[2] as f32),
        Quat::from_euler(EulerRot::YXZ, rot[1] as f32, rot[0] as f32, rot[2] as f32),
        Vec3::new(pos[0] as f32, pos[1] as f32, pos[2] as f32),
    ))
}

fn base_local_matrix(p: [f32; 3], r_deg: [f32; 3], s: [f32; 3]) -> Mat4 {
    let x = r_deg[0].to_radians();
    let y = r_deg[1].to_radians();
    let z = r_deg[2].to_radians();
    // IYS1 uses `R_x * R_y * R_z` (see IronYardMath.eul); explicit quaternion
    // products avoid Euler-order convention ambiguity.
    let rotation = Quat::from_rotation_x(x) * Quat::from_rotation_y(y) * Quat::from_rotation_z(z);
    Mat4::from_scale_rotation_translation(Vec3::from(s), rotation, Vec3::from(p))
}

/// Decoded scene pack plus derived parent/local tables and GPU model assets.
pub struct IronYardSceneGraph {
    pub asset: oncraft_wgpu_renderer::IronYardSceneAsset,
    pub parents: Vec<i32>,
    base_local: Vec<Mat4>,
    /// Mesh object indices drawn from the hierarchy (excludes BrakeTrails placeholder
    /// and unrecoverably flattened billboard text decals).
    mesh_indices: Vec<usize>,
    car_roots: HashSet<usize>,
    blend_geometries: HashSet<usize>,
}

impl IronYardSceneGraph {
    pub fn new(asset: oncraft_wgpu_renderer::IronYardSceneAsset) -> Self {
        let parents = infer_parents(&asset.objects);
        let base_local = asset
            .objects
            .iter()
            .map(|o| base_local_matrix(o.position, o.rotation, o.scale))
            .collect::<Vec<_>>();
        let mut car_roots = HashSet::new();
        let mut blend_geometries = HashSet::new();
        for (i, o) in asset.objects.iter().enumerate() {
            if is_car_root(&o.name, o.kind) {
                car_roots.insert(i);
            }
            if o.kind == 1 && o.name.starts_with("FX ") && o.geometry_index >= 0 {
                blend_geometries.insert(o.geometry_index as usize);
            }
        }
        let mesh_indices = asset
            .objects
            .iter()
            .enumerate()
            .filter(|(_, o)| {
                o.kind == 1
                    && o.geometry_index >= 0
                    && o.name != "BrakeTrails"
                    && !o.name.starts_with("P46 board text")
            })
            .map(|(i, _)| i)
            .collect();

        Self {
            asset,
            parents,
            base_local,
            mesh_indices,
            car_roots,
            blend_geometries,
        }
    }

    pub fn geometry_count(&self) -> usize {
        self.asset.geometries.len()
    }

    /// Model assets to register once on `WgpuRenderer` via `register_model_asset`.
    pub fn model_assets(&self) -> Vec<(String, ModelScene)> {
        let mut out =
            Vec::with_capacity(self.asset.geometries.len() + self.blend_geometries.len() + 1);
        for (gi, geom) in self.asset.geometries.iter().enumerate() {
            let scene = single_mesh_model_scene(&geom_to_model_mesh(geom), false);
            out.push((opaque_model_id(gi), scene));
            if self.blend_geometries.contains(&gi) {
                out.push((
                    blend_model_id(gi),
                    single_mesh_model_scene(&geom_to_model_mesh(geom), true),
                ));
            }
        }
        out.push((MARK_MODEL_ID.to_string(), mark_quad_model_scene()));
        out
    }
}

fn geom_to_model_mesh(geom: &oncraft_wgpu_renderer::IronYardGeometry) -> ModelMesh {
    let vertices = geom
        .positions
        .as_chunks::<3>()
        .0
        .iter()
        .zip(geom.normals.as_chunks::<3>().0.iter())
        .map(|(p, n)| Vertex {
            position: [p[0], p[1], p[2]],
            normal: [n[0], n[1], n[2]],
            uv: [0.0, 0.0],
        })
        .collect();
    ModelMesh {
        vertices,
        indices: geom.indices.clone(),
    }
}

fn single_mesh_model_scene(mesh: &ModelMesh, blend: bool) -> ModelScene {
    ModelScene {
        meshes: vec![mesh.clone()],
        materials: vec![ModelMaterial {
            base_color: [1.0, 1.0, 1.0, 1.0],
            metallic: 0.05,
            roughness: 0.58,
            alpha_mode: if blend {
                ModelAlphaMode::Blend
            } else {
                ModelAlphaMode::Opaque
            },
            double_sided: true,
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::IDENTITY,
        }],
    }
}

fn mark_quad_model_scene() -> ModelScene {
    // Unit square in local XY; instance matrix maps (0,0), (1,0), (1,1), (0,1)
    // to the four corners of a brake-trail parallelogram.
    let vertices = vec![
        Vertex {
            position: [0.0, 0.0, 0.0],
            normal: [0.0, 1.0, 0.0],
            uv: [0.0, 0.0],
        },
        Vertex {
            position: [1.0, 0.0, 0.0],
            normal: [0.0, 1.0, 0.0],
            uv: [1.0, 0.0],
        },
        Vertex {
            position: [1.0, 1.0, 0.0],
            normal: [0.0, 1.0, 0.0],
            uv: [1.0, 1.0],
        },
        Vertex {
            position: [0.0, 1.0, 0.0],
            normal: [0.0, 1.0, 0.0],
            uv: [0.0, 1.0],
        },
    ];
    let mesh = ModelMesh {
        vertices,
        indices: vec![0, 1, 2, 0, 2, 3],
    };
    ModelScene {
        meshes: vec![mesh],
        materials: vec![ModelMaterial {
            base_color: [1.0, 1.0, 1.0, 0.65],
            roughness: 1.0,
            alpha_mode: ModelAlphaMode::Blend,
            double_sided: true,
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::IDENTITY,
        }],
    }
}

/// Per-window IRON YARD render state: scene graph + persistent marks buffer.
pub struct IronYardRuntime {
    pub graph: IronYardSceneGraph,
    marks: Vec<f64>,
}

impl IronYardRuntime {
    pub fn from_file(path: &Path) -> Result<Self, String> {
        let bytes = std::fs::read(path)
            .map_err(|error| format!("cannot read IRON YARD scene {}: {error}", path.display()))?;
        let asset = decode_iron_yard_scene(&bytes).map_err(|error| {
            format!("cannot decode IRON YARD scene {}: {error}", path.display())
        })?;
        Ok(Self {
            graph: IronYardSceneGraph::new(asset),
            marks: vec![0.0; MARK_SLOTS * MARK_STRIDE],
        })
    }

    pub fn load_default() -> Result<Self, String> {
        if let Ok(custom) = std::env::var(IRON_YARD_SCENE_ENV) {
            if !custom.trim().is_empty() {
                return Self::from_file(Path::new(custom.trim()));
            }
        }
        let relative = PathBuf::from(DEFAULT_IRON_YARD_SCENE_PATH);
        if relative.exists() {
            return Self::from_file(&relative);
        }
        let fallback = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../../")
            .join(DEFAULT_IRON_YARD_SCENE_PATH);
        Self::from_file(&fallback)
    }

    pub fn model_assets(&self) -> Vec<(String, ModelScene)> {
        self.graph.model_assets()
    }

    /// Build render-space model instances for one frame. Safe with `scene = None`
    /// (static yard and parked props still render).
    pub fn build_instances(
        &mut self,
        scene: Option<&RenderIronYardScene>,
        frame: &CameraFrame,
    ) -> ModelInstanceFrame {
        let n = self.graph.asset.objects.len();
        if let Some(scene) = scene {
            if scene.marks_changed || scene.marks.len() == MARK_SLOTS * MARK_STRIDE {
                self.marks.fill(0.0);
                let count = scene.marks.len().min(self.marks.len());
                self.marks[..count].copy_from_slice(&scene.marks[..count]);
            }
        }

        let mut overrides: HashMap<usize, &RenderIronYardObject> = HashMap::new();
        if let Some(scene) = scene {
            for o in &scene.objects {
                if o.index >= 0 && (o.index as usize) < n {
                    overrides.insert(o.index as usize, o);
                }
            }
        }

        // Host only emits active car roots in `objects`; car subtrees without an
        // override belong to inactive cars and must not clutter the garage floor.
        let active_cars: HashSet<usize> = self
            .graph
            .car_roots
            .iter()
            .copied()
            .filter(|root| overrides.contains_key(root))
            .collect();
        let mut world = vec![Mat4::IDENTITY; n];
        let mut visible = vec![true; n];
        let mut paint: Vec<Option<[f32; 3]>> = vec![None; n];
        let mut car_of: Vec<Option<usize>> = vec![None; n];

        for i in 0..n {
            let base = &self.graph.asset.objects[i];
            let parent = self.graph.parents[i];
            let (local, own_vis) = match overrides.get(&i) {
                Some(o) => match override_local_matrix(o) {
                    Some(m) => (m, o.visible),
                    None => (self.graph.base_local[i], base.visible),
                },
                None => (self.graph.base_local[i], base.visible),
            };
            world[i] = if parent >= 0 {
                world[parent as usize] * local
            } else {
                local
            };
            visible[i] = own_vis && (parent < 0 || visible[parent as usize]);

            car_of[i] = if self.graph.car_roots.contains(&i) {
                Some(i)
            } else if parent >= 0 {
                car_of[parent as usize]
            } else {
                None
            };
            paint[i] = if self.graph.car_roots.contains(&i) {
                overrides
                    .get(&i)
                    .and_then(|o| parse_hex_srgb(&o.color))
                    .or(Some(base_color_srgb("car")))
            } else if parent >= 0 {
                paint[parent as usize]
            } else {
                None
            };
        }

        let origin = frame.render_origin;
        let mut instances = Vec::with_capacity(2048);
        for &i in &self.graph.mesh_indices {
            if !visible[i] {
                continue;
            }
            if car_of[i].is_some_and(|cr| !active_cars.contains(&cr)) {
                continue;
            }
            let base = &self.graph.asset.objects[i];
            let gi = base.geometry_index as usize;
            if gi >= self.graph.asset.geometries.len() {
                continue;
            }
            let ov = overrides.get(&i).copied();
            let custom_color = ov.and_then(|o| parse_hex_srgb(&o.color));
            let srgb = if let Some(color) = custom_color {
                color
            } else if let Some(p) = paint[i] {
                if !is_trim_material(&base.name) {
                    p
                } else {
                    base_color_srgb(&base.name)
                }
            } else {
                base_color_srgb(&base.name)
            };
            let tint_linear = srgb_to_linear_rgb(srgb);

            let emissive_add = ov.map_or(0.0, |o| o.emissive.clamp(0.0, 1.0)) as f32;
            let emissive = [
                tint_linear[0] * emissive_add * 1.6,
                tint_linear[1] * emissive_add * 1.6,
                tint_linear[2] * emissive_add * 1.6,
            ];

            let blend = ov.is_some_and(|o| o.blend) && self.graph.blend_geometries.contains(&gi);
            let model_id = if blend {
                blend_model_id(gi)
            } else {
                opaque_model_id(gi)
            };

            let mut world_model = world[i];
            world_model.w_axis.x = ((world_model.w_axis.x as f64) - origin.x) as f32;
            world_model.w_axis.y = ((world_model.w_axis.y as f64) - origin.y) as f32;
            world_model.w_axis.z = ((world_model.w_axis.z as f64) - origin.z) as f32;

            instances.push(ModelInstanceDraw {
                id: format!("iy-{i}"),
                model_id,
                model: frame.render_model(world_model),
                tint: [tint_linear[0], tint_linear[1], tint_linear[2], 1.0],
                emissive,
            });
        }

        // Brake-trail parallelogram quads from the cached marks buffer.
        let mark_tint = srgb_to_linear_rgb(hex_srgb_or("#17191c", [0.09, 0.1, 0.11]));
        for slot in self.marks.as_chunks::<MARK_STRIDE>().0 {
            if slot.iter().all(|v| *v == 0.0) {
                continue;
            }
            let finite = slot.iter().all(|v| v.is_finite());
            if !finite {
                continue;
            }
            let ax = slot[0] as f32 - origin.x as f32;
            let ay = slot[1] as f32 - origin.y as f32;
            let az = slot[2] as f32 - origin.z as f32;
            let bx = slot[3] as f32 - origin.x as f32;
            let by = slot[4] as f32 - origin.y as f32;
            let bz = slot[5] as f32 - origin.z as f32;
            let dx = slot[9] as f32 - origin.x as f32;
            let dy = slot[10] as f32 - origin.y as f32;
            let dz = slot[11] as f32 - origin.z as f32;
            let a = Vec3::new(ax, ay, az);
            let e1 = Vec3::new(bx - ax, by - ay, bz - az);
            let e2 = Vec3::new(dx - ax, dy - ay, dz - az);
            if e1.length_squared() < 1e-6 || e2.length_squared() < 1e-6 {
                continue;
            }
            let world_model = Mat4::from_cols(
                e1.extend(0.0),
                e2.extend(0.0),
                Vec3::Y.extend(0.0),
                a.extend(1.0),
            );
            instances.push(ModelInstanceDraw {
                id: "iy-mark".to_string(),
                model_id: MARK_MODEL_ID.to_string(),
                model: frame.render_model(world_model),
                tint: [mark_tint[0], mark_tint[1], mark_tint[2], 1.0],
                emissive: [0.0; 3],
            });
        }

        ModelInstanceFrame::with_instances(instances)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use oncraft_client_core::RenderOrigin;

    fn test_frame() -> CameraFrame {
        let eye = Vec3::new(0.0, 270.0, -490.0);
        let origin = RenderOrigin {
            x: 0.0,
            y: 0.0,
            z: 0.0,
        };
        CameraFrame::from_look_at(
            eye,
            Vec3::new(0.0, 30.0, 0.0),
            0.8,
            0.1,
            8000.0,
            1280.0,
            720.0,
        )
        .expect("camera frame")
        .with_render_origin(origin)
    }

    #[test]
    fn hex_colors_and_parent_helpers_are_deterministic() {
        assert_eq!(parse_hex_srgb("#ff8000"), Some([1.0, 128.0 / 255.0, 0.0]));
        assert_eq!(parse_hex_srgb("bad"), None);
        assert_eq!(parse_hex_srgb("#12345"), None);
        assert!(is_car_root("09 RALLY", 0));
        assert!(!is_car_root("09 RALLY", 1));
        assert!(!is_car_root("Arena Props", 0));
        assert!(is_direct_car_child("D8/hood"));
        assert!(is_direct_car_child("D4/wheelBL"));
        assert!(!is_direct_car_child("D4/wheelBL Rubber"));
        assert!(is_direct_car_child("N2O8"));
        assert!(!is_direct_car_child("Подиум арены"));
    }

    #[test]
    fn base_iys1_rotation_matches_iron_yard_math_eul() {
        // IronYardMath.eul(30, 45, 60) reference matrix (row-major 3x3).
        let m = base_local_matrix([1.0, 2.0, 3.0], [30.0, 45.0, 60.0], [1.0, 1.0, 1.0]);
        let x = 30.0_f32.to_radians();
        let y = 45.0_f32.to_radians();
        let z = 60.0_f32.to_radians();
        let (a, b) = (x.cos(), x.sin());
        let (c, d) = (y.cos(), y.sin());
        let (e, f) = (z.cos(), z.sin());
        let expected = [
            [c * e, -c * f, d],
            [a * f + b * e * d, a * e - b * f * d, -b * c],
            [b * f - a * e * d, b * e + a * f * d, a * c],
        ];
        for (r, exp_row) in expected.iter().enumerate() {
            for (col, exp_val) in exp_row.iter().enumerate() {
                assert!(
                    (m.col(col)[r] - exp_val).abs() < 1e-5,
                    "row {r} col {col}: {} != {}",
                    m.col(col)[r],
                    exp_val
                );
            }
        }
        assert_eq!([m.w_axis.x, m.w_axis.y, m.w_axis.z], [1.0, 2.0, 3.0]);
    }

    #[test]
    fn real_scene_pack_hierarchy_lands_parts_near_owners() {
        let path = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../../")
            .join(DEFAULT_IRON_YARD_SCENE_PATH);
        if !path.exists() {
            return;
        }
        let mut runtime = IronYardRuntime::from_file(&path).expect("decode scene");
        assert_eq!(runtime.graph.asset.objects.len(), 1470);
        assert_eq!(runtime.graph.geometry_count(), 322);
        for (i, &p) in runtime.graph.parents.iter().enumerate() {
            assert!(p < i as i32, "parent must precede child at {i}, got {p}");
        }

        // Static base frame (no overrides): arena ground and ring barrier present.
        let frame = test_frame();
        let base_frame = runtime.build_instances(None, &frame);
        assert!(!base_frame.is_empty());

        // Brake marks round-trip and cache across frames when unchanged.
        let mut marks = vec![0.0; MARK_SLOTS * MARK_STRIDE];
        marks[0] = 10.0;
        marks[1] = 0.5;
        marks[2] = 20.0;
        marks[3] = 20.0;
        marks[4] = 0.5;
        marks[5] = 20.0;
        marks[9] = 10.0;
        marks[10] = 0.5;
        marks[11] = 24.0;
        let scene = RenderIronYardScene {
            objects: Vec::new(),
            meshes: Vec::new(),
            marks: marks.clone(),
            marks_changed: true,
        };
        let with_marks = runtime.build_instances(Some(&scene), &frame);
        assert_eq!(with_marks.instances.len(), base_frame.instances.len() + 1);
        let unchanged = RenderIronYardScene {
            objects: Vec::new(),
            meshes: Vec::new(),
            marks: Vec::new(),
            marks_changed: false,
        };
        let cached = runtime.build_instances(Some(&unchanged), &frame);
        assert_eq!(cached.instances.len(), with_marks.instances.len());

        // Activating one car root draws that car on the static yard; hiding a
        // wheel group inside an active car hides its child meshes too.
        let target = runtime
            .graph
            .asset
            .objects
            .iter()
            .position(|o| o.name == "D0/wheelFL")
            .expect("wheel group index");
        assert_eq!(runtime.graph.asset.objects[target].kind, 0);
        let child = (0..runtime.graph.parents.len())
            .find(|&i| {
                runtime.graph.parents[i] == target as i32
                    && runtime.graph.asset.objects[i].kind == 1
            })
            .expect("wheel child mesh");
        let parent_car = {
            let mut p = target as i32;
            while runtime.graph.parents[p as usize] >= 0 {
                p = runtime.graph.parents[p as usize];
            }
            p
        };
        let active_scene = RenderIronYardScene {
            objects: vec![RenderIronYardObject {
                index: parent_car,
                position: oncraft_protocol::RenderVector3 {
                    x: 0.0,
                    y: 0.0,
                    z: 0.0,
                },
                rotation: oncraft_protocol::RenderVector3 {
                    x: 0.0,
                    y: 0.0,
                    z: 0.0,
                },
                scale: oncraft_protocol::RenderVector3 {
                    x: 1.0,
                    y: 1.0,
                    z: 1.0,
                },
                visible: true,
                color: "#c43421".to_string(),
                emissive: 0.0,
                alpha: 1.0,
                blend: false,
            }],
            meshes: Vec::new(),
            marks: Vec::new(),
            marks_changed: false,
        };
        let before = runtime
            .build_instances(Some(&active_scene), &frame)
            .instances
            .len();
        assert!(
            before > base_frame.instances.len(),
            "active car adds meshes to static yard"
        );
        let mut hidden_scene = active_scene.clone();
        hidden_scene.objects.push(RenderIronYardObject {
            index: target as i32,
            position: oncraft_protocol::RenderVector3 {
                x: 0.0,
                y: 0.0,
                z: 0.0,
            },
            rotation: oncraft_protocol::RenderVector3 {
                x: 0.0,
                y: 0.0,
                z: 0.0,
            },
            scale: oncraft_protocol::RenderVector3 {
                x: 1.0,
                y: 1.0,
                z: 1.0,
            },
            visible: false,
            color: String::new(),
            emissive: 0.0,
            alpha: 1.0,
            blend: false,
        });
        let after_hide = runtime
            .build_instances(Some(&hidden_scene), &frame)
            .instances
            .len();
        assert!(
            after_hide < before,
            "hiding wheel group removes its child meshes"
        );

        assert!(target < child);
        assert!(runtime.graph.base_local[child].is_finite());
        assert!(runtime.model_assets().len() >= 323);
    }
}
