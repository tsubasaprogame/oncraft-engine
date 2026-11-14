//! NOOP-бэкенд wgpu: проверяет API-путь без GPU-устройства.
//!
//! Это принципиально для хоста: по правилу проекта после сбоя `dxgmms2.sys`
//! создание D3D12 device здесь запрещено. NOOP не трогает драйвер, но
//! прогоняет wgpu-core validation: дескрипторы, пайплайны и WGSL.

use oncraft_wgpu_renderer::device::create_instance;
use oncraft_wgpu_renderer::NativeBackend;
use wgpu::{
    DeviceDescriptor, ExperimentalFeatures, Features, Instance, Limits, MemoryHints,
    RequestAdapterOptions, Trace,
};

fn noop_device() -> (Instance, wgpu::Adapter, wgpu::Device, wgpu::Queue) {
    let instance = create_instance(NativeBackend::Noop);
    let adapter = pollster::block_on(instance.request_adapter(&RequestAdapterOptions {
        power_preference: wgpu::PowerPreference::LowPower,
        compatible_surface: None,
        force_fallback_adapter: false,
        apply_limit_buckets: false,
    }))
    .expect("noop adapter");
    let (device, queue) = pollster::block_on(adapter.request_device(&DeviceDescriptor {
        label: Some("oncraft-noop-test"),
        required_features: Features::empty(),
        required_limits: Limits::default(),
        experimental_features: ExperimentalFeatures::disabled(),
        memory_hints: MemoryHints::Performance,
        trace: Trace::Off,
    }))
    .expect("noop device");
    (instance, adapter, device, queue)
}

#[test]
fn noop_adapter_and_device_are_created_without_a_gpu() {
    let (_instance, adapter, _device, _queue) = noop_device();
    let info = adapter.get_info();
    assert_eq!(wgpu::Backend::Noop, info.backend);
    assert!(
        adapter.features().is_empty() || !adapter.features().contains(Features::TIMESTAMP_QUERY)
    );
}
