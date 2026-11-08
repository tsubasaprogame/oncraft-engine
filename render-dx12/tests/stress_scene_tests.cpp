#include "scene/StressScene.h"

#include <cmath>
#include <iostream>
#include <stdexcept>

namespace {
void expect(bool condition, const char* message) {
    if (!condition) throw std::runtime_error(message);
}
}

int main() {
    try {
        Snapshot first;
        Snapshot second;
        appendStressObjects(first, 2000);
        appendStressObjects(second, 2000);
        expect(first.ships.size() + first.bodies.size() == 2000, "stress scene must contain 2000 objects");
        expect(first.ships.size() == second.ships.size() && first.bodies.size() == second.bodies.size(),
            "stress scene must have deterministic object types");
        expect(first.ships[0].player, "stress scene must contain a player");
        expect(first.ships[1].id == second.ships[1].id &&
               first.ships[1].position.x == second.ships[1].position.x &&
               first.ships[1].position.y == second.ships[1].position.y,
            "stress scene must be deterministic");
        Snapshot single;
        appendStressObjects(single, 1);
        expect(single.ships.size() + single.bodies.size() == 1, "single-object stress scene must be exact");
        std::cout << "stress_scene_tests: 5 passed\n";
        return 0;
    } catch (const std::exception& error) {
        std::cerr << "stress_scene_tests: FAIL: " << error.what() << '\n';
        return 1;
    }
}
