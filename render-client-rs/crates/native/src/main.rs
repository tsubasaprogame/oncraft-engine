//! Точка входа диагностического клиента.

use std::time::{Duration, Instant};

use oncraft_client_core::PresentationModel;
use oncraft_native::bridge::{
    write_render_snapshot_file, write_snapshot_file, BridgeSummary, NativeSession, CONNECT_TIMEOUT,
};
use oncraft_native::cli::{self, Args, CliAction, USAGE};
use oncraft_protocol::{
    RenderActivityStatus, RenderCameraMode, RenderLocationKind, RenderWorldPhase,
};

/// Пауза между попытками переподключения.
const RECONNECT_DELAY: Duration = Duration::from_millis(250);
/// Сколько подряд неудачных подключений терпеть.
const MAX_CONSECUTIVE_FAILURES: u32 = 5;
/// Как часто проверять дедлайн и счётчик сообщений.
const POLL_INTERVAL: Duration = Duration::from_millis(50);

fn main() {
    std::process::exit(run());
}

fn run() -> i32 {
    match cli::parse(std::env::args().skip(1)) {
        Ok(CliAction::Help) => {
            print!("{USAGE}");
            0
        }
        Ok(CliAction::Run(args)) => run_with(args),
        Err(error) => {
            eprintln!("error: {error}");
            eprintln!();
            eprint!("{USAGE}");
            2
        }
    }
}

fn run_with(args: Args) -> i32 {
    if let Some(path) = &args.shader_material {
        match oncraft_native::load_shader_material(path) {
            Ok(doc) => match doc.validate() {
                Ok(reflection) => println!(
                    "shader-material: name={} blend={} cull={} params={} usesFrame={} usesShadow={} usesMaterialParams={} materialBindings={:?} path={}",
                    doc.name,
                    doc.blend.as_str(),
                    doc.cull.as_str(),
                    doc.parameters.len(),
                    reflection.uses_frame,
                    reflection.uses_shadow,
                    reflection.uses_material_params,
                    reflection.material_bindings,
                    path.display()
                ),
                Err(error) => {
                    eprintln!("{error}");
                    return 2;
                }
            },
            Err(error) => {
                eprintln!("{error}");
                return 2;
            }
        }
    }
    if let Some(path) = &args.screenshot {
        return match oncraft_native::screenshot::render(&args, path) {
            Ok(()) => 0,
            Err(error) => {
                eprintln!("{error}");
                2
            }
        };
    }
    if let Some(target) = &args.bake_scene {
        let Some(source) = &args.model_scene else {
            eprintln!("--bake-scene requires --model-scene");
            return 2;
        };
        return run_bake_scene(source, target, !args.ignore_scene_hash);
    }
    if args.window {
        return oncraft_native::window::run_cli(&args);
    }
    if let Some(path) = &args.model_scene {
        let scene_clip = args
            .clips
            .iter()
            .find(|spec| spec.target.is_none())
            .map(|spec| spec.clip.as_str());
        let scene_state_machine = args
            .state_machines
            .iter()
            .find(|spec| spec.target.is_none())
            .map(|spec| spec.path.as_path());
        return run_model_scene_headless(
            path,
            args.material_overrides.as_deref(),
            args.shader_material.as_deref(),
            scene_clip,
            scene_state_machine,
            &args.attachments,
            args.presentation,
            !args.ignore_scene_hash,
        );
    }
    if let Some(path) = &args.snapshot {
        if !args.models.is_empty() {
            let mut models = match oncraft_native::load_named_models(&args.models) {
                Ok(models) => models,
                Err(error) => {
                    eprintln!("{error}");
                    return 2;
                }
            };
            if let Some(overrides_path) = args.material_overrides.as_deref() {
                let overrides = match oncraft_native::load_material_overrides(overrides_path) {
                    Ok(overrides) => overrides,
                    Err(error) => {
                        eprintln!("{error}");
                        return 2;
                    }
                };
                match overrides.apply_many(None, &mut models, &mut []) {
                    Ok(report) => println!(
                        "material-overrides: path={} materials={} objects={} draw_materials={}",
                        overrides_path.display(),
                        report.materials,
                        report.objects,
                        report.draw_materials
                    ),
                    Err(error) => {
                        eprintln!("{error}");
                        return 2;
                    }
                }
            }
            for model in &models {
                println!(
                    "model-asset: id={} path={} source={} draws={} meshes={} materials={} textures={} animated_draws={} clips={}",
                    model.id,
                    model.loaded.path.display(),
                    model.loaded.source.as_str(),
                    model.loaded.summary.draws,
                    model.loaded.summary.primitives,
                    model.loaded.summary.materials,
                    model.loaded.summary.textures,
                    model.loaded.summary.animated_draws,
                    model.loaded.summary.animation_clips
                );
                if let Some(animation) = &model.loaded.animation {
                    for (index, clip) in animation.clips().iter().enumerate() {
                        println!(
                            "  clip {index}: name={} duration={:.3}s",
                            clip.name, clip.duration
                        );
                    }
                }
            }
            if let Err(error) = print_named_clip_selection(&models, &args.clips) {
                eprintln!("{error}");
                return 2;
            }
            if let Err(error) = print_named_state_machine_selection(&models, &args.state_machines) {
                eprintln!("{error}");
                return 2;
            }
        }
        return match oncraft_native::read_snapshot(path) {
            Ok(snapshot) => {
                print_summary("snapshot", &BridgeSummary::from_snapshot(&snapshot));
                if !args.models.is_empty() {
                    let registered: std::collections::BTreeSet<&str> =
                        args.models.iter().map(|model| model.id.as_str()).collect();
                    let mut unknown = 0usize;
                    for instance in &snapshot.model_instances {
                        if !registered.contains(instance.model_id.as_str()) {
                            unknown += 1;
                        }
                    }
                    println!(
                        "model-instances: instances={} registered={} unknown={}",
                        snapshot.model_instances.len(),
                        registered.len(),
                        unknown
                    );
                }
                if args.presentation {
                    print_presentation(&PresentationModel::from_snapshot(&snapshot));
                }
                if let Some(dump) = &args.dump_snapshot {
                    if let Err(error) = write_render_snapshot_file(dump, &snapshot) {
                        eprintln!("{error}");
                        return 2;
                    }
                    println!("dumped snapshot to {}", dump.display());
                }
                0
            }
            Err(error) => {
                eprintln!("{error}");
                2
            }
        };
    }

    let deadline = args
        .connect_seconds
        .map(|seconds| Instant::now() + Duration::from_secs(seconds));
    let mut session = NativeSession::new();
    let mut failures = 0u32;

    loop {
        if deadline_passed(deadline) || frames_reached(&session, args.frames) {
            break;
        }

        match session.connect_with_protocol(&args.host, args.port, CONNECT_TIMEOUT, args.protocol) {
            Ok(client) => {
                failures = 0;
                println!(
                    "connected to {}:{} (generation {})",
                    args.host,
                    args.port,
                    client.generation()
                );

                while !deadline_passed(deadline)
                    && !frames_reached(&session, args.frames)
                    && !client.closed()
                {
                    std::thread::sleep(POLL_INTERVAL);
                }

                if let Some(summary) = client.summary() {
                    print_summary("state", &summary);
                }
                let error = client.last_error();
                client.shutdown();

                if deadline_passed(deadline) || frames_reached(&session, args.frames) {
                    break;
                }
                if let Some(error) = error {
                    eprintln!("connection error: {error}");
                }
                eprintln!("connection closed; reconnecting");
            }
            Err(error) => {
                failures += 1;
                eprintln!("cannot connect to {}:{}: {error}", args.host, args.port);
                if failures >= MAX_CONSECUTIVE_FAILURES {
                    eprintln!("giving up after {MAX_CONSECUTIVE_FAILURES} failed attempts");
                    break;
                }
                std::thread::sleep(RECONNECT_DELAY);
            }
        }
    }

    finish(&session, &args)
}

fn finish(session: &NativeSession, args: &Args) -> i32 {
    let Some(summary) = session.summary() else {
        eprintln!("no snapshot received");
        return 2;
    };
    print_summary("final", &summary);
    println!(
        "received {} message(s) across {} connection(s)",
        session.received(),
        session.generation()
    );

    if args.presentation {
        if let Some(state) = session.snapshot() {
            print_presentation(&PresentationModel::from_state(&state));
        }
    }

    if let Some(path) = &args.dump_snapshot {
        let Some(state) = session.snapshot() else {
            eprintln!("no snapshot to dump");
            return 2;
        };
        if let Err(error) = write_snapshot_file(path, &state) {
            eprintln!("{error}");
            return 2;
        }
        println!("dumped snapshot to {}", path.display());
    }
    0
}

fn run_bake_scene(
    source: &std::path::Path,
    target: &std::path::Path,
    verify_base_hash: bool,
) -> i32 {
    let options = oncraft_native::SceneLoadOptions { verify_base_hash };
    match oncraft_native::bake_scene(source, target, options) {
        Ok(stats) => {
            for warning in &stats.warnings {
                eprintln!("bake warning: {warning}");
            }
            println!(
                "baked: path={} format={} bytes={} sha256={} draws={} edited_draws={} textures={} nodes={} meshes={}",
                target.display(),
                stats.format.as_str(),
                stats.bytes,
                stats.sha256.as_deref().unwrap_or("-"),
                stats.draws,
                stats.edited_draws,
                stats.textures,
                stats.nodes,
                stats.meshes
            );
            0
        }
        Err(error) => {
            eprintln!("{error}");
            2
        }
    }
}

/// Headless `--model-scene`: read, validate and report without creating a GPU
/// device or connecting to a bridge.
fn run_model_scene_headless(
    path: &std::path::Path,
    overrides_path: Option<&std::path::Path>,
    shader_material_path: Option<&std::path::Path>,
    clip: Option<&str>,
    state_machine: Option<&std::path::Path>,
    attachments: &[oncraft_native::BoneAttachmentSpec],
    presentation: bool,
    verify_base_hash: bool,
) -> i32 {
    let mut loaded = match oncraft_native::load_model_scene_with_options(
        path,
        oncraft_native::SceneLoadOptions { verify_base_hash },
    ) {
        Ok(loaded) => loaded,
        Err(error) => {
            eprintln!("{error}");
            return 2;
        }
    };
    for warning in &loaded.warnings {
        eprintln!("warning: {warning}");
    }
    if let Some(shader_path) = shader_material_path {
        let doc = match oncraft_native::load_shader_material(shader_path) {
            Ok(doc) => doc,
            Err(error) => {
                eprintln!("{error}");
                return 2;
            }
        };
        let blend = match doc.blend {
            oncraft_native::ShaderMaterialBlend::Opaque => {
                oncraft_wgpu_renderer::shader_material::CustomShaderBlend::Opaque
            }
            oncraft_native::ShaderMaterialBlend::Alpha => {
                oncraft_wgpu_renderer::shader_material::CustomShaderBlend::Alpha
            }
            oncraft_native::ShaderMaterialBlend::Additive => {
                oncraft_wgpu_renderer::shader_material::CustomShaderBlend::Additive
            }
        };
        let cull = match doc.cull {
            oncraft_native::ShaderMaterialCull::Back => {
                oncraft_wgpu_renderer::shader_material::CustomShaderCull::Back
            }
            oncraft_native::ShaderMaterialCull::Front => {
                oncraft_wgpu_renderer::shader_material::CustomShaderCull::Front
            }
            oncraft_native::ShaderMaterialCull::None => {
                oncraft_wgpu_renderer::shader_material::CustomShaderCull::None
            }
        };
        let abi = match doc.abi {
            oncraft_native::ShaderMaterialAbi::Model => {
                oncraft_wgpu_renderer::shader_material::ShaderMaterialAbi::ModelScene
            }
            oncraft_native::ShaderMaterialAbi::Skinned => {
                oncraft_wgpu_renderer::shader_material::ShaderMaterialAbi::Skinned
            }
        };
        let velocity = match doc.velocity {
            oncraft_native::ShaderMaterialVelocity::Off => {
                oncraft_wgpu_renderer::shader_material::CustomShaderVelocity::Disabled
            }
            oncraft_native::ShaderMaterialVelocity::Standard => {
                oncraft_wgpu_renderer::shader_material::CustomShaderVelocity::StandardSkinned
            }
        };
        let spec = match oncraft_wgpu_renderer::shader_material::CustomShaderSpec::new_with_abi(
            doc.name.clone(),
            doc.wgsl.clone(),
            doc.parameters_uniform(),
            blend,
            cull,
            abi,
        )
        .and_then(|spec| spec.try_with_velocity(velocity))
        {
            Ok(spec) => std::sync::Arc::new(spec),
            Err(error) => {
                eprintln!("shader-material: {error}");
                return 2;
            }
        };
        for material in &mut loaded.scene.materials {
            material.custom_shader = Some(spec.clone());
        }
        println!(
            "shader-material-applied: name={} materials={}",
            doc.name,
            loaded.scene.materials.len()
        );
    }
    let mut attachments =
        match oncraft_native::load_bone_attachments(attachments, loaded.animation.as_ref()) {
            Ok(attachments) => attachments,
            Err(error) => {
                eprintln!("{error}");
                return 2;
            }
        };
    if let Some(overrides_path) = overrides_path {
        let overrides = match oncraft_native::load_material_overrides(overrides_path) {
            Ok(overrides) => overrides,
            Err(error) => {
                eprintln!("{error}");
                return 2;
            }
        };
        match overrides.apply_many(Some(&mut loaded), &mut [], &mut attachments) {
            Ok(report) => println!(
                "material-overrides: path={} materials={} objects={} draw_materials={}",
                overrides_path.display(),
                report.materials,
                report.objects,
                report.draw_materials
            ),
            Err(error) => {
                eprintln!("{error}");
                return 2;
            }
        }
    }
    if let Some(selector) = clip {
        if let Err(error) = print_scene_clip_selection(&loaded, selector) {
            eprintln!("{error}");
            return 2;
        }
    }
    if let Some(state_machine_path) = state_machine {
        match oncraft_native::StateMachine::load_file(state_machine_path, loaded.animation.as_ref())
        {
            Ok(machine) => {
                print_state_machine_selection("model-scene", state_machine_path, &machine)
            }
            Err(error) => {
                eprintln!("--model-state-machine: model-scene: {error}");
                return 2;
            }
        }
    }
    for attachment in &attachments {
        println!(
            "attachment: bone={} model={} path={} draws={} meshes={}",
            attachment.bone,
            attachment.model.id,
            attachment.model.loaded.path.display(),
            attachment.model.loaded.summary.draws,
            attachment.model.loaded.summary.primitives
        );
    }
    print_model_scene_summary(&loaded);
    if presentation {
        for (index, draw) in loaded.scene.draws.iter().enumerate() {
            let mesh = &loaded.scene.meshes[draw.mesh];
            let material = &loaded.scene.materials[draw.material];
            let name = loaded
                .draw_names
                .get(index)
                .and_then(|name| name.as_deref())
                .unwrap_or("-");
            println!(
                "  draw {index}: name={name} mesh={} vertices={} triangles={} material={} base_color=({:.3}, {:.3}, {:.3}, {:.3}) metallic={:.3} roughness={:.3} alpha={} cutoff={:.3} texture={}",
                draw.mesh,
                mesh.vertices.len(),
                mesh.triangle_count(),
                draw.material,
                material.base_color[0],
                material.base_color[1],
                material.base_color[2],
                material.base_color[3],
                material.metallic,
                material.roughness,
                alpha_mode_name(material.alpha_mode),
                material.alpha_cutoff,
                material
                    .base_color_texture
                    .map_or_else(|| "none".to_string(), |texture| texture.to_string())
            );
        }
    }
    0
}

fn alpha_mode_name(mode: oncraft_wgpu_renderer::ModelAlphaMode) -> &'static str {
    mode.as_str()
}

fn print_scene_clip_selection(
    loaded: &oncraft_native::LoadedModelScene,
    selector: &str,
) -> Result<(), String> {
    let animation = loaded
        .animation
        .as_ref()
        .ok_or_else(|| format!("--model-clip '{selector}': the scene has no skinned animation"))?;
    let playback =
        oncraft_native::AnimationPlayback::new(animation, Some(selector)).map_err(|error| {
            let available: Vec<&str> = animation
                .clips()
                .iter()
                .map(|clip| clip.name.as_str())
                .collect();
            format!(
                "{}; available clips: {}",
                error,
                if available.is_empty() {
                    "(none)".to_string()
                } else {
                    available.join(", ")
                }
            )
        })?;
    match playback
        .clip()
        .and_then(|index| animation.clips().get(index))
    {
        Some(clip) => println!(
            "clip-selected: target=model-scene index={} name={} duration={:.3}s",
            playback.clip().unwrap_or_default(),
            clip.name,
            clip.duration
        ),
        None => println!("clip-selected: target=model-scene none (bind pose)"),
    }
    Ok(())
}

fn print_named_clip_selection(
    models: &[oncraft_native::LoadedNamedModel],
    clips: &[oncraft_native::cli::ClipSpec],
) -> Result<(), String> {
    for spec in clips {
        let Some(target) = spec.target.as_deref() else {
            continue;
        };
        let model = models
            .iter()
            .find(|model| model.id == target)
            .ok_or_else(|| format!("--model-clip: unknown model id '{target}'"))?;
        let animation = model.loaded.animation.as_ref().ok_or_else(|| {
            format!(
                "--model-clip: model '{}' has no skinned animation",
                model.id
            )
        })?;
        let playback = oncraft_native::AnimationPlayback::new(animation, Some(&spec.clip))
            .map_err(|error| {
                let available: Vec<&str> = animation
                    .clips()
                    .iter()
                    .map(|clip| clip.name.as_str())
                    .collect();
                format!(
                    "{}; available clips: {}",
                    error,
                    if available.is_empty() {
                        "(none)".to_string()
                    } else {
                        available.join(", ")
                    }
                )
            })?;
        match playback
            .clip()
            .and_then(|index| animation.clips().get(index))
        {
            Some(clip) => println!(
                "clip-selected: target={} index={} name={} duration={:.3}s",
                model.id,
                playback.clip().unwrap_or_default(),
                clip.name,
                clip.duration
            ),
            None => println!("clip-selected: target={} none (bind pose)", model.id),
        }
    }
    Ok(())
}

fn print_named_state_machine_selection(
    models: &[oncraft_native::LoadedNamedModel],
    specs: &[oncraft_native::StateMachineSpec],
) -> Result<(), String> {
    for spec in specs {
        let Some(target) = spec.target.as_deref() else {
            continue;
        };
        let model = models
            .iter()
            .find(|model| model.id == target)
            .ok_or_else(|| format!("--model-state-machine: unknown model id '{target}'"))?;
        let machine =
            oncraft_native::StateMachine::load_file(&spec.path, model.loaded.animation.as_ref())
                .map_err(|error| format!("--model-state-machine: model '{}': {error}", model.id))?;
        print_state_machine_selection(&model.id, &spec.path, &machine);
    }
    Ok(())
}

fn print_state_machine_selection(
    target: &str,
    path: &std::path::Path,
    machine: &oncraft_native::StateMachine,
) {
    let state = machine.current_state();
    println!(
        "state-machine-selected: target={} path={} name={} initial={} states={} transitions={} parameters={} current={} clip={} time={:.3}s",
        target,
        path.display(),
        machine.name(),
        machine.initial_state(),
        machine.states().len(),
        machine.transitions().len(),
        machine.parameters().declarations().len(),
        state.name,
        state.clip,
        machine.current_time_seconds()
    );
}

fn print_model_scene_summary(loaded: &oncraft_native::LoadedModelScene) {
    let summary = loaded.summary;
    let bounds = loaded.bounds;
    println!(
        "model-scene: path={} source={} nodes={} mesh_nodes={} meshes={} primitives={} materials={} textures={} draws={} vertices={} triangles={} texture_bytes={} skins={} animations={} skinned_nodes={} animated_draws={} animated_vertices={} animated_triangles={} clips={}",
        loaded.path.display(),
        loaded.source.as_str(),
        summary.source_nodes,
        summary.mesh_nodes,
        summary.source_meshes,
        summary.primitives,
        summary.materials,
        summary.textures,
        summary.draws,
        summary.vertices,
        summary.triangles,
        summary.texture_bytes,
        summary.skins,
        summary.animations,
        summary.skinned_nodes,
        summary.animated_draws,
        summary.animated_vertices,
        summary.animated_triangles,
        summary.animation_clips
    );
    println!(
        "  bounds min=({:.2}, {:.2}, {:.2}) max=({:.2}, {:.2}, {:.2}) radius={:.2}",
        bounds.min[0],
        bounds.min[1],
        bounds.min[2],
        bounds.max[0],
        bounds.max[1],
        bounds.max[2],
        bounds.radius()
    );
    for (index, material) in loaded.scene.materials.iter().enumerate() {
        let name = loaded
            .material_names
            .get(index)
            .and_then(|name| name.as_deref())
            .unwrap_or("-");
        println!(
            "  material {index}: name={name} alpha={} cutoff={:.3} metallic={:.3} roughness={:.3} base_color=({:.3}, {:.3}, {:.3}, {:.3})",
            alpha_mode_name(material.alpha_mode),
            material.alpha_cutoff,
            material.metallic,
            material.roughness,
            material.base_color[0],
            material.base_color[1],
            material.base_color[2],
            material.base_color[3]
        );
    }
    if let Some(animation) = &loaded.animation {
        for (index, clip) in animation.clips().iter().enumerate() {
            println!(
                "  clip {index}: name={} duration={:.3}s",
                clip.name, clip.duration
            );
        }
        println!(
            "  playback draws={} meshes={} vertices={} triangles={}",
            animation.draw_count(),
            animation.mesh_count(),
            animation.vertex_count(),
            animation.triangle_count()
        );
    }
}

fn deadline_passed(deadline: Option<Instant>) -> bool {
    deadline.is_some_and(|deadline| Instant::now() >= deadline)
}

fn frames_reached(session: &NativeSession, frames: Option<u64>) -> bool {
    frames.is_some_and(|frames| session.received() >= frames)
}

fn print_summary(label: &str, summary: &BridgeSummary) {
    let camera = summary.camera.map(camera_mode_name).unwrap_or("none");
    println!(
        "{label}: sequence={} tick={} system={} phase={} location={} ships={} bodies={} entities={} skinnedEntities={} modelInstances={} camera={camera}",
        summary.sequence,
        summary.tick,
        summary.system_id,
        phase_name(summary.world_phase),
        location_name(summary.location_kind),
        summary.ships,
        summary.bodies,
        summary.entities,
        summary.skinned_entities,
        summary.model_instances
    );
    if let Some(state) = &summary.iron_yard_state {
        println!(
            "  iron-yard: hud={state} objects={} meshes={}",
            summary.iron_yard_objects, summary.iron_yard_meshes
        );
    }
    if let Some(planet) = &summary.planet_id {
        println!("  planet: {planet}");
    }
    if let Some(facility) = &summary.facility_id {
        println!("  facility: {facility}");
    }
    if let Some(player) = &summary.player {
        let name = player.name.as_deref().unwrap_or("<unnamed>");
        println!(
            "  player: id={} name={name} hull={}/{} pos=({:.1}, {:.1})",
            player.id, player.hull_hp, player.max_hull_hp, player.position_x, player.position_y
        );
    }
}

fn print_presentation(model: &PresentationModel) {
    let credits = model
        .credits
        .map(|credits| credits.to_string())
        .unwrap_or_else(|| "n/a".to_string());
    let player = model.player_name.as_deref().unwrap_or("n/a");
    println!(
        "presentation: screen={} credits={credits} player={player} activities={} empty_activities={}",
        model.screen.name(),
        model.activities.len(),
        model.empty_activities()
    );
    if let Some(dialogue) = &model.dialogue {
        println!(
            "  dialogue: \"{}\" speaker={} choices={} terminal={}",
            dialogue.title,
            dialogue.speaker,
            dialogue.choices.len(),
            dialogue.terminal
        );
    }
    if let Some(combat) = &model.combat {
        println!(
            "  combat: turn={} ticks={}/{} target={}",
            combat.turn_number,
            combat.tick_remaining,
            combat.ticks_total,
            combat.target_id.as_deref().unwrap_or("none")
        );
    }
    if !model.weapons.is_empty() {
        let targeted = model
            .weapons
            .iter()
            .filter(|weapon| weapon.target_id.is_some())
            .count();
        println!("  weapons: {} (targeted {targeted})", model.weapons.len());
    }
    for activity in &model.activities {
        println!(
            "  activity: id={} status={} can_accept={} can_turn_in={} progress={}",
            activity.id,
            status_name(activity.status),
            activity.can_accept,
            activity.can_turn_in,
            activity.progress
        );
    }
    if let Some(market) = &model.market {
        let buyable = market.offers.iter().filter(|offer| offer.can_buy).count();
        println!(
            "  market: offers={} buyable={}",
            market.offers.len(),
            buyable
        );
    }
}

fn status_name(status: RenderActivityStatus) -> &'static str {
    match status {
        RenderActivityStatus::Available => "AVAILABLE",
        RenderActivityStatus::Active => "ACTIVE",
        RenderActivityStatus::ReadyToTurnIn => "READY_TO_TURN_IN",
    }
}

fn phase_name(phase: RenderWorldPhase) -> &'static str {
    match phase {
        RenderWorldPhase::Planning => "PLANNING",
        RenderWorldPhase::Resolving => "RESOLVING",
    }
}

fn camera_mode_name(mode: RenderCameraMode) -> &'static str {
    match mode {
        RenderCameraMode::Orbit => "ORBIT",
        RenderCameraMode::Chase => "CHASE",
        RenderCameraMode::FirstPerson => "FIRST_PERSON",
    }
}

fn location_name(kind: RenderLocationKind) -> &'static str {
    match kind {
        RenderLocationKind::Space => "SPACE",
        RenderLocationKind::Planet => "PLANET",
        RenderLocationKind::Facility => "FACILITY",
    }
}
