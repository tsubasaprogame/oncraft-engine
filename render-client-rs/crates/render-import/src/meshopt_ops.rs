//! Deterministic meshoptimizer passes and LOD simplification.
//!
//! All attributes live in one POD vertex record so a single
//! `optimize_vertex_fetch` call reorders positions, normals, tangents, UVs,
//! colors and skin data together. Nothing is dropped silently: unsupported
//! attribute set counts fail before this module is called.

use crate::error::ImportError;
use crate::schema::{ImportedBounds, ImportedGeometry, ImportedLod};

pub(crate) const MAX_UV_SETS: usize = 4;
pub(crate) const MAX_COLOR_SETS: usize = 2;
pub(crate) const LOD_TARGET_ERROR: f32 = 0.01;

#[derive(Debug, Clone, Copy, Default)]
pub(crate) struct WideVertex {
    position: [f32; 3],
    normal: [f32; 3],
    tangent: [f32; 4],
    uv0: [f32; 2],
    uv1: [f32; 2],
    uv2: [f32; 2],
    uv3: [f32; 2],
    color0: [f32; 4],
    color1: [f32; 4],
    joints: [u16; 4],
    weights: [f32; 4],
}

impl meshopt::DecodePosition for WideVertex {
    fn decode_position(&self) -> [f32; 3] {
        self.position
    }
}

#[derive(Debug, Clone, Copy)]
struct AttributeLayout {
    normals: bool,
    tangents: bool,
    uv_sets: usize,
    color_sets: usize,
    joints: bool,
    weights: bool,
}

impl AttributeLayout {
    fn of(geometry: &ImportedGeometry) -> Self {
        Self {
            normals: geometry.normals.is_some(),
            tangents: geometry.tangents.is_some(),
            uv_sets: geometry.uv_sets.len(),
            color_sets: geometry.color_sets.len(),
            joints: geometry.joints.is_some(),
            weights: geometry.weights.is_some(),
        }
    }
}

fn to_wide(geometry: &ImportedGeometry) -> Result<(Vec<WideVertex>, AttributeLayout), ImportError> {
    let layout = AttributeLayout::of(geometry);
    if layout.uv_sets > MAX_UV_SETS {
        return Err(ImportError::Invalid(format!(
            "{} UV sets exceed the supported maximum of {MAX_UV_SETS}",
            layout.uv_sets
        )));
    }
    if layout.color_sets > MAX_COLOR_SETS {
        return Err(ImportError::Invalid(format!(
            "{} color sets exceed the supported maximum of {MAX_COLOR_SETS}",
            layout.color_sets
        )));
    }
    let vertex_count = geometry.positions.len();
    let mut vertices = vec![WideVertex::default(); vertex_count];
    for (index, vertex) in vertices.iter_mut().enumerate() {
        vertex.position = geometry.positions[index];
        if let Some(normals) = &geometry.normals {
            vertex.normal = normals[index];
        }
        if let Some(tangents) = &geometry.tangents {
            vertex.tangent = tangents[index];
        }
        if let Some(uvs) = geometry.uv_sets.first() {
            vertex.uv0 = uvs[index];
        }
        if let Some(uvs) = geometry.uv_sets.get(1) {
            vertex.uv1 = uvs[index];
        }
        if let Some(uvs) = geometry.uv_sets.get(2) {
            vertex.uv2 = uvs[index];
        }
        if let Some(uvs) = geometry.uv_sets.get(3) {
            vertex.uv3 = uvs[index];
        }
        if let Some(colors) = geometry.color_sets.first() {
            vertex.color0 = colors[index];
        }
        if let Some(colors) = geometry.color_sets.get(1) {
            vertex.color1 = colors[index];
        }
        if let Some(joints) = &geometry.joints {
            vertex.joints = joints[index];
        }
        if let Some(weights) = &geometry.weights {
            vertex.weights = weights[index];
        }
    }
    Ok((vertices, layout))
}

fn from_wide(
    vertices: &[WideVertex],
    layout: AttributeLayout,
    indices: Vec<u32>,
) -> Result<ImportedGeometry, ImportError> {
    let vertex_count = vertices.len();
    let positions: Vec<[f32; 3]> = vertices.iter().map(|vertex| vertex.position).collect();
    let bounds = bounds_of(&positions)?;
    let mut geometry = ImportedGeometry {
        positions,
        normals: layout
            .normals
            .then(|| vertices.iter().map(|vertex| vertex.normal).collect()),
        tangents: layout
            .tangents
            .then(|| vertices.iter().map(|vertex| vertex.tangent).collect()),
        uv_sets: Vec::new(),
        color_sets: Vec::new(),
        joints: layout
            .joints
            .then(|| vertices.iter().map(|vertex| vertex.joints).collect()),
        weights: layout
            .weights
            .then(|| vertices.iter().map(|vertex| vertex.weights).collect()),
        indices,
        bounds,
        vertex_count: to_u32(vertex_count, "vertex count")?,
        triangle_count: 0,
    };
    if layout.uv_sets > 0 {
        geometry
            .uv_sets
            .push(vertices.iter().map(|vertex| vertex.uv0).collect());
    }
    if layout.uv_sets > 1 {
        geometry
            .uv_sets
            .push(vertices.iter().map(|vertex| vertex.uv1).collect());
    }
    if layout.uv_sets > 2 {
        geometry
            .uv_sets
            .push(vertices.iter().map(|vertex| vertex.uv2).collect());
    }
    if layout.uv_sets > 3 {
        geometry
            .uv_sets
            .push(vertices.iter().map(|vertex| vertex.uv3).collect());
    }
    if layout.color_sets > 0 {
        geometry
            .color_sets
            .push(vertices.iter().map(|vertex| vertex.color0).collect());
    }
    if layout.color_sets > 1 {
        geometry
            .color_sets
            .push(vertices.iter().map(|vertex| vertex.color1).collect());
    }
    geometry.triangle_count = to_u32(geometry.indices.len() / 3, "triangle count")?;
    Ok(geometry)
}

fn bounds_of(positions: &[[f32; 3]]) -> Result<ImportedBounds, ImportError> {
    if positions.is_empty() {
        return Err(ImportError::Invalid(
            "primitive has no vertices after optimization".to_owned(),
        ));
    }
    let mut min = [f32::INFINITY; 3];
    let mut max = [f32::NEG_INFINITY; 3];
    for position in positions {
        for axis in 0..3 {
            min[axis] = min[axis].min(position[axis]);
            max[axis] = max[axis].max(position[axis]);
        }
    }
    Ok(ImportedBounds { min, max })
}

fn to_u32(value: usize, what: &str) -> Result<u32, ImportError> {
    u32::try_from(value)
        .map_err(|_| ImportError::Invalid(format!("{what} {value} exceeds u32::MAX")))
}

/// Vertex-cache and vertex-fetch optimization, preserving every attribute.
pub(crate) fn optimize_geometry(geometry: &mut ImportedGeometry) -> Result<(), ImportError> {
    if geometry.indices.is_empty() || geometry.positions.is_empty() {
        return Ok(());
    }
    let (vertices, layout) = to_wide(geometry)?;
    let cache_optimized = meshopt::optimize_vertex_cache(&geometry.indices, vertices.len());
    let mut indices = cache_optimized;
    let fetch_optimized = meshopt::optimize_vertex_fetch(&mut indices, &vertices);
    *geometry = from_wide(&fetch_optimized, layout, indices)?;
    Ok(())
}

/// Simplify to `ratio` of the source triangles, compact the result and keep
/// the same attribute layout as the base geometry.
pub(crate) fn generate_lod(
    base: &ImportedGeometry,
    level: u32,
    ratio: f32,
) -> Result<ImportedLod, ImportError> {
    if !ratio.is_finite() || ratio <= 0.0 || ratio > 1.0 {
        return Err(ImportError::ValueOutOfRange {
            what: "LOD ratio".to_owned(),
            value: ratio.to_string(),
        });
    }
    let (vertices, layout) = to_wide(base)?;
    let source_triangles = base.indices.len() / 3;
    let target_triangles = ((source_triangles as f64) * f64::from(ratio))
        .floor()
        .max(1.0) as usize;
    let target_triangles = target_triangles.min(source_triangles).max(1);
    let target_indices = target_triangles.saturating_mul(3);

    let mut relative_error = 0.0f32;
    let simplified = if target_indices < base.indices.len() {
        meshopt::simplify_decoder(
            &base.indices,
            &vertices,
            target_indices,
            LOD_TARGET_ERROR,
            meshopt::SimplifyOptions::None,
            Some(&mut relative_error),
        )
    } else {
        base.indices.clone()
    };
    if simplified.len() < 3 || !simplified.len().is_multiple_of(3) {
        return Err(ImportError::Invalid(format!(
            "LOD {level} simplification produced {} indices",
            simplified.len()
        )));
    }

    let cache_optimized = meshopt::optimize_vertex_cache(&simplified, vertices.len());
    let mut indices = cache_optimized;
    let fetch_optimized = meshopt::optimize_vertex_fetch(&mut indices, &vertices);
    let geometry = from_wide(&fetch_optimized, layout, indices)?;
    Ok(ImportedLod {
        level,
        ratio,
        target_error_relative: relative_error,
        geometry,
    })
}
