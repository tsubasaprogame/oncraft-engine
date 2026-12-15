//! Проигрывание клипов модели: выбор, цикл и кроссфейд между двумя клипами.
//!
//! Модуль не знает про GPU и про glTF: на вход идут имена и длительности
//! клипов, на выход — какие два клипа сэмплировать на этом кадре, с каким
//! временем и с какими весами. Сэмплирование позы остаётся за рендерером,
//! поэтому кроссфейд проверяется тестами без железа.
//!
//! Правила детерминизма: время двигает только переданный `dt`, часы и
//! `Instant` не используются; `dt <= 0` и нечисловые значения игнорируются;
//! нулевая длительность не приводит к делению на ноль.
//!
//! Bind pose — это состояние без текущего клипа ([`AnimationPlayer::bind_pose`]);
//! в нём [`AnimationSample::clip`] равен `None`.

use std::fmt;

/// Клип модели: имя, длительность и зацикленность.
#[derive(Debug, Clone, PartialEq)]
pub struct ClipInfo {
    pub name: String,
    /// Секунды; `<= 0` трактуется как мгновенный клип.
    pub duration: f32,
    /// Зацикленный клип переходит в начало, незацикленный замирает в конце.
    pub looping: bool,
}

impl ClipInfo {
    pub fn new(name: impl Into<String>, duration: f32) -> Self {
        Self {
            name: name.into(),
            duration: duration.max(0.0),
            looping: true,
        }
    }

    /// Клип, который проигрывается один раз и замирает на последнем кадре.
    pub fn once(name: impl Into<String>, duration: f32) -> Self {
        Self {
            looping: false,
            ..Self::new(name, duration)
        }
    }
}

/// Ошибка выбора клипа.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum AnimationError {
    /// В модели нет клипа с таким именем.
    UnknownClip(String),
    /// У модели вообще нет клипов.
    NoClips,
    /// Номер клипа за пределами списка.
    IndexOutOfRange(usize),
}

impl fmt::Display for AnimationError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::UnknownClip(name) => write!(f, "unknown clip \"{name}\""),
            Self::NoClips => write!(f, "model has no animation clips"),
            Self::IndexOutOfRange(index) => write!(f, "clip index {index} is out of range"),
        }
    }
}

impl std::error::Error for AnimationError {}

/// Что сэмплировать на текущем кадре.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct AnimationSample {
    /// Текущий клип; `None` — bind pose.
    pub clip: Option<usize>,
    /// Время основного клипа в секундах.
    pub time: f32,
    /// Входящий клип кроссфейда.
    pub next_clip: Option<usize>,
    /// Время входящего клипа.
    pub next_time: f32,
    /// Вес основного клипа, `0..=1`.
    pub weight: f32,
    /// Вес входящего клипа, `0..=1`; в сумме с `weight` даёт `1`.
    pub next_weight: f32,
}

impl AnimationSample {
    /// Bind pose без кроссфейда.
    pub const BIND_POSE: Self = Self {
        clip: None,
        time: 0.0,
        next_clip: None,
        next_time: 0.0,
        weight: 1.0,
        next_weight: 0.0,
    };
}

/// Плеер клипов одной сущности.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct AnimationPlayer {
    clips: Vec<ClipInfo>,
    current: Option<usize>,
    next: Option<usize>,
    current_time: f32,
    next_time: f32,
    fade_duration: f32,
    fade_elapsed: f32,
}

impl AnimationPlayer {
    /// Плеер, который сразу стоит на первом клипе.
    pub fn new(clips: Vec<ClipInfo>) -> Self {
        let current = if clips.is_empty() { None } else { Some(0) };
        Self {
            clips,
            current,
            ..Self::default()
        }
    }

    /// Плеер в bind pose: клипы известны, но ничего не играет.
    pub fn bind_pose(clips: Vec<ClipInfo>) -> Self {
        Self {
            clips,
            ..Self::default()
        }
    }

    pub fn clips(&self) -> &[ClipInfo] {
        &self.clips
    }

    pub fn is_empty(&self) -> bool {
        self.clips.is_empty()
    }

    /// Текущий клип; `None` — bind pose или пустой список.
    pub fn current_index(&self) -> Option<usize> {
        self.current.filter(|index| *index < self.clips.len())
    }

    pub fn current(&self) -> Option<&ClipInfo> {
        self.clips.get(self.current?)
    }

    /// Входящий клип кроссфейда.
    pub fn next_index(&self) -> Option<usize> {
        self.next
    }

    pub fn next(&self) -> Option<&ClipInfo> {
        self.clips.get(self.next?)
    }

    pub fn time(&self) -> f32 {
        self.current_time
    }

    pub fn is_fading(&self) -> bool {
        self.next.is_some()
    }

    /// Сколько секунд осталось до конца кроссфейда.
    pub fn fade_remaining(&self) -> f32 {
        if self.next.is_none() {
            0.0
        } else {
            (self.fade_duration - self.fade_elapsed).max(0.0)
        }
    }

    /// Что сэмплировать сейчас: времена и веса двух клипов.
    pub fn sample(&self) -> AnimationSample {
        let Some(current) = self.current_index() else {
            return AnimationSample::BIND_POSE;
        };
        let Some(next) = self.next_index() else {
            return AnimationSample {
                clip: Some(current),
                time: self.current_time,
                next_clip: None,
                next_time: self.current_time,
                weight: 1.0,
                next_weight: 0.0,
            };
        };
        let blend = if self.fade_duration <= 0.0 {
            1.0
        } else {
            (self.fade_elapsed / self.fade_duration).clamp(0.0, 1.0)
        };
        AnimationSample {
            clip: Some(current),
            time: self.current_time,
            next_clip: Some(next),
            next_time: self.next_time,
            weight: 1.0 - blend,
            next_weight: blend,
        }
    }

    /// Мгновенно переключиться на клип с начала.
    pub fn play_index(&mut self, index: usize) -> Result<(), AnimationError> {
        self.check_index(index)?;
        self.current = Some(index);
        self.current_time = 0.0;
        self.next = None;
        self.next_time = 0.0;
        self.fade_elapsed = 0.0;
        self.fade_duration = 0.0;
        Ok(())
    }

    /// Мгновенно переключиться на клип по имени.
    pub fn play(&mut self, name: &str) -> Result<(), AnimationError> {
        let index = self.index_of(name)?;
        self.play_index(index)
    }

    /// Перейти на клип с кроссфейдом за `seconds`; `<= 0` — мгновенно.
    ///
    /// Запрос того же клипа, что уже играет (и не в кроссфейде), ничего не
    /// меняет: фаза клипа не сбрасывается. Если кроссфейд уже идёт, целью
    /// становится новый клип, а веса пересчитываются от текущего прогресса.
    pub fn crossfade_index(&mut self, index: usize, seconds: f32) -> Result<(), AnimationError> {
        self.check_index(index)?;
        // From bind pose there is no outgoing clip to blend from. Starting the
        // target directly also keeps `sample`/`advance` from returning early on
        // the missing current clip and leaving the fade stuck forever.
        if self.current_index().is_none() {
            return self.play_index(index);
        }
        if self.next == Some(index) {
            return Ok(());
        }
        if self.current == Some(index) && self.next.is_none() {
            return Ok(());
        }
        if !seconds.is_finite() || seconds <= 0.0 {
            return self.play_index(index);
        }
        // Веса не должны прыгнуть: стартуем новый фейд с уже набранного
        // прогресса, чтобы входящий клип продолжил набирать вес.
        let carried = if self.next.is_some() {
            (self.fade_elapsed / self.fade_duration).clamp(0.0, 1.0)
        } else {
            0.0
        };
        self.next = Some(index);
        self.next_time = 0.0;
        self.fade_duration = seconds;
        self.fade_elapsed = carried * seconds;
        Ok(())
    }

    /// Перейти на клип по имени с кроссфейдом.
    pub fn crossfade(&mut self, name: &str, seconds: f32) -> Result<(), AnimationError> {
        let index = self.index_of(name)?;
        self.crossfade_index(index, seconds)
    }

    /// Следующий клип по кругу — для горячей клавиши и отладки.
    pub fn cycle(&mut self, seconds: f32) -> Result<(), AnimationError> {
        if self.clips.is_empty() {
            return Err(AnimationError::NoClips);
        }
        let target = match self.current_index() {
            Some(index) => (index + 1) % self.clips.len(),
            None => 0,
        };
        self.crossfade_index(target, seconds)
    }

    /// Предыдущий клип по кругу.
    pub fn cycle_back(&mut self, seconds: f32) -> Result<(), AnimationError> {
        if self.clips.is_empty() {
            return Err(AnimationError::NoClips);
        }
        let target = match self.current_index() {
            Some(0) | None => self.clips.len() - 1,
            Some(index) => index - 1,
        };
        self.crossfade_index(target, seconds)
    }

    /// Поставить время текущего клипа на ноль.
    pub fn restart(&mut self) {
        self.current_time = 0.0;
        self.next_time = 0.0;
    }

    /// Сбросить проигрывание в bind pose и прервать кроссфейд.
    pub fn to_bind_pose(&mut self) {
        self.current = None;
        self.next = None;
        self.current_time = 0.0;
        self.next_time = 0.0;
        self.fade_elapsed = 0.0;
        self.fade_duration = 0.0;
    }

    /// Включить или выключить зацикливание у всех клипов.
    pub fn set_looping(&mut self, looping: bool) {
        for clip in &mut self.clips {
            clip.looping = looping;
        }
    }

    /// Продвинуть время на `dt` секунд и завершить созревший кроссфейд.
    pub fn advance(&mut self, dt: f32) {
        if self.clips.is_empty() || !dt.is_finite() || dt <= 0.0 {
            return;
        }
        let Some(current) = self.current_index() else {
            return;
        };
        self.current_time = self.advance_clip(current, self.current_time, dt);
        if let Some(next) = self.next {
            self.next_time = self.advance_clip(next, self.next_time, dt);
            self.fade_elapsed += dt;
            if self.fade_elapsed >= self.fade_duration {
                self.current = Some(next);
                self.current_time = self.next_time;
                self.next = None;
                self.next_time = 0.0;
                self.fade_elapsed = 0.0;
                self.fade_duration = 0.0;
            }
        }
    }

    fn advance_clip(&self, index: usize, time: f32, dt: f32) -> f32 {
        let Some(clip) = self.clips.get(index) else {
            return 0.0;
        };
        let duration = clip.duration;
        if duration <= 0.0 {
            return 0.0;
        }
        let time = time + dt;
        if !clip.looping {
            return time.min(duration);
        }
        let wrapped = time % duration;
        if wrapped.is_finite() {
            wrapped
        } else {
            0.0
        }
    }

    fn check_index(&self, index: usize) -> Result<(), AnimationError> {
        if self.clips.is_empty() {
            return Err(AnimationError::NoClips);
        }
        if index >= self.clips.len() {
            return Err(AnimationError::IndexOutOfRange(index));
        }
        Ok(())
    }

    fn index_of(&self, name: &str) -> Result<usize, AnimationError> {
        if self.clips.is_empty() {
            return Err(AnimationError::NoClips);
        }
        self.clips
            .iter()
            .position(|clip| clip.name == name)
            .ok_or_else(|| AnimationError::UnknownClip(name.to_string()))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn player() -> AnimationPlayer {
        AnimationPlayer::new(vec![
            ClipInfo::new("idle", 2.0),
            ClipInfo::new("engine", 1.0),
            ClipInfo::once("land", 0.5),
        ])
    }

    #[test]
    fn new_starts_on_first_clip() {
        let player = player();
        assert_eq!(
            player.current().map(|clip| clip.name.as_str()),
            Some("idle")
        );
        assert_eq!(player.time(), 0.0);
        assert!(!player.is_fading());
        assert_eq!(player.sample().weight, 1.0);
    }

    #[test]
    fn bind_pose_has_no_current_clip() {
        let mut player = AnimationPlayer::bind_pose(player().clips().to_vec());
        assert_eq!(player.current_index(), None);
        assert_eq!(player.sample(), AnimationSample::BIND_POSE);
        player.advance(1.0);
        assert_eq!(player.time(), 0.0);
        player.play("idle").expect("idle clip");
        assert_eq!(player.current_index(), Some(0));
    }

    #[test]
    fn play_switches_and_restarts() {
        let mut player = player();
        player.advance(0.8);
        player.play("engine").expect("engine clip");
        assert_eq!(
            player.current().map(|clip| clip.name.as_str()),
            Some("engine")
        );
        assert_eq!(player.time(), 0.0);
        assert!(!player.is_fading());
    }

    #[test]
    fn play_unknown_clip_is_rejected_without_state_change() {
        let mut player = player();
        player.advance(0.4);
        let error = player.play("missing").expect_err("unknown clip");
        assert_eq!(error, AnimationError::UnknownClip("missing".to_string()));
        assert_eq!(
            player.current().map(|clip| clip.name.as_str()),
            Some("idle")
        );
        assert_eq!(player.time(), 0.4);
    }

    #[test]
    fn out_of_range_index_is_rejected() {
        let mut player = player();
        assert_eq!(
            player.play_index(3),
            Err(AnimationError::IndexOutOfRange(3))
        );
        assert_eq!(player.current_index(), Some(0));
    }

    #[test]
    fn empty_player_reports_no_clips() {
        let mut player = AnimationPlayer::default();
        assert!(player.is_empty());
        assert_eq!(player.play("idle"), Err(AnimationError::NoClips));
        assert_eq!(player.cycle(0.2), Err(AnimationError::NoClips));
        player.advance(1.0);
        assert_eq!(player.time(), 0.0);
    }

    #[test]
    fn looping_clip_wraps() {
        let mut player = player();
        player.advance(2.5);
        assert!(
            (player.time() - 0.5).abs() < 1e-6,
            "time = {}",
            player.time()
        );
    }

    #[test]
    fn once_clip_clamps_at_end() {
        let mut player = player();
        player.play("land").expect("land clip");
        player.advance(5.0);
        assert_eq!(player.time(), 0.5);
    }

    #[test]
    fn non_positive_and_nan_dt_is_ignored() {
        let mut player = player();
        player.advance(0.3);
        player.advance(-1.0);
        player.advance(f32::NAN);
        assert_eq!(player.time(), 0.3);
    }

    #[test]
    fn crossfade_blends_and_promotes() {
        let mut player = player();
        player.crossfade("engine", 0.4).expect("engine clip");
        assert!(player.is_fading());
        let start = player.sample();
        assert!((start.weight - 1.0).abs() < 1e-6);
        assert!(start.next_weight.abs() < 1e-6);
        assert_eq!(start.next_clip, Some(1));

        player.advance(0.2);
        let middle = player.sample();
        assert!((middle.weight - 0.5).abs() < 1e-6, "{middle:?}");
        assert!((middle.next_weight - 0.5).abs() < 1e-6, "{middle:?}");

        player.advance(0.2);
        assert!(!player.is_fading());
        assert_eq!(
            player.current().map(|clip| clip.name.as_str()),
            Some("engine")
        );
        let end = player.sample();
        assert!((end.weight - 1.0).abs() < 1e-6);
        assert!((end.time - 0.4).abs() < 1e-6, "time = {}", end.time);
    }

    #[test]
    fn crossfade_with_zero_seconds_is_instant() {
        let mut player = player();
        player.crossfade("engine", 0.0).expect("engine clip");
        assert!(!player.is_fading());
        assert_eq!(
            player.current().map(|clip| clip.name.as_str()),
            Some("engine")
        );
    }

    #[test]
    fn crossfade_with_non_finite_seconds_is_instant() {
        for seconds in [f32::INFINITY, f32::NEG_INFINITY, f32::NAN] {
            let mut player = player();
            player.crossfade("engine", seconds).expect("engine clip");
            assert!(!player.is_fading(), "seconds = {seconds}");
            let sample = player.sample();
            assert_eq!(sample.clip, Some(1));
            assert_eq!(sample.weight, 1.0);
            assert_eq!(sample.next_weight, 0.0);
            player.advance(0.1);
            assert!(player.time().is_finite());
            assert!(player.time() > 0.0);
        }
    }

    #[test]
    fn crossfade_from_bind_pose_starts_the_target_clip() {
        let mut player = AnimationPlayer::bind_pose(player().clips().to_vec());
        player.cycle(0.18).expect("cycle starts first clip");
        assert_eq!(player.current_index(), Some(0));
        assert!(!player.is_fading());
        assert_eq!(player.sample().clip, Some(0));

        player.advance(0.1);
        assert!((player.time() - 0.1).abs() < 1e-6);
        player.cycle(0.18).expect("next clip crossfades");
        assert_eq!(player.current_index(), Some(0));
        assert_eq!(player.next_index(), Some(1));
        player.advance(0.2);
        assert_eq!(player.current_index(), Some(1));
        assert!(!player.is_fading());
    }

    #[test]
    fn crossfade_from_bind_pose_to_explicit_index_is_immediate() {
        let mut player = AnimationPlayer::bind_pose(player().clips().to_vec());
        player.crossfade_index(2, 0.5).expect("land clip");
        assert_eq!(player.current_index(), Some(2));
        assert!(!player.is_fading());
    }

    #[test]
    fn crossfade_to_same_clip_keeps_phase() {
        let mut player = player();
        player.advance(0.7);
        player.crossfade("idle", 0.3).expect("idle clip");
        assert!(!player.is_fading());
        assert_eq!(player.time(), 0.7);
    }

    #[test]
    fn cycle_walks_clips_and_wraps() {
        let mut player = player();
        player.cycle(0.0).expect("engine");
        assert_eq!(player.current_index(), Some(1));
        player.cycle(0.0).expect("land");
        assert_eq!(player.current_index(), Some(2));
        player.cycle(0.0).expect("idle");
        assert_eq!(player.current_index(), Some(0));
    }

    #[test]
    fn cycle_back_walks_clips_and_wraps() {
        let mut player = player();
        player.cycle_back(0.0).expect("land");
        assert_eq!(player.current_index(), Some(2));
        player.cycle_back(0.0).expect("engine");
        assert_eq!(player.current_index(), Some(1));
    }

    #[test]
    fn retarget_mid_fade_keeps_blend_continuous() {
        let mut player = player();
        player.crossfade("engine", 1.0).expect("engine clip");
        player.advance(0.5);
        let before = player.sample();
        player.crossfade("land", 1.0).expect("land clip");
        let after = player.sample();
        assert!(
            (before.weight - after.weight).abs() < 1e-6,
            "{before:?} {after:?}"
        );
        assert!(player.fade_remaining() <= 0.5 + 1e-6);
    }

    #[test]
    fn set_looping_changes_all_clips() {
        let mut player = player();
        player.set_looping(false);
        assert!(player.clips().iter().all(|clip| !clip.looping));
        player.advance(3.0);
        assert_eq!(player.time(), 2.0);
    }

    #[test]
    fn restart_resets_time_only() {
        let mut player = player();
        player.advance(1.2);
        player.restart();
        assert_eq!(player.time(), 0.0);
        assert_eq!(player.current_index(), Some(0));
    }

    #[test]
    fn zero_duration_clip_does_not_divide_by_zero() {
        let mut player = AnimationPlayer::new(vec![ClipInfo::new("static", 0.0)]);
        player.advance(1.0);
        assert_eq!(player.time(), 0.0);
        let sample = player.sample();
        assert!(sample.time.is_finite() && sample.weight.is_finite());
    }
}
