#include "render/LodSelection.h"

#include <algorithm>

float projectedDiameterPixels(
    float radius,
    float viewDepth,
    float projectionScaleY,
    std::uint32_t viewportHeight) {
    const float safeDepth = std::max(viewDepth, 0.001f);
    return 2.0f * radius * projectionScaleY * static_cast<float>(viewportHeight)
        / (2.0f * safeDepth);
}

RenderRepresentation selectRepresentation(
    float pixels,
    RenderRepresentation previous) {
    using R = RenderRepresentation;
    if (previous != R::Lod0 && previous != R::Lod1 && previous != R::Impostor) {
        previous = R::Lod0;
    }
    if (previous == R::Lod0) {
        if (pixels < 32.0f) return R::Impostor;
        if (pixels < 160.0f) return R::Lod1;
        return R::Lod0;
    }
    if (previous == R::Lod1) {
        if (pixels > 180.0f) return R::Lod0;
        if (pixels < 32.0f) return R::Impostor;
        return R::Lod1;
    }
    if (pixels > 180.0f) return R::Lod0;
    if (pixels > 40.0f) return R::Lod1;
    return R::Impostor;
}
