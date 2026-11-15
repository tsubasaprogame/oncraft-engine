#include "diagnostics/BenchmarkReport.h"

#include <algorithm>
#include <cmath>
#include <filesystem>
#include <fstream>
#include <iomanip>
#include <sstream>

namespace {

std::string jsonString(const std::string& value) {
    std::string out;
    out.reserve(value.size() + 2);
    out.push_back('"');
    for (const char ch : value) {
        switch (ch) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (static_cast<unsigned char>(ch) < 0x20) {
                    std::ostringstream escaped;
                    escaped << "\\u" << std::hex << std::setw(4) << std::setfill('0')
                            << static_cast<int>(static_cast<unsigned char>(ch));
                    out += escaped.str();
                } else {
                    out.push_back(ch);
                }
        }
    }
    out.push_back('"');
    return out;
}

std::string numberOrNull(const std::optional<double>& value) {
    if (!value || !std::isfinite(*value)) return "null";
    std::ostringstream out;
    out << std::fixed << std::setprecision(3) << *value;
    return out.str();
}

std::string integerOrNull(const std::optional<long long>& value) {
    return value ? std::to_string(*value) : "null";
}

std::string integerOrNull(const std::optional<int>& value) {
    return value ? std::to_string(*value) : "null";
}

std::string stringOrNull(const std::optional<std::string>& value) {
    return value && !value->empty() ? jsonString(*value) : "null";
}

double average(const std::vector<double>& values) {
    if (values.empty()) return 0.0;
    double sum = 0.0;
    for (const double value : values) sum += value;
    return sum / static_cast<double>(values.size());
}

} // namespace

std::optional<double> benchmarkPercentile(const std::vector<double>& values, double fraction) {
    if (values.empty() || !(fraction > 0.0 && fraction <= 1.0)) return std::nullopt;
    std::vector<double> ordered = values;
    std::sort(ordered.begin(), ordered.end());
    const auto index = static_cast<std::size_t>(std::max(1.0,
        std::ceil(static_cast<double>(ordered.size()) * fraction))) - 1;
    return ordered[std::min(index, ordered.size() - 1)];
}

std::vector<std::string> benchmarkLimitations(const BenchmarkReportInput& input) {
    std::vector<std::string> out = input.limitations;
    const auto& meta = input.meta;
    const auto add = [&out](const std::string& note) {
        if (!note.empty() && std::find(out.begin(), out.end(), note) == out.end()) {
            out.push_back(note);
        }
    };
    if (meta.scene.empty() || meta.scene == "unknown") {
        add("scene: имя сцены не передано, отчёт несравним");
    }
    if (meta.seed == 0) add("seed: сид не передан, отчёт несравним");
    if (meta.commit.empty() || meta.commit == "unknown") {
        add("commit: SHA не передан");
    }
    if (meta.gpu.empty() || meta.gpu == "unknown") add("gpu: адаптер не определён");
    if (!meta.clientWidth || !meta.renderWidth) {
        add("clientWidth/renderWidth: размер кадра неизвестен");
    }
    if (input.frameTimesMs.size() < 2) {
        add("frame percentiles: нужно минимум два интервала");
    }
    if (input.gpuTimesMs.empty()) {
        add("gpuSamples: GPU timestamps недоступны");
    }
    if (input.sdkVersions.empty()) {
        add("sdkVersions: клиент не записывает версии SDK");
    }
    return out;
}

std::string buildBenchmarkReportJson(const BenchmarkReportInput& input) {
    const auto& meta = input.meta;
    const auto frameP50 = benchmarkPercentile(input.frameTimesMs, 0.50);
    const auto frameP95 = benchmarkPercentile(input.frameTimesMs, 0.95);
    const auto frameP99 = benchmarkPercentile(input.frameTimesMs, 0.99);
    const auto gpuP50 = benchmarkPercentile(input.gpuTimesMs, 0.50);
    const auto gpuP95 = benchmarkPercentile(input.gpuTimesMs, 0.95);
    const std::optional<double> onePercentLowFps = frameP99 && *frameP99 > 0.0
        ? std::optional<double>(1000.0 / *frameP99) : std::nullopt;
    const std::optional<double> renderedFps = meta.durationMs > 0 && meta.frames > 0
        ? std::optional<double>(static_cast<double>(meta.frames) * 1000.0 /
                                static_cast<double>(meta.durationMs))
        : std::nullopt;

    std::ostringstream out;
    out << "{\n";
    out << "  \"renderBenchmarkVersion\": 1,\n";
    out << "  \"client\": " << jsonString(meta.client) << ",\n";
    out << "  \"backend\": " << (meta.backend.empty() ? "null" : jsonString(meta.backend)) << ",\n";
    out << "  \"scene\": " << jsonString(meta.scene) << ",\n";
    out << "  \"seed\": " << meta.seed << ",\n";
    out << "  \"commit\": " << jsonString(meta.commit) << ",\n";
    out << "  \"os\": " << jsonString(meta.os) << ",\n";
    out << "  \"gpu\": " << jsonString(meta.gpu) << ",\n";
    out << "  \"deviceUuid\": " << stringOrNull(meta.deviceUuid) << ",\n";
    out << "  \"driver\": " << stringOrNull(meta.driver) << ",\n";
    out << "  \"runtime\": " << jsonString(meta.runtime) << ",\n";
    out << "  \"assetManifestHash\": " << stringOrNull(meta.assetManifestHash) << ",\n";
    out << "  \"resolvedQualityProfile\": " << stringOrNull(meta.resolvedQualityProfile) << ",\n";
    out << "  \"resolvedQualityHash\": " << stringOrNull(meta.resolvedQualityHash) << ",\n";
    out << "  \"clientWidth\": " << integerOrNull(meta.clientWidth) << ",\n";
    out << "  \"clientHeight\": " << integerOrNull(meta.clientHeight) << ",\n";
    out << "  \"renderWidth\": " << integerOrNull(meta.renderWidth) << ",\n";
    out << "  \"renderHeight\": " << integerOrNull(meta.renderHeight) << ",\n";
    out << "  \"displayWidth\": " << integerOrNull(meta.displayWidth) << ",\n";
    out << "  \"displayHeight\": " << integerOrNull(meta.displayHeight) << ",\n";
    out << "  \"vsync\": " << (meta.vsync ? "true" : "false") << ",\n";
    out << "  \"presentMode\": " << jsonString(meta.presentMode) << ",\n";
    out << "  \"frameLimit\": " << integerOrNull(meta.frameLimit) << ",\n";
    out << "  \"warmupMs\": " << meta.warmupMs << ",\n";
    out << "  \"durationMs\": " << std::max<long long>(1, meta.durationMs) << ",\n";
    out << "  \"frames\": " << meta.frames << ",\n";
    out << "  \"stopReason\": " << jsonString(meta.stopReason) << ",\n";
    out << "  \"renderedAverageFps\": " << numberOrNull(renderedFps) << ",\n";
    out << "  \"presentedAverageFps\": " << numberOrNull(renderedFps) << ",\n";
    out << "  \"frameP50Ms\": " << numberOrNull(frameP50) << ",\n";
    out << "  \"frameP95Ms\": " << numberOrNull(frameP95) << ",\n";
    out << "  \"frameP99Ms\": " << numberOrNull(frameP99) << ",\n";
    out << "  \"onePercentLowFps\": " << numberOrNull(onePercentLowFps) << ",\n";
    out << "  \"inputLatencyMs\": null,\n";
    out << "  \"gpuSamples\": " << input.gpuTimesMs.size() << ",\n";
    out << "  \"gpuP50Ms\": " << numberOrNull(gpuP50) << ",\n";
    out << "  \"gpuP95Ms\": " << numberOrNull(gpuP95) << ",\n";
    out << "  \"passGpuMs\": {";
    bool firstPass = true;
    for (const auto& [name, value] : input.passGpuMs) {
        if (!std::isfinite(value)) continue;
        out << (firstPass ? "" : ", ") << jsonString(name) << ": "
            << numberOrNull(std::optional<double>(value));
        firstPass = false;
    }
    out << "},\n";
    out << "  \"drawCalls\": " << integerOrNull(input.drawCalls) << ",\n";
    out << "  \"submittedInstances\": " << integerOrNull(input.submittedInstances) << ",\n";
    out << "  \"visibleInstances\": " << integerOrNull(input.visibleInstances) << ",\n";
    out << "  \"culledInstances\": " << integerOrNull(input.culledInstances) << ",\n";
    out << "  \"submittedPlusCulled\": " << integerOrNull(input.submittedPlusCulled) << ",\n";
    out << "  \"snapshotBytesMax\": " << integerOrNull(input.snapshotBytesMax) << ",\n";
    out << "  \"ramBytesMax\": " << integerOrNull(input.ramBytesMax) << ",\n";
    out << "  \"vramBytesMax\": " << integerOrNull(input.vramBytesMax) << ",\n";
    out << "  \"residentCells\": " << integerOrNull(input.residentCells) << ",\n";
    out << "  \"streamingQueueMax\": " << integerOrNull(input.streamingQueueMax) << ",\n";
    out << "  \"uploadBytesMax\": " << integerOrNull(input.uploadBytesMax) << ",\n";
    out << "  \"staleAssetsRejected\": " << integerOrNull(input.staleAssetsRejected) << ",\n";
    out << "  \"evictedBytes\": " << integerOrNull(input.evictedBytes) << ",\n";
    out << "  \"technologies\": [";
    for (std::size_t index = 0; index < input.technologies.size(); ++index) {
        const auto& tech = input.technologies[index];
        out << (index == 0 ? "" : ", ") << "\n    {\"id\": " << jsonString(tech.id)
            << ", \"version\": " << stringOrNull(tech.version)
            << ", \"backendAdapter\": " << stringOrNull(tech.backendAdapter)
            << ", \"resolvedCapabilities\": {";
        bool firstCapability = true;
        for (const auto& [name, enabled] : tech.resolvedCapabilities) {
            out << (firstCapability ? "" : ", ") << jsonString(name) << ": "
                << (enabled ? "true" : "false");
            firstCapability = false;
        }
        out << "}, \"fallbackUsed\": " << (tech.fallbackUsed ? "true" : "false") << "}";
    }
    out << (input.technologies.empty() ? "],\n" : "\n  ],\n");
    out << "  \"sdkVersions\": [";
    for (std::size_t index = 0; index < input.sdkVersions.size(); ++index) {
        out << (index == 0 ? "" : ", ") << jsonString(input.sdkVersions[index]);
    }
    out << "],\n";
    out << "  \"coldCache\": null,\n";
    out << "  \"firstUseHitchMs\": null,\n";
    const auto limitations = benchmarkLimitations(input);
    out << "  \"limitations\": [";
    for (std::size_t index = 0; index < limitations.size(); ++index) {
        out << (index == 0 ? "" : ", ") << jsonString(limitations[index]);
    }
    out << "]\n";
    out << "}\n";
    return out.str();
}

bool writeBenchmarkReport(const std::string& path, const BenchmarkReportInput& input,
                          std::string* error) {
    try {
        const std::filesystem::path target(path);
        if (target.has_parent_path()) {
            std::filesystem::create_directories(target.parent_path());
        }
        std::ofstream file(target, std::ios::binary | std::ios::trunc);
        if (!file) {
            if (error) *error = "cannot open benchmark report: " + path;
            return false;
        }
        file << buildBenchmarkReportJson(input);
        if (!file) {
            if (error) *error = "cannot write benchmark report: " + path;
            return false;
        }
        return true;
    } catch (const std::exception& exception) {
        if (error) *error = exception.what();
        return false;
    }
}
