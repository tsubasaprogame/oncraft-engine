#pragma once

#include "scene/Mesh.h"

namespace MeshFactory {
    Mesh createCube();
    Mesh createShip();
    Mesh createShipLod();
    Mesh createQuad();
    Mesh createSphere(int segments = 24, int rings = 12);
    Mesh createPlanet100K();
}
