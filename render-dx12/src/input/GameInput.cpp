#include "input/GameInput.h"

#include <algorithm>
#include <cmath>

namespace {
const Ship* playerShip(const Snapshot& snapshot) {
    for (const auto& ship : snapshot.ships) if (ship.player) return &ship;
    return nullptr;
}

std::optional<std::string> nearestLandingTarget(const Snapshot& snapshot) {
    const auto* player = playerShip(snapshot);
    if (!player) return std::nullopt;
    std::optional<std::string> nearest;
    double nearestDistance = 0;
    for (const auto& body : snapshot.bodies) {
        if (body.kind != "PLANET" && body.kind != "MOON") continue;
        const double dx = body.position.x - player->position.x;
        const double dy = body.position.y - player->position.y;
        const double distance = dx * dx + dy * dy;
        if (!nearest || distance < nearestDistance ||
            (distance == nearestDistance && body.id < *nearest)) {
            nearest = body.id;
            nearestDistance = distance;
        }
    }
    return nearest;
}

std::vector<const Weapon*> sortedWeapons(const Snapshot& snapshot) {
    std::vector<const Weapon*> weapons;
    const auto* player = playerShip(snapshot);
    if (!player) return weapons;
    for (const auto& weapon : player->weapons) weapons.push_back(&weapon);
    std::sort(weapons.begin(), weapons.end(), [](const auto* left, const auto* right) {
        return left->slotIndex < right->slotIndex;
    });
    return weapons;
}
}

int numberForKey(Key key) {
    const int value = static_cast<int>(key) - static_cast<int>(Key::Number1) + 1;
    return value >= 1 && value <= 9 ? value : 0;
}

void GameInput::observeLanding(const Snapshot& snapshot) {
    if (!(observedPending_ == snapshot.location.pendingLanding)) {
        observedPending_ = snapshot.location.pendingLanding;
        completedPending_.reset();
    }
}

std::vector<RenderCommand> GameInput::gated(RenderCommand command) {
    if (!interaction_.pendingCommandId.empty()) return {};
    interaction_.pendingCommandId = command.commandId;
    return {std::move(command)};
}

std::vector<RenderCommand> GameInput::activateChoice(const Snapshot& snapshot, int choiceIndex) {
    if (!interaction_.pendingCommandId.empty()) return {};
    auto model = presentInteraction(snapshot, interaction_);
    if (!model || choiceIndex < 0 || choiceIndex >= static_cast<int>(model->choices.size())) return {};
    const auto& choice = model->choices[choiceIndex];
    if (!choice.enabled) return {};
    interaction_.focusedChoiceIndex = choiceIndex;
    if (choice.id == "@accept") {
        if (interaction_.currentTargetId.empty()) return {};
        return gated(targetCommand(makeCommandId(), "ACCEPT_ACTIVITY", interaction_.currentTargetId));
    }
    if (choice.id == "@turn-in") {
        if (interaction_.currentTargetId.empty()) return {};
        return gated(targetCommand(makeCommandId(), "TURN_IN_ACTIVITY", interaction_.currentTargetId));
    }
    if (!interaction_.currentSessionId.empty()) {
        return gated(dialogueChoiceCommand(makeCommandId(), interaction_.currentSessionId, choice.id));
    }
    if (!interaction_.currentTargetId.empty()) {
        return gated(activityChoiceCommand(makeCommandId(), interaction_.currentTargetId, choice.id));
    }
    return {};
}

void GameInput::selectActivity(const Snapshot& snapshot, int direction) {
    if (!interaction_.activitiesOpen || !snapshot.interaction) return;
    const auto& activities = snapshot.interaction->activities;
    if (activities.empty()) return;
    int current = 0;
    for (size_t index = 0; index < activities.size(); ++index) {
        if (activities[index].activityId == interaction_.selectedActivityId) {
            current = static_cast<int>(index);
            break;
        }
    }
    const int size = static_cast<int>(activities.size());
    interaction_.selectedActivityId = activities[(current + direction + size) % size].activityId;
    interaction_.bodyScroll = 0;
    interaction_.choicesScroll = 0;
}

std::vector<RenderCommand> GameInput::onKey(const Snapshot& snapshot, Key key) {
    if (key == Key::F2) {
        interaction_.lightTheme = !interaction_.lightTheme;
        return {};
    }

    if (snapshot.location.kind == "FACILITY" && key == Key::J) {
        if (snapshot.interaction && snapshot.interaction->dialogue) {
            interaction_.activitiesOpen = false;
            interaction_.switchToDialogue = false;
            return {};
        }
        interaction_.switchToDialogue = true;
        return gated(simpleCommand(makeCommandId(), "START_HUB_DIALOGUE"));
    }
    if (snapshot.location.kind == "FACILITY" && key == Key::Tab) {
        if (interaction_.activitiesOpen) {
            if (snapshot.interaction && snapshot.interaction->dialogue) {
                interaction_.activitiesOpen = false;
                return {};
            }
            interaction_.switchToDialogue = true;
            return gated(simpleCommand(makeCommandId(), "START_HUB_DIALOGUE"));
        }
        if (snapshot.interaction &&
            (!snapshot.interaction->activities.empty() || snapshot.interaction->dialogue)) {
            interaction_.activitiesOpen = true;
        }
        return {};
    }

    if (key == Key::Escape) {
        if (interaction_.activitiesOpen) {
            interaction_.activitiesOpen = false;
            interaction_.switchToDialogue = false;
            return {};
        }
        if (snapshot.interaction && snapshot.interaction->dialogue) {
            RenderCommand command = simpleCommand(makeCommandId(), "CLOSE_DIALOGUE");
            command.sessionId = snapshot.interaction->dialogue->sessionId;
            return gated(std::move(command));
        }
    }

    auto modal = presentInteraction(snapshot, interaction_);
    const int number = numberForKey(key);
    if (modal) {
        auto& choices = modal->choices;
        if (key == Key::Up || key == Key::Down) {
            std::vector<int> enabled;
            for (size_t index = 0; index < choices.size(); ++index) {
                if (choices[index].enabled) enabled.push_back(static_cast<int>(index));
            }
            if (!enabled.empty()) {
                int current = 0;
                for (size_t index = 0; index < enabled.size(); ++index) {
                    if (enabled[index] == interaction_.focusedChoiceIndex) { current = static_cast<int>(index); break; }
                }
                const int direction = key == Key::Up ? -1 : 1;
                const int size = static_cast<int>(enabled.size());
                interaction_.focusedChoiceIndex = enabled[(current + direction + size) % size];
            }
            return {};
        }
        if (key == Key::Enter) return activateChoice(snapshot, interaction_.focusedChoiceIndex);
        if (number != 0) return activateChoice(snapshot, number - 1);
        if (key == Key::PageUp || key == Key::PageDown) {
            const float direction = key == Key::PageUp ? -1.0f : 1.0f;
            interaction_.bodyScroll = std::clamp(
                interaction_.bodyScroll + direction * 240.0f,
                0.0f, std::max(0.0f, interaction_.maxBodyScroll));
            return {};
        }
        if (key == Key::Home) { interaction_.bodyScroll = 0; return {}; }
        if (key == Key::End) { interaction_.bodyScroll = interaction_.maxBodyScroll; return {}; }
        if (key == Key::Left) { selectActivity(snapshot, -1); return {}; }
        if (key == Key::Right) { selectActivity(snapshot, 1); return {}; }
        if (key == Key::Escape) return {};
    }

    if (snapshot.location.kind == "SPACE") {
        if (key == Key::L) {
            observeLanding(snapshot);
            if (snapshot.worldPhase != "PLANNING" || snapshot.location.pendingLanding) return {};
            const auto target = nearestLandingTarget(snapshot);
            return target ? std::vector<RenderCommand>{targetCommand(makeCommandId(), "REQUEST_LANDING", *target)}
                          : std::vector<RenderCommand>{};
        }
        if (snapshot.worldPhase != "PLANNING") return {};
        if (number != 0) {
            const auto weapons = sortedWeapons(snapshot);
            if (number <= static_cast<int>(weapons.size())) {
                const int slot = weapons[number - 1]->slotIndex;
                const auto found = armedSlots_.find(slot);
                if (found == armedSlots_.end()) armedSlots_.insert(slot);
                else armedSlots_.erase(found);
            }
            return {};
        }
        if (key == Key::A) {
            armedSlots_.clear();
            for (const auto* weapon : sortedWeapons(snapshot)) armedSlots_.insert(weapon->slotIndex);
            return {};
        }
        if (key == Key::X) {
            std::vector<RenderCommand> commands;
            if (snapshot.combat) {
                auto targets = snapshot.combat->weaponTargets;
                std::sort(targets.begin(), targets.end(), [](const auto& left, const auto& right) {
                    return left.slotIndex < right.slotIndex;
                });
                for (const auto& target : targets) {
                    RenderCommand command = simpleCommand(makeCommandId(), "CLEAR_WEAPON_TARGET");
                    command.slotIndex = target.slotIndex;
                    commands.push_back(std::move(command));
                }
            }
            armedSlots_.clear();
            return commands;
        }
        if (key == Key::Escape) { armedSlots_.clear(); return {}; }
        if (key == Key::Space) return {startTurnCommand(makeCommandId())};
        return {};
    }

    if (snapshot.location.kind == "PLANET") {
        if (number != 0 && number <= static_cast<int>(snapshot.location.facilities.size())) {
            return {targetCommand(makeCommandId(), "ENTER_FACILITY",
                                  snapshot.location.facilities[number - 1].id)};
        }
        if (key == Key::T) return {simpleCommand(makeCommandId(), "TAKEOFF")};
        return {};
    }

    if (snapshot.location.kind == "FACILITY") {
        if (key == Key::Escape) return {simpleCommand(makeCommandId(), "LEAVE_FACILITY")};
        if (key == Key::T) return {simpleCommand(makeCommandId(), "TAKEOFF")};
    }
    return {};
}

std::vector<RenderCommand> GameInput::onPrimaryClick(
    const Snapshot& snapshot,
    const std::optional<std::string>& targetId,
    const std::optional<Point>& ground) {
    if (snapshot.location.kind != "SPACE") return {};
    if (!armedSlots_.empty()) {
        if (!targetId || targetId->empty() || snapshot.worldPhase != "PLANNING") return {};
        std::vector<RenderCommand> commands;
        if (!snapshot.combat) commands.push_back(targetCommand(makeCommandId(), "START_COMBAT", *targetId));
        for (const int slot : armedSlots_) {
            commands.push_back(weaponTargetCommand(makeCommandId(), "SET_WEAPON_TARGET", slot, *targetId));
        }
        armedSlots_.clear();
        return commands;
    }
    if (!ground) return {};
    return {setAutopilotCommand(
        makeCommandId(), static_cast<int>(std::lround(ground->x)), static_cast<int>(std::lround(ground->y)))};
}

std::vector<RenderCommand> GameInput::onChoiceClick(const Snapshot& snapshot, int choiceIndex) {
    return activateChoice(snapshot, choiceIndex);
}

std::vector<RenderCommand> GameInput::onModalClick(
    const Snapshot& snapshot, const InteractionLayout& layout, float x, float y) {
    if (layout.previousActivityRect.contains(x, y)) {
        selectActivity(snapshot, -1);
        return {};
    }
    if (layout.nextActivityRect.contains(x, y)) {
        selectActivity(snapshot, 1);
        return {};
    }
    const auto choice = layout.choiceAt(x, y);
    return choice ? activateChoice(snapshot, *choice) : std::vector<RenderCommand>{};
}

bool GameInput::onModalMouseMove(const InteractionLayout& layout, float x, float y) {
    const auto choice = layout.choiceAt(x, y);
    interaction_.hoveredChoiceIndex = choice.value_or(-1);
    return true;
}

bool GameInput::onModalScroll(
    const InteractionLayout& layout, float x, float y, float wheelSteps) {
    const float amount = -wheelSteps * 120.0f;
    if (layout.body.contains(x, y)) {
        interaction_.bodyScroll = std::clamp(
            interaction_.bodyScroll + amount, 0.0f, std::max(0.0f, interaction_.maxBodyScroll));
    } else if (layout.choicesViewport.contains(x, y)) {
        interaction_.choicesScroll = std::clamp(
            interaction_.choicesScroll + amount, 0.0f, std::max(0.0f, interaction_.maxChoicesScroll));
    }
    return true;
}

std::vector<RenderCommand> GameInput::completeLanding(const Snapshot& snapshot) {
    observeLanding(snapshot);
    const auto& location = snapshot.location;
    if (!location.pendingLanding || location.kind != "SPACE" || snapshot.worldPhase != "PLANNING" ||
        snapshot.tick - location.pendingLanding->requestTick < 90 ||
        std::find(location.landableTargetIds.begin(), location.landableTargetIds.end(),
                  location.pendingLanding->targetId) == location.landableTargetIds.end() ||
        completedPending_ == location.pendingLanding) {
        return {};
    }
    completedPending_ = location.pendingLanding;
    return {targetCommand(makeCommandId(), "COMPLETE_LANDING", location.pendingLanding->targetId)};
}

void GameInput::acknowledge(const CommandAck& ack) {
    if (interaction_.pendingCommandId == ack.commandId) interaction_.pendingCommandId.clear();
}
