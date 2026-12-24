//! Deterministic IRON YARD sound model driven by the `ironYardHud` snapshot channel.
//!
//! Pure state machine: consumes authoritative snapshots, emits `AudioCommand`s.
//! No audio device, wall clock or random state is used here. Scene coordinates of
//! `IYS1` are roughly centimetre-sized (car length ~400), so positions are scaled
//! to metres before reaching the spatial mixer (attenuation is tuned in metres).

use oncraft_protocol::RenderSnapshot;

use crate::audio::{AudioCommand, AudioCue, AudioPosition};

/// Loop key reserved for the player's engine sound.
pub const ENGINE_LOOP_KEY: &str = "iron-yard-engine";
/// `IYS1` scene units per metre conversion factor.
pub const SCENE_UNITS_TO_METERS: f32 = 0.01;
/// Upper bound of sound events consumed from a single snapshot.
const MAX_CUES_PER_SNAPSHOT: usize = 32;

#[derive(Debug, Clone, Default)]
pub struct IronYardAudio {
    last_sequence: Option<i64>,
    loop_on: bool,
    boosting: bool,
}

impl IronYardAudio {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn is_active(&self) -> bool {
        self.loop_on || self.last_sequence.is_some()
    }

    /// Apply one snapshot. Repeated sequences do not replay one-shot sounds.
    pub fn update(&mut self, snapshot: &RenderSnapshot) -> Vec<AudioCommand> {
        let Some(hud) = snapshot.iron_yard_hud.as_ref() else {
            return self.clear();
        };
        let mut out = Vec::new();

        let (ex, ey, ez, fx, fy, fz) = listener_frame(snapshot);
        let listener = AudioPosition::new(ex, ey, ez);
        let forward = AudioPosition::new(fx, fy, fz);
        if self.last_sequence == Some(snapshot.sequence) {
            return out;
        }
        self.last_sequence = Some(snapshot.sequence);

        // Spatial listener for collision/explosion positions.
        out.push(AudioCommand::SetListener {
            position: listener,
            forward,
            up: AudioPosition::new(0.0, 1.0, 0.0),
        });

        let want_loop = !hud.muted && hud.state == "playing";
        // Keep the engine loop right at the listener so world-space loop gains
        // stay audible regardless of scene-unit scale.
        let loop_pos = AudioPosition::new(ex + fx * 0.5, ey + fy * 0.5, ez + fz * 0.5);
        if want_loop {
            if self.loop_on {
                out.push(AudioCommand::MoveLoop {
                    key: ENGINE_LOOP_KEY.to_string(),
                    position: loop_pos,
                });
            } else {
                out.push(AudioCommand::PlayLoop {
                    key: ENGINE_LOOP_KEY.to_string(),
                    cue: AudioCue::Engine,
                    position: loop_pos,
                });
                self.loop_on = true;
            }
        } else if self.loop_on {
            out.push(AudioCommand::StopLoop {
                key: ENGINE_LOOP_KEY.to_string(),
            });
            self.loop_on = false;
        }

        if hud.muted {
            self.boosting = hud.boosting;
            return out;
        }

        // Nitro kick: rising edge of boosting flag.
        if hud.boosting && !self.boosting {
            out.push(AudioCommand::Play {
                cue: AudioCue::Engine,
                position: loop_pos,
            });
        }
        self.boosting = hud.boosting;

        for ev in hud.sound.iter().take(MAX_CUES_PER_SNAPSHOT) {
            let cue = match ev.kind.as_str() {
                "hit" => AudioCue::Hit,
                "break" => AudioCue::ModuleBreak,
                "explosion" => AudioCue::Explosion,
                _ => continue,
            };
            if !ev.x.is_finite() || !ev.y.is_finite() || !ev.z.is_finite() {
                continue;
            }
            out.push(AudioCommand::Play {
                cue,
                position: AudioPosition::new(
                    ev.x as f32 * SCENE_UNITS_TO_METERS,
                    ev.y as f32 * SCENE_UNITS_TO_METERS,
                    ev.z as f32 * SCENE_UNITS_TO_METERS,
                ),
            });
        }
        out
    }

    /// Stop owned loops and forget sequence state. Safe to call repeatedly.
    pub fn clear(&mut self) -> Vec<AudioCommand> {
        let mut out = Vec::new();
        if self.loop_on {
            out.push(AudioCommand::StopLoop {
                key: ENGINE_LOOP_KEY.to_string(),
            });
            self.loop_on = false;
        }
        self.last_sequence = None;
        self.boosting = false;
        out
    }
}

fn listener_frame(snapshot: &RenderSnapshot) -> (f32, f32, f32, f32, f32, f32) {
    let Some(camera) = snapshot.camera.as_ref() else {
        return (0.0, 0.0, 0.0, 0.0, 0.0, 1.0);
    };
    let (ex, ey, ez): (f32, f32, f32) = camera.eye_position.as_ref().map_or((0.0, 0.0, 0.0), |p| {
        (
            (p.x as f32) * SCENE_UNITS_TO_METERS,
            (p.y as f32) * SCENE_UNITS_TO_METERS,
            (p.z as f32) * SCENE_UNITS_TO_METERS,
        )
    });
    let yaw = camera.yaw.unwrap_or(0.0);
    let pitch = camera.pitch.unwrap_or(0.0);
    let cp = pitch.cos();
    let fx = yaw.sin() * cp;
    let fy = pitch.sin();
    let fz = yaw.cos() * cp;
    (ex, ey, ez, fx, fy, fz)
}

#[cfg(test)]
mod tests {
    use super::*;
    use oncraft_protocol::RenderIronYardHud;

    fn snapshot(seq: i64, hud: RenderIronYardHud) -> RenderSnapshot {
        let json = serde_json::json!({
            "schemaVersion": 1,
            "sequence": seq,
            "tick": seq,
            "systemId": "iron-yard",
            "worldPhase": "RESOLVING",
            "ships": [],
            "bodies": [],
            "camera": {
                "mode": "FIRST_PERSON",
                "eyePosition": {"x": 0.0, "y": 200.0, "z": -500.0},
                "yaw": 0.0,
                "pitch": 0.0
            },
            "ironYardHud": hud,
        });
        serde_json::from_value(json).expect("valid snapshot")
    }

    #[test]
    fn engine_loop_follows_playing_state_and_mute() {
        let mut model = IronYardAudio::new();
        let playing = RenderIronYardHud {
            state: "playing".to_string(),
            ..Default::default()
        };
        let out1 = model.update(&snapshot(1, playing.clone()));
        assert!(out1.iter().any(|c| matches!(c, AudioCommand::PlayLoop { key, cue: AudioCue::Engine, .. } if key == ENGINE_LOOP_KEY)));

        // Same sequence again -> no duplicate commands.
        assert!(model.update(&snapshot(1, playing.clone())).is_empty());

        // Muted stops loop and suppresses one-shots.
        let muted = RenderIronYardHud {
            muted: true,
            sound: vec![oncraft_protocol::RenderIronYardSound {
                kind: "explosion".to_string(),
                ..Default::default()
            }],
            ..playing.clone()
        };
        let out_muted = model.update(&snapshot(2, muted));
        assert!(out_muted
            .iter()
            .any(|c| matches!(c, AudioCommand::StopLoop { .. })));
        assert!(!out_muted
            .iter()
            .any(|c| matches!(c, AudioCommand::Play { .. })));

        // Clear is idempotent.
        let _ = model.clear();
        assert!(model.clear().is_empty());
        assert!(!model.is_active());
    }

    #[test]
    fn sound_cues_scale_positions_and_map_kinds_and_nitro_edge() {
        let mut model = IronYardAudio::new();
        let hud = RenderIronYardHud {
            state: "playing".to_string(),
            boosting: true,
            sound: vec![
                oncraft_protocol::RenderIronYardSound {
                    kind: "hit".to_string(),
                    x: 100.0,
                    y: 20.0,
                    z: -300.0,
                    strength: 0.8,
                },
                oncraft_protocol::RenderIronYardSound {
                    kind: "break".to_string(),
                    x: 0.0,
                    y: 10.0,
                    z: 0.0,
                    strength: 1.0,
                },
                oncraft_protocol::RenderIronYardSound {
                    kind: "explosion".to_string(),
                    x: 500.0,
                    y: 20.0,
                    z: 0.0,
                    strength: 1.4,
                },
                oncraft_protocol::RenderIronYardSound {
                    kind: "unknown".to_string(),
                    ..Default::default()
                },
            ],
            ..Default::default()
        };
        let out = model.update(&snapshot(10, hud));
        let plays: Vec<(AudioCue, AudioPosition)> = out
            .iter()
            .filter_map(|c| match c {
                AudioCommand::Play { cue, position } => Some((*cue, *position)),
                _ => None,
            })
            .collect();
        // 1 nitro Engine one-shot + 3 mapped cues (unknown skipped).
        assert_eq!(plays.len(), 4);
        assert_eq!(plays[0].0, AudioCue::Engine);
        assert_eq!(plays[1].0, AudioCue::Hit);
        assert_eq!(plays[2].0, AudioCue::ModuleBreak);
        assert_eq!(plays[3].0, AudioCue::Explosion);
        assert!((plays[1].1.x - 1.0).abs() < 1e-5);
        assert!((plays[1].1.z - (-3.0)).abs() < 1e-5);
        assert!((plays[3].1.x - 5.0).abs() < 1e-5);

        // Boost still held on next snapshot: no new nitro one-shot.
        let out2 = model.update(&snapshot(
            11,
            RenderIronYardHud {
                state: "playing".to_string(),
                boosting: true,
                ..Default::default()
            },
        ));
        assert!(!out2.iter().any(|c| matches!(
            c,
            AudioCommand::Play {
                cue: AudioCue::Engine,
                ..
            }
        )));
    }
}
