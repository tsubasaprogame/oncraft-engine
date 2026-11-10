#pragma once

#include <array>
#include <cstdint>

#include <d3d12.h>
#include <DirectXMath.h>
#include <wrl.h>

#include "render/InstanceData.h"
#include "render/LodSelection.h"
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
    UINT lod1IndexCount = 0;
    UINT impostorIndexCount = 0;
};

struct GpuVisibilityFrame {
    UINT slot = 0;
    DirectX::XMMATRIX viewProjection;
    DirectX::XMFLOAT3 eye = {};
    DirectX::XMFLOAT3 forward = {0.0f, 0.0f, -1.0f};
    float maximumDistance = 2000.0f;
    float projectionScaleY = 1.7320508f;
    UINT width = 1;
    UINT height = 1;
    bool occlusionEnabled = false;
    bool lodEnabled = false;
    std::array<GpuBatch, kVisibilityBatchCount> batches = {};
};

struct CompletedVisibility {
    bool valid = false;
    std::uint32_t drawnInstances = 0;
    std::uint64_t drawnTriangles = 0;
    std::uint32_t frustumCulled = 0;
    std::uint32_t distanceCulled = 0;
    std::uint32_t occlusionCulled = 0;
    std::uint32_t lateRestored = 0;
    std::uint32_t overflow = 0;
    std::uint32_t readbackAge = 0;
    std::uint32_t lod0Instances = 0;
    std::uint32_t lod1Instances = 0;
    std::uint32_t impostorInstances = 0;
};

class GpuVisibility {
public:
    void initialize(ID3D12Device* device, UINT capacity);
    void initializeDepth(ID3D12Device* device, ID3D12Resource* depth, UINT width, UINT height);
    void invalidateHistory();
    void upload(UINT slot, UINT batch, const GpuObject* objects, UINT count, std::uint32_t overflow);
    void record(ID3D12GraphicsCommandList* commandList, const GpuVisibilityFrame& frame);
    void draw(ID3D12GraphicsCommandList* commandList, UINT slot, UINT batch,
        bool late = false, UINT representation = 0) const;
    void recordBuildHiZ(ID3D12GraphicsCommandList* commandList, UINT slot);
    void recordLate(ID3D12GraphicsCommandList* commandList, const GpuVisibilityFrame& frame);
    void copyCompleted(ID3D12GraphicsCommandList* commandList, UINT slot, bool occlusionActive);
    CompletedVisibility readCompleted(UINT slot);

    ID3D12Resource* visibleBuffer(UINT slot, UINT batch, UINT representation = 0) const {
        return visible_[slot][batch][representation].Get();
    }
    UINT capacity() const { return capacity_; }
    UINT hiZMipCount() const { return hiZMipCount_; }
    ID3D12DescriptorHeap* hiZHeap() const { return descriptorHeap_.Get(); }
    D3D12_GPU_DESCRIPTOR_HANDLE hiZDescriptor() const { return gpuDescriptor(1); }
    bool historyValid() const { return historyValid_; }
    void setHistoryValid(bool valid) { historyValid_ = valid; }

private:
    struct VisibilityConstants {
        DirectX::XMFLOAT4X4 viewProjection;
        DirectX::XMFLOAT4 planes[6];
        DirectX::XMFLOAT3 eye;
        float maximumDistance;
        DirectX::XMFLOAT3 forward;
        float projectionScaleY;
        UINT objectCount;
        UINT capacity;
        UINT commandOffset;
        UINT bodyIndexCount;
        UINT bodyLod1IndexCount;
        UINT bodyImpostorIndexCount;
        UINT shipIndexCount;
        UINT shipLod1IndexCount;
        UINT shipImpostorIndexCount;
        UINT width;
        UINT height;
        UINT occlusionEnabled;
        UINT latePass;
        UINT rejectedCountOffset;
        UINT hiZMipCount;
        UINT lodEnabled;
    };
    static_assert(sizeof(VisibilityConstants) == 256, "Visibility constants must be 256 bytes");

    void writeConstants(UINT slot, UINT index, const VisibilityConstants& constants);
    void setBatchRoots(ID3D12GraphicsCommandList* commandList, UINT slot, UINT batch, UINT constantIndex, bool late);
    D3D12_GPU_DESCRIPTOR_HANDLE gpuDescriptor(UINT index) const;

    UINT capacity_ = 0;
    UINT descriptorSize_ = 0;
    UINT hiZMipCount_ = 0;
    UINT hiZWidth_ = 0;
    UINT hiZHeight_ = 0;
    bool historyValid_ = false;
    std::uint64_t submittedSerial_ = 0;
    std::uint64_t lastCompletedSerial_ = 0;
    std::array<std::uint64_t, kVisibilityFrameCount> slotSerials_ = {};
    std::array<std::uint32_t, kVisibilityFrameCount> slotOverflow_ = {};
    std::array<bool, kVisibilityFrameCount> slotSubmitted_ = {};
    bool lodHistoryValid_[kVisibilityFrameCount][kVisibilityBatchCount] = {};
    Microsoft::WRL::ComPtr<ID3D12RootSignature> rootSignature_;
    Microsoft::WRL::ComPtr<ID3D12RootSignature> hiZCopyRootSignature_;
    Microsoft::WRL::ComPtr<ID3D12RootSignature> hiZReduceRootSignature_;
    Microsoft::WRL::ComPtr<ID3D12PipelineState> resetPipeline_;
    Microsoft::WRL::ComPtr<ID3D12PipelineState> cullPipeline_;
    Microsoft::WRL::ComPtr<ID3D12PipelineState> hiZCopyPipeline_;
    Microsoft::WRL::ComPtr<ID3D12PipelineState> hiZReducePipeline_;
    Microsoft::WRL::ComPtr<ID3D12CommandSignature> commandSignature_;
    Microsoft::WRL::ComPtr<ID3D12CommandSignature> dispatchSignature_;
    Microsoft::WRL::ComPtr<ID3D12DescriptorHeap> descriptorHeap_;
    Microsoft::WRL::ComPtr<ID3D12Resource> depth_;
    Microsoft::WRL::ComPtr<ID3D12Resource> hiZ_;
    Microsoft::WRL::ComPtr<ID3D12Resource> objects_[kVisibilityFrameCount][kVisibilityBatchCount];
    Microsoft::WRL::ComPtr<ID3D12Resource> rejected_[kVisibilityFrameCount][kVisibilityBatchCount];
    Microsoft::WRL::ComPtr<ID3D12Resource> visible_[kVisibilityFrameCount][kVisibilityBatchCount][kRenderRepresentationCount];
    Microsoft::WRL::ComPtr<ID3D12Resource> lodHistory_[kVisibilityFrameCount][kVisibilityBatchCount];
    Microsoft::WRL::ComPtr<ID3D12Resource> commands_[kVisibilityFrameCount];
    Microsoft::WRL::ComPtr<ID3D12Resource> dispatchCommands_[kVisibilityFrameCount];
    Microsoft::WRL::ComPtr<ID3D12Resource> readback_[kVisibilityFrameCount];
    Microsoft::WRL::ComPtr<ID3D12Resource> constants_[kVisibilityFrameCount];
};
