#include "presentation/CombatPresentation.h"

#include <algorithm>
#include <cmath>
#include <map>

namespace {
const Rgba SELECTED{1.0f, 0.82f, 0.2f, 1.0f};
const Rgba ARMED{0.25f, 1.0f, 0.4f, 1.0f};
const Rgba IN_RANGE{0.15f, 0.85f, 1.0f, 1.0f};
const Rgba OUT_OF_RANGE{0.55f, 0.58f, 0.62f, 1.0f};

std::optional<HullPanelModel> panel(const Ship* ship) {
    if (!ship) return std::nullopt;
    return HullPanelModel{ship->id, static_cast<int>(ship->hullHp), static_cast<int>(ship->maxHullHp)};
}
}

CombatModel presentCombat(
    const Snapshot& snapshot,
    const std::set<int>& armedSlots,
    const std::vector<ActiveVolleyShot>& activeShots,
    const std::vector<ActiveDestruction>& destructions) {
    CombatModel model;
    model.inCombat = snapshot.combat.has_value();
    model.destructions = destructions;
    const Ship* player = nullptr;
    std::map<std::string, const Ship*> shipsById;
    for (const auto& ship : snapshot.ships) {
        shipsById[ship.id] = &ship;
        if (ship.player) player = &ship;
        model.ships.push_back({ship.id, ship.position,
            ship.maxHullHp <= 0 ? 0.0f : std::clamp(
                static_cast<float>(ship.hullHp / ship.maxHullHp), 0.0f, 1.0f)});
    }

    if (player && player->autopilotTarget) {
        model.autopilot = AutopilotRouteModel{player->position, *player->autopilotTarget};
    }

    std::map<int, std::string> targetsBySlot;
    if (snapshot.combat) {
        for (const auto& target : snapshot.combat->weaponTargets) targetsBySlot[target.slotIndex] = target.targetId;
    }
    if (player) {
        auto weapons = player->weapons;
        std::sort(weapons.begin(), weapons.end(), [](const auto& left, const auto& right) {
            return left.slotIndex < right.slotIndex;
        });
        for (const auto& weapon : weapons) {
            CombatWeaponSlotModel slot;
            slot.slotIndex = weapon.slotIndex;
            slot.moduleId = weapon.moduleId;
            slot.range = weapon.range;
            slot.armed = armedSlots.count(weapon.slotIndex) != 0;
            const auto assigned = targetsBySlot.find(weapon.slotIndex);
            if (assigned != targetsBySlot.end()) {
                slot.targetId = assigned->second;
            } else if (snapshot.combat && snapshot.combat->sharedTargetId) {
                slot.targetId = snapshot.combat->sharedTargetId;
            }
            const Ship* target = slot.targetId && shipsById.count(*slot.targetId)
                ? shipsById[*slot.targetId] : nullptr;
            if (target) {
                slot.distance = std::hypot(
                    target->position.x - player->position.x,
                    target->position.y - player->position.y);
                slot.inRange = *slot.distance <= weapon.range;
            }
            model.slots.push_back(std::move(slot));
        }
    }

    for (size_t index = 0; index < model.slots.size(); ++index) {
        const auto& slot = model.slots[index];
        std::optional<Rgba> targetColor;
        if (slot.targetId) targetColor = slot.inRange ? IN_RANGE : OUT_OF_RANGE;
        model.slotPips.push_back({static_cast<int>(index), slot.slotIndex,
                                  slot.armed ? ARMED : OUT_OF_RANGE, targetColor});
        if (slot.armed) {
            model.rangeRings.push_back({slot.slotIndex, player->position,
                                        static_cast<float>(slot.range), ARMED});
        }
    }

    for (const auto& ship : snapshot.ships) {
        CombatTargetMarkerModel marker;
        marker.shipId = ship.id;
        marker.position = ship.position;
        marker.color = SELECTED;
        for (const auto& slot : model.slots) {
            if (slot.targetId && *slot.targetId == ship.id) {
                marker.digits.push_back({slot.slotIndex, slot.inRange ? IN_RANGE : OUT_OF_RANGE});
            }
        }
        if (!marker.digits.empty()) model.targetMarkers.push_back(std::move(marker));
    }

    constexpr float beamDuration = 8.0f;
    for (const auto& active : activeShots) {
        if (active.ageTicks >= beamDuration) continue;
        model.beams.push_back({active.shot.volleyIndex, active.shot.targetId,
                               active.shot.from, active.shot.to,
                               Rgba{SELECTED.red, SELECTED.green, SELECTED.blue,
                                    std::clamp(1.0f - active.ageTicks / beamDuration, 0.0f, 1.0f)}});
    }

    model.hud.player = panel(player);
    std::optional<std::string> selectedTarget;
    if (snapshot.combat && snapshot.combat->sharedTargetId) selectedTarget = snapshot.combat->sharedTargetId;
    if (!selectedTarget) {
        const auto slot = std::find_if(model.slots.begin(), model.slots.end(), [](const auto& candidate) {
            return candidate.targetId.has_value();
        });
        if (slot != model.slots.end()) selectedTarget = slot->targetId;
    }
    model.hud.target = selectedTarget && shipsById.count(*selectedTarget)
        ? panel(shipsById[*selectedTarget]) : std::nullopt;
    if (snapshot.combat) {
        model.hud.turnText = "ХОД " + std::to_string(snapshot.combat->turnNumber);
        model.hud.phaseText = snapshot.worldPhase == "RESOLVING" ? "РАЗРЕШЕНИЕ" : "ПЛАНИРОВАНИЕ";
        if (snapshot.worldPhase == "RESOLVING") model.hud.remainingTicks = std::max(0, snapshot.combat->tickRemaining);
    }
    return model;
}
