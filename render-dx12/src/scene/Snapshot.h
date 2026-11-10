#pragma once

#include <map>
#include <optional>
#include <string>
#include <vector>

#include <nlohmann/json.hpp>

struct Point {
    double x = 0;
    double y = 0;
};

struct ModuleState {
    int slotIndex = 0;
    std::string moduleId;
    bool enabled = false;
    int energyAllocation = 0;
    bool broken = false;
};

struct Weapon {
    int slotIndex = 0;
    std::string moduleId;
    int damage = 0;
    int range = 0;
    int initiative = 0;
    std::string damageType;
};

struct Ship {
    std::string id;
    bool player = false;
    std::string modelId;
    Point position;
    double heading = 0;
    double speed = 0;
    double hullHp = 0;
    double maxHullHp = 0;
    double shieldHp = 0;
    double maxShieldHp = 0;
    std::vector<ModuleState> modules;
    std::vector<Weapon> weapons;
    int shieldReductionPercent = 0;
    std::optional<Point> autopilotTarget;
};

struct Body {
    std::string id;
    std::string kind;
    std::string modelId;
    Point position;
    double radius = 0;
};

struct WeaponTarget {
    int slotIndex = 0;
    std::string targetId;
};

struct Shot {
    std::string shooterId;
    std::string targetId;
    Point from;
    Point to;
    int damage = 0;
    std::string moduleId;
    int slotIndex = 0;
    std::string damageType;
    int volleyIndex = 0;
    int delayTicks = 0;
};

struct Combat {
    int turnNumber = 0;
    int resolutionTicksTotal = 0;
    int tickRemaining = 0;
    std::optional<std::string> sharedTargetId;
    std::vector<WeaponTarget> weaponTargets;
    std::vector<Shot> lastShots;
};

struct Facility {
    std::string id;
    std::string name;
    std::string kind;
    std::optional<std::string> hubDialogueId;
    std::optional<std::string> hubNpcId;
};

struct Landing {
    std::string targetId;
    long long requestTick = 0;

    bool operator==(const Landing& other) const {
        return targetId == other.targetId && requestTick == other.requestTick;
    }
};

struct Location {
    std::string kind = "SPACE";
    std::string systemId;
    std::string planetId;
    std::string facilityId;
    std::vector<Facility> facilities;
    std::vector<std::string> landableTargetIds;
    std::optional<Landing> pendingLanding;
};

struct Choice {
    std::string id;
    std::string text;
    bool enabled = true;
};

struct ItemReward {
    std::string itemId;
    int count = 0;
};

struct Reward {
    long long credits = 0;
    std::vector<ItemReward> items;
    std::map<std::string, int> reputation;
    std::vector<std::string> unlocks;
    std::vector<std::string> nextActivityIds;
};

struct ActivitySummary {
    std::string activityId;
    std::string title;
    std::string body;
    std::optional<std::string> objective;
    std::string status;
    bool readyToTurnIn = false;
    bool canAccept = false;
    bool canTurnIn = false;
    std::optional<std::string> currentStepId;
    int progress = 0;
    std::optional<std::string> imageId;
    std::vector<Choice> choices;
    Reward reward;
};

struct Dialogue {
    std::string sessionId;
    std::string dialogueId;
    std::string npcId;
    std::string title;
    std::string speaker;
    std::string body;
    std::optional<std::string> imageId;
    std::vector<Choice> choices;
    bool terminal = false;
};

struct Interaction {
    long long credits = 0;
    std::optional<Dialogue> dialogue;
    std::vector<ActivitySummary> activities;
};

struct Snapshot {
    long long sequence = 0;
    long long tick = 0;
    std::string systemId;
    std::string worldPhase;
    std::vector<Ship> ships;
    std::vector<Body> bodies;
    std::optional<Combat> combat;
    Location location;
    std::optional<Interaction> interaction;
};

namespace render_json {

template <typename T>
void readDefault(const nlohmann::json& json, const char* key, T& output) {
    if (json.contains(key) && !json.at(key).is_null()) json.at(key).get_to(output);
}

template <typename T>
void readOptional(const nlohmann::json& json, const char* key, std::optional<T>& output) {
    if (json.contains(key) && !json.at(key).is_null()) {
        output = json.at(key).get<T>();
    } else {
        output.reset();
    }
}

template <typename T>
void writeOptional(nlohmann::json& json, const char* key, const std::optional<T>& value) {
    if (value) json[key] = *value;
}

} // namespace render_json

inline void from_json(const nlohmann::json& json, Point& point) {
    json.at("x").get_to(point.x);
    json.at("y").get_to(point.y);
}

inline void to_json(nlohmann::json& json, const Point& point) {
    json = {{"x", point.x}, {"y", point.y}};
}

inline void from_json(const nlohmann::json& json, ModuleState& module) {
    json.at("slotIndex").get_to(module.slotIndex);
    json.at("moduleId").get_to(module.moduleId);
    render_json::readDefault(json, "enabled", module.enabled);
    render_json::readDefault(json, "energyAllocation", module.energyAllocation);
    render_json::readDefault(json, "broken", module.broken);
}

inline void to_json(nlohmann::json& json, const ModuleState& module) {
    json = {{"slotIndex", module.slotIndex}, {"moduleId", module.moduleId},
            {"enabled", module.enabled}, {"energyAllocation", module.energyAllocation},
            {"broken", module.broken}};
}

inline void from_json(const nlohmann::json& json, Weapon& weapon) {
    json.at("slotIndex").get_to(weapon.slotIndex);
    json.at("moduleId").get_to(weapon.moduleId);
    json.at("damage").get_to(weapon.damage);
    json.at("range").get_to(weapon.range);
    json.at("initiative").get_to(weapon.initiative);
    json.at("damageType").get_to(weapon.damageType);
}

inline void to_json(nlohmann::json& json, const Weapon& weapon) {
    json = {{"slotIndex", weapon.slotIndex}, {"moduleId", weapon.moduleId},
            {"damage", weapon.damage}, {"range", weapon.range},
            {"initiative", weapon.initiative}, {"damageType", weapon.damageType}};
}

inline void from_json(const nlohmann::json& json, Ship& ship) {
    json.at("id").get_to(ship.id);
    render_json::readDefault(json, "player", ship.player);
    json.at("modelId").get_to(ship.modelId);
    json.at("position").get_to(ship.position);
    json.at("heading").get_to(ship.heading);
    json.at("speed").get_to(ship.speed);
    json.at("hullHp").get_to(ship.hullHp);
    json.at("maxHullHp").get_to(ship.maxHullHp);
    json.at("shieldHp").get_to(ship.shieldHp);
    json.at("maxShieldHp").get_to(ship.maxShieldHp);
    render_json::readDefault(json, "modules", ship.modules);
    render_json::readDefault(json, "weapons", ship.weapons);
    render_json::readDefault(json, "shieldReductionPercent", ship.shieldReductionPercent);
    render_json::readOptional(json, "autopilotTarget", ship.autopilotTarget);
}

inline void to_json(nlohmann::json& json, const Ship& ship) {
    json = {{"id", ship.id}, {"player", ship.player}, {"modelId", ship.modelId},
            {"position", ship.position}, {"heading", ship.heading}, {"speed", ship.speed},
            {"hullHp", ship.hullHp}, {"maxHullHp", ship.maxHullHp},
            {"shieldHp", ship.shieldHp}, {"maxShieldHp", ship.maxShieldHp},
            {"modules", ship.modules}, {"weapons", ship.weapons},
            {"shieldReductionPercent", ship.shieldReductionPercent}};
    render_json::writeOptional(json, "autopilotTarget", ship.autopilotTarget);
}

inline void from_json(const nlohmann::json& json, Body& body) {
    json.at("id").get_to(body.id);
    json.at("kind").get_to(body.kind);
    json.at("modelId").get_to(body.modelId);
    json.at("position").get_to(body.position);
    json.at("radius").get_to(body.radius);
}

inline void to_json(nlohmann::json& json, const Body& body) {
    json = {{"id", body.id}, {"kind", body.kind}, {"modelId", body.modelId},
            {"position", body.position}, {"radius", body.radius}};
}

inline void from_json(const nlohmann::json& json, WeaponTarget& target) {
    json.at("slotIndex").get_to(target.slotIndex);
    json.at("targetId").get_to(target.targetId);
}

inline void to_json(nlohmann::json& json, const WeaponTarget& target) {
    json = {{"slotIndex", target.slotIndex}, {"targetId", target.targetId}};
}

inline void from_json(const nlohmann::json& json, Shot& shot) {
    json.at("shooterId").get_to(shot.shooterId);
    json.at("targetId").get_to(shot.targetId);
    json.at("from").get_to(shot.from);
    json.at("to").get_to(shot.to);
    json.at("damage").get_to(shot.damage);
    json.at("moduleId").get_to(shot.moduleId);
    json.at("slotIndex").get_to(shot.slotIndex);
    json.at("damageType").get_to(shot.damageType);
    json.at("volleyIndex").get_to(shot.volleyIndex);
    json.at("delayTicks").get_to(shot.delayTicks);
}

inline void to_json(nlohmann::json& json, const Shot& shot) {
    json = {{"shooterId", shot.shooterId}, {"targetId", shot.targetId},
            {"from", shot.from}, {"to", shot.to}, {"damage", shot.damage},
            {"moduleId", shot.moduleId}, {"slotIndex", shot.slotIndex},
            {"damageType", shot.damageType}, {"volleyIndex", shot.volleyIndex},
            {"delayTicks", shot.delayTicks}};
}

inline void from_json(const nlohmann::json& json, Combat& combat) {
    json.at("turnNumber").get_to(combat.turnNumber);
    json.at("resolutionTicksTotal").get_to(combat.resolutionTicksTotal);
    json.at("tickRemaining").get_to(combat.tickRemaining);
    render_json::readOptional(json, "sharedTargetId", combat.sharedTargetId);
    render_json::readDefault(json, "weaponTargets", combat.weaponTargets);
    render_json::readDefault(json, "lastShots", combat.lastShots);
}

inline void to_json(nlohmann::json& json, const Combat& combat) {
    json = {{"turnNumber", combat.turnNumber},
            {"resolutionTicksTotal", combat.resolutionTicksTotal},
            {"tickRemaining", combat.tickRemaining},
            {"weaponTargets", combat.weaponTargets}, {"lastShots", combat.lastShots}};
    render_json::writeOptional(json, "sharedTargetId", combat.sharedTargetId);
}

inline void from_json(const nlohmann::json& json, Facility& facility) {
    json.at("id").get_to(facility.id);
    json.at("name").get_to(facility.name);
    json.at("kind").get_to(facility.kind);
    render_json::readOptional(json, "hubDialogueId", facility.hubDialogueId);
    render_json::readOptional(json, "hubNpcId", facility.hubNpcId);
}

inline void to_json(nlohmann::json& json, const Facility& facility) {
    json = {{"id", facility.id}, {"name", facility.name}, {"kind", facility.kind}};
    render_json::writeOptional(json, "hubDialogueId", facility.hubDialogueId);
    render_json::writeOptional(json, "hubNpcId", facility.hubNpcId);
}

inline void from_json(const nlohmann::json& json, Landing& landing) {
    json.at("targetId").get_to(landing.targetId);
    json.at("requestTick").get_to(landing.requestTick);
}

inline void to_json(nlohmann::json& json, const Landing& landing) {
    json = {{"targetId", landing.targetId}, {"requestTick", landing.requestTick}};
}

inline void from_json(const nlohmann::json& json, Location& location) {
    render_json::readDefault(json, "kind", location.kind);
    render_json::readDefault(json, "systemId", location.systemId);
    render_json::readDefault(json, "planetId", location.planetId);
    render_json::readDefault(json, "facilityId", location.facilityId);
    render_json::readDefault(json, "facilities", location.facilities);
    render_json::readDefault(json, "landableTargetIds", location.landableTargetIds);
    render_json::readOptional(json, "pendingLanding", location.pendingLanding);
}

inline void to_json(nlohmann::json& json, const Location& location) {
    json = {{"kind", location.kind}, {"systemId", location.systemId},
            {"facilities", location.facilities},
            {"landableTargetIds", location.landableTargetIds}};
    if (!location.planetId.empty()) json["planetId"] = location.planetId;
    if (!location.facilityId.empty()) json["facilityId"] = location.facilityId;
    render_json::writeOptional(json, "pendingLanding", location.pendingLanding);
}

inline void from_json(const nlohmann::json& json, Choice& choice) {
    json.at("id").get_to(choice.id);
    json.at("text").get_to(choice.text);
    render_json::readDefault(json, "enabled", choice.enabled);
}

inline void to_json(nlohmann::json& json, const Choice& choice) {
    json = {{"id", choice.id}, {"text", choice.text}, {"enabled", choice.enabled}};
}

inline void from_json(const nlohmann::json& json, ItemReward& item) {
    json.at("itemId").get_to(item.itemId);
    json.at("count").get_to(item.count);
}

inline void to_json(nlohmann::json& json, const ItemReward& item) {
    json = {{"itemId", item.itemId}, {"count", item.count}};
}

inline void from_json(const nlohmann::json& json, Reward& reward) {
    render_json::readDefault(json, "credits", reward.credits);
    render_json::readDefault(json, "items", reward.items);
    render_json::readDefault(json, "reputation", reward.reputation);
    render_json::readDefault(json, "unlocks", reward.unlocks);
    render_json::readDefault(json, "nextActivityIds", reward.nextActivityIds);
}

inline void to_json(nlohmann::json& json, const Reward& reward) {
    json = {{"credits", reward.credits}, {"items", reward.items},
            {"reputation", reward.reputation}, {"unlocks", reward.unlocks},
            {"nextActivityIds", reward.nextActivityIds}};
}

inline void from_json(const nlohmann::json& json, ActivitySummary& activity) {
    json.at("activityId").get_to(activity.activityId);
    json.at("title").get_to(activity.title);
    render_json::readDefault(json, "body", activity.body);
    render_json::readOptional(json, "objective", activity.objective);
    json.at("status").get_to(activity.status);
    render_json::readDefault(json, "readyToTurnIn", activity.readyToTurnIn);
    render_json::readDefault(json, "canAccept", activity.canAccept);
    render_json::readDefault(json, "canTurnIn", activity.canTurnIn);
    render_json::readOptional(json, "currentStepId", activity.currentStepId);
    render_json::readDefault(json, "progress", activity.progress);
    render_json::readOptional(json, "imageId", activity.imageId);
    render_json::readDefault(json, "choices", activity.choices);
    render_json::readDefault(json, "reward", activity.reward);
}

inline void to_json(nlohmann::json& json, const ActivitySummary& activity) {
    json = {{"activityId", activity.activityId}, {"title", activity.title},
            {"body", activity.body}, {"status", activity.status},
            {"readyToTurnIn", activity.readyToTurnIn}, {"canAccept", activity.canAccept},
            {"canTurnIn", activity.canTurnIn}, {"progress", activity.progress},
            {"choices", activity.choices}, {"reward", activity.reward}};
    render_json::writeOptional(json, "objective", activity.objective);
    render_json::writeOptional(json, "currentStepId", activity.currentStepId);
    render_json::writeOptional(json, "imageId", activity.imageId);
}

inline void from_json(const nlohmann::json& json, Dialogue& dialogue) {
    json.at("sessionId").get_to(dialogue.sessionId);
    json.at("dialogueId").get_to(dialogue.dialogueId);
    json.at("npcId").get_to(dialogue.npcId);
    json.at("title").get_to(dialogue.title);
    json.at("speaker").get_to(dialogue.speaker);
    json.at("body").get_to(dialogue.body);
    render_json::readOptional(json, "imageId", dialogue.imageId);
    render_json::readDefault(json, "choices", dialogue.choices);
    render_json::readDefault(json, "terminal", dialogue.terminal);
}

inline void to_json(nlohmann::json& json, const Dialogue& dialogue) {
    json = {{"sessionId", dialogue.sessionId}, {"dialogueId", dialogue.dialogueId},
            {"npcId", dialogue.npcId}, {"title", dialogue.title},
            {"speaker", dialogue.speaker}, {"body", dialogue.body},
            {"choices", dialogue.choices}, {"terminal", dialogue.terminal}};
    render_json::writeOptional(json, "imageId", dialogue.imageId);
}

inline void from_json(const nlohmann::json& json, Interaction& interaction) {
    json.at("credits").get_to(interaction.credits);
    render_json::readOptional(json, "dialogue", interaction.dialogue);
    render_json::readDefault(json, "activities", interaction.activities);
}

inline void to_json(nlohmann::json& json, const Interaction& interaction) {
    json = {{"credits", interaction.credits}, {"activities", interaction.activities}};
    render_json::writeOptional(json, "dialogue", interaction.dialogue);
}

inline void from_json(const nlohmann::json& json, Snapshot& snapshot) {
    json.at("sequence").get_to(snapshot.sequence);
    json.at("tick").get_to(snapshot.tick);
    json.at("systemId").get_to(snapshot.systemId);
    json.at("worldPhase").get_to(snapshot.worldPhase);
    json.at("ships").get_to(snapshot.ships);
    json.at("bodies").get_to(snapshot.bodies);
    render_json::readOptional(json, "combat", snapshot.combat);
    render_json::readDefault(json, "location", snapshot.location);
    render_json::readOptional(json, "interaction", snapshot.interaction);
}

inline void to_json(nlohmann::json& json, const Snapshot& snapshot) {
    json = {{"sequence", snapshot.sequence}, {"tick", snapshot.tick},
            {"systemId", snapshot.systemId}, {"worldPhase", snapshot.worldPhase},
            {"ships", snapshot.ships}, {"bodies", snapshot.bodies},
            {"location", snapshot.location}};
    render_json::writeOptional(json, "combat", snapshot.combat);
    render_json::writeOptional(json, "interaction", snapshot.interaction);
}

inline bool isNewer(const Snapshot& candidate, const Snapshot& last) {
    return (candidate.systemId == last.systemId && candidate.sequence > last.sequence) ||
           candidate.systemId != last.systemId;
}
