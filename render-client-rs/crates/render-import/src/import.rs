//! glTF/GLB → [`ImportedScene`] conversion.
//!
//! The implementation reads buffers with the `gltf` importer, extracts image
//! payloads itself (so WebP decodes and KTX2 survives untouched), validates
//! every float/index/resource limit, then runs deterministic meshoptimizer
//! passes.

use std::path::Path;

use gltf::mesh::Semantic;
use gltf::texture::{MagFilter, MinFilter, WrappingMode};
use gltf::{Buffer, Gltf};

use crate::error::ImportError;
use crate::limits::ImportLimits;
use crate::meshopt_ops::{self, MAX_COLOR_SETS, MAX_UV_SETS};
use crate::schema::{
    AlphaMode, AnimationOutput, AnimationPath, CameraProjection, ImportStats, ImportedAnimation,
    ImportedAnimationChannel, ImportedAnimationSampler, ImportedBounds, ImportedCamera,
    ImportedGeometry, ImportedLight, ImportedMaterial, ImportedMesh, ImportedNode,
    ImportedPrimitive, ImportedSampler, ImportedScene, ImportedSkin, ImportedSource,
    ImportedTexture, Interpolation, LightKind, PrimitiveMode, SourceContainer, SpotLight,
    TextureFormat, TextureRef,
};
use crate::sha256;
use crate::texture_encode::{encode_texture, TextureEncodeConfig, TextureUsage};

const KTX2_IDENTIFIER: [u8; 12] = [
    0xAB, 0x4B, 0x54, 0x58, 0x20, 0x32, 0x30, 0xBB, 0x0D, 0x0A, 0x1A, 0x0A,
];

const FOLIAGE_MATERIAL_EXTENSION: &str = "ONCRAFT_materials_foliage";

const SUPPORTED_EXTENSIONS: &[&str] = &[
    "KHR_lights_punctual",
    "KHR_materials_emissive_strength",
    "KHR_materials_transmission",
    "KHR_texture_basisu",
    FOLIAGE_MATERIAL_EXTENSION,
];

/// Options for one import.
#[derive(Debug, Clone, PartialEq)]
pub struct ImportOptions {
    /// Run vertex-cache/fetch optimization on the base geometry.
    pub optimize: bool,
    /// Total number of LOD levels including level 0. `1` disables LODs.
    pub lods: u32,
    /// Triangle ratio for each successive LOD. Level 1 uses this ratio,
    /// level 2 its square, and so on.
    pub lod_ratio: f32,
    /// Optional cook-time texture compression. `None` keeps the historical
    /// RGBA8 blobs byte-for-byte and never invokes the native encoder.
    pub texture_encode: Option<TextureEncodeConfig>,
    pub limits: ImportLimits,
}

impl Default for ImportOptions {
    fn default() -> Self {
        Self {
            optimize: true,
            lods: 1,
            lod_ratio: 0.5,
            texture_encode: None,
            limits: ImportLimits::default(),
        }
    }
}

/// Successful import. Texture payload bytes live in `scene.textures[*].bytes()`.
#[derive(Debug, Clone, PartialEq)]
pub struct ImportResult {
    pub scene: ImportedScene,
}

/// Read and import a `.gltf` or `.glb` file. External buffers/images resolve
/// relative to the file's directory.
pub fn import_path(path: &Path, options: &ImportOptions) -> Result<ImportResult, ImportError> {
    validate_options(options)?;
    let bytes = std::fs::read(path)?;
    let base = path
        .parent()
        .filter(|parent| !parent.as_os_str().is_empty())
        .unwrap_or_else(|| Path::new("."));
    import_bytes(&bytes, Some(base), options)
}

/// Import in-memory glTF/GLB bytes. `base` is required for external references;
/// embedded data URIs and GLB BIN chunks work without it.
pub fn import_bytes(
    bytes: &[u8],
    base: Option<&Path>,
    options: &ImportOptions,
) -> Result<ImportResult, ImportError> {
    validate_options(options)?;
    let container = if bytes.starts_with(b"glTF") {
        SourceContainer::Glb
    } else {
        SourceContainer::Gltf
    };
    // Parse without the crate's built-in validation so we can report our own
    // extension errors and allow supported extensions (notably
    // KHR_texture_basisu) that the gltf crate does not know. Validation then
    // runs explicitly below.
    let Gltf { document, blob } = Gltf::from_slice_without_validation(bytes)?;
    check_extensions(&document)?;
    validate_document(&document)?;

    let node_count = document.nodes().count();
    let mesh_count = document.meshes().count();
    let material_count = document.materials().count();
    let texture_count = document.textures().count();
    let image_count = document.images().count();
    let skin_count = document.skins().count();
    let animation_count = document.animations().count();
    let camera_count = document.cameras().count();
    let light_count = document.lights().map(|lights| lights.count()).unwrap_or(0);
    check_count("nodes", node_count, options.limits.max_nodes)?;
    check_count("meshes", mesh_count, options.limits.max_meshes)?;
    check_count("materials", material_count, options.limits.max_materials)?;
    check_count("textures", texture_count, options.limits.max_textures)?;
    check_count("images", image_count, options.limits.max_images)?;
    check_count("skins", skin_count, options.limits.max_skins)?;
    check_count("animations", animation_count, options.limits.max_animations)?;
    check_count("cameras", camera_count, options.limits.max_cameras)?;
    check_count("lights", light_count, options.limits.max_lights)?;

    let declared_buffer_bytes = document
        .buffers()
        .map(|buffer| buffer.length() as u64)
        .try_fold(0u64, |total, length| total.checked_add(length))
        .ok_or_else(|| ImportError::Invalid("buffer byte length overflow".to_owned()))?;
    check_limit(
        "buffer bytes",
        declared_buffer_bytes,
        options.limits.max_buffer_bytes,
    )?;
    let buffers = gltf::import_buffers(&document, base, blob)?;
    let actual_buffer_bytes = buffers
        .iter()
        .map(|buffer| buffer.0.len() as u64)
        .try_fold(0u64, |total, length| total.checked_add(length))
        .ok_or_else(|| ImportError::Invalid("loaded buffer byte length overflow".to_owned()))?;
    check_limit(
        "buffer bytes",
        actual_buffer_bytes,
        options.limits.max_buffer_bytes,
    )?;

    let images = import_images(&document, &buffers, base, options.limits)?;
    let materials = import_materials(&document, texture_count)?;
    let texture_usage = texture_usages(&materials, texture_count);
    let textures = import_textures(
        &document,
        &images,
        options.texture_encode.as_ref(),
        &texture_usage,
    )?;
    let mut totals = Totals::default();
    let meshes = import_meshes(&document, &buffers, &materials, options, &mut totals)?;
    let cameras = import_cameras(&document)?;
    let lights = import_lights(&document)?;
    let skins = import_skins(&document, &buffers, node_count, options.limits)?;
    let nodes = import_nodes(
        &document,
        mesh_count,
        skin_count,
        camera_count,
        light_count,
        options.limits,
    )?;
    let animations = import_animations(&document, &buffers, node_count, options.limits)?;

    let mut source = ImportedSource {
        container,
        generator: document.as_json().asset.generator.clone(),
        copyright: document.as_json().asset.copyright.clone(),
        extensions_used: document
            .extensions_used()
            .map(str::to_owned)
            .collect::<Vec<_>>(),
        extensions_required: document
            .extensions_required()
            .map(str::to_owned)
            .collect::<Vec<_>>(),
    };
    source.extensions_used.sort();
    source.extensions_used.dedup();
    source.extensions_required.sort();
    source.extensions_required.dedup();

    let mut scene = ImportedScene::new(source);
    scene.nodes = nodes;
    scene.meshes = meshes;
    scene.materials = materials;
    scene.textures = textures;
    scene.skins = skins;
    scene.animations = animations;
    scene.cameras = cameras;
    scene.lights = lights;
    scene.stats = ImportStats {
        node_count: to_u32(scene.nodes.len(), "node count")?,
        mesh_count: to_u32(scene.meshes.len(), "mesh count")?,
        primitive_count: to_u32(totals.primitives as usize, "primitive count")?,
        material_count: to_u32(scene.materials.len(), "material count")?,
        texture_count: to_u32(scene.textures.len(), "texture count")?,
        skin_count: to_u32(scene.skins.len(), "skin count")?,
        animation_count: to_u32(scene.animations.len(), "animation count")?,
        camera_count: to_u32(scene.cameras.len(), "camera count")?,
        light_count: to_u32(scene.lights.len(), "light count")?,
        source_vertex_count: totals.source_vertices,
        source_index_count: totals.source_indices,
        source_triangle_count: totals.source_triangles,
        optimized_vertex_count: totals.optimized_vertices,
        optimized_index_count: totals.optimized_indices,
        optimized_triangle_count: totals.optimized_triangles,
        lod_triangle_count: totals.lod_triangles,
        texture_bytes: totals.texture_bytes,
    };
    sort_scene(&mut scene);
    Ok(ImportResult { scene })
}

fn validate_options(options: &ImportOptions) -> Result<(), ImportError> {
    if options.lods == 0 || options.lods > 16 {
        return Err(ImportError::ValueOutOfRange {
            what: "LOD count".to_owned(),
            value: options.lods.to_string(),
        });
    }
    if !options.lod_ratio.is_finite() || options.lod_ratio <= 0.0 || options.lod_ratio > 1.0 {
        return Err(ImportError::ValueOutOfRange {
            what: "LOD ratio".to_owned(),
            value: options.lod_ratio.to_string(),
        });
    }
    if let Some(config) = options.texture_encode {
        config
            .validate()
            .map_err(|error| ImportError::TextureEncode(error.to_string()))?;
    }
    #[cfg(not(feature = "texture-encode"))]
    if options.texture_encode.is_some() {
        return Err(ImportError::TextureEncode(
            "this build was compiled without the 'texture-encode' feature; \
             rebuild oncraft-render-import with default features to use --ktx2"
                .to_owned(),
        ));
    }
    Ok(())
}

fn check_extensions(document: &gltf::Document) -> Result<(), ImportError> {
    for extension in document.extensions_used() {
        check_extension(extension)?;
    }
    for extension in document.extensions_required() {
        check_extension(extension)?;
    }
    Ok(())
}

/// Run the glTF structural validation that `Gltf::from_slice` normally performs,
/// but ignore `extensionsRequired` entries that the importer itself supports.
/// The `gltf` crate only knows the extensions compiled into it, while this
/// importer also accepts KTX2 basis textures as a pass-through.
fn validate_document(document: &gltf::Document) -> Result<(), ImportError> {
    use gltf::json::validation::{Error as ValidationError, Validate};

    let root = document.as_json();
    let mut errors: Vec<(gltf::json::Path, ValidationError)> = Vec::new();
    root.validate(root, gltf::json::Path::new, &mut |path, error| {
        errors.push((path(), error));
    });
    errors.retain(|(path, error)| {
        !(*error == ValidationError::Unsupported && supported_required_extension(path.as_str()))
    });
    if errors.is_empty() {
        Ok(())
    } else {
        Err(ImportError::Gltf(gltf::Error::Validation(errors)))
    }
}

fn supported_required_extension(path: &str) -> bool {
    path.starts_with("extensionsRequired[")
        && SUPPORTED_EXTENSIONS
            .iter()
            .any(|extension| path.ends_with(&format!("= \"{extension}\"")))
}

fn check_extension(extension: &str) -> Result<(), ImportError> {
    if SUPPORTED_EXTENSIONS.contains(&extension) {
        Ok(())
    } else {
        Err(ImportError::UnsupportedExtension(extension.to_owned()))
    }
}

fn check_count(limit: &'static str, value: usize, max: u64) -> Result<(), ImportError> {
    if value as u64 > max {
        Err(ImportError::limit(limit, value as u64, max))
    } else {
        Ok(())
    }
}

fn check_limit(limit: &'static str, value: u64, max: u64) -> Result<(), ImportError> {
    if value > max {
        Err(ImportError::limit(limit, value, max))
    } else {
        Ok(())
    }
}

fn to_u32(value: usize, what: &str) -> Result<u32, ImportError> {
    u32::try_from(value)
        .map_err(|_| ImportError::Invalid(format!("{what} {value} exceeds u32::MAX")))
}

#[derive(Default)]
struct Totals {
    primitives: u64,
    source_vertices: u64,
    source_indices: u64,
    source_triangles: u64,
    optimized_vertices: u64,
    optimized_indices: u64,
    optimized_triangles: u64,
    lod_triangles: u64,
    texture_bytes: u64,
}

struct LoadedImage {
    source_mime: String,
    format: TextureFormat,
    width: u32,
    height: u32,
    bytes: Vec<u8>,
}

fn import_images(
    document: &gltf::Document,
    buffers: &[gltf::buffer::Data],
    base: Option<&Path>,
    limits: ImportLimits,
) -> Result<Vec<LoadedImage>, ImportError> {
    let mut images = Vec::new();
    let mut total_bytes = 0u64;
    for image in document.images() {
        let loaded = import_image(&image, buffers, base, limits)?;
        total_bytes = total_bytes
            .checked_add(loaded.bytes.len() as u64)
            .ok_or_else(|| {
                ImportError::limit("texture bytes", u64::MAX, limits.max_total_texture_bytes)
            })?;
        check_limit("texture bytes", total_bytes, limits.max_total_texture_bytes)?;
        images.push(loaded);
    }
    Ok(images)
}

fn import_image(
    image: &gltf::Image,
    buffers: &[gltf::buffer::Data],
    base: Option<&Path>,
    limits: ImportLimits,
) -> Result<LoadedImage, ImportError> {
    let index = image.index();
    let (encoded, declared_mime) = match image.source() {
        gltf::image::Source::View { view, mime_type } => {
            let buffer_index = view.buffer().index();
            let buffer = buffers
                .get(buffer_index)
                .ok_or_else(|| ImportError::Missing {
                    what: "image buffer",
                    detail: format!("image {index} references buffer {buffer_index}"),
                })?;
            let start = view.offset();
            let end = start.checked_add(view.length()).ok_or_else(|| {
                ImportError::Invalid(format!("image {index} buffer view overflows usize"))
            })?;
            let bytes = buffer.0.get(start..end).ok_or_else(|| {
                ImportError::Invalid(format!(
                    "image {index} range {start}..{end} is outside buffer {buffer_index}"
                ))
            })?;
            (bytes.to_vec(), Some(mime_type.to_owned()))
        }
        gltf::image::Source::Uri { uri, mime_type } => {
            let (bytes, data_mime) = read_uri(index, uri, base, limits.max_texture_bytes)?;
            (bytes, mime_type.map(str::to_owned).or(data_mime))
        }
    };

    let mime = declared_mime
        .as_deref()
        .and_then(normalize_mime)
        .or_else(|| sniff_mime(&encoded))
        .map(str::to_owned)
        .ok_or_else(|| ImportError::UnsupportedImageMime {
            image: index,
            mime: declared_mime.unwrap_or_else(|| "unknown".to_owned()),
        })?;

    check_limit(
        "texture bytes",
        encoded.len() as u64,
        limits.max_texture_bytes,
    )?;
    if mime == "image/ktx2" || encoded.starts_with(&KTX2_IDENTIFIER) {
        let (width, height) = ktx2_dimensions(&encoded, index)?;
        check_texture_dimensions(index, width, height, limits.max_texture_dimension)?;
        return Ok(LoadedImage {
            source_mime: "image/ktx2".to_owned(),
            format: TextureFormat::Ktx2,
            width,
            height,
            bytes: encoded,
        });
    }

    let format = image_format(&mime).ok_or_else(|| ImportError::UnsupportedImageMime {
        image: index,
        mime: mime.clone(),
    })?;
    // Parse dimensions before decoding so an oversized image fails without
    // allocating a full RGBA8 buffer.
    let (header_width, header_height) =
        image::ImageReader::with_format(std::io::Cursor::new(encoded.as_slice()), format)
            .into_dimensions()?;
    check_texture_dimensions(
        index,
        header_width,
        header_height,
        limits.max_texture_dimension,
    )?;
    let decoded_bytes = u64::from(header_width)
        .checked_mul(u64::from(header_height))
        .and_then(|pixels| pixels.checked_mul(4))
        .ok_or_else(|| ImportError::Invalid(format!("image {index} decoded size overflows u64")))?;
    check_limit("texture bytes", decoded_bytes, limits.max_texture_bytes)?;

    let decoded = image::load_from_memory_with_format(&encoded, format)?;
    let rgba = decoded.to_rgba8();
    let (width, height) = rgba.dimensions();
    check_texture_dimensions(index, width, height, limits.max_texture_dimension)?;
    let bytes = rgba.into_raw();
    check_limit(
        "texture bytes",
        bytes.len() as u64,
        limits.max_texture_bytes,
    )?;
    Ok(LoadedImage {
        source_mime: mime,
        format: TextureFormat::Rgba8,
        width,
        height,
        bytes,
    })
}

fn check_texture_dimensions(
    image: usize,
    width: u32,
    height: u32,
    max_dimension: u32,
) -> Result<(), ImportError> {
    if width == 0 || height == 0 {
        return Err(ImportError::Invalid(format!(
            "image {image} has zero dimensions {width}x{height}"
        )));
    }
    if width > max_dimension || height > max_dimension {
        return Err(ImportError::ValueOutOfRange {
            what: format!("image {image} dimensions"),
            value: format!("{width}x{height} (max {max_dimension})"),
        });
    }
    Ok(())
}

fn normalize_mime(mime: &str) -> Option<&'static str> {
    let mime = mime.split(';').next()?.trim();
    if mime.eq_ignore_ascii_case("image/png") {
        Some("image/png")
    } else if mime.eq_ignore_ascii_case("image/jpeg") || mime.eq_ignore_ascii_case("image/jpg") {
        Some("image/jpeg")
    } else if mime.eq_ignore_ascii_case("image/webp") {
        Some("image/webp")
    } else if mime.eq_ignore_ascii_case("image/ktx2") {
        Some("image/ktx2")
    } else {
        None
    }
}

fn sniff_mime(bytes: &[u8]) -> Option<&'static str> {
    if bytes.starts_with(&[0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A]) {
        Some("image/png")
    } else if bytes.starts_with(&[0xFF, 0xD8, 0xFF]) {
        Some("image/jpeg")
    } else if bytes.len() >= 12 && &bytes[..4] == b"RIFF" && &bytes[8..12] == b"WEBP" {
        Some("image/webp")
    } else if bytes.starts_with(&KTX2_IDENTIFIER) {
        Some("image/ktx2")
    } else {
        None
    }
}

fn image_format(mime: &str) -> Option<image::ImageFormat> {
    match mime {
        "image/png" => Some(image::ImageFormat::Png),
        "image/jpeg" => Some(image::ImageFormat::Jpeg),
        "image/webp" => Some(image::ImageFormat::WebP),
        _ => None,
    }
}

fn ktx2_dimensions(bytes: &[u8], image: usize) -> Result<(u32, u32), ImportError> {
    if bytes.len() < 48 || !bytes.starts_with(&KTX2_IDENTIFIER) {
        return Err(ImportError::InvalidKtx2 {
            image,
            detail: "missing 12-byte KTX2 identifier or 48-byte header".to_owned(),
        });
    }
    let width = u32::from_le_bytes([bytes[20], bytes[21], bytes[22], bytes[23]]);
    let height = u32::from_le_bytes([bytes[24], bytes[25], bytes[26], bytes[27]]);
    Ok((width, height))
}

fn read_uri(
    image: usize,
    uri: &str,
    base: Option<&Path>,
    max_bytes: u64,
) -> Result<(Vec<u8>, Option<String>), ImportError> {
    if let Some(rest) = uri.strip_prefix("data:") {
        let (metadata, payload) = rest
            .split_once(',')
            .ok_or(ImportError::InvalidDataUri { image })?;
        if !metadata
            .split(';')
            .any(|part| part.eq_ignore_ascii_case("base64"))
        {
            return Err(ImportError::InvalidDataUri { image });
        }
        let bytes = decode_base64(payload).ok_or(ImportError::InvalidDataUri { image })?;
        let mime = metadata
            .split(';')
            .next()
            .filter(|value| !value.is_empty())
            .map(str::to_owned);
        return Ok((bytes, mime));
    }
    if has_uri_scheme(uri) || Path::new(uri).is_absolute() || uri.starts_with(['/', '\\']) {
        return Err(ImportError::UnsupportedUri {
            uri: uri.to_owned(),
            what: format!("image {image}"),
        });
    }
    let decoded = percent_decode(uri).map_err(|_| ImportError::InvalidDataUri { image })?;
    if Path::new(&decoded).is_absolute() || decoded.starts_with(['/', '\\']) {
        return Err(ImportError::UnsupportedUri {
            uri: uri.to_owned(),
            what: format!("image {image}"),
        });
    }
    let base = base.ok_or_else(|| ImportError::Missing {
        what: "base directory",
        detail: format!("image {image} references external file '{decoded}'"),
    })?;
    let path = base.join(decoded);
    let metadata = std::fs::metadata(&path).map_err(|error| {
        std::io::Error::new(error.kind(), format!("{}: {error}", path.display()))
    })?;
    check_limit("texture bytes", metadata.len(), max_bytes)?;
    let bytes = std::fs::read(&path).map_err(|error| {
        std::io::Error::new(error.kind(), format!("{}: {error}", path.display()))
    })?;
    Ok((bytes, None))
}

fn has_uri_scheme(uri: &str) -> bool {
    let Some(colon) = uri.find(':') else {
        return false;
    };
    let scheme = &uri[..colon];
    !scheme.is_empty()
        && scheme
            .chars()
            .next()
            .is_some_and(|first| first.is_ascii_alphabetic())
        && scheme.chars().all(|character| {
            character.is_ascii_alphanumeric() || matches!(character, '+' | '-' | '.')
        })
}

fn percent_decode(input: &str) -> Result<String, ()> {
    let bytes = input.as_bytes();
    let mut output = Vec::with_capacity(bytes.len());
    let mut index = 0;
    while index < bytes.len() {
        if bytes[index] == b'%' {
            if index + 2 >= bytes.len() {
                return Err(());
            }
            let high = hex_value(bytes[index + 1]).ok_or(())?;
            let low = hex_value(bytes[index + 2]).ok_or(())?;
            output.push((high << 4) | low);
            index += 3;
        } else {
            output.push(bytes[index]);
            index += 1;
        }
    }
    String::from_utf8(output).map_err(|_| ())
}

fn hex_value(byte: u8) -> Option<u8> {
    match byte {
        b'0'..=b'9' => Some(byte - b'0'),
        b'a'..=b'f' => Some(byte - b'a' + 10),
        b'A'..=b'F' => Some(byte - b'A' + 10),
        _ => None,
    }
}

fn decode_base64(input: &str) -> Option<Vec<u8>> {
    let mut output = Vec::with_capacity(input.len() * 3 / 4);
    let mut accumulator = 0u32;
    let mut bits = 0u32;
    for byte in input.bytes() {
        let value = match byte {
            b'A'..=b'Z' => byte - b'A',
            b'a'..=b'z' => byte - b'a' + 26,
            b'0'..=b'9' => byte - b'0' + 52,
            b'+' => 62,
            b'/' => 63,
            b'=' => break,
            b' ' | b'\t' | b'\r' | b'\n' => continue,
            _ => return None,
        };
        accumulator = (accumulator << 6) | u32::from(value);
        bits += 6;
        if bits >= 8 {
            bits -= 8;
            output.push((accumulator >> bits) as u8);
            accumulator &= (1u32 << bits) - 1;
        }
    }
    Some(output)
}

fn import_textures(
    document: &gltf::Document,
    images: &[LoadedImage],
    encode: Option<&TextureEncodeConfig>,
    usage: &[TextureUsage],
) -> Result<Vec<ImportedTexture>, ImportError> {
    let mut textures = Vec::new();
    for texture in document.textures() {
        let image_index = texture_image_index(&texture)?;
        let image = images
            .get(image_index)
            .ok_or_else(|| ImportError::Missing {
                what: "image",
                detail: format!("texture {} references image {image_index}", texture.index()),
            })?;

        let encoded = match (image.format, encode) {
            (TextureFormat::Rgba8, Some(config)) => {
                let texture_usage = usage
                    .get(texture.index())
                    .copied()
                    .unwrap_or(TextureUsage::Linear);
                Some(
                    encode_texture(
                        &image.bytes,
                        image.width,
                        image.height,
                        config,
                        texture_usage,
                    )
                    .map_err(|error| {
                        ImportError::TextureEncode(format!(
                            "texture {} (image {image_index}): {error}",
                            texture.index()
                        ))
                    })?,
                )
            }
            _ => None,
        };

        let (bytes, format, extension, encoding) = match encoded {
            Some(encoded) => (
                encoded.bytes,
                TextureFormat::Ktx2,
                "ktx2",
                Some(encoded.encoding),
            ),
            None => {
                let extension = match image.format {
                    TextureFormat::Rgba8 => "rgba8",
                    TextureFormat::Ktx2 => "ktx2",
                };
                (image.bytes.clone(), image.format, extension, None)
            }
        };
        let sha256 = sha256::hex(&sha256::digest(&bytes));
        let blob = format!("textures/{sha256}.{extension}");
        let imported = ImportedTexture {
            index: to_u32(texture.index(), "texture index")?,
            name: texture.name().map(str::to_owned),
            source_image: to_u32(image_index, "image index")?,
            source_mime: image.source_mime.clone(),
            format,
            width: image.width,
            height: image.height,
            byte_length: 0,
            sha256,
            blob,
            encoding,
            sampler: import_sampler(&texture),
            raw: Vec::new(),
        };
        textures.push(ImportedTexture::new(bytes, imported));
    }
    Ok(textures)
}

/// Derive per-texture colour semantics from the material slots. Normal maps
/// win over colour usage; unreferenced or data-only textures stay linear.
fn texture_usages(materials: &[ImportedMaterial], texture_count: usize) -> Vec<TextureUsage> {
    let mut flags = vec![(false, false); texture_count]; // (srgb, normal)
    for material in materials {
        mark_usage(&mut flags, material.base_color_texture, true, false);
        mark_usage(&mut flags, material.emissive_texture, true, false);
        mark_usage(&mut flags, material.normal_texture, false, true);
    }
    flags
        .into_iter()
        .map(|(srgb, normal)| {
            if normal {
                TextureUsage::Normal
            } else if srgb {
                TextureUsage::Srgb
            } else {
                TextureUsage::Linear
            }
        })
        .collect()
}

fn mark_usage(flags: &mut [(bool, bool)], reference: Option<TextureRef>, srgb: bool, normal: bool) {
    let Some(reference) = reference else {
        return;
    };
    let Ok(index) = usize::try_from(reference.texture) else {
        return;
    };
    let Some(entry) = flags.get_mut(index) else {
        return;
    };
    entry.0 |= srgb;
    entry.1 |= normal;
}

fn texture_image_index(texture: &gltf::Texture) -> Result<usize, ImportError> {
    if let Some(image) = texture.source() {
        return Ok(image.index());
    }
    if let Some(value) = texture.extension_value("KHR_texture_basisu") {
        if let Some(source) = value.get("source").and_then(|value| value.as_u64()) {
            return Ok(source as usize);
        }
    }
    Err(ImportError::MissingTextureSource {
        texture: texture.index(),
    })
}

fn import_sampler(texture: &gltf::Texture) -> ImportedSampler {
    let sampler = texture.sampler();
    ImportedSampler {
        mag_filter: match sampler.mag_filter() {
            Some(MagFilter::Nearest) => "nearest",
            _ => "linear",
        }
        .to_owned(),
        min_filter: match sampler.min_filter() {
            Some(MinFilter::Nearest) => "nearest",
            Some(MinFilter::Linear) => "linear",
            Some(MinFilter::NearestMipmapNearest) => "nearest_mipmap_nearest",
            Some(MinFilter::LinearMipmapNearest) => "linear_mipmap_nearest",
            Some(MinFilter::NearestMipmapLinear) => "nearest_mipmap_linear",
            _ => "linear_mipmap_linear",
        }
        .to_owned(),
        wrap_s: match sampler.wrap_s() {
            WrappingMode::ClampToEdge => "clamp_to_edge",
            WrappingMode::MirroredRepeat => "mirrored_repeat",
            WrappingMode::Repeat => "repeat",
        }
        .to_owned(),
        wrap_t: match sampler.wrap_t() {
            WrappingMode::ClampToEdge => "clamp_to_edge",
            WrappingMode::MirroredRepeat => "mirrored_repeat",
            WrappingMode::Repeat => "repeat",
        }
        .to_owned(),
    }
}

fn material_context(material: &gltf::Material<'_>, position: usize) -> String {
    match material.name() {
        Some(name) => format!("material {position} ({name:?})"),
        None => format!("material {position}"),
    }
}

fn import_materials(
    document: &gltf::Document,
    texture_count: usize,
) -> Result<Vec<ImportedMaterial>, ImportError> {
    let mut materials = Vec::new();
    for (position, material) in document.materials().enumerate() {
        let pbr = material.pbr_metallic_roughness();
        let context = material_context(&material, position);
        ensure_finite_4(
            "material base color factor",
            &context,
            pbr.base_color_factor(),
        )?;
        ensure_finite("material metallic factor", &context, pbr.metallic_factor())?;
        ensure_finite(
            "material roughness factor",
            &context,
            pbr.roughness_factor(),
        )?;
        ensure_finite_3(
            "material emissive factor",
            &context,
            material.emissive_factor(),
        )?;
        if let Some(strength) = material.emissive_strength() {
            ensure_finite("material emissive strength", &context, strength)?;
        }
        if let Some(cutoff) = material.alpha_cutoff() {
            ensure_finite("material alpha cutoff", &context, cutoff)?;
        }
        let mut alpha_mode = match material.alpha_mode() {
            gltf::material::AlphaMode::Opaque => AlphaMode::Opaque,
            gltf::material::AlphaMode::Mask => AlphaMode::Mask,
            gltf::material::AlphaMode::Blend => AlphaMode::Blend,
        };
        let mut base_color_factor = pbr.base_color_factor();
        // The runtime has no refraction/transmission pass. Approximate a
        // transmission material with source-over alpha: an already-blended
        // material keeps its authored alpha, while an opaque material gets
        // `1 - transmissionFactor`. The transmission texture is not sampled.
        if let Some(transmission) = material.transmission() {
            let factor = transmission.transmission_factor();
            ensure_finite("material transmission factor", &context, factor)?;
            let factor = factor.clamp(0.0, 1.0);
            if factor > 0.0 && alpha_mode == AlphaMode::Opaque {
                alpha_mode = AlphaMode::Blend;
                base_color_factor[3] = (1.0 - factor).clamp(0.0, 1.0);
            }
        }
        let base_color_texture = pbr
            .base_color_texture()
            .map(|info| texture_ref(info.texture().index(), info.tex_coord(), texture_count))
            .transpose()?;
        let metallic_roughness_texture = pbr
            .metallic_roughness_texture()
            .map(|info| texture_ref(info.texture().index(), info.tex_coord(), texture_count))
            .transpose()?;
        let normal_info = material.normal_texture();
        let normal_scale = normal_info.as_ref().map(|info| info.scale());
        if let Some(scale) = normal_scale {
            ensure_finite("material normal scale", &context, scale)?;
        }
        let normal_texture = normal_info
            .map(|info| texture_ref(info.texture().index(), info.tex_coord(), texture_count))
            .transpose()?;
        let occlusion_info = material.occlusion_texture();
        let occlusion_strength = occlusion_info.as_ref().map(|info| info.strength());
        if let Some(strength) = occlusion_strength {
            ensure_finite("material occlusion strength", &context, strength)?;
        }
        let occlusion_texture = occlusion_info
            .map(|info| texture_ref(info.texture().index(), info.tex_coord(), texture_count))
            .transpose()?;
        let emissive_texture = material
            .emissive_texture()
            .map(|info| texture_ref(info.texture().index(), info.tex_coord(), texture_count))
            .transpose()?;
        // Vendor extension: presence opts a material into two-sided foliage
        // shading (same normal on both faces + wrapped diffuse). It implies
        // double-sided geometry so the source does not need both switches.
        let foliage = material
            .extension_value(FOLIAGE_MATERIAL_EXTENSION)
            .is_some();
        materials.push(ImportedMaterial {
            index: to_u32(material.index().unwrap_or(position), "material index")?,
            name: material.name().map(str::to_owned),
            base_color_factor,
            metallic_factor: pbr.metallic_factor(),
            roughness_factor: pbr.roughness_factor(),
            emissive_factor: material.emissive_factor(),
            emissive_strength: material.emissive_strength(),
            alpha_mode,
            alpha_cutoff: material.alpha_cutoff(),
            double_sided: material.double_sided() || foliage,
            foliage,
            base_color_texture,
            metallic_roughness_texture,
            normal_texture,
            normal_scale: normal_scale.and_then(|scale| (scale != 1.0).then_some(scale)),
            occlusion_texture,
            occlusion_strength: occlusion_strength
                .and_then(|strength| (strength != 1.0).then_some(strength)),
            emissive_texture,
        });
    }
    materials.sort_by_key(|material| (material.index, material.name.clone()));
    Ok(materials)
}

fn texture_ref(
    texture: usize,
    tex_coord: u32,
    texture_count: usize,
) -> Result<TextureRef, ImportError> {
    if texture >= texture_count {
        return Err(ImportError::Invalid(format!(
            "material references texture {texture}, but only {texture_count} exist"
        )));
    }
    Ok(TextureRef {
        texture: to_u32(texture, "texture index")?,
        tex_coord,
    })
}

fn import_meshes(
    document: &gltf::Document,
    buffers: &[gltf::buffer::Data],
    materials: &[ImportedMaterial],
    options: &ImportOptions,
    totals: &mut Totals,
) -> Result<Vec<ImportedMesh>, ImportError> {
    let mut meshes = Vec::new();
    for mesh in document.meshes() {
        let mesh_index = mesh.index();
        let primitive_count = mesh.primitives().count();
        check_count(
            "primitives per mesh",
            primitive_count,
            options.limits.max_primitives_per_mesh,
        )?;
        let mut primitives = Vec::new();
        for primitive in mesh.primitives() {
            primitives.push(import_primitive(
                mesh_index,
                mesh.name(),
                &primitive,
                buffers,
                materials.len(),
                options,
                totals,
            )?);
        }
        primitives.sort_by_key(|primitive| primitive.index);
        meshes.push(ImportedMesh {
            index: to_u32(mesh_index, "mesh index")?,
            name: mesh.name().map(str::to_owned),
            primitives,
        });
    }
    meshes.sort_by_key(|mesh| (mesh.index, mesh.name.clone()));
    Ok(meshes)
}

fn import_primitive(
    mesh_index: usize,
    mesh_name: Option<&str>,
    primitive: &gltf::Primitive<'_>,
    buffers: &[gltf::buffer::Data],
    material_count: usize,
    options: &ImportOptions,
    totals: &mut Totals,
) -> Result<ImportedPrimitive, ImportError> {
    let primitive_index = primitive.index();
    let context = match mesh_name {
        Some(name) => format!("mesh {mesh_index} ({name:?}) primitive {primitive_index}"),
        None => format!("mesh {mesh_index} primitive {primitive_index}"),
    };
    validate_attribute_sets(mesh_index, primitive)?;
    let get_buffer = |buffer: Buffer<'_>| buffers.get(buffer.index()).map(|data| data.0.as_slice());
    let reader = primitive.reader(get_buffer);

    let position_accessor =
        primitive
            .get(&Semantic::Positions)
            .ok_or(ImportError::MissingPositions {
                mesh: mesh_index,
                primitive: primitive_index,
            })?;
    check_count(
        "vertices per primitive",
        position_accessor.count(),
        options.limits.max_vertices_per_primitive,
    )?;
    let positions: Vec<[f32; 3]> = reader
        .read_positions()
        .ok_or(ImportError::MissingPositions {
            mesh: mesh_index,
            primitive: primitive_index,
        })?
        .collect();
    if positions.is_empty() {
        return Err(ImportError::Invalid(format!("{context} has zero vertices")));
    }
    ensure_finite_slice("vertex position", &context, &positions)?;
    let vertex_count = positions.len();

    let normals = reader.read_normals().map(|iter| iter.collect::<Vec<_>>());
    if let Some(normals) = &normals {
        check_attribute_len("normals", &context, normals.len(), vertex_count)?;
        ensure_finite_slice("vertex normal", &context, normals)?;
    }
    let tangents = reader.read_tangents().map(|iter| iter.collect::<Vec<_>>());
    if let Some(tangents) = &tangents {
        check_attribute_len("tangents", &context, tangents.len(), vertex_count)?;
        ensure_finite_slice("vertex tangent", &context, tangents)?;
    }

    let mut uv_sets = Vec::new();
    for set in 0..MAX_UV_SETS {
        let Some(iter) = reader.read_tex_coords(set as u32) else {
            break;
        };
        let uvs: Vec<[f32; 2]> = iter.into_f32().collect();
        check_attribute_len("UV set", &context, uvs.len(), vertex_count)?;
        ensure_finite_slice("vertex UV", &context, &uvs)?;
        uv_sets.push(uvs);
    }
    let mut color_sets = Vec::new();
    for set in 0..MAX_COLOR_SETS {
        let Some(iter) = reader.read_colors(set as u32) else {
            break;
        };
        let colors: Vec<[f32; 4]> = iter.into_rgba_f32().collect();
        check_attribute_len("color set", &context, colors.len(), vertex_count)?;
        ensure_finite_slice("vertex color", &context, &colors)?;
        color_sets.push(colors);
    }

    let joints = reader
        .read_joints(0)
        .map(|iter| iter.into_u16().collect::<Vec<_>>());
    let weights = reader
        .read_weights(0)
        .map(|iter| iter.into_f32().collect::<Vec<_>>());
    if joints.is_some() != weights.is_some() {
        return Err(ImportError::Invalid(format!(
            "{context} has only one of JOINTS_0/WEIGHTS_0"
        )));
    }
    if let Some(joints) = &joints {
        check_attribute_len("joints", &context, joints.len(), vertex_count)?;
    }
    if let Some(weights) = &weights {
        check_attribute_len("weights", &context, weights.len(), vertex_count)?;
        ensure_finite_slice("vertex weight", &context, weights)?;
    }

    let source_indices: Vec<u32> = match reader.read_indices() {
        Some(indices) => indices.into_u32().collect(),
        None => (0..vertex_count as u32).collect(),
    };
    check_count(
        "indices per primitive",
        source_indices.len(),
        options.limits.max_indices_per_primitive,
    )?;
    for (position, index) in source_indices.iter().enumerate() {
        if *index as usize >= vertex_count {
            return Err(ImportError::IndexOutOfRange {
                index: *index,
                vertex_count,
                context: format!("{context} source index {position}"),
            });
        }
    }

    let (source_mode, indices) = triangle_indices(
        mesh_index,
        primitive_index,
        primitive.mode(),
        &source_indices,
        &context,
    )?;
    if indices.is_empty() {
        return Err(ImportError::Invalid(format!(
            "{context} has no triangles after topology conversion"
        )));
    }
    let source_triangles = indices.len() / 3;
    let bounds = compute_bounds(&positions, &context)?;
    let material = primitive
        .material()
        .index()
        .map(|index| {
            if index >= material_count {
                Err(ImportError::Invalid(format!(
                    "{context} references material {index}, but only {material_count} exist"
                )))
            } else {
                to_u32(index, "material index")
            }
        })
        .transpose()?;

    let source_vertices = positions.len() as u64;
    let source_index_count = indices.len() as u64;
    let mut geometry = ImportedGeometry {
        positions,
        normals,
        tangents,
        uv_sets,
        color_sets,
        joints,
        weights,
        indices,
        bounds,
        vertex_count: to_u32(vertex_count, "vertex count")?,
        triangle_count: to_u32(source_triangles, "triangle count")?,
    };
    if options.optimize {
        meshopt_ops::optimize_geometry(&mut geometry)?;
    }

    let mut lods = Vec::new();
    for level in 1..options.lods {
        let ratio = options.lod_ratio.powi(level as i32);
        lods.push(meshopt_ops::generate_lod(&geometry, level, ratio)?);
    }
    let lod_triangle_count: u64 = lods
        .iter()
        .map(|lod| u64::from(lod.geometry.triangle_count))
        .sum();

    totals.primitives += 1;
    totals.source_vertices = totals.source_vertices.saturating_add(source_vertices);
    totals.source_indices = totals.source_indices.saturating_add(source_index_count);
    totals.source_triangles = totals
        .source_triangles
        .saturating_add(source_triangles as u64);
    totals.optimized_vertices = totals
        .optimized_vertices
        .saturating_add(u64::from(geometry.vertex_count));
    totals.optimized_indices = totals
        .optimized_indices
        .saturating_add(geometry.indices.len() as u64);
    totals.optimized_triangles = totals
        .optimized_triangles
        .saturating_add(u64::from(geometry.triangle_count));
    totals.lod_triangles = totals.lod_triangles.saturating_add(lod_triangle_count);
    check_limit(
        "total vertices",
        totals.optimized_vertices.max(totals.source_vertices),
        options.limits.max_total_vertices,
    )?;
    check_limit(
        "total indices",
        totals.optimized_indices.max(totals.source_indices),
        options.limits.max_total_indices,
    )?;
    check_count(
        "primitives",
        totals.primitives as usize,
        options.limits.max_primitives,
    )?;

    Ok(ImportedPrimitive {
        index: to_u32(primitive_index, "primitive index")?,
        source_mode,
        material,
        source_triangle_count: to_u32(source_triangles, "source triangle count")?,
        geometry,
        lods,
    })
}

fn validate_attribute_sets(
    mesh_index: usize,
    primitive: &gltf::Primitive<'_>,
) -> Result<(), ImportError> {
    let mut uv_sets = [false; MAX_UV_SETS];
    let mut color_sets = [false; MAX_COLOR_SETS];
    for (semantic, _) in primitive.attributes() {
        match semantic {
            Semantic::Positions | Semantic::Normals | Semantic::Tangents => {}
            Semantic::TexCoords(set) if (set as usize) < MAX_UV_SETS => {
                uv_sets[set as usize] = true;
            }
            Semantic::TexCoords(set) => {
                return Err(ImportError::UnsupportedAttributeSet {
                    mesh: mesh_index,
                    primitive: primitive.index(),
                    semantic: "TEXCOORD",
                    set,
                });
            }
            Semantic::Colors(set) if (set as usize) < MAX_COLOR_SETS => {
                color_sets[set as usize] = true;
            }
            Semantic::Colors(set) => {
                return Err(ImportError::UnsupportedAttributeSet {
                    mesh: mesh_index,
                    primitive: primitive.index(),
                    semantic: "COLOR",
                    set,
                });
            }
            Semantic::Joints(0) | Semantic::Weights(0) => {}
            Semantic::Joints(set) => {
                return Err(ImportError::UnsupportedAttributeSet {
                    mesh: mesh_index,
                    primitive: primitive.index(),
                    semantic: "JOINTS",
                    set,
                });
            }
            Semantic::Weights(set) => {
                return Err(ImportError::UnsupportedAttributeSet {
                    mesh: mesh_index,
                    primitive: primitive.index(),
                    semantic: "WEIGHTS",
                    set,
                });
            }
        }
    }
    let context = format!("mesh {mesh_index} primitive {}", primitive.index());
    for set in 0..MAX_UV_SETS {
        if uv_sets[set] && set > 0 && !uv_sets[set - 1] {
            return Err(ImportError::Invalid(format!(
                "{context} has TEXCOORD_{set} without TEXCOORD_{}",
                set - 1
            )));
        }
    }
    for set in 0..MAX_COLOR_SETS {
        if color_sets[set] && set > 0 && !color_sets[set - 1] {
            return Err(ImportError::Invalid(format!(
                "{context} has COLOR_{set} without COLOR_{}",
                set - 1
            )));
        }
    }
    Ok(())
}

fn check_attribute_len(
    what: &str,
    context: &str,
    actual: usize,
    expected: usize,
) -> Result<(), ImportError> {
    if actual != expected {
        Err(ImportError::Invalid(format!(
            "{context} {what} length {actual} does not match vertex count {expected}"
        )))
    } else {
        Ok(())
    }
}

fn triangle_indices(
    mesh: usize,
    primitive: usize,
    mode: gltf::mesh::Mode,
    indices: &[u32],
    context: &str,
) -> Result<(PrimitiveMode, Vec<u32>), ImportError> {
    match mode {
        gltf::mesh::Mode::Triangles => {
            if !indices.len().is_multiple_of(3) {
                return Err(ImportError::Invalid(format!(
                    "{context} triangle index count {} is not a multiple of 3",
                    indices.len()
                )));
            }
            Ok((PrimitiveMode::Triangles, indices.to_vec()))
        }
        gltf::mesh::Mode::TriangleStrip => {
            let mut output = Vec::with_capacity(indices.len().saturating_mul(3));
            for index in 0..indices.len().saturating_sub(2) {
                if index % 2 == 0 {
                    output.extend_from_slice(&indices[index..index + 3]);
                } else {
                    output.push(indices[index + 1]);
                    output.push(indices[index]);
                    output.push(indices[index + 2]);
                }
            }
            Ok((PrimitiveMode::TriangleStrip, output))
        }
        gltf::mesh::Mode::TriangleFan => {
            let mut output = Vec::with_capacity(indices.len().saturating_mul(3));
            for index in 1..indices.len().saturating_sub(1) {
                output.push(indices[0]);
                output.push(indices[index]);
                output.push(indices[index + 1]);
            }
            Ok((PrimitiveMode::TriangleFan, output))
        }
        gltf::mesh::Mode::Points => Err(ImportError::UnsupportedPrimitiveMode {
            mesh,
            primitive,
            mode: "points",
        }),
        gltf::mesh::Mode::Lines => Err(ImportError::UnsupportedPrimitiveMode {
            mesh,
            primitive,
            mode: "lines",
        }),
        gltf::mesh::Mode::LineLoop => Err(ImportError::UnsupportedPrimitiveMode {
            mesh,
            primitive,
            mode: "line_loop",
        }),
        gltf::mesh::Mode::LineStrip => Err(ImportError::UnsupportedPrimitiveMode {
            mesh,
            primitive,
            mode: "line_strip",
        }),
    }
}

fn compute_bounds(positions: &[[f32; 3]], context: &str) -> Result<ImportedBounds, ImportError> {
    let mut min = [f32::INFINITY; 3];
    let mut max = [f32::NEG_INFINITY; 3];
    for position in positions {
        for axis in 0..3 {
            min[axis] = min[axis].min(position[axis]);
            max[axis] = max[axis].max(position[axis]);
        }
    }
    if !min.iter().all(|value| value.is_finite()) || !max.iter().all(|value| value.is_finite()) {
        return Err(ImportError::non_finite("bounds", context));
    }
    Ok(ImportedBounds { min, max })
}

fn import_cameras(document: &gltf::Document) -> Result<Vec<ImportedCamera>, ImportError> {
    let mut cameras = Vec::new();
    for camera in document.cameras() {
        let context = format!("camera {}", camera.index());
        let projection = match camera.projection() {
            gltf::camera::Projection::Perspective(perspective) => {
                ensure_finite("camera yfov", &context, perspective.yfov())?;
                ensure_finite("camera znear", &context, perspective.znear())?;
                if let Some(zfar) = perspective.zfar() {
                    ensure_finite("camera zfar", &context, zfar)?;
                }
                if let Some(aspect_ratio) = perspective.aspect_ratio() {
                    ensure_finite("camera aspect ratio", &context, aspect_ratio)?;
                }
                CameraProjection::Perspective {
                    yfov: perspective.yfov(),
                    znear: perspective.znear(),
                    zfar: perspective.zfar(),
                    aspect_ratio: perspective.aspect_ratio(),
                }
            }
            gltf::camera::Projection::Orthographic(orthographic) => {
                for (field, value) in [
                    ("camera xmag", orthographic.xmag()),
                    ("camera ymag", orthographic.ymag()),
                    ("camera znear", orthographic.znear()),
                    ("camera zfar", orthographic.zfar()),
                ] {
                    ensure_finite(field, &context, value)?;
                }
                CameraProjection::Orthographic {
                    xmag: orthographic.xmag(),
                    ymag: orthographic.ymag(),
                    znear: orthographic.znear(),
                    zfar: orthographic.zfar(),
                }
            }
        };
        cameras.push(ImportedCamera {
            index: to_u32(camera.index(), "camera index")?,
            name: camera.name().map(str::to_owned),
            projection,
        });
    }
    cameras.sort_by_key(|camera| (camera.index, camera.name.clone()));
    Ok(cameras)
}

fn import_lights(document: &gltf::Document) -> Result<Vec<ImportedLight>, ImportError> {
    let mut lights = Vec::new();
    let Some(iter) = document.lights() else {
        return Ok(lights);
    };
    for light in iter {
        let context = format!("light {}", light.index());
        ensure_finite_3("light color", &context, light.color())?;
        ensure_finite("light intensity", &context, light.intensity())?;
        if let Some(range) = light.range() {
            ensure_finite("light range", &context, range)?;
        }
        let (kind, spot) = match light.kind() {
            gltf::khr_lights_punctual::Kind::Directional => (LightKind::Directional, None),
            gltf::khr_lights_punctual::Kind::Point => (LightKind::Point, None),
            gltf::khr_lights_punctual::Kind::Spot {
                inner_cone_angle,
                outer_cone_angle,
            } => {
                ensure_finite("spot inner cone angle", &context, inner_cone_angle)?;
                ensure_finite("spot outer cone angle", &context, outer_cone_angle)?;
                (
                    LightKind::Spot,
                    Some(SpotLight {
                        inner_cone_angle,
                        outer_cone_angle,
                    }),
                )
            }
        };
        lights.push(ImportedLight {
            index: to_u32(light.index(), "light index")?,
            name: light.name().map(str::to_owned),
            kind,
            color: light.color(),
            intensity: light.intensity(),
            range: light.range(),
            spot,
        });
    }
    lights.sort_by_key(|light| (light.index, light.name.clone()));
    Ok(lights)
}

fn import_skins(
    document: &gltf::Document,
    buffers: &[gltf::buffer::Data],
    node_count: usize,
    limits: ImportLimits,
) -> Result<Vec<ImportedSkin>, ImportError> {
    let get_buffer = |buffer: Buffer<'_>| buffers.get(buffer.index()).map(|data| data.0.as_slice());
    let mut skins = Vec::new();
    for skin in document.skins() {
        let joints: Vec<u32> = skin.joints().map(|node| node.index() as u32).collect();
        check_count("joints per skin", joints.len(), limits.max_joints_per_skin)?;
        for joint in &joints {
            if *joint as usize >= node_count {
                return Err(ImportError::Invalid(format!(
                    "skin {} references node {joint}, but only {node_count} nodes exist",
                    skin.index()
                )));
            }
        }
        let skeleton = skin.skeleton().map(|node| node.index() as u32);
        if let Some(skeleton) = skeleton {
            if skeleton as usize >= node_count {
                return Err(ImportError::Invalid(format!(
                    "skin {} skeleton node {skeleton} is out of range",
                    skin.index()
                )));
            }
        }
        let inverse_bind_matrices =
            skin.reader(get_buffer)
                .read_inverse_bind_matrices()
                .map(|iter| {
                    iter.map(|matrix| {
                        // glTF stores MAT4 column-major; keep that layout for
                        // direct GPU upload.
                        let mut flat = [0.0f32; 16];
                        for column in 0..4 {
                            for row in 0..4 {
                                flat[column * 4 + row] = matrix[column][row];
                            }
                        }
                        flat
                    })
                    .collect::<Vec<_>>()
                });
        if let Some(matrices) = &inverse_bind_matrices {
            if matrices.len() != joints.len() {
                return Err(ImportError::Invalid(format!(
                    "skin {} has {} inverse bind matrices for {} joints",
                    skin.index(),
                    matrices.len(),
                    joints.len()
                )));
            }
            for (index, matrix) in matrices.iter().enumerate() {
                ensure_finite_floats(
                    "inverse bind matrix",
                    &format!("skin {} matrix {index}", skin.index()),
                    matrix,
                )?;
            }
        }
        skins.push(ImportedSkin {
            index: to_u32(skin.index(), "skin index")?,
            name: skin.name().map(str::to_owned),
            joints,
            skeleton,
            inverse_bind_matrices,
        });
    }
    skins.sort_by_key(|skin| (skin.index, skin.name.clone()));
    Ok(skins)
}

fn import_nodes(
    document: &gltf::Document,
    mesh_count: usize,
    skin_count: usize,
    camera_count: usize,
    light_count: usize,
    limits: ImportLimits,
) -> Result<Vec<ImportedNode>, ImportError> {
    let node_count = document.nodes().count();
    check_count("nodes", node_count, limits.max_nodes)?;
    let mut parents = vec![None; node_count];
    for node in document.nodes() {
        for child in node.children() {
            let child_index = child.index();
            if parents[child_index].is_some() {
                return Err(ImportError::Invalid(format!(
                    "node {child_index} has more than one parent"
                )));
            }
            parents[child_index] = Some(node.index() as u32);
        }
    }

    let mut nodes = Vec::new();
    for node in document.nodes() {
        let context = format!("node {}", node.index());
        let (translation, rotation, scale) = node.transform().decomposed();
        ensure_finite_3("node translation", &context, translation)?;
        ensure_finite_4("node rotation", &context, rotation)?;
        ensure_finite_3("node scale", &context, scale)?;
        let mesh = node.mesh().map(|mesh| mesh.index());
        if let Some(mesh) = mesh {
            if mesh >= mesh_count {
                return Err(ImportError::Invalid(format!(
                    "{context} references mesh {mesh}, but only {mesh_count} exist"
                )));
            }
        }
        let skin = node.skin().map(|skin| skin.index());
        if let Some(skin) = skin {
            if skin >= skin_count {
                return Err(ImportError::Invalid(format!(
                    "{context} references skin {skin}, but only {skin_count} exist"
                )));
            }
        }
        let camera = node.camera().map(|camera| camera.index());
        if let Some(camera) = camera {
            if camera >= camera_count {
                return Err(ImportError::Invalid(format!(
                    "{context} references camera {camera}, but only {camera_count} exist"
                )));
            }
        }
        let light = node.light().map(|light| light.index());
        if let Some(light) = light {
            if light >= light_count {
                return Err(ImportError::Invalid(format!(
                    "{context} references light {light}, but only {light_count} exist"
                )));
            }
        }
        nodes.push(ImportedNode {
            index: to_u32(node.index(), "node index")?,
            name: node.name().map(str::to_owned),
            parent: parents[node.index()],
            translation,
            rotation,
            scale,
            mesh: mesh.map(|index| to_u32(index, "mesh index")).transpose()?,
            skin: skin.map(|index| to_u32(index, "skin index")).transpose()?,
            camera: camera
                .map(|index| to_u32(index, "camera index"))
                .transpose()?,
            light: light
                .map(|index| to_u32(index, "light index"))
                .transpose()?,
        });
    }
    nodes.sort_by_key(|node| (node.index, node.name.clone()));
    validate_node_cycles(&nodes)?;
    Ok(nodes)
}

fn validate_node_cycles(nodes: &[ImportedNode]) -> Result<(), ImportError> {
    for node in nodes {
        let mut current = node.parent;
        let mut steps = 0usize;
        while let Some(parent) = current {
            if parent == node.index {
                return Err(ImportError::Invalid(format!(
                    "node parent cycle at node {}",
                    node.index
                )));
            }
            let parent_node = nodes.get(parent as usize).ok_or_else(|| {
                ImportError::Invalid(format!(
                    "node {} parent {parent} is out of range",
                    node.index
                ))
            })?;
            current = parent_node.parent;
            steps += 1;
            if steps > nodes.len() {
                return Err(ImportError::Invalid(format!(
                    "node parent cycle at node {}",
                    node.index
                )));
            }
        }
    }
    Ok(())
}

fn import_animations(
    document: &gltf::Document,
    buffers: &[gltf::buffer::Data],
    node_count: usize,
    limits: ImportLimits,
) -> Result<Vec<ImportedAnimation>, ImportError> {
    let mut animations = Vec::new();
    for animation in document.animations() {
        let animation_index = animation.index();
        let sampler_count = animation.samplers().count();
        let channel_count = animation.channels().count();
        check_count(
            "samplers per animation",
            sampler_count,
            limits.max_samplers_per_animation,
        )?;
        check_count(
            "channels per animation",
            channel_count,
            limits.max_channels_per_animation,
        )?;
        let mut samplers: Vec<Option<ImportedAnimationSampler>> = vec![None; sampler_count];
        let mut sampler_paths: Vec<Option<AnimationPath>> = vec![None; sampler_count];
        let mut channels = Vec::new();
        for channel in animation.channels() {
            let channel_index = channel.index();
            let sampler_index = channel.sampler().index();
            if sampler_index >= sampler_count {
                return Err(ImportError::InvalidAnimationChannel {
                    animation: animation_index,
                    channel: to_u32(channel_index, "channel index")?,
                    detail: format!("sampler {sampler_index} is out of range"),
                });
            }
            let path = animation_path(channel.target().property());
            let target_node = channel.target().node().index();
            if target_node >= node_count {
                return Err(ImportError::InvalidAnimationChannel {
                    animation: animation_index,
                    channel: to_u32(channel_index, "channel index")?,
                    detail: format!("target node {target_node} is out of range"),
                });
            }
            match sampler_paths[sampler_index] {
                None => sampler_paths[sampler_index] = Some(path),
                Some(existing) if existing == path => {}
                Some(existing) => {
                    return Err(ImportError::InvalidAnimationChannel {
                        animation: animation_index,
                        channel: to_u32(channel_index, "channel index")?,
                        detail: format!(
                            "sampler {sampler_index} is used for both {existing:?} and {path:?}"
                        ),
                    });
                }
            }
            if samplers[sampler_index].is_none() {
                samplers[sampler_index] = Some(read_animation_sampler(
                    &channel,
                    animation_index,
                    sampler_index,
                    buffers,
                    limits,
                )?);
            }
            channels.push((
                to_u32(channel_index, "channel index")?,
                ImportedAnimationChannel {
                    index: to_u32(channel_index, "channel index")?,
                    sampler: to_u32(sampler_index, "sampler index")?,
                    target_node: to_u32(target_node, "node index")?,
                    path,
                },
            ));
        }
        let mut sampler_values: Vec<ImportedAnimationSampler> =
            samplers.into_iter().flatten().collect();
        sampler_values.sort_by_key(|sampler| sampler.index);
        channels.sort_by_key(|(index, _)| *index);
        animations.push(ImportedAnimation {
            index: to_u32(animation_index, "animation index")?,
            name: animation.name().map(str::to_owned),
            samplers: sampler_values,
            channels: channels.into_iter().map(|(_, channel)| channel).collect(),
        });
    }
    animations.sort_by_key(|animation| (animation.index, animation.name.clone()));
    Ok(animations)
}

fn read_animation_sampler(
    channel: &gltf::animation::Channel<'_>,
    animation: usize,
    sampler_index: usize,
    buffers: &[gltf::buffer::Data],
    limits: ImportLimits,
) -> Result<ImportedAnimationSampler, ImportError> {
    let reader = channel
        .reader(|buffer: Buffer<'_>| buffers.get(buffer.index()).map(|data| data.0.as_slice()));
    let context = format!("animation {animation} sampler {sampler_index}");
    let sampler = to_u32(sampler_index, "sampler index")?;
    let input: Vec<f32> = reader
        .read_inputs()
        .ok_or(ImportError::InvalidAnimationSampler {
            animation,
            sampler,
            detail: "input accessor cannot be read".to_owned(),
        })?
        .collect();
    check_count("animation keys", input.len(), limits.max_animation_keys)?;
    ensure_finite_floats("animation key time", &context, &input)?;
    for window in input.windows(2) {
        if window[0].partial_cmp(&window[1]) != Some(std::cmp::Ordering::Less) {
            return Err(ImportError::InvalidAnimationSampler {
                animation,
                sampler,
                detail: format!(
                    "key times are not strictly increasing: {} then {}",
                    window[0], window[1]
                ),
            });
        }
    }

    let interpolation = match channel.sampler().interpolation() {
        gltf::animation::Interpolation::Linear => Interpolation::Linear,
        gltf::animation::Interpolation::Step => Interpolation::Step,
        gltf::animation::Interpolation::CubicSpline => Interpolation::CubicSpline,
    };
    let output = match reader.read_outputs() {
        Some(gltf::animation::util::ReadOutputs::Translations(iter)) => {
            AnimationOutput::Translations(iter.collect())
        }
        Some(gltf::animation::util::ReadOutputs::Rotations(iter)) => {
            AnimationOutput::Rotations(iter.into_f32().collect())
        }
        Some(gltf::animation::util::ReadOutputs::Scales(iter)) => {
            AnimationOutput::Scales(iter.collect())
        }
        Some(gltf::animation::util::ReadOutputs::MorphTargetWeights(iter)) => {
            AnimationOutput::MorphTargetWeights(iter.into_f32().collect())
        }
        None => {
            return Err(ImportError::InvalidAnimationSampler {
                animation,
                sampler,
                detail: "output accessor cannot be read".to_owned(),
            });
        }
    };

    let output_len = match &output {
        AnimationOutput::Translations(values) => {
            ensure_finite_slice("animation translation", &context, values)?;
            values.len()
        }
        AnimationOutput::Rotations(values) => {
            ensure_finite_slice("animation rotation", &context, values)?;
            values.len()
        }
        AnimationOutput::Scales(values) => {
            ensure_finite_slice("animation scale", &context, values)?;
            values.len()
        }
        AnimationOutput::MorphTargetWeights(values) => {
            ensure_finite_floats("animation weight", &context, values)?;
            values.len()
        }
    };
    let weights = matches!(output, AnimationOutput::MorphTargetWeights(_));
    let expected = match interpolation {
        Interpolation::CubicSpline => input.len().saturating_mul(3),
        Interpolation::Linear | Interpolation::Step => input.len(),
    };
    // Morph target weight outputs contain one value per target per key; the
    // target count is not part of this sampler, so only validate the
    // relationship for TRS tracks.
    if !weights && output_len != expected {
        return Err(ImportError::InvalidAnimationSampler {
            animation,
            sampler,
            detail: format!(
                "output length {output_len} does not match {} key times and {interpolation:?}",
                input.len()
            ),
        });
    }

    Ok(ImportedAnimationSampler {
        index: sampler,
        interpolation,
        input,
        output,
    })
}

fn animation_path(property: gltf::animation::Property) -> AnimationPath {
    match property {
        gltf::animation::Property::Translation => AnimationPath::Translation,
        gltf::animation::Property::Rotation => AnimationPath::Rotation,
        gltf::animation::Property::Scale => AnimationPath::Scale,
        gltf::animation::Property::MorphTargetWeights => AnimationPath::Weights,
    }
}

fn ensure_finite(field: &'static str, context: &str, value: f32) -> Result<(), ImportError> {
    if value.is_finite() {
        Ok(())
    } else {
        Err(ImportError::non_finite(field, context))
    }
}

fn ensure_finite_3(field: &'static str, context: &str, value: [f32; 3]) -> Result<(), ImportError> {
    if let Some(component) = value.iter().position(|value| !value.is_finite()) {
        return Err(ImportError::non_finite(
            field,
            format!("{context} component {component}"),
        ));
    }
    Ok(())
}

fn ensure_finite_4(field: &'static str, context: &str, value: [f32; 4]) -> Result<(), ImportError> {
    if let Some(component) = value.iter().position(|value| !value.is_finite()) {
        return Err(ImportError::non_finite(
            field,
            format!("{context} component {component}"),
        ));
    }
    Ok(())
}

fn ensure_finite_floats(
    field: &'static str,
    context: &str,
    values: &[f32],
) -> Result<(), ImportError> {
    if let Some(index) = values.iter().position(|value| !value.is_finite()) {
        return Err(ImportError::non_finite(
            field,
            format!("{context} index {index}"),
        ));
    }
    Ok(())
}

fn ensure_finite_slice<const N: usize>(
    field: &'static str,
    context: &str,
    values: &[[f32; N]],
) -> Result<(), ImportError> {
    for (index, value) in values.iter().enumerate() {
        if let Some(component) = value.iter().position(|value| !value.is_finite()) {
            return Err(ImportError::non_finite(
                field,
                format!("{context} vertex {index} component {component}"),
            ));
        }
    }
    Ok(())
}

fn sort_scene(scene: &mut ImportedScene) {
    scene
        .nodes
        .sort_by_key(|node| (node.index, node.name.clone()));
    scene
        .meshes
        .sort_by_key(|mesh| (mesh.index, mesh.name.clone()));
    for mesh in &mut scene.meshes {
        mesh.primitives.sort_by_key(|primitive| primitive.index);
        for primitive in &mut mesh.primitives {
            primitive.lods.sort_by_key(|lod| lod.level);
        }
    }
    scene
        .materials
        .sort_by_key(|material| (material.index, material.name.clone()));
    scene
        .textures
        .sort_by_key(|texture| (texture.index, texture.name.clone()));
    scene
        .skins
        .sort_by_key(|skin| (skin.index, skin.name.clone()));
    scene
        .animations
        .sort_by_key(|animation| (animation.index, animation.name.clone()));
    for animation in &mut scene.animations {
        animation.samplers.sort_by_key(|sampler| sampler.index);
        animation.channels.sort_by_key(|channel| channel.index);
    }
    scene
        .cameras
        .sort_by_key(|camera| (camera.index, camera.name.clone()));
    scene
        .lights
        .sort_by_key(|light| (light.index, light.name.clone()));
}
