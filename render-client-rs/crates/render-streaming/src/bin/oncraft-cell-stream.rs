//! Entry point for `oncraft-cell-stream`.

use std::process::ExitCode;

fn main() -> ExitCode {
    let mut stdout = std::io::stdout().lock();
    let mut stderr = std::io::stderr().lock();
    let code =
        oncraft_render_streaming::run_cli(std::env::args().skip(1), &mut stdout, &mut stderr);
    ExitCode::from(code as u8)
}
