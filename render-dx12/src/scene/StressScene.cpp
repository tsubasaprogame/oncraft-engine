#include "scene/StressScene.h"

#include <cmath>
#include <stdexcept>
#include <string>
#include <utility>

void appendStressObjects(Snapshot& snapshot, int totalObjects) {
    if (totalObjects < 1) throw std::invalid_argument("stress count must be positive");
    int index = 0;
    while (static_cast<int>(snapshot.ships.size() + snapshot.bodies.size()) < totalObjects) {
        const double angle = index * 2.399963229728653;
        const double distance = 30.0 + 12.0 * std::sqrt(static_cast<double>(index));
        Ship ship;
        ship.id = "stress-ship-" + std::to_string(index);
        ship.player = index == 0;
        ship.position = {std::cos(angle) * distance, std::sin(angle) * distance};
        ship.heading = std::fmod(index * 37.0, 360.0);
        ship.hullHp = ship.maxHullHp = 100;
        snapshot.ships.push_back(std::move(ship));
        ++index;
        if (static_cast<int>(snapshot.ships.size() + snapshot.bodies.size()) >= totalObjects) break;
        Body body;
        body.id = "stress-body-" + std::to_string(index);
        body.kind = index % 5 == 0 ? "MOON" : "PLANET";
        body.position = {std::cos(-angle) * distance, std::sin(-angle) * distance};
        body.radius = 3.0 + static_cast<double>(index % 7);
        snapshot.bodies.push_back(std::move(body));
        ++index;
    }
}
