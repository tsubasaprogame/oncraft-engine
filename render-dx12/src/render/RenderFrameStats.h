#pragma once

#include <cstdint>

struct RenderFrameStats {
    std::uint32_t candidates = 0;
    std::uint32_t drawnInstances = 0;
    std::uint64_t drawnTriangles = 0;
    std::uint32_t drawSubmissions = 0;
};
