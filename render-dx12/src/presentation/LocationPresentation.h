#pragma once

#include <optional>
#include <string>
#include <vector>

#include "scene/Snapshot.h"

struct LocationFacilityPip {
    int key = 0;
    std::string facilityId;
    std::string name;
    std::string kind;
};

struct LocationModel {
    std::optional<int> landingProgress;
    std::vector<LocationFacilityPip> facilityPips;
    std::string title;
};

LocationModel presentLocation(const Snapshot& snapshot);
