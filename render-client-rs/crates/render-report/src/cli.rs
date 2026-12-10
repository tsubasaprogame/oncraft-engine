//! Frozen command-line contract for `oncraft-render-report`.

use std::fmt;
use std::path::PathBuf;

use oncraft_wgpu_renderer::NativeBackend;

use crate::scene::SceneKind;

/// Default measured frame count per scene.
pub const DEFAULT_FRAMES: usize = 120;
/// Default discarded warm-up frame count per scene.
pub const DEFAULT_WARMUP: usize = 20;
/// Default report viewport width.
pub const DEFAULT_WIDTH: u32 = 1280;
/// Default report viewport height.
pub const DEFAULT_HEIGHT: u32 = 720;
/// Upper bound that keeps a mistyped frame count from running forever.
pub const MAX_FRAMES: usize = 1_000_000;
/// Upper bound for an offscreen report target.
pub const MAX_DIMENSION: u32 = 16_384;

#[derive(Debug, Clone, PartialEq)]
pub struct CliArgs {
    /// Selected scenes in deterministic report order.
    pub scenes: Vec<SceneKind>,
    pub frames: usize,
    pub warmup: usize,
    pub width: u32,
    pub height: u32,
    /// `None` writes the JSON report to stdout.
    pub out: Option<PathBuf>,
    /// When set, also capture one fixed golden frame per selected scene.
    pub golden_dir: Option<PathBuf>,
    /// Compare freshly rendered frames against the manifest instead of
    /// collecting timing samples.
    pub check_golden: bool,
    /// Requested wgpu backend. `Auto` lets wgpu choose; no fallback is treated
    /// as an error because this is a diagnostic tool.
    pub backend: NativeBackend,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct UsageError(pub String);

impl fmt::Display for UsageError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        formatter.write_str(&self.0)
    }
}

impl std::error::Error for UsageError {}

pub const USAGE: &str = "usage: oncraft-render-report \
[--scene space|terrain|mixed|race|all] [--frames <n>] [--warmup <n>] \
[--width <u32>] [--height <u32>] [--out <json>] [--golden-dir <dir>] \
[--check-golden] [--backend auto|dx12|vulkan|gl|noop]";

impl Default for CliArgs {
    fn default() -> Self {
        Self {
            scenes: SceneKind::ALL.to_vec(),
            frames: DEFAULT_FRAMES,
            warmup: DEFAULT_WARMUP,
            width: DEFAULT_WIDTH,
            height: DEFAULT_HEIGHT,
            out: None,
            golden_dir: None,
            check_golden: false,
            backend: NativeBackend::Auto,
        }
    }
}

impl CliArgs {
    pub fn parse<I, S>(args: I) -> Result<Self, UsageError>
    where
        I: IntoIterator<Item = S>,
        S: Into<String>,
    {
        let mut parsed = Self::default();
        let mut scene: Option<String> = None;
        let mut frames: Option<usize> = None;
        let mut warmup: Option<usize> = None;
        let mut width: Option<u32> = None;
        let mut height: Option<u32> = None;
        let mut out: Option<PathBuf> = None;
        let mut golden_dir: Option<PathBuf> = None;
        let mut backend: Option<NativeBackend> = None;
        let mut pending: Option<String> = None;

        for argument in args {
            let argument = argument.into();
            if let Some(flag) = pending.take() {
                let value = argument;
                match flag.as_str() {
                    "--scene" => scene = Some(value),
                    "--frames" => frames = Some(parse_usize("--frames", &value)?),
                    "--warmup" => warmup = Some(parse_usize("--warmup", &value)?),
                    "--width" => width = Some(parse_u32("--width", &value)?),
                    "--height" => height = Some(parse_u32("--height", &value)?),
                    "--out" => out = Some(PathBuf::from(value)),
                    "--golden-dir" => golden_dir = Some(PathBuf::from(value)),
                    "--backend" => {
                        backend = Some(
                            NativeBackend::parse(&value)
                                .ok_or_else(|| UsageError(format!("unknown backend '{value}'")))?,
                        )
                    }
                    _ => unreachable!("pending flags are validated before being stored"),
                }
                continue;
            }

            if let Some((flag, value)) = argument.split_once('=') {
                match flag {
                    "--scene" => scene = Some(value.to_string()),
                    "--frames" => frames = Some(parse_usize("--frames", value)?),
                    "--warmup" => warmup = Some(parse_usize("--warmup", value)?),
                    "--width" => width = Some(parse_u32("--width", value)?),
                    "--height" => height = Some(parse_u32("--height", value)?),
                    "--out" => out = Some(PathBuf::from(value)),
                    "--golden-dir" => golden_dir = Some(PathBuf::from(value)),
                    "--backend" => {
                        backend = Some(
                            NativeBackend::parse(value)
                                .ok_or_else(|| UsageError(format!("unknown backend '{value}'")))?,
                        )
                    }
                    _ => {
                        return Err(UsageError(format!(
                            "unknown option '{flag}'; expected --scene, --frames, --warmup, \
                             --width, --height, --out, --golden-dir, --check-golden or --backend"
                        )))
                    }
                }
                continue;
            }

            match argument.as_str() {
                "--check-golden" => {
                    parsed.check_golden = true;
                    continue;
                }
                "--scene" | "--frames" | "--warmup" | "--width" | "--height" | "--out"
                | "--golden-dir" | "--backend" => {
                    pending = Some(argument);
                    continue;
                }
                _ => return Err(UsageError(format!("unexpected argument '{argument}'"))),
            }
        }

        if let Some(flag) = pending {
            return Err(UsageError(format!("option '{flag}' needs a value")));
        }

        if let Some(scene) = scene {
            parsed.scenes = parse_scene_selection(&scene)?;
        }
        if let Some(frames) = frames {
            if frames == 0 {
                return Err(UsageError("--frames must be greater than zero".to_string()));
            }
            if frames > MAX_FRAMES {
                return Err(UsageError(format!("--frames must be at most {MAX_FRAMES}")));
            }
            parsed.frames = frames;
        }
        if let Some(warmup) = warmup {
            if warmup > MAX_FRAMES {
                return Err(UsageError(format!("--warmup must be at most {MAX_FRAMES}")));
            }
            parsed.warmup = warmup;
        }
        if let Some(width) = width {
            if width == 0 {
                return Err(UsageError("--width must be greater than zero".to_string()));
            }
            if width > MAX_DIMENSION {
                return Err(UsageError(format!(
                    "--width must be at most {MAX_DIMENSION}"
                )));
            }
            parsed.width = width;
        }
        if let Some(height) = height {
            if height == 0 {
                return Err(UsageError("--height must be greater than zero".to_string()));
            }
            if height > MAX_DIMENSION {
                return Err(UsageError(format!(
                    "--height must be at most {MAX_DIMENSION}"
                )));
            }
            parsed.height = height;
        }
        if let Some(out) = out {
            if out.as_os_str().is_empty() {
                return Err(UsageError("--out must not be empty".to_string()));
            }
            parsed.out = Some(out);
        }
        if let Some(golden_dir) = golden_dir {
            if golden_dir.as_os_str().is_empty() {
                return Err(UsageError("--golden-dir must not be empty".to_string()));
            }
            parsed.golden_dir = Some(golden_dir);
        }
        if let Some(backend) = backend {
            parsed.backend = backend;
        }

        if parsed.check_golden && parsed.golden_dir.is_none() {
            return Err(UsageError(
                "--check-golden requires --golden-dir".to_string(),
            ));
        }

        Ok(parsed)
    }

    /// Whether the selected scene list contains `scene`.
    pub fn selects(&self, scene: SceneKind) -> bool {
        self.scenes.contains(&scene)
    }
}

fn parse_scene_selection(value: &str) -> Result<Vec<SceneKind>, UsageError> {
    match value {
        "all" => Ok(SceneKind::ALL.to_vec()),
        other => SceneKind::parse(other)
            .map(|scene| vec![scene])
            .ok_or_else(|| {
                UsageError(format!(
                    "unknown scene '{other}'; expected space, terrain, mixed, race or all"
                ))
            }),
    }
}

fn parse_usize(flag: &str, value: &str) -> Result<usize, UsageError> {
    value.parse::<usize>().map_err(|_| {
        UsageError(format!(
            "{flag} must be a non-negative integer, got '{value}'"
        ))
    })
}

fn parse_u32(flag: &str, value: &str) -> Result<u32, UsageError> {
    value.parse::<u32>().map_err(|_| {
        UsageError(format!(
            "{flag} must be a non-negative integer, got '{value}'"
        ))
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn defaults_are_the_documented_report() {
        let args = CliArgs::parse(std::iter::empty::<String>()).expect("defaults");
        assert_eq!(SceneKind::ALL, args.scenes.as_slice());
        assert_eq!(DEFAULT_FRAMES, args.frames);
        assert_eq!(DEFAULT_WARMUP, args.warmup);
        assert_eq!(DEFAULT_WIDTH, args.width);
        assert_eq!(DEFAULT_HEIGHT, args.height);
        assert!(args.out.is_none());
        assert!(args.golden_dir.is_none());
        assert!(!args.check_golden);
        assert_eq!(NativeBackend::Auto, args.backend);
    }

    #[test]
    fn parses_the_frozen_contract() {
        let args = CliArgs::parse([
            "--scene",
            "mixed",
            "--frames",
            "12",
            "--warmup",
            "3",
            "--width",
            "320",
            "--height",
            "240",
            "--out",
            "target/report.json",
            "--golden-dir",
            "target/goldens",
            "--check-golden",
            "--backend",
            "vulkan",
        ])
        .expect("valid arguments");
        assert_eq!(&[SceneKind::Mixed], args.scenes.as_slice());
        assert_eq!(12, args.frames);
        assert_eq!(3, args.warmup);
        assert_eq!(320, args.width);
        assert_eq!(240, args.height);
        assert_eq!(Some(PathBuf::from("target/report.json")), args.out);
        assert_eq!(Some(PathBuf::from("target/goldens")), args.golden_dir);
        assert!(args.check_golden);
        assert_eq!(NativeBackend::Vulkan, args.backend);
    }

    #[test]
    fn accepts_equals_form_and_zero_warmup() {
        let args = CliArgs::parse([
            "--scene=race",
            "--frames=1",
            "--warmup=0",
            "--width=16",
            "--height=16",
            "--backend=dx12",
        ])
        .expect("valid arguments");
        assert_eq!(&[SceneKind::Race], args.scenes.as_slice());
        assert_eq!(1, args.frames);
        assert_eq!(0, args.warmup);
        assert_eq!(NativeBackend::Dx12, args.backend);
    }

    #[test]
    fn all_selects_every_scene_in_stable_order() {
        let args = CliArgs::parse(["--scene", "all"]).expect("valid");
        assert_eq!(SceneKind::ALL, args.scenes.as_slice());
        assert_eq!(
            vec![
                SceneKind::Space,
                SceneKind::Terrain,
                SceneKind::Mixed,
                SceneKind::Race
            ],
            args.scenes
        );
    }

    #[test]
    fn rejects_usage_errors() {
        assert!(CliArgs::parse(["--scene", "moon"]).is_err());
        assert!(CliArgs::parse(["--frames", "0"]).is_err());
        assert!(CliArgs::parse(["--width", "0"]).is_err());
        assert!(CliArgs::parse(["--height", "0"]).is_err());
        assert!(CliArgs::parse(["--frames", "-1"]).is_err());
        assert!(CliArgs::parse(["--backend", "metal"]).is_err());
        assert!(CliArgs::parse(["--bogus", "1"]).is_err());
        assert!(CliArgs::parse(["--scene"]).is_err());
        assert!(CliArgs::parse(["--out", ""]).is_err());
        assert!(CliArgs::parse(["--check-golden"]).is_err());
        assert!(CliArgs::parse(["--frames", "1000001"]).is_err());
        assert!(CliArgs::parse(["--warmup", "1000001"]).is_err());
        assert!(CliArgs::parse(["--width", "16385"]).is_err());
        assert!(CliArgs::parse(["--height", "16385"]).is_err());
    }

    #[test]
    fn accepts_the_documented_upper_bounds() {
        let args = CliArgs::parse([
            "--frames", "1000000", "--warmup", "1000000", "--width", "16384", "--height", "16384",
        ])
        .expect("upper bounds are valid");
        assert_eq!(MAX_FRAMES, args.frames);
        assert_eq!(MAX_FRAMES, args.warmup);
        assert_eq!(MAX_DIMENSION, args.width);
        assert_eq!(MAX_DIMENSION, args.height);
    }
}
