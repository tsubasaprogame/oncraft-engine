#pragma once

#include <cstddef>
#include <cstdint>
#include <vector>

#include <DirectXMath.h>

#include "scene/Mesh.h"

struct MeshletBounds {
    DirectX::XMFLOAT3 center = {};
    float radius = 0.0f;
    DirectX::XMFLOAT3 coneApex = {};
    DirectX::XMFLOAT3 coneAxis = {};
    float coneCutoff = 0.0f;
};

struct Meshlet {
    std::uint32_t vertexOffset = 0;
    std::uint32_t triangleOffset = 0;
    std::uint32_t vertexCount = 0;
    std::uint32_t triangleCount = 0;
    MeshletBounds bounds = {};
};

struct MeshletMesh {
    std::vector<Meshlet> meshlets;
    std::vector<std::uint32_t> vertices;
    std::vector<std::uint32_t> triangles;
    std::size_t sourceTriangleCount = 0;
};

MeshletMesh buildMeshlets(
    const Mesh& mesh,
    std::size_t maxVertices = 64,
    std::size_t maxTriangles = 124);
