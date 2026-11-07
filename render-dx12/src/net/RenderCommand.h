#pragma once

#include <optional>
#include <string>

#include <nlohmann/json.hpp>

struct RenderCommand {
    std::string commandId;
    std::string kind;
    std::optional<int> x;
    std::optional<int> y;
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
std::string encodeCommand(const RenderCommand& command);
std::optional<CommandAck> decodeCommandAck(const nlohmann::json& message);
std::string makeCommandId();
