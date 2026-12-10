//! Выход звука: rodio, локальные файлы и Null-fallback.
//!
//! ## Что здесь и чего нет
//!
//! `client-core::AudioScene` уже решил, что и когда звучит. Этот модуль
//! только загружает файлы, создаёт устройство и применяет [`AudioCommand`].
//! Игрового состояния у него нет: ни снапшота, ни кораблей.
//!
//! ## Почему свой расчёт громкости и панорамы
//!
//! `rodio` умеет spatial-источники, но их затухание `1/d²` не совпадает
//! с эталонными клиентами: DX12 использует `1/(1+d/35)` и квадратный корень
//! для панорамы. Здесь тот же расчёт, а `ChannelVolume` обновляется раз в
//! 20 мс для циклов двигателей. Так один и тот же снапшот звучит одинаково
//! в Rust- и DX12-клиентах.
//!
//! ## Почему Null
//!
//! Нет устройства, каталога или файла — это не паника. `NativeAudioEngine`
//! переходит в Null с диагностикой, а окно продолжает работать. Тесты не
//! открывают устройство: они проверяют загрузку файлов и fallback.

use std::collections::BTreeMap;
use std::fs;
use std::io::Cursor;
use std::num::NonZeroU16;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use oncraft_client_core::{
    AudioCommand, AudioCue, AudioEngine, AudioPosition, MusicTrack, NullAudioEngine,
};
use rodio::source::{ChannelVolume, UniformSourceIterator};
use rodio::{Decoder, DeviceSinkBuilder, MixerDeviceSink, Player, Source};

/// Общая громкость (как `AudioVolumes.master` в Kotlin).
const MASTER_VOLUME: f32 = 0.7;
/// Громкость боевых звуков (как `AudioVolumes.combat`).
const COMBAT_VOLUME: f32 = 0.8;
/// Громкость музыки (как `AudioVolumes.musicSpace`/`musicPlanet`).
const MUSIC_VOLUME: f32 = 0.6;
/// Громкость интерфейсных кликов (как `AudioVolumes.ui`).
const UI_VOLUME: f32 = 0.8;
/// Дальность затухания: `1/(1+d/35)`.
const ATTENUATION_DISTANCE: f32 = 35.0;
/// Как часто обновляются громкости цикла двигателя.
const LOOP_UPDATE: Duration = Duration::from_millis(20);

/// Каталог со звуками и разрешение на устройство.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AudioOptions {
    pub enabled: bool,
    /// Явный каталог с `combat/engine.wav` и остальными файлами.
    pub directory: Option<PathBuf>,
}

impl Default for AudioOptions {
    fn default() -> Self {
        Self {
            enabled: true,
            directory: None,
        }
    }
}

/// Диагностика аудио для журнала окна.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct AudioStatus {
    pub enabled: bool,
    pub ready: bool,
    pub detail: String,
    pub directory: Option<PathBuf>,
    pub last_error: Option<String>,
}

impl AudioStatus {
    fn null(detail: impl Into<String>) -> Self {
        Self {
            enabled: true,
            ready: false,
            detail: detail.into(),
            directory: None,
            last_error: None,
        }
    }
}

/// Публичная граница аудио для окна.
pub struct NativeAudioEngine {
    output: Output,
    status: AudioStatus,
}

enum Output {
    Device(Box<DeviceOutput>),
    Null(NullAudioEngine),
}

impl NativeAudioEngine {
    /// Открыть устройство и загрузить звуки. Любая ошибка — Null с причиной.
    pub fn new(options: &AudioOptions) -> Self {
        if !options.enabled {
            return Self {
                output: Output::Null(NullAudioEngine),
                status: AudioStatus {
                    enabled: false,
                    ready: false,
                    detail: "disabled by --no-audio".to_string(),
                    directory: None,
                    last_error: None,
                },
            };
        }

        let directory = options.directory.clone().or_else(default_audio_directory);
        let Some(directory) = directory else {
            return Self::null("audio directory not found; pass --audio-dir");
        };
        let assets = match load_assets(&directory) {
            Ok(assets) => assets,
            Err(error) => {
                return Self::null(format!("audio assets unavailable: {error}"));
            }
        };

        let stream = match DeviceSinkBuilder::open_default_sink() {
            Ok(stream) => stream,
            Err(error) => {
                return Self::null(format!("output device unavailable: {error}"));
            }
        };
        let config = stream.config();
        let detail = format!(
            "{} Hz, {} ch",
            config.sample_rate().get(),
            config.channel_count().get()
        );
        Self {
            status: AudioStatus {
                enabled: true,
                ready: true,
                detail,
                directory: Some(directory.clone()),
                last_error: None,
            },
            output: Output::Device(Box::new(DeviceOutput {
                _stream: stream,
                directory,
                assets,
                loops: BTreeMap::new(),
                music: None,
                music_cache: BTreeMap::new(),
                listener: Listener::default(),
                played: 0,
            })),
        }
    }

    fn null(detail: impl Into<String>) -> Self {
        Self {
            output: Output::Null(NullAudioEngine),
            status: AudioStatus::null(detail),
        }
    }

    pub fn status(&self) -> &AudioStatus {
        &self.status
    }

    /// Сколько одноразовых звуков отправлено (диагностика приёмки).
    pub fn one_shots_played(&self) -> u64 {
        match &self.output {
            Output::Device(device) => device.played,
            Output::Null(_) => 0,
        }
    }

    pub fn apply(&mut self, command: &AudioCommand) {
        match &mut self.output {
            Output::Device(device) => {
                if let Err(error) = device.apply(command) {
                    // Повторяющаяся ошибка декодера не должна заливать stderr
                    // каждый кадр; храним последнюю и печатаем только первую.
                    if self.status.last_error.as_deref() != Some(error.as_str()) {
                        eprintln!("audio: {error}");
                    }
                    self.status.last_error = Some(error);
                }
            }
            Output::Null(engine) => engine.apply(command),
        }
    }

    /// Остановить циклы при закрытии окна.
    pub fn shutdown(&mut self) {
        if let Output::Device(device) = &mut self.output {
            device.loops.clear();
        }
    }
}

impl Drop for NativeAudioEngine {
    fn drop(&mut self) {
        self.shutdown();
    }
}

impl AudioEngine for NativeAudioEngine {
    fn apply(&mut self, command: &AudioCommand) {
        NativeAudioEngine::apply(self, command);
    }
}

struct DeviceOutput {
    assets: BTreeMap<AudioCue, Arc<[u8]>>,
    loops: BTreeMap<String, LoopVoice>,
    music: Option<MusicVoice>,
    music_cache: BTreeMap<String, Arc<[u8]>>,
    directory: PathBuf,
    listener: Listener,
    played: u64,
    /// Держит cpal stream живым. Объявлен последним, чтобы при drop сначала
    /// останавливались Player-ы, а потом закрывался поток: обратный порядок
    /// заставил бы источники обращаться к уже уничтоженному устройству.
    _stream: MixerDeviceSink,
}

struct LoopVoice {
    _player: Player,
    gains: Arc<Mutex<(f32, f32)>>,
    position: AudioPosition,
}

struct MusicVoice {
    _player: Player,
    path: String,
}

#[derive(Debug, Clone, Copy, Default)]
struct Listener {
    position: AudioPosition,
    forward: AudioPosition,
}

impl Listener {
    fn gains(&self, position: AudioPosition) -> (f32, f32) {
        let dx = position.x - self.position.x;
        let dy = position.y - self.position.y;
        let dz = position.z - self.position.z;
        let distance = (dx * dx + dy * dy + dz * dz).sqrt();
        let attenuation = 1.0 / (1.0 + distance / ATTENUATION_DISTANCE);
        let right = (-self.forward.z, self.forward.x);
        let pan = if distance > 0.001 {
            ((dx * right.0 + dz * right.1) / distance).clamp(-1.0, 1.0)
        } else {
            0.0
        };
        let gain = MASTER_VOLUME * COMBAT_VOLUME * attenuation;
        (
            gain * (0.5 * (1.0 - pan)).max(0.0).sqrt(),
            gain * (0.5 * (1.0 + pan)).max(0.0).sqrt(),
        )
    }
}

impl DeviceOutput {
    fn apply(&mut self, command: &AudioCommand) -> Result<(), String> {
        match command {
            AudioCommand::Play { cue, position } => self.play_one_shot(*cue, *position),
            AudioCommand::PlayUi => self.play_ui(),
            AudioCommand::PlayMusic { track } => self.play_music(track),
            AudioCommand::StopMusic => {
                // Drop останавливает текущий трек.
                self.music = None;
                Ok(())
            }
            AudioCommand::PlayLoop { key, cue, position } => self.play_loop(key, *cue, *position),
            AudioCommand::MoveLoop { key, position } => {
                if let Some(voice) = self.loops.get_mut(key) {
                    voice.position = *position;
                    let gains = self.listener.gains(*position);
                    *voice.gains.lock().unwrap() = gains;
                }
                Ok(())
            }
            AudioCommand::StopLoop { key } => {
                // Drop останавливает Player и освобождает источник.
                self.loops.remove(key);
                Ok(())
            }
            AudioCommand::SetListener {
                position, forward, ..
            } => {
                self.listener = Listener {
                    position: *position,
                    forward: *forward,
                };
                for voice in self.loops.values() {
                    let gains = self.listener.gains(voice.position);
                    *voice.gains.lock().unwrap() = gains;
                }
                Ok(())
            }
        }
    }

    fn play_one_shot(&mut self, cue: AudioCue, position: AudioPosition) -> Result<(), String> {
        let data = self
            .assets
            .get(&cue)
            .cloned()
            .ok_or_else(|| format!("no asset for {cue:?}"))?;
        let decoder =
            Decoder::new(Cursor::new(data)).map_err(|error| format!("decode {cue:?}: {error}"))?;
        let (left, right) = self.listener.gains(position);
        let player = Player::connect_new(self._stream.mixer());
        player.append(sound_source(decoder, left, right)?);
        player.detach();
        self.played += 1;
        Ok(())
    }

    fn play_ui(&mut self) -> Result<(), String> {
        let data = self
            .assets
            .get(&AudioCue::UiClick)
            .cloned()
            .ok_or_else(|| "no asset for UiClick".to_string())?;
        let decoder =
            Decoder::new(Cursor::new(data)).map_err(|error| format!("decode UiClick: {error}"))?;
        let gain = MASTER_VOLUME * UI_VOLUME * 0.5_f32.sqrt();
        let player = Player::connect_new(self._stream.mixer());
        player.append(sound_source(decoder, gain, gain)?);
        player.detach();
        self.played += 1;
        Ok(())
    }

    /// Сменить музыку. Один и тот же трек не перезапускается, а отсутствующий
    /// файл откатывается на galaxy; старый трек при этом не обрывается зря.
    fn play_music(&mut self, track: &MusicTrack) -> Result<(), String> {
        let Some(path) = resolve_music_path(&self.directory, track) else {
            // Ни нужного трека, ни galaxy: молча остаёмся без музыки, как
            // эталон, который не падает на отсутствующем файле.
            return Ok(());
        };
        let key = path.to_string_lossy().to_string();
        if self.music.as_ref().is_some_and(|voice| voice.path == key) {
            return Ok(());
        }
        let data = self.music_bytes(&path, &key)?;
        let decoder = Decoder::new_looped(Cursor::new(data))
            .map_err(|error| format!("decode music {}: {error}", path.display()))?;
        let player = Player::connect_new(self._stream.mixer());
        player.append(decoder);
        player.set_volume(MASTER_VOLUME * MUSIC_VOLUME);
        self.music = Some(MusicVoice {
            _player: player,
            path: key,
        });
        Ok(())
    }

    fn music_bytes(&mut self, path: &Path, key: &str) -> Result<Arc<[u8]>, String> {
        if let Some(data) = self.music_cache.get(key) {
            return Ok(Arc::clone(data));
        }
        let data: Arc<[u8]> = fs::read(path)
            .map_err(|error| format!("music {}: {error}", path.display()))?
            .into();
        Decoder::new(Cursor::new(Arc::clone(&data)))
            .map_err(|error| format!("music {}: {error}", path.display()))?;
        self.music_cache.insert(key.to_string(), Arc::clone(&data));
        Ok(data)
    }

    fn play_loop(
        &mut self,
        key: &str,
        cue: AudioCue,
        position: AudioPosition,
    ) -> Result<(), String> {
        if let Some(voice) = self.loops.get_mut(key) {
            voice.position = position;
            let gains = self.listener.gains(position);
            *voice.gains.lock().unwrap() = gains;
            return Ok(());
        }
        let data = self
            .assets
            .get(&cue)
            .cloned()
            .ok_or_else(|| format!("no asset for {cue:?}"))?;
        let decoder = Decoder::new_looped(Cursor::new(data))
            .map_err(|error| format!("decode loop {cue:?}: {error}"))?;
        let sample_rate = decoder.sample_rate();
        let channels = NonZeroU16::new(2).expect("two channels");
        let source = UniformSourceIterator::new(decoder, channels, sample_rate);
        let gains = self.listener.gains(position);
        let shared = Arc::new(Mutex::new(gains));
        let update = Arc::clone(&shared);
        let source = ChannelVolume::new(source, vec![gains.0, gains.1]).periodic_access(
            LOOP_UPDATE,
            move |source| {
                let gains = *update.lock().unwrap();
                source.set_volume(0, gains.0);
                source.set_volume(1, gains.1);
            },
        );

        let player = Player::connect_new(self._stream.mixer());
        player.append(source);
        self.loops.insert(
            key.to_string(),
            LoopVoice {
                _player: player,
                gains: shared,
                position,
            },
        );
        Ok(())
    }
}

fn sound_source<R>(
    decoder: Decoder<R>,
    left: f32,
    right: f32,
) -> Result<ChannelVolume<UniformSourceIterator<Decoder<R>>>, String>
where
    R: std::io::Read + std::io::Seek + Send + Sync + 'static,
{
    let sample_rate = decoder.sample_rate();
    let channels = NonZeroU16::new(2).expect("two channels");
    let source = UniformSourceIterator::new(decoder, channels, sample_rate);
    Ok(ChannelVolume::new(source, vec![left, right]))
}

/// Путь звука относительно каталога звуков.
pub fn cue_path(cue: AudioCue) -> &'static str {
    match cue {
        AudioCue::Engine => "combat/engine.wav",
        AudioCue::Laser => "combat/laser.wav",
        AudioCue::Hit => "combat/hit.wav",
        AudioCue::Explosion => "combat/explosion.wav",
        AudioCue::ModuleBreak => "combat/module_break.wav",
        AudioCue::UiClick => "ui/click.wav",
    }
}

/// Путь трека относительно каталога звуков.
///
/// `planet_id` приходит от моста, поэтому в путь попадает только после
/// проверки: `..`, слэши и прочие разделители не должны вывести за каталог.
pub fn track_path(track: &MusicTrack) -> Option<String> {
    match track {
        MusicTrack::Space => Some("music/galaxy.mp3".to_string()),
        MusicTrack::Combat => Some("music/combat.mp3".to_string()),
        MusicTrack::PlanetAmbient { planet_id } => {
            safe_component(planet_id).map(|planet_id| format!("planets/{planet_id}_ambient.mp3"))
        }
    }
}

fn safe_component(value: &str) -> Option<&str> {
    if value.is_empty()
        || !value.chars().all(|character| {
            character.is_ascii_alphanumeric() || character == '_' || character == '-'
        })
    {
        return None;
    }
    Some(value)
}

/// Найти файл трека. Если нужного нет, используется galaxy; если нет и его,
/// музыки не будет — это не ошибка, окно продолжает работать.
pub fn resolve_music_path(directory: &Path, track: &MusicTrack) -> Option<PathBuf> {
    let desired = track_path(track)
        .map(|relative| directory.join(relative))
        .filter(|path| path.is_file());
    if desired.is_some() {
        return desired;
    }
    let galaxy = directory.join("music/galaxy.mp3");
    galaxy.is_file().then_some(galaxy)
}

/// Загрузить и проверить все звуки. Без устройства и без глобального состояния.
pub fn load_assets(directory: &Path) -> Result<BTreeMap<AudioCue, Arc<[u8]>>, String> {
    let mut assets = BTreeMap::new();
    for cue in [
        AudioCue::Engine,
        AudioCue::Laser,
        AudioCue::Hit,
        AudioCue::Explosion,
        AudioCue::ModuleBreak,
        AudioCue::UiClick,
    ] {
        let path = directory.join(cue_path(cue));
        let data: Arc<[u8]> = fs::read(&path)
            .map_err(|error| format!("{}: {error}", path.display()))?
            .into();
        // Decoder::new проверяет контейнер и выбирает формат из расширения
        // и сигнатуры; этого достаточно, чтобы не открыть устройство ради
        // заведомо битого файла.
        let decoder = Decoder::new(Cursor::new(Arc::clone(&data)))
            .map_err(|error| format!("{}: {error}", path.display()))?;
        drop(decoder);
        assets.insert(cue, data);
    }
    Ok(assets)
}

/// Каталог звуков по умолчанию: env, затем два рабочих каталога.
///
/// Путь не абсолютный и не зашит в константу: при запуске из `render-client-rs`
/// работает `../content/assets/audio`, из корня репозитория — `content/...`.
pub fn default_audio_directory() -> Option<PathBuf> {
    if let Ok(directory) = std::env::var("ONCRAFT_AUDIO_DIR") {
        let path = PathBuf::from(directory);
        if path.is_dir() {
            return Some(path);
        }
    }
    [
        PathBuf::from("content/assets/audio"),
        PathBuf::from("../content/assets/audio"),
    ]
    .into_iter()
    .find(|path| path.is_dir())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn repository_audio_directory() -> PathBuf {
        PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../../content/assets/audio")
    }

    #[test]
    fn every_reference_audio_asset_is_present_and_decodes() {
        let directory = repository_audio_directory();
        if !directory.is_dir() {
            // Public engine export does not ship the private game audio pack.
            // The decoder itself is covered by the crate-level unit tests.
            eprintln!("skipping: {} is absent", directory.display());
            return;
        }
        let assets = load_assets(&directory).expect("reference audio assets");
        assert_eq!(6, assets.len());
        assert!(assets[&AudioCue::Engine].len() > 44, "wav header + samples");
        assert!(assets[&AudioCue::Laser].len() > 44);
        assert!(assets[&AudioCue::Hit].len() > 44);
        assert!(assets[&AudioCue::Explosion].len() > 44);
        assert!(assets[&AudioCue::ModuleBreak].len() > 44);
        assert!(assets[&AudioCue::UiClick].len() > 44);
    }

    #[test]
    fn missing_directory_is_a_diagnostic_not_a_panic() {
        let engine = NativeAudioEngine::new(&AudioOptions {
            enabled: true,
            directory: Some(PathBuf::from("definitely-missing-audio-dir")),
        });
        assert!(!engine.status().ready);
        assert!(engine.status().enabled);
        assert!(engine.status().detail.contains("audio assets unavailable"));
        assert_eq!(0, engine.one_shots_played());
    }

    #[test]
    fn disabled_audio_is_an_explicit_null_engine() {
        let mut engine = NativeAudioEngine::new(&AudioOptions {
            enabled: false,
            directory: None,
        });
        assert!(!engine.status().enabled);
        assert!(!engine.status().ready);
        assert_eq!("disabled by --no-audio", engine.status().detail);
        engine.apply(&AudioCommand::Play {
            cue: AudioCue::Laser,
            position: AudioPosition::ZERO,
        });
        engine.shutdown();
    }

    #[test]
    fn cue_paths_match_the_reference_asset_layout() {
        assert_eq!("combat/engine.wav", cue_path(AudioCue::Engine));
        assert_eq!("combat/laser.wav", cue_path(AudioCue::Laser));
        assert_eq!("combat/hit.wav", cue_path(AudioCue::Hit));
        assert_eq!("combat/explosion.wav", cue_path(AudioCue::Explosion));
        assert_eq!("combat/module_break.wav", cue_path(AudioCue::ModuleBreak));
        assert_eq!("ui/click.wav", cue_path(AudioCue::UiClick));
    }

    #[test]
    fn music_paths_are_safe_and_fall_back_to_galaxy() {
        let earth = MusicTrack::PlanetAmbient {
            planet_id: "earth".to_string(),
        };
        assert_eq!(
            Some("planets/earth_ambient.mp3".to_string()),
            track_path(&earth)
        );
        for unsafe_id in ["../escape", "a/b", "", "earth.mp3"] {
            assert_eq!(
                None,
                track_path(&MusicTrack::PlanetAmbient {
                    planet_id: unsafe_id.to_string()
                })
            );
        }

        // Filesystem fallback uses an isolated fixture so the public engine
        // export does not depend on the private content pack.
        let directory =
            std::env::temp_dir().join(format!("oncraft-audio-test-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&directory);
        std::fs::create_dir_all(directory.join("planets")).expect("planet fixture");
        std::fs::create_dir_all(directory.join("music")).expect("music fixture");
        std::fs::write(directory.join("planets/earth_ambient.mp3"), []).expect("planet track");
        std::fs::write(directory.join("music/galaxy.mp3"), []).expect("galaxy track");

        assert_eq!(
            Some(directory.join("planets/earth_ambient.mp3")),
            resolve_music_path(&directory, &earth)
        );
        let unknown = MusicTrack::PlanetAmbient {
            planet_id: "unknown".to_string(),
        };
        assert_eq!(
            Some(directory.join("music/galaxy.mp3")),
            resolve_music_path(&directory, &unknown)
        );

        std::fs::remove_file(directory.join("planets/earth_ambient.mp3")).expect("drop planet");
        assert_eq!(
            Some(directory.join("music/galaxy.mp3")),
            resolve_music_path(&directory, &earth)
        );
        std::fs::remove_dir_all(&directory).expect("cleanup fixture");
    }

    #[test]
    fn attenuation_and_pan_follow_the_reference_formula() {
        let listener = Listener {
            position: AudioPosition::new(0.0, 0.0, 0.0),
            forward: AudioPosition::new(0.0, 0.0, -1.0),
        };
        let center = listener.gains(AudioPosition::ZERO);
        let expected = MASTER_VOLUME * COMBAT_VOLUME * 0.5_f32.sqrt();
        assert!((center.0 - expected).abs() < 0.001, "distance 0");
        assert!((center.1 - expected).abs() < 0.001);

        // Справа по оси +X: правый канал громче.
        let right = listener.gains(AudioPosition::new(10.0, 0.0, 0.0));
        assert!(right.1 > right.0);

        let far = listener.gains(AudioPosition::new(0.0, 0.0, 350.0));
        assert!(far.0 < 0.1, "1/(1+d/35) at d=350");
    }
}
