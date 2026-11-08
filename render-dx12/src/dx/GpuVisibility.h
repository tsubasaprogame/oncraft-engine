#pragma once

#include <array>
#include <cstdint>

#include <d3d12.h>
#include <DirectXMath.h>
#include <wrl.h>

#include "render/InstanceData.h"
#include "render/Visibility.h"

constexpr UINT kVisibilityFrameCount = 2;
constexpr UINT kVisibilityBatchCount = 2;
constexpr UINT kVisibilityCommandBytes = 512;

struct GpuObject {
    InstanceData instance;
    DirectX::XMFLOAT4 centerRadius = {};
    std::uint32_t critical = 0;
    std::uint32_t stableId = 0;
    std::uint32_t padding[2] = {};
};
static_assert(sizeof(GpuObject) == 160, "GPU object layout must match HLSL");

struct GpuBatch {
    UINT objectCount = 0;
    UINT indexCount = 0;
    UINT commandOffset = 0;
};

struct GpuVisibilityFrame {
    UINT slot = 0;
    DirectX::XMMATRIX viewProjection;
    DirectX::XMFLOAT3 eye = {};
    float maximumDistance = 2000.0f;
    std::array<GpuBatch, kVisibilityBatchCount> batches = {};
};

struct CompletedVisibility {
    bool valid = false;
    std::uint32_t drawnInstances = 0;
    std::uint64_t drawnTriangles = 0;
    std::uint32_t frustumCulled = 0;
    std::uint32_t distanceCulled = 0;
    std::uint32_t overflow = 0;
    std::uint32_t readbackAge = 0;
};

class GpuVisibility {
public:
    void initialize(ID3D12Device* device, UINT capacity);
    void upload(UINT slot, UINT batch, const GpuObject* objects, UINT count, std::uint32_t overflow);
    void record(ID3D12GraphicsCommandList* commandList, const GpuVisibilityFrame& frame);
    void draw(ID3D12GraphicsCommandList* commandList, UINT slot, UINT batch) const;
    CompletedVisibility readCompleted(UINT slot);

    ID3D12Resource* visibleBuffer(UINT slot, UINT batch) const { return visible_[slot][batch].Get(); }
    UINT capacity() const { return capacity_; }

private:
    struct VisibilityConstants {
        DirectX::XMFLOAT4X4 viewProjection;
        DirectX::XMFLOAT4 planes[6];
        DirectX::XMFLOAT3 eye;
        float maximumDistance;
        UINT objectCount;
        UINT capacity;
        UINT commandOffset;
        UINT indexCount;
        UINT bodyCount;
        UINT shipCount;
        UINT bodyIndexCount;
        UINT shipIndexCount;
        UINT padding[12];
    };
    static_assert(sizeof(VisibilityConstants) == 256, "Visibility constants must be 256 bytes");

    void writeConstants(UINT slot, UINT index, const VisibilityConstants& constants);
    void setBatchRoots(ID3D12GraphicsCommandList* commandList, UINT slot, UINT batch, UINT constantIndex);

    UINT capacity_ = 0;
    std::uint64_t submittedSerial_ = 0;
    std::uint64_t lastCompletedSerial_ = 0;
    std::array<std::uint64_t, kVisibilityFrameCount> slotSerials_ = {};
    std::array<std::uint32_t, kVisibilityFrameCount> slotOverflow_ = {};
    std::array<bool, kVisibilityFrameCount> slotSubmitted_ = {};
    Microsoft::WRL::ComPtr<ID3D12RootSignature> rootSignature_;
    Microsoft::WRL::ComPtr<ID3D12PipelineState> resetPipeline_;
    Microsoft::WRL::ComPtr<ID3D12PipelineState> cullPipeline_;
    Microsoft::WRL::ComPtr<ID3D12CommandSignature> commandSignature_;
    Microsoft::WRL::ComPtr<ID3D12Resource> objects_[kVisibilityFrameCount][kVisibilityBatchCount];
    Microsoft::WRL::ComPtr<ID3D12Resource> visible_[kVisibilityFrameCount][kVisibilityBatchCount];
    Microsoft::WRL::ComPtr<ID3D12Resource> commands_[kVisibilityFrameCount];
    Microsoft::WRL::ComPtr<ID3D12Resource> readback_[kVisibilityFrameCount];
    Microsoft::WRL::ComPtr<ID3D12Resource> constants_[kVisibilityFrameCount];
};
