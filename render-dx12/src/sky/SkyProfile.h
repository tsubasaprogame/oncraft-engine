#pragma once

#include <array>
#include <chrono>
#include <filesystem>
#include <functional>
#include <iosfwd>
#include <string>
#include <string_view>
#include <vector>

constexpr size_t kMaxNebulaLayers = 4;
constexpr size_t kMaxStarLayers = 3;

enum class SkyQuality { High, Lite };

struct SkyPalette {
    std::string name = "DEEP";
    unsigned voidColor = 0x01040B;
    unsigned shadow = 0x06151D;
    unsigned mid = 0x14677A;
    unsigned core = 0x8FF8E8;
    unsigned accent = 0x743A86;
    unsigned starWarm = 0xFFD7A3;
    unsigned starCool = 0xB9D8FF;
};

struct NebulaLayer {
    bool enabled = true;
    float depth = 1.0f;
    float parallax = 1.0f;
    float scale = 2.0f;
    float density = 1.0f;
    float opacity = 1.0f;
    float warp = 0.6f;
    int detail = 4;
    float rotationDegreesPerSecond = 0.0f;
    std::array<float, 3> driftPerSecond{0.0f, 0.0f, 0.0f};
    float evolutionSpeed = 0.0f;
    std::array<float, 3> colorWeights{1.0f, 1.0f, 1.0f};
};

struct StarLayer {
    bool enabled = true;
    float density = 1.0f;
    float size = 1.0f;
    float brightness = 1.0f;
    float depth = 1.0f;
    float parallax = 1.0f;
    float rotationDegreesPerSecond = 0.0f;
    std::array<float, 3> driftPerSecond{0.0f, 0.0f, 0.0f};
    int seedOffset = 0;
};

struct GalaxySettings {
    bool enabled = true;
    std::array<float, 3> center{0.62f, 0.22f, -0.75f};
    float depth = 3.0f;
    float parallax = 0.4f;
    float angularSizeDegrees = 48.0f;
    float tiltDegrees = 62.0f;
    float rollDegrees = -24.0f;
    int arms = 4;
    float twist = 5.5f;
    float core = 1.2f;
    float disk = 0.7f;
    float dust = 0.8f;
    float rotationDegreesPerSecond = 0.001f;
    std::array<float, 3> driftPerSecond{0.0f, 0.0f, 0.0f};
    int seedOffset = 0;
};

enum class LayeredBlend { Alpha, Additive };

struct LayeredPanorama {
    bool enabled = true;
    float depth = 1.0f;
    float opacity = 1.0f;
    float rotationDegreesPerSecond = 0.0f;
    std::array<float, 3> driftPerSecond{0.0f, 0.0f, 0.0f};
    LayeredBlend blend = LayeredBlend::Alpha;
};

struct LayeredGalaxySettings {
    bool enabled = true;
    std::array<float, 3> center{-0.359349f, -0.211384f, -0.908925f};
    float depth = 24.0f;
    float angularSizeDegrees = 34.0f;
    float tiltDegrees = 58.0f;
    float rollDegrees = -18.0f;
    float opacity = 0.9f;
    float rotationDegreesPerSecond = 0.001f;
    std::array<float, 3> driftPerSecond{0.0f, 0.0f, 0.0f};
};

struct LayeredSkySettings {
    std::vector<LayeredPanorama> layers;
    std::vector<StarLayer> stars;
    LayeredGalaxySettings galaxy;

    LayeredSkySettings();
};

std::array<int, 8> layeredCompositionOrder(const LayeredSkySettings& settings);

struct SkyProfile {
    int version = 1;
    SkyQuality quality = SkyQuality::High;
    int seed = 1337;
    float nebulaIntensity = 1.0f;
    float starIntensity = 1.0f;
    float animationSpeed = 1.0f;
    float parallaxStrength = 1.0f;
    SkyPalette palette;
    std::vector<NebulaLayer> nebulaLayers;
    std::vector<StarLayer> starLayers;
    GalaxySettings galaxy;
    LayeredSkySettings layeredSky;
};

SkyProfile parseSkyProfile(std::string_view text);
SkyProfile loadDefaultSkyProfile(const std::filesystem::path& path);

class SkyProfileStore {
public:
    using Clock = std::function<std::chrono::steady_clock::time_point()>;

    SkyProfileStore(
        SkyProfile initial,
        std::filesystem::path watchedPath = {},
        bool watch = false,
        std::ostream* warnings = nullptr,
        Clock clock = {});
    const SkyProfile& current();

private:
    SkyProfile lastValid_;
    std::filesystem::path watchedPath_;
    bool watch_ = false;
    std::ostream* warnings_ = nullptr;
    Clock clock_;
    std::string lastContent_;
    std::chrono::steady_clock::time_point lastCheck_{};
};
