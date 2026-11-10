#pragma once

#include <cstdint>
#include <string>

#include "render/RenderPipeline.h"

struct RenderFrameStats {
    std::uint32_t candidates = 0;
    std::uint32_t drawnInstances = 0;
    std::uint64_t drawnTriangles = 0;
    std::uint32_t drawSubmissions = 0;
    PipelineMode pipeline = PipelineMode::Legacy;
    bool gpuOcclusion = false;
    bool gpuLod = false;
    bool computeCulling = false;
    bool indexedIndirect = false;
    bool synchronousReadback = false;
    std::uint32_t lod0Instances = 0;
    std::uint32_t lod1Instances = 0;
    std::uint32_t impostorInstances = 0;
    std::uint32_t frustumCulled = 0;
    std::uint32_t distanceCulled = 0;
    std::uint32_t occlusionCulled = 0;
    std::uint32_t lateRestored = 0;
    std::uint32_t overflow = 0;
    std::uint32_t indirectCommands = 0;
    std::uint32_t readbackAge = 0;
    std::uint32_t hiZMipCount = 0;
    std::uint32_t hiZWidth = 0;
    std::uint32_t hiZHeight = 0;
    std::uint32_t uploadedInstances = 0;
    std::uint32_t instanceCapacity = 0;
    bool meshShaders = false;
    std::uint32_t meshletsTested = 0;
    std::uint32_t meshletsDrawn = 0;
    std::uint32_t meshletTriangles = 0;
    std::uint32_t meshletReadbackAge = 0;
    std::uint32_t meshletsEarlyDrawn = 0;
    std::uint32_t meshletsLateDrawn = 0;
    std::uint32_t meshletsOccluded = 0;
    std::uint32_t meshletRepresentation = 0;
    std::string meshletFallbackReason;
    double cpuPrepareMs = 0.0;
    double cpuSubmitMs = 0.0;
    double gpuTotalMs = 0.0;
    double gpuSkyMs = 0.0;
    double gpuEarlyCullMs = 0.0;
    double gpuEarlyDrawMs = 0.0;
    double gpuHiZMs = 0.0;
    double gpuLateCullMs = 0.0;
    double gpuLateDrawMs = 0.0;
};
