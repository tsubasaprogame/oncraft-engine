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
        descriptor.backend_options.noop = wgpu::NoopBackendOptions::enabled();
        descriptor.backend_options.noop.features = Some(wgpu::Features::empty());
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
        gpu_timestamps: features.contains(wgpu::Features::TIMESTAMP_QUERY),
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
}
