#pragma once

#include <cstdint>

enum class RenderRepresentation : std::uint32_t {
    Lod0 = 0,
    Lod1 = 1,
    Impostor = 2,
};

constexpr std::uint32_t kRenderRepresentationCount = 3;

float projectedDiameterPixels(
    float radius,
    float viewDepth,
    float projectionScaleY,
    std::uint32_t viewportHeight);

RenderRepresentation selectRepresentation(
    float projectedDiameterPixels,
    RenderRepresentation previous);
