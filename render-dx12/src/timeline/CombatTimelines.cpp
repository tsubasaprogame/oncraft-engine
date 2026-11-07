#include "timeline/CombatTimelines.h"

#include <algorithm>
#include <cmath>

void VolleyTimeline::offer(const Snapshot& snapshot, std::int64_t nowNanos) {
    if (current_ && current_->systemId == snapshot.systemId && snapshot.sequence <= current_->sequence) return;
    current_ = snapshot;
    if (!snapshot.combat) {
        shotStates_.clear();
        return;
    }
    const auto& combat = *snapshot.combat;
    const int elapsed = std::max(0, combat.resolutionTicksTotal - combat.tickRemaining);
    std::map<Key, State> next;
    for (const auto& shot : combat.lastShots) {
        const Key key{snapshot.systemId, combat.turnNumber, shot.volleyIndex};
        const auto previous = shotStates_.find(key);
        if (previous != shotStates_.end() && previous->second.elapsedTicks == elapsed) {
            auto state = previous->second;
            state.shot = shot;
            next.emplace(key, std::move(state));
        } else {
            next.emplace(key, State{shot, elapsed, nowNanos});
        }
    }
    shotStates_ = std::move(next);
}

std::vector<ActiveVolleyShot> VolleyTimeline::sample(std::int64_t nowNanos) const {
    std::vector<ActiveVolleyShot> result;
    if (!current_ || !current_->combat) return result;
    const auto& combat = *current_->combat;
    const int elapsed = std::max(0, combat.resolutionTicksTotal - combat.tickRemaining);
    for (const auto& [key, state] : shotStates_) {
        if (state.shot.delayTicks > elapsed) continue;
        const double fraction = std::clamp(
            static_cast<double>(nowNanos - state.receivedAt) / tickNanos_, 0.0, 1.0);
        result.push_back({state.shot, static_cast<float>(state.elapsedTicks - state.shot.delayTicks + fraction)});
    }
    std::sort(result.begin(), result.end(), [](const auto& left, const auto& right) {
        return std::tie(left.shot.delayTicks, left.shot.volleyIndex) <
               std::tie(right.shot.delayTicks, right.shot.volleyIndex);
    });
    return result;
}

void CombatDestructionTimeline::offer(const Snapshot& snapshot, std::int64_t nowNanos) {
    if (current_ && current_->systemId == snapshot.systemId && snapshot.sequence <= current_->sequence) return;
    if (snapshot.location.kind != "SPACE") {
        current_.reset();
        events_.clear();
        return;
    }
    if (!current_ || current_->systemId != snapshot.systemId) events_.clear();
    if (current_ && current_->systemId == snapshot.systemId) {
        std::map<std::string, double> previousHull;
        for (const auto& ship : current_->ships) previousHull[ship.id] = ship.hullHp;
        for (const auto& ship : snapshot.ships) {
            const auto previous = previousHull.find(ship.id);
            if (previous != previousHull.end() && previous->second > 0 && ship.hullHp <= 0 &&
                events_.find(ship.id) == events_.end()) {
                events_.emplace(ship.id, Event{ship.id, ship.position, nowNanos});
            }
        }
    }
    current_ = snapshot;
}

std::vector<ActiveDestruction> CombatDestructionTimeline::sample(std::int64_t nowNanos) const {
    constexpr std::int64_t duration = 600'000'000;
    std::vector<ActiveDestruction> result;
    for (const auto& [id, event] : events_) {
        const auto elapsed = nowNanos - event.startedAt;
        if (elapsed > duration) continue;
        result.push_back({event.shipId, event.position,
                          std::clamp(static_cast<float>(elapsed) / duration, 0.0f, 1.0f)});
    }
    return result;
}
