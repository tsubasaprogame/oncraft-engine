#pragma once

#include <cstdint>
#include <memory>
#include <string>

#include <DirectXMath.h>
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>

#include "dx/MeshShaderRenderer.h"
#include "dx/SkyRenderer.h"
#include "render/RenderFrameStats.h"
#include "render/RenderPipeline.h"
#include "scene/OrbitCamera.h"
#include "scene/Snapshot.h"

struct CombatModel;
struct InteractionModel;
struct InteractionLayout;

class Renderer {
public:
    Renderer();
    ~Renderer();
    Renderer(const Renderer&) = delete;
    Renderer& operator=(const Renderer&) = delete;

    void initialize(
        HWND window,
        int width,
        int height,
        const SkyOptions& skyOptions = {},
        PipelineMode requestedPipeline = PipelineMode::Auto,
        bool gpuOcclusion = false,
        bool gpuLod = false,
        MeshShaderMode::Value meshShaders = MeshShaderMode::Auto,
        bool forceWarp = false);
    void resize(int width, int height);
    RenderFrameStats render(
        const Snapshot* snapshot,
        const DirectX::XMFLOAT3& target,
        const OrbitCamera& camera,
        bool vsync,
        const CombatModel* combat = nullptr,
        const InteractionModel* interaction = nullptr,
        InteractionLayout* interactionLayout = nullptr);
    void shutdown();

    /** Adapter description recorded in benchmark metadata. */
    const std::string& adapterName() const;
    /** UMD driver version, or an empty string when DXGI does not report it. */
    const std::string& driverVersion() const;
    /** Stable adapter identifier formatted for the report. */
    const std::string& deviceUuid() const;
    bool tearingAllowed() const;

private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};
