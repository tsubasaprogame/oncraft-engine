#pragma once

#include "scene/RenderOrigin.h"
#include "scene/Snapshot.h"

namespace SceneOrigin {

inline RenderOrigin fromSnapshot(const Snapshot& snapshot) {
    for (const Ship& ship : snapshot.ships) {
        if (ship.player) return RenderOrigin::at(ship.position.x, ship.position.y);
    }
    return RenderOrigin::at(0.0, 0.0);
}

inline DirectX::XMFLOAT3 target(const Snapshot& snapshot, const RenderOrigin& origin) {
    for (const Ship& ship : snapshot.ships) {
        if (ship.player) return origin.relative(ship.position.x, ship.position.y);
    }
    return {0.0f, 0.0f, 0.0f};
}

} // namespace SceneOrigin
