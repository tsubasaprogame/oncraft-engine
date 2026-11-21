//! Lifecycle рендерера без GPU: границы, размеры, история, shutdown.
//!
//! Эти проверки специально не создают wgpu-устройство: они должны
//! выполняться на любом хосте, включая тот, где GPU-приёмка запрещена.

use oncraft_wgpu_renderer::{RenderError, RenderLifecycle};

#[test]
fn frames_in_flight_is_bounded() {
    assert!(RenderLifecycle::new(0, [100, 100]).is_err());
    assert!(RenderLifecycle::new(4, [100, 100]).is_err());
    for allowed in 1..=3 {
        assert!(
            RenderLifecycle::new(allowed, [100, 100]).is_ok(),
            "{allowed} frames in flight must be accepted"
        );
    }
}

#[test]
fn zero_size_is_rejected_at_creation_and_resize() {
    assert!(matches!(
        RenderLifecycle::new(2, [0, 100]),
        Err(RenderError::ZeroSize)
    ));
    let mut lifecycle = RenderLifecycle::new(2, [100, 100]).unwrap();
    assert!(matches!(
        lifecycle.resize(100, 0),
        Err(RenderError::ZeroSize)
    ));
    assert_eq!([100, 100], lifecycle.size(), "failed resize must not apply");
}

#[test]
fn resize_reports_whether_resources_must_be_rebuilt() {
    let mut lifecycle = RenderLifecycle::new(2, [100, 100]).unwrap();
    assert_eq!(Ok(false), lifecycle.resize(100, 100));
    assert_eq!(Ok(true), lifecycle.resize(200, 100));
    assert_eq!([200, 100], lifecycle.size());
}

#[test]
fn frame_index_is_monotonic_and_stops_after_shutdown() {
    let mut lifecycle = RenderLifecycle::new(2, [100, 100]).unwrap();
    assert_eq!(Ok(1), lifecycle.next_frame());
    assert_eq!(Ok(2), lifecycle.next_frame());

    assert!(lifecycle.shutdown(), "first shutdown takes effect");
    assert!(!lifecycle.shutdown(), "second shutdown is a no-op");
    assert!(matches!(lifecycle.next_frame(), Err(RenderError::Shutdown)));
}

#[test]
fn history_generation_changes_only_on_reset() {
    let mut lifecycle = RenderLifecycle::new(2, [100, 100]).unwrap();
    assert_eq!(0, lifecycle.history_generation());
    let _ = lifecycle.next_frame();
    assert_eq!(0, lifecycle.history_generation());
    assert_eq!(1, lifecycle.reset_history());
    assert_eq!(2, lifecycle.reset_history());
    assert_eq!(2, lifecycle.history_generation());
}
