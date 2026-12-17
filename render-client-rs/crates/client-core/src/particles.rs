//! Deterministic, stateless particle preset evaluation.
//!
//! Presets are JSON documents with schema `oncraft.particle-preset` version 1.
//! A snapshot [`RenderParticleEmitter`] names a preset and carries a seed,
//! emitter age, world transform and optional tint. Evaluation is a pure
//! function of those inputs: there is **no** stored per-particle history and
//! no wall clock or thread-local RNG. Every particle attribute is derived from
//! SplitMix64 keyed by `(seed, emitter_start_tick, slot, cycle)`, where the
//! ring-buffer slot/cycle pair identifies one spawn event.
//!
//! Positions are returned camera-relative: the emitter world position is
//! computed in `f64`, the render origin is subtracted in `f64`, and only the
//! small result is cast to `f32`. A 16 km floating-origin rebase therefore
//! keeps the same particle offsets and attributes.
//!
//! The output types mirror the fields of `oncraft-wgpu-renderer`'s
//! `ParticleFrame`/`ParticleEmitter`/`Particle` without depending on the GPU
//! crate; the native layer converts them one to one.

use std::collections::BTreeMap;
use std::f64::consts::TAU;
use std::fmt;

use glam::{EulerRot, Quat, Vec3};
use oncraft_protocol::RenderParticleEmitter;
use serde::Deserialize;

use crate::world::{RenderOrigin, WorldPosition};

/// JSON schema identifier of a particle preset document.
pub const PARTICLE_PRESET_SCHEMA: &str = "oncraft.particle-preset";
/// Supported particle preset schema version.
pub const PARTICLE_PRESET_VERSION: u32 = 1;
/// Hard upper bound for drawable particles across one rendered frame.
pub const MAX_FRAME_PARTICLES: usize = 4_096;
/// Simulation tick rate used to anchor deterministic emitter start ticks.
pub const PARTICLE_TICKS_PER_SECOND: f64 = 60.0;

// Mirrors of the renderer limits. `client-core` cannot depend on the GPU
// crate, so validation uses these identical constants.
const MAX_PARTICLE_SIZE: f32 = 100_000.0;
const MAX_PARTICLE_SOFTNESS: f32 = 100_000.0;
const MAX_PARTICLE_COLOR: f32 = 1_000.0;
const MAX_PARTICLE_ATLAS_CELLS: u32 = 4_096;

const GOLDEN_GAMMA: u64 = 0x9E37_79B9_7F4A_7C15;

/// Deterministic SplitMix64 mixing function matching the Kotlin
/// `SeededRandom` generator used by `:procgen`.
pub fn splitmix64_mix(mut z: u64) -> u64 {
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ (z >> 31)
}

/// Minimal SplitMix64 stream (state increments by the golden gamma).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct SplitMix64 {
    state: u64,
}

impl SplitMix64 {
    pub const fn new(seed: u64) -> Self {
        Self { state: seed }
    }

    pub fn next_u64(&mut self) -> u64 {
        self.state = self.state.wrapping_add(GOLDEN_GAMMA);
        splitmix64_mix(self.state)
    }

    /// Uniform value in `[0, 1)` with 53 bits of precision, matching
    /// `SeededRandom.nextDouble` in `:procgen`.
    pub fn next_unit(&mut self) -> f64 {
        (self.next_u64() >> 11) as f64 / ((1u64 << 53) as f64)
    }
}

/// Stable random stream key for one spawn event.
///
/// `tick` is the emitter start tick (`snapshot.tick - round(age * 60)`), not a
/// per-frame jitter input: advancing `tick` and `ageSeconds` together keeps
/// the key (and therefore every particle attribute) stable.
pub fn particle_seed(seed: u64, tick: i64, slot: u64, cycle: u64) -> u64 {
    let mut hash = seed ^ GOLDEN_GAMMA;
    hash = splitmix64_mix(hash ^ tick as u64);
    hash = splitmix64_mix(hash ^ slot);
    splitmix64_mix(hash ^ cycle)
}

/// How a preset's particles are composited (mirrors renderer `ParticleBlend`).
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub enum ParticleBlend {
    #[default]
    Alpha,
    Additive,
}

impl ParticleBlend {
    pub fn parse(text: &str) -> Option<Self> {
        match text.trim().to_ascii_lowercase().as_str() {
            "alpha" => Some(Self::Alpha),
            "additive" => Some(Self::Additive),
            _ => None,
        }
    }

    pub fn as_str(self) -> &'static str {
        match self {
            Self::Alpha => "alpha",
            Self::Additive => "additive",
        }
    }
}

/// One keyframe of the piecewise-linear over-life size curve. Values are
/// billboard diameters in metres.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct ParticleSizeKey {
    pub t: f32,
    pub value: f32,
}

/// Validated `oncraft.particle-preset` v1 document.
#[derive(Debug, Clone, PartialEq)]
pub struct ParticlePreset {
    pub id: String,
    /// Hard per-emitter particle budget (at most [`MAX_FRAME_PARTICLES`]).
    pub capacity: u32,
    pub lifetime_min: f32,
    pub lifetime_max: f32,
    /// Emission rate in particles per second.
    pub rate: f32,
    pub speed_min: f32,
    pub speed_max: f32,
    /// Normalised local emission direction.
    pub direction: [f32; 3],
    /// Maximum half-angle of the deterministic emission cone, radians.
    pub spread: f32,
    /// Piecewise-linear size over normalised life `t` in `0..=1`.
    pub size_curve: Vec<ParticleSizeKey>,
    /// Linear RGBA at birth.
    pub color_start: [f32; 4],
    /// Linear RGBA at end of life.
    pub color_end: [f32; 4],
    pub blend: ParticleBlend,
    /// Depth-fade distance in metres.
    pub softness: f32,
    /// Deterministic spin in radians per second added to each particle's
    /// initial random angle.
    pub spin: f32,
    /// Atlas grid columns (1 when absent).
    pub atlas_columns: u32,
    /// Atlas grid rows (1 when absent).
    pub atlas_rows: u32,
}

impl ParticlePreset {
    /// Parse and validate a preset JSON document.
    pub fn parse(json: &str) -> Result<Self, ParticlePresetError> {
        let document: PresetDocument = serde_json::from_str(json)
            .map_err(|error| ParticlePresetError::parse(error.to_string()))?;
        Self::from_document(document)
    }

    /// Parse and validate a preset from an already decoded JSON value.
    pub fn from_value(value: serde_json::Value) -> Result<Self, ParticlePresetError> {
        let document: PresetDocument = serde_json::from_value(value)
            .map_err(|error| ParticlePresetError::parse(error.to_string()))?;
        Self::from_document(document)
    }

    fn from_document(document: PresetDocument) -> Result<Self, ParticlePresetError> {
        if document.schema != PARTICLE_PRESET_SCHEMA {
            return Err(ParticlePresetError::invalid(
                "schema",
                format!(
                    "expected '{PARTICLE_PRESET_SCHEMA}', got '{}'",
                    document.schema
                ),
            ));
        }
        if document.version != PARTICLE_PRESET_VERSION {
            return Err(ParticlePresetError::invalid(
                "version",
                format!(
                    "unsupported particle preset version {}; expected {PARTICLE_PRESET_VERSION}",
                    document.version
                ),
            ));
        }
        if document.id.trim().is_empty() {
            return Err(ParticlePresetError::invalid("id", "must be non-empty"));
        }
        if document.capacity as usize > MAX_FRAME_PARTICLES {
            return Err(ParticlePresetError::invalid(
                "capacity",
                format!(
                    "capacity {} exceeds hard limit {MAX_FRAME_PARTICLES}",
                    document.capacity
                ),
            ));
        }

        let lifetime_min = finite("lifetime.min", document.lifetime.min)?;
        let lifetime_max = finite("lifetime.max", document.lifetime.max)?;
        if lifetime_min <= 0.0 {
            return Err(ParticlePresetError::invalid(
                "lifetime.min",
                "must be positive",
            ));
        }
        if lifetime_max < lifetime_min {
            return Err(ParticlePresetError::invalid(
                "lifetime.max",
                format!("{lifetime_max} is smaller than lifetime.min {lifetime_min}"),
            ));
        }

        let rate = finite("rate", document.rate)?;
        if rate < 0.0 {
            return Err(ParticlePresetError::invalid(
                "rate",
                "must be zero or positive",
            ));
        }

        let speed_min = finite("speed.min", document.speed.min)?;
        let speed_max = finite("speed.max", document.speed.max)?;
        if speed_min < 0.0 {
            return Err(ParticlePresetError::invalid(
                "speed.min",
                "must be zero or positive",
            ));
        }
        if speed_max < speed_min {
            return Err(ParticlePresetError::invalid(
                "speed.max",
                format!("{speed_max} is smaller than speed.min {speed_min}"),
            ));
        }

        let direction = validate_direction(document.direction)?;
        let spread = finite("spread", document.spread)?;
        if !(0.0..=std::f32::consts::PI).contains(&spread) {
            return Err(ParticlePresetError::invalid(
                "spread",
                "must be within 0..=PI radians",
            ));
        }

        let size_curve = validate_size_curve(document.size_curve)?;
        let color_start = validate_color("colorStart", document.color_start)?;
        let color_end = validate_color("colorEnd", document.color_end)?;
        let blend = ParticleBlend::parse(&document.blend).ok_or_else(|| {
            ParticlePresetError::invalid(
                "blend",
                format!(
                    "unknown blend '{}'; expected 'alpha' or 'additive'",
                    document.blend
                ),
            )
        })?;
        let softness = finite("softness", document.softness)?;
        if !(0.0..=MAX_PARTICLE_SOFTNESS).contains(&softness) {
            return Err(ParticlePresetError::invalid(
                "softness",
                format!("must be within 0..={MAX_PARTICLE_SOFTNESS}"),
            ));
        }
        let spin = finite("spin", document.spin)?;

        let (atlas_columns, atlas_rows) = match document.atlas {
            Some(atlas) => {
                if atlas.columns == 0 || atlas.rows == 0 {
                    return Err(ParticlePresetError::invalid(
                        "atlas",
                        "columns and rows must be positive",
                    ));
                }
                let cells = atlas.columns.checked_mul(atlas.rows).ok_or_else(|| {
                    ParticlePresetError::invalid("atlas", "columns * rows overflows u32")
                })?;
                if cells > MAX_PARTICLE_ATLAS_CELLS {
                    return Err(ParticlePresetError::invalid(
                        "atlas",
                        format!("atlas has {cells} cells; max {MAX_PARTICLE_ATLAS_CELLS}"),
                    ));
                }
                (atlas.columns, atlas.rows)
            }
            None => (1, 1),
        };

        Ok(Self {
            id: document.id,
            capacity: document.capacity,
            lifetime_min,
            lifetime_max,
            rate,
            speed_min,
            speed_max,
            direction,
            spread,
            size_curve,
            color_start,
            color_end,
            blend,
            softness,
            spin,
            atlas_columns,
            atlas_rows,
        })
    }

    /// Piecewise-linear size curve lookup, clamped to the first/last key.
    pub fn size_at(&self, normalized_life: f32) -> f32 {
        evaluate_size_curve(&self.size_curve, normalized_life)
    }
}

fn finite(field: &'static str, value: f32) -> Result<f32, ParticlePresetError> {
    if value.is_finite() {
        Ok(value)
    } else {
        Err(ParticlePresetError::invalid(field, "must be finite"))
    }
}

fn validate_direction(direction: [f32; 3]) -> Result<[f32; 3], ParticlePresetError> {
    let vector = Vec3::from_array(direction);
    if !vector.is_finite() {
        return Err(ParticlePresetError::invalid(
            "direction",
            "must contain finite values",
        ));
    }
    let length = vector.length();
    if length <= 1.0e-6 {
        return Err(ParticlePresetError::invalid(
            "direction",
            "must be non-zero",
        ));
    }
    let normalized = vector / length;
    Ok([normalized.x, normalized.y, normalized.z])
}

fn validate_size_curve(
    keys: Vec<SizeKeyDocument>,
) -> Result<Vec<ParticleSizeKey>, ParticlePresetError> {
    if keys.is_empty() {
        return Err(ParticlePresetError::invalid(
            "sizeCurve",
            "must contain at least one keyframe",
        ));
    }
    let mut curve = Vec::with_capacity(keys.len());
    let mut previous_t: Option<f32> = None;
    for (index, key) in keys.into_iter().enumerate() {
        let t = finite("sizeCurve.t", key.t)?;
        let value = finite("sizeCurve.value", key.value)?;
        if !(0.0..=1.0).contains(&t) {
            return Err(ParticlePresetError::invalid(
                "sizeCurve",
                format!("keyframe {index} t={t} is outside 0..=1"),
            ));
        }
        if let Some(previous) = previous_t {
            if t <= previous {
                return Err(ParticlePresetError::invalid(
                    "sizeCurve",
                    format!("keyframe {index} t={t} is not strictly after {previous}"),
                ));
            }
        }
        if !(0.0..=MAX_PARTICLE_SIZE).contains(&value) {
            return Err(ParticlePresetError::invalid(
                "sizeCurve",
                format!("keyframe {index} value={value} is outside 0..={MAX_PARTICLE_SIZE}"),
            ));
        }
        previous_t = Some(t);
        curve.push(ParticleSizeKey { t, value });
    }
    Ok(curve)
}

fn validate_color(field: &'static str, color: [f32; 4]) -> Result<[f32; 4], ParticlePresetError> {
    for (channel, value) in color.iter().enumerate() {
        if !value.is_finite() {
            return Err(ParticlePresetError::invalid(
                field,
                format!("channel {channel} must be finite"),
            ));
        }
    }
    for (channel, value) in color[..3].iter().enumerate() {
        if !(0.0..=MAX_PARTICLE_COLOR).contains(value) {
            return Err(ParticlePresetError::invalid(
                field,
                format!("RGB channel {channel} must be within 0..={MAX_PARTICLE_COLOR}"),
            ));
        }
    }
    if !(0.0..=1.0).contains(&color[3]) {
        return Err(ParticlePresetError::invalid(
            field,
            "alpha must be within 0..=1",
        ));
    }
    Ok(color)
}

/// Piecewise-linear size lookup, clamped at both ends.
pub fn evaluate_size_curve(curve: &[ParticleSizeKey], normalized_life: f32) -> f32 {
    let Some(first) = curve.first() else {
        return 0.0;
    };
    let t = if normalized_life.is_finite() {
        normalized_life.clamp(0.0, 1.0)
    } else {
        0.0
    };
    if t <= first.t {
        return first.value;
    }
    let mut previous = first;
    for key in &curve[1..] {
        if t <= key.t {
            let span = key.t - previous.t;
            if span <= f32::EPSILON {
                return key.value;
            }
            let fraction = (t - previous.t) / span;
            return previous.value + (key.value - previous.value) * fraction;
        }
        previous = key;
    }
    curve.last().map(|key| key.value).unwrap_or(0.0)
}

/// Parse/validation failure of an `oncraft.particle-preset` document.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ParticlePresetError {
    pub field: &'static str,
    pub message: String,
}

impl ParticlePresetError {
    fn parse(message: String) -> Self {
        Self {
            field: "json",
            message,
        }
    }

    fn invalid(field: &'static str, message: impl Into<String>) -> Self {
        Self {
            field,
            message: message.into(),
        }
    }
}

impl fmt::Display for ParticlePresetError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "particle preset {}: {}", self.field, self.message)
    }
}

impl std::error::Error for ParticlePresetError {}

/// Ordered preset lookup table. `BTreeMap` keeps iteration deterministic.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct ParticlePresetLibrary {
    presets: BTreeMap<String, ParticlePreset>,
}

impl ParticlePresetLibrary {
    pub fn new() -> Self {
        Self::default()
    }

    /// Insert a validated preset. Duplicate ids are rejected.
    pub fn insert(&mut self, preset: ParticlePreset) -> Result<(), ParticlePresetError> {
        if self.presets.contains_key(&preset.id) {
            return Err(ParticlePresetError::invalid(
                "id",
                format!("duplicate particle preset id '{}'", preset.id),
            ));
        }
        self.presets.insert(preset.id.clone(), preset);
        Ok(())
    }

    /// Parse and insert a preset from JSON.
    pub fn insert_json(&mut self, json: &str) -> Result<&ParticlePreset, ParticlePresetError> {
        let preset = ParticlePreset::parse(json)?;
        let id = preset.id.clone();
        self.insert(preset)?;
        Ok(self
            .presets
            .get(&id)
            .expect("preset was inserted immediately above"))
    }

    pub fn get(&self, id: &str) -> Option<&ParticlePreset> {
        self.presets.get(id)
    }

    pub fn len(&self) -> usize {
        self.presets.len()
    }

    pub fn is_empty(&self) -> bool {
        self.presets.is_empty()
    }

    pub fn ids(&self) -> impl Iterator<Item = &str> {
        self.presets.keys().map(String::as_str)
    }
}

/// Level-of-detail budget scale. LOD only reduces the per-emitter capacity
/// (never below one for a non-zero preset capacity), keeping deterministic
/// ring-buffer slot/cycle identity.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub enum ParticleLod {
    #[default]
    High,
    Medium,
    Low,
}

impl ParticleLod {
    pub fn capacity_limit(self, capacity: usize) -> usize {
        if capacity == 0 {
            return 0;
        }
        match self {
            Self::High => capacity,
            Self::Medium => capacity.div_ceil(2),
            Self::Low => capacity.div_ceil(4),
        }
    }
}

/// Global frame budget shared by all emitters. The default starts with
/// [`MAX_FRAME_PARTICLES`]; smaller limits are clamped to that hard maximum.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ParticleBudget {
    remaining: usize,
    consumed: usize,
}

impl Default for ParticleBudget {
    fn default() -> Self {
        Self::new(MAX_FRAME_PARTICLES)
    }
}

impl ParticleBudget {
    pub fn new(limit: usize) -> Self {
        Self {
            remaining: limit.min(MAX_FRAME_PARTICLES),
            consumed: 0,
        }
    }

    pub fn remaining(&self) -> usize {
        self.remaining
    }

    /// Number of particles already consumed from this budget.
    pub fn consumed(&self) -> usize {
        self.consumed
    }

    fn consume(&mut self, count: usize) {
        let spent = count.min(self.remaining);
        self.remaining -= spent;
        self.consumed += spent;
    }
}

/// Client-core mirror of renderer `Particle`.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct EvaluatedParticle {
    /// Camera-relative metres (render origin already subtracted in `f64`).
    pub position: [f32; 3],
    /// World-space velocity in metres per second.
    pub velocity: [f32; 3],
    pub age: f32,
    pub lifetime: f32,
    pub size: f32,
    pub rotation: f32,
    /// Linear RGB.
    pub color: [f32; 3],
    /// Linear opacity in `0..=1`.
    pub alpha: f32,
    pub blend: ParticleBlend,
    pub softness: f32,
    pub texture_index: u32,
}

/// Client-core mirror of renderer `ParticleEmitter`.
#[derive(Debug, Clone, PartialEq)]
pub struct EvaluatedParticleEmitter {
    pub id: String,
    pub preset_id: String,
    pub capacity: usize,
    pub particles: Vec<EvaluatedParticle>,
    pub atlas_columns: u32,
    pub atlas_rows: u32,
}

impl EvaluatedParticleEmitter {
    pub fn active_particle_count(&self) -> usize {
        self.particles
            .iter()
            .take(self.capacity)
            .filter(|particle| is_drawable(particle))
            .count()
    }
}

/// Client-core mirror of renderer `ParticleFrame`.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct EvaluatedParticleFrame {
    pub emitters: Vec<EvaluatedParticleEmitter>,
}

impl EvaluatedParticleFrame {
    pub fn is_empty(&self) -> bool {
        self.emitters
            .iter()
            .all(|emitter| emitter.active_particle_count() == 0)
    }

    pub fn active_particle_count(&self) -> usize {
        self.emitters
            .iter()
            .map(EvaluatedParticleEmitter::active_particle_count)
            .sum()
    }
}

fn is_drawable(particle: &EvaluatedParticle) -> bool {
    let alive = particle.lifetime <= 0.0 || particle.age < particle.lifetime;
    alive
        && particle.position.iter().all(|value| value.is_finite())
        && particle.size.is_finite()
        && particle.size > 0.0
        && particle.alpha.is_finite()
        && particle.alpha > 0.0
}

/// Evaluate one snapshot emitter against a preset.
///
/// The result is a pure deterministic function of the preset, emitter fields,
/// `tick`, render origin and LOD/budget. An invalid emitter transform/age or
/// an exhausted budget yields an empty emitter result. The budget is reduced
/// by the number of drawable particles actually produced.
pub fn evaluate_particle_emitter(
    preset: &ParticlePreset,
    emitter: &RenderParticleEmitter,
    tick: i64,
    render_origin: RenderOrigin,
    lod: ParticleLod,
    budget: &mut ParticleBudget,
) -> EvaluatedParticleEmitter {
    let empty = |capacity: usize| EvaluatedParticleEmitter {
        id: emitter.id.clone(),
        preset_id: preset.id.clone(),
        capacity,
        particles: Vec::new(),
        atlas_columns: preset.atlas_columns,
        atlas_rows: preset.atlas_rows,
    };

    if !emitter.age_seconds.is_finite() || emitter.age_seconds < 0.0 {
        return empty(0);
    }
    if !emitter.position.x.is_finite()
        || !emitter.position.y.is_finite()
        || !emitter.position.z.is_finite()
        || !emitter.rotation.x.is_finite()
        || !emitter.rotation.y.is_finite()
        || !emitter.rotation.z.is_finite()
    {
        return empty(0);
    }
    let emitter_scale = emitter.scale.unwrap_or(1.0);
    if !emitter_scale.is_finite() || emitter_scale <= 0.0 {
        return empty(0);
    }
    let emitter_scale_f32 = emitter_scale as f32;
    if !emitter_scale_f32.is_finite() || emitter_scale_f32 <= 0.0 {
        return empty(0);
    }

    let preset_capacity = preset.capacity as usize;
    let lod_capacity = lod.capacity_limit(preset_capacity);
    let capacity = lod_capacity.min(budget.remaining());
    if capacity == 0 || preset.rate <= 0.0 {
        return empty(capacity);
    }

    let age_seconds = emitter.age_seconds;
    let rate = f64::from(preset.rate);
    let latest_f = (age_seconds * rate).floor();
    if !latest_f.is_finite() || latest_f < 0.0 || latest_f >= 18_446_744_073_709_551_616.0 {
        return empty(capacity);
    }
    let latest = latest_f as u64;
    // Ring-buffer identity uses the preset capacity, never the LOD or frame
    // budget, so lowering LOD only drops older spawn indices without changing
    // the random stream of the particles that remain.
    let window = preset_capacity as u64;
    let start_index = latest.saturating_sub(capacity as u64 - 1);
    let start_tick = tick.saturating_sub((age_seconds * PARTICLE_TICKS_PER_SECOND).round() as i64);

    let rotation_quat = Quat::from_euler(
        EulerRot::YXZ,
        emitter.rotation.y as f32,
        emitter.rotation.x as f32,
        emitter.rotation.z as f32,
    );
    if !rotation_quat.is_finite() {
        return empty(0);
    }

    let tint = match emitter.tint {
        Some(tint) => {
            if !tint.r.is_finite()
                || !tint.g.is_finite()
                || !tint.b.is_finite()
                || !tint.a.is_finite()
            {
                return empty(0);
            }
            [
                srgb_to_linear(tint.r),
                srgb_to_linear(tint.g),
                srgb_to_linear(tint.b),
            ]
        }
        None => [1.0, 1.0, 1.0],
    };
    let tint_alpha = emitter
        .tint
        .map(|color| color.a.clamp(0.0, 1.0))
        .unwrap_or(1.0);

    let base_direction = Vec3::from_array(preset.direction);
    let (basis_right, basis_up) = orthonormal_basis(base_direction);
    let cells = preset
        .atlas_columns
        .saturating_mul(preset.atlas_rows)
        .max(1);
    let emitter_position = [emitter.position.x, emitter.position.y, emitter.position.z];

    let max_particles = capacity;
    let mut particles = Vec::with_capacity(max_particles.min(256));
    for index in start_index..=latest {
        let spawn_time = index as f64 / rate;
        let age_f64 = age_seconds - spawn_time;
        if age_f64 < -1.0e-9 {
            continue;
        }
        let age_f64 = age_f64.max(0.0);
        if !age_f64.is_finite() {
            continue;
        }

        let slot = index % window;
        let cycle = index / window;
        let mut rng = SplitMix64::new(particle_seed(emitter.seed as u64, start_tick, slot, cycle));

        let lifetime_u = rng.next_unit();
        let speed_u = rng.next_unit();
        let cone_u1 = rng.next_unit();
        let cone_u2 = rng.next_unit();
        let rotation_u = rng.next_unit();
        let cell = (rng.next_u64() % u64::from(cells)) as u32;

        let lifetime_f64 = lerp_f64(
            f64::from(preset.lifetime_min),
            f64::from(preset.lifetime_max),
            lifetime_u,
        );
        if lifetime_f64 <= 0.0 || age_f64 >= lifetime_f64 {
            continue;
        }
        let lifetime = lifetime_f64 as f32;
        if !lifetime.is_finite() || lifetime <= 0.0 {
            continue;
        }
        let normalized_life = (age_f64 / lifetime_f64).clamp(0.0, 1.0) as f32;

        let speed_f64 = lerp_f64(
            f64::from(preset.speed_min),
            f64::from(preset.speed_max),
            speed_u,
        );
        let size = evaluate_size_curve(&preset.size_curve, normalized_life) * emitter_scale_f32;
        if !size.is_finite() || size <= 0.0 {
            continue;
        }
        let size = size.min(MAX_PARTICLE_SIZE);

        let blend_t = normalized_life;
        let mut color = [0.0f32; 3];
        for channel in 0..3 {
            let value = preset.color_start[channel]
                + (preset.color_end[channel] - preset.color_start[channel]) * blend_t;
            color[channel] = (value * tint[channel]).clamp(0.0, MAX_PARTICLE_COLOR);
        }
        let alpha = (preset.color_start[3]
            + (preset.color_end[3] - preset.color_start[3]) * blend_t)
            .clamp(0.0, 1.0)
            * tint_alpha;
        let alpha = alpha.clamp(0.0, 1.0);
        if alpha <= 0.0 {
            continue;
        }

        let local_direction = if preset.spread > 0.0 {
            let cos_max = f64::from(preset.spread.cos());
            let cos_theta = 1.0 - cone_u1 * (1.0 - cos_max);
            let sin_theta = (1.0 - cos_theta * cos_theta).max(0.0).sqrt();
            let phi = cone_u2 * TAU;
            (base_direction * cos_theta as f32
                + basis_right * (sin_theta * phi.cos()) as f32
                + basis_up * (sin_theta * phi.sin()) as f32)
                .normalize_or_zero()
        } else {
            base_direction
        };
        if !local_direction.is_finite() || local_direction.length_squared() <= 1.0e-12 {
            continue;
        }
        let world_direction = rotation_quat * local_direction;
        let world_direction = world_direction.normalize_or_zero();
        if !world_direction.is_finite() || world_direction.length_squared() <= 1.0e-12 {
            continue;
        }

        let displacement = speed_f64 * emitter_scale * age_f64;
        let world_x = emitter_position[0] + f64::from(world_direction.x) * displacement;
        let world_y = emitter_position[1] + f64::from(world_direction.y) * displacement;
        let world_z = emitter_position[2] + f64::from(world_direction.z) * displacement;
        if !world_x.is_finite() || !world_y.is_finite() || !world_z.is_finite() {
            continue;
        }
        let relative = render_origin.relative_f32(WorldPosition {
            x: world_x,
            y: world_y,
            z: world_z,
        });
        if !relative.is_finite() {
            continue;
        }

        let speed_f32 = speed_f64 as f32 * emitter_scale_f32;
        let velocity = [
            world_direction.x * speed_f32,
            world_direction.y * speed_f32,
            world_direction.z * speed_f32,
        ];
        if !velocity.iter().all(|value| value.is_finite()) {
            continue;
        }

        let age = age_f64 as f32;
        let rotation = (rotation_u * TAU) as f32 + preset.spin * age;
        if !rotation.is_finite() {
            continue;
        }

        particles.push(EvaluatedParticle {
            position: [relative.x, relative.y, relative.z],
            velocity,
            age,
            lifetime,
            size,
            rotation,
            color,
            alpha,
            blend: preset.blend,
            softness: preset.softness,
            texture_index: if cells > 1 { cell % cells } else { 0 },
        });
    }

    budget.consume(particles.len());
    EvaluatedParticleEmitter {
        id: emitter.id.clone(),
        preset_id: preset.id.clone(),
        capacity,
        particles,
        atlas_columns: preset.atlas_columns,
        atlas_rows: preset.atlas_rows,
    }
}

/// Evaluate a batch of snapshot emitters with one shared [`ParticleBudget`].
/// Emitters naming an unknown preset are skipped, preserving input order.
pub fn evaluate_particle_emitters(
    presets: &ParticlePresetLibrary,
    emitters: &[RenderParticleEmitter],
    tick: i64,
    render_origin: RenderOrigin,
    lod: ParticleLod,
) -> EvaluatedParticleFrame {
    let mut budget = ParticleBudget::default();
    let mut evaluated = Vec::new();
    for emitter in emitters {
        let Some(preset) = presets.get(&emitter.preset_id) else {
            continue;
        };
        let result =
            evaluate_particle_emitter(preset, emitter, tick, render_origin, lod, &mut budget);
        if !result.particles.is_empty() {
            evaluated.push(result);
        }
    }
    EvaluatedParticleFrame {
        emitters: evaluated,
    }
}

fn lerp_f64(min: f64, max: f64, unit: f64) -> f64 {
    min + (max - min) * unit.clamp(0.0, 1.0)
}

fn srgb_to_linear(value: f32) -> f32 {
    let value = value.clamp(0.0, 1.0);
    if value <= 0.04045 {
        value / 12.92
    } else {
        ((value + 0.055) / 1.055).powf(2.4)
    }
}

fn orthonormal_basis(direction: Vec3) -> (Vec3, Vec3) {
    let reference = if direction.x.abs() < 0.9 {
        Vec3::X
    } else {
        Vec3::Y
    };
    let right = direction.cross(reference).normalize_or_zero();
    let up = right.cross(direction).normalize_or_zero();
    (right, up)
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct PresetDocument {
    schema: String,
    version: u32,
    id: String,
    capacity: u32,
    lifetime: RangeDocument,
    rate: f32,
    speed: RangeDocument,
    #[serde(default = "default_direction")]
    direction: [f32; 3],
    #[serde(default)]
    spread: f32,
    size_curve: Vec<SizeKeyDocument>,
    color_start: [f32; 4],
    color_end: [f32; 4],
    #[serde(default = "default_blend")]
    blend: String,
    #[serde(default)]
    softness: f32,
    #[serde(default)]
    spin: f32,
    #[serde(default)]
    atlas: Option<AtlasDocument>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct RangeDocument {
    min: f32,
    max: f32,
}

#[derive(Debug, Deserialize)]
struct SizeKeyDocument {
    t: f32,
    value: f32,
}

#[derive(Debug, Deserialize)]
struct AtlasDocument {
    columns: u32,
    rows: u32,
}

fn default_direction() -> [f32; 3] {
    [0.0, 1.0, 0.0]
}

fn default_blend() -> String {
    "alpha".to_string()
}

#[cfg(test)]
mod tests {
    use super::*;
    use oncraft_protocol::{RenderColor, RenderVector3};

    fn preset_json() -> &'static str {
        r#"{
            "schema": "oncraft.particle-preset",
            "version": 1,
            "id": "thruster",
            "capacity": 32,
            "lifetime": { "min": 0.5, "max": 1.5 },
            "rate": 20.0,
            "speed": { "min": 1.0, "max": 3.0 },
            "direction": [0.0, 0.0, 1.0],
            "spread": 0.25,
            "sizeCurve": [
                { "t": 0.0, "value": 0.25 },
                { "t": 0.5, "value": 0.5 },
                { "t": 1.0, "value": 0.0 }
            ],
            "colorStart": [1.0, 0.8, 0.4, 1.0],
            "colorEnd": [0.5, 0.1, 0.05, 0.0],
            "blend": "additive",
            "softness": 0.75,
            "spin": 0.5,
            "atlas": { "columns": 2, "rows": 2 }
        }"#
    }

    fn preset() -> ParticlePreset {
        ParticlePreset::parse(preset_json()).expect("valid preset")
    }

    fn emitter(seed: i64, age_seconds: f64) -> RenderParticleEmitter {
        RenderParticleEmitter {
            id: "thruster-1".to_string(),
            preset_id: "thruster".to_string(),
            seed,
            age_seconds,
            position: RenderVector3 {
                x: 10.0,
                y: 2.0,
                z: -3.0,
            },
            rotation: RenderVector3 {
                x: 0.0,
                y: 0.0,
                z: 0.0,
            },
            attach_id: None,
            attach_bone: None,
            scale: None,
            tint: None,
        }
    }

    #[test]
    fn splitmix64_matches_procgen_reference_vectors() {
        let mut rng = SplitMix64::new(0);
        assert_eq!(0xE220_A839_7B1D_CDAF, rng.next_u64());
        assert_eq!(0x6E78_9E6A_A1B9_65F4, rng.next_u64());
        assert_eq!(0x06C4_5D18_8009_454F, rng.next_u64());
        assert_eq!(0xF88B_B8A8_724C_81EC, rng.next_u64());
    }

    #[test]
    fn parses_full_preset() {
        let preset = preset();
        assert_eq!("thruster", preset.id);
        assert_eq!(32, preset.capacity);
        assert_eq!(0.5, preset.lifetime_min);
        assert_eq!(1.5, preset.lifetime_max);
        assert_eq!(20.0, preset.rate);
        assert_eq!([0.0, 0.0, 1.0], preset.direction);
        assert_eq!(0.25, preset.spread);
        assert_eq!(3, preset.size_curve.len());
        assert_eq!(ParticleBlend::Additive, preset.blend);
        assert_eq!(0.75, preset.softness);
        assert_eq!(0.5, preset.spin);
        assert_eq!((2, 2), (preset.atlas_columns, preset.atlas_rows));
    }

    #[test]
    fn defaults_fill_optional_fields() {
        let json = r#"{
            "schema": "oncraft.particle-preset",
            "version": 1,
            "id": "sparks",
            "capacity": 8,
            "lifetime": { "min": 0.1, "max": 0.2 },
            "rate": 4.0,
            "speed": { "min": 0.0, "max": 1.0 },
            "sizeCurve": [{ "t": 0.0, "value": 0.1 }],
            "colorStart": [1.0, 1.0, 1.0, 1.0],
            "colorEnd": [1.0, 1.0, 1.0, 0.0]
        }"#;
        let preset = ParticlePreset::parse(json).expect("defaults preset");
        assert_eq!([0.0, 1.0, 0.0], preset.direction);
        assert_eq!(0.0, preset.spread);
        assert_eq!(ParticleBlend::Alpha, preset.blend);
        assert_eq!(0.0, preset.softness);
        assert_eq!(0.0, preset.spin);
        assert_eq!((1, 1), (preset.atlas_columns, preset.atlas_rows));
    }

    #[test]
    fn validation_rejects_malformed_presets() {
        let cases = [
            (
                preset_json().replace("oncraft.particle-preset", "other"),
                "schema",
            ),
            (
                preset_json().replace("\"version\": 1", "\"version\": 2"),
                "version",
            ),
            (preset_json().replace("\"thruster\"", "\"\""), "id"),
            (
                preset_json().replace("\"capacity\": 32", "\"capacity\": 5000"),
                "capacity",
            ),
            (
                preset_json().replace("\"min\": 0.5", "\"min\": 0.0"),
                "lifetime.min",
            ),
            (
                preset_json().replace("\"max\": 1.5", "\"max\": 0.1"),
                "lifetime.max",
            ),
            (
                preset_json().replace("\"rate\": 20.0", "\"rate\": -1.0"),
                "rate",
            ),
            (
                preset_json().replace("\"max\": 3.0", "\"max\": 0.5"),
                "speed.max",
            ),
            (
                preset_json().replace("\"t\": 0.5", "\"t\": 1.5"),
                "sizeCurve",
            ),
            (
                preset_json().replace("\"t\": 0.5", "\"t\": 0.0"),
                "sizeCurve",
            ),
            (
                preset_json().replace("\"value\": 0.5", "\"value\": -1.0"),
                "sizeCurve",
            ),
            (
                preset_json().replace(
                    "\"colorEnd\": [0.5, 0.1, 0.05, 0.0]",
                    "\"colorEnd\": [0.5, 0.1, 0.05, 1.5]",
                ),
                "colorEnd",
            ),
            (
                preset_json().replace("\"blend\": \"additive\"", "\"blend\": \"screen\""),
                "blend",
            ),
            (
                preset_json().replace("\"softness\": 0.75", "\"softness\": -1.0"),
                "softness",
            ),
            (
                preset_json().replace("\"columns\": 2, \"rows\": 2", "\"columns\": 0, \"rows\": 2"),
                "atlas",
            ),
            (
                preset_json().replace(
                    "\"columns\": 2, \"rows\": 2",
                    "\"columns\": 128, \"rows\": 128",
                ),
                "atlas",
            ),
            (
                preset_json().replace(
                    "\"direction\": [0.0, 0.0, 1.0]",
                    "\"direction\": [0.0, 0.0, 0.0]",
                ),
                "direction",
            ),
            (
                preset_json().replace("\"spread\": 0.25", "\"spread\": 4.0"),
                "spread",
            ),
        ];
        for (json, field) in cases {
            let error = ParticlePreset::parse(&json).expect_err(field);
            assert_eq!(field, error.field, "unexpected error: {error}");
        }
        assert_eq!("json", ParticlePreset::parse("{").unwrap_err().field);
    }

    #[test]
    fn evaluation_is_deterministic_and_seed_dependent() {
        let preset = preset();
        let first_emitter = emitter(7, 1.0);
        let mut budget = ParticleBudget::default();
        let first = evaluate_particle_emitter(
            &preset,
            &first_emitter,
            60,
            RenderOrigin::ZERO,
            ParticleLod::High,
            &mut budget,
        );
        let mut budget = ParticleBudget::default();
        let second = evaluate_particle_emitter(
            &preset,
            &first_emitter,
            60,
            RenderOrigin::ZERO,
            ParticleLod::High,
            &mut budget,
        );
        assert_eq!(first, second);
        assert!(!first.particles.is_empty());
        assert!(first.particles.len() <= preset.capacity as usize);
        assert!(first.particles.iter().all(|particle| {
            particle.position.iter().all(|value| value.is_finite())
                && particle.size > 0.0
                && particle.alpha > 0.0
                && particle.age < particle.lifetime
                && particle.texture_index < 4
        }));

        let mut budget = ParticleBudget::default();
        let other_seed = evaluate_particle_emitter(
            &preset,
            &emitter(8, 1.0),
            60,
            RenderOrigin::ZERO,
            ParticleLod::High,
            &mut budget,
        );
        assert_ne!(first, other_seed);
    }

    #[test]
    fn advancing_tick_and_age_keeps_emitter_stream_stable() {
        let preset = ParticlePreset::parse(
            r#"{
                "schema": "oncraft.particle-preset",
                "version": 1,
                "id": "stable",
                "capacity": 64,
                "lifetime": { "min": 4.0, "max": 4.0 },
                "rate": 1.0,
                "speed": { "min": 1.0, "max": 1.0 },
                "sizeCurve": [{ "t": 0.0, "value": 0.2 }, { "t": 1.0, "value": 0.2 }],
                "colorStart": [1.0, 1.0, 1.0, 1.0],
                "colorEnd": [1.0, 1.0, 1.0, 1.0]
            }"#,
        )
        .unwrap();
        let mut budget = ParticleBudget::default();
        let early = evaluate_particle_emitter(
            &preset,
            &emitter(3, 2.0),
            120,
            RenderOrigin::ZERO,
            ParticleLod::High,
            &mut budget,
        );
        let mut budget = ParticleBudget::default();
        let later = evaluate_particle_emitter(
            &preset,
            &emitter(3, 3.0),
            180,
            RenderOrigin::ZERO,
            ParticleLod::High,
            &mut budget,
        );
        // Spawn index 0 appears in both frames: same stream attributes, older age.
        assert_eq!(early.particles[0].lifetime, later.particles[0].lifetime);
        assert_eq!(early.particles[0].velocity, later.particles[0].velocity);
        assert_eq!(early.particles[0].rotation, later.particles[0].rotation);
        assert!(later.particles[0].age > early.particles[0].age);

        // Different tick with the same age shifts the emitter start tick.
        let mut budget = ParticleBudget::default();
        let shifted_tick = evaluate_particle_emitter(
            &preset,
            &emitter(3, 2.0),
            121,
            RenderOrigin::ZERO,
            ParticleLod::High,
            &mut budget,
        );
        assert_ne!(
            early.particles[0].rotation,
            shifted_tick.particles[0].rotation
        );
    }

    #[test]
    fn results_are_camera_relative_and_survive_render_origin_rebase() {
        let preset = preset();
        let mut world_emitter = emitter(9, 1.0);
        world_emitter.position = RenderVector3 {
            x: 16_001.25,
            y: 4.5,
            z: -16_002.75,
        };
        let mut budget = ParticleBudget::default();
        let origin_zero = evaluate_particle_emitter(
            &preset,
            &world_emitter,
            60,
            RenderOrigin::ZERO,
            ParticleLod::High,
            &mut budget,
        );
        let mut budget = ParticleBudget::default();
        let origin_rebased = evaluate_particle_emitter(
            &preset,
            &world_emitter,
            60,
            RenderOrigin {
                x: 16_000.0,
                y: 0.0,
                z: -16_000.0,
            },
            ParticleLod::High,
            &mut budget,
        );
        assert_eq!(origin_zero.particles.len(), origin_rebased.particles.len());
        for (a, b) in origin_zero
            .particles
            .iter()
            .zip(origin_rebased.particles.iter())
        {
            assert_eq!(a.age, b.age);
            assert_eq!(a.lifetime, b.lifetime);
            assert_eq!(a.size, b.size);
            assert_eq!(a.color, b.color);
            assert_eq!(a.velocity, b.velocity);
            // Rebased coordinates keep sub-millimetre precision at 16 km.
            let expected_x = 1.25 + f64::from(b.velocity[0]) * f64::from(b.age);
            let expected_y = 4.5 + f64::from(b.velocity[1]) * f64::from(b.age);
            let expected_z = -2.75 + f64::from(b.velocity[2]) * f64::from(b.age);
            assert!((f64::from(b.position[0]) - expected_x).abs() < 1.0e-4);
            assert!((f64::from(b.position[1]) - expected_y).abs() < 1.0e-4);
            assert!((f64::from(b.position[2]) - expected_z).abs() < 1.0e-4);
            // Shifting the origin by a round 16 km moves the relative point
            // back by exactly that offset within f32 rounding at 16 km.
            assert!((f64::from(a.position[0]) - 16_000.0 - f64::from(b.position[0])).abs() < 0.01);
            assert!((f64::from(a.position[1]) - f64::from(b.position[1])).abs() < 1.0e-4);
            assert!((f64::from(a.position[2]) + 16_000.0 - f64::from(b.position[2])).abs() < 0.01);
        }
    }

    #[test]
    fn capacity_lod_and_global_budget_are_hard_limits() {
        let json = preset_json()
            .replace("\"capacity\": 32", "\"capacity\": 100")
            .replace("\"min\": 0.5, \"max\": 1.5", "\"min\": 10.0, \"max\": 10.0")
            .replace("\"rate\": 20.0", "\"rate\": 100.0");
        let preset = ParticlePreset::parse(&json).unwrap();
        let emitter = emitter(1, 10.0);
        let mut budget = ParticleBudget::default();
        let high = evaluate_particle_emitter(
            &preset,
            &emitter,
            600,
            RenderOrigin::ZERO,
            ParticleLod::High,
            &mut budget,
        );
        assert_eq!(100, high.particles.len());
        assert_eq!(100, high.capacity);

        let mut budget = ParticleBudget::default();
        let medium = evaluate_particle_emitter(
            &preset,
            &emitter,
            600,
            RenderOrigin::ZERO,
            ParticleLod::Medium,
            &mut budget,
        );
        assert_eq!(50, medium.particles.len());
        assert_eq!(50, medium.capacity);

        let mut budget = ParticleBudget::default();
        let low = evaluate_particle_emitter(
            &preset,
            &emitter,
            600,
            RenderOrigin::ZERO,
            ParticleLod::Low,
            &mut budget,
        );
        assert_eq!(25, low.particles.len());

        let mut budget = ParticleBudget::new(10);
        let first = evaluate_particle_emitter(
            &preset,
            &emitter,
            600,
            RenderOrigin::ZERO,
            ParticleLod::High,
            &mut budget,
        );
        let mut second_emitter = emitter.clone();
        second_emitter.id = "second".to_string();
        let second = evaluate_particle_emitter(
            &preset,
            &second_emitter,
            600,
            RenderOrigin::ZERO,
            ParticleLod::High,
            &mut budget,
        );
        assert_eq!(10, first.particles.len());
        assert_eq!(0, second.particles.len());
        assert_eq!(0, budget.remaining());
        assert_eq!(10, budget.consumed());
        assert_eq!(
            MAX_FRAME_PARTICLES,
            ParticleBudget::new(usize::MAX).remaining()
        );

        let mut budget = ParticleBudget::default();
        let zero_rate =
            ParticlePreset::parse(&preset_json().replace("\"rate\": 20.0", "\"rate\": 0.0"))
                .unwrap();
        let empty = evaluate_particle_emitter(
            &zero_rate,
            &emitter,
            600,
            RenderOrigin::ZERO,
            ParticleLod::High,
            &mut budget,
        );
        assert!(empty.particles.is_empty());
    }

    #[test]
    fn size_curve_color_and_tint_are_applied() {
        let preset = preset();
        assert!((preset.size_at(0.0) - 0.25).abs() < 1e-6);
        assert!((preset.size_at(0.25) - 0.375).abs() < 1e-6);
        assert!((preset.size_at(1.0) - 0.0).abs() < 1e-6);
        assert!((preset.size_at(2.0) - 0.0).abs() < 1e-6);

        // Emitter age zero emits one particle at normalized life 0.
        let mut fresh = emitter(5, 0.0);
        fresh.tint = Some(RenderColor {
            r: 0.5,
            g: 1.0,
            b: 1.0,
            a: 0.5,
        });
        let mut budget = ParticleBudget::default();
        let frame = evaluate_particle_emitter(
            &preset,
            &fresh,
            0,
            RenderOrigin::ZERO,
            ParticleLod::High,
            &mut budget,
        );
        assert_eq!(1, frame.particles.len());
        let particle = frame.particles[0];
        assert!((particle.size - 0.25).abs() < 1e-6);
        assert!((particle.color[0] - srgb_to_linear(0.5)).abs() < 1e-6);
        assert!((particle.color[1] - 0.8).abs() < 1e-6);
        assert!((particle.alpha - 0.5).abs() < 1e-6);
        assert_eq!(ParticleBlend::Additive, particle.blend);
    }

    #[test]
    fn rotation_and_scale_affect_world_motion() {
        let json = r#"{
            "schema": "oncraft.particle-preset",
            "version": 1,
            "id": "axis",
            "capacity": 4,
            "lifetime": { "min": 2.0, "max": 2.0 },
            "rate": 1.0,
            "speed": { "min": 1.0, "max": 1.0 },
            "direction": [0.0, 0.0, 1.0],
            "sizeCurve": [{ "t": 0.0, "value": 0.5 }],
            "colorStart": [1.0, 1.0, 1.0, 1.0],
            "colorEnd": [1.0, 1.0, 1.0, 1.0]
        }"#;
        let preset = ParticlePreset::parse(json).unwrap();
        let mut rotated = emitter(1, 1.0);
        rotated.position = RenderVector3 {
            x: 0.0,
            y: 0.0,
            z: 0.0,
        };
        rotated.rotation = RenderVector3 {
            x: 0.0,
            y: std::f64::consts::FRAC_PI_2,
            z: 0.0,
        };
        rotated.scale = Some(2.0);
        let mut budget = ParticleBudget::default();
        let frame = evaluate_particle_emitter(
            &preset,
            &rotated,
            60,
            RenderOrigin::ZERO,
            ParticleLod::High,
            &mut budget,
        );
        let particle = frame.particles[0];
        // YXZ yaw +90 degrees maps local +Z onto world +X.
        assert!((particle.velocity[0] - 2.0).abs() < 1e-5);
        assert!(particle.velocity[1].abs() < 1e-5);
        assert!(particle.velocity[2].abs() < 1e-5);
        assert!((particle.position[0] - 2.0).abs() < 1e-5);
        assert!((particle.size - 1.0).abs() < 1e-5);
    }

    #[test]
    fn malformed_emitter_yields_empty_result() {
        let preset = preset();
        let mut budget = ParticleBudget::default();
        let mut bad_age = emitter(1, f64::NAN);
        bad_age.age_seconds = f64::NAN;
        let result = evaluate_particle_emitter(
            &preset,
            &bad_age,
            60,
            RenderOrigin::ZERO,
            ParticleLod::High,
            &mut budget,
        );
        assert!(result.particles.is_empty());
        assert_eq!(0, result.capacity);

        let mut bad_scale = emitter(1, 1.0);
        bad_scale.scale = Some(0.0);
        let result = evaluate_particle_emitter(
            &preset,
            &bad_scale,
            60,
            RenderOrigin::ZERO,
            ParticleLod::High,
            &mut budget,
        );
        assert!(result.particles.is_empty());
    }

    #[test]
    fn library_rejects_duplicate_ids_and_evaluates_frame() {
        let mut library = ParticlePresetLibrary::new();
        library.insert_json(preset_json()).unwrap();
        let error = ParticlePresetLibrary::insert_json(&mut library, preset_json()).unwrap_err();
        assert_eq!("id", error.field);
        assert_eq!(1, library.len());
        assert_eq!("thruster", library.ids().next().unwrap());
        assert!(library.get("missing").is_none());

        let frame = evaluate_particle_emitters(
            &library,
            &[emitter(1, 0.5), {
                let mut unknown = emitter(2, 0.5);
                unknown.preset_id = "missing".to_string();
                unknown
            }],
            30,
            RenderOrigin::ZERO,
            ParticleLod::High,
        );
        assert_eq!(1, frame.emitters.len());
        assert!(!frame.is_empty());
        assert!(frame.active_particle_count() > 0);
        let mut budget = ParticleBudget::default();
        let empty_frame = evaluate_particle_emitter(
            &preset(),
            &emitter(1, 0.5),
            30,
            RenderOrigin::ZERO,
            ParticleLod::High,
            &mut budget,
        );
        assert_eq!(empty_frame.particles.len(), frame.active_particle_count());
    }

    #[test]
    fn particle_seed_changes_with_every_input() {
        let base = particle_seed(1, 2, 3, 4);
        assert_ne!(base, particle_seed(9, 2, 3, 4));
        assert_ne!(base, particle_seed(1, 3, 3, 4));
        assert_ne!(base, particle_seed(1, 2, 9, 4));
        assert_ne!(base, particle_seed(1, 2, 3, 9));
        assert_eq!(base, particle_seed(1, 2, 3, 4));
    }
}
