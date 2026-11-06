// OnCraft DX12 Render Client — окно, TCP-снапшоты и инстансированная 3D-сцена.
#include <windows.h>
#include <shellapi.h>

#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cwchar>
#include <filesystem>
#include <memory>
#include <optional>
#include <stdexcept>

#include "dx/Renderer.h"
#include "net/BridgeClient.h"
#include "scene/OrbitCamera.h"
#include "scene/SnapshotInterpolator.h"

namespace {

Renderer* g_renderer = nullptr;

LRESULT CALLBACK WndProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    if (msg == WM_SIZE && g_renderer) {
        g_renderer->resize(static_cast<int>(LOWORD(lParam)), static_cast<int>(HIWORD(lParam)));
        return 0;
    }
    if (msg == WM_DESTROY) {
        PostQuitMessage(0);
        return 0;
    }
    return DefWindowProcW(hwnd, msg, wParam, lParam);
}

bool createWindowInstance(HINSTANCE instance, int showCommand, HWND& output) {
    WNDCLASSEXW windowClass = {};
    windowClass.cbSize = sizeof(windowClass);
    windowClass.style = CS_HREDRAW | CS_VREDRAW;
    windowClass.lpfnWndProc = WndProc;
    windowClass.hInstance = instance;
    windowClass.hCursor = reinterpret_cast<HCURSOR>(LoadImageW(
        nullptr, MAKEINTRESOURCEW(32512), IMAGE_CURSOR, 0, 0, LR_SHARED));
    windowClass.lpszClassName = L"OnCraftDx12Window";
    if (!RegisterClassExW(&windowClass)) return false;

    RECT rectangle = {0, 0, 1280, 720};
    AdjustWindowRect(&rectangle, WS_OVERLAPPEDWINDOW, FALSE);
    output = CreateWindowExW(
        0,
        windowClass.lpszClassName,
        L"OnCraft — DX12",
        WS_OVERLAPPEDWINDOW | WS_VISIBLE,
        CW_USEDEFAULT,
        CW_USEDEFAULT,
        rectangle.right - rectangle.left,
        rectangle.bottom - rectangle.top,
        nullptr,
        nullptr,
        instance,
        nullptr);
    if (!output) return false;
    ShowWindow(output, showCommand);
    UpdateWindow(output);
    return true;
}

std::int64_t nowNanos() {
    return std::chrono::duration_cast<std::chrono::nanoseconds>(
        std::chrono::steady_clock::now().time_since_epoch()).count();
}

DirectX::XMFLOAT3 cameraTarget(const Snapshot* snapshot) {
    if (snapshot) {
        for (const Ship& ship : snapshot->ships) {
            if (ship.player) {
                return {
                    static_cast<float>(ship.position.x / 10.0),
                    0.0f,
                    static_cast<float>(-ship.position.y / 10.0),
                };
            }
        }
    }
    return {0.0f, 0.0f, 0.0f};
}

Snapshot makeDemoSnapshot() {
    Snapshot snapshot;
    snapshot.systemId = "demo";
    snapshot.sequence = 1;
    snapshot.tick = 30;
    snapshot.worldPhase = "PLANNING";
    snapshot.location.kind = "SPACE";

    Body planet;
    planet.id = "demo-planet";
    planet.kind = "PLANET";
    planet.position = {-25.0, -10.0};
    planet.radius = 12.0;
    snapshot.bodies.push_back(planet);
    Body station;
    station.id = "demo-station";
    station.kind = "STATION";
    station.position = {25.0, 20.0};
    station.radius = 3.0;
    snapshot.bodies.push_back(station);

    Ship player;
    player.id = "player";
    player.player = true;
    player.position = {0.0, 0.0};
    player.heading = 25.0;
    snapshot.ships.push_back(player);
    Ship pirate;
    pirate.id = "pirate";
    pirate.position = {15.0, -20.0};
    pirate.heading = 160.0;
    snapshot.ships.push_back(pirate);
    return snapshot;
}

int runProbe(int seconds, int port) {
    const char* outputPath = "probe-result.txt";
    FILE* output = nullptr;
    fopen_s(&output, outputPath, "w");
    if (!output) return 2;

    BridgeClient client("127.0.0.1", static_cast<unsigned short>(port));
    if (!client.connect()) {
        fprintf(output, "PROBE FAIL: cannot connect to 127.0.0.1:%d\n", port);
        fclose(output);
        return 2;
    }
    fprintf(output, "PROBE: connected to 127.0.0.1:%d, collecting %d sec...\n", port, seconds);
    Sleep(static_cast<DWORD>(seconds) * 1000);

    const Snapshot snapshot = client.latest();
    fprintf(output, "PROBE RESULT\n");
    fprintf(output, "  received_total: %llu\n", client.snapshotsReceived());
    fprintf(output, "  systemId: %s\n", snapshot.systemId.c_str());
    fprintf(output, "  worldPhase: %s\n", snapshot.worldPhase.c_str());
    fprintf(output, "  sequence: %lld\n", snapshot.sequence);
    fprintf(output, "  tick: %lld\n", snapshot.tick);
    fprintf(output, "  ships: %zu\n", snapshot.ships.size());
    fprintf(output, "  bodies: %zu\n", snapshot.bodies.size());
    for (const Ship& ship : snapshot.ships) {
        fprintf(output, "    ship %s pos=(%.1f,%.1f) hull=%.0f/%.0f\n",
                ship.id.c_str(), ship.position.x, ship.position.y, ship.hullHp, ship.maxHullHp);
    }

    client.disconnect();
    const bool ok = client.snapshotsReceived() > 0;
    fprintf(output, "PROBE: %s\n", ok ? "OK" : "FAIL (no data)");
    fclose(output);
    return ok ? 0 : 3;
}

} // namespace

int WINAPI wWinMain(HINSTANCE instance, HINSTANCE, PWSTR, int showCommand) {
    int maxFrames = -1;
    int probeSeconds = 0;
    int port = 4747;
    bool vsync = true;
    bool hidden = false;
    bool demo = false;

    int argc = 0;
    LPWSTR* argv = CommandLineToArgvW(GetCommandLineW(), &argc);
    for (int index = 1; index < argc; ++index) {
        if (wcscmp(argv[index], L"--frames") == 0 && index + 1 < argc) {
            maxFrames = static_cast<int>(wcstol(argv[++index], nullptr, 10));
        } else if (wcscmp(argv[index], L"--probe") == 0 && index + 1 < argc) {
            probeSeconds = static_cast<int>(wcstol(argv[++index], nullptr, 10));
        } else if (wcscmp(argv[index], L"--port") == 0 && index + 1 < argc) {
            port = static_cast<int>(wcstol(argv[++index], nullptr, 10));
        } else if (wcscmp(argv[index], L"--hidden") == 0) {
            hidden = true;
        } else if (wcscmp(argv[index], L"--demo") == 0) {
            demo = true;
        }
    }
    if (argv) LocalFree(argv);
    if (hidden || maxFrames > 0) vsync = false;
    if (probeSeconds > 0) return runProbe(probeSeconds, port);
    if (hidden) showCommand = SW_HIDE;

    HWND window = nullptr;
    if (!createWindowInstance(instance, showCommand, window)) return 1;

    Renderer renderer;
    std::unique_ptr<BridgeClient> client;
    try {
        renderer.initialize(window, 1280, 720);
        g_renderer = &renderer;
        if (!demo) {
            client = std::make_unique<BridgeClient>("127.0.0.1", static_cast<unsigned short>(port));
            if (!client->connect()) client.reset();
        }

        SnapshotInterpolator interpolator;
        OrbitCamera camera;
        if (demo) camera.distance = 25.0f;
        const Snapshot demoSnapshot = demo ? makeDemoSnapshot() : Snapshot{};
        Snapshot lastOffered;
        bool hasLastOffered = false;
        int framesRendered = 0;
        std::uint32_t lastInstanceCount = 0;
        bool running = true;
        while (running) {
            MSG message;
            while (PeekMessageW(&message, nullptr, 0, 0, PM_REMOVE)) {
                if (message.message == WM_QUIT) running = false;
                TranslateMessage(&message);
                DispatchMessageW(&message);
            }
            if (!running) break;

            if (client) {
                const Snapshot latest = client->latest();
                if (!hasLastOffered || isNewer(latest, lastOffered)) {
                    interpolator.offer(latest, nowNanos());
                    lastOffered = latest;
                    hasLastOffered = true;
                }
            }
            std::optional<Snapshot> sampled = demo
                ? std::optional<Snapshot>(demoSnapshot)
                : interpolator.sample(nowNanos());
            const Snapshot* snapshot = sampled ? &*sampled : nullptr;
            lastInstanceCount = renderer.render(snapshot, cameraTarget(snapshot), camera, vsync);
            ++framesRendered;
            if (maxFrames > 0 && framesRendered >= maxFrames) running = false;
        }

        if (demo && maxFrames > 0) {
            std::filesystem::create_directories("render-dx12/build");
            FILE* report = nullptr;
            fopen_s(&report, "render-dx12/build/render-smoke.txt", "w");
            if (report) {
                fprintf(report, "RENDER OK frames=%d instances=%u\n", framesRendered, lastInstanceCount);
                fclose(report);
            }
        }
    } catch (const std::exception& error) {
        if (client) client->disconnect();
        renderer.shutdown();
        g_renderer = nullptr;
        MessageBoxA(window, error.what(), "OnCraft DX12 error", MB_OK | MB_ICONERROR);
        return 2;
    }

    if (client) client->disconnect();
    renderer.shutdown();
    g_renderer = nullptr;
    return 0;
}
