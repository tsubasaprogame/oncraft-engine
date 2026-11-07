#pragma once

#include <optional>
#include <set>
#include <string>
#include <vector>

#include "scene/Snapshot.h"
#include "timeline/CombatTimelines.h"

struct Rgba {
    float red = 1;
    float green = 1;
    float blue = 1;
    float alpha = 1;
};

struct HullPanelModel {
    std::string shipId;
    int currentHp = 0;
    int maxHp = 0;
};

struct CombatHudModel {
    std::optional<HullPanelModel> player;
    std::optional<HullPanelModel> target;
    std::string turnText;
    std::string phaseText;
    std::optional<int> remainingTicks;
};

struct CombatShipModel {
    std::string shipId;
    Point position;
    float hpFraction = 0;
};

struct CombatWeaponSlotModel {
    int slotIndex = 0;
    std::string moduleId;
    int range = 0;
    bool armed = false;
    std::optional<std::string> targetId;
    std::optional<double> distance;
    bool inRange = false;
};

struct CombatSlotPipModel {
    int ordinal = 0;
    int slotIndex = 0;
    Rgba color;
    std::optional<Rgba> targetColor;
};

struct CombatTargetDigitModel {
    int slotIndex = 0;
    Rgba color;
};

struct CombatTargetMarkerModel {
    std::string shipId;
    Point position;
    Rgba color;
    std::vector<CombatTargetDigitModel> digits;
};

struct CombatRangeRingModel {
    int slotIndex = 0;
    Point center;
    float radius = 0;
    Rgba color;
};

struct CombatBeamModel {
    int volleyIndex = 0;
    std::string targetId;
    Point from;
    Point to;
    Rgba color;
};

struct AutopilotRouteModel {
    Point from;
    Point target;
};

struct CombatModel {
    bool inCombat = false;
    std::optional<AutopilotRouteModel> autopilot;
    std::vector<CombatShipModel> ships;
    std::vector<CombatWeaponSlotModel> slots;
    std::vector<CombatSlotPipModel> slotPips;
    std::vector<CombatTargetMarkerModel> targetMarkers;
    std::vector<CombatRangeRingModel> rangeRings;
    std::vector<CombatBeamModel> beams;
    std::vector<ActiveDestruction> destructions;
    CombatHudModel hud;
};

CombatModel presentCombat(
    const Snapshot& snapshot,
    const std::set<int>& armedSlots,
    const std::vector<ActiveVolleyShot>& activeShots,
    const std::vector<ActiveDestruction>& destructions);
