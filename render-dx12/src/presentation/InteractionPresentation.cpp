#include "presentation/InteractionPresentation.h"

#include <algorithm>

namespace {
const ActivitySummary* selectedActivity(const Snapshot& snapshot, InteractionState& state) {
    if (!snapshot.interaction) return nullptr;
    const auto& activities = snapshot.interaction->activities;
    for (const auto& activity : activities) {
        if (activity.activityId == state.selectedActivityId) return &activity;
    }
    if (activities.empty()) return nullptr;
    state.selectedActivityId = activities.front().activityId;
    return &activities.front();
}

std::string rewardText(const ActivitySummary& activity) {
    std::string result;
    auto append = [&result](const std::string& part) {
        if (!result.empty()) result += ", ";
        result += part;
    };
    if (activity.reward.credits != 0) append(std::to_string(activity.reward.credits) + " кредитов");
    for (const auto& item : activity.reward.items) append(item.itemId + " ×" + std::to_string(item.count));
    for (const auto& [faction, value] : activity.reward.reputation) {
        append("Репутация " + faction + ": " + std::to_string(value));
    }
    for (const auto& unlock : activity.reward.unlocks) append("Открыть: " + unlock);
    return "Награда: " + (result.empty() ? "—" : result);
}
}

UiPalette interactionPalette(bool lightTheme) {
    if (!lightTheme) return {};
    UiPalette palette;
    palette.window = 0xFFD9DEDF;
    palette.panel = 0xFFF5F2EA;
    palette.panelRaised = 0xFFE4EBEA;
    palette.choice = 0xFFE8EEEC;
    palette.choiceHover = 0xFFD1E3E2;
    palette.border = 0xFFA7B5B7;
    palette.text = 0xFF1B292E;
    palette.textSecondary = 0xFF53656A;
    palette.accent = 0xFF006F7B;
    palette.danger = 0xFFA93F4B;
    return palette;
}

std::string activityStatusText(const std::string& status) {
    if (status == "ACTIVE") return "Активно";
    if (status == "READY_TO_TURN_IN") return "Готово к сдаче";
    return "Доступно";
}

std::optional<InteractionModel> presentInteraction(const Snapshot& snapshot, InteractionState& state) {
    if (!snapshot.interaction) {
        state.currentSessionId.clear();
        state.currentTargetId.clear();
        return std::nullopt;
    }
    const auto& interaction = *snapshot.interaction;
    if (state.switchToDialogue && interaction.dialogue) {
        state.activitiesOpen = false;
        state.switchToDialogue = false;
    }
    InteractionModel model;
    if (interaction.dialogue && !state.activitiesOpen) {
        const auto& dialogue = *interaction.dialogue;
        const ActivitySummary* activity = nullptr;
        for (const auto& candidate : interaction.activities) {
            if (candidate.readyToTurnIn) { activity = &candidate; break; }
            if (!activity && candidate.status != "AVAILABLE") activity = &candidate;
        }
        std::string facilityName = snapshot.location.facilityId;
        for (const auto& facility : snapshot.location.facilities) {
            if (facility.id == snapshot.location.facilityId) facilityName = facility.name;
        }
        model.title = dialogue.title;
        model.subtitle = dialogue.speaker;
        model.status = dialogue.terminal ? "Завершено" : "Диалог";
        model.body = dialogue.body;
        model.summaryTitle = dialogue.speaker;
        model.summaryLines.push_back(facilityName);
        model.summaryLines.push_back("Кредиты: " + std::to_string(interaction.credits));
        if (activity) {
            model.summaryLines.push_back(activity->readyToTurnIn
                ? "Готово к сдаче: " + activity->title : "Активно: " + activity->title);
        }
        model.choices = dialogue.choices;
        state.currentSessionId = dialogue.sessionId;
        state.currentTargetId.clear();
    } else if (state.activitiesOpen) {
        const auto* activity = selectedActivity(snapshot, state);
        if (!activity) {
            // Пустой список — валидное состояние, а не отсутствие экрана.
            // Явный empty state не даёт клиенту показать старую активность
            // или подставить демо-задание.
            state.currentSessionId.clear();
            state.currentTargetId.clear();
            state.focusedChoiceIndex = -1;
            state.hoveredChoiceIndex = -1;
            state.bodyScroll = 0;
            state.choicesScroll = 0;
            model.title = "Задания";
            model.subtitle = "Нет активных заданий";
            model.status = "Пусто";
            model.body = "У вас пока нет активных заданий. Новые поручения "
                         "появятся после разговора с NPC или на станции.";
            model.summaryTitle = "Активности";
            model.summaryLines.push_back("Активных заданий: 0");
            model.activityNavigation = false;
            model.focusedChoiceIndex = -1;
            model.hoveredChoiceIndex = -1;
            model.lightTheme = state.lightTheme;
            return model;
        }
        model.title = "Задания";
        model.subtitle = activity->title;
        model.status = activityStatusText(activity->status);
        model.body = activity->body;
        bool others = false;
        for (const auto& other : interaction.activities) {
            if (other.activityId == activity->activityId) continue;
            if (!others) { model.body += "\n\nДругие задания:\n"; others = true; }
            else model.body += "\n";
            model.body += activityStatusText(other.status) + ": " + other.title;
        }
        model.summaryTitle = activity->title;
        if (activity->objective) model.summaryLines.push_back("Цель: " + *activity->objective);
        model.summaryLines.push_back("Статус: " + model.status);
        model.summaryLines.push_back("Прогресс: " + std::to_string(activity->progress));
        model.summaryLines.push_back(rewardText(*activity));
        model.choices = activity->choices;
        if (activity->canAccept) model.choices.push_back({"@accept", "Принять задание", true});
        if (activity->canTurnIn) model.choices.push_back({"@turn-in", "Сдать задание", true});
        model.activityNavigation = interaction.activities.size() > 1;
        state.currentSessionId.clear();
        state.currentTargetId = activity->activityId;
    } else {
        state.currentSessionId.clear();
        state.currentTargetId.clear();
        return std::nullopt;
    }

    if (state.focusedChoiceIndex < 0 || state.focusedChoiceIndex >= static_cast<int>(model.choices.size()) ||
        !model.choices[state.focusedChoiceIndex].enabled) {
        state.focusedChoiceIndex = -1;
        for (size_t index = 0; index < model.choices.size(); ++index) {
            if (model.choices[index].enabled) { state.focusedChoiceIndex = static_cast<int>(index); break; }
        }
    }
    state.bodyScroll = std::clamp(state.bodyScroll, 0.0f, std::max(0.0f, state.maxBodyScroll));
    state.choicesScroll = std::clamp(state.choicesScroll, 0.0f, std::max(0.0f, state.maxChoicesScroll));
    model.focusedChoiceIndex = state.focusedChoiceIndex;
    model.hoveredChoiceIndex = state.hoveredChoiceIndex;
    model.bodyScroll = state.bodyScroll;
    model.choicesScroll = state.choicesScroll;
    model.lightTheme = state.lightTheme;
    return model;
}

std::optional<int> InteractionLayout::choiceAt(float x, float y) const {
    if (!choicesViewport.contains(x, y)) return std::nullopt;
    for (size_t index = 0; index < choiceRects.size(); ++index) {
        if (choiceRects[index].contains(x, y)) return static_cast<int>(index);
    }
    return std::nullopt;
}

InteractionLayout measureInteractionLayout(
    int windowWidth,
    int windowHeight,
    float bodyContentHeight,
    int choiceCount,
    float bodyScroll,
    float choicesScroll,
    bool activityNavigation) {
    constexpr float padding = 24;
    constexpr float gap = 16;
    constexpr float header = 48;
    constexpr float choiceHeight = 44;
    constexpr float choiceGap = 8;
    const float width = static_cast<float>(std::max(0, windowWidth));
    const float height = static_cast<float>(std::max(0, windowHeight));
    const float choiceContentHeight = choiceCount == 0 ? 0 :
        padding * 2 + choiceCount * choiceHeight + (choiceCount - 1) * choiceGap;
    const float choicesHeight = std::min(height * 0.35f, choiceContentHeight);
    const float choicesY = std::max(0.0f, height - padding - choicesHeight);
    const float bodyY = std::min(height, padding + header + gap);
    const float bodyBottom = choicesHeight > 0 ? choicesY - gap : height - padding;
    const float bodyHeight = std::max(0.0f, bodyBottom - bodyY);
    const float innerWidth = std::max(0.0f, width - padding * 2);
    const bool hasSummary = windowWidth >= 720;
    const float bodyWidth = hasSummary ? std::max(0.0f, (innerWidth - gap) * 0.70f) : innerWidth;
    const float summaryWidth = hasSummary ? std::max(0.0f, innerWidth - gap - bodyWidth) : 0;

    InteractionLayout layout;
    layout.body = {padding, bodyY, bodyWidth, bodyHeight};
    layout.summary = hasSummary ? UiRect{layout.body.right() + gap, bodyY, summaryWidth, bodyHeight} : UiRect{};
    layout.choicesViewport = {padding, choicesY, innerWidth, choicesHeight};
    layout.maxBodyScroll = std::max(0.0f, std::max(0.0f, bodyContentHeight) - bodyHeight);
    layout.maxChoicesScroll = std::max(0.0f, choiceContentHeight - choicesHeight);
    layout.bodyScroll = std::clamp(bodyScroll, 0.0f, layout.maxBodyScroll);
    layout.choicesScroll = std::clamp(choicesScroll, 0.0f, layout.maxChoicesScroll);
    const float choiceWidth = std::max(0.0f, innerWidth - padding * 2);
    for (int index = 0; index < choiceCount; ++index) {
        layout.choiceRects.push_back({layout.choicesViewport.x + padding,
            choicesY + padding + index * (choiceHeight + choiceGap) - layout.choicesScroll,
            choiceWidth, choiceHeight});
    }
    if (activityNavigation) {
        layout.previousActivityRect = {std::max(0.0f, width - 120), 18, 44, 44};
        layout.nextActivityRect = {std::max(0.0f, width - 68), 18, 44, 44};
    }
    return layout;
}
