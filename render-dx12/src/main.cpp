// OnCraft DX12 Render Client — окно, TCP-снапшоты и инстансированная 3D-сцена.
#include <windows.h>
#include <windowsx.h>
#include <shellapi.h>
#include <winternl.h>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cwchar>
#include <deque>
#include <filesystem>
#include <fstream>
#include <memory>
#include <optional>
#include <stdexcept>
#include <string>

#include "audio/AudioEngine.h"
#include "diagnostics/BenchmarkReport.h"
#include "dx/Renderer.h"
#include "input/GameInput.h"
#include "net/BridgeClient.h"
#include "presentation/CombatPresentation.h"
#include "scene/OrbitCamera.h"
#include "scene/SceneOrigin.h"
#include "scene/SnapshotInterpolator.h"
#include "scene/StressScene.h"
#include "timeline/CombatTimelines.h"

namespace {

struct WindowState {
    Renderer* renderer = nullptr;
    BridgeClient* client = nullptr;
    OrbitCamera* camera = nullptr;
    GameInput* input = nullptr;
    Snapshot snapshot;
    bool hasSnapshot = false;
    bool modalOpen = false;
    InteractionLayout interactionLayout;
    bool rightMouseDown = false;
    int lastMouseX = 0;
    std::deque<RenderCommand> pendingCommands;
};

WindowState* g_state = nullptr;

DirectX::XMFLOAT3 cameraTarget(const Snapshot* snapshot);

std::wstring widen(const std::string& text) {
    if (text.empty()) return {};
    const int size = MultiByteToWideChar(CP_UTF8, 0, text.data(), static_cast<int>(text.size()), nullptr, 0);
    if (size <= 0) return std::wstring(text.begin(), text.end());
    std::wstring result(static_cast<size_t>(size), L'\0');
    MultiByteToWideChar(CP_UTF8, 0, text.data(), static_cast<int>(text.size()), result.data(), size);
    return result;
}

std::string narrow(const std::wstring& text) {
    if (text.empty()) return {};
    const int size = WideCharToMultiByte(CP_UTF8, 0, text.data(), static_cast<int>(text.size()),
                                         nullptr, 0, nullptr, nullptr);
    if (size <= 0) return {};
    std::string result(static_cast<size_t>(size), '\0');
    WideCharToMultiByte(CP_UTF8, 0, text.data(), static_cast<int>(text.size()),
                        result.data(), size, nullptr, nullptr);
    return result;
}

void setWindowTitle(HWND window, const std::string& text) {
    const std::wstring wide = widen(text);
    SetWindowTextW(window, wide.c_str());
}

void dispatchCommand(HWND window, WindowState& state, const RenderCommand& command) {
    if (!state.client) return;
    if (!state.client->sendCommand(command)) {
        setWindowTitle(window, "OnCraft - SEND FAILED " + command.kind);
        return;
    }
    state.pendingCommands.push_back(command);
    setWindowTitle(window, "OnCraft - WAIT " + command.kind);
}

void dispatchCommands(HWND window, WindowState& state, const std::vector<RenderCommand>& commands) {
    for (const auto& command : commands) dispatchCommand(window, state, command);
}

std::optional<Key> keyFromWParam(WPARAM value) {
    if (value >= '1' && value <= '9') {
        return static_cast<Key>(static_cast<int>(Key::Number1) + static_cast<int>(value - '1'));
    }
    switch (value) {
    case VK_SPACE: return Key::Space;
    case 'L': return Key::L;
    case 'A': return Key::A;
    case 'X': return Key::X;
    case 'T': return Key::T;
    case 'J': return Key::J;
    case VK_TAB: return Key::Tab;
    case VK_F2: return Key::F2;
    case VK_RETURN: return Key::Enter;
    case VK_UP: return Key::Up;
    case VK_DOWN: return Key::Down;
    case VK_LEFT: return Key::Left;
    case VK_RIGHT: return Key::Right;
    case VK_PRIOR: return Key::PageUp;
    case VK_NEXT: return Key::PageDown;
    case VK_HOME: return Key::Home;
    case VK_END: return Key::End;
    case VK_ESCAPE: return Key::Escape;
    default: return std::nullopt;
    }
}

LRESULT CALLBACK WndProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    WindowState* state = g_state;
    if (msg == WM_SIZE && state && state->renderer) {
        state->renderer->resize(static_cast<int>(LOWORD(lParam)), static_cast<int>(HIWORD(lParam)));
        return 0;
    }
    if (msg == WM_DESTROY) {
        PostQuitMessage(0);
        return 0;
    }
    if (!state) return DefWindowProcW(hwnd, msg, wParam, lParam);

    switch (msg) {
    case WM_KEYDOWN:
        if ((lParam & (1LL << 30)) == 0 && state->input && state->hasSnapshot) {
            const auto key = keyFromWParam(wParam);
            if (key) {
                dispatchCommands(hwnd, *state, state->input->onKey(state->snapshot, *key));
                return 0;
            }
        }
        break;
    case WM_LBUTTONDOWN: {
        const int x = GET_X_LPARAM(lParam);
        const int y = GET_Y_LPARAM(lParam);
        if (state->modalOpen && state->input && state->hasSnapshot) {
            dispatchCommands(hwnd, *state, state->input->onModalClick(
                state->snapshot, state->interactionLayout, static_cast<float>(x), static_cast<float>(y)));
            return 0;
        }
        if (state->input && state->camera && state->hasSnapshot && state->snapshot.location.kind == "SPACE") {
            RECT clientRect = {};
            GetClientRect(hwnd, &clientRect);
            const int width = clientRect.right - clientRect.left;
            const int height = clientRect.bottom - clientRect.top;
            const auto origin = SceneOrigin::fromSnapshot(state->snapshot);
            const auto target = SceneOrigin::target(state->snapshot, origin);
            std::optional<std::string> targetId;
            float nearest = 26.0f;
            for (const auto& ship : state->snapshot.ships) {
                if (ship.player) continue;
                DirectX::XMFLOAT2 screen;
                const auto relative = origin.relative(ship.position.x, ship.position.y, 0.65f);
                if (!state->camera->worldToScreen(relative, width, height, target, screen)) {
                    continue;
                }
                const float distance = std::hypot(screen.x - x, screen.y - y);
                if (distance <= nearest) {
                    nearest = distance;
                    targetId = ship.id;
                }
            }
            std::optional<Point> groundPoint;
            DirectX::XMFLOAT3 ground = {};
            if (state->camera->screenToGround(x, y, width, height, target, ground)) {
                groundPoint = Point{
                    origin.x + static_cast<double>(ground.x) * 10.0,
                    origin.y - static_cast<double>(ground.z) * 10.0};
            }
            dispatchCommands(hwnd, *state, state->input->onPrimaryClick(
                state->snapshot, targetId, groundPoint));
            return 0;
        }
        break;
    }
    case WM_RBUTTONDOWN:
        if (state->modalOpen) return 0;
        state->rightMouseDown = true;
        state->lastMouseX = GET_X_LPARAM(lParam);
        SetCapture(hwnd);
        return 0;
    case WM_MOUSEMOVE: {
        const int x = GET_X_LPARAM(lParam);
        const int y = GET_Y_LPARAM(lParam);
        if (state->modalOpen && state->input) {
            state->input->onModalMouseMove(
                state->interactionLayout, static_cast<float>(x), static_cast<float>(y));
            return 0;
        }
        if (state->rightMouseDown && state->camera) {
            state->camera->rotate(static_cast<float>(x - state->lastMouseX) * 0.01f);
        }
        state->lastMouseX = x;
        return 0;
    }
    case WM_RBUTTONUP:
        state->rightMouseDown = false;
        if (GetCapture() == hwnd) ReleaseCapture();
        return 0;
    case WM_CAPTURECHANGED:
        state->rightMouseDown = false;
        return 0;
    case WM_MOUSEWHEEL: {
        const float steps = static_cast<float>(GET_WHEEL_DELTA_WPARAM(wParam)) / WHEEL_DELTA;
        if (state->modalOpen && state->input) {
            POINT point = {GET_X_LPARAM(lParam), GET_Y_LPARAM(lParam)};
            ScreenToClient(hwnd, &point);
            state->input->onModalScroll(state->interactionLayout,
                static_cast<float>(point.x), static_cast<float>(point.y), steps);
            return 0;
        }
        if (state->camera) state->camera->zoom(-steps * 5.0f);
        return 0;
    }
    default:
        break;
    }
    return DefWindowProcW(hwnd, msg, wParam, lParam);
}

bool createWindowInstance(
    HINSTANCE instance, int showCommand, int width, int height, bool borderless, HWND& output) {
    WNDCLASSEXW windowClass = {};
    windowClass.cbSize = sizeof(windowClass);
    windowClass.style = CS_HREDRAW | CS_VREDRAW;
    windowClass.lpfnWndProc = WndProc;
    windowClass.hInstance = instance;
    windowClass.hCursor = reinterpret_cast<HCURSOR>(LoadImageW(
        nullptr, MAKEINTRESOURCEW(32512), IMAGE_CURSOR, 0, 0, LR_SHARED));
    windowClass.lpszClassName = L"OnCraftDx12Window";
    if (!RegisterClassExW(&windowClass)) return false;

    const DWORD style = borderless ? WS_POPUP : WS_OVERLAPPEDWINDOW;
    RECT rectangle = {0, 0, width, height};
    AdjustWindowRect(&rectangle, style, FALSE);
    output = CreateWindowExW(
        0,
        windowClass.lpszClassName,
        L"OnCraft — DX12",
        style | WS_VISIBLE,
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

/** Real OS build for benchmark metadata; GetVersionEx lies without a manifest. */
std::string windowsVersionName() {
    using RtlGetVersionFn = LONG(WINAPI*)(PRTL_OSVERSIONINFOW);
    const HMODULE ntdll = GetModuleHandleW(L"ntdll.dll");
    const auto rtlGetVersion = ntdll
        ? reinterpret_cast<RtlGetVersionFn>(GetProcAddress(ntdll, "RtlGetVersion"))
        : nullptr;
    RTL_OSVERSIONINFOW info = {};
    info.dwOSVersionInfoSize = sizeof(info);
    if (!rtlGetVersion || rtlGetVersion(&info) != 0) return "Windows (unknown build)";
    const char* name = info.dwBuildNumber >= 22000 ? "11" : "10";
    char buffer[64] = {};
    std::snprintf(buffer, sizeof(buffer), "Windows %s %lu", name,
                  static_cast<unsigned long>(info.dwBuildNumber));
    return buffer;
}

DirectX::XMFLOAT3 cameraTarget(const Snapshot* snapshot) {
    if (!snapshot) return {0.0f, 0.0f, 0.0f};
    const auto origin = SceneOrigin::fromSnapshot(*snapshot);
    return SceneOrigin::target(*snapshot, origin);
}

Snapshot makeDemoSnapshot(const std::string& scene, long long tick, int stressCount) {
    Snapshot snapshot;
    snapshot.systemId = "demo";
    snapshot.sequence = 1;
    snapshot.tick = tick;
    snapshot.worldPhase = "PLANNING";
    snapshot.location.kind = "SPACE";
    if (scene == "sky") return snapshot;
    if (scene == "stress" || scene == "lod-motion") {
        appendStressObjects(snapshot, stressCount);
        return snapshot;
    }
    if (scene == "occlusion" || scene == "disocclusion") {
        const float forwardX = -std::sin(0.6f);
        const float forwardZ = -std::cos(0.6f);
        const float rightX = std::cos(0.6f);
        const float rightZ = -std::sin(0.6f);
        auto appendBody = [&](const char* id, float distance, float side, float radius) {
            Body body;
            body.id = id;
            body.kind = "PLANET";
            const float worldX = forwardX * distance + rightX * side;
            const float worldZ = forwardZ * distance + rightZ * side;
            body.position = {worldX * 10.0, -worldZ * 10.0};
            body.radius = radius * 10.0;
            snapshot.bodies.push_back(body);
        };
        appendBody("occluder", 8.0f, 0.0f, 3.0f);
        appendBody("hidden", 9.0f, 0.0f, 1.0f);
        appendBody("partial", 12.0f, 3.2f, 1.5f);
        appendBody("foreground", 4.0f, 0.0f, 1.0f);
        return snapshot;
    }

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
    player.hullHp = 80;
    player.maxHullHp = 100;
    snapshot.ships.push_back(player);
    Ship pirate;
    pirate.id = "pirate";
    pirate.position = {15.0, -20.0};
    pirate.heading = 160.0;
    pirate.hullHp = 60;
    pirate.maxHullHp = 120;
    snapshot.ships.push_back(pirate);

    snapshot.location.facilities = {
        {"port", "Земной космопорт", "SPACEPORT", std::nullopt, std::nullopt},
        {"lab", "Исследовательский центр", "SCIENCE", std::nullopt, std::nullopt},
        {"market", "Торговый ряд", "MARKET", std::nullopt, std::nullopt},
        {"shipyard", "Верфь", "SHIPYARD", std::nullopt, std::nullopt},
    };
    if (scene == "dialogue" || scene == "activities" || scene == "activities-empty") {
        snapshot.location.kind = "FACILITY";
        snapshot.location.planetId = planet.id;
        snapshot.location.facilityId = "port";
        Interaction interaction;
        interaction.credits = 1250;
        Dialogue dialogue;
        dialogue.sessionId = "demo-session";
        dialogue.dialogueId = "demo-hub";
        dialogue.npcId = "dispatcher";
        dialogue.title = "Диспетчер космопорта";
        dialogue.speaker = "Мира Волкова · координатор рейсов";
        dialogue.body =
            "Привет, капитан. Внешний радиомаяк снова молчит, а грузовые рейсы уже выстроились в очередь. "
            "Нужен пилот, который проверит навигационные буи и вернётся с журналом телеметрии.\n\n"
            "Сначала осмотри ближний буй. Если увидишь следы вмешательства, не включай передатчик на полной мощности: "
            "это может разбудить старую систему защиты. После проверки загляни ко мне — я подготовлю разрешение на посадку "
            "и отмечу безопасный коридор. Средства на ремонт выделим сразу, а координаты второго буя передадим после отчёта.";
        dialogue.choices = {
            {"accept", "Принять поручение и получить координаты", true},
            {"details", "Расспросить о маяке и системе защиты", true},
            {"blocked", "Потребовать военный эскорт (недостаточно репутации)", false},
        };
        interaction.dialogue = dialogue;
        ActivitySummary delivery;
        delivery.activityId = "demo-delivery";
        delivery.title = "Тихий маяк";
        delivery.body =
            "Проверьте навигационные буи у внешней орбиты. Сканирование займёт несколько ходов; "
            "после каждого осмотра записывайте показания и не приближайтесь к неизвестным сигнатурам.\n\n"
            "Вернитесь к диспетчеру с журналом телеметрии. Дополнительные сведения откроют следующий этап.";
        delivery.objective = "Осмотреть два навигационных буя";
        delivery.status = "AVAILABLE";
        delivery.canAccept = true;
        delivery.reward.credits = 900;
        delivery.reward.items = {{"repair_kit", 2}};
        delivery.reward.reputation = {{"earth", 3}};
        ActivitySummary patrol;
        patrol.activityId = "demo-patrol";
        patrol.title = "Безопасный коридор";
        patrol.body = "Сопроводите грузовой рейс до станции и доложите о завершении.";
        patrol.objective = "Рейс завершён";
        patrol.status = "READY_TO_TURN_IN";
        patrol.readyToTurnIn = true;
        patrol.canTurnIn = true;
        patrol.progress = 1;
        patrol.reward.credits = 450;
        if (scene != "activities-empty") {
            interaction.activities = {delivery, patrol};
        }
        snapshot.interaction = std::move(interaction);
    }
    if (scene == "planet" || scene == "planet-motion") {
        snapshot.location.kind = "PLANET";
        snapshot.location.planetId = planet.id;
    } else if (scene == "facility") {
        snapshot.location.kind = "FACILITY";
        snapshot.location.planetId = planet.id;
        snapshot.location.facilityId = "port";
    } else if (scene == "combat") {
        snapshot.worldPhase = "RESOLVING";
        snapshot.ships[0].weapons = {
            {0, "laser_mk1", 25, 300, 10, "ENERGY"},
            {2, "laser_mk2", 35, 200, 8, "ENERGY"},
        };
        snapshot.ships[1].position = {150.0, -200.0};
        Ship distantPirate;
        distantPirate.id = "pirate-2";
        distantPirate.position = {400.0, 300.0};
        distantPirate.heading = 220.0;
        distantPirate.hullHp = 0;
        distantPirate.maxHullHp = 90;
        snapshot.ships.push_back(distantPirate);

        Combat combat;
        combat.turnNumber = 3;
        combat.resolutionTicksTotal = 60;
        combat.tickRemaining = 42;
        combat.sharedTargetId = "pirate";
        combat.weaponTargets = {{0, "pirate"}, {2, "pirate-2"}};
        Shot first;
        first.shooterId = "player";
        first.targetId = "pirate";
        first.from = snapshot.ships[0].position;
        first.to = snapshot.ships[1].position;
        first.damage = 25;
        first.moduleId = "laser_mk1";
        first.slotIndex = 0;
        first.damageType = "ENERGY";
        first.volleyIndex = 0;
        combat.lastShots.push_back(first);
        Shot second = first;
        second.targetId = "pirate-2";
        second.to = distantPirate.position;
        second.damage = 35;
        second.moduleId = "laser_mk2";
        second.slotIndex = 2;
        second.volleyIndex = 1;
        second.delayTicks = 2;
        combat.lastShots.push_back(second);
        snapshot.combat = std::move(combat);
    }
    return snapshot;
}

int runProbe(int seconds, int port) {
    const char* outputPath = "probe-result.txt";
    FILE* output = nullptr;
    fopen_s(&output, outputPath, "w");
    if (!output) {
        // Раньше здесь молча возвращался код 2, и причину приходилось
        // угадывать: файл не создался, а где — неизвестно.
        fprintf(stderr, "PROBE FAIL: cannot create %s in the current directory\n", outputPath);
        fprintf(stderr, "PROBE: run from render-dx12/build/Debug or make the directory writable\n");
        return 2;
    }

    BridgeClient client("127.0.0.1", static_cast<unsigned short>(port));
    if (!client.connect()) {
        fprintf(output, "PROBE FAIL: cannot connect to 127.0.0.1:%d\n", port);
        fclose(output);
        fprintf(stderr, "PROBE FAIL: cannot connect to 127.0.0.1:%d (is the bridge running?)\n", port);
        return 2;
    }
    fprintf(output, "PROBE: connected to 127.0.0.1:%d, collecting %d sec...\n", port, seconds);
    fprintf(stderr, "PROBE: connected to 127.0.0.1:%d, collecting %d sec...\n", port, seconds);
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
    // Итог дублируется в консоль: без этого успех и провал выглядели одинаково.
    fprintf(stderr, "PROBE: %s (%s, snapshots=%llu)\n",
            ok ? "OK" : "FAIL (no data)", outputPath, client.snapshotsReceived());
    return ok ? 0 : 3;
}

} // namespace

int WINAPI wWinMain(HINSTANCE instance, HINSTANCE, PWSTR, int showCommand) {
    SetProcessDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2);
    int maxFrames = -1;
    double warmupSeconds = 0.0;
    double benchmarkSeconds = 0.0;
    int windowWidth = 1280;
    int windowHeight = 720;
    int probeSeconds = 0;
    int port = 4747;
    bool vsync = true;
    bool hidden = false;
    bool borderless = false;
    bool demo = false;
    bool audioEnabled = true;
    bool lightTheme = false;
    std::string demoScene = "space";
    std::filesystem::path snapshotFile;
    long long demoTick = 30;
    int stressCount = 2000;
    float cameraYaw = 0.6f;
    float cameraHeightFactor = 0.7f;
    float cameraDistance = 0.0f;
    float cameraTargetXOffset = 0.0f;
    PipelineMode requestedPipeline = PipelineMode::Auto;
    bool gpuOcclusion = false;
    bool gpuLod = false;
    MeshShaderMode::Value meshShaderMode = MeshShaderMode::Auto;
    bool forceWarp = false;
    std::filesystem::path benchmarkOutput;
    std::filesystem::path benchmarkReportPath;
    std::string benchmarkSceneName;
    long long benchmarkSeed = 0;
    SkyOptions skyOptions;

    int argc = 0;
    LPWSTR* argv = CommandLineToArgvW(GetCommandLineW(), &argc);
    for (int index = 1; index < argc; ++index) {
        if (wcscmp(argv[index], L"--frames") == 0 && index + 1 < argc) {
            maxFrames = static_cast<int>(wcstol(argv[++index], nullptr, 10));
        } else if (wcscmp(argv[index], L"--width") == 0 && index + 1 < argc) {
            windowWidth = std::max(1, static_cast<int>(wcstol(argv[++index], nullptr, 10)));
        } else if (wcscmp(argv[index], L"--height") == 0 && index + 1 < argc) {
            windowHeight = std::max(1, static_cast<int>(wcstol(argv[++index], nullptr, 10)));
        } else if (wcscmp(argv[index], L"--probe") == 0 && index + 1 < argc) {
            probeSeconds = static_cast<int>(wcstol(argv[++index], nullptr, 10));
        } else if (wcscmp(argv[index], L"--port") == 0 && index + 1 < argc) {
            port = static_cast<int>(wcstol(argv[++index], nullptr, 10));
        } else if (wcscmp(argv[index], L"--hidden") == 0) {
            hidden = true;
        } else if (wcscmp(argv[index], L"--borderless") == 0) {
            borderless = true;
        } else if (wcscmp(argv[index], L"--demo") == 0) {
            demo = true;
        } else if (wcscmp(argv[index], L"--demo-scene") == 0 && index + 1 < argc) {
            demo = true;
            const std::wstring value = argv[++index];
            demoScene = value == L"planet" ? "planet"
                : value == L"planet-motion" ? "planet-motion"
                : value == L"facility" ? "facility"
                : value == L"combat" ? "combat"
                : value == L"dialogue" ? "dialogue"
                : value == L"activities" ? "activities"
                : value == L"activities-empty" ? "activities-empty"
                : value == L"stress" ? "stress"
                : value == L"lod-motion" ? "lod-motion"
                : value == L"occlusion" ? "occlusion"
                : value == L"disocclusion" ? "disocclusion"
                : value == L"sky" ? "sky" : "space";
        } else if (wcscmp(argv[index], L"--snapshot") == 0 && index + 1 < argc) {
            demo = true;
            snapshotFile = std::filesystem::path(argv[++index]);
        } else if (wcscmp(argv[index], L"--stress-count") == 0 && index + 1 < argc) {
            stressCount = static_cast<int>(wcstol(argv[++index], nullptr, 10));
        } else if (wcscmp(argv[index], L"--demo-tick") == 0 && index + 1 < argc) {
            demoTick = _wcstoi64(argv[++index], nullptr, 10);
        } else if (wcscmp(argv[index], L"--camera-yaw") == 0 && index + 1 < argc) {
            cameraYaw = static_cast<float>(wcstod(argv[++index], nullptr));
        } else if (wcscmp(argv[index], L"--camera-height-factor") == 0 && index + 1 < argc) {
            cameraHeightFactor = static_cast<float>(wcstod(argv[++index], nullptr));
        } else if (wcscmp(argv[index], L"--camera-distance") == 0 && index + 1 < argc) {
            cameraDistance = static_cast<float>(wcstod(argv[++index], nullptr));
        } else if (wcscmp(argv[index], L"--camera-target-x") == 0 && index + 1 < argc) {
            cameraTargetXOffset = static_cast<float>(wcstod(argv[++index], nullptr));
        } else if (wcscmp(argv[index], L"--pipeline") == 0 && index + 1 < argc) {
            const std::wstring value = argv[++index];
            if (value == L"auto") requestedPipeline = PipelineMode::Auto;
            else if (value == L"gpu") requestedPipeline = PipelineMode::Gpu;
            else if (value == L"legacy") requestedPipeline = PipelineMode::Legacy;
            else {
                fprintf(stderr, "Unknown --pipeline; expected auto, gpu or legacy\n");
                if (argv) LocalFree(argv);
                return 2;
            }
        } else if (wcscmp(argv[index], L"--gpu-occlusion") == 0 && index + 1 < argc) {
            const std::wstring value = argv[++index];
            if (value == L"on") gpuOcclusion = true;
            else if (value == L"off") gpuOcclusion = false;
            else {
                fprintf(stderr, "Unknown --gpu-occlusion; expected on or off\n");
                if (argv) LocalFree(argv);
                return 2;
            }
        } else if (wcscmp(argv[index], L"--gpu-lod") == 0 && index + 1 < argc) {
            const std::wstring value = argv[++index];
            if (value == L"on") gpuLod = true;
            else if (value == L"off") gpuLod = false;
            else {
                fprintf(stderr, "Unknown --gpu-lod; expected on or off\n");
                if (argv) LocalFree(argv);
                return 2;
            }
        } else if (wcscmp(argv[index], L"--mesh-shaders") == 0 && index + 1 < argc) {
            const std::wstring value = argv[++index];
            if (value == L"auto") meshShaderMode = MeshShaderMode::Auto;
            else if (value == L"on") meshShaderMode = MeshShaderMode::On;
            else if (value == L"off") meshShaderMode = MeshShaderMode::Off;
            else {
                fprintf(stderr, "Unknown --mesh-shaders; expected auto, on or off\n");
                if (argv) LocalFree(argv);
                return 2;
            }
        } else if (wcscmp(argv[index], L"--adapter") == 0 && index + 1 < argc) {
            const std::wstring value = argv[++index];
            if (value == L"default") forceWarp = false;
            else if (value == L"warp") forceWarp = true;
            else {
                fprintf(stderr, "Unknown --adapter; expected default or warp\n");
                if (argv) LocalFree(argv);
                return 2;
            }
        } else if (wcscmp(argv[index], L"--warmup-seconds") == 0 && index + 1 < argc) {
            warmupSeconds = wcstod(argv[++index], nullptr);
        } else if (wcscmp(argv[index], L"--benchmark-seconds") == 0 && index + 1 < argc) {
            benchmarkSeconds = wcstod(argv[++index], nullptr);
        } else if (wcscmp(argv[index], L"--benchmark-output") == 0 && index + 1 < argc) {
            benchmarkOutput = std::filesystem::path(argv[++index]);
        } else if (wcscmp(argv[index], L"--benchmark-report") == 0 && index + 1 < argc) {
            benchmarkReportPath = std::filesystem::path(argv[++index]);
        } else if (wcscmp(argv[index], L"--benchmark-scene") == 0 && index + 1 < argc) {
            benchmarkSceneName = narrow(argv[++index]);
        } else if (wcscmp(argv[index], L"--benchmark-seed") == 0 && index + 1 < argc) {
            benchmarkSeed = _wcstoi64(argv[++index], nullptr, 10);
        } else if (wcscmp(argv[index], L"--light-theme") == 0) {
            lightTheme = true;
        } else if (wcscmp(argv[index], L"--no-audio") == 0) {
            audioEnabled = false;
        } else if (wcscmp(argv[index], L"--no-sky") == 0) {
            skyOptions.skyEnabled = false;
        } else if (wcscmp(argv[index], L"--sky-mode") == 0 && index + 1 < argc) {
            const std::wstring value = argv[++index];
            if (value == L"layered") skyOptions.mode = SkyMode::Layered;
            else if (value == L"texture") skyOptions.mode = SkyMode::Texture;
            else {
                fprintf(stderr, "Unknown --sky-mode; expected layered or texture\n");
                if (argv) LocalFree(argv);
                return 2;
            }
        } else if (wcscmp(argv[index], L"--sky-quality") == 0 && index + 1 < argc) {
            const std::wstring value = argv[++index];
            if (value == L"high") skyOptions.quality = SkyQuality::High;
            else if (value == L"lite") skyOptions.quality = SkyQuality::Lite;
            else {
                fprintf(stderr, "Unknown --sky-quality; expected high or lite\n");
                if (argv) LocalFree(argv);
                return 2;
            }
        } else if (wcscmp(argv[index], L"--sky-profile") == 0 && index + 1 < argc) {
            skyOptions.profilePath = std::filesystem::path(argv[++index]);
        } else if (wcscmp(argv[index], L"--sky-watch") == 0) {
            skyOptions.watchProfile = true;
        }
    }
    if (argv) LocalFree(argv);
    if (warmupSeconds < 0.0 || benchmarkSeconds < 0.0) {
        fprintf(stderr, "Benchmark durations must be non-negative\n");
        return 2;
    }
    const wchar_t* warpRequired = _wgetenv(L"ONCRAFT_FORCE_WARP");
    if (warpRequired && wcscmp(warpRequired, L"1") == 0 && !forceWarp) {
        fprintf(stderr, "ONCRAFT_FORCE_WARP=1 requires --adapter warp\n");
        return 2;
    }
    const bool timedBenchmark = benchmarkSeconds > 0.0;
    const bool benchmarkEnabled = maxFrames > 0 || timedBenchmark;
    if (!benchmarkReportPath.empty() && !benchmarkEnabled) {
        fprintf(stderr, "--benchmark-report requires --benchmark-seconds or --frames\n");
        return 2;
    }
    if (benchmarkSceneName.empty()) {
        benchmarkSceneName = demo
            ? (demoScene == "stress" ? "stress-" + std::to_string(stressCount) : demoScene)
            : "live-bridge";
    }
    if (hidden || benchmarkEnabled) vsync = false;
    if (probeSeconds > 0) return runProbe(probeSeconds, port);
    if (hidden) showCommand = SW_HIDE;

    std::optional<Snapshot> fileSnapshot;
    if (!snapshotFile.empty()) {
        std::ifstream input(snapshotFile, std::ios::binary);
        if (!input) {
            fprintf(stderr, "Cannot open snapshot file: %s\n", snapshotFile.string().c_str());
            return 2;
        }
        try {
            nlohmann::json json;
            input >> json;
            Snapshot parsed = json.get<Snapshot>();
            if (parsed.sequence <= 0) parsed.sequence = 1;
            fileSnapshot = std::move(parsed);
        } catch (const std::exception& error) {
            fprintf(stderr, "Invalid snapshot file %s: %s\n",
                    snapshotFile.string().c_str(), error.what());
            return 2;
        }
    }

    const HRESULT comResult = CoInitializeEx(nullptr, COINIT_MULTITHREADED);
    if (FAILED(comResult) && comResult != RPC_E_CHANGED_MODE) return 1;
    const bool uninitializeCom = SUCCEEDED(comResult);
    HWND window = nullptr;
    if (!createWindowInstance(instance, showCommand, windowWidth, windowHeight, borderless, window)) {
        if (uninitializeCom) CoUninitialize();
        return 1;
    }

    Renderer renderer;
    AudioEngine audio;
    std::unique_ptr<BridgeClient> client;
    WindowState state;
    state.renderer = &renderer;
    try {
        renderer.initialize(
            window, windowWidth, windowHeight, skyOptions, requestedPipeline, gpuOcclusion, gpuLod,
            meshShaderMode, forceWarp);
        if (!demo) {
            client = std::make_unique<BridgeClient>("127.0.0.1", static_cast<unsigned short>(port));
            if (!client->connect()) {
                // Подключение не удалось — клиент продолжит в демо-подобном
                // режиме без мира. Раньше это происходило молча: окно открывалось,
                // а почему оно пустое — никак не узнать.
                fprintf(stderr,
                        "BRIDGE: cannot connect to 127.0.0.1:%d, starting without a world\n",
                        port);
                fprintf(stderr, "BRIDGE: start the bridge with :render-bridge:run or pass --port N\n");
                client.reset();
            } else {
                fprintf(stderr, "BRIDGE: connected to 127.0.0.1:%d\n", port);
            }
        }

        SnapshotInterpolator interpolator;
        OrbitCamera camera;
        GameInput gameInput;
        VolleyTimeline volleyTimeline;
        CombatDestructionTimeline destructionTimeline;
        if (demo) camera.distance = demoScene == "combat" ? 90.0f : 25.0f;
        if (cameraDistance > 0.0f) camera.distance = cameraDistance;
        camera.yaw = cameraYaw;
        camera.heightFactor = cameraHeightFactor;
        state.client = client.get();
        state.camera = &camera;
        state.input = &gameInput;
        g_state = &state;
        Snapshot demoSnapshot = fileSnapshot ? *fileSnapshot
            : demo ? makeDemoSnapshot(demoScene, demoTick, stressCount) : Snapshot{};
        if (benchmarkEnabled) {
            const Ship* demoPlayer = nullptr;
            for (const auto& ship : demoSnapshot.ships) {
                if (ship.player) { demoPlayer = &ship; break; }
            }
            fprintf(stderr,
                    "DEMO: ships=%zu bodies=%zu player=%s at (%.1f, %.1f) "
                    "camera_yaw=%.3f camera_distance=%.3f\n",
                    demoSnapshot.ships.size(), demoSnapshot.bodies.size(),
                    demoPlayer ? demoPlayer->id.c_str() : "none",
                    demoPlayer ? demoPlayer->position.x : 0.0,
                    demoPlayer ? demoPlayer->position.y : 0.0,
                    camera.yaw, camera.distance);
            std::fflush(stderr);
        }
        gameInput.interactionState().lightTheme = lightTheme;
        gameInput.interactionState().activitiesOpen =
            demoScene == "activities" || demoScene == "activities-empty";
        if (demoScene == "dialogue" || demoScene == "activities") {
            gameInput.interactionState().bodyScroll = demoScene == "activities" ? 55.0f : 30.0f;
        }
        state.snapshot = demoSnapshot;
        state.hasSnapshot = demo;
        audio.initialize("render-dx12/assets/audio/combat", audioEnabled);
        if (demo) audio.update(demoSnapshot, nowNanos());
        const std::set<int> demoArmedSlots = {0, 2};
        std::vector<ActiveVolleyShot> demoShots;
        std::vector<ActiveDestruction> demoDestructions;
        if (demoScene == "combat" && demoSnapshot.combat) {
            for (const auto& shot : demoSnapshot.combat->lastShots) {
                demoShots.push_back({shot, shot.volleyIndex == 0 ? 1.0f : 4.0f});
            }
            demoDestructions.push_back({"pirate-2", demoSnapshot.ships.back().position, 0.35f});
        }
        Snapshot lastOffered;
        bool hasLastOffered = false;
        int framesRendered = 0;
        int measuredFrames = 0;
        bool measuring = !timedBenchmark;
        const auto runStarted = std::chrono::steady_clock::now();
        auto measurementStarted = runStarted;
        auto measurementEnded = runStarted;
        auto previousMeasuredFrameStarted = runStarted;
        bool hasPreviousMeasuredFrame = false;
        RenderFrameStats lastFrameStats;
        std::uint32_t peakLateRestored = 0;
        std::uint32_t lodInvariantFailures = 0;
        std::uint32_t lodReadbackFailures = 0;
        std::uint32_t lodRepresentationMask = 0;
        std::uint32_t meshletReadbackFailures = 0;
        std::uint32_t meshletCounterFailures = 0;
        std::uint32_t peakMeshletLateRestored = 0;
        std::deque<double> frameTimesMs;
        std::deque<double> cpuPrepareTimesMs;
        std::deque<double> cpuSubmitTimesMs;
        std::deque<double> gpuTotalTimesMs;
        std::deque<double> gpuSkyTimesMs;
        std::deque<double> gpuEarlyCullTimesMs;
        std::deque<double> gpuEarlyDrawTimesMs;
        std::deque<double> gpuHiZTimesMs;
        std::deque<double> gpuLateCullTimesMs;
        std::deque<double> gpuLateDrawTimesMs;
        bool running = true;
        while (running) {
            const auto frameStarted = std::chrono::steady_clock::now();
            MSG message;
            while (PeekMessageW(&message, nullptr, 0, 0, PM_REMOVE)) {
                if (message.message == WM_QUIT) running = false;
                TranslateMessage(&message);
                DispatchMessageW(&message);
            }
            if (!running) break;

            if (client) {
                auto pending = state.pendingCommands.begin();
                while (pending != state.pendingCommands.end()) {
                    const auto ack = client->ackFor(pending->commandId);
                    if (!ack) {
                        ++pending;
                        continue;
                    }
                    gameInput.acknowledge(*ack);
                    std::string title = "OnCraft - ACK " + pending->kind;
                    if (ack->accepted) {
                        title += ": ACCEPTED";
                    } else {
                        title += ": REJECTED";
                        if (!ack->code.empty()) title += " " + ack->code;
                        if (!ack->message.empty()) title += " " + ack->message;
                    }
                    setWindowTitle(window, title);
                    pending = state.pendingCommands.erase(pending);
                }

                const Snapshot latest = client->latest();
                if (client->snapshotsReceived() > 0 && (!hasLastOffered || isNewer(latest, lastOffered))) {
                    const auto receivedAt = nowNanos();
                    interpolator.offer(latest, receivedAt);
                    volleyTimeline.offer(latest, receivedAt);
                    destructionTimeline.offer(latest, receivedAt);
                    audio.update(latest, receivedAt);
                    lastOffered = latest;
                    hasLastOffered = true;
                    state.snapshot = latest;
                    state.hasSnapshot = true;
                    dispatchCommands(window, state, gameInput.completeLanding(latest));
                }
            }
            if (demoScene == "disocclusion" && framesRendered == 30) {
                demoSnapshot.bodies[0].position.x += 200.0;
            }
            if (demoScene == "lod-motion") {
                constexpr float pi = 3.14159265358979323846f;
                camera.distance = 130.0f + 120.0f * std::cos(framesRendered * 2.0f * pi / 60.0f);
            }
            if (demoScene == "planet-motion") {
                constexpr float pi = 3.14159265358979323846f;
                camera.yaw = cameraYaw + static_cast<float>(framesRendered) * 0.045f;
                camera.distance = 137.5f - 112.5f * std::cos(framesRendered * 2.0f * pi / 120.0f);
            }
            const auto frameNow = nowNanos();
            audio.sampleCombat(frameNow);
            std::optional<Snapshot> sampled = demo
                ? std::optional<Snapshot>(demoSnapshot)
                : interpolator.sample(frameNow);
            const Snapshot* snapshot = sampled ? &*sampled : nullptr;
            CombatModel combatModel;
            const CombatModel* combat = nullptr;
            if (snapshot && snapshot->location.kind == "SPACE") {
                const auto& armedSlots = demoScene == "combat" ? demoArmedSlots : gameInput.armedSlots();
                combatModel = presentCombat(
                    *snapshot,
                    armedSlots,
                    demo ? demoShots : volleyTimeline.sample(frameNow),
                    demo ? demoDestructions : destructionTimeline.sample(frameNow));
                combat = &combatModel;
            }
            auto interactionModel = snapshot
                ? presentInteraction(*snapshot, gameInput.interactionState()) : std::optional<InteractionModel>{};
            state.modalOpen = interactionModel.has_value();
            InteractionLayout interactionLayout;
            auto renderTarget = cameraTarget(snapshot);
            renderTarget.x += cameraTargetXOffset;
            lastFrameStats = renderer.render(
                snapshot, renderTarget, camera, vsync, combat,
                interactionModel ? &*interactionModel : nullptr, &interactionLayout);
            if (framesRendered == 0) {
                // Capture scripts wait for a presented frame instead of
                // accepting the empty gray surface that exists before the
                // first WARP present.
                std::fprintf(stderr, "FRAME: first presented\n");
                std::fflush(stderr);
            }
            peakLateRestored = std::max(peakLateRestored, lastFrameStats.lateRestored);
            if (lastFrameStats.gpuLod) {
                const std::uint32_t represented = lastFrameStats.lod0Instances +
                    lastFrameStats.lod1Instances + lastFrameStats.impostorInstances;
                if (represented != lastFrameStats.drawnInstances) ++lodInvariantFailures;
                if (lastFrameStats.readbackAge > 2) ++lodReadbackFailures;
                if (lastFrameStats.lod0Instances > 0) lodRepresentationMask |= 1;
                if (lastFrameStats.lod1Instances > 0) lodRepresentationMask |= 2;
                if (lastFrameStats.impostorInstances > 0) lodRepresentationMask |= 4;
            }
            if (lastFrameStats.meshShaders) {
                peakMeshletLateRestored = std::max(peakMeshletLateRestored, lastFrameStats.meshletsLateDrawn);
                if (lastFrameStats.meshletReadbackAge > 2) ++meshletReadbackFailures;
                const bool emptyMismatch =
                    (lastFrameStats.meshletsDrawn == 0) != (lastFrameStats.meshletTriangles == 0);
                const bool invalidTriangles = lastFrameStats.meshletTriangles >
                    lastFrameStats.meshletsDrawn * 124;
                const bool missingTested = lastFrameStats.meshletReadbackAge > 0 &&
                    lastFrameStats.meshletsTested == 0;
                if (emptyMismatch || invalidTriangles || missingTested ||
                        lastFrameStats.drawnTriangles != lastFrameStats.meshletTriangles) {
                    ++meshletCounterFailures;
                }
            }
            state.interactionLayout = interactionLayout;
            gameInput.interactionState().maxBodyScroll = interactionLayout.maxBodyScroll;
            gameInput.interactionState().maxChoicesScroll = interactionLayout.maxChoicesScroll;
            if (demo && interactionModel && framesRendered == 0) {
                gameInput.interactionState().bodyScroll = std::min(55.0f, interactionLayout.maxBodyScroll);
            }
            if (interactionModel &&
                (demoScene == "dialogue" || demoScene == "activities" || demoScene == "activities-empty") &&
                framesRendered == 0) {
                std::filesystem::create_directories("render-dx12/build");
                FILE* report = nullptr;
                fopen_s(&report, "render-dx12/build/render-interaction.txt", "w");
                if (report) {
                    const std::size_t activityCount = snapshot->interaction
                        ? snapshot->interaction->activities.size() : 0;
                    fprintf(report,
                        "INTERACTION OK choices=%zu activities=%zu navigation=%d body_scroll_max=%.1f choices_scroll_max=%.1f\n",
                        interactionModel->choices.size(), activityCount,
                        interactionModel->activityNavigation ? 1 : 0,
                        interactionLayout.maxBodyScroll, interactionLayout.maxChoicesScroll);
                    fclose(report);
                }
            }
            if (demoScene == "combat" && framesRendered == 0) {
                std::filesystem::create_directories("render-dx12/build");
                FILE* report = nullptr;
                fopen_s(&report, "render-dx12/build/render-combat.txt", "w");
                if (report) {
                    fprintf(report,
                        "COMBAT OK ships=%zu slots=%zu pips=%zu markers=%zu rings=%zu beams=%zu destructions=%zu\n",
                        combatModel.ships.size(), combatModel.slots.size(), combatModel.slotPips.size(),
                        combatModel.targetMarkers.size(), combatModel.rangeRings.size(), combatModel.beams.size(),
                        combatModel.destructions.size());
                    if (audio.ready()) {
                        fprintf(report, "AUDIO OK loops=%zu one_shots=%llu\n",
                            audio.activeLoops(), static_cast<unsigned long long>(audio.oneShotsPlayed()));
                    } else {
                        fprintf(report, "AUDIO DISABLED warning=%s\n", audio.warning().c_str());
                    }
                    fclose(report);
                }
            }
            const auto frameEnded = std::chrono::steady_clock::now();
            if (timedBenchmark && !measuring
                    && std::chrono::duration<double>(frameStarted - runStarted).count() >= warmupSeconds) {
                measuring = true;
                measurementStarted = frameStarted;
                peakLateRestored = 0;
            }
            if (benchmarkEnabled && measuring) {
                if (hasPreviousMeasuredFrame) {
                    frameTimesMs.push_back(std::chrono::duration<double, std::milli>(
                        frameStarted - previousMeasuredFrameStarted).count());
                }
                previousMeasuredFrameStarted = frameStarted;
                hasPreviousMeasuredFrame = true;
                cpuPrepareTimesMs.push_back(lastFrameStats.cpuPrepareMs);
                cpuSubmitTimesMs.push_back(lastFrameStats.cpuSubmitMs);
                if (lastFrameStats.gpuTotalMs > 0.0) {
                    gpuTotalTimesMs.push_back(lastFrameStats.gpuTotalMs);
                    gpuSkyTimesMs.push_back(lastFrameStats.gpuSkyMs);
                    gpuEarlyCullTimesMs.push_back(lastFrameStats.gpuEarlyCullMs);
                    gpuEarlyDrawTimesMs.push_back(lastFrameStats.gpuEarlyDrawMs);
                    gpuHiZTimesMs.push_back(lastFrameStats.gpuHiZMs);
                    gpuLateCullTimesMs.push_back(lastFrameStats.gpuLateCullMs);
                    gpuLateDrawTimesMs.push_back(lastFrameStats.gpuLateDrawMs);
                }
                ++measuredFrames;
                measurementEnded = frameStarted;
            }
            ++framesRendered;
            if (timedBenchmark && measuring
                    && std::chrono::duration<double>(frameEnded - measurementStarted).count() >= benchmarkSeconds) {
                running = false;
            } else if (!timedBenchmark && maxFrames > 0 && framesRendered >= maxFrames) {
                running = false;
            }
        }

        if (benchmarkEnabled) {
            const auto average = [](const std::deque<double>& values) {
                double result = 0.0;
                for (const double value : values) result += value;
                return values.empty() ? 0.0 : result / static_cast<double>(values.size());
            };
            const auto percentile = [](std::deque<double> values, double quantile) {
                if (values.empty()) return 0.0;
                std::sort(values.begin(), values.end());
                const auto index = static_cast<std::size_t>(std::max(1.0,
                    std::ceil(static_cast<double>(values.size()) * quantile))) - 1;
                return values[std::min(index, values.size() - 1)];
            };
            const double averageMs = average(frameTimesMs);
            const double p95Ms = percentile(frameTimesMs, 0.95);
            const double p99Ms = percentile(frameTimesMs, 0.99);
            const double cpuPrepareMs = average(cpuPrepareTimesMs);
            const double cpuSubmitMs = average(cpuSubmitTimesMs);
            const double gpuTotalMs = average(gpuTotalTimesMs);
            const double gpuSkyMs = average(gpuSkyTimesMs);
            const double gpuEarlyCullMs = average(gpuEarlyCullTimesMs);
            const double gpuEarlyDrawMs = average(gpuEarlyDrawTimesMs);
            const double gpuHiZMs = average(gpuHiZTimesMs);
            const double gpuLateCullMs = average(gpuLateCullTimesMs);
            const double gpuLateDrawMs = average(gpuLateDrawTimesMs);
            const double gpuTotalP95Ms = percentile(gpuTotalTimesMs, 0.95);
            const double gpuTotalP99Ms = percentile(gpuTotalTimesMs, 0.99);
            const int reportedFrames = timedBenchmark ? measuredFrames : framesRendered;
            const double measuredSeconds = std::chrono::duration<double>(
                measurementEnded - measurementStarted).count();
            const double averageFps = measuredSeconds > 0.0
                ? static_cast<double>(frameTimesMs.size()) / measuredSeconds : 0.0;

            const char* pipelineName = lastFrameStats.pipeline == PipelineMode::Gpu ? "GPU" : "LEGACY";
            const char* pipelineReason = requestedPipeline == PipelineMode::Legacy ? "requested"
                : requestedPipeline == PipelineMode::Gpu ? "requested"
                : lastFrameStats.candidates < 256 ? "threshold" : "capability";
            std::filesystem::create_directories("render-dx12/build");
            FILE* report = nullptr;
            fopen_s(&report, "render-dx12/build/render-smoke.txt", "w");
            if (report) {
                fprintf(report,
                    "RENDER OK frames=%d instances=%u candidates=%u triangles=%llu draws=%u\n",
                    reportedFrames, lastFrameStats.drawnInstances, lastFrameStats.candidates,
                    static_cast<unsigned long long>(lastFrameStats.drawnTriangles),
                    lastFrameStats.drawSubmissions);
                fprintf(report, "FRAME TIME avg_ms=%.3f p95_ms=%.3f p99_ms=%.3f\n",
                    averageMs, p95Ms, p99Ms);
                fprintf(report,
                    "BENCHMARK total_frames=%d warmup_seconds=%.3f benchmark_seconds=%.3f measured_seconds=%.3f average_fps=%.3f vsync=%d\n",
                    framesRendered, warmupSeconds, benchmarkSeconds, measuredSeconds, averageFps, vsync ? 1 : 0);
                fprintf(report,
                    "TIMINGS cpu_prepare_ms=%.3f cpu_submit_ms=%.3f gpu_total_ms=%.3f gpu_samples=%zu\n",
                    cpuPrepareMs, cpuSubmitMs, gpuTotalMs, gpuTotalTimesMs.size());
                if (lastFrameStats.pipeline == PipelineMode::Gpu) {
                    fprintf(report,
                        "PIPELINE mode=GPU indirect=INDEXED compute=1 reason=%s occlusion=%d synchronous_readback=%d\n",
                        pipelineReason, lastFrameStats.gpuOcclusion ? 1 : 0,
                        lastFrameStats.synchronousReadback ? 1 : 0);
                } else {
                    fprintf(report,
                        "PIPELINE mode=LEGACY reason=%s indirect=NONE compute=0 occlusion=0 synchronous_readback=0\n",
                        pipelineReason);
                }
                fprintf(report,
                    "VISIBILITY frustum=%u distance=%u occlusion=%u late_restored=%u overflow=%u indirect_commands=%u readback_age=%u\n",
                    lastFrameStats.frustumCulled, lastFrameStats.distanceCulled,
                    lastFrameStats.occlusionCulled, lastFrameStats.lateRestored,
                    lastFrameStats.overflow, lastFrameStats.indirectCommands,
                    lastFrameStats.readbackAge);
                fprintf(report, "LOD enabled=%d lod0=%u lod1=%u impostor=%u\n",
                    lastFrameStats.gpuLod ? 1 : 0, lastFrameStats.lod0Instances,
                    lastFrameStats.lod1Instances, lastFrameStats.impostorInstances);
                if (lastFrameStats.hiZMipCount > 0) {
                    fprintf(report, "HIZ width=%u height=%u mips=%u reduction=MIN odd_edges=1 late_dispatch=INDIRECT\n",
                        lastFrameStats.hiZWidth, lastFrameStats.hiZHeight, lastFrameStats.hiZMipCount);
                }
                if (audio.ready()) {
                    fprintf(report, "AUDIO OK loops=%zu one_shots=%llu\n",
                        audio.activeLoops(), static_cast<unsigned long long>(audio.oneShotsPlayed()));
                } else {
                    fprintf(report, "AUDIO DISABLED warning=%s\n", audio.warning().c_str());
                }
                fclose(report);
            }
            if (!benchmarkOutput.empty()) {
                if (benchmarkOutput.has_parent_path()) {
                    std::filesystem::create_directories(benchmarkOutput.parent_path());
                }
                FILE* benchmark = nullptr;
                fopen_s(&benchmark, benchmarkOutput.string().c_str(), "w");
                if (!benchmark) throw std::runtime_error("Cannot create benchmark output");
                fprintf(benchmark,
                    "{\n"
                    "  \"pipeline\": \"%s\",\n"
                    "  \"frames\": %d,\n"
                    "  \"total_frames\": %d,\n"
                    "  \"warmup_seconds\": %.6f,\n"
                    "  \"benchmark_seconds\": %.6f,\n"
                    "  \"measured_seconds\": %.6f,\n"
                    "  \"average_fps\": %.6f,\n"
                    "  \"vsync\": %s,\n"
                    "  \"average_frame_ms\": %.6f,\n"
                    "  \"p95_ms\": %.6f,\n"
                    "  \"p99_ms\": %.6f,\n"
                    "  \"cpu_prepare_ms\": %.6f,\n"
                    "  \"cpu_submit_ms\": %.6f,\n"
                    "  \"gpu_total_ms\": %.6f,\n"
                    "  \"gpu_total_p95_ms\": %.6f,\n"
                    "  \"gpu_total_p99_ms\": %.6f,\n"
                    "  \"gpu_sky_ms\": %.6f,\n"
                    "  \"gpu_early_cull_ms\": %.6f,\n"
                    "  \"gpu_early_draw_ms\": %.6f,\n"
                    "  \"gpu_hiz_ms\": %.6f,\n"
                    "  \"gpu_late_cull_ms\": %.6f,\n"
                    "  \"gpu_late_draw_ms\": %.6f,\n"
                    "  \"gpu_samples\": %zu,\n"
                    "  \"camera_yaw\": %.6f,\n"
                    "  \"candidates\": %u,\n"
                    "  \"drawn_instances\": %u,\n"
                    "  \"drawn_triangles\": %llu,\n"
                    "  \"draw_submissions\": %u,\n"
                    "  \"frustum_culled\": %u,\n"
                    "  \"distance_culled\": %u,\n"
                    "  \"occlusion_culled\": %u,\n"
                    "  \"late_restored\": %u,\n"
                    "  \"peak_late_restored\": %u,\n"
                    "  \"overflow\": %u,\n"
                    "  \"indirect_commands\": %u,\n"
                    "  \"readback_age\": %u,\n"
                    "  \"uploaded_instances\": %u,\n"
                    "  \"instance_capacity\": %u,\n"
                    "  \"gpu_lod\": %s,\n"
                    "  \"lod0_instances\": %u,\n"
                    "  \"lod1_instances\": %u,\n"
                    "  \"impostor_instances\": %u,\n"
                    "  \"lod_invariant_failures\": %u,\n"
                    "  \"lod_readback_failures\": %u,\n"
                    "  \"lod_representation_mask\": %u,\n"
                    "  \"mesh_shaders\": %s,\n"
                    "  \"meshlets_tested\": %u,\n"
                    "  \"meshlets_drawn\": %u,\n"
                    "  \"meshlet_triangles\": %u,\n"
                    "  \"meshlet_readback_age\": %u,\n"
                    "  \"meshlet_readback_failures\": %u,\n"
                    "  \"meshlet_counter_failures\": %u,\n"
                    "  \"meshlets_early_drawn\": %u,\n"
                    "  \"meshlets_late_drawn\": %u,\n"
                    "  \"meshlets_occluded\": %u,\n"
                    "  \"meshlet_representation\": %u,\n"
                    "  \"peak_meshlet_late_restored\": %u,\n"
                    "  \"meshlet_fallback_reason\": \"%s\",\n"
                    "  \"synchronous_readback\": false\n"
                    "}\n",
                    pipelineName, reportedFrames, framesRendered, warmupSeconds, benchmarkSeconds,
                    measuredSeconds, averageFps, vsync ? "true" : "false", averageMs, p95Ms, p99Ms,
                    cpuPrepareMs, cpuSubmitMs, gpuTotalMs, gpuTotalP95Ms, gpuTotalP99Ms,
                    gpuSkyMs, gpuEarlyCullMs, gpuEarlyDrawMs, gpuHiZMs,
                    gpuLateCullMs, gpuLateDrawMs, gpuTotalTimesMs.size(), camera.yaw,
                    lastFrameStats.candidates, lastFrameStats.drawnInstances,
                    static_cast<unsigned long long>(lastFrameStats.drawnTriangles),
                    lastFrameStats.drawSubmissions, lastFrameStats.frustumCulled,
                    lastFrameStats.distanceCulled, lastFrameStats.occlusionCulled,
                    lastFrameStats.lateRestored, peakLateRestored, lastFrameStats.overflow,
                    lastFrameStats.indirectCommands, lastFrameStats.readbackAge,
                    lastFrameStats.uploadedInstances, lastFrameStats.instanceCapacity,
                    lastFrameStats.gpuLod ? "true" : "false", lastFrameStats.lod0Instances,
                    lastFrameStats.lod1Instances, lastFrameStats.impostorInstances,
                    lodInvariantFailures, lodReadbackFailures, lodRepresentationMask,
                    lastFrameStats.meshShaders ? "true" : "false", lastFrameStats.meshletsTested,
                    lastFrameStats.meshletsDrawn, lastFrameStats.meshletTriangles,
                    lastFrameStats.meshletReadbackAge, meshletReadbackFailures, meshletCounterFailures,
                    lastFrameStats.meshletsEarlyDrawn, lastFrameStats.meshletsLateDrawn,
                    lastFrameStats.meshletsOccluded, lastFrameStats.meshletRepresentation,
                    peakMeshletLateRestored, lastFrameStats.meshletFallbackReason.c_str());
                fclose(benchmark);
            }
            if (!benchmarkReportPath.empty()) {
                BenchmarkReportInput input;
                auto& meta = input.meta;
                meta.scene = benchmarkSceneName;
                meta.seed = benchmarkSeed;
                meta.commit = ONCRAFT_GIT_COMMIT;
                meta.os = windowsVersionName();
                meta.gpu = renderer.adapterName().empty() ? "unknown" : renderer.adapterName();
                if (!renderer.deviceUuid().empty()) meta.deviceUuid = renderer.deviceUuid();
                if (!renderer.driverVersion().empty()) meta.driver = renderer.driverVersion();
                RECT clientRect = {};
                if (GetClientRect(window, &clientRect)) {
                    meta.clientWidth = std::max(1, static_cast<int>(clientRect.right - clientRect.left));
                    meta.clientHeight = std::max(1, static_cast<int>(clientRect.bottom - clientRect.top));
                }
                meta.renderWidth = meta.clientWidth;
                meta.renderHeight = meta.clientHeight;
                meta.displayWidth = GetSystemMetrics(SM_CXSCREEN);
                meta.displayHeight = GetSystemMetrics(SM_CYSCREEN);
                meta.vsync = vsync;
                meta.presentMode = vsync ? "fifo"
                    : renderer.tearingAllowed() ? "immediate" : "unknown";
                if (maxFrames > 0) meta.frameLimit = maxFrames;
                meta.warmupMs = static_cast<long long>(warmupSeconds * 1000.0 + 0.5);
                meta.durationMs = std::max<long long>(
                    1, static_cast<long long>(measuredSeconds * 1000.0 + 0.5));
                meta.frames = static_cast<int>(frameTimesMs.size());
                meta.stopReason = "DURATION";
                input.frameTimesMs.assign(frameTimesMs.begin(), frameTimesMs.end());
                input.gpuTimesMs.assign(gpuTotalTimesMs.begin(), gpuTotalTimesMs.end());
                if (!gpuTotalTimesMs.empty()) {
                    input.passGpuMs = {
                        {"sky", gpuSkyMs},
                        {"early.cull", gpuEarlyCullMs},
                        {"early.draw", gpuEarlyDrawMs},
                        {"hiz", gpuHiZMs},
                        {"late.cull", gpuLateCullMs},
                        {"late.draw", gpuLateDrawMs},
                    };
                }
                input.drawCalls = static_cast<int>(lastFrameStats.drawSubmissions);
                input.submittedInstances = static_cast<int>(lastFrameStats.uploadedInstances);
                input.visibleInstances = static_cast<int>(lastFrameStats.drawnInstances);
                input.culledInstances = static_cast<int>(
                    lastFrameStats.uploadedInstances >= lastFrameStats.drawnInstances
                        ? lastFrameStats.uploadedInstances - lastFrameStats.drawnInstances : 0);
                input.submittedPlusCulled = input.submittedInstances;
                BenchmarkTechnology pipeline;
                pipeline.id = "pipeline";
                pipeline.backendAdapter = "d3d12";
                pipeline.resolvedCapabilities = {
                    {"computeCulling", lastFrameStats.computeCulling},
                    {"gpu", lastFrameStats.pipeline == PipelineMode::Gpu},
                    {"gpuLod", lastFrameStats.gpuLod},
                    {"gpuOcclusion", lastFrameStats.gpuOcclusion},
                    {"indirect", lastFrameStats.indexedIndirect},
                    {"meshShaders", lastFrameStats.meshShaders},
                    {"synchronousReadback", lastFrameStats.synchronousReadback},
                };
                input.technologies.push_back(pipeline);
                BenchmarkTechnology meshShadersTechnology;
                meshShadersTechnology.id = "mesh-shaders";
                meshShadersTechnology.resolvedCapabilities = {
                    {"available", lastFrameStats.meshShaders},
                    {"used", lastFrameStats.meshShaders},
                };
                meshShadersTechnology.fallbackUsed =
                    meshShaderMode == MeshShaderMode::On && !lastFrameStats.meshShaders;
                input.technologies.push_back(meshShadersTechnology);
                BenchmarkTechnology gpuOcclusionTechnology;
                gpuOcclusionTechnology.id = "gpu-occlusion";
                gpuOcclusionTechnology.resolvedCapabilities = {
                    {"available", lastFrameStats.gpuOcclusion},
                    {"used", lastFrameStats.gpuOcclusion},
                };
                gpuOcclusionTechnology.fallbackUsed = gpuOcclusion && !lastFrameStats.gpuOcclusion;
                input.technologies.push_back(gpuOcclusionTechnology);
                BenchmarkTechnology gpuLodTechnology;
                gpuLodTechnology.id = "gpu-lod";
                gpuLodTechnology.resolvedCapabilities = {
                    {"available", lastFrameStats.gpuLod},
                    {"used", lastFrameStats.gpuLod},
                };
                gpuLodTechnology.fallbackUsed = gpuLod && !lastFrameStats.gpuLod;
                input.technologies.push_back(gpuLodTechnology);
                input.limitations = {
                    meta.deviceUuid
                        ? "deviceUuid: DX12 отдаёт LUID адаптера, а не UUID"
                        : "deviceUuid/driver: DXGI не сообщает адаптер и версию драйвера",
                    "presentedAverageFps: клиент не отделяет present от отрисовки",
                    "inputLatencyMs: задержка ввода не измеряется",
                    "snapshotBytesMax/ramBytesMax/vramBytesMax: DX12 reference не собирает счётчики памяти",
                    "assetManifestHash/resolvedQualityHash: у DX12 reference нет манифеста качества",
                };
                if (meta.gpu.find("Basic Render") != std::string::npos) {
                    input.limitations.push_back(
                        "gpu: программный WARP-адаптер, отчёт не является GPU-приёмкой");
                }
                if (meshShadersTechnology.fallbackUsed) {
                    input.limitations.push_back(
                        "mesh-shaders: запрошены, но адаптер не подтвердил tier 1");
                }
                if (input.frameTimesMs.size() < 2) {
                    fprintf(stderr,
                            "BENCHMARK REPORT: недостаточно интервалов кадров (%zu), отчёт не записан\n",
                            input.frameTimesMs.size());
                } else {
                    std::string reportError;
                    if (!writeBenchmarkReport(benchmarkReportPath.string(), input, &reportError)) {
                        throw std::runtime_error("Cannot write benchmark report: " + reportError);
                    }
                    fprintf(stderr, "BENCHMARK REPORT: %s frames=%d gpu=%s\n",
                            benchmarkReportPath.string().c_str(), meta.frames, meta.gpu.c_str());
                }
            }
        }
    } catch (const std::exception& error) {
        g_state = nullptr;
        if (client) client->disconnect();
        audio.shutdown();
        renderer.shutdown();
        std::filesystem::create_directories("render-dx12/build");
        FILE* errorReport = nullptr;
        fopen_s(&errorReport, "render-dx12/build/render-error.txt", "w");
        if (errorReport) {
            fprintf(errorReport, "%s\n", error.what());
            fclose(errorReport);
        }
        if (!benchmarkEnabled) MessageBoxA(window, error.what(), "OnCraft DX12 error", MB_OK | MB_ICONERROR);
        if (uninitializeCom) CoUninitialize();
        return 2;
    }

    g_state = nullptr;
    if (client) client->disconnect();
    audio.shutdown();
    renderer.shutdown();
    if (uninitializeCom) CoUninitialize();
    return 0;
}
