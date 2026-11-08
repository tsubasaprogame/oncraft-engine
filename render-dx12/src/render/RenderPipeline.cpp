#include "render/RenderPipeline.h"

#include <stdexcept>

PipelineMode selectPipeline(PipelineMode requested, int candidates,
    const RenderCapabilities& capabilities) {
    if (requested == PipelineMode::Legacy) return PipelineMode::Legacy;
    if (requested == PipelineMode::Auto && candidates < 256) return PipelineMode::Legacy;
    if (!capabilities.gpuDriven()) {
        if (requested == PipelineMode::Gpu) {
            throw std::invalid_argument("GPU-driven requires compute, indirect and depth pyramid");
        }
        return PipelineMode::Legacy;
    }
    return PipelineMode::Gpu;
}
