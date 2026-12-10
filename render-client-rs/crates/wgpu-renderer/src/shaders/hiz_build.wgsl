// Conservative hierarchical max-depth pyramid for opt-in Hi-Z occlusion.
//
// One dispatch per mip level. `from_depth = 1` reads the previous frame's
// Depth32Float target with `textureLoad` and performs the first 2x2 reduction;
// later levels read the previous level through the packed pyramid storage
// buffer. Every destination texel is the maximum of up to four source texels,
// so a single fetch bounds a whole footprint. Out-of-range source texels are
// clamped to the last valid texel (equivalently ignored), which keeps odd and
// non-power-of-two sizes conservative. NaN never wins a comparison and a
// footprint with no valid depth stays zero: neither can cull.

struct BuildUniform {
    src_width: u32,
    src_height: u32,
    dst_width: u32,
    dst_height: u32,
    src_offset: u32,
    dst_offset: u32,
    from_depth: u32,
    padding: u32,
};

@group(0) @binding(0)
var<uniform> build: BuildUniform;
@group(0) @binding(1)
var previous_depth: texture_depth_2d;
@group(0) @binding(2)
var<storage, read_write> pyramid: array<f32>;

@compute @workgroup_size(8, 8)
fn build_level(@builtin(global_invocation_id) id: vec3<u32>) {
    if (id.x >= build.dst_width || id.y >= build.dst_height) {
        return;
    }
    let base = vec2<u32>(id.x * 2u, id.y * 2u);
    var maximum = 0.0;
    for (var dy = 0u; dy < 2u; dy += 1u) {
        for (var dx = 0u; dx < 2u; dx += 1u) {
            let src = vec2<u32>(
                min(base.x + dx, build.src_width - 1u),
                min(base.y + dy, build.src_height - 1u),
            );
            var depth = 1.0;
            if (build.from_depth == 1u) {
                depth = textureLoad(previous_depth, vec2<i32>(src), 0);
            } else {
                depth = pyramid[build.src_offset + src.y * build.src_width + src.x];
            }
            // `NaN > maximum` is false, so non-finite values are ignored.
            if (depth > maximum) {
                maximum = depth;
            }
        }
    }
    pyramid[build.dst_offset + id.y * build.dst_width + id.x] = maximum;
}
