#include <cmath>
#include <iostream>
#include <stdexcept>
#include <string>
#include <vector>

#include "render/Visibility.h"
#include "scene/OrbitCamera.h"

namespace {

void expect(bool condition, const char* message) {
    if (!condition) throw std::runtime_error(message);
}

void expectNear(double actual, double expected, double tolerance, const char* message) {
    if (std::abs(actual - expected) > tolerance) {
        throw std::runtime_error(
            std::string(message) + ": actual=" + std::to_string(actual) +
            ", expected=" + std::to_string(expected));
    }
}

void testFrustumAndDistanceBoundaries() {
    OrbitCamera camera;
    const DirectX::XMFLOAT3 target{0, 0, 0};
    const auto frustum = extractFrustum(camera.viewProjection(16.0f / 9.0f, target, true));
    expect(sphereVisible({target, 1}, frustum), "sphere in front");
    const auto eye = camera.position(target);
    const auto forward = DirectX::XMVector3Normalize(DirectX::XMVectorSubtract(
        DirectX::XMLoadFloat3(&target), DirectX::XMLoadFloat3(&eye)));
    DirectX::XMFLOAT3 behind{};
    DirectX::XMStoreFloat3(&behind, DirectX::XMVectorSubtract(
        DirectX::XMLoadFloat3(&eye), DirectX::XMVectorScale(forward, 10.0f)));
    expect(!sphereVisible({behind, 1}, frustum), "sphere behind");
    expect(withinDistance({{10, 0, 0}, 4}, {0, 0, 0}, 6), "nearest bounds point determines distance");
    expect(!withinDistance({{10, 0, 0}, 3}, {0, 0, 0}, 6), "distant bounds are rejected");
}

void testOddMipReductionAndPriority() {
    const std::vector<float> odd = {1, 2, 3, 4, 5, 6, 7, 8, 9};
    expectNear(reduceFarthestDepth(odd, 3, 3, 1, 1), 1.0, 0.0,
               "odd reversed-Z mip keeps farthest depth");
    expectNear(reduceFarthestDepth(odd, 3, 3, 0, 0), 1.0, 0.0,
               "reduction is conservative at the origin");

    const std::vector<PrioritizedObject> objects = {
        {"body", false, 1, 0}, {"player", true, 100, 1}, {"near", false, 2, 2}};
    std::uint32_t overflow = 0;
    const auto retained = prioritizedIndices(objects, 2, overflow);
    expect(retained.size() == 2 && retained[0] == 1 && retained[1] == 0, "critical then distance");
    expect(overflow == 1, "overflow is counted");
    expect(prioritizedIndices(objects, 0, overflow).empty() && overflow == 3, "zero capacity is bounded");
}

} // namespace

int main() {
    try {
        testFrustumAndDistanceBoundaries();
        testOddMipReductionAndPriority();
        std::cout << "visibility_tests: 2 passed\n";
        return 0;
    } catch (const std::exception& error) {
        std::cerr << "visibility_tests: FAIL: " << error.what() << '\n';
        return 1;
    }
}
