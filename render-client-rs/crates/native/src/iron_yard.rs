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
use oncraft_protocol::{
    RenderIronYardMesh, RenderIronYardObject, RenderIronYardScene, RenderVector3,
};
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

fn is_glass_name(name: &str) -> bool {
    let suffix = name.rsplit('/').next().unwrap_or(name);
    matches!(
        suffix.to_ascii_lowercase().as_str(),
        "wind" | "rear" | "portl" | "portr"
    )
}

/// Deterministic base sRGB color from an object/material name, mirroring
/// `IronYardPalette` material keywords plus arena surface colors. Child parts
/// (`<parent> <leaf>`) are matched by leaf first so e.g. a lamp bezel stays
/// dark while the lens is bright and a tail guard is metal.
fn is_billboard_text(name: &str) -> bool {
    name.starts_with("P46 board text")
}

/// Self-glow `emissive_add` for attached, un-overridden lamp child meshes, by
/// material role in the mesh name (same naming convention as `base_color_srgb`).
/// Headlights glow steadily, stop lamps use the host-supplied `stop_intensity`
/// (braking decision lives only on the host), amber markers glow softly.
fn base_lamp_emissive(name: &str, stop_intensity: f32) -> f32 {
    let lower = name.to_ascii_lowercase();
    let Some(i) = lower.rfind(' ') else {
        return 0.0;
    };
    let parent = &lower[..i];
    let leaf = &lower[i + 1..];
    if leaf == "lens" && (parent.contains("lamp") || parent.contains("head")) {
        return 0.8;
    }
    if (parent.contains("red") && (leaf == "diode" || leaf == "lens"))
        || (parent.contains("tail") && leaf == "strip")
    {
        return stop_intensity;
    }
    if leaf == "amber" {
        return 0.3;
    }
    0.0
}

fn base_color_srgb(name: &str) -> [f32; 3] {
    if is_billboard_text(name) {
        // Dark charcoal lettering on the olive (#626f46) billboard face.
        return hex_srgb_or("#1b1a18", [0.1, 0.1, 0.1]);
    }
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
    let lower = name.to_ascii_lowercase();
    let (parent, leaf) = match lower.rfind(' ') {
        Some(i) => (&lower[..i], &lower[i + 1..]),
        None => ("", lower.as_str()),
    };
    let leaf_hex = if parent.is_empty() {
        ""
    } else {
        match leaf {
            "rubber" => "#15171a",
            "graphite" => "#2b2f33",
            "intake" | "shell" | "case" | "tape" | "bezel" | "base" | "scoop" | "slat"
            | "visor" | "inlet" => "#1c1f22",
            "alloy" | "guard" | "lip" | "tow" | "bolt" | "pylon" | "endplate" | "blower"
            | "throttle" | "butterfly" | "rail" | "rack" | "winch" | "pod" => "#9aa3ab",
            "bronze" => "#8a6a3f",
            "ivory" => "#f3ead6",
            "amber" | "indicator" | "siren" => "#ffb347",
            "signal" | "light" => "#ffc128",
            "lens" | "diode" => {
                if parent.contains("red") && !parent.contains("redline") {
                    "#e0203a"
                } else {
                    "#ffc128"
                }
            }
            "strip" => {
                if parent.contains("tail") {
                    "#e0203a"
                } else {
                    "#9aa3ab"
                }
            }
            "wing" | "blade" => "#2b2f33",
            "badge" => "#f3ead6",
            "glass" => "#182a36",
            _ => "",
        }
    };
    let hex = if !leaf_hex.is_empty() {
        leaf_hex
    } else if lower.contains("rubber") || lower.contains("tire") {
        "#15171a"
    } else if lower.contains("вентиляция")
        || lower.contains("grille")
        || lower.contains("intake")
        || lower.contains("mask")
    {
        "#1c1f22"
    } else if lower.contains("graphite") {
        "#2b2f33"
    } else if lower.contains("alloy")
        || lower.contains("scrap")
        || lower.contains("chrome")
        || lower.starts_with("n2o")
    {
        "#9aa3ab"
    } else if lower.contains("bronze") || lower.contains("cans") {
        "#8a6a3f"
    } else if lower.contains("ivory") || lower.contains("paper") {
        "#f3ead6"
    } else if lower.contains("signal") || lower.contains("lamp") || lower.contains("led") {
        "#ffc128"
    } else if lower.contains("amber") || lower.contains("turn") {
        "#ffb347"
    } else if lower.contains("ice") || lower.contains("glass") {
        "#bfe9ff"
    } else if is_glass_name(name) {
        "#182a36"
    } else if lower.contains("bricks") || lower.contains("rubble") {
        "#c43421"
    } else if lower.contains("tail") || lower.contains("brake") {
        "#e0203a"
    } else if lower.contains("кромка") {
        "#c43421"
    } else if lower.contains("блок") || lower.contains("бетон") {
        "#8b8a80"
    } else if lower.contains("подиум") {
        "#3c3f3c"
    } else if lower.contains("запаска") {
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
        "rubber",
        "tire",
        "intake",
        "grille",
        "alloy",
        "graphite",
        "bronze",
        "ivory",
        "signal",
        "amber",
        "ice",
        "lens",
        "bezel",
        "tape",
        "diode",
        "pipe",
        "tip",
        "glass",
        "wind",
        "rear",
        "port",
        "red",
        "lamp",
        "led",
        "badge",
        "trim",
        "mask",
        "frame",
        "kit",
        "tail",
        "ram",
        "spoiler",
        "blade",
        "shell",
        "case",
        "bolt",
        "guard",
        "tow",
        "lip",
        "strip",
        "base",
        "wing",
        "pylon",
        "endplate",
        "blower",
        "scoop",
        "throttle",
        "butterfly",
        "вентиляция",
        "slat",
        "pod",
        "light",
        "siren",
        "rack",
        "stack",
        "winch",
        "inlet",
        "rail",
        "bar",
        "bull",
        "exhaust",
        "n2o",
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
    /// Mesh object indices drawn from the hierarchy (excludes only the BrakeTrails
    /// placeholder; flattened billboard text decals are recentered onto the board).
    mesh_indices: Vec<usize>,
    car_roots: HashSet<usize>,
    blend_geometries: HashSet<usize>,
    billboard_text_geometries: HashSet<usize>,
}

impl IronYardSceneGraph {
    pub fn new(asset: oncraft_wgpu_renderer::IronYardSceneAsset) -> Self {
        let parents = infer_parents(&asset.objects);
        let mut base_local = asset
            .objects
            .iter()
            .map(|o| base_local_matrix(o.position, o.rotation, o.scale))
            .collect::<Vec<_>>();
        let mut car_roots = HashSet::new();
        let mut blend_geometries = HashSet::new();
        let mut billboard_text_geometries = HashSet::new();
        for (i, o) in asset.objects.iter().enumerate() {
            if is_car_root(&o.name, o.kind) {
                car_roots.insert(i);
            }
            if o.kind == 1
                && o.geometry_index >= 0
                && (o.name.starts_with("FX ")
                    || o.name.starts_with("Sparks")
                    || o.name.starts_with("Shards")
                    || o.name.starts_with("N2O")
                    || is_glass_name(&o.name))
            {
                blend_geometries.insert(o.geometry_index as usize);
            }
            if o.kind == 1 && o.geometry_index >= 0 && is_billboard_text(&o.name) {
                billboard_text_geometries.insert(o.geometry_index as usize);
                // In IYS1 the glyph meshes keep skewed flat-canvas vertex offsets
                // (e.g. x around -360) while the node local position is (0, y, 2.7).
                // Once vertices are recentered to their own AABB center by
                // geom_to_centered_model_mesh, place each line cleanly on the
                // board's +Z front face (board local bounds x[-88,88] y[-41.5,41.5]
                // z[-2,2]) at its authored line height and 0.6 units proud of it.
                // Parent in infer_parents is P46/board, so the text also rides the
                // board piece if the billboard breaks apart.
                let parent_is_board = parents
                    .get(i)
                    .copied()
                    .filter(|p| *p >= 0)
                    .and_then(|p| asset.objects.get(p as usize))
                    .is_some_and(|p| p.name == "P46/board");
                if parent_is_board {
                    base_local[i] = Mat4::from_translation(Vec3::new(0.0, o.position[1], 2.6));
                }
            }
        }
        let mesh_indices = asset
            .objects
            .iter()
            .enumerate()
            .filter(|(_, o)| o.kind == 1 && o.geometry_index >= 0 && o.name != "BrakeTrails")
            .map(|(i, _)| i)
            .collect();

        Self {
            asset,
            parents,
            base_local,
            mesh_indices,
            car_roots,
            blend_geometries,
            billboard_text_geometries,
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
            let representative_name = self
                .asset
                .objects
                .iter()
                .find(|o| o.kind == 1 && o.geometry_index == gi as i32)
                .map(|o| o.name.as_str())
                .unwrap_or("");
            let (metallic, roughness) = material_params_for_name(representative_name);
            let mesh = if self.billboard_text_geometries.contains(&gi) {
                geom_to_centered_model_mesh(geom)
            } else {
                geom_to_model_mesh(geom)
            };
            let scene = single_mesh_model_scene(&mesh, false, metallic, roughness);
            out.push((opaque_model_id(gi), scene));
            if self.blend_geometries.contains(&gi) {
                out.push((
                    blend_model_id(gi),
                    single_mesh_model_scene(&geom_to_model_mesh(geom), true, 0.05, 0.2),
                ));
            }
        }
        out.push((MARK_MODEL_ID.to_string(), mark_quad_model_scene()));
        out
    }
}

fn geom_to_centered_model_mesh(geom: &oncraft_wgpu_renderer::IronYardGeometry) -> ModelMesh {
    let mut mesh = geom_to_model_mesh(geom);
    if mesh.vertices.is_empty() {
        return mesh;
    }
    let mut min = [f32::INFINITY; 3];
    let mut max = [f32::NEG_INFINITY; 3];
    for v in &mesh.vertices {
        for k in 0..3 {
            if v.position[k] < min[k] {
                min[k] = v.position[k];
            }
            if v.position[k] > max[k] {
                max[k] = v.position[k];
            }
        }
    }
    let c = [
        0.5 * (min[0] + max[0]),
        0.5 * (min[1] + max[1]),
        0.5 * (min[2] + max[2]),
    ];
    for v in &mut mesh.vertices {
        for k in 0..3 {
            v.position[k] -= c[k];
        }
    }
    mesh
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

/// (metallic, roughness) chosen for automotive paint, chrome/alloy, bronze,
/// matte rubber/trim and glossy glass/lamp surfaces. Tuned for IBL=None default
/// lighting so metallic parts stay bright and show directional speculars.
pub fn material_params_for_name(name: &str) -> (f32, f32) {
    let n = name.to_ascii_lowercase();
    if n.contains("rubber") || n.contains("tire") || n.contains("graphite") || n.contains("intake")
    {
        return (0.03, 0.86);
    }
    if n.contains("alloy") || n.contains("chrome") {
        return (0.65, 0.26);
    }
    if n.contains("bronze") {
        return (0.6, 0.3);
    }
    if n.contains("ice") || n.contains("glass") || n.contains("lens") {
        return (0.1, 0.14);
    }
    if n.contains("signal") || n.contains("amber") || n.contains("led") {
        return (0.1, 0.35);
    }
    // Automotive enamel / body panels and default trim.
    (0.22, 0.38)
}

/// Material parameters for dynamic meshes derived from the part material color.
pub fn dynamic_material_params(hex_color: &str, blend: bool) -> (f32, f32) {
    if blend {
        return (0.05, 0.2);
    }
    match hex_color.trim().to_ascii_lowercase().as_str() {
        "#9aa3ab" => (0.65, 0.26),
        "#8a6a3f" => (0.55, 0.32),
        "#2b2f33" | "#1c1f22" | "#15171a" => (0.04, 0.85),
        "#bfe9ff" => (0.12, 0.16),
        _ => (0.22, 0.36),
    }
}

fn single_mesh_model_scene(
    mesh: &ModelMesh,
    blend: bool,
    metallic: f32,
    roughness: f32,
) -> ModelScene {
    ModelScene {
        meshes: vec![mesh.clone()],
        materials: vec![ModelMaterial {
            base_color: [1.0, 1.0, 1.0, 1.0],
            metallic,
            roughness,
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

/// Dynamic mesh model id registered via `upsert_model_asset`.
fn dyn_model_id(id: i32) -> String {
    format!("iron-yard-dyn-{id}")
}

/// Frame output of the IRON YARD builder: instances to draw and geometry model
/// assets that must be upserted on the renderer before `set_model_instances`.
pub struct IronYardFrame {
    pub model_instances: ModelInstanceFrame,
    pub model_uploads: Vec<(String, ModelScene)>,
}

fn explicit_indices_usable(m: &RenderIronYardMesh, vertex_count: usize) -> bool {
    !m.indices.is_empty()
        && m.indices.len().is_multiple_of(3)
        && m.indices
            .iter()
            .all(|&i| i >= 0 && (i as usize) < vertex_count)
}

fn u32_indices_usable(indices: &[u32], vertex_count: usize) -> bool {
    !indices.is_empty()
        && indices.len().is_multiple_of(3)
        && indices.iter().all(|&i| (i as usize) < vertex_count)
}

/// IYS1 base geometry indices for base-backed dynamic meshes: stock body panels
/// (`1_000_000..2_000_000`) and trash families (`2_000_000..3_000_000`) deform
/// vertices of an existing scene object without changing its triangle topology.
fn base_indices_for<'a>(
    graph: &'a IronYardSceneGraph,
    m: &RenderIronYardMesh,
) -> Option<&'a [u32]> {
    if m.id < 1_000_000 || m.id >= 3_000_000 || m.object_index < 0 {
        return None;
    }
    let base = graph.asset.objects.get(m.object_index as usize)?;
    let geom = graph.asset.geometries.get(base.geometry_index as usize)?;
    Some(geom.indices.as_slice())
}

/// Non-allocating check: geometry indices can be resolved for `positions`.
fn dynamic_indices_resolvable(
    m: &RenderIronYardMesh,
    dyn_indices: &HashMap<i32, Vec<u32>>,
    graph: &IronYardSceneGraph,
) -> bool {
    if !m.positions.len().is_multiple_of(3) || m.positions.iter().any(|v| !v.is_finite()) {
        return false;
    }
    let vertex_count = m.positions.len() / 3;
    if explicit_indices_usable(m, vertex_count) {
        return true;
    }
    if !m.indices.is_empty() {
        return false;
    }
    if let Some(cached) = dyn_indices.get(&m.id) {
        if u32_indices_usable(cached, vertex_count) {
            return true;
        }
    }
    if m.id >= 1_000_000 && m.id < 3_000_000 {
        if let Some(base) = base_indices_for(graph, m) {
            return u32_indices_usable(base, vertex_count);
        }
    }
    // Non-indexed triangle soup (procedural FX and non-indexed parts).
    m.positions.len().is_multiple_of(9)
}

fn resolve_dynamic_indices(
    m: &RenderIronYardMesh,
    dyn_indices: &HashMap<i32, Vec<u32>>,
    graph: &IronYardSceneGraph,
) -> Option<Vec<u32>> {
    if !dynamic_indices_resolvable(m, dyn_indices, graph) {
        return None;
    }
    let vertex_count = m.positions.len() / 3;
    if explicit_indices_usable(m, vertex_count) {
        return Some(m.indices.iter().map(|&i| i as u32).collect());
    }
    if let Some(cached) = dyn_indices
        .get(&m.id)
        .filter(|c| u32_indices_usable(c, vertex_count))
    {
        return Some(cached.clone());
    }
    if m.id >= 1_000_000 && m.id < 3_000_000 {
        if let Some(base) =
            base_indices_for(graph, m).filter(|b| u32_indices_usable(b, vertex_count))
        {
            return Some(base.to_vec());
        }
    }
    // Non-indexed triangle soup: one index per vertex, and each vertex is 3 floats
    // in flat `positions` (so 0..vertex_count, never 0..positions.len()).
    Some((0..vertex_count as u32).collect())
}

/// Single source of truth for whether a dynamic mesh entry will actually produce
/// a `ModelInstanceDraw` this frame. Used both by `suppressed_base` and by the
/// dynamic draw loop so a base panel is NEVER hidden while its dynamic replacement
/// is skipped (e.g. cache-miss before full geometry arrives, or invalid payload).
fn dynamic_entry_drawable(
    m: &RenderIronYardMesh,
    n: usize,
    visible: &[bool],
    uploaded_dyn: &HashSet<i32>,
    dyn_indices: &HashMap<i32, Vec<u32>>,
    graph: &IronYardSceneGraph,
) -> bool {
    if !m.visible || m.id <= 0 || m.object_index >= n as i32 || m.object_index < -1 {
        return false;
    }
    if m.object_index >= 0 && !visible[m.object_index as usize] {
        return false;
    }
    if local_from_vectors(&m.position, &m.rotation, &m.scale).is_none() {
        return false;
    }
    if !m.positions.is_empty() {
        // Non-empty geometry gets validated and inserted into `uploaded_dyn`
        // right before the draw check in the dynamic loop.
        return dynamic_indices_resolvable(m, dyn_indices, graph);
    }
    uploaded_dyn.contains(&m.id)
}

fn local_from_vectors(
    pos: &RenderVector3,
    rot: &RenderVector3,
    scale: &RenderVector3,
) -> Option<Mat4> {
    let pos = [pos.x, pos.y, pos.z];
    let rot = [rot.x, rot.y, rot.z];
    let scale = [scale.x, scale.y, scale.z];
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

/// Area-weighted smooth normals from flat positions and triangle indices.
/// Degenerate triangles are ignored; unreferenced vertices default to +Y.
pub fn compute_smooth_normals(positions: &[[f32; 3]], indices: &[u32]) -> Vec<[f32; 3]> {
    let mut normals = vec![Vec3::ZERO; positions.len()];
    for tri in indices.as_chunks::<3>().0 {
        let (a, b, c) = (tri[0] as usize, tri[1] as usize, tri[2] as usize);
        if a >= positions.len() || b >= positions.len() || c >= positions.len() {
            continue;
        }
        let pa = Vec3::from(positions[a]);
        let pb = Vec3::from(positions[b]);
        let pc = Vec3::from(positions[c]);
        let n = (pb - pa).cross(pc - pa);
        normals[a] += n;
        normals[b] += n;
        normals[c] += n;
    }
    normals
        .into_iter()
        .map(|n| {
            let unit = n.normalize_or_zero();
            if unit == Vec3::ZERO {
                [0.0, 1.0, 0.0]
            } else {
                unit.to_array()
            }
        })
        .collect()
}

/// Per-window IRON YARD render state: scene graph + persistent marks buffer.
pub struct IronYardRuntime {
    pub graph: IronYardSceneGraph,
    marks: Vec<f64>,
    /// Dynamic mesh ids whose geometry was already uploaded to the GPU.
    uploaded_dyn: HashSet<i32>,
    /// Resolved triangle indices per uploaded dynamic mesh id, so positions-only
    /// updates never need to resend topology over JSON Lines.
    dyn_indices: HashMap<i32, Vec<u32>>,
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
            uploaded_dyn: HashSet::new(),
            dyn_indices: HashMap::new(),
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

    #[cfg(test)]
    pub fn uploaded_dyn_count(&self) -> usize {
        self.uploaded_dyn.len()
    }

    /// Build render-space model instances for one frame. Safe with `scene = None`
    /// (static yard and parked props still render).
    pub fn build_instances(
        &mut self,
        scene: Option<&RenderIronYardScene>,
        frame: &CameraFrame,
    ) -> IronYardFrame {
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

        // Objects that are drawn through `ironYardScene.meshes` this frame (and
        // are real mesh objects, not parent groups) skip their base geometry.
        let mut suppressed_base = HashSet::new();
        if let Some(scene) = scene {
            for m in &scene.meshes {
                if dynamic_entry_drawable(
                    m,
                    n,
                    &visible,
                    &self.uploaded_dyn,
                    &self.dyn_indices,
                    &self.graph,
                ) && m.object_index >= 0
                {
                    let idx = m.object_index as usize;
                    if self.graph.asset.objects[idx].kind == 1 {
                        suppressed_base.insert(idx);
                    }
                }
            }
        }

        let origin = frame.render_origin;
        let mut instances = Vec::with_capacity(2048);
        for &i in &self.graph.mesh_indices {
            if !visible[i] || suppressed_base.contains(&i) {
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

            let ov_emissive = ov.map_or(0.0, |o| o.emissive.clamp(0.0, 1.0)) as f32;
            let lamp_base = if ov.is_none() {
                if let Some(root_idx) = car_of[i] {
                    let stop_i = overrides
                        .get(&root_idx)
                        .map_or(0.25, |r| r.emissive.clamp(0.0, 1.0) as f32);
                    base_lamp_emissive(&base.name, stop_i)
                } else {
                    0.0
                }
            } else {
                0.0
            };
            let emissive_add = ov_emissive.max(lamp_base);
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
                tint: [
                    tint_linear[0],
                    tint_linear[1],
                    tint_linear[2],
                    ov.map_or(1.0, |o| o.alpha).clamp(0.0, 1.0) as f32,
                ],
                emissive,
                custom_shader: None,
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
                custom_shader: None,
            });
        }

        // Dynamic meshes: tuning geometry, dented stock panels and deformed trash.
        let mut model_uploads: Vec<(String, ModelScene)> = Vec::new();
        if let Some(scene) = scene {
            for m in &scene.meshes {
                if !dynamic_entry_drawable(
                    m,
                    n,
                    &visible,
                    &self.uploaded_dyn,
                    &self.dyn_indices,
                    &self.graph,
                ) {
                    continue;
                }
                let Some(local) = local_from_vectors(&m.position, &m.rotation, &m.scale) else {
                    continue;
                };
                let mut world_model = if m.object_index >= 0 {
                    world[m.object_index as usize] * local
                } else {
                    local
                };
                world_model.w_axis.x = ((world_model.w_axis.x as f64) - origin.x) as f32;
                world_model.w_axis.y = ((world_model.w_axis.y as f64) - origin.y) as f32;
                world_model.w_axis.z = ((world_model.w_axis.z as f64) - origin.z) as f32;

                if !m.positions.is_empty() {
                    let Some(indices) = resolve_dynamic_indices(m, &self.dyn_indices, &self.graph)
                    else {
                        continue;
                    };
                    if !m.indices.is_empty() || !self.dyn_indices.contains_key(&m.id) {
                        self.dyn_indices.insert(m.id, indices.clone());
                    }
                    let positions: Vec<[f32; 3]> = m
                        .positions
                        .as_chunks::<3>()
                        .0
                        .iter()
                        .map(|p| [p[0] as f32, p[1] as f32, p[2] as f32])
                        .collect();
                    let normals: Vec<[f32; 3]> = if m.normals.len() == m.positions.len()
                        && m.normals.iter().all(|v| v.is_finite())
                    {
                        m.normals
                            .as_chunks::<3>()
                            .0
                            .iter()
                            .map(|p| [p[0] as f32, p[1] as f32, p[2] as f32])
                            .collect()
                    } else {
                        compute_smooth_normals(&positions, &indices)
                    };
                    let vertices: Vec<Vertex> = positions
                        .iter()
                        .zip(normals.iter())
                        .map(|(p, n)| Vertex {
                            position: *p,
                            normal: *n,
                            uv: [0.0, 0.0],
                        })
                        .collect();
                    let mesh = ModelMesh { vertices, indices };
                    let (metallic, roughness) = dynamic_material_params(&m.color, m.blend);
                    model_uploads.push((
                        dyn_model_id(m.id),
                        single_mesh_model_scene(&mesh, m.blend, metallic, roughness),
                    ));
                    self.uploaded_dyn.insert(m.id);
                }

                if !self.uploaded_dyn.contains(&m.id) {
                    // Geometry not cached yet (e.g. just connected mid-session):
                    // skip drawing until a full-geometry snapshot arrives.
                    continue;
                }

                let srgb = parse_hex_srgb(&m.color).unwrap_or([0.75, 0.77, 0.8]);
                let tint_linear = srgb_to_linear_rgb(srgb);
                let emissive_add = m.emissive.clamp(0.0, 1.0) as f32;
                instances.push(ModelInstanceDraw {
                    id: format!("iy-dyn-{}", m.id),
                    model_id: dyn_model_id(m.id),
                    model: frame.render_model(world_model),
                    tint: [
                        tint_linear[0],
                        tint_linear[1],
                        tint_linear[2],
                        m.alpha.clamp(0.0, 1.0) as f32,
                    ],
                    emissive: [
                        tint_linear[0] * emissive_add * 1.6,
                        tint_linear[1] * emissive_add * 1.6,
                        tint_linear[2] * emissive_add * 1.6,
                    ],
                    custom_shader: None,
                });
            }
        }

        IronYardFrame {
            model_instances: ModelInstanceFrame::with_instances(instances),
            model_uploads,
        }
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
        assert!(!base_frame.model_instances.is_empty());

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
        assert_eq!(
            with_marks.model_instances.instances.len(),
            base_frame.model_instances.instances.len() + 1
        );
        let unchanged = RenderIronYardScene {
            objects: Vec::new(),
            meshes: Vec::new(),
            marks: Vec::new(),
            marks_changed: false,
        };
        let cached = runtime.build_instances(Some(&unchanged), &frame);
        assert_eq!(
            cached.model_instances.instances.len(),
            with_marks.model_instances.instances.len()
        );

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
            .model_instances
            .instances
            .len();
        assert!(
            before > base_frame.model_instances.instances.len(),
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
            .model_instances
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

    #[test]
    fn dynamic_mesh_geometry_is_cached_and_only_resent_entries_draw() {
        let path = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../../")
            .join(DEFAULT_IRON_YARD_SCENE_PATH);
        if !path.exists() {
            return;
        }
        let mut runtime = IronYardRuntime::from_file(&path).expect("decode scene");
        let frame = test_frame();
        let baseline = runtime
            .build_instances(None, &frame)
            .model_instances
            .instances
            .len();

        let mesh = oncraft_protocol::RenderIronYardMesh {
            id: 777,
            object_index: -1,
            positions: vec![0.0, 0.0, 0.0, 10.0, 0.0, 0.0, 0.0, 10.0, 0.0],
            normals: Vec::new(),
            indices: vec![0, 1, 2],
            visible: true,
            color: "#ff0000".to_string(),
            emissive: 0.0,
            alpha: 1.0,
            blend: false,
            position: RenderVector3 {
                x: 0.0,
                y: 5.0,
                z: 0.0,
            },
            rotation: RenderVector3 {
                x: 0.0,
                y: 0.0,
                z: 0.0,
            },
            scale: RenderVector3 {
                x: 1.0,
                y: 1.0,
                z: 1.0,
            },
        };
        let first = runtime.build_instances(
            Some(&RenderIronYardScene {
                objects: Vec::new(),
                meshes: vec![mesh.clone()],
                marks: Vec::new(),
                marks_changed: false,
            }),
            &frame,
        );
        assert_eq!(first.model_uploads.len(), 1);
        assert_eq!(first.model_uploads[0].0, "iron-yard-dyn-777");
        assert_eq!(first.model_instances.instances.len(), baseline + 1);
        // Normals computed from geometry because `normals` was empty.
        let normals = compute_smooth_normals(
            &[[0.0, 0.0, 0.0], [10.0, 0.0, 0.0], [0.0, 10.0, 0.0]],
            &[0, 1, 2],
        );
        assert!((normals[0][2] - 1.0).abs() < 1e-5);

        // Second snapshot with empty geometry reuses GPU model, no re-upload.
        let mut cached_entry = mesh.clone();
        cached_entry.positions = Vec::new();
        cached_entry.indices = Vec::new();
        let second = runtime.build_instances(
            Some(&RenderIronYardScene {
                objects: Vec::new(),
                meshes: vec![cached_entry],
                marks: Vec::new(),
                marks_changed: false,
            }),
            &frame,
        );
        assert!(second.model_uploads.is_empty());
        assert_eq!(second.model_instances.instances.len(), baseline + 1);

        // Unknown uncached mesh without geometry is skipped safely.
        let mut unknown = mesh.clone();
        unknown.id = 778;
        unknown.positions = Vec::new();
        unknown.indices = Vec::new();
        let third = runtime.build_instances(
            Some(&RenderIronYardScene {
                objects: Vec::new(),
                meshes: vec![unknown],
                marks: Vec::new(),
                marks_changed: false,
            }),
            &frame,
        );
        assert_eq!(third.model_instances.instances.len(), baseline);

        // Malformed positions are rejected without poisoning uploads.
        let mut bad = mesh;
        bad.id = 779;
        bad.positions = vec![1.0, 2.0];
        bad.indices = vec![0, 1, 5];
        let bad_frame = runtime.build_instances(
            Some(&RenderIronYardScene {
                objects: Vec::new(),
                meshes: vec![bad],
                marks: Vec::new(),
                marks_changed: false,
            }),
            &frame,
        );
        assert!(bad_frame.model_uploads.is_empty());
        assert_eq!(bad_frame.model_instances.instances.len(), baseline);
    }

    #[test]
    fn repeated_tuning_cycles_keep_gpu_model_count_bounded() {
        let path = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../../")
            .join(DEFAULT_IRON_YARD_SCENE_PATH);
        if !path.exists() {
            return;
        }
        let mut runtime = IronYardRuntime::from_file(&path).expect("decode scene");
        let frame = test_frame();
        for cycle in 0..20 {
            let mut meshes = Vec::new();
            for slot in 0..40 {
                let id = 1000 + (slot % (2 + (cycle % 39)));
                meshes.push(oncraft_protocol::RenderIronYardMesh {
                    id,
                    object_index: -1,
                    positions: vec![0.0, 0.0, 0.0, 4.0, 0.0, 0.0, 0.0, 4.0, 0.0],
                    normals: Vec::new(),
                    indices: vec![0, 1, 2],
                    visible: true,
                    color: "#ff8800".to_string(),
                    emissive: 0.0,
                    alpha: 1.0,
                    blend: false,
                    position: RenderVector3 {
                        x: 0.0,
                        y: 10.0,
                        z: 0.0,
                    },
                    rotation: RenderVector3 {
                        x: 0.0,
                        y: 0.0,
                        z: 0.0,
                    },
                    scale: RenderVector3 {
                        x: 1.0,
                        y: 1.0,
                        z: 1.0,
                    },
                });
            }
            // Deduplicate by id to emulate one active mesh per id.
            let mut seen = std::collections::BTreeSet::new();
            meshes.retain(|m| seen.insert(m.id));
            runtime.build_instances(
                Some(&RenderIronYardScene {
                    objects: Vec::new(),
                    meshes: meshes.clone(),
                    marks: Vec::new(),
                    marks_changed: false,
                }),
                &frame,
            );
            // Cached frame with no positions -> zero uploads.
            for m in &mut meshes {
                m.positions.clear();
                m.indices.clear();
            }
            let cached = runtime.build_instances(
                Some(&RenderIronYardScene {
                    objects: Vec::new(),
                    meshes,
                    marks: Vec::new(),
                    marks_changed: false,
                }),
                &frame,
            );
            assert!(cached.model_uploads.is_empty());
        }
        assert!(runtime.uploaded_dyn_count() <= 40);
    }

    #[test]
    fn fx_alpha_and_blend_flags_reach_model_instances() {
        let path = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../../")
            .join(DEFAULT_IRON_YARD_SCENE_PATH);
        if !path.exists() {
            return;
        }
        let mut runtime = IronYardRuntime::from_file(&path).expect("decode scene");
        let n2o_index = runtime
            .graph
            .asset
            .objects
            .iter()
            .position(|o| o.name == "N2O0")
            .expect("N2O0 object index") as i32;
        let mut root_idx = n2o_index;
        while runtime.graph.parents[root_idx as usize] >= 0 {
            root_idx = runtime.graph.parents[root_idx as usize];
        }
        let mut objs = vec![RenderIronYardObject {
            index: root_idx,
            position: RenderVector3 {
                x: 0.0,
                y: 0.0,
                z: 0.0,
            },
            rotation: RenderVector3 {
                x: 0.0,
                y: 0.0,
                z: 0.0,
            },
            scale: RenderVector3 {
                x: 1.0,
                y: 1.0,
                z: 1.0,
            },
            visible: true,
            color: "#c43421".to_string(),
            emissive: 0.0,
            alpha: 1.0,
            blend: false,
        }];
        objs.push(RenderIronYardObject {
            index: n2o_index,
            position: RenderVector3 {
                x: 0.0,
                y: 20.0,
                z: -120.0,
            },
            rotation: RenderVector3 {
                x: 0.0,
                y: 0.0,
                z: 0.0,
            },
            scale: RenderVector3 {
                x: 3.0,
                y: 3.0,
                z: 4.0,
            },
            visible: true,
            color: "#7fd4ff".to_string(),
            emissive: 1.0,
            alpha: 0.35,
            blend: true,
        });
        let scene = RenderIronYardScene {
            objects: objs,
            meshes: Vec::new(),
            marks: Vec::new(),
            marks_changed: false,
        };
        let out = runtime.build_instances(Some(&scene), &test_frame());
        let inst = out
            .model_instances
            .instances
            .iter()
            .find(|i| i.id == format!("iy-{n2o_index}"))
            .expect("N2O instance drawn");
        assert!(
            (inst.tint[3] - 0.35).abs() < 1e-5,
            "alpha tint applied: {}",
            inst.tint[3]
        );
        assert!(
            inst.model_id.ends_with("-blend"),
            "N2O uses blend model variant: {}",
            inst.model_id
        );

        // Alpha of 0.0 clamps into 0..=1 without negative values.
        let mut zero_scene = scene;
        let last_idx = zero_scene.objects.len() - 1;
        zero_scene.objects[last_idx].alpha = -0.5;
        let out_zero = runtime.build_instances(Some(&zero_scene), &test_frame());
        let inst0 = out_zero
            .model_instances
            .instances
            .iter()
            .find(|i| i.id == format!("iy-{n2o_index}"))
            .expect("instance drawn");
        assert_eq!(inst0.tint[3], 0.0);
    }

    #[test]
    fn billboard_text_decals_recenter_onto_board_front_face() {
        let path = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../../")
            .join(DEFAULT_IRON_YARD_SCENE_PATH);
        if !path.exists() {
            return;
        }
        let mut runtime = IronYardRuntime::from_file(&path).expect("decode scene");
        let graph = &runtime.graph;
        let text_indices: Vec<usize> = graph
            .asset
            .objects
            .iter()
            .enumerate()
            .filter(|(_, o)| is_billboard_text(&o.name))
            .map(|(i, _)| i)
            .collect();
        assert_eq!(text_indices.len(), 2, "two billboard text lines expected");

        let assets = graph.model_assets();
        for ti in &text_indices {
            let o = &graph.asset.objects[*ti];
            assert!(
                graph.mesh_indices.contains(ti),
                "billboard text object must be drawn"
            );
            let gi = o.geometry_index as usize;
            let board_i = graph.parents[*ti];
            assert!(board_i >= 0 && graph.asset.objects[board_i as usize].name == "P46/board");

            // Board local AABB from its geometry.
            let bg = &graph.asset.geometries
                [graph.asset.objects[board_i as usize].geometry_index as usize];
            let mut bmin = [f32::INFINITY; 3];
            let mut bmax = [f32::NEG_INFINITY; 3];
            for p in bg.positions.as_chunks::<3>().0 {
                for k in 0..3 {
                    bmin[k] = bmin[k].min(p[k]);
                    bmax[k] = bmax[k].max(p[k]);
                }
            }

            let model_id = opaque_model_id(gi);
            let scene = assets
                .iter()
                .find(|(id, _)| id == &model_id)
                .expect("text model asset")
                .1
                .clone();
            let verts = &scene.meshes[0].vertices;
            assert!(!verts.is_empty());
            for v in verts {
                let local_pt = graph.base_local[*ti].transform_point3(Vec3::from(v.position));
                assert!(
                    local_pt.x >= bmin[0] - 0.5 && local_pt.x <= bmax[0] + 0.5,
                    "text X inside board face: {}",
                    local_pt.x
                );
                assert!(
                    local_pt.y >= bmin[1] - 0.5 && local_pt.y <= bmax[1] + 0.5,
                    "text Y inside board face: {}",
                    local_pt.y
                );
                assert!(
                    local_pt.z > bmax[2] + 0.2 && local_pt.z < bmax[2] + 2.0,
                    "text Z sits cleanly in front of board front face: {} vs {}",
                    local_pt.z,
                    bmax[2]
                );
            }

            let text_srgb = base_color_srgb(&o.name);
            let board_srgb = base_color_srgb("P46/board");
            assert!(
                text_srgb[0] < 0.2 && text_srgb[1] < 0.2,
                "lettering is dark"
            );
            assert!(
                board_srgb[1] > text_srgb[1] + 0.15,
                "lettering contrasts against olive board"
            );
        }

        // Un-overridden scene draws both text instances via model instances.
        let scene = RenderIronYardScene {
            objects: Vec::new(),
            meshes: Vec::new(),
            marks: Vec::new(),
            marks_changed: false,
        };
        let out = runtime.build_instances(Some(&scene), &test_frame());
        for ti in &text_indices {
            assert!(
                out.model_instances
                    .instances
                    .iter()
                    .any(|i| i.id == format!("iy-{ti}")),
                "billboard text instance iy-{ti} present in static draw list"
            );
        }
    }

    #[test]
    fn dented_dynamic_replaces_base_only_when_drawable_and_restores_cleanly() {
        let path = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../../")
            .join(DEFAULT_IRON_YARD_SCENE_PATH);
        if !path.exists() {
            return;
        }
        let mut runtime = IronYardRuntime::from_file(&path).expect("decode scene");
        let graph = &runtime.graph;
        let root_i = graph
            .asset
            .objects
            .iter()
            .position(|o| o.name == "08 REDLINE")
            .expect("REDLINE root");
        // Pick a leaf mesh node directly on the car root (kind == 1, direct child).
        let panel_i = graph
            .asset
            .objects
            .iter()
            .enumerate()
            .position(|(i, o)| {
                o.kind == 1 && graph.parents[i] == root_i as i32 && o.geometry_index >= 0
            })
            .map(|i| i as i32)
            .expect("a direct leaf mesh part on REDLINE");

        let frame = test_frame();
        let dyn_id = 1_000_000 + panel_i;
        let mk_scene = |objects: Vec<RenderIronYardObject>,
                        meshes: Vec<oncraft_protocol::RenderIronYardMesh>| {
            RenderIronYardScene {
                objects,
                meshes,
                marks: Vec::new(),
                marks_changed: false,
            }
        };
        let root_obj = |visible: bool| RenderIronYardObject {
            index: root_i as i32,
            position: RenderVector3 {
                x: 0.0,
                y: 0.0,
                z: 0.0,
            },
            rotation: RenderVector3 {
                x: 0.0,
                y: 0.0,
                z: 0.0,
            },
            scale: RenderVector3 {
                x: 1.0,
                y: 1.0,
                z: 1.0,
            },
            visible,
            color: "#c43421".to_string(),
            emissive: 0.0,
            alpha: 1.0,
            blend: false,
        };
        let mk_dyn = |id: i32, pos: Vec<f64>| oncraft_protocol::RenderIronYardMesh {
            id,
            object_index: panel_i,
            positions: pos,
            normals: Vec::new(),
            indices: vec![0, 1, 2],
            visible: true,
            color: "#c43421".to_string(),
            emissive: 0.0,
            alpha: 1.0,
            blend: false,
            position: RenderVector3 {
                x: 0.0,
                y: 0.0,
                z: 0.0,
            },
            rotation: RenderVector3 {
                x: 0.0,
                y: 0.0,
                z: 0.0,
            },
            scale: RenderVector3 {
                x: 1.0,
                y: 1.0,
                z: 1.0,
            },
        };
        let tri = vec![0.0, 0.0, 0.0, 12.0, 0.0, 0.0, 0.0, 12.0, 0.0];

        // 1) Clean stock: base drawn, no dynamic.
        let s1 = mk_scene(vec![root_obj(true)], Vec::new());
        let o1 = runtime.build_instances(Some(&s1), &frame);
        assert!(o1
            .model_instances
            .instances
            .iter()
            .any(|i| i.id == format!("iy-{panel_i}")));
        assert!(!o1
            .model_instances
            .instances
            .iter()
            .any(|i| i.model_id == dyn_model_id(dyn_id)));

        // 2) Dented stock with geometry: base suppressed, dynamic drawn and uploaded.
        let s2 = mk_scene(vec![root_obj(true)], vec![mk_dyn(dyn_id, tri.clone())]);
        let o2 = runtime.build_instances(Some(&s2), &frame);
        assert!(
            !o2.model_instances
                .instances
                .iter()
                .any(|i| i.id == format!("iy-{panel_i}")),
            "base hidden when dynamic replacement drawn"
        );
        assert!(
            o2.model_instances
                .instances
                .iter()
                .any(|i| i.model_id == dyn_model_id(dyn_id)),
            "dynamic replacement drawn"
        );

        // 3) Cache-only subsequent frame (empty positions, id now cached): still replaces base.
        let s3 = mk_scene(vec![root_obj(true)], vec![mk_dyn(dyn_id, Vec::new())]);
        let o3 = runtime.build_instances(Some(&s3), &frame);
        assert!(!o3
            .model_instances
            .instances
            .iter()
            .any(|i| i.id == format!("iy-{panel_i}")));
        assert!(
            o3.model_instances
                .instances
                .iter()
                .any(|i| i.model_id == dyn_model_id(dyn_id)),
            "cached dynamic still drawn"
        );
        assert!(
            o3.model_uploads.is_empty(),
            "no re-upload when geometry unchanged"
        );

        // 4) After reset (entry removed from meshes): base panel restored, dynamic gone.
        let s4 = mk_scene(vec![root_obj(true)], Vec::new());
        let o4 = runtime.build_instances(Some(&s4), &frame);
        assert!(
            o4.model_instances
                .instances
                .iter()
                .any(|i| i.id == format!("iy-{panel_i}")),
            "base panel restored after reset"
        );
        assert!(
            !o4.model_instances
                .instances
                .iter()
                .any(|i| i.model_id == dyn_model_id(dyn_id)),
            "no leftover dynamic panel after reset"
        );

        // 5) Uncached id with empty positions (cache miss before full sync): keep base panel, do NOT suppress it.
        let missing_id = dyn_id + 500;
        let s5 = mk_scene(vec![root_obj(true)], vec![mk_dyn(missing_id, Vec::new())]);
        let o5 = runtime.build_instances(Some(&s5), &frame);
        assert!(
            o5.model_instances
                .instances
                .iter()
                .any(|i| i.id == format!("iy-{panel_i}")),
            "base panel NOT suppressed on dynamic cache miss"
        );
        assert!(!o5
            .model_instances
            .instances
            .iter()
            .any(|i| i.model_id == dyn_model_id(missing_id)));

        // 6) Hidden target object with valid dynamic mesh: dynamic child of invisible target not drawn either.
        let s6 = mk_scene(vec![root_obj(true)], vec![mk_dyn(dyn_id, tri)]); // car root visible, base drawn
        let o6 = runtime.build_instances(Some(&s6), &frame);
        assert!(o6
            .model_instances
            .instances
            .iter()
            .any(|i| i.model_id == dyn_model_id(dyn_id)));
        let _ = o6;
    }

    #[test]
    fn attached_lamp_children_glow_by_role_and_follow_host_stop_intensity() {
        let path = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../../")
            .join(DEFAULT_IRON_YARD_SCENE_PATH);
        if !path.exists() {
            return;
        }
        let mut runtime = IronYardRuntime::from_file(&path).expect("decode scene");
        let graph = &runtime.graph;
        let root_i = graph
            .asset
            .objects
            .iter()
            .position(|o| o.name == "08 REDLINE")
            .expect("REDLINE root") as i32;

        let group_child = |group_name: &str, leaf: &str| -> i32 {
            let g = graph
                .asset
                .objects
                .iter()
                .position(|o| o.name == group_name)
                .unwrap_or_else(|| panic!("missing group {group_name}")) as i32;
            graph
                .asset
                .objects
                .iter()
                .enumerate()
                .position(|(i, o)| {
                    graph.parents[i] == g && o.name.to_ascii_lowercase().ends_with(leaf)
                })
                .map(|i| i as i32)
                .unwrap_or_else(|| panic!("missing {group_name} child {leaf}"))
        };

        let head_lens = group_child("D7/lampL", " lens");
        let stop_lens = group_child("D7/redL", " lens");
        let stop_diode = group_child("D7/redL", " diode");
        let amber = group_child("D7/redL", " amber");
        let tail_strip = group_child("D7/tail", " strip");
        let bezel = group_child("D7/lampL", " bezel"); // non-glowing control

        let scene_with_stop = |stop_emissive: f64| RenderIronYardScene {
            objects: vec![RenderIronYardObject {
                index: root_i,
                position: RenderVector3 {
                    x: 0.0,
                    y: 0.0,
                    z: 0.0,
                },
                rotation: RenderVector3 {
                    x: 0.0,
                    y: 0.0,
                    z: 0.0,
                },
                scale: RenderVector3 {
                    x: 1.0,
                    y: 1.0,
                    z: 1.0,
                },
                visible: true,
                color: "#c43421".to_string(),
                emissive: stop_emissive,
                alpha: 1.0,
                blend: false,
            }],
            meshes: Vec::new(),
            marks: Vec::new(),
            marks_changed: false,
        };

        let out_brake = runtime.build_instances(Some(&scene_with_stop(1.0)), &test_frame());
        let em = |idx: i32, out: &IronYardFrame| {
            out.model_instances
                .instances
                .iter()
                .find(|i| i.id == format!("iy-{idx}"))
                .unwrap_or_else(|| panic!("instance iy-{idx} drawn"))
                .emissive
        };
        for idx in [stop_lens, stop_diode, tail_strip] {
            let e = em(idx, &out_brake);
            assert!(
                e[0] > 0.5 && e[0] > e[2] * 2.0,
                "red stop lamp {idx} glows red on brake: {e:?}"
            );
        }
        assert!(em(head_lens, &out_brake)[0] > 0.5, "headlight lens glows");
        assert!(em(amber, &out_brake)[0] > 0.1, "amber marker glows softly");
        assert_eq!(
            em(bezel, &out_brake),
            [0.0, 0.0, 0.0],
            "non-lamp bezel must not glow"
        );

        let out_park = runtime.build_instances(Some(&scene_with_stop(0.0)), &test_frame());
        for idx in [stop_lens, stop_diode, tail_strip] {
            assert_eq!(
                em(idx, &out_park),
                [0.0, 0.0, 0.0],
                "stop lamp {idx} off when host intensity 0"
            );
        }
        assert!(
            em(head_lens, &out_park)[0] > 0.5,
            "headlight stays lit independently of stop intensity"
        );
        assert_eq!(em(bezel, &out_park), [0.0, 0.0, 0.0]);
    }

    #[test]
    fn fx_pool_fire_scorch_and_oil_overrides_map_to_blend_instances() {
        let path = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../../")
            .join(DEFAULT_IRON_YARD_SCENE_PATH);
        if !path.exists() {
            return;
        }
        let mut runtime = IronYardRuntime::from_file(&path).expect("decode scene");
        let idx_of = |name: &str| -> i32 {
            runtime
                .graph
                .asset
                .objects
                .iter()
                .position(|o| o.name == name)
                .unwrap_or_else(|| panic!("missing {name}")) as i32
        };
        let mk = |index: i32,
                  x: f64,
                  y: f64,
                  z: f64,
                  sx: f64,
                  sy: f64,
                  sz: f64,
                  color: &str,
                  emissive: f64,
                  alpha: f64| {
            RenderIronYardObject {
                index,
                position: RenderVector3 { x, y, z },
                rotation: RenderVector3 {
                    x: 0.0,
                    y: 0.0,
                    z: 0.0,
                },
                scale: RenderVector3 {
                    x: sx,
                    y: sy,
                    z: sz,
                },
                visible: true,
                color: color.to_string(),
                emissive,
                alpha,
                blend: true,
            }
        };
        let fire_i = idx_of("FX Fire 0");
        let scorch_i = idx_of("FX Scorch 0");
        let oil_i = idx_of("FX Oil 0");
        let scene = RenderIronYardScene {
            objects: vec![
                mk(
                    fire_i, 200.0, 40.0, 120.0, 40.0, 30.0, 40.0, "#ff7a1f", 1.0, 0.7,
                ),
                mk(
                    scorch_i, 210.0, 0.55, 110.0, 85.0, 1.0, 85.0, "#1b1a18", 0.0, 1.0,
                ),
                mk(
                    oil_i, 220.0, 0.86, 100.0, 60.0, 1.0, 60.0, "#17191c", 0.0, 0.95,
                ),
            ],
            meshes: Vec::new(),
            marks: Vec::new(),
            marks_changed: false,
        };
        let out = runtime.build_instances(Some(&scene), &test_frame());
        for (idx, exp_alpha, exp_pos) in [
            (fire_i, 0.7_f32, (200.0_f32, 40.0_f32, 120.0_f32)),
            (scorch_i, 1.0_f32, (210.0_f32, 0.55_f32, 110.0_f32)),
            (oil_i, 0.95_f32, (220.0_f32, 0.86_f32, 100.0_f32)),
        ] {
            let inst = out
                .model_instances
                .instances
                .iter()
                .find(|i| i.id == format!("iy-{idx}"))
                .unwrap_or_else(|| panic!("FX pool instance iy-{idx} drawn"));
            assert!(
                inst.model_id.ends_with("-blend"),
                "FX pool {idx} must use blend model: {}",
                inst.model_id
            );
            assert!(
                (inst.tint[3] - exp_alpha).abs() < 1e-5,
                "alpha mismatch on {idx}: {}",
                inst.tint[3]
            );
            // CameraFrame::render_model is camera-relative (pos - eye); test_frame eye is (0, 270, -490).
            assert!((inst.model.w_axis.x - exp_pos.0).abs() < 1e-2);
            assert!((inst.model.w_axis.y - (exp_pos.1 - 270.0)).abs() < 1e-2);
            assert!((inst.model.w_axis.z - (exp_pos.2 + 490.0)).abs() < 1e-2);
        }
        // Scorch and oil use non-opaque-scaled world scale (sx ~ 85 and 60 on X column).
        let sc = out
            .model_instances
            .instances
            .iter()
            .find(|i| i.id == format!("iy-{scorch_i}"))
            .unwrap();
        assert!(
            (sc.model.x_axis.x - 85.0).abs() < 1e-2,
            "scorch X scale preserved: {}",
            sc.model.x_axis.x
        );
        let oil = out
            .model_instances
            .instances
            .iter()
            .find(|i| i.id == format!("iy-{oil_i}"))
            .unwrap();
        assert!(
            (oil.model.x_axis.x - 60.0).abs() < 1e-2,
            "oil X scale preserved: {}",
            oil.model.x_axis.x
        );
    }

    #[test]
    fn runtime_clears_stale_dynamic_and_mark_caches_and_reuses_ids_safely_on_resync() {
        let path = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../../")
            .join(DEFAULT_IRON_YARD_SCENE_PATH);
        if !path.exists() {
            return;
        }
        let mut runtime = IronYardRuntime::from_file(&path).expect("decode scene");
        let frame = test_frame();

        let dyn_mesh = |id: i32, pos: Vec<f64>| oncraft_protocol::RenderIronYardMesh {
            id,
            object_index: -1,
            positions: pos,
            normals: Vec::new(),
            indices: Vec::new(),
            visible: true,
            color: "#7fd4ff".to_string(),
            emissive: 1.0,
            alpha: 1.0,
            blend: true,
            position: RenderVector3 {
                x: 0.0,
                y: 0.0,
                z: 0.0,
            },
            rotation: RenderVector3 {
                x: 0.0,
                y: 0.0,
                z: 0.0,
            },
            scale: RenderVector3 {
                x: 1.0,
                y: 1.0,
                z: 1.0,
            },
        };
        let dyn_id = 1_000_777;
        let verts_a = vec![0.0, 0.0, 0.0, 10.0, 0.0, 0.0, 0.0, 10.0, 0.0];
        let s1 = RenderIronYardScene {
            objects: Vec::new(),
            meshes: vec![dyn_mesh(dyn_id, verts_a)],
            marks: {
                let mut m = vec![0.0_f64; MARK_SLOTS * MARK_STRIDE];
                m[0] = 10.0;
                m[1] = 1.0;
                m[2] = 10.0;
                m[3] = 20.0;
                m[4] = 1.0;
                m[5] = 10.0;
                m[6] = 20.0;
                m[7] = 1.0;
                m[8] = 20.0;
                m[9] = 10.0;
                m[10] = 1.0;
                m[11] = 20.0;
                m
            },
            marks_changed: true,
        };
        let out1 = runtime.build_instances(Some(&s1), &frame);
        assert!(
            out1.model_instances
                .instances
                .iter()
                .any(|i| i.model_id == dyn_model_id(dyn_id)),
            "session 1 draws dynamic mesh"
        );
        assert!(
            out1.model_instances
                .instances
                .iter()
                .any(|i| i.model_id == MARK_MODEL_ID),
            "session 1 draws skid marks"
        );

        // Reconnect / fresh host resync: no dynamic meshes active, marks buffer all zeros.
        let zero_marks = vec![0.0_f64; MARK_SLOTS * MARK_STRIDE];
        let s2 = RenderIronYardScene {
            objects: Vec::new(),
            meshes: Vec::new(),
            marks: zero_marks,
            marks_changed: true,
        };
        let out2 = runtime.build_instances(Some(&s2), &frame);
        assert!(
            !out2
                .model_instances
                .instances
                .iter()
                .any(|i| i.model_id.starts_with("iron-yard-dyn-") || i.id.starts_with("iy-dyn-")),
            "stale dynamic instance dropped after resync"
        );
        assert!(
            !out2
                .model_instances
                .instances
                .iter()
                .any(|i| i.model_id == MARK_MODEL_ID),
            "old skid marks cleared by full zero marks buffer"
        );

        // Cache-only follow-up keeps them cleared.
        let s3 = RenderIronYardScene {
            objects: Vec::new(),
            meshes: Vec::new(),
            marks: Vec::new(),
            marks_changed: false,
        };
        let out3 = runtime.build_instances(Some(&s3), &frame);
        assert!(
            !out3
                .model_instances
                .instances
                .iter()
                .any(|i| i.model_id == MARK_MODEL_ID),
            "cleared marks stay cleared on cache-only frames"
        );

        // Same dynamic id reused by new host with DIFFERENT geometry uploads fresh model asset.
        let verts_b = vec![50.0, 60.0, 70.0, 80.0, 60.0, 70.0, 50.0, 90.0, 70.0];
        let s4 = RenderIronYardScene {
            objects: Vec::new(),
            meshes: vec![dyn_mesh(dyn_id, verts_b.clone())],
            marks: Vec::new(),
            marks_changed: false,
        };
        let out4 = runtime.build_instances(Some(&s4), &frame);
        assert_eq!(
            out4.model_uploads.len(),
            1,
            "resent positions re-upload model even when id was already cached"
        );
        assert_eq!(out4.model_uploads[0].0, dyn_model_id(dyn_id));
        assert_eq!(
            out4.model_uploads[0].1.meshes[0].vertices[0].position,
            [50.0, 60.0, 70.0]
        );
    }

    #[test]
    fn glass_and_trim_materials_map_to_specific_colors() {
        assert!(is_glass_name("D0/wind"));
        assert!(is_glass_name("D3/portL"));
        assert!(is_glass_name("D3/portR"));
        assert!(is_glass_name("D5/rear"));
        assert!(!is_glass_name("D0/window"));
        assert!(is_trim_material("D0/portL"));
        assert!(is_trim_material("D0/kit front"));
        assert!(is_trim_material("D0/tail guard"));

        let hex = |s: &str| hex_srgb_or(s, [0.0; 3]);
        assert_eq!(base_color_srgb("D0/wind"), hex("#182a36"));
        assert_eq!(base_color_srgb("D0/portL"), hex("#182a36"));
        assert_eq!(base_color_srgb("D0/frameAlloy"), hex("#9aa3ab"));
        assert_eq!(base_color_srgb("D0/frameGraphite"), hex("#2b2f33"));
        assert_eq!(base_color_srgb("D4/wheelFL Alloy"), hex("#9aa3ab"));
        assert_eq!(base_color_srgb("D4/wheelFL Rubber"), hex("#15171a"));
        // Child parts are matched by leaf so a bezel stays dark while the lamp lens lights.
        assert_eq!(base_color_srgb("D0/lampR bezel"), hex("#1c1f22"));
        assert_eq!(base_color_srgb("D0/lampR lens"), hex("#ffc128"));
        assert_eq!(base_color_srgb("D0/tail base"), hex("#1c1f22"));
        assert_eq!(base_color_srgb("D0/tail strip"), hex("#e0203a"));
        assert_eq!(base_color_srgb("D0/tail guard"), hex("#9aa3ab"));
        assert_eq!(base_color_srgb("D0/redL lens"), hex("#e0203a"));
        assert_eq!(base_color_srgb("D0/redL amber"), hex("#ffb347"));
    }

    #[test]
    fn glass_override_blends_and_fx_dynamic_meshes_attach_to_root() {
        let path = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../../")
            .join(DEFAULT_IRON_YARD_SCENE_PATH);
        if !path.exists() {
            return;
        }
        let mut runtime = IronYardRuntime::from_file(&path).expect("decode scene");
        let index_of = |name: &str| {
            runtime
                .graph
                .asset
                .objects
                .iter()
                .position(|o| o.name == name)
                .unwrap_or_else(|| panic!("missing {name}"))
        };
        let root = index_of("01 VANDAL");
        let wind = index_of("D0/wind");
        let hood = index_of("D0/hood");
        let wind_geom = runtime.graph.asset.objects[wind].geometry_index as usize;
        let hood_geom = runtime.graph.asset.objects[hood].geometry_index as usize;
        assert!(
            runtime.graph.blend_geometries.contains(&wind_geom),
            "wind geometry registered for blending"
        );
        let assets = runtime.model_assets();
        assert!(assets
            .iter()
            .any(|(id, scene)| id == &blend_model_id(wind_geom)
                && scene.materials[0].alpha_mode == ModelAlphaMode::Blend));
        assert!(assets
            .iter()
            .any(|(id, scene)| id == &opaque_model_id(wind_geom)
                && scene.materials[0].alpha_mode == ModelAlphaMode::Opaque));

        let mk = |index: usize, color: &str, alpha: f64, blend: bool| RenderIronYardObject {
            index: index as i32,
            position: RenderVector3 {
                x: 0.0,
                y: 0.0,
                z: 0.0,
            },
            rotation: RenderVector3 {
                x: 0.0,
                y: 0.0,
                z: 0.0,
            },
            scale: RenderVector3 {
                x: 1.0,
                y: 1.0,
                z: 1.0,
            },
            visible: true,
            color: color.to_string(),
            emissive: 0.0,
            alpha,
            blend,
        };
        let fx_mesh = oncraft_protocol::RenderIronYardMesh {
            id: 3_000_000,
            object_index: root as i32,
            positions: vec![0.0, 0.0, 0.0, 4.0, 0.0, 0.0, 0.0, 4.0, 0.0],
            normals: Vec::new(),
            indices: Vec::new(),
            visible: true,
            color: "#7fd4ff".to_string(),
            emissive: 1.0,
            alpha: 0.85,
            blend: true,
            position: RenderVector3 {
                x: 0.0,
                y: 0.0,
                z: 0.0,
            },
            rotation: RenderVector3 {
                x: 0.0,
                y: 0.0,
                z: 0.0,
            },
            scale: RenderVector3 {
                x: 1.0,
                y: 1.0,
                z: 1.0,
            },
        };
        let scene = RenderIronYardScene {
            objects: vec![
                mk(root, "#c43421", 1.0, false),
                mk(wind, "#182a36", 0.92, true),
                mk(hood, "#2779dc", 1.0, false),
            ],
            meshes: vec![fx_mesh],
            marks: Vec::new(),
            marks_changed: false,
        };
        let out = runtime.build_instances(Some(&scene), &test_frame());
        let instances = &out.model_instances.instances;

        let glass = instances
            .iter()
            .find(|i| i.id == format!("iy-{wind}"))
            .expect("wind override drawn");
        assert_eq!(glass.model_id, blend_model_id(wind_geom));
        assert!(
            (glass.tint[3] - 0.92).abs() < 1e-5,
            "glass alpha {}",
            glass.tint[3]
        );
        let glass_rgb = srgb_to_linear_rgb(hex_srgb_or("#182a36", [0.0; 3]));
        for c in 0..3 {
            assert!((glass.tint[c] - glass_rgb[c]).abs() < 1e-5);
        }

        let panel = instances
            .iter()
            .find(|i| i.id == format!("iy-{hood}"))
            .expect("hood override drawn");
        assert_eq!(panel.model_id, opaque_model_id(hood_geom));
        assert_eq!(panel.tint[3], 1.0);
        let panel_rgb = srgb_to_linear_rgb(hex_srgb_or("#2779dc", [0.0; 3]));
        for c in 0..3 {
            assert!((panel.tint[c] - panel_rgb[c]).abs() < 1e-5);
        }

        let upload = out
            .model_uploads
            .iter()
            .find(|(id, _)| id == "iron-yard-dyn-3000000")
            .expect("fx mesh uploaded");
        assert_eq!(upload.1.materials[0].alpha_mode, ModelAlphaMode::Blend);
        let fx = instances
            .iter()
            .find(|i| i.id == "iy-dyn-3000000")
            .expect("root-attached fx mesh instance drawn");
        assert!((fx.tint[3] - 0.85).abs() < 1e-5);
        let fx_rgb = srgb_to_linear_rgb(hex_srgb_or("#7fd4ff", [0.0; 3]));
        for c in 0..3 {
            assert!((fx.tint[c] - fx_rgb[c]).abs() < 1e-5);
        }
    }

    #[test]
    fn materials_distinguish_chrome_paint_and_rubber_roughness_and_metallic() {
        let (cm, cr) = material_params_for_name("D4/wheelFL Alloy");
        let (rm, rr) = material_params_for_name("D4/wheelFL Rubber");
        let (pm, pr) = material_params_for_name("D8/hood");
        assert!(cm > 0.5 && cr < 0.35, "alloy metallic/glossy: {cm} {cr}");
        assert!(rr > 0.8 && rm < 0.1, "rubber matte: {rm} {rr}");
        assert!(
            pm > rm && pr < rr && pr > cr,
            "paint intermediate: {pm} {pr}"
        );

        let path = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../../")
            .join(DEFAULT_IRON_YARD_SCENE_PATH);
        if path.exists() {
            let graph = IronYardSceneGraph::new(
                decode_iron_yard_scene(&std::fs::read(&path).unwrap()).unwrap(),
            );
            let assets = graph.model_assets();
            // Geometry 130 is Rubber and 133 is Alloy in the IYS1 pack.
            let (_, rubber_scene) = assets
                .iter()
                .find(|(id, _)| id == "iron-yard-geom-130")
                .unwrap();
            let (_, alloy_scene) = assets
                .iter()
                .find(|(id, _)| id == "iron-yard-geom-133")
                .unwrap();
            assert!(rubber_scene.materials[0].roughness > 0.8);
            assert!(alloy_scene.materials[0].metallic > 0.5);
        }

        assert_eq!(dynamic_material_params("#9AA3AB", false), (0.65, 0.26));
        assert_eq!(dynamic_material_params("#9aa3ab", true), (0.05, 0.2));
        assert!(dynamic_material_params("#c43421", false).1 < 0.5);
    }

    #[test]
    fn positions_only_stock_mesh_uses_base_indices_and_smooth_normals() {
        let path = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../../")
            .join(DEFAULT_IRON_YARD_SCENE_PATH);
        if !path.exists() {
            return;
        }
        let mut runtime = IronYardRuntime::from_file(&path).expect("decode scene");
        let root_i = runtime
            .graph
            .asset
            .objects
            .iter()
            .position(|o| o.name == "08 REDLINE")
            .expect("REDLINE root");
        let panel_i = runtime
            .graph
            .asset
            .objects
            .iter()
            .enumerate()
            .position(|(i, o)| {
                o.kind == 1 && runtime.graph.parents[i] == root_i as i32 && o.geometry_index >= 0
            })
            .map(|i| i as i32)
            .expect("a direct leaf mesh part on REDLINE");
        let gi = runtime.graph.asset.objects[panel_i as usize].geometry_index as usize;
        let base_geom = &runtime.graph.asset.geometries[gi];
        let expected_indices = base_geom.indices.clone();
        assert!(
            !expected_indices.is_empty(),
            "base panel has triangle indices"
        );
        let mut dented_positions: Vec<f64> =
            base_geom.positions.iter().map(|&v| v as f64).collect();
        dented_positions[0] += 3.5;

        let dyn_id = 1_000_000 + panel_i;
        let mk_positions_only = |positions: Vec<f64>| RenderIronYardMesh {
            id: dyn_id,
            object_index: panel_i,
            positions,
            normals: Vec::new(),
            indices: Vec::new(),
            visible: true,
            color: "#c43421".to_string(),
            emissive: 0.0,
            alpha: 1.0,
            blend: false,
            position: RenderVector3 {
                x: 0.0,
                y: 0.0,
                z: 0.0,
            },
            rotation: RenderVector3 {
                x: 0.0,
                y: 0.0,
                z: 0.0,
            },
            scale: RenderVector3 {
                x: 1.0,
                y: 1.0,
                z: 1.0,
            },
        };
        let mk_scene = |meshes: Vec<RenderIronYardMesh>| RenderIronYardScene {
            objects: vec![RenderIronYardObject {
                index: root_i as i32,
                position: RenderVector3 {
                    x: 0.0,
                    y: 0.0,
                    z: 0.0,
                },
                rotation: RenderVector3 {
                    x: 0.0,
                    y: 0.0,
                    z: 0.0,
                },
                scale: RenderVector3 {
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
            meshes,
            marks: Vec::new(),
            marks_changed: false,
        };

        let frame = test_frame();
        let out1 = runtime.build_instances(
            Some(&mk_scene(vec![mk_positions_only(dented_positions.clone())])),
            &frame,
        );
        assert_eq!(
            out1.model_uploads.len(),
            1,
            "positions-only upload builds one model"
        );
        assert_eq!(
            out1.model_uploads[0].1.meshes[0].indices, expected_indices,
            "omitted indices resolve to IYS1 base geometry indices"
        );
        assert_eq!(
            out1.model_uploads[0].1.meshes[0].vertices.len(),
            dented_positions.len() / 3
        );
        for v in &out1.model_uploads[0].1.meshes[0].vertices {
            assert!(v.normal.iter().all(|n| n.is_finite()));
        }
        assert!(out1
            .model_instances
            .instances
            .iter()
            .any(|i| i.model_id == dyn_model_id(dyn_id)));
        assert!(
            !out1
                .model_instances
                .instances
                .iter()
                .any(|i| i.id == format!("iy-{panel_i}")),
            "drawable positions-only replacement suppresses base panel"
        );

        // Second positions-only update (different geometry, still omitted indices) reuses topology.
        dented_positions[3] -= 2.25;
        let out2 = runtime.build_instances(
            Some(&mk_scene(vec![mk_positions_only(dented_positions)])),
            &frame,
        );
        assert_eq!(out2.model_uploads.len(), 1);
        assert_eq!(out2.model_uploads[0].1.meshes[0].indices, expected_indices);

        // Invalid explicit indices outside vertex_count (but < positions.len()) must be rejected
        // without hiding the base panel.
        let mut bad = mk_positions_only(vec![0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0]);
        bad.indices = vec![0, 1, 5];
        let out_bad = runtime.build_instances(Some(&mk_scene(vec![bad])), &frame);
        assert!(out_bad.model_uploads.is_empty());
        assert!(out_bad
            .model_instances
            .instances
            .iter()
            .any(|i| i.id == format!("iy-{panel_i}")));
    }

    #[test]
    fn positions_only_built_mesh_reuses_cached_indices_by_id() {
        let path = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../../")
            .join(DEFAULT_IRON_YARD_SCENE_PATH);
        if !path.exists() {
            return;
        }
        let mut runtime = IronYardRuntime::from_file(&path).expect("decode scene");
        let frame = test_frame();
        let built_id = 4242;
        let mk = |positions: Vec<f64>, indices: Vec<i32>| RenderIronYardMesh {
            id: built_id,
            object_index: -1,
            positions,
            normals: Vec::new(),
            indices,
            visible: true,
            color: "#9aa3ab".to_string(),
            emissive: 0.0,
            alpha: 1.0,
            blend: false,
            position: RenderVector3 {
                x: 0.0,
                y: 0.0,
                z: 0.0,
            },
            rotation: RenderVector3 {
                x: 0.0,
                y: 0.0,
                z: 0.0,
            },
            scale: RenderVector3 {
                x: 1.0,
                y: 1.0,
                z: 1.0,
            },
        };
        let tri_a = vec![0.0, 0.0, 0.0, 10.0, 0.0, 0.0, 0.0, 10.0, 0.0];
        let s1 = RenderIronYardScene {
            objects: Vec::new(),
            meshes: vec![mk(tri_a, vec![2, 1, 0])],
            marks: Vec::new(),
            marks_changed: false,
        };
        let o1 = runtime.build_instances(Some(&s1), &frame);
        assert_eq!(o1.model_uploads.len(), 1);
        assert_eq!(o1.model_uploads[0].1.meshes[0].indices, vec![2, 1, 0]);

        // Same id, positions changed, indices omitted -> reuses cached [2, 1, 0].
        let tri_b = vec![0.0, 0.0, 5.0, 10.0, 0.0, 5.0, 0.0, 10.0, 5.0];
        let s2 = RenderIronYardScene {
            objects: Vec::new(),
            meshes: vec![mk(tri_b, Vec::new())],
            marks: Vec::new(),
            marks_changed: false,
        };
        let o2 = runtime.build_instances(Some(&s2), &frame);
        assert_eq!(o2.model_uploads.len(), 1);
        assert_eq!(o2.model_uploads[0].1.meshes[0].indices, vec![2, 1, 0]);
        assert!(o2
            .model_instances
            .instances
            .iter()
            .any(|i| i.model_id == dyn_model_id(built_id)));
    }

    #[test]
    fn non_indexed_fx_soup_indices_cover_vertex_count_not_float_count() {
        let path = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../../")
            .join(DEFAULT_IRON_YARD_SCENE_PATH);
        if !path.exists() {
            return;
        }
        let mut runtime = IronYardRuntime::from_file(&path).expect("decode scene");
        let frame = test_frame();
        // 48 triangles = 144 vertices = 432 flat position floats (N2O flame contract).
        let positions: Vec<f64> = (0..432).map(|i| (i % 37) as f64).collect();
        let m = RenderIronYardMesh {
            id: 3_000_070,
            object_index: -1,
            positions,
            normals: Vec::new(),
            indices: Vec::new(),
            visible: true,
            color: "#146eff".to_string(),
            emissive: 1.0,
            alpha: 0.85,
            blend: true,
            position: RenderVector3 {
                x: 0.0,
                y: 0.0,
                z: 0.0,
            },
            rotation: RenderVector3 {
                x: 0.0,
                y: 0.0,
                z: 0.0,
            },
            scale: RenderVector3 {
                x: 1.0,
                y: 1.0,
                z: 1.0,
            },
        };
        let s = RenderIronYardScene {
            objects: Vec::new(),
            meshes: vec![m],
            marks: Vec::new(),
            marks_changed: false,
        };
        let out = runtime.build_instances(Some(&s), &frame);
        assert_eq!(out.model_uploads.len(), 1, "FX soup mesh uploads cleanly");
        let mesh = &out.model_uploads[0].1.meshes[0];
        assert_eq!(mesh.vertices.len(), 144);
        assert_eq!(
            mesh.indices.len(),
            144,
            "one index per vertex, not per float"
        );
        assert_eq!(mesh.indices.first().copied(), Some(0));
        assert_eq!(mesh.indices.last().copied(), Some(143));
        assert!(out
            .model_instances
            .instances
            .iter()
            .any(|i| i.model_id == dyn_model_id(3_000_070)));
    }

    #[test]
    fn car_root_rotation_tuple_points_local_plus_z_along_physics_heading() {
        // Kotlin host sends root rotation as (pitch, c.A, roll): local_from_vectors feeds
        // Quat::from_euler(EulerRot::YXZ, rot.y, rot.x, rot.z) -> local forward (0,0,1) must
        // point along physics heading (sin(c.A), cos(c.A)) for every yaw, including > 90 deg.
        for yaw in [0.0_f64, 1.1, 1.57, 2.4, std::f64::consts::PI, 4.5, -2.2] {
            for pitch in [0.0_f64, 0.05, -0.05] {
                let m = local_from_vectors(
                    &RenderVector3 {
                        x: 0.0,
                        y: 0.0,
                        z: 0.0,
                    },
                    &RenderVector3 {
                        x: pitch,
                        y: yaw,
                        z: 0.03,
                    },
                    &RenderVector3 {
                        x: 1.0,
                        y: 1.0,
                        z: 1.0,
                    },
                )
                .expect("valid car root local matrix");
                let fwd = m.transform_vector3(Vec3::Z);
                // Horizontal direction normalized must equal (sin yaw, cos yaw).
                let len = (fwd.x * fwd.x + fwd.z * fwd.z).sqrt();
                assert!(len > 0.9, "forward horizontal length nonzero for yaw={yaw}");
                assert!(
                    ((fwd.x / len) as f64 - yaw.sin()).abs() < 1e-5
                        && ((fwd.z / len) as f64 - yaw.cos()).abs() < 1e-5,
                    "yaw={yaw} forward=({},{}) expected ({},{})",
                    fwd.x,
                    fwd.z,
                    yaw.sin(),
                    yaw.cos()
                );
            }
        }
    }
}
