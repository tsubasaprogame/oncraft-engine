//! Звук как представление: снапшот → звуковые команды, без устройства.
//!
//! ## Границы
//!
//! Здесь нет rodio, cpal и файлов: [`AudioScene`] знает только протокол и
//! выдаёт [`AudioCommand`]. Выход на устройство живёт в `oncraft-native`.
//! Игровых правил нет: какие звуки положены выстрелу или сломанному модулю,
//! решает эта модель представления, а не домен.
//!
//! Логика повторяет эталонные клиенты:
//! * двигатели — до 7 ближайших NPC и корабль игрока, только в космосе;
//! * поломка модуля — переход `broken: false → true`, не каждый снапшот;
//! * выстрел — лазер в момент `delayTicks`, попадание через 8 тиков,
//!   взрыв — если цель уничтожена этим залпом;
//! * смена системы, выход из космоса и переподключение сбрасывают состояние,
//!   чтобы старые выстрелы не звучали в новом мире.
//!
//! [`NullAudioEngine`] — явный fallback: команды принимаются и отбрасываются,
//! а не подменяются другим поведением.

use std::collections::{BTreeMap, BTreeSet};

use oncraft_protocol::{RenderLocationKind, RenderPoint, RenderShip, RenderSnapshot};
#[cfg(test)]
use oncraft_protocol::{RenderModuleState, RenderShot};

/// Мировые единицы на единицу аудиопространства (как `SceneGeometry.WORLD_SCALE`).
pub const AUDIO_WORLD_SCALE: f32 = 10.0;
/// Через сколько тиков после выстрела слышно попадание.
pub const IMPACT_TICKS: f64 = 8.0;
/// Сколько NPC-двигателей звучит одновременно.
pub const MAX_NPC_ENGINE_LOOPS: usize = 7;
/// Длительность тика в наносекундах по умолчанию (30 тиков/с).
pub const DEFAULT_TICK_NANOS: i64 = 33_333_333;

/// Точка в аудиопространстве. Ось Y — вверх, поэтому плоскость мира X/Y
/// отображается в X/Z; знак Z повторяет `SpatialAudioCoordinates`.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct AudioPosition {
    pub x: f32,
    pub y: f32,
    pub z: f32,
}

impl Default for AudioPosition {
    fn default() -> Self {
        Self::ZERO
    }
}

impl AudioPosition {
    pub const ZERO: Self = Self {
        x: 0.0,
        y: 0.0,
        z: 0.0,
    };

    pub fn new(x: f32, y: f32, z: f32) -> Self {
        Self { x, y, z }
    }

    /// Мировая точка `(x, y)` в аудиопозицию.
    pub fn from_world(x: f32, y: f32) -> Self {
        Self {
            x: x / AUDIO_WORLD_SCALE,
            y: 0.0,
            z: -y / AUDIO_WORLD_SCALE,
        }
    }

    pub fn from_point(point: &RenderPoint) -> Self {
        Self::from_world(point.x, point.y)
    }

    pub fn distance(self, other: Self) -> f32 {
        let dx = self.x - other.x;
        let dy = self.y - other.y;
        let dz = self.z - other.z;
        (dx * dx + dy * dy + dz * dz).sqrt()
    }
}

/// Что звучит.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub enum AudioCue {
    Engine,
    Laser,
    Hit,
    Explosion,
    ModuleBreak,
    UiClick,
}

/// Музыкальный трек. Путь к файлу и проверку его наличия решает native-слой.
#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub enum MusicTrack {
    /// Спокойная музыка системы.
    Space,
    /// Боевая музыка, если файл существует.
    Combat,
    /// Эмбиент планеты; id приходит от ядра.
    PlanetAmbient { planet_id: String },
}

/// Команда выхода. Транспорт и файлы выбирает native-слой.
#[derive(Debug, Clone, PartialEq)]
pub enum AudioCommand {
    Play {
        cue: AudioCue,
        position: AudioPosition,
    },
    /// Непозиционный интерфейсный звук (клик).
    PlayUi,
    PlayMusic {
        track: MusicTrack,
    },
    StopMusic,
    PlayLoop {
        key: String,
        cue: AudioCue,
        position: AudioPosition,
    },
    MoveLoop {
        key: String,
        position: AudioPosition,
    },
    StopLoop {
        key: String,
    },
    SetListener {
        position: AudioPosition,
        forward: AudioPosition,
        up: AudioPosition,
    },
}

/// Выход аудио. `NullAudioEngine` реализует его, не создавая устройство.
pub trait AudioEngine {
    fn apply(&mut self, command: &AudioCommand);
}

/// Fallback: звука нет, но контракт соблюдён.
#[derive(Debug, Default, Clone, Copy, PartialEq, Eq)]
pub struct NullAudioEngine;

impl AudioEngine for NullAudioEngine {
    fn apply(&mut self, _command: &AudioCommand) {}
}

#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord)]
struct ModuleKey {
    ship_id: String,
    slot_index: i32,
    module_id: String,
}

#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord)]
struct ShotKey {
    system_id: String,
    turn_number: i32,
    volley_index: i32,
}

#[derive(Debug, Clone, PartialEq)]
struct AudioShot {
    from: AudioPosition,
    to: AudioPosition,
    damage: i32,
    delay_ticks: i32,
    volley_index: i32,
    target_id: ShotTarget,
}

/// Цель выстрела нужна только для сопоставления с уничтоженным кораблём.
#[derive(Debug, Clone, PartialEq, Eq)]
struct ShotTarget(String);

#[derive(Debug, Clone, PartialEq)]
struct ShotState {
    shot: AudioShot,
    elapsed_at_receipt: i32,
    received_at: i64,
    explosion: bool,
    fired: bool,
    impacted: bool,
}

/// Чистая звуковая сцена: обновляется снапшотом, сэмплируется каждый кадр.
#[derive(Debug, Clone)]
pub struct AudioScene {
    tick_nanos: i64,
    last: Option<(String, i64)>,
    previous_modules: BTreeMap<ModuleKey, bool>,
    previous_hull: BTreeMap<String, i32>,
    shots: BTreeMap<ShotKey, ShotState>,
    exploded_targets: BTreeSet<String>,
    engines: BTreeMap<String, AudioPosition>,
    music: Option<MusicTrack>,
    iron_yard: crate::iron_yard_audio::IronYardAudio,
}

impl Default for AudioScene {
    fn default() -> Self {
        Self::new()
    }
}

impl AudioScene {
    pub fn new() -> Self {
        Self::with_tick_nanos(DEFAULT_TICK_NANOS)
    }

    pub fn with_tick_nanos(tick_nanos: i64) -> Self {
        Self {
            tick_nanos: tick_nanos.max(1),
            last: None,
            previous_modules: BTreeMap::new(),
            previous_hull: BTreeMap::new(),
            shots: BTreeMap::new(),
            exploded_targets: BTreeSet::new(),
            engines: BTreeMap::new(),
            music: None,
            iron_yard: crate::iron_yard_audio::IronYardAudio::new(),
        }
    }

    /// Применить авторитетный снапшот. Повторный `sequence` не переигрывает
    /// звуки, но позиции двигателей обновляются: они зависят от кадра, а не
    /// от нового состояния.
    pub fn update(&mut self, snapshot: &RenderSnapshot, now_nanos: i64) -> Vec<AudioCommand> {
        if snapshot.iron_yard_hud.is_some() {
            let mut commands = Vec::new();
            let muted = snapshot.iron_yard_hud.as_ref().is_some_and(|h| h.muted);
            if muted {
                if self.music.take().is_some() {
                    commands.push(AudioCommand::StopMusic);
                }
            } else {
                self.update_music(snapshot, &mut commands);
            }
            commands.extend(self.iron_yard.update(snapshot));
            self.last = Some((snapshot.system_id.clone(), snapshot.sequence));
            return commands;
        }
        let mut commands = self.iron_yard.clear();
        commands.extend(self.update_inner(snapshot, now_nanos));
        commands
    }

    fn update_inner(&mut self, snapshot: &RenderSnapshot, now_nanos: i64) -> Vec<AudioCommand> {
        let mut commands = Vec::new();
        if self.last.as_ref().is_some_and(|(system, sequence)| {
            system == &snapshot.system_id && snapshot.sequence <= *sequence
        }) {
            self.update_engines(snapshot, &mut commands);
            return commands;
        }

        self.update_music(snapshot, &mut commands);
        self.update_engines(snapshot, &mut commands);

        if snapshot.location.kind != RenderLocationKind::Space {
            self.reset_combat_state();
            return commands;
        }

        let system_changed = self
            .last
            .as_ref()
            .is_some_and(|(system, _)| system != &snapshot.system_id);
        if system_changed {
            self.previous_modules.clear();
            self.previous_hull.clear();
            self.shots.clear();
            self.exploded_targets.clear();
        }

        self.update_modules(snapshot, &mut commands);
        let destroyed = self.destroyed_ships(snapshot);
        self.update_shots(snapshot, now_nanos, &destroyed);

        self.previous_hull = snapshot
            .ships
            .iter()
            .map(|ship| (ship.id.clone(), ship.hull_hp))
            .collect();
        self.last = Some((snapshot.system_id.clone(), snapshot.sequence));
        commands
    }

    /// Издать звуки, срок которых наступил. Вызывать каждый кадр.
    pub fn sample(&mut self, now_nanos: i64) -> Vec<AudioCommand> {
        let mut ordered: Vec<(i32, i32, ShotKey)> = self
            .shots
            .iter()
            .map(|(key, state)| (state.shot.delay_ticks, state.shot.volley_index, key.clone()))
            .collect();
        ordered.sort_by(|left, right| (left.0, left.1, &left.2).cmp(&(right.0, right.1, &right.2)));

        let mut commands = Vec::new();
        for (_, _, key) in ordered {
            let Some(state) = self.shots.get_mut(&key) else {
                continue;
            };
            let elapsed = now_nanos.saturating_sub(state.received_at);
            let fraction = elapsed as f64 / self.tick_nanos as f64;
            let age = f64::from(state.elapsed_at_receipt) - f64::from(state.shot.delay_ticks)
                + fraction.max(0.0);

            if !state.fired && age >= 0.0 {
                commands.push(AudioCommand::Play {
                    cue: AudioCue::Laser,
                    position: state.shot.from,
                });
                state.fired = true;
            }
            if !state.impacted && age >= IMPACT_TICKS {
                if state.shot.damage > 0 {
                    commands.push(AudioCommand::Play {
                        cue: AudioCue::Hit,
                        position: state.shot.to,
                    });
                }
                if state.explosion {
                    commands.push(AudioCommand::Play {
                        cue: AudioCue::Explosion,
                        position: state.shot.to,
                    });
                }
                state.impacted = true;
            }
        }
        commands
    }

    /// Остановить все циклы, музыку и забыть состояние (разрыв/выход).
    pub fn clear(&mut self) -> Vec<AudioCommand> {
        let mut commands: Vec<AudioCommand> = self.iron_yard.clear();
        commands.extend(
            self.engines
                .keys()
                .map(|key| AudioCommand::StopLoop { key: key.clone() }),
        );
        if self.music.take().is_some() {
            commands.push(AudioCommand::StopMusic);
        }
        self.reset_combat_state();
        commands
    }

    fn reset_combat_state(&mut self) {
        self.engines.clear();
        self.last = None;
        self.previous_modules.clear();
        self.previous_hull.clear();
        self.shots.clear();
        self.exploded_targets.clear();
    }

    /// Сменить музыку только при смене трека: повторный снапшот не должен
    /// перезапускать MP3 с начала.
    fn update_music(&mut self, snapshot: &RenderSnapshot, commands: &mut Vec<AudioCommand>) {
        let desired = music_for(snapshot);
        if self.music.as_ref() != Some(&desired) {
            commands.push(AudioCommand::PlayMusic {
                track: desired.clone(),
            });
            self.music = Some(desired);
        }
    }

    fn update_engines(&mut self, snapshot: &RenderSnapshot, commands: &mut Vec<AudioCommand>) {
        let player = snapshot.ships.iter().find(|ship| ship.player);
        let selected = if snapshot.location.kind == RenderLocationKind::Space {
            player
                .map(|player| select_engines(snapshot, player))
                .unwrap_or_default()
        } else {
            Vec::new()
        };

        let selected_keys: BTreeSet<String> = selected.iter().map(|(key, _)| key.clone()).collect();
        let stopped: Vec<String> = self
            .engines
            .keys()
            .filter(|key| !selected_keys.contains(*key))
            .cloned()
            .collect();
        for key in stopped {
            commands.push(AudioCommand::StopLoop { key: key.clone() });
            self.engines.remove(&key);
        }

        for (key, ship) in selected {
            let position = AudioPosition::from_point(&ship.position);
            if self.engines.contains_key(&key) {
                commands.push(AudioCommand::MoveLoop {
                    key: key.clone(),
                    position,
                });
            } else {
                commands.push(AudioCommand::PlayLoop {
                    key: key.clone(),
                    cue: AudioCue::Engine,
                    position,
                });
            }
            self.engines.insert(key, position);
        }

        if snapshot.location.kind == RenderLocationKind::Space {
            if let Some(player) = player {
                let heading = player.heading;
                commands.push(AudioCommand::SetListener {
                    position: AudioPosition::from_point(&player.position),
                    forward: AudioPosition::new(heading.cos() as f32, 0.0, -(heading.sin() as f32)),
                    up: AudioPosition::new(0.0, 1.0, 0.0),
                });
            }
        }
    }

    fn update_modules(&mut self, snapshot: &RenderSnapshot, commands: &mut Vec<AudioCommand>) {
        let mut next = BTreeMap::new();
        for ship in &snapshot.ships {
            for module in &ship.modules {
                let key = ModuleKey {
                    ship_id: ship.id.clone(),
                    slot_index: module.slot_index,
                    module_id: module.module_id.clone(),
                };
                if module.broken
                    && self
                        .previous_modules
                        .get(&key)
                        .is_some_and(|was_broken| !was_broken)
                {
                    commands.push(AudioCommand::Play {
                        cue: AudioCue::ModuleBreak,
                        position: AudioPosition::from_point(&ship.position),
                    });
                }
                next.insert(key, module.broken);
            }
        }
        self.previous_modules = next;
    }

    fn destroyed_ships(&self, snapshot: &RenderSnapshot) -> BTreeSet<String> {
        snapshot
            .ships
            .iter()
            .filter(|ship| {
                self.previous_hull
                    .get(&ship.id)
                    .is_some_and(|hull| *hull > 0 && ship.hull_hp <= 0)
            })
            .map(|ship| ship.id.clone())
            .collect()
    }

    fn update_shots(
        &mut self,
        snapshot: &RenderSnapshot,
        now_nanos: i64,
        destroyed: &BTreeSet<String>,
    ) {
        let Some(combat) = &snapshot.combat else {
            self.shots.clear();
            return;
        };
        let elapsed = (combat.resolution_ticks_total - combat.tick_remaining).max(0);
        let mut next = BTreeMap::new();
        for shot in &combat.last_shots {
            let key = ShotKey {
                system_id: snapshot.system_id.clone(),
                turn_number: combat.turn_number,
                volley_index: shot.volley_index,
            };
            let previous = self.shots.get(&key);
            let mut explosion = previous.is_some_and(|state| state.explosion);
            if previous.is_none()
                && destroyed.contains(&shot.target_id)
                && self.exploded_targets.insert(shot.target_id.clone())
            {
                explosion = true;
            }
            let received_at = previous
                .map(|state| {
                    if state.elapsed_at_receipt == elapsed {
                        state.received_at
                    } else {
                        now_nanos
                    }
                })
                .unwrap_or(now_nanos);
            let state = ShotState {
                shot: AudioShot {
                    from: AudioPosition::from_point(&shot.from),
                    to: AudioPosition::from_point(&shot.to),
                    damage: shot.damage,
                    delay_ticks: shot.delay_ticks,
                    volley_index: shot.volley_index,
                    target_id: ShotTarget(shot.target_id.clone()),
                },
                elapsed_at_receipt: elapsed,
                received_at,
                explosion,
                fired: previous.is_some_and(|state| state.fired),
                impacted: previous.is_some_and(|state| state.impacted),
            };
            next.insert(key, state);
        }
        self.shots = next;
    }
}

fn music_for(snapshot: &RenderSnapshot) -> MusicTrack {
    if snapshot.combat.is_some() {
        return MusicTrack::Combat;
    }
    if snapshot.location.kind == RenderLocationKind::Space {
        return MusicTrack::Space;
    }
    snapshot
        .location
        .planet_id
        .as_ref()
        .filter(|planet_id| !planet_id.is_empty())
        .map(|planet_id| MusicTrack::PlanetAmbient {
            planet_id: planet_id.clone(),
        })
        .unwrap_or(MusicTrack::Space)
}

fn select_engines<'a>(
    snapshot: &'a RenderSnapshot,
    player: &'a RenderShip,
) -> Vec<(String, &'a RenderShip)> {
    let mut selected = Vec::new();
    if player.speed > 0.0 {
        selected.push((engine_key(snapshot, player), player));
    }
    let mut npcs: Vec<&RenderShip> = snapshot
        .ships
        .iter()
        .filter(|ship| !ship.player && ship.speed > 0.0)
        .collect();
    npcs.sort_by(|left, right| {
        let left_distance = distance_squared(player, left);
        let right_distance = distance_squared(player, right);
        left_distance
            .partial_cmp(&right_distance)
            .unwrap_or(std::cmp::Ordering::Equal)
            .then_with(|| left.id.cmp(&right.id))
    });
    npcs.truncate(MAX_NPC_ENGINE_LOOPS);
    selected.extend(
        npcs.into_iter()
            .map(|ship| (engine_key(snapshot, ship), ship)),
    );
    selected
}

fn engine_key(snapshot: &RenderSnapshot, ship: &RenderShip) -> String {
    format!("ship:{}:{}", snapshot.system_id, ship.id)
}

fn distance_squared(left: &RenderShip, right: &RenderShip) -> f64 {
    let dx = f64::from(right.position.x - left.position.x);
    let dy = f64::from(right.position.y - left.position.y);
    dx * dx + dy * dy
}

/// Собрать тестовое состояние без JSON.
#[cfg(test)]
fn snapshot(
    sequence: i64,
    kind: RenderLocationKind,
    ships: Vec<RenderShip>,
    combat: Option<oncraft_protocol::RenderCombat>,
) -> RenderSnapshot {
    RenderSnapshot {
        schema_version: 1,
        sequence,
        tick: sequence,
        system_id: "sol".to_string(),
        world_phase: oncraft_protocol::RenderWorldPhase::Planning,
        ships,
        bodies: Vec::new(),
        combat,
        location: oncraft_protocol::RenderLocation {
            kind,
            system_id: "sol".to_string(),
            ..Default::default()
        },
        interaction: None,
        jump_points: Vec::new(),
        star: None,
        r#type: oncraft_protocol::RenderMessageType::Snapshot,
        render_origin: None,
        space_unit: None,
        entities: Vec::new(),
        camera: None,
        skinned_entities: Vec::new(),
        model_instances: Vec::new(),
        particle_emitters: Vec::new(),
        race_hud: None,
        rpg_hud: None,
        iron_yard_hud: None,
        iron_yard_scene: None,
    }
}

#[cfg(test)]
fn ship(id: &str, player: bool, x: f32, y: f32, speed: f64, hull: i32) -> RenderShip {
    RenderShip {
        id: id.to_string(),
        player,
        position: RenderPoint { x, y },
        heading: 0.0,
        speed,
        hull_hp: hull,
        max_hull_hp: 100,
        shield_hp: 0,
        max_shield_hp: 0,
        model_id: "mk1".to_string(),
        modules: Vec::new(),
        weapons: Vec::new(),
        shield_reduction_percent: 0,
        autopilot_target: None,
    }
}

#[cfg(test)]
fn module(slot_index: i32, module_id: &str, broken: bool) -> RenderModuleState {
    RenderModuleState {
        slot_index,
        module_id: module_id.to_string(),
        enabled: true,
        energy_allocation: 0,
        broken,
    }
}

#[cfg(test)]
fn combat(shots: Vec<RenderShot>, elapsed: i32) -> oncraft_protocol::RenderCombat {
    oncraft_protocol::RenderCombat {
        turn_number: 1,
        resolution_ticks_total: 30,
        tick_remaining: 30 - elapsed,
        shared_target_id: None,
        weapon_targets: Vec::new(),
        last_shots: shots,
    }
}

#[cfg(test)]
fn shot(target: &str, damage: i32, delay_ticks: i32) -> RenderShot {
    RenderShot {
        shooter_id: "player".to_string(),
        target_id: target.to_string(),
        from: RenderPoint { x: 0.0, y: 0.0 },
        to: RenderPoint { x: 100.0, y: 0.0 },
        damage,
        module_id: "laser".to_string(),
        slot_index: 0,
        damage_type: "ENERGY".to_string(),
        volley_index: 0,
        delay_ticks,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn world_positions_use_the_reference_scale_and_axis() {
        let position = AudioPosition::from_world(100.0, -50.0);
        assert!((position.x - 10.0).abs() < f32::EPSILON);
        assert!((position.y - 0.0).abs() < f32::EPSILON);
        assert!((position.z - 5.0).abs() < f32::EPSILON);
    }

    #[test]
    fn engines_cover_player_and_seven_nearest_npcs_then_stop() {
        let player = ship("player", true, 0.0, 0.0, 5.0, 100);
        let npcs: Vec<RenderShip> = (0..10)
            .map(|index| {
                ship(
                    &format!("npc-{index}"),
                    false,
                    index as f32 * 10.0,
                    0.0,
                    5.0,
                    100,
                )
            })
            .collect();
        let mut ships = vec![player.clone()];
        ships.extend(npcs);
        let state = snapshot(1, RenderLocationKind::Space, ships, None);
        let mut scene = AudioScene::new();

        let commands = scene.update(&state, 0);
        let loops: Vec<&str> = commands
            .iter()
            .filter_map(|command| match command {
                AudioCommand::PlayLoop { key, cue, .. } => {
                    assert_eq!(AudioCue::Engine, *cue);
                    Some(key.as_str())
                }
                _ => None,
            })
            .collect();
        assert_eq!(8, loops.len(), "player + seven nearest npcs");
        assert_eq!("ship:sol:player", loops[0]);
        assert_eq!("ship:sol:npc-0", loops[1]);
        assert_eq!("ship:sol:npc-6", loops[7]);
        assert!(matches!(
            commands.last(),
            Some(AudioCommand::SetListener { .. })
        ));

        let moved = snapshot(
            2,
            RenderLocationKind::Space,
            vec![ship("player", true, 50.0, 0.0, 5.0, 100)],
            None,
        );
        let commands = scene.update(&moved, 1_000);
        assert!(commands
            .iter()
            .any(|command| matches!(command, AudioCommand::MoveLoop { key, .. } if key == "ship:sol:player")));
        assert!(commands.iter().any(
            |command| matches!(command, AudioCommand::StopLoop { key } if key == "ship:sol:npc-0")
        ));
    }

    #[test]
    fn leaving_space_stops_loops_and_clears_state() {
        let space = snapshot(
            1,
            RenderLocationKind::Space,
            vec![ship("player", true, 0.0, 0.0, 5.0, 100)],
            None,
        );
        let mut scene = AudioScene::new();
        scene.update(&space, 0);

        let planet = snapshot(
            2,
            RenderLocationKind::Planet,
            vec![ship("player", true, 0.0, 0.0, 0.0, 100)],
            None,
        );
        let commands = scene.update(&planet, 1_000);
        assert!(commands.iter().any(
            |command| matches!(command, AudioCommand::StopLoop { key } if key == "ship:sol:player")
        ));

        let clear = scene.clear();
        assert_eq!(vec![AudioCommand::StopMusic], clear);
    }

    #[test]
    fn music_follows_location_combat_and_stops_on_clear() {
        let mut scene = AudioScene::new();
        let space = snapshot(1, RenderLocationKind::Space, Vec::new(), None);
        assert!(has_music(&scene.update(&space, 0), &MusicTrack::Space));
        assert!(
            scene.update(&space, 1_000).is_empty(),
            "same sequence must not restart music"
        );

        let mut planet = snapshot(2, RenderLocationKind::Planet, Vec::new(), None);
        planet.location.planet_id = Some("earth".to_string());
        assert!(has_music(
            &scene.update(&planet, 2_000),
            &MusicTrack::PlanetAmbient {
                planet_id: "earth".to_string()
            }
        ));

        let mut facility = snapshot(3, RenderLocationKind::Facility, Vec::new(), None);
        facility.location.planet_id = Some("earth".to_string());
        assert!(
            scene.update(&facility, 3_000).is_empty(),
            "the same planet ambient continues in the facility"
        );

        let combat = snapshot(
            4,
            RenderLocationKind::Space,
            vec![ship("player", true, 0.0, 0.0, 0.0, 100)],
            Some(combat(Vec::new(), 0)),
        );
        assert!(has_music(
            &scene.update(&combat, 4_000),
            &MusicTrack::Combat
        ));

        assert_eq!(vec![AudioCommand::StopMusic], scene.clear());
    }

    fn has_music(commands: &[AudioCommand], track: &MusicTrack) -> bool {
        commands.iter().any(|command| {
            matches!(command, AudioCommand::PlayMusic { track: actual } if actual == track)
        })
    }

    #[test]
    fn module_break_sounds_only_on_the_false_to_true_transition() {
        let mut first = ship("player", true, 0.0, 0.0, 0.0, 100);
        first.modules = vec![module(0, "engine", false)];
        let mut broken = first.clone();
        broken.modules = vec![module(0, "engine", true)];
        let mut repaired = broken.clone();
        repaired.modules = vec![module(0, "engine", false)];

        let mut scene = AudioScene::new();
        assert!(!scene
            .update(
                &snapshot(1, RenderLocationKind::Space, vec![first], None),
                0
            )
            .iter()
            .any(is_module_break));
        assert!(scene
            .update(
                &snapshot(2, RenderLocationKind::Space, vec![broken.clone()], None),
                1
            )
            .iter()
            .any(is_module_break));
        assert!(!scene
            .update(
                &snapshot(3, RenderLocationKind::Space, vec![broken.clone()], None),
                2
            )
            .iter()
            .any(is_module_break));
        assert!(!scene
            .update(
                &snapshot(4, RenderLocationKind::Space, vec![repaired], None),
                3
            )
            .iter()
            .any(is_module_break));
        assert!(scene
            .update(
                &snapshot(5, RenderLocationKind::Space, vec![broken], None),
                4
            )
            .iter()
            .any(is_module_break));
    }

    fn is_module_break(command: &AudioCommand) -> bool {
        matches!(
            command,
            AudioCommand::Play {
                cue: AudioCue::ModuleBreak,
                ..
            }
        )
    }

    #[test]
    fn shots_fire_on_delay_then_hit_at_impact() {
        let state = snapshot(
            1,
            RenderLocationKind::Space,
            vec![ship("player", true, 0.0, 0.0, 0.0, 100)],
            Some(combat(vec![shot("npc", 5, 10)], 5)),
        );
        let mut scene = AudioScene::with_tick_nanos(1_000);
        scene.update(&state, 0);

        assert!(scene.sample(0).is_empty(), "delay is not reached yet");
        let commands = scene.sample(5_000);
        assert_eq!(
            vec![AudioCommand::Play {
                cue: AudioCue::Laser,
                position: AudioPosition::from_world(0.0, 0.0)
            }],
            commands
        );

        assert!(scene.sample(12_999).is_empty(), "impact is at age 8");
        let commands = scene.sample(13_000);
        assert_eq!(
            vec![AudioCommand::Play {
                cue: AudioCue::Hit,
                position: AudioPosition::from_world(100.0, 0.0)
            }],
            commands
        );
        assert!(scene.sample(20_000).is_empty(), "each sound fires once");
    }

    #[test]
    fn destroyed_target_adds_an_explosion_at_impact() {
        let alive = snapshot(
            1,
            RenderLocationKind::Space,
            vec![
                ship("player", true, 0.0, 0.0, 0.0, 100),
                ship("npc", false, 100.0, 0.0, 0.0, 10),
            ],
            None,
        );
        let mut scene = AudioScene::with_tick_nanos(1_000);
        scene.update(&alive, 0);

        let destroyed = snapshot(
            2,
            RenderLocationKind::Space,
            vec![
                ship("player", true, 0.0, 0.0, 0.0, 100),
                ship("npc", false, 100.0, 0.0, 0.0, 0),
            ],
            Some(combat(vec![shot("npc", 5, 0)], 0)),
        );
        scene.update(&destroyed, 1_000);
        scene.sample(1_000);
        let commands = scene.sample(9_000);
        assert!(commands.iter().any(|command| matches!(
            command,
            AudioCommand::Play {
                cue: AudioCue::Hit,
                ..
            }
        )));
        assert!(commands.iter().any(|command| matches!(
            command,
            AudioCommand::Play {
                cue: AudioCue::Explosion,
                ..
            }
        )));
    }

    #[test]
    fn a_damage_free_shot_does_not_play_hit() {
        let state = snapshot(
            1,
            RenderLocationKind::Space,
            vec![ship("player", true, 0.0, 0.0, 0.0, 100)],
            Some(combat(vec![shot("npc", 0, 0)], 0)),
        );
        let mut scene = AudioScene::with_tick_nanos(1_000);
        scene.update(&state, 0);
        let commands = scene.sample(8_000);
        assert!(commands.iter().any(|command| matches!(
            command,
            AudioCommand::Play {
                cue: AudioCue::Laser,
                ..
            }
        )));
        assert!(!commands.iter().any(|command| matches!(
            command,
            AudioCommand::Play {
                cue: AudioCue::Hit,
                ..
            }
        )));
    }

    #[test]
    fn duplicate_snapshot_does_not_replay_combat_sounds() {
        let state = snapshot(
            1,
            RenderLocationKind::Space,
            vec![ship("player", true, 0.0, 0.0, 0.0, 100)],
            Some(combat(vec![shot("npc", 5, 0)], 0)),
        );
        let mut scene = AudioScene::with_tick_nanos(1_000);
        scene.update(&state, 0);
        assert_eq!(1, scene.sample(0).len(), "laser fires once");
        scene.update(&state, 0);
        assert!(
            scene.sample(0).is_empty(),
            "the same sequence must not fire the laser again"
        );
        assert_eq!(1, scene.sample(9_000).len(), "impact fires once");
    }

    #[test]
    fn null_engine_accepts_every_command_without_output() {
        let mut engine = NullAudioEngine;
        for command in [
            AudioCommand::Play {
                cue: AudioCue::Laser,
                position: AudioPosition::ZERO,
            },
            AudioCommand::PlayLoop {
                key: "ship:sol:player".to_string(),
                cue: AudioCue::Engine,
                position: AudioPosition::ZERO,
            },
            AudioCommand::MoveLoop {
                key: "ship:sol:player".to_string(),
                position: AudioPosition::ZERO,
            },
            AudioCommand::StopLoop {
                key: "ship:sol:player".to_string(),
            },
            AudioCommand::PlayUi,
            AudioCommand::PlayMusic {
                track: MusicTrack::Space,
            },
            AudioCommand::StopMusic,
            AudioCommand::SetListener {
                position: AudioPosition::ZERO,
                forward: AudioPosition::new(0.0, 0.0, -1.0),
                up: AudioPosition::new(0.0, 1.0, 0.0),
            },
        ] {
            engine.apply(&command);
        }
    }
}
