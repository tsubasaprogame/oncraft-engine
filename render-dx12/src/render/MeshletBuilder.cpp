#include "render/MeshletBuilder.h"

#include <algorithm>
#include <stdexcept>

#include "meshoptimizer/meshoptimizer.h"

MeshletMesh buildMeshlets(const Mesh& mesh, std::size_t maxVertices, std::size_t maxTriangles) {
    if (maxVertices == 0 || maxVertices > 256) {
        throw std::invalid_argument("Meshlet vertex limit must be in [1, 256]");
    }
    if (maxTriangles == 0 || maxTriangles > 512) {
        throw std::invalid_argument("Meshlet triangle limit must be in [1, 512]");
    }
    if (mesh.indices.size() % 3 != 0) {
        throw std::invalid_argument("Meshlet source must contain complete triangles");
    }
    for (const std::uint32_t index : mesh.indices) {
        if (index >= mesh.vertices.size()) {
            throw std::invalid_argument("Meshlet source index is out of range");
        }
    }

    MeshletMesh result;
    result.sourceTriangleCount = mesh.indices.size() / 3;
    if (mesh.indices.empty()) return result;

    const std::size_t bound = meshopt_buildMeshletsBound(mesh.indices.size(), maxVertices, maxTriangles);
    std::vector<meshopt_Meshlet> sourceMeshlets(bound);
    result.vertices.resize(mesh.indices.size());
    std::vector<unsigned char> localTriangles(mesh.indices.size());
    const float* positions = &mesh.vertices.front().position.x;
    const std::size_t meshletCount = meshopt_buildMeshlets(
        sourceMeshlets.data(), result.vertices.data(), localTriangles.data(),
        mesh.indices.data(), mesh.indices.size(), positions, mesh.vertices.size(),
        sizeof(MeshVertex), maxVertices, maxTriangles, 0.5f);
    sourceMeshlets.resize(meshletCount);

    std::size_t vertexEnd = 0;
    std::size_t triangleEnd = 0;
    result.meshlets.reserve(meshletCount);
    result.triangles.reserve(mesh.indices.size());
    for (const meshopt_Meshlet& source : sourceMeshlets) {
        meshopt_Bounds bounds = meshopt_computeMeshletBounds(
            result.vertices.data() + source.vertex_offset,
            localTriangles.data() + source.triangle_offset,
            source.triangle_count, positions, mesh.vertices.size(), sizeof(MeshVertex));

        // Some legacy meshes have inward index winding but outward shading normals.
        // Build a coherent cone for the visible side without changing the source indices.
        double normalX = 0.0;
        double normalY = 0.0;
        double normalZ = 0.0;
        for (std::size_t local = 0; local < source.vertex_count; ++local) {
            const auto& normal = mesh.vertices[result.vertices[source.vertex_offset + local]].normal;
            normalX += normal.x;
            normalY += normal.y;
            normalZ += normal.z;
        }
        const double alignment = normalX * bounds.cone_axis[0] +
            normalY * bounds.cone_axis[1] + normalZ * bounds.cone_axis[2];
        if (alignment < 0.0) {
            std::vector<unsigned char> reversed(source.triangle_count * 3);
            for (std::size_t triangle = 0; triangle < source.triangle_count; ++triangle) {
                reversed[triangle * 3] = localTriangles[source.triangle_offset + triangle * 3];
                reversed[triangle * 3 + 1] = localTriangles[source.triangle_offset + triangle * 3 + 2];
                reversed[triangle * 3 + 2] = localTriangles[source.triangle_offset + triangle * 3 + 1];
            }
            bounds = meshopt_computeMeshletBounds(
                result.vertices.data() + source.vertex_offset, reversed.data(),
                source.triangle_count, positions, mesh.vertices.size(), sizeof(MeshVertex));
        }

        Meshlet meshlet;
        meshlet.vertexOffset = source.vertex_offset;
        meshlet.triangleOffset = source.triangle_offset;
        meshlet.vertexCount = source.vertex_count;
        meshlet.triangleCount = source.triangle_count;
        meshlet.bounds.center = {bounds.center[0], bounds.center[1], bounds.center[2]};
        meshlet.bounds.radius = bounds.radius;
        meshlet.bounds.coneApex = {bounds.cone_apex[0], bounds.cone_apex[1], bounds.cone_apex[2]};
        meshlet.bounds.coneAxis = {bounds.cone_axis[0], bounds.cone_axis[1], bounds.cone_axis[2]};
        meshlet.bounds.coneCutoff = bounds.cone_cutoff;
        result.meshlets.push_back(meshlet);

        vertexEnd = std::max(vertexEnd, static_cast<std::size_t>(source.vertex_offset + source.vertex_count));
        triangleEnd = std::max(
            triangleEnd, static_cast<std::size_t>(source.triangle_offset + source.triangle_count * 3));
        for (std::size_t i = 0; i < source.triangle_count * 3; ++i) {
            result.triangles.push_back(localTriangles[source.triangle_offset + i]);
        }
    }
    result.vertices.resize(vertexEnd);
    return result;
}
