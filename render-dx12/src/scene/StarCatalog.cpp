#include "scene/StarCatalog.h"

#include <algorithm>
#include <cmath>
#include <fstream>
#include <iostream>
#include <stdexcept>
#include <vector>

namespace {
constexpr const char* kHeader = "id,ra_deg,dec_deg,parallax_mas,magnitude,color_index";

std::ostream& warningStream(std::ostream* warnings) {
    return warnings ? *warnings : std::cerr;
}

std::vector<std::string> split(const std::string& line) {
    std::vector<std::string> fields;
    std::size_t start = 0;
    while (true) {
        const std::size_t comma = line.find(',', start);
        if (comma == std::string::npos) {
            fields.push_back(line.substr(start));
            return fields;
        }
        fields.push_back(line.substr(start, comma - start));
        start = comma + 1;
    }
}

double number(const std::string& text) {
    if (text.empty()) throw std::invalid_argument("empty number");
    std::size_t consumed = 0;
    const double value = std::stod(text, &consumed);
    if (consumed != text.size() || !std::isfinite(value)) {
        throw std::invalid_argument("invalid number");
    }
    return value;
}

std::optional<StarRecord> parse(const std::string& line) {
    const auto fields = split(line);
    if (fields.size() != 6) return std::nullopt;
    try {
        StarRecord star;
        star.id = fields[0];
        star.raDegrees = number(fields[1]);
        star.decDegrees = number(fields[2]);
        star.parallaxMas = number(fields[3]);
        star.magnitude = number(fields[4]);
        if (!fields[5].empty()) star.colorIndex = number(fields[5]);
        if (star.id.empty() || star.raDegrees < 0.0 || star.raDegrees >= 360.0 ||
            star.decDegrees < -90.0 || star.decDegrees > 90.0 || star.parallaxMas <= 0.0) {
            return std::nullopt;
        }
        return star;
    } catch (const std::exception&) {
        return std::nullopt;
    }
}
}

StarCatalog StarCatalog::load(const std::filesystem::path& path, std::ostream* warnings) {
    std::ifstream input(path);
    if (!input) {
        warningStream(warnings) << "Star catalog is unavailable; using dark background: "
                                << path.string() << '\n';
        return {};
    }
    return load(input, warnings);
}

StarCatalog StarCatalog::load(std::istream& input, std::ostream* warnings) {
    StarCatalog catalog;
    try {
        std::string line;
        if (!std::getline(input, line)) throw std::runtime_error("empty catalog");
        if (!line.empty() && line.back() == '\r') line.pop_back();
        if (line != kHeader) throw std::runtime_error("invalid star catalog header");
        while (std::getline(input, line)) {
            if (!line.empty() && line.back() == '\r') line.pop_back();
            auto star = parse(line);
            if (star) catalog.stars.push_back(std::move(*star));
            else ++catalog.rejectedCount;
        }
        if (input.bad()) throw std::runtime_error("catalog read failure");
    } catch (const std::exception& error) {
        warningStream(warnings) << "Star catalog is unreadable; using dark background: "
                                << error.what() << '\n';
        return {};
    }
    if (catalog.rejectedCount > 0) {
        warningStream(warnings) << "Star catalog loaded=" << catalog.stars.size()
                                << " rejected=" << catalog.rejectedCount << '\n';
    }
    return catalog;
}

DirectX::XMFLOAT3 starDirection(const StarRecord& star) {
    constexpr double pi = 3.14159265358979323846;
    const double ra = star.raDegrees * pi / 180.0;
    const double dec = star.decDegrees * pi / 180.0;
    const double radius = std::cos(dec);
    return {
        static_cast<float>(radius * std::cos(ra)),
        static_cast<float>(std::sin(dec)),
        static_cast<float>(-radius * std::sin(ra)),
    };
}

float starRenderDistance(const StarRecord& star) {
    const double distance = star.distancePc();
    return static_cast<float>(500.0 + 1000.0 * distance / (distance + 10.0));
}

DirectX::XMFLOAT3 starApparentPosition(
    const DirectX::XMFLOAT3& direction,
    float distance,
    const DirectX::XMFLOAT3& cameraPosition,
    float parallaxGain) {
    using namespace DirectX;
    const XMVECTOR ray = XMVector3Normalize(XMVectorAdd(
        XMVectorScale(XMLoadFloat3(&direction), distance),
        XMVectorScale(XMLoadFloat3(&cameraPosition), -parallaxGain)));
    XMFLOAT3 output;
    XMStoreFloat3(&output, XMVectorScale(ray, 1800.0f));
    return output;
}
