//! Hard resource limits applied before allocation or decoding.
//!
//! Limits are deliberately conservative defaults. Callers may raise them, but
//! every importer path checks the same fields so a malicious or broken asset
//! fails with an explicit error instead of an allocation abort.

/// Maximum sizes and counts accepted by the importer.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ImportLimits {
    pub max_nodes: u64,
    pub max_meshes: u64,
    pub max_materials: u64,
    pub max_textures: u64,
    pub max_images: u64,
    pub max_primitives: u64,
    pub max_primitives_per_mesh: u64,
    pub max_total_vertices: u64,
    pub max_vertices_per_primitive: u64,
    pub max_total_indices: u64,
    pub max_indices_per_primitive: u64,
    pub max_texture_bytes: u64,
    pub max_total_texture_bytes: u64,
    pub max_texture_dimension: u32,
    pub max_buffer_bytes: u64,
    pub max_skins: u64,
    pub max_joints_per_skin: u64,
    pub max_animations: u64,
    pub max_samplers_per_animation: u64,
    pub max_channels_per_animation: u64,
    pub max_animation_keys: u64,
    pub max_cameras: u64,
    pub max_lights: u64,
}

impl Default for ImportLimits {
    fn default() -> Self {
        Self {
            max_nodes: 65_536,
            max_meshes: 16_384,
            max_materials: 16_384,
            max_textures: 65_536,
            max_images: 65_536,
            max_primitives: 65_536,
            max_primitives_per_mesh: 4_096,
            max_total_vertices: 16_000_000,
            max_vertices_per_primitive: 4_000_000,
            max_total_indices: 48_000_000,
            max_indices_per_primitive: 12_000_000,
            max_texture_bytes: 64 * 1024 * 1024,
            max_total_texture_bytes: 256 * 1024 * 1024,
            max_texture_dimension: 4096,
            max_buffer_bytes: 512 * 1024 * 1024,
            max_skins: 4096,
            max_joints_per_skin: 65_536,
            max_animations: 4096,
            max_samplers_per_animation: 4096,
            max_channels_per_animation: 16_384,
            max_animation_keys: 1_000_000,
            max_cameras: 4096,
            max_lights: 4096,
        }
    }
}
