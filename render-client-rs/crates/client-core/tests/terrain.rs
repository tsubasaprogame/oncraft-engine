//! Terrain core: билинейная выборка, нормали, границы чанков, LOD,
//! юбки и детерминизм мешей — всё без GPU.

use glam::Vec3;
use oncraft_client_core::{
    screen_error_pixels, Heightmap, LodCamera, SplatWeights, Terrain, TerrainChunk, TerrainConfig,
    TerrainError, SPLAT_GRASS, SPLAT_ROCK, SPLAT_SAND, SPLAT_SNOW,
};

fn test_config() -> TerrainConfig {
    TerrainConfig::new(1024.0, 4, 4, 100.0, 4).unwrap()
}

fn wave_heightmap(samples: u32) -> Heightmap {
    Heightmap::from_fn(samples, samples, |x, z| {
        0.5 + 0.2 * ((x as f32 * 0.31).sin() + (z as f32 * 0.23).cos())
    })
    .unwrap()
}

/// Камера ровно на расстоянии `distance` от AABB чанка: по X за границей,
/// по Y на верхней границе, по Z в центре.
fn camera_at_distance(chunk: &TerrainChunk, config: &TerrainConfig, distance: f32) -> LodCamera {
    let bounds = chunk.bounds(config).unwrap();
    LodCamera::new(Vec3::new(
        bounds.max_x + distance,
        bounds.max_y,
        (bounds.min_z + bounds.max_z) * 0.5,
    ))
}

#[test]
fn bilinear_sampling_hits_corners_center_and_bounds() {
    let map = Heightmap::new(2, 2, vec![0.0, 1.0, 2.0, 4.0]).unwrap();

    assert!((map.sample_normalized(0.0, 0.0) - 0.0).abs() < 1e-6);
    assert!((map.sample_normalized(1.0, 0.0) - 1.0).abs() < 1e-6);
    assert!((map.sample_normalized(0.0, 1.0) - 2.0).abs() < 1e-6);
    assert!((map.sample_normalized(1.0, 1.0) - 4.0).abs() < 1e-6);
    assert!((map.sample_normalized(0.5, 0.5) - 1.75).abs() < 1e-6);

    assert_eq!(map.sample_world(-100.0, -100.0, 200.0), Some(0.0));
    assert_eq!(map.sample_world(100.0, -100.0, 200.0), Some(1.0));
    assert_eq!(map.sample_world(-100.0, 100.0, 200.0), Some(2.0));
    assert_eq!(map.sample_world(100.0, 100.0, 200.0), Some(4.0));
    assert!((map.sample_world(0.0, 0.0, 200.0).unwrap() - 1.75).abs() < 1e-6);

    assert_eq!(map.sample_world(100.2, 0.0, 200.0), None);
    assert_eq!(map.sample_world(0.0, -100.2, 200.0), None);
    assert_eq!(map.sample_world(f32::NAN, 0.0, 200.0), None);
    assert_eq!(map.sample_world(0.0, 0.0, 0.0), None);
    assert_eq!(map.get(2, 0), None);
    assert_eq!(map.get(0, 2), None);
}

#[test]
fn invalid_heightmaps_are_rejected_without_panics() {
    assert!(matches!(
        Heightmap::new(0, 1, Vec::new()),
        Err(TerrainError::EmptyHeightmap)
    ));
    assert!(matches!(
        Heightmap::new(2, 2, vec![0.0, 1.0, 2.0]),
        Err(TerrainError::SampleCountMismatch {
            expected: 4,
            actual: 3
        })
    ));
    assert!(matches!(
        Heightmap::new(2, 2, vec![0.0, 1.0, 2.0, f32::NAN]),
        Err(TerrainError::NonFiniteSample { index: 3 })
    ));
    assert!(matches!(
        Heightmap::new(1, 1, vec![f32::INFINITY]),
        Err(TerrainError::NonFiniteSample { index: 0 })
    ));

    let mut map = Heightmap::flat(2, 2, 0.25).unwrap();
    assert!(matches!(
        map.set(2, 0, 1.0),
        Err(TerrainError::SampleIndexOutOfBounds { x: 2, z: 0 })
    ));
    assert!(matches!(
        map.set(0, 0, f32::NAN),
        Err(TerrainError::NonFiniteSample { index: 0 })
    ));
    map.set(0, 0, 0.5).unwrap();
    assert_eq!(map.height_range(), (0.25, 0.5));
}

#[test]
fn normal_from_central_differences_turns_up_the_slope() {
    // Высота растёт по +X: 0.1 нормированного сэмпла на шаг 25 м при
    // height_scale=100 даёт dh/dx=0.4.
    let map = Heightmap::from_fn(5, 5, |x, _| x as f32 * 0.1).unwrap();
    let normal = map.normal_world(0.0, 0.0, 100.0, 100.0).unwrap();
    let expected = Vec3::new(-0.4, 1.0, 0.0).normalize();

    assert!(
        (normal - expected).length() < 1e-5,
        "normal {normal:?} != {expected:?}"
    );
    assert!(normal.y > 0.0);
    assert!(normal.x < 0.0);
    assert!(normal.z.abs() < 1e-6);

    let flat = Heightmap::flat(5, 5, 0.5).unwrap();
    let flat_normal = flat.normal_world(0.0, 0.0, 100.0, 100.0).unwrap();
    assert!((flat_normal - Vec3::Y).length() < 1e-6);
    assert_eq!(flat.normal_world(1000.0, 0.0, 100.0, 100.0), None);
}

#[test]
fn chunk_bounds_cover_the_world_and_reject_bad_indices() {
    let config = TerrainConfig::new(1024.0, 8, 8, 100.0, 4).unwrap();

    let first = TerrainChunk::new(0, 0).bounds(&config).unwrap();
    assert!((first.min_x + 512.0).abs() < 1e-4);
    assert!((first.max_x + 384.0).abs() < 1e-4);
    assert!((first.min_z + 512.0).abs() < 1e-4);
    assert!((first.max_z + 384.0).abs() < 1e-4);
    assert_eq!(first.min_y, 0.0);
    assert_eq!(first.max_y, 100.0);
    assert!(first.contains_xz(-400.0, -400.0));
    assert!(!first.contains_xz(0.0, 0.0));

    let last = TerrainChunk::new(7, 7).bounds(&config).unwrap();
    assert!((last.max_x - 512.0).abs() < 1e-4);
    assert!((last.max_z - 512.0).abs() < 1e-4);
    assert!((last.center().x - 448.0).abs() < 1e-4);
    assert!((last.center().z - 448.0).abs() < 1e-4);

    let center = TerrainChunk::new(1, 1).bounds(&config).unwrap();
    assert!((center.center().x + 320.0).abs() < 1e-4);
    assert!((center.center().z + 320.0).abs() < 1e-4);
    assert_eq!(center.center().y, 50.0);
    assert_eq!(TerrainChunk::new(8, 0).bounds(&config), None);
    assert_eq!(TerrainChunk::new(0, 8).center(&config), None);

    let distance = first.distance_to(Vec3::ZERO);
    assert!((distance - 384.0 * 2.0f32.sqrt()).abs() < 1e-3);
}

#[test]
fn lod_grows_monotonically_with_distance_and_matches_screen_error_budget() {
    let mut config = TerrainConfig::new(4096.0, 4, 4, 100.0, 4).unwrap();
    config.lod_distances_meters = vec![100.0, 200.0, 400.0];
    config.lod_hysteresis = 0.1;
    let chunk = TerrainChunk::new(0, 0);

    let distances = [
        0.0, 50.0, 99.0, 100.0, 101.0, 150.0, 199.0, 200.0, 201.0, 300.0, 399.0, 400.0, 401.0,
        1000.0,
    ];
    let expected = [0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3];

    let mut previous = 0;
    for (distance, expected_lod) in distances.iter().copied().zip(expected) {
        let camera = camera_at_distance(&chunk, &config, distance);
        let lod = chunk.select_lod(&config, &camera, None).unwrap();
        assert_eq!(lod, expected_lod, "distance {distance}");
        assert!(lod >= previous, "LOD must not jump finer with distance");
        assert_eq!(
            Some(lod),
            chunk.select_lod(&config, &camera, None),
            "selection must be deterministic"
        );
        previous = lod;
    }

    let camera = LodCamera::default();
    let default_config = TerrainConfig::default();
    let error = screen_error_pixels(
        &default_config,
        0,
        default_config.lod_distances_meters[0],
        &camera,
    );
    assert!(
        (error - default_config.lod_screen_error_pixels).abs() < 1e-3,
        "LOD distance must correspond to the configured pixel budget: {error}"
    );
}

#[test]
fn lod_hysteresis_prevents_popping_at_thresholds() {
    let mut config = TerrainConfig::new(4096.0, 4, 4, 100.0, 4).unwrap();
    config.lod_distances_meters = vec![100.0, 200.0, 400.0];
    config.lod_hysteresis = 0.1;
    let chunk = TerrainChunk::new(0, 0);

    // Чуть выше порога 100, но внутри полосы 100..110.
    let inside_band = camera_at_distance(&chunk, &config, 105.0);
    assert_eq!(chunk.select_lod(&config, &inside_band, Some(0)), Some(0));
    assert_eq!(chunk.select_lod(&config, &inside_band, Some(1)), Some(1));

    // Выше 110 — можно уходить на грубый LOD.
    let beyond_band = camera_at_distance(&chunk, &config, 111.0);
    assert_eq!(chunk.select_lod(&config, &beyond_band, Some(0)), Some(1));

    // Спуск с LOD 1 требует уйти ниже 90.
    let inside_low_band = camera_at_distance(&chunk, &config, 89.0);
    assert_eq!(
        chunk.select_lod(&config, &inside_low_band, Some(1)),
        Some(0)
    );
    let still_inside_low_band = camera_at_distance(&chunk, &config, 95.0);
    assert_eq!(
        chunk.select_lod(&config, &still_inside_low_band, Some(1)),
        Some(1)
    );

    // Между 180 и 200 LOD 2 не опускается до 1: гистерезис работает и вниз.
    let third_band = camera_at_distance(&chunk, &config, 185.0);
    assert_eq!(chunk.select_lod(&config, &third_band, Some(2)), Some(2));
    assert_eq!(chunk.select_lod(&config, &third_band, Some(1)), Some(1));
}

#[test]
fn index_and_vertex_counts_follow_the_lod_grid() {
    let mut config = TerrainConfig::new(4096.0, 4, 4, 100.0, 4).unwrap();
    config.base_segments = 8;
    let map = Heightmap::flat(9, 9, 0.5).unwrap();
    let chunk = TerrainChunk::new(1, 2);

    assert_eq!(config.lod_segments(0), 8);
    assert_eq!(config.lod_segments(1), 4);
    assert_eq!(config.lod_segments(2), 2);
    assert_eq!(config.lod_segments(3), 1);

    for lod in 0..config.max_lod_levels {
        let n = config.lod_segments(lod) as usize;
        let mesh = chunk.mesh(&config, &map, lod).unwrap();

        assert_eq!(mesh.lod, lod);
        assert_eq!(mesh.segments, n as u32);
        assert_eq!(mesh.top_vertex_count, (n + 1) * (n + 1));
        assert_eq!(mesh.skirt_vertex_count(), 4 * n);
        assert_eq!(mesh.vertex_count(), (n + 1) * (n + 1) + 4 * n);
        assert_eq!(mesh.top_index_count, 6 * n * n);
        assert_eq!(mesh.indices.len(), 6 * n * n + 24 * n);
        assert_eq!(mesh.triangle_count(), mesh.indices.len() / 3);
    }

    assert!(matches!(
        chunk.mesh(&config, &map, 4),
        Err(TerrainError::InvalidLod { lod: 4, .. })
    ));
    assert!(matches!(
        TerrainChunk::new(4, 0).mesh(&config, &map, 0),
        Err(TerrainError::InvalidChunk { x: 4, z: 0 })
    ));
}

#[test]
fn skirts_extend_below_every_boundary_vertex() {
    let mut config = TerrainConfig::new(1024.0, 4, 4, 100.0, 4).unwrap();
    config.base_segments = 8;
    config.skirt_depth_meters = 12.5;
    let map = wave_heightmap(33);
    let chunk = TerrainChunk::new(1, 1);
    let mesh = chunk.mesh(&config, &map, 1).unwrap();

    let n = config.lod_segments(1) as usize;
    assert_eq!(mesh.skirt_vertex_count(), 4 * n);
    assert_eq!(mesh.top_vertex_count, (n + 1) * (n + 1));

    for skirt_index in mesh.top_vertex_count..mesh.vertex_count() {
        let skirt = mesh.positions[skirt_index];
        let top = mesh.positions[..mesh.top_vertex_count]
            .iter()
            .find(|top| top.x == skirt.x && top.z == skirt.z)
            .expect("each skirt vertex must sit under a boundary vertex");

        assert!(
            (top.y - skirt.y - config.skirt_depth_meters).abs() < 1e-4,
            "skirt vertex {skirt_index} must be exactly skirt_depth below its top"
        );
        assert!(skirt.y < top.y);
        let normal = mesh.normals[skirt_index];
        assert!((normal.length() - 1.0).abs() < 1e-5);
        assert!(normal.y.abs() < 1e-6, "skirt normals are horizontal");
    }
}

#[test]
fn adjacent_lods_share_boundary_endpoints_and_skirts_cover_the_error() {
    let mut config = TerrainConfig::new(512.0, 2, 2, 50.0, 3).unwrap();
    config.base_segments = 8;
    let map = Heightmap::from_fn(65, 65, |x, z| {
        0.5 + 0.05 * ((x as f32 * 0.21).sin() + (z as f32 * 0.17).cos())
    })
    .unwrap();

    let left = TerrainChunk::new(0, 0).mesh(&config, &map, 0).unwrap();
    let right = TerrainChunk::new(1, 0).mesh(&config, &map, 2).unwrap();

    let mut left_edge: Vec<Vec3> = left.positions[..left.top_vertex_count]
        .iter()
        .copied()
        .filter(|point| point.x == 0.0)
        .collect();
    left_edge.sort_by(|a, b| a.z.total_cmp(&b.z));

    let mut right_edge: Vec<Vec3> = right.positions[..right.top_vertex_count]
        .iter()
        .copied()
        .filter(|point| point.x == 0.0)
        .collect();
    right_edge.sort_by(|a, b| a.z.total_cmp(&b.z));

    assert_eq!(left_edge.len(), 9);
    assert_eq!(right_edge.len(), 3);
    assert!((left_edge[0].z + 256.0).abs() < 1e-4);
    assert!((left_edge.last().unwrap().z - 0.0).abs() < 1e-4);

    // Общие концы рёбер должны совпадать: обе стороны считают world X/Z
    // одной и той же формулой и сэмплируют одну heightmap.
    for (high, low) in [
        (left_edge[0], right_edge[0]),
        (*left_edge.last().unwrap(), *right_edge.last().unwrap()),
    ] {
        assert!((high - low).length() < 1e-5, "shared endpoints must match");
    }

    // Худшее вертикальное расхождение высокодетального ребра и хорд
    // низкодетального должно помещаться в юбку.
    let mut max_mismatch = 0.0f32;
    for point in &left_edge {
        for pair in right_edge.windows(2) {
            let (a, b) = (pair[0], pair[1]);
            if point.z >= a.z && point.z <= b.z {
                let t = if (b.z - a.z).abs() > 1e-6 {
                    (point.z - a.z) / (b.z - a.z)
                } else {
                    0.0
                };
                let chord_y = a.y + (b.y - a.y) * t;
                max_mismatch = max_mismatch.max((point.y - chord_y).abs());
            }
        }
    }
    assert!(max_mismatch > 0.0, "different LODs must actually differ");
    assert!(
        max_mismatch <= config.skirt_depth_meters,
        "skirt {} must cover LOD mismatch {}",
        config.skirt_depth_meters,
        max_mismatch
    );
}

#[test]
fn generated_meshes_have_no_nan_valid_indices_and_outward_winding() {
    let mut config = TerrainConfig::new(4096.0, 4, 4, 120.0, 4).unwrap();
    config.base_segments = 8;
    let map = wave_heightmap(65);
    let chunk = TerrainChunk::new(1, 2);
    let bounds = chunk.bounds(&config).unwrap();
    let center = bounds.center_xz();

    for lod in 0..config.max_lod_levels {
        let n = config.lod_segments(lod) as usize;
        let mesh = chunk.mesh(&config, &map, lod).unwrap();

        for position in &mesh.positions {
            assert!(
                position.is_finite(),
                "position must be finite: {position:?}"
            );
        }
        for normal in &mesh.normals {
            assert!(normal.is_finite(), "normal must be finite: {normal:?}");
            assert!((normal.length() - 1.0).abs() < 1e-4);
        }
        for uv in &mesh.uvs {
            assert!(uv.is_finite(), "uv must be finite: {uv:?}");
        }
        for index in &mesh.indices {
            assert!((*index as usize) < mesh.vertex_count());
        }

        for triangle_index in 0..mesh.indices.len() / 3 {
            let a = mesh.indices[triangle_index * 3];
            let b = mesh.indices[triangle_index * 3 + 1];
            let c = mesh.indices[triangle_index * 3 + 2];
            let p0 = mesh.positions[a as usize];
            let p1 = mesh.positions[b as usize];
            let p2 = mesh.positions[c as usize];
            let cross = (p1 - p0).cross(p2 - p0);
            assert!(
                cross.length_squared() > 1e-12,
                "triangle {triangle_index} must not be degenerate"
            );

            if triangle_index < mesh.top_index_count / 3 {
                assert!(cross.y > 0.0, "top triangle must face +Y");
            } else {
                let centroid_x = (p0.x + p1.x + p2.x) / 3.0;
                let centroid_z = (p0.z + p1.z + p2.z) / 3.0;
                let outward = glam::Vec2::new(centroid_x - center.x, centroid_z - center.y);
                let outward_3d = Vec3::new(outward.x, 0.0, outward.y);
                assert!(
                    cross.dot(outward_3d) > 0.0,
                    "skirt triangle {triangle_index} must face outward"
                );
            }
        }

        assert_eq!(mesh.indices.len(), 6 * n * n + 24 * n);
    }
}

#[test]
fn splat_weights_are_normalized_and_react_to_height_and_slope() {
    for (height, slope) in [(0.0, 0.0), (0.3, 0.2), (0.5, 0.9), (0.95, 0.0)] {
        let weights = SplatWeights::from_height_slope(height, slope);
        assert!((weights.sum() - 1.0).abs() < 1e-5);
        assert!(weights.weights().iter().all(|value| *value >= 0.0));
        assert!(weights.weights().iter().all(|value| value.is_finite()));
    }

    let sand = SplatWeights::from_height_slope(0.02, 0.0);
    assert!(sand.dominant() == SPLAT_SAND);
    assert!(sand.layer(SPLAT_SAND) > 0.9);

    let rock = SplatWeights::from_height_slope(0.5, 0.95);
    assert!(rock.dominant() == SPLAT_ROCK);
    assert!(rock.layer(SPLAT_ROCK) > 0.9);

    let snow = SplatWeights::from_height_slope(0.95, 0.0);
    assert!(snow.layer(SPLAT_SNOW) > 0.4);
    assert!(snow.layer(SPLAT_GRASS) < 0.01);

    let fallback = SplatWeights::new([0.0, 0.0, 0.0, 0.0]);
    assert_eq!(fallback.weights(), [0.0, 1.0, 0.0, 0.0]);
    let sanitized = SplatWeights::new([f32::NAN, -1.0, 2.0, 2.0]);
    assert_eq!(sanitized.weights(), [0.0, 0.0, 0.5, 0.5]);

    let config = test_config();
    let map = wave_heightmap(33);
    let terrain = Terrain::new(config, map).unwrap();
    let inside = terrain.splat_at(0.0, 0.0).unwrap();
    assert!((inside.sum() - 1.0).abs() < 1e-5);
    assert!(terrain.splat_at(1000.0, 0.0).is_none());
}

#[test]
fn config_validation_rejects_broken_lod_and_skirt_values() {
    assert!(matches!(
        TerrainConfig::new(0.0, 4, 4, 100.0, 4),
        Err(TerrainError::InvalidWorldSize(0.0))
    ));
    assert!(matches!(
        TerrainConfig::new(1024.0, 0, 4, 100.0, 4),
        Err(TerrainError::InvalidChunkCount { .. })
    ));
    assert!(matches!(
        TerrainConfig::new(1024.0, 4, 4, f32::NAN, 4),
        Err(TerrainError::InvalidHeightScale(_))
    ));

    let mut config = test_config();
    config.lod_distances_meters = vec![100.0, 90.0, 200.0];
    assert!(matches!(
        config.validate(),
        Err(TerrainError::NonIncreasingLodDistances { lod: 1 })
    ));

    let mut config = test_config();
    config.lod_distances_meters = vec![100.0, 200.0];
    assert!(matches!(
        config.validate(),
        Err(TerrainError::InvalidLodDistances {
            expected: 3,
            actual: 2
        })
    ));

    let mut config = test_config();
    config.max_lod_levels = 0;
    assert!(matches!(
        config.validate(),
        Err(TerrainError::InvalidLodLevels(0))
    ));

    let mut config = test_config();
    config.skirt_depth_meters = 0.0;
    assert!(matches!(
        config.validate(),
        Err(TerrainError::InvalidSkirtDepth(0.0))
    ));

    let mut config = test_config();
    config.lod_hysteresis = 1.0;
    assert!(matches!(
        config.validate(),
        Err(TerrainError::InvalidHysteresis(1.0))
    ));
}

#[test]
fn meshes_and_splat_queries_are_deterministic_for_the_same_config() {
    let mut config = TerrainConfig::new(2048.0, 8, 8, 80.0, 4).unwrap();
    config.base_segments = 8;
    config.lod_hysteresis = 0.15;
    let map = wave_heightmap(65);

    let first = Terrain::new(config.clone(), map.clone()).unwrap();
    let second = Terrain::new(config, map).unwrap();
    let chunk = TerrainChunk::new(3, 4);

    assert_eq!(
        first.chunks().collect::<Vec<_>>(),
        second.chunks().collect::<Vec<_>>()
    );
    assert_eq!(first.height_at(12.5, -7.5), second.height_at(12.5, -7.5));
    assert_eq!(first.normal_at(12.5, -7.5), second.normal_at(12.5, -7.5));
    assert_eq!(first.splat_at(12.5, -7.5), second.splat_at(12.5, -7.5));

    let camera = camera_at_distance(&chunk, first.config(), 500.0);
    assert_eq!(
        first.select_lod(chunk, &camera, Some(1)),
        second.select_lod(chunk, &camera, Some(1))
    );

    for lod in 0..first.config().max_lod_levels {
        let a = first.mesh(chunk, lod).unwrap();
        let b = second.mesh(chunk, lod).unwrap();
        assert_eq!(a, b, "LOD {lod} must be byte-identical");
        assert_eq!(a, first.mesh(chunk, lod).unwrap());
    }

    assert!(first.height_at(5000.0, 0.0).is_none());
    assert!(first.chunk(8, 0).is_none());
    assert_eq!(first.chunk(0, 0), Some(TerrainChunk::new(0, 0)));
}
