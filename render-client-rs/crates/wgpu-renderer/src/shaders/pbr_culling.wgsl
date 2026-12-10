// Opt-in GPU culling for the two instanced PBR batches (cube and sphere).
//
// The CPU uploads every candidate instance, including props the colour frustum
// would reject. Per batch, three compute dispatches turn that list into a
// compact instance buffer and one indexed-indirect draw:
//
// 1. `prepare_candidates` tests every candidate and stores one visible count per
//    256-candidate workgroup. The atomic-free reduction keeps the result
//    independent of GPU scheduling order.
// 2. `scan_chunks` (one workgroup, one lane) turns the per-workgroup counts into
//    exclusive offsets and writes the indexed-indirect arguments.
// 3. `compact_instances` re-tests the candidates and scatters survivors in
//    ascending input order. Because every workgroup owns a disjoint contiguous
//    range, the output order is stable and byte-deterministic.
//
// The test mirrors `pbr_cull_item` on the CPU exactly: it rebuilds the
// conservative AABB from the model columns (cube: |x|+|y|+|z|; sphere:
// component-wise column lengths) and runs the positive/negative vertex test
// against the same normalised frustum planes. The distance band is present but
// PBR has no CPU distance cull, so the CPU passes an effectively unlimited
// `max_distance`. Shadows keep their separate per-cascade CPU selection, so
// this list is camera-only and never removes a caster.

const WORKGROUP_SIZE: u32 = 256u;

struct CullingUniform {
    // Normalised camera-relative frustum planes (left/right/bottom/top/near/far).
    planes: array<vec4<f32>, 6>,
    // x min distance, y max distance, z sphere-mesh flag, w frustum usable.
    params: vec4<f32>,
    // xyz render-space camera position in the same space as the model matrices.
    eye: vec4<f32>,
    // x candidate count, y instance budget, z index count, w reserved.
    limits: vec4<u32>,
};

struct PbrInstance {
    model_col0: vec4<f32>,
    model_col1: vec4<f32>,
    model_col2: vec4<f32>,
    model_col3: vec4<f32>,
    normal_col0: vec4<f32>,
    normal_col1: vec4<f32>,
    normal_col2: vec4<f32>,
    material_base_color: vec4<f32>,
    material_emissive: vec4<f32>,
    material_params: vec4<f32>,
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
var<storage, read> candidates: array<PbrInstance>;
@group(0) @binding(2)
var<storage, read_write> chunk_counts: array<u32>;
@group(0) @binding(3)
var<storage, read_write> chunk_offsets: array<u32>;
@group(0) @binding(4)
var<storage, read_write> visible_instances: array<PbrInstance>;
@group(0) @binding(5)
var<storage, read_write> indirect: IndirectArgs;

var<workgroup> workgroup_flags: array<u32, WORKGROUP_SIZE>;
var<workgroup> workgroup_offsets: array<u32, WORKGROUP_SIZE>;

fn finite(value: f32) -> bool {
    // Exponent bits all ones means NaN or infinity. WGSL in this wgpu version
    // does not expose `isNan`/`isInf`, so test the raw exponent.
    return (bitcast<u32>(value) & 0x7f800000u) != 0x7f800000u;
}

fn finite3(value: vec3<f32>) -> bool {
    return finite(value.x) && finite(value.y) && finite(value.z);
}

fn frustum_visible_aabb(center: vec3<f32>, extent: vec3<f32>) -> bool {
    if (culling.params.w == 0.0) {
        return true;
    }
    let minimum = center - extent;
    let maximum = center + extent;
    for (var index = 0u; index < 6u; index += 1u) {
        let plane = culling.planes[index];
        let positive = vec3<f32>(
            select(minimum.x, maximum.x, plane.x >= 0.0),
            select(minimum.y, maximum.y, plane.y >= 0.0),
            select(minimum.z, maximum.z, plane.z >= 0.0),
        );
        // A box touching a plane is still visible, like the CPU test.
        if (dot(plane.xyz, positive) + plane.w < 0.0) {
            return false;
        }
    }
    return true;
}

/// `1` when the candidate contributes to the colour list, `0` otherwise.
fn candidate_visible(instance: PbrInstance) -> u32 {
    let center = instance.model_col3.xyz;
    let x = abs(instance.model_col0.xyz);
    let y = abs(instance.model_col1.xyz);
    let z = abs(instance.model_col2.xyz);
    if (!finite3(center) || !finite3(x) || !finite3(y) || !finite3(z)) {
        return 0u;
    }
    let extent = select(
        x + y + z,
        vec3<f32>(length(x), length(y), length(z)),
        culling.params.z > 0.5,
    );
    let distance = length(center - culling.eye.xyz);
    if (!(distance >= culling.params.x && distance <= culling.params.y)) {
        return 0u;
    }
    if (frustum_visible_aabb(center, extent)) {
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
    indirect.index_count = culling.limits.z;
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
