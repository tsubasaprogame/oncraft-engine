//! Versioned, data-bound UI documents for the native overlay.
//!
//! The document is deliberately renderer-neutral: it describes windows,
//! anchors, rows and actions; [`build_overlay`] turns it into the same
//! [`OverlayFrame`] the space HUD uses. No game rule lives here and no wall
//! clock is read.
//!
//! This native slice covers:
//!
//! - anchored, auto-height windows with a title bar, viewport clamping and
//!   optional `maxHeight`, scrolling, collapse and modal z-order;
//! - nested panels, labels, lists, separators, spacers and buttons, including
//!   scroll/collapse on panels;
//! - image widgets drawn from PNG files loaded relative to the document;
//! - `{{key}}` data bindings, including action payloads;
//! - hover tooltips and generic `ui-action` hit regions, clipped to the same
//!   viewports as the drawn primitives;
//! - interaction state (scroll offsets, focus/raise, collapsed panels, closed
//!   windows) driven by deterministic document geometry.
//!
//! Layout is intentionally simple and deterministic: a vertical row stack,
//! fixed paddings and font scales. Adaptive behavior comes from clamping the
//! window size to the viewport and anchoring it to an edge or centre. The
//! document model is game-agnostic: the built-in palette is only a default
//! theme, not a dependency on the B8 HUD or any specific game screen.

use std::collections::{BTreeMap, BTreeSet};
use std::path::Path;

use oncraft_wgpu_renderer::overlay::{
    HitRegion, OverlayAction, OverlayFrame, OverlayImage, OverlayImageQuad,
};
use oncraft_wgpu_renderer::text::TextQuad;
use oncraft_wgpu_renderer::ui_kit::{
    clip_quad, draw_text_at, draw_text_at_clipped, intersect_rect, push_panel, push_panel_clipped,
    push_quad, push_rect, push_rect_clipped,
};
use oncraft_wgpu_renderer::GlyphAtlas;
use serde::{Deserialize, Serialize};

pub const FORMAT: &str = "oncraft.ui-document";
pub const VERSION: u32 = 3;
/// Schema versions accepted by the loader. Version 1 keeps the built-in
/// palette, version 2 adds document-level themes and version 3 adds
/// `maxHeight`, `scrollable`, `collapsible`, `modal` and `zIndex`.
/// Older documents remain fully readable.
pub const SUPPORTED_VERSIONS: &[u32] = &[1, 2, 3];
/// Built-in selection screen. External documents can replace it with
/// `--ui-document`; the same data keys remain available.
pub const SELECTION_SCREEN: &str = "selection";
/// Built-in transform editor screen for `--model-scene` runs.
pub const SELECTION_EDIT_SCREEN: &str = "selection-edit";

const MARGIN: f32 = 24.0;
const WINDOW_GAP: f32 = 12.0;
const PADDING: f32 = 14.0;
const TITLE_HEIGHT: f32 = 30.0;
const ROW_GAP: f32 = 6.0;
const LABEL_HEIGHT: f32 = 18.0;
const BUTTON_HEIGHT: f32 = 28.0;
const SEPARATOR_HEIGHT: f32 = 9.0;
const COLLAPSED_PANEL_HEIGHT: f32 = 36.0;
const COLLAPSED_WINDOW_HEIGHT: f32 = TITLE_HEIGHT + 4.0;
/// Logical pixels scrolled per mouse-wheel line in the document layer.
const SCROLL_LINE_PX: f32 = 48.0;
const MAX_WINDOWS: usize = 8;
const MAX_ROWS: usize = 64;
const MAX_WIDGETS: usize = 256;
const MAX_DEPTH: usize = 4;
const MAX_TEXT: usize = 512;

const INK: [f32; 4] = [0.823, 0.888, 0.939, 1.0];
const MUTED: [f32; 4] = [0.55, 0.62, 0.70, 1.0];
const ACCENT: [f32; 4] = [0.262, 0.571, 0.913, 1.0];
const WARNING: [f32; 4] = [0.807, 0.188, 0.188, 1.0];
const PANEL: [f32; 4] = [0.005, 0.010, 0.017, 0.94];
const RAISED: [f32; 4] = [0.007, 0.016, 0.031, 0.96];
const IMAGE_BG: [f32; 4] = [0.012, 0.025, 0.045, 1.0];
const IMAGE_LINE: [f32; 4] = [0.10, 0.22, 0.36, 1.0];
const LINE: [f32; 4] = [0.665, 0.807, 0.913, 0.16];
const TOOLTIP_BG: [f32; 4] = [0.005, 0.012, 0.022, 0.98];

/// Resolved palette used by one screen. Defaults are the built-in v1 colors.
#[derive(Debug, Clone, Copy, PartialEq)]
struct UiPalette {
    ink: [f32; 4],
    muted: [f32; 4],
    accent: [f32; 4],
    warning: [f32; 4],
    raised: [f32; 4],
    panel: [f32; 4],
    line: [f32; 4],
    image_line: [f32; 4],
    tooltip_bg: [f32; 4],
}

impl Default for UiPalette {
    fn default() -> Self {
        Self {
            ink: INK,
            muted: MUTED,
            accent: ACCENT,
            warning: WARNING,
            raised: RAISED,
            panel: PANEL,
            line: LINE,
            image_line: IMAGE_LINE,
            tooltip_bg: TOOLTIP_BG,
        }
    }
}

impl UiTheme {
    fn resolve(&self) -> Result<UiPalette, UiDocumentError> {
        let mut palette = UiPalette::default();
        if let Some(value) = &self.ink {
            palette.ink = parse_hex_color(value)?;
        }
        if let Some(value) = &self.muted {
            palette.muted = parse_hex_color(value)?;
        }
        if let Some(value) = &self.accent {
            palette.accent = parse_hex_color(value)?;
        }
        if let Some(value) = &self.warning {
            palette.warning = parse_hex_color(value)?;
        }
        if let Some(value) = &self.raised {
            palette.raised = parse_hex_color(value)?;
        }
        if let Some(value) = &self.panel {
            palette.panel = parse_hex_color(value)?;
        }
        if let Some(value) = &self.line {
            palette.line = parse_hex_color(value)?;
        }
        if let Some(value) = &self.image_line {
            palette.image_line = parse_hex_color(value)?;
        }
        if let Some(value) = &self.tooltip_bg {
            palette.tooltip_bg = parse_hex_color(value)?;
        }
        Ok(palette)
    }
}

fn parse_hex_color(value: &str) -> Result<[f32; 4], UiDocumentError> {
    let hex = value.strip_prefix('#').ok_or_else(|| {
        UiDocumentError::Invalid(format!("theme color '{value}' must start with '#'"))
    })?;
    if hex.len() != 6 && hex.len() != 8 {
        return Err(UiDocumentError::Invalid(format!(
            "theme color '{value}' must be #RRGGBB or #RRGGBBAA"
        )));
    }
    if !hex.bytes().all(|byte| byte.is_ascii_hexdigit()) {
        return Err(UiDocumentError::Invalid(format!(
            "theme color '{value}' contains non-hex characters"
        )));
    }
    let channel = |index: usize| -> Result<f32, UiDocumentError> {
        let start = index * 2;
        u8::from_str_radix(&hex[start..start + 2], 16)
            .map(|value| f32::from(value) / 255.0)
            .map_err(|_| UiDocumentError::Invalid(format!("theme color '{value}' is invalid")))
    };
    let alpha = if hex.len() == 8 { channel(3)? } else { 1.0 };
    Ok([channel(0)?, channel(1)?, channel(2)?, alpha])
}

/// Parsed UI document. `format`/`version` are part of the file, not implicit.
#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct UiDocument {
    pub format: String,
    pub version: u32,
    /// Optional v2 palette themes, keyed by id. A screen references one with `theme`.
    #[serde(default)]
    pub themes: BTreeMap<String, UiTheme>,
    pub screens: Vec<UiScreen>,
}

#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct UiScreen {
    pub id: String,
    /// Optional theme id from [UiDocument::themes]; absent keeps the built-in palette.
    #[serde(default)]
    pub theme: Option<String>,
    pub windows: Vec<UiWindow>,
}

/// Optional v2 palette overrides for one screen.
///
/// Every field is a `#RRGGBB` or `#RRGGBBAA` color; an omitted field keeps the built-in native
/// palette. This is deliberately a palette, not a per-row style language: row `style` remains the
/// semantic v1 selector (`normal`/`title`/`muted`/`accent`/`warning`).
#[derive(Debug, Clone, Default, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct UiTheme {
    #[serde(default)]
    pub ink: Option<String>,
    #[serde(default)]
    pub muted: Option<String>,
    #[serde(default)]
    pub accent: Option<String>,
    #[serde(default)]
    pub warning: Option<String>,
    #[serde(default)]
    pub raised: Option<String>,
    #[serde(default)]
    pub panel: Option<String>,
    #[serde(default)]
    pub line: Option<String>,
    #[serde(default)]
    pub image_line: Option<String>,
    #[serde(default)]
    pub tooltip_bg: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct UiWindow {
    pub id: String,
    pub title: String,
    #[serde(default)]
    pub anchor: UiAnchor,
    #[serde(default = "default_window_width")]
    pub width: f32,
    #[serde(default)]
    pub offset: [f32; 2],
    /// v3: optional cap on the total window height (title included).
    #[serde(default)]
    pub max_height: Option<f32>,
    /// v3: allow the wheel to scroll overflowing content inside the window.
    #[serde(default)]
    pub scrollable: bool,
    /// v3: clicking the title bar folds the window down to its title.
    #[serde(default)]
    pub collapsible: bool,
    /// v3: while visible, this window blocks interaction with lower windows
    /// and swallows clicks/scroll on the backdrop.
    #[serde(default)]
    pub modal: bool,
    /// v3: higher values draw and hit-test above lower ones. Modal windows
    /// always stack above non-modal windows.
    #[serde(default)]
    pub z_index: i32,
    pub rows: Vec<UiWidget>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Deserialize)]
#[serde(rename_all = "kebab-case")]
pub enum UiAnchor {
    TopLeft,
    #[default]
    TopRight,
    BottomLeft,
    BottomRight,
    Center,
}

impl UiAnchor {
    /// Stable kebab-case name used by both the document and the overlay snapshot.
    pub fn as_str(self) -> &'static str {
        match self {
            Self::TopLeft => "top-left",
            Self::TopRight => "top-right",
            Self::BottomLeft => "bottom-left",
            Self::BottomRight => "bottom-right",
            Self::Center => "center",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(
    tag = "type",
    rename_all = "kebab-case",
    rename_all_fields = "camelCase",
    deny_unknown_fields
)]
pub enum UiWidget {
    Label {
        text: String,
        #[serde(default)]
        style: UiStyle,
        #[serde(default)]
        tooltip: Option<String>,
    },
    Button {
        text: String,
        action: UiAction,
        #[serde(default)]
        tooltip: Option<String>,
    },
    List {
        items: Vec<String>,
        #[serde(default)]
        empty: Option<String>,
        #[serde(default)]
        max_rows: Option<usize>,
        /// Optional action emitted when a row is clicked. Payload defaults to the
        /// row index; `{index}` and `{value}` are substituted in a custom payload.
        #[serde(default)]
        action: Option<UiAction>,
    },
    Checkbox {
        label: String,
        action: UiAction,
        #[serde(default)]
        checked: bool,
        /// Optional data key: "true"/"1"/"yes" means checked.
        #[serde(default)]
        value_key: Option<String>,
        #[serde(default)]
        tooltip: Option<String>,
    },
    Slider {
        label: String,
        action: UiAction,
        #[serde(default = "default_slider_min")]
        min: f32,
        #[serde(default = "default_slider_max")]
        max: f32,
        #[serde(default)]
        value: f32,
        #[serde(default = "default_slider_step")]
        step: f32,
        /// Optional data key overriding `value`.
        #[serde(default)]
        value_key: Option<String>,
        #[serde(default)]
        tooltip: Option<String>,
    },
    TextInput {
        label: String,
        action: UiAction,
        #[serde(default)]
        value: String,
        #[serde(default)]
        placeholder: Option<String>,
        /// Optional data key overriding `value`.
        #[serde(default)]
        value_key: Option<String>,
        #[serde(default)]
        tooltip: Option<String>,
    },
    Dropdown {
        label: String,
        action: UiAction,
        #[serde(default)]
        options: Vec<String>,
        #[serde(default)]
        selected: String,
        /// Optional data key overriding `selected`.
        #[serde(default)]
        value_key: Option<String>,
        #[serde(default)]
        tooltip: Option<String>,
    },
    Separator,
    Spacer {
        height: f32,
    },
    Image {
        source: String,
        #[serde(default)]
        caption: String,
        #[serde(default = "default_image_height")]
        height: f32,
        #[serde(default)]
        action: Option<UiAction>,
        #[serde(default)]
        tooltip: Option<String>,
    },
    Panel {
        #[serde(default)]
        title: Option<String>,
        rows: Vec<UiWidget>,
        #[serde(default)]
        height: Option<f32>,
        /// v3: optional cap on the panel height (title and padding included).
        #[serde(default)]
        max_height: Option<f32>,
        /// v3: allow the wheel to scroll overflowing content inside the panel.
        #[serde(default)]
        scrollable: bool,
        /// v3: clicking the panel title folds it. Requires a title.
        #[serde(default)]
        collapsible: bool,
    },
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Deserialize)]
#[serde(rename_all = "kebab-case")]
pub enum UiStyle {
    #[default]
    Normal,
    Title,
    Muted,
    Accent,
    Warning,
}

impl UiStyle {
    /// Stable kebab-case selector used by both the document and the overlay snapshot.
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Normal => "normal",
            Self::Title => "title",
            Self::Muted => "muted",
            Self::Accent => "accent",
            Self::Warning => "warning",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct UiAction {
    pub id: String,
    #[serde(default)]
    pub payload: Option<String>,
}

/// Read-only key/value data for `{{key}}` substitution.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct UiData {
    values: BTreeMap<String, String>,
}

impl UiData {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn insert(&mut self, key: impl Into<String>, value: impl Into<String>) {
        self.values.insert(key.into(), value.into());
    }

    pub fn with(mut self, key: impl Into<String>, value: impl Into<String>) -> Self {
        self.insert(key, value);
        self
    }

    pub fn get(&self, key: &str) -> Option<&str> {
        self.values.get(key).map(String::as_str)
    }
}

/// RGBA8 payloads for every distinct `image.source` in a document.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct UiAssets {
    pub images: Vec<OverlayImage>,
}

impl UiAssets {
    /// Resolve image sources relative to the document and decode PNG files.
    /// Missing, oversized or malformed images are startup errors, not silent
    /// placeholders. The document is revalidated so this entry point is safe
    /// even when a caller deserialized it without `UiDocument::load`.
    pub fn load(document: &UiDocument, base: &Path) -> Result<Self, UiDocumentError> {
        document.validate()?;
        let mut sources = std::collections::BTreeSet::new();
        for screen in &document.screens {
            for window in &screen.windows {
                collect_image_sources(&window.rows, &mut sources);
            }
        }
        let mut images = Vec::with_capacity(sources.len());
        for source in sources {
            if source.starts_with("rtt://") {
                continue; // provided at runtime by the host/renderer
            }
            let path = base.join(source);
            let image = load_png(source, &path)?;
            images.push(image);
        }
        Ok(Self { images })
    }

    /// Insert or replace a runtime-provided RGBA image (e.g. RTT preview).
    pub fn insert_rgba(&mut self, key: impl Into<String>, width: u32, height: u32, rgba: Vec<u8>) {
        let key = key.into();
        self.images.retain(|img| img.key != key);
        self.images.push(OverlayImage {
            key,
            width,
            height,
            rgba,
        });
    }
}

fn collect_image_sources<'a>(
    rows: &'a [UiWidget],
    sources: &mut std::collections::BTreeSet<&'a str>,
) {
    for row in rows {
        match row {
            UiWidget::Image { source, .. } => {
                sources.insert(source);
            }
            UiWidget::Panel { rows, .. } => collect_image_sources(rows, sources),
            _ => {}
        }
    }
}

fn load_png(key: &str, path: &Path) -> Result<OverlayImage, UiDocumentError> {
    let file = std::fs::File::open(path).map_err(|error| {
        UiDocumentError::Asset(format!("image '{key}' at {}: {error}", path.display()))
    })?;
    let mut decoder = png::Decoder::new(std::io::BufReader::new(file));
    decoder.set_transformations(png::Transformations::EXPAND | png::Transformations::STRIP_16);
    let mut reader = decoder
        .read_info()
        .map_err(|error| UiDocumentError::Asset(format!("{}: {error}", path.display())))?;
    let mut buffer = vec![0u8; reader.output_buffer_size()];
    let info = reader
        .next_frame(&mut buffer)
        .map_err(|error| UiDocumentError::Asset(format!("{}: {error}", path.display())))?;
    if info.width == 0 || info.height == 0 || info.width > 2048 || info.height > 2048 {
        return Err(UiDocumentError::Asset(format!(
            "image '{key}' dimensions {}x{} are outside 1..=2048",
            info.width, info.height
        )));
    }
    let rgba = match info.color_type {
        png::ColorType::Rgba => buffer,
        png::ColorType::Rgb => rgb_to_rgba(&buffer),
        png::ColorType::Grayscale => gray_to_rgba(&buffer, false),
        png::ColorType::GrayscaleAlpha => gray_to_rgba(&buffer, true),
        png::ColorType::Indexed => {
            return Err(UiDocumentError::Asset(format!(
                "image '{key}' is still indexed after PNG expansion"
            )));
        }
    };
    let expected = u64::from(info.width) * u64::from(info.height) * 4;
    if rgba.len() as u64 != expected {
        return Err(UiDocumentError::Asset(format!(
            "image '{key}' decoded to {} bytes, expected {expected}",
            rgba.len()
        )));
    }
    Ok(OverlayImage {
        key: key.to_string(),
        width: info.width,
        height: info.height,
        rgba,
    })
}

fn rgb_to_rgba(rgb: &[u8]) -> Vec<u8> {
    let mut rgba = Vec::with_capacity(rgb.len() / 3 * 4);
    for pixel in rgb.chunks(3) {
        let [r, g, b] = pixel else {
            break;
        };
        rgba.extend_from_slice(&[*r, *g, *b, 255]);
    }
    rgba
}

fn gray_to_rgba(gray: &[u8], alpha: bool) -> Vec<u8> {
    let stride = if alpha { 2 } else { 1 };
    let mut rgba = Vec::with_capacity(gray.len() / stride * 4);
    for pixel in gray.chunks(stride) {
        let value = pixel[0];
        let a = if alpha { pixel[1] } else { 255 };
        rgba.extend_from_slice(&[value, value, value, a]);
    }
    rgba
}

/// What one build needs from the caller.
///
/// `size`, `cursor` and `marker` must all use the same units; native callers
/// pass logical HUD pixels (`WindowApp::hud_size` / `hud_cursor`), like the
/// B8 HUD. The renderer converts to clip space against the same `size`.
pub struct UiFrameOptions<'a> {
    pub screen: &'a str,
    pub data: &'a UiData,
    /// Cursor in logical HUD pixels, used for hover tooltips and button highlighting.
    pub cursor: Option<(f32, f32)>,
    /// Optional selection marker in the same logical HUD pixels, `[x0, y0, x1, y1]`.
    pub marker: Option<[f32; 4]>,
}

/// Caret/selection state for one text input, expressed as Unicode scalar indices.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct TextInputCaret {
    pub cursor: usize,
    pub anchor: usize,
}

fn char_count(text: &str) -> usize {
    text.chars().count()
}

fn byte_index_for_char(text: &str, char_index: usize) -> usize {
    text.char_indices()
        .nth(char_index)
        .map(|(byte, _)| byte)
        .unwrap_or_else(|| text.len())
}

fn slice_chars(text: &str, start: usize, end: usize) -> String {
    let start_byte = byte_index_for_char(text, start);
    let end_byte = byte_index_for_char(text, end);
    text[start_byte..end_byte].to_string()
}

fn remove_char_range(text: &str, start: usize, end: usize) -> String {
    let start_byte = byte_index_for_char(text, start);
    let end_byte = byte_index_for_char(text, end);
    let mut out = String::with_capacity(text.len().saturating_sub(end_byte - start_byte));
    out.push_str(&text[..start_byte]);
    out.push_str(&text[end_byte..]);
    out
}

fn clamp_caret(caret: TextInputCaret, len: usize) -> TextInputCaret {
    TextInputCaret {
        cursor: caret.cursor.min(len),
        anchor: caret.anchor.min(len),
    }
}

fn normalized_selection(caret: TextInputCaret) -> Option<(usize, usize)> {
    if caret.cursor == caret.anchor {
        None
    } else {
        let start = caret.cursor.min(caret.anchor);
        let end = caret.cursor.max(caret.anchor);
        Some((start, end))
    }
}

/// Mutable interaction state for one document screen.
///
/// The document itself stays immutable. Scroll offsets, collapsed panels,
/// closed windows and the focused (raised) window live here and are keyed by
/// stable document paths: a window id, or `<window>/<row index>/...` for a
/// nested panel. State is deterministic and never reads a wall clock.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct UiInteractionState {
    screen: Option<String>,
    scroll_offsets: BTreeMap<String, f32>,
    collapsed: BTreeSet<String>,
    closed_windows: BTreeSet<String>,
    focused_window: Option<String>,
    open_dropdowns: BTreeSet<String>,
    text_inputs: BTreeMap<String, String>,
    text_carets: BTreeMap<String, TextInputCaret>,
    text_preedits: BTreeMap<String, String>,
    focused_input: Option<String>,
    focused_input_action: Option<String>,
    active_slider: Option<ActiveSlider>,
    active_scroll: Option<ActiveScroll>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct ActiveSlider {
    pub action_id: String,
    pub min: f32,
    pub max: f32,
    pub step: f32,
    pub track_x0: f32,
    pub track_x1: f32,
    pub last_value: Option<String>,
    pub template: String,
}

/// Active left-button drag of a scrollbar thumb.
#[derive(Debug, Clone, PartialEq)]
pub struct ActiveScroll {
    pub key: String,
    pub track: [f32; 4],
    pub content_height: f32,
    pub viewport_height: f32,
    /// Cursor-to-thumb-top offset captured at press time (logical px).
    pub grab_dy: f32,
}

impl UiInteractionState {
    pub fn new() -> Self {
        Self::default()
    }

    /// Clear all interaction state (scroll, collapse, focus, closed windows).
    pub fn reset(&mut self) {
        *self = Self::default();
    }

    /// Currently focused/raised window id, if any.
    pub fn focused_window(&self) -> Option<&str> {
        self.focused_window.as_deref()
    }

    /// Last applied scroll offset for a window/panel path key.
    pub fn scroll_offset(&self, key: &str) -> f32 {
        self.scroll_offsets.get(key).copied().unwrap_or(0.0)
    }

    /// Whether a collapsible window/panel path is collapsed.
    pub fn is_collapsed(&self, key: &str) -> bool {
        self.collapsed.contains(key)
    }

    /// Whether a window was closed with Escape.
    pub fn is_window_closed(&self, id: &str) -> bool {
        self.closed_windows.contains(id)
    }

    fn begin_screen(&mut self, screen: &str) {
        if self.screen.as_deref() != Some(screen) {
            *self = Self {
                screen: Some(screen.to_string()),
                ..Self::default()
            };
        }
    }

    fn set_scroll_offset(&mut self, key: &str, offset: f32) {
        if offset > 0.0 {
            self.scroll_offsets.insert(key.to_string(), offset);
        } else {
            self.scroll_offsets.remove(key);
        }
    }

    fn toggle_collapsed(&mut self, key: &str) {
        if !self.collapsed.remove(key) {
            self.collapsed.insert(key.to_string());
        }
    }

    pub fn is_dropdown_open(&self, key: &str) -> bool {
        self.open_dropdowns.contains(key)
    }

    pub fn toggle_dropdown(&mut self, key: &str) {
        if !self.open_dropdowns.remove(key) {
            self.open_dropdowns.insert(key.to_string());
        }
    }

    pub fn close_dropdown(&mut self, key: &str) {
        self.open_dropdowns.remove(key);
    }

    pub fn close_all_dropdowns(&mut self) {
        self.open_dropdowns.clear();
    }

    pub fn set_text_input(&mut self, key: &str, value: String) {
        let len = char_count(&value);
        let caret = self
            .text_carets
            .get(key)
            .copied()
            .map(|caret| clamp_caret(caret, len))
            .unwrap_or(TextInputCaret {
                cursor: len,
                anchor: len,
            });
        self.text_inputs.insert(key.to_string(), value);
        self.text_carets.insert(key.to_string(), caret);
    }

    pub fn text_input(&self, key: &str) -> Option<&str> {
        self.text_inputs.get(key).map(String::as_str)
    }

    pub fn text_input_caret(&self, key: &str) -> TextInputCaret {
        let len = self
            .text_inputs
            .get(key)
            .map_or(0, |value| char_count(value));
        self.text_carets
            .get(key)
            .copied()
            .map(|caret| clamp_caret(caret, len))
            .unwrap_or(TextInputCaret {
                cursor: len,
                anchor: len,
            })
    }

    pub fn text_input_select_all(&mut self, key: &str) {
        let len = self
            .text_inputs
            .get(key)
            .map_or(0, |value| char_count(value));
        self.text_carets.insert(
            key.to_string(),
            TextInputCaret {
                cursor: len,
                anchor: 0,
            },
        );
    }

    pub fn text_input_set_caret(&mut self, key: &str, cursor: usize, extend_selection: bool) {
        let len = self
            .text_inputs
            .get(key)
            .map_or(0, |value| char_count(value));
        let cursor = cursor.min(len);
        let current = self.text_input_caret(key);
        let anchor = if extend_selection {
            current.anchor
        } else {
            cursor
        };
        self.text_carets
            .insert(key.to_string(), TextInputCaret { cursor, anchor });
    }

    pub fn text_input_move_cursor(&mut self, key: &str, delta: i32, extend_selection: bool) {
        let current = self.text_input_caret(key);
        let len = self
            .text_inputs
            .get(key)
            .map_or(0, |value| char_count(value));
        let cursor = if delta.is_negative() {
            current.cursor.saturating_sub(delta.unsigned_abs() as usize)
        } else {
            current.cursor.saturating_add(delta as usize).min(len)
        };
        let anchor = if extend_selection {
            current.anchor
        } else {
            cursor
        };
        self.text_carets
            .insert(key.to_string(), TextInputCaret { cursor, anchor });
    }

    pub fn text_input_home(&mut self, key: &str, extend_selection: bool) {
        self.text_input_set_caret(key, 0, extend_selection);
    }

    pub fn text_input_end(&mut self, key: &str, extend_selection: bool) {
        let len = self
            .text_inputs
            .get(key)
            .map_or(0, |value| char_count(value));
        self.text_input_set_caret(key, len, extend_selection);
    }

    pub fn text_input_insert(&mut self, key: &str, text: &str) {
        let (value, caret) = {
            let len = self.text_inputs.get(key).map_or(0, |v| char_count(v));
            let caret = self
                .text_carets
                .get(key)
                .copied()
                .map(|caret| clamp_caret(caret, len))
                .unwrap_or(TextInputCaret {
                    cursor: len,
                    anchor: len,
                });
            let value = self
                .text_inputs
                .entry(key.to_string())
                .or_insert_with(String::new);
            (value, caret)
        };
        let (start, end) = normalized_selection(caret).unwrap_or((caret.cursor, caret.cursor));
        let mut updated = remove_char_range(value, start, end);
        let insert_at = byte_index_for_char(&updated, start);
        updated.insert_str(insert_at, text);
        let new_cursor = start + char_count(text);
        *value = updated;
        self.text_carets.insert(
            key.to_string(),
            TextInputCaret {
                cursor: new_cursor,
                anchor: new_cursor,
            },
        );
    }

    pub fn text_input_backspace(&mut self, key: &str) {
        let len = self.text_inputs.get(key).map_or(0, |v| char_count(v));
        let caret = self
            .text_carets
            .get(key)
            .copied()
            .map(|caret| clamp_caret(caret, len))
            .unwrap_or(TextInputCaret {
                cursor: len,
                anchor: len,
            });
        let Some(value) = self.text_inputs.get_mut(key) else {
            self.text_carets.insert(
                key.to_string(),
                TextInputCaret {
                    cursor: 0,
                    anchor: 0,
                },
            );
            return;
        };
        let (start, end, new_cursor) = if let Some((start, end)) = normalized_selection(caret) {
            (start, end, start)
        } else if caret.cursor == 0 {
            return;
        } else {
            (caret.cursor - 1, caret.cursor, caret.cursor - 1)
        };
        *value = remove_char_range(value, start, end);
        self.text_carets.insert(
            key.to_string(),
            TextInputCaret {
                cursor: new_cursor,
                anchor: new_cursor,
            },
        );
    }

    pub fn text_input_delete(&mut self, key: &str) {
        let len = self.text_inputs.get(key).map_or(0, |v| char_count(v));
        let caret = self
            .text_carets
            .get(key)
            .copied()
            .map(|caret| clamp_caret(caret, len))
            .unwrap_or(TextInputCaret {
                cursor: len,
                anchor: len,
            });
        let Some(value) = self.text_inputs.get_mut(key) else {
            self.text_carets.insert(
                key.to_string(),
                TextInputCaret {
                    cursor: 0,
                    anchor: 0,
                },
            );
            return;
        };
        let (start, end, new_cursor) = if let Some((start, end)) = normalized_selection(caret) {
            (start, end, start)
        } else if caret.cursor >= len {
            return;
        } else {
            (caret.cursor, caret.cursor + 1, caret.cursor)
        };
        *value = remove_char_range(value, start, end);
        self.text_carets.insert(
            key.to_string(),
            TextInputCaret {
                cursor: new_cursor,
                anchor: new_cursor,
            },
        );
    }

    pub fn text_input_selection(&self, key: &str) -> Option<String> {
        let value = self.text_inputs.get(key)?;
        let caret = self.text_input_caret(key);
        let (start, end) = normalized_selection(caret)?;
        let selected = slice_chars(value, start, end);
        if selected.is_empty() {
            None
        } else {
            Some(selected)
        }
    }

    pub fn text_input_copy(&self, key: &str) -> Option<String> {
        self.text_input_selection(key)
    }

    pub fn text_input_cut(&mut self, key: &str) -> Option<String> {
        let selected = self.text_input_selection(key)?;
        let caret = self.text_input_caret(key);
        let (start, end) = normalized_selection(caret)?;
        let value = self.text_inputs.get_mut(key)?;
        *value = remove_char_range(value, start, end);
        self.text_carets.insert(
            key.to_string(),
            TextInputCaret {
                cursor: start,
                anchor: start,
            },
        );
        let _ = end;
        Some(selected)
    }

    pub fn text_input_paste(&mut self, key: &str, text: &str) {
        self.text_input_insert(key, text);
    }

    /// Store an IME preedit (composition) string for a text input key.
    /// An empty string removes the preedit. The stored value is not mutated.
    pub fn text_input_set_preedit(&mut self, key: &str, text: &str) {
        if text.is_empty() {
            self.text_preedits.remove(key);
        } else {
            self.text_preedits.insert(key.to_string(), text.to_string());
        }
    }

    /// Non-empty IME preedit for a text input key, if present.
    pub fn text_input_preedit(&self, key: &str) -> Option<&str> {
        self.text_preedits
            .get(key)
            .map(String::as_str)
            .filter(|text| !text.is_empty())
    }

    /// Remove IME preedit for a text input key.
    pub fn text_input_clear_preedit(&mut self, key: &str) {
        self.text_preedits.remove(key);
    }

    pub fn focused_input(&self) -> Option<&str> {
        self.focused_input.as_deref()
    }

    pub fn focused_input_action(&self) -> Option<&str> {
        self.focused_input_action.as_deref()
    }

    pub fn set_focused_input(&mut self, key: Option<String>, action_id: Option<String>) {
        let focus_changed = self.focused_input != key;
        if focus_changed {
            if let Some(previous) = self.focused_input.as_deref() {
                self.text_preedits.remove(previous);
            }
        }
        if key.is_none() {
            // Passing None clears all preedits (including stale ones).
            self.text_preedits.clear();
        }
        self.focused_input = key;
        self.focused_input_action = action_id;
    }

    pub fn active_slider(&self) -> Option<&ActiveSlider> {
        self.active_slider.as_ref()
    }

    pub fn set_active_slider(&mut self, slider: Option<ActiveSlider>) {
        self.active_slider = slider;
    }

    pub fn active_scroll(&self) -> Option<&ActiveScroll> {
        self.active_scroll.as_ref()
    }

    pub fn set_active_scroll(&mut self, scroll: Option<ActiveScroll>) {
        self.active_scroll = scroll;
    }

    /// Updates the active scrollbar drag (if any) from a cursor Y position.
    /// Returns `true` when a drag was active and the scroll offset was updated.
    pub fn drag_active_scroll(&mut self, cursor_y: f32) -> bool {
        let Some(active) = self.active_scroll.clone() else {
            return false;
        };
        let offset = self.scroll_offset(&active.key);
        let Some(thumb) = scrollbar_thumb_rect(
            active.track,
            active.content_height,
            active.viewport_height,
            offset,
        ) else {
            return true;
        };
        let thumb_height = (thumb[3] - thumb[1]).max(0.0);
        let next = scroll_offset_for_drag(
            active.track,
            active.content_height,
            active.viewport_height,
            thumb_height,
            active.grab_dy,
            cursor_y,
        );
        self.set_scroll_offset(&active.key, next);
        true
    }
}

/// Outcome of a pointer press routed through the document interaction layer.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum UiClickResult {
    /// The cursor was not over any interactive document surface.
    Ignored,
    /// Focus, a collapse toggle or a modal backdrop consumed the click; no
    /// document action should be dispatched.
    Consumed,
    /// The click hit a document hit region.
    Action(OverlayAction),
}

/// Pure pointer classification for host routing. It mirrors [`UiOverlay::click`]
/// and [`UiOverlay::scroll`] consumption rules without mutating interaction
/// state, so the host can decide UI-versus-gameplay priority before dispatch.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct UiPointerState {
    /// A pointer press at the queried position belongs to the UI (inside a
    /// window, or anywhere while a modal is visible).
    pub consumes_press: bool,
    /// A wheel event at the queried position belongs to the UI (inside a
    /// scrollable area of the topmost window, or anywhere while a modal is
    /// visible).
    pub consumes_wheel: bool,
    /// The cursor is inside a visible UI window, not only on a modal backdrop.
    pub over_window: bool,
    /// A modal window is visible and owns pointer input across the viewport.
    pub modal: bool,
}

#[derive(Debug, Clone)]
struct WindowHit {
    id: String,
    rect: [f32; 4],
}

#[derive(Debug, Clone)]
struct ToggleHit {
    window_id: String,
    key: String,
    rect: [f32; 4],
}

#[derive(Debug, Clone)]
struct ScrollHit {
    window_id: String,
    key: String,
    rect: [f32; 4],
    max_scroll: f32,
    /// Exact track rect used by the rendered thumb (right-edge gutter).
    track: [f32; 4],
    content_height: f32,
    viewport_height: f32,
}

#[derive(Debug, Clone, Default)]
struct BuildMeta {
    /// Visible windows in paint order, bottom to top (and therefore also the
    /// Escape-close order, last = topmost).
    windows: Vec<WindowHit>,
    toggles: Vec<ToggleHit>,
    scroll_areas: Vec<ScrollHit>,
    top_modal: Option<String>,
    dropdown_regions: Vec<HitRegion>,
}

/// Frame plus deterministic interaction metadata for one document screen.
///
/// Built by [`build_overlay_with_state`]. The frame is what the renderer draws;
/// [`UiOverlay::click`], [`UiOverlay::scroll`] and [`UiOverlay::escape`] apply
/// the same geometry to [`UiInteractionState`] so input and pixels cannot
/// drift.
#[derive(Debug, Clone)]
pub struct UiOverlay {
    frame: OverlayFrame,
    meta: BuildMeta,
    screen: String,
    schema_version: u32,
}

impl UiOverlay {
    pub fn into_frame(self) -> OverlayFrame {
        self.frame
    }

    pub fn frame(&self) -> &OverlayFrame {
        &self.frame
    }

    /// Whether the document currently shows a modal window. A visible modal
    /// owns pointer input across the whole viewport until it is dismissed.
    pub fn has_modal(&self) -> bool {
        self.meta.top_modal.is_some()
    }

    /// Classify the pointer at `cursor` (logical HUD pixels) without mutating
    /// [`UiInteractionState`]. Mirrors [`Self::click`] and [`Self::scroll`].
    pub fn pointer_state(&self, cursor: (f32, f32)) -> UiPointerState {
        if self.meta.windows.is_empty() {
            return UiPointerState::default();
        }
        if let Some(modal_id) = &self.meta.top_modal {
            let Some(modal) = self
                .meta
                .windows
                .iter()
                .find(|window| &window.id == modal_id)
            else {
                return UiPointerState::default();
            };
            return UiPointerState {
                consumes_press: true,
                consumes_wheel: true,
                over_window: contains(modal.rect, cursor),
                modal: true,
            };
        }
        let Some(window) = self
            .meta
            .windows
            .iter()
            .rev()
            .find(|window| contains(window.rect, cursor))
        else {
            return UiPointerState::default();
        };
        let consumes_wheel = self
            .meta
            .scroll_areas
            .iter()
            .rev()
            .any(|area| area.window_id == window.id && contains(area.rect, cursor));
        UiPointerState {
            consumes_press: true,
            consumes_wheel,
            over_window: true,
            modal: false,
        }
    }

    /// Route a left-button press at `cursor` (logical HUD pixels).
    ///
    /// Focus changes and collapse toggles are applied to `state`; a hit on a
    /// generic action is returned for the host to dispatch. While a modal is
    /// visible only the topmost modal receives clicks and its backdrop is
    /// reported as [`UiClickResult::Consumed`].
    pub fn click(&self, state: &mut UiInteractionState, cursor: (f32, f32)) -> UiClickResult {
        if self.meta.windows.is_empty() {
            return UiClickResult::Ignored;
        }
        if let Some(modal_id) = &self.meta.top_modal {
            let Some(modal) = self
                .meta
                .windows
                .iter()
                .find(|window| &window.id == modal_id)
            else {
                return UiClickResult::Ignored;
            };
            if !contains(modal.rect, cursor) {
                return UiClickResult::Consumed;
            }
            return self.click_in_window(state, &modal.id, cursor);
        }
        let Some(window) = self
            .meta
            .windows
            .iter()
            .rev()
            .find(|window| contains(window.rect, cursor))
        else {
            return UiClickResult::Ignored;
        };
        self.click_in_window(state, &window.id, cursor)
    }

    fn click_in_window(
        &self,
        state: &mut UiInteractionState,
        window_id: &str,
        cursor: (f32, f32),
    ) -> UiClickResult {
        state.begin_screen(&self.screen);
        state.focused_window = Some(window_id.to_string());
        if let Some(area) = self.meta.scroll_areas.iter().rev().find(|area| {
            area.window_id == window_id
                && area.max_scroll > 0.0
                && cursor.0 >= area.track[0] - 2.0
                && cursor.0 <= area.track[2] + 2.0
                && cursor.1 >= area.track[1]
                && cursor.1 <= area.track[3]
        }) {
            let offset = state.scroll_offset(&area.key);
            if let Some(thumb) = scrollbar_thumb_rect(
                area.track,
                area.content_height,
                area.viewport_height,
                offset,
            ) {
                let thumb_h = (thumb[3] - thumb[1]).max(0.0);
                let on_thumb = cursor.0 >= area.track[0] - 2.0
                    && cursor.0 <= area.track[2] + 2.0
                    && cursor.1 >= thumb[1]
                    && cursor.1 <= thumb[3];
                let grab_dy = if on_thumb {
                    cursor.1 - thumb[1]
                } else {
                    let grab_dy = thumb_h * 0.5;
                    let next = scroll_offset_for_drag(
                        area.track,
                        area.content_height,
                        area.viewport_height,
                        thumb_h,
                        grab_dy,
                        cursor.1,
                    );
                    state.set_scroll_offset(&area.key, next);
                    grab_dy
                };
                state.set_active_scroll(Some(ActiveScroll {
                    key: area.key.clone(),
                    track: area.track,
                    content_height: area.content_height,
                    viewport_height: area.viewport_height,
                    grab_dy,
                }));
                return UiClickResult::Consumed;
            }
        }
        if let Some(toggle) = self
            .meta
            .toggles
            .iter()
            .rev()
            .find(|toggle| toggle.window_id == window_id && contains(toggle.rect, cursor))
        {
            state.toggle_collapsed(&toggle.key);
            return UiClickResult::Consumed;
        }
        if let Some(action) =
            oncraft_wgpu_renderer::hit_test(&self.frame, cursor.0, cursor.1).cloned()
        {
            if action == OverlayAction::ModalBackdrop {
                return UiClickResult::Consumed;
            }
            return UiClickResult::Action(action);
        }
        // A click inside a window always belongs to the UI, even when it
        // missed a row hit region.
        UiClickResult::Consumed
    }

    /// Route a wheel event at `cursor` (logical HUD pixels).
    ///
    /// Returns `true` when the document consumed the wheel, so the host must
    /// not zoom the camera. Scrolling is clamped to the scrollable container
    /// under the cursor; a modal owns the wheel everywhere (its scroll area
    /// scrolls, its backdrop is swallowed).
    pub fn scroll(&self, state: &mut UiInteractionState, cursor: (f32, f32), lines: f32) -> bool {
        if self.meta.windows.is_empty() {
            return false;
        }
        if let Some(modal_id) = &self.meta.top_modal {
            let Some(modal) = self
                .meta
                .windows
                .iter()
                .find(|window| &window.id == modal_id)
            else {
                return false;
            };
            if !contains(modal.rect, cursor) {
                return true;
            }
            if let Some(area) = self
                .meta
                .scroll_areas
                .iter()
                .rev()
                .find(|area| &area.window_id == modal_id && contains(area.rect, cursor))
            {
                self.scroll_area(state, area, lines);
            }
            return true;
        }
        let Some(window) = self
            .meta
            .windows
            .iter()
            .rev()
            .find(|window| contains(window.rect, cursor))
        else {
            return false;
        };
        let Some(area) = self
            .meta
            .scroll_areas
            .iter()
            .rev()
            .find(|area| area.window_id == window.id && contains(area.rect, cursor))
        else {
            return false;
        };
        self.scroll_area(state, area, lines);
        true
    }

    fn scroll_area(&self, state: &mut UiInteractionState, area: &ScrollHit, lines: f32) {
        state.begin_screen(&self.screen);
        let next = (state.scroll_offset(&area.key) - lines * SCROLL_LINE_PX)
            .clamp(0.0, area.max_scroll.max(0.0));
        state.set_scroll_offset(&area.key, next);
    }

    /// Handle `Escape`: on schema v3 documents close the topmost visible
    /// window and return `true`. Older documents return `false` so v1/v2 hosts
    /// keep their existing Escape behavior (for example clearing selection).
    pub fn escape(&self, state: &mut UiInteractionState) -> bool {
        if self.schema_version < 3 {
            return false;
        }
        let Some(topmost) = self.meta.windows.last() else {
            return false;
        };
        state.begin_screen(&self.screen);
        state.closed_windows.insert(topmost.id.clone());
        if state.focused_window.as_deref() == Some(topmost.id.as_str()) {
            state.focused_window = None;
        }
        true
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum UiDocumentError {
    Io(String),
    Json(String),
    Unsupported(String),
    Invalid(String),
    Asset(String),
}

impl std::fmt::Display for UiDocumentError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Io(detail) => write!(formatter, "ui document I/O: {detail}"),
            Self::Json(detail) => write!(formatter, "ui document JSON: {detail}"),
            Self::Unsupported(detail) => write!(formatter, "unsupported ui document: {detail}"),
            Self::Invalid(detail) => write!(formatter, "invalid ui document: {detail}"),
            Self::Asset(detail) => write!(formatter, "ui asset: {detail}"),
        }
    }
}

impl std::error::Error for UiDocumentError {}

impl UiDocument {
    pub fn load(path: &Path) -> Result<Self, UiDocumentError> {
        let bytes = std::fs::read(path)
            .map_err(|error| UiDocumentError::Io(format!("{}: {error}", path.display())))?;
        let document: Self = serde_json::from_slice(&bytes)
            .map_err(|error| UiDocumentError::Json(format!("{}: {error}", path.display())))?;
        document.validate()?;
        Ok(document)
    }

    /// Built-in panel shown when no external `--ui-document` is supplied.
    pub fn selection() -> Self {
        serde_json::from_str(SELECTION_JSON).expect("built-in selection UI document must be valid")
    }

    pub fn validate(&self) -> Result<(), UiDocumentError> {
        if self.format != FORMAT {
            return Err(UiDocumentError::Unsupported(format!(
                "format '{}', expected '{FORMAT}'",
                self.format
            )));
        }
        if !SUPPORTED_VERSIONS.contains(&self.version) {
            return Err(UiDocumentError::Unsupported(format!(
                "schema version {}, supported {SUPPORTED_VERSIONS:?}",
                self.version
            )));
        }
        if self.themes.len() > 32 {
            return Err(UiDocumentError::Invalid(format!(
                "{} themes, max 32",
                self.themes.len()
            )));
        }
        for (id, theme) in &self.themes {
            validate_id("theme", id)?;
            theme.resolve()?;
        }
        if self.screens.is_empty() {
            return Err(UiDocumentError::Invalid(
                "at least one screen is required".to_string(),
            ));
        }
        let mut screen_ids = std::collections::BTreeSet::new();
        for screen in &self.screens {
            validate_id("screen", &screen.id)?;
            if !screen_ids.insert(screen.id.as_str()) {
                return Err(UiDocumentError::Invalid(format!(
                    "duplicate screen id '{}'",
                    screen.id
                )));
            }
            if screen.windows.len() > MAX_WINDOWS {
                return Err(UiDocumentError::Invalid(format!(
                    "screen '{}' has {} windows, max {MAX_WINDOWS}",
                    screen.id,
                    screen.windows.len()
                )));
            }
            if let Some(theme) = &screen.theme {
                if !self.themes.contains_key(theme) {
                    return Err(UiDocumentError::Invalid(format!(
                        "screen '{}' references unknown theme '{theme}'",
                        screen.id
                    )));
                }
            }
            let mut window_ids = std::collections::BTreeSet::new();
            for window in &screen.windows {
                if !window_ids.insert(window.id.as_str()) {
                    return Err(UiDocumentError::Invalid(format!(
                        "screen '{}' has duplicate window id '{}'",
                        screen.id, window.id
                    )));
                }
                window.validate(&screen.id)?;
            }
        }
        Ok(())
    }

    pub fn screen(&self, id: &str) -> Option<&UiScreen> {
        self.screens.iter().find(|screen| screen.id == id)
    }

    fn palette_for(&self, screen: &UiScreen) -> Result<UiPalette, UiDocumentError> {
        match &screen.theme {
            Some(id) => self
                .themes
                .get(id)
                .ok_or_else(|| {
                    UiDocumentError::Invalid(format!(
                        "screen '{}' references unknown theme '{id}'",
                        screen.id
                    ))
                })?
                .resolve(),
            None => Ok(UiPalette::default()),
        }
    }

    /// Default screen: the explicit id when it exists, otherwise the first.
    pub fn default_screen_id(&self, requested: Option<&str>) -> Option<String> {
        match requested {
            Some(id) if self.screen(id).is_some() => Some(id.to_string()),
            Some(_) => None,
            None => self.screens.first().map(|screen| screen.id.clone()),
        }
    }
}

impl UiWindow {
    fn validate(&self, screen: &str) -> Result<(), UiDocumentError> {
        validate_id("window", &self.id)?;
        validate_text(
            &format!("screen '{screen}' window '{}' title", self.id),
            &self.title,
        )?;
        if !self.width.is_finite() || self.width <= 0.0 {
            return Err(UiDocumentError::Invalid(format!(
                "window '{}' width must be positive and finite",
                self.id
            )));
        }
        if !self.offset.iter().all(|value| value.is_finite()) {
            return Err(UiDocumentError::Invalid(format!(
                "window '{}' offset must be finite",
                self.id
            )));
        }
        if let Some(max_height) = self.max_height {
            if !max_height.is_finite() || max_height <= 0.0 || max_height > 4096.0 {
                return Err(UiDocumentError::Invalid(format!(
                    "window '{}' maxHeight must be finite and in (0, 4096]",
                    self.id
                )));
            }
        }
        if self.rows.len() > MAX_ROWS {
            return Err(UiDocumentError::Invalid(format!(
                "window '{}' has {} rows, max {MAX_ROWS}",
                self.id,
                self.rows.len()
            )));
        }
        let mut widgets = 0usize;
        for row in &self.rows {
            validate_widget(row, screen, &self.id, 0, &mut widgets)?;
        }
        Ok(())
    }
}

fn validate_widget(
    widget: &UiWidget,
    screen: &str,
    window: &str,
    depth: usize,
    count: &mut usize,
) -> Result<(), UiDocumentError> {
    if depth > MAX_DEPTH {
        return Err(UiDocumentError::Invalid(format!(
            "screen '{screen}' window '{window}' exceeds widget nesting depth {MAX_DEPTH}"
        )));
    }
    *count += 1;
    if *count > MAX_WIDGETS {
        return Err(UiDocumentError::Invalid(format!(
            "screen '{screen}' window '{window}' has more than {MAX_WIDGETS} widgets"
        )));
    }
    match widget {
        UiWidget::Label { text, tooltip, .. } => {
            validate_text("label", text)?;
            if let Some(tooltip) = tooltip {
                validate_text("label tooltip", tooltip)?;
            }
        }
        UiWidget::Button {
            text,
            action,
            tooltip,
        } => {
            validate_text("button", text)?;
            validate_action(action)?;
            if let Some(tooltip) = tooltip {
                validate_text("button tooltip", tooltip)?;
            }
        }
        UiWidget::List {
            items,
            empty,
            action,
            ..
        } => {
            if items.len() > MAX_ROWS {
                return Err(UiDocumentError::Invalid(format!(
                    "list has {} items, max {MAX_ROWS}",
                    items.len()
                )));
            }
            for item in items {
                validate_text("list item", item)?;
            }
            if let Some(empty) = empty {
                validate_text("list empty text", empty)?;
            }
            if let Some(action) = action {
                validate_action(action)?;
            }
        }
        UiWidget::Checkbox {
            label,
            action,
            value_key,
            tooltip,
            ..
        } => {
            validate_text("checkbox label", label)?;
            validate_action(action)?;
            if let Some(key) = value_key {
                validate_text("checkbox valueKey", key)?;
            }
            if let Some(tooltip) = tooltip {
                validate_text("checkbox tooltip", tooltip)?;
            }
        }
        UiWidget::Slider {
            label,
            action,
            min,
            max,
            value,
            step,
            value_key,
            tooltip,
        } => {
            validate_text("slider label", label)?;
            validate_action(action)?;
            for (name, v) in [
                ("min", *min),
                ("max", *max),
                ("value", *value),
                ("step", *step),
            ] {
                if !v.is_finite() {
                    return Err(UiDocumentError::Invalid(format!(
                        "slider {name} must be finite"
                    )));
                }
            }
            if *max < *min {
                return Err(UiDocumentError::Invalid(
                    "slider max must be >= min".to_string(),
                ));
            }
            if *step < 0.0 {
                return Err(UiDocumentError::Invalid(
                    "slider step must be >= 0".to_string(),
                ));
            }
            if let Some(key) = value_key {
                validate_text("slider valueKey", key)?;
            }
            if let Some(tooltip) = tooltip {
                validate_text("slider tooltip", tooltip)?;
            }
        }
        UiWidget::TextInput {
            label,
            action,
            value,
            placeholder,
            value_key,
            tooltip,
        } => {
            validate_text("text-input label", label)?;
            validate_action(action)?;
            validate_text("text-input value", value)?;
            if let Some(p) = placeholder {
                validate_text("text-input placeholder", p)?;
            }
            if let Some(key) = value_key {
                validate_text("text-input valueKey", key)?;
            }
            if let Some(tooltip) = tooltip {
                validate_text("text-input tooltip", tooltip)?;
            }
        }
        UiWidget::Dropdown {
            label,
            action,
            options,
            selected,
            value_key,
            tooltip,
        } => {
            validate_text("dropdown label", label)?;
            validate_action(action)?;
            if options.len() > MAX_ROWS {
                return Err(UiDocumentError::Invalid(format!(
                    "dropdown has {} options, max {MAX_ROWS}",
                    options.len()
                )));
            }
            for opt in options {
                validate_text("dropdown option", opt)?;
            }
            validate_text("dropdown selected", selected)?;
            if let Some(key) = value_key {
                validate_text("dropdown valueKey", key)?;
            }
            if let Some(tooltip) = tooltip {
                validate_text("dropdown tooltip", tooltip)?;
            }
        }
        UiWidget::Separator => {}
        UiWidget::Spacer { height } => {
            if !height.is_finite() || *height < 0.0 || *height > 512.0 {
                return Err(UiDocumentError::Invalid(
                    "spacer height must be finite and in 0..=512".to_string(),
                ));
            }
        }
        UiWidget::Image {
            source,
            caption,
            height,
            action,
            tooltip,
        } => {
            if source.trim().is_empty() {
                return Err(UiDocumentError::Invalid(
                    "image source must not be empty".to_string(),
                ));
            }
            validate_image_source(source)?;
            validate_text("image caption", caption)?;
            if !height.is_finite() || *height < 16.0 || *height > 512.0 {
                return Err(UiDocumentError::Invalid(
                    "image height must be finite and in 16..=512".to_string(),
                ));
            }
            if let Some(action) = action {
                validate_action(action)?;
            }
            if let Some(tooltip) = tooltip {
                validate_text("image tooltip", tooltip)?;
            }
        }
        UiWidget::Panel {
            title,
            rows,
            height,
            max_height,
            collapsible,
            ..
        } => {
            if let Some(title) = title {
                validate_text("panel title", title)?;
            }
            if let Some(height) = height {
                if !height.is_finite() || *height < 0.0 || *height > 2048.0 {
                    return Err(UiDocumentError::Invalid(
                        "panel height must be finite and in 0..=2048".to_string(),
                    ));
                }
            }
            if let Some(max_height) = max_height {
                if !max_height.is_finite() || *max_height <= 0.0 || *max_height > 2048.0 {
                    return Err(UiDocumentError::Invalid(
                        "panel maxHeight must be finite and in (0, 2048]".to_string(),
                    ));
                }
            }
            if *collapsible && title.is_none() {
                return Err(UiDocumentError::Invalid(
                    "collapsible panel requires a title".to_string(),
                ));
            }
            if rows.len() > MAX_ROWS {
                return Err(UiDocumentError::Invalid(format!(
                    "panel has {} rows, max {MAX_ROWS}",
                    rows.len()
                )));
            }
            for row in rows {
                validate_widget(row, screen, window, depth + 1, count)?;
            }
        }
    }
    Ok(())
}

fn validate_action(action: &UiAction) -> Result<(), UiDocumentError> {
    validate_id("action", &action.id)?;
    if let Some(payload) = &action.payload {
        validate_text("action payload", payload)?;
    }
    Ok(())
}

fn validate_id(what: &str, id: &str) -> Result<(), UiDocumentError> {
    if id.trim().is_empty() {
        return Err(UiDocumentError::Invalid(format!("{what} id is empty")));
    }
    if id.len() > 64
        || !id
            .bytes()
            .all(|byte| byte.is_ascii_alphanumeric() || matches!(byte, b'-' | b'_' | b'.' | b':'))
    {
        return Err(UiDocumentError::Invalid(format!(
            "{what} id '{id}' must be 1..=64 portable ASCII characters"
        )));
    }
    Ok(())
}

fn validate_text(context: &str, text: &str) -> Result<(), UiDocumentError> {
    if text.len() > MAX_TEXT {
        return Err(UiDocumentError::Invalid(format!(
            "{context} is longer than {MAX_TEXT} bytes"
        )));
    }
    Ok(())
}

/// Image sources are static asset keys resolved against the document folder.
/// Data bindings and paths escaping that folder are rejected so the startup
/// asset pass and the rendered texture key can never disagree.
fn validate_image_source(source: &str) -> Result<(), UiDocumentError> {
    validate_text("image source", source)?;
    if source.contains("{{") {
        return Err(UiDocumentError::Invalid(
            "image source is static and cannot contain data bindings".to_string(),
        ));
    }
    // Asset paths are cross-platform document keys, not host paths: require
    // forward slashes and reject drive prefixes / alternate data streams.
    if source.contains('\\') || source.contains(':') {
        return Err(UiDocumentError::Invalid(format!(
            "image source '{source}' must use forward-slash relative paths"
        )));
    }
    let path = std::path::Path::new(source);
    let mut components = path.components();
    let Some(first) = components.next() else {
        return Err(UiDocumentError::Invalid(
            "image source must not be empty".to_string(),
        ));
    };
    if !matches!(first, std::path::Component::Normal(_)) {
        return Err(UiDocumentError::Invalid(format!(
            "image source '{source}' must be relative to the document"
        )));
    }
    for component in components {
        if !matches!(
            component,
            std::path::Component::Normal(_) | std::path::Component::CurDir
        ) {
            return Err(UiDocumentError::Invalid(format!(
                "image source '{source}' must not escape the document folder"
            )));
        }
    }
    Ok(())
}

fn default_window_width() -> f32 {
    340.0
}

fn default_image_height() -> f32 {
    64.0
}

fn default_slider_min() -> f32 {
    0.0
}

fn default_slider_max() -> f32 {
    1.0
}

fn default_slider_step() -> f32 {
    0.0
}

/// Machine-readable description of one document screen, with `{{key}}` values resolved.
///
/// The overlay frame itself is pixels and hit regions. This snapshot is the semantic view an
/// observing agent needs to read the frame without a window: document format/version, the active
/// screen, every window and row in render order, and the opaque actions the rows dispatch. It is
/// derived from the same parsed document as [`build_overlay`], so text and actions cannot drift.
#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct UiScreenSnapshot {
    pub format: String,
    pub version: u32,
    pub screen: String,
    /// Every screen id in the document, in document order.
    pub screens: Vec<String>,
    pub windows: Vec<UiWindowSnapshot>,
}

fn is_false(value: &bool) -> bool {
    !*value
}

fn is_zero(value: &i32) -> bool {
    *value == 0
}

#[derive(Debug, Clone, Default, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct UiWindowSnapshot {
    pub id: String,
    pub title: String,
    pub anchor: &'static str,
    pub width: f32,
    pub offset: [f32; 2],
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub max_height: Option<f32>,
    #[serde(default, skip_serializing_if = "is_false")]
    pub scrollable: bool,
    #[serde(default, skip_serializing_if = "is_false")]
    pub collapsible: bool,
    #[serde(default, skip_serializing_if = "is_false")]
    pub modal: bool,
    #[serde(default, skip_serializing_if = "is_zero")]
    pub z_index: i32,
    pub rows: Vec<UiWidgetSnapshot>,
}

/// One row of a window. Only fields meaningful for `kind` are serialized.
#[derive(Debug, Clone, Default, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct UiWidgetSnapshot {
    pub kind: &'static str,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub text: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub style: Option<&'static str>,
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub items: Vec<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub action: Option<UiActionSnapshot>,
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub rows: Vec<UiWidgetSnapshot>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub max_height: Option<f32>,
    #[serde(skip_serializing_if = "is_false")]
    pub scrollable: bool,
    #[serde(skip_serializing_if = "is_false")]
    pub collapsible: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct UiActionSnapshot {
    pub id: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub payload: Option<String>,
}

impl UiDocument {
    /// Describe one screen with bindings resolved, without touching any state.
    ///
    /// Rows beyond [`MAX_DEPTH`] are omitted exactly like [`build_overlay`] omits them, so the
    /// snapshot never advertises a row that is not rendered.
    pub fn snapshot(
        &self,
        screen: &str,
        data: &UiData,
    ) -> Result<UiScreenSnapshot, UiDocumentError> {
        let screen_ref = self
            .screen(screen)
            .ok_or_else(|| UiDocumentError::Invalid(format!("screen '{screen}' is not present")))?;
        Ok(UiScreenSnapshot {
            format: self.format.clone(),
            version: self.version,
            screen: screen_ref.id.clone(),
            screens: self
                .screens
                .iter()
                .map(|screen| screen.id.clone())
                .collect(),
            windows: screen_ref
                .windows
                .iter()
                .map(|window| UiWindowSnapshot {
                    id: window.id.clone(),
                    title: bind(&window.title, data),
                    anchor: window.anchor.as_str(),
                    width: window.width,
                    offset: window.offset,
                    max_height: window.max_height,
                    scrollable: window.scrollable,
                    collapsible: window.collapsible,
                    modal: window.modal,
                    z_index: window.z_index,
                    rows: window
                        .rows
                        .iter()
                        .filter_map(|row| widget_snapshot(row, data, 0))
                        .collect(),
                })
                .collect(),
        })
    }
}

fn widget_snapshot(widget: &UiWidget, data: &UiData, depth: usize) -> Option<UiWidgetSnapshot> {
    if depth > MAX_DEPTH {
        return None;
    }
    let snapshot = match widget {
        UiWidget::Label { text, style, .. } => UiWidgetSnapshot {
            kind: "label",
            text: Some(bind(text, data)),
            style: Some(style.as_str()),
            ..UiWidgetSnapshot::default()
        },
        UiWidget::Button { text, action, .. } => UiWidgetSnapshot {
            kind: "button",
            text: Some(bind(text, data)),
            action: Some(action_snapshot(action)),
            ..UiWidgetSnapshot::default()
        },
        UiWidget::List { items, action, .. } => UiWidgetSnapshot {
            kind: "list",
            items: items.iter().map(|item| bind(item, data)).collect(),
            action: action.as_ref().map(action_snapshot),
            ..UiWidgetSnapshot::default()
        },
        UiWidget::Checkbox {
            label,
            action,
            checked,
            value_key,
            ..
        } => UiWidgetSnapshot {
            kind: "checkbox",
            text: Some(bind(label, data)),
            action: Some(action_snapshot(action)),
            style: Some(
                if value_key
                    .as_ref()
                    .and_then(|k| data.get(k))
                    .map(|v| matches!(v, "true" | "1" | "yes" | "on"))
                    .unwrap_or(*checked)
                {
                    "checked"
                } else {
                    "unchecked"
                },
            ),
            ..UiWidgetSnapshot::default()
        },
        UiWidget::Slider {
            label,
            action,
            min,
            max,
            value,
            value_key,
            ..
        } => UiWidgetSnapshot {
            kind: "slider",
            text: Some(bind(label, data)),
            action: Some(action_snapshot(action)),
            items: vec![
                format!("{}", min),
                format!(
                    "{}",
                    value_key
                        .as_ref()
                        .and_then(|k| data.get(k))
                        .and_then(|s| s.parse::<f32>().ok())
                        .unwrap_or(*value)
                ),
                format!("{}", max),
            ],
            ..UiWidgetSnapshot::default()
        },
        UiWidget::TextInput {
            label,
            action,
            value,
            placeholder,
            value_key,
            ..
        } => UiWidgetSnapshot {
            kind: "text-input",
            text: Some(bind(label, data)),
            action: Some(action_snapshot(action)),
            items: vec![
                value_key
                    .as_ref()
                    .and_then(|k| data.get(k))
                    .map(str::to_owned)
                    .unwrap_or_else(|| bind(value, data)),
                placeholder
                    .as_ref()
                    .map(|p| bind(p, data))
                    .unwrap_or_default(),
            ],
            ..UiWidgetSnapshot::default()
        },
        UiWidget::Dropdown {
            label,
            action,
            options,
            selected,
            value_key,
            ..
        } => UiWidgetSnapshot {
            kind: "dropdown",
            text: Some(bind(label, data)),
            action: Some(action_snapshot(action)),
            items: {
                let mut v = vec![value_key
                    .as_ref()
                    .and_then(|k| data.get(k))
                    .map(str::to_owned)
                    .unwrap_or_else(|| bind(selected, data))];
                v.extend(options.iter().map(|o| bind(o, data)));
                v
            },
            ..UiWidgetSnapshot::default()
        },
        UiWidget::Separator => UiWidgetSnapshot {
            kind: "separator",
            ..UiWidgetSnapshot::default()
        },
        UiWidget::Spacer { .. } => UiWidgetSnapshot {
            kind: "spacer",
            ..UiWidgetSnapshot::default()
        },
        UiWidget::Image {
            caption, action, ..
        } => UiWidgetSnapshot {
            kind: "image",
            text: Some(bind(caption, data)),
            action: action.as_ref().map(action_snapshot),
            ..UiWidgetSnapshot::default()
        },
        UiWidget::Panel {
            title,
            rows,
            max_height,
            scrollable,
            collapsible,
            ..
        } => UiWidgetSnapshot {
            kind: "panel",
            text: title.as_ref().map(|title| bind(title, data)),
            rows: rows
                .iter()
                .filter_map(|row| widget_snapshot(row, data, depth + 1))
                .collect(),
            max_height: *max_height,
            scrollable: *scrollable,
            collapsible: *collapsible,
            ..UiWidgetSnapshot::default()
        },
    };
    Some(snapshot)
}

fn action_snapshot(action: &UiAction) -> UiActionSnapshot {
    UiActionSnapshot {
        id: action.id.clone(),
        payload: action.payload.clone(),
    }
}

struct PlannedWindow<'a> {
    document_index: usize,
    window: &'a UiWindow,
    x: f32,
    y: f32,
    width: f32,
    height: f32,
    collapsed: bool,
    content_height: f32,
    body_raw: [f32; 4],
    body_clip: [f32; 4],
}

/// Build the final overlay frame for one screen with a fresh interaction state.
///
/// This stateless entry point keeps v1/v2 callers working. Stateful callers
/// (the native window) use [`build_overlay_with_state`] and route input through
/// [`UiOverlay`].
pub fn build_overlay(
    document: &UiDocument,
    options: &UiFrameOptions<'_>,
    size: [u32; 2],
    atlas: &GlyphAtlas,
) -> Result<OverlayFrame, UiDocumentError> {
    let mut state = UiInteractionState::new();
    build_overlay_with_state(document, options, size, atlas, &mut state).map(UiOverlay::into_frame)
}

/// Build the overlay frame and interaction metadata for one screen.
///
/// Layout is deterministic and clamped to the viewport. Scroll offsets are
/// clamped to each container's current maximum on every build, so shrinking
/// the viewport or collapsing content never leaves a stale offset. `state` is
/// reset when the active screen changes.
pub fn build_overlay_with_state(
    document: &UiDocument,
    options: &UiFrameOptions<'_>,
    size: [u32; 2],
    atlas: &GlyphAtlas,
    state: &mut UiInteractionState,
) -> Result<UiOverlay, UiDocumentError> {
    let screen = document.screen(options.screen).ok_or_else(|| {
        UiDocumentError::Invalid(format!("screen '{}' is not present", options.screen))
    })?;
    let theme = document.palette_for(screen)?;
    state.begin_screen(&screen.id);
    let width = size[0].max(1) as f32;
    let height = size[1].max(1) as f32;
    let root_clip = [0.0, 0.0, width, height];

    // Anchors stack in document order; z-order only affects painting and hit
    // priority, so focusing a window never moves it to another anchor slot.
    let mut anchors = AnchorCursor::default();
    let mut planned: Vec<PlannedWindow<'_>> = Vec::new();
    for (document_index, window) in screen.windows.iter().enumerate() {
        if state.is_window_closed(&window.id) {
            continue;
        }
        let collapsed = window.collapsible && state.is_collapsed(&window.id);
        let window_width = window
            .width
            .clamp(180.0, 720.0)
            .min((width - MARGIN * 2.0).max(1.0));
        let content_height = if collapsed {
            0.0
        } else {
            measure_rows(
                &window.rows,
                (window_width - PADDING * 2.0).max(1.0),
                atlas,
                state,
                &window.id,
            )
        };
        let natural_height = if collapsed {
            COLLAPSED_WINDOW_HEIGHT
        } else {
            TITLE_HEIGHT + content_height + PADDING
        };
        let viewport_cap = (height - MARGIN * 2.0).max(1.0);
        let cap = window
            .max_height
            .map_or(viewport_cap, |max_height| max_height.min(viewport_cap));
        let window_height = natural_height.min(cap).max(TITLE_HEIGHT.min(cap)).max(1.0);
        let (x, y) = anchors.position(
            window.anchor,
            width,
            height,
            window_width,
            window_height,
            window.offset,
        );
        let body_raw = [
            x + 1.0,
            y + TITLE_HEIGHT,
            x + window_width - 1.0,
            y + window_height - 1.0,
        ];
        let body_clip = if collapsed {
            [0.0; 4]
        } else {
            intersect_rect(body_raw, root_clip).unwrap_or([0.0; 4])
        };
        planned.push(PlannedWindow {
            document_index,
            window,
            x,
            y,
            width: window_width,
            height: window_height,
            collapsed,
            content_height,
            body_raw,
            body_clip,
        });
    }
    if let Some(focus) = state.focused_window.clone() {
        if !planned.iter().any(|planned| planned.window.id == focus) {
            state.focused_window = None;
        }
    }
    let focused = state.focused_window.clone();

    // Paint order, bottom to top: non-modal before modal, unfocused before
    // focused, then explicit zIndex, then document order. The last item is the
    // topmost window (also what Escape closes).
    let mut order: Vec<usize> = (0..planned.len()).collect();
    order.sort_by_key(|&index| {
        let planned = &planned[index];
        (
            planned.window.modal,
            focused.as_deref() == Some(planned.window.id.as_str()),
            planned.window.z_index,
            planned.document_index,
        )
    });
    let top_modal = order
        .iter()
        .rev()
        .find(|&&index| planned[index].window.modal)
        .map(|&index| planned[index].window.id.clone());

    let mut frame = OverlayFrame::default();
    if let Some(marker) = options.marker {
        push_marker(&mut frame, width, height, marker);
    }
    let mut meta = BuildMeta {
        top_modal,
        ..BuildMeta::default()
    };
    for &index in &order {
        let planned = &planned[index];
        let rect = intersect_rect(
            [
                planned.x,
                planned.y,
                planned.x + planned.width,
                planned.y + planned.height,
            ],
            root_clip,
        )
        .unwrap_or([
            planned.x,
            planned.y,
            planned.x + planned.width,
            planned.y + planned.height,
        ]);
        meta.windows.push(WindowHit {
            id: planned.window.id.clone(),
            rect,
        });
    }

    struct WindowRegions {
        id: String,
        regions: Vec<HitRegion>,
    }
    let mut window_regions: Vec<WindowRegions> = Vec::with_capacity(order.len());
    for &index in &order {
        let planned = &planned[index];
        let mut local = OverlayFrame::default();
        {
            let rows = RowLayout {
                x: planned.x + PADDING,
                width: (planned.width - PADDING * 2.0).max(1.0),
                width_screen: width,
                height_screen: height,
                clip: planned.body_clip,
                path: planned.window.id.clone(),
                window_id: planned.window.id.clone(),
                atlas,
                data: options.data,
                cursor: options.cursor,
                frame: &mut local,
                theme,
                state,
                meta: &mut meta,
            };
            rows.window(
                planned.window,
                planned.x,
                planned.y,
                planned.width,
                planned.height,
                planned.collapsed,
                planned.content_height,
                planned.body_raw,
            );
        }
        let regions = std::mem::take(&mut local.regions);
        window_regions.push(WindowRegions {
            id: planned.window.id.clone(),
            regions,
        });
        frame.append(local);
    }

    // `hit_test` returns the first matching region. Regions therefore follow
    // topmost-first priority, not paint order. While a modal is visible only
    // the topmost modal is interactive; its backdrop swallows everything else.
    if let Some(modal_id) = &meta.top_modal {
        frame.regions.extend(meta.dropdown_regions.iter().cloned());
        if let Some(entry) = window_regions.iter().find(|entry| &entry.id == modal_id) {
            frame.regions.extend(entry.regions.iter().cloned());
        }
        frame.regions.push(HitRegion {
            rect: root_clip,
            action: OverlayAction::ModalBackdrop,
        });
    } else {
        frame.regions.extend(meta.dropdown_regions.iter().cloned());
        for entry in window_regions.iter().rev() {
            frame.regions.extend(entry.regions.iter().cloned());
        }
    }

    Ok(UiOverlay {
        frame,
        meta,
        screen: screen.id.clone(),
        schema_version: document.version,
    })
}

#[derive(Default)]
struct AnchorCursor {
    top_left: f32,
    top_right: f32,
    bottom_left: f32,
    bottom_right: f32,
}

impl AnchorCursor {
    fn position(
        &mut self,
        anchor: UiAnchor,
        width: f32,
        height: f32,
        window_width: f32,
        window_height: f32,
        offset: [f32; 2],
    ) -> (f32, f32) {
        let (x, y) = match anchor {
            UiAnchor::TopLeft => {
                let y = MARGIN + self.top_left;
                self.top_left += window_height + WINDOW_GAP;
                (MARGIN, y)
            }
            UiAnchor::TopRight => {
                let y = MARGIN + self.top_right;
                self.top_right += window_height + WINDOW_GAP;
                (width - MARGIN - window_width, y)
            }
            UiAnchor::BottomLeft => {
                let y = height - MARGIN - window_height - self.bottom_left;
                self.bottom_left += window_height + WINDOW_GAP;
                (MARGIN, y)
            }
            UiAnchor::BottomRight => {
                let y = height - MARGIN - window_height - self.bottom_right;
                self.bottom_right += window_height + WINDOW_GAP;
                (width - MARGIN - window_width, y)
            }
            UiAnchor::Center => ((width - window_width) * 0.5, (height - window_height) * 0.5),
        };
        (x + offset[0], y + offset[1])
    }
}

fn child_path(path: &str, index: usize) -> String {
    format!("{path}/{index}")
}

fn measure_rows(
    rows: &[UiWidget],
    width: f32,
    atlas: &GlyphAtlas,
    state: &UiInteractionState,
    path: &str,
) -> f32 {
    let mut height = 0.0;
    for (index, row) in rows.iter().enumerate() {
        height += row_height(row, width, atlas, state, &child_path(path, index));
    }
    height
}

fn row_height(
    widget: &UiWidget,
    width: f32,
    atlas: &GlyphAtlas,
    state: &UiInteractionState,
    path: &str,
) -> f32 {
    match widget {
        UiWidget::Label { text, style, .. } => {
            let scale = style_scale(*style);
            let lines = wrap_text(atlas, text, width.max(1.0), scale).len().max(1);
            LABEL_HEIGHT * lines as f32
        }
        UiWidget::Button { .. } => BUTTON_HEIGHT + ROW_GAP,
        UiWidget::List {
            items, max_rows, ..
        } => {
            let rows = items.len().min(max_rows.unwrap_or(MAX_ROWS)).max(1);
            rows as f32 * LABEL_HEIGHT + ROW_GAP
        }
        UiWidget::Checkbox { .. } => BUTTON_HEIGHT + ROW_GAP,
        UiWidget::Slider { .. } => BUTTON_HEIGHT + ROW_GAP,
        UiWidget::TextInput { .. } => BUTTON_HEIGHT + ROW_GAP,
        UiWidget::Dropdown { options, .. } => {
            // closed height; open options are rendered as overlay rows during layout
            let _ = options;
            BUTTON_HEIGHT + ROW_GAP
        }
        UiWidget::Separator => SEPARATOR_HEIGHT,
        UiWidget::Spacer { height } => *height,
        UiWidget::Image { height, .. } => height + ROW_GAP,
        UiWidget::Panel {
            title,
            rows,
            height,
            max_height,
            collapsible,
            ..
        } => {
            if *collapsible && state.is_collapsed(path) {
                return COLLAPSED_PANEL_HEIGHT + ROW_GAP;
            }
            let inner = measure_rows(rows, (width - PADDING * 2.0).max(1.0), atlas, state, path);
            let base = height.unwrap_or(inner + if title.is_some() { 26.0 } else { 0.0 } + PADDING);
            let panel_height = match max_height {
                Some(cap) => base.min(*cap),
                None => base,
            };
            panel_height + ROW_GAP
        }
    }
}

fn style_scale(style: UiStyle) -> f32 {
    match style {
        UiStyle::Title => 0.85,
        _ => 0.6,
    }
}

struct RowLayout<'a> {
    x: f32,
    width: f32,
    width_screen: f32,
    height_screen: f32,
    clip: [f32; 4],
    path: String,
    window_id: String,
    atlas: &'a GlyphAtlas,
    data: &'a UiData,
    cursor: Option<(f32, f32)>,
    frame: &'a mut OverlayFrame,
    theme: UiPalette,
    state: &'a mut UiInteractionState,
    meta: &'a mut BuildMeta,
}

impl RowLayout<'_> {
    #[allow(clippy::too_many_arguments)]
    fn window(
        mut self,
        window: &UiWindow,
        x: f32,
        y: f32,
        width: f32,
        height: f32,
        collapsed: bool,
        content_height: f32,
        body_raw: [f32; 4],
    ) {
        let title = bind(&window.title, self.data);
        push_panel(
            self.frame,
            self.width_screen,
            self.height_screen,
            [x, y, x + width, y + height],
            self.theme.panel,
            self.theme.line,
        );
        draw_text_at(
            self.frame,
            self.atlas,
            &fit_text(self.atlas, &title, self.width, 0.8),
            self.x,
            y + 8.0,
            0.8,
            self.theme.ink,
            self.width_screen,
            self.height_screen,
        );
        push_rect(
            self.frame,
            self.width_screen,
            self.height_screen,
            [
                self.x,
                y + TITLE_HEIGHT - 1.0,
                self.x + self.width,
                y + TITLE_HEIGHT,
            ],
            self.theme.line,
        );
        let root_clip = [0.0, 0.0, self.width_screen, self.height_screen];
        if window.collapsible {
            if let Some(rect) = intersect_rect([x, y, x + width, y + TITLE_HEIGHT], root_clip) {
                self.meta.toggles.push(ToggleHit {
                    window_id: window.id.clone(),
                    key: window.id.clone(),
                    rect,
                });
            }
        }
        if !collapsed {
            if window.scrollable {
                let viewport_top = y + TITLE_HEIGHT + ROW_GAP;
                let viewport_height = (body_raw[3] - viewport_top).max(0.0);
                let max_scroll = (content_height - viewport_height).max(0.0);
                let offset = self.state.scroll_offset(&window.id).clamp(0.0, max_scroll);
                self.state.set_scroll_offset(&window.id, offset);
                if let Some(rect) = intersect_rect(body_raw, root_clip) {
                    let track_top = rect[1].max(viewport_top);
                    let track = [rect[2] - 4.0, track_top, rect[2] - 1.0, rect[3]];
                    self.meta.scroll_areas.push(ScrollHit {
                        window_id: window.id.clone(),
                        key: window.id.clone(),
                        rect,
                        max_scroll,
                        track,
                        content_height,
                        viewport_height,
                    });
                }
            }
            if let Some(rect) = intersect_rect(body_raw, root_clip) {
                let offset = if window.scrollable {
                    self.state.scroll_offset(&window.id)
                } else {
                    0.0
                };
                self.clip = rect;
                let rows_x = self.x;
                let rows_width = self.width;
                let mut cursor_y = y + TITLE_HEIGHT + ROW_GAP - offset;
                for (index, row) in window.rows.iter().enumerate() {
                    cursor_y = self.widget(row, index, cursor_y, rows_x, rows_width, 0);
                }
                if window.scrollable {
                    let viewport_top = y + TITLE_HEIGHT + ROW_GAP;
                    let viewport_height = (body_raw[3] - viewport_top).max(0.0);
                    let max_scroll = (content_height - viewport_height).max(0.0);
                    if max_scroll > 0.0 {
                        let track_top = rect[1].max(viewport_top);
                        let track = [rect[2] - 4.0, track_top, rect[2] - 1.0, rect[3]];
                        if let Some(thumb) =
                            scrollbar_thumb_rect(track, content_height, viewport_height, offset)
                        {
                            push_rect_clipped(
                                self.frame,
                                self.width_screen,
                                self.height_screen,
                                thumb,
                                rect,
                                [
                                    self.theme.accent[0],
                                    self.theme.accent[1],
                                    self.theme.accent[2],
                                    0.45,
                                ],
                            );
                        }
                    }
                }
            }
        }
        // The window background consumes clicks that miss an interactive row.
        // It is pushed after row regions so row actions win in `hit_test`.
        if let Some(rect) = intersect_rect([x, y, x + width, y + height], root_clip) {
            self.frame.regions.push(HitRegion {
                rect,
                action: OverlayAction::UiAction {
                    id: "ui-panel".to_string(),
                    payload: Some(window.id.clone()),
                },
            });
        }
    }

    fn push_region(&mut self, rect: [f32; 4], action: OverlayAction) {
        if let Some(visible) = intersect_rect(rect, self.clip) {
            self.frame.regions.push(HitRegion {
                rect: visible,
                action,
            });
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn widget(
        &mut self,
        widget: &UiWidget,
        index: usize,
        y: f32,
        x: f32,
        width: f32,
        depth: usize,
    ) -> f32 {
        if depth > MAX_DEPTH {
            return y;
        }
        match widget {
            UiWidget::Label {
                text,
                style,
                tooltip,
            } => {
                let text = bind(text, self.data);
                let scale = style_scale(*style);
                let color = style_color(*style, self.theme);
                let mut row_y = y;
                for line in wrap_text(self.atlas, &text, width, scale) {
                    draw_text_at_clipped(
                        self.frame,
                        self.atlas,
                        &fit_text(self.atlas, &line, width, scale),
                        x,
                        row_y,
                        scale,
                        color,
                        self.width_screen,
                        self.height_screen,
                        self.clip,
                    );
                    row_y += LABEL_HEIGHT;
                }
                if let Some(tooltip) = tooltip {
                    self.tooltip(tooltip, [x, y, x + width, row_y]);
                }
                row_y + ROW_GAP
            }
            UiWidget::Button {
                text,
                action,
                tooltip,
            } => {
                let text = bind(text, self.data);
                let rect = [x, y, x + width, y + BUTTON_HEIGHT];
                let visible = intersect_rect(rect, self.clip);
                let hovered = visible.is_some_and(|visible| {
                    self.cursor.is_some_and(|cursor| contains(visible, cursor))
                });
                push_rect_clipped(
                    self.frame,
                    self.width_screen,
                    self.height_screen,
                    rect,
                    self.clip,
                    if hovered {
                        self.theme.accent
                    } else {
                        self.theme.raised
                    },
                );
                draw_text_at_clipped(
                    self.frame,
                    self.atlas,
                    &fit_text(self.atlas, &text, width - 16.0, 0.6),
                    x + 8.0,
                    y + 6.0,
                    0.6,
                    self.theme.ink,
                    self.width_screen,
                    self.height_screen,
                    self.clip,
                );
                self.push_region(
                    rect,
                    OverlayAction::UiAction {
                        id: action.id.clone(),
                        payload: action
                            .payload
                            .as_ref()
                            .map(|payload| bind(payload, self.data)),
                    },
                );
                if let Some(tooltip) = tooltip {
                    self.tooltip(tooltip, rect);
                }
                y + BUTTON_HEIGHT + ROW_GAP
            }
            UiWidget::List {
                items,
                empty,
                max_rows,
                action,
            } => {
                let mut row_y = y;
                let max = max_rows.unwrap_or(MAX_ROWS).min(MAX_ROWS);
                let mut shown = 0usize;
                for (item_index, item) in items.iter().enumerate() {
                    let item = bind(item, self.data);
                    if item.trim().is_empty() {
                        continue;
                    }
                    if shown >= max {
                        break;
                    }
                    let rect = [x, row_y, x + width, row_y + LABEL_HEIGHT];
                    let visible = intersect_rect(rect, self.clip);
                    let hovered =
                        visible.is_some_and(|v| self.cursor.is_some_and(|c| contains(v, c)));
                    if action.is_some() && hovered {
                        push_rect_clipped(
                            self.frame,
                            self.width_screen,
                            self.height_screen,
                            rect,
                            self.clip,
                            self.theme.raised,
                        );
                    }
                    draw_text_at_clipped(
                        self.frame,
                        self.atlas,
                        &fit_text(self.atlas, &format!("• {item}"), width, 0.6),
                        x,
                        row_y,
                        0.6,
                        if action.is_some() && hovered {
                            self.theme.accent
                        } else {
                            self.theme.ink
                        },
                        self.width_screen,
                        self.height_screen,
                        self.clip,
                    );
                    if let Some(action) = action {
                        let payload = action.payload.as_ref().map(|p| {
                            bind(p, self.data)
                                .replace("{index}", &item_index.to_string())
                                .replace("{value}", &item)
                        });
                        let payload = payload.or_else(|| Some(item_index.to_string()));
                        self.push_region(
                            rect,
                            OverlayAction::UiAction {
                                id: action.id.clone(),
                                payload,
                            },
                        );
                    }
                    row_y += LABEL_HEIGHT;
                    shown += 1;
                }
                if shown == 0 {
                    if let Some(empty) = empty {
                        let empty = bind(empty, self.data);
                        draw_text_at_clipped(
                            self.frame,
                            self.atlas,
                            &fit_text(self.atlas, &empty, width, 0.6),
                            x,
                            row_y,
                            0.6,
                            self.theme.muted,
                            self.width_screen,
                            self.height_screen,
                            self.clip,
                        );
                        row_y += LABEL_HEIGHT;
                    }
                } else if shown < items.len() {
                    let more = items.len() - shown;
                    draw_text_at_clipped(
                        self.frame,
                        self.atlas,
                        &format!("+{more} more"),
                        x,
                        row_y,
                        0.55,
                        self.theme.muted,
                        self.width_screen,
                        self.height_screen,
                        self.clip,
                    );
                    row_y += LABEL_HEIGHT;
                    self.frame.truncated = true;
                }
                row_y + ROW_GAP
            }
            UiWidget::Separator => {
                push_rect_clipped(
                    self.frame,
                    self.width_screen,
                    self.height_screen,
                    [x, y + 4.0, x + width, y + 5.0],
                    self.clip,
                    self.theme.line,
                );
                y + SEPARATOR_HEIGHT
            }
            UiWidget::Spacer { height } => y + height,
            UiWidget::Image {
                source,
                caption,
                height,
                action,
                tooltip,
            } => {
                let rect = [x, y, x + width, y + height];
                push_panel_clipped(
                    self.frame,
                    self.width_screen,
                    self.height_screen,
                    rect,
                    self.clip,
                    IMAGE_BG,
                    self.theme.image_line,
                );
                // The 1 px panel border stays visible around the bitmap.
                let source_label = source.as_str();
                let caption = bind(caption, self.data);
                let label = if caption.is_empty() {
                    source_label
                } else {
                    caption.as_str()
                };
                let bitmap = TextQuad {
                    x: x + 1.0,
                    y: y + 1.0,
                    width: (width - 2.0).max(1.0),
                    height: (*height - 2.0).max(1.0),
                    u0: 0.0,
                    v0: 0.0,
                    u1: 1.0,
                    v1: 1.0,
                };
                if let Some(quad) = clip_quad(bitmap, self.clip) {
                    let mut vertices = Vec::with_capacity(6);
                    push_quad(
                        &mut vertices,
                        quad,
                        [1.0, 1.0, 1.0, 1.0],
                        self.width_screen,
                        self.height_screen,
                    );
                    self.frame.images.push(OverlayImageQuad {
                        texture: source.clone(),
                        vertices: vertices
                            .try_into()
                            .expect("push_quad always emits exactly six vertices"),
                    });
                }
                draw_text_at_clipped(
                    self.frame,
                    self.atlas,
                    &fit_text(self.atlas, label, width - 16.0, 0.6),
                    x + 8.0,
                    y + height * 0.5 - 8.0,
                    0.6,
                    self.theme.muted,
                    self.width_screen,
                    self.height_screen,
                    self.clip,
                );
                if let Some(action) = action {
                    self.push_region(
                        rect,
                        OverlayAction::UiAction {
                            id: action.id.clone(),
                            payload: action
                                .payload
                                .as_ref()
                                .map(|payload| bind(payload, self.data)),
                        },
                    );
                }
                if let Some(tooltip) = tooltip {
                    self.tooltip(tooltip, rect);
                }
                y + height + ROW_GAP
            }
            UiWidget::Checkbox {
                label,
                action,
                checked,
                value_key,
                tooltip,
            } => {
                let label = bind(label, self.data);
                let checked = value_key
                    .as_ref()
                    .and_then(|k| self.data.get(k))
                    .map(|v| matches!(v, "true" | "1" | "yes" | "on"))
                    .unwrap_or(*checked);
                let rect = [x, y, x + width, y + BUTTON_HEIGHT];
                let check_box = [x, y + 4.0, x + 18.0, y + 22.0];
                push_rect_clipped(
                    self.frame,
                    self.width_screen,
                    self.height_screen,
                    check_box,
                    self.clip,
                    if checked {
                        self.theme.accent
                    } else {
                        self.theme.raised
                    },
                );
                draw_text_at_clipped(
                    self.frame,
                    self.atlas,
                    if checked { "x" } else { " " },
                    x + 4.0,
                    y + 4.0,
                    0.6,
                    self.theme.ink,
                    self.width_screen,
                    self.height_screen,
                    self.clip,
                );
                draw_text_at_clipped(
                    self.frame,
                    self.atlas,
                    &fit_text(self.atlas, &label, width - 28.0, 0.6),
                    x + 26.0,
                    y + 6.0,
                    0.6,
                    self.theme.ink,
                    self.width_screen,
                    self.height_screen,
                    self.clip,
                );
                let next = if checked { "false" } else { "true" };
                let payload = action
                    .payload
                    .as_ref()
                    .map(|p| {
                        bind(p, self.data)
                            .replace("{value}", next)
                            .replace("{checked}", next)
                    })
                    .or_else(|| Some(next.to_string()));
                self.push_region(
                    rect,
                    OverlayAction::UiAction {
                        id: action.id.clone(),
                        payload,
                    },
                );
                if let Some(tooltip) = tooltip {
                    self.tooltip(tooltip, rect);
                }
                y + BUTTON_HEIGHT + ROW_GAP
            }
            UiWidget::Slider {
                label,
                action,
                min,
                max,
                value,
                step,
                value_key,
                tooltip,
            } => {
                let label = bind(label, self.data);
                let mut v = value_key
                    .as_ref()
                    .and_then(|k| self.data.get(k))
                    .and_then(|s| s.parse::<f32>().ok())
                    .unwrap_or(*value);
                let minv = *min;
                let maxv = (*max).max(minv + f32::EPSILON);
                v = v.clamp(minv, maxv);
                if *step > 0.0 {
                    v = (((v - minv) / *step).round() * *step + minv).clamp(minv, maxv);
                }
                let rect = [x, y, x + width, y + BUTTON_HEIGHT];
                let label_w = (width * 0.45).min(180.0);
                draw_text_at_clipped(
                    self.frame,
                    self.atlas,
                    &fit_text(self.atlas, &label, label_w - 8.0, 0.6),
                    x,
                    y + 6.0,
                    0.6,
                    self.theme.ink,
                    self.width_screen,
                    self.height_screen,
                    self.clip,
                );
                let track = [x + label_w, y + 12.0, x + width - 44.0, y + 18.0];
                push_rect_clipped(
                    self.frame,
                    self.width_screen,
                    self.height_screen,
                    track,
                    self.clip,
                    self.theme.raised,
                );
                let t = ((v - minv) / (maxv - minv)).clamp(0.0, 1.0);
                let thumb_x = track[0] + t * (track[2] - track[0] - 8.0).max(0.0);
                let thumb = [thumb_x, y + 8.0, thumb_x + 8.0, y + 22.0];
                push_rect_clipped(
                    self.frame,
                    self.width_screen,
                    self.height_screen,
                    thumb,
                    self.clip,
                    self.theme.accent,
                );
                let value_text = format!("{:.2}", v)
                    .trim_end_matches('0')
                    .trim_end_matches('.')
                    .to_string();
                draw_text_at_clipped(
                    self.frame,
                    self.atlas,
                    &fit_text(self.atlas, &value_text, 40.0, 0.55),
                    x + width - 40.0,
                    y + 6.0,
                    0.55,
                    self.theme.muted,
                    self.width_screen,
                    self.height_screen,
                    self.clip,
                );
                // Payload carries track metadata so the window can support drag.
                let clicked_v = self
                    .cursor
                    .and_then(|(cx, cy)| {
                        let visible = intersect_rect(rect, self.clip)?;
                        if !contains(visible, (cx, cy)) {
                            return None;
                        }
                        let ratio =
                            ((cx - track[0]) / (track[2] - track[0]).max(1.0)).clamp(0.0, 1.0);
                        let mut nv = minv + ratio * (maxv - minv);
                        if *step > 0.0 {
                            nv = (((nv - minv) / *step).round() * *step + minv).clamp(minv, maxv);
                        }
                        Some(nv)
                    })
                    .unwrap_or(v);
                let value_str = format!("{}", clicked_v);
                let template = action
                    .payload
                    .as_ref()
                    .map(|p| bind(p, self.data))
                    .unwrap_or_default();
                let payload = format!(
                    "__slider__|{}|{}|{}|{}|{}|{}|{}",
                    minv, maxv, *step, track[0], track[2], value_str, template
                );
                self.push_region(
                    rect,
                    OverlayAction::UiAction {
                        id: action.id.clone(),
                        payload: Some(payload),
                    },
                );
                if let Some(tooltip) = tooltip {
                    self.tooltip(tooltip, rect);
                }
                y + BUTTON_HEIGHT + ROW_GAP
            }
            UiWidget::TextInput {
                label,
                action,
                value,
                placeholder,
                value_key,
                tooltip,
            } => {
                let label = bind(label, self.data);
                let key = child_path(&self.path, index);
                let value = self
                    .state
                    .text_input(&key)
                    .map(str::to_owned)
                    .or_else(|| {
                        value_key
                            .as_ref()
                            .and_then(|k| self.data.get(k))
                            .map(str::to_owned)
                    })
                    .unwrap_or_else(|| bind(value, self.data));
                let rect = [x, y, x + width, y + BUTTON_HEIGHT];
                let label_w = (width * 0.35).min(140.0);
                draw_text_at_clipped(
                    self.frame,
                    self.atlas,
                    &fit_text(self.atlas, &label, label_w - 8.0, 0.6),
                    x,
                    y + 6.0,
                    0.6,
                    self.theme.ink,
                    self.width_screen,
                    self.height_screen,
                    self.clip,
                );
                let box_rect = [x + label_w, y + 2.0, x + width, y + BUTTON_HEIGHT - 2.0];
                let focused = self.state.focused_input() == Some(key.as_str());
                push_rect_clipped(
                    self.frame,
                    self.width_screen,
                    self.height_screen,
                    box_rect,
                    self.clip,
                    self.theme.raised,
                );
                let max_text_w = (box_rect[2] - box_rect[0] - 12.0).max(1.0);
                let text_x0 = box_rect[0] + 6.0;
                let text_y = y + 6.0;
                let text_scale = 0.55;
                if focused {
                    let caret = self.state.text_input_caret(&key);
                    let preedit = self.state.text_input_preedit(&key).map(str::to_owned);
                    if let Some(preedit) = preedit {
                        // IME composition: render a display-only string (value + preedit at caret).
                        // Stored value is not mutated; selection background is skipped while composing.
                        let (display, display_cursor) =
                            text_input_display_with_preedit(&value, caret.cursor, &preedit);
                        let (start, end) = text_input_visible_window(
                            self.atlas,
                            &display,
                            display_cursor,
                            max_text_w,
                            text_scale,
                        );
                        let preedit_start = caret.cursor.min(char_count(&value));
                        let preedit_end = preedit_start + char_count(&preedit);
                        let visible_start_x = text_x0;
                        // Draw value-before segment.
                        let before_a = start.max(0).min(preedit_start);
                        let before_b = end.min(preedit_start);
                        if before_b > before_a {
                            let x0 = visible_start_x
                                + self.atlas.measure(&slice_chars(&display, start, before_a))
                                    * text_scale;
                            let seg = slice_chars(&display, before_a, before_b);
                            draw_text_at_clipped(
                                self.frame,
                                self.atlas,
                                &seg,
                                x0,
                                text_y,
                                text_scale,
                                self.theme.ink,
                                self.width_screen,
                                self.height_screen,
                                self.clip,
                            );
                        }
                        // Draw preedit segment (accent).
                        let pre_a = start.max(preedit_start);
                        let pre_b = end.min(preedit_end);
                        if pre_b > pre_a {
                            let x0 = visible_start_x
                                + self.atlas.measure(&slice_chars(&display, start, pre_a))
                                    * text_scale;
                            let seg = slice_chars(&display, pre_a, pre_b);
                            draw_text_at_clipped(
                                self.frame,
                                self.atlas,
                                &seg,
                                x0,
                                text_y,
                                text_scale,
                                self.theme.accent,
                                self.width_screen,
                                self.height_screen,
                                self.clip,
                            );
                            // Thin underline under visible preedit span.
                            let x1 = visible_start_x
                                + self.atlas.measure(&slice_chars(&display, start, pre_b))
                                    * text_scale;
                            let underline = [
                                x0.max(box_rect[0] + 2.0),
                                (y + BUTTON_HEIGHT - 5.0).max(y + 4.0),
                                x1.min(box_rect[2] - 2.0),
                                (y + BUTTON_HEIGHT - 4.0).max(y + 5.0),
                            ];
                            if underline[2] > underline[0] {
                                push_rect_clipped(
                                    self.frame,
                                    self.width_screen,
                                    self.height_screen,
                                    underline,
                                    box_rect,
                                    self.theme.accent,
                                );
                            }
                        }
                        // Draw value-after segment.
                        let after_a = start.max(preedit_end);
                        let after_b = end.max(after_a);
                        if after_b > after_a {
                            let x0 = visible_start_x
                                + self.atlas.measure(&slice_chars(&display, start, after_a))
                                    * text_scale;
                            let seg = slice_chars(&display, after_a, after_b);
                            draw_text_at_clipped(
                                self.frame,
                                self.atlas,
                                &seg,
                                x0,
                                text_y,
                                text_scale,
                                self.theme.ink,
                                self.width_screen,
                                self.height_screen,
                                self.clip,
                            );
                        }
                        let caret_x = text_x0
                            + self.atlas.measure(&slice_chars(
                                &display,
                                start,
                                display_cursor.min(end).max(start),
                            )) * text_scale;
                        let caret_x = caret_x.clamp(box_rect[0] + 2.0, box_rect[2] - 3.0);
                        let caret_rect = [caret_x, y + 4.0, caret_x + 1.5, y + BUTTON_HEIGHT - 4.0];
                        push_rect_clipped(
                            self.frame,
                            self.width_screen,
                            self.height_screen,
                            caret_rect,
                            box_rect,
                            self.theme.ink,
                        );
                    } else {
                        let (start, end) = text_input_visible_window(
                            self.atlas,
                            &value,
                            caret.cursor,
                            max_text_w,
                            text_scale,
                        );
                        if value.is_empty() {
                            let placeholder = placeholder
                                .as_ref()
                                .map(|p| bind(p, self.data))
                                .unwrap_or_default();
                            if !placeholder.is_empty() {
                                draw_text_at_clipped(
                                    self.frame,
                                    self.atlas,
                                    &fit_text(self.atlas, &placeholder, max_text_w, text_scale),
                                    text_x0,
                                    text_y,
                                    text_scale,
                                    self.theme.muted,
                                    self.width_screen,
                                    self.height_screen,
                                    self.clip,
                                );
                            }
                        } else {
                            let visible = slice_chars(&value, start, end);
                            let selection = normalized_selection(caret);
                            if let Some((sel_start, sel_end)) = selection {
                                let sel_start = sel_start.clamp(start, end);
                                let sel_end = sel_end.clamp(start, end);
                                if sel_start < sel_end {
                                    let left = text_x0
                                        + self
                                            .atlas
                                            .measure(&slice_chars(&value, start, sel_start))
                                            * text_scale;
                                    let right = text_x0
                                        + self.atlas.measure(&slice_chars(&value, start, sel_end))
                                            * text_scale;
                                    let mut sel_color = self.theme.accent;
                                    sel_color[3] = (sel_color[3] * 0.35).clamp(0.15, 0.45);
                                    let sel_rect = [
                                        left.max(box_rect[0] + 2.0),
                                        y + 4.0,
                                        right.min(box_rect[2] - 2.0),
                                        y + BUTTON_HEIGHT - 4.0,
                                    ];
                                    if sel_rect[2] > sel_rect[0] {
                                        push_rect_clipped(
                                            self.frame,
                                            self.width_screen,
                                            self.height_screen,
                                            sel_rect,
                                            box_rect,
                                            sel_color,
                                        );
                                    }
                                }
                            }
                            draw_text_at_clipped(
                                self.frame,
                                self.atlas,
                                &visible,
                                text_x0,
                                text_y,
                                text_scale,
                                self.theme.ink,
                                self.width_screen,
                                self.height_screen,
                                self.clip,
                            );
                        }
                        let caret_x = text_x0
                            + self.atlas.measure(&slice_chars(
                                &value,
                                start,
                                caret.cursor.min(end).max(start),
                            )) * text_scale;
                        let caret_x = caret_x.clamp(box_rect[0] + 2.0, box_rect[2] - 3.0);
                        let caret_rect = [caret_x, y + 4.0, caret_x + 1.5, y + BUTTON_HEIGHT - 4.0];
                        push_rect_clipped(
                            self.frame,
                            self.width_screen,
                            self.height_screen,
                            caret_rect,
                            box_rect,
                            self.theme.ink,
                        );
                    }
                } else {
                    let shown = if value.is_empty() {
                        placeholder
                            .as_ref()
                            .map(|p| bind(p, self.data))
                            .unwrap_or_default()
                    } else {
                        value.clone()
                    };
                    let color = if value.is_empty() {
                        self.theme.muted
                    } else {
                        self.theme.ink
                    };
                    draw_text_at_clipped(
                        self.frame,
                        self.atlas,
                        &fit_text(self.atlas, &shown, max_text_w, text_scale),
                        text_x0,
                        text_y,
                        text_scale,
                        color,
                        self.width_screen,
                        self.height_screen,
                        self.clip,
                    );
                }
                // Click focuses input; actual text is owned by UiInteractionState and edited by window.
                // Payload carries text geometry so window can place caret at click position.
                self.push_region(
                    rect,
                    OverlayAction::UiAction {
                        id: action.id.clone(),
                        payload: Some(format!("focus:{key}|{text_x0}|{max_text_w}")),
                    },
                );
                if let Some(tooltip) = tooltip {
                    self.tooltip(tooltip, rect);
                }
                y + BUTTON_HEIGHT + ROW_GAP
            }
            UiWidget::Dropdown {
                label,
                action,
                options,
                selected,
                value_key,
                tooltip,
            } => {
                let label = bind(label, self.data);
                let key = child_path(&self.path, index);
                let selected = value_key
                    .as_ref()
                    .and_then(|k| self.data.get(k))
                    .map(str::to_owned)
                    .unwrap_or_else(|| bind(selected, self.data));
                let rect = [x, y, x + width, y + BUTTON_HEIGHT];
                let label_w = (width * 0.35).min(140.0);
                draw_text_at_clipped(
                    self.frame,
                    self.atlas,
                    &fit_text(self.atlas, &label, label_w - 8.0, 0.6),
                    x,
                    y + 6.0,
                    0.6,
                    self.theme.ink,
                    self.width_screen,
                    self.height_screen,
                    self.clip,
                );
                let box_rect = [x + label_w, y + 2.0, x + width, y + BUTTON_HEIGHT - 2.0];
                push_rect_clipped(
                    self.frame,
                    self.width_screen,
                    self.height_screen,
                    box_rect,
                    self.clip,
                    self.theme.raised,
                );
                draw_text_at_clipped(
                    self.frame,
                    self.atlas,
                    &fit_text(
                        self.atlas,
                        &format!("{selected} ▾"),
                        (box_rect[2] - box_rect[0] - 12.0).max(1.0),
                        0.55,
                    ),
                    box_rect[0] + 6.0,
                    y + 6.0,
                    0.55,
                    self.theme.ink,
                    self.width_screen,
                    self.height_screen,
                    self.clip,
                );
                // Click toggles dropdown.
                self.push_region(
                    rect,
                    OverlayAction::UiAction {
                        id: action.id.clone(),
                        payload: Some(format!("toggle:{key}")),
                    },
                );
                let mut end_y = y + BUTTON_HEIGHT + ROW_GAP;
                if self.state.is_dropdown_open(&key) {
                    let root = [0.0, 0.0, self.width_screen, self.height_screen];
                    for (oi, opt) in options.iter().enumerate() {
                        let opt = bind(opt, self.data);
                        let orect = [
                            x + label_w,
                            end_y - ROW_GAP,
                            x + width,
                            end_y - ROW_GAP + LABEL_HEIGHT,
                        ];
                        let visible = intersect_rect(orect, root);
                        let hovered =
                            visible.is_some_and(|v| self.cursor.is_some_and(|c| contains(v, c)));
                        push_rect_clipped(
                            self.frame,
                            self.width_screen,
                            self.height_screen,
                            orect,
                            root,
                            if hovered {
                                self.theme.accent
                            } else {
                                self.theme.panel
                            },
                        );
                        draw_text_at_clipped(
                            self.frame,
                            self.atlas,
                            &fit_text(
                                self.atlas,
                                &opt,
                                (orect[2] - orect[0] - 12.0).max(1.0),
                                0.55,
                            ),
                            orect[0] + 6.0,
                            orect[1] + 2.0,
                            0.55,
                            self.theme.ink,
                            self.width_screen,
                            self.height_screen,
                            root,
                        );
                        let payload = action
                            .payload
                            .as_ref()
                            .map(|p| {
                                bind(p, self.data)
                                    .replace("{index}", &oi.to_string())
                                    .replace("{value}", &opt)
                            })
                            .or_else(|| Some(opt.clone()));
                        if let Some(vis) = visible {
                            let region = HitRegion {
                                rect: vis,
                                action: OverlayAction::UiAction {
                                    id: action.id.clone(),
                                    payload: Some(format!(
                                        "select:{key}:{oi}:{}",
                                        payload.unwrap_or_default()
                                    )),
                                },
                            };
                            self.frame.regions.push(region.clone());
                            self.meta.dropdown_regions.push(region);
                        }
                        end_y += LABEL_HEIGHT;
                    }
                    end_y += ROW_GAP;
                }
                if let Some(tooltip) = tooltip {
                    self.tooltip(tooltip, rect);
                }
                end_y
            }
            UiWidget::Panel {
                title,
                rows,
                height,
                max_height,
                scrollable,
                collapsible,
            } => {
                let path = child_path(&self.path, index);
                let collapsed = *collapsible && self.state.is_collapsed(&path);
                let title_height = if title.is_some() { 20.0 } else { 0.0 };
                let inner = if collapsed {
                    0.0
                } else {
                    measure_rows(
                        rows,
                        (width - PADDING * 2.0).max(1.0),
                        self.atlas,
                        self.state,
                        &path,
                    )
                };
                let base =
                    height.unwrap_or(inner + if title.is_some() { 26.0 } else { 0.0 } + PADDING);
                let panel_height = if collapsed {
                    COLLAPSED_PANEL_HEIGHT
                } else {
                    max_height.map_or(base, |cap| base.min(cap))
                };
                let rect = [x, y, x + width, y + panel_height];
                let visible_panel = intersect_rect(rect, self.clip);
                push_panel_clipped(
                    self.frame,
                    self.width_screen,
                    self.height_screen,
                    rect,
                    self.clip,
                    self.theme.raised,
                    self.theme.line,
                );
                if *collapsible {
                    let toggle_bottom = (y + 28.0).min(rect[3]);
                    if let Some(visible) =
                        intersect_rect([x, y, x + width, toggle_bottom], self.clip)
                    {
                        self.meta.toggles.push(ToggleHit {
                            window_id: self.window_id.clone(),
                            key: path.clone(),
                            rect: visible,
                        });
                    }
                }
                let mut inner_y = y + 8.0;
                if let Some(title) = title {
                    let title = bind(title, self.data);
                    draw_text_at_clipped(
                        self.frame,
                        self.atlas,
                        &fit_text(self.atlas, &title, width - PADDING * 2.0, 0.6),
                        x + PADDING,
                        inner_y,
                        0.6,
                        self.theme.ink,
                        self.width_screen,
                        self.height_screen,
                        self.clip,
                    );
                    inner_y += title_height;
                }
                if !collapsed {
                    if let Some(visible_panel) = visible_panel {
                        let viewport = intersect_rect(
                            [
                                visible_panel[0],
                                inner_y.max(visible_panel[1]),
                                visible_panel[2],
                                visible_panel[3],
                            ],
                            self.clip,
                        );
                        let viewport_height = (rect[3] - 1.0 - inner_y).max(0.0);
                        let max_scroll = if *scrollable {
                            (inner - viewport_height).max(0.0)
                        } else {
                            0.0
                        };
                        let offset = if *scrollable {
                            let offset = self.state.scroll_offset(&path).clamp(0.0, max_scroll);
                            self.state.set_scroll_offset(&path, offset);
                            if let Some(viewport) = viewport {
                                let track = [
                                    viewport[2] - 4.0,
                                    viewport[1],
                                    viewport[2] - 1.0,
                                    viewport[3],
                                ];
                                self.meta.scroll_areas.push(ScrollHit {
                                    window_id: self.window_id.clone(),
                                    key: path.clone(),
                                    rect: viewport,
                                    max_scroll,
                                    track,
                                    content_height: inner,
                                    viewport_height,
                                });
                            }
                            offset
                        } else {
                            0.0
                        };
                        let child_clip = viewport.unwrap_or([0.0; 4]);
                        let mut nested = RowLayout {
                            x: x + PADDING,
                            width: (width - PADDING * 2.0).max(1.0),
                            width_screen: self.width_screen,
                            height_screen: self.height_screen,
                            clip: child_clip,
                            path: path.clone(),
                            window_id: self.window_id.clone(),
                            atlas: self.atlas,
                            data: self.data,
                            cursor: self.cursor,
                            frame: &mut *self.frame,
                            theme: self.theme,
                            state: &mut *self.state,
                            meta: &mut *self.meta,
                        };
                        let mut row_y = inner_y - offset;
                        for (row_index, row) in rows.iter().enumerate() {
                            row_y = nested.widget(
                                row,
                                row_index,
                                row_y,
                                nested.x,
                                nested.width,
                                depth + 1,
                            );
                        }
                        if *scrollable && max_scroll > 0.0 {
                            if let Some(viewport) = viewport {
                                let viewport_height = (rect[3] - 1.0 - inner_y).max(0.0);
                                let track = [
                                    viewport[2] - 4.0,
                                    viewport[1],
                                    viewport[2] - 1.0,
                                    viewport[3],
                                ];
                                if let Some(thumb) =
                                    scrollbar_thumb_rect(track, inner, viewport_height, offset)
                                {
                                    push_rect_clipped(
                                        self.frame,
                                        self.width_screen,
                                        self.height_screen,
                                        thumb,
                                        viewport,
                                        [
                                            self.theme.accent[0],
                                            self.theme.accent[1],
                                            self.theme.accent[2],
                                            0.45,
                                        ],
                                    );
                                }
                            }
                        }
                    }
                }
                y + panel_height + ROW_GAP
            }
        }
    }

    fn tooltip(&mut self, tooltip: &str, anchor: [f32; 4]) {
        let Some(cursor) = self.cursor else {
            return;
        };
        let Some(visible_anchor) = intersect_rect(anchor, self.clip) else {
            return;
        };
        if !contains(visible_anchor, cursor) {
            return;
        }
        let text = bind(tooltip, self.data);
        let width = (self.atlas.measure(&text) * 0.55 + 16.0).min(320.0);
        let x = (cursor.0 + 12.0).min(self.width_screen - width - 8.0);
        let y = (cursor.1 + 14.0).min(self.height_screen - 32.0);
        push_panel(
            self.frame,
            self.width_screen,
            self.height_screen,
            [x, y, x + width, y + 24.0],
            self.theme.tooltip_bg,
            self.theme.line,
        );
        draw_text_at(
            self.frame,
            self.atlas,
            &fit_text(self.atlas, &text, width - 12.0, 0.55),
            x + 6.0,
            y + 4.0,
            0.55,
            self.theme.ink,
            self.width_screen,
            self.height_screen,
        );
    }
}

fn push_marker(frame: &mut OverlayFrame, width: f32, height: f32, marker: [f32; 4]) {
    let [x0, y0, x1, y1] = marker;
    let length = 14.0f32
        .min((x1 - x0).abs() * 0.45)
        .min((y1 - y0).abs() * 0.45);
    if length <= 0.0 || !marker.iter().all(|value| value.is_finite()) {
        return;
    }
    let thickness = 2.0;
    for rect in [
        [x0, y0, x0 + length, y0 + thickness],
        [x0, y0, x0 + thickness, y0 + length],
        [x1 - length, y0, x1, y0 + thickness],
        [x1 - thickness, y0, x1, y0 + length],
        [x0, y1 - thickness, x0 + length, y1],
        [x0, y1 - length, x0 + thickness, y1],
        [x1 - length, y1 - thickness, x1, y1],
        [x1 - thickness, y1 - length, x1, y1],
    ] {
        push_rect(frame, width, height, rect, ACCENT);
    }
}

fn contains(rect: [f32; 4], point: (f32, f32)) -> bool {
    point.0 >= rect[0] && point.0 <= rect[2] && point.1 >= rect[1] && point.1 <= rect[3]
}

fn style_color(style: UiStyle, theme: UiPalette) -> [f32; 4] {
    match style {
        UiStyle::Title | UiStyle::Normal => theme.ink,
        UiStyle::Muted => theme.muted,
        UiStyle::Accent => theme.accent,
        UiStyle::Warning => theme.warning,
    }
}

fn bind(text: &str, data: &UiData) -> String {
    let mut output = String::with_capacity(text.len());
    let mut rest = text;
    while let Some(start) = rest.find("{{") {
        output.push_str(&rest[..start]);
        let Some(end) = rest[start + 2..].find("}}") else {
            output.push_str(&rest[start..]);
            return output;
        };
        let key = &rest[start + 2..start + 2 + end];
        output.push_str(data.get(key.trim()).unwrap_or(""));
        rest = &rest[start + 2 + end + 2..];
    }
    output.push_str(rest);
    output
}

/// Compose display text for a focused input with an IME preedit.
///
/// Inserts `preedit` at `cursor` (char index, clamped to `value`) without
/// mutating the stored value. Returns the display string and the display caret
/// cursor (char index) placed after the preedit. Char-safe (Unicode scalars).
pub fn text_input_display_with_preedit(
    value: &str,
    cursor: usize,
    preedit: &str,
) -> (String, usize) {
    let total = char_count(value);
    let cursor = cursor.min(total);
    let insert_at = byte_index_for_char(value, cursor);
    let mut display = String::with_capacity(value.len() + preedit.len());
    display.push_str(&value[..insert_at]);
    display.push_str(preedit);
    display.push_str(&value[insert_at..]);
    let display_cursor = cursor + char_count(preedit);
    (display, display_cursor)
}

/// Computes the thumb rectangle for a vertical scrollbar track.
///
/// Returns `None` when the content fits the viewport, the track is invalid/too
/// small, or any input is non-finite. The thumb stays inside `track`, has a
/// minimum height of 16 px (clamped to the track), and its vertical position is
/// proportional to `offset / (content_height - viewport_height)` clamped to
/// `0..=1`.
pub fn scrollbar_thumb_rect(
    track: [f32; 4],
    content_height: f32,
    viewport_height: f32,
    offset: f32,
) -> Option<[f32; 4]> {
    if !content_height.is_finite() || !viewport_height.is_finite() || !offset.is_finite() {
        return None;
    }
    if content_height <= viewport_height + 0.5 || viewport_height <= 0.0 {
        return None;
    }
    let [x0, y0, x1, y1] = track;
    if !x0.is_finite() || !y0.is_finite() || !x1.is_finite() || !y1.is_finite() {
        return None;
    }
    let track_w = (x1 - x0).max(0.0);
    let track_h = (y1 - y0).max(0.0);
    if track_w < 1.0 || track_h < 1.0 {
        return None;
    }
    let max_scroll = (content_height - viewport_height).max(0.0);
    if max_scroll <= 0.0 {
        return None;
    }
    let thumb_h = ((viewport_height / content_height) * track_h)
        .clamp(16.0, track_h)
        .min(track_h);
    let travel = (track_h - thumb_h).max(0.0);
    let t = (offset / max_scroll).clamp(0.0, 1.0);
    let thumb_y0 = y0 + travel * t;
    let thumb_y1 = thumb_y0 + thumb_h;
    let thumb_w = track_w.min(3.0);
    let thumb_x1 = x1;
    let thumb_x0 = thumb_x1 - thumb_w;
    Some([thumb_x0, thumb_y0, thumb_x1, thumb_y1])
}

/// Maps a vertical drag cursor position to a scroll offset for a scrollbar track.
///
/// `grab_dy` is the cursor-to-thumb-top offset captured at press time. The
/// result is clamped to `[0, content_height - viewport_height]`. Non-finite or
/// degenerate inputs return `0.0`.
pub fn scroll_offset_for_drag(
    track: [f32; 4],
    content_height: f32,
    viewport_height: f32,
    thumb_height: f32,
    grab_dy: f32,
    cursor_y: f32,
) -> f32 {
    if !track[0].is_finite()
        || !track[1].is_finite()
        || !track[2].is_finite()
        || !track[3].is_finite()
        || !content_height.is_finite()
        || !viewport_height.is_finite()
        || !thumb_height.is_finite()
        || !grab_dy.is_finite()
        || !cursor_y.is_finite()
    {
        return 0.0;
    }
    let max_scroll = (content_height - viewport_height).max(0.0);
    if max_scroll <= 0.0 {
        return 0.0;
    }
    let track_height = (track[3] - track[1]).max(0.0);
    let denom = (track_height - thumb_height).max(0.0);
    if denom <= 1e-6 {
        return 0.0;
    }
    let top_in_track = (cursor_y - grab_dy - track[1]).clamp(0.0, denom);
    let ratio = top_in_track / denom;
    (ratio * max_scroll).clamp(0.0, max_scroll)
}

/// Visible char window for a focused text input: keeps `cursor` inside
/// `max_width` pixels (at `scale`) and fills remaining space to the right.
/// Returns `(start, end)` char indices, char-safe.
fn text_input_visible_window(
    atlas: &GlyphAtlas,
    text: &str,
    cursor: usize,
    max_width: f32,
    scale: f32,
) -> (usize, usize) {
    let total = char_count(text);
    let cursor = cursor.min(total);
    let max_width = max_width.max(0.0);
    let mut start = cursor;
    while start > 0 {
        let candidate = start - 1;
        if atlas.measure(&slice_chars(text, candidate, cursor)) * scale <= max_width {
            start = candidate;
        } else {
            break;
        }
    }
    let mut end = cursor;
    while end < total {
        let candidate = end + 1;
        if atlas.measure(&slice_chars(text, start, candidate)) * scale <= max_width {
            end = candidate;
        } else {
            break;
        }
    }
    (start, end)
}

/// Map a click position inside a focused text input to the nearest char boundary.
///
/// Uses the same visible window as rendering (`text_input_visible_window`) and
/// returns a char index within `[start, end]`. `relative_x` is in logical pixels
/// from the text start (`text_x0`) and is clamped to the visible text width.
/// Ties (exact midpoint) round to the later boundary for deterministic behavior.
pub fn text_input_click_index(
    atlas: &GlyphAtlas,
    text: &str,
    current_cursor: usize,
    max_width: f32,
    scale: f32,
    relative_x: f32,
) -> usize {
    let total = char_count(text);
    if total == 0 {
        return 0;
    }
    let (start, end) = text_input_visible_window(atlas, text, current_cursor, max_width, scale);
    if start >= end {
        return start.min(total);
    }
    let visible_width = atlas.measure(&slice_chars(text, start, end)) * scale;
    let target = if relative_x.is_finite() {
        relative_x.clamp(0.0, visible_width.max(0.0))
    } else {
        0.0
    };

    let mut best_index = start;
    let mut best_dist = (target - 0.0).abs();
    for index in (start + 1)..=end {
        let x = atlas.measure(&slice_chars(text, start, index)) * scale;
        let dist = (target - x).abs();
        // Prefer later boundary on exact tie for deterministic midpoint rounding.
        if dist < best_dist || (dist == best_dist && index > best_index) {
            best_dist = dist;
            best_index = index;
        }
    }
    best_index
}

fn fit_text(atlas: &GlyphAtlas, text: &str, max_width: f32, scale: f32) -> String {
    if atlas.measure(text) * scale <= max_width {
        return text.to_string();
    }
    let mut fitted = String::new();
    for character in text.chars() {
        let mut candidate = fitted.clone();
        candidate.push(character);
        candidate.push_str("..");
        if atlas.measure(&candidate) * scale > max_width {
            break;
        }
        fitted.push(character);
    }
    fitted.push_str("..");
    fitted
}

fn wrap_text(atlas: &GlyphAtlas, text: &str, width: f32, scale: f32) -> Vec<String> {
    if text.is_empty() {
        return vec![String::new()];
    }
    let mut lines = Vec::new();
    let mut current = String::new();
    for word in text.split_whitespace() {
        let candidate = if current.is_empty() {
            word.to_string()
        } else {
            format!("{current} {word}")
        };
        if atlas.measure(&candidate) * scale <= width || current.is_empty() {
            current = candidate;
        } else {
            lines.push(current);
            current = word.to_string();
        }
    }
    if !current.is_empty() {
        lines.push(current);
    }
    if lines.is_empty() {
        lines.push(String::new());
    }
    lines
}

const SELECTION_JSON: &str = r#"{
  "format": "oncraft.ui-document",
  "version": 1,
  "screens": [
    {
      "id": "selection",
      "windows": [
        {
          "id": "selection",
          "title": "{{title}}",
          "anchor": "top-right",
          "width": 360,
          "rows": [
            {"type": "label", "text": "{{kind}}", "style": "muted"},
            {"type": "separator"},
            {
              "type": "list",
              "items": ["{{line0}}", "{{line1}}", "{{line2}}", "{{line3}}"],
              "empty": "No selection"
            },
            {"type": "button", "text": "Close", "action": {"id": "close-selection"}}
          ]
        }
      ]
    },
    {
      "id": "selection-edit",
      "windows": [
        {
          "id": "selection-edit",
          "title": "{{title}}",
          "anchor": "top-right",
          "width": 360,
          "rows": [
            {"type": "label", "text": "{{kind}}", "style": "muted"},
            {
              "type": "label",
              "text": "{{mode}} · {{position}}",
              "style": "muted"
            },
            {"type": "label", "text": "{{status}}", "style": "muted"},
            {"type": "separator"},
            {
              "type": "list",
              "items": ["{{line0}}", "{{line1}}", "{{line2}}", "{{line3}}"],
              "empty": "No selection"
            },
            {"type": "separator"},
            {
              "type": "button",
              "text": "Gizmo: {{mode}} (1/2/3)",
              "action": {"id": "gizmo-mode", "payload": "cycle"}
            },
            {
              "type": "label",
              "text": "Nudge {{step}} · Shift ×10 · Alt ×0.1",
              "style": "muted"
            },
            {"type": "button", "text": "X −", "action": {"id": "nudge", "payload": "x-"}},
            {"type": "button", "text": "X +", "action": {"id": "nudge", "payload": "x+"}},
            {"type": "button", "text": "Y −", "action": {"id": "nudge", "payload": "y-"}},
            {"type": "button", "text": "Y +", "action": {"id": "nudge", "payload": "y+"}},
            {"type": "button", "text": "Z −", "action": {"id": "nudge", "payload": "z-"}},
            {"type": "button", "text": "Z +", "action": {"id": "nudge", "payload": "z+"}},
            {"type": "button", "text": "Reset draw", "action": {"id": "reset-draw"}},
            {
              "type": "button",
              "text": "Save scene (Ctrl+S)",
              "action": {"id": "save-scene"},
              "tooltip": "Write {{export}}"
            },
            {"type": "button", "text": "Focus (F)", "action": {"id": "focus-selection"}},
            {"type": "button", "text": "Close", "action": {"id": "close-selection"}}
          ]
        }
      ]
    }
  ]
}"#;

#[cfg(test)]
mod tests {
    use super::*;

    fn atlas() -> GlyphAtlas {
        GlyphAtlas::embedded(oncraft_wgpu_renderer::text::DEFAULT_FONT_PX).expect("atlas")
    }

    #[test]
    fn selection_document_is_valid_and_binds_data() {
        let document = UiDocument::selection();
        document.validate().expect("valid");
        let data = UiData::new()
            .with("title", "hero")
            .with("kind", "scene draw")
            .with("line0", "mesh 0 · 12 tris")
            .with("line1", "material 1 · Hull · alpha opaque");
        let frame = build_overlay(
            &document,
            &UiFrameOptions {
                screen: SELECTION_SCREEN,
                data: &data,
                cursor: None,
                marker: None,
            },
            [1280, 720],
            &atlas(),
        )
        .expect("frame");
        assert!(frame.lines.iter().any(|line| line == "hero"));
        assert!(frame
            .lines
            .iter()
            .any(|line| line.contains("mesh 0 · 12 tris")));
        assert!(frame
            .regions
            .iter()
            .any(|region| matches!(&region.action, OverlayAction::UiAction { id, .. } if id == "close-selection")));
    }

    #[test]
    fn document_geometry_and_hit_testing_use_logical_hud_pixels() {
        let document: UiDocument = serde_json::from_str(
            r#"{
              "format":"oncraft.ui-document","version":1,
              "screens":[{"id":"demo","windows":[{
                "id":"panel","title":"Demo","anchor":"top-right","width":300,
                "rows":[{"type":"button","text":"Go","action":{"id":"go"}}]
              }]}]
            }"#,
        )
        .expect("document");
        document.validate().expect("valid");
        let scale = 1.25_f32;
        let size = oncraft_wgpu_renderer::b8::layout_size([1600, 900], scale);
        assert_eq!([1280, 720], size);
        let frame = build_overlay(
            &document,
            &UiFrameOptions {
                screen: "demo",
                data: &UiData::new(),
                cursor: None,
                marker: Some([10.0, 10.0, 60.0, 40.0]),
            },
            size,
            &atlas(),
        )
        .expect("frame");
        let region = frame
            .regions
            .iter()
            .find(
                |region| matches!(&region.action, OverlayAction::UiAction { id, .. } if id == "go"),
            )
            .expect("button region");
        assert!(
            region.rect[2] <= 1280.0 - 23.0,
            "right edge must be laid out in logical pixels: {:?}",
            region.rect
        );
        let center = (
            (region.rect[0] + region.rect[2]) * 0.5,
            (region.rect[1] + region.rect[3]) * 0.5,
        );
        assert!(matches!(
            oncraft_wgpu_renderer::hit_test(&frame, center.0, center.1),
            Some(OverlayAction::UiAction { id, .. }) if id == "go"
        ));
        assert!(
            oncraft_wgpu_renderer::hit_test(&frame, center.0 * scale, center.1 * scale).is_none(),
            "physical coordinates must not hit the logical document"
        );
        // The marker uses the same logical viewport as the document.
        assert!(frame
            .solid
            .iter()
            .all(|vertex| { vertex.position[0].is_finite() && vertex.position[1].is_finite() }));
    }

    #[test]
    fn v2_theme_recolors_labels_window_chrome_and_borders() {
        let document: UiDocument = serde_json::from_str(
            r##"{
              "format": "oncraft.ui-document",
              "version": 2,
              "themes": {
                "night": {"ink": "#FF0000", "line": "#00FF00", "accent": "#0000FF"}
              },
              "screens": [{
                "id": "main",
                "theme": "night",
                "windows": [{
                  "id": "w",
                  "title": "Title",
                  "rows": [
                    {"type": "label", "text": "Accent", "style": "accent"},
                    {"type": "separator"}
                  ]
                }]
              }]
            }"##,
        )
        .expect("document");
        document.validate().expect("valid theme");
        let frame = build_overlay(
            &document,
            &UiFrameOptions {
                screen: "main",
                data: &UiData::new(),
                cursor: None,
                marker: None,
            },
            [1280, 720],
            &atlas(),
        )
        .expect("frame");

        assert!(frame
            .vertices
            .iter()
            .any(|vertex| vertex.color == [1.0, 0.0, 0.0, 1.0]));
        assert!(frame
            .solid
            .iter()
            .any(|vertex| vertex.color == [0.0, 1.0, 0.0, 1.0]));
        assert!(frame
            .vertices
            .iter()
            .any(|vertex| vertex.color == [0.0, 0.0, 1.0, 1.0]));
    }

    #[test]
    fn v2_rejects_unknown_themes_and_bad_colors() {
        let unknown: UiDocument = serde_json::from_str(
            r#"{
              "format": "oncraft.ui-document",
              "version": 2,
              "screens": [{"id": "main", "theme": "missing", "windows": [{"id": "w", "title": "T", "rows": []}]}]
            }"#,
        )
        .expect("document");
        assert!(unknown.validate().is_err());

        let bad_color: UiDocument = serde_json::from_str(
            r#"{
              "format": "oncraft.ui-document",
              "version": 2,
              "themes": {"broken": {"ink": "red"}},
              "screens": [{"id": "main", "theme": "broken", "windows": [{"id": "w", "title": "T", "rows": []}]}]
            }"#,
        )
        .expect("document");
        assert!(bad_color.validate().is_err());
    }

    #[test]
    fn data_binding_replaces_missing_keys_with_empty_text() {
        let data = UiData::new().with("name", "OnCraft");
        assert_eq!("OnCraft / ", bind("{{name}} / {{missing}}", &data));
        assert_eq!("plain", bind("plain", &data));
    }

    #[test]
    fn snapshot_describes_rows_with_bindings_and_actions() {
        let document: UiDocument = serde_json::from_str(
            r##"{
              "format":"oncraft.ui-document","version":2,
              "themes":{"amber":{"accent":"#ffcc00"}},
              "screens":[{"id":"hud","theme":"amber","windows":[{
                "id":"panel","title":"{{name}}","anchor":"bottom-left","width":300,"offset":[0,0],
                "rows":[
                  {"type":"label","text":"Hull {{hull}}","style":"warning"},
                  {"type":"button","text":"Nudge {{name}}","action":{"id":"nudge","payload":"x"}},
                  {"type":"list","items":["{{a}}","b"]},
                  {"type":"panel","title":"Nested","rows":[{"type":"separator"}]}
                ]
              }]},
              {"id":"other","windows":[]}]
            }"##,
        )
        .expect("document");
        document.validate().expect("valid");
        let data = UiData::new()
            .with("name", "OnCraft")
            .with("hull", "42%")
            .with("a", "first");
        let snapshot = document.snapshot("hud", &data).expect("snapshot");
        assert_eq!("oncraft.ui-document", snapshot.format);
        assert_eq!(2, snapshot.version);
        assert_eq!("hud", snapshot.screen);
        assert_eq!(vec!["hud", "other"], snapshot.screens);
        let window = &snapshot.windows[0];
        assert_eq!("panel", window.id);
        assert_eq!("OnCraft", window.title);
        assert_eq!("bottom-left", window.anchor);
        let rows = &window.rows;
        assert_eq!("label", rows[0].kind);
        assert_eq!(Some("Hull 42%"), rows[0].text.as_deref());
        assert_eq!(Some("warning"), rows[0].style);
        assert_eq!(None, rows[0].action);
        assert_eq!("button", rows[1].kind);
        assert_eq!(Some("Nudge OnCraft"), rows[1].text.as_deref());
        assert_eq!(
            Some(UiActionSnapshot {
                id: "nudge".to_string(),
                payload: Some("x".to_string()),
            }),
            rows[1].action
        );
        assert_eq!(["first", "b"], rows[2].items.as_slice());
        assert_eq!("panel", rows[3].kind);
        assert_eq!(Some("Nested"), rows[3].text.as_deref());
        assert_eq!("separator", rows[3].rows[0].kind);

        // The snapshot never advertises a screen the document does not have.
        assert!(document.snapshot("missing", &data).is_err());
    }

    #[test]
    fn snapshot_describes_rows_at_the_maximum_valid_depth() {
        let mut nested = r#"{"type":"label","text":"deep"}"#.to_string();
        for _ in 0..MAX_DEPTH {
            nested = format!(r#"{{"type":"panel","rows":[{nested}]}}"#);
        }
        let document: UiDocument = serde_json::from_str(&format!(
            r#"{{"format":"oncraft.ui-document","version":1,
                "screens":[{{"id":"demo","windows":[{{"id":"w","title":"W","rows":[{nested}]}}]}}]}}"#
        ))
        .expect("document");
        document.validate().expect("valid at the depth limit");
        let snapshot = document.snapshot("demo", &UiData::new()).expect("snapshot");
        let mut depth = 0;
        let mut row = &snapshot.windows[0].rows[0];
        while let Some(next) = row.rows.first() {
            depth += 1;
            row = next;
        }
        assert_eq!(MAX_DEPTH, depth);
        assert_eq!("label", row.kind);
        assert_eq!(Some("deep"), row.text.as_deref());
    }

    #[test]
    fn image_and_tooltip_are_clickable_and_bounded() {
        let document: UiDocument = serde_json::from_str(
            r#"{
              "format":"oncraft.ui-document","version":1,
              "screens":[{"id":"demo","windows":[{
                "id":"panel","title":"Demo","anchor":"top-left","width":300,
                "rows":[
                  {"type":"image","source":"icons/ship.png","caption":"Ship","height":80,"action":{"id":"inspect","payload":"ship"}},
                  {"type":"button","text":"Go","action":{"id":"go"},"tooltip":"Start"}
                ]
              }]}]
            }"#,
        )
        .expect("document");
        document.validate().expect("valid");
        let frame = build_overlay(
            &document,
            &UiFrameOptions {
                screen: "demo",
                data: &UiData::new(),
                cursor: Some((30.0, 60.0)),
                marker: Some([10.0, 10.0, 100.0, 80.0]),
            },
            [800, 600],
            &atlas(),
        )
        .expect("frame");
        assert!(frame.lines.iter().any(|line| line == "Ship"));
        assert_eq!(1, frame.images.len());
        assert_eq!("icons/ship.png", frame.images[0].texture);
        assert!(frame
            .regions
            .iter()
            .any(|region| matches!(&region.action, OverlayAction::UiAction { id, payload } if id == "inspect" && payload.as_deref() == Some("ship"))));
    }

    #[test]
    fn selection_edit_document_validates_and_publishes_editor_actions() {
        let document = UiDocument::selection();
        document.validate().expect("valid");
        assert!(document.screen(SELECTION_EDIT_SCREEN).is_some());
        let data = UiData::new()
            .with("title", "hero")
            .with("kind", "imported scene draw")
            .with("position", "1.0000, 2.0000, 3.0000")
            .with("step", "0.040000")
            .with("mode", "translate")
            .with("line0", "mesh 0 · 12 tris")
            .with("line1", "material 1 · Hull · alpha opaque");
        let frame = build_overlay(
            &document,
            &UiFrameOptions {
                screen: SELECTION_EDIT_SCREEN,
                data: &data,
                cursor: None,
                marker: None,
            },
            [1280, 720],
            &atlas(),
        )
        .expect("frame");
        assert!(frame
            .lines
            .iter()
            .any(|line| line == "translate · 1.0000, 2.0000, 3.0000"));
        assert!(frame
            .lines
            .iter()
            .any(|line| line == "Nudge 0.040000 · Shift ×10 · Alt ×0.1"));
        for payload in ["x-", "x+", "y-", "y+", "z-", "z+"] {
            assert!(
                frame.regions.iter().any(|region| matches!(
                    &region.action,
                    OverlayAction::UiAction { id, payload: bound }
                        if id == "nudge" && bound.as_deref() == Some(payload)
                )),
                "missing nudge payload {payload}"
            );
        }
        for id in [
            "reset-draw",
            "save-scene",
            "focus-selection",
            "close-selection",
        ] {
            assert!(
                frame.regions.iter().any(|region| matches!(
                    &region.action,
                    OverlayAction::UiAction { id: bound, .. } if bound == id
                )),
                "missing action {id}"
            );
        }
        assert!(frame.regions.iter().any(|region| matches!(
            &region.action,
            OverlayAction::UiAction { id, payload }
                if id == "gizmo-mode" && payload.as_deref() == Some("cycle")
        )));
    }

    #[test]
    fn png_assets_load_relative_to_the_document() {
        let base = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/ui");
        let path = base.join("selection-panel.json");
        let document = UiDocument::load(&path).expect("document");
        let assets = UiAssets::load(&document, &base).expect("assets");
        assert_eq!(1, assets.images.len());
        let image = &assets.images[0];
        assert_eq!("icons/checker.png", image.key);
        assert!(image.width > 0 && image.height > 0);
        assert_eq!(image.expected_len(), image.rgba.len() as u64);
    }

    #[test]
    fn missing_image_is_a_startup_error() {
        let base = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/ui");
        let document: UiDocument = serde_json::from_str(
            r#"{
              "format":"oncraft.ui-document","version":1,
              "screens":[{"id":"demo","windows":[{
                "id":"panel","title":"Demo",
                "rows":[{"type":"image","source":"icons/missing.png"}]
              }]}]
            }"#,
        )
        .expect("document");
        let error = UiAssets::load(&document, &base).expect_err("missing image");
        assert!(error.to_string().contains("missing.png"), "{error}");
    }

    #[test]
    fn fixture_document_with_image_and_nested_panel_builds() {
        let path = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../fixtures/ui/selection-panel.json");
        let document = UiDocument::load(&path).expect("fixture document loads");
        let data = UiData::new()
            .with("title", "hero")
            .with("kind", "imported scene draw")
            .with("position", "1.0000, 2.0000, 3.0000")
            .with("step", "0.040000")
            .with("mode", "translate")
            .with("line0", "mesh 0 · 12 tris")
            .with("line1", "material 1 · Hull · alpha opaque");
        let frame = build_overlay(
            &document,
            &UiFrameOptions {
                screen: "selection",
                data: &data,
                cursor: Some((900.0, 120.0)),
                marker: None,
            },
            [1280, 720],
            &atlas(),
        )
        .expect("frame");
        assert!(frame.lines.iter().any(|line| line == "hero"));
        assert!(frame.lines.iter().any(|line| line == "Actions"));
        assert!(frame.lines.iter().any(|line| line == "Log selection"));
        assert!(frame.regions.iter().any(|region| matches!(
            &region.action,
            OverlayAction::UiAction { id, payload }
                if id == "inspect" && payload.as_deref() == Some("hero")
        )));
        assert!(frame.regions.iter().any(|region| matches!(
            &region.action,
            OverlayAction::UiAction { id, payload }
                if id == "nudge" && payload.as_deref() == Some("x-")
        )));
        assert!(frame.regions.iter().any(|region| matches!(
            &region.action,
            OverlayAction::UiAction { id, .. } if id == "save-scene"
        )));
        assert!(frame
            .lines
            .iter()
            .any(|line| line == "translate · 1.0000, 2.0000, 3.0000"));
    }

    #[test]
    fn animation_demo_fixture_builds_with_playback_bindings() {
        let path = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../fixtures/ui/animation-demo.json");
        let document = UiDocument::load(&path).expect("animation demo document loads");
        let data = UiData::new()
            .with("anim-count", "3")
            .with("anim-clip", "wave")
            .with("anim-status", "playing · 0.5s · speed 1x")
            .with("anim-pause-label", "Pause")
            .with("anim-looping", "on")
            .with("anim-speed", "1.0");
        let frame = build_overlay(
            &document,
            &UiFrameOptions {
                screen: "animation",
                data: &data,
                cursor: Some((0.0, 0.0)),
                marker: None,
            },
            [1280, 720],
            &atlas(),
        )
        .expect("frame");
        assert!(frame.lines.iter().any(|line| line == "Animation · 3 clips"));
        assert!(frame.lines.iter().any(|line| line == "Clip: wave"));
        for id in [
            "anim-prev",
            "anim-next",
            "anim-pause",
            "anim-restart",
            "anim-loop",
            "anim-speed",
        ] {
            assert!(
                frame.regions.iter().any(|region| matches!(
                    &region.action,
                    OverlayAction::UiAction { id: action, .. } if action == id
                )),
                "missing action {id}"
            );
        }
    }

    #[test]
    fn game_hud_demo_fixture_builds_with_scene_bindings() {
        let path = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../fixtures/ui/game-hud-demo.json");
        let document = UiDocument::load(&path).expect("game HUD demo document loads");
        let data = UiData::new()
            .with("scene-source", "glb")
            .with("scene-models", "0")
            .with("scene-draws", "1")
            .with("scene-meshes", "1")
            .with("scene-vertices", "3")
            .with("scene-triangles", "1")
            .with("scene-radius", "0.710")
            .with("camera-distance", "2.40")
            .with("anim-count", "3")
            .with("anim-clip", "spin")
            .with("anim-status", "playing · 0.4s · speed 2x")
            .with("anim-pause-label", "Pause")
            .with("anim-looping", "on")
            .with("anim-speed", "2.0");
        let frame = build_overlay(
            &document,
            &UiFrameOptions {
                screen: "hud",
                data: &data,
                cursor: Some((0.0, 0.0)),
                marker: None,
            },
            [1280, 720],
            &atlas(),
        )
        .expect("frame");
        assert!(frame
            .lines
            .iter()
            .any(|line| line == "Source: glb · models: 0"));
        assert!(frame.lines.iter().any(|line| line == "Playback · 3 clips"));
        assert!(frame.lines.iter().any(|line| line == "Clip: spin"));
        for id in [
            "cam-frame",
            "cam-reset",
            "cam-focus",
            "anim-prev",
            "anim-next",
            "anim-pause",
            "anim-restart",
            "anim-loop",
            "anim-speed",
        ] {
            assert!(
                frame.regions.iter().any(|region| matches!(
                    &region.action,
                    OverlayAction::UiAction { id: action, .. } if action == id
                )),
                "missing action {id}"
            );
        }
    }

    #[test]
    fn validation_rejects_bad_versions_and_empty_sources() {
        for version in [0, 4] {
            let mut document = UiDocument::selection();
            document.version = version;
            assert!(document.validate().is_err(), "version {version}");
        }
        for version in [1, 2, 3] {
            let mut document = UiDocument::selection();
            document.version = version;
            document.validate().expect("supported version");
        }
        let mut document = UiDocument::selection();
        document.screens[0].windows[0].rows.push(UiWidget::Image {
            source: " ".to_string(),
            caption: String::new(),
            height: 64.0,
            action: None,
            tooltip: None,
        });
        assert!(document.validate().is_err());
    }

    #[test]
    fn image_sources_are_static_relative_paths() {
        for source in [
            "{{icon}}",
            "../secret.png",
            "C:/icons/a.png",
            "/icons/a.png",
        ] {
            let mut document = UiDocument::selection();
            document.screens[0].windows[0].rows.push(UiWidget::Image {
                source: source.to_string(),
                caption: String::new(),
                height: 64.0,
                action: None,
                tooltip: None,
            });
            let error = document.validate().expect_err(source);
            assert!(error.to_string().contains("image source"), "{error}");
        }
        let mut document = UiDocument::selection();
        document.screens[0].windows[0].rows.push(UiWidget::Image {
            source: "icons/../icons/ship.png".to_string(),
            caption: String::new(),
            height: 64.0,
            action: None,
            tooltip: None,
        });
        assert!(document.validate().is_err());
    }

    #[test]
    fn anchors_keep_windows_inside_small_viewports() {
        let document = UiDocument::selection();
        let frame = build_overlay(
            &document,
            &UiFrameOptions {
                screen: "selection",
                data: &UiData::new().with("title", "T"),
                cursor: None,
                marker: None,
            },
            [320, 200],
            &atlas(),
        )
        .expect("frame");
        assert!(!frame.vertices.is_empty());
        assert!(!frame.solid.is_empty());
    }

    fn row_button_document(extra_window: &str) -> UiDocument {
        let rows = (0..16)
            .map(|index| {
                format!(
                    r#"{{"type":"button","text":"Row {index}","action":{{"id":"row-{index}"}}}}"#
                )
            })
            .collect::<Vec<_>>()
            .join(",");
        serde_json::from_str(&format!(
            r#"{{
              "format":"oncraft.ui-document","version":3,
              "screens":[{{"id":"main","windows":[{{
                "id":"w","title":"Bounds","anchor":"top-left","width":300,
                "maxHeight":120,"scrollable":true,"rows":[{rows}]{extra_window}
              }}]}}]
            }}"#
        ))
        .expect("document")
    }

    fn action_id(action: &OverlayAction) -> Option<(&str, Option<&str>)> {
        match action {
            OverlayAction::UiAction { id, payload } => Some((id.as_str(), payload.as_deref())),
            _ => None,
        }
    }

    fn action_rect(frame: &OverlayFrame, id: &str) -> Option<[f32; 4]> {
        frame
            .regions
            .iter()
            .find(|region| action_id(&region.action).map(|(action, _)| action) == Some(id))
            .map(|region| region.rect)
    }

    fn window_rect(frame: &OverlayFrame, window: &str) -> [f32; 4] {
        frame
            .regions
            .iter()
            .find(|region| action_id(&region.action) == Some(("ui-panel", Some(window))))
            .map(|region| region.rect)
            .expect("window background region")
    }

    fn assert_rect_inside(rect: [f32; 4], bounds: [f32; 4], context: &str) {
        assert!(
            rect[0] >= bounds[0] - 0.01
                && rect[1] >= bounds[1] - 0.01
                && rect[2] <= bounds[2] + 0.01
                && rect[3] <= bounds[3] + 0.01,
            "{context}: rect {rect:?} must stay inside {bounds:?}"
        );
    }

    #[test]
    fn interactive_widgets_parse_render_and_emit_actions() {
        let document: UiDocument = serde_json::from_str(r#"{
          "format":"oncraft.ui-document","version":3,
          "screens":[{"id":"main","windows":[{
            "id":"w","title":"Controls","anchor":"top-left","width":360,
            "rows":[
              {"type":"list","items":["Alpha","Beta"],"action":{"id":"pick"}},
              {"type":"checkbox","label":"Flag","action":{"id":"flag"},"checked":false},
              {"type":"slider","label":"Volume","action":{"id":"vol"},"min":0,"max":10,"value":5,"step":1},
              {"type":"text-input","label":"Name","action":{"id":"name"},"value":"abc","placeholder":"type"},
              {"type":"dropdown","label":"Mode","action":{"id":"mode"},"options":["A","B","C"],"selected":"A"}
            ]
          }]}]
        }"#).expect("document");
        document.validate().expect("valid");
        let atlas = atlas();
        let data = UiData::new();
        let options = UiFrameOptions {
            screen: "main",
            data: &data,
            cursor: None,
            marker: None,
        };
        let mut state = UiInteractionState::new();
        let overlay = build_overlay_with_state(&document, &options, [900, 700], &atlas, &mut state)
            .expect("overlay");

        // clickable list rows emit index payload by default
        let list_row = overlay.frame().regions.iter().find(|r| matches!(&r.action, OverlayAction::UiAction { id, payload } if id=="pick" && payload.as_deref()==Some("1"))).expect("list row 1");
        assert!(list_row.rect[3] > list_row.rect[1]);

        // checkbox emits toggled value
        let cb = overlay.frame().regions.iter().find(|r| matches!(&r.action, OverlayAction::UiAction { id, payload } if id=="flag" && payload.as_deref()==Some("true"))).expect("checkbox");
        assert!(cb.rect[2] > cb.rect[0]);

        // slider emits metadata payload (window translates to value and supports drag)
        let sl = overlay.frame().regions.iter().find(|r| matches!(&r.action, OverlayAction::UiAction { id, payload } if id=="vol" && payload.as_deref().is_some_and(|p| p.starts_with("__slider__|")))).expect("slider");
        assert!(sl.rect[2] > sl.rect[0]);

        // text input click focuses locally
        let input = overlay.frame().regions.iter().find(|r| matches!(&r.action, OverlayAction::UiAction { id, payload } if id=="name" && payload.as_deref().is_some_and(|p| p.starts_with("focus:")))).cloned().expect("text input");
        let click = overlay.click(
            &mut state,
            (
                (input.rect[0] + input.rect[2]) * 0.5,
                (input.rect[1] + input.rect[3]) * 0.5,
            ),
        );
        assert!(
            matches!(&click, UiClickResult::Action(OverlayAction::UiAction { id, .. }) if id == "name")
        );
        // apply focus as window would
        if let UiClickResult::Action(OverlayAction::UiAction { id, payload }) = click {
            if let Some(rest) = payload.as_deref().and_then(|p| p.strip_prefix("focus:")) {
                let key = rest.split('|').next().unwrap_or_default();
                let current = state.text_input(key).unwrap_or("").to_owned();
                state.set_text_input(key, current);
                state.set_focused_input(Some(key.to_owned()), Some(id));
            }
        }
        let focused = state.focused_input().expect("focused input");
        assert!(
            !focused.contains('|'),
            "focused key must not include geometry: {focused}"
        );

        // dropdown toggles open then exposes options
        let dd = overlay.frame().regions.iter().find(|r| matches!(&r.action, OverlayAction::UiAction { id, payload } if id=="mode" && payload.as_deref().is_some_and(|p| p.starts_with("toggle:")))).cloned().expect("dropdown");
        let dd_key = match &dd.action {
            OverlayAction::UiAction {
                payload: Some(p), ..
            } => p.strip_prefix("toggle:").unwrap().to_owned(),
            _ => panic!("payload"),
        };
        state.toggle_dropdown(&dd_key);
        let overlay2 =
            build_overlay_with_state(&document, &options, [900, 700], &atlas, &mut state)
                .expect("overlay2");
        assert!(overlay2.frame().regions.iter().any(|r| matches!(&r.action, OverlayAction::UiAction { id, payload } if id=="mode" && payload.as_deref()==Some(&format!("select:{dd_key}:1:B")))));
    }

    #[test]
    fn v3_layout_clamps_to_max_height_and_viewport_resize() {
        let document = row_button_document("");
        document.validate().expect("valid v3 document");
        let atlas = atlas();
        let data = UiData::new();
        let options = |cursor| UiFrameOptions {
            screen: "main",
            data: &data,
            cursor,
            marker: None,
        };
        let mut state = UiInteractionState::new();
        let overlay =
            build_overlay_with_state(&document, &options(None), [800, 600], &atlas, &mut state)
                .expect("overlay");
        let rect = window_rect(overlay.frame(), "w");
        assert_eq!([24.0, 24.0, 324.0, 144.0], rect);
        let row0 = action_rect(overlay.frame(), "row-0").expect("visible first row");
        assert_rect_inside(row0, [25.0, 54.0, 323.0, 143.0], "clipped window body");
        assert!(action_rect(overlay.frame(), "row-15").is_none());

        // A shorter viewport caps the window further; maxHeight no longer fits.
        let overlay =
            build_overlay_with_state(&document, &options(None), [800, 160], &atlas, &mut state)
                .expect("overlay");
        let rect = window_rect(overlay.frame(), "w");
        assert_eq!([24.0, 24.0, 324.0, 136.0], rect);
        assert_eq!(112.0, rect[3] - rect[1]);

        // Narrow viewports clamp width and margins instead of overflowing.
        let overlay =
            build_overlay_with_state(&document, &options(None), [200, 300], &atlas, &mut state)
                .expect("overlay");
        let rect = window_rect(overlay.frame(), "w");
        assert_eq!([24.0, 24.0, 176.0, 144.0], rect);
        assert_eq!(152.0, rect[2] - rect[0]);

        // Tiny viewports still keep every visible region inside the surface.
        let overlay =
            build_overlay_with_state(&document, &options(None), [120, 60], &atlas, &mut state)
                .expect("overlay");
        let rect = window_rect(overlay.frame(), "w");
        assert_rect_inside(rect, [0.0, 0.0, 120.0, 60.0], "tiny viewport window");
        for region in &overlay.frame().regions {
            assert_rect_inside(region.rect, [0.0, 0.0, 120.0, 60.0], "tiny viewport region");
        }
    }

    #[test]
    fn scrollbar_thumb_rect_none_when_content_fits() {
        let track = [100.0, 10.0, 104.0, 110.0];
        assert_eq!(super::scrollbar_thumb_rect(track, 100.0, 100.0, 0.0), None);
        assert_eq!(super::scrollbar_thumb_rect(track, 50.0, 100.0, 0.0), None);
        assert_eq!(super::scrollbar_thumb_rect(track, 100.5, 100.0, 0.0), None);
    }

    #[test]
    fn scrollbar_thumb_rect_top_and_bottom_positions() {
        let track = [100.0, 0.0, 104.0, 200.0];
        let top = super::scrollbar_thumb_rect(track, 400.0, 100.0, 0.0).expect("thumb");
        assert!(
            (top[0] - 101.0).abs() < 0.01,
            "thumb should be 3px wide at right edge"
        );
        assert!((top[2] - 104.0).abs() < 0.01);
        assert!((top[1] - 0.0).abs() < 0.01);
        assert!((top[3] - 200.0) <= 0.01);
        let thumb_h = top[3] - top[1];
        assert!(thumb_h >= 16.0);
        assert!(top[1] >= track[1] - 0.01 && top[3] <= track[3] + 0.01);

        let max_offset = 300.0;
        let bottom = super::scrollbar_thumb_rect(track, 400.0, 100.0, max_offset).expect("thumb");
        assert!((bottom[3] - 200.0).abs() < 0.01);
        assert!(bottom[1] >= 0.0);
        let bottom_h = bottom[3] - bottom[1];
        assert!((bottom_h - thumb_h).abs() < 0.01);
    }

    #[test]
    fn scrollbar_thumb_rect_mid_offset_is_proportional_and_min_height() {
        let track = [10.0, 20.0, 14.0, 220.0]; // height 200
        let content = 1000.0;
        let viewport = 200.0;
        let max_offset = content - viewport; // 800
        let thumb =
            super::scrollbar_thumb_rect(track, content, viewport, max_offset * 0.5).expect("thumb");
        let thumb_h = thumb[3] - thumb[1];
        let expected_h = (viewport / content * 200.0).clamp(16.0, 200.0);
        assert!((thumb_h - expected_h).abs() < 0.1);
        let travel = 200.0 - thumb_h;
        let expected_y = 20.0 + travel * 0.5;
        assert!((thumb[1] - expected_y).abs() < 0.1);
        assert!((thumb[2] - 14.0).abs() < 0.01);
        assert!((thumb[0] - 11.0).abs() < 0.01);

        // Very large content forces min thumb height.
        let tiny = super::scrollbar_thumb_rect([0.0, 0.0, 4.0, 100.0], 10000.0, 100.0, 0.0)
            .expect("thumb");
        let tiny_h = tiny[3] - tiny[1];
        assert!((tiny_h - 16.0).abs() < 0.01);
        assert!(tiny[1] >= -0.01 && tiny[3] <= 100.01);

        // Narrow track uses track width.
        let narrow =
            super::scrollbar_thumb_rect([0.0, 0.0, 2.0, 100.0], 200.0, 100.0, 0.0).expect("thumb");
        assert!((narrow[0] - 0.0).abs() < 0.01);
        assert!((narrow[2] - 2.0).abs() < 0.01);
    }

    #[test]
    fn scrollbar_thumb_rect_clamps_offset_and_handles_bad_input() {
        let track = [0.0, 0.0, 4.0, 100.0];
        let top = super::scrollbar_thumb_rect(track, 200.0, 100.0, -50.0).expect("thumb");
        let at_top = super::scrollbar_thumb_rect(track, 200.0, 100.0, 0.0).expect("thumb");
        assert!((top[1] - at_top[1]).abs() < 0.01);

        let bottom = super::scrollbar_thumb_rect(track, 200.0, 100.0, 999.0).expect("thumb");
        let at_bottom = super::scrollbar_thumb_rect(track, 200.0, 100.0, 100.0).expect("thumb");
        assert!((bottom[1] - at_bottom[1]).abs() < 0.01);
        assert!((bottom[3] - 100.0).abs() < 0.01);

        assert_eq!(
            super::scrollbar_thumb_rect(track, f32::NAN, 100.0, 0.0),
            None
        );
        assert_eq!(
            super::scrollbar_thumb_rect(track, 200.0, f32::NAN, 0.0),
            None
        );
        assert_eq!(
            super::scrollbar_thumb_rect(track, 200.0, 100.0, f32::NAN),
            None
        );
        assert_eq!(super::scrollbar_thumb_rect(track, 200.0, 0.0, 0.0), None);
        assert_eq!(
            super::scrollbar_thumb_rect(track, f32::INFINITY, 100.0, 0.0),
            None
        );
        assert_eq!(
            super::scrollbar_thumb_rect([f32::NAN, 0.0, 4.0, 100.0], 200.0, 100.0, 0.0),
            None
        );
    }

    #[test]
    fn scroll_offset_for_drag_maps_positions_and_clamps() {
        let track = [0.0, 0.0, 4.0, 100.0];
        let content = 200.0;
        let viewport = 100.0;
        let thumb_h = 50.0;
        let grab_dy = 10.0;
        // Cursor so thumb top is at track top.
        let top = super::scroll_offset_for_drag(track, content, viewport, thumb_h, grab_dy, 10.0);
        assert!((top - 0.0).abs() < 0.01);
        // Mid position.
        let mid = super::scroll_offset_for_drag(track, content, viewport, thumb_h, grab_dy, 35.0);
        assert!((mid - 50.0).abs() < 0.1);
        // Bottom clamp.
        let bottom =
            super::scroll_offset_for_drag(track, content, viewport, thumb_h, grab_dy, 1000.0);
        assert!((bottom - 100.0).abs() < 0.01);
        // Above track clamps to top.
        let above =
            super::scroll_offset_for_drag(track, content, viewport, thumb_h, grab_dy, -100.0);
        assert!((above - 0.0).abs() < 0.01);
        // Content fits / invalid.
        assert_eq!(
            super::scroll_offset_for_drag(track, 100.0, 100.0, thumb_h, grab_dy, 50.0),
            0.0
        );
        assert_eq!(
            super::scroll_offset_for_drag(track, 200.0, 100.0, thumb_h, f32::NAN, 50.0),
            0.0
        );
        assert_eq!(
            super::scroll_offset_for_drag(track, f32::INFINITY, 100.0, thumb_h, grab_dy, 50.0),
            0.0
        );
    }

    #[test]
    fn scrollable_window_scrollbar_thumb_click_and_track_jump() {
        let document = row_button_document("");
        let atlas = atlas();
        let data = UiData::new();
        let options = UiFrameOptions {
            screen: "main",
            data: &data,
            cursor: None,
            marker: None,
        };
        let mut state = UiInteractionState::new();
        let overlay = build_overlay_with_state(&document, &options, [800, 600], &atlas, &mut state)
            .expect("overlay");
        // Window body is [25,54,323,143], scrollbar track is at right edge.
        // Click on thumb at top.
        let click = overlay.click(&mut state, (320.0, 62.0));
        assert_eq!(UiClickResult::Consumed, click);
        let active = state.active_scroll().expect("active scroll");
        assert_eq!("w", active.key);
        assert!((active.track[2] - 322.0).abs() < 0.1);

        // Drag down updates scroll offset.
        assert!(state.drag_active_scroll(100.0));
        let dragged = state.scroll_offset("w");
        assert!(dragged > 0.0);

        // Release drag via clearing active scroll (window.rs does this on mouse release).
        state.set_active_scroll(None);

        // Click track below thumb jumps offset and arms active scroll.
        let before = state.scroll_offset("w");
        let jump_click = overlay.click(&mut state, (320.0, 130.0));
        assert_eq!(UiClickResult::Consumed, jump_click);
        assert!(state.active_scroll().is_some());
        assert!(state.scroll_offset("w") > before);
    }

    #[test]
    fn scrollable_panel_scrollbar_thumb_click_sets_active_scroll() {
        let rows = (0..20)
            .map(|index| format!(r#"{{"type":"label","text":"line {index}"}}"#))
            .collect::<Vec<_>>()
            .join(",");
        let document: UiDocument = serde_json::from_str(&format!(
            r#"{{
              "format":"oncraft.ui-document","version":3,
              "screens":[{{"id":"main","windows":[{{
                "id":"w","title":"W","anchor":"top-left","width":300,
                "maxHeight":260,"scrollable":false,"rows":[
                  {{"type":"panel","title":"P","maxHeight":100,"scrollable":true,"rows":[{rows}]}}
                ]
              }}]}}]
            }}"#
        ))
        .expect("document");
        let atlas = atlas();
        let data = UiData::new();
        let options = UiFrameOptions {
            screen: "main",
            data: &data,
            cursor: None,
            marker: None,
        };
        let mut state = UiInteractionState::new();
        let overlay = build_overlay_with_state(&document, &options, [800, 600], &atlas, &mut state)
            .expect("overlay");

        // Scan near the right edge of the panel for the scrollbar track.
        let mut activated = false;
        for y in 90..180 {
            let y = y as f32;
            let result = overlay.click(&mut state, (306.0, y));
            if matches!(result, UiClickResult::Consumed) && state.active_scroll().is_some() {
                activated = true;
                break;
            }
            state.set_active_scroll(None);
        }
        assert!(
            activated,
            "expected click on panel scrollbar track to activate scroll drag"
        );
        let active_key = state.active_scroll().expect("active scroll").key.clone();
        assert!(
            active_key.contains("/0"),
            "panel path should include row index"
        );

        // Dragging updates offset, then release clears active scroll.
        assert!(state.drag_active_scroll(150.0));
        assert!(state.scroll_offset(&active_key) > 0.0);
        state.set_active_scroll(None);
        assert!(state.active_scroll().is_none());
    }

    #[test]
    fn scrollable_window_clips_regions_and_consumes_wheel() {
        let document = row_button_document("");
        let atlas = atlas();
        let data = UiData::new();
        let options = UiFrameOptions {
            screen: "main",
            data: &data,
            cursor: None,
            marker: None,
        };
        let mut state = UiInteractionState::new();
        let overlay = build_overlay_with_state(&document, &options, [800, 600], &atlas, &mut state)
            .expect("overlay");
        let body = [25.0, 54.0, 323.0, 143.0];
        for region in &overlay.frame().regions {
            if let Some((id, _)) = action_id(&region.action) {
                if id.starts_with("row-") {
                    assert_rect_inside(region.rect, body, id);
                }
            }
        }
        // A row beyond the clipped viewport has no hit region, even at the
        // coordinates it would occupy without clipping.
        assert!(action_rect(overlay.frame(), "row-3").is_none());
        assert!(oncraft_wgpu_renderer::hit_test(overlay.frame(), 100.0, 170.0).is_none());
        assert_eq!(
            UiClickResult::Ignored,
            overlay.click(&mut state, (100.0, 170.0))
        );

        // The wheel is consumed over the scrollable window body and ignored outside UI.
        assert!(!overlay.scroll(&mut state, (790.0, 590.0), -1.0));
        assert_eq!(0.0, state.scroll_offset("w"));
        assert!(overlay.scroll(&mut state, (100.0, 100.0), -1.0));
        assert_eq!(48.0, state.scroll_offset("w"));

        let overlay = build_overlay_with_state(&document, &options, [800, 600], &atlas, &mut state)
            .expect("overlay after scroll");
        assert!(action_rect(overlay.frame(), "row-0").is_none());
        let row1 = action_rect(overlay.frame(), "row-1").expect("second row visible");
        assert_rect_inside(row1, body, "row-1 clipped after scroll");
        assert!(oncraft_wgpu_renderer::hit_test(overlay.frame(), 100.0, 30.0).is_some());
        assert!(matches!(
            oncraft_wgpu_renderer::hit_test(overlay.frame(), 100.0, 30.0),
            Some(OverlayAction::UiAction { id, .. }) if id != "row-0"
        ));

        // Overscroll clamps at the bottom and reveals the last row inside the clip.
        assert!(overlay.scroll(&mut state, (100.0, 100.0), -1000.0));
        let max_offset = state.scroll_offset("w");
        assert!(max_offset > 400.0 && max_offset <= 461.0 + 0.01);
        let overlay = build_overlay_with_state(&document, &options, [800, 600], &atlas, &mut state)
            .expect("overlay at bottom");
        let last = action_rect(overlay.frame(), "row-15").expect("last row after overscroll");
        assert_rect_inside(last, body, "last row at bottom");
        assert!(overlay.frame().regions.iter().all(|region| {
            action_id(&region.action)
                .filter(|(id, _)| id.starts_with("row-"))
                .is_none_or(|_| {
                    region.rect[1] >= body[1] - 0.01
                        && region.rect[3] <= body[3] + 0.01
                        && region.rect[0] >= body[0] - 0.01
                        && region.rect[2] <= body[2] + 0.01
                })
        }));
        // Scrolling back up clamps to zero and restores the first row.
        assert!(overlay.scroll(&mut state, (100.0, 100.0), 1000.0));
        assert_eq!(0.0, state.scroll_offset("w"));
        let overlay = build_overlay_with_state(&document, &options, [800, 600], &atlas, &mut state)
            .expect("overlay back at top");
        assert!(action_rect(overlay.frame(), "row-0").is_some());
    }

    #[test]
    fn pointer_state_mirrors_press_wheel_and_modal_consumption() {
        let scrollable = row_button_document("");
        let atlas = atlas();
        let data = UiData::new();
        let options = UiFrameOptions {
            screen: "main",
            data: &data,
            cursor: None,
            marker: None,
        };
        let mut state = UiInteractionState::new();
        let overlay =
            build_overlay_with_state(&scrollable, &options, [800, 600], &atlas, &mut state)
                .expect("scrollable overlay");

        // Inside the scrollable body: press and wheel belong to the UI.
        let body = overlay.pointer_state((100.0, 100.0));
        assert_eq!(
            UiPointerState {
                consumes_press: true,
                consumes_wheel: true,
                over_window: true,
                modal: false,
            },
            body
        );
        // Title bar: press is consumed, wheel falls through to camera zoom.
        assert_eq!(
            UiPointerState {
                consumes_press: true,
                consumes_wheel: false,
                over_window: true,
                modal: false,
            },
            overlay.pointer_state((100.0, 34.0))
        );
        // Outside every window: neither press nor wheel is consumed.
        assert_eq!(
            UiPointerState::default(),
            overlay.pointer_state((790.0, 590.0))
        );
        // Clipped content below the window body does not consume either.
        assert_eq!(
            UiPointerState::default(),
            overlay.pointer_state((100.0, 170.0))
        );
        // Probing is read-only: no focus, scroll or modal mutation.
        assert_eq!(None, state.focused_window());
        assert_eq!(0.0, state.scroll_offset("w"));
        assert!(!overlay.has_modal());

        // A visible modal owns press and wheel everywhere, including over
        // lower windows and on its backdrop; `over_window` distinguishes the
        // modal body from the backdrop.
        let modal_doc: UiDocument = serde_json::from_str(
            r#"{
              "format":"oncraft.ui-document","version":3,
              "screens":[{"id":"main","windows":[
                {
                  "id":"base","title":"Base","anchor":"top-left","width":280,
                  "rows":[{"type":"button","text":"Base act","action":{"id":"base"}}]
                },
                {
                  "id":"confirm","title":"Confirm","anchor":"center","width":220,"modal":true,
                  "rows":[{"type":"button","text":"Yes","action":{"id":"yes"}}]
                }
              ]}]
            }"#,
        )
        .expect("modal document");
        modal_doc.validate().expect("valid modal document");
        let mut modal_state = UiInteractionState::new();
        let modal_overlay = build_overlay_with_state(
            &modal_doc,
            &UiFrameOptions {
                screen: "main",
                data: &data,
                cursor: None,
                marker: None,
            },
            [800, 600],
            &atlas,
            &mut modal_state,
        )
        .expect("modal overlay");
        assert!(modal_overlay.has_modal());
        let backdrop = modal_overlay.pointer_state((10.0, 10.0));
        assert_eq!(
            UiPointerState {
                consumes_press: true,
                consumes_wheel: true,
                over_window: false,
                modal: true,
            },
            backdrop
        );
        let yes = action_rect(modal_overlay.frame(), "yes").expect("modal button");
        let inside_modal =
            modal_overlay.pointer_state(((yes[0] + yes[2]) * 0.5, (yes[1] + yes[3]) * 0.5));
        assert_eq!(
            UiPointerState {
                consumes_press: true,
                consumes_wheel: true,
                over_window: true,
                modal: true,
            },
            inside_modal
        );
        // A backdrop click is still consumed (never reaches picking/gameplay).
        assert_eq!(
            UiClickResult::Consumed,
            modal_overlay.click(&mut modal_state, (10.0, 10.0))
        );
    }

    #[test]
    fn scrollable_panel_clips_content_and_hit_regions() {
        let rows = (0..10)
            .map(|index| {
                format!(r#"{{"type":"button","text":"P{index}","action":{{"id":"p{index}"}}}}"#)
            })
            .collect::<Vec<_>>()
            .join(",");
        let document: UiDocument = serde_json::from_str(&format!(
            r#"{{
              "format":"oncraft.ui-document","version":3,
              "screens":[{{"id":"main","windows":[{{
                "id":"w","title":"Root","anchor":"top-left","width":320,
                "rows":[
                  {{"type":"label","text":"Header"}},
                  {{"type":"panel","title":"Filters","maxHeight":100,"scrollable":true,"rows":[{rows}]}}
                ]
              }}]}}]
            }}"#
        ))
        .expect("document");
        document.validate().expect("valid");
        let atlas = atlas();
        let data = UiData::new();
        let options = UiFrameOptions {
            screen: "main",
            data: &data,
            cursor: None,
            marker: None,
        };
        let mut state = UiInteractionState::new();
        let overlay = build_overlay_with_state(&document, &options, [800, 600], &atlas, &mut state)
            .expect("overlay");
        let panel_clip = [39.0, 112.0, 329.0, 183.0];
        let p0 = action_rect(overlay.frame(), "p0").expect("first panel row");
        assert_rect_inside(p0, panel_clip, "p0");
        assert!(action_rect(overlay.frame(), "p9").is_none());
        // p2 is clipped to a few pixels; below the panel clip the window
        // background wins instead of the unclipped button rectangle.
        assert!(matches!(
            oncraft_wgpu_renderer::hit_test(overlay.frame(), 100.0, 190.0),
            Some(OverlayAction::UiAction { id, payload })
                if id == "ui-panel" && payload.as_deref() == Some("w")
        ));
        assert!(!overlay.scroll(&mut state, (100.0, 66.0), -1.0));
        assert_eq!(0.0, state.scroll_offset("w/1"));
        assert!(overlay.scroll(&mut state, (100.0, 130.0), -1.0));
        assert_eq!(48.0, state.scroll_offset("w/1"));

        let overlay = build_overlay_with_state(&document, &options, [800, 600], &atlas, &mut state)
            .expect("overlay after panel scroll");
        assert!(action_rect(overlay.frame(), "p0").is_none());
        assert!(action_rect(overlay.frame(), "p2").is_some());
        assert!(overlay.scroll(&mut state, (100.0, 130.0), -1000.0));
        let max_offset = state.scroll_offset("w/1");
        assert!(max_offset > 200.0);
        let overlay = build_overlay_with_state(&document, &options, [800, 600], &atlas, &mut state)
            .expect("overlay at panel bottom");
        let p9 = action_rect(overlay.frame(), "p9").expect("last panel row");
        assert_rect_inside(p9, panel_clip, "p9 at bottom");
        let center = ((p9[0] + p9[2]) * 0.5, (p9[1] + p9[3]) * 0.5);
        assert_eq!(
            UiClickResult::Action(OverlayAction::UiAction {
                id: "p9".to_string(),
                payload: None,
            }),
            overlay.click(&mut state, center)
        );
        assert_eq!(Some("w"), state.focused_window());
    }

    #[test]
    fn collapsible_window_and_nested_panel_toggle_with_clicks() {
        let document: UiDocument = serde_json::from_str(
            r#"{
              "format":"oncraft.ui-document","version":3,
              "screens":[{"id":"main","windows":[{
                "id":"w","title":"Root","anchor":"top-left","width":260,"collapsible":true,
                "rows":[
                  {"type":"label","text":"Window body"},
                  {"type":"panel","title":"Nested","collapsible":true,"rows":[
                    {"type":"label","text":"Panel body"}
                  ]},
                  {"type":"button","text":"After","action":{"id":"after"}}
                ]
              }]}]
            }"#,
        )
        .expect("document");
        document.validate().expect("valid");
        let atlas = atlas();
        let data = UiData::new();
        let options = UiFrameOptions {
            screen: "main",
            data: &data,
            cursor: None,
            marker: None,
        };
        let mut state = UiInteractionState::new();
        let overlay = build_overlay_with_state(&document, &options, [800, 600], &atlas, &mut state)
            .expect("overlay");
        assert!(overlay
            .frame()
            .lines
            .iter()
            .any(|line| line == "Window body"));
        assert!(overlay
            .frame()
            .lines
            .iter()
            .any(|line| line == "Panel body"));
        assert_eq!(
            UiClickResult::Consumed,
            overlay.click(&mut state, (100.0, 92.0))
        );
        assert!(state.is_collapsed("w/1"));
        assert_eq!(Some("w"), state.focused_window());
        let overlay = build_overlay_with_state(&document, &options, [800, 600], &atlas, &mut state)
            .expect("overlay with collapsed panel");
        assert!(!overlay
            .frame()
            .lines
            .iter()
            .any(|line| line == "Panel body"));
        assert!(overlay
            .frame()
            .lines
            .iter()
            .any(|line| line == "Window body"));
        assert!(overlay.frame().lines.iter().any(|line| line == "After"));

        // The window title folds the whole window; rows and panel toggles vanish.
        assert_eq!(
            UiClickResult::Consumed,
            overlay.click(&mut state, (100.0, 34.0))
        );
        assert!(state.is_collapsed("w"));
        let overlay = build_overlay_with_state(&document, &options, [800, 600], &atlas, &mut state)
            .expect("collapsed window");
        assert!(!overlay
            .frame()
            .lines
            .iter()
            .any(|line| line == "Window body"));
        assert!(!overlay.frame().lines.iter().any(|line| line == "After"));
        assert!(overlay.frame().lines.iter().any(|line| line == "Root"));
        let collapsed = window_rect(overlay.frame(), "w");
        assert_eq!(COLLAPSED_WINDOW_HEIGHT, collapsed[3] - collapsed[1]);

        assert_eq!(
            UiClickResult::Consumed,
            overlay.click(&mut state, (100.0, 34.0))
        );
        assert!(!state.is_collapsed("w"));
        assert!(state.is_collapsed("w/1"));
        let overlay = build_overlay_with_state(&document, &options, [800, 600], &atlas, &mut state)
            .expect("window expanded again");
        assert!(overlay
            .frame()
            .lines
            .iter()
            .any(|line| line == "Window body"));
        assert!(!overlay
            .frame()
            .lines
            .iter()
            .any(|line| line == "Panel body"));
        assert_eq!(
            UiClickResult::Consumed,
            overlay.click(&mut state, (100.0, 92.0))
        );
        assert!(!state.is_collapsed("w/1"));
        let overlay = build_overlay_with_state(&document, &options, [800, 600], &atlas, &mut state)
            .expect("panel expanded again");
        assert!(overlay
            .frame()
            .lines
            .iter()
            .any(|line| line == "Panel body"));
    }

    fn layered_document() -> UiDocument {
        let document: UiDocument = serde_json::from_str(
            r#"{
              "format":"oncraft.ui-document","version":3,
              "screens":[{"id":"main","windows":[
                {
                  "id":"a","title":"A","anchor":"center","width":240,"offset":[-80,0],"zIndex":5,
                  "rows":[{"type":"button","text":"A act","action":{"id":"a"}}]
                },
                {
                  "id":"b","title":"B","anchor":"center","width":240,"offset":[80,0],
                  "rows":[{"type":"button","text":"B act","action":{"id":"b"}}]
                }
              ]}]
            }"#,
        )
        .expect("document");
        document.validate().expect("valid");
        document
    }

    #[test]
    fn window_focus_raises_above_z_order_and_click_outside_is_ignored() {
        let document = layered_document();
        let atlas = atlas();
        let data = UiData::new();
        let options = UiFrameOptions {
            screen: "main",
            data: &data,
            cursor: None,
            marker: None,
        };
        let mut state = UiInteractionState::new();
        let overlay = build_overlay_with_state(&document, &options, [800, 600], &atlas, &mut state)
            .expect("overlay");
        // Explicit zIndex puts "a" above the later document window "b".
        let a_button = action_rect(overlay.frame(), "a").expect("a button region");
        let a_center = (
            (a_button[0] + a_button[2]) * 0.5,
            (a_button[1] + a_button[3]) * 0.5,
        );
        assert!(matches!(
            oncraft_wgpu_renderer::hit_test(overlay.frame(), a_center.0, a_center.1),
            Some(OverlayAction::UiAction { id, .. }) if id == "a"
        ));
        assert_eq!(
            UiClickResult::Action(OverlayAction::UiAction {
                id: "a".to_string(),
                payload: None,
            }),
            overlay.click(&mut state, a_center)
        );
        assert_eq!(Some("a"), state.focused_window());

        // Clicking the visible part of "b" focuses and raises it over "a".
        let b_button = action_rect(overlay.frame(), "b").expect("b button region");
        assert!(b_button[2] > a_button[2], "b extends beyond a's right edge");
        let b_only = (
            ((a_button[2] + b_button[2]) * 0.5).max(b_button[0] + 1.0),
            (b_button[1] + b_button[3]) * 0.5,
        );
        assert_eq!(
            UiClickResult::Action(OverlayAction::UiAction {
                id: "b".to_string(),
                payload: None,
            }),
            overlay.click(&mut state, b_only)
        );
        assert_eq!(Some("b"), state.focused_window());
        let mut raised = state.clone();
        let raised = build_overlay_with_state(&document, &options, [800, 600], &atlas, &mut raised)
            .expect("overlay with focus");
        let overlap = (a_button[2] - 1.0, (a_button[1] + a_button[3]) * 0.5);
        assert!(matches!(
            oncraft_wgpu_renderer::hit_test(raised.frame(), overlap.0, overlap.1),
            Some(OverlayAction::UiAction { id, .. }) if id == "b"
        ));
        assert_eq!(
            UiClickResult::Action(OverlayAction::UiAction {
                id: "b".to_string(),
                payload: None,
            }),
            raised.click(&mut state, overlap)
        );
        assert_eq!(
            UiClickResult::Ignored,
            raised.click(&mut state, (790.0, 590.0))
        );
        assert_eq!(Some("b"), state.focused_window());
    }

    #[test]
    fn nested_modals_block_lower_windows_and_escape_closes_topmost() {
        let document: UiDocument = serde_json::from_str(
            r#"{
              "format":"oncraft.ui-document","version":3,
              "screens":[{"id":"main","windows":[
                {
                  "id":"base","title":"Base","anchor":"top-left","width":280,
                  "rows":[{"type":"button","text":"Base act","action":{"id":"base"}}]
                },
                {
                  "id":"dialog","title":"Dialog","anchor":"center","width":240,"offset":[-100,-160],"modal":true,
                  "rows":[{"type":"button","text":"OK","action":{"id":"dialog-ok"}}]
                },
                {
                  "id":"confirm","title":"Confirm","anchor":"center","width":200,"offset":[80,20],"modal":true,
                  "rows":[{"type":"button","text":"Yes","action":{"id":"confirm-yes"}}]
                }
              ]}]
            }"#,
        )
        .expect("document");
        document.validate().expect("valid");
        let atlas = atlas();
        let data = UiData::new();
        let options = UiFrameOptions {
            screen: "main",
            data: &data,
            cursor: None,
            marker: None,
        };
        let mut state = UiInteractionState::new();
        let overlay = build_overlay_with_state(&document, &options, [800, 600], &atlas, &mut state)
            .expect("overlay");
        // Only the topmost modal exposes hit regions; its backdrop covers the rest.
        assert!(action_rect(overlay.frame(), "base").is_none());
        assert!(action_rect(overlay.frame(), "dialog-ok").is_none());
        assert!(action_rect(overlay.frame(), "confirm-yes").is_some());
        assert!(overlay
            .frame()
            .regions
            .iter()
            .any(|region| { region.action == OverlayAction::ModalBackdrop }));
        assert_eq!(
            UiClickResult::Consumed,
            overlay.click(&mut state, (100.0, 74.0))
        );
        assert_eq!(
            UiClickResult::Consumed,
            overlay.click(&mut state, (300.0, 120.0))
        );
        assert_eq!(
            UiClickResult::Consumed,
            overlay.click(&mut state, (790.0, 590.0))
        );
        assert_eq!(None, state.focused_window());
        // A modal owns the wheel everywhere, even over its backdrop.
        assert!(overlay.scroll(&mut state, (790.0, 590.0), -1.0));
        let confirm_yes = action_rect(overlay.frame(), "confirm-yes").expect("confirm button");
        assert_eq!(
            UiClickResult::Action(OverlayAction::UiAction {
                id: "confirm-yes".to_string(),
                payload: None,
            }),
            overlay.click(
                &mut state,
                (
                    (confirm_yes[0] + confirm_yes[2]) * 0.5,
                    (confirm_yes[1] + confirm_yes[3]) * 0.5,
                ),
            )
        );
        assert_eq!(Some("confirm"), state.focused_window());

        // Escape closes only the topmost modal; the next modal becomes active.
        let mut overlay =
            build_overlay_with_state(&document, &options, [800, 600], &atlas, &mut state)
                .expect("overlay focused confirm");
        assert!(overlay.escape(&mut state));
        assert!(state.is_window_closed("confirm"));
        assert!(!state.is_window_closed("dialog"));
        assert_eq!(None, state.focused_window());
        overlay = build_overlay_with_state(&document, &options, [800, 600], &atlas, &mut state)
            .expect("overlay after closing confirm");
        assert!(action_rect(overlay.frame(), "confirm-yes").is_none());
        assert!(action_rect(overlay.frame(), "base").is_none());
        assert_eq!(
            UiClickResult::Consumed,
            overlay.click(&mut state, (100.0, 74.0))
        );
        let dialog_ok = action_rect(overlay.frame(), "dialog-ok").expect("dialog button");
        assert_eq!(
            UiClickResult::Action(OverlayAction::UiAction {
                id: "dialog-ok".to_string(),
                payload: None,
            }),
            overlay.click(
                &mut state,
                (
                    (dialog_ok[0] + dialog_ok[2]) * 0.5,
                    (dialog_ok[1] + dialog_ok[3]) * 0.5,
                ),
            )
        );
        assert!(overlay.escape(&mut state));
        assert!(state.is_window_closed("dialog"));

        // With no modal left the base window is interactive and closes last.
        overlay = build_overlay_with_state(&document, &options, [800, 600], &atlas, &mut state)
            .expect("overlay after closing dialog");
        let base_button = action_rect(overlay.frame(), "base").expect("base button");
        assert!(!overlay
            .frame()
            .regions
            .iter()
            .any(|region| { region.action == OverlayAction::ModalBackdrop }));
        let base_center = (
            (base_button[0] + base_button[2]) * 0.5,
            (base_button[1] + base_button[3]) * 0.5,
        );
        assert!(!overlay.scroll(&mut state, base_center, -1.0));
        assert_eq!(
            UiClickResult::Action(OverlayAction::UiAction {
                id: "base".to_string(),
                payload: None,
            }),
            overlay.click(&mut state, base_center)
        );
        assert_eq!(Some("base"), state.focused_window());
        assert!(overlay.escape(&mut state));
        assert!(state.is_window_closed("base"));
        overlay = build_overlay_with_state(&document, &options, [800, 600], &atlas, &mut state)
            .expect("overlay with all windows closed");
        assert!(overlay.frame().regions.is_empty());
        assert!(!overlay.escape(&mut state));
    }

    #[test]
    fn v1_v2_documents_keep_rendering_and_escape_semantics() {
        let atlas = atlas();
        for version in [1, 2] {
            let document: UiDocument = serde_json::from_str(&format!(
                r#"{{
                  "format":"oncraft.ui-document","version":{version},
                  "screens":[{{"id":"main","windows":[{{
                    "id":"w","title":"Legacy","anchor":"top-left","width":260,
                    "rows":[{{"type":"button","text":"Go","action":{{"id":"go"}}}}]
                  }}]}}]
                }}"#
            ))
            .expect("document");
            document.validate().expect("legacy document valid");
            let data = UiData::new();
            let options = UiFrameOptions {
                screen: "main",
                data: &data,
                cursor: None,
                marker: None,
            };
            let mut state = UiInteractionState::new();
            let overlay =
                build_overlay_with_state(&document, &options, [800, 600], &atlas, &mut state)
                    .expect("legacy overlay");
            assert!(action_rect(overlay.frame(), "go").is_some());
            // v1/v2 have no scrollable/modal/collapse behavior; Escape stays
            // with the host so selection clearing keeps working.
            assert!(!overlay.scroll(&mut state, (100.0, 70.0), -1.0));
            assert!(!overlay.escape(&mut state));
            assert!(!state.is_window_closed("w"));
            assert!(action_rect(overlay.frame(), "go").is_some());
            let snapshot = document.snapshot("main", &data).expect("snapshot");
            let json = serde_json::to_string(&snapshot).expect("snapshot json");
            assert_eq!(version, snapshot.version);
            for field in ["maxHeight", "scrollable", "collapsible", "modal", "zIndex"] {
                assert!(
                    !json.contains(field),
                    "v{version} snapshot must omit v3 field {field}: {json}"
                );
            }
        }

        // The built-in v1 selection document still builds with stateful layout.
        let document = UiDocument::selection();
        let mut state = UiInteractionState::new();
        let overlay = build_overlay_with_state(
            &document,
            &UiFrameOptions {
                screen: SELECTION_SCREEN,
                data: &UiData::new().with("title", "hero"),
                cursor: None,
                marker: None,
            },
            [1280, 720],
            &atlas,
            &mut state,
        )
        .expect("built-in selection overlay");
        assert!(!overlay.escape(&mut state));
        assert!(overlay.frame().lines.iter().any(|line| line == "hero"));
    }

    #[test]
    fn v3_validation_and_snapshot_cover_new_fields() {
        let document: UiDocument = serde_json::from_str(
            r#"{
              "format":"oncraft.ui-document","version":3,
              "screens":[{"id":"main","windows":[{
                "id":"w","title":"V3","maxHeight":120,"scrollable":true,"collapsible":true,
                "modal":true,"zIndex":3,
                "rows":[{"type":"panel","title":"P","maxHeight":80,"scrollable":true,
                  "collapsible":true,"rows":[{"type":"label","text":"x"}]}]
              }]}]
            }"#,
        )
        .expect("document");
        document.validate().expect("valid v3 document");
        let snapshot = document.snapshot("main", &UiData::new()).expect("snapshot");
        let json = serde_json::to_string(&snapshot).expect("snapshot json");
        for field in [
            "\"version\":3",
            "\"maxHeight\":120",
            "\"maxHeight\":80",
            "\"scrollable\":true",
            "\"collapsible\":true",
            "\"modal\":true",
            "\"zIndex\":3",
        ] {
            assert!(json.contains(field), "snapshot missing {field}: {json}");
        }

        let mut bad = document.clone();
        bad.screens[0].windows[0].max_height = Some(0.0);
        assert!(bad.validate().is_err());
        let mut bad = document.clone();
        bad.screens[0].windows[0].max_height = Some(4096.5);
        assert!(bad.validate().is_err());
        let mut bad: UiDocument = serde_json::from_str(
            r#"{
              "format":"oncraft.ui-document","version":3,
              "screens":[{"id":"main","windows":[{
                "id":"w","title":"V3",
                "rows":[{"type":"panel","collapsible":true,"rows":[]}]
              }]}]
            }"#,
        )
        .expect("document");
        assert!(bad.validate().is_err());
        bad.screens[0].windows[0].rows.clear();
        bad.screens[0].windows[0].rows.push(UiWidget::Panel {
            title: Some("P".to_string()),
            rows: Vec::new(),
            height: None,
            max_height: Some(2049.0),
            scrollable: false,
            collapsible: false,
        });
        assert!(bad.validate().is_err());
    }

    #[test]
    fn v3_demo_fixture_loads_and_builds_with_bindings() {
        let base = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/ui");
        let document =
            UiDocument::load(&base.join("v3-overlay-demo.json")).expect("v3 demo fixture loads");
        document.validate().expect("v3 demo fixture is valid");
        let data = UiData::new().with("owner", "hero").with("count", "7");
        let snapshot = document.snapshot("inventory", &data).expect("snapshot");
        assert_eq!(3, snapshot.version);
        assert_eq!(2, snapshot.windows.len());
        assert!(snapshot.windows[0].scrollable);
        assert!(snapshot.windows[0].collapsible);
        assert_eq!(Some(190.0), snapshot.windows[0].max_height);
        assert!(snapshot.windows[1].modal);
        assert_eq!(10, snapshot.windows[1].z_index);

        let mut state = UiInteractionState::new();
        let overlay = build_overlay_with_state(
            &document,
            &UiFrameOptions {
                screen: "inventory",
                data: &data,
                cursor: None,
                marker: None,
            },
            [1280, 720],
            &atlas(),
            &mut state,
        )
        .expect("v3 overlay builds");
        assert!(overlay
            .frame()
            .lines
            .iter()
            .any(|line| line == "Backpack - hero"));
    }

    fn normalize_ui_action_wire_json(line: &str) -> serde_json::Value {
        let mut value: serde_json::Value =
            serde_json::from_str(line.trim_end()).expect("wire JSON parses");
        value["commandId"] = serde_json::Value::String("<command-id>".to_owned());
        value
    }

    fn ui_action_wire_contract(name: &str) -> serde_json::Value {
        let base = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/ui");
        let raw = std::fs::read_to_string(base.join("action-wire-contract.json"))
            .expect("wire contract fixture reads");
        let mut value: serde_json::Value =
            serde_json::from_str(&raw).expect("wire contract fixture parses");
        let entry = value
            .get_mut(name)
            .unwrap_or_else(|| panic!("missing wire contract entry {name}"))
            .take();
        normalize_ui_action_wire_json(&entry.to_string())
    }

    #[test]
    fn refuel_demo_fixture_hit_test_produces_ui_action_wire_command() {
        let base = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/ui");
        let document = UiDocument::load(&base.join("action-refuel-demo.json"))
            .expect("refuel demo fixture loads");
        document.validate().expect("refuel demo fixture is valid");
        let data = UiData::new();
        let mut state = UiInteractionState::new();
        let overlay = build_overlay_with_state(
            &document,
            &UiFrameOptions {
                screen: "station",
                data: &data,
                cursor: None,
                marker: None,
            },
            [1280, 720],
            &atlas(),
            &mut state,
        )
        .expect("refuel overlay builds");

        let rect = action_rect(overlay.frame(), "refuel").expect("refuel action rect");
        let (x, y) = ((rect[0] + rect[2]) * 0.5, (rect[1] + rect[3]) * 0.5);
        let hit =
            oncraft_wgpu_renderer::hit_test(overlay.frame(), x, y).expect("hit refuel button");
        let (id, payload) = action_id(hit).expect("ui action");
        assert_eq!("refuel", id);
        assert_eq!(None, payload);

        let command = crate::input::ui_action_command(
            "cmd-refuel-1",
            id.to_owned(),
            payload.map(str::to_owned),
        );
        let line = oncraft_protocol::encode_command_line(&command).expect("encode ui action");
        assert!(line.contains(r#""kind":"UI_ACTION""#), "{line}");
        assert!(line.contains(r#""uiActionId":"refuel""#), "{line}");
        assert!(!line.contains("uiActionPayload"), "{line}");
        assert_eq!(
            ui_action_wire_contract("refuel"),
            normalize_ui_action_wire_json(&line)
        );
    }

    #[test]
    fn dialogue_demo_fixture_hit_test_produces_start_hub_dialogue_wire_command() {
        let base = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/ui");
        let document =
            UiDocument::load(&base.join("action-refuel-demo.json")).expect("demo fixture loads");
        document.validate().expect("demo fixture is valid");
        let data = UiData::new();
        let mut state = UiInteractionState::new();
        let overlay = build_overlay_with_state(
            &document,
            &UiFrameOptions {
                screen: "station",
                data: &data,
                cursor: None,
                marker: None,
            },
            [1280, 720],
            &atlas(),
            &mut state,
        )
        .expect("overlay builds");

        let rect = action_rect(overlay.frame(), "start-hub-dialogue")
            .expect("start-hub-dialogue action rect");
        let (x, y) = ((rect[0] + rect[2]) * 0.5, (rect[1] + rect[3]) * 0.5);
        let hit = oncraft_wgpu_renderer::hit_test(overlay.frame(), x, y)
            .expect("hit start-hub-dialogue button");
        let (id, payload) = action_id(hit).expect("ui action");
        assert_eq!("start-hub-dialogue", id);
        assert_eq!(None, payload);

        let command = crate::input::ui_action_command(
            "cmd-start-dialogue-1",
            id.to_owned(),
            payload.map(str::to_owned),
        );
        let line = oncraft_protocol::encode_command_line(&command).expect("encode ui action");
        assert!(line.contains(r#""kind":"UI_ACTION""#), "{line}");
        assert!(
            line.contains(r#""uiActionId":"start-hub-dialogue""#),
            "{line}"
        );
        assert!(!line.contains("uiActionPayload"), "{line}");
        assert_eq!(
            ui_action_wire_contract("start-hub-dialogue"),
            normalize_ui_action_wire_json(&line)
        );
    }

    #[test]
    fn dialogue_demo_fixture_hit_test_produces_close_dialogue_wire_command() {
        let base = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/ui");
        let document =
            UiDocument::load(&base.join("action-refuel-demo.json")).expect("demo fixture loads");
        document.validate().expect("demo fixture is valid");
        let data = UiData::new().with("dialogue_session_id", "session-1");
        let mut state = UiInteractionState::new();
        let overlay = build_overlay_with_state(
            &document,
            &UiFrameOptions {
                screen: "station",
                data: &data,
                cursor: None,
                marker: None,
            },
            [1280, 720],
            &atlas(),
            &mut state,
        )
        .expect("overlay builds");

        let rect =
            action_rect(overlay.frame(), "close-dialogue").expect("close-dialogue action rect");
        let (x, y) = ((rect[0] + rect[2]) * 0.5, (rect[1] + rect[3]) * 0.5);
        let hit = oncraft_wgpu_renderer::hit_test(overlay.frame(), x, y)
            .expect("hit close-dialogue button");
        let (id, payload) = action_id(hit).expect("ui action");
        assert_eq!("close-dialogue", id);
        assert_eq!(Some("session-1"), payload);

        let command = crate::input::ui_action_command(
            "cmd-close-dialogue-1",
            id.to_owned(),
            payload.map(str::to_owned),
        );
        let line = oncraft_protocol::encode_command_line(&command).expect("encode ui action");
        assert!(line.contains(r#""kind":"UI_ACTION""#), "{line}");
        assert!(line.contains(r#""uiActionId":"close-dialogue""#), "{line}");
        assert!(line.contains(r#""uiActionPayload":"session-1""#), "{line}");
        assert_eq!(
            ui_action_wire_contract("close-dialogue"),
            normalize_ui_action_wire_json(&line)
        );
    }

    #[test]
    fn dialogue_demo_fixture_hit_test_produces_choose_dialogue_wire_command() {
        let base = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/ui");
        let document =
            UiDocument::load(&base.join("action-refuel-demo.json")).expect("demo fixture loads");
        document.validate().expect("demo fixture is valid");
        let data = UiData::new().with("dialogue_session_id", "session-1");
        let mut state = UiInteractionState::new();
        let overlay = build_overlay_with_state(
            &document,
            &UiFrameOptions {
                screen: "station",
                data: &data,
                cursor: None,
                marker: None,
            },
            [1280, 720],
            &atlas(),
            &mut state,
        )
        .expect("overlay builds");

        let rect =
            action_rect(overlay.frame(), "choose-dialogue").expect("choose-dialogue action rect");
        let (x, y) = ((rect[0] + rect[2]) * 0.5, (rect[1] + rect[3]) * 0.5);
        let hit = oncraft_wgpu_renderer::hit_test(overlay.frame(), x, y)
            .expect("hit choose-dialogue button");
        let (id, payload) = action_id(hit).expect("ui action");
        assert_eq!("choose-dialogue", id);
        assert_eq!(Some("session-1|advance"), payload);

        let command = crate::input::ui_action_command(
            "cmd-choose-dialogue-1",
            id.to_owned(),
            payload.map(str::to_owned),
        );
        let line = oncraft_protocol::encode_command_line(&command).expect("encode ui action");
        assert!(line.contains(r#""kind":"UI_ACTION""#), "{line}");
        assert!(line.contains(r#""uiActionId":"choose-dialogue""#), "{line}");
        assert!(
            line.contains(r#""uiActionPayload":"session-1|advance""#),
            "{line}"
        );
        assert_eq!(
            ui_action_wire_contract("choose-dialogue"),
            normalize_ui_action_wire_json(&line)
        );
    }

    #[test]
    fn market_demo_fixture_hit_test_produces_buy_and_sell_ui_action_wire_commands() {
        let base = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/ui");
        let document =
            UiDocument::load(&base.join("action-refuel-demo.json")).expect("demo fixture loads");
        document.validate().expect("demo fixture is valid");
        let data = UiData::new().with("sell_item_id", "inst-42");
        let mut state = UiInteractionState::new();
        let overlay = build_overlay_with_state(
            &document,
            &UiFrameOptions {
                screen: "station",
                data: &data,
                cursor: None,
                marker: None,
            },
            [1280, 720],
            &atlas(),
            &mut state,
        )
        .expect("overlay builds");

        let buy_rect = action_rect(overlay.frame(), "buy-market-item").expect("buy action rect");
        let buy_center = (
            (buy_rect[0] + buy_rect[2]) * 0.5,
            (buy_rect[1] + buy_rect[3]) * 0.5,
        );
        let buy_hit = oncraft_wgpu_renderer::hit_test(overlay.frame(), buy_center.0, buy_center.1)
            .expect("hit buy button");
        let (buy_id, buy_payload) = action_id(buy_hit).expect("buy ui action");
        assert_eq!("buy-market-item", buy_id);
        assert_eq!(Some("laser_mk1|1"), buy_payload);
        let buy_line = oncraft_protocol::encode_command_line(&crate::input::ui_action_command(
            "cmd-buy-1",
            buy_id.to_owned(),
            buy_payload.map(str::to_owned),
        ))
        .expect("encode buy ui action");
        assert!(buy_line.contains(r#""kind":"UI_ACTION""#), "{buy_line}");
        assert!(
            buy_line.contains(r#""uiActionId":"buy-market-item""#),
            "{buy_line}"
        );
        assert!(
            buy_line.contains(r#""uiActionPayload":"laser_mk1|1""#),
            "{buy_line}"
        );
        assert_eq!(
            ui_action_wire_contract("buy"),
            normalize_ui_action_wire_json(&buy_line)
        );

        let sell_rect = action_rect(overlay.frame(), "sell-market-item").expect("sell action rect");
        let sell_center = (
            (sell_rect[0] + sell_rect[2]) * 0.5,
            (sell_rect[1] + sell_rect[3]) * 0.5,
        );
        let sell_hit =
            oncraft_wgpu_renderer::hit_test(overlay.frame(), sell_center.0, sell_center.1)
                .expect("hit sell button");
        let (sell_id, sell_payload) = action_id(sell_hit).expect("sell ui action");
        assert_eq!("sell-market-item", sell_id);
        assert_eq!(Some("inst-42|1"), sell_payload);
        let sell_line = oncraft_protocol::encode_command_line(&crate::input::ui_action_command(
            "cmd-sell-1",
            sell_id.to_owned(),
            sell_payload.map(str::to_owned),
        ))
        .expect("encode sell ui action");
        assert!(sell_line.contains(r#""kind":"UI_ACTION""#), "{sell_line}");
        assert!(
            sell_line.contains(r#""uiActionId":"sell-market-item""#),
            "{sell_line}"
        );
        assert!(
            sell_line.contains(r#""uiActionPayload":"inst-42|1""#),
            "{sell_line}"
        );
        assert_eq!(
            ui_action_wire_contract("sell"),
            normalize_ui_action_wire_json(&sell_line)
        );
    }
    #[test]
    fn dropdown_options_hidden_until_open_and_slider_template_is_preserved() {
        let document: UiDocument = serde_json::from_str(r#"{
          "format":"oncraft.ui-document","version":3,
          "screens":[{"id":"main","windows":[{
            "id":"w","title":"Controls","anchor":"top-left","width":360,
            "rows":[
              {"type":"slider","label":"Volume","action":{"id":"vol","payload":"set:{value}"},"min":0,"max":10,"value":2,"step":1},
              {"type":"dropdown","label":"Mode","action":{"id":"mode"},"options":["A","B"],"selected":"A"}
            ]
          }]}]
        }"#).expect("document");
        let atlas = atlas();
        let data = UiData::new();
        let options = UiFrameOptions {
            screen: "main",
            data: &data,
            cursor: None,
            marker: None,
        };
        let mut state = UiInteractionState::new();
        let overlay = build_overlay_with_state(&document, &options, [900, 700], &atlas, &mut state)
            .expect("overlay");
        let slider = overlay
            .frame()
            .regions
            .iter()
            .find_map(|r| match &r.action {
                OverlayAction::UiAction { id, payload } if id == "vol" => payload.clone(),
                _ => None,
            })
            .expect("slider payload");
        assert!(slider.starts_with("__slider__|0|10|1|"));
        assert!(slider.ends_with("|set:{value}"));

        assert!(!overlay.frame().regions.iter().any(|r| matches!(&r.action, OverlayAction::UiAction { id, payload } if id=="mode" && payload.as_deref().is_some_and(|p| p.starts_with("select:")))));
        state.toggle_dropdown("w/1");
        let overlay2 =
            build_overlay_with_state(&document, &options, [900, 700], &atlas, &mut state)
                .expect("overlay2");
        assert!(overlay2.frame().regions.iter().any(|r| matches!(&r.action, OverlayAction::UiAction { id, payload } if id=="mode" && payload.as_deref()==Some("select:w/1:1:B"))));
    }

    #[test]
    fn text_input_caret_defaults_to_end_and_clamps_after_set() {
        let mut state = UiInteractionState::new();
        state.set_text_input("k", "привет".to_string());
        assert_eq!(state.text_input("k"), Some("привет"));
        assert_eq!(
            state.text_input_caret("k"),
            TextInputCaret {
                cursor: 6,
                anchor: 6
            }
        );

        state.text_input_set_caret("k", 2, false);
        state.set_text_input("k", "hi".to_string());
        assert_eq!(
            state.text_input_caret("k"),
            TextInputCaret {
                cursor: 2,
                anchor: 2
            }
        );

        state.set_text_input("k", "a".to_string());
        assert_eq!(
            state.text_input_caret("k"),
            TextInputCaret {
                cursor: 1,
                anchor: 1
            }
        );

        state.reset();
        assert_eq!(
            state.text_input_caret("missing"),
            TextInputCaret {
                cursor: 0,
                anchor: 0
            }
        );
    }

    #[test]
    fn text_input_insert_replaces_selection_and_supports_unicode() {
        let mut state = UiInteractionState::new();
        state.set_text_input("k", "a😀b".to_string());
        assert_eq!(
            state.text_input_caret("k"),
            TextInputCaret {
                cursor: 3,
                anchor: 3
            }
        );

        state.text_input_set_caret("k", 1, false);
        state.text_input_insert("k", "Ж");
        assert_eq!(state.text_input("k"), Some("aЖ😀b"));
        assert_eq!(
            state.text_input_caret("k"),
            TextInputCaret {
                cursor: 2,
                anchor: 2
            }
        );

        state.text_input_set_caret("k", 1, false);
        state.text_input_set_caret("k", 3, true);
        assert_eq!(state.text_input_selection("k").as_deref(), Some("Ж😀"));
        state.text_input_insert("k", "!");
        assert_eq!(state.text_input("k"), Some("a!b"));
        assert_eq!(
            state.text_input_caret("k"),
            TextInputCaret {
                cursor: 2,
                anchor: 2
            }
        );
    }

    #[test]
    fn text_input_backspace_delete_home_end_and_movement() {
        let mut state = UiInteractionState::new();
        state.set_text_input("k", "abcd".to_string());

        state.text_input_backspace("k");
        assert_eq!(state.text_input("k"), Some("abc"));
        assert_eq!(
            state.text_input_caret("k"),
            TextInputCaret {
                cursor: 3,
                anchor: 3
            }
        );

        state.text_input_home("k", false);
        assert_eq!(
            state.text_input_caret("k"),
            TextInputCaret {
                cursor: 0,
                anchor: 0
            }
        );
        state.text_input_delete("k");
        assert_eq!(state.text_input("k"), Some("bc"));
        assert_eq!(
            state.text_input_caret("k"),
            TextInputCaret {
                cursor: 0,
                anchor: 0
            }
        );

        state.text_input_end("k", false);
        assert_eq!(
            state.text_input_caret("k"),
            TextInputCaret {
                cursor: 2,
                anchor: 2
            }
        );
        state.text_input_move_cursor("k", -1, false);
        assert_eq!(
            state.text_input_caret("k"),
            TextInputCaret {
                cursor: 1,
                anchor: 1
            }
        );
        state.text_input_move_cursor("k", 10, false);
        assert_eq!(
            state.text_input_caret("k"),
            TextInputCaret {
                cursor: 2,
                anchor: 2
            }
        );
        state.text_input_move_cursor("k", -10, false);
        assert_eq!(
            state.text_input_caret("k"),
            TextInputCaret {
                cursor: 0,
                anchor: 0
            }
        );
    }

    #[test]
    fn text_input_selection_movement_copy_cut_paste() {
        let mut state = UiInteractionState::new();
        state.set_text_input("k", "hello".to_string());
        state.text_input_home("k", false);
        state.text_input_move_cursor("k", 2, true);
        assert_eq!(
            state.text_input_caret("k"),
            TextInputCaret {
                cursor: 2,
                anchor: 0
            }
        );
        assert_eq!(state.text_input_selection("k").as_deref(), Some("he"));
        assert_eq!(state.text_input_copy("k").as_deref(), Some("he"));

        state.text_input_end("k", true);
        assert_eq!(state.text_input_selection("k").as_deref(), Some("hello"));
        state.text_input_home("k", false);
        state.text_input_move_cursor("k", 5, true);
        let cut = state.text_input_cut("k");
        assert_eq!(cut.as_deref(), Some("hello"));
        assert_eq!(state.text_input("k"), Some(""));
        assert_eq!(
            state.text_input_caret("k"),
            TextInputCaret {
                cursor: 0,
                anchor: 0
            }
        );

        state.text_input_paste("k", "yo");
        assert_eq!(state.text_input("k"), Some("yo"));
        assert_eq!(
            state.text_input_caret("k"),
            TextInputCaret {
                cursor: 2,
                anchor: 2
            }
        );
        state.text_input_select_all("k");
        assert_eq!(
            state.text_input_caret("k"),
            TextInputCaret {
                cursor: 2,
                anchor: 0
            }
        );
        state.text_input_paste("k", "Z");
        assert_eq!(state.text_input("k"), Some("Z"));
        assert_eq!(
            state.text_input_caret("k"),
            TextInputCaret {
                cursor: 1,
                anchor: 1
            }
        );
    }

    #[test]
    fn text_input_backspace_and_delete_with_selection_and_empty() {
        let mut state = UiInteractionState::new();
        state.text_input_backspace("missing");
        assert_eq!(
            state.text_input_caret("missing"),
            TextInputCaret {
                cursor: 0,
                anchor: 0
            }
        );
        state.text_input_delete("missing2");
        assert_eq!(
            state.text_input_caret("missing2"),
            TextInputCaret {
                cursor: 0,
                anchor: 0
            }
        );

        state.set_text_input("k", "абвг".to_string());
        state.text_input_set_caret("k", 1, false);
        state.text_input_set_caret("k", 3, true);
        state.text_input_backspace("k");
        assert_eq!(state.text_input("k"), Some("аг"));
        assert_eq!(
            state.text_input_caret("k"),
            TextInputCaret {
                cursor: 1,
                anchor: 1
            }
        );

        state.text_input_set_caret("k", 0, false);
        state.text_input_set_caret("k", 1, true);
        state.text_input_delete("k");
        assert_eq!(state.text_input("k"), Some("г"));
        assert_eq!(
            state.text_input_caret("k"),
            TextInputCaret {
                cursor: 0,
                anchor: 0
            }
        );
    }

    #[test]
    fn text_input_visible_window_keeps_caret_visible_for_long_text() {
        let atlas = atlas();
        let text = "abcdefghijklmnopqrstuvwxyz0123456789";
        let max_width = 60.0;
        let scale = 0.55;
        let total = char_count(text);

        let (start, end) = text_input_visible_window(&atlas, text, total, max_width, scale);
        assert!(start <= total);
        assert_eq!(end, total);
        assert!(atlas.measure(&slice_chars(text, start, total)) * scale <= max_width + 0.1);

        let (start2, end2) = text_input_visible_window(&atlas, text, 0, max_width, scale);
        assert_eq!(start2, 0);
        assert!(end2 > 0);
        assert!(atlas.measure(&slice_chars(text, start2, end2)) * scale <= max_width + 0.1);

        let cursor = 10;
        let (s3, e3) = text_input_visible_window(&atlas, text, cursor, max_width, scale);
        assert!(s3 <= cursor && cursor <= e3);
        let prefix = slice_chars(text, s3, cursor);
        let visible = slice_chars(text, s3, e3);
        assert!(atlas.measure(&prefix) * scale <= max_width + 0.1);
        assert!(atlas.measure(&visible) * scale <= max_width + 0.1);
    }

    #[test]
    fn text_input_visible_window_is_unicode_safe() {
        let atlas = atlas();
        let text = "Привет мир 🙂🚀 конец";
        let total = char_count(text);
        let max_width = 50.0;
        let scale = 0.55;
        for cursor in 0..=total {
            let (start, end) = text_input_visible_window(&atlas, text, cursor, max_width, scale);
            assert!(start <= cursor, "start {start} > cursor {cursor}");
            assert!(cursor <= end, "cursor {cursor} > end {end}");
            assert!(end <= total);
            let visible = slice_chars(text, start, end);
            assert_eq!(visible.chars().count(), end - start);
            let prefix = slice_chars(text, start, cursor);
            assert!(atlas.measure(&prefix) * scale <= max_width + 0.1);
            let anchor = total.saturating_sub(cursor);
            let sel_start = cursor.min(anchor).clamp(start, end);
            let sel_end = cursor.max(anchor).clamp(start, end);
            assert!(sel_start <= sel_end);
        }
    }

    #[test]
    fn text_input_click_index_maps_start_middle_end() {
        let atlas = atlas();
        let text = "abcd";
        let scale = 0.55;
        let max_width = 500.0;
        let cursor = char_count(text);

        assert_eq!(
            super::text_input_click_index(&atlas, text, cursor, max_width, scale, 0.0),
            0
        );

        let w_ab = atlas.measure("ab") * scale;
        let w_abc = atlas.measure("abc") * scale;
        let mid_ab_abc = (w_ab + w_abc) * 0.5;
        assert_eq!(
            super::text_input_click_index(&atlas, text, cursor, max_width, scale, w_ab),
            2
        );
        // Slightly before midpoint between b|c and ab|c boundaries -> closer to 2.
        assert_eq!(
            super::text_input_click_index(
                &atlas,
                text,
                cursor,
                max_width,
                scale,
                mid_ab_abc - 0.01
            ),
            2
        );

        let full_w = atlas.measure(text) * scale;
        assert_eq!(
            super::text_input_click_index(&atlas, text, cursor, max_width, scale, full_w),
            4
        );
        // Past the end clamps to the last boundary.
        assert_eq!(
            super::text_input_click_index(&atlas, text, cursor, max_width, scale, full_w + 100.0),
            4
        );
    }

    #[test]
    fn text_input_click_index_rounds_to_nearest_boundary() {
        let atlas = atlas();
        let text = "abcd";
        let scale = 0.55;
        let max_width = 500.0;
        let cursor = 0;

        let w_a = atlas.measure("a") * scale;
        let w_ab = atlas.measure("ab") * scale;
        let midpoint = (w_a + w_ab) * 0.5;
        // Exact midpoint rounds to the later boundary (deterministic).
        assert_eq!(
            super::text_input_click_index(&atlas, text, cursor, max_width, scale, midpoint),
            2
        );
        assert_eq!(
            super::text_input_click_index(&atlas, text, cursor, max_width, scale, midpoint - 0.05),
            1
        );
        assert_eq!(
            super::text_input_click_index(&atlas, text, cursor, max_width, scale, midpoint + 0.05),
            2
        );
    }

    #[test]
    fn text_input_click_index_uses_visible_window_for_long_text() {
        let atlas = atlas();
        let text = "abcdefghijklmnopqrstuvwxyz0123456789";
        let scale = 0.55;
        let max_width = 60.0;

        // Cursor at end: visible window is suffix; click at 0 maps to window start.
        let cursor_end = char_count(text);
        let (start_end, end_end) =
            super::text_input_visible_window(&atlas, text, cursor_end, max_width, scale);
        assert_eq!(end_end, cursor_end);
        assert!(start_end > 0);
        assert_eq!(
            super::text_input_click_index(&atlas, text, cursor_end, max_width, scale, 0.0),
            start_end
        );
        let visible_w_end = atlas.measure(&slice_chars(text, start_end, end_end)) * scale;
        assert_eq!(
            super::text_input_click_index(
                &atlas,
                text,
                cursor_end,
                max_width,
                scale,
                visible_w_end
            ),
            end_end
        );

        // Cursor in middle: click maps inside that window.
        let cursor_mid = 10usize;
        let (start_mid, end_mid) =
            super::text_input_visible_window(&atlas, text, cursor_mid, max_width, scale);
        assert!(start_mid <= cursor_mid && cursor_mid <= end_mid);
        let rel = atlas.measure(&slice_chars(text, start_mid, cursor_mid)) * scale;
        assert_eq!(
            super::text_input_click_index(&atlas, text, cursor_mid, max_width, scale, rel),
            cursor_mid
        );
        // Negative/NaN-ish outside values clamp to start.
        assert_eq!(
            super::text_input_click_index(&atlas, text, cursor_mid, max_width, scale, -10.0),
            start_mid
        );
    }

    #[test]
    fn text_input_click_index_is_unicode_safe() {
        let atlas = atlas();
        let text = "Привет 🙂 мир";
        let scale = 0.55;
        let max_width = 500.0;
        let total = char_count(text);

        // Click near start.
        assert_eq!(
            super::text_input_click_index(&atlas, text, 0, max_width, scale, 0.0),
            0
        );
        // Click after first Cyrillic char.
        let w_first = atlas.measure("П") * scale;
        assert_eq!(
            super::text_input_click_index(&atlas, text, 0, max_width, scale, w_first),
            1
        );
        // Click at full width selects end.
        let full_w = atlas.measure(text) * scale;
        assert_eq!(
            super::text_input_click_index(&atlas, text, total, max_width, scale, full_w),
            total
        );

        // Emoji is a single char boundary.
        let prefix = "Привет 🙂";
        let prefix_chars = char_count(prefix);
        let w_prefix = atlas.measure(prefix) * scale;
        assert_eq!(
            super::text_input_click_index(&atlas, text, total, max_width, scale, w_prefix),
            prefix_chars
        );
    }

    #[test]
    fn text_input_click_index_empty_text() {
        let atlas = atlas();
        assert_eq!(
            super::text_input_click_index(&atlas, "", 0, 200.0, 0.55, 0.0),
            0
        );
        assert_eq!(
            super::text_input_click_index(&atlas, "", 5, 200.0, 0.55, 42.0),
            0
        );
    }

    #[test]
    fn text_input_preedit_set_get_clear_and_empty_removes() {
        let mut state = UiInteractionState::new();
        assert_eq!(state.text_input_preedit("k"), None);

        state.text_input_set_preedit("k", "пр");
        assert_eq!(state.text_input_preedit("k"), Some("пр"));

        state.text_input_set_preedit("k", "");
        assert_eq!(state.text_input_preedit("k"), None);

        state.text_input_set_preedit("k", "😀");
        assert_eq!(state.text_input_preedit("k"), Some("😀"));
        state.text_input_clear_preedit("k");
        assert_eq!(state.text_input_preedit("k"), None);

        // Clearing missing key is a no-op.
        state.text_input_clear_preedit("missing");
        assert_eq!(state.text_input_preedit("missing"), None);
    }

    #[test]
    fn text_input_preedit_cleared_on_focus_change_blur_and_reset() {
        let mut state = UiInteractionState::new();
        state.set_focused_input(Some("a".to_owned()), Some("act".to_owned()));
        state.text_input_set_preedit("a", " composing ");
        assert_eq!(state.text_input_preedit("a"), Some(" composing "));

        // Same key focus keeps preedit.
        state.set_focused_input(Some("a".to_owned()), Some("act".to_owned()));
        assert_eq!(state.text_input_preedit("a"), Some(" composing "));

        // Focus change clears previous key preedit.
        state.set_focused_input(Some("b".to_owned()), Some("act".to_owned()));
        assert_eq!(state.text_input_preedit("a"), None);
        assert_eq!(state.text_input_preedit("b"), None);

        // Blur clears all preedits.
        state.text_input_set_preedit("a", "x");
        state.text_input_set_preedit("b", "y");
        state.set_focused_input(None, None);
        assert_eq!(state.text_input_preedit("a"), None);
        assert_eq!(state.text_input_preedit("b"), None);
        assert_eq!(state.focused_input(), None);

        // Reset/default clears preedits.
        state.set_focused_input(Some("a".to_owned()), Some("act".to_owned()));
        state.text_input_set_preedit("a", "z");
        state.reset();
        assert_eq!(state.text_input_preedit("a"), None);
        assert_eq!(state.focused_input(), None);

        let fresh = UiInteractionState::default();
        assert_eq!(fresh.text_input_preedit("any"), None);
    }

    #[test]
    fn text_input_display_with_preedit_composes_without_mutating_value() {
        // Middle insertion (ASCII value, Cyrillic preedit).
        let value = "hello".to_string();
        let (display, cursor) = super::text_input_display_with_preedit(&value, 2, "пр");
        assert_eq!(display, "heпрllo");
        assert_eq!(cursor, 4); // 2 + 2 chars
        assert_eq!(value, "hello");

        // End insertion.
        let value = "hi".to_string();
        let (display, cursor) = super::text_input_display_with_preedit(&value, 2, "!");
        assert_eq!(display, "hi!");
        assert_eq!(cursor, 3);
        assert_eq!(value, "hi");

        // Unicode (Cyrillic value + emoji preedit) at char boundary.
        let value = "Прив🙂т".to_string(); // chars: П р и в 🙂 т
        let total = char_count(&value);
        assert_eq!(total, 6);
        let (display, cursor) = super::text_input_display_with_preedit(&value, 4, "ё😀");
        assert_eq!(display, "Привё😀🙂т");
        assert_eq!(cursor, 6); // 4 + 2 preedit chars
                               // Stored value unchanged.
        assert_eq!(value, "Прив🙂т");
        assert_eq!(char_count(&display), total + 2);

        // Cursor clamped past end is safe.
        let value = "ab".to_string();
        let (display, cursor) = super::text_input_display_with_preedit(&value, 99, "X");
        assert_eq!(display, "abX");
        assert_eq!(cursor, 3);

        // Empty preedit behaves as no-op composition.
        let value = "тест".to_string();
        let (display, cursor) = super::text_input_display_with_preedit(&value, 2, "");
        assert_eq!(display, "тест");
        assert_eq!(cursor, 2);
    }
}
