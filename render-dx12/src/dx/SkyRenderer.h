#pragma once

#include <cstddef>
#include <filesystem>
#include <memory>

#include <d3d12.h>

#include "scene/OrbitCamera.h"

struct SkyOptions {
    bool skyEnabled = true;
    bool starsEnabled = true;
    float brightness = 1.0f;
    float saturation = 1.0f;
    float glow = 0.35f;
    float parallaxGain = 0.05f;
};

class SkyRenderer {
public:
    SkyRenderer();
    ~SkyRenderer();
    SkyRenderer(const SkyRenderer&) = delete;
    SkyRenderer& operator=(const SkyRenderer&) = delete;

    void initialize(
        ID3D12Device* device,
        ID3D12CommandQueue* queue,
        const std::filesystem::path& assetRoot,
        const SkyOptions& options);
    void drawSky(
        ID3D12GraphicsCommandList* commandList,
        unsigned frameIndex,
        const OrbitCamera& camera,
        const DirectX::XMFLOAT3& target,
        float aspect,
        long long tick);
    void drawStars(
        ID3D12GraphicsCommandList* commandList,
        unsigned frameIndex,
        const OrbitCamera& camera,
        const DirectX::XMFLOAT3& target,
        float aspect,
        int width,
        int height);

    int skyTextureCount() const;
    std::size_t starCount() const;

private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};
