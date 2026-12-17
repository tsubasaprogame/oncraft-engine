//! Load `oncraft.particle-preset` v1 documents from a directory or OCPK pack.
//!
//! The preset library itself belongs to `oncraft-client-core`; this module is
//! the native IO edge that reads files, verifies pack payload hashes and
//! rejects duplicates before any GPU work happens.

use std::fmt;
use std::path::{Path, PathBuf};

use oncraft_asset::AssetPack;
use oncraft_client_core::ParticlePresetLibrary;

/// Startup error while loading `--particle-presets`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ParticlePresetLoadError {
    Io { path: PathBuf, message: String },
    Empty { path: PathBuf },
    Document { source: String, message: String },
    Pack { path: PathBuf, message: String },
}

impl fmt::Display for ParticlePresetLoadError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Io { path, message } => {
                write!(f, "particle presets: {}: {message}", path.display())
            }
            Self::Empty { path } => write!(
                f,
                "particle presets: {}: no oncraft.particle-preset v1 JSON documents found",
                path.display()
            ),
            Self::Document { source, message } => {
                write!(f, "particle preset {source}: {message}")
            }
            Self::Pack { path, message } => {
                write!(f, "particle presets: {}: {message}", path.display())
            }
        }
    }
}

impl std::error::Error for ParticlePresetLoadError {}

/// Load every `oncraft.particle-preset` v1 document from `path`.
///
/// `path` is either a directory of `.json` files (sorted by file name so the
/// result does not depend on filesystem iteration order) or an OCPK pack whose
/// `.json` entries are validated in pack id order. Duplicate preset ids and
/// invalid documents fail the whole load.
pub fn load_particle_presets(
    path: &Path,
) -> Result<ParticlePresetLibrary, ParticlePresetLoadError> {
    let metadata = std::fs::metadata(path).map_err(|error| ParticlePresetLoadError::Io {
        path: path.to_path_buf(),
        message: error.to_string(),
    })?;
    if metadata.is_dir() {
        load_directory(path)
    } else {
        load_pack(path)
    }
}

fn load_directory(path: &Path) -> Result<ParticlePresetLibrary, ParticlePresetLoadError> {
    let entries = std::fs::read_dir(path).map_err(|error| ParticlePresetLoadError::Io {
        path: path.to_path_buf(),
        message: error.to_string(),
    })?;
    let mut files = Vec::new();
    for entry in entries {
        let entry = entry.map_err(|error| ParticlePresetLoadError::Io {
            path: path.to_path_buf(),
            message: error.to_string(),
        })?;
        let file_path = entry.path();
        let is_json = file_path
            .extension()
            .and_then(|extension| extension.to_str())
            .is_some_and(|extension| extension.eq_ignore_ascii_case("json"));
        if is_json && file_path.is_file() {
            files.push(file_path);
        }
    }
    files.sort();
    if files.is_empty() {
        return Err(ParticlePresetLoadError::Empty {
            path: path.to_path_buf(),
        });
    }

    let mut library = ParticlePresetLibrary::new();
    for file_path in files {
        let text =
            std::fs::read_to_string(&file_path).map_err(|error| ParticlePresetLoadError::Io {
                path: file_path.clone(),
                message: error.to_string(),
            })?;
        library
            .insert_json(&text)
            .map_err(|error| ParticlePresetLoadError::Document {
                source: file_path.display().to_string(),
                message: error.to_string(),
            })?;
    }
    Ok(library)
}

fn load_pack(path: &Path) -> Result<ParticlePresetLibrary, ParticlePresetLoadError> {
    let bytes = std::fs::read(path).map_err(|error| ParticlePresetLoadError::Io {
        path: path.to_path_buf(),
        message: error.to_string(),
    })?;
    if !bytes.starts_with(b"OCPK") {
        return Err(ParticlePresetLoadError::Pack {
            path: path.to_path_buf(),
            message: "not an OCPK pack (missing OCPK magic)".to_string(),
        });
    }
    let pack = AssetPack::parse(&bytes).map_err(|error| ParticlePresetLoadError::Pack {
        path: path.to_path_buf(),
        message: error.to_string(),
    })?;
    let mut documents: Vec<_> = pack
        .entries()
        .iter()
        .filter(|entry| {
            entry
                .id()
                .get(entry.id().len().saturating_sub(5)..)
                .is_some_and(|suffix| suffix.eq_ignore_ascii_case(".json"))
        })
        .collect();
    documents.sort_by(|left, right| left.id().cmp(right.id()));
    if documents.is_empty() {
        return Err(ParticlePresetLoadError::Empty {
            path: path.to_path_buf(),
        });
    }

    let mut library = ParticlePresetLibrary::new();
    for entry in documents {
        let payload = pack
            .payload_of(entry)
            .map_err(|error| ParticlePresetLoadError::Pack {
                path: path.to_path_buf(),
                message: format!("entry '{}': {error}", entry.id()),
            })?;
        let text =
            std::str::from_utf8(payload).map_err(|error| ParticlePresetLoadError::Document {
                source: format!("{}:{}", path.display(), entry.id()),
                message: format!("payload is not UTF-8: {error}"),
            })?;
        library
            .insert_json(text)
            .map_err(|error| ParticlePresetLoadError::Document {
                source: format!("{}:{}", path.display(), entry.id()),
                message: error.to_string(),
            })?;
    }
    Ok(library)
}

#[cfg(test)]
mod tests {
    use super::*;
    use oncraft_asset::AssetKind;
    use oncraft_render_pack::{write, PackEntry};

    fn preset_json(id: &str) -> String {
        format!(
            r#"{{
                "schema": "oncraft.particle-preset",
                "version": 1,
                "id": "{id}",
                "capacity": 16,
                "lifetime": {{ "min": 0.5, "max": 1.0 }},
                "rate": 10.0,
                "speed": {{ "min": 1.0, "max": 2.0 }},
                "sizeCurve": [{{ "t": 0.0, "value": 0.2 }}, {{ "t": 1.0, "value": 0.0 }}],
                "colorStart": [1.0, 0.8, 0.4, 1.0],
                "colorEnd": [0.5, 0.1, 0.05, 0.0]
            }}"#
        )
    }

    fn temp_dir(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!(
            "oncraft-native-particle-presets-{}-{name}",
            std::process::id()
        ));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).expect("temp dir");
        dir
    }

    #[test]
    fn directory_loads_json_presets_in_stable_id_order() {
        let dir = temp_dir("dir-ok");
        std::fs::write(dir.join("b.json"), preset_json("smoke")).unwrap();
        std::fs::write(dir.join("a.json"), preset_json("fire")).unwrap();
        // Non-JSON files and nested directories are ignored.
        std::fs::write(dir.join("notes.txt"), "not a preset").unwrap();
        std::fs::create_dir_all(dir.join("nested.json")).unwrap();

        let library = load_particle_presets(&dir).expect("presets load");
        assert_eq!(2, library.len());
        assert_eq!(vec!["fire", "smoke"], library.ids().collect::<Vec<_>>());
        assert_eq!(16, library.get("fire").expect("fire").capacity);
        assert!(library.get("missing").is_none());

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn ocpk_loads_json_entries_and_ignores_other_entries() {
        let dir = temp_dir("pack-ok");
        let pack_path = dir.join("presets.ocpk");
        write(
            &pack_path,
            [
                PackEntry::new("presets/zeta.json", AssetKind::Raw, preset_json("zeta")),
                PackEntry::new("textures/smoke.raw", AssetKind::Texture, vec![1, 2, 3]),
                PackEntry::new("presets/alpha.json", AssetKind::Raw, preset_json("alpha")),
            ],
        )
        .expect("pack writes");

        let library = load_particle_presets(&pack_path).expect("pack presets load");
        assert_eq!(2, library.len());
        assert_eq!(vec!["alpha", "zeta"], library.ids().collect::<Vec<_>>());
        assert!(library.get("alpha").is_some());

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn missing_path_is_an_io_error() {
        let dir = temp_dir("missing");
        let missing = dir.join("does-not-exist.json");
        let error = load_particle_presets(&missing).expect_err("missing path fails");
        assert!(matches!(error, ParticlePresetLoadError::Io { .. }));
        let message = error.to_string();
        assert!(message.contains("particle presets:"), "{message}");
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn directory_without_json_or_with_duplicates_fails() {
        let empty_dir = temp_dir("dir-empty");
        std::fs::write(empty_dir.join("readme.txt"), "nothing").unwrap();
        let error = load_particle_presets(&empty_dir).expect_err("empty dir fails");
        assert!(matches!(error, ParticlePresetLoadError::Empty { .. }));
        assert!(error.to_string().contains("oncraft.particle-preset v1"));

        let dup_dir = temp_dir("dir-dup");
        std::fs::write(dup_dir.join("one.json"), preset_json("fire")).unwrap();
        std::fs::write(dup_dir.join("two.json"), preset_json("fire")).unwrap();
        let error = load_particle_presets(&dup_dir).expect_err("duplicate fails");
        match &error {
            ParticlePresetLoadError::Document { source, message } => {
                assert!(source.ends_with("two.json"), "{source}");
                assert!(
                    message.contains("duplicate particle preset id 'fire'"),
                    "{message}"
                );
            }
            other => panic!("expected document error, got {other:?}"),
        }

        let _ = std::fs::remove_dir_all(&empty_dir);
        let _ = std::fs::remove_dir_all(&dup_dir);
    }

    #[test]
    fn invalid_document_reports_its_source() {
        let dir = temp_dir("dir-invalid");
        std::fs::write(
            dir.join("bad.json"),
            preset_json("bad").replace("\"version\": 1", "\"version\": 2"),
        )
        .unwrap();
        let error = load_particle_presets(&dir).expect_err("wrong version fails");
        match &error {
            ParticlePresetLoadError::Document { source, message } => {
                assert!(source.ends_with("bad.json"), "{source}");
                assert!(message.contains("version"), "{message}");
            }
            other => panic!("expected document error, got {other:?}"),
        }
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn invalid_pack_or_pack_without_json_fails() {
        let dir = temp_dir("pack-invalid");
        let garbage = dir.join("garbage.ocpk");
        std::fs::write(&garbage, b"not a pack").unwrap();
        let error = load_particle_presets(&garbage).expect_err("garbage fails");
        assert!(matches!(error, ParticlePresetLoadError::Pack { .. }));
        assert!(error.to_string().contains("missing OCPK magic"));

        let empty_pack = dir.join("empty.ocpk");
        write(
            &empty_pack,
            [PackEntry::new(
                "textures/a.raw",
                AssetKind::Texture,
                vec![7],
            )],
        )
        .expect("pack writes");
        let error = load_particle_presets(&empty_pack).expect_err("no json fails");
        assert!(matches!(error, ParticlePresetLoadError::Empty { .. }));

        let duplicate_pack = dir.join("duplicate.ocpk");
        write(
            &duplicate_pack,
            [
                PackEntry::new("presets/a.json", AssetKind::Raw, preset_json("fire")),
                PackEntry::new("presets/b.json", AssetKind::Raw, preset_json("fire")),
            ],
        )
        .expect("pack writes");
        let error = load_particle_presets(&duplicate_pack).expect_err("duplicate pack fails");
        assert!(matches!(error, ParticlePresetLoadError::Document { .. }));
        assert!(error.to_string().contains("presets/b.json"));

        let _ = std::fs::remove_dir_all(&dir);
    }
}
