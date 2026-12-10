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

pub use error::ImportError;
pub use import::{import_bytes, import_path, ImportOptions, ImportResult};
pub use limits::ImportLimits;
pub use schema::ImportedScene;
