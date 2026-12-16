//! Native input routing: deterministic priority between UI, gizmo, scene
//! picking, gameplay HUD and camera controls.
//!
//! Layers are consulted from highest to lowest priority:
//!
//! 1. UI overlay (document windows/modals and legacy HUD panels);
//! 2. gizmo / scene-edit drag;
//! 3. scene picking;
//! 4. gameplay HUD / action-map actions;
//! 5. camera orbit, pan and wheel zoom.
//!
//! The router owns the right-button click-versus-drag gesture, the `menu`
//! context stack state and the pure layer decisions. It never touches winit,
//! the GPU or action side effects; `window.rs` performs the actual dispatch.
//! Pointer and wheel decisions are pure over hit flags so routing priority can
//! be unit-tested without a window.

use crate::input_map::{ContextSnapshot, InputMapStore};
use crate::ui::UiPointerState;

/// Name of the overlay context in the shared input map.
pub const MENU_CONTEXT: &str = "menu";

/// Physical window pixels a right-button press may move before it becomes a
/// camera orbit drag instead of a context-menu click.
pub const RIGHT_DRAG_THRESHOLD_PX: f32 = 6.0;

/// Priority layers for routed input, highest first.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub enum InputLayer {
    Ui,
    Gizmo,
    ScenePick,
    Hud,
    Camera,
}

/// Hit flags for a primary (left) pointer press. The host probes these
/// read-only before dispatching side effects.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct PrimaryHit {
    /// A document UI window or modal backdrop consumes the press.
    pub ui_consumes_press: bool,
    /// The editor gizmo axis/ring under the cursor accepts the press.
    pub gizmo_hit: bool,
    /// Scene picking (draw, named instance, or empty model-scene click) owns
    /// the press.
    pub scene_pick_hit: bool,
}

/// Resolve a primary press in priority order: UI -> gizmo -> pick -> HUD.
///
/// A UI hit always wins, so a press over a panel never leaks into gizmo
/// editing, 3D picking or gameplay selection.
pub fn route_primary_press(hit: PrimaryHit) -> InputLayer {
    if hit.ui_consumes_press {
        InputLayer::Ui
    } else if hit.gizmo_hit {
        InputLayer::Gizmo
    } else if hit.scene_pick_hit {
        InputLayer::ScenePick
    } else {
        InputLayer::Hud
    }
}

/// Resolve a wheel event: a UI surface that consumes the wheel wins over
/// camera zoom. A visible modal consumes the wheel everywhere.
pub fn route_wheel(ui: UiPointerState) -> InputLayer {
    if ui.consumes_wheel {
        InputLayer::Ui
    } else {
        InputLayer::Camera
    }
}

/// Whether a menu/modal surface owns the pointer and gameplay actions must be
/// suppressed. Any foreground overlay (modal document, context menu, ship or
/// market screen, dialogue) enables the `menu` context.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct OverlayState {
    pub ui_modal: bool,
    pub context_menu: bool,
    pub ship_screen: bool,
    pub market_screen: bool,
    pub dialogue: bool,
}

impl OverlayState {
    /// Whether the `menu` input context must be pushed while this overlay is
    /// active.
    pub fn menu_context_required(self) -> bool {
        self.ui_modal
            || self.context_menu
            || self.ship_screen
            || self.market_screen
            || self.dialogue
    }
}

/// Result of a right-button press offered to the router.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RightPress {
    /// The press landed on a UI surface (or behind a modal). It must not start
    /// an orbit drag or emit a context-menu click.
    Suppressed,
    /// The press armed the click-versus-drag gesture.
    Pending,
}

/// Progress of an armed right-button gesture after pointer movement.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RightMove {
    /// No right gesture is armed (idle or suppressed).
    Idle,
    /// Still below the drag threshold; no orbit yet.
    Pending,
    /// This movement crossed the threshold and begins the orbit drag.
    BeginDrag,
    /// The gesture is already dragging.
    Dragging,
}

impl RightMove {
    pub fn is_dragging(self) -> bool {
        matches!(self, Self::BeginDrag | Self::Dragging)
    }
}

/// Result of releasing the right button.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RightRelease {
    /// No armed gesture was released (suppressed, already cancelled).
    None,
    /// Released before crossing the threshold: emit a `context_menu` click.
    Click,
    /// A drag ended; no context-menu click is emitted.
    EndDrag,
}

#[derive(Debug, Clone, Copy, PartialEq)]
enum RightGesture {
    Idle,
    /// Pressed and not yet dragged. `click` records whether the
    /// `context_menu` action fired on the press edge in an active context, so
    /// release emits a click only when the action map actually owns Right.
    Pending {
        start: (f32, f32),
        click: bool,
    },
    Dragging,
}

/// Keyboard consumer chosen before gameplay dispatch.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum KeyOwner {
    /// Armed rebind capture: consumes the next non-repeat key press before
    /// egui and gameplay so it never becomes a binding or vehicle command.
    RebindCapture,
    /// Inline egui/debug UI consumed the event.
    DebugUi,
    /// Normal gameplay/editor dispatch.
    Gameplay,
}

/// Decide who owns a main-window keyboard event after the debug toggle.
/// Rebind capture is modal and wins over egui; egui wins once it consumed the
/// event; everything else reaches gameplay.
pub fn key_owner(rebind_capture: bool, debug_ui_consumed: bool) -> KeyOwner {
    if rebind_capture {
        KeyOwner::RebindCapture
    } else if debug_ui_consumed {
        KeyOwner::DebugUi
    } else {
        KeyOwner::Gameplay
    }
}

/// Stateful router shared by the native window event handlers.
#[derive(Debug, Clone)]
pub struct InputRouter {
    right: RightGesture,
    menu_requested: bool,
    menu_snapshot: Option<ContextSnapshot>,
}

impl Default for InputRouter {
    fn default() -> Self {
        Self::new()
    }
}

impl InputRouter {
    pub fn new() -> Self {
        Self {
            right: RightGesture::Idle,
            menu_requested: false,
            menu_snapshot: None,
        }
    }

    /// Offer a right-button press at `cursor` (physical window pixels).
    /// `click` is whether the `context_menu` action fired on this press edge in
    /// an active context; a press over a consuming UI surface is suppressed and
    /// clears any prior gesture state.
    pub fn right_press(&mut self, cursor: (f32, f32), over_ui: bool, click: bool) -> RightPress {
        if over_ui {
            self.right = RightGesture::Idle;
            RightPress::Suppressed
        } else {
            self.right = RightGesture::Pending {
                start: cursor,
                click,
            };
            RightPress::Pending
        }
    }

    /// Advance the right-button gesture with the current cursor position.
    pub fn right_move(&mut self, cursor: (f32, f32)) -> RightMove {
        match self.right {
            RightGesture::Idle => RightMove::Idle,
            RightGesture::Pending { start, .. } => {
                let dx = cursor.0 - start.0;
                let dy = cursor.1 - start.1;
                if dx * dx + dy * dy >= RIGHT_DRAG_THRESHOLD_PX * RIGHT_DRAG_THRESHOLD_PX {
                    self.right = RightGesture::Dragging;
                    RightMove::BeginDrag
                } else {
                    RightMove::Pending
                }
            }
            RightGesture::Dragging => RightMove::Dragging,
        }
    }

    /// Release the right button. A pending press that never crossed the drag
    /// threshold becomes a click only when the action map claimed it; an
    /// active drag ends without a click.
    pub fn right_release(&mut self) -> RightRelease {
        match std::mem::replace(&mut self.right, RightGesture::Idle) {
            RightGesture::Idle => RightRelease::None,
            RightGesture::Pending { click: true, .. } => RightRelease::Click,
            RightGesture::Pending { click: false, .. } => RightRelease::None,
            RightGesture::Dragging => RightRelease::EndDrag,
        }
    }

    pub fn right_dragging(&self) -> bool {
        matches!(self.right, RightGesture::Dragging)
    }

    pub fn right_pending(&self) -> bool {
        matches!(self.right, RightGesture::Pending { .. })
    }

    pub fn right_idle(&self) -> bool {
        matches!(self.right, RightGesture::Idle)
    }

    /// Focus loss or modal transition: cancel any in-flight gesture without
    /// emitting a click. Held controls in the input map are cleared separately.
    pub fn focus_lost(&mut self) {
        self.right = RightGesture::Idle;
    }

    /// Whether an overlay currently requested the `menu` context. Even when a
    /// custom map has no `menu` context, the request still gates gameplay.
    pub fn menu_context_requested(&self) -> bool {
        self.menu_requested
    }

    /// Push or pop the `menu` context to match whether an overlay surface is
    /// active. The previous enabled-context set is captured on push and
    /// restored exactly on pop; redundant calls do nothing. Returns true when
    /// the resolver's active context set was recomputed.
    pub fn sync_menu_context(&mut self, map: &mut InputMapStore, active: bool) -> bool {
        if self.menu_requested == active {
            return false;
        }
        self.menu_requested = active;
        if active {
            let snapshot = map.push_contexts();
            if map.enable_context(MENU_CONTEXT).is_ok() {
                self.menu_snapshot = Some(snapshot);
                map.apply_context_changes()
            } else {
                // A custom map without a menu context keeps only the base
                // context set; pointer gating still uses the request flag.
                self.menu_snapshot = None;
                false
            }
        } else if let Some(snapshot) = self.menu_snapshot.take() {
            if map.pop_contexts(&snapshot).is_ok() {
                map.apply_context_changes()
            } else {
                false
            }
        } else {
            false
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::path::PathBuf;

    const ROUTER_MAP: &str = r#"{
      "format": "oncraft.input-map",
      "version": 4,
      "contexts": [
        {"id": "gameplay", "priority": 100, "enabledByDefault": true},
        {"id": "menu", "priority": 200, "enabledByDefault": false}
      ],
      "actions": [
        {"id": "context_menu", "bindings": [
          {"context": "gameplay", "device": "mouseButton", "name": "Right"}
        ]},
        {"id": "interact", "bindings": [
          {"context": "gameplay", "device": "key", "code": "Enter"}
        ]},
        {"id": "select", "bindings": [
          {"context": "gameplay", "device": "mouseButton", "name": "Left"}
        ]},
        {"id": "ui_accept", "bindings": [
          {"context": "menu", "device": "key", "code": "Enter"}
        ]}
      ]
    }"#;

    fn temp_store(tag: &str, json: &str) -> InputMapStore {
        let path: PathBuf = std::env::temp_dir().join(format!(
            "oncraft-input-router-{}-{tag}.json",
            std::process::id()
        ));
        std::fs::write(&path, json).expect("write temp input map");
        let store = InputMapStore::new(Some(path.clone()));
        let _ = std::fs::remove_file(path);
        store
    }

    fn ui_over_window() -> UiPointerState {
        UiPointerState {
            consumes_press: true,
            consumes_wheel: false,
            over_window: true,
            modal: false,
        }
    }

    fn ui_scrollable_window() -> UiPointerState {
        UiPointerState {
            consumes_press: true,
            consumes_wheel: true,
            over_window: true,
            modal: false,
        }
    }

    #[test]
    fn primary_press_priority_is_ui_then_gizmo_then_pick_then_hud() {
        assert_eq!(
            InputLayer::Ui,
            route_primary_press(PrimaryHit {
                ui_consumes_press: true,
                gizmo_hit: true,
                scene_pick_hit: true,
            }),
            "a UI hit must never leak to gizmo or picking"
        );
        assert_eq!(
            InputLayer::Ui,
            route_primary_press(PrimaryHit {
                ui_consumes_press: true,
                ..PrimaryHit::default()
            })
        );
        assert_eq!(
            InputLayer::Gizmo,
            route_primary_press(PrimaryHit {
                ui_consumes_press: false,
                gizmo_hit: true,
                scene_pick_hit: true,
            })
        );
        assert_eq!(
            InputLayer::ScenePick,
            route_primary_press(PrimaryHit {
                ui_consumes_press: false,
                gizmo_hit: false,
                scene_pick_hit: true,
            })
        );
        assert_eq!(InputLayer::Hud, route_primary_press(PrimaryHit::default()));
    }

    #[test]
    fn wheel_over_scrollable_ui_does_not_reach_camera_zoom() {
        assert_eq!(InputLayer::Ui, route_wheel(ui_scrollable_window()));
        assert_eq!(
            InputLayer::Ui,
            route_wheel(UiPointerState {
                consumes_press: true,
                consumes_wheel: true,
                over_window: false,
                modal: true,
            }),
            "a modal consumes the wheel across the viewport"
        );
        assert_eq!(
            InputLayer::Camera,
            route_wheel(ui_over_window()),
            "over a non-scrollable panel the wheel still zooms"
        );
        assert_eq!(InputLayer::Camera, route_wheel(UiPointerState::default()));
    }

    #[test]
    fn right_press_released_below_threshold_is_a_context_menu_click() {
        let mut router = InputRouter::new();
        assert_eq!(
            RightPress::Pending,
            router.right_press((10.0, 10.0), false, true)
        );
        assert!(router.right_pending());
        assert_eq!(
            RightMove::Pending,
            router.right_move((
                10.0 + RIGHT_DRAG_THRESHOLD_PX * 0.5,
                10.0 + RIGHT_DRAG_THRESHOLD_PX * 0.5,
            ))
        );
        assert_eq!(RightRelease::Click, router.right_release());
        assert!(router.right_idle());
        assert_eq!(RightRelease::None, router.right_release());
    }

    #[test]
    fn right_click_without_an_active_context_menu_action_is_ignored() {
        let mut router = InputRouter::new();
        assert_eq!(
            RightPress::Pending,
            router.right_press((10.0, 10.0), false, false)
        );
        assert_eq!(RightMove::Pending, router.right_move((12.0, 10.0)));
        assert_eq!(RightRelease::None, router.right_release());
        assert!(router.right_idle());
    }

    #[test]
    fn right_drag_crossing_threshold_is_orbit_and_not_a_click() {
        let mut router = InputRouter::new();
        assert_eq!(
            RightPress::Pending,
            router.right_press((10.0, 10.0), false, true)
        );
        assert_eq!(
            RightMove::BeginDrag,
            router.right_move((10.0 + RIGHT_DRAG_THRESHOLD_PX, 10.0))
        );
        assert!(router.right_dragging());
        assert_eq!(RightMove::Dragging, router.right_move((60.0, 30.0)));
        assert_eq!(RightRelease::EndDrag, router.right_release());
        assert!(router.right_idle());
    }

    #[test]
    fn right_press_over_ui_is_suppressed_and_never_drags_or_clicks() {
        let mut router = InputRouter::new();
        assert_eq!(
            RightPress::Suppressed,
            router.right_press((10.0, 10.0), true, true)
        );
        assert!(router.right_idle());
        assert_eq!(RightMove::Idle, router.right_move((200.0, 200.0)));
        assert_eq!(RightRelease::None, router.right_release());
    }

    #[test]
    fn focus_loss_cancels_gesture_and_pending_click() {
        let mut router = InputRouter::new();
        assert_eq!(
            RightPress::Pending,
            router.right_press((4.0, 4.0), false, true)
        );
        assert_eq!(RightMove::Pending, router.right_move((5.0, 4.0)));
        router.focus_lost();
        assert!(router.right_idle());
        assert_eq!(RightRelease::None, router.right_release());
    }

    #[test]
    fn focus_loss_clears_held_actions_in_the_input_map() {
        let mut store = temp_store("focus", ROUTER_MAP);
        let mut router = InputRouter::new();
        assert!(store.on_mouse_button("Left", true));
        assert!(store.resolver().action("select").expect("select").is_down);
        let click = store
            .resolver()
            .action("context_menu")
            .is_some_and(|action| action.was_pressed);
        assert_eq!(
            RightPress::Pending,
            router.right_press((4.0, 4.0), false, click)
        );
        store.clear_held();
        router.focus_lost();
        let select = store.resolver().action("select").expect("select");
        assert!(!select.is_down);
        assert!(router.right_idle());
        assert_eq!(RightRelease::None, router.right_release());
    }

    #[test]
    fn higher_priority_context_owns_right_and_suppresses_context_menu_click() {
        let map = r#"{
          "format": "oncraft.input-map",
          "version": 4,
          "contexts": [
            {"id": "gameplay", "priority": 100, "enabledByDefault": true},
            {"id": "menu", "priority": 200, "enabledByDefault": false}
          ],
          "actions": [
            {"id": "context_menu", "bindings": [
              {"context": "gameplay", "device": "mouseButton", "name": "Right"}
            ]},
            {"id": "ui_cancel", "bindings": [
              {"context": "menu", "device": "mouseButton", "name": "Right"}
            ]}
          ]
        }"#;
        let mut store = temp_store("right-owner", map);
        let mut router = InputRouter::new();
        assert!(router.sync_menu_context(&mut store, true));

        assert!(store.on_mouse_button("Right", true));
        let context_click = store
            .resolver()
            .action("context_menu")
            .is_some_and(|action| action.was_pressed);
        assert!(
            !context_click,
            "higher-priority menu context consumes Right from gameplay"
        );
        assert!(
            store
                .resolver()
                .action("ui_cancel")
                .expect("ui_cancel")
                .was_pressed
        );
        assert_eq!(
            RightPress::Pending,
            router.right_press((8.0, 8.0), false, context_click)
        );
        assert!(store.on_mouse_button("Right", false));
        assert_eq!(RightRelease::None, router.right_release());
    }

    #[test]
    fn context_push_and_pop_switch_action_ownership() {
        let mut store = temp_store("context", ROUTER_MAP);
        let mut router = InputRouter::new();

        // Gameplay owns Enter while the menu context is disabled.
        assert!(store.on_key("Enter", true));
        assert!(
            store
                .resolver()
                .action("interact")
                .expect("interact")
                .was_pressed
        );
        assert!(
            !store
                .resolver()
                .action("ui_accept")
                .expect("ui_accept")
                .is_down
        );

        // Pushing the menu context clears stale edges and transfers Enter to
        // the higher-priority menu action as a fresh press.
        assert!(router.sync_menu_context(&mut store, true));
        assert!(router.menu_context_requested());
        assert!(store.is_context_enabled(MENU_CONTEXT).expect("menu"));
        let interact = store.resolver().action("interact").expect("interact");
        assert!(!interact.is_down);
        assert!(!interact.was_pressed);
        let accept = store.resolver().action("ui_accept").expect("ui_accept");
        assert!(accept.is_down);
        assert!(accept.was_pressed);
        // Redundant sync is a no-op.
        assert!(!router.sync_menu_context(&mut store, true));

        // Popping restores the previous context set and gameplay ownership.
        assert!(router.sync_menu_context(&mut store, false));
        assert!(!router.menu_context_requested());
        assert!(!store.is_context_enabled(MENU_CONTEXT).expect("menu"));
        let interact = store.resolver().action("interact").expect("interact");
        assert!(interact.is_down);
        assert!(interact.was_pressed);
        let accept = store.resolver().action("ui_accept").expect("ui_accept");
        assert!(!accept.is_down);
        assert!(!accept.was_pressed);
        assert_eq!(0.0, accept.value);
        assert!(!router.sync_menu_context(&mut store, false));
    }

    #[test]
    fn sync_menu_context_tolerates_maps_without_a_menu_context() {
        // A map that only has gameplay but still requests menu gating (for
        // example a minimal custom layout): pointer gating stays on while the
        // resolver keeps its existing contexts untouched.
        let plain = r#"{
          "format": "oncraft.input-map",
          "version": 4,
          "contexts": [{"id": "gameplay", "priority": 100, "enabledByDefault": true}],
          "actions": [{"id": "select", "bindings": [
            {"context": "gameplay", "device": "mouseButton", "name": "Left"}
          ]}]
        }"#;
        let mut store = temp_store("plain", plain);
        let mut router = InputRouter::new();
        assert!(!router.sync_menu_context(&mut store, true));
        assert!(router.menu_context_requested());
        assert!(store.is_context_enabled("gameplay").expect("gameplay"));
        assert!(store.is_context_enabled(MENU_CONTEXT).is_err());
        assert!(!router.sync_menu_context(&mut store, false));
        assert!(!router.menu_context_requested());
    }

    #[test]
    fn overlay_state_requests_menu_context_for_any_foreground_surface() {
        assert!(!OverlayState::default().menu_context_required());
        for state in [
            OverlayState {
                ui_modal: true,
                ..OverlayState::default()
            },
            OverlayState {
                context_menu: true,
                ..OverlayState::default()
            },
            OverlayState {
                ship_screen: true,
                ..OverlayState::default()
            },
            OverlayState {
                market_screen: true,
                ..OverlayState::default()
            },
            OverlayState {
                dialogue: true,
                ..OverlayState::default()
            },
        ] {
            assert!(state.menu_context_required(), "{state:?}");
        }
    }

    #[test]
    fn rebind_capture_and_egui_focus_suppress_gameplay_keys() {
        assert_eq!(
            KeyOwner::RebindCapture,
            key_owner(true, false),
            "rebind capture is modal"
        );
        assert_eq!(
            KeyOwner::RebindCapture,
            key_owner(true, true),
            "rebind capture wins over egui"
        );
        assert_eq!(KeyOwner::DebugUi, key_owner(false, true));
        assert_eq!(KeyOwner::Gameplay, key_owner(false, false));
    }
}
