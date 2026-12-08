//! Ошибки рендерера.
//!
//! ## Почему отдельный тип, а не `wgpu::SurfaceError`
//!
//! `wgpu` сообщает об ошибках на разных уровнях: запрос адаптера, запрос
//! устройства, создание surface, получение кадра. Клиенту нужен один тип,
//! по которому видно, можно ли продолжать кадр или нужно пересоздавать
//! ресурсы. Ноль вместо ошибки здесь недопустим: чёрный кадр без причины
//! дороже падения с сообщением.

use std::fmt;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum RenderError {
    /// Ни один адаптер не подошёл под запрошенный бэкенд.
    NoAdapter(String),
    /// Устройство не создано: не хватает возможностей или лимитов.
    RequestDevice(String),
    /// Surface не создан для этого окна.
    CreateSurface(String),
    /// Surface потерян: нужно пересоздать surface и настроить заново.
    SurfaceLost,
    /// Surface устарел: достаточно повторить `configure`.
    SurfaceOutdated,
    /// Кадр не получен вовремя; кадр пропускается.
    SurfaceTimeout,
    /// Окно скрыто или свёрнуто; кадр пропускается.
    Occluded,
    /// Ошибка валидации, перехваченная error scope.
    Validation(String),
    /// Устройство потеряно; нужен полный перезапуск рендерера.
    DeviceLost(String),
    /// Память GPU кончилась.
    OutOfMemory,
    /// Нулевой размер цели: рисовать некуда.
    ZeroSize,
    /// Некорректное число кадров в полёте (допустимо 1..=3).
    InvalidFramesInFlight(u32),
    /// Шрифт или атлас текста не построились.
    Text(String),
    /// Фоновое изображение экрана не загрузилось.
    Background(String),
    /// Рендерер уже остановлен.
    Shutdown,
}

impl fmt::Display for RenderError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::NoAdapter(detail) => write!(f, "no suitable adapter: {detail}"),
            Self::RequestDevice(detail) => write!(f, "cannot create device: {detail}"),
            Self::CreateSurface(detail) => write!(f, "cannot create surface: {detail}"),
            Self::SurfaceLost => write!(f, "surface lost"),
            Self::SurfaceOutdated => write!(f, "surface is outdated"),
            Self::SurfaceTimeout => write!(f, "surface acquisition timed out"),
            Self::Occluded => write!(f, "window is occluded"),
            Self::Validation(detail) => write!(f, "validation error: {detail}"),
            Self::DeviceLost(detail) => write!(f, "device lost: {detail}"),
            Self::OutOfMemory => write!(f, "out of GPU memory"),
            Self::ZeroSize => write!(f, "render target has zero size"),
            Self::InvalidFramesInFlight(value) => {
                write!(f, "frames in flight must be 1..=3, got {value}")
            }
            Self::Text(detail) => write!(f, "text atlas failed: {detail}"),
            Self::Background(detail) => write!(f, "background image failed: {detail}"),
            Self::Shutdown => write!(f, "renderer is shut down"),
        }
    }
}

impl std::error::Error for RenderError {}

/// Можно ли продолжать после ошибки, пересоздав только surface.
pub fn is_surface_recoverable(error: &RenderError) -> bool {
    matches!(
        error,
        RenderError::SurfaceLost | RenderError::SurfaceOutdated | RenderError::SurfaceTimeout
    )
}

impl From<wgpu::RequestAdapterError> for RenderError {
    fn from(error: wgpu::RequestAdapterError) -> Self {
        Self::NoAdapter(error.to_string())
    }
}

impl From<wgpu::RequestDeviceError> for RenderError {
    fn from(error: wgpu::RequestDeviceError) -> Self {
        Self::RequestDevice(error.to_string())
    }
}

impl From<wgpu::CreateSurfaceError> for RenderError {
    fn from(error: wgpu::CreateSurfaceError) -> Self {
        Self::CreateSurface(error.to_string())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn surface_errors_are_reported_as_recoverable() {
        assert!(is_surface_recoverable(&RenderError::SurfaceLost));
        assert!(is_surface_recoverable(&RenderError::SurfaceOutdated));
        assert!(is_surface_recoverable(&RenderError::SurfaceTimeout));
        assert!(!is_surface_recoverable(&RenderError::OutOfMemory));
        assert!(!is_surface_recoverable(&RenderError::DeviceLost(
            "reset".to_string()
        )));
    }

    #[test]
    fn messages_name_the_actual_problem() {
        assert_eq!(
            "render target has zero size",
            RenderError::ZeroSize.to_string()
        );
        assert_eq!(
            "frames in flight must be 1..=3, got 0",
            RenderError::InvalidFramesInFlight(0).to_string()
        );
    }
}
