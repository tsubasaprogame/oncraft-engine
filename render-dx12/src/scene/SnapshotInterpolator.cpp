#include "scene/SnapshotInterpolator.h"

#include <algorithm>
#include <cmath>
#include <string>
#include <unordered_map>

namespace {

Point lerp(const Point& from, const Point& to, double alpha) {
    return {
        from.x + (to.x - from.x) * alpha,
        from.y + (to.y - from.y) * alpha,
    };
}

} // namespace

void SnapshotInterpolator::offer(const Snapshot& snapshot, std::int64_t nowNanos) {
    if (current_ && current_->systemId == snapshot.systemId && snapshot.sequence <= current_->sequence) {
        return;
    }
    previous_ = current_ && current_->systemId == snapshot.systemId
        ? current_
        : std::nullopt;
    current_ = snapshot;
    receivedAt_ = nowNanos;
}

std::optional<Snapshot> SnapshotInterpolator::sample(std::int64_t nowNanos) const {
    if (!current_) return std::nullopt;
    if (!previous_) return current_;

    const double alpha = std::clamp(
        static_cast<double>(nowNanos - receivedAt_) / static_cast<double>(tickNanos_),
        0.0,
        1.0);
    std::unordered_map<std::string, const Ship*> oldShips;
    std::unordered_map<std::string, const Body*> oldBodies;
    for (const Ship& ship : previous_->ships) oldShips[ship.id] = &ship;
    for (const Body& body : previous_->bodies) oldBodies[body.id] = &body;

    Snapshot result = *current_;
    for (Ship& ship : result.ships) {
        const auto found = oldShips.find(ship.id);
        if (found == oldShips.end()) continue;
        const Ship& old = *found->second;
        ship.position = lerp(old.position, ship.position, alpha);
        const double heading = old.heading + std::remainder(ship.heading - old.heading, 360.0) * alpha;
        ship.heading = std::fmod(std::fmod(heading, 360.0) + 360.0, 360.0);
    }
    for (Body& body : result.bodies) {
        const auto found = oldBodies.find(body.id);
        if (found == oldBodies.end()) continue;
        body.position = lerp(found->second->position, body.position, alpha);
    }
    return result;
}
