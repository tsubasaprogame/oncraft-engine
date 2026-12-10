//! Загрузка OCM1-моделей и PNG-текстур для планет.
//!
//! OCM1 — формат, который `tools/import_glb.py` готовит для LWJGL-эталона:
//! заголовок `OCM1`, число примитивов, затем для каждого примитива
//! `vertexCount`/`indexCount`, вершины по 8 float (позиция, нормаль, UV)
//! и абсолютные `u32`-индексы. Здесь нет GLB-парсера: рантайм читает уже
//! проверенный пакет, как это делает Kotlin-клиент.

use std::path::Path;
use std::sync::Arc;

use crate::scene::Vertex;

/// Разобранная геометрия модели.
#[derive(Debug, Clone, PartialEq)]
pub struct ModelAsset {
    pub vertices: Vec<Vertex>,
    pub indices: Vec<u32>,
}

/// Разобранная RGBA8-текстура.
#[derive(Debug, Clone, PartialEq)]
pub struct TextureAsset {
    pub width: u32,
    pub height: u32,
    pub rgba: Vec<u8>,
}

/// Всё, что нужно для текстурированной планеты.
#[derive(Debug, Clone, PartialEq)]
pub struct EarthAsset {
    pub model: ModelAsset,
    pub base: TextureAsset,
    pub night: TextureAsset,
}

const OCM1_MAGIC: &[u8; 4] = b"OCM1";
const VERTEX_FLOATS: usize = 8;

fn read_u32(bytes: &[u8], offset: &mut usize) -> Result<u32, String> {
    let end = offset.checked_add(4).ok_or("OCM1 offset overflow")?;
    let slice = bytes
        .get(*offset..end)
        .ok_or_else(|| format!("OCM1 truncated at {offset}"))?;
    *offset = end;
    Ok(u32::from_le_bytes(
        slice.try_into().expect("four bytes checked above"),
    ))
}

/// Разобрать `geometry.bin`.
pub fn load_ocm1(bytes: &[u8]) -> Result<ModelAsset, String> {
    if bytes.len() < 8 || &bytes[..4] != OCM1_MAGIC {
        return Err("OCM1 magic missing".to_string());
    }
    let mut offset = 4;
    let primitive_count = read_u32(bytes, &mut offset)? as usize;
    let mut vertices = Vec::new();
    let mut indices = Vec::new();

    for _ in 0..primitive_count {
        let vertex_count = read_u32(bytes, &mut offset)? as usize;
        let index_count = read_u32(bytes, &mut offset)? as usize;
        let vertex_bytes = vertex_count
            .checked_mul(VERTEX_FLOATS * 4)
            .ok_or("OCM1 vertex size overflow")?;
        let vertex_end = offset
            .checked_add(vertex_bytes)
            .ok_or("OCM1 vertex offset overflow")?;
        let data = bytes
            .get(offset..vertex_end)
            .ok_or_else(|| format!("OCM1 truncated vertices at {offset}"))?;
        let base = vertices.len() as u32;
        let (chunks, _) = data.as_chunks::<{ VERTEX_FLOATS * 4 }>();
        for chunk in chunks {
            let mut values = [0.0f32; VERTEX_FLOATS];
            for (index, value) in values.iter_mut().enumerate() {
                *value = f32::from_le_bytes(
                    chunk[index * 4..index * 4 + 4]
                        .try_into()
                        .expect("chunk is exactly eight floats"),
                );
            }
            vertices.push(Vertex {
                position: [values[0], values[1], values[2]],
                normal: [values[3], values[4], values[5]],
                uv: [values[6], values[7]],
            });
        }
        offset = vertex_end;

        let index_bytes = index_count
            .checked_mul(4)
            .ok_or("OCM1 index size overflow")?;
        let index_end = offset
            .checked_add(index_bytes)
            .ok_or("OCM1 index offset overflow")?;
        let data = bytes
            .get(offset..index_end)
            .ok_or_else(|| format!("OCM1 truncated indices at {offset}"))?;
        let (chunks, _) = data.as_chunks::<4>();
        for chunk in chunks {
            indices.push(u32::from_le_bytes(*chunk) + base);
        }
        offset = index_end;
    }

    if vertices.is_empty() || indices.is_empty() {
        return Err("OCM1 has no geometry".to_string());
    }
    Ok(ModelAsset { vertices, indices })
}

/// Разобрать PNG в RGBA8.
pub fn load_png(bytes: &[u8]) -> Result<TextureAsset, String> {
    let decoder = png::Decoder::new(std::io::Cursor::new(bytes));
    let mut reader = decoder
        .read_info()
        .map_err(|error| format!("PNG header: {error}"))?;
    let mut buffer = vec![0u8; reader.output_buffer_size()];
    let info = reader
        .next_frame(&mut buffer)
        .map_err(|error| format!("PNG data: {error}"))?;
    if info.color_type != png::ColorType::Rgba || info.bit_depth != png::BitDepth::Eight {
        return Err(format!(
            "PNG must be RGBA8, got {:?} {:?}",
            info.color_type, info.bit_depth
        ));
    }
    buffer.truncate(info.buffer_size());
    Ok(TextureAsset {
        width: info.width,
        height: info.height,
        rgba: buffer,
    })
}

/// Прочитать пакет `habitable` из каталога моделей.
pub fn load_earth(models_dir: &Path) -> Result<EarthAsset, String> {
    let directory = models_dir.join("habitable");
    let read = |name: &str| {
        std::fs::read(directory.join(name)).map_err(|error| format!("{name}: {error}"))
    };
    let model = load_ocm1(&read("geometry.bin")?)?;
    let base = load_png(&read("basecolor-0.png")?)?;
    let night = load_png(&read("night.png")?)?;
    Ok(EarthAsset { model, base, night })
}

/// Пути, где лаунчер ищет модели при запуске из корня репозитория.
pub fn default_models_dir() -> Option<std::path::PathBuf> {
    [
        std::path::PathBuf::from("render-lwjgl/src/main/resources/models"),
        std::path::PathBuf::from("../render-lwjgl/src/main/resources/models"),
    ]
    .into_iter()
    .find(|path| path.is_dir())
}

/// Имена PNG-атласов слоистого неба в порядке слотов шейдера:
/// far-haze, main-emission, dust, near-filaments, galaxy.
pub const SKY_TEXTURE_FILES: [&str; 5] = [
    "far-haze.png",
    "main-emission.png",
    "dust.png",
    "near-filaments.png",
    "galaxy.png",
];

/// Пути к атласам слоистого неба LWJGL относительно корня репозитория.
pub fn default_layered_sky_dir() -> Option<std::path::PathBuf> {
    [
        std::path::PathBuf::from("render-lwjgl/src/main/resources/render/layered"),
        std::path::PathBuf::from("../render-lwjgl/src/main/resources/render/layered"),
    ]
    .into_iter()
    .find(|path| path.is_dir())
}

/// Прочитать атласы неба. Отсутствующий файл возвращает `None` в своём слоте:
/// шейдер продолжит работать на плейсхолдере.
pub fn load_layered_sky(directory: &Path) -> [Option<TextureAsset>; SKY_TEXTURE_FILES.len()] {
    SKY_TEXTURE_FILES.map(|name| {
        let bytes = std::fs::read(directory.join(name)).ok()?;
        match load_png(&bytes) {
            Ok(asset) => Some(asset),
            Err(error) => {
                eprintln!("sky texture {name} unreadable: {error}");
                None
            }
        }
    })
}

/// Сколько уровней мип-цепи у текстуры.
pub fn mip_level_count(width: u32, height: u32) -> u32 {
    32 - width.max(height).max(1).leading_zeros()
}

/// Построить мип-цепь box-фильтром 2×2 — аналог `glGenerateMipmap` на
/// GL_RGBA8. Эталон сэмплирует атласы через `textureGrad`, поэтому без
/// мипов звёзды и дальняя дымка алиасят.
pub fn generate_mip_chain(asset: &TextureAsset) -> Vec<TextureAsset> {
    let mut levels = vec![asset.clone()];
    let (mut width, mut height) = (asset.width, asset.height);
    while width > 1 || height > 1 {
        let next_width = (width / 2).max(1);
        let next_height = (height / 2).max(1);
        let source = levels.last().expect("chain always starts with level zero");
        let mut rgba = Vec::with_capacity((next_width * next_height * 4) as usize);
        for y in 0..next_height {
            for x in 0..next_width {
                let mut sum = [0u32; 4];
                let mut count = 0u32;
                for offset_y in 0..2 {
                    for offset_x in 0..2 {
                        let source_x = (x * 2 + offset_x).min(width - 1);
                        let source_y = (y * 2 + offset_y).min(height - 1);
                        let index = ((source_y * width + source_x) * 4) as usize;
                        for channel in 0..4 {
                            sum[channel] += source.rgba[index + channel] as u32;
                        }
                        count += 1;
                    }
                }
                for channel_sum in sum {
                    rgba.push(((channel_sum + count / 2) / count) as u8);
                }
            }
        }
        levels.push(TextureAsset {
            width: next_width,
            height: next_height,
            rgba,
        });
        width = next_width;
        height = next_height;
    }
    levels
}

/// Обёртка для кэша загруженного пакета.
pub type SharedEarth = Arc<EarthAsset>;

#[cfg(test)]
mod tests {
    use super::*;

    fn asset_path(name: &str) -> std::path::PathBuf {
        std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../../../render-lwjgl/src/main/resources/models/habitable")
            .join(name)
    }

    /// Reads a private game-content asset, or returns `None` when the export
    /// does not include it. The public engine repository intentionally omits
    /// these model files, so the tests must skip instead of failing.
    fn read_private_asset(name: &str) -> Option<Vec<u8>> {
        let path = asset_path(name);
        if !path.is_file() {
            eprintln!("skipping: private asset is not present: {}", path.display());
            return None;
        }
        Some(std::fs::read(&path).expect("private asset must be readable"))
    }

    #[test]
    fn real_ocm1_geometry_matches_the_manifest() {
        let Some(bytes) = read_private_asset("geometry.bin") else {
            return;
        };
        let model = load_ocm1(&bytes).unwrap();
        assert_eq!(37_940, model.vertices.len());
        assert_eq!(218_880, model.indices.len());
        assert!(model
            .indices
            .iter()
            .all(|index| (*index as usize) < model.vertices.len()));
        let first = &model.vertices[0];
        assert!(first.position.iter().all(|value| value.is_finite()));
        assert!(first.normal.iter().all(|value| value.is_finite()));
        assert!((0.0..=1.0).contains(&first.uv[0]));
    }

    #[test]
    fn real_textures_are_rgba8() {
        let Some(base_bytes) = read_private_asset("basecolor-0.png") else {
            return;
        };
        let Some(night_bytes) = read_private_asset("night.png") else {
            return;
        };
        let base = load_png(&base_bytes).unwrap();
        assert_eq!((2048, 2048), (base.width, base.height));
        assert_eq!(2048 * 2048 * 4, base.rgba.len());
        let night = load_png(&night_bytes).unwrap();
        assert_eq!((1024, 512), (night.width, night.height));
    }

    #[test]
    fn malformed_ocm1_is_rejected_instead_of_panicking() {
        assert!(load_ocm1(b"").is_err());
        assert!(load_ocm1(b"NOPE").is_err());
        let mut bytes = Vec::new();
        bytes.extend_from_slice(b"OCM1");
        bytes.extend_from_slice(&1u32.to_le_bytes());
        bytes.extend_from_slice(&100u32.to_le_bytes());
        bytes.extend_from_slice(&100u32.to_le_bytes());
        assert!(load_ocm1(&bytes).is_err());
    }

    #[test]
    fn earth_mesh_is_a_unit_sphere() {
        let models = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../../../render-lwjgl/src/main/resources/models");
        if !models.is_dir() {
            return;
        }
        let earth = load_earth(&models).unwrap();
        let max_radius = earth
            .model
            .vertices
            .iter()
            .map(|vertex| {
                let [x, y, z] = vertex.position;
                (x * x + y * y + z * z).sqrt()
            })
            .fold(0.0f32, f32::max);
        assert!(
            (max_radius - 1.0).abs() < 0.01,
            "earth mesh radius {max_radius}; instance radius must stay in world units"
        );
    }

    #[test]
    fn load_earth_reads_the_reference_package() {
        let models = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../../../render-lwjgl/src/main/resources/models");
        if !models.is_dir() {
            return;
        }
        let earth = load_earth(&models).unwrap();
        assert_eq!(37_940, earth.model.vertices.len());
        assert_eq!(2048, earth.base.width);
        assert_eq!(1024, earth.night.width);
    }

    #[test]
    fn mip_count_matches_power_of_two_atlases() {
        assert_eq!(1, mip_level_count(1, 1));
        assert_eq!(12, mip_level_count(2048, 1024));
        assert_eq!(11, mip_level_count(1024, 1024));
    }

    #[test]
    fn mip_chain_averages_two_by_two_blocks() {
        let asset = TextureAsset {
            width: 2,
            height: 2,
            rgba: vec![
                0, 0, 0, 255, 100, 100, 100, 255, // верхний ряд
                200, 200, 200, 255, 40, 40, 40, 255, // нижний ряд
            ],
        };
        let levels = generate_mip_chain(&asset);
        assert_eq!(2, levels.len());
        assert_eq!((1, 1), (levels[1].width, levels[1].height));
        // (0 + 100 + 200 + 40) / 4 = 85
        assert_eq!(&[85, 85, 85, 255], levels[1].rgba.as_slice());
    }

    #[test]
    fn layered_sky_atlases_are_rgba8() {
        let Some(directory) = default_layered_sky_dir() else {
            return;
        };
        let textures = load_layered_sky(&directory);
        for (name, texture) in SKY_TEXTURE_FILES.iter().zip(textures) {
            let texture = texture.unwrap_or_else(|| panic!("{name} must decode"));
            assert_eq!(
                texture.width * texture.height * 4,
                texture.rgba.len() as u32
            );
        }
    }
}
