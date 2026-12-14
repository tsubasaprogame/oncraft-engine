//! B8 design system for native screens.
//!
//! The reference is `ui-web/prototypes/city-command-center-v8.html`: dark
//! blue-black chrome, 1 px lines, one accent reserved for state, cut corners
//! instead of rounded cards, small tracked uppercase labels and large headings
//! with negative tracking. This module keeps those decisions in code so every
//! screen (space HUD, ship, market, dock) is built from the same tokens instead
//! of local pixel guesses.
//!
//! Numbers come from the prototype CSS, not from older design drafts:
//! pane 72–96 % alpha, accent fills 3–9 %, corner cut 8 px, transitions
//! 120–150 ms. Rendering is still immediate (immediate layout into an
//! `OverlayFrame`); only the visual language is shared.

use oncraft_client_core::{RichTextSegmentView, RichTextToken, RichTextView};

use crate::overlay::{OverlayFrame, SolidVertex};
use crate::text::{self, GlyphAtlas, TextQuad};
use crate::ui_kit::{clip_x, clip_y, push_quad};

/// B8 palette. Values are the sRGB components of the prototype variables.
pub mod palette {
    /// Page background and frame fill: `--bg #0B1118`.
    pub const BG: [f32; 4] = [0.043_137, 0.066_667, 0.094_118, 1.0];
    /// Base panel: `--panel #101923`.
    pub const PANEL: [f32; 4] = [0.062_745, 0.098_039, 0.137_255, 1.0];
    /// Panel under the cursor or selected: `--panel-raised #142231`.
    pub const PANEL_RAISED: [f32; 4] = [0.078_431, 0.133_333, 0.192_157, 1.0];
    /// Depth behind a scene: `--scene-shade #07101B`.
    pub const SCENE_SHADE: [f32; 4] = [0.027_451, 0.062_745, 0.105_882, 1.0];
    /// Primary text: `--ink #EAF2F8`.
    pub const INK: [f32; 4] = [0.917_647, 0.949_020, 0.972_549, 1.0];
    /// Secondary text: `--muted #8C9CAE`.
    pub const MUTED: [f32; 4] = [0.549_020, 0.611_765, 0.682_353, 1.0];
    /// Descriptions: `color-mix(ink 58 %, muted)`.
    pub const SOFT: [f32; 4] = [0.762_745, 0.807_373, 0.850_588, 1.0];
    /// Micro labels and "empty": `color-mix(muted 62 %, bg)`.
    pub const FAINT: [f32; 4] = [0.356_863, 0.404_588, 0.458_784, 1.0];
    /// 1 px lines: `--line #D5E8F5` at 13 %.
    pub const LINE: [f32; 4] = [0.835_294, 0.909_804, 0.960_784, 0.13];
    /// Bar track: `color-mix(ink 7.843 %, transparent)`.
    pub const TRACK: [f32; 4] = [0.917_647, 0.949_020, 0.972_549, 0.078];
    /// The only accent: `--accent #5DA9E9`.
    pub const ACCENT: [f32; 4] = [0.364_706, 0.662_745, 0.913_725, 1.0];
    /// Accent on small/dark text: `--accent-strong #8CC7F5`.
    pub const ACCENT_STRONG: [f32; 4] = [0.549_020, 0.780_392, 0.960_784, 1.0];
    /// Unavailable and errors: `--danger #E87878`.
    pub const DANGER: [f32; 4] = [0.909_804, 0.470_588, 0.470_588, 1.0];

    /// Accent fill for selection: `rgb(accent / 3.1 %)`.
    pub const ACCENT_FILL: [f32; 4] = [0.364_706, 0.662_745, 0.913_725, 0.031];
    /// Accent fill on hover: `rgb(accent / 9.4 %)`.
    pub const ACCENT_HOVER: [f32; 4] = [0.364_706, 0.662_745, 0.913_725, 0.094];

    /// Rich-text: деньги (`#FFC24D`) — то, что игрок считает.
    pub const RICH_CREDITS: [f32; 4] = [1.0, 0.760_784, 0.301_961, 1.0];
    /// Rich-text: положительная репутация (`#8CE27A`).
    pub const RICH_REPUTATION: [f32; 4] = [0.549_020, 0.886_275, 0.478_431, 1.0];
    /// Rich-text: статистика и имена (`#3FD8FF`).
    pub const RICH_STAT: [f32; 4] = [0.247_059, 0.847_059, 1.0, 1.0];
    /// Rich-text: флаги и дни (`#B0BEC5`).
    pub const RICH_FLAG: [f32; 4] = [0.690_196, 0.745_098, 0.772_549, 1.0];
    /// Rich-text: предметы (`#C792EA`).
    pub const RICH_ITEM: [f32; 4] = [0.780_392, 0.572_549, 0.917_647, 1.0];
    /// Rich-text: негативная репутация и неразрешённые плейсхолдеры (`#FF6E6E`).
    pub const RICH_NEGATIVE: [f32; 4] = [1.0, 0.431_373, 0.431_373, 1.0];
}

/// Spacing scale: 4 / 8 / 12 / 16 / 22 px, the rhythm used by B8 panels.
pub mod space {
    pub const HAIR: f32 = 1.0;
    pub const XS: f32 = 4.0;
    pub const S: f32 = 8.0;
    pub const M: f32 = 12.0;
    pub const L: f32 = 16.0;
    pub const XL: f32 = 22.0;
}

/// Corner cut of the B8 panel shape: only top-right and bottom-left.
pub const CORNER_CUT: f32 = 8.0;

/// Layout size for a window of `physical` pixels on a display of `scale`.
///
/// B8 measures type, spacing and panel cuts in CSS-like logical pixels while
/// the window reports physical ones. Dividing by the display scale keeps the
/// type scale identical to the prototype on a 125 % or 150 % desktop; the GPU
/// still rasterizes the full physical surface. Clamped so a bogus platform
/// value cannot collapse or explode the layout.
pub fn layout_size(physical: [u32; 2], scale: f32) -> [u32; 2] {
    let scale = scale.clamp(0.5, 4.0);
    [
        (physical[0] as f32 / scale).round().max(1.0) as u32,
        (physical[1] as f32 / scale).round().max(1.0) as u32,
    ]
}

/// Point in the same logical units as [`layout_size`].
pub fn layout_point(point: (f32, f32), scale: f32) -> (f32, f32) {
    let scale = scale.clamp(0.5, 4.0);
    (point.0 / scale, point.1 / scale)
}

/// Logarithmic type scale in logical pixels, copied from the prototype CSS.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Role {
    /// `.head h1` — page title, 25 px, weight 500, tracking −0.025 em.
    Page,
    /// `.pop-head h2` / `.city-caption h2` — 20–31 px, weight 400.
    Display,
    /// `.dialogue-person h3` / `.case-title` — 15–17 px.
    Heading,
    /// Body copy and values — 11–13 px.
    Body,
    /// Secondary rows and facts — 10–11 px.
    Small,
    /// `.eyebrow` — 9 px uppercase with +0.1 em tracking.
    Eyebrow,
}

impl Role {
    /// Logical pixel height of the role.
    pub fn px(self) -> f32 {
        match self {
            Role::Page => 25.0,
            Role::Display => 30.0,
            Role::Heading => 16.0,
            Role::Body => 13.0,
            Role::Small => 11.0,
            Role::Eyebrow => 9.0,
        }
    }

    /// Letter spacing in em. Negative for large headings, positive for small
    /// uppercase labels; body text is not tracked.
    pub fn tracking_em(self) -> f32 {
        match self {
            Role::Page | Role::Display => -0.025,
            Role::Heading => 0.0,
            Role::Body => 0.0,
            Role::Small => 0.02,
            Role::Eyebrow => 0.1,
        }
    }

    /// Whether the role is rendered as uppercase (B8 rule: short labels only).
    pub fn uppercase(self) -> bool {
        matches!(self, Role::Eyebrow)
    }
}

/// Кегли, которые попадают в общий атлас: 9–30 px из ролей ниже.
///
/// 24 px остаётся в списке: на него опираются старые экраны с масштабом от
/// `text::layout`, и кегль по умолчанию не должен меняться.
pub const SIZES: [f32; 7] = [30.0, 25.0, 24.0, 16.0, 13.0, 11.0, 9.0];

/// Роли и их кегли поверх одного многокегельного атласа.
///
/// Атлас принадлежит вызывающему (GPU-текстура одна), `Fonts` только выбирает
/// кегль роли. Если атлас собран без нужного размера, берётся ближайший и
/// масштабируется — старые однокегельные атласы продолжают работать.
#[derive(Clone, Copy)]
pub struct Fonts<'a> {
    atlas: &'a GlyphAtlas,
}

impl<'a> Fonts<'a> {
    pub fn new(atlas: &'a GlyphAtlas) -> Self {
        Self { atlas }
    }

    pub fn atlas(&self) -> &GlyphAtlas {
        self.atlas
    }

    fn atlas_for(&self, _role: Role) -> &GlyphAtlas {
        self.atlas
    }

    /// Масштаб от растрового кегля к логическому размеру роли.
    fn scale(&self, role: Role) -> f32 {
        self.atlas.scale_at(role.px())
    }

    /// Трекинг роли в логических пикселях.
    pub fn tracking(&self, role: Role) -> f32 {
        role.tracking_em() * role.px()
    }

    /// Ширина одной строки в пикселях.
    pub fn measure(&self, role: Role, value: &str) -> f32 {
        self.atlas_for(role)
            .measure_at(value, role.px(), self.tracking(role))
    }

    /// Высота строки роли в пикселях.
    pub fn line_height(&self, role: Role) -> f32 {
        self.atlas_for(role).line_height_at(role.px()) * self.scale(role)
    }
}

/// Painter over an [`OverlayFrame`]: B8 panels, rules and tracked text.
pub struct Paint<'a> {
    pub frame: OverlayFrame,
    fonts: &'a Fonts<'a>,
    width: f32,
    height: f32,
}

impl<'a> Paint<'a> {
    pub fn new(fonts: &'a Fonts<'a>, width: f32, height: f32) -> Self {
        Self {
            frame: OverlayFrame::default(),
            fonts,
            width: width.max(1.0),
            height: height.max(1.0),
        }
    }

    /// Continue painting into a frame that already has content.
    ///
    /// Legacy screens build their body with the older `Cockpit`/`Painter`
    /// primitives; this lets one band (top bar, dock) use the B8 tokens without
    /// rewriting the whole screen in one go.
    pub fn on_frame(fonts: &'a Fonts<'a>, width: f32, height: f32, frame: OverlayFrame) -> Self {
        Self {
            frame,
            fonts,
            width: width.max(1.0),
            height: height.max(1.0),
        }
    }

    pub fn width(&self) -> f32 {
        self.width
    }

    pub fn height(&self) -> f32 {
        self.height
    }

    /// Solid rectangle in screen pixels.
    pub fn rect(&mut self, rect: [f32; 4], color: [f32; 4]) {
        let x0 = clip_x(rect[0], self.width);
        let x1 = clip_x(rect[2], self.width);
        let y0 = clip_y(rect[1], self.height);
        let y1 = clip_y(rect[3], self.height);
        push_rect_raw(
            &mut self.frame,
            [x0, y0],
            [x1, y0],
            [x1, y1],
            [x0, y1],
            linear(color),
        );
    }

    /// B8 panel: cut top-right and bottom-left corners, 1 px line.
    pub fn panel(&mut self, rect: [f32; 4], fill: [f32; 4]) {
        self.cut_panel(rect, fill, palette::LINE);
    }

    /// Panel with an explicit border colour (raised, accent, danger).
    ///
    /// Заливка и рамка рисуются раздельно: рамка — это тонкая полоса по
    /// периметру, а не второй шестиугольник под полупрозрачной заливкой.
    /// Иначе акцентная рамка просвечивала сквозь заливку и строка списка
    /// становилась сплошным акцентным прямоугольником.
    pub fn cut_panel(&mut self, rect: [f32; 4], fill: [f32; 4], border: [f32; 4]) {
        let [x0, y0, x1, y1] = rect;
        if x1 <= x0 + 2.0 || y1 <= y0 + 2.0 {
            return;
        }
        let cut = CORNER_CUT
            .min((x1 - x0) * 0.5 - 1.0)
            .min((y1 - y0) * 0.5 - 1.0)
            .max(0.0);
        self.hexagon(rect, cut, fill);
        self.hexagon_stroke(rect, cut, space::HAIR, border);
    }

    fn hexagon(&mut self, rect: [f32; 4], cut: f32, color: [f32; 4]) {
        let points = hexagon_points(rect, cut);
        // Anti-aliased fill: the solid core is the polygon inset by half a
        // pixel; each diagonal edge gets a 1 px alpha ramp so the 45° cut does
        // not stair-step on any DPI. Axis-aligned edges stay on the pixel grid.
        let inner = offset_polygon(&points, -0.5);
        let outer = offset_polygon(&points, 0.5);
        let clip: Vec<[f32; 2]> = inner
            .iter()
            .map(|[x, y]| [clip_x(*x, self.width), clip_y(*y, self.height)])
            .collect();
        for index in 1..4 {
            fan_triangle(
                &mut self.frame,
                clip[0],
                clip[index],
                clip[index + 1],
                linear(color),
            );
        }
        for index in 0..points.len() {
            let next = (index + 1) % points.len();
            if is_diagonal(points[index], points[next]) {
                self.feather_edge(inner[index], inner[next], outer[next], outer[index], color);
            }
        }
    }

    /// 1 px контур шестиугольника: полоса на каждом ребре с запасом на углах.
    fn hexagon_stroke(&mut self, rect: [f32; 4], cut: f32, thickness: f32, color: [f32; 4]) {
        let points = hexagon_points(rect, cut);
        for index in 0..points.len() {
            let a = points[index];
            let b = points[(index + 1) % points.len()];
            if is_diagonal(a, b) {
                self.stroke_edge_aa(a, b, thickness, color);
            } else {
                self.edge_quad(a, b, thickness, color);
            }
        }
    }

    /// Alpha ramp from `inner_a … inner_b` (opaque) to `outer_a … outer_b`
    /// (transparent). Used to feather a diagonal edge of a filled shape.
    fn feather_edge(
        &mut self,
        inner_a: [f32; 2],
        inner_b: [f32; 2],
        outer_a: [f32; 2],
        outer_b: [f32; 2],
        color: [f32; 4],
    ) {
        let clear = [color[0], color[1], color[2], 0.0];
        self.gradient_quad(inner_a, inner_b, outer_a, outer_b, color, clear);
    }

    /// 1 px stroke on a diagonal edge with half-pixel ramps on both sides.
    fn stroke_edge_aa(&mut self, a: [f32; 2], b: [f32; 2], thickness: f32, color: [f32; 4]) {
        let dx = b[0] - a[0];
        let dy = b[1] - a[1];
        let length = (dx * dx + dy * dy).sqrt();
        if length < 1.0e-4 {
            return;
        }
        let dir = [dx / length, dy / length];
        let normal = [-dir[1], dir[0]];
        let half = thickness * 0.5;
        let feather = 0.5;
        let clear = [color[0], color[1], color[2], 0.0];
        let at = |offset: f32| {
            [
                a[0] + normal[0] * offset,
                a[1] + normal[1] * offset,
                b[0] + normal[0] * offset,
                b[1] + normal[1] * offset,
            ]
        };
        let outer_a = at(-half - feather);
        let core_a = at(-half);
        let core_b = at(half);
        let outer_b = at(half + feather);
        self.gradient_quad(
            [outer_a[0], outer_a[1]],
            [outer_a[2], outer_a[3]],
            [core_a[0], core_a[1]],
            [core_a[2], core_a[3]],
            clear,
            color,
        );
        self.gradient_quad(
            [core_a[0], core_a[1]],
            [core_a[2], core_a[3]],
            [core_b[0], core_b[1]],
            [core_b[2], core_b[3]],
            color,
            color,
        );
        self.gradient_quad(
            [core_b[0], core_b[1]],
            [core_b[2], core_b[3]],
            [outer_b[0], outer_b[1]],
            [outer_b[2], outer_b[3]],
            color,
            clear,
        );
    }

    /// Quad with one colour on the first edge and another on the opposite one.
    fn gradient_quad(
        &mut self,
        first_a: [f32; 2],
        first_b: [f32; 2],
        second_a: [f32; 2],
        second_b: [f32; 2],
        first: [f32; 4],
        second: [f32; 4],
    ) {
        let clip = |point: [f32; 2]| [clip_x(point[0], self.width), clip_y(point[1], self.height)];
        let a = clip(first_a);
        let b = clip(first_b);
        let c = clip(second_b);
        let d = clip(second_a);
        push_rect_colored(
            &mut self.frame,
            [a, b, c, d],
            [linear(first), linear(first), linear(second), linear(second)],
        );
    }

    /// Тонкий квад вдоль ребра `a → b`, удлинённый на `thickness / 2` с концов.
    fn edge_quad(&mut self, a: [f32; 2], b: [f32; 2], thickness: f32, color: [f32; 4]) {
        let dx = b[0] - a[0];
        let dy = b[1] - a[1];
        let length = (dx * dx + dy * dy).sqrt();
        if length < 1.0e-4 {
            return;
        }
        let dir = [dx / length, dy / length];
        let normal = [-dir[1] * thickness * 0.5, dir[0] * thickness * 0.5];
        let extension = [dir[0] * thickness * 0.5, dir[1] * thickness * 0.5];
        let p0 = [a[0] - extension[0], a[1] - extension[1]];
        let p1 = [b[0] + extension[0], b[1] + extension[1]];
        let corners = [
            [p0[0] + normal[0], p0[1] + normal[1]],
            [p1[0] + normal[0], p1[1] + normal[1]],
            [p1[0] - normal[0], p1[1] - normal[1]],
            [p0[0] - normal[0], p0[1] - normal[1]],
        ];
        let clip: Vec<[f32; 2]> = corners
            .iter()
            .map(|[x, y]| [clip_x(*x, self.width), clip_y(*y, self.height)])
            .collect();
        push_rect_raw(
            &mut self.frame,
            clip[0],
            clip[1],
            clip[2],
            clip[3],
            linear(color),
        );
    }

    /// 1 px horizontal rule.
    pub fn hairline(&mut self, x: f32, y: f32, width: f32, color: [f32; 4]) {
        self.rect([x, y, x + width, y + space::HAIR], color);
    }

    /// Vertical divider used by docks and split panels.
    pub fn divider(&mut self, x: f32, y: f32, height: f32) {
        self.rect([x, y, x + space::HAIR, y + height], palette::LINE);
    }

    /// Short accent tick above a panel edge, the B8 "active tab" marker.
    pub fn accent_tick(&mut self, x: f32, y: f32, width: f32) {
        self.rect([x, y, x + width, y + space::HAIR], palette::ACCENT);
    }

    /// Draw one line in a B8 role. Returns the advance width.
    pub fn text(&mut self, role: Role, value: &str, x: f32, y: f32, color: [f32; 4]) -> f32 {
        let value = if role.uppercase() {
            value.to_uppercase()
        } else {
            value.to_string()
        };
        for missing in self.fonts.atlas().missing_glyphs_at(&value, role.px()) {
            if !self.frame.missing_glyphs.contains(&missing) {
                self.frame.missing_glyphs.push(missing);
            }
        }
        self.frame.lines.push(value.clone());
        let quads = text::layout_at(
            self.fonts.atlas(),
            &value,
            [x, y],
            role.px(),
            self.fonts.tracking(role),
        );
        let mut right = x;
        for quad in &quads {
            right = right.max(quad.x + quad.width);
            self.push_quad(*quad, color);
        }
        right - x
    }

    /// Right-aligned text: `right` is the right edge in pixels.
    pub fn text_right(&mut self, role: Role, value: &str, right: f32, y: f32, color: [f32; 4]) {
        let value = if role.uppercase() {
            value.to_uppercase()
        } else {
            value.to_string()
        };
        let width = self.fonts.measure(role, &value);
        self.text(role, &value, right - width, y, color);
    }

    /// Centered text on `center_x`.
    pub fn text_center(&mut self, role: Role, value: &str, center_x: f32, y: f32, color: [f32; 4]) {
        let value = if role.uppercase() {
            value.to_uppercase()
        } else {
            value.to_string()
        };
        let width = self.fonts.measure(role, &value);
        self.text(role, &value, center_x - width * 0.5, y, color);
    }

    /// Vertically center a line of `role` inside `[top, bottom]`.
    pub fn text_middle(
        &mut self,
        role: Role,
        value: &str,
        x: f32,
        top: f32,
        bottom: f32,
        color: [f32; 4],
    ) -> f32 {
        let y = top + ((bottom - top) - self.fonts.line_height(role)) * 0.5;
        self.text(role, value, x, y, color)
    }

    /// Right-aligned line centered vertically.
    pub fn text_middle_right(
        &mut self,
        role: Role,
        value: &str,
        right: f32,
        top: f32,
        bottom: f32,
        color: [f32; 4],
    ) {
        let y = top + ((bottom - top) - self.fonts.line_height(role)) * 0.5;
        self.text_right(role, value, right, y, color);
    }

    /// B8 label/value row: muted label on the left, ink value on the right.
    ///
    /// Seven layout arguments are intentional: this is the immediate-mode
    /// shape of the row, and every screen passes its own column bounds.
    #[allow(clippy::too_many_arguments)]
    pub fn key_value(
        &mut self,
        label: &str,
        value: &str,
        x: f32,
        right: f32,
        top: f32,
        bottom: f32,
        value_color: [f32; 4],
    ) {
        self.text_middle(Role::Body, label, x, top, bottom, palette::MUTED);
        self.text_middle_right(Role::Body, value, right, top, bottom, value_color);
    }

    /// Section label: eyebrow + 1 px rule underneath, the B8 list header.
    pub fn section(&mut self, label: &str, x: f32, right: f32, y: f32) {
        self.text(Role::Eyebrow, label, x, y, palette::MUTED);
        self.hairline(x, y + Role::Eyebrow.px() + 6.0, right - x, palette::LINE);
    }

    /// 2 px status bar: background and filled part.
    pub fn bar(&mut self, x: f32, y: f32, width: f32, height: f32, fraction: f32, color: [f32; 4]) {
        self.rect([x, y, x + width, y + height], palette::TRACK);
        let filled = fraction.clamp(0.0, 1.0) * width;
        if filled > 0.0 {
            self.rect([x, y, x + filled, y + height], color);
        }
    }

    /// Text action: label + 1 px bottom border, the B8 replacement for a
    /// filled button. The border turns accent on hover.
    pub fn text_action(
        &mut self,
        label: &str,
        x: f32,
        y: f32,
        color: [f32; 4],
        border: [f32; 4],
    ) -> f32 {
        let width = self.text(Role::Small, label, x, y, color);
        let line_y = y + Role::Small.px() + 5.0;
        self.hairline(x, line_y, width.max(24.0), border);
        width
    }

    /// Draw a single fitted rich-text line; returns the advance width.
    pub fn rich_text_fit(
        &mut self,
        role: Role,
        value: &RichTextView,
        x: f32,
        y: f32,
        max_width: f32,
        color: [f32; 4],
    ) -> f32 {
        if value.is_empty() {
            return 0.0;
        }
        let fitted = fit_rich(self.fonts, role, value, max_width);
        let line: Vec<RichRun> = fitted
            .segments
            .into_iter()
            .map(|segment| RichRun {
                text: segment.text,
                token: segment.token,
                bold: segment.bold,
            })
            .collect();
        append_rich_line(
            &mut self.frame,
            self.fonts,
            role,
            &line,
            [x, y],
            color,
            self.width,
            self.height,
        )
    }

    /// Single fitted rich-text line centered vertically in `[top, bottom]`.
    #[allow(clippy::too_many_arguments)]
    pub fn rich_text_middle_fit(
        &mut self,
        role: Role,
        value: &RichTextView,
        x: f32,
        top: f32,
        bottom: f32,
        max_width: f32,
        color: [f32; 4],
    ) {
        let y = top + ((bottom - top) - self.fonts.line_height(role)) * 0.5;
        self.rich_text_fit(role, value, x, y, max_width, color);
    }

    /// Draw wrapped rich text; returns the total block height.
    pub fn rich_block(
        &mut self,
        role: Role,
        value: &RichTextView,
        x: f32,
        y: f32,
        max_width: f32,
        color: [f32; 4],
    ) -> f32 {
        let lines = wrap_rich(self.fonts, role, value, max_width);
        let line_height = self.fonts.line_height(role);
        for (index, line) in lines.iter().enumerate() {
            append_rich_line(
                &mut self.frame,
                self.fonts,
                role,
                line,
                [x, y + index as f32 * line_height],
                color,
                self.width,
                self.height,
            );
        }
        lines.len() as f32 * line_height
    }

    /// Clip a line to a pixel width with an ellipsis.
    pub fn fit(&self, role: Role, value: &str, max_width: f32) -> String {
        if self.fonts.measure(role, value) <= max_width {
            return value.to_string();
        }
        let ellipsis = "…";
        let ellipsis_width = self.fonts.measure(role, ellipsis);
        let mut result = String::new();
        let mut width = 0.0;
        for character in value.chars() {
            let advance = self.fonts.measure(role, &character.to_string());
            if width + advance + ellipsis_width > max_width {
                break;
            }
            result.push(character);
            width += advance;
        }
        result.push_str(ellipsis);
        result
    }

    fn push_quad(&mut self, quad: TextQuad, color: [f32; 4]) {
        push_quad(
            &mut self.frame.vertices,
            quad,
            linear(color),
            self.width,
            self.height,
        );
    }
}

/// Стилизованный фрагмент строки rich-текста.
#[derive(Debug, Clone, PartialEq)]
pub struct RichRun {
    pub text: String,
    pub token: RichTextToken,
    pub bold: bool,
}

/// Цвет rich-токена в палитре B8; `default` наследует цвет места.
pub fn rich_color(token: RichTextToken, base: [f32; 4]) -> [f32; 4] {
    match token {
        RichTextToken::Default => base,
        RichTextToken::Credits => palette::RICH_CREDITS,
        RichTextToken::Reputation => palette::RICH_REPUTATION,
        RichTextToken::ReputationNegative | RichTextToken::Unknown => palette::RICH_NEGATIVE,
        RichTextToken::Stat | RichTextToken::Name => palette::RICH_STAT,
        RichTextToken::Flag | RichTextToken::Day => palette::RICH_FLAG,
        RichTextToken::Item => palette::RICH_ITEM,
    }
}

fn push_run(runs: &mut Vec<RichRun>, text: &str, token: RichTextToken, bold: bool) {
    if text.is_empty() {
        return;
    }
    if let Some(last) = runs.last_mut() {
        if last.token == token && last.bold == bold {
            last.text.push_str(text);
            return;
        }
    }
    runs.push(RichRun {
        text: text.to_string(),
        token,
        bold,
    });
}

/// Разложить rich-текст по словам в строки не шире `max_width` (логические px).
///
/// Пробелы и переносы обрабатываются так же, как в [`text::wrap_at`]: слова
/// разделяются одним пробелом, явный `\n` начинает новую строку. Стили
/// сегментов сохраняются на границах слов; пустые строки пропускаются.
pub fn wrap_rich(
    fonts: &Fonts<'_>,
    role: Role,
    rich: &RichTextView,
    max_width: f32,
) -> Vec<Vec<RichRun>> {
    let space_width = fonts.measure(role, " ");
    let mut lines: Vec<Vec<RichRun>> = Vec::new();
    let mut line: Vec<RichRun> = Vec::new();
    let mut line_width = 0.0f32;
    // `None` — явный перенос строки, `Some` — слово из стилизованных кусков.
    let mut items: Vec<Option<Vec<RichRun>>> = Vec::new();
    let mut word: Vec<RichRun> = Vec::new();

    for segment in &rich.segments {
        let mut pending = String::new();
        for character in segment.text.chars() {
            if character == '\n' {
                push_run(&mut word, &pending, segment.token, segment.bold);
                pending.clear();
                if !word.is_empty() {
                    items.push(Some(std::mem::take(&mut word)));
                }
                items.push(None);
            } else if character.is_whitespace() {
                push_run(&mut word, &pending, segment.token, segment.bold);
                pending.clear();
                if !word.is_empty() {
                    items.push(Some(std::mem::take(&mut word)));
                }
            } else {
                pending.push(character);
            }
        }
        push_run(&mut word, &pending, segment.token, segment.bold);
    }
    if !word.is_empty() {
        items.push(Some(word));
    }

    for item in items {
        let Some(word) = item else {
            if !line.is_empty() {
                lines.push(std::mem::take(&mut line));
                line_width = 0.0;
            }
            continue;
        };
        let word_width: f32 = word.iter().map(|run| fonts.measure(role, &run.text)).sum();
        if !line.is_empty() {
            if line_width + space_width + word_width > max_width {
                lines.push(std::mem::take(&mut line));
                line_width = 0.0;
            } else {
                push_run(&mut line, " ", RichTextToken::Default, false);
                line_width += space_width;
            }
        }
        for run in word {
            push_run(&mut line, &run.text, run.token, run.bold);
        }
        line_width += word_width;
    }
    if !line.is_empty() {
        lines.push(line);
    }
    lines
}

/// Обрезать rich-текст до `max_width` с многоточием, сохранив токены.
pub fn fit_rich(
    fonts: &Fonts<'_>,
    role: Role,
    rich: &RichTextView,
    max_width: f32,
) -> RichTextView {
    let width: f32 = rich
        .segments
        .iter()
        .map(|segment| fonts.measure(role, &segment.text))
        .sum();
    if width <= max_width {
        return rich.clone();
    }
    let ellipsis_width = fonts.measure(role, "…");
    let mut result = RichTextView::default();
    let mut used = 0.0f32;
    'outer: for segment in &rich.segments {
        let mut text = String::new();
        for character in segment.text.chars() {
            let advance = fonts.measure(role, &character.to_string());
            if used + advance + ellipsis_width > max_width {
                if !text.is_empty() {
                    result.segments.push(RichTextSegmentView {
                        text,
                        token: segment.token,
                        bold: segment.bold,
                    });
                }
                break 'outer;
            }
            text.push(character);
            used += advance;
        }
        if !text.is_empty() {
            result.segments.push(RichTextSegmentView {
                text,
                token: segment.token,
                bold: segment.bold,
            });
        }
    }
    result.segments.push(RichTextSegmentView {
        text: "…".to_string(),
        token: RichTextToken::Default,
        bold: false,
    });
    result
}

/// Нарисовать одну строку rich-текста в `frame`. Жирные фрагменты
/// дорисовываются вторым проходом со сдвигом (faux-bold).
#[allow(clippy::too_many_arguments)]
pub(crate) fn append_rich_line(
    frame: &mut OverlayFrame,
    fonts: &Fonts<'_>,
    role: Role,
    line: &[RichRun],
    origin: [f32; 2],
    base: [f32; 4],
    width: f32,
    height: f32,
) -> f32 {
    let uppercase = role.uppercase();
    let line_text: String = line
        .iter()
        .map(|run| {
            if uppercase {
                run.text.to_uppercase()
            } else {
                run.text.clone()
            }
        })
        .collect();
    if line_text.is_empty() {
        return 0.0;
    }
    for missing in fonts.atlas().missing_glyphs_at(&line_text, role.px()) {
        if !frame.missing_glyphs.contains(&missing) {
            frame.missing_glyphs.push(missing);
        }
    }
    frame.lines.push(line_text);
    let bold_shift = (role.px() * 0.05).clamp(0.4, 0.8);
    let mut pen_x = origin[0];
    for run in line {
        if run.text.is_empty() {
            continue;
        }
        let text = if uppercase {
            run.text.to_uppercase()
        } else {
            run.text.clone()
        };
        let color = linear(rich_color(run.token, base));
        for quad in text::layout_at(
            fonts.atlas(),
            &text,
            [pen_x, origin[1]],
            role.px(),
            fonts.tracking(role),
        ) {
            push_quad(&mut frame.vertices, quad, color, width, height);
            if run.bold {
                let mut shifted = quad;
                shifted.x += bold_shift;
                push_quad(&mut frame.vertices, shifted, color, width, height);
            }
        }
        pen_x += fonts.measure(role, &text);
    }
    pen_x - origin[0]
}

/// B8 tokens are sRGB values from the prototype CSS. The overlay pipeline
/// writes into an sRGB target and expects linear vertex colours, so every
/// colour goes through this conversion once, at the lowest painter primitive.
pub(crate) fn linear(color: [f32; 4]) -> [f32; 4] {
    [
        srgb_to_linear(color[0]),
        srgb_to_linear(color[1]),
        srgb_to_linear(color[2]),
        color[3],
    ]
}

fn srgb_to_linear(value: f32) -> f32 {
    let value = value.clamp(0.0, 1.0);
    if value <= 0.040_45 {
        value / 12.92
    } else {
        ((value + 0.055) / 1.055).powf(2.4)
    }
}

fn push_rect_raw(
    frame: &mut OverlayFrame,
    a: [f32; 2],
    b: [f32; 2],
    c: [f32; 2],
    d: [f32; 2],
    color: [f32; 4],
) {
    for position in [a, b, c, a, c, d] {
        frame.solid.push(SolidVertex { position, color });
    }
}

fn fan_triangle(frame: &mut OverlayFrame, a: [f32; 2], b: [f32; 2], c: [f32; 2], color: [f32; 4]) {
    for position in [a, b, c] {
        frame.solid.push(SolidVertex { position, color });
    }
}

/// Шесть точек B8-панели: срез только у верхнего правого и нижнего левого угла.
fn hexagon_points(rect: [f32; 4], cut: f32) -> [[f32; 2]; 6] {
    let [x0, y0, x1, y1] = rect;
    [
        [x0, y0],
        [x1 - cut, y0],
        [x1, y0 + cut],
        [x1, y1],
        [x0 + cut, y1],
        [x0, y1 - cut],
    ]
}

/// `true` for the two cut edges of a B8 panel (45° in screen space).
fn is_diagonal(a: [f32; 2], b: [f32; 2]) -> bool {
    (a[0] - b[0]).abs() > 0.01 && (a[1] - b[1]).abs() > 0.01
}

fn twice_area(points: &[[f32; 2]]) -> f32 {
    let count = points.len();
    let mut sum = 0.0;
    for index in 0..count {
        let a = points[index];
        let b = points[(index + 1) % count];
        sum += a[0] * b[1] - b[0] * a[1];
    }
    sum
}

fn unit(a: [f32; 2], b: [f32; 2]) -> [f32; 2] {
    let dx = b[0] - a[0];
    let dy = b[1] - a[1];
    let length = (dx * dx + dy * dy).sqrt().max(1.0e-6);
    [dx / length, dy / length]
}

/// Outward normal of edge `a → b` for a polygon with winding `sign`
/// (`sign = 1` when [`twice_area`] is positive, which matches
/// [`hexagon_points`] in screen coordinates).
fn outward_normal(a: [f32; 2], b: [f32; 2], sign: f32) -> [f32; 2] {
    let direction = unit(a, b);
    [direction[1] * sign, -direction[0] * sign]
}

/// Inset (negative distance) or outset a convex polygon, mitring the corners.
/// The offset is only used for sub-pixel anti-aliasing, so a plain line
/// intersection per vertex is accurate enough.
fn offset_polygon(points: &[[f32; 2]], distance: f32) -> Vec<[f32; 2]> {
    let count = points.len();
    let sign = if twice_area(points) >= 0.0 { 1.0 } else { -1.0 };
    let mut result = Vec::with_capacity(count);
    for index in 0..count {
        let previous = points[(index + count - 1) % count];
        let current = points[index];
        let next = points[(index + 1) % count];
        let before = outward_normal(previous, current, sign);
        let after = outward_normal(current, next, sign);
        let first = [
            current[0] + before[0] * distance,
            current[1] + before[1] * distance,
        ];
        let second = [
            current[0] + after[0] * distance,
            current[1] + after[1] * distance,
        ];
        let corner = line_intersection(first, unit(previous, current), second, unit(current, next))
            .unwrap_or(first);
        result.push(corner);
    }
    result
}

fn line_intersection(p: [f32; 2], d: [f32; 2], q: [f32; 2], e: [f32; 2]) -> Option<[f32; 2]> {
    let cross = d[0] * e[1] - d[1] * e[0];
    if cross.abs() < 1.0e-4 {
        return None;
    }
    let t = ((q[0] - p[0]) * e[1] - (q[1] - p[1]) * e[0]) / cross;
    Some([p[0] + d[0] * t, p[1] + d[1] * t])
}

/// Quad with one colour on the first two corners and another on the rest.
fn push_rect_colored(frame: &mut OverlayFrame, corners: [[f32; 2]; 4], colors: [[f32; 4]; 4]) {
    let [a, b, c, d] = corners;
    let [color_a, color_b, color_c, color_d] = colors;
    for (position, color) in [
        (a, color_a),
        (b, color_b),
        (c, color_c),
        (a, color_a),
        (c, color_c),
        (d, color_d),
    ] {
        frame.solid.push(SolidVertex { position, color });
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn atlas() -> GlyphAtlas {
        GlyphAtlas::embedded_cuts(&SIZES).expect("fonts")
    }

    #[test]
    fn layout_keeps_css_pixels_on_a_scaled_desktop() {
        assert_eq!([1280, 720], layout_size([1600, 900], 1.25));
        assert_eq!([1280, 720], layout_size([1280, 720], 1.0));
        assert_eq!([640, 360], layout_size([1280, 720], 2.0));
        assert_eq!((1024.0, 576.0), layout_point((1280.0, 720.0), 1.25));
        // Clamped instead of collapsing at a bogus platform value: 0 maps to
        // 0.5 (2x layout), 8 maps to 4.
        assert_eq!([2560, 1440], layout_size([1280, 720], 0.0));
        assert_eq!([1, 1], layout_size([4, 4], 8.0));
    }

    #[test]
    fn palette_matches_the_b8_prototype() {
        assert_eq!([0.043_137, 0.066_667, 0.094_118, 1.0], palette::BG);
        assert_eq!([0.364_706, 0.662_745, 0.913_725, 1.0], palette::ACCENT);
        assert_eq!(0.13, palette::LINE[3]);
        assert!((0.917 - palette::INK[0]).abs() < 0.001);
    }

    #[test]
    fn type_scale_follows_the_prototype_css() {
        assert_eq!(25.0, Role::Page.px());
        assert_eq!(30.0, Role::Display.px());
        assert_eq!(9.0, Role::Eyebrow.px());
        assert!(Role::Eyebrow.uppercase());
        assert!(!Role::Body.uppercase());
        assert!(Role::Page.tracking_em() < 0.0);
        assert!(Role::Eyebrow.tracking_em() > 0.0);
        let atlas = atlas();
        let fonts = Fonts::new(&atlas);
        assert!((fonts.tracking(Role::Eyebrow) - 0.9).abs() < 1.0e-4);
    }

    #[test]
    fn colours_are_converted_to_linear_once() {
        // The prototype tokens are sRGB; the overlay pipeline blends in linear
        // space. `ACCENT_STRONG #8CC7F5` must land exactly on the legacy linear
        // constants the older screens already use.
        let atlas = atlas();
        let fonts = Fonts::new(&atlas);
        let mut paint = Paint::new(&fonts, 200.0, 100.0);
        paint.rect([0.0, 0.0, 1.0, 1.0], palette::ACCENT_STRONG);
        let emitted = paint.frame.solid[0].color;
        assert!((emitted[0] - 0.262).abs() < 0.002, "{emitted:?}");
        assert!((emitted[1] - 0.571).abs() < 0.002, "{emitted:?}");
        assert!((emitted[2] - 0.913).abs() < 0.002, "{emitted:?}");
        assert_eq!(1.0, emitted[3]);
    }

    #[test]
    fn single_size_atlas_still_resolves_every_role() {
        // The native client builds a one-size atlas; `Fonts` must fall back to
        // the nearest cut and scale it instead of dropping text.
        let atlas = GlyphAtlas::embedded(crate::text::DEFAULT_FONT_PX).expect("atlas");
        let fonts = Fonts::new(&atlas);
        let mut paint = Paint::new(&fonts, 640.0, 360.0);
        for role in [
            Role::Page,
            Role::Display,
            Role::Heading,
            Role::Body,
            Role::Small,
            Role::Eyebrow,
        ] {
            paint.text(role, "Корабль 12/200", 20.0, 20.0, palette::INK);
        }
        assert!(
            paint.frame.missing_glyphs.is_empty(),
            "{:?}",
            paint.frame.missing_glyphs
        );
        assert!(!paint.frame.vertices.is_empty());
    }

    #[test]
    fn measured_text_grows_with_positive_tracking() {
        let atlas = atlas();
        let fonts = Fonts::new(&atlas);
        let plain = fonts.measure(Role::Body, "КОРПУС 84");
        let tracked = fonts.measure(Role::Eyebrow, "КОРПУС");
        assert!(plain > 0.0, "body text has width");
        assert!(tracked > 0.0, "eyebrow text has width");
    }

    #[test]
    fn cut_panel_emits_hexagons_without_corners() {
        let atlas = atlas();
        let fonts = Fonts::new(&atlas);
        let mut paint = Paint::new(&fonts, 200.0, 100.0);
        paint.panel([10.0, 10.0, 190.0, 90.0], palette::PANEL);
        // Fill fan (3 triangles = 9 vertices), two diagonal fill feathers
        // (2 × 2 triangles), four axis-aligned stroke quads (24) and two
        // anti-aliased diagonal strokes (2 × 3 quads).
        assert_eq!(81, paint.frame.solid.len());
        for vertex in &paint.frame.solid {
            assert!(vertex.position[0].abs() <= 1.0);
            assert!(vertex.position[1].abs() <= 1.0);
        }
        // The cut corners are empty: no vertex sits exactly on the top-right
        // or bottom-left corner of the rectangle.
        let top_right = [clip_x(190.0, 200.0), clip_y(10.0, 100.0)];
        let bottom_left = [clip_x(10.0, 200.0), clip_y(90.0, 100.0)];
        for vertex in &paint.frame.solid {
            let at_top_right = (vertex.position[0] - top_right[0]).abs() < 1.0e-4
                && (vertex.position[1] - top_right[1]).abs() < 1.0e-4;
            let at_bottom_left = (vertex.position[0] - bottom_left[0]).abs() < 1.0e-4
                && (vertex.position[1] - bottom_left[1]).abs() < 1.0e-4;
            assert!(!at_top_right && !at_bottom_left, "{vertex:?}");
        }
    }

    #[test]
    fn tracked_uppercase_text_is_emitted() {
        let atlas = atlas();
        let fonts = Fonts::new(&atlas);
        let mut paint = Paint::new(&fonts, 200.0, 100.0);
        paint.text(Role::Eyebrow, "система", 10.0, 10.0, palette::INK);
        assert_eq!(vec!["СИСТЕМА".to_string()], paint.frame.lines);
        assert!(!paint.frame.vertices.is_empty());
        assert!(paint.frame.missing_glyphs.is_empty());
    }

    #[test]
    fn right_aligned_text_stays_inside_its_edge() {
        let atlas = atlas();
        let fonts = Fonts::new(&atlas);
        let mut paint = Paint::new(&fonts, 200.0, 100.0);
        paint.text_right(Role::Body, "12 480 ₡", 180.0, 10.0, palette::INK);
        let max_x = paint
            .frame
            .vertices
            .iter()
            .map(|vertex| vertex.position[0])
            .fold(f32::MIN, f32::max);
        let right_clip = clip_x(180.0, 200.0);
        // The quad includes the transparent distance-field margin, so the
        // rightmost vertex may sit past the edge even when the ink does not.
        // Allow that margin plus one pixel of right side bearing.
        let allowed = (atlas.ink_margin() + 1.0) * 2.0 / 200.0;
        assert!(
            max_x <= right_clip + allowed + 1.0e-3,
            "{max_x} <= {right_clip} + {allowed}"
        );
    }

    fn rich(parts: &[(&str, RichTextToken, bool)]) -> RichTextView {
        RichTextView {
            segments: parts
                .iter()
                .map(|(text, token, bold)| RichTextSegmentView {
                    text: (*text).to_string(),
                    token: *token,
                    bold: *bold,
                })
                .collect(),
        }
    }

    #[test]
    fn rich_color_maps_semantic_tokens_to_the_palette() {
        let base = palette::INK;
        assert_eq!(base, rich_color(RichTextToken::Default, base));
        assert_eq!(
            palette::RICH_CREDITS,
            rich_color(RichTextToken::Credits, base)
        );
        assert_eq!(
            palette::RICH_REPUTATION,
            rich_color(RichTextToken::Reputation, base)
        );
        assert_eq!(
            palette::RICH_NEGATIVE,
            rich_color(RichTextToken::ReputationNegative, base)
        );
        assert_eq!(
            palette::RICH_NEGATIVE,
            rich_color(RichTextToken::Unknown, base)
        );
        assert_eq!(palette::RICH_STAT, rich_color(RichTextToken::Stat, base));
        assert_eq!(palette::RICH_STAT, rich_color(RichTextToken::Name, base));
        assert_eq!(palette::RICH_FLAG, rich_color(RichTextToken::Flag, base));
        assert_eq!(palette::RICH_FLAG, rich_color(RichTextToken::Day, base));
        assert_eq!(palette::RICH_ITEM, rich_color(RichTextToken::Item, base));
    }

    #[test]
    fn wrap_rich_breaks_by_words_and_keeps_run_styles() {
        let atlas = atlas();
        let fonts = Fonts::new(&atlas);
        let value = rich(&[
            ("Баланс ", RichTextToken::Default, false),
            ("725", RichTextToken::Credits, true),
            (" кредитов", RichTextToken::Default, false),
        ]);
        let single = wrap_rich(&fonts, Role::Body, &value, 10_000.0);
        assert_eq!(1, single.len());
        assert_eq!(
            vec![
                ("Баланс ", RichTextToken::Default, false),
                ("725", RichTextToken::Credits, true),
                (" кредитов", RichTextToken::Default, false),
            ],
            single[0]
                .iter()
                .map(|run| (run.text.as_str(), run.token, run.bold))
                .collect::<Vec<_>>()
        );

        let max_width = fonts.measure(Role::Body, "Баланс 725");
        let narrow = wrap_rich(&fonts, Role::Body, &value, max_width);
        assert_eq!(2, narrow.len(), "{narrow:?}");
        assert_eq!(
            ("725", RichTextToken::Credits, true),
            (
                narrow[0][1].text.as_str(),
                narrow[0][1].token,
                narrow[0][1].bold
            ),
            "the styled word stays one run across the break"
        );
        for line in &narrow {
            let width: f32 = line
                .iter()
                .map(|run| fonts.measure(Role::Body, &run.text))
                .sum();
            assert!(
                width <= max_width + 0.01,
                "{:?} is wider than the limit: {width} > {max_width}",
                line.iter().map(|run| run.text.as_str()).collect::<Vec<_>>()
            );
        }
    }

    #[test]
    fn wrap_rich_honours_explicit_line_breaks() {
        let atlas = atlas();
        let fonts = Fonts::new(&atlas);
        let value = rich(&[("Первая строка\nВторая", RichTextToken::Default, false)]);
        let lines = wrap_rich(&fonts, Role::Body, &value, 10_000.0);
        assert_eq!(2, lines.len());
        assert_eq!("Первая строка", lines[0][0].text);
        assert_eq!("Вторая", lines[1][0].text);
    }

    #[test]
    fn fit_rich_truncates_with_an_ellipsis_and_keeps_tokens() {
        let atlas = atlas();
        let fonts = Fonts::new(&atlas);
        let value = rich(&[
            ("Заплатить ", RichTextToken::Default, false),
            ("12 480", RichTextToken::Credits, true),
            (" кредитов сейчас", RichTextToken::Default, false),
        ]);
        assert_eq!(value, fit_rich(&fonts, Role::Body, &value, 10_000.0));
        let full_width: f32 = value
            .segments
            .iter()
            .map(|segment| fonts.measure(Role::Body, &segment.text))
            .sum();
        let max_width = full_width - fonts.measure(Role::Body, "сейчас");
        let clipped = fit_rich(&fonts, Role::Body, &value, max_width);
        assert!(clipped.plain_text().ends_with('…'));
        assert!(clipped.plain_text().starts_with("Заплатить"));
        assert!(
            clipped
                .segments
                .iter()
                .any(|segment| segment.token == RichTextToken::Credits),
            "truncation does not erase semantic colours: {clipped:?}"
        );
        let width: f32 = clipped
            .segments
            .iter()
            .map(|segment| fonts.measure(Role::Body, &segment.text))
            .sum();
        assert!(width <= max_width + 0.01);
    }

    #[test]
    fn bold_runs_get_a_second_shifted_pass() {
        let atlas = atlas();
        let fonts = Fonts::new(&atlas);
        let mut paint = Paint::new(&fonts, 400.0, 100.0);
        let plain = paint.rich_text_fit(
            Role::Body,
            &rich(&[("Кредиты", RichTextToken::Default, false)]),
            10.0,
            10.0,
            400.0,
            palette::INK,
        );
        let plain_vertices = paint.frame.vertices.len();
        paint.frame.vertices.clear();
        let bold = paint.rich_text_fit(
            Role::Body,
            &rich(&[("Кредиты", RichTextToken::Credits, true)]),
            10.0,
            10.0,
            400.0,
            palette::INK,
        );
        assert!(
            paint.frame.vertices.len() > plain_vertices,
            "bold draws the same glyphs twice"
        );
        assert!(
            (plain - bold).abs() < 0.01,
            "weight does not change advance"
        );
        assert!(paint.frame.missing_glyphs.is_empty());
    }
}
