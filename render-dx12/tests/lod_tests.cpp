#include <cmath>
#include <iostream>
#include <stdexcept>
#include <string>

#include "render/LodSelection.h"

namespace {

void expect(bool condition, const char* message) {
    if (!condition) throw std::runtime_error(message);
}

void expectNear(double actual, double expected, double tolerance, const char* message) {
    if (std::abs(actual - expected) > tolerance) {
        throw std::runtime_error(std::string(message) + ": actual=" + std::to_string(actual)
            + ", expected=" + std::to_string(expected));
    }
}

void testProjectedSize() {
    expectNear(projectedDiameterPixels(2.0f, 10.0f, 1.7320508f, 1080),
        374.123, 0.01, "projected diameter");
    expect(projectedDiameterPixels(2.0f, -1.0f, 1.7320508f, 1080) > 1000000.0f,
        "behind camera uses conservative depth clamp");
}

void testHysteresis() {
    using R = RenderRepresentation;
    expect(selectRepresentation(200, R::Lod0) == R::Lod0, "large LOD0");
    expect(selectRepresentation(159, R::Lod0) == R::Lod1, "enter LOD1");
    expect(selectRepresentation(170, R::Lod1) == R::Lod1, "LOD1 hold");
    expect(selectRepresentation(181, R::Lod1) == R::Lod0, "leave LOD1");
    expect(selectRepresentation(31, R::Lod1) == R::Impostor, "enter impostor");
    expect(selectRepresentation(36, R::Impostor) == R::Impostor, "impostor hold");
    expect(selectRepresentation(41, R::Impostor) == R::Lod1, "leave impostor");
    expect(selectRepresentation(20, R::Lod0) == R::Impostor, "direct LOD0 to impostor");
    expect(selectRepresentation(200, R::Impostor) == R::Lod0, "direct impostor to LOD0");
    expect(selectRepresentation(100, static_cast<R>(99)) == R::Lod1,
        "invalid previous value falls back to LOD0 thresholds");
}

} // namespace

int main() {
    try {
        testProjectedSize();
        testHysteresis();
        std::cout << "lod_tests: 2 passed\n";
        return 0;
    } catch (const std::exception& error) {
        std::cerr << "lod_tests: FAIL: " << error.what() << '\n';
        return 1;
    }
}
