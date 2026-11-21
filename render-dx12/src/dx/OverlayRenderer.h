#pragma once

#include <memory>

#include <d3d12.h>

#include "presentation/CombatPresentation.h"
#include "presentation/LocationPresentation.h"
#include "presentation/InteractionPresentation.h"
#include "scene/OrbitCamera.h"
#include "scene/RenderOrigin.h"

class OverlayRenderer {
public:
    OverlayRenderer();
    ~OverlayRenderer();
    OverlayRenderer(const OverlayRenderer&) = delete;
    OverlayRenderer& operator=(const OverlayRenderer&) = delete;

    void initialize(ID3D12Device* device);
    void resize(int width, int height);
    void draw(
        ID3D12GraphicsCommandList* commandList,
        const LocationModel& location,
        const CombatModel* combat,
        const InteractionModel* interaction,
        const OrbitCamera& camera,
        const DirectX::XMFLOAT3& cameraTarget,
        const RenderOrigin& origin,
        int width,
        int height,
        InteractionLayout* interactionLayout = nullptr);
    bool ready() const;

private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};
