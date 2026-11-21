#include "scene/MeshFactory.h"

#include <cmath>
#include <stdexcept>

namespace {

using DirectX::XMFLOAT3;

XMFLOAT3 point(float x, float y, float z) {
    return {x, y, z};
}

void addTriangle(Mesh& mesh, const XMFLOAT3& a, const XMFLOAT3& b, const XMFLOAT3& c) {
    const DirectX::XMVECTOR av = DirectX::XMLoadFloat3(&a);
    const DirectX::XMVECTOR bv = DirectX::XMLoadFloat3(&b);
    const DirectX::XMVECTOR cv = DirectX::XMLoadFloat3(&c);
    const DirectX::XMVECTOR normal = DirectX::XMVector3Cross(
        DirectX::XMVectorSubtract(bv, av), DirectX::XMVectorSubtract(cv, av));
    if (DirectX::XMVectorGetX(DirectX::XMVector3Length(normal)) <= 0.0f) {
        throw std::invalid_argument("Degenerate ship triangle");
    }

    XMFLOAT3 unitNormal;
    DirectX::XMStoreFloat3(&unitNormal, DirectX::XMVector3Normalize(normal));
    const auto base = static_cast<std::uint32_t>(mesh.vertices.size());
    for (const XMFLOAT3* vertex : {&a, &b, &c}) {
        mesh.vertices.push_back({*vertex, unitNormal});
    }
    mesh.indices.insert(mesh.indices.end(), {base, base + 1, base + 2});
}

} // namespace

Mesh MeshFactory::createCube() {
    struct Face {
        XMFLOAT3 normal;
        XMFLOAT3 corners[4];
    };
    static const Face faces[] = {
        {{0, 0, 1}, {{-0.5f, -0.5f, 0.5f}, {0.5f, -0.5f, 0.5f}, {0.5f, 0.5f, 0.5f}, {-0.5f, 0.5f, 0.5f}}},
        {{0, 0, -1}, {{0.5f, -0.5f, -0.5f}, {-0.5f, -0.5f, -0.5f}, {-0.5f, 0.5f, -0.5f}, {0.5f, 0.5f, -0.5f}}},
        {{1, 0, 0}, {{0.5f, -0.5f, 0.5f}, {0.5f, -0.5f, -0.5f}, {0.5f, 0.5f, -0.5f}, {0.5f, 0.5f, 0.5f}}},
        {{-1, 0, 0}, {{-0.5f, -0.5f, -0.5f}, {-0.5f, -0.5f, 0.5f}, {-0.5f, 0.5f, 0.5f}, {-0.5f, 0.5f, -0.5f}}},
        {{0, 1, 0}, {{-0.5f, 0.5f, 0.5f}, {0.5f, 0.5f, 0.5f}, {0.5f, 0.5f, -0.5f}, {-0.5f, 0.5f, -0.5f}}},
        {{0, -1, 0}, {{-0.5f, -0.5f, -0.5f}, {0.5f, -0.5f, -0.5f}, {0.5f, -0.5f, 0.5f}, {-0.5f, -0.5f, 0.5f}}},
    };

    Mesh mesh;
    for (const Face& face : faces) {
        const auto base = static_cast<std::uint32_t>(mesh.vertices.size());
        for (const XMFLOAT3& corner : face.corners) {
            mesh.vertices.push_back({corner, face.normal});
        }
        mesh.indices.insert(mesh.indices.end(), {base, base + 1, base + 2, base, base + 2, base + 3});
    }
    return mesh;
}

Mesh MeshFactory::createShip() {
    Mesh mesh;
    const XMFLOAT3 nose = point(0, 0, 0.85f);
    const XMFLOAT3 spine = point(0, 0.22f, -0.25f);
    const XMFLOAT3 keel = point(0, -0.16f, -0.30f);
    const XMFLOAT3 left = point(-0.23f, 0.04f, 0.15f);
    const XMFLOAT3 right = point(0.23f, 0.04f, 0.15f);
    const XMFLOAT3 rearLeft = point(-0.22f, 0.02f, -0.65f);
    const XMFLOAT3 rearRight = point(0.22f, 0.02f, -0.65f);

    addTriangle(mesh, nose, right, spine);
    addTriangle(mesh, nose, spine, left);
    addTriangle(mesh, spine, right, rearRight);
    addTriangle(mesh, spine, rearLeft, left);
    addTriangle(mesh, spine, rearRight, rearLeft);
    addTriangle(mesh, nose, keel, right);
    addTriangle(mesh, nose, left, keel);
    addTriangle(mesh, keel, rearRight, right);
    addTriangle(mesh, keel, left, rearLeft);
    addTriangle(mesh, keel, rearLeft, rearRight);

    for (float side : {-1.0f, 1.0f}) {
        const XMFLOAT3 front = point(side * 0.20f, 0.02f, 0.12f);
        const XMFLOAT3 tip = point(side * 0.85f, -0.01f, -0.42f);
        const XMFLOAT3 back = point(side * 0.22f, 0.02f, -0.63f);
        const XMFLOAT3 frontBottom = point(front.x, -0.06f, front.z);
        const XMFLOAT3 tipBottom = point(tip.x, -0.06f, tip.z);
        const XMFLOAT3 backBottom = point(back.x, -0.06f, back.z);
        if (side > 0.0f) {
            addTriangle(mesh, front, tip, back);
            addTriangle(mesh, frontBottom, backBottom, tipBottom);
        } else {
            addTriangle(mesh, front, back, tip);
            addTriangle(mesh, frontBottom, tipBottom, backBottom);
        }
        addTriangle(mesh, front, frontBottom, tip);
        addTriangle(mesh, tip, frontBottom, tipBottom);
        addTriangle(mesh, tip, tipBottom, back);
        addTriangle(mesh, back, tipBottom, backBottom);
        addTriangle(mesh, back, backBottom, front);
        addTriangle(mesh, front, backBottom, frontBottom);
        const XMFLOAT3 fin = point(side * 0.73f, 0.15f, -0.43f);
        addTriangle(mesh, front, tip, fin);
        addTriangle(mesh, tip, back, fin);
    }
    return mesh;
}

Mesh MeshFactory::createShipLod() {
    Mesh mesh;
    const XMFLOAT3 nose = point(0, 0, 0.85f);
    const XMFLOAT3 spine = point(0, 0.22f, -0.25f);
    const XMFLOAT3 keel = point(0, -0.16f, -0.30f);
    const XMFLOAT3 left = point(-0.23f, 0.04f, 0.15f);
    const XMFLOAT3 right = point(0.23f, 0.04f, 0.15f);
    const XMFLOAT3 rearLeft = point(-0.22f, 0.02f, -0.65f);
    const XMFLOAT3 rearRight = point(0.22f, 0.02f, -0.65f);
    addTriangle(mesh, nose, right, spine);
    addTriangle(mesh, nose, spine, left);
    addTriangle(mesh, spine, right, rearRight);
    addTriangle(mesh, spine, rearLeft, left);
    addTriangle(mesh, spine, rearRight, rearLeft);
    addTriangle(mesh, nose, keel, right);
    addTriangle(mesh, nose, left, keel);
    addTriangle(mesh, keel, rearRight, right);
    addTriangle(mesh, keel, left, rearLeft);
    addTriangle(mesh, keel, rearLeft, rearRight);
    for (float side : {-1.0f, 1.0f}) {
        const XMFLOAT3 front = point(side * 0.20f, 0.02f, 0.12f);
        const XMFLOAT3 tip = point(side * 0.85f, -0.01f, -0.42f);
        const XMFLOAT3 back = point(side * 0.22f, 0.02f, -0.63f);
        if (side > 0.0f) addTriangle(mesh, front, tip, back);
        else addTriangle(mesh, front, back, tip);
    }
    return mesh;
}

Mesh MeshFactory::createQuad() {
    Mesh mesh;
    mesh.vertices = {
        {{-0.5f, -0.5f, 0.0f}, {0.0f, 0.0f, 1.0f}},
        {{0.5f, -0.5f, 0.0f}, {0.0f, 0.0f, 1.0f}},
        {{0.5f, 0.5f, 0.0f}, {0.0f, 0.0f, 1.0f}},
        {{-0.5f, 0.5f, 0.0f}, {0.0f, 0.0f, 1.0f}},
    };
    mesh.indices = {0, 1, 2, 0, 2, 3};
    return mesh;
}

Mesh MeshFactory::createSphere(int segments, int rings) {
    if (segments < 3) throw std::invalid_argument("Sphere needs at least three segments");
    if (rings < 2) throw std::invalid_argument("Sphere needs at least two rings");

    constexpr float pi = 3.14159265358979323846f;
    Mesh mesh;
    for (int ring = 0; ring <= rings; ++ring) {
        const float phi = pi * static_cast<float>(ring) / static_cast<float>(rings);
        for (int segment = 0; segment <= segments; ++segment) {
            const float theta = 2.0f * pi * static_cast<float>(segment) / static_cast<float>(segments);
            const float x = std::sin(phi) * std::cos(theta);
            const float y = std::cos(phi);
            const float z = std::sin(phi) * std::sin(theta);
            mesh.vertices.push_back({{x, y, z}, {x, y, z}});
        }
    }
    for (int ring = 0; ring < rings; ++ring) {
        for (int segment = 0; segment < segments; ++segment) {
            const auto a = static_cast<std::uint32_t>(ring * (segments + 1) + segment);
            const auto b = a + static_cast<std::uint32_t>(segments + 1);
            mesh.indices.insert(mesh.indices.end(), {a, b, a + 1, a + 1, b, b + 1});
        }
    }
    return mesh;
}

Mesh MeshFactory::createPlanet100K() {
    return createSphere(250, 200);
}
