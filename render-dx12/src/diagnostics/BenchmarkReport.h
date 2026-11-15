#pragma once

#include <map>
#include <optional>
#include <string>
#include <vector>

/**
 * Common benchmark report v1 for the DX12 reference client.
 *
 * The contract lives in `render-config/benchmark-report-v1.json` and is shared
 * by LWJGL, DX12 and both Rust clients. Unavailable numbers stay null and are
 * explained in `limitations`: a fabricated zero is indistinguishable from a
 * real measurement in a median comparison.
 */
struct BenchmarkReportMeta {
    std::string client = "reference-dx12";
    std::string backend = "dx12";
    std::string scene;
    long long seed = 0;
    std::string commit;
    std::string os;
    std::string gpu;
    std::optional<std::string> deviceUuid;
    std::optional<std::string> driver;
    std::string runtime = "native";
    std::optional<std::string> assetManifestHash;
    std::optional<std::string> resolvedQualityProfile;
    std::optional<std::string> resolvedQualityHash;
    std::optional<int> clientWidth;
    std::optional<int> clientHeight;
    std::optional<int> renderWidth;
    std::optional<int> renderHeight;
    std::optional<int> displayWidth;
    std::optional<int> displayHeight;
    bool vsync = false;
    std::string presentMode = "unknown";
    std::optional<int> frameLimit;
    long long warmupMs = 0;
    long long durationMs = 1;
    int frames = 0;
    std::string stopReason = "DURATION";
};

struct BenchmarkTechnology {
    std::string id;
    std::optional<std::string> version;
    std::optional<std::string> backendAdapter;
    std::map<std::string, bool> resolvedCapabilities;
    bool fallbackUsed = false;
};

struct BenchmarkReportInput {
    BenchmarkReportMeta meta;
    std::vector<double> frameTimesMs;
    std::vector<double> gpuTimesMs;
    std::map<std::string, double> passGpuMs;
    std::optional<long long> snapshotBytesMax;
    std::optional<long long> ramBytesMax;
    std::optional<long long> vramBytesMax;
    std::optional<int> residentCells;
    std::optional<int> streamingQueueMax;
    std::optional<long long> uploadBytesMax;
    std::optional<int> staleAssetsRejected;
    std::optional<long long> evictedBytes;
    std::optional<int> drawCalls;
    std::optional<int> submittedInstances;
    std::optional<int> visibleInstances;
    std::optional<int> culledInstances;
    std::optional<int> submittedPlusCulled;
    std::vector<BenchmarkTechnology> technologies;
    std::vector<std::string> sdkVersions;
    std::vector<std::string> limitations;
};

/** Nearest-rank percentile, matching `tools/render_benchmark.py` and Kotlin. */
std::optional<double> benchmarkPercentile(const std::vector<double>& values, double fraction);

/** Limitations derived from the actual report values plus caller notes. */
std::vector<std::string> benchmarkLimitations(const BenchmarkReportInput& input);

/** Serialize the common schema. Missing numbers are null, never zero. */
std::string buildBenchmarkReportJson(const BenchmarkReportInput& input);

/** Write the report and create parent directories; returns false on IO error. */
bool writeBenchmarkReport(const std::string& path, const BenchmarkReportInput& input,
                          std::string* error = nullptr);
