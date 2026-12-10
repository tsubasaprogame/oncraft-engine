//! Deterministic glTF/GLB importer for the OnCraft render client.
//!
//! The crate turns a glTF 2.0 scene into the versioned, JSON-serializable
//! [`schema::ImportedScene`] model. It is a cook-time tool, not a renderer
//! integration: no GPU types, no wall clock and no `HashMap`-ordered output.

#![forbid(unsafe_code)]

pub mod cli;
pub mod error;
pub mod import;
pub mod limits;
pub mod meshopt_ops;
pub mod schema;
pub mod sha256;
pub mod texture_encode;

pub use error::ImportError;
pub use import::{import_bytes, import_path, ImportOptions, ImportResult};
pub use limits::ImportLimits;
pub use schema::ImportedScene;
pub use texture_encode::{
    encode_texture, resolve_color_space, EncodedTexture, TextureEncodeConfig, TextureEncodeError,
    TextureEncodeFormat, TextureUsage, DEFAULT_MIN_MIP_DIMENSION, DEFAULT_QUALITY,
    MAX_DIMENSION as MAX_TEXTURE_ENCODE_DIMENSION, MAX_QUALITY, MIN_QUALITY,
};
