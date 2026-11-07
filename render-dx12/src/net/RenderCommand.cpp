#include "net/RenderCommand.h"

#include <stdexcept>

#include <windows.h>
#include <rpc.h>

RenderCommand startTurnCommand(const std::string& commandId) {
    return {commandId, "START_TURN"};
}

RenderCommand setAutopilotCommand(const std::string& commandId, int x, int y) {
    RenderCommand command{commandId, "SET_AUTOPILOT"};
    command.x = x;
    command.y = y;
    return command;
}

RenderCommand simpleCommand(const std::string& commandId, const std::string& kind) {
    return {commandId, kind};
}

RenderCommand targetCommand(
    const std::string& commandId, const std::string& kind, const std::string& targetId) {
    RenderCommand command{commandId, kind};
    command.targetId = targetId;
    return command;
}

RenderCommand weaponTargetCommand(
    const std::string& commandId,
    const std::string& kind,
    int slotIndex,
    const std::string& targetId) {
    RenderCommand command = targetCommand(commandId, kind, targetId);
    command.slotIndex = slotIndex;
    return command;
}

RenderCommand dialogueChoiceCommand(
    const std::string& commandId, const std::string& sessionId, const std::string& choiceId) {
    RenderCommand command{commandId, "CHOOSE_DIALOGUE"};
    command.sessionId = sessionId;
    command.choiceId = choiceId;
    return command;
}

RenderCommand activityChoiceCommand(
    const std::string& commandId, const std::string& targetId, const std::string& choiceId) {
    RenderCommand command = targetCommand(commandId, "CHOOSE_ACTIVITY", targetId);
    command.choiceId = choiceId;
    return command;
}

std::string encodeCommand(const RenderCommand& command) {
    nlohmann::json json = {
        {"schemaVersion", 1},
        {"commandId", command.commandId},
        {"kind", command.kind},
        {"type", "COMMAND"},
    };
    if (command.x) json["x"] = *command.x;
    if (command.y) json["y"] = *command.y;
    if (command.slotIndex) json["slotIndex"] = *command.slotIndex;
    if (command.targetId) json["targetId"] = *command.targetId;
    if (command.sessionId) json["sessionId"] = *command.sessionId;
    if (command.choiceId) json["choiceId"] = *command.choiceId;
    return json.dump();
}

std::optional<CommandAck> decodeCommandAck(const nlohmann::json& message) {
    if (message.value("type", "") != "COMMAND_ACK") return std::nullopt;
    CommandAck ack;
    ack.schemaVersion = message.value("schemaVersion", 1);
    ack.commandId = message.at("commandId").get<std::string>();
    ack.accepted = message.at("accepted").get<bool>();
    ack.code = message.contains("code") && !message.at("code").is_null()
        ? message.at("code").get<std::string>() : "";
    ack.message = message.contains("message") && !message.at("message").is_null()
        ? message.at("message").get<std::string>() : "";
    return ack;
}

std::string makeCommandId() {
    UUID uuid = {};
    const RPC_STATUS created = UuidCreate(&uuid);
    if (created != RPC_S_OK) throw std::runtime_error("UuidCreate failed");

    RPC_CSTR text = nullptr;
    const RPC_STATUS converted = UuidToStringA(&uuid, &text);
    if (converted != RPC_S_OK) throw std::runtime_error("UuidToStringA failed");
    std::string result(reinterpret_cast<const char*>(text));
    RpcStringFreeA(&text);
    return result;
}
