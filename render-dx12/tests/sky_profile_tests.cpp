#include "sky/SkyProfile.h"

#include <chrono>
#include <filesystem>
#include <fstream>
#include <functional>
#include <sstream>
#include <stdexcept>
#include <string>

namespace {
void expect(bool condition, const char* message) {
    if (!condition) throw std::runtime_error(message);
}

template <typename Action>
void expectThrows(Action action, const char* message) {
    try {
        action();
    } catch (const std::exception&) {
        return;
    }
    throw std::runtime_error(message);
}

void writeProfile(
    const std::filesystem::path& path,
    const std::string& text,
    std::filesystem::file_time_type timestamp) {
    std::ofstream(path, std::ios::trunc) << text;
    std::filesystem::last_write_time(path, timestamp);
}
}

int main() {
    try {
        const auto defaults = parseSkyProfile(R"({"version":1})");
        expect(defaults.version == 1, "default version");
        expect(defaults.seed == 1337, "default seed");
        expect(defaults.layeredSky.layers.size() == 4, "default layered panoramas");
        expect(defaults.layeredSky.stars.size() == 3, "default layered stars");
        expect(defaults.layeredSky.galaxy.enabled, "default layered galaxy");
        const auto order = layeredCompositionOrder(defaults.layeredSky);
        expect((order == std::array<int, 8>{0, 1, 4, 2, 5, 6, 3, 7}), "layered composition order");
        expect(defaults.layeredSky.layers.size() == 4, "default layered panoramas");
        expect(defaults.layeredSky.layers[0].depth == 12.0f, "default haze depth");
        expect(defaults.layeredSky.layers[1].blend == LayeredBlend::Additive, "default emission blend");
        expect(defaults.layeredSky.galaxy.depth == 24.0f, "default layered galaxy depth");
        expectThrows([] { parseSkyProfile(R"({"version":1,"layeredSky":{"layers":[{"blend":"multiply"}]}})"); }, "invalid layered blend");
        expectThrows([] { parseSkyProfile(R"({"version":1,"layeredSky":{"layers":[{"depth":0}]}})"); }, "invalid layered depth");
        expectThrows([] { parseSkyProfile(R"({"version":1,"layeredSky":{"galaxy":{"depth":20}}})"); }, "duplicate layered depth");
        expectThrows([] { parseSkyProfile(R"({"version":1,"layeredSky":{"layers":[{"opacity":"bright"}]}})"); }, "nonnumeric layered opacity");

        const auto parsed = parseSkyProfile(
            R"({"version":1,"seed":9,"palette":{"colors":{"core":"#ff0080"}},"layeredSky":{"layers":[{"depth":10,"rotationDegreesPerSecond":2.5}]},"nebulaLayers":[],"starLayers":[],"galaxy":{"enabled":false}})");
        expect(parsed.seed == 9, "seed");
        expect(parsed.layeredSky.layers[0].depth == 10.0f, "layered depth");
        expect(parsed.layeredSky.layers[0].rotationDegreesPerSecond == 2.5f, "rotation");
        expect(parsed.layeredSky.galaxy.enabled, "legacy galaxy is ignored");
        expect(parsed.palette.core == 0xFF0080, "custom color");
        expectThrows([] { parseSkyProfile(R"({"version":2})"); }, "unsupported version");
        expectThrows([] { parseSkyProfile(R"({"version":1,"palette":{"colors":{"core":"red"}}})"); }, "invalid color");

        const auto path = std::filesystem::temp_directory_path() / "oncraft-sky-profile-store-test.json";
        const auto initialTime = std::filesystem::file_time_type::clock::now();
        writeProfile(path, R"({"version":1,"seed":10})", initialTime);
        std::chrono::steady_clock::time_point now{};
        std::ostringstream warnings;
        SkyProfileStore store(
            parseSkyProfile(R"({"version":1,"seed":1})"), path, true, &warnings,
            [&now] { return now; });
        expect(store.current().seed == 10, "initial watched profile");

        writeProfile(path, "{broken", initialTime + std::chrono::seconds(1));
        now += std::chrono::seconds(2);
        expect(store.current().seed == 10, "invalid profile preserves last valid");
        expect(!warnings.str().empty(), "invalid profile warning");

        writeProfile(path, R"({"version":1,"seed":12})", initialTime + std::chrono::seconds(2));
        now += std::chrono::seconds(2);
        expect(store.current().seed == 12, "valid profile replaces last valid");

        writeProfile(path, R"({"version":1,"seed":13})", initialTime + std::chrono::seconds(3));
        expect(store.current().seed == 12, "poll interval prevents repeated disk reads");
        now += std::chrono::seconds(2);
        expect(store.current().seed == 13, "valid profile after polling interval");

        writeProfile(path, R"({"version":1,"seed":14})", initialTime + std::chrono::seconds(3));
        now += std::chrono::seconds(2);
        expect(store.current().seed == 14, "same timestamp with changed content reloads profile");
        std::filesystem::remove(path);
        return 0;
    } catch (const std::exception& error) {
        fprintf(stderr, "sky_profile_tests: %s\n", error.what());
        return 1;
    }
}
