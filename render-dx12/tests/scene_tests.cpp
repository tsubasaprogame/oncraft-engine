#include <cmath>
#include <cstdint>
#include <iostream>
#include <stdexcept>
#include <string>

#include "scene/MeshFactory.h"
#include "scene/OrbitCamera.h"
#include "scene/RenderOrigin.h"
#include "scene/SceneOrigin.h"
#include "scene/SnapshotInterpolator.h"

namespace {

void expect(bool condition, const char* message) {
    if (!condition) throw std::runtime_error(message);
}

void expectNear(double actual, double expected, double tolerance, const char* message) {
    if (std::abs(actual - expected) > tolerance) {
        throw std::runtime_error(
            std::string(message) + ": actual=" + std::to_string(actual) +
            ", expected=" + std::to_string(expected));
    }
}

void testMeshFactoryPortsKotlinGeometry() {
    const Mesh cube = MeshFactory::createCube();
    expect(cube.vertices.size() == 24, "cube must have 24 vertices");
    expect(cube.indices.size() == 36, "cube must have 36 indices");
    expectNear(cube.vertices[0].position.x, -0.5, 1e-6, "cube first x");
    expectNear(cube.vertices[0].position.z, 0.5, 1e-6, "cube first z");
    expectNear(cube.vertices[0].normal.z, 1.0, 1e-6, "cube first normal");
    expect(cube.indices[0] == 0 && cube.indices[1] == 1 && cube.indices[2] == 2,
           "cube triangle winding must match Kotlin");

    const Mesh ship = MeshFactory::createShip();
    expect(ship.vertices.size() == 90, "ship must have 30 independent triangles");
    expect(ship.indices.size() == 90, "ship must have 90 indices");
    expectNear(ship.vertices[0].position.z, 0.85, 1e-6, "ship nose must point along +Z");
    for (const MeshVertex& vertex : ship.vertices) {
        const float length = std::sqrt(
            vertex.normal.x * vertex.normal.x +
            vertex.normal.y * vertex.normal.y +
            vertex.normal.z * vertex.normal.z);
        expectNear(length, 1.0, 1e-5, "ship normals must be unit length");
    }

    const Mesh sphere = MeshFactory::createSphere();
    expect(sphere.vertices.size() == 25 * 13, "sphere vertex count must match Kotlin");
    expect(sphere.indices.size() == 24 * 12 * 6, "sphere index count must match Kotlin");
    expectNear(sphere.vertices[0].position.y, 1.0, 1e-6, "sphere north pole");
    expect(sphere.indices[0] == 0 && sphere.indices[1] == 25 && sphere.indices[2] == 1,
           "sphere winding must match Kotlin");

    bool rejected = false;
    try {
        static_cast<void>(MeshFactory::createSphere(2, 12));
    } catch (const std::invalid_argument&) {
        rejected = true;
    }
    expect(rejected, "sphere must reject fewer than three segments");
}

void testReducedMeshesAndImpostorQuad() {
    const Mesh fullShip = MeshFactory::createShip();
    const Mesh reducedShip = MeshFactory::createShipLod();
    expect(!reducedShip.vertices.empty(), "reduced ship must contain vertices");
    expect(reducedShip.indices.size() < fullShip.indices.size(), "reduced ship must use fewer indices");
    expect(reducedShip.indices.size() % 3 == 0, "reduced ship must contain triangles");
    for (const MeshVertex& vertex : reducedShip.vertices) {
        const float length = std::sqrt(
            vertex.normal.x * vertex.normal.x + vertex.normal.y * vertex.normal.y +
            vertex.normal.z * vertex.normal.z);
        expectNear(length, 1.0, 1e-5, "reduced ship normals must be unit length");
    }
    for (const std::uint32_t index : reducedShip.indices) {
        expect(index < reducedShip.vertices.size(), "reduced ship index must be valid");
    }

    const Mesh quad = MeshFactory::createQuad();
    expect(quad.vertices.size() == 4, "impostor quad must have four vertices");
    expect(quad.indices.size() == 6, "impostor quad must have two triangles");
    for (const MeshVertex& vertex : quad.vertices) {
        expect(std::abs(vertex.position.x) == 0.5f && std::abs(vertex.position.y) == 0.5f,
               "impostor quad must span XY -0.5 to 0.5");
        expectNear(vertex.position.z, 0.0, 0.0, "impostor quad must be flat");
    }
}

Snapshot makeSnapshot(const char* system, long long sequence, double x, double heading) {
    Snapshot snapshot;
    snapshot.systemId = system;
    snapshot.sequence = sequence;
    snapshot.tick = sequence * 30;
    Ship ship;
    ship.id = "player";
    ship.position = {x, x * 2.0};
    ship.heading = heading;
    snapshot.ships.push_back(ship);
    Body body;
    body.id = "planet";
    body.position = {x, -x};
    snapshot.bodies.push_back(body);
    return snapshot;
}

void testInterpolatorMatchesKotlinRules() {
    SnapshotInterpolator interpolator;
    expect(!interpolator.sample(0).has_value(), "empty buffer must have no sample");

    interpolator.offer(makeSnapshot("alpha", 1, 0.0, 350.0), 0);
    interpolator.offer(makeSnapshot("alpha", 2, 10.0, 10.0), 1'000'000'000);
    interpolator.offer(makeSnapshot("alpha", 2, 99.0, 99.0), 1'100'000'000);

    const auto middle = interpolator.sample(1'000'000'000 + 33'333'333 / 2);
    expect(middle.has_value(), "two snapshots must produce a sample");
    expectNear(middle->ships[0].position.x, 5.0, 0.001, "ship x interpolation");
    expectNear(middle->ships[0].position.y, 10.0, 0.001, "ship y interpolation");
    expectNear(std::remainder(middle->ships[0].heading, 360.0), 0.0, 0.001,
               "heading must wrap through 360");
    expectNear(middle->bodies[0].position.x, 5.0, 0.001, "body interpolation");

    interpolator.offer(makeSnapshot("beta", 1, 40.0, 90.0), 2'000'000'000);
    const auto reset = interpolator.sample(2'000'000'000 + 33'333'333 / 2);
    expectNear(reset->ships[0].position.x, 40.0, 1e-6, "new system must reset interpolation");
}

void testSnapshotLocationJson() {
    const auto snapshot = nlohmann::json::parse(R"json({
        "sequence": 7,
        "tick": 210,
        "systemId": "alpha",
        "worldPhase": "PLANNING",
        "ships": [],
        "bodies": [],
        "location": {"kind": "PLANET", "systemId": "alpha", "planetId": "planet-1"}
    })json").get<Snapshot>();
    expect(snapshot.location.kind == "PLANET", "location kind must be decoded");
    expect(snapshot.location.planetId == "planet-1", "planet id must be decoded");
}

void testCameraRoundTripAndZoomLimits() {
    OrbitCamera camera;
    expectNear(camera.distance, 70.0, 1e-6, "initial camera distance");
    camera.rotate(0.25f);
    expectNear(camera.yaw, 0.85, 1e-6, "camera rotation");
    camera.zoom(-1000.0f);
    expectNear(camera.distance, 10.0, 1e-6, "minimum zoom");
    camera.zoom(1000.0f);
    expectNear(camera.distance, 250.0, 1e-6, "maximum zoom");

    const DirectX::XMFLOAT3 target{0.0f, 0.0f, 0.0f};
    const DirectX::XMFLOAT3 point{5.0f, 0.0f, -3.0f};
    for (float testDistance : {70.0f, 250.0f}) {
        camera.distance = testDistance;
        DirectX::XMFLOAT2 screen{};
        expect(camera.worldToScreen(point, 1280, 720, target, screen), "point must project to screen");
        DirectX::XMFLOAT3 ground{};
        expect(camera.screenToGround(screen.x, screen.y, 1280, 720, target, ground),
               "screen point must intersect ground");
        std::cout << "camera distance=" << testDistance << " screen=(" << screen.x << ',' << screen.y
                  << ") ground=(" << ground.x << ',' << ground.y << ',' << ground.z << ")\n";
        expectNear(ground.x, point.x, 0.001, "ground round-trip x");
        expectNear(ground.y, 0.0, 0.001, "ground round-trip y");
        expectNear(ground.z, point.z, 0.001, "ground round-trip z");
    }
    camera.heightFactor = 2.5f;
    camera.distance = 40.0f;
    expectNear(camera.position(target).y, 100.0, 1e-6, "configurable camera height");
    DirectX::XMFLOAT2 elevatedScreen{};
    expect(camera.worldToScreen(point, 1280, 720, target, elevatedScreen), "elevated point projection");
    DirectX::XMFLOAT3 elevatedGround{};
    expect(camera.screenToGround(elevatedScreen.x, elevatedScreen.y, 1280, 720, target, elevatedGround),
           "elevated ground round-trip");
    expectNear(elevatedGround.x, point.x, 0.001, "elevated ground x");
    expectNear(elevatedGround.z, point.z, 0.001, "elevated ground z");

    DirectX::XMFLOAT3 ground{};
    expect(!camera.screenToGround(10.0, 10.0, 0, 720, target, ground),
           "invalid viewport must be rejected");
}

void testCameraMatchesOpenGlHandedness() {
    OrbitCamera camera;
    const DirectX::XMFLOAT3 target{0.0f, 0.0f, 0.0f};
    const DirectX::XMFLOAT3 point{5.0f, 0.0f, 0.0f};
    DirectX::XMFLOAT2 screen{};
    expect(camera.worldToScreen(point, 1280, 720, target, screen),
           "reference point must project");
    expect(screen.x > 640.0f,
           "OpenGL right-handed camera places +X on the right");
}

void testFullSnapshotJson() {
    const auto snapshot = nlohmann::json::parse(R"json({
        "sequence": 8,
        "tick": 240,
        "systemId": "sol",
        "worldPhase": "RESOLVING",
        "ships": [{
            "id": "player", "player": true, "modelId": "scout",
            "position": {"x": 1, "y": 2}, "heading": 90, "speed": 3,
            "hullHp": 180, "maxHullHp": 200, "shieldHp": 20, "maxShieldHp": 30,
            "shieldReductionPercent": 25,
            "autopilotTarget": {"x": 120, "y": 240},
            "modules": [{"slotIndex": 2, "moduleId": "laser_mk1", "enabled": true, "energyAllocation": 100, "broken": true}],
            "weapons": [{"slotIndex": 2, "moduleId": "laser_mk1", "damage": 8, "range": 200, "initiative": 4, "damageType": "ENERGY"}]
        }],
        "bodies": [],
        "combat": {
            "turnNumber": 3, "resolutionTicksTotal": 60, "tickRemaining": 12,
            "sharedTargetId": null,
            "weaponTargets": [{"slotIndex": 2, "targetId": "pirate"}],
            "lastShots": [{"shooterId": "player", "targetId": "pirate", "from": {"x": 1, "y": 2}, "to": {"x": 8, "y": 9}, "damage": 8, "moduleId": "laser_mk1", "slotIndex": 2, "damageType": "ENERGY", "volleyIndex": 4, "delayTicks": 2}]
        },
        "location": {
            "kind": "PLANET", "systemId": "sol", "planetId": "earth", "facilityId": null,
            "facilities": [{"id": "port", "name": "Earth Spaceport", "kind": "SPACEPORT", "hubDialogueId": "hub", "hubNpcId": null}],
            "landableTargetIds": ["earth"],
            "pendingLanding": {"targetId": "earth", "requestTick": 150}
        },
        "interaction": {
            "credits": 1250,
            "dialogue": {"sessionId": "session", "dialogueId": "hub", "npcId": "dispatcher", "title": "Диспетчер", "speaker": "Анна", "body": "Привет", "imageId": null, "choices": [{"id": "yes", "text": "Да", "enabled": true}], "terminal": false},
            "activities": [{"activityId": "delivery", "title": "Доставка", "body": "Текст", "objective": "Цель", "status": "ACTIVE", "readyToTurnIn": false, "canAccept": false, "canTurnIn": true, "currentStepId": "step", "progress": 50, "imageId": null, "choices": [], "reward": {"credits": 500, "items": [{"itemId": "ore", "count": 2}], "reputation": {"earth": 3}, "unlocks": ["next"], "nextActivityIds": ["next"]}}]
        }
    })json").get<Snapshot>();
    expect(snapshot.combat.has_value(), "combat must be decoded");
    expect(snapshot.combat->lastShots[0].volleyIndex == 4, "combat shot must be decoded");
    expect(snapshot.ships[0].modules[0].broken, "module state must be decoded");
    expect(snapshot.ships[0].weapons[0].range == 200, "weapon must be decoded");
    expect(snapshot.ships[0].autopilotTarget.has_value() &&
           snapshot.ships[0].autopilotTarget->x == 120 && snapshot.ships[0].autopilotTarget->y == 240,
           "autopilot target must be decoded");
    expect(snapshot.location.facilities[0].name == "Earth Spaceport", "facility must be decoded");
    expect(snapshot.location.pendingLanding.has_value(), "pending landing must be decoded");
    expect(snapshot.interaction.has_value(), "interaction must be decoded");
    expect(snapshot.interaction->dialogue->choices[0].text == "Да", "dialogue choices must be decoded");
    expect(snapshot.interaction->activities[0].reward.reputation.at("earth") == 3,
           "activity reward must be decoded");
}

void testRenderOriginRetainsPrecision() {
    const auto origin = RenderOrigin::at(1'000'000'000.0, -2'000'000'000.0);
    const auto point = origin.relative(1'000'000'025.0, -2'000'000'040.0, 0.65);
    expectNear(point.x, 2.5f, 0.0001f, "relative x");
    expectNear(point.y, 0.65f, 0.0001f, "relative height");
    expectNear(point.z, 4.0f, 0.0001f, "relative z");
    expectNear(origin.relative(origin.x, origin.y).x, 0.0f, 0.0f, "origin x");
}

void testReversedDepthAndSnapshotOrigin() {
    OrbitCamera camera;
    const auto conventional = camera.projection(16.0f / 9.0f, false);
    const auto reversed = camera.projection(16.0f / 9.0f, true);
    auto depthAt = [](const DirectX::XMMATRIX& matrix, float viewZ) {
        const DirectX::XMVECTOR clip = DirectX::XMVector4Transform(
            DirectX::XMVectorSet(0, 0, viewZ, 1), matrix);
        return DirectX::XMVectorGetZ(clip) / DirectX::XMVectorGetW(clip);
    };
    expectNear(depthAt(conventional, -0.1f), 0.0, 1e-6, "conventional near");
    expectNear(depthAt(conventional, -2000.0f), 1.0, 1e-6, "conventional far");
    expectNear(depthAt(reversed, -0.1f), 1.0, 1e-6, "reversed near");
    expectNear(depthAt(reversed, -2000.0f), 0.0, 1e-6, "reversed far");

    Snapshot snapshot;
    Ship player;
    player.player = true;
    player.position = {1'000'000'000.0, -2'000'000'000.0};
    snapshot.ships.push_back(player);
    const auto origin = SceneOrigin::fromSnapshot(snapshot);
    const auto target = SceneOrigin::target(snapshot, origin);
    expectNear(target.x, 0.0, 0.0, "origin target x");
    expectNear(target.y, 0.0, 0.0, "origin target height preserves legacy camera");
    expectNear(origin.relative(player.position.x + 25, player.position.y - 40).z, 4.0, 1e-6,
               "origin relative z");
}

} // namespace

int main() {
    try {
        testMeshFactoryPortsKotlinGeometry();
        testReducedMeshesAndImpostorQuad();
        testInterpolatorMatchesKotlinRules();
        testSnapshotLocationJson();
        testFullSnapshotJson();
        testCameraRoundTripAndZoomLimits();
        testCameraMatchesOpenGlHandedness();
        testRenderOriginRetainsPrecision();
        testReversedDepthAndSnapshotOrigin();
        std::cout << "scene_tests: 9 passed\n";
        return 0;
    } catch (const std::exception& error) {
        std::cerr << "scene_tests: FAIL: " << error.what() << '\n';
        return 1;
    }
}
