#pragma once

enum class PipelineMode { Auto, Gpu, Legacy };

struct RenderCapabilities {
    bool compute = false;
    bool indexedIndirect = false;
    bool depthPyramid = false;
    bool meshShaders = false;

    bool gpuDriven() const { return compute && indexedIndirect; }
    bool gpuOcclusionDriven() const { return gpuDriven() && depthPyramid; }
};

PipelineMode selectPipeline(PipelineMode requested, int candidates,
    const RenderCapabilities& capabilities);
