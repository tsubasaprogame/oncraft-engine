fn main() {
    std::process::exit(oncraft_scene_preview::run_from_args(
        std::env::args().skip(1),
    ));
}
