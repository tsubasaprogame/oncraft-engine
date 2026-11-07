#pragma once

#include "presentation/CombatPresentation.h"
#include "presentation/InteractionPresentation.h"
#include "presentation/LocationPresentation.h"

inline bool hasOverlayContent(
    const LocationModel& location,
    const CombatModel* combat,
    const InteractionModel* interaction) {
    if (interaction || location.landingProgress || !location.facilityPips.empty()) return true;
    if (!combat) return false;
    return combat->inCombat || combat->autopilot.has_value() ||
        !combat->slotPips.empty() || !combat->targetMarkers.empty() ||
        !combat->rangeRings.empty() || !combat->beams.empty() ||
        !combat->destructions.empty();
}

inline bool hasDynamicOverlayContent(
    const LocationModel&,
    const CombatModel* combat,
    const InteractionModel* interaction) {
    if (interaction) return true;
    if (!combat) return false;
    return combat->inCombat || combat->autopilot.has_value() ||
        !combat->targetMarkers.empty() || !combat->rangeRings.empty() ||
        !combat->beams.empty() || !combat->destructions.empty();
}

inline bool sameOverlayColor(const Rgba& left, const Rgba& right) {
    return left.red == right.red && left.green == right.green &&
        left.blue == right.blue && left.alpha == right.alpha;
}

inline bool hasSameStaticOverlayContent(
    const LocationModel& location,
    const CombatModel* combat,
    const LocationModel& cachedLocation,
    const CombatModel* cachedCombat) {
    if (location.landingProgress != cachedLocation.landingProgress ||
        location.facilityPips.size() != cachedLocation.facilityPips.size()) return false;
    for (std::size_t index = 0; index < location.facilityPips.size(); ++index) {
        const auto& current = location.facilityPips[index];
        const auto& cached = cachedLocation.facilityPips[index];
        if (current.key != cached.key || current.facilityId != cached.facilityId ||
            current.name != cached.name || current.kind != cached.kind) return false;
    }

    const auto* pips = combat ? &combat->slotPips : nullptr;
    const auto* cachedPips = cachedCombat ? &cachedCombat->slotPips : nullptr;
    const std::size_t pipCount = pips ? pips->size() : 0;
    const std::size_t cachedPipCount = cachedPips ? cachedPips->size() : 0;
    if (pipCount != cachedPipCount) return false;
    for (std::size_t index = 0; index < pipCount; ++index) {
        const auto& current = (*pips)[index];
        const auto& cached = (*cachedPips)[index];
        if (current.ordinal != cached.ordinal || current.slotIndex != cached.slotIndex ||
            !sameOverlayColor(current.color, cached.color) ||
            current.targetColor.has_value() != cached.targetColor.has_value()) return false;
        if (current.targetColor && !sameOverlayColor(*current.targetColor, *cached.targetColor)) return false;
    }
    return true;
}
