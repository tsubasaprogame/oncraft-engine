#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <iostream>
#include <stdexcept>
#include <string>
#include <vector>

#include "render/MeshletBuilder.h"
#include "scene/MeshFactory.h"

namespace {

void expect(bool condition, const char* message) {
    if (!condition) throw std::runtime_error(message);
}

void expectFinite(const DirectX::XMFLOAT3& value, const char* message) {
    expect(std::isfinite(value.x) && std::isfinite(value.y) && std::isfinite(value.z), message);
}

void testExactPlanetMeshletsPreserveEveryTriangle() {
    const Mesh planet = MeshFactory::createPlanet100K();
    expect(planet.vertices.size() == 50451, "planet must contain 50451 vertices");
    expect(planet.indices.size() == 300000, "planet must contain 300000 indices");

    const MeshletMesh built = buildMeshlets(planet);
    expect(!built.meshlets.empty(), "planet must produce meshlets");
    expect(built.sourceTriangleCount == 100000, "planet must contain exactly 100000 triangles");

    std::size_t totalTriangles = 0;
    std::vector<std::array<std::uint32_t, 3>> reconstructed;
    reconstructed.reserve(built.sourceTriangleCount);
    for (const Meshlet& meshlet : built.meshlets) {
        expect(meshlet.vertexCount > 0 && meshlet.vertexCount <= 64, "meshlet vertex limit");
        expect(meshlet.triangleCount > 0 && meshlet.triangleCount <= 124, "meshlet triangle limit");
        expect(meshlet.vertexOffset + meshlet.vertexCount <= built.vertices.size(), "meshlet vertex range");
        expect(meshlet.triangleOffset + meshlet.triangleCount * 3 <= built.triangles.size(),
               "meshlet triangle range");
        expect(std::isfinite(meshlet.bounds.radius) && meshlet.bounds.radius >= 0.0f, "finite radius");
        expectFinite(meshlet.bounds.center, "finite center");
        expectFinite(meshlet.bounds.coneApex, "finite cone apex");
        expectFinite(meshlet.bounds.coneAxis, "finite cone axis");
        expect(std::isfinite(meshlet.bounds.coneCutoff), "finite cone cutoff");

        double normalX = 0.0;
        double normalY = 0.0;
        double normalZ = 0.0;
        for (std::size_t local = 0; local < meshlet.vertexCount; ++local) {
            const auto global = built.vertices[meshlet.vertexOffset + local];
            expect(global < planet.vertices.size(), "cone vertex must address the source mesh");
            normalX += planet.vertices[global].normal.x;
            normalY += planet.vertices[global].normal.y;
            normalZ += planet.vertices[global].normal.z;
        }
        const double coneAlignment = normalX * meshlet.bounds.coneAxis.x +
            normalY * meshlet.bounds.coneAxis.y + normalZ * meshlet.bounds.coneAxis.z;
        const double axisLengthSquared = meshlet.bounds.coneAxis.x * meshlet.bounds.coneAxis.x +
            meshlet.bounds.coneAxis.y * meshlet.bounds.coneAxis.y +
            meshlet.bounds.coneAxis.z * meshlet.bounds.coneAxis.z;
        if (coneAlignment <= 0.0 && axisLengthSquared > 0.0) {
            std::cerr << "cone mismatch offset=" << meshlet.vertexOffset
                      << " alignment=" << coneAlignment << '\n';
        }
        expect(coneAlignment > 0.0 || (axisLengthSquared == 0.0 && meshlet.bounds.coneCutoff == 1.0f),
               "cone axis must match outward normals or explicitly accept a degenerate cone");

        for (std::size_t triangle = 0; triangle < meshlet.triangleCount; ++triangle) {
            std::array<std::uint32_t, 3> indices = {};
            for (std::size_t corner = 0; corner < 3; ++corner) {
                const std::uint32_t local = built.triangles[meshlet.triangleOffset + triangle * 3 + corner];
                expect(local < meshlet.vertexCount, "local index must address this meshlet");
                const std::uint32_t global = built.vertices[meshlet.vertexOffset + local];
                expect(global < planet.vertices.size(), "global index must address the source mesh");
                indices[corner] = global;
            }
            reconstructed.push_back(indices);
        }
        totalTriangles += meshlet.triangleCount;
    }
    expect(totalTriangles == 100000, "meshlets must not lose or duplicate triangles");

    std::vector<std::array<std::uint32_t, 3>> source;
    source.reserve(built.sourceTriangleCount);
    for (std::size_t i = 0; i < planet.indices.size(); i += 3) {
        source.push_back({planet.indices[i], planet.indices[i + 1], planet.indices[i + 2]});
    }
    std::sort(source.begin(), source.end());
    std::sort(reconstructed.begin(), reconstructed.end());
    expect(reconstructed == source, "meshlets must preserve every source triangle exactly once");
}

void expectRejected(const Mesh& mesh, std::size_t vertices, std::size_t triangles, const char* message) {
    bool rejected = false;
    try {
        static_cast<void>(buildMeshlets(mesh, vertices, triangles));
    } catch (const std::invalid_argument&) {
        rejected = true;
    }
    expect(rejected, message);
}

void testMalformedInputsAreRejected() {
    Mesh valid;
    valid.vertices = {{{0, 0, 0}, {0, 0, 1}}, {{1, 0, 0}, {0, 0, 1}}, {{0, 1, 0}, {0, 0, 1}}};
    valid.indices = {0, 1, 2};
    expectRejected(valid, 0, 124, "zero vertex limit must be rejected");
    expectRejected(valid, 64, 0, "zero triangle limit must be rejected");
    expectRejected(valid, 257, 124, "meshoptimizer vertex limit must be enforced");
    expectRejected(valid, 64, 513, "meshoptimizer triangle limit must be enforced");

    Mesh incomplete = valid;
    incomplete.indices = {0, 1};
    expectRejected(incomplete, 64, 124, "partial triangles must be rejected");
    Mesh invalid = valid;
    invalid.indices = {0, 1, 3};
    expectRejected(invalid, 64, 124, "out-of-range source indices must be rejected");
}

} // namespace

int main() {
    try {
        testExactPlanetMeshletsPreserveEveryTriangle();
        testMalformedInputsAreRejected();
        std::cout << "meshlet_tests: 2 passed\n";
        return 0;
    } catch (const std::exception& error) {
        std::cerr << "meshlet_tests: FAIL: " << error.what() << '\n';
        return 1;
    }
}
