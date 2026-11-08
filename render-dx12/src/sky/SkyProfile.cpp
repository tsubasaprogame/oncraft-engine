#include "sky/SkyProfile.h"

#include <algorithm>
#include <cctype>
#include <cmath>
#include <fstream>
#include <iostream>
#include <nlohmann/json.hpp>
#include <stdexcept>

namespace {
using Json = nlohmann::json;

float number(const Json& json, const char* key, float fallback, float minimum, float maximum) {
    const auto it = json.find(key);
    if (it == json.end() || !it->is_number()) return fallback;
    const double value = it->get<double>();
    if (!std::isfinite(value)) return fallback;
    return std::clamp(static_cast<float>(value), minimum, maximum);
}

int integer(const Json& json, const char* key, int fallback, long long minimum, long long maximum) {
    const auto it = json.find(key);
    if (it == json.end() || !it->is_number_integer()) return fallback;
    const auto value = it->get<long long>();
    return static_cast<int>(std::clamp(value, minimum, maximum));
}

bool boolean(const Json& json, const char* key, bool fallback) {
    const auto it = json.find(key);
    return it != json.end() && it->is_boolean() ? it->get<bool>() : fallback;
}

std::array<float, 3> vector3(
    const Json& json,
    const char* key,
    const std::array<float, 3>& fallback,
    float minimum,
    float maximum) {
    const auto it = json.find(key);
    if (it == json.end() || !it->is_array() || it->size() != 3) return fallback;
    std::array<float, 3> result{};
    for (size_t index = 0; index < 3; ++index) {
        const auto& item = (*it)[index];
        if (!item.is_number()) return fallback;
        const double value = item.get<double>();
        if (!std::isfinite(value)) return fallback;
        result[index] = std::clamp(static_cast<float>(value), minimum, maximum);
    }
    return result;
}

unsigned color(const Json& json, const char* key, unsigned fallback) {
    const auto it = json.find(key);
    if (it == json.end()) return fallback;
    if (!it->is_string()) throw std::invalid_argument(std::string("Sky color '") + key + "' must use #RRGGBB");
    const auto text = it->get<std::string>();
    const bool valid = text.size() == 7 && text[0] == '#' &&
        std::all_of(text.begin() + 1, text.end(), [](unsigned char value) { return std::isxdigit(value) != 0; });
    if (!valid) throw std::invalid_argument(std::string("Sky color '") + key + "' must use #RRGGBB");
    return static_cast<unsigned>(std::stoul(text.substr(1), nullptr, 16));
}

SkyPalette builtInPalette(std::string name) {
    std::transform(name.begin(), name.end(), name.begin(), [](unsigned char value) { return static_cast<char>(std::toupper(value)); });
    if (name == "DEEP") return {};
    if (name == "EMERALD") return {name, 0x010806, 0x071A12, 0x14705A, 0x9AF5C8, 0x708B32, 0xFFE0A3, 0xC4FFE8};
    if (name == "EMBER") return {name, 0x090302, 0x1D0805, 0x8E2C13, 0xFFD08A, 0x6E1E38, 0xFFE1B0, 0xC5D8FF};
    if (name == "VIOLET") return {name, 0x06020C, 0x170823, 0x71348E, 0xF2B4FF, 0x246B9A, 0xFFD0E2, 0xC0D4FF};
    if (name == "ICE") return {name, 0x01050A, 0x081522, 0x3B7195, 0xE4FAFF, 0x536BA8, 0xFFF0D4, 0xC7E9FF};
    std::cerr << "Unknown sky palette '" << name << "', using DEEP\n";
    return {};
}

SkyPalette parsePalette(const Json& json) {
    auto palette = builtInPalette(json.value("name", "DEEP"));
    const auto colors = json.contains("colors") && json["colors"].is_object() ? json["colors"] : Json::object();
    palette.voidColor = color(colors, "void", palette.voidColor);
    palette.shadow = color(colors, "shadow", palette.shadow);
    palette.mid = color(colors, "mid", palette.mid);
    palette.core = color(colors, "core", palette.core);
    palette.accent = color(colors, "accent", palette.accent);
    palette.starWarm = color(colors, "starWarm", palette.starWarm);
    palette.starCool = color(colors, "starCool", palette.starCool);
    return palette;
}

std::vector<NebulaLayer> defaultNebula() {
    return {
        {true, 5.0f, 0.2f, 1.0f, 0.7f, 0.32f, 1.2f, 4, 0.001f, {0.0005f, 0.0f, 0.0002f}, 0.002f, {0.4f, 0.25f, 0.7f}},
        {true, 1.8f, 0.7f, 2.2f, 1.1f, 0.75f, 1.8f, 5, -0.002f, {-0.001f, 0.0003f, 0.0f}, 0.004f, {1.0f, 1.0f, 0.6f}},
        {true, 0.7f, 1.4f, 4.2f, 0.8f, 0.32f, 2.4f, 4, 0.004f, {0.002f, -0.0005f, 0.001f}, -0.003f, {0.6f, 1.2f, 1.0f}},
    };
}

std::vector<StarLayer> defaultStars() {
    return {
        {true, 0.8f, 1.0f, 0.8f, 5.0f, 0.2f, 0.0005f, {0.0f, 0.0f, 0.0f}, 11},
        {true, 0.35f, 1.8f, 1.2f, 2.0f, 0.65f, -0.001f, {0.0f, 0.0f, 0.0f}, 29},
        {true, 0.08f, 3.0f, 2.0f, 0.8f, 1.2f, 0.002f, {0.0f, 0.0f, 0.0f}, 47},
    };
}

NebulaLayer parseNebula(const Json& json, const NebulaLayer& base) {
    auto layer = base;
    layer.enabled = boolean(json, "enabled", base.enabled);
    layer.depth = number(json, "depth", base.depth, 0.25f, 8.0f);
    layer.parallax = number(json, "parallax", base.parallax, 0.0f, 4.0f);
    layer.scale = number(json, "scale", base.scale, 0.1f, 12.0f);
    layer.density = number(json, "density", base.density, 0.0f, 2.0f);
    layer.opacity = number(json, "opacity", base.opacity, 0.0f, 2.0f);
    layer.warp = number(json, "warp", base.warp, 0.0f, 3.0f);
    layer.detail = integer(json, "detail", base.detail, 1, 6);
    layer.rotationDegreesPerSecond = number(json, "rotationDegreesPerSecond", base.rotationDegreesPerSecond, -30.0f, 30.0f);
    layer.driftPerSecond = vector3(json, "driftPerSecond", base.driftPerSecond, -1.0f, 1.0f);
    layer.evolutionSpeed = number(json, "evolutionSpeed", base.evolutionSpeed, -2.0f, 2.0f);
    layer.colorWeights = vector3(json, "colorWeights", base.colorWeights, 0.0f, 4.0f);
    return layer;
}

StarLayer parseStar(const Json& json, const StarLayer& base) {
    auto layer = base;
    layer.enabled = boolean(json, "enabled", base.enabled);
    layer.density = number(json, "density", base.density, 0.0f, 2.0f);
    layer.size = number(json, "size", base.size, 0.1f, 8.0f);
    layer.brightness = number(json, "brightness", base.brightness, 0.0f, 4.0f);
    layer.depth = number(json, "depth", base.depth, 0.25f, 8.0f);
    layer.parallax = number(json, "parallax", base.parallax, 0.0f, 4.0f);
    layer.rotationDegreesPerSecond = number(json, "rotationDegreesPerSecond", base.rotationDegreesPerSecond, -30.0f, 30.0f);
    layer.driftPerSecond = vector3(json, "driftPerSecond", base.driftPerSecond, -1.0f, 1.0f);
    layer.seedOffset = integer(json, "seedOffset", base.seedOffset, INT32_MIN, INT32_MAX);
    return layer;
}

GalaxySettings parseGalaxy(const Json& json) {
    GalaxySettings galaxy;
    galaxy.enabled = boolean(json, "enabled", galaxy.enabled);
    galaxy.center = vector3(json, "center", galaxy.center, -1.0f, 1.0f);
    galaxy.depth = number(json, "depth", galaxy.depth, 0.25f, 8.0f);
    galaxy.parallax = number(json, "parallax", galaxy.parallax, 0.0f, 4.0f);
    galaxy.angularSizeDegrees = number(json, "angularSizeDegrees", galaxy.angularSizeDegrees, 1.0f, 120.0f);
    galaxy.tiltDegrees = number(json, "tiltDegrees", galaxy.tiltDegrees, -85.0f, 85.0f);
    galaxy.rollDegrees = number(json, "rollDegrees", galaxy.rollDegrees, -180.0f, 180.0f);
    galaxy.arms = integer(json, "arms", galaxy.arms, 2, 6);
    galaxy.twist = number(json, "twist", galaxy.twist, 0.0f, 12.0f);
    galaxy.core = number(json, "core", galaxy.core, 0.0f, 3.0f);
    galaxy.disk = number(json, "disk", galaxy.disk, 0.0f, 3.0f);
    galaxy.dust = number(json, "dust", galaxy.dust, 0.0f, 2.0f);
    galaxy.rotationDegreesPerSecond = number(json, "rotationDegreesPerSecond", galaxy.rotationDegreesPerSecond, -30.0f, 30.0f);
    galaxy.driftPerSecond = vector3(json, "driftPerSecond", galaxy.driftPerSecond, -1.0f, 1.0f);
    galaxy.seedOffset = integer(json, "seedOffset", galaxy.seedOffset, INT32_MIN, INT32_MAX);
    return galaxy;
}

float strictNumber(const Json& json, const char* key, float fallback, float minimum, float maximum) {
    const auto it = json.find(key);
    if (it == json.end()) return fallback;
    if (!it->is_number() || !std::isfinite(it->get<double>())) {
        throw std::invalid_argument(std::string("layeredSky.") + key + " must be finite numeric");
    }
    const auto value = static_cast<float>(it->get<double>());
    if (value < minimum || value > maximum) {
        throw std::invalid_argument(std::string("layeredSky.") + key + " is outside its allowed range");
    }
    return value;
}

bool strictBoolean(const Json& json, const char* key, bool fallback) {
    const auto it = json.find(key);
    if (it == json.end()) return fallback;
    if (!it->is_boolean()) throw std::invalid_argument(std::string("layeredSky.") + key + " must be boolean");
    return it->get<bool>();
}

int strictInteger(const Json& json, const char* key, int fallback) {
    const auto it = json.find(key);
    if (it == json.end()) return fallback;
    if (!it->is_number_integer()) throw std::invalid_argument(std::string("layeredSky.") + key + " must be an integer");
    const auto value = it->get<long long>();
    if (value < INT32_MIN || value > INT32_MAX) {
        throw std::invalid_argument(std::string("layeredSky.") + key + " is outside its allowed range");
    }
    return static_cast<int>(value);
}

std::array<float, 3> strictVector3(
    const Json& json,
    const char* key,
    const std::array<float, 3>& fallback,
    float minimum,
    float maximum) {
    const auto it = json.find(key);
    if (it == json.end()) return fallback;
    if (!it->is_array() || it->size() != 3) {
        throw std::invalid_argument(std::string("layeredSky.") + key + " must contain three numbers");
    }
    std::array<float, 3> result{};
    for (size_t index = 0; index < 3; ++index) {
        const auto& item = (*it)[index];
        if (!item.is_number() || !std::isfinite(item.get<double>())) {
            throw std::invalid_argument(std::string("layeredSky.") + key + " must be finite numeric");
        }
        result[index] = static_cast<float>(item.get<double>());
        if (result[index] < minimum || result[index] > maximum) {
            throw std::invalid_argument(std::string("layeredSky.") + key + " is outside its allowed range");
        }
    }
    return result;
}

LayeredSkySettings parseLayeredSky(const Json& root) {
    LayeredSkySettings defaults;
    if (!root.contains("layeredSky")) return defaults;
    const auto& json = root["layeredSky"];
    if (!json.is_object()) throw std::invalid_argument("layeredSky must be an object");
    LayeredSkySettings result = defaults;
    if (json.contains("layers")) {
        if (!json["layers"].is_array()) throw std::invalid_argument("layeredSky.layers must be an array");
        result.layers.clear();
        size_t index = 0;
        for (const auto& child : json["layers"]) {
            if (index == kMaxNebulaLayers) break;
            const auto& base = defaults.layers[index];
            LayeredPanorama layer;
            layer.enabled = strictBoolean(child, "enabled", base.enabled);
            layer.depth = strictNumber(child, "depth", base.depth, 0.01f, 1000.0f);
            layer.opacity = strictNumber(child, "opacity", base.opacity, 0.0f, 1.0f);
            layer.rotationDegreesPerSecond = strictNumber(
                child, "rotationDegreesPerSecond", base.rotationDegreesPerSecond, -30.0f, 30.0f);
            layer.driftPerSecond = strictVector3(child, "driftPerSecond", base.driftPerSecond, -1.0f, 1.0f);
            std::string blend = child.value(
                "blend", std::string(base.blend == LayeredBlend::Alpha ? "alpha" : "additive"));
            std::transform(blend.begin(), blend.end(), blend.begin(), [](unsigned char value) {
                return static_cast<char>(std::tolower(value));
            });
            if (blend == "alpha") layer.blend = LayeredBlend::Alpha;
            else if (blend == "additive") layer.blend = LayeredBlend::Additive;
            else throw std::invalid_argument("layeredSky.blend must be alpha or additive");
            result.layers.push_back(layer);
            ++index;
        }
    }
    if (json.contains("stars")) {
        if (!json["stars"].is_array()) throw std::invalid_argument("layeredSky.stars must be an array");
        result.stars.clear();
        size_t index = 0;
        for (const auto& child : json["stars"]) {
            if (index == kMaxStarLayers) break;
            const auto& base = defaults.stars[index];
            StarLayer star;
            star.enabled = strictBoolean(child, "enabled", base.enabled);
            star.density = strictNumber(child, "density", base.density, 0.0f, 4.0f);
            star.size = strictNumber(child, "size", base.size, 0.1f, 8.0f);
            star.brightness = strictNumber(child, "brightness", base.brightness, 0.0f, 4.0f);
            star.depth = strictNumber(child, "depth", base.depth, 0.01f, 1000.0f);
            star.parallax = 0.0f;
            star.rotationDegreesPerSecond = strictNumber(
                child, "rotationDegreesPerSecond", base.rotationDegreesPerSecond, -30.0f, 30.0f);
            star.driftPerSecond = strictVector3(child, "driftPerSecond", base.driftPerSecond, -1.0f, 1.0f);
            star.seedOffset = strictInteger(child, "seedOffset", base.seedOffset);
            result.stars.push_back(star);
            ++index;
        }
    }
    if (json.contains("galaxy")) {
        const auto& child = json["galaxy"];
        if (!child.is_object()) throw std::invalid_argument("layeredSky.galaxy must be an object");
        const auto& base = defaults.galaxy;
        auto& galaxy = result.galaxy;
        galaxy.enabled = strictBoolean(child, "enabled", base.enabled);
        galaxy.center = strictVector3(child, "center", base.center, -1.0f, 1.0f);
        const auto centerLength = std::sqrt(
            galaxy.center[0] * galaxy.center[0] + galaxy.center[1] * galaxy.center[1]
            + galaxy.center[2] * galaxy.center[2]);
        if (std::abs(centerLength - 1.0f) > 0.001f) {
            throw std::invalid_argument("layeredSky.center must be a unit vector");
        }
        galaxy.depth = strictNumber(child, "depth", base.depth, 0.01f, 1000.0f);
        galaxy.angularSizeDegrees = strictNumber(child, "angularSizeDegrees", base.angularSizeDegrees, 1.0f, 120.0f);
        galaxy.tiltDegrees = strictNumber(child, "tiltDegrees", base.tiltDegrees, -85.0f, 85.0f);
        galaxy.rollDegrees = strictNumber(child, "rollDegrees", base.rollDegrees, -180.0f, 180.0f);
        galaxy.opacity = strictNumber(child, "opacity", base.opacity, 0.0f, 1.0f);
        galaxy.rotationDegreesPerSecond = strictNumber(
            child, "rotationDegreesPerSecond", base.rotationDegreesPerSecond, -30.0f, 30.0f);
        galaxy.driftPerSecond = strictVector3(child, "driftPerSecond", base.driftPerSecond, -1.0f, 1.0f);
    }
    std::vector<float> depths;
    if (result.galaxy.enabled) depths.push_back(result.galaxy.depth);
    for (const auto& star : result.stars) if (star.enabled) depths.push_back(star.depth);
    for (const auto& layer : result.layers) if (layer.enabled) depths.push_back(layer.depth);
    std::sort(depths.begin(), depths.end());
    if (std::adjacent_find(depths.begin(), depths.end()) != depths.end()) {
        throw std::invalid_argument("layeredSky enabled object depths must be unique");
    }
    return result;
}

std::string readText(const std::filesystem::path& path) {
    std::ifstream input(path, std::ios::binary);
    if (!input) throw std::runtime_error("Unable to read sky profile: " + path.string());
    return {std::istreambuf_iterator<char>(input), std::istreambuf_iterator<char>()};
}
}

LayeredSkySettings::LayeredSkySettings()
    : layers{
        {true, 12.0f, 0.75f, 0.0004f, {0.0002f, 0.0f, 0.0001f}, LayeredBlend::Alpha},
        {true, 7.0f, 0.95f, -0.0007f, {-0.0003f, 0.0001f, 0.0f}, LayeredBlend::Additive},
        {true, 4.0f, 0.90f, 0.0011f, {0.0005f, -0.0001f, 0.0002f}, LayeredBlend::Alpha},
        {true, 2.0f, 0.85f, -0.0018f, {-0.0007f, 0.0002f, 0.0f}, LayeredBlend::Additive},
    }, stars{
        {true, 1.2f, 1.1f, 1.0f, 20.0f, 0.0f, 0.0003f, {0.0f, 0.0f, 0.0f}, 101},
        {true, 0.75f, 1.8f, 1.3f, 9.0f, 0.0f, -0.0006f, {0.0f, 0.0f, 0.0f}, 211},
        {true, 0.25f, 2.8f, 1.8f, 3.0f, 0.0f, 0.001f, {0.0f, 0.0f, 0.0f}, 307},
    } {
}

std::array<int, 8> layeredCompositionOrder(const LayeredSkySettings& settings) {
    std::vector<std::pair<int, float>> objects;
    if (settings.galaxy.enabled) objects.emplace_back(0, settings.galaxy.depth);
    for (size_t index = 0; index < std::min(settings.stars.size(), kMaxStarLayers); ++index) {
        if (settings.stars[index].enabled) objects.emplace_back(static_cast<int>(index + 1), settings.stars[index].depth);
    }
    for (size_t index = 0; index < std::min(settings.layers.size(), kMaxNebulaLayers); ++index) {
        if (settings.layers[index].enabled) objects.emplace_back(static_cast<int>(index + 4), settings.layers[index].depth);
    }
    std::sort(objects.begin(), objects.end(), [](const auto& left, const auto& right) {
        return left.second > right.second;
    });
    std::array<int, 8> order{};
    order.fill(-1);
    for (size_t index = 0; index < objects.size(); ++index) order[index] = objects[index].first;
    return order;
}

SkyProfile parseSkyProfile(std::string_view text) {
    const auto json = Json::parse(text);
    if (!json.is_object()) throw std::invalid_argument("Sky profile must be a JSON object");
    const auto version = json.find("version");
    if (version == json.end() || !version->is_number_integer() || version->get<int>() != 1) {
        throw std::invalid_argument("Unsupported sky profile version; expected 1");
    }

    SkyProfile profile;
    auto quality = json.value("quality", "HIGH");
    std::transform(quality.begin(), quality.end(), quality.begin(), [](unsigned char value) { return static_cast<char>(std::toupper(value)); });
    if (quality == "LITE") profile.quality = SkyQuality::Lite;
    else if (quality != "HIGH") std::cerr << "Unknown sky quality '" << quality << "', using HIGH\n";
    profile.seed = integer(json, "seed", 1337, 0, INT32_MAX);
    profile.nebulaIntensity = number(json, "nebulaIntensity", 1.0f, 0.0f, 2.0f);
    profile.starIntensity = number(json, "starIntensity", 1.0f, 0.0f, 2.0f);
    profile.animationSpeed = number(json, "animationSpeed", 1.0f, 0.0f, 3.0f);
    profile.parallaxStrength = number(json, "parallaxStrength", 1.0f, 0.0f, 4.0f);
    profile.palette = parsePalette(json.contains("palette") && json["palette"].is_object() ? json["palette"] : Json::object());

    const auto nebulaDefaults = defaultNebula();
    const auto starDefaults = defaultStars();
    if (json.contains("nebulaLayers") && json["nebulaLayers"].is_array()) {
        size_t index = 0;
        for (const auto& layer : json["nebulaLayers"]) {
            if (index == kMaxNebulaLayers) break;
            profile.nebulaLayers.push_back(parseNebula(layer, index < nebulaDefaults.size() ? nebulaDefaults[index] : NebulaLayer{}));
            ++index;
        }
    } else {
        profile.nebulaLayers = nebulaDefaults;
    }
    if (json.contains("starLayers") && json["starLayers"].is_array()) {
        size_t index = 0;
        for (const auto& layer : json["starLayers"]) {
            if (index == kMaxStarLayers) break;
            profile.starLayers.push_back(parseStar(layer, index < starDefaults.size() ? starDefaults[index] : StarLayer{}));
            ++index;
        }
    } else {
        profile.starLayers = starDefaults;
    }
    profile.galaxy = parseGalaxy(json.contains("galaxy") && json["galaxy"].is_object() ? json["galaxy"] : Json::object());
    profile.layeredSky = parseLayeredSky(json);
    return profile;
}

SkyProfile loadDefaultSkyProfile(const std::filesystem::path& path) {
    return parseSkyProfile(readText(path));
}
