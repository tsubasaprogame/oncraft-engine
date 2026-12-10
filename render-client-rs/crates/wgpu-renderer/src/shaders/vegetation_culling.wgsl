// Opt-in GPU culling for the instanced vegetation pass.
//
// The CPU uploads the full nearest-first candidate list, including tufts the
// colour frustum would reject. Three compute dispatches turn that list into a
// compact instance buffer and one indexed-indirect draw:
//
// 1. `prepare_candidates` tests every candidate and stores one visible count per
//    256-candidate workgroup. The atomic-free reduction keeps the result
//    independent of GPU scheduling order.
// 2. `scan_chunks` (one workgroup, one lane) turns the per-workgroup counts into
//    exclusive offsets and writes the indexed-indirect arguments. The visible
//    total is clamped to the CPU instance budget, so the compact list is the
//    same nearest-first prefix the CPU path would draw.
// 3. `compact_instances` re-tests the candidates and scatters survivors in
//    ascending input order. Because the input is nearest-first and every
//    workgroup owns a disjoint contiguous range, the output order is stable
//    and byte-deterministic.
//
// The card sphere mirrors `vegetation_instance_bounds` on the CPU: the static
// crossed quads, the shader's `0.06 * height` lean and the maximum
// `0.25 * wind_strength * height` sway are covered by one padded radius. A tuft
// inside `shadow_caster_distance` is retained even when the colour frustum
// rejects it, matching the CPU shadow-retention rule.

const WORKGROUP_SIZE: u32 = 256u;
const INDEX_COUNT: u32 = 18u;
const MAX_HIZ_LEVELS: u32 = 16u;

struct CullingUniform {
    // Normalised camera-relative frustum planes (left/right/bottom/top/near/far).
    planes: array<vec4<f32>, 6>,
    // x min distance, y max distance, z shadow-caster distance, w wind strength.
    params: vec4<f32>,
    // x candidate count, y instance budget, z frustum usable, w reserved.
    limits: vec4<u32>,
};

// Group 1: conservative previous-frame Hi-Z pyramid. `params.w = 0` keeps the
// exact frustum-only path, and the disabled uniform binds a 1x1 zero pyramid.
struct OcclusionUniform {
    // Per level: x width, y height, z packed texel offset, w unused.
    levels: array<vec4<u32>, MAX_HIZ_LEVELS>,
    view_proj: mat4x4<f32>,
    // x depth bias, y/z reserved, w enabled (0/1).
    params: vec4<f32>,
    // x depth width, y depth height, z level count, w unused.
    screen: vec4<f32>,
    // Unit camera forward in the instance space.
    forward: vec4<f32>,
};

struct VegetationInstance {
    // xyz camera-relative base position, w wind phase.
    position: vec4<f32>,
    // x yaw, y height, z width, w packed card variant + hue.
    transform: vec4<f32>,
};

struct IndirectArgs {
    index_count: u32,
    instance_count: u32,
    first_index: u32,
    base_vertex: i32,
    first_instance: u32,
};

@group(0) @binding(0)
var<uniform> culling: CullingUniform;
@group(0) @binding(1)
var<storage, read> candidates: array<VegetationInstance>;
@group(0) @binding(2)
var<storage, read_write> chunk_counts: array<u32>;
@group(0) @binding(3)
var<storage, read_write> chunk_offsets: array<u32>;
@group(0) @binding(4)
var<storage, read_write> visible_instances: array<VegetationInstance>;
@group(0) @binding(5)
var<storage, read_write> indirect: IndirectArgs;
@group(1) @binding(0)
var<uniform> occlusion: OcclusionUniform;
@group(1) @binding(1)
var<storage, read> occlusion_pyramid: array<f32>;
@group(1) @binding(2)
var<storage, read_write> occlusion_stats: array<atomic<u32>>;

var<workgroup> workgroup_flags: array<u32, WORKGROUP_SIZE>;
var<workgroup> workgroup_offsets: array<u32, WORKGROUP_SIZE>;

/// Conservative card sphere, identical to `vegetation_instance_bounds`.
fn card_bounds(instance: VegetationInstance) -> vec4<f32> {
    let height = max(instance.transform.y, 0.0);
    let width = max(instance.transform.z, 0.0);
    let center = vec3<f32>(
        instance.position.x,
        instance.position.y + height * 0.5,
        instance.position.z,
    );
    let wind = max(culling.params.w, 0.0);
    let radius = 0.5 * sqrt(height * height + width * width)
        + height * (0.06 + 0.25 * wind);
    return vec4<f32>(center, radius);
}

fn frustum_visible(center: vec3<f32>, radius: f32) -> bool {
    if (culling.limits.z == 0u) {
        return true;
    }
    for (var index = 0u; index < 6u; index += 1u) {
        let plane = culling.planes[index];
        // A sphere touching a plane is still visible, like the CPU test.
        if (dot(plane.xyz, center) + plane.w < -radius) {
            return false;
        }
    }
    return true;
}

fn occlusion_enabled() -> bool {
    return occlusion.params.w > 0.5 && occlusion.screen.z > 0.5;
}

// Half extents of a conservative world/camera-relative box around the card.
// The sphere in `card_bounds` is used for the frustum test; the tighter box
// gives the Hi-Z test a much smaller screen rect while still containing the
// static crossed quads plus the shader's lean and wind displacement.
fn card_extents(instance: VegetationInstance) -> vec3<f32> {
    let height = max(instance.transform.y, 0.0);
    let width = max(instance.transform.z, 0.0);
    let wind = max(culling.params.w, 0.0);
    // 0.35 * sqrt(1 + 0.35^2) of the tip sway is the horizontal z component.
    let lateral = 0.5 * width + height * (0.06 + 0.2649 * wind);
    return vec3<f32>(lateral, 0.5 * height, lateral);
}

// Conservative Hi-Z test. Returns true only when the projected box's nearest
// depth is farther than the maximum depth (plus bias) of its padded screen-space
// footprint at the coarsest safe mip. Anything uncertain (behind the camera,
// off-screen, invalid depth, zero pyramid) stays visible.
fn hiz_occluded(center: vec3<f32>, extents: vec3<f32>) -> bool {
    if (!occlusion_enabled()) {
        return false;
    }
    // Slightly inflate the card box: the lean/wind terms are bounds, but the
    // rasteriser and the previous frame's sampling deserve a small margin.
    // False negatives only under-cull.
    let half_extent = extents * 1.02 + vec3<f32>(0.01);
    // Conservative screen rect: project the 8 corners of the box. A projective
    // transform maps line segments to line segments, so the box image is inside
    // the convex hull of these projected corners and a rect around all eight is
    // a true bound (a projected-centre radius is not, for off-axis objects).
    let depth_size = vec2<f32>(occlusion.screen.x, occlusion.screen.y);
    var min_px = vec2<f32>(1.0e30);
    var max_px = vec2<f32>(-1.0e30);
    for (var corner = 0u; corner < 8u; corner = corner + 1u) {
        let sx = select(-1.0, 1.0, (corner & 1u) != 0u);
        let sy = select(-1.0, 1.0, (corner & 2u) != 0u);
        let sz = select(-1.0, 1.0, (corner & 4u) != 0u);
        let position = center + vec3<f32>(sx, sy, sz) * half_extent;
        let clip = occlusion.view_proj * vec4<f32>(position, 1.0);
        if (!(clip.w > 0.0)) {
            // The bounding box crosses the camera plane: stay visible.
            return false;
        }
        let ndc = clip.xyz / clip.w;
        // Texture row 0 is the top of the framebuffer; NDC y is up. Flip y so
        // the footprint addresses the same texels the depth pass wrote.
        let pixel = vec2<f32>(
            (ndc.x * 0.5 + 0.5) * depth_size.x,
            (0.5 - ndc.y * 0.5) * depth_size.y,
        );
        min_px = min(min_px, pixel);
        max_px = max(max_px, pixel);
    }
    // Two pixels for rasterisation/rounding differences at the silhouette.
    min_px = min_px - vec2<f32>(2.0);
    max_px = max_px + vec2<f32>(2.0);
    if (!(min_px.x >= 0.0 && min_px.y >= 0.0 && max_px.x <= depth_size.x && max_px.y <= depth_size.y)) {
        return false;
    }
    // Nearest depth: support of the box along the camera forward direction.
    let forward = occlusion.forward.xyz;
    let support = abs(forward.x) * half_extent.x
        + abs(forward.y) * half_extent.y
        + abs(forward.z) * half_extent.z;
    let front = center - forward * support;
    let front_clip = occlusion.view_proj * vec4<f32>(front, 1.0);
    if (!(front_clip.w > 0.0)) {
        return false;
    }
    let nearest_depth = clamp(front_clip.z / front_clip.w, 0.0, 1.0) - occlusion.params.x;
    if (!(nearest_depth > 0.0)) {
        return false;
    }

    let levels = u32(occlusion.screen.z);
    let span = max(max_px.x - min_px.x, max_px.y - min_px.y);
    var level = 0u;
    loop {
        if (level + 1u >= levels) {
            break;
        }
        if (span / exp2(f32(level + 1u)) <= 2.0) {
            break;
        }
        level = level + 1u;
    }
    let mip = occlusion.levels[level];
    if (mip.x == 0u || mip.y == 0u) {
        return false;
    }
    let scale = exp2(f32(level + 1u));
    let x0 = u32(floor(min_px.x / scale));
    let y0 = u32(floor(min_px.y / scale));
    let x1 = min(u32(ceil(max_px.x / scale)) + 1u, mip.x - 1u);
    let y1 = min(u32(ceil(max_px.y / scale)) + 1u, mip.y - 1u);
    var maximum = 0.0;
    for (var y = y0; y <= y1; y += 1u) {
        for (var x = x0; x <= x1; x += 1u) {
            let depth = occlusion_pyramid[mip.z + y * mip.x + x];
            // `NaN > maximum` is false: non-finite depth is ignored.
            if (depth > maximum) {
                maximum = depth;
            }
        }
    }
    // Zero/invalid history must never cull.
    if (!(maximum > 0.0)) {
        return false;
    }
    return nearest_depth > maximum + occlusion.params.x;
}

/// `1` when the candidate contributes to the colour list, `0` otherwise.
fn candidate_visible(instance: VegetationInstance, record_stats: bool) -> u32 {
    let distance = length(instance.position.xyz);
    if (!(distance >= culling.params.x && distance <= culling.params.y)) {
        return 0u;
    }
    let bounds = card_bounds(instance);
    if (frustum_visible(bounds.xyz, bounds.w)) {
        if (occlusion_enabled()) {
            if (record_stats) {
                atomicAdd(&occlusion_stats[0], 1u);
            }
            if (hiz_occluded(bounds.xyz, card_extents(instance))) {
                if (record_stats) {
                    atomicAdd(&occlusion_stats[1], 1u);
                }
                return 0u;
            }
        }
        return 1u;
    }
    // Shadow casters just outside the colour frustum stay in the list; the CPU
    // shadows are still selected per cascade from the reference prefix.
    if (culling.params.z > 0.0 && distance <= culling.params.z) {
        return 1u;
    }
    return 0u;
}

@compute @workgroup_size(256)
fn prepare_candidates(
    @builtin(local_invocation_index) local_index: u32,
    @builtin(workgroup_id) workgroup: vec3<u32>,
    @builtin(global_invocation_id) global: vec3<u32>,
) {
    var visible = 0u;
    if (global.x < culling.limits.x) {
        visible = candidate_visible(candidates[global.x], true);
    }
    workgroup_flags[local_index] = visible;
    workgroupBarrier();
    if (local_index == 0u) {
        var count = 0u;
        for (var index = 0u; index < WORKGROUP_SIZE; index += 1u) {
            count += workgroup_flags[index];
        }
        chunk_counts[workgroup.x] = count;
    }
}

@compute @workgroup_size(256)
fn scan_chunks(@builtin(local_invocation_index) local_index: u32) {
    // A single lane performs the ordered scan, so offsets never depend on
    // scheduling order. The chunk count is bounded by the candidate list.
    if (local_index != 0u) {
        return;
    }
    let chunks = (culling.limits.x + WORKGROUP_SIZE - 1u) / WORKGROUP_SIZE;
    var offset = 0u;
    for (var chunk = 0u; chunk < chunks; chunk += 1u) {
        chunk_offsets[chunk] = offset;
        offset += chunk_counts[chunk];
    }
    let drawn = min(offset, culling.limits.y);
    indirect.index_count = INDEX_COUNT;
    indirect.instance_count = drawn;
    indirect.first_index = 0u;
    indirect.base_vertex = 0;
    indirect.first_instance = 0u;
}

@compute @workgroup_size(256)
fn compact_instances(
    @builtin(local_invocation_index) local_index: u32,
    @builtin(workgroup_id) workgroup: vec3<u32>,
    @builtin(global_invocation_id) global: vec3<u32>,
) {
    var visible = 0u;
    if (global.x < culling.limits.x) {
        visible = candidate_visible(candidates[global.x], false);
    }
    workgroup_flags[local_index] = visible;
    workgroupBarrier();
    if (local_index == 0u) {
        var prefix = 0u;
        for (var index = 0u; index < WORKGROUP_SIZE; index += 1u) {
            workgroup_offsets[index] = prefix;
            prefix += workgroup_flags[index];
        }
    }
    workgroupBarrier();
    if (visible == 1u) {
        let slot = chunk_offsets[workgroup.x] + workgroup_offsets[local_index];
        visible_instances[slot] = candidates[global.x];
    }
}
