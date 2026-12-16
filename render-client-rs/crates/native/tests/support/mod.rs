//! Minimal in-memory glTF/GLB fixtures for native integration tests.
//!
//! No binary asset is committed: the GLB container, buffer views and accessors
//! are generated deterministically. This is the same shape the cook CLI reads,
//! so `load_model_scene` exercises the real import → runtime path.

#![allow(dead_code)]

use serde_json::{json, Value};

pub struct Builder {
    pub bin: Vec<u8>,
    pub views: Vec<Value>,
    pub accessors: Vec<Value>,
}

impl Builder {
    pub fn new() -> Self {
        Self {
            bin: Vec::new(),
            views: Vec::new(),
            accessors: Vec::new(),
        }
    }

    pub fn push_view(&mut self, bytes: &[u8], target: Option<u32>) -> usize {
        while !self.bin.len().is_multiple_of(4) {
            self.bin.push(0);
        }
        let offset = self.bin.len();
        self.bin.extend_from_slice(bytes);
        let mut view = json!({
            "buffer": 0,
            "byteOffset": offset,
            "byteLength": bytes.len(),
        });
        if let Some(target) = target {
            view["target"] = json!(target);
        }
        self.views.push(view);
        self.views.len() - 1
    }

    pub fn push_f32_view(&mut self, values: &[f32], target: Option<u32>) -> usize {
        let mut bytes = Vec::with_capacity(values.len() * 4);
        for value in values {
            bytes.extend_from_slice(&value.to_le_bytes());
        }
        self.push_view(&bytes, target)
    }

    pub fn push_u16_view(&mut self, values: &[u16], target: Option<u32>) -> usize {
        let mut bytes = Vec::with_capacity(values.len() * 2);
        for value in values {
            bytes.extend_from_slice(&value.to_le_bytes());
        }
        self.push_view(&bytes, target)
    }

    pub fn accessor(
        &mut self,
        view: usize,
        component_type: u32,
        count: usize,
        kind: &str,
        min: Option<Value>,
        max: Option<Value>,
    ) -> usize {
        let mut accessor = json!({
            "bufferView": view,
            "componentType": component_type,
            "count": count,
            "type": kind,
        });
        if let Some(min) = min {
            accessor["min"] = min;
        }
        if let Some(max) = max {
            accessor["max"] = max;
        }
        self.accessors.push(accessor);
        self.accessors.len() - 1
    }
}

pub fn glb(json: &str, bin: &[u8]) -> Vec<u8> {
    let mut json_bytes = json.as_bytes().to_vec();
    while !json_bytes.len().is_multiple_of(4) {
        json_bytes.push(b' ');
    }
    let mut bin_bytes = bin.to_vec();
    while !bin_bytes.len().is_multiple_of(4) {
        bin_bytes.push(0);
    }
    let total = 12 + 8 + json_bytes.len() + 8 + bin_bytes.len();
    let mut out = Vec::with_capacity(total);
    out.extend_from_slice(b"glTF");
    out.extend_from_slice(&2u32.to_le_bytes());
    out.extend_from_slice(&(total as u32).to_le_bytes());
    out.extend_from_slice(&(json_bytes.len() as u32).to_le_bytes());
    out.extend_from_slice(&0x4E4F_534Au32.to_le_bytes());
    out.extend_from_slice(&json_bytes);
    out.extend_from_slice(&(bin_bytes.len() as u32).to_le_bytes());
    out.extend_from_slice(&0x004E_4942u32.to_le_bytes());
    out.extend_from_slice(&bin_bytes);
    out
}

/// Shared skinned-triangle geometry: one skinned triangle, two joints
/// (`root`, `hand`) and identity inverse bind matrices. Returns the accessor
/// indices referenced by the fixture JSON.
struct SkinnedGeometry {
    position: usize,
    normal: usize,
    uv: usize,
    joint: usize,
    weight: usize,
    index: usize,
    inverse_bind: usize,
}

fn skinned_geometry(builder: &mut Builder) -> SkinnedGeometry {
    let positions = [0.0f32, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0];
    let normals = [0.0f32, 0.0, 1.0, 0.0, 0.0, 1.0, 0.0, 0.0, 1.0];
    let uvs = [0.0f32, 0.0, 1.0, 0.0, 0.0, 1.0];
    let joints = [0u16, 1, 0, 0, 0, 1, 0, 0, 1, 0, 0, 0];
    let weights = [
        0.5f32, 0.5, 0.0, 0.0, 0.5, 0.5, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0,
    ];
    let indices = [0u16, 1, 2];
    let mut identity = Vec::new();
    for _ in 0..2 {
        identity.extend_from_slice(&[
            1.0f32, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0,
        ]);
    }

    let position_view = builder.push_f32_view(&positions, Some(34962));
    let normal_view = builder.push_f32_view(&normals, Some(34962));
    let uv_view = builder.push_f32_view(&uvs, Some(34962));
    let joint_view = builder.push_u16_view(&joints, Some(34962));
    let weight_view = builder.push_f32_view(&weights, Some(34962));
    let index_view = builder.push_u16_view(&indices, Some(34963));
    let ibm_view = builder.push_f32_view(&identity, None);

    SkinnedGeometry {
        position: builder.accessor(
            position_view,
            5126,
            3,
            "VEC3",
            Some(json!([0.0, 0.0, 0.0])),
            Some(json!([1.0, 1.0, 0.0])),
        ),
        normal: builder.accessor(normal_view, 5126, 3, "VEC3", None, None),
        uv: builder.accessor(uv_view, 5126, 3, "VEC2", None, None),
        joint: builder.accessor(joint_view, 5123, 3, "VEC4", None, None),
        weight: builder.accessor(weight_view, 5126, 3, "VEC4", None, None),
        index: builder.accessor(index_view, 5123, 3, "SCALAR", None, None),
        inverse_bind: builder.accessor(ibm_view, 5126, 2, "MAT4", None, None),
    }
}

/// Shared material/mesh/skin/node sections of the skinned fixtures:
/// `hero` (skinned mesh) → `root` → `hand`, two-joint rig.
fn skinned_parts(geo: &SkinnedGeometry) -> Value {
    json!({
        "materials": [{
            "name": "skin-mat",
            "pbrMetallicRoughness": {
                "baseColorFactor": [0.8, 0.6, 0.4, 1.0],
                "metallicFactor": 0.1,
                "roughnessFactor": 0.6
            },
            "alphaMode": "OPAQUE",
            "doubleSided": true
        }],
        "meshes": [{
            "name": "hero-mesh",
            "primitives": [{
                "attributes": {
                    "POSITION": geo.position,
                    "NORMAL": geo.normal,
                    "TEXCOORD_0": geo.uv,
                    "JOINTS_0": geo.joint,
                    "WEIGHTS_0": geo.weight
                },
                "indices": geo.index,
                "material": 0,
                "mode": 4
            }]
        }],
        "skins": [{
            "name": "rig",
            "joints": [1, 2],
            "skeleton": 1,
            "inverseBindMatrices": geo.inverse_bind
        }],
        "nodes": [
            { "name": "hero", "mesh": 0, "skin": 0, "children": [1] },
            { "name": "root", "children": [2] },
            { "name": "hand" }
        ],
        "scenes": [{ "nodes": [0] }],
        "scene": 0
    })
}

/// Copy the shared sections into a root object.
fn attach_skinned_parts(root: &mut Value, parts: &Value) {
    for key in ["materials", "meshes", "skins", "nodes", "scenes", "scene"] {
        root[key] = parts[key].clone();
    }
}

/// Encode a deterministic 2x2 RGBA PNG with distinct texels per corner.
pub fn png_2x2() -> Vec<u8> {
    let pixels = [
        255u8, 0, 0, 255, 0, 255, 0, 255, 0, 0, 255, 255, 255, 255, 0, 128,
    ];
    let mut bytes = Vec::new();
    {
        let mut encoder = png::Encoder::new(&mut bytes, 2, 2);
        encoder.set_color(png::ColorType::Rgba);
        encoder.set_depth(png::BitDepth::Eight);
        let mut writer = encoder.write_header().expect("PNG header");
        writer.write_image_data(&pixels).expect("PNG image data");
    }
    bytes
}

/// Skinned triangle with a full-PBR material: two embedded PNG textures shared
/// across the five slots (texture 0 = base colour + emissive, texture 1 =
/// normal + metallic-roughness + occlusion), `normalTexture.scale`,
/// `occlusionTexture.strength`, double-sided rendering and the requested alpha
/// mode.
fn textured_skinned_glb_with(alpha_mode: &str, alpha_cutoff: Option<f32>) -> Vec<u8> {
    let mut builder = Builder::new();
    let geo = skinned_geometry(&mut builder);
    let png = png_2x2();
    let albedo_view = builder.push_view(&png, None);
    let orm_view = builder.push_view(&png, None);
    let mut material = json!({
        "name": "skin-pbr",
        "pbrMetallicRoughness": {
            "baseColorFactor": [0.8, 0.6, 0.4, 1.0],
            "baseColorTexture": { "index": 0, "texCoord": 0 },
            "metallicFactor": 0.1,
            "roughnessFactor": 0.6,
            "metallicRoughnessTexture": { "index": 1, "texCoord": 0 }
        },
        "normalTexture": { "index": 1, "texCoord": 0, "scale": 0.5 },
        "occlusionTexture": { "index": 1, "texCoord": 0, "strength": 0.4 },
        "emissiveFactor": [0.1, 0.2, 0.3],
        "emissiveTexture": { "index": 0, "texCoord": 0 },
        "alphaMode": alpha_mode,
        "doubleSided": true
    });
    if let Some(cutoff) = alpha_cutoff {
        material["alphaCutoff"] = json!(cutoff);
    }

    let parts = json!({
        "images": [
            { "name": "albedo", "bufferView": albedo_view, "mimeType": "image/png" },
            { "name": "orm", "bufferView": orm_view, "mimeType": "image/png" }
        ],
        "samplers": [{
            "magFilter": 9729,
            "minFilter": 9987,
            "wrapS": 33071,
            "wrapT": 33648
        }],
        "textures": [
            { "name": "albedo-texture", "sampler": 0, "source": 0 },
            { "name": "orm-texture", "sampler": 0, "source": 1 }
        ],
        "materials": [material],
        "meshes": [{
            "name": "hero-mesh",
            "primitives": [{
                "attributes": {
                    "POSITION": geo.position,
                    "NORMAL": geo.normal,
                    "TEXCOORD_0": geo.uv,
                    "JOINTS_0": geo.joint,
                    "WEIGHTS_0": geo.weight
                },
                "indices": geo.index,
                "material": 0,
                "mode": 4
            }]
        }],
        "skins": [{
            "name": "rig",
            "joints": [1, 2],
            "skeleton": 1,
            "inverseBindMatrices": geo.inverse_bind
        }],
        "nodes": [
            { "name": "hero", "mesh": 0, "skin": 0, "children": [1] },
            { "name": "root", "children": [2] },
            { "name": "hand" }
        ],
        "scenes": [{ "nodes": [0] }],
        "scene": 0
    });
    let mut root = json!({
        "asset": {
            "version": "2.0",
            "generator": "oncraft-native-textured-skinned-fixture"
        },
        "buffers": [{ "byteLength": builder.bin.len() }],
        "bufferViews": builder.views,
        "accessors": builder.accessors
    });
    for (key, value) in parts.as_object().expect("parts object") {
        root[key] = value.clone();
    }
    let json = serde_json::to_string(&root).expect("fixture JSON");
    glb(&json, &builder.bin)
}

/// Textured alpha-masked skinned triangle (`MASK`, cutoff 0.3).
pub fn textured_skinned_glb() -> Vec<u8> {
    textured_skinned_glb_with("MASK", Some(0.3))
}

/// Textured alpha-blended skinned triangle (`BLEND`).
pub fn blend_skinned_glb() -> Vec<u8> {
    textured_skinned_glb_with("BLEND", None)
}

/// A two-joint skinned triangle with one `wave` clip.
///
/// The clip translates `hand` by 0.5 on Y, so the posed hand world matrix and
/// the skinned palette both change with time. No textures, so the fixture
/// needs no sidecar blobs.
pub fn skinned_glb() -> Vec<u8> {
    let mut builder = Builder::new();
    let geo = skinned_geometry(&mut builder);
    let times = [0.0f32, 1.0];
    let translations = [0.0f32, 0.0, 0.0, 0.0, 0.5, 0.0];

    let time_view = builder.push_f32_view(&times, None);
    let translation_view = builder.push_f32_view(&translations, None);
    let time = builder.accessor(
        time_view,
        5126,
        2,
        "SCALAR",
        Some(json!([0.0])),
        Some(json!([1.0])),
    );
    let translation = builder.accessor(translation_view, 5126, 2, "VEC3", None, None);

    let mut root = json!({
        "asset": {
            "version": "2.0",
            "generator": "oncraft-native-skinned-fixture"
        },
        "buffers": [{ "byteLength": builder.bin.len() }],
        "bufferViews": builder.views,
        "accessors": builder.accessors,
        "animations": [{
            "name": "wave",
            "samplers": [{
                "input": time,
                "output": translation,
                "interpolation": "LINEAR"
            }],
            "channels": [{
                "sampler": 0,
                "target": { "node": 2, "path": "translation" }
            }]
        }]
    });
    attach_skinned_parts(&mut root, &skinned_parts(&geo));
    let json = serde_json::to_string(&root).expect("fixture JSON");
    glb(&json, &builder.bin)
}

/// A three-clip skinned fixture for the animation demo: `wave` translates the
/// hand, `jump` lifts the whole rig and `spin` rotates the hand 180° about Y.
///
/// Node layout matches [`skinned_glb`]. The mix exercises name/index clip
/// resolution, cycling and rotation sampling in a single file; no textures, so
/// the fixture needs no sidecar blobs.
pub fn multi_clip_skinned_glb() -> Vec<u8> {
    let mut builder = Builder::new();
    let geo = skinned_geometry(&mut builder);

    let wave_times = [0.0f32, 1.0];
    let wave_trans = [0.0f32, 0.0, 0.0, 0.0, 0.5, 0.0];
    let jump_times = [0.0f32, 0.6, 1.2];
    let jump_trans = [0.0f32, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0];
    let spin_times = [0.0f32, 2.0];
    let spin_quat = [0.0f32, 0.0, 0.0, 1.0, 0.0, 1.0, 0.0, 0.0];

    let wave_time_view = builder.push_f32_view(&wave_times, None);
    let wave_trans_view = builder.push_f32_view(&wave_trans, None);
    let jump_time_view = builder.push_f32_view(&jump_times, None);
    let jump_trans_view = builder.push_f32_view(&jump_trans, None);
    let spin_time_view = builder.push_f32_view(&spin_times, None);
    let spin_quat_view = builder.push_f32_view(&spin_quat, None);

    let wave_time = builder.accessor(wave_time_view, 5126, 2, "SCALAR", None, None);
    let wave_trans = builder.accessor(wave_trans_view, 5126, 2, "VEC3", None, None);
    let jump_time = builder.accessor(jump_time_view, 5126, 3, "SCALAR", None, None);
    let jump_trans = builder.accessor(jump_trans_view, 5126, 3, "VEC3", None, None);
    let spin_time = builder.accessor(spin_time_view, 5126, 2, "SCALAR", None, None);
    let spin_quat = builder.accessor(spin_quat_view, 5126, 2, "VEC4", None, None);

    let mut root = json!({
        "asset": {
            "version": "2.0",
            "generator": "oncraft-native-multiclip-fixture"
        },
        "buffers": [{ "byteLength": builder.bin.len() }],
        "bufferViews": builder.views,
        "accessors": builder.accessors,
        "animations": [
            {
                "name": "wave",
                "samplers": [{
                    "input": wave_time,
                    "output": wave_trans,
                    "interpolation": "LINEAR"
                }],
                "channels": [{
                    "sampler": 0,
                    "target": { "node": 2, "path": "translation" }
                }]
            },
            {
                "name": "jump",
                "samplers": [{
                    "input": jump_time,
                    "output": jump_trans,
                    "interpolation": "LINEAR"
                }],
                "channels": [{
                    "sampler": 0,
                    "target": { "node": 1, "path": "translation" }
                }]
            },
            {
                "name": "spin",
                "samplers": [{
                    "input": spin_time,
                    "output": spin_quat,
                    "interpolation": "LINEAR"
                }],
                "channels": [{
                    "sampler": 0,
                    "target": { "node": 2, "path": "rotation" }
                }]
            }
        ]
    });
    attach_skinned_parts(&mut root, &skinned_parts(&geo));
    let json = serde_json::to_string(&root).expect("fixture JSON");
    glb(&json, &builder.bin)
}
