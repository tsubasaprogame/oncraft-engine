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

/// Intersect two screen-space rectangles `[x0, y0, x1, y1]` in pixels.
///
/// Returns `None` when the intersection is empty or degenerate, so callers
/// can skip geometry that a scroll viewport or container fully clips.
pub fn intersect_rect(a: [f32; 4], b: [f32; 4]) -> Option<[f32; 4]> {
    let x0 = a[0].max(b[0]);
    let y0 = a[1].max(b[1]);
    let x1 = a[2].min(b[2]);
    let y1 = a[3].min(b[3]);
    if x1 <= x0 || y1 <= y0 {
        None
    } else {
        Some([x0, y0, x1, y1])
    }
}

/// Залить прямоугольник, обрезанный прямоугольником `clip`.
pub fn push_rect_clipped(
    frame: &mut OverlayFrame,
    width: f32,
    height: f32,
    rect: [f32; 4],
    clip: [f32; 4],
    color: [f32; 4],
) {
    if let Some(visible) = intersect_rect(rect, clip) {
        push_rect(frame, width, height, visible, color);
    }
}

/// Панель B8 с заливкой и рамкой, обрезанная прямоугольником `clip`.
///
/// Исходные внешние границы сохраняются: при прокрутке обрезанный край не
/// получает искусственной рамки, а видимые части рамки остаются на месте.
pub fn push_panel_clipped(
    frame: &mut OverlayFrame,
    width: f32,
    height: f32,
    rect: [f32; 4],
    clip: [f32; 4],
    fill: [f32; 4],
    border: [f32; 4],
) {
    let Some(visible) = intersect_rect(rect, clip) else {
        return;
    };
    push_rect(frame, width, height, visible, fill);
    if border[3] <= 0.0 {
        return;
    }
    let [x, y, x1, y1] = rect;
    let w = x1 - x;
    let h = y1 - y;
    let t = 1.0;
    for piece in [
        [x, y, x + w, y + t],
        [x, y + h - t, x + w, y + h],
        [x, y, x + t, y + h],
        [x + w - t, y, x + w, y + h],
    ] {
        if let Some(piece) = intersect_rect(piece, clip) {
            push_rect(frame, width, height, piece, border);
        }
    }
}

/// Crop a glyph/image quad to `clip`, preserving texture coordinates.
///
/// `clip` and the quad are in screen-space pixels with y growing down. The
/// returned quad has the same UV orientation as the input, with its UV range
/// narrowed linearly to the visible part.
pub fn clip_quad(quad: TextQuad, clip: [f32; 4]) -> Option<TextQuad> {
    if !(quad.width > 0.0 && quad.height > 0.0) {
        return None;
    }
    let x0 = quad.x.max(clip[0]);
    let y0 = quad.y.max(clip[1]);
    let x1 = (quad.x + quad.width).min(clip[2]);
    let y1 = (quad.y + quad.height).min(clip[3]);
    if x1 <= x0 || y1 <= y0 {
        return None;
    }
    let lerp = |a: f32, b: f32, t: f32| a + (b - a) * t;
    let tx0 = (x0 - quad.x) / quad.width;
    let tx1 = (x1 - quad.x) / quad.width;
    let ty0 = (y0 - quad.y) / quad.height;
    let ty1 = (y1 - quad.y) / quad.height;
    Some(TextQuad {
        x: x0,
        y: y0,
        width: x1 - x0,
        height: y1 - y0,
        u0: lerp(quad.u0, quad.u1, tx0),
        v0: lerp(quad.v0, quad.v1, ty0),
        u1: lerp(quad.u0, quad.u1, tx1),
        v1: lerp(quad.v0, quad.v1, ty1),
    })
}

/// Нарисовать строку, обрезанную прямоугольником `clip`.
///
/// Строка попадает в `frame.lines` только если хотя бы один её глиф видим
/// (или строка пустая), чтобы диагностический список совпадал с кадром.
#[allow(clippy::too_many_arguments)]
pub fn draw_text_at_clipped(
    frame: &mut OverlayFrame,
    atlas: &GlyphAtlas,
    text: &str,
    x: f32,
    y: f32,
    scale: f32,
    color: [f32; 4],
    width: f32,
    height: f32,
    clip: [f32; 4],
) {
    let mut visible = false;
    for quad in text::layout(atlas, text, [x, y], scale) {
        let Some(quad) = clip_quad(quad, clip) else {
            continue;
        };
        push_quad(&mut frame.vertices, quad, color, width, height);
        visible = true;
    }
    if visible || text.is_empty() {
        frame.lines.push(text.to_string());
    }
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

    #[test]
    fn clipped_rect_is_intersected_and_fully_hidden_rects_are_skipped() {
        let mut frame = OverlayFrame::default();
        push_rect_clipped(
            &mut frame,
            100.0,
            100.0,
            [10.0, 10.0, 60.0, 60.0],
            [0.0, 0.0, 40.0, 40.0],
            [1.0, 0.0, 0.0, 1.0],
        );
        assert_eq!(6, frame.solid.len());
        // x=40..60 is clipped: the rightmost vertices map to pixel 40.
        let right = clip_x(40.0, 100.0);
        assert!(frame
            .solid
            .iter()
            .any(|vertex| (vertex.position[0] - right).abs() < 1e-5));
        push_rect_clipped(
            &mut frame,
            100.0,
            100.0,
            [70.0, 70.0, 90.0, 90.0],
            [0.0, 0.0, 40.0, 40.0],
            [1.0, 0.0, 0.0, 1.0],
        );
        assert_eq!(6, frame.solid.len());
        assert_eq!(None, intersect_rect([0.0; 4], [0.0, 0.0, 10.0, 10.0]));
    }

    #[test]
    fn clip_quad_crops_geometry_and_uv_together() {
        let quad = TextQuad {
            x: 10.0,
            y: 20.0,
            width: 40.0,
            height: 20.0,
            u0: 0.0,
            v0: 0.0,
            u1: 1.0,
            v1: 1.0,
        };
        let clipped = clip_quad(quad, [30.0, 25.0, 100.0, 100.0]).expect("partially visible");
        assert_eq!(30.0, clipped.x);
        assert_eq!(25.0, clipped.y);
        assert_eq!(20.0, clipped.width);
        assert_eq!(15.0, clipped.height);
        assert!((clipped.u0 - 0.5).abs() < 1e-6);
        assert!((clipped.u1 - 1.0).abs() < 1e-6);
        assert!((clipped.v0 - 0.25).abs() < 1e-6);
        assert!((clipped.v1 - 1.0).abs() < 1e-6);
        assert!(clip_quad(quad, [0.0, 0.0, 5.0, 5.0]).is_none());
    }

    #[test]
    fn clipped_text_omits_fully_hidden_lines() {
        let atlas = GlyphAtlas::embedded(crate::text::DEFAULT_FONT_PX).expect("atlas");
        let mut frame = OverlayFrame::default();
        draw_text_at_clipped(
            &mut frame,
            &atlas,
            "visible",
            10.0,
            10.0,
            0.6,
            [1.0; 4],
            100.0,
            50.0,
            [0.0, 0.0, 100.0, 50.0],
        );
        assert_eq!(1, frame.lines.len());
        assert!(!frame.vertices.is_empty());
        let before = frame.vertices.len();
        draw_text_at_clipped(
            &mut frame,
            &atlas,
            "hidden",
            10.0,
            80.0,
            0.6,
            [1.0; 4],
            100.0,
            50.0,
            [0.0, 0.0, 100.0, 50.0],
        );
        assert_eq!(1, frame.lines.len());
        assert_eq!(before, frame.vertices.len());
    }
}
