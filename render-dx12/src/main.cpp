// OnCraft DX12 Render Client — Этап 1: окно + swap chain + чистый кадр.
// Скелет по конспекту render-dx12/NOTES.md (протокол, решения, критерии приёмки).
#include <windows.h>
#include <d3d12.h>
#include <dxgi1_4.h>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <shellapi.h>
#include <cwchar>

#include "net/BridgeClient.h"

#pragma comment(lib, "d3d12.lib")
#pragma comment(lib, "dxgi.lib")
#pragma comment(lib, "dxguid.lib")

namespace {

constexpr int kWidth = 1280;
constexpr int kHeight = 720;
constexpr UINT kFrameCount = 2;
// Фон сцены — тёмная тема (см. UiPalette.kt).
const FLOAT kClearColor[4] = {0.05f, 0.07f, 0.12f, 1.0f};

HWND g_hwnd = nullptr;

LRESULT CALLBACK WndProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    if (msg == WM_DESTROY) {
        PostQuitMessage(0);
        return 0;
    }
    return DefWindowProcW(hwnd, msg, wParam, lParam);
}

bool CreateWindowInstance(HINSTANCE hInstance, int nCmdShow) {
    WNDCLASSEXW wc = {};
    wc.cbSize = sizeof(wc);
    wc.style = CS_HREDRAW | CS_VREDRAW;
    wc.lpfnWndProc = WndProc;
    wc.hInstance = hInstance;
    wc.hCursor = reinterpret_cast<HCURSOR>(LoadImageW(
        nullptr, MAKEINTRESOURCEW(32512), IMAGE_CURSOR, 0, 0, LR_SHARED));
    wc.hbrBackground = nullptr;
    wc.lpszClassName = L"OnCraftDx12Window";
    if (!RegisterClassExW(&wc)) return false;

    RECT rc = {0, 0, kWidth, kHeight};
    AdjustWindowRect(&rc, WS_OVERLAPPEDWINDOW, FALSE);
    g_hwnd = CreateWindowExW(
        0, wc.lpszClassName, L"OnCraft — DX12",
        WS_OVERLAPPEDWINDOW | WS_VISIBLE,
        CW_USEDEFAULT, CW_USEDEFAULT,
        rc.right - rc.left, rc.bottom - rc.top,
        nullptr, nullptr, hInstance, nullptr);
    if (!g_hwnd) return false;
    ShowWindow(g_hwnd, nCmdShow);
    UpdateWindow(g_hwnd);
    return true;
}

struct Dx12Context {
    ID3D12Device* device = nullptr;
    ID3D12CommandQueue* queue = nullptr;
    IDXGISwapChain3* swapChain = nullptr;
    ID3D12DescriptorHeap* rtvHeap = nullptr;
    ID3D12Resource* backBuffers[kFrameCount] = {};
    ID3D12CommandAllocator* allocators[kFrameCount] = {};
    ID3D12GraphicsCommandList* commandList = nullptr;
    ID3D12Fence* fence = nullptr;
    HANDLE fenceEvent = nullptr;
    UINT rtvDescriptorSize = 0;
    UINT64 fenceValues[kFrameCount] = {};
    UINT frameIndex = 0;
};

void WaitForGpu(Dx12Context& ctx) {
    ctx.fenceValues[ctx.frameIndex]++;
    ctx.queue->Signal(ctx.fence, ctx.fenceValues[ctx.frameIndex]);
    const UINT64 completed = ctx.fence->GetCompletedValue();
    const UINT64 target = ctx.fenceValues[ctx.frameIndex];
    if (completed < target) {
        ctx.fence->SetEventOnCompletion(target, ctx.fenceEvent);
        WaitForSingleObject(ctx.fenceEvent, INFINITE);
    }
    ctx.frameIndex = ctx.swapChain->GetCurrentBackBufferIndex();
}

bool InitDx12(Dx12Context& ctx) {
#ifdef _DEBUG
    ID3D12Debug* debug = nullptr;
    if (SUCCEEDED(D3D12GetDebugInterface(IID_PPV_ARGS(&debug)))) {
        debug->EnableDebugLayer();
        debug->Release();
    }
#endif
    UINT dxgiFlags = 0;
#ifdef _DEBUG
    dxgiFlags |= DXGI_CREATE_FACTORY_DEBUG;
#endif
    IDXGIFactory4* factory = nullptr;
    if (FAILED(CreateDXGIFactory2(dxgiFlags, IID_PPV_ARGS(&factory)))) return false;

    if (FAILED(D3D12CreateDevice(
            nullptr, D3D_FEATURE_LEVEL_11_0, IID_PPV_ARGS(&ctx.device)))) {
        factory->Release();
        return false;
    }

    D3D12_COMMAND_QUEUE_DESC queueDesc = {};
    queueDesc.Type = D3D12_COMMAND_LIST_TYPE_DIRECT;
    queueDesc.Flags = D3D12_COMMAND_QUEUE_FLAG_NONE;
    if (FAILED(ctx.device->CreateCommandQueue(&queueDesc, IID_PPV_ARGS(&ctx.queue)))) {
        factory->Release();
        return false;
    }

    DXGI_SWAP_CHAIN_DESC1 scDesc = {};
    scDesc.Width = kWidth;
    scDesc.Height = kHeight;
    scDesc.Format = DXGI_FORMAT_R8G8B8A8_UNORM;
    scDesc.SampleDesc.Count = 1;
    scDesc.BufferUsage = DXGI_USAGE_RENDER_TARGET_OUTPUT;
    scDesc.BufferCount = kFrameCount;
    scDesc.SwapEffect = DXGI_SWAP_EFFECT_FLIP_DISCARD;
    scDesc.Flags = 0;

    IDXGISwapChain1* sc1 = nullptr;
    if (FAILED(factory->CreateSwapChainForHwnd(
            ctx.queue, g_hwnd, &scDesc, nullptr, nullptr, &sc1))) {
        factory->Release();
        return false;
    }
    factory->Release();
    if (FAILED(sc1->QueryInterface(IID_PPV_ARGS(&ctx.swapChain)))) {
        sc1->Release();
        return false;
    }
    sc1->Release();

    D3D12_DESCRIPTOR_HEAP_DESC rtvDesc = {};
    rtvDesc.Type = D3D12_DESCRIPTOR_HEAP_TYPE_RTV;
    rtvDesc.NumDescriptors = kFrameCount;
    if (FAILED(ctx.device->CreateDescriptorHeap(&rtvDesc, IID_PPV_ARGS(&ctx.rtvHeap)))) {
        return false;
    }
    ctx.rtvDescriptorSize = ctx.device->GetDescriptorHandleIncrementSize(
        D3D12_DESCRIPTOR_HEAP_TYPE_RTV);

    D3D12_CPU_DESCRIPTOR_HANDLE rtvHandle =
        ctx.rtvHeap->GetCPUDescriptorHandleForHeapStart();
    for (UINT i = 0; i < kFrameCount; ++i) {
        if (FAILED(ctx.swapChain->GetBuffer(i, IID_PPV_ARGS(&ctx.backBuffers[i])))) {
            return false;
        }
        ctx.device->CreateRenderTargetView(ctx.backBuffers[i], nullptr, rtvHandle);
        rtvHandle.ptr += ctx.rtvDescriptorSize;
        ctx.fenceValues[i] = 0;
    }

    for (UINT i = 0; i < kFrameCount; ++i) {
        if (FAILED(ctx.device->CreateCommandAllocator(
                D3D12_COMMAND_LIST_TYPE_DIRECT, IID_PPV_ARGS(&ctx.allocators[i])))) {
            return false;
        }
    }
    if (FAILED(ctx.device->CreateCommandList(
            0, D3D12_COMMAND_LIST_TYPE_DIRECT, ctx.allocators[0], nullptr,
            IID_PPV_ARGS(&ctx.commandList)))) {
        return false;
    }
    ctx.commandList->Close();

    if (FAILED(ctx.device->CreateFence(0, D3D12_FENCE_FLAG_NONE, IID_PPV_ARGS(&ctx.fence)))) {
        return false;
    }
    ctx.fenceEvent = CreateEventW(nullptr, FALSE, FALSE, nullptr);
    if (!ctx.fenceEvent) return false;
    ctx.frameIndex = ctx.swapChain->GetCurrentBackBufferIndex();
    return true;
}

void RenderFrame(Dx12Context& ctx, bool vsync) {
    ID3D12CommandAllocator* allocator = ctx.allocators[ctx.frameIndex];
    allocator->Reset();
    ctx.commandList->Reset(allocator, nullptr);

    D3D12_CPU_DESCRIPTOR_HANDLE rtvHandle =
        ctx.rtvHeap->GetCPUDescriptorHandleForHeapStart();
    rtvHandle.ptr += static_cast<SIZE_T>(ctx.frameIndex) * ctx.rtvDescriptorSize;

    D3D12_RESOURCE_BARRIER barrier = {};
    barrier.Type = D3D12_RESOURCE_BARRIER_TYPE_TRANSITION;
    barrier.Transition.pResource = ctx.backBuffers[ctx.frameIndex];
    barrier.Transition.Subresource = D3D12_RESOURCE_BARRIER_ALL_SUBRESOURCES;
    barrier.Transition.StateBefore = D3D12_RESOURCE_STATE_PRESENT;
    barrier.Transition.StateAfter = D3D12_RESOURCE_STATE_RENDER_TARGET;
    ctx.commandList->ResourceBarrier(1, &barrier);

    ctx.commandList->OMSetRenderTargets(1, &rtvHandle, FALSE, nullptr);
    ctx.commandList->ClearRenderTargetView(rtvHandle, kClearColor, 0, nullptr);

    barrier.Transition.StateBefore = D3D12_RESOURCE_STATE_RENDER_TARGET;
    barrier.Transition.StateAfter = D3D12_RESOURCE_STATE_PRESENT;
    ctx.commandList->ResourceBarrier(1, &barrier);
    ctx.commandList->Close();

    ID3D12CommandList* lists[] = {ctx.commandList};
    ctx.queue->ExecuteCommandLists(1, lists);
    ctx.swapChain->Present(vsync ? 1 : 0, 0);
    WaitForGpu(ctx);
}

void ShutdownDx12(Dx12Context& ctx) {
    if (ctx.fence && ctx.queue) {
        ctx.queue->Signal(ctx.fence, ctx.fenceValues[ctx.frameIndex] + 1);
        if (ctx.fence->GetCompletedValue() < ctx.fenceValues[ctx.frameIndex] + 1) {
            ctx.fence->SetEventOnCompletion(
                ctx.fenceValues[ctx.frameIndex] + 1, ctx.fenceEvent);
            WaitForSingleObject(ctx.fenceEvent, INFINITE);
        }
    }
    if (ctx.fenceEvent) CloseHandle(ctx.fenceEvent);
    for (auto& bb : ctx.backBuffers) if (bb) bb->Release();
    for (auto& al : ctx.allocators) if (al) al->Release();
    if (ctx.commandList) ctx.commandList->Release();
    if (ctx.rtvHeap) ctx.rtvHeap->Release();
    if (ctx.fence) ctx.fence->Release();
    if (ctx.swapChain) ctx.swapChain->Release();
    if (ctx.queue) ctx.queue->Release();
    if (ctx.device) ctx.device->Release();
}

}  // namespace

int WINAPI wWinMain(HINSTANCE hInstance, HINSTANCE, PWSTR, int nCmdShow) {
    int maxFrames = -1;  // безлимит; флаг «--frames N» ограничивает для headless-теста
    int probeSeconds = 0;  // флаг «--probe N»: N секунд собирать снапшоты, печатать статистику, выйти
    bool vsync = true;   // в обычном режиме ждём кадр; в headless-режиме (скрытое окно) — без vsync
    bool hidden = false;
    int port = 4747;
    int argc = 0;
    LPWSTR* argv = CommandLineToArgvW(GetCommandLineW(), &argc);
    for (int i = 1; i < argc; ++i) {
        if (wcscmp(argv[i], L"--frames") == 0 && i + 1 < argc) {
            maxFrames = static_cast<int>(wcstol(argv[i + 1], nullptr, 10));
            ++i;
        } else if (wcscmp(argv[i], L"--probe") == 0 && i + 1 < argc) {
            probeSeconds = static_cast<int>(wcstol(argv[i + 1], nullptr, 10));
            ++i;
        } else if (wcscmp(argv[i], L"--port") == 0 && i + 1 < argc) {
            port = static_cast<int>(wcstol(argv[i + 1], nullptr, 10));
            ++i;
        } else if (wcscmp(argv[i], L"--hidden") == 0) {
            hidden = true;
        }
    }
    if (argv) LocalFree(argv);
    if (hidden || maxFrames > 0) vsync = false;

    // --- Режим --probe: сеть без окна и DX12 (критерий приёмки Этапа 2) ---
    if (probeSeconds > 0) {
        const char* outPath = "probe-result.txt";
        FILE* out = nullptr;
        fopen_s(&out, outPath, "w");
        if (!out) return 2;

        BridgeClient client("127.0.0.1", static_cast<unsigned short>(port));
        if (!client.connect()) {
            fprintf(out, "PROBE FAIL: cannot connect to 127.0.0.1:%d\n", port);
            fclose(out);
            return 2;
        }
        fprintf(out, "PROBE: connected to 127.0.0.1:%d, collecting %d sec...\n", port, probeSeconds);
        Sleep(static_cast<DWORD>(probeSeconds) * 1000);

        Snapshot snap = client.latest();
        fprintf(out, "PROBE RESULT\n");
        fprintf(out, "  received_total: %llu\n", client.snapshotsReceived());
        fprintf(out, "  systemId: %s\n", snap.systemId.c_str());
        fprintf(out, "  worldPhase: %s\n", snap.worldPhase.c_str());
        fprintf(out, "  sequence: %lld\n", snap.sequence);
        fprintf(out, "  tick: %lld\n", snap.tick);
        fprintf(out, "  ships: %zu\n", snap.ships.size());
        fprintf(out, "  bodies: %zu\n", snap.bodies.size());
        for (const Ship& s : snap.ships) {
            fprintf(out, "    ship %s pos=(%.1f,%.1f) hull=%.0f/%.0f\n",
                    s.id.c_str(), s.position.x, s.position.y, s.hullHp, s.maxHullHp);
        }

        client.disconnect();
        bool ok = client.snapshotsReceived() > 0;
        fprintf(out, "PROBE: %s\n", ok ? "OK" : "FAIL (no data)");
        fclose(out);
        return ok ? 0 : 3;
    }

    if (!CreateWindowInstance(hInstance, nCmdShow)) return 1;

    Dx12Context ctx;
    if (!InitDx12(ctx)) {
        ShutdownDx12(ctx);
        return 2;
    }

    int framesRendered = 0;
    bool running = true;
    while (running) {
        MSG msg;
        while (PeekMessageW(&msg, nullptr, 0, 0, PM_REMOVE)) {
            if (msg.message == WM_QUIT) running = false;
            TranslateMessage(&msg);
            DispatchMessageW(&msg);
        }
        if (!running) break;
        RenderFrame(ctx, vsync);
        ++framesRendered;
        if (maxFrames > 0 && framesRendered >= maxFrames) running = false;
    }

    ShutdownDx12(ctx);
    return 0;
}
