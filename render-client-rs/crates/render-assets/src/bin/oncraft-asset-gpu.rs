//! Небольшой caller-driven инструмент для OCPK-паков и GPU-residency.
//!
//! Это не рендерер и не daemon: `--once` (по умолчанию) печатает индекс,
//! `--load` загружает выбранные id через [`GpuAssetCache`], `--watch`/`--poll`
//! делают ровно N ручных poll'ов [`PackWatcher`] и печатают swap/retirement.
//! Фоновых потоков, sleep и wall clock нет.

use std::fmt::Write as _;
use std::path::{Path, PathBuf};
use std::process::ExitCode;
use std::time::Duration;

use oncraft_asset::{AssetId, AssetKind, AssetStore, PackWatcher, SwapReport};
use oncraft_render_assets::{
    is_ktx2, parse_ktx2, GpuAssetCache, ResidencyPollOutcome, ResidencyStats, ResidencyWatchStats,
    ResidencyWatcher, DEFAULT_RESIDENCY_BUDGET,
};

const USAGE: &str = "\
oncraft-asset-gpu — inspect an OCPK pack and exercise GPU residency

USAGE:
    oncraft-asset-gpu <pack.ocpk> [OPTIONS]

OPTIONS:
    --load <id>...     Upload the given entries through GpuAssetCache and print stats
    --textures         Inspect TEXTURE payloads: KTX2 format/mips/layers/faces or PNG
    --watch            Run one caller-driven PackWatcher poll after priming
    --poll <N>         Run exactly N caller-driven polls (implies --watch)
    --budget <BYTES>   GPU residency budget in bytes (default: 268435456)
    --interval-ms <MS> Watcher interval hint; poll never sleeps (default: 500)
    --once             Inspect only (default; never starts a loop)
    --list             Print the pack index (default)
    -h, --help         Print this help

The tool always lists the index first. --load and --watch may be combined;
loaded leases are released before watching so retirement reports only resources
that are actually still resident. Nothing here is wired into the renderer.
";

const DEFAULT_INTERVAL_MS: u64 = 500;

#[derive(Debug)]
struct Options {
    path: PathBuf,
    load: Vec<String>,
    textures: bool,
    watch: bool,
    polls: u64,
    budget: u64,
    interval_ms: u64,
}

impl Default for Options {
    fn default() -> Self {
        Self {
            path: PathBuf::new(),
            load: Vec::new(),
            textures: false,
            watch: false,
            polls: 1,
            budget: DEFAULT_RESIDENCY_BUDGET,
            interval_ms: DEFAULT_INTERVAL_MS,
        }
    }
}

fn main() -> ExitCode {
    match run(std::env::args().skip(1)) {
        Ok(()) => ExitCode::SUCCESS,
        Err(message) => {
            eprintln!("oncraft-asset-gpu: {message}");
            ExitCode::FAILURE
        }
    }
}

fn run(args: impl Iterator<Item = String>) -> Result<(), String> {
    let Some(options) = parse_args(args)? else {
        print!("{USAGE}");
        return Ok(());
    };

    let mut store = AssetStore::open_file_with_budget(&options.path, options.budget)
        .map_err(|error| format!("cannot open '{}': {error}", options.path.display()))?;
    print_entries(&options.path, &store);
    if options.textures {
        print_texture_summaries(&mut store);
    }

    let needs_gpu = !options.load.is_empty() || options.watch;
    if !needs_gpu {
        return Ok(());
    }

    let (device, queue, backend) =
        open_device().ok_or_else(|| "no wgpu adapter (real or NOOP) is available".to_string())?;
    println!("device: {backend}");
    let mut cache = GpuAssetCache::new(&device, &queue, options.budget);

    if !options.load.is_empty() {
        load_entries(&mut cache, &mut store, &options.load)?;
    }

    if options.watch {
        watch_pack(&mut cache, &mut store, &options)?;
    }

    let _ = device.poll(wgpu::PollType::wait_indefinitely());
    Ok(())
}

fn parse_args(mut args: impl Iterator<Item = String>) -> Result<Option<Options>, String> {
    let mut options = Options::default();
    let mut path = None;
    let mut collecting_load = false;
    let mut saw_load = false;

    while let Some(arg) = args.next() {
        if arg == "-h" || arg == "--help" {
            return Ok(None);
        }
        if let Some(flag) = arg.strip_prefix("--") {
            collecting_load = false;
            match flag {
                "load" => {
                    saw_load = true;
                    collecting_load = true;
                }
                "watch" => options.watch = true,
                "textures" => options.textures = true,
                "poll" => {
                    let value = args
                        .next()
                        .ok_or_else(|| "--poll requires a count".to_string())?;
                    let polls = parse_u64(&value, "--poll")?;
                    if polls == 0 {
                        return Err("--poll must be at least 1".to_string());
                    }
                    options.watch = true;
                    options.polls = polls;
                }
                "budget" => {
                    let value = args
                        .next()
                        .ok_or_else(|| "--budget requires a byte count".to_string())?;
                    options.budget = parse_u64(&value, "--budget")?;
                }
                "interval-ms" => {
                    let value = args
                        .next()
                        .ok_or_else(|| "--interval-ms requires milliseconds".to_string())?;
                    options.interval_ms = parse_u64(&value, "--interval-ms")?;
                }
                "once" | "list" => {}
                _ => return Err(format!("unknown option --{flag}")),
            }
        } else if collecting_load {
            options.load.push(arg);
        } else if path.is_none() {
            path = Some(PathBuf::from(arg));
        } else {
            return Err(format!("unexpected argument '{arg}'"));
        }
    }

    if saw_load && options.load.is_empty() {
        return Err("--load needs at least one asset id".to_string());
    }
    let Some(path) = path else {
        return Err(format!("missing OCPK path\n\n{USAGE}"));
    };
    options.path = path;
    Ok(Some(options))
}

fn parse_u64(value: &str, flag: &str) -> Result<u64, String> {
    value
        .parse::<u64>()
        .map_err(|_| format!("{flag} expects a non-negative integer, got '{value}'"))
}

fn print_entries(path: &Path, store: &AssetStore) {
    println!(
        "pack: {} entries={} resident_bytes={}",
        path.display(),
        store.entries().len(),
        store.resident_bytes()
    );
    println!("{:<28} {:<8} {:>10}  SHA-256", "ID", "KIND", "SIZE");
    for entry in store.entries() {
        println!(
            "{:<28} {:<8} {:>10}  {}",
            entry.id(),
            entry.kind().as_str(),
            entry.byte_length(),
            entry.sha256_hex()
        );
    }
}

/// Инспекция texture payload'ов по магии: KTX2 разбирается, PNG помечается
/// без декодирования. Ошибки по одному ассету не прерывают обход.
fn print_texture_summaries(store: &mut AssetStore) {
    let ids: Vec<String> = store
        .entries()
        .iter()
        .filter(|entry| entry.kind() == AssetKind::Texture)
        .map(|entry| entry.id().to_owned())
        .collect();
    println!("textures: {} payload(s)", ids.len());
    for text in ids {
        let id = match AssetId::new(&text) {
            Ok(id) => id,
            Err(error) => {
                eprintln!("texture {text}: invalid id: {error}");
                continue;
            }
        };
        let handle = match store.load(&id) {
            Ok(handle) => handle,
            Err(error) => {
                eprintln!("texture {text}: {error}");
                continue;
            }
        };
        let summary = match store.get_bytes(handle.clone()) {
            Ok(bytes) if is_ktx2(bytes) => match parse_ktx2(bytes) {
                Ok(texture) => format!(
                    "KTX2 format={} ({:?}) {}x{} mips={} layers={} faces={} compressed={}",
                    texture.format.name(),
                    texture.format.wgpu_format(),
                    texture.width,
                    texture.height,
                    texture.mip_levels(),
                    texture.layers,
                    texture.faces,
                    texture.is_compressed()
                ),
                Err(error) => format!("KTX2 invalid: {error}"),
            },
            Ok([0x89, b'P', b'N', b'G', ..]) => "PNG".to_string(),
            Ok(_) => "unknown texture payload".to_string(),
            Err(error) => format!("read error: {error}"),
        };
        println!("  {:<28} {summary}", text);
        if let Err(error) = store.release(handle) {
            eprintln!("texture {text}: release: {error}");
        }
    }
}

fn load_entries(
    cache: &mut GpuAssetCache,
    store: &mut AssetStore,
    ids: &[String],
) -> Result<(), String> {
    let mut residents = Vec::with_capacity(ids.len());
    let mut failures = 0usize;
    for text in ids {
        let id = AssetId::new(text).map_err(|error| format!("invalid id '{text}': {error}"))?;
        let handle = match store.load(&id) {
            Ok(handle) => handle,
            Err(error) => {
                eprintln!("load {text}: {error}");
                failures += 1;
                continue;
            }
        };
        match cache.acquire(store, &handle) {
            Ok(resident) => {
                let texture_detail = resident
                    .resource()
                    .as_texture()
                    .map(|texture| {
                        format!(
                            " format={:?} mips={} layers={} faces={}",
                            texture.format, texture.mip_levels, texture.layers, texture.faces
                        )
                    })
                    .unwrap_or_default();
                println!(
                    "loaded {:<28} kind={:<8} generation={} bytes={}{}",
                    resident.id(),
                    match resident.kind() {
                        oncraft_render_assets::ResidencyKind::Texture => "TEXTURE",
                        oncraft_render_assets::ResidencyKind::Buffer => "BUFFER",
                    },
                    resident.generation(),
                    resident.bytes(),
                    texture_detail
                );
                residents.push(resident);
            }
            Err(error) => {
                eprintln!("acquire {text}: {error}");
                failures += 1;
            }
        }
    }
    print_cache_stats("cache after upload", &cache.stats());
    for resident in residents {
        if let Err(error) = cache.release(resident) {
            eprintln!("release: {error}");
            failures += 1;
        }
    }
    print_cache_stats("cache after release", &cache.stats());
    if failures > 0 {
        return Err(format!("{failures} asset operation(s) failed"));
    }
    Ok(())
}

fn watch_pack(
    cache: &mut GpuAssetCache,
    store: &mut AssetStore,
    options: &Options,
) -> Result<(), String> {
    let mut watcher = PackWatcher::new(&options.path, Duration::from_millis(options.interval_ms));
    watcher
        .prime()
        .map_err(|error| format!("cannot prime watcher: {error}"))?;
    let interval = options.interval_ms;
    let mut watcher = ResidencyWatcher::new(watcher);
    println!(
        "watch: {} poll(s), interval hint {interval} ms (poll never sleeps)",
        options.polls
    );

    for poll in 1..=options.polls {
        match watcher.poll(cache, store) {
            Ok(result) => {
                print_poll(poll, &result.outcome);
                print_cache_stats("cache", &result.cache);
            }
            Err(error) => {
                print_watch_stats(&watcher.stats());
                return Err(format!("poll {poll} failed: {error}"));
            }
        }
    }
    print_watch_stats(&watcher.stats());
    Ok(())
}

fn print_poll(poll: u64, outcome: &ResidencyPollOutcome) {
    match outcome {
        ResidencyPollOutcome::Unchanged => println!("poll {poll}: unchanged"),
        ResidencyPollOutcome::Failed(error) => println!("poll {poll}: failed: {error}"),
        ResidencyPollOutcome::Swapped(swap) => {
            println!("poll {poll}: swapped");
            print_report(&swap.report);
            print_retirement(&swap.retirement);
        }
    }
}

fn print_report(report: &SwapReport) {
    println!(
        "  added=[{}] changed=[{}] removed=[{}] unchanged={} invalidated_handles={} hashes_verified={}",
        join_ids(&report.added),
        join_ids(&report.changed),
        join_ids(&report.removed),
        report.unchanged,
        report.invalidated_handles,
        report.hashes_verified
    );
}

fn print_retirement(retirement: &oncraft_render_assets::Retirement) {
    println!(
        "  retirement: retired=[{}] resources={} bytes={} leases={} invalidated_handles={}",
        join_ids(&retirement.retired),
        retirement.dropped_resources,
        retirement.dropped_bytes,
        retirement.dropped_leases,
        retirement.invalidated_handles
    );
}

fn join_ids(ids: &[AssetId]) -> String {
    let mut text = String::new();
    for (index, id) in ids.iter().enumerate() {
        if index > 0 {
            text.push_str(", ");
        }
        let _ = write!(text, "{id}");
    }
    text
}

fn print_cache_stats(label: &str, stats: &ResidencyStats) {
    println!(
        "{label}: entries={} resident_bytes={} budget={} uploads={} cache_hits={} evictions={} retirements={} leases={}",
        stats.entries,
        stats.resident_bytes,
        stats.budget,
        stats.uploads,
        stats.cache_hits,
        stats.evictions,
        stats.retirements,
        stats.leases
    );
}

fn print_watch_stats(stats: &ResidencyWatchStats) {
    println!(
        "watch stats: polls={} swaps={} unchanged={} failed={} retired_resources={} retired_bytes={} retired_leases={} invalidated_handles={}",
        stats.polls,
        stats.swaps,
        stats.unchanged_polls,
        stats.failed_polls,
        stats.retired_resources,
        stats.retired_bytes,
        stats.retired_leases,
        stats.invalidated_handles
    );
    if let Some(stats) = &stats.last_cache_stats {
        print_cache_stats("last cache", stats);
    }
}

/// Открыть реальный адаптер, при его отсутствии — NOOP.
fn open_device() -> Option<(wgpu::Device, wgpu::Queue, String)> {
    try_open_device(false).or_else(|| try_open_device(true))
}

fn try_open_device(noop: bool) -> Option<(wgpu::Device, wgpu::Queue, String)> {
    let mut descriptor = wgpu::InstanceDescriptor::new_without_display_handle();
    if noop {
        descriptor.backends = wgpu::Backends::NOOP;
        descriptor.backend_options.noop = wgpu::NoopBackendOptions::enabled();
        descriptor.backend_options.noop.features = Some(wgpu::Features::empty());
    } else {
        descriptor.backends = wgpu::Backends::all() & !wgpu::Backends::NOOP;
    }
    let instance = wgpu::Instance::new(descriptor);
    let adapter = pollster::block_on(instance.request_adapter(&wgpu::RequestAdapterOptions {
        power_preference: wgpu::PowerPreference::LowPower,
        force_fallback_adapter: false,
        compatible_surface: None,
        apply_limit_buckets: false,
    }))
    .ok()?;
    let backend = format!("{:?}", adapter.get_info().backend);
    let (device, queue) = pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
        label: Some("oncraft-asset-gpu"),
        required_features: wgpu::Features::empty(),
        required_limits: wgpu::Limits::default(),
        experimental_features: wgpu::ExperimentalFeatures::disabled(),
        memory_hints: wgpu::MemoryHints::Performance,
        trace: wgpu::Trace::Off,
    }))
    .ok()?;
    Some((device, queue, backend))
}
