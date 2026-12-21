//! Import failures with enough context for a cook log or CLI message.

use thiserror::Error;

#[derive(Debug, Error)]
pub enum ImportError {
    #[error("I/O error: {0}")]
    Io(#[from] std::io::Error),

    #[error("glTF error: {0}")]
    Gltf(#[from] gltf::Error),

    #[error("image decode error: {0}")]
    Image(#[from] image::ImageError),

    #[error("unsupported glTF extension '{0}'")]
    UnsupportedExtension(String),

    #[error("unsupported primitive mode '{mode}' on mesh {mesh} primitive {primitive}")]
    UnsupportedPrimitiveMode {
        mesh: usize,
        primitive: usize,
        mode: &'static str,
    },

    #[error("mesh {mesh} primitive {primitive} has no POSITION attribute")]
    MissingPositions { mesh: usize, primitive: usize },

    #[error("non-finite {field} at {context}")]
    NonFinite {
        field: &'static str,
        context: String,
    },

    #[error("index {index} is out of range for {vertex_count} vertices at {context}")]
    IndexOutOfRange {
        index: u32,
        vertex_count: usize,
        context: String,
    },

    #[error("resource limit exceeded: {limit} = {value} > {max} (see docs/GLTF-IMPORT.md#3-resource-limits)")]
    LimitExceeded {
        limit: &'static str,
        value: u64,
        max: u64,
    },

    #[error("invalid value for {what}: {value}")]
    ValueOutOfRange { what: String, value: String },

    #[error("missing {what}: {detail}")]
    Missing { what: &'static str, detail: String },

    #[error("invalid glTF data: {0}")]
    Invalid(String),

    #[error("image {image} uses unsupported MIME type '{mime}'")]
    UnsupportedImageMime { image: usize, mime: String },

    #[error("image {image} has an invalid KTX2 header: {detail}")]
    InvalidKtx2 { image: usize, detail: String },

    #[error("texture {texture} has no image source")]
    MissingTextureSource { texture: usize },

    #[error("texture encoding failed: {0}")]
    TextureEncode(String),

    #[error("image {image} has an invalid data URI")]
    InvalidDataUri { image: usize },

    #[error("unsupported URI '{uri}' for {what}")]
    UnsupportedUri { uri: String, what: String },

    #[error(
        "attribute set {semantic} {set} on mesh {mesh} primitive {primitive} is not supported"
    )]
    UnsupportedAttributeSet {
        mesh: usize,
        primitive: usize,
        semantic: &'static str,
        set: u32,
    },

    #[error("animation {animation} sampler {sampler}: {detail}")]
    InvalidAnimationSampler {
        animation: usize,
        sampler: u32,
        detail: String,
    },

    #[error("animation {animation} channel {channel}: {detail}")]
    InvalidAnimationChannel {
        animation: usize,
        channel: u32,
        detail: String,
    },

    #[error("JSON serialization error: {0}")]
    Serialize(String),

    #[error("asset pack error: {0}")]
    Pack(String),

    #[error("output I/O error: {0}")]
    OutputIo(String),
}

impl ImportError {
    /// True when the failure is a filesystem/read error rather than malformed
    /// content. The CLI maps this to exit code 4.
    pub fn is_io(&self) -> bool {
        matches!(
            self,
            Self::Io(_) | Self::OutputIo(_) | Self::Gltf(gltf::Error::Io(_))
        )
    }

    pub(crate) fn limit(limit: &'static str, value: u64, max: u64) -> Self {
        Self::LimitExceeded { limit, value, max }
    }

    pub(crate) fn non_finite(field: &'static str, context: impl Into<String>) -> Self {
        Self::NonFinite {
            field,
            context: context.into(),
        }
    }
}
