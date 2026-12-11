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
//!   "version": 1,
//!   "base": "scene.json",
//!   "draws": [{ "draw": 0, "model": [16 column-major floats] }]
//! }
//! ```

use std::collections::BTreeSet;
use std::path::{Component, Path, PathBuf};

use glam::Mat4;
use serde::{Deserialize, Serialize};

use crate::model_scene::{LoadedModelScene, ModelSceneLoadError, SceneSource};

pub const FORMAT: &str = "oncraft.scene-edit";
pub const VERSION: u32 = 1;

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

/// Cheap format sniff used before the regular cooked-scene parser.
pub fn looks_like_edit(bytes: &[u8]) -> bool {
    serde_json::from_slice::<serde_json::Value>(bytes)
        .ok()
        .and_then(|value| value.get("format")?.as_str().map(str::to_owned))
        .is_some_and(|format| format == FORMAT)
}

/// Load a scene-edit document and its base scene.
pub fn load(path: &Path, bytes: &[u8]) -> Result<LoadedModelScene, SceneEditError> {
    load_with_depth(path, bytes, 0)
}

pub(crate) fn load_with_depth(
    path: &Path,
    bytes: &[u8],
    depth: u32,
) -> Result<LoadedModelScene, SceneEditError> {
    let document: SceneEditFile = serde_json::from_slice(bytes)
        .map_err(|error| SceneEditError::Json(format!("{}: {error}", path.display())))?;
    if document.format != FORMAT {
        return Err(SceneEditError::Invalid(format!(
            "format '{}', expected '{FORMAT}'",
            document.format
        )));
    }
    if document.version != VERSION {
        return Err(SceneEditError::Invalid(format!(
            "schema version {}, expected {VERSION}",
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
    let mut loaded = crate::model_scene::load_model_scene_depth(&base_path, depth + 1)
        .map_err(|error| SceneEditError::Base(format!("{}: {error}", base_path.display())))?;

    let mut seen = BTreeSet::new();
    for edit in &document.draws {
        if !seen.insert(edit.draw) {
            return Err(SceneEditError::Invalid(format!(
                "draw {} appears more than once",
                edit.draw
            )));
        }
        let index = edit.draw as usize;
        let Some(draw) = loaded.scene.draws.get_mut(index) else {
            return Err(SceneEditError::Invalid(format!(
                "draw {index} is outside the {} draws of {}",
                loaded.scene.draws.len(),
                base_path.display()
            )));
        };
        let model = Mat4::from_cols_array(&edit.model);
        if !model.is_finite() {
            return Err(SceneEditError::Invalid(format!(
                "draw {index} has a non-finite matrix"
            )));
        }
        draw.model = model;
    }

    loaded.path = path.to_path_buf();
    loaded.base_path = base_path;
    loaded.source = SceneSource::Edit;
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
    let document = SceneEditFile {
        format: FORMAT.to_string(),
        version: VERSION,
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

fn same_path(a: &Path, b: &Path) -> bool {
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
    use crate::model_scene::load_model_scene;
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
            let text = format!(
                r#"{{"format":"{FORMAT}","version":{VERSION},"base":"{base}","draws":{draws}}}"#
            );
            let path = directory.join(format!("{name}.json"));
            std::fs::write(&path, text).expect("write invalid");
            let error = load_model_scene(&path).expect_err(name);
            assert!(error.to_string().contains("scene edit"), "{name}: {error}");
        }
        let _ = std::fs::remove_dir_all(directory);
    }

    #[test]
    fn self_referential_base_is_rejected() {
        let directory = temp_dir("self-base");
        let path = directory.join("self.json");
        let text =
            format!(r#"{{"format":"{FORMAT}","version":{VERSION},"base":"self.json","draws":[]}}"#);
        std::fs::write(&path, text).expect("write self edit");
        let error = load_model_scene(&path).expect_err("self base");
        assert!(error.to_string().contains("itself"), "{error}");
        let _ = std::fs::remove_dir_all(directory);
    }

    #[test]
    fn cyclic_bases_stop_at_the_depth_limit() {
        let directory = temp_dir("cycle");
        for (name, base) in [("a.json", "b.json"), ("b.json", "a.json")] {
            let text = format!(
                r#"{{"format":"{FORMAT}","version":{VERSION},"base":"{base}","draws":[]}}"#
            );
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
