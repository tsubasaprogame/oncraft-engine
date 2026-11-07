#pragma once

#include <cstddef>
#include <filesystem>
#include <istream>
#include <optional>
#include <ostream>
#include <string>
#include <vector>

#include <DirectXMath.h>

struct StarRecord {
    std::string id;
    double raDegrees = 0;
    double decDegrees = 0;
    double parallaxMas = 1;
    double magnitude = 0;
    std::optional<double> colorIndex;

    double distancePc() const { return 1000.0 / parallaxMas; }
};

struct StarCatalog {
    std::vector<StarRecord> stars;
    std::size_t rejectedCount = 0;

    static StarCatalog load(const std::filesystem::path& path, std::ostream* warnings = nullptr);
    static StarCatalog load(std::istream& input, std::ostream* warnings = nullptr);
};

DirectX::XMFLOAT3 starDirection(const StarRecord& star);
float starRenderDistance(const StarRecord& star);
DirectX::XMFLOAT3 starApparentPosition(
    const DirectX::XMFLOAT3& direction,
    float distance,
    const DirectX::XMFLOAT3& cameraPosition,
    float parallaxGain);
