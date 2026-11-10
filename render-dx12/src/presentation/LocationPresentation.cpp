#include "presentation/LocationPresentation.h"

#include <algorithm>

namespace {
constexpr long long LANDING_TICKS = 90;
}

LocationModel presentLocation(const Snapshot& snapshot) {
    LocationModel model;
    const auto& location = snapshot.location;
    if (location.pendingLanding) {
        model.landingProgress = static_cast<int>(std::min(
            LANDING_TICKS, snapshot.tick - location.pendingLanding->requestTick));
    }

    if (location.kind == "SPACE") {
        model.title = model.landingProgress
            ? "SPACE — Landing " + std::to_string(*model.landingProgress) + "/90"
            : "SPACE";
        return model;
    }

    if (location.kind == "PLANET") {
        model.title = "PLANET " + location.planetId;
        for (size_t index = 0; index < location.facilities.size(); ++index) {
            const auto& facility = location.facilities[index];
            const int key = static_cast<int>(index) + 1;
            model.facilityPips.push_back({key, facility.id, facility.name, facility.kind});
            model.title += (index == 0 ? " — " : " | ") +
                std::to_string(key) + ": " + facility.name;
        }
        return model;
    }

    for (size_t index = 0; index < location.facilities.size(); ++index) {
        const auto& facility = location.facilities[index];
        if (facility.id != location.facilityId) continue;
        model.facilityPips.push_back({
            static_cast<int>(index) + 1, facility.id, facility.name, facility.kind});
        model.title = "FACILITY " + facility.name + " — Esc: leave | T: takeoff";
        return model;
    }
    model.title = "FACILITY " + location.facilityId + " — Esc: leave | T: takeoff";
    return model;
}
