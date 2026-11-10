#pragma once

#include <cstdint>
#include <map>
#include <optional>
#include <string>
#include <tuple>
#include <vector>

#include "scene/Snapshot.h"

struct ActiveVolleyShot {
    Shot shot;
    float ageTicks = 0;
};

class VolleyTimeline {
public:
    explicit VolleyTimeline(std::int64_t tickNanos = 33'333'333) : tickNanos_(tickNanos) {}
    void offer(const Snapshot& snapshot, std::int64_t nowNanos);
    std::vector<ActiveVolleyShot> sample(std::int64_t nowNanos) const;

private:
    using Key = std::tuple<std::string, int, int>;
    struct State {
        Shot shot;
        int elapsedTicks = 0;
        std::int64_t receivedAt = 0;
    };
    std::int64_t tickNanos_;
    std::optional<Snapshot> current_;
    std::map<Key, State> shotStates_;
};

struct ActiveDestruction {
    std::string shipId;
    Point position;
    float progress = 0;
};

class CombatDestructionTimeline {
public:
    void offer(const Snapshot& snapshot, std::int64_t nowNanos);
    std::vector<ActiveDestruction> sample(std::int64_t nowNanos) const;

private:
    struct Event {
        std::string shipId;
        Point position;
        std::int64_t startedAt = 0;
    };
    std::optional<Snapshot> current_;
    std::map<std::string, Event> events_;
};
