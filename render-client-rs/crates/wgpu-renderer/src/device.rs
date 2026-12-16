//! Выбор backend-а и возможностей адаптера.
//!
//! ## Почему `Noop` здесь
//!
//! `wgpu` 30 поставляет CPU-бэкенд `NOOP`, который прогоняет валидацию
//! дескрипторов и WGSL, не создавая GPU-устройство. На этой машине после
//! сбоя `dxgmms2.sys` создание D3D12 device на хосте запрещено, поэтому
//! NOOP — единственный способ проверить рендерер end-to-end. В `auto`
//! он не выбирается никогда и в production-сборку не попадает
//! (`noop` включён только в dev-dependencies).

use std::collections::BTreeMap;
use std::path::PathBuf;

use oncraft_client_core::{BackendCapabilities, CullingMode, SubmissionMode};

/// Запрошенный бэкенд. `Noop` — только для тестов.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum NativeBackend {
    Auto,
    Dx12,
    Vulkan,
    Gl,
    Noop,
}

impl NativeBackend {
    /// Разобрать значение флага `--backend`.
    pub fn parse(value: &str) -> Option<Self> {
        match value {
            "auto" => Some(Self::Auto),
            "dx12" | "d3d12" => Some(Self::Dx12),
            "vulkan" | "vk" => Some(Self::Vulkan),
            "gl" | "gles" | "opengl" => Some(Self::Gl),
            "noop" => Some(Self::Noop),
            _ => None,
        }
    }

    pub fn wgpu_backends(self) -> wgpu::Backends {
        match self {
            Self::Auto => wgpu::Backends::PRIMARY | wgpu::Backends::SECONDARY,
            Self::Dx12 => wgpu::Backends::DX12,
            Self::Vulkan => wgpu::Backends::VULKAN,
            Self::Gl => wgpu::Backends::GL,
            Self::Noop => wgpu::Backends::NOOP,
        }
    }

    pub fn name(self) -> &'static str {
        match self {
            Self::Auto => "auto",
            Self::Dx12 => "dx12",
            Self::Vulkan => "vulkan",
            Self::Gl => "gl",
            Self::Noop => "noop",
        }
    }

    /// Какой backend должен выбраться при явном запросе.
    ///
    /// `Auto` не имеет ожидания: любой доступный backend — это не fallback.
    pub fn expected_backend(self) -> Option<wgpu::Backend> {
        match self {
            Self::Auto => None,
            Self::Dx12 => Some(wgpu::Backend::Dx12),
            Self::Vulkan => Some(wgpu::Backend::Vulkan),
            Self::Gl => Some(wgpu::Backend::Gl),
            Self::Noop => Some(wgpu::Backend::Noop),
        }
    }
}

/// Что реально выбрал wgpu и был ли это fallback.
///
/// Запрошенный DX12 не должен молча оказаться OpenGL: отчёт обязан
/// содержать фактический backend и причину расхождения. `Auto` fallback не
/// считается: порядок предпочтений задан самим wgpu.
#[derive(Debug, Clone, PartialEq)]
pub struct BackendSelection {
    pub requested: NativeBackend,
    pub actual: wgpu::Backend,
    pub fallback_reason: Option<String>,
}

impl BackendSelection {
    pub fn new(requested: NativeBackend, actual: wgpu::Backend) -> Self {
        let fallback_reason = requested
            .expected_backend()
            .filter(|expected| *expected != actual)
            .map(|_| {
                format!(
                    "requested {} but wgpu selected {}",
                    requested.name(),
                    backend_name(actual)
                )
            });
        Self {
            requested,
            actual,
            fallback_reason,
        }
    }

    pub fn fallback_used(&self) -> bool {
        self.fallback_reason.is_some()
    }

    pub fn actual_name(&self) -> &'static str {
        backend_name(self.actual)
    }
}

/// Стабильное имя backend-а для отчётов, не зависящее от Debug-формата wgpu.
pub fn backend_name(backend: wgpu::Backend) -> &'static str {
    match backend {
        wgpu::Backend::Dx12 => "dx12",
        wgpu::Backend::Vulkan => "vulkan",
        wgpu::Backend::Gl => "gl",
        wgpu::Backend::Noop => "noop",
        _ => "unknown",
    }
}

/// Sky pass used when a frame does not carry a terrain atmosphere.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub enum SkyMode {
    /// Layered space sky (`sky.wgsl` plus the PNG atlases); original default.
    #[default]
    Space,
    /// Analytic outdoor atmosphere sky (`atmosphere.wgsl`, no textures).
    Atmosphere,
}

impl SkyMode {
    pub fn parse(value: &str) -> Option<Self> {
        match value {
            "space" => Some(Self::Space),
            "atmosphere" | "outdoor" => Some(Self::Atmosphere),
            _ => None,
        }
    }
}

/// Параметры создания рендерера.
#[derive(Debug, Clone, PartialEq)]
pub struct RendererOptions {
    pub requested_backend: NativeBackend,
    pub power_preference: wgpu::PowerPreference,
    pub culling: CullingMode,
    pub submission: SubmissionMode,
    pub frames_in_flight: u32,
    pub vsync: bool,
    /// Запросить программный fallback-адаптер (WARP для DX12).
    ///
    /// Нужен приёмке в Windows Sandbox с `<VGpu>Disable</VGpu>`: физического
    /// D3D12-адаптера там нет, а WARP проверяет те же пайплайны и WGSL.
    pub force_fallback_adapter: bool,
    /// Каталог с моделями (`.../models`), где лежит `habitable/`.
    /// `None` — только процедурные сферы.
    pub model_dir: Option<PathBuf>,
    /// Каталог с PNG-атласами слоистого неба (`.../render/layered`).
    /// `None` — плейсхолдеры: палитра неба без туманностей и звёзд.
    pub sky_dir: Option<PathBuf>,
    /// Sky pass used unless the frame supplies a terrain atmosphere.
    pub sky_mode: SkyMode,
}

impl Default for RendererOptions {
    fn default() -> Self {
        Self {
            requested_backend: NativeBackend::Auto,
            power_preference: wgpu::PowerPreference::HighPerformance,
            culling: CullingMode::Cpu,
            submission: SubmissionMode::Instanced,
            frames_in_flight: 2,
            vsync: true,
            force_fallback_adapter: false,
            model_dir: None,
            sky_dir: None,
            sky_mode: SkyMode::Space,
        }
    }
}

impl RendererOptions {
    pub fn headless_for_tests() -> Self {
        Self {
            requested_backend: NativeBackend::Noop,
            power_preference: wgpu::PowerPreference::LowPower,
            ..Self::default()
        }
    }
}

/// Что адаптер умеет на самом деле.
#[derive(Debug, Clone, PartialEq)]
pub struct AdapterChoice {
    pub backend: wgpu::Backend,
    pub name: String,
    pub device_type: wgpu::DeviceType,
    pub vendor: u32,
    pub device: u32,
    pub driver: String,
    pub capabilities: BackendCapabilities,
}

impl AdapterChoice {
    pub fn from_adapter(adapter: &wgpu::Adapter) -> Self {
        let info = adapter.get_info();
        Self {
            backend: info.backend,
            name: info.name,
            device_type: info.device_type,
            vendor: info.vendor,
            device: info.device,
            driver: info.driver,
            capabilities: capabilities_from(adapter),
        }
    }
}

/// Создать wgpu-instance под запрошенный бэкенд.
///
/// NOOP выключен в wgpu по умолчанию намеренно: без явного enable он не
/// создаёт адаптер. Здесь он включается только когда запрошен явно, и его
/// фичи сужаются до пустого набора — тестовый адаптер не должен выглядеть
/// всесильным.
pub fn create_instance(backend: NativeBackend) -> wgpu::Instance {
    let mut descriptor = wgpu::InstanceDescriptor::new_without_display_handle();
    descriptor.backends = backend.wgpu_backends();
    if backend == NativeBackend::Noop {
        descriptor.backend_options.noop = wgpu::NoopBackendOptions {
            // NOOP defaults to `Limits::unlimited()` (alignment 1), which
            // trips wgpu-core's indirect-draw validation. Use the same default
            // limits as a native device so indirect probes validate realistically.
            limits: Some(wgpu::Limits::default()),
            features: Some(wgpu::Features::empty()),
            ..wgpu::NoopBackendOptions::enabled()
        };
    }
    wgpu::Instance::new(descriptor)
}

/// Возможности, выведенные из downlevel-флагов и фич адаптера.
///
/// Ничего не запрашивается «на всякий случай»: флаг true означает, что
/// конкретный путь действительно доступен. `occlusion` остаётся false до
/// появления проверенного HZB-пути — обещать его заранее нельзя.
pub fn capabilities_from(adapter: &wgpu::Adapter) -> BackendCapabilities {
    let downlevel = adapter.get_downlevel_capabilities();
    let features = adapter.features();
    BackendCapabilities {
        instancing: true,
        compute_culling: downlevel
            .flags
            .contains(wgpu::DownlevelFlags::COMPUTE_SHADERS),
        indirect_drawing: downlevel
            .flags
            .contains(wgpu::DownlevelFlags::INDIRECT_EXECUTION),
        // Encoder-level per-pass markers need both features. Advertising only
        // TIMESTAMP_QUERY would claim a capability the renderer cannot use.
        gpu_timestamps: features.contains(crate::gpu_timing::REQUIRED_TIMESTAMP_FEATURES),
        occlusion: false,
        features: BTreeMap::new(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_documented_backend_names() {
        assert_eq!(Some(NativeBackend::Auto), NativeBackend::parse("auto"));
        assert_eq!(Some(NativeBackend::Dx12), NativeBackend::parse("dx12"));
        assert_eq!(Some(NativeBackend::Vulkan), NativeBackend::parse("vk"));
        assert_eq!(Some(NativeBackend::Gl), NativeBackend::parse("opengl"));
        assert_eq!(Some(NativeBackend::Noop), NativeBackend::parse("noop"));
        assert_eq!(None, NativeBackend::parse("metal"));
    }

    #[test]
    fn parses_sky_modes_and_defaults_to_space() {
        assert_eq!(Some(SkyMode::Space), SkyMode::parse("space"));
        assert_eq!(Some(SkyMode::Atmosphere), SkyMode::parse("atmosphere"));
        assert_eq!(Some(SkyMode::Atmosphere), SkyMode::parse("outdoor"));
        assert_eq!(None, SkyMode::parse("nebula"));
        assert_eq!(SkyMode::Space, RendererOptions::default().sky_mode);
    }

    #[test]
    fn auto_covers_primary_and_secondary() {
        let backends = NativeBackend::Auto.wgpu_backends();
        assert!(backends.contains(wgpu::Backends::DX12));
        assert!(backends.contains(wgpu::Backends::VULKAN));
        assert!(backends.contains(wgpu::Backends::GL));
        assert!(!backends.contains(wgpu::Backends::NOOP));
    }

    #[test]
    fn forcing_a_backend_never_widens_the_mask() {
        assert_eq!(wgpu::Backends::DX12, NativeBackend::Dx12.wgpu_backends());
        assert_eq!(wgpu::Backends::NOOP, NativeBackend::Noop.wgpu_backends());
    }

    #[test]
    fn defaults_are_the_conservative_path() {
        let options = RendererOptions::default();
        assert_eq!(CullingMode::Cpu, options.culling);
        assert_eq!(SubmissionMode::Instanced, options.submission);
        assert_eq!(2, options.frames_in_flight);
        assert!(options.vsync);
        assert!(!options.force_fallback_adapter);
    }

    #[test]
    fn auto_selection_is_not_a_fallback() {
        let selection = BackendSelection::new(NativeBackend::Auto, wgpu::Backend::Gl);
        assert!(!selection.fallback_used());
        assert_eq!("gl", selection.actual_name());
    }

    #[test]
    fn matching_forced_backend_is_not_a_fallback() {
        let selection = BackendSelection::new(NativeBackend::Dx12, wgpu::Backend::Dx12);
        assert!(!selection.fallback_used());
        assert_eq!("dx12", selection.actual_name());
    }

    #[test]
    fn forced_backend_mismatch_records_the_reason() {
        let selection = BackendSelection::new(NativeBackend::Vulkan, wgpu::Backend::Gl);
        assert!(selection.fallback_used());
        let reason = selection.fallback_reason.expect("reason is recorded");
        assert!(reason.contains("vulkan"), "{reason}");
        assert!(reason.contains("gl"), "{reason}");
    }

    #[test]
    fn backend_names_are_report_stable() {
        assert_eq!("dx12", backend_name(wgpu::Backend::Dx12));
        assert_eq!("vulkan", backend_name(wgpu::Backend::Vulkan));
        assert_eq!("gl", backend_name(wgpu::Backend::Gl));
        assert_eq!("noop", backend_name(wgpu::Backend::Noop));
    }
}
