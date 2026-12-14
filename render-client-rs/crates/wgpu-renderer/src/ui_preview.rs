//! CPU rasterizer for `OverlayFrame`, used only by tests and the visual
//! review workflow. The real client draws the same triangles on the GPU; this
//! module exists so a screen can be inspected without a window, which matters
//! on hosts where a live GPU run is forbidden.

#![cfg(test)]

use crate::overlay::OverlayFrame;
use crate::text::GlyphAtlas;
use std::path::PathBuf;

/// Supersampling factor of the CPU preview. Triangles and glyph quads are
/// rasterized at 4x and box-filtered down, so an edge that a GPU would
/// multisample does not show pixel-centre stepping in the PNG. Preview only:
/// the live client pays no cost for this.
const SUPERSAMPLE: u32 = 4;

/// Render an overlay frame into RGBA8 pixels.
pub fn render(frame: &OverlayFrame, atlas: &GlyphAtlas, width: u32, height: u32) -> Vec<u8> {
    let samples_w = width * SUPERSAMPLE;
    let samples_h = height * SUPERSAMPLE;
    let mut pixels = vec![0u8; (samples_w * samples_h * 4) as usize];
    let bg = crate::b8::palette::BG;
    for chunk in pixels.as_chunks_mut::<4>().0 {
        *chunk = [to_byte(bg[0]), to_byte(bg[1]), to_byte(bg[2]), 255];
    }

    for triangle in frame.solid.as_chunks::<3>().0 {
        let points = [
            clip_to_pixels(triangle[0].position, samples_w, samples_h),
            clip_to_pixels(triangle[1].position, samples_w, samples_h),
            clip_to_pixels(triangle[2].position, samples_w, samples_h),
        ];
        let colors = [triangle[0].color, triangle[1].color, triangle[2].color];
        raster(&mut pixels, samples_w, samples_h, points, colors, None);
    }

    for quad in frame.vertices.as_chunks::<6>().0 {
        let first = quad[0];
        let last = quad[2];
        // The quad is axis aligned, so the derivative along each axis is the
        // texel density in that axis. `fwidth` reports the larger component;
        // clip-space Y grows upwards while pixels grow downwards, hence `abs`.
        let quad_width = ((last.position[0] - first.position[0]) * 0.5 * width as f32).abs();
        let quad_height = ((last.position[1] - first.position[1]) * 0.5 * height as f32).abs();
        let density_x =
            (last.uv[0] - first.uv[0]).abs() * atlas.width as f32 / quad_width.max(1.0e-3);
        let density_y =
            (last.uv[1] - first.uv[1]).abs() * atlas.height as f32 / quad_height.max(1.0e-3);
        let texels_per_pixel = density_x.max(density_y);
        // Same quantity the shader gets from `fwidth`: how much of the stored
        // distance range one screen pixel covers.
        let gradient = texels_per_pixel / (2.0 * atlas.sdf_spread.max(1.0e-3));
        for indices in [[0usize, 1, 2], [3, 4, 5]] {
            let vertices = [quad[indices[0]], quad[indices[1]], quad[indices[2]]];
            let points = [
                clip_to_pixels(vertices[0].position, samples_w, samples_h),
                clip_to_pixels(vertices[1].position, samples_w, samples_h),
                clip_to_pixels(vertices[2].position, samples_w, samples_h),
            ];
            let colors = [vertices[0].color, vertices[1].color, vertices[2].color];
            raster(
                &mut pixels,
                samples_w,
                samples_h,
                points,
                colors,
                Some(GlyphSample {
                    uvs: [vertices[0].uv, vertices[1].uv, vertices[2].uv],
                    atlas,
                    gradient,
                }),
            );
        }
    }

    downsample(&pixels, samples_w, width, height)
}

/// Box-filter the supersampled buffer down to the output size. Averaging is
/// done in linear light, the same space the overlay blends in, so thin lines
/// keep their weight instead of fading through gamma.
fn downsample(src: &[u8], samples_w: u32, width: u32, height: u32) -> Vec<u8> {
    let mut out = vec![0u8; (width * height * 4) as usize];
    let sample_count = f32::from(SUPERSAMPLE as u16).powi(2);
    for y in 0..height {
        for x in 0..width {
            let mut color = [0.0f32; 3];
            let mut alpha = 0.0f32;
            for dy in 0..SUPERSAMPLE {
                for dx in 0..SUPERSAMPLE {
                    let source = (((y * SUPERSAMPLE + dy) * samples_w + (x * SUPERSAMPLE + dx)) * 4)
                        as usize;
                    for (channel, value) in color.iter_mut().enumerate() {
                        *value += srgb_to_linear(f32::from(src[source + channel]) / 255.0);
                    }
                    alpha += f32::from(src[source + 3]) / 255.0;
                }
            }
            let target = ((y * width + x) * 4) as usize;
            for (channel, value) in color.iter().enumerate() {
                out[target + channel] = to_byte(linear_to_srgb(value / sample_count));
            }
            out[target + 3] = to_byte(alpha / sample_count);
        }
    }
    out
}

fn to_byte(value: f32) -> u8 {
    (value.clamp(0.0, 1.0) * 255.0).round() as u8
}

fn clip_to_pixels(position: [f32; 2], width: u32, height: u32) -> [f32; 2] {
    [
        (position[0] + 1.0) * 0.5 * width as f32,
        (1.0 - position[1]) * 0.5 * height as f32,
    ]
}

/// Glyph quads sample the distance-field atlas instead of using vertex colour
/// coverage. `gradient` is texels per screen pixel over `2 * spread`, the same
/// quantity the overlay shader derives from `fwidth`.
#[derive(Clone, Copy)]
struct GlyphSample<'a> {
    uvs: [[f32; 2]; 3],
    atlas: &'a GlyphAtlas,
    gradient: f32,
}

fn raster(
    pixels: &mut [u8],
    width: u32,
    height: u32,
    points: [[f32; 2]; 3],
    colors: [[f32; 4]; 3],
    glyph: Option<GlyphSample<'_>>,
) {
    let min_x = points
        .iter()
        .map(|point| point[0])
        .fold(f32::MAX, f32::min)
        .floor()
        .max(0.0) as i32;
    let max_x = points
        .iter()
        .map(|point| point[0])
        .fold(f32::MIN, f32::max)
        .ceil()
        .min(width as f32) as i32;
    let min_y = points
        .iter()
        .map(|point| point[1])
        .fold(f32::MAX, f32::min)
        .floor()
        .max(0.0) as i32;
    let max_y = points
        .iter()
        .map(|point| point[1])
        .fold(f32::MIN, f32::max)
        .ceil()
        .min(height as f32) as i32;

    let area = edge(points[0], points[1], points[2]);
    if area.abs() < 1.0e-6 {
        return;
    }

    for y in min_y..max_y {
        for x in min_x..max_x {
            // Solids are supersampled for geometric anti-aliasing. Glyph
            // quads are sampled once per *output* pixel at its centre, which
            // is what the GPU sampler does at 1x: with pixel-snapped origins
            // that reads the glyph bitmap 1:1 instead of smearing every
            // letter across neighbouring texels.
            let sample = if glyph.is_some() {
                let step = f32::from(SUPERSAMPLE as u16);
                let center = step * 0.5;
                [
                    (x as f32 / step).floor() * step + center,
                    (y as f32 / step).floor() * step + center,
                ]
            } else {
                [x as f32 + 0.5, y as f32 + 0.5]
            };
            let w0 = edge(points[1], points[2], sample) / area;
            let w1 = edge(points[2], points[0], sample) / area;
            let w2 = 1.0 - w0 - w1;
            if w0 < 0.0 || w1 < 0.0 || w2 < 0.0 {
                continue;
            }
            let mut color = [
                colors[0][0] * w0 + colors[1][0] * w1 + colors[2][0] * w2,
                colors[0][1] * w0 + colors[1][1] * w1 + colors[2][1] * w2,
                colors[0][2] * w0 + colors[1][2] * w1 + colors[2][2] * w2,
                colors[0][3] * w0 + colors[1][3] * w1 + colors[2][3] * w2,
            ];
            if let Some(glyph) = glyph {
                let u = glyph.uvs[0][0] * w0 + glyph.uvs[1][0] * w1 + glyph.uvs[2][0] * w2;
                let v = glyph.uvs[0][1] * w0 + glyph.uvs[1][1] * w1 + glyph.uvs[2][1] * w2;
                let distance = sample_atlas(glyph.atlas, u, v);
                let edge = 0.5 * glyph.gradient.max(1.0e-4);
                color[3] *= smoothstep(0.5 - edge, 0.5 + edge, distance);
            }
            blend(pixels, width, x, y, color);
        }
    }
}

fn edge(a: [f32; 2], b: [f32; 2], c: [f32; 2]) -> f32 {
    (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])
}

fn sample_atlas(atlas: &GlyphAtlas, u: f32, v: f32) -> f32 {
    // Bilinear, matching the linear sampler the overlay pipeline binds. A
    // nearest lookup would turn a half-pixel glyph offset into a hard step.
    let width = atlas.width as f32;
    let height = atlas.height as f32;
    let x = (u.clamp(0.0, 1.0) * width - 0.5).max(0.0);
    let y = (v.clamp(0.0, 1.0) * height - 0.5).max(0.0);
    let x0 = x.floor() as u32;
    let y0 = y.floor() as u32;
    let x1 = (x0 + 1).min(atlas.width - 1);
    let y1 = (y0 + 1).min(atlas.height - 1);
    let fx = x - x0 as f32;
    let fy = y - y0 as f32;
    let texel = |x: u32, y: u32| {
        atlas
            .pixels
            .get((y * atlas.width + x) as usize)
            .copied()
            .unwrap_or(0) as f32
            / 255.0
    };
    let top = texel(x0, y0) * (1.0 - fx) + texel(x1, y0) * fx;
    let bottom = texel(x0, y1) * (1.0 - fx) + texel(x1, y1) * fx;
    top * (1.0 - fy) + bottom * fy
}

fn blend(pixels: &mut [u8], width: u32, x: i32, y: i32, color: [f32; 4]) {
    let alpha = color[3].clamp(0.0, 1.0);
    if alpha <= 0.0 {
        return;
    }
    let index = ((y as u32 * width + x as u32) * 4) as usize;
    for channel in 0..3 {
        let dst = pixels[index + channel] as f32 / 255.0;
        let src = linear_to_srgb(color[channel]);
        pixels[index + channel] = to_byte(src * alpha + dst * (1.0 - alpha));
    }
    let dst_alpha = pixels[index + 3] as f32 / 255.0;
    pixels[index + 3] = to_byte(alpha + dst_alpha * (1.0 - alpha));
}

/// Vertex colours in `OverlayFrame` are linear; the PNG stores sRGB.
fn linear_to_srgb(value: f32) -> f32 {
    let value = value.clamp(0.0, 1.0);
    if value <= 0.003_131 {
        value * 12.92
    } else {
        1.055 * value.powf(1.0 / 2.4) - 0.055
    }
}

/// Hermite ramp, the WGSL `smoothstep` the overlay shader uses for the glyph
/// distance field.
fn smoothstep(edge0: f32, edge1: f32, value: f32) -> f32 {
    let t = ((value - edge0) / (edge1 - edge0)).clamp(0.0, 1.0);
    t * t * (3.0 - 2.0 * t)
}

fn srgb_to_linear(value: f32) -> f32 {
    let value = value.clamp(0.0, 1.0);
    if value <= 0.040_45 {
        value / 12.92
    } else {
        ((value + 0.055) / 1.055).powf(2.4)
    }
}

/// Render a frame, write the PNG and return both its path and the pixels.
/// Goldens hash the same pixels, so each screen is rasterized only once.
pub fn save(
    frame: &OverlayFrame,
    atlas: &GlyphAtlas,
    width: u32,
    height: u32,
    name: &str,
) -> (PathBuf, Vec<u8>) {
    let pixels = render(frame, atlas, width, height);
    (write_png(&pixels, width, height, name), pixels)
}

fn write_png(pixels: &[u8], width: u32, height: u32, name: &str) -> PathBuf {
    let dir = preview_dir();
    std::fs::create_dir_all(&dir).expect("preview dir");
    let path = dir.join(format!("{name}.png"));
    let file = std::fs::File::create(&path).expect("preview file");
    let mut encoder = png::Encoder::new(std::io::BufWriter::new(file), width, height);
    encoder.set_color(png::ColorType::Rgba);
    encoder.set_depth(png::BitDepth::Eight);
    let mut writer = encoder.write_header().expect("png header");
    writer.write_image_data(pixels).expect("png data");
    path
}

/// FNV-1a over RGBA bytes: a compact fingerprint of a whole rendered frame.
fn digest(pixels: &[u8]) -> u64 {
    let mut hash = 0xcbf2_9ce4_8422_2325u64;
    for byte in pixels {
        hash ^= u64::from(*byte);
        hash = hash.wrapping_mul(0x0000_0100_0000_01b3);
    }
    hash
}

fn preview_dir() -> PathBuf {
    if let Ok(dir) = std::env::var("ONCRAFT_UI_PREVIEW_DIR") {
        return PathBuf::from(dir);
    }
    std::env::temp_dir().join("oncraft-ui-preview")
}

/// Font sheet: every role rendered once, used to judge hierarchy by eye.
pub fn font_sheet(fonts: &crate::b8::Fonts<'_>, width: u32, height: u32) -> OverlayFrame {
    use crate::b8::{palette, Paint, Role};
    let mut paint = Paint::new(fonts, width as f32, height as f32);
    paint.rect([0.0, 0.0, width as f32, height as f32], palette::PANEL);
    let mut y = 24.0;
    for role in [
        Role::Page,
        Role::Display,
        Role::Heading,
        Role::Body,
        Role::Small,
        Role::Eyebrow,
    ] {
        paint.text(role, "Командный центр Земля", 24.0, y, palette::INK);
        let value = format!("{:?} · {} px", role, role.px());
        paint.text_right(
            Role::Eyebrow,
            &value,
            width as f32 - 24.0,
            y + 4.0,
            palette::FAINT,
        );
        y += fonts.line_height(role) + 16.0;
    }
    paint.frame
}

#[cfg(test)]
mod tests {
    use oncraft_client_core::PresentationModel;
    use oncraft_protocol::{decode_server_line, RenderServerMessage};

    const SHIP: &str = r#"{
        "schemaVersion":1,"type":"SNAPSHOT","sequence":14,"tick":140,"systemId":"sol",
        "worldPhase":"PLANNING","bodies":[],
        "ships":[{"id":"player","player":true,"position":{"x":0.0,"y":0.0},
            "heading":0.0,"speed":0.0,"hullHp":150,"maxHullHp":200,
            "shieldHp":40,"maxShieldHp":100,"shieldReductionPercent":20,
            "modelId":"mk1",
            "modules":[
                {"slotIndex":0,"moduleId":"laser_mk1","enabled":true,"energyAllocation":100},
                {"slotIndex":1,"moduleId":"shield_mk1","enabled":false,"energyAllocation":50,"broken":true},
                {"slotIndex":2,"moduleId":"engine_mk1","enabled":true,"energyAllocation":75},
                {"slotIndex":3,"moduleId":"reactor_mk1","enabled":true,"energyAllocation":100},
                {"slotIndex":4,"moduleId":"scanner_mk1","enabled":true,"energyAllocation":25}
            ],
            "weapons":[
                {"slotIndex":0,"moduleId":"laser_mk1","damage":8,"range":200,"initiative":5,"damageType":"KINETIC"},
                {"slotIndex":2,"moduleId":"missile_mk1","damage":22,"range":420,"initiative":7,"damageType":"KINETIC"}
            ]}],
        "location":{"kind":"SPACE","systemId":"sol"},
        "interaction":{"credits":12480,
            "player":{"playerId":"player","name":"Владелец"},
            "fuel":{"amount":18,"capacity":30,"refuelCost":40,"canRefuel":true},
            "cargo":{"used":12,"capacity":200}}
    }"#;

    fn space_model() -> PresentationModel {
        let snapshot = match decode_server_line(SHIP).expect("snapshot") {
            RenderServerMessage::Snapshot(snapshot) => snapshot,
            other => panic!("expected snapshot, got {other:?}"),
        };
        PresentationModel::from_snapshot(&snapshot)
    }

    fn ship_model() -> PresentationModel {
        let mut model = space_model();
        model.ship_screen_open = true;
        model.selected_slot = Some(1);
        model
    }

    /// Rasterize once, keep the PNG for human review and pin the whole frame
    /// with a pixel digest. On a mismatch the new digest and PNG path print;
    /// when the visual change is intended, update the constant to match.
    fn golden(
        name: &str,
        frame: &crate::overlay::OverlayFrame,
        atlas: &crate::text::GlyphAtlas,
        width: u32,
        height: u32,
        expected: u64,
    ) {
        let (path, pixels) = super::save(frame, atlas, width, height, name);
        let actual = super::digest(&pixels);
        assert_eq!(
            expected,
            actual,
            "golden `{name}` changed ({}): expected {expected:#018x}, got {actual:#018x}",
            path.display()
        );
    }

    #[test]
    fn renders_the_ship_screen() {
        let atlas = crate::text::GlyphAtlas::embedded_cuts(&crate::b8::SIZES).expect("fonts");
        let frame = crate::overlay::build_overlay(&ship_model(), [1280, 720], &atlas);
        assert!(
            frame.missing_glyphs.is_empty(),
            "{:?}",
            frame.missing_glyphs
        );
        golden(
            "ship-screen",
            &frame,
            &atlas,
            1280,
            720,
            0x9529_0bd7_b3ea_4ae3,
        );
    }

    const MARKET: &str = r#"{
        "schemaVersion":1,"type":"SNAPSHOT","sequence":15,"tick":150,"systemId":"sol",
        "worldPhase":"PLANNING","bodies":[],"ships":[],
        "location":{"kind":"FACILITY","systemId":"sol","facilityId":"market"},
        "interaction":{"credits":12480,"market":{"offers":[
            {"templateId":"laser_mk1","kind":"module","price":120,"stock":6,
             "ownedCount":1,"canBuy":true,"sellPrice":70,
             "sellableInstanceIds":["inst-1"]},
            {"templateId":"shield_mk1","kind":"module","price":340,"stock":2,
             "ownedCount":0,"canBuy":true,"sellPrice":180},
            {"templateId":"fuel_cell","kind":"consumable","price":45,"stock":null,
             "ownedCount":3,"canBuy":false,"sellPrice":20}
        ]}}
    }"#;

    fn market_model() -> PresentationModel {
        let snapshot = match decode_server_line(MARKET).expect("snapshot") {
            RenderServerMessage::Snapshot(snapshot) => snapshot,
            other => panic!("expected snapshot, got {other:?}"),
        };
        let mut model = PresentationModel::from_snapshot(&snapshot);
        model.market_screen_open = true;
        model.market_selected = 0;
        model.market_quantity = 2;
        model
    }

    #[test]
    fn renders_the_market_screen() {
        let atlas = crate::text::GlyphAtlas::embedded_cuts(&crate::b8::SIZES).expect("fonts");
        let frame = crate::overlay::build_overlay(&market_model(), [1280, 720], &atlas);
        assert!(
            frame.missing_glyphs.is_empty(),
            "{:?}",
            frame.missing_glyphs
        );
        golden(
            "market-screen",
            &frame,
            &atlas,
            1280,
            720,
            0x84a6_8699_bbd0_cc6f,
        );
    }

    /// Space HUD at 1×: vitals, activities, target card and weapon dock; no
    /// keyboard hints.
    #[test]
    fn renders_the_space_hud() {
        let atlas = crate::text::GlyphAtlas::embedded_cuts(&crate::b8::SIZES).expect("fonts");
        let frame = crate::overlay::build_overlay(&space_model(), [1280, 720], &atlas);
        assert!(
            frame.missing_glyphs.is_empty(),
            "{:?}",
            frame.missing_glyphs
        );
        golden(
            "space-hud",
            &frame,
            &atlas,
            1280,
            720,
            0x6b9a_4018_9549_a934,
        );
    }

    /// The space HUD is laid out in logical pixels and rasterized into a
    /// physical surface, so a 125 % desktop must not shrink its type. Building
    /// at 1024×576 and rasterizing into 1280×720 is what the GPU does there.
    #[test]
    fn renders_the_space_hud_on_a_scaled_surface() {
        let atlas = crate::text::GlyphAtlas::embedded_cuts(&crate::b8::SIZES).expect("fonts");
        let frame = crate::overlay::build_overlay(&space_model(), [1024, 576], &atlas);
        assert!(!frame.lines.is_empty());
        assert!(
            frame.missing_glyphs.is_empty(),
            "{:?}",
            frame.missing_glyphs
        );
        golden(
            "space-hud-scaled",
            &frame,
            &atlas,
            1280,
            720,
            0xb4b4_051c_2f81_1f58,
        );
    }

    /// Facility fallback list: `Painter` now draws in B8 roles.
    #[test]
    fn renders_the_facility_screen() {
        let atlas = crate::text::GlyphAtlas::embedded_cuts(&crate::b8::SIZES).expect("fonts");
        let mut model = market_model();
        model.market_screen_open = false;
        let frame = crate::overlay::build_overlay(&model, [1280, 720], &atlas);
        assert!(
            frame.missing_glyphs.is_empty(),
            "{:?}",
            frame.missing_glyphs
        );
        golden(
            "facility-screen",
            &frame,
            &atlas,
            1280,
            720,
            0xefb3_7e99_4e4c_1c11,
        );
    }

    /// Right-click menu on the B8 design system: panel, accent border, rows.
    #[test]
    fn renders_the_context_menu() {
        let atlas = crate::text::GlyphAtlas::embedded_cuts(&crate::b8::SIZES).expect("fonts");
        let mut model = space_model();
        model.context_menu = Some(oncraft_client_core::ContextMenuView {
            x: 320.0,
            y: 140.0,
            items: vec![
                oncraft_client_core::ContextItemView {
                    label: "Курс сюда".to_string(),
                    enabled: true,
                },
                oncraft_client_core::ContextItemView {
                    label: "Атаковать".to_string(),
                    enabled: false,
                },
                oncraft_client_core::ContextItemView {
                    label: "Прыжок в sol".to_string(),
                    enabled: true,
                },
            ],
        });
        let frame = crate::overlay::build_overlay(&model, [1280, 720], &atlas);
        assert!(
            frame.missing_glyphs.is_empty(),
            "{:?}",
            frame.missing_glyphs
        );
        golden(
            "context-menu",
            &frame,
            &atlas,
            1280,
            720,
            0x9cf9_70c4_9b20_5dd2,
        );
    }

    /// Hover tooltip next to the cursor: B8 panel, kind eyebrow, title, facts.
    #[test]
    fn renders_the_hover_tooltip() {
        let atlas = crate::text::GlyphAtlas::embedded_cuts(&crate::b8::SIZES).expect("fonts");
        let mut model = space_model();
        model.hover = Some(oncraft_client_core::HoverTargetView {
            anchor: [620.0, 300.0],
            kind: oncraft_client_core::HoverKind::Ship,
            title: "raider".to_string(),
            lines: vec!["КОРПУС 80/100".to_string(), "ЩИТ 40/60 · 25%".to_string()],
        });
        let frame = crate::overlay::build_overlay(&model, [1280, 720], &atlas);
        assert!(
            frame.missing_glyphs.is_empty(),
            "{:?}",
            frame.missing_glyphs
        );
        golden(
            "hover-tooltip",
            &frame,
            &atlas,
            1280,
            720,
            0xc3eb_c571_84ff_cff9,
        );
    }

    #[test]
    fn renders_the_font_sheet() {
        let atlas = crate::text::GlyphAtlas::embedded_cuts(&crate::b8::SIZES).expect("fonts");
        let fonts = crate::b8::Fonts::new(&atlas);
        let frame = super::font_sheet(&fonts, 640, 360);
        golden(
            "font-sheet",
            &frame,
            &atlas,
            640,
            360,
            0x6852_523f_a033_a9ba,
        );
    }

    /// A glyph must keep its shape after the distance-field threshold: a
    /// gradient bug once made the whole quad a flat half-transparent block.
    #[test]
    fn sdf_glyph_keeps_a_hollow_centre() {
        let atlas = crate::text::GlyphAtlas::embedded_cuts(&crate::b8::SIZES).expect("fonts");
        let fonts = crate::b8::Fonts::new(&atlas);
        let mut paint = crate::b8::Paint::new(&fonts, 120.0, 70.0);
        paint.text(
            crate::b8::Role::Display,
            "О",
            20.0,
            20.0,
            crate::b8::palette::INK,
        );
        let pixels = super::render(&paint.frame, &atlas, 120, 70);
        let inked = |x: u32, y: u32| pixels[((y * 120 + x) * 4) as usize] > 90;
        let columns: Vec<u32> = (0..120).filter(|x| (0..70).any(|y| inked(*x, y))).collect();
        let rows: Vec<u32> = (0..70).filter(|y| (0..120).any(|x| inked(x, *y))).collect();
        assert!(!columns.is_empty() && !rows.is_empty(), "no glyph drawn");
        let box_area = (columns.len() * rows.len()) as f32;
        let ink_count = (0..70)
            .flat_map(|y| (0..120).map(move |x| (x, y)))
            .filter(|(x, y)| inked(*x, *y))
            .count() as f32;
        // A filled quad would cover the whole box; О is a ring around a counter.
        assert!(
            ink_count / box_area < 0.7,
            "glyph looks filled: {ink_count} of {box_area}"
        );
    }
}
