//! `oncraft-gltf-import` CLI.
//!
//! Exit codes are stable: 0 success/help, 2 usage, 3 import/content error,
//! 4 filesystem I/O error. Output is deterministic: pretty JSON with struct
//! field order, sorted collections and content-addressed texture blobs.
//!
//! `--out` writes the scene JSON plus `textures/` blobs. `--ocpk` packs the same
//! in-memory JSON and blobs into an OCPK v1 file; either flag may be used alone
//! and both may be used together.

use std::collections::BTreeMap;
use std::fmt::Write as _;
use std::path::{Path, PathBuf};

use oncraft_render_pack::{AssetKind, PackEntry, PackStats};

use crate::error::ImportError;
use crate::import::{import_path, ImportOptions, ImportResult};
use crate::schema::ImportedTexture;
use crate::sha256;

pub const USAGE: &str = "\
oncraft-gltf-import — deterministic glTF/GLB import for OnCraft

USAGE:
    oncraft-gltf-import --in <MODEL> --out <IMPORTED.JSON> [OPTIONS]
    oncraft-gltf-import --in <MODEL> --ocpk <OUT.OCPK> [OPTIONS]

OPTIONS:
    --in <PATH>         Input .gltf or .glb file
    --out <PATH>        Output JSON; texture blobs are written to <dir>/textures/
    --ocpk <PATH>       Pack the scene JSON and texture blobs into OCPK v1
    --lods <N>          Total LOD levels including level 0 (default: 1, max: 8)
    --lod-ratio <R>     Triangle ratio for each successive LOD (default: 0.5)
    --no-optimize       Skip vertex-cache/fetch optimization on the base mesh
    --max-texture <N>   Maximum texture width/height in pixels (default: 4096)
    -h, --help          Print this help

At least one of --out or --ocpk is required.

EXIT CODES:
    0  success
    2  usage error
    3  import/content error
    4  filesystem I/O error
";

const DEFAULT_LODS: u32 = 1;
const DEFAULT_LOD_RATIO: f32 = 0.5;
const DEFAULT_MAX_TEXTURE: u32 = 4096;
const MAX_LODS: u32 = 8;
const MAX_TEXTURE_DIMENSION: u32 = 16_384;

/// Canonical scene entry id inside a cooked OCPK pack.
pub const SCENE_ENTRY_ID: &str = "scene/imported.json";
/// Stable, clock-free metadata written next to the scene entry.
pub const SCENE_ENTRY_METADATA: &str = r#"{"importerId":"gltf","importerVersion":1}"#;

#[derive(Debug, Clone, PartialEq)]
pub struct CliOptions {
    pub input: PathBuf,
    pub output: Option<PathBuf>,
    pub ocpk: Option<PathBuf>,
    pub lods: u32,
    pub lod_ratio: f32,
    pub optimize: bool,
    pub max_texture: u32,
}

/// Run the CLI with already-collected arguments (without the program name).
pub fn run_cli(
    args: impl Iterator<Item = String>,
    out: &mut dyn std::io::Write,
    err: &mut dyn std::io::Write,
) -> i32 {
    let options = match parse_options(args) {
        Ok(Some(options)) => options,
        Ok(None) => {
            let _ = writeln!(out, "{USAGE}");
            return 0;
        }
        Err(message) => {
            let _ = writeln!(err, "oncraft-gltf-import: {message}");
            let _ = writeln!(err, "{USAGE}");
            return 2;
        }
    };
    match execute(&options, out) {
        Ok(()) => 0,
        Err(error) => {
            let _ = writeln!(err, "oncraft-gltf-import: {error}");
            if error.is_io() {
                4
            } else {
                3
            }
        }
    }
}

fn parse_options(mut args: impl Iterator<Item = String>) -> Result<Option<CliOptions>, String> {
    let mut input = None;
    let mut output = None;
    let mut ocpk = None;
    let mut lods = DEFAULT_LODS;
    let mut lod_ratio = DEFAULT_LOD_RATIO;
    let mut optimize = true;
    let mut max_texture = DEFAULT_MAX_TEXTURE;

    while let Some(arg) = args.next() {
        if arg == "-h" || arg == "--help" {
            return Ok(None);
        }
        let flag = arg
            .strip_prefix("--")
            .ok_or_else(|| format!("unexpected argument '{arg}'"))?;
        let (key, inline) = match flag.split_once('=') {
            Some((key, value)) => (key, Some(value.to_owned())),
            None => (flag, None),
        };
        match key {
            "in" => input = Some(PathBuf::from(option_value(&mut args, inline, key)?)),
            "out" => output = Some(PathBuf::from(option_value(&mut args, inline, key)?)),
            "ocpk" => ocpk = Some(PathBuf::from(option_value(&mut args, inline, key)?)),
            "lods" => {
                let value = option_value(&mut args, inline, key)?;
                lods = value
                    .parse::<u32>()
                    .map_err(|_| format!("invalid --lods value '{value}'"))?;
                if lods == 0 || lods > MAX_LODS {
                    return Err(format!("--lods must be between 1 and {MAX_LODS}"));
                }
            }
            "lod-ratio" => {
                let value = option_value(&mut args, inline, key)?;
                lod_ratio = value
                    .parse::<f32>()
                    .map_err(|_| format!("invalid --lod-ratio value '{value}'"))?;
                if !lod_ratio.is_finite() || lod_ratio <= 0.0 || lod_ratio > 1.0 {
                    return Err("--lod-ratio must be finite and in (0, 1]".to_owned());
                }
            }
            "max-texture" => {
                let value = option_value(&mut args, inline, key)?;
                max_texture = value
                    .parse::<u32>()
                    .map_err(|_| format!("invalid --max-texture value '{value}'"))?;
                if max_texture == 0 || max_texture > MAX_TEXTURE_DIMENSION {
                    return Err(format!(
                        "--max-texture must be between 1 and {MAX_TEXTURE_DIMENSION}"
                    ));
                }
            }
            "no-optimize" => {
                if inline.is_some() {
                    return Err("--no-optimize does not take a value".to_owned());
                }
                optimize = false;
            }
            _ => return Err(format!("unknown option '--{key}'")),
        }
    }

    let input = input.ok_or_else(|| "missing required --in <PATH>".to_owned())?;
    if output.is_none() && ocpk.is_none() {
        return Err("missing required --out <PATH> or --ocpk <PATH>".to_owned());
    }
    Ok(Some(CliOptions {
        input,
        output,
        ocpk,
        lods,
        lod_ratio,
        optimize,
        max_texture,
    }))
}

fn option_value(
    args: &mut impl Iterator<Item = String>,
    inline: Option<String>,
    key: &str,
) -> Result<String, String> {
    inline
        .or_else(|| args.next())
        .ok_or_else(|| format!("missing value for --{key}"))
}

fn execute(options: &CliOptions, out: &mut dyn std::io::Write) -> Result<(), ImportError> {
    let mut import_options = ImportOptions {
        optimize: options.optimize,
        lods: options.lods,
        lod_ratio: options.lod_ratio,
        ..ImportOptions::default()
    };
    import_options.limits.max_texture_dimension = options.max_texture;
    let result = import_path(&options.input, &import_options)?;
    let json = serde_json::to_vec_pretty(&result.scene)
        .map_err(|error| ImportError::Serialize(error.to_string()))?;
    let mut json = json;
    json.push(b'\n');
    let json_hash = sha256::hex(&sha256::digest(&json));

    // Content-addressed blobs deduplicate by path; the BTreeMap keeps the
    // diagnostic list and pack inputs in a stable order.
    let mut textures: BTreeMap<&str, &ImportedTexture> = BTreeMap::new();
    for texture in &result.scene.textures {
        textures.entry(texture.blob.as_str()).or_insert(texture);
    }

    if let Some(output) = &options.output {
        let out_dir = output
            .parent()
            .filter(|parent| !parent.as_os_str().is_empty())
            .unwrap_or_else(|| Path::new("."));
        std::fs::create_dir_all(out_dir)
            .map_err(|error| ImportError::OutputIo(format!("{}: {error}", out_dir.display())))?;
        let texture_dir = out_dir.join("textures");
        std::fs::create_dir_all(&texture_dir).map_err(|error| {
            ImportError::OutputIo(format!("{}: {error}", texture_dir.display()))
        })?;

        for (blob, texture) in &textures {
            let path = out_dir.join(blob);
            if let Some(parent) = path.parent() {
                std::fs::create_dir_all(parent).map_err(|error| {
                    ImportError::OutputIo(format!("{}: {error}", parent.display()))
                })?;
            }
            std::fs::write(&path, texture.bytes())
                .map_err(|error| ImportError::OutputIo(format!("{}: {error}", path.display())))?;
        }
        std::fs::write(output, &json)
            .map_err(|error| ImportError::OutputIo(format!("{}: {error}", output.display())))?;
    }

    let mut pack = None;
    if let Some(ocpk) = &options.ocpk {
        let mut entries = Vec::with_capacity(textures.len() + 1);
        entries.push(
            PackEntry::new(SCENE_ENTRY_ID, AssetKind::Model, json.clone())
                .with_metadata(SCENE_ENTRY_METADATA),
        );
        for (blob, texture) in &textures {
            entries.push(PackEntry::new(
                *blob,
                AssetKind::Texture,
                texture.bytes().to_vec(),
            ));
        }
        let stats = oncraft_render_pack::write(ocpk, entries).map_err(map_pack_error)?;
        pack = Some((ocpk.as_path(), stats));
    }

    print_report(out, options, &result, &json_hash, &textures, pack);
    Ok(())
}

fn map_pack_error(error: oncraft_render_pack::PackError) -> ImportError {
    if error.is_io() {
        ImportError::OutputIo(error.to_string())
    } else {
        ImportError::Pack(error.to_string())
    }
}

fn print_report(
    out: &mut dyn std::io::Write,
    options: &CliOptions,
    result: &ImportResult,
    json_hash: &str,
    textures: &BTreeMap<&str, &ImportedTexture>,
    pack: Option<(&Path, PackStats)>,
) {
    let stats = result.scene.stats;
    let mut report = String::new();
    let _ = writeln!(report, "imported {}", options.input.display());
    if let Some(output) = &options.output {
        let _ = writeln!(report, "  json {}", output.display());
    }
    if let Some(ocpk) = &options.ocpk {
        let _ = writeln!(report, "  ocpk {}", ocpk.display());
    }
    let _ = writeln!(report, "  json-sha256 {json_hash}");
    let _ = writeln!(
        report,
        "  nodes {} meshes {} primitives {} materials {} textures {} skins {} animations {} cameras {} lights {}",
        stats.node_count,
        stats.mesh_count,
        stats.primitive_count,
        stats.material_count,
        stats.texture_count,
        stats.skin_count,
        stats.animation_count,
        stats.camera_count,
        stats.light_count
    );
    let _ = writeln!(
        report,
        "  vertices source {} optimized {}",
        stats.source_vertex_count, stats.optimized_vertex_count
    );
    let _ = writeln!(
        report,
        "  triangles source {} optimized {} lod {}",
        stats.source_triangle_count, stats.optimized_triangle_count, stats.lod_triangle_count
    );
    let _ = writeln!(report, "  texture-bytes {}", stats.texture_bytes);
    for (path, texture) in textures {
        let _ = writeln!(
            report,
            "  blob {path} sha256={} bytes={}",
            texture.sha256,
            texture.bytes().len()
        );
    }
    if let Some((path, stats)) = pack {
        let _ = writeln!(
            report,
            "  pack {} sha256={} bytes={} entries={}",
            path.display(),
            stats.sha256_hex(),
            stats.size,
            stats.entry_count
        );
    }
    let _ = out.write_all(report.as_bytes());
}
