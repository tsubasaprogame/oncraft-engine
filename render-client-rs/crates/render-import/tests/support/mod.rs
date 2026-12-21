//! Minimal glTF/GLB fixtures built in memory. No external asset files are
//! committed; every buffer, PNG and KTX2 header is generated here.

#![allow(dead_code)]

use std::io::Cursor;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};

use serde_json::{json, Value};

pub const KTX2_IDENTIFIER: [u8; 12] = [
    0xAB, 0x4B, 0x54, 0x58, 0x20, 0x32, 0x30, 0xBB, 0x0D, 0x0A, 0x1A, 0x0A,
];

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

    pub fn push_u32_view(&mut self, values: &[u32], target: Option<u32>) -> usize {
        let mut bytes = Vec::with_capacity(values.len() * 4);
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

pub fn minimal_json(reverse: bool) -> String {
    let asset = r#""asset":{"version":"2.0","generator":"fixture"}"#;
    let buffers = r#""buffers":[{"byteLength":42}]"#;
    let views = r#""bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":36,"target":34962},{"buffer":0,"byteOffset":36,"byteLength":6,"target":34963}]"#;
    let accessors = r#""accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3","min":[0,0,0],"max":[1,1,0]},{"bufferView":1,"componentType":5123,"count":3,"type":"SCALAR"}]"#;
    let meshes = r#""meshes":[{"name":"triangle","primitives":[{"attributes":{"POSITION":0},"indices":1,"mode":4}]}]"#;
    let nodes = r#""nodes":[{"name":"node","mesh":0}]"#;
    let scenes = r#""scenes":[{"nodes":[0]}],"scene":0"#;
    if reverse {
        format!("{{{scenes},{nodes},{meshes},{accessors},{views},{buffers},{asset}}}")
    } else {
        format!("{{{asset},{buffers},{views},{accessors},{meshes},{nodes},{scenes}}}")
    }
}

pub fn minimal_bin() -> Vec<u8> {
    let mut bin = Vec::new();
    for value in [0.0f32, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0] {
        bin.extend_from_slice(&value.to_le_bytes());
    }
    for value in [0u16, 1, 2] {
        bin.extend_from_slice(&value.to_le_bytes());
    }
    bin
}

pub fn minimal_glb() -> Vec<u8> {
    glb(&minimal_json(false), &minimal_bin())
}

pub fn minimal_glb_reversed() -> Vec<u8> {
    glb(&minimal_json(true), &minimal_bin())
}

/// Minimal triangle with an optional `KHR_materials_transmission` material.
pub fn transmission_glb() -> Vec<u8> {
    let json = r#"{
      "asset":{"version":"2.0","generator":"fixture"},
      "extensionsUsed":["KHR_materials_transmission"],
      "buffers":[{"byteLength":42}],
      "bufferViews":[
        {"buffer":0,"byteOffset":0,"byteLength":36,"target":34962},
        {"buffer":0,"byteOffset":36,"byteLength":6,"target":34963}
      ],
      "accessors":[
        {"bufferView":0,"componentType":5126,"count":3,"type":"VEC3","min":[0,0,0],"max":[1,1,0]},
        {"bufferView":1,"componentType":5123,"count":3,"type":"SCALAR"}
      ],
      "materials":[{
        "name":"glass",
        "pbrMetallicRoughness":{"baseColorFactor":[0.8,0.9,1.0,1.0],"metallicFactor":0.0,"roughnessFactor":0.1},
        "alphaMode":"OPAQUE",
        "extensions":{"KHR_materials_transmission":{"transmissionFactor":0.6}}
      }],
      "meshes":[{"name":"triangle","primitives":[{"attributes":{"POSITION":0},"indices":1,"material":0,"mode":4}]}],
      "nodes":[{"name":"node","mesh":0}],
      "scenes":[{"nodes":[0]}],
      "scene":0
    }"#;
    glb(json, &minimal_bin())
}

/// Minimal triangle with an `ONCRAFT_materials_foliage` material.
pub fn foliage_glb() -> Vec<u8> {
    let json = r#"{
      "asset":{"version":"2.0","generator":"fixture"},
      "extensionsUsed":["ONCRAFT_materials_foliage"],
      "buffers":[{"byteLength":42}],
      "bufferViews":[
        {"buffer":0,"byteOffset":0,"byteLength":36,"target":34962},
        {"buffer":0,"byteOffset":36,"byteLength":6,"target":34963}
      ],
      "accessors":[
        {"bufferView":0,"componentType":5126,"count":3,"type":"VEC3","min":[0,0,0],"max":[1,1,0]},
        {"bufferView":1,"componentType":5123,"count":3,"type":"SCALAR"}
      ],
      "materials":[{
        "name":"grass",
        "pbrMetallicRoughness":{"baseColorFactor":[0.2,0.8,0.1,1.0],"metallicFactor":0.0,"roughnessFactor":0.4},
        "alphaMode":"MASK",
        "doubleSided":false,
        "extensions":{"ONCRAFT_materials_foliage":{}}
      }],
      "meshes":[{"name":"billboard","primitives":[{"attributes":{"POSITION":0},"indices":1,"material":0,"mode":4}]}],
      "nodes":[{"name":"node","mesh":0}],
      "scenes":[{"nodes":[0]}],
      "scene":0
    }"#;
    glb(json, &minimal_bin())
}

pub fn png_2x2() -> Vec<u8> {
    let pixels = vec![
        255, 0, 0, 255, 0, 255, 0, 255, 0, 0, 255, 255, 255, 255, 0, 255,
    ];
    let image = image::RgbaImage::from_raw(2, 2, pixels).expect("2x2 RGBA");
    let mut bytes = Vec::new();
    image::DynamicImage::ImageRgba8(image)
        .write_to(&mut Cursor::new(&mut bytes), image::ImageFormat::Png)
        .expect("encode PNG");
    bytes
}

/// Deterministic RGBA gradient PNG of an arbitrary size.
pub fn png_rgba(width: u32, height: u32) -> Vec<u8> {
    let mut pixels = Vec::with_capacity(width as usize * height as usize * 4);
    for y in 0..height {
        for x in 0..width {
            pixels.extend_from_slice(&[
                (x * 255 / width.max(1)) as u8,
                (y * 255 / height.max(1)) as u8,
                128,
                255,
            ]);
        }
    }
    let image = image::RgbaImage::from_raw(width, height, pixels).expect("RGBA image");
    let mut bytes = Vec::new();
    image::DynamicImage::ImageRgba8(image)
        .write_to(&mut Cursor::new(&mut bytes), image::ImageFormat::Png)
        .expect("encode PNG");
    bytes
}

pub fn jpeg_2x2() -> Vec<u8> {
    let pixels = vec![255, 0, 0, 0, 255, 0, 0, 0, 255, 255, 255, 0];
    let image = image::RgbImage::from_raw(2, 2, pixels).expect("2x2 RGB");
    let mut bytes = Vec::new();
    image::DynamicImage::ImageRgb8(image)
        .write_to(&mut Cursor::new(&mut bytes), image::ImageFormat::Jpeg)
        .expect("encode JPEG");
    bytes
}

pub fn webp_2x2() -> Vec<u8> {
    let pixels = vec![
        255, 0, 0, 255, 0, 255, 0, 255, 0, 0, 255, 255, 255, 255, 0, 255,
    ];
    let image = image::RgbaImage::from_raw(2, 2, pixels).expect("2x2 RGBA");
    let mut bytes = Vec::new();
    image::DynamicImage::ImageRgba8(image)
        .write_to(&mut Cursor::new(&mut bytes), image::ImageFormat::WebP)
        .expect("encode WebP");
    bytes
}

/// Triangle with material, PNG texture, skin, animation, camera and light.
pub fn full_glb() -> Vec<u8> {
    full_glb_with_material(json!({}))
}

/// `full_glb` with extra top-level fields merged into material 0.
pub fn full_glb_with_material(extra: serde_json::Value) -> Vec<u8> {
    let mut builder = Builder::new();
    let positions = [0.0f32, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0];
    let normals = [0.0f32, 0.0, 1.0, 0.0, 0.0, 1.0, 0.0, 0.0, 1.0];
    let tangents = [
        1.0f32, 0.0, 0.0, 1.0, 1.0, 0.0, 0.0, 1.0, 1.0, 0.0, 0.0, 1.0,
    ];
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
    let times = [0.0f32, 1.0];
    let translations = [0.0f32, 0.0, 0.0, 0.0, 1.0, 0.0];

    let position_view = builder.push_f32_view(&positions, Some(34962));
    let normal_view = builder.push_f32_view(&normals, Some(34962));
    let tangent_view = builder.push_f32_view(&tangents, Some(34962));
    let uv_view = builder.push_f32_view(&uvs, Some(34962));
    let joint_view = builder.push_u16_view(&joints, Some(34962));
    let weight_view = builder.push_f32_view(&weights, Some(34962));
    let index_view = builder.push_u16_view(&indices, Some(34963));
    let ibm_view = builder.push_f32_view(&identity, None);
    let time_view = builder.push_f32_view(&times, None);
    let translation_view = builder.push_f32_view(&translations, None);
    let png = png_2x2();
    let image_view = builder.push_view(&png, None);

    let position = builder.accessor(
        position_view,
        5126,
        3,
        "VEC3",
        Some(json!([0.0, 0.0, 0.0])),
        Some(json!([1.0, 1.0, 0.0])),
    );
    let normal = builder.accessor(normal_view, 5126, 3, "VEC3", None, None);
    let tangent = builder.accessor(tangent_view, 5126, 3, "VEC4", None, None);
    let uv = builder.accessor(uv_view, 5126, 3, "VEC2", None, None);
    let joint = builder.accessor(joint_view, 5123, 3, "VEC4", None, None);
    let weight = builder.accessor(weight_view, 5126, 3, "VEC4", None, None);
    let index = builder.accessor(index_view, 5123, 3, "SCALAR", None, None);
    let ibm = builder.accessor(ibm_view, 5126, 2, "MAT4", None, None);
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
            "generator": "oncraft-fixture",
            "copyright": "test"
        },
        "extensionsUsed": ["KHR_lights_punctual", "KHR_materials_emissive_strength"],
        "buffers": [{ "byteLength": builder.bin.len() }],
        "bufferViews": builder.views,
        "accessors": builder.accessors,
        "images": [{ "name": "checker", "bufferView": image_view, "mimeType": "image/png" }],
        "samplers": [{ "magFilter": 9729, "minFilter": 9987, "wrapS": 33071, "wrapT": 33648 }],
        "textures": [{ "name": "checker-texture", "sampler": 0, "source": 0 }],
        "materials": [{
            "name": "mat",
            "pbrMetallicRoughness": {
                "baseColorFactor": [0.8, 0.7, 0.6, 1.0],
                "baseColorTexture": { "index": 0, "texCoord": 0 },
                "metallicFactor": 0.25,
                "roughnessFactor": 0.75
            },
            "emissiveFactor": [0.1, 0.2, 0.3],
            "alphaMode": "MASK",
            "alphaCutoff": 0.4,
            "doubleSided": true,
            "extensions": {
                "KHR_materials_emissive_strength": { "emissiveStrength": 2.0 }
            }
        }],
        "meshes": [{
            "name": "skinned-triangle",
            "primitives": [{
                "attributes": {
                    "POSITION": position,
                    "NORMAL": normal,
                    "TANGENT": tangent,
                    "TEXCOORD_0": uv,
                    "JOINTS_0": joint,
                    "WEIGHTS_0": weight
                },
                "indices": index,
                "material": 0,
                "mode": 4
            }]
        }],
        "skins": [{
            "name": "skin",
            "joints": [1, 2],
            "skeleton": 1,
            "inverseBindMatrices": ibm
        }],
        "animations": [{
            "name": "bob",
            "samplers": [{
                "input": time,
                "output": translation,
                "interpolation": "LINEAR"
            }],
            "channels": [{
                "sampler": 0,
                "target": { "node": 0, "path": "translation" }
            }]
        }],
        "cameras": [{
            "name": "camera",
            "type": "perspective",
            "perspective": {
                "yfov": 0.8,
                "znear": 0.1,
                "zfar": 100.0,
                "aspectRatio": 1.5
            }
        }],
        "nodes": [
            {
                "name": "root",
                "translation": [1.0, 2.0, 3.0],
                "rotation": [0.0, 0.0, 0.0, 1.0],
                "scale": [1.0, 1.0, 1.0],
                "mesh": 0,
                "skin": 0,
                "children": [1]
            },
            { "name": "joint0", "children": [2], "camera": 0 },
            {
                "name": "joint1",
                "extensions": {
                    "KHR_lights_punctual": { "light": 0 }
                }
            }
        ],
        "scenes": [{ "nodes": [0] }],
        "scene": 0,
        "extensions": {
            "KHR_lights_punctual": {
                "lights": [{
                    "type": "point",
                    "name": "lamp",
                    "color": [1.0, 0.5, 0.25],
                    "intensity": 2.0,
                    "range": 10.0
                }]
            }
        }
    });
    if let Some(extra) = extra.as_object() {
        for (key, value) in extra {
            root["materials"][0][key] = value.clone();
        }
    }
    let json = serde_json::to_string(&root).expect("fixture JSON");
    glb(&json, &builder.bin)
}

/// Indexed grid: 25 vertices, 32 triangles, with normals, tangents and UVs.
pub fn grid_glb() -> Vec<u8> {
    let mut builder = Builder::new();
    let n = 4usize;
    let mut positions = Vec::new();
    let mut normals = Vec::new();
    let mut tangents = Vec::new();
    let mut uvs = Vec::new();
    for y in 0..=n {
        for x in 0..=n {
            positions.extend_from_slice(&[x as f32, y as f32, 0.0]);
            normals.extend_from_slice(&[0.0, 0.0, 1.0]);
            tangents.extend_from_slice(&[1.0, 0.0, 0.0, 1.0]);
            uvs.extend_from_slice(&[x as f32 / n as f32, y as f32 / n as f32]);
        }
    }
    let mut indices = Vec::new();
    for y in 0..n {
        for x in 0..n {
            let a = (y * (n + 1) + x) as u16;
            let b = a + 1;
            let c = a + (n as u16 + 1);
            let d = c + 1;
            indices.extend_from_slice(&[a, b, c, b, d, c]);
        }
    }
    let position_view = builder.push_f32_view(&positions, Some(34962));
    let normal_view = builder.push_f32_view(&normals, Some(34962));
    let tangent_view = builder.push_f32_view(&tangents, Some(34962));
    let uv_view = builder.push_f32_view(&uvs, Some(34962));
    let index_view = builder.push_u16_view(&indices, Some(34963));
    let position = builder.accessor(
        position_view,
        5126,
        (n + 1) * (n + 1),
        "VEC3",
        Some(json!([0.0, 0.0, 0.0])),
        Some(json!([4.0, 4.0, 0.0])),
    );
    let normal = builder.accessor(normal_view, 5126, (n + 1) * (n + 1), "VEC3", None, None);
    let tangent = builder.accessor(tangent_view, 5126, (n + 1) * (n + 1), "VEC4", None, None);
    let uv = builder.accessor(uv_view, 5126, (n + 1) * (n + 1), "VEC2", None, None);
    let index = builder.accessor(index_view, 5123, indices.len(), "SCALAR", None, None);
    let root = json!({
        "asset": { "version": "2.0", "generator": "oncraft-fixture" },
        "buffers": [{ "byteLength": builder.bin.len() }],
        "bufferViews": builder.views,
        "accessors": builder.accessors,
        "meshes": [{
            "name": "grid",
            "primitives": [{
                "attributes": {
                    "POSITION": position,
                    "NORMAL": normal,
                    "TANGENT": tangent,
                    "TEXCOORD_0": uv
                },
                "indices": index,
                "mode": 4
            }]
        }],
        "nodes": [{ "name": "grid", "mesh": 0 }],
        "scenes": [{ "nodes": [0] }],
        "scene": 0
    });
    let json = serde_json::to_string(&root).expect("grid JSON");
    glb(&json, &builder.bin)
}

/// Texture-only GLB with a KHR_texture_basisu KTX2 image (pass-through).
pub fn ktx2_glb() -> Vec<u8> {
    let mut builder = Builder::new();
    let mut ktx = vec![0u8; 48];
    ktx[..12].copy_from_slice(&KTX2_IDENTIFIER);
    ktx[20..24].copy_from_slice(&4u32.to_le_bytes());
    ktx[24..28].copy_from_slice(&2u32.to_le_bytes());
    let image_view = builder.push_view(&ktx, None);
    let positions = [0.0f32, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0];
    let indices = [0u16, 1, 2];
    let position_view = builder.push_f32_view(&positions, Some(34962));
    let index_view = builder.push_u16_view(&indices, Some(34963));
    let position = builder.accessor(
        position_view,
        5126,
        3,
        "VEC3",
        Some(json!([0.0, 0.0, 0.0])),
        Some(json!([1.0, 1.0, 0.0])),
    );
    let index = builder.accessor(index_view, 5123, 3, "SCALAR", None, None);
    let root = json!({
        "asset": { "version": "2.0", "generator": "oncraft-fixture" },
        "extensionsUsed": ["KHR_texture_basisu"],
        "extensionsRequired": ["KHR_texture_basisu"],
        "buffers": [{ "byteLength": builder.bin.len() }],
        "bufferViews": builder.views,
        "accessors": builder.accessors,
        "images": [{ "name": "ktx", "bufferView": image_view, "mimeType": "image/ktx2" }],
        "textures": [{
            "name": "ktx-texture",
            "extensions": { "KHR_texture_basisu": { "source": 0 } }
        }],
        "materials": [{
            "pbrMetallicRoughness": {
                "baseColorTexture": { "index": 0 }
            }
        }],
        "meshes": [{
            "primitives": [{
                "attributes": { "POSITION": position },
                "indices": index,
                "material": 0,
                "mode": 4
            }]
        }],
        "nodes": [{ "mesh": 0 }],
        "scenes": [{ "nodes": [0] }],
        "scene": 0
    });
    let json = serde_json::to_string(&root).expect("ktx JSON");
    glb(&json, &builder.bin)
}

pub fn external_gltf_files() -> (String, Vec<u8>, Vec<u8>) {
    let bin = minimal_bin();
    let png = png_2x2();
    let json = json!({
        "asset": { "version": "2.0", "generator": "external-fixture" },
        "buffers": [{ "uri": "data.bin", "byteLength": bin.len() }],
        "bufferViews": [
            { "buffer": 0, "byteOffset": 0, "byteLength": 36, "target": 34962 },
            { "buffer": 0, "byteOffset": 36, "byteLength": 6, "target": 34963 }
        ],
        "accessors": [
            {
                "bufferView": 0,
                "componentType": 5126,
                "count": 3,
                "type": "VEC3",
                "min": [0, 0, 0],
                "max": [1, 1, 0]
            },
            { "bufferView": 1, "componentType": 5123, "count": 3, "type": "SCALAR" }
        ],
        "images": [{ "uri": "textures/tex.png" }],
        "textures": [{ "source": 0 }],
        "materials": [{ "pbrMetallicRoughness": { "baseColorTexture": { "index": 0 } } }],
        "meshes": [{
            "primitives": [{
                "attributes": { "POSITION": 0 },
                "indices": 1,
                "material": 0,
                "mode": 4
            }]
        }],
        "nodes": [{ "mesh": 0 }],
        "scenes": [{ "nodes": [0] }],
        "scene": 0
    });
    (
        serde_json::to_string(&json).expect("external JSON"),
        bin,
        png,
    )
}

pub fn temp_dir(label: &str) -> TempDir {
    static NEXT: AtomicU64 = AtomicU64::new(0);
    let id = NEXT.fetch_add(1, Ordering::Relaxed);
    let path = std::env::temp_dir().join(format!(
        "oncraft-gltf-import-{label}-{}-{id}",
        std::process::id()
    ));
    let _ = std::fs::remove_dir_all(&path);
    std::fs::create_dir_all(&path).expect("create temp dir");
    TempDir { path }
}

pub struct TempDir {
    pub path: PathBuf,
}

impl TempDir {
    pub fn write(&self, relative: &str, bytes: &[u8]) -> PathBuf {
        let path = self.path.join(relative);
        if let Some(parent) = path.parent() {
            std::fs::create_dir_all(parent).expect("create temp parent");
        }
        std::fs::write(&path, bytes).expect("write temp file");
        path
    }

    pub fn join(&self, relative: &str) -> PathBuf {
        self.path.join(relative)
    }
}

impl Drop for TempDir {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.path);
    }
}

pub fn path_str(path: &Path) -> String {
    path.to_string_lossy().into_owned()
}
