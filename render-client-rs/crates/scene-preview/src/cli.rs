//! Frozen command-line contract for `oncraft-scene-preview`.

use std::fmt;
use std::path::PathBuf;

#[derive(Debug, Clone, PartialEq)]
pub struct CameraSpec {
    pub eye: [f32; 3],
    pub yaw_degrees: f32,
    pub pitch_degrees: f32,
}

#[derive(Debug, Clone, PartialEq)]
pub struct CliArgs {
    /// Path, or `-` to read the scene from stdin.
    pub scene: String,
    pub out: PathBuf,
    pub width: u32,
    pub height: u32,
    /// `None` selects the deterministic overview camera.
    pub camera: Option<CameraSpec>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct UsageError(pub String);

impl fmt::Display for UsageError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        formatter.write_str(&self.0)
    }
}

impl std::error::Error for UsageError {}

pub const USAGE: &str = "usage: oncraft-scene-preview --scene <path|-> --out <png> \
--width <u32> --height <u32> [--camera <x>,<y>,<z>,<yawDeg>,<pitchDeg>]";

/// Entry point for the persistent session protocol.
pub const SESSION_USAGE: &str = "usage: oncraft-scene-preview --session";

impl CliArgs {
    pub fn parse<I, S>(args: I) -> Result<Self, UsageError>
    where
        I: IntoIterator<Item = S>,
        S: Into<String>,
    {
        let mut scene = None;
        let mut out = None;
        let mut width = None;
        let mut height = None;
        let mut camera = None;
        let mut pending: Option<String> = None;

        for argument in args {
            let argument = argument.into();
            if let Some(flag) = pending.take() {
                let value = argument;
                match flag.as_str() {
                    "--scene" => scene = Some(value),
                    "--out" => out = Some(PathBuf::from(value)),
                    "--width" => width = Some(parse_u32("--width", &value)?),
                    "--height" => height = Some(parse_u32("--height", &value)?),
                    "--camera" => camera = Some(parse_camera(&value)?),
                    _ => unreachable!("pending flags are validated before being stored"),
                }
                continue;
            }

            if argument == "--scene"
                || argument == "--out"
                || argument == "--width"
                || argument == "--height"
                || argument == "--camera"
            {
                pending = Some(argument);
                continue;
            }

            if let Some((flag, value)) = argument.split_once('=') {
                match flag {
                    "--scene" => scene = Some(value.to_string()),
                    "--out" => out = Some(PathBuf::from(value)),
                    "--width" => width = Some(parse_u32("--width", value)?),
                    "--height" => height = Some(parse_u32("--height", value)?),
                    "--camera" => camera = Some(parse_camera(value)?),
                    _ => {
                        return Err(UsageError(format!(
                            "unknown option '{flag}'; expected --scene, --out, --width, --height or --camera"
                        )))
                    }
                }
                continue;
            }

            return Err(UsageError(format!("unexpected argument '{argument}'")));
        }

        if let Some(flag) = pending {
            return Err(UsageError(format!("option '{flag}' needs a value")));
        }

        let scene = scene.ok_or_else(|| UsageError("missing --scene".to_string()))?;
        if scene.is_empty() {
            return Err(UsageError("--scene must not be empty".to_string()));
        }
        let out = out.ok_or_else(|| UsageError("missing --out".to_string()))?;
        if out.as_os_str().is_empty() {
            return Err(UsageError("--out must not be empty".to_string()));
        }
        let width = width.ok_or_else(|| UsageError("missing --width".to_string()))?;
        let height = height.ok_or_else(|| UsageError("missing --height".to_string()))?;
        if width == 0 || height == 0 {
            return Err(UsageError(
                "--width and --height must be greater than zero".to_string(),
            ));
        }

        Ok(Self {
            scene,
            out,
            width,
            height,
            camera,
        })
    }
}

fn parse_u32(flag: &str, value: &str) -> Result<u32, UsageError> {
    value.parse::<u32>().map_err(|_| {
        UsageError(format!(
            "{flag} must be a non-negative integer, got '{value}'"
        ))
    })
}

fn parse_camera(value: &str) -> Result<CameraSpec, UsageError> {
    let parts: Vec<&str> = value.split(',').collect();
    if parts.len() != 5 {
        return Err(UsageError(format!(
            "--camera expects x,y,z,yawDeg,pitchDeg, got '{value}'"
        )));
    }
    let mut numbers = [0.0_f32; 5];
    for (index, part) in parts.iter().enumerate() {
        numbers[index] = part.parse::<f32>().map_err(|_| {
            UsageError(format!(
                "--camera expects finite numbers, got '{}'",
                part.trim()
            ))
        })?;
        if !numbers[index].is_finite() {
            return Err(UsageError("--camera values must be finite".to_string()));
        }
        if numbers[index].abs() > 1.0e9 {
            return Err(UsageError("--camera values are out of range".to_string()));
        }
    }
    let [x, y, z, yaw_degrees, pitch_degrees] = numbers;
    if pitch_degrees.abs() > 90.0 {
        return Err(UsageError(
            "--camera pitch must be in -90..=90 degrees".to_string(),
        ));
    }
    Ok(CameraSpec {
        eye: [x, y, z],
        yaw_degrees,
        pitch_degrees,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_the_frozen_contract() {
        let args = CliArgs::parse([
            "--scene",
            "-",
            "--out",
            "target/preview.png",
            "--width",
            "320",
            "--height",
            "240",
            "--camera",
            "1,2,3,45,-30",
        ])
        .expect("valid arguments");
        assert_eq!("-", args.scene);
        assert_eq!(PathBuf::from("target/preview.png"), args.out);
        assert_eq!(320, args.width);
        assert_eq!(240, args.height);
        let camera = args.camera.expect("camera");
        assert_eq!([1.0, 2.0, 3.0], camera.eye);
        assert_eq!(45.0, camera.yaw_degrees);
        assert_eq!(-30.0, camera.pitch_degrees);
    }

    #[test]
    fn accepts_equals_form() {
        let args = CliArgs::parse([
            "--scene=scene.json",
            "--out=out.png",
            "--width=16",
            "--height=16",
        ])
        .expect("valid arguments");
        assert_eq!("scene.json", args.scene);
        assert_eq!(16, args.width);
        assert!(args.camera.is_none());
    }

    #[test]
    fn rejects_usage_errors() {
        assert!(CliArgs::parse(["--scene", "a", "--out", "b"]).is_err());
        assert!(
            CliArgs::parse(["--scene", "a", "--out", "b", "--width", "0", "--height", "4"])
                .is_err()
        );
        assert!(CliArgs::parse([
            "--scene", "a", "--out", "b", "--width", "4", "--height", "4", "--camera", "1,2,3,4"
        ])
        .is_err());
        assert!(CliArgs::parse([
            "--scene",
            "a",
            "--out",
            "b",
            "--width",
            "4",
            "--height",
            "4",
            "--camera",
            "0,0,0,0,91"
        ])
        .is_err());
        assert!(CliArgs::parse(["--bogus", "1"]).is_err());
        assert!(CliArgs::parse(["--scene"]).is_err());
    }
}
