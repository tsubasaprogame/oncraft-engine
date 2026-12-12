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

/// Draw a screen-space line as one two-triangle quad. Used by transform
/// gizmos; the thickness is in pixels and the ends are square.
pub fn push_line(
    frame: &mut OverlayFrame,
    width: f32,
    height: f32,
    from: [f32; 2],
    to: [f32; 2],
    thickness: f32,
    color: [f32; 4],
) {
    let dx = to[0] - from[0];
    let dy = to[1] - from[1];
    let length = dx.hypot(dy);
    if !length.is_finite() || length < 1.0e-4 || !thickness.is_finite() || thickness <= 0.0 {
        return;
    }
    let half = thickness * 0.5;
    let nx = -dy / length * half;
    let ny = dx / length * half;
    let corners = [
        [from[0] + nx, from[1] + ny],
        [from[0] - nx, from[1] - ny],
        [to[0] + nx, to[1] + ny],
        [from[0] - nx, from[1] - ny],
        [to[0] - nx, to[1] - ny],
        [to[0] + nx, to[1] + ny],
    ];
    for [x, y] in corners {
        frame.solid.push(SolidVertex {
            position: [clip_x(x, width), clip_y(y, height)],
            color,
        });
    }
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn line_emits_one_quad_in_clip_space() {
        let mut frame = OverlayFrame::default();
        push_line(
            &mut frame,
            100.0,
            50.0,
            [10.0, 10.0],
            [90.0, 40.0],
            3.0,
            [1.0, 0.0, 0.0, 1.0],
        );
        assert_eq!(6, frame.solid.len());
        for vertex in &frame.solid {
            assert!(vertex.position[0].abs() <= 1.0, "{:?}", vertex.position);
            assert!(vertex.position[1].abs() <= 1.0, "{:?}", vertex.position);
        }
    }

    #[test]
    fn degenerate_or_zero_thickness_lines_are_skipped() {
        let mut frame = OverlayFrame::default();
        push_line(
            &mut frame,
            100.0,
            50.0,
            [10.0, 10.0],
            [10.0, 10.0],
            3.0,
            [1.0; 4],
        );
        push_line(
            &mut frame,
            100.0,
            50.0,
            [0.0, 0.0],
            [50.0, 50.0],
            0.0,
            [1.0; 4],
        );
        assert!(frame.solid.is_empty());
    }
}
