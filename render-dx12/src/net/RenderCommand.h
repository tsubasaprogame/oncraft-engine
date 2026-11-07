#pragma once

#include <optional>
#include <string>

#include <nlohmann/json.hpp>

struct RenderCommand {
    std::string commandId;
    std::string kind;
    std::optional<int> x;
    std::optional<int> y;
    std::optional<int> slotIndex;
    std::optional<std::string> targetId;
    std::optional<std::string> sessionId;
    std::optional<std::string> choiceId;
};

struct CommandAck {
    int schemaVersion = 1;
    std::string commandId;
    bool accepted = false;
    std::string code;
    std::string message;
};

RenderCommand startTurnCommand(const std::string& commandId);
RenderCommand setAutopilotCommand(const std::string& commandId, int x, int y);
RenderCommand simpleCommand(const std::string& commandId, const std::string& kind);
RenderCommand targetCommand(
    const std::string& commandId, const std::string& kind, const std::string& targetId);
RenderCommand weaponTargetCommand(
    const std::string& commandId,
    const std::string& kind,
    int slotIndex,
    const std::string& targetId);
RenderCommand dialogueChoiceCommand(
    const std::string& commandId, const std::string& sessionId, const std::string& choiceId);
RenderCommand activityChoiceCommand(
    const std::string& commandId, const std::string& targetId, const std::string& choiceId);
std::string encodeCommand(const RenderCommand& command);
std::optional<CommandAck> decodeCommandAck(const nlohmann::json& message);
std::string makeCommandId();
