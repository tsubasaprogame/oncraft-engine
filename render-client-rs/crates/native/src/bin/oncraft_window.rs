//! `oncraft-window` — отдельная точка входа окна Rust-клиента.
//!
//! Тот же разбор аргументов, что у `oncraft-native`, но `--window`
//! подставляется автоматически: бинарь существует, чтобы запуск окна
//! не зависел от длинной строки флагов. Диагностические флаги headless-цикла
//! здесь отклоняются так же, как при явном `--window`.

use std::process::ExitCode;

use oncraft_native::cli::{self, CliAction, USAGE};

fn main() -> ExitCode {
    let mut args: Vec<String> = std::env::args().skip(1).collect();
    let asks_for_help = args.iter().any(|arg| arg == "-h" || arg == "--help");
    if !asks_for_help && !args.iter().any(|arg| arg == "--window") {
        args.push("--window".to_string());
    }

    match cli::parse(args) {
        Ok(CliAction::Help) => {
            print!("{USAGE}");
            ExitCode::SUCCESS
        }
        Ok(CliAction::Run(args)) => ExitCode::from(oncraft_native::window::run_cli(&args) as u8),
        Err(error) => {
            eprintln!("error: {error}");
            eprintln!();
            eprint!("{USAGE}");
            ExitCode::from(2)
        }
    }
}
