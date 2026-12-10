//! UI-примитивы B8 для экранов клиента.
//!
//! Панель, прямоугольник, текст в произвольной точке и квад глифа. Экраны
//! собираются из этих вызовов, поэтому новый экран макета переносится без
//! собственной системы координат и без дублирования клип-перевода.

use crate::overlay::{OverlayFrame, OverlayVertex, SolidVertex};
use crate::text::{self, GlyphAtlas, TextQuad};

/// Залить прямоугольник в пиксельных координатах.
pub fn push_rect(
    frame: &mut OverlayFrame,
    width: f32,
    height: f32,
    rect: [f32; 4],
    color: [f32; 4],
) {
    let x0 = clip_x(rect[0], width);
    let x1 = clip_x(rect[2], width);
    let y0 = clip_y(rect[1], height);
    let y1 = clip_y(rect[3], height);
    for position in [[x0, y0], [x1, y0], [x1, y1], [x0, y0], [x1, y1], [x0, y1]] {
        frame.solid.push(SolidVertex { position, color });
    }
}

/// Панель B8: заливка и рамка толщиной 1 px.
pub fn push_panel(
    frame: &mut OverlayFrame,
    width: f32,
    height: f32,
    rect: [f32; 4],
    fill: [f32; 4],
    border: [f32; 4],
) {
    let [x, y, x1, y1] = rect;
    let w = x1 - x;
    let h = y1 - y;
    push_rect(frame, width, height, rect, fill);
    if border[3] <= 0.0 {
        return;
    }
    let t = 1.0;
    push_rect(frame, width, height, [x, y, x + w, y + t], border);
    push_rect(frame, width, height, [x, y + h - t, x + w, y + h], border);
    push_rect(frame, width, height, [x, y, x + t, y + h], border);
    push_rect(frame, width, height, [x + w - t, y, x + w, y + h], border);
}

/// Добавить квад глифа с переводом пикселей в клип.
pub fn push_quad(
    vertices: &mut Vec<OverlayVertex>,
    quad: TextQuad,
    color: [f32; 4],
    width: f32,
    height: f32,
) {
    let x0 = clip_x(quad.x, width);
    let x1 = clip_x(quad.x + quad.width, width);
    // Пиксельный y растёт вниз, клип — вверх.
    let y0 = clip_y(quad.y, height);
    let y1 = clip_y(quad.y + quad.height, height);
    let corners = [
        ([x0, y0], [quad.u0, quad.v0]),
        ([x1, y0], [quad.u1, quad.v0]),
        ([x1, y1], [quad.u1, quad.v1]),
        ([x0, y0], [quad.u0, quad.v0]),
        ([x1, y1], [quad.u1, quad.v1]),
        ([x0, y1], [quad.u0, quad.v1]),
    ];
    for (position, uv) in corners {
        vertices.push(OverlayVertex {
            position,
            uv,
            color,
        });
    }
}

/// Нарисовать строку в произвольной точке и записать её в список строк кадра.
// Clippy counts nine parameters. This helper is the published UI-kit text
// entry point used by every screen; merging position/size into structs would
// change that API, so the explicit list is intentional.
#[allow(clippy::too_many_arguments)]
pub fn draw_text_at(
    frame: &mut OverlayFrame,
    atlas: &GlyphAtlas,
    text: &str,
    x: f32,
    y: f32,
    scale: f32,
    color: [f32; 4],
    width: f32,
    height: f32,
) {
    frame.lines.push(text.to_string());
    for quad in text::layout(atlas, text, [x, y], scale) {
        push_quad(&mut frame.vertices, quad, color, width, height);
    }
}

pub fn clip_x(pixels: f32, width: f32) -> f32 {
    pixels / width * 2.0 - 1.0
}

pub fn clip_y(pixels: f32, height: f32) -> f32 {
    1.0 - pixels / height * 2.0
}
