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

struct CullingUniform {
    // Normalised camera-relative frustum planes (left/right/bottom/top/near/far).
    planes: array<vec4<f32>, 6>,
    // x min distance, y max distance, z shadow-caster distance, w wind strength.
    params: vec4<f32>,
    // x candidate count, y instance budget, z frustum usable, w reserved.
    limits: vec4<u32>,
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

/// `1` when the candidate contributes to the colour list, `0` otherwise.
fn candidate_visible(instance: VegetationInstance) -> u32 {
    let distance = length(instance.position.xyz);
    if (!(distance >= culling.params.x && distance <= culling.params.y)) {
        return 0u;
    }
    let bounds = card_bounds(instance);
    if (frustum_visible(bounds.xyz, bounds.w)) {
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
        visible = candidate_visible(candidates[global.x]);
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
        visible = candidate_visible(candidates[global.x]);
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
