#include "net/RenderCommand.h"

#include <stdexcept>

#include <windows.h>
#include <rpc.h>

RenderCommand startTurnCommand(const std::string& commandId) {
    return {commandId, "START_TURN", std::nullopt, std::nullopt};
}

RenderCommand setAutopilotCommand(const std::string& commandId, int x, int y) {
    return {commandId, "SET_AUTOPILOT", x, y};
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
