//! Versioned, data-bound UI documents for the native overlay.
//!
//! The document is deliberately renderer-neutral: it describes windows,
//! anchors, rows and actions; [`build_overlay`] turns it into the same
//! [`OverlayFrame`] the space HUD uses. No game rule lives here and no wall
//! clock is read.
//!
//! This is the first native slice. It covers:
//!
//! - anchored, auto-height windows with a title bar;
//! - nested panels, labels, lists, separators, spacers and buttons;
//! - image widgets drawn from PNG files loaded relative to the document;
//! - `{{key}}` data bindings, including action payloads;
//! - hover tooltips and generic `ui-action` hit regions.
//!
//! Layout is intentionally simple and deterministic: a vertical row stack,
//! fixed paddings and font scales. Adaptive behavior comes from clamping the
//! window width to the viewport and anchoring it to an edge or centre.

use std::collections::BTreeMap;
use std::path::Path;

use oncraft_wgpu_renderer::overlay::{
    HitRegion, OverlayAction, OverlayFrame, OverlayImage, OverlayImageQuad,
};
use oncraft_wgpu_renderer::text::TextQuad;
use oncraft_wgpu_renderer::ui_kit::{draw_text_at, push_panel, push_quad, push_rect};
use oncraft_wgpu_renderer::GlyphAtlas;
use serde::{Deserialize, Serialize};

pub const FORMAT: &str = "oncraft.ui-document";
pub const VERSION: u32 = 2;
/// Schema versions accepted by the loader. Version 2 adds document-level themes;
/// version 1 documents keep the built-in palette.
pub const SUPPORTED_VERSIONS: &[u32] = &[1, 2];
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
#[serde(tag = "type", rename_all = "kebab-case", deny_unknown_fields)]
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
            let path = base.join(source);
            let image = load_png(source, &path)?;
            images.push(image);
        }
        Ok(Self { images })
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
        UiWidget::List { items, empty, .. } => {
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

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct UiWindowSnapshot {
    pub id: String,
    pub title: String,
    pub anchor: &'static str,
    pub width: f32,
    pub offset: [f32; 2],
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
        UiWidget::List { items, .. } => UiWidgetSnapshot {
            kind: "list",
            items: items.iter().map(|item| bind(item, data)).collect(),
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
        UiWidget::Panel { title, rows, .. } => UiWidgetSnapshot {
            kind: "panel",
            text: title.as_ref().map(|title| bind(title, data)),
            rows: rows
                .iter()
                .filter_map(|row| widget_snapshot(row, data, depth + 1))
                .collect(),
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

/// Build the final overlay frame for one screen.
pub fn build_overlay(
    document: &UiDocument,
    options: &UiFrameOptions<'_>,
    size: [u32; 2],
    atlas: &GlyphAtlas,
) -> Result<OverlayFrame, UiDocumentError> {
    let screen = document.screen(options.screen).ok_or_else(|| {
        UiDocumentError::Invalid(format!("screen '{}' is not present", options.screen))
    })?;
    let theme = document.palette_for(screen)?;
    let width = size[0].max(1) as f32;
    let height = size[1].max(1) as f32;
    let mut frame = OverlayFrame::default();
    if let Some(marker) = options.marker {
        push_marker(&mut frame, width, height, marker);
    }
    let mut anchors = AnchorCursor::default();
    for window in &screen.windows {
        let window_width = window
            .width
            .clamp(180.0, 720.0)
            .min((width - MARGIN * 2.0).max(180.0));
        let content_height = measure_rows(&window.rows, window_width, atlas);
        let window_height = TITLE_HEIGHT + content_height + PADDING;
        let (x, y) = anchors.position(
            window.anchor,
            width,
            height,
            window_width,
            window_height,
            window.offset,
        );
        let rows = RowLayout {
            x: x + PADDING,
            width: window_width - PADDING * 2.0,
            width_screen: width,
            height_screen: height,
            atlas,
            data: options.data,
            cursor: options.cursor,
            frame: &mut frame,
            theme,
        };
        rows.window(
            window,
            x,
            y,
            window_width,
            window_height,
            &window.title,
            &window.rows,
        );
    }
    Ok(frame)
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

fn measure_rows(rows: &[UiWidget], width: f32, atlas: &GlyphAtlas) -> f32 {
    let mut height = 0.0;
    for row in rows {
        height += row_height(row, width, atlas);
    }
    height
}

fn row_height(widget: &UiWidget, width: f32, atlas: &GlyphAtlas) -> f32 {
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
        UiWidget::Separator => SEPARATOR_HEIGHT,
        UiWidget::Spacer { height } => *height,
        UiWidget::Image { height, .. } => height + ROW_GAP,
        UiWidget::Panel {
            title,
            rows,
            height,
        } => {
            let inner = measure_rows(rows, width - PADDING * 2.0, atlas);
            height.unwrap_or(inner + if title.is_some() { 26.0 } else { 0.0 } + PADDING) + ROW_GAP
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
    atlas: &'a GlyphAtlas,
    data: &'a UiData,
    cursor: Option<(f32, f32)>,
    frame: &'a mut OverlayFrame,
    theme: UiPalette,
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
        raw_title: &str,
        rows: &[UiWidget],
    ) {
        let title = bind(raw_title, self.data);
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
        let mut cursor_y = y + TITLE_HEIGHT + ROW_GAP;
        for row in rows {
            cursor_y = self.widget(row, cursor_y, self.x, self.width, 0);
        }
        // The window background consumes clicks that miss an interactive row.
        self.frame.regions.push(HitRegion {
            rect: [x, y, x + width, y + height],
            action: OverlayAction::UiAction {
                id: "ui-panel".to_string(),
                payload: Some(window.id.clone()),
            },
        });
    }

    #[allow(clippy::too_many_arguments)]
    fn widget(&mut self, widget: &UiWidget, y: f32, x: f32, width: f32, depth: usize) -> f32 {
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
                    draw_text_at(
                        self.frame,
                        self.atlas,
                        &fit_text(self.atlas, &line, width, scale),
                        x,
                        row_y,
                        scale,
                        color,
                        self.width_screen,
                        self.height_screen,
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
                let hovered = self.cursor.is_some_and(|cursor| contains(rect, cursor));
                push_rect(
                    self.frame,
                    self.width_screen,
                    self.height_screen,
                    rect,
                    if hovered {
                        self.theme.accent
                    } else {
                        self.theme.raised
                    },
                );
                draw_text_at(
                    self.frame,
                    self.atlas,
                    &fit_text(self.atlas, &text, width - 16.0, 0.6),
                    x + 8.0,
                    y + 6.0,
                    0.6,
                    self.theme.ink,
                    self.width_screen,
                    self.height_screen,
                );
                self.frame.regions.push(HitRegion {
                    rect,
                    action: OverlayAction::UiAction {
                        id: action.id.clone(),
                        payload: action
                            .payload
                            .as_ref()
                            .map(|payload| bind(payload, self.data)),
                    },
                });
                if let Some(tooltip) = tooltip {
                    self.tooltip(tooltip, rect);
                }
                y + BUTTON_HEIGHT + ROW_GAP
            }
            UiWidget::List {
                items,
                empty,
                max_rows,
            } => {
                let mut row_y = y;
                let max = max_rows.unwrap_or(MAX_ROWS).min(MAX_ROWS);
                let mut shown = 0usize;
                for item in items {
                    let item = bind(item, self.data);
                    if item.trim().is_empty() {
                        continue;
                    }
                    if shown >= max {
                        break;
                    }
                    draw_text_at(
                        self.frame,
                        self.atlas,
                        &fit_text(self.atlas, &format!("• {item}"), width, 0.6),
                        x,
                        row_y,
                        0.6,
                        self.theme.ink,
                        self.width_screen,
                        self.height_screen,
                    );
                    row_y += LABEL_HEIGHT;
                    shown += 1;
                }
                if shown == 0 {
                    if let Some(empty) = empty {
                        let empty = bind(empty, self.data);
                        draw_text_at(
                            self.frame,
                            self.atlas,
                            &fit_text(self.atlas, &empty, width, 0.6),
                            x,
                            row_y,
                            0.6,
                            self.theme.muted,
                            self.width_screen,
                            self.height_screen,
                        );
                        row_y += LABEL_HEIGHT;
                    }
                } else if shown < items.len() {
                    let more = items.len() - shown;
                    draw_text_at(
                        self.frame,
                        self.atlas,
                        &format!("+{more} more"),
                        x,
                        row_y,
                        0.55,
                        self.theme.muted,
                        self.width_screen,
                        self.height_screen,
                    );
                    row_y += LABEL_HEIGHT;
                    self.frame.truncated = true;
                }
                row_y + ROW_GAP
            }
            UiWidget::Separator => {
                push_rect(
                    self.frame,
                    self.width_screen,
                    self.height_screen,
                    [x, y + 4.0, x + width, y + 5.0],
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
                push_panel(
                    self.frame,
                    self.width_screen,
                    self.height_screen,
                    rect,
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
                let mut vertices = Vec::with_capacity(6);
                push_quad(
                    &mut vertices,
                    TextQuad {
                        x: x + 1.0,
                        y: y + 1.0,
                        width: (width - 2.0).max(1.0),
                        height: (*height - 2.0).max(1.0),
                        u0: 0.0,
                        v0: 0.0,
                        u1: 1.0,
                        v1: 1.0,
                    },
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
                draw_text_at(
                    self.frame,
                    self.atlas,
                    &fit_text(self.atlas, label, width - 16.0, 0.6),
                    x + 8.0,
                    y + height * 0.5 - 8.0,
                    0.6,
                    self.theme.muted,
                    self.width_screen,
                    self.height_screen,
                );
                if let Some(action) = action {
                    self.frame.regions.push(HitRegion {
                        rect,
                        action: OverlayAction::UiAction {
                            id: action.id.clone(),
                            payload: action
                                .payload
                                .as_ref()
                                .map(|payload| bind(payload, self.data)),
                        },
                    });
                }
                if let Some(tooltip) = tooltip {
                    self.tooltip(tooltip, rect);
                }
                y + height + ROW_GAP
            }
            UiWidget::Panel {
                title,
                rows,
                height,
            } => {
                let inner = measure_rows(rows, width - PADDING * 2.0, self.atlas);
                let panel_height =
                    height.unwrap_or(inner + if title.is_some() { 26.0 } else { 0.0 } + PADDING);
                let rect = [x, y, x + width, y + panel_height];
                push_panel(
                    self.frame,
                    self.width_screen,
                    self.height_screen,
                    rect,
                    self.theme.raised,
                    self.theme.line,
                );
                let mut inner_y = y + 8.0;
                if let Some(title) = title {
                    let title = bind(title, self.data);
                    draw_text_at(
                        self.frame,
                        self.atlas,
                        &fit_text(self.atlas, &title, width - PADDING * 2.0, 0.6),
                        x + PADDING,
                        inner_y,
                        0.6,
                        self.theme.ink,
                        self.width_screen,
                        self.height_screen,
                    );
                    inner_y += 20.0;
                }
                let mut nested = RowLayout {
                    x: x + PADDING,
                    width: width - PADDING * 2.0,
                    width_screen: self.width_screen,
                    height_screen: self.height_screen,
                    atlas: self.atlas,
                    data: self.data,
                    cursor: self.cursor,
                    frame: self.frame,
                    theme: self.theme,
                };
                for row in rows {
                    inner_y = nested.widget(row, inner_y, nested.x, nested.width, depth + 1);
                }
                y + panel_height + ROW_GAP
            }
        }
    }

    fn tooltip(&mut self, tooltip: &str, anchor: [f32; 4]) {
        let Some(cursor) = self.cursor else {
            return;
        };
        if !contains(anchor, cursor) {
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
        let mut document = UiDocument::selection();
        document.version = 3;
        assert!(document.validate().is_err());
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
}
