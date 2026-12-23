//! Модель представления: что показывать, без игровых правил.
//!
//! ## Зачем отдельный слой
//!
//! Рендерер и окно не должны решать, «какой сейчас экран» и «какие реплики
//! предложить». Это вывод из снапшота, и он должен быть проверяем без GPU
//! и без окна. Правила (можно ли принять активность, чей ход) остаются
//! на Kotlin-ядре; здесь только данные для показа.
//!
//! ## Пустое состояние
//!
//! Пустой список активностей — это `empty_activities() == true`, а не
//! подстановка демо-карточки. Макет не должен протекать в живой клиент:
//! если ядро не прислало активностей, экран обязан сказать об этом честно.

use oncraft_protocol::{
    RenderActivityStatus, RenderDialogue, RenderLocationKind, RenderMarket, RenderMarketOffer,
    RenderRichText, RenderSnapshot,
};

use crate::context::ContextMenuView;
use crate::hover::HoverTargetView;
use crate::interpolation::SnapshotState;

/// Какой экран показывает состояние.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub enum Screen {
    #[default]
    Space,
    Planet,
    Facility,
}

impl Screen {
    pub fn from_location(kind: RenderLocationKind) -> Self {
        match kind {
            RenderLocationKind::Space => Self::Space,
            RenderLocationKind::Planet => Self::Planet,
            RenderLocationKind::Facility => Self::Facility,
        }
    }

    pub fn name(self) -> &'static str {
        match self {
            Self::Space => "SPACE",
            Self::Planet => "PLANET",
            Self::Facility => "FACILITY",
        }
    }
}

/// Всё, что нужно нарисовать поверх сцены.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct PresentationModel {
    pub screen: Screen,
    /// Система из снапшота; пустая строка — ядро её не прислало.
    pub system_id: String,
    /// Ожидающая посадка: цель из `location.pendingLanding`.
    pub pending_landing: Option<String>,
    pub credits: Option<i64>,
    pub player_name: Option<String>,
    /// Состояние корабля игрока; `None`, если в снапшоте нет игрока.
    pub ship: Option<ShipStatusView>,
    /// Текущий бой; `None` вне боя.
    pub combat: Option<CombatView>,
    /// Оружие корабля игрока и цели по слотам.
    pub weapons: Vec<WeaponView>,
    pub dialogue: Option<DialogueView>,
    pub activities: Vec<ActivityView>,
    pub market: Option<MarketView>,
    /// Топливо для прыжков; `None`, если ядро его не прислало.
    pub fuel: Option<FuelView>,
    /// Сглаженные шкалы и пульс; заполняет клиент, игровые данные не меняются.
    pub motion: HudMotion,
    /// Открытое контекстное меню; заполняет клиент по ПКМ.
    pub context_menu: Option<ContextMenuView>,
    /// Цель под курсором; заполняет клиент в космосе, когда меню закрыто.
    pub hover: Option<HoverTargetView>,
    /// Трюм: занято и вместимость; `None`, если ядро не прислало.
    pub cargo: Option<CargoView>,
    /// Станции текущей локации для нижнего дока.
    pub facilities: Vec<FacilityView>,
    /// Открытая станция; `None` — игрок не в здании.
    pub current_facility_id: Option<String>,
    /// Слоты корабля игрока — для экрана корабля.
    pub modules: Vec<ModuleView>,
    /// Экран корабля открыт (клиентский оверлей, не локация домена).
    pub ship_screen_open: bool,
    /// Выбранный слот на экране корабля.
    pub selected_slot: Option<i32>,
    /// Экран рынка открыт (клиентский оверлей).
    pub market_screen_open: bool,
    /// Выбранное предложение рынка.
    pub market_selected: usize,
    /// Количество для покупки.
    pub market_quantity: i32,
    /// Гоночный HUD из аддитивного `raceHud` снапшота; `None` — не гонка.
    pub race_hud: Option<RaceHudView>,
    /// RPG HUD из аддитивного `rpgHud` снапшота; `None` — не RPG.
    pub rpg_hud: Option<RpgHudView>,
    /// IRON YARD HUD из аддитивного `ironYardHud` снапшота; `None` — не IRON YARD.
    pub iron_yard_hud: Option<oncraft_protocol::RenderIronYardHud>,
    /// Визуальный канал сцены из аддитивного `ironYardScene` снапшота;
    /// `None` — сцена не присылалась (JSON-only канал, binary v2 его не несёт).
    pub iron_yard_scene: Option<oncraft_protocol::RenderIronYardScene>,
}

/// Фаза RPG HUD.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub enum RpgPhaseView {
    #[default]
    Exploring,
    Combat,
    Complete,
    Defeated,
}

/// RPG HUD: только отображаемые значения из `rpgHud` снапшота.
#[derive(Debug, Clone, PartialEq)]
pub struct RpgHudView {
    pub phase: RpgPhaseView,
    pub health: i32,
    pub max_health: i32,
    pub magicka: i32,
    pub max_magicka: i32,
    pub stamina: i32,
    pub max_stamina: i32,
    pub compass_heading: f64,
    pub objective_bearing: f64,
    pub objective_distance: f64,
    pub location_name: String,
    pub quest_title: String,
    pub quest_objective: String,
    pub quest_step: i32,
    pub quest_step_count: i32,
    pub interaction_prompt: Option<String>,
    pub banner_title: Option<String>,
    pub banner_subtitle: Option<String>,
    pub banner_ticks_remaining: i64,
    pub viewmodel_swing: f64,
    pub spell_flash: f64,
}

impl RpgHudView {
    fn from_wire(hud: &oncraft_protocol::RenderRpgHud) -> Self {
        let phase = match hud.phase {
            oncraft_protocol::RenderRpgPhase::Exploring => RpgPhaseView::Exploring,
            oncraft_protocol::RenderRpgPhase::Combat => RpgPhaseView::Combat,
            oncraft_protocol::RenderRpgPhase::Complete => RpgPhaseView::Complete,
            oncraft_protocol::RenderRpgPhase::Defeated => RpgPhaseView::Defeated,
        };
        Self {
            phase,
            health: hud.health,
            max_health: hud.max_health,
            magicka: hud.magicka,
            max_magicka: hud.max_magicka,
            stamina: hud.stamina,
            max_stamina: hud.max_stamina,
            compass_heading: hud.compass_heading,
            objective_bearing: hud.objective_bearing,
            objective_distance: hud.objective_distance,
            location_name: hud.location_name.clone(),
            quest_title: hud.quest_title.clone(),
            quest_objective: hud.quest_objective.clone(),
            quest_step: hud.quest_step,
            quest_step_count: hud.quest_step_count,
            interaction_prompt: hud.interaction_prompt.clone(),
            banner_title: hud.banner_title.clone(),
            banner_subtitle: hud.banner_subtitle.clone(),
            banner_ticks_remaining: hud.banner_ticks_remaining,
            viewmodel_swing: hud.viewmodel_swing,
            spell_flash: hud.spell_flash,
        }
    }
}

/// Фаза заезда для гоночного HUD.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub enum RacePhaseView {
    #[default]
    Countdown,
    Racing,
    Finished,
}

/// Гоночный HUD: только отображаемые значения из `raceHud` снапшота.
#[derive(Debug, Clone, PartialEq)]
pub struct RaceHudView {
    /// Скорость игрока в метрах в секунду.
    pub speed_mps: f64,
    pub next_checkpoint_id: Option<String>,
    pub laps_completed: i32,
    pub lap_count: i32,
    pub phase: RacePhaseView,
    pub countdown_remaining_ticks: i64,
    pub last_lap_ticks: Option<i64>,
    pub best_lap_ticks: Option<i64>,
    pub player_finished: bool,
    pub position: i32,
    pub total_cars: i32,
}

impl RaceHudView {
    fn from_wire(hud: &oncraft_protocol::RenderRaceHud) -> Self {
        let phase = match hud.phase {
            oncraft_protocol::RenderRacePhase::Countdown => RacePhaseView::Countdown,
            oncraft_protocol::RenderRacePhase::Racing => RacePhaseView::Racing,
            oncraft_protocol::RenderRacePhase::Finished => RacePhaseView::Finished,
        };
        Self {
            speed_mps: hud.speed,
            next_checkpoint_id: hud.next_checkpoint_id.clone(),
            laps_completed: hud.laps_completed,
            lap_count: hud.lap_count,
            phase,
            countdown_remaining_ticks: hud.countdown_remaining_ticks,
            last_lap_ticks: hud.last_lap_ticks,
            best_lap_ticks: hud.best_lap_ticks,
            player_finished: hud.player_finished,
            position: hud.position,
            total_cars: hud.total_cars,
        }
    }

    /// Скорость в км/ч для спидометра (магнитуда, без знака заднего хода).
    pub fn speed_kmh(&self) -> f64 {
        (self.speed_mps * 3.6).abs()
    }
}

/// Слот корабля игрока — только для показа.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ModuleView {
    pub slot_index: i32,
    pub module_id: String,
    pub enabled: bool,
    pub energy_allocation: i32,
    pub broken: bool,
}

/// Станция в нижнем доке — только для показа.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct FacilityView {
    pub id: String,
    pub name: String,
    pub kind: String,
}

/// Занятость трюма — только для показа.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct CargoView {
    pub used: i32,
    pub capacity: i32,
}

/// Визуальное состояние HUD: сглаженные доли шкал (0..=1) и фаза пульса.
///
/// `None` у шкалы — рисовать по снапшоту без анимации.
#[derive(Debug, Clone, Copy, PartialEq, Default)]
pub struct HudMotion {
    pub hull: Option<f32>,
    pub shield: Option<f32>,
    pub fuel: Option<f32>,
    pub pulse: f32,
}

/// Запас топлива галактического прыжка — только для показа.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct FuelView {
    pub amount: i32,
    pub capacity: i32,
    pub refuel_cost: i64,
    pub can_refuel: bool,
}

impl FuelView {
    /// Процент бака; при нулевой ёмкости — 0, а не деление на ноль.
    pub fn percent(&self) -> i32 {
        if self.capacity <= 0 {
            return 0;
        }
        (i64::from(self.amount) * 100 / i64::from(self.capacity)).clamp(0, 100) as i32
    }
}

/// Один слот оружия игрока.
#[derive(Debug, Clone, PartialEq)]
pub struct WeaponView {
    pub slot_index: i32,
    pub module_id: String,
    pub damage: i32,
    pub range: i32,
    pub target_id: Option<String>,
}

/// Ход боя и назначенная цель — только для показа.
#[derive(Debug, Clone, PartialEq)]
pub struct CombatView {
    pub turn_number: i32,
    pub tick_remaining: i32,
    pub ticks_total: i32,
    pub target_id: Option<String>,
}

/// Корпус и щит корабля игрока — только для показа.
///
/// Щит — процент редукции урона (`shieldReductionPercent`), а не полоска HP:
/// `shieldHp` в домене не меняется в бою.
#[derive(Debug, Clone, PartialEq)]
pub struct ShipStatusView {
    pub hull_hp: i32,
    pub max_hull_hp: i32,
    pub shield_reduction_percent: i32,
}

/// Семантический тип фрагмента rich-text с провода.
///
/// Клиент сам выбирает цвет и начертание по токену; неизвестный токен от
/// более нового сервера деградирует до обычного текста.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum RichTextToken {
    #[default]
    Default,
    Credits,
    Reputation,
    ReputationNegative,
    Stat,
    Flag,
    Item,
    Name,
    Day,
    Unknown,
}

impl RichTextToken {
    /// Строка протокола → токен. Отсутствующий или неизвестный токен — обычный текст.
    pub fn from_wire(value: Option<&str>) -> Self {
        match value.unwrap_or("") {
            "credits" => Self::Credits,
            "reputation" => Self::Reputation,
            "reputation_negative" => Self::ReputationNegative,
            "stat" => Self::Stat,
            "flag" => Self::Flag,
            "item" => Self::Item,
            "name" => Self::Name,
            "day" => Self::Day,
            "unknown" => Self::Unknown,
            "default" | "" => Self::Default,
            _ => Self::Default,
        }
    }

    /// Строка провода для токена.
    pub fn wire(self) -> &'static str {
        match self {
            Self::Default => "default",
            Self::Credits => "credits",
            Self::Reputation => "reputation",
            Self::ReputationNegative => "reputation_negative",
            Self::Stat => "stat",
            Self::Flag => "flag",
            Self::Item => "item",
            Self::Name => "name",
            Self::Day => "day",
            Self::Unknown => "unknown",
        }
    }
}

/// Один фрагмент rich-текста для отрисовки.
#[derive(Debug, Clone, PartialEq)]
pub struct RichTextSegmentView {
    pub text: String,
    pub token: RichTextToken,
    pub bold: bool,
}

/// Готовый к показу rich-текст.
///
/// Всегда заполнен: если сервер не прислал rich-поле (старый payload) или
/// прислал пустое, используется fallback из плоского текста одним сегментом.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct RichTextView {
    pub segments: Vec<RichTextSegmentView>,
}

impl RichTextView {
    /// Плоский текст одним сегментом по умолчанию.
    pub fn plain(text: &str) -> Self {
        if text.is_empty() {
            return Self::default();
        }
        Self {
            segments: vec![RichTextSegmentView {
                text: text.to_string(),
                token: RichTextToken::Default,
                bold: false,
            }],
        }
    }

    /// Rich-поле с провода с честным fallback на плоский текст.
    pub fn from_wire(rich: Option<&RenderRichText>, plain: &str) -> Self {
        let Some(rich) = rich else {
            return Self::plain(plain);
        };
        if rich.segments.is_empty() || rich.segments.iter().all(|segment| segment.text.is_empty()) {
            return Self::plain(plain);
        }
        Self {
            segments: rich
                .segments
                .iter()
                .map(|segment| RichTextSegmentView {
                    text: segment.text.clone(),
                    token: RichTextToken::from_wire(segment.token.as_deref()),
                    bold: segment.bold,
                })
                .collect(),
        }
    }

    /// Склеить сегменты в плоский текст.
    pub fn plain_text(&self) -> String {
        let mut text = String::new();
        for segment in &self.segments {
            text.push_str(&segment.text);
        }
        text
    }

    /// Нет видимого текста.
    pub fn is_empty(&self) -> bool {
        self.segments.iter().all(|segment| segment.text.is_empty())
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct DialogueView {
    pub session_id: String,
    pub dialogue_id: String,
    pub title: String,
    pub speaker: String,
    pub body: String,
    pub image_id: Option<String>,
    pub choices: Vec<ChoiceView>,
    pub terminal: bool,
    pub rich_title: RichTextView,
    pub rich_speaker: RichTextView,
    pub rich_body: RichTextView,
}

#[derive(Debug, Clone, PartialEq)]
pub struct ChoiceView {
    pub id: String,
    pub text: String,
    pub enabled: bool,
    pub rich_text: RichTextView,
}

#[derive(Debug, Clone, PartialEq)]
pub struct ActivityView {
    pub id: String,
    pub title: String,
    pub body: String,
    pub objective: Option<String>,
    pub status: RenderActivityStatus,
    pub ready_to_turn_in: bool,
    pub can_accept: bool,
    pub can_turn_in: bool,
    pub current_step_id: Option<String>,
    pub progress: i32,
    pub choices: Vec<ChoiceView>,
    pub reward_credits: i64,
    pub rich_title: RichTextView,
    pub rich_body: RichTextView,
    pub rich_objective: Option<RichTextView>,
}

#[derive(Debug, Clone, PartialEq, Default)]
pub struct MarketView {
    pub offers: Vec<OfferView>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct OfferView {
    pub template_id: String,
    pub kind: String,
    pub price: i64,
    pub owned_count: i32,
    pub can_buy: bool,
    pub stock: Option<i32>,
    pub sell_price: i64,
    pub sellable_instance_ids: Vec<String>,
}

impl PresentationModel {
    pub fn from_state(state: &SnapshotState) -> Self {
        Self::from_snapshot(&state.snapshot)
    }

    pub fn from_snapshot(snapshot: &RenderSnapshot) -> Self {
        let interaction = snapshot.interaction.as_ref();
        let activities = interaction
            .map(|interaction| {
                interaction
                    .activities
                    .iter()
                    .map(|activity| ActivityView {
                        id: activity.activity_id.clone(),
                        title: activity.title.clone(),
                        body: activity.body.clone(),
                        objective: activity.objective.clone(),
                        status: activity.status,
                        ready_to_turn_in: activity.ready_to_turn_in,
                        can_accept: activity.can_accept,
                        can_turn_in: activity.can_turn_in,
                        current_step_id: activity.current_step_id.clone(),
                        progress: activity.progress,
                        choices: map_choices(&activity.choices),
                        reward_credits: activity.reward.credits,
                        rich_title: RichTextView::from_wire(
                            activity.rich_title.as_ref(),
                            &activity.title,
                        ),
                        rich_body: RichTextView::from_wire(
                            activity.rich_body.as_ref(),
                            &activity.body,
                        ),
                        rich_objective: match (
                            activity.objective.as_deref(),
                            activity.rich_objective.as_ref(),
                        ) {
                            (Some(objective), rich) => {
                                Some(RichTextView::from_wire(rich, objective))
                            }
                            (None, Some(rich)) if !rich.segments.is_empty() => {
                                Some(RichTextView::from_wire(Some(rich), ""))
                            }
                            (None, _) => None,
                        },
                    })
                    .collect()
            })
            .unwrap_or_default();

        Self {
            screen: Screen::from_location(snapshot.location.kind),
            system_id: snapshot.system_id.clone(),
            pending_landing: snapshot
                .location
                .pending_landing
                .as_ref()
                .map(|landing| landing.target_id.clone()),
            credits: interaction.map(|interaction| interaction.credits),
            player_name: interaction
                .and_then(|interaction| interaction.player.as_ref())
                .map(|player| player.name.clone()),
            ship: snapshot
                .ships
                .iter()
                .find(|ship| ship.player)
                .map(|ship| ShipStatusView {
                    hull_hp: ship.hull_hp,
                    max_hull_hp: ship.max_hull_hp,
                    shield_reduction_percent: ship.shield_reduction_percent,
                }),
            combat: snapshot.combat.as_ref().map(|combat| CombatView {
                turn_number: combat.turn_number,
                tick_remaining: combat.tick_remaining,
                ticks_total: combat.resolution_ticks_total,
                target_id: combat.shared_target_id.clone(),
            }),
            weapons: snapshot
                .ships
                .iter()
                .find(|ship| ship.player)
                .map(|ship| {
                    ship.weapons
                        .iter()
                        .map(|weapon| WeaponView {
                            slot_index: weapon.slot_index,
                            module_id: weapon.module_id.clone(),
                            damage: weapon.damage,
                            range: weapon.range,
                            target_id: snapshot.combat.as_ref().and_then(|combat| {
                                combat
                                    .weapon_targets
                                    .iter()
                                    .find(|target| target.slot_index == weapon.slot_index)
                                    .map(|target| target.target_id.clone())
                            }),
                        })
                        .collect()
                })
                .unwrap_or_default(),
            dialogue: interaction
                .and_then(|interaction| interaction.dialogue.as_ref())
                .map(map_dialogue),
            activities,
            market: interaction
                .and_then(|interaction| interaction.market.as_ref())
                .map(map_market),
            fuel: interaction
                .and_then(|interaction| interaction.fuel)
                .map(|fuel| FuelView {
                    amount: fuel.amount,
                    capacity: fuel.capacity,
                    refuel_cost: fuel.refuel_cost,
                    can_refuel: fuel.can_refuel,
                }),
            motion: HudMotion::default(),
            context_menu: None,
            hover: None,
            cargo: interaction
                .and_then(|interaction| interaction.cargo)
                .map(|cargo| CargoView {
                    used: cargo.used,
                    capacity: cargo.capacity,
                }),
            facilities: snapshot
                .location
                .facilities
                .iter()
                .map(|facility| FacilityView {
                    id: facility.id.clone(),
                    name: facility.name.clone(),
                    kind: facility.kind.clone(),
                })
                .collect(),
            current_facility_id: snapshot.location.facility_id.clone(),
            modules: snapshot
                .ships
                .iter()
                .find(|ship| ship.player)
                .map(|ship| {
                    ship.modules
                        .iter()
                        .map(|module| ModuleView {
                            slot_index: module.slot_index,
                            module_id: module.module_id.clone(),
                            enabled: module.enabled,
                            energy_allocation: module.energy_allocation,
                            broken: module.broken,
                        })
                        .collect()
                })
                .unwrap_or_default(),
            ship_screen_open: false,
            selected_slot: None,
            market_screen_open: false,
            market_selected: 0,
            market_quantity: 1,
            race_hud: snapshot.race_hud.as_ref().map(RaceHudView::from_wire),
            rpg_hud: snapshot.rpg_hud.as_ref().map(RpgHudView::from_wire),
            iron_yard_hud: snapshot.iron_yard_hud.clone(),
            iron_yard_scene: snapshot.iron_yard_scene.clone(),
        }
    }

    /// Ядро не прислало ни одной активности.
    ///
    /// Экран обязан показать явное пустое состояние; подставлять демо-карточку
    /// нельзя — игрок будет уверен, что активность существует.
    pub fn empty_activities(&self) -> bool {
        self.activities.is_empty()
    }

    pub fn activity(&self, activity_id: &str) -> Option<&ActivityView> {
        self.activities
            .iter()
            .find(|activity| activity.id == activity_id)
    }

    /// Найти предложенную реплику по id.
    ///
    /// Возвращает только те реплики, которые пришли от ядра: выдуманный id
    /// не должен превращаться в кнопку.
    pub fn choice(&self, choice_id: &str) -> Option<&ChoiceView> {
        self.dialogue
            .as_ref()
            .and_then(|dialogue| {
                dialogue
                    .choices
                    .iter()
                    .find(|choice| choice.id == choice_id)
            })
            .or_else(|| {
                self.activities.iter().find_map(|activity| {
                    activity
                        .choices
                        .iter()
                        .find(|choice| choice.id == choice_id)
                })
            })
    }
}

fn map_choices(choices: &[oncraft_protocol::RenderChoice]) -> Vec<ChoiceView> {
    choices
        .iter()
        .map(|choice| ChoiceView {
            id: choice.id.clone(),
            text: choice.text.clone(),
            enabled: choice.enabled,
            rich_text: RichTextView::from_wire(choice.rich_text.as_ref(), &choice.text),
        })
        .collect()
}

fn map_dialogue(dialogue: &RenderDialogue) -> DialogueView {
    DialogueView {
        session_id: dialogue.session_id.clone(),
        dialogue_id: dialogue.dialogue_id.clone(),
        title: dialogue.title.clone(),
        speaker: dialogue.speaker.clone(),
        body: dialogue.body.clone(),
        image_id: dialogue.image_id.clone(),
        choices: map_choices(&dialogue.choices),
        terminal: dialogue.terminal,
        rich_title: RichTextView::from_wire(dialogue.rich_title.as_ref(), &dialogue.title),
        rich_speaker: RichTextView::from_wire(dialogue.rich_speaker.as_ref(), &dialogue.speaker),
        rich_body: RichTextView::from_wire(dialogue.rich_body.as_ref(), &dialogue.body),
    }
}

fn map_market(market: &RenderMarket) -> MarketView {
    MarketView {
        offers: market.offers.iter().map(map_offer).collect(),
    }
}

fn map_offer(offer: &RenderMarketOffer) -> OfferView {
    OfferView {
        template_id: offer.template_id.clone(),
        kind: offer.kind.clone(),
        price: offer.price,
        owned_count: offer.owned_count,
        can_buy: offer.can_buy,
        stock: offer.stock,
        sell_price: offer.sell_price,
        sellable_instance_ids: offer.sellable_instance_ids.clone(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use oncraft_protocol::{
        decode_server_line, RenderCombat, RenderServerMessage, RenderWeaponTarget,
    };

    fn snapshot_from(json: &str) -> RenderSnapshot {
        match decode_server_line(json).unwrap() {
            RenderServerMessage::Snapshot(snapshot) => snapshot,
            other => panic!("expected snapshot, got {other:?}"),
        }
    }

    fn fixture() -> RenderSnapshot {
        let path = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../../fixtures/snapshot-v1.json");
        let text = std::fs::read_to_string(path).unwrap();
        snapshot_from(text.trim_end())
    }

    #[test]
    fn fixture_shows_space_with_its_one_activity() {
        let model = PresentationModel::from_snapshot(&fixture());
        assert_eq!(Screen::Space, model.screen);
        assert_eq!(Some(1000), model.credits);
        assert_eq!(Some("Ranger".to_string()), model.player_name);
        assert_eq!(
            Some(ShipStatusView {
                hull_hp: 200,
                max_hull_hp: 200,
                shield_reduction_percent: 10,
            }),
            model.ship
        );
        assert!(model.dialogue.is_none());
        assert!(!model.empty_activities());
        assert_eq!(1, model.activities.len());
        assert_eq!(4, model.weapons.len());
        assert_eq!("laser_mk1", model.weapons[0].module_id);
        assert!(model
            .weapons
            .iter()
            .all(|weapon| weapon.target_id.is_none()));
        let activity = &model.activities[0];
        assert_eq!("mechanics_showcase", activity.id);
        assert_eq!(RenderActivityStatus::Active, activity.status);
    }

    #[test]
    fn fixture_maps_the_player_ship_slots() {
        let model = PresentationModel::from_snapshot(&fixture());
        assert!(!model.modules.is_empty());
        assert!(model
            .modules
            .iter()
            .any(|module| module.module_id == "laser_mk1" && module.enabled));
    }

    #[test]
    fn no_interaction_does_not_fabricate_dialogue_or_activities() {
        let snapshot = snapshot_from(
            r#"{
                "type":"SNAPSHOT","sequence":1,"tick":0,"systemId":"sol",
                "worldPhase":"PLANNING","ships":[],"bodies":[]
            }"#,
        );
        let model = PresentationModel::from_snapshot(&snapshot);
        assert_eq!(Screen::Space, model.screen);
        assert_eq!("sol", model.system_id);
        assert!(model.pending_landing.is_none());
        assert!(model.credits.is_none());
        assert!(model.dialogue.is_none());
        assert!(model.market.is_none());
        assert!(model.empty_activities());
        assert!(model.choice("anything").is_none());
    }

    #[test]
    fn combat_state_exposes_turn_progress_and_target() {
        let snapshot = snapshot_from(
            r#"{
                "type":"SNAPSHOT","sequence":5,"tick":40,"systemId":"sol",
                "worldPhase":"RESOLVING","ships":[],"bodies":[],
                "combat":{"turnNumber":12,"resolutionTicksTotal":10,"tickRemaining":4,
                          "sharedTargetId":"npc-1","weaponTargets":[],"lastShots":[]}
            }"#,
        );
        assert_eq!(
            Some(CombatView {
                turn_number: 12,
                tick_remaining: 4,
                ticks_total: 10,
                target_id: Some("npc-1".to_string()),
            }),
            PresentationModel::from_snapshot(&snapshot).combat
        );
    }

    #[test]
    fn combat_weapon_targets_are_mapped_by_slot() {
        let mut snapshot = fixture();
        snapshot.combat = Some(RenderCombat {
            turn_number: 3,
            resolution_ticks_total: 10,
            tick_remaining: 2,
            shared_target_id: Some("npc-1".to_string()),
            weapon_targets: vec![RenderWeaponTarget {
                slot_index: 0,
                target_id: "npc-1".to_string(),
            }],
            last_shots: Vec::new(),
        });

        let model = PresentationModel::from_snapshot(&snapshot);

        assert_eq!(Some("npc-1"), model.weapons[0].target_id.as_deref());
        assert!(
            model.weapons[1..]
                .iter()
                .all(|weapon| weapon.target_id.is_none()),
            "невыбранные слоты не должны получать чужую цель"
        );
    }

    #[test]
    fn race_hud_is_mapped_from_the_optional_snapshot_channel() {
        assert!(PresentationModel::from_snapshot(&fixture())
            .race_hud
            .is_none());

        let snapshot = snapshot_from(
            r#"{
                "type":"SNAPSHOT","sequence":5,"tick":120,"systemId":"race-demo",
                "worldPhase":"RESOLVING","ships":[],"bodies":[],
                "raceHud":{"speed":10.0,"nextCheckpointId":"cp-2","lapsCompleted":1,
                    "lapCount":3,"phase":"RACING","countdownRemainingTicks":0,
                    "lastLapTicks":5400,"bestLapTicks":5100,"playerFinished":false,
                    "position":2,"totalCars":3}
            }"#,
        );
        let hud = PresentationModel::from_snapshot(&snapshot)
            .race_hud
            .expect("race hud");
        assert_eq!(10.0, hud.speed_mps);
        assert_eq!(36.0, hud.speed_kmh());
        assert_eq!(Some("cp-2"), hud.next_checkpoint_id.as_deref());
        assert_eq!(1, hud.laps_completed);
        assert_eq!(3, hud.lap_count);
        assert_eq!(RacePhaseView::Racing, hud.phase);
        assert_eq!(0, hud.countdown_remaining_ticks);
        assert_eq!(Some(5400), hud.last_lap_ticks);
        assert_eq!(Some(5100), hud.best_lap_ticks);
        assert!(!hud.player_finished);
        assert_eq!(2, hud.position);
        assert_eq!(3, hud.total_cars);
    }

    #[test]
    fn rpg_hud_is_mapped_from_the_optional_snapshot_channel() {
        assert!(PresentationModel::from_snapshot(&fixture())
            .rpg_hud
            .is_none());

        let snapshot = snapshot_from(
            r#"{
                "type":"SNAPSHOT","sequence":8,"tick":240,"systemId":"rpg-demo",
                "worldPhase":"RESOLVING","ships":[],"bodies":[],
                "rpgHud":{"phase":"COMBAT","health":82,"maxHealth":100,
                    "magicka":42,"maxMagicka":60,"stamina":76,"maxStamina":100,
                    "compassHeading":12.5,"objectiveBearing":-35.0,
                    "objectiveDistance":48.25,"locationName":"Thornvale",
                    "questTitle":"The Road to Alderwatch",
                    "questObjective":"Defeat the Gloamfang raiders",
                    "questStep":3,"questStepCount":5,
                    "interactionPrompt":"Open the rusted postern",
                    "bannerTitle":"Ambush","bannerSubtitle":"Raiders block the way",
                    "bannerTicksRemaining":120,"viewmodelSwing":0.5,"spellFlash":0.25}
            }"#,
        );
        let hud = PresentationModel::from_snapshot(&snapshot)
            .rpg_hud
            .expect("rpg hud");
        assert_eq!(RpgPhaseView::Combat, hud.phase);
        assert_eq!(82, hud.health);
        assert_eq!(100, hud.max_health);
        assert_eq!(42, hud.magicka);
        assert_eq!(60, hud.max_magicka);
        assert_eq!(76, hud.stamina);
        assert_eq!(100, hud.max_stamina);
        assert_eq!(12.5, hud.compass_heading);
        assert_eq!(-35.0, hud.objective_bearing);
        assert_eq!(48.25, hud.objective_distance);
        assert_eq!("Thornvale", hud.location_name);
        assert_eq!("The Road to Alderwatch", hud.quest_title);
        assert_eq!(3, hud.quest_step);
        assert_eq!(5, hud.quest_step_count);
        assert_eq!(
            Some("Open the rusted postern"),
            hud.interaction_prompt.as_deref()
        );
        assert_eq!(Some("Ambush"), hud.banner_title.as_deref());
        assert_eq!(
            Some("Raiders block the way"),
            hud.banner_subtitle.as_deref()
        );
        assert_eq!(120, hud.banner_ticks_remaining);
        assert_eq!(0.5, hud.viewmodel_swing);
        assert_eq!(0.25, hud.spell_flash);
    }

    #[test]
    fn planet_and_facility_map_to_their_screens() {
        let planet = snapshot_from(
            r#"{
                "type":"SNAPSHOT","sequence":2,"tick":10,"systemId":"sol",
                "worldPhase":"PLANNING","ships":[],"bodies":[],
                "location":{"kind":"PLANET","systemId":"sol","planetId":"earth"}
            }"#,
        );
        assert_eq!(
            Screen::Planet,
            PresentationModel::from_snapshot(&planet).screen
        );

        let facility = snapshot_from(
            r#"{
                "type":"SNAPSHOT","sequence":3,"tick":20,"systemId":"sol",
                "worldPhase":"PLANNING","ships":[],"bodies":[],
                "location":{"kind":"FACILITY","systemId":"sol","facilityId":"earth_spaceport"}
            }"#,
        );
        assert_eq!(
            Screen::Facility,
            PresentationModel::from_snapshot(&facility).screen
        );
    }

    #[test]
    fn dialogue_choices_are_the_ones_the_core_sent() {
        let snapshot = snapshot_from(
            r#"{
                "type":"SNAPSHOT","sequence":4,"tick":30,"systemId":"sol",
                "worldPhase":"PLANNING","ships":[],"bodies":[],
                "location":{"kind":"FACILITY","systemId":"sol","facilityId":"earth_spaceport"},
                "interaction":{"credits":10,
                    "dialogue":{"sessionId":"s1","dialogueId":"d1","npcId":"npc",
                        "title":"Диспетчер","speaker":"Диспетчер","body":"Привет",
                        "choices":[{"id":"accept","text":"Принять","enabled":true},
                                   {"id":"later","text":"Позже","enabled":false}],
                        "terminal":false}}
            }"#,
        );
        let model = PresentationModel::from_snapshot(&snapshot);
        let dialogue = model.dialogue.as_ref().unwrap();
        assert_eq!(2, dialogue.choices.len());
        assert!(!dialogue.terminal);
        assert_eq!(
            Some("Принять"),
            model.choice("accept").map(|c| c.text.as_str())
        );
        assert!(!model.choice("later").unwrap().enabled);
        assert!(
            model.choice("invented").is_none(),
            "a choice id that the core never sent must not become a button"
        );
    }

    #[test]
    fn market_and_empty_activities_are_reported_as_is() {
        let snapshot = snapshot_from(
            r#"{
                "type":"SNAPSHOT","sequence":5,"tick":40,"systemId":"sol",
                "worldPhase":"PLANNING","ships":[],"bodies":[],
                "location":{"kind":"FACILITY","systemId":"sol","facilityId":"earth_spaceport"},
                "interaction":{"credits":500,"activities":[],
                    "market":{"offers":[{"templateId":"laser_mk1","kind":"module",
                        "price":120,"ownedCount":1,"canBuy":true,"stock":3,
                        "sellPrice":60,"sellableInstanceIds":["inst-1"]}]}}
            }"#,
        );
        let model = PresentationModel::from_snapshot(&snapshot);
        assert_eq!(Screen::Facility, model.screen);
        assert!(
            model.empty_activities(),
            "empty list means an explicit empty state"
        );
        let market = model.market.as_ref().unwrap();
        assert_eq!(1, market.offers.len());
        let offer = &market.offers[0];
        assert_eq!("laser_mk1", offer.template_id);
        assert!(offer.can_buy);
        assert_eq!(Some(3), offer.stock);
        assert_eq!(vec!["inst-1".to_string()], offer.sellable_instance_ids);
        assert!(model.choice("accept").is_none());
    }

    #[test]
    fn activity_status_and_reward_are_mapped_verbatim() {
        let snapshot = snapshot_from(
            r#"{
                "type":"SNAPSHOT","sequence":6,"tick":50,"systemId":"sol",
                "worldPhase":"PLANNING","ships":[],"bodies":[],
                "interaction":{"credits":0,"activities":[
                    {"activityId":"a1","title":"Сдать груз","status":"READY_TO_TURN_IN",
                     "readyToTurnIn":true,"canTurnIn":true,"progress":100,
                     "reward":{"credits":250},
                     "choices":[{"id":"turn-in","text":"Сдать"}]}
                ]}
            }"#,
        );
        let activity = &PresentationModel::from_snapshot(&snapshot).activities[0];
        assert_eq!(RenderActivityStatus::ReadyToTurnIn, activity.status);
        assert!(activity.ready_to_turn_in);
        assert!(activity.can_turn_in);
        assert_eq!(100, activity.progress);
        assert_eq!(250, activity.reward_credits);
        assert!(
            activity.choices[0].enabled,
            "default enabled=true as in the contract"
        );
    }

    #[test]
    fn rich_fields_map_tokens_and_fall_back_to_plain_text() {
        let snapshot = snapshot_from(
            r#"{
                "type":"SNAPSHOT","sequence":7,"tick":60,"systemId":"sol",
                "worldPhase":"PLANNING","ships":[],"bodies":[],
                "location":{"kind":"FACILITY","systemId":"sol","facilityId":"hub"},
                "interaction":{"credits":725,
                    "dialogue":{"sessionId":"s","dialogueId":"d","npcId":"n",
                        "title":"Диалог","speaker":"Капитан","body":"Баланс 725",
                        "choices":[{"id":"pay","text":"Заплатить 725",
                            "richText":{"segments":[
                                {"text":"Заплатить "},
                                {"text":"725","token":"credits","bold":true},
                                {"text":"!","token":"from_the_future"}
                            ]}}],
                        "richBody":{"segments":[
                            {"text":"Баланс "},
                            {"text":"725","token":"credits","bold":true}
                        ]},
                        "terminal":false},
                    "activities":[{"activityId":"a1","title":"Доставка",
                        "body":"Секрет","objective":"Собрать 2",
                        "status":"ACTIVE","progress":0,
                        "richTitle":{"segments":[
                            {"text":"Доставка ","token":"default"},
                            {"text":"День 3","token":"day"}
                        ]},
                        "richObjective":{"segments":[
                            {"text":"Собрать ","token":"default"},
                            {"text":"2","token":"item"}
                        ]}}
                    ]}
            }"#,
        );
        let model = PresentationModel::from_snapshot(&snapshot);
        let dialogue = model.dialogue.as_ref().unwrap();
        assert_eq!(
            vec![RichTextSegmentView {
                text: "Диалог".to_string(),
                token: RichTextToken::Default,
                bold: false,
            }],
            dialogue.rich_title.segments,
            "plain fields fall back to a default segment"
        );
        assert_eq!(
            "Баланс 725",
            dialogue.rich_body.plain_text(),
            "rich body text matches the plain field"
        );
        assert_eq!(RichTextToken::Credits, dialogue.rich_body.segments[1].token);
        assert!(dialogue.rich_body.segments[1].bold);
        let choice = &dialogue.choices[0];
        assert_eq!(
            vec![
                RichTextToken::Default,
                RichTextToken::Credits,
                RichTextToken::Default,
            ],
            choice
                .rich_text
                .segments
                .iter()
                .map(|segment| segment.token)
                .collect::<Vec<_>>(),
            "unknown wire tokens degrade to default"
        );
        assert_eq!("Заплатить 725!", choice.rich_text.plain_text());

        let activity = &model.activities[0];
        assert_eq!(
            vec![RichTextToken::Default, RichTextToken::Day],
            activity
                .rich_title
                .segments
                .iter()
                .map(|segment| segment.token)
                .collect::<Vec<_>>()
        );
        assert_eq!(
            vec![RichTextToken::Default],
            activity
                .rich_body
                .segments
                .iter()
                .map(|s| s.token)
                .collect::<Vec<_>>(),
            "missing rich body falls back to the plain body"
        );
        assert_eq!("Секрет", activity.rich_body.plain_text());
        let objective = activity.rich_objective.as_ref().unwrap();
        assert_eq!("Собрать 2", objective.plain_text());
        assert_eq!(RichTextToken::Item, objective.segments[1].token);
        assert_eq!("a1", activity.id);
    }

    #[test]
    fn every_wire_token_round_trips_and_empty_rich_uses_plain() {
        for token in [
            RichTextToken::Default,
            RichTextToken::Credits,
            RichTextToken::Reputation,
            RichTextToken::ReputationNegative,
            RichTextToken::Stat,
            RichTextToken::Flag,
            RichTextToken::Item,
            RichTextToken::Name,
            RichTextToken::Day,
            RichTextToken::Unknown,
        ] {
            assert_eq!(token, RichTextToken::from_wire(Some(token.wire())));
        }
        assert_eq!(RichTextToken::Default, RichTextToken::from_wire(None));
        assert_eq!(
            RichTextToken::Default,
            RichTextToken::from_wire(Some("not-a-token"))
        );
        let empty = RenderRichText::default();
        assert_eq!(
            RichTextView::plain("Позже"),
            RichTextView::from_wire(Some(&empty), "Позже")
        );
        let blank_segments = RenderRichText {
            segments: vec![oncraft_protocol::RenderTextSegment {
                text: String::new(),
                token: Some("credits".to_string()),
                bold: false,
            }],
        };
        assert_eq!(
            RichTextView::plain("Позже"),
            RichTextView::from_wire(Some(&blank_segments), "Позже")
        );
    }
}
