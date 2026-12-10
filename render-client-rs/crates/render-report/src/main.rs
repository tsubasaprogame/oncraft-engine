fn main() {
    std::process::exit(oncraft_render_report::run_from_args(
        std::env::args().skip(1),
    ));
}
