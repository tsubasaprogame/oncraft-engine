#include <iostream>
#include <stdexcept>
#include <string>

#include "net/RenderCommand.h"

namespace {

void expect(bool condition, const char* message) {
    if (!condition) throw std::runtime_error(message);
}

void testStartTurnJson() {
    const std::string encoded = encodeCommand(startTurnCommand("turn-1"));
    const auto json = nlohmann::json::parse(encoded);
    expect(json.at("schemaVersion") == 1, "schema version");
    expect(json.at("commandId") == "turn-1", "command id");
    expect(json.at("kind") == "START_TURN", "start turn kind");
    expect(json.at("type") == "COMMAND", "message type");
    expect(!json.contains("x") && !json.contains("y"), "start turn has no coordinates");
    expect(encoded.back() != '\n', "transport owns the newline");
}

void testAutopilotJson() {
    const auto command = setAutopilotCommand("move-1", 50, -30);
    const auto json = nlohmann::json::parse(encodeCommand(command));
    expect(json.at("kind") == "SET_AUTOPILOT", "autopilot kind");
    expect(json.at("x") == 50 && json.at("y") == -30, "world coordinates");
}

void testAckDecode() {
    const auto ack = decodeCommandAck(nlohmann::json::parse(R"json({
        "schemaVersion": 1,
        "commandId": "move-1",
        "accepted": false,
        "code": "BUSY",
        "message": "Turn is resolving",
        "type": "COMMAND_ACK"
    })json"));
    expect(ack.has_value(), "ack message must be recognized");
    expect(ack->commandId == "move-1", "ack command id");
    expect(!ack->accepted, "ack accepted flag");
    expect(ack->code == "BUSY", "ack code");
    expect(ack->message == "Turn is resolving", "ack message");
    expect(!decodeCommandAck(nlohmann::json::parse(R"json({"type":"SNAPSHOT"})json")).has_value(),
           "snapshots are not ack messages");
}

void testAckDecodeNullOptionals() {
    const auto ack = decodeCommandAck(nlohmann::json::parse(R"json({
        "schemaVersion": 1,
        "commandId": "move-2",
        "accepted": true,
        "code": null,
        "message": null,
        "type": "COMMAND_ACK"
    })json"));
    expect(ack.has_value(), "real bridge ACK with null optional fields must decode");
    expect(ack->accepted && ack->code.empty() && ack->message.empty(),
           "null optional ACK fields become empty strings");
}

void testCommandIdsAreUuidShapedAndUnique() {
    const std::string first = makeCommandId();
    const std::string second = makeCommandId();
    expect(first.size() == 36, "UUID string length");
    expect(first[8] == '-' && first[13] == '-' && first[18] == '-' && first[23] == '-',
           "UUID hyphen positions");
    expect(first != second, "UUIDs must be unique");
}

void testExtendedCommands() {
    const auto weapon = weaponTargetCommand("weapon-1", "SET_WEAPON_TARGET", 2, "pirate");
    const auto weaponJson = nlohmann::json::parse(encodeCommand(weapon));
    expect(weaponJson.at("slotIndex") == 2, "weapon slot index");
    expect(weaponJson.at("targetId") == "pirate", "weapon target");
    expect(!weaponJson.contains("sessionId") && !weaponJson.contains("choiceId"),
           "weapon command omits interaction fields");

    const auto dialogue = dialogueChoiceCommand("dialogue-1", "session-1", "choice-1");
    const auto dialogueJson = nlohmann::json::parse(encodeCommand(dialogue));
    expect(dialogueJson.at("kind") == "CHOOSE_DIALOGUE", "dialogue command kind");
    expect(dialogueJson.at("sessionId") == "session-1", "dialogue session");
    expect(dialogueJson.at("choiceId") == "choice-1", "dialogue choice");
    expect(!dialogueJson.contains("targetId"), "dialogue command omits activity target");

    const auto activity = activityChoiceCommand("activity-1", "delivery", "choice-2");
    const auto activityJson = nlohmann::json::parse(encodeCommand(activity));
    expect(activityJson.at("kind") == "CHOOSE_ACTIVITY", "activity command kind");
    expect(activityJson.at("targetId") == "delivery", "activity target");
    expect(activityJson.at("choiceId") == "choice-2", "activity choice");

    const auto accept = targetCommand("accept-1", "ACCEPT_ACTIVITY", "delivery");
    expect(nlohmann::json::parse(encodeCommand(accept)).at("kind") == "ACCEPT_ACTIVITY",
           "accept activity command");
}

} // namespace

int main() {
    try {
        testStartTurnJson();
        testAutopilotJson();
        testExtendedCommands();
        testAckDecode();
        testAckDecodeNullOptionals();
        testCommandIdsAreUuidShapedAndUnique();
        std::cout << "protocol_tests: 6 passed\n";
        return 0;
    } catch (const std::exception& error) {
        std::cerr << "protocol_tests: FAIL: " << error.what() << '\n';
        return 1;
    }
}
