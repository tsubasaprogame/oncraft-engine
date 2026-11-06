#pragma once

#include <string>
#include <vector>
#include <nlohmann/json.hpp>

struct Point {
    double x = 0;
    double y = 0;
};

struct Ship {
    std::string id;
    bool player = false;  // JSON-протокол: булево (см. RenderContract.Ship.player)
    std::string modelId;
    Point position;
    double heading = 0;
    double speed = 0;
    double hullHp = 0;
    double maxHullHp = 0;
    double shieldHp = 0;
    double maxShieldHp = 0;
};

struct Body {
    std::string id;
    std::string kind;
    std::string modelId;
    Point position;
    double radius = 0;
};

struct Snapshot {
    long long sequence = 0;
    long long tick = 0;
    std::string systemId;
    std::string worldPhase;
    std::vector<Ship> ships;
    std::vector<Body> bodies;
};

// JSON serialization functions

inline void from_json(const nlohmann::json& j, Point& p) {
    j.at("x").get_to(p.x);
    j.at("y").get_to(p.y);
}

inline void to_json(nlohmann::json& j, const Point& p) {
    j = nlohmann::json{{"x", p.x}, {"y", p.y}};
}

inline void from_json(const nlohmann::json& j, Ship& s) {
    j.at("id").get_to(s.id);
    if (j.contains("player")) j.at("player").get_to(s.player);
    j.at("modelId").get_to(s.modelId);
    j.at("position").get_to(s.position);
    j.at("heading").get_to(s.heading);
    j.at("speed").get_to(s.speed);
    j.at("hullHp").get_to(s.hullHp);
    j.at("maxHullHp").get_to(s.maxHullHp);
    j.at("shieldHp").get_to(s.shieldHp);
    j.at("maxShieldHp").get_to(s.maxShieldHp);
}

inline void to_json(nlohmann::json& j, const Ship& s) {
    j = nlohmann::json{{"id", s.id},
                       {"player", s.player},
                       {"modelId", s.modelId},
                       {"position", s.position},
                       {"heading", s.heading},
                       {"speed", s.speed},
                       {"hullHp", s.hullHp},
                       {"maxHullHp", s.maxHullHp},
                       {"shieldHp", s.shieldHp},
                       {"maxShieldHp", s.maxShieldHp}};
}

inline void from_json(const nlohmann::json& j, Body& b) {
    j.at("id").get_to(b.id);
    j.at("kind").get_to(b.kind);
    j.at("modelId").get_to(b.modelId);
    j.at("position").get_to(b.position);
    j.at("radius").get_to(b.radius);
}

inline void to_json(nlohmann::json& j, const Body& b) {
    j = nlohmann::json{{"id", b.id},
                       {"kind", b.kind},
                       {"modelId", b.modelId},
                       {"position", b.position},
                       {"radius", b.radius}};
}

inline void from_json(const nlohmann::json& j, Snapshot& s) {
    j.at("sequence").get_to(s.sequence);
    j.at("tick").get_to(s.tick);
    j.at("systemId").get_to(s.systemId);
    j.at("worldPhase").get_to(s.worldPhase);
    j.at("ships").get_to(s.ships);
    j.at("bodies").get_to(s.bodies);
}

inline void to_json(nlohmann::json& j, const Snapshot& s) {
    j = nlohmann::json{{"sequence", s.sequence},
                       {"tick", s.tick},
                       {"systemId", s.systemId},
                       {"worldPhase", s.worldPhase},
                       {"ships", s.ships},
                       {"bodies", s.bodies}};
}

// Helper function to compare snapshot versions
inline bool isNewer(const Snapshot& cand, const Snapshot& last) {
    return (cand.systemId == last.systemId && cand.sequence > last.sequence) ||
           cand.systemId != last.systemId;
}
