#pragma once

#include <array>
#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

#include <DirectXMath.h>

struct BoundingSphere {
    DirectX::XMFLOAT3 center = {0.0f, 0.0f, 0.0f};
    float radius = 0.0f;
};

struct FrustumPlanes {
    std::array<DirectX::XMFLOAT4, 6> values = {};
};

struct PrioritizedObject {
    std::string stableId;
    bool critical = false;
    double distanceSquared = 0.0;
    std::size_t sourceIndex = 0;
};

FrustumPlanes extractFrustum(const DirectX::XMMATRIX& viewProjection);
bool sphereVisible(const BoundingSphere& sphere, const FrustumPlanes& frustum);
bool withinDistance(
    const BoundingSphere& sphere,
    const DirectX::XMFLOAT3& eye,
    float maximum);
float reduceFarthestDepth(
    const std::vector<float>& source,
    std::uint32_t sourceWidth,
    std::uint32_t sourceHeight,
    std::uint32_t x,
    std::uint32_t y);
std::vector<std::size_t> prioritizedIndices(
    const std::vector<PrioritizedObject>& objects,
    std::size_t capacity,
    std::uint32_t& overflow);
