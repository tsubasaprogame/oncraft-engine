//! Golden-frame capture and SHA-256 comparison.
//!
//! Goldens are **same-adapter references**. Two different adapters (or driver
//! versions) are allowed to rasterize the same scene differently, so pixel/SHA
//! equality is checked only when the manifest's backend and adapter name match
//! the current renderer. Cross-adapter runs report `skipped` with a reason.

use std::fs;
use std::path::{Path, PathBuf};

use serde::{Deserialize, Serialize};

use crate::report::{Environment, REPORT_SCHEMA_VERSION};
use crate::sha256::sha256_hex;

/// File name of the manifest inside `--golden-dir`.
pub const GOLDEN_MANIFEST_FILE: &str = "golden.json";

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct GoldenFrame {
    pub scene: String,
    pub file: String,
    pub sha256: String,
    pub width: u32,
    pub height: u32,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct GoldenManifest {
    pub schema_version: u32,
    pub width: u32,
    pub height: u32,
    pub backend: String,
    pub adapter: String,
    pub frames: Vec<GoldenFrame>,
}

impl GoldenManifest {
    pub fn new(
        environment: &Environment,
        width: u32,
        height: u32,
        frames: Vec<GoldenFrame>,
    ) -> Self {
        Self {
            schema_version: REPORT_SCHEMA_VERSION,
            width,
            height,
            backend: environment.backend.clone(),
            adapter: environment.adapter.clone(),
            frames,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum GoldenStatus {
    Match,
    Mismatch,
    Skipped,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum CompareStatus {
    Match,
    Mismatch,
    Missing,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct GoldenComparison {
    pub scene: String,
    pub file: String,
    pub expected_sha256: String,
    pub actual_sha256: Option<String>,
    pub status: CompareStatus,
    pub detail: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct GoldenCheckReport {
    pub schema_version: u32,
    pub status: GoldenStatus,
    pub reason: Option<String>,
    pub results: Vec<GoldenComparison>,
}

impl GoldenCheckReport {
    pub fn skipped(reason: String) -> Self {
        Self {
            schema_version: REPORT_SCHEMA_VERSION,
            status: GoldenStatus::Skipped,
            reason: Some(reason),
            results: Vec::new(),
        }
    }

    pub fn from_results(results: Vec<GoldenComparison>) -> Self {
        let status = if results
            .iter()
            .all(|result| result.status == CompareStatus::Match)
        {
            GoldenStatus::Match
        } else {
            GoldenStatus::Mismatch
        };
        Self {
            schema_version: REPORT_SCHEMA_VERSION,
            status,
            reason: None,
            results,
        }
    }

    pub fn passed(&self) -> bool {
        self.status != GoldenStatus::Mismatch
    }

    pub fn to_pretty_json(&self) -> Result<String, serde_json::Error> {
        let mut json = serde_json::to_string_pretty(self)?;
        json.push('\n');
        Ok(json)
    }
}

/// Why a manifest cannot be compared on this adapter, or `None` when it can.
pub fn compatibility_reason(
    manifest: &GoldenManifest,
    environment: &Environment,
) -> Option<String> {
    if manifest.backend != environment.backend {
        return Some(format!(
            "manifest backend '{}' does not match current backend '{}'",
            manifest.backend, environment.backend
        ));
    }
    if manifest.adapter != environment.adapter {
        return Some(format!(
            "manifest adapter '{}' does not match current adapter '{}'",
            manifest.adapter, environment.adapter
        ));
    }
    None
}

/// Compare a manifest digest with a freshly rendered digest.
pub fn compare_sha256(expected: &str, actual: &str) -> CompareStatus {
    if expected.eq_ignore_ascii_case(actual) {
        CompareStatus::Match
    } else {
        CompareStatus::Mismatch
    }
}

pub fn manifest_path(dir: &Path) -> PathBuf {
    dir.join(GOLDEN_MANIFEST_FILE)
}

pub fn load_manifest(dir: &Path) -> Result<GoldenManifest, String> {
    let path = manifest_path(dir);
    let text = fs::read_to_string(&path)
        .map_err(|error| format!("cannot read '{}': {error}", path.display()))?;
    let manifest: GoldenManifest = serde_json::from_str(&text)
        .map_err(|error| format!("invalid golden manifest '{}': {error}", path.display()))?;
    if manifest.schema_version != REPORT_SCHEMA_VERSION {
        return Err(format!(
            "unsupported golden manifest version {} (expected {REPORT_SCHEMA_VERSION})",
            manifest.schema_version
        ));
    }
    Ok(manifest)
}

/// Encode tightly packed RGBA8 pixels as PNG bytes.
pub fn encode_rgba_png(width: u32, height: u32, rgba: &[u8]) -> Result<Vec<u8>, String> {
    let expected = (width as usize)
        .checked_mul(height as usize)
        .and_then(|pixels| pixels.checked_mul(4))
        .ok_or_else(|| "image dimensions overflow".to_string())?;
    if rgba.len() != expected {
        return Err(format!(
            "expected {expected} RGBA bytes for {width}x{height}, got {}",
            rgba.len()
        ));
    }

    let mut bytes = Vec::new();
    {
        let mut encoder = png::Encoder::new(&mut bytes, width, height);
        encoder.set_color(png::ColorType::Rgba);
        encoder.set_depth(png::BitDepth::Eight);
        let mut writer = encoder
            .write_header()
            .map_err(|error| format!("PNG header failed: {error}"))?;
        writer
            .write_image_data(rgba)
            .map_err(|error| format!("PNG encoding failed: {error}"))?;
    }
    Ok(bytes)
}

/// Write a golden PNG and return its manifest entry.
pub fn write_golden_frame(
    dir: &Path,
    scene: &str,
    width: u32,
    height: u32,
    rgba: &[u8],
) -> Result<GoldenFrame, String> {
    let png = encode_rgba_png(width, height, rgba)?;
    let file = format!("{scene}.png");
    write_atomic(&dir.join(&file), &png)?;
    Ok(GoldenFrame {
        scene: scene.to_string(),
        file,
        sha256: sha256_hex(&png),
        width,
        height,
    })
}

pub fn write_manifest(dir: &Path, manifest: &GoldenManifest) -> Result<(), String> {
    let mut json = serde_json::to_string_pretty(manifest)
        .map_err(|error| format!("cannot serialize golden manifest: {error}"))?;
    json.push('\n');
    write_atomic(&manifest_path(dir), json.as_bytes())
}

/// Write bytes through a sibling temporary file, then rename it into place.
pub fn write_atomic(path: &Path, bytes: &[u8]) -> Result<(), String> {
    let parent = path
        .parent()
        .filter(|parent| !parent.as_os_str().is_empty());
    if let Some(parent) = parent {
        fs::create_dir_all(parent)
            .map_err(|error| format!("cannot create output directory: {error}"))?;
    }
    let file_name = path
        .file_name()
        .and_then(|name| name.to_str())
        .ok_or_else(|| "output path has no file name".to_string())?;
    let temporary = path.with_file_name(format!(
        "oncraft-render-report-{}-{file_name}.tmp",
        std::process::id()
    ));

    let write_result = (|| -> Result<(), String> {
        fs::write(&temporary, bytes)
            .map_err(|error| format!("cannot write '{}': {error}", temporary.display()))?;
        if path.exists() {
            fs::remove_file(path).map_err(|error| format!("cannot replace output: {error}"))?;
        }
        fs::rename(&temporary, path)
            .map_err(|error| format!("cannot move output into place: {error}"))
    })();

    if write_result.is_err() {
        let _ = fs::remove_file(&temporary);
    }
    write_result
}

#[cfg(test)]
mod tests {
    use super::*;

    fn environment() -> Environment {
        Environment {
            backend: "vulkan".to_string(),
            adapter: "Test Adapter".to_string(),
            gpu_timestamps: true,
        }
    }

    #[test]
    fn manifest_round_trips_with_stable_order() {
        let manifest = GoldenManifest::new(
            &environment(),
            320,
            240,
            vec![GoldenFrame {
                scene: "terrain".to_string(),
                file: "terrain.png".to_string(),
                sha256: "ab".repeat(32),
                width: 320,
                height: 240,
            }],
        );
        let json = serde_json::to_string(&manifest).expect("serialize");
        let schema = json.find("\"schemaVersion\"").expect("schema");
        let backend = json.find("\"backend\"").expect("backend");
        let adapter = json.find("\"adapter\"").expect("adapter");
        let frames = json.find("\"frames\"").expect("frames");
        assert!(schema < backend && backend < adapter && adapter < frames);

        let restored: GoldenManifest = serde_json::from_str(&json).expect("deserialize");
        assert_eq!(manifest, restored);
        assert_eq!(REPORT_SCHEMA_VERSION, restored.schema_version);
    }

    #[test]
    fn compatibility_requires_same_backend_and_adapter() {
        let manifest = GoldenManifest::new(&environment(), 8, 8, Vec::new());
        assert!(compatibility_reason(&manifest, &environment()).is_none());

        let mut other = environment();
        other.adapter = "Other Adapter".to_string();
        let reason = compatibility_reason(&manifest, &other).expect("mismatch");
        assert!(reason.contains("adapter"), "{reason}");

        let mut other = environment();
        other.backend = "dx12".to_string();
        let reason = compatibility_reason(&manifest, &other).expect("mismatch");
        assert!(reason.contains("backend"), "{reason}");
    }

    #[test]
    fn sha_comparison_is_case_insensitive_and_reports_mismatch() {
        assert_eq!(CompareStatus::Match, compare_sha256("ABC", "abc"));
        assert_eq!(CompareStatus::Mismatch, compare_sha256("abc", "def"));
    }

    #[test]
    fn check_report_fails_on_any_mismatch() {
        let matching = GoldenComparison {
            scene: "space".to_string(),
            file: "space.png".to_string(),
            expected_sha256: "ab".to_string(),
            actual_sha256: Some("ab".to_string()),
            status: CompareStatus::Match,
            detail: None,
        };
        let matching_report = GoldenCheckReport::from_results(vec![matching.clone()]);
        assert!(matching_report.passed());
        assert_eq!(GoldenStatus::Match, matching_report.status);

        let mut mismatching = matching;
        mismatching.actual_sha256 = Some("cd".to_string());
        mismatching.status = CompareStatus::Mismatch;
        let failed = GoldenCheckReport::from_results(vec![mismatching]);
        assert!(!failed.passed());
        assert_eq!(GoldenStatus::Mismatch, failed.status);
    }

    #[test]
    fn skipped_report_keeps_the_reason_and_passes() {
        let report = GoldenCheckReport::skipped("different adapter".to_string());
        assert!(report.passed());
        assert_eq!(GoldenStatus::Skipped, report.status);
        assert_eq!(Some("different adapter".to_string()), report.reason);
        let json = report.to_pretty_json().expect("serialize");
        assert!(json.contains("\"status\": \"skipped\""));
        assert!(json.contains("different adapter"));
    }

    #[test]
    fn png_round_trips_through_the_decoder() {
        let pixels = vec![
            255, 0, 0, 255, 0, 255, 0, 255, 0, 0, 255, 255, 255, 255, 255, 255,
        ];
        let bytes = encode_rgba_png(2, 2, &pixels).expect("encodes");
        let decoder = png::Decoder::new(std::io::Cursor::new(bytes));
        let mut reader = decoder.read_info().expect("header");
        let mut buffer = vec![0; reader.output_buffer_size()];
        let info = reader.next_frame(&mut buffer).expect("frame");
        assert_eq!(2, info.width);
        assert_eq!(2, info.height);
        assert_eq!(pixels, &buffer[..info.buffer_size()]);
    }

    #[test]
    fn wrong_pixel_count_is_rejected() {
        assert!(encode_rgba_png(2, 2, &[0, 0, 0]).is_err());
    }

    #[test]
    fn golden_files_are_written_and_hashed() {
        let dir = std::env::temp_dir().join(format!(
            "oncraft-render-report-golden-{}",
            std::process::id()
        ));
        let _ = fs::remove_dir_all(&dir);
        let rgba = vec![0u8; 4 * 4 * 4];
        let frame = write_golden_frame(&dir, "space", 4, 4, &rgba).expect("write frame");
        assert_eq!("space.png", frame.file);
        assert_eq!(64, frame.sha256.len());
        assert!(dir.join("space.png").exists());

        let manifest = GoldenManifest::new(&environment(), 4, 4, vec![frame]);
        write_manifest(&dir, &manifest).expect("write manifest");
        let restored = load_manifest(&dir).expect("load manifest");
        assert_eq!(manifest, restored);

        fs::remove_dir_all(&dir).expect("cleanup");
    }
}
