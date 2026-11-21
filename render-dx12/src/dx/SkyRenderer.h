#pragma once

#include <filesystem>
#include <memory>
#include <string>

#include <d3d12.h>

#include "scene/OrbitCamera.h"
#include "sky/SkyProfile.h"

enum class SkyMode { Layered, Texture };

struct SkyOptions {
    bool skyEnabled = true;
    float brightness = 1.0f;
    float saturation = 1.0f;
    SkyMode mode = SkyMode::Layered;
    SkyQuality quality = SkyQuality::High;
    std::filesystem::path profilePath;
    bool watchProfile = false;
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

    int skyTextureCount() const;
    int skyArraySlices() const;

private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};
