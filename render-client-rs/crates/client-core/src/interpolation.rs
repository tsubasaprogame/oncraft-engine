//! Состояние клиента из снапшота и дельт.
//!
//! ## Почему отдельный тип, а не голый `RenderSnapshot`
//!
//! Мост присылает либо полный снапшот, либо дельту относительно предыдущего.
//! Дельту нельзя применить к чужой базе: если `baseSequence` не совпал,
//! применить её значит показать неверную картинку и не заметить этого.
//! [`SnapshotState`] хранит и состояние, и номер последовательности, от
//! которого оно посчитано.
//!
//! ## Почему интерполяция не меняет авторитетные поля
//!
//! Позиция и курс — то, что нужно сглаживать: между кадрами корабль движется,
//! а сеть присылает 10–30 раз в секунду. Прочность, модули и `id` сглаживать
//! нельзя: игрок увидит неверный урон, а логика — неверный корабль.

use oncraft_protocol::{RenderShip, RenderSnapshot, RenderSnapshotDelta};

/// Состояние клиента вместе с номером, от которого оно посчитано.
#[derive(Debug, Clone, PartialEq)]
pub struct SnapshotState {
    pub sequence: i64,
    pub snapshot: RenderSnapshot,
}

impl SnapshotState {
    /// Начальное состояние из полного снапшота.
    pub fn from_full(snapshot: RenderSnapshot) -> Self {
        Self {
            sequence: snapshot.sequence,
            snapshot,
        }
    }

    /// Применить дельту.
    ///
    /// Возвращает `false`, если дельта относится к другой базе: тогда
    /// состояние не меняется, а вызывающий должен ждать полного снапшота.
    /// Молча применить чужую дельту значило бы испортить кадр без следа.
    pub fn apply_delta(&mut self, delta: &RenderSnapshotDelta) -> bool {
        if delta.base_sequence != self.sequence {
            return false;
        }

        // Удаления первыми: иначе корабль, удалённый и добавленный в одном
        // сообщении, окажется дважды.
        self.snapshot
            .ships
            .retain(|ship| !delta.removed_ship_ids.contains(&ship.id));

        for added in &delta.added_ships {
            // Пересланный целиком корабль заменяет старую версию: дельта
            // может нести полный объект после смены лоадаута.
            self.snapshot.ships.retain(|ship| ship.id != added.id);
            self.snapshot.ships.push(added.clone());
        }

        for change in &delta.ships {
            let Some(ship) = self.snapshot.ships.iter_mut().find(|s| s.id == change.id) else {
                // Изменение для неизвестного корабля означает, что база
                // разошлась. Это не повод падать: следующий полный снапшот
                // всё исправит.
                continue;
            };
            if let Some(position) = change.position {
                ship.position = position;
            }
            if let Some(heading) = change.heading {
                ship.heading = heading;
            }
            if let Some(speed) = change.speed {
                ship.speed = speed;
            }
            if let Some(hull) = change.hull_hp {
                ship.hull_hp = hull;
            }
            if let Some(shield) = change.shield_hp {
                ship.shield_hp = shield;
            }
            match change.autopilot_target {
                Some(point) => ship.autopilot_target = Some(point),
                // Явный сброс автопилота в дельте.
                None if change.clears_autopilot => ship.autopilot_target = None,
                None => {}
            }
        }

        if delta.clears_combat {
            self.snapshot.combat = None;
        } else if delta.combat.is_some() {
            self.snapshot.combat = delta.combat.clone();
        }
        if delta.location.is_some() {
            self.snapshot.location = delta.location.clone().unwrap_or_default();
        }
        if delta.clears_interaction {
            self.snapshot.interaction = None;
        } else if let Some(interaction) = &delta.interaction {
            self.snapshot.interaction = Some(interaction.clone());
        }

        self.snapshot.sequence = delta.sequence;
        self.snapshot.tick = delta.tick;
        self.sequence = delta.sequence;
        true
    }
}

/// Визуальное состояние корабля: то, что рисуется на этом кадре.
#[derive(Debug, Clone, PartialEq)]
pub struct VisualShip {
    /// Идентификатор берётся из авторитетного состояния без изменений.
    pub id: String,
    pub position_x: f32,
    pub position_y: f32,
    pub heading: f64,
    pub speed: f64,
    pub player: bool,
    pub model_id: String,
}

/// Всё, что видно на кадре.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct VisualState {
    pub ships: Vec<VisualShip>,
    pub tick: i64,
}

/// Сгладить два состояния.
///
/// * `alpha` зажимается в `[0, 1]`: за его пределами интерполяция
///   экстраполировала бы и показывала несуществующее будущее;
/// * курс интерполируется по кратчайшей дуге: иначе переход через
///   `2π → 0` даёт оборот на полный круг за один кадр;
/// * корабль без предыдущего состояния показывается на текущей позиции:
///   новорождённый объект не должен «влетать» из начала координат;
/// * порядок кораблей определяется текущим состоянием и не зависит
///   от порядка в предыдущем — иначе дрожание отрисовки на каждом кадре.
pub fn interpolate(
    previous: Option<&SnapshotState>,
    current: &SnapshotState,
    alpha: f32,
) -> VisualState {
    let alpha = alpha.clamp(0.0, 1.0) as f64;
    let previous_ships = previous.map(|state| state.snapshot.ships.as_slice().to_vec());

    let ships = current
        .snapshot
        .ships
        .iter()
        .map(|ship| {
            let before = previous_ships
                .as_ref()
                .and_then(|list| list.iter().find(|candidate| candidate.id == ship.id));

            let (x, y) = match before {
                Some(from) => (
                    lerp(from.position.x as f64, ship.position.x as f64, alpha) as f32,
                    lerp(from.position.y as f64, ship.position.y as f64, alpha) as f32,
                ),
                None => (ship.position.x, ship.position.y),
            };

            let heading = match before {
                Some(from) => lerp_angle(from.heading, ship.heading, alpha),
                None => ship.heading,
            };

            VisualShip {
                id: ship.id.clone(),
                position_x: x,
                position_y: y,
                heading,
                speed: ship.speed,
                player: ship.player,
                model_id: ship.model_id.clone(),
            }
        })
        .collect();

    VisualState {
        ships,
        tick: current.snapshot.tick,
    }
}

/// Линейная интерполяция скаляров.
fn lerp(from: f64, to: f64, alpha: f64) -> f64 {
    from + (to - from) * alpha
}

/// Интерполяция угла по кратчайшей дуге.
///
/// Углы приходят в радианах и могут быть не нормализованы: мост не обязан
/// отдавать `[-π, π]`. Разница сначала приводится к этому диапазону, иначе
/// переход через `2π` даёт оборот на полный круг.
pub fn lerp_angle(from: f64, to: f64, alpha: f64) -> f64 {
    let two_pi = std::f64::consts::TAU;
    let mut delta = (to - from) % two_pi;
    if delta > std::f64::consts::PI {
        delta -= two_pi;
    } else if delta < -std::f64::consts::PI {
        delta += two_pi;
    }
    from + delta * alpha
}

/// Корабли, у которых есть паспорт модели: без `model_id` рисовать нечего.
///
/// Отдельная функция, а не фильтр в интерполяции: клиент должен уметь
/// сообщить, сколько объектов он отбросил и почему.
pub fn ships_with_model(snapshot: &RenderSnapshot) -> Vec<&RenderShip> {
    snapshot
        .ships
        .iter()
        .filter(|ship| !ship.model_id.is_empty())
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use oncraft_protocol::{decode_server_line, RenderServerMessage};

    fn snapshot_json(seq: i64, shader_material_id: Option<&str>) -> String {
        let field = match shader_material_id {
            Some(id) => format!(r#","shaderMaterialId":"{id}""#),
            None => String::new(),
        };
        format!(
            r#"{{"schemaVersion":1,"sequence":{seq},"tick":{seq},"systemId":"s","worldPhase":"PLANNING","ships":[],"bodies":[],"activities":[],"jumpPoints":[],"weapons":[],"shots":[],"modelInstances":[{{"id":"i1","modelId":"m1"{field}}}],"type":"SNAPSHOT"}}"#
        )
    }

    fn snapshot(seq: i64, shader_material_id: Option<&str>) -> oncraft_protocol::RenderSnapshot {
        match decode_server_line(&snapshot_json(seq, shader_material_id)).expect("decode") {
            RenderServerMessage::Snapshot(s) => s,
            _ => panic!("snapshot"),
        }
    }

    #[test]
    fn full_snapshot_replaces_model_instance_shader_material_id() {
        let mut state = SnapshotState::from_full(snapshot(1, Some("mat_a")));
        assert_eq!(
            state.snapshot.model_instances[0]
                .shader_material_id
                .as_deref(),
            Some("mat_a")
        );

        state = SnapshotState::from_full(snapshot(2, Some("mat_b")));
        assert_eq!(
            state.snapshot.model_instances[0]
                .shader_material_id
                .as_deref(),
            Some("mat_b")
        );

        state = SnapshotState::from_full(snapshot(3, None));
        assert_eq!(state.snapshot.model_instances[0].shader_material_id, None);
    }
}
