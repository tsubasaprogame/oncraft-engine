#include <cmath>
#include <cstdint>
#include <iostream>
#include <stdexcept>
#include <string>

#include "scene/MeshFactory.h"
#include "scene/OrbitCamera.h"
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

} // namespace

int main() {
    try {
        testMeshFactoryPortsKotlinGeometry();
        testInterpolatorMatchesKotlinRules();
        testSnapshotLocationJson();
        testCameraRoundTripAndZoomLimits();
        testCameraMatchesOpenGlHandedness();
        std::cout << "scene_tests: 5 passed\n";
        return 0;
    } catch (const std::exception& error) {
        std::cerr << "scene_tests: FAIL: " << error.what() << '\n';
        return 1;
    }
}
