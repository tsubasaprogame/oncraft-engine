#pragma once

#include <cstdint>
#include <optional>
#include <string>
#include <vector>

#include "scene/Snapshot.h"

struct UiPalette {
    std::uint32_t window = 0xFF080D14;
    std::uint32_t panel = 0xFF101923;
    std::uint32_t panelRaised = 0xFF182633;
    std::uint32_t choice = 0xFF14232E;
    std::uint32_t choiceHover = 0xFF203B47;
    std::uint32_t border = 0xFF304554;
    std::uint32_t text = 0xFFE2E9EE;
    std::uint32_t textSecondary = 0xFFA1B0BA;
    std::uint32_t accent = 0xFF48C4D6;
    std::uint32_t danger = 0xFFE06C75;
};

UiPalette interactionPalette(bool lightTheme);

struct InteractionModel {
    std::string title;
    std::string subtitle;
    std::string status;
    std::string body;
    std::string summaryTitle;
    std::vector<std::string> summaryLines;
    std::vector<Choice> choices;
    int focusedChoiceIndex = -1;
    int hoveredChoiceIndex = -1;
    float bodyScroll = 0;
    float choicesScroll = 0;
    bool activityNavigation = false;
    bool lightTheme = false;
};

struct InteractionState {
    bool lightTheme = false;
    bool activitiesOpen = false;
    bool switchToDialogue = false;
    std::string selectedActivityId;
    std::string currentSessionId;
    std::string currentTargetId;
    std::string pendingCommandId;
    int focusedChoiceIndex = -1;
    int hoveredChoiceIndex = -1;
    float bodyScroll = 0;
    float choicesScroll = 0;
    float maxBodyScroll = 0;
    float maxChoicesScroll = 0;
};

std::optional<InteractionModel> presentInteraction(const Snapshot& snapshot, InteractionState& state);
std::string activityStatusText(const std::string& status);

struct UiRect {
    float x = 0;
    float y = 0;
    float width = 0;
    float height = 0;
    float right() const { return x + width; }
    float bottom() const { return y + height; }
    bool contains(float px, float py) const {
        return px >= x && py >= y && px < right() && py < bottom();
    }
};

struct InteractionLayout {
    UiRect body;
    UiRect summary;
    UiRect choicesViewport;
    std::vector<UiRect> choiceRects;
    float bodyScroll = 0;
    float choicesScroll = 0;
    float maxBodyScroll = 0;
    float maxChoicesScroll = 0;
    UiRect previousActivityRect;
    UiRect nextActivityRect;

    std::optional<int> choiceAt(float x, float y) const;
};

InteractionLayout measureInteractionLayout(
    int windowWidth,
    int windowHeight,
    float bodyContentHeight,
    int choiceCount,
    float bodyScroll = 0,
    float choicesScroll = 0,
    bool activityNavigation = false);
