#include "render/RenderPipeline.h"

#include <functional>
#include <iostream>
#include <stdexcept>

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
}

int main() {
    try {
        const RenderCapabilities gpu{true, true, true, false};
        const RenderCapabilities cpu{false, false, false, false};
        expect(selectPipeline(PipelineMode::Auto, 2000, gpu) == PipelineMode::Gpu,
            "auto selects GPU for dense supported scenes");
        expect(selectPipeline(PipelineMode::Auto, 20, gpu) == PipelineMode::Legacy,
            "auto retains legacy for small scenes");
        expect(selectPipeline(PipelineMode::Legacy, 2000, gpu) == PipelineMode::Legacy,
            "explicit legacy is stable");
        expectThrows([&cpu] { selectPipeline(PipelineMode::Gpu, 2000, cpu); },
            "explicit GPU rejects missing capabilities");
        expect(selectPipeline(PipelineMode::Gpu, 2000, gpu) == PipelineMode::Gpu,
            "mesh shaders are optional");
        const RenderCapabilities computeOnly{true, true, false, false};
        expect(selectPipeline(PipelineMode::Gpu, 2000, computeOnly) == PipelineMode::Gpu,
            "compute and indexed indirect do not require Hi-Z");
        expect(!computeOnly.gpuOcclusionDriven() && gpu.gpuOcclusionDriven(),
            "Hi-Z capability is gated independently");
        std::cout << "render_pipeline_tests: 7 passed\n";
        return 0;
    } catch (const std::exception& error) {
        std::cerr << "render_pipeline_tests: FAIL: " << error.what() << '\n';
        return 1;
    }
}
