//! Versioned scene-edit documents.
//!
//! A scene edit is a small JSON layer over an existing cooked/glTF scene:
//! it stores the current world matrix of every draw and a relative reference to
//! the base asset. Loading the edit re-runs the normal loader (textures,
//! materials, skins and animations stay exactly as authored) and then applies
//! the saved matrices. This keeps saves deterministic and avoids duplicating
//! geometry, blobs or animation data.
//!
//! The format is deliberately separate from `oncraft.gltf`:
//!
//! ```json
//! {
//!   "format": "oncraft.scene-edit",
//!   "version": 2,
//!   "baseSha256": "9f2c…",
//!   "base": "scene.json",
//!   "draws": [{ "draw": 0, "model": [16 column-major floats] }]
//! }
//! ```
//!
//! Version 1 documents (no `baseSha256`) still load; the next save upgrades
//! them to version 2.

use std::collections::BTreeSet;
use std::path::{Component, Path, PathBuf};

use glam::Mat4;
use oncraft_asset::sha256;
use serde::{Deserialize, Serialize};

use crate::model_scene::{LoadedModelScene, ModelSceneLoadError, SceneLoadOptions, SceneSource};

pub const FORMAT: &str = "oncraft.scene-edit";
/// Current writer version. Version 1 documents (no `baseSha256`) still load.
pub const VERSION: u32 = 2;
/// Oldest supported schema version.
pub const MIN_VERSION: u32 = 1;

#[derive(Debug)]
pub enum SceneEditError {
    Io(String),
    Json(String),
    Invalid(String),
    /// The base scene failed to load; the text is already user-facing.
    Base(String),
}

impl std::fmt::Display for SceneEditError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Io(detail) => write!(formatter, "scene edit I/O: {detail}"),
            Self::Json(detail) => write!(formatter, "scene edit JSON: {detail}"),
            Self::Invalid(detail) => write!(formatter, "invalid scene edit: {detail}"),
            Self::Base(detail) => write!(formatter, "scene edit base: {detail}"),
        }
    }
}

impl std::error::Error for SceneEditError {}

impl SceneEditError {
    pub fn into_load_error(self) -> ModelSceneLoadError {
        match self {
            Self::Io(detail) => ModelSceneLoadError::Io(detail),
            Self::Json(detail) => ModelSceneLoadError::Json(detail),
            Self::Invalid(detail) => ModelSceneLoadError::Invalid {
                what: "scene edit",
                detail,
            },
            Self::Base(detail) => ModelSceneLoadError::Invalid {
                what: "scene edit base",
                detail,
            },
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct SceneEditStats {
    pub bytes: u64,
    pub draws: usize,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
struct SceneEditFile {
    format: String,
    version: u32,
    /// SHA-256 of the base file bytes. Required by version 2, optional for
    /// legacy version 1 documents.
    #[serde(
        rename = "baseSha256",
        default,
        skip_serializing_if = "Option::is_none"
    )]
    base_sha256: Option<String>,
    base: String,
    draws: Vec<SceneEditDraw>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
struct SceneEditDraw {
    draw: u32,
    /// Column-major 4x4 world matrix, matching `Mat4::to_cols_array`.
    model: [f32; 16],
}

/// A validated edit document after path resolution and base verification.
#[derive(Debug, Clone, PartialEq)]
pub(crate) struct ParsedEdit {
    pub base_path: PathBuf,
    /// Draw index plus its world matrix, in document order.
    pub draws: Vec<(usize, Mat4)>,
    /// Non-fatal issues, e.g. an unverified base when the caller asked to
    /// ignore a stale hash.
    pub warnings: Vec<String>,
}

/// Cheap format sniff used before the regular cooked-scene parser.
pub fn looks_like_edit(bytes: &[u8]) -> bool {
    serde_json::from_slice::<serde_json::Value>(bytes)
        .ok()
        .and_then(|value| value.get("format")?.as_str().map(str::to_owned))
        .is_some_and(|format| format == FORMAT)
}

/// Load a scene-edit document and its base scene.
pub fn load(path: &Path, bytes: &[u8]) -> Result<LoadedModelScene, SceneEditError> {
    load_with_depth(path, bytes, 0, SceneLoadOptions::default())
}

/// Parse an edit document, resolve the base path and verify its hash.
pub(crate) fn parse(
    path: &Path,
    bytes: &[u8],
    options: SceneLoadOptions,
) -> Result<ParsedEdit, SceneEditError> {
    let document: SceneEditFile = serde_json::from_slice(bytes)
        .map_err(|error| SceneEditError::Json(format!("{}: {error}", path.display())))?;
    if document.format != FORMAT {
        return Err(SceneEditError::Invalid(format!(
            "format '{}', expected '{FORMAT}'",
            document.format
        )));
    }
    if !(MIN_VERSION..=VERSION).contains(&document.version) {
        return Err(SceneEditError::Invalid(format!(
            "schema version {}, expected {MIN_VERSION}..={VERSION}",
            document.version
        )));
    }
    let base = PathBuf::from(&document.base);
    let base_path = if base.is_absolute() {
        base
    } else {
        path.parent().unwrap_or_else(|| Path::new(".")).join(base)
    };
    if same_path(&base_path, path) {
        return Err(SceneEditError::Invalid(
            "base scene points to the edit document itself".to_string(),
        ));
    }

    let mut warnings = Vec::new();
    if document.version >= 2 && document.base_sha256.as_deref().is_none_or(str::is_empty) {
        return Err(SceneEditError::Invalid(
            "schema version 2 requires baseSha256".to_string(),
        ));
    }
    if let Some(expected) = document
        .base_sha256
        .as_deref()
        .filter(|hash| !hash.is_empty())
    {
        let base_bytes = std::fs::read(&base_path)
            .map_err(|error| SceneEditError::Io(format!("{}: {error}", base_path.display())))?;
        let actual = sha256::hex(&sha256::digest(&base_bytes));
        if !actual.eq_ignore_ascii_case(expected) {
            let detail = format!(
                "base scene changed since the edit was saved: {} is {actual}, expected {}; \
                 re-create the edit or pass --ignore-scene-hash to load it anyway",
                base_path.display(),
                expected
            );
            if options.verify_base_hash {
                return Err(SceneEditError::Invalid(detail));
            }
            warnings.push(detail);
        }
    }

    let mut seen = BTreeSet::new();
    let mut draws = Vec::with_capacity(document.draws.len());
    for edit in &document.draws {
        if !seen.insert(edit.draw) {
            return Err(SceneEditError::Invalid(format!(
                "draw {} appears more than once",
                edit.draw
            )));
        }
        let model = Mat4::from_cols_array(&edit.model);
        if !model.is_finite() {
            return Err(SceneEditError::Invalid(format!(
                "draw {} has a non-finite matrix",
                edit.draw
            )));
        }
        draws.push((edit.draw as usize, model));
    }

    Ok(ParsedEdit {
        base_path,
        draws,
        warnings,
    })
}

pub(crate) fn load_with_depth(
    path: &Path,
    bytes: &[u8],
    depth: u32,
    options: SceneLoadOptions,
) -> Result<LoadedModelScene, SceneEditError> {
    let edit = parse(path, bytes, options)?;
    let mut loaded =
        crate::model_scene::load_model_scene_depth(&edit.base_path, depth + 1, options).map_err(
            |error| SceneEditError::Base(format!("{}: {error}", edit.base_path.display())),
        )?;

    for (index, model) in &edit.draws {
        let Some(draw) = loaded.scene.draws.get_mut(*index) else {
            return Err(SceneEditError::Invalid(format!(
                "draw {index} is outside the {} draws of {}",
                loaded.scene.draws.len(),
                edit.base_path.display()
            )));
        };
        draw.model = *model;
    }

    loaded.path = path.to_path_buf();
    loaded.base_path = edit.base_path;
    loaded.source = SceneSource::Edit;
    loaded.warnings.extend(edit.warnings);
    loaded.recompute_bounds();
    Ok(loaded)
}

/// Write every current draw matrix to a scene-edit document. Writing all draws
/// (not only the changed ones) makes a save idempotent and preserves edits when
/// an already-edited document is reopened and saved again.
pub fn write(loaded: &LoadedModelScene, path: &Path) -> Result<SceneEditStats, SceneEditError> {
    let mut draws = Vec::with_capacity(loaded.scene.draws.len());
    for (index, draw) in loaded.scene.draws.iter().enumerate() {
        let draw_index = u32::try_from(index)
            .map_err(|_| SceneEditError::Invalid("draw index does not fit u32".to_string()))?;
        draws.push(SceneEditDraw {
            draw: draw_index,
            model: draw.model.to_cols_array(),
        });
    }
    let base_bytes = std::fs::read(&loaded.base_path)
        .map_err(|error| SceneEditError::Io(format!("{}: {error}", loaded.base_path.display())))?;
    let document = SceneEditFile {
        format: FORMAT.to_string(),
        version: VERSION,
        base_sha256: Some(sha256::hex(&sha256::digest(&base_bytes))),
        base: relative_base(path, &loaded.base_path),
        draws,
    };
    let bytes = serde_json::to_vec_pretty(&document)
        .map_err(|error| SceneEditError::Json(error.to_string()))?;
    write_atomic(path, &bytes)?;
    Ok(SceneEditStats {
        bytes: bytes.len() as u64,
        draws: document.draws.len(),
    })
}

/// Path stored in the document: relative to the edit file when both live on the
/// same root, otherwise the absolute base path. Always uses `/` separators.
fn relative_base(edit_path: &Path, base_path: &Path) -> String {
    let from = edit_path.parent().unwrap_or_else(|| Path::new("."));
    relative_path(from, base_path)
        .to_string_lossy()
        .replace('\\', "/")
}

fn relative_path(from_dir: &Path, to: &Path) -> PathBuf {
    let from = std::path::absolute(from_dir).unwrap_or_else(|_| from_dir.to_path_buf());
    let to = std::path::absolute(to).unwrap_or_else(|_| to.to_path_buf());
    let from_parts: Vec<Component<'_>> = from.components().collect();
    let to_parts: Vec<Component<'_>> = to.components().collect();
    let common = from_parts
        .iter()
        .zip(&to_parts)
        .take_while(|(a, b)| a == b)
        .count();
    if common == 0 {
        return to;
    }
    let mut result = PathBuf::new();
    for _ in common..from_parts.len() {
        result.push("..");
    }
    for component in &to_parts[common..] {
        result.push(component.as_os_str());
    }
    if result.as_os_str().is_empty() {
        result.push(".");
    }
    result
}

pub(crate) fn same_path(a: &Path, b: &Path) -> bool {
    let absolute = |path: &Path| std::path::absolute(path).unwrap_or_else(|_| path.to_path_buf());
    #[cfg(windows)]
    {
        absolute(a)
            .to_string_lossy()
            .eq_ignore_ascii_case(&absolute(b).to_string_lossy())
    }
    #[cfg(not(windows))]
    {
        absolute(a) == absolute(b)
    }
}

fn write_atomic(path: &Path, bytes: &[u8]) -> Result<(), SceneEditError> {
    if let Some(parent) = path.parent() {
        if !parent.as_os_str().is_empty() {
            std::fs::create_dir_all(parent)
                .map_err(|error| SceneEditError::Io(format!("{}: {error}", parent.display())))?;
        }
    }
    let mut temporary = path.as_os_str().to_os_string();
    temporary.push(".tmp");
    let temporary = PathBuf::from(temporary);
    std::fs::write(&temporary, bytes)
        .map_err(|error| SceneEditError::Io(format!("{}: {error}", temporary.display())))?;
    match std::fs::rename(&temporary, path) {
        Ok(()) => Ok(()),
        Err(_) => {
            if path.exists() {
                let _ = std::fs::remove_file(path);
            }
            std::fs::rename(&temporary, path).map_err(|error| {
                let _ = std::fs::remove_file(&temporary);
                SceneEditError::Io(format!("{}: {error}", path.display()))
            })
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::model_scene::{load_model_scene, load_model_scene_with_options};
    use glam::Vec3;

    fn fixture() -> PathBuf {
        Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/model-scene/scene.json")
    }

    fn temp_dir(name: &str) -> PathBuf {
        let directory =
            std::env::temp_dir().join(format!("oncraft-scene-edit-{}-{name}", std::process::id()));
        std::fs::create_dir_all(&directory).expect("temp directory");
        directory
    }

    #[test]
    fn write_and_load_round_trip_every_draw() {
        let directory = temp_dir("round-trip");
        let edit_path = directory.join("scene.scene-edit.json");
        let base = fixture();
        let mut loaded = load_model_scene(&base).expect("base scene");
        let moved = Mat4::from_translation(Vec3::new(3.0, 4.0, 5.0))
            * Mat4::from_rotation_y(0.35)
            * Mat4::from_scale(Vec3::new(1.5, 0.5, 2.0));
        let expected = moved * loaded.scene.draws[1].model;
        loaded.scene.draws[1].model = expected;
        loaded.recompute_bounds();

        let stats = write(&loaded, &edit_path).expect("write edit");
        assert_eq!(loaded.scene.draws.len(), stats.draws);
        assert!(stats.bytes > 0);

        let reloaded = load_model_scene(&edit_path).expect("load edit");
        assert_eq!(SceneSource::Edit, reloaded.source);
        assert_eq!(edit_path, reloaded.path);
        assert!(reloaded.base_path.ends_with("scene.json"));
        let origin = reloaded.scene.draws[1].model.w_axis.truncate();
        assert!(
            (origin - expected.w_axis.truncate()).length() < 1.0e-4,
            "{origin:?} vs {:?}",
            expected.w_axis
        );
        for (expected, actual) in expected
            .to_cols_array()
            .iter()
            .zip(reloaded.scene.draws[1].model.to_cols_array())
        {
            assert!(
                (expected - actual).abs() < 1.0e-5,
                "matrix lane changed: {expected} vs {actual}"
            );
        }
        assert!(
            reloaded.bounds.max[0] >= 4.0,
            "bounds follow the moved draw: {:?}",
            reloaded.bounds
        );
        let _ = std::fs::remove_dir_all(directory);
    }

    #[test]
    fn duplicate_and_out_of_range_draws_are_rejected() {
        let directory = temp_dir("invalid");
        let base = fixture().to_string_lossy().replace('\\', "/");
        for (name, draws) in [
            (
                "duplicate",
                r#"[{"draw":0,"model":[1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1]},
                    {"draw":0,"model":[1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1]}]"#,
            ),
            (
                "out-of-range",
                r#"[{"draw":99,"model":[1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1]}]"#,
            ),
        ] {
            let text =
                format!(r#"{{"format":"{FORMAT}","version":1,"base":"{base}","draws":{draws}}}"#);
            let path = directory.join(format!("{name}.json"));
            std::fs::write(&path, text).expect("write invalid");
            let error = load_model_scene(&path).expect_err(name);
            assert!(error.to_string().contains("scene edit"), "{name}: {error}");
        }
        let _ = std::fs::remove_dir_all(directory);
    }

    #[test]
    fn version_two_requires_a_matching_base_hash() {
        let directory = temp_dir("hash");
        let base = fixture();
        let base_text = base.to_string_lossy().replace('\\', "/");
        let path = directory.join("edit.json");

        let missing =
            format!(r#"{{"format":"{FORMAT}","version":2,"base":"{base_text}","draws":[]}}"#);
        std::fs::write(&path, missing).expect("write missing hash");
        let error = load_model_scene(&path).expect_err("missing hash");
        assert!(error.to_string().contains("baseSha256"), "{error}");

        let stale = format!(
            r#"{{"format":"{FORMAT}","version":2,"baseSha256":"{}","base":"{base_text}","draws":[]}}"#,
            "0".repeat(64)
        );
        std::fs::write(&path, stale).expect("write stale hash");
        let error = load_model_scene(&path).expect_err("stale hash");
        assert!(error.to_string().contains("changed since"), "{error}");

        let loaded = load_model_scene_with_options(
            &path,
            SceneLoadOptions {
                verify_base_hash: false,
            },
        )
        .expect("stale hash can be ignored explicitly");
        assert_eq!(1, loaded.warnings.len(), "{:?}", loaded.warnings);
        assert_eq!(SceneSource::Edit, loaded.source);

        let _ = std::fs::remove_dir_all(directory);
    }

    #[test]
    fn version_one_documents_without_a_hash_still_load() {
        let directory = temp_dir("v1");
        let base = fixture().to_string_lossy().replace('\\', "/");
        let path = directory.join("legacy.json");
        let text = format!(r#"{{"format":"{FORMAT}","version":1,"base":"{base}","draws":[]}}"#);
        std::fs::write(&path, text).expect("write legacy edit");
        let loaded = load_model_scene(&path).expect("legacy edit loads");
        assert_eq!(SceneSource::Edit, loaded.source);
        assert!(loaded.warnings.is_empty(), "{:?}", loaded.warnings);
        let _ = std::fs::remove_dir_all(directory);
    }

    #[test]
    fn written_documents_store_the_base_hash() {
        let directory = temp_dir("write-hash");
        let path = directory.join("scene.scene-edit.json");
        let loaded = load_model_scene(&fixture()).expect("base scene");
        write(&loaded, &path).expect("write edit");
        let value: serde_json::Value =
            serde_json::from_slice(&std::fs::read(&path).expect("read edit")).expect("edit JSON");
        assert_eq!(2, value["version"].as_u64().expect("version"));
        let hash = value["baseSha256"].as_str().expect("base hash");
        assert_eq!(64, hash.len());
        let base_bytes = std::fs::read(fixture()).expect("base bytes");
        assert_eq!(sha256::hex(&sha256::digest(&base_bytes)), hash);
        let _ = std::fs::remove_dir_all(directory);
    }

    #[test]
    fn self_referential_base_is_rejected() {
        let directory = temp_dir("self-base");
        let path = directory.join("self.json");
        let text = format!(r#"{{"format":"{FORMAT}","version":1,"base":"self.json","draws":[]}}"#);
        std::fs::write(&path, text).expect("write self edit");
        let error = load_model_scene(&path).expect_err("self base");
        assert!(error.to_string().contains("itself"), "{error}");
        let _ = std::fs::remove_dir_all(directory);
    }

    #[test]
    fn cyclic_bases_stop_at_the_depth_limit() {
        let directory = temp_dir("cycle");
        for (name, base) in [("a.json", "b.json"), ("b.json", "a.json")] {
            let text = format!(r#"{{"format":"{FORMAT}","version":1,"base":"{base}","draws":[]}}"#);
            std::fs::write(directory.join(name), text).expect("write cycle");
        }
        let error =
            load_model_scene(&directory.join("a.json")).expect_err("cyclic bases must not hang");
        assert!(error.to_string().contains("deeper than"), "{error}");
        let _ = std::fs::remove_dir_all(directory);
    }

    #[test]
    fn format_sniff_does_not_mistake_a_cooked_scene() {
        let cooked = std::fs::read(fixture()).expect("fixture");
        assert!(!looks_like_edit(&cooked));
        assert!(looks_like_edit(
            format!(r#"{{"format":"{FORMAT}","version":{VERSION}}}"#).as_bytes()
        ));
    }

    #[test]
    fn relative_base_stays_portable_next_to_the_scene() {
        let edit = Path::new("models/hero.scene-edit.json");
        let base = Path::new("models/hero.json");
        assert_eq!("hero.json", relative_base(edit, base));
        let nested = Path::new("models/exports/hero.scene-edit.json");
        assert_eq!(
            "../hero.json",
            relative_base(nested, base).replace('\\', "/")
        );
    }
}
