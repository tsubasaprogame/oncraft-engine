#pragma once

#include <optional>
#include <set>
#include <string>
#include <vector>

#include "net/RenderCommand.h"
#include "presentation/InteractionPresentation.h"
#include "scene/Snapshot.h"

enum class Key {
    Space, L, A, X, Escape, T, J, Tab, F2, Enter,
    Up, Down, Left, Right, PageUp, PageDown, Home, End,
    Number1, Number2, Number3, Number4, Number5, Number6, Number7, Number8, Number9,
};

class GameInput {
public:
    std::vector<RenderCommand> onKey(const Snapshot& snapshot, Key key);
    std::vector<RenderCommand> onPrimaryClick(
        const Snapshot& snapshot,
        const std::optional<std::string>& targetId,
        const std::optional<Point>& ground);
    std::vector<RenderCommand> onChoiceClick(const Snapshot& snapshot, int choiceIndex);
    std::vector<RenderCommand> onModalClick(
        const Snapshot& snapshot, const InteractionLayout& layout, float x, float y);
    bool onModalMouseMove(const InteractionLayout& layout, float x, float y);
    bool onModalScroll(const InteractionLayout& layout, float x, float y, float wheelSteps);
    std::vector<RenderCommand> completeLanding(const Snapshot& snapshot);
    void acknowledge(const CommandAck& ack);

    const std::set<int>& armedSlots() const { return armedSlots_; }
    InteractionState& interactionState() { return interaction_; }
    const InteractionState& interactionState() const { return interaction_; }

private:
    std::set<int> armedSlots_;
    InteractionState interaction_;
    std::optional<Landing> observedPending_;
    std::optional<Landing> completedPending_;

    void observeLanding(const Snapshot& snapshot);
    std::vector<RenderCommand> activateChoice(const Snapshot& snapshot, int choiceIndex);
    std::vector<RenderCommand> gated(RenderCommand command);
    void selectActivity(const Snapshot& snapshot, int direction);
};

int numberForKey(Key key);
