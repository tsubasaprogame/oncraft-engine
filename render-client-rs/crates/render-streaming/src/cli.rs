//! `oncraft-cell-stream` CLI: deterministic camera path over a cell pack.
//!
//! The tool opens an OCPK pack, creates a [`crate::CellStreamingManager`] and
//! walks the camera through a fixed cell path. It prints per-tick streaming
//! counts, final statistics, residents and stable checksums. `--dry-run` forces
//! the wgpu NOOP backend so the tool works headless; without it the real
//! adapter is preferred with NOOP as a fallback. There are no background
//! threads, sleeps or wall-clock inputs.

use std::fmt::Write as _;
use std::path::PathBuf;

use oncraft_asset::AssetStore;
use oncraft_render_assets::{GpuAssetCache, DEFAULT_RESIDENCY_BUDGET};

use crate::cell_id::CellCoord;
use crate::config::CellStreamingConfig;
use crate::diagnostics::{
    event_checksum, resident_checksum, CellStreamingEvent, CellStreamingEventKind,
};
use crate::manager::CellStreamingManager;

pub const USAGE: &str = "\
oncraft-cell-stream — stream OCPK cells into GPU asset residency

USAGE:
    oncraft-cell-stream --pack <PACK.OCPK> --ticks N --radius R --cell-size M [OPTIONS]

OPTIONS:
    --pack <PATH>       OCPK v1 pack containing cell/<x>/<z>/lod<lod> entries
    --ticks <N>         Number of deterministic updates (default: 60)
    --radius <R>        Load radius in cells; retain = R + 2 (default: 1)
    --cell-size <M>     Cell size in meters (default: 64)
    --path x0,z0,dx,dz  Camera cell path: start at (x0,z0), add (dx,dz) per tick
                        (default: 0,0,1,0)
    --budget <BYTES>    GPU residency budget (default: 268435456)
    --dry-run           Force the wgpu NOOP backend; no real GPU is used
    -h, --help          Print this help

The camera path is deterministic and starts at tick 1. All cells are requested
at LOD 0, so a pack only needs lod0 entries. The tool prints per-tick counts,
event totals, the resident set, statistics and event/resident checksums, then
releases every lease with shutdown. Nothing here is wired into the renderer.
";

const DEFAULT_TICKS: u64 = 60;
const DEFAULT_RADIUS: u32 = 1;
const DEFAULT_CELL_SIZE: f64 = 64.0;
const DEFAULT_PATH: [i64; 4] = [0, 0, 1, 0];
const MAX_TICKS: u64 = 100_000;
const MAX_RADIUS: u32 = 64;
const MAX_LOADS_PER_TICK: u32 = 8;
const MAX_UNLOADS_PER_TICK: u32 = 8;
const MAX_RESIDENT_CELLS: u32 = 4096;

/// Parsed CLI options.
#[derive(Debug, Clone, PartialEq)]
pub struct CliOptions {
    pub pack: PathBuf,
    pub ticks: u64,
    pub radius: u32,
    pub cell_size: f64,
    pub path: [i64; 4],
    pub budget: u64,
    pub dry_run: bool,
}

/// Run the CLI. Returns the process exit code (`0` ok, `1` runtime error,
/// `2` usage error).
pub fn run_cli(
    args: impl Iterator<Item = String>,
    out: &mut dyn std::io::Write,
    err: &mut dyn std::io::Write,
) -> i32 {
    let options = match parse_options(args) {
        Ok(Some(options)) => options,
        Ok(None) => {
            let _ = writeln!(out, "{USAGE}");
            return 0;
        }
        Err(message) => {
            let _ = writeln!(err, "oncraft-cell-stream: {message}");
            let _ = writeln!(err, "{USAGE}");
            return 2;
        }
    };
    match execute(&options, out) {
        Ok(()) => 0,
        Err(message) => {
            let _ = writeln!(err, "oncraft-cell-stream: {message}");
            1
        }
    }
}

fn parse_options(mut args: impl Iterator<Item = String>) -> Result<Option<CliOptions>, String> {
    let mut pack = None;
    let mut ticks = DEFAULT_TICKS;
    let mut radius = DEFAULT_RADIUS;
    let mut cell_size = DEFAULT_CELL_SIZE;
    let mut path = DEFAULT_PATH;
    let mut budget = DEFAULT_RESIDENCY_BUDGET;
    let mut dry_run = false;

    while let Some(arg) = args.next() {
        if arg == "-h" || arg == "--help" {
            return Ok(None);
        }
        let Some(flag) = arg.strip_prefix("--") else {
            return Err(format!("unexpected argument '{arg}'"));
        };
        if flag == "dry-run" {
            dry_run = true;
            continue;
        }
        let (key, inline) = match flag.split_once('=') {
            Some((key, value)) => (key, Some(value.to_owned())),
            None => (flag, None),
        };
        if !matches!(
            key,
            "pack" | "ticks" | "radius" | "cell-size" | "path" | "budget"
        ) {
            return Err(format!("unknown option --{key}"));
        }
        let value = match inline {
            Some(value) => value,
            None => args
                .next()
                .ok_or_else(|| format!("missing value for --{key}"))?,
        };
        match key {
            "pack" => pack = Some(PathBuf::from(value)),
            "ticks" => {
                ticks = parse_u64(&value, "--ticks")?;
                if !(1..=MAX_TICKS).contains(&ticks) {
                    return Err(format!("--ticks must be in 1..={MAX_TICKS}"));
                }
            }
            "radius" => {
                radius = parse_u32(&value, "--radius")?;
                if radius > MAX_RADIUS {
                    return Err(format!("--radius must be in 0..={MAX_RADIUS}"));
                }
            }
            "cell-size" => {
                cell_size = value
                    .parse::<f64>()
                    .map_err(|_| format!("--cell-size expects a number, got '{value}'"))?;
                if !cell_size.is_finite() || cell_size <= 0.0 {
                    return Err("--cell-size must be finite and positive".to_owned());
                }
            }
            "path" => path = parse_path(&value)?,
            "budget" => {
                budget = parse_u64(&value, "--budget")?;
                if budget == 0 {
                    return Err("--budget must be positive".to_owned());
                }
            }
            _ => return Err(format!("unknown option --{key}")),
        }
    }

    let Some(pack) = pack else {
        return Err("missing required --pack <PACK.OCPK>".to_owned());
    };
    Ok(Some(CliOptions {
        pack,
        ticks,
        radius,
        cell_size,
        path,
        budget,
        dry_run,
    }))
}

fn parse_u64(value: &str, flag: &str) -> Result<u64, String> {
    value
        .parse::<u64>()
        .map_err(|_| format!("{flag} expects a non-negative integer, got '{value}'"))
}

fn parse_u32(value: &str, flag: &str) -> Result<u32, String> {
    value
        .parse::<u32>()
        .map_err(|_| format!("{flag} expects a non-negative integer, got '{value}'"))
}

fn parse_path(value: &str) -> Result<[i64; 4], String> {
    let parts: Vec<&str> = value.split(',').collect();
    if parts.len() != 4 {
        return Err("--path expects x0,z0,dx,dz".to_owned());
    }
    let mut parsed = [0i64; 4];
    for (index, part) in parts.iter().enumerate() {
        parsed[index] = part
            .parse::<i64>()
            .map_err(|_| format!("--path component '{part}' is not an integer"))?;
    }
    Ok(parsed)
}

fn execute(options: &CliOptions, out: &mut dyn std::io::Write) -> Result<(), String> {
    let mut store = AssetStore::open_file_with_budget(&options.pack, options.budget)
        .map_err(|error| format!("cannot open '{}': {error}", options.pack.display()))?;
    let (device, queue, device_label) = open_device(options.dry_run).ok_or_else(|| {
        if options.dry_run {
            "no wgpu NOOP adapter is available for --dry-run".to_owned()
        } else {
            "no wgpu adapter is available; retry with --dry-run".to_owned()
        }
    })?;

    let retain_radius = options.radius.saturating_add(2);
    let config = CellStreamingConfig {
        cell_size: options.cell_size,
        load_radius: options.radius,
        retain_radius,
        max_loads_per_tick: MAX_LOADS_PER_TICK,
        max_unloads_per_tick: MAX_UNLOADS_PER_TICK,
        max_resident_cells: MAX_RESIDENT_CELLS,
        // A single band covering the load radius keeps every desired cell at
        // LOD 0, so the demo pack only needs lod0 entries.
        lod_bands: vec![options.radius],
        retry_limit: 0,
        gpu_budget_bytes: Some(options.budget),
    };
    let mut manager = CellStreamingManager::new(config)
        .map_err(|error| format!("invalid streaming config: {error}"))?;
    let mut cache = GpuAssetCache::new(&device, &queue, options.budget);

    writeln!(
        out,
        "pack: {} entries={}",
        options.pack.display(),
        store.entries().len()
    )
    .map_err(write_error)?;
    writeln!(
        out,
        "device: {device_label}{}",
        if options.dry_run { " (dry-run)" } else { "" }
    )
    .map_err(write_error)?;
    writeln!(
        out,
        "config: ticks={} radius={} retain={} cell_size={} path={:?} budget={}",
        options.ticks,
        options.radius,
        retain_radius,
        options.cell_size,
        options.path,
        options.budget
    )
    .map_err(write_error)?;

    let mut events: Vec<CellStreamingEvent> = Vec::new();
    for tick in 1..=options.ticks {
        let cell = camera_cell(options.path, tick)?;
        let frame = manager
            .update_cell(cell, tick, &mut store, &mut cache)
            .map_err(|error| format!("update failed at tick {tick}: {error}"))?;
        events.extend(manager.drain_events());
        writeln!(
            out,
            "tick {} cell={} loads={}/{} failed={} unloads={} lod_changed={} resident={} queued={}",
            frame.tick,
            frame.camera,
            frame.loads_completed,
            frame.loads_started,
            frame.loads_failed,
            frame.unloads,
            frame.lod_changes,
            frame.resident_cells,
            frame.queued_loads
        )
        .map_err(write_error)?;
    }
    // Drain events emitted after the last update (none today, but keep the
    // checksum path total if that changes).
    events.extend(manager.drain_events());

    let stats = manager.stats();
    let residents = manager.resident_cells();
    print_event_totals(&events, out)?;
    writeln!(out, "stats: {}", stats.to_text()).map_err(write_error)?;
    let mut resident_text = String::new();
    for (index, (coord, lod)) in residents.iter().enumerate() {
        if index > 0 {
            resident_text.push_str(", ");
        }
        let _ = write!(resident_text, "{coord}@lod{lod}");
    }
    writeln!(out, "resident: [{resident_text}]").map_err(write_error)?;
    writeln!(
        out,
        "checksum: events={:#018x} residents={:#018x}",
        event_checksum(&events),
        resident_checksum(&residents)
    )
    .map_err(write_error)?;

    let shutdown = manager.shutdown(options.ticks, &mut store, &mut cache);
    let cache_stats = cache.stats();
    writeln!(
        out,
        "shutdown: unloaded={} assets={} bytes={} release_failures={}",
        shutdown.unloaded_cells,
        shutdown.released_assets,
        shutdown.released_bytes,
        shutdown.release_failures
    )
    .map_err(write_error)?;
    writeln!(
        out,
        "cache: entries={} leases={} resident_bytes={} uploads={} cache_hits={} evictions={} retirements={}",
        cache_stats.entries,
        cache_stats.leases,
        cache_stats.resident_bytes,
        cache_stats.uploads,
        cache_stats.cache_hits,
        cache_stats.evictions,
        cache_stats.retirements
    )
    .map_err(write_error)?;
    Ok(())
}

fn print_event_totals(
    events: &[CellStreamingEvent],
    out: &mut dyn std::io::Write,
) -> Result<(), String> {
    let mut requested = 0u64;
    let mut completed = 0u64;
    let mut failed = 0u64;
    let mut retried = 0u64;
    let mut cancelled = 0u64;
    let mut unloaded = 0u64;
    let mut lod_changed = 0u64;
    let mut pinned = 0u64;
    let mut unpinned = 0u64;
    for event in events {
        match &event.kind {
            CellStreamingEventKind::Requested { .. } => requested += 1,
            CellStreamingEventKind::Completed { .. } => completed += 1,
            CellStreamingEventKind::Failed { .. } => failed += 1,
            CellStreamingEventKind::Retried { .. } => retried += 1,
            CellStreamingEventKind::Cancelled { .. } => cancelled += 1,
            CellStreamingEventKind::Unloaded { .. } => unloaded += 1,
            CellStreamingEventKind::LodChanged { .. } => lod_changed += 1,
            CellStreamingEventKind::Pinned { .. } => pinned += 1,
            CellStreamingEventKind::Unpinned { .. } => unpinned += 1,
        }
    }
    writeln!(
        out,
        "events: requested={requested} completed={completed} failed={failed} retried={retried} \
cancelled={cancelled} unloaded={unloaded} lod_changed={lod_changed} pinned={pinned} unpinned={unpinned}"
    )
    .map_err(write_error)
}

fn camera_cell(path: [i64; 4], tick: u64) -> Result<CellCoord, String> {
    let tick = i64::try_from(tick).map_err(|_| "tick does not fit i64".to_owned())?;
    let x = path[0]
        .checked_add(
            path[2]
                .checked_mul(tick)
                .ok_or_else(|| "camera path x overflowed".to_owned())?,
        )
        .ok_or_else(|| "camera path x overflowed".to_owned())?;
    let z = path[1]
        .checked_add(
            path[3]
                .checked_mul(tick)
                .ok_or_else(|| "camera path z overflowed".to_owned())?,
        )
        .ok_or_else(|| "camera path z overflowed".to_owned())?;
    Ok(CellCoord::new(x, z))
}

fn write_error(error: std::io::Error) -> String {
    format!("cannot write output: {error}")
}

fn open_device(dry_run: bool) -> Option<(wgpu::Device, wgpu::Queue, String)> {
    if dry_run {
        return try_open_device(true);
    }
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
        label: Some("oncraft-cell-stream"),
        required_features: wgpu::Features::empty(),
        required_limits: wgpu::Limits::default(),
        experimental_features: wgpu::ExperimentalFeatures::disabled(),
        memory_hints: wgpu::MemoryHints::Performance,
        trace: wgpu::Trace::Off,
    }))
    .ok()?;
    Some((device, queue, backend))
}
