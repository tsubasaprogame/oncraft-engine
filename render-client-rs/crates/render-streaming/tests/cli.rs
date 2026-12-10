//! CLI contract and a bounded headless dry run.

mod support;

use std::path::PathBuf;

use oncraft_render_streaming::run_cli;

fn run(args: &[&str]) -> (i32, String, String) {
    let mut out = Vec::new();
    let mut err = Vec::new();
    let code = run_cli(args.iter().map(|arg| (*arg).to_owned()), &mut out, &mut err);
    (
        code,
        String::from_utf8(out).expect("utf-8 stdout"),
        String::from_utf8(err).expect("utf-8 stderr"),
    )
}

#[test]
fn help_prints_usage_and_succeeds() {
    let (code, out, err) = run(&["--help"]);
    assert_eq!(0, code);
    assert!(err.is_empty());
    assert!(out.contains("oncraft-cell-stream"));
    assert!(out.contains("--pack"));
    assert!(out.contains("--dry-run"));
}

#[test]
fn usage_errors_exit_with_two() {
    let (code, _, err) = run(&["--unknown"]);
    assert_eq!(2, code);
    assert!(err.contains("unknown option"));

    let (code, _, err) = run(&["--ticks", "0", "--pack", "x.ocpk"]);
    assert_eq!(2, code);
    assert!(err.contains("--ticks"));

    let (code, _, err) = run(&["--pack", "x.ocpk", "--path", "1,2,3"]);
    assert_eq!(2, code);
    assert!(err.contains("--path"));
}

#[test]
fn bounded_dry_run_streams_and_prints_checksums() {
    let pack = support::standard_pack(&support::grid_cells(2, &[0]));
    let path = PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join("render-streaming-cli.ocpk");
    std::fs::write(&path, &pack).expect("write pack");
    let pack_text = path.to_string_lossy().to_string();

    let (code, out, err) = run(&[
        "--pack",
        &pack_text,
        "--ticks",
        "4",
        "--radius",
        "1",
        "--cell-size",
        "64",
        "--path",
        "0,0,1,0",
        "--dry-run",
    ]);
    assert_eq!(0, code, "stderr: {err}");
    assert!(err.is_empty());
    assert!(out.contains("device:"));
    assert!(out.contains("(dry-run)"));
    assert!(out.contains("tick 1"));
    assert!(out.contains("tick 4"));
    assert!(out.contains("events: requested="));
    assert!(out.contains("stats: tick=4"));
    assert!(out.contains("resident: ["));
    assert!(out.contains("checksum: events=0x"));
    assert!(out.contains("checksum: events=0x"));
    assert!(out.contains("shutdown:"));
    assert!(out.contains("cache: entries="));

    let (second_code, second_out, _) = run(&[
        "--pack",
        &pack_text,
        "--ticks",
        "4",
        "--radius",
        "1",
        "--cell-size",
        "64",
        "--path",
        "0,0,1,0",
        "--dry-run",
    ]);
    assert_eq!(code, second_code);
    assert_eq!(out, second_out, "repeated dry runs are deterministic");
}
