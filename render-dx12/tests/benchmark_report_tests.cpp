#include <cmath>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <stdexcept>
#include <string>

#include "diagnostics/BenchmarkReport.h"

namespace {

void expect(bool condition, const char* message) {
    if (!condition) throw std::runtime_error(message);
}

void expectContains(const std::string& text, const std::string& needle, const char* message) {
    if (text.find(needle) == std::string::npos) {
        throw std::runtime_error(std::string(message) + ": missing " + needle);
    }
}

BenchmarkReportInput makeReport() {
    BenchmarkReportInput input;
    input.meta.scene = "typical-30";
    input.meta.seed = 42;
    input.meta.commit = "0123456789abcdef0123456789abcdef01234567";
    input.meta.os = "Windows 11 26100";
    input.meta.gpu = "Microsoft Basic Render Driver";
    input.meta.driver = "31.0.101.0";
    input.meta.clientWidth = 1280;
    input.meta.clientHeight = 720;
    input.meta.renderWidth = 1280;
    input.meta.renderHeight = 720;
    input.meta.displayWidth = 1920;
    input.meta.displayHeight = 1080;
    input.meta.warmupMs = 1000;
    input.meta.durationMs = 1000;
    input.meta.frames = 100;
    input.frameTimesMs.assign(100, 10.0);
    input.drawCalls = 12;
    input.submittedInstances = 30;
    input.visibleInstances = 24;
    input.culledInstances = 6;
    input.submittedPlusCulled = 30;
    return input;
}

void testPercentilesUseNearestRank() {
    const std::vector<double> values = {1.0, 2.0, 3.0, 4.0, 5.0};
    expect(benchmarkPercentile(values, 0.50) == 3.0, "p50 must be the third value");
    expect(benchmarkPercentile(values, 0.95) == 5.0, "p95 must reach the last value");
    expect(benchmarkPercentile(values, 0.99) == 5.0, "p99 must reach the last value");
    expect(!benchmarkPercentile({}, 0.5), "empty input has no percentile");
    expect(!benchmarkPercentile(values, 0.0), "zero fraction is invalid");
    expect(!benchmarkPercentile(values, 1.5), "fraction above one is invalid");
}

void testReportHasRequiredFieldsAndNullGpu() {
    const auto text = buildBenchmarkReportJson(makeReport());
    for (const std::string field : {
             "\"renderBenchmarkVersion\": 1",
             "\"client\": \"reference-dx12\"",
             "\"backend\": \"dx12\"",
             "\"scene\": \"typical-30\"",
             "\"seed\": 42",
             "\"runtime\": \"native\"",
             "\"stopReason\": \"DURATION\"",
             "\"frameP50Ms\": 10.000",
             "\"renderedAverageFps\": 100.000",
         }) {
        expectContains(text, field, "common report field");
    }
    expectContains(text, "\"gpuP50Ms\": null", "missing GPU timer must stay null");
    expectContains(text, "\"gpuSamples\": 0", "GPU sample count is honest");
    expectContains(text, "gpuSamples: GPU timestamps", "null GPU reason is recorded");
}

void testGpuSamplesAndTechnologiesAreSerialized() {
    auto input = makeReport();
    input.gpuTimesMs = {4.0, 5.0, 6.0};
    input.passGpuMs = {{"sky", 1.5}, {"early.draw", 2.5}};
    input.technologies.push_back({"mesh-shaders", "1", "dx12",
                                  {{"available", true}, {"used", true}}, false});
    input.sdkVersions = {"D3D12 Agility 1.0"};
    const auto text = buildBenchmarkReportJson(input);
    expectContains(text, "\"gpuSamples\": 3", "GPU samples");
    expectContains(text, "\"gpuP50Ms\": 5.000", "GPU median");
    expectContains(text, "\"early.draw\": 2.500", "pass breakdown");
    expectContains(text, "\"resolvedCapabilities\": {\"available\": true, \"used\": true}",
                   "technology capabilities");
    expectContains(text, "\"sdkVersions\": [\"D3D12 Agility 1.0\"]", "SDK versions");
}

void testLimitationsExplainIncompleteMetadata() {
    BenchmarkReportInput input;
    input.meta.durationMs = 1000;
    input.meta.frames = 10;
    input.frameTimesMs.assign(10, 16.0);
    const auto limitations = benchmarkLimitations(input);
    const auto has = [&limitations](const std::string& needle) {
        for (const auto& entry : limitations) {
            if (entry.find(needle) != std::string::npos) return true;
        }
        return false;
    };
    expect(has("scene:"), "unknown scene is reported");
    expect(has("seed:"), "zero seed is reported");
    expect(has("commit:"), "unknown commit is reported");
    expect(has("gpu:"), "unknown GPU is reported");
    expect(has("gpuSamples:"), "missing GPU timestamps are reported");
}

void testInstanceInvariantAndFileWrite() {
    auto input = makeReport();
    expect(input.visibleInstances.value() + input.culledInstances.value() ==
               input.submittedPlusCulled.value(),
           "test fixture must satisfy the pipeline invariant");
    const auto path = std::filesystem::current_path() /
        "oncraft-benchmark-report-test.json";
    std::string error;
    // Evaluate the writer before the message: argument evaluation order is
    // unspecified, and reading `error` first reports an empty reason.
    const bool written = writeBenchmarkReport(path.string(), input, &error);
    expect(written, ("report must be written: " + error + " path=" + path.string()).c_str());
    std::ifstream file(path, std::ios::binary);
    expect(static_cast<bool>(file), "written report must be readable");
    const std::string text((std::istreambuf_iterator<char>(file)), std::istreambuf_iterator<char>());
    file.close();
    std::filesystem::remove(path);
    expectContains(text, "\"submittedPlusCulled\": 30", "instance invariant is recorded");
    expectContains(text, "\"limitations\": [", "limitations array is present");
}

} // namespace

int main() {
    try {
        testPercentilesUseNearestRank();
        testReportHasRequiredFieldsAndNullGpu();
        testGpuSamplesAndTechnologiesAreSerialized();
        testLimitationsExplainIncompleteMetadata();
        testInstanceInvariantAndFileWrite();
        std::cout << "benchmark_report_tests: 5 passed\n";
        return 0;
    } catch (const std::exception& error) {
        std::cerr << "benchmark_report_tests: FAIL: " << error.what() << '\n';
        return 1;
    }
}
