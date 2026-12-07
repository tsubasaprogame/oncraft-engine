//! Визуальные анимации HUD: плавное движение шкал и пульс предупреждения.
//!
//! Состояние живёт только в клиенте и только влияет на то, как значение нарисовано.
//! Игровые правила и команды этим модулем не читаются.

use std::f32::consts::TAU;

use crate::presentation::{HudMotion, PresentationModel};

/// Скорость сходимости шкалы, 1/с: значение доходит до цели примерно за 0.3 с.
const CONVERGENCE_PER_SECOND: f32 = 10.0;
/// Частота пульса предупреждения, Гц.
const PULSE_HZ: f32 = 1.5;

/// Значение шкалы, которое плавно приближается к цели.
#[derive(Debug, Clone, Copy, Default, PartialEq)]
pub struct SmoothValue {
    value: Option<f32>,
}

impl SmoothValue {
    /// Первое значение ставится сразу, без анимации из нуля.
    pub fn advance(&mut self, target: f32, dt_seconds: f32) -> f32 {
        let next = match self.value {
            Some(current) if dt_seconds > 0.0 => {
                let step = 1.0 - (-CONVERGENCE_PER_SECOND * dt_seconds).exp();
                current + (target - current) * step
            }
            Some(current) => current,
            None => target,
        };
        self.value = Some(next);
        next
    }

    pub fn reset(&mut self) {
        self.value = None;
    }
}

/// Сглаживание трёх шкал HUD: корпус, щит и топливо.
#[derive(Debug, Clone, Copy, Default)]
pub struct HudMotionState {
    hull: SmoothValue,
    shield: SmoothValue,
    fuel: SmoothValue,
}

impl HudMotionState {
    /// Вызывать раз в кадр. `dt_seconds` — время с прошлого кадра, `elapsed_seconds` — общее.
    pub fn advance(
        &mut self,
        model: &PresentationModel,
        dt_seconds: f32,
        elapsed_seconds: f32,
    ) -> HudMotion {
        let hull = match model.ship.as_ref().filter(|ship| ship.max_hull_hp > 0) {
            Some(ship) => Some(self.hull.advance(
                clamp_unit(ship.hull_hp as f32 / ship.max_hull_hp as f32),
                dt_seconds,
            )),
            None => {
                self.hull.reset();
                None
            }
        };
        let shield = match model.ship.as_ref() {
            Some(ship) => Some(self.shield.advance(
                clamp_unit(ship.shield_reduction_percent as f32 / 100.0),
                dt_seconds,
            )),
            None => {
                self.shield.reset();
                None
            }
        };
        let fuel = match model.fuel.as_ref() {
            Some(fuel) => Some(
                self.fuel
                    .advance(clamp_unit(fuel.percent() as f32 / 100.0), dt_seconds),
            ),
            None => {
                self.fuel.reset();
                None
            }
        };
        HudMotion {
            hull,
            shield,
            fuel,
            pulse: pulse(elapsed_seconds),
        }
    }
}

/// Пульс 0..=1 для предупреждения: мягко качается на частоте [`PULSE_HZ`].
pub fn pulse(elapsed_seconds: f32) -> f32 {
    0.5 + 0.5 * (elapsed_seconds * TAU * PULSE_HZ).sin()
}

fn clamp_unit(value: f32) -> f32 {
    if value.is_finite() {
        value.clamp(0.0, 1.0)
    } else {
        0.0
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::presentation::{FuelView, ShipStatusView};

    fn model(hull: i32, shield: i32, fuel: Option<FuelView>) -> PresentationModel {
        PresentationModel {
            ship: Some(ShipStatusView {
                hull_hp: hull,
                max_hull_hp: 100,
                shield_reduction_percent: shield,
            }),
            fuel,
            ..PresentationModel::default()
        }
    }

    #[test]
    fn first_value_snaps_to_the_target() {
        let mut value = SmoothValue::default();
        assert_eq!(0.8, value.advance(0.8, 1.0 / 60.0));
    }

    #[test]
    fn value_approaches_the_target_without_overshoot() {
        let mut value = SmoothValue::default();
        value.advance(1.0, 0.0);
        let mut previous = 1.0;
        for _ in 0..120 {
            let next = value.advance(0.25, 1.0 / 60.0);
            assert!(next <= previous, "must move toward the target");
            assert!(next >= 0.25, "must not overshoot");
            previous = next;
        }
        assert!((previous - 0.25).abs() < 1e-3, "converged to {previous}");
    }

    #[test]
    fn zero_time_step_keeps_the_value() {
        let mut value = SmoothValue::default();
        value.advance(0.5, 0.0);
        assert_eq!(0.5, value.advance(1.0, 0.0));
    }

    #[test]
    fn hull_drop_is_animated_not_jumped() {
        let mut motion = HudMotionState::default();
        assert_eq!(
            Some(1.0),
            motion.advance(&model(100, 0, None), 0.0, 0.0).hull
        );
        let after_drop = motion
            .advance(&model(40, 0, None), 1.0 / 60.0, 0.0)
            .hull
            .unwrap();
        assert!(
            after_drop > 0.4 && after_drop < 1.0,
            "animated: {after_drop}"
        );
    }

    #[test]
    fn missing_ship_resets_motion_and_hides_bars() {
        let mut motion = HudMotionState::default();
        motion.advance(&model(40, 0, None), 0.0, 0.0);
        let empty = motion.advance(&PresentationModel::default(), 1.0 / 60.0, 0.0);
        assert_eq!(None, empty.hull);
        assert_eq!(None, empty.shield);
        assert_eq!(None, empty.fuel);
        assert_eq!(
            Some(0.4),
            motion.advance(&model(40, 0, None), 0.0, 0.0).hull
        );
    }

    #[test]
    fn fuel_is_animated_from_its_percent() {
        let fuel = FuelView {
            amount: 10,
            capacity: 20,
            refuel_cost: 0,
            can_refuel: false,
        };
        let mut motion = HudMotionState::default();
        assert_eq!(
            Some(0.5),
            motion.advance(&model(100, 0, Some(fuel)), 0.0, 0.0).fuel
        );
    }

    #[test]
    fn pulse_stays_in_unit_range() {
        for step in 0..200 {
            let value = pulse(step as f32 * 0.05);
            assert!((0.0..=1.0).contains(&value), "pulse {value}");
        }
    }
}
