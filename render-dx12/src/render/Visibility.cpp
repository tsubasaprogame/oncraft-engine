#include "render/Visibility.h"

#include <algorithm>
#include <cmath>
#include <limits>

namespace {

DirectX::XMFLOAT4 addPlanes(
    const DirectX::XMFLOAT4& first,
    const DirectX::XMFLOAT4& second,
    float secondSign) {
    return {
        first.x + second.x * secondSign,
        first.y + second.y * secondSign,
        first.z + second.z * secondSign,
        first.w + second.w * secondSign,
    };
}

} // namespace

FrustumPlanes extractFrustum(const DirectX::XMMATRIX& viewProjection) {
    DirectX::XMFLOAT4X4 matrix;
    DirectX::XMStoreFloat4x4(&matrix, viewProjection);
    auto column = [&](int index) {
        return DirectX::XMFLOAT4{
            matrix(0, index), matrix(1, index), matrix(2, index), matrix(3, index)};
    };
    const auto x = column(0);
    const auto y = column(1);
    const auto z = column(2);
    const auto w = column(3);
    FrustumPlanes frustum;
    frustum.values = {
        addPlanes(w, x, 1.0f), addPlanes(w, x, -1.0f),
        addPlanes(w, y, 1.0f), addPlanes(w, y, -1.0f),
        z, addPlanes(w, z, -1.0f),
    };
    for (auto& plane : frustum.values) {
        const float length = std::sqrt(plane.x * plane.x + plane.y * plane.y + plane.z * plane.z);
        if (length <= std::numeric_limits<float>::epsilon()) continue;
        plane.x /= length;
        plane.y /= length;
        plane.z /= length;
        plane.w /= length;
    }
    return frustum;
}

bool sphereVisible(const BoundingSphere& sphere, const FrustumPlanes& frustum) {
    for (const auto& plane : frustum.values) {
        const float distance = plane.x * sphere.center.x + plane.y * sphere.center.y +
            plane.z * sphere.center.z + plane.w;
        if (distance < -sphere.radius) return false;
    }
    return true;
}

bool withinDistance(
    const BoundingSphere& sphere,
    const DirectX::XMFLOAT3& eye,
    float maximum) {
    const float x = eye.x - sphere.center.x;
    const float y = eye.y - sphere.center.y;
    const float z = eye.z - sphere.center.z;
    const float nearestDistance = std::max(std::sqrt(x * x + y * y + z * z) - sphere.radius, 0.0f);
    return nearestDistance <= maximum;
}

float reduceFarthestDepth(
    const std::vector<float>& source,
    std::uint32_t sourceWidth,
    std::uint32_t sourceHeight,
    std::uint32_t x,
    std::uint32_t y) {
    if (sourceWidth == 0 || sourceHeight == 0) return 0.0f;
    float farthest = 1.0f;
    for (std::uint32_t offsetY = 0; offsetY < 3; ++offsetY) {
        const std::uint32_t sourceY = std::min(y * 2 + offsetY, sourceHeight - 1);
        for (std::uint32_t offsetX = 0; offsetX < 3; ++offsetX) {
            const std::uint32_t sourceX = std::min(x * 2 + offsetX, sourceWidth - 1);
            const std::size_t index = static_cast<std::size_t>(sourceY) * sourceWidth + sourceX;
            if (index < source.size()) farthest = std::min(farthest, source[index]);
        }
    }
    return farthest;
}

std::vector<std::size_t> prioritizedIndices(
    const std::vector<PrioritizedObject>& objects,
    std::size_t capacity,
    std::uint32_t& overflow) {
    std::vector<const PrioritizedObject*> sorted;
    sorted.reserve(objects.size());
    for (const auto& object : objects) sorted.push_back(&object);
    std::stable_sort(sorted.begin(), sorted.end(), [](const auto* first, const auto* second) {
        if (first->critical != second->critical) return first->critical > second->critical;
        if (first->distanceSquared != second->distanceSquared) {
            return first->distanceSquared < second->distanceSquared;
        }
        if (first->stableId != second->stableId) return first->stableId < second->stableId;
        return first->sourceIndex < second->sourceIndex;
    });
    const std::size_t retained = std::min(capacity, sorted.size());
    overflow = static_cast<std::uint32_t>(sorted.size() - retained);
    std::vector<std::size_t> indices;
    indices.reserve(retained);
    for (std::size_t index = 0; index < retained; ++index) {
        indices.push_back(sorted[index]->sourceIndex);
    }
    return indices;
}
