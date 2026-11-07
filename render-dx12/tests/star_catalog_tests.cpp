#include <cmath>
#include <iostream>
#include <sstream>
#include <stdexcept>
#include <string>

#include "scene/StarCatalog.h"

namespace {
void expect(bool condition, const char* message) {
    if (!condition) throw std::runtime_error(message);
}

void testResourceCatalog() {
    std::ostringstream warnings;
    const auto catalog = StarCatalog::load("render-dx12/assets/render/stars.csv", &warnings);
    expect(catalog.stars.size() == 49454, "resource catalog must contain 49,454 stars");
    expect(catalog.rejectedCount == 0, "resource catalog must not reject rows");
    expect(warnings.str().empty(), "valid resource catalog must not warn");
    for (const auto& star : catalog.stars) {
        const auto direction = starDirection(star);
        const float distance = starRenderDistance(star);
        expect(std::isfinite(direction.x) && std::isfinite(direction.y) && std::isfinite(direction.z),
               "star direction must be finite");
        expect(std::isfinite(distance) && distance >= 500.0f && distance < 1500.0f,
               "star render distance must be finite and bounded");
    }
}

void testMalformedRows() {
    std::istringstream input(
        "id,ra_deg,dec_deg,parallax_mas,magnitude,color_index\n"
        "valid,12.5,-30.0,25.0,4.2,0.65\n"
        "missing-fields,1,2\n"
        "bad-ra,360,0,25,4,\n"
        "bad-dec,0,-91,25,4,\n"
        "bad-parallax,0,0,0,4,\n"
        "bad-magnitude,0,0,25,nan,\n"
        "bad-color,0,0,25,4,inf\n"
        "no-color,180,90,10,-1.5,\n");
    const auto catalog = StarCatalog::load(input);
    expect(catalog.stars.size() == 2, "only valid catalog rows must survive");
    expect(catalog.rejectedCount == 6, "malformed rows must be counted");
    expect(catalog.stars[0].id == "valid" && catalog.stars[0].colorIndex.has_value(),
           "valid row with color must survive");
    expect(catalog.stars[1].id == "no-color" && !catalog.stars[1].colorIndex.has_value(),
           "empty color index must remain optional");
}

void testFallbacks() {
    std::ostringstream warnings;
    const auto absent = StarCatalog::load("render-dx12/assets/render/absent-stars.csv", &warnings);
    expect(absent.stars.empty() && absent.rejectedCount == 0, "absent catalog must use empty fallback");
    expect(warnings.str().find("unavailable") != std::string::npos, "absent catalog must warn");

    std::istringstream invalidHeader("wrong,header\n1,2,3,4,5,6\n");
    const auto invalid = StarCatalog::load(invalidHeader);
    expect(invalid.stars.empty() && invalid.rejectedCount == 0, "bad header must use empty fallback");
}

void testParallaxMapping() {
    StarRecord star{"test", 90.0, 0.0, 100.0, 1.0, 0.0};
    const auto direction = starDirection(star);
    expect(std::abs(direction.x) < 0.0001f && std::abs(direction.y) < 0.0001f &&
           std::abs(direction.z + 1.0f) < 0.0001f, "RA/Dec mapping must match OpenGL");
    expect(std::abs(starRenderDistance(star) - 1000.0f) < 0.001f,
           "ten parsec star must map to distance 1000");
    const DirectX::XMFLOAT3 camera{10.0f, 0.0f, 0.0f};
    const auto apparent = starApparentPosition(direction, 1000.0f, camera, 0.0f);
    expect(std::abs(apparent.x) < 0.001f && std::abs(apparent.z + 1800.0f) < 0.001f,
           "zero parallax gain must place star on shell");
}
}

int main() {
    try {
        testResourceCatalog();
        testMalformedRows();
        testFallbacks();
        testParallaxMapping();
        std::cout << "star_catalog_tests: 4 passed\n";
        return 0;
    } catch (const std::exception& error) {
        std::cerr << "star_catalog_tests: FAIL: " << error.what() << '\n';
        return 1;
    }
}
