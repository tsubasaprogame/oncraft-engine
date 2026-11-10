#pragma once

#include <array>
#include <cstdint>
#include <string>
#include <vector>

#include <d3d12.h>
#include <DirectXMath.h>
#include <wrl.h>

#include "render/MeshletBuilder.h"

namespace MeshShaderMode {
enum Value { Auto, On, Off };
}

struct MeshletLodInput {
    const Mesh* mesh = nullptr;
    const MeshletMesh* meshlets = nullptr;
    std::uint32_t representation = 0;
};

struct MeshletFrame {
    UINT slot = 0;
    ID3D12Resource* sceneConstants = nullptr;
    ID3D12Resource* instanceBuffer = nullptr;
    DirectX::XMMATRIX viewProjection;
    DirectX::XMFLOAT3 eye = {};
    DirectX::XMFLOAT3 forward = {0.0f, 0.0f, -1.0f};
    float projectionScaleY = 1.7320508f;
    UINT width = 1;
    UINT height = 1;
    UINT hiZMipCount = 1;
    bool occlusionEnabled = false;
    bool lodEnabled = false;
    ID3D12DescriptorHeap* hiZHeap = nullptr;
    D3D12_GPU_DESCRIPTOR_HANDLE hiZDescriptor = {};
};

struct CompletedMeshlets {
    bool valid = false;
    std::uint32_t tested = 0;
    std::uint32_t drawn = 0;
    std::uint32_t triangles = 0;
    std::uint32_t readbackAge = 0;
    std::uint32_t earlyDrawn = 0;
    std::uint32_t lateDrawn = 0;
    std::uint32_t occluded = 0;
    std::uint32_t representation = 0;
};

class MeshShaderRenderer {
public:
    static constexpr UINT kFrameCount = 2;
    static constexpr UINT kPassCount = 2;

    void initialize(
        ID3D12Device* device,
        ID3D12GraphicsCommandList* commandList,
        const std::vector<MeshletLodInput>& inputs,
        MeshShaderMode::Value mode,
        bool hardwareSupported,
        std::vector<Microsoft::WRL::ComPtr<ID3D12Resource>>& staging);

    void recordEarly(ID3D12GraphicsCommandList* commandList, const MeshletFrame& frame);
    void recordLate(ID3D12GraphicsCommandList* commandList, const MeshletFrame& frame);
    void copyCompleted(ID3D12GraphicsCommandList* commandList, UINT slot);
    CompletedMeshlets readCompleted(UINT slot);
    void invalidateHistory() { lodHistoryValid_ = false; }

    bool supported() const { return supported_; }
    bool ready() const { return ready_; }
    std::uint32_t meshletCount() const { return static_cast<std::uint32_t>(meshletCount_); }
    const std::string& fallbackReason() const { return fallbackReason_; }

private:
    struct MeshletConstants {
        DirectX::XMFLOAT4 planes[6];
        DirectX::XMFLOAT3 eye;
        float projectionScaleY;
        DirectX::XMFLOAT3 forward;
        float padding0;
        UINT width;
        UINT height;
        UINT lodEnabled;
        UINT occlusionEnabled;
        UINT latePass;
        UINT hiZMipCount;
        UINT historyValid;
        UINT padding1;
        UINT firstMeshlets[4];
        UINT meshletCounts[4];
    };
    static_assert(sizeof(MeshletConstants) == 192, "Meshlet constants must match HLSL");

    struct GroupCounters {
        std::uint32_t tested;
        std::uint32_t drawn;
        std::uint32_t triangles;
        std::uint32_t occluded;
        std::uint32_t representation;
        std::uint32_t padding[3];
    };
    static_assert(sizeof(GroupCounters) == 32, "Meshlet counters must match HLSL");

    void setComputeRoots(ID3D12GraphicsCommandList* commandList, const MeshletFrame& frame, UINT pass);
    void setGraphicsRoots(ID3D12GraphicsCommandList* commandList, const MeshletFrame& frame, UINT pass);
    void writeConstants(const MeshletFrame& frame, UINT pass);

    bool supported_ = false;
    bool ready_ = false;
    bool lodHistoryValid_ = false;
    std::size_t meshletCount_ = 0;
    std::size_t totalMeshletCount_ = 0;
    std::size_t groupCount_ = 0;
    std::string fallbackReason_ = "disabled";
    std::array<UINT, 4> firstMeshlets_ = {};
    std::array<UINT, 4> meshletCounts_ = {};
    std::uint64_t submittedSerial_ = 0;
    std::uint64_t lastCompletedSerial_ = 0;
    std::uint64_t slotSerials_[kFrameCount] = {};
    bool slotLateSubmitted_[kFrameCount] = {};
    Microsoft::WRL::ComPtr<ID3D12RootSignature> rootSignature_;
    Microsoft::WRL::ComPtr<ID3D12PipelineState> pipeline_;
    Microsoft::WRL::ComPtr<ID3D12PipelineState> selectionPipeline_;
    Microsoft::WRL::ComPtr<ID3D12CommandSignature> commandSignature_;
    Microsoft::WRL::ComPtr<ID3D12GraphicsCommandList6> meshCommandList_;
    Microsoft::WRL::ComPtr<ID3D12Resource> sourceVertices_;
    Microsoft::WRL::ComPtr<ID3D12Resource> meshlets_;
    Microsoft::WRL::ComPtr<ID3D12Resource> vertexRemap_;
    Microsoft::WRL::ComPtr<ID3D12Resource> triangles_;
    Microsoft::WRL::ComPtr<ID3D12Resource> lodHistory_;
    Microsoft::WRL::ComPtr<ID3D12Resource> constants_[kFrameCount][kPassCount];
    Microsoft::WRL::ComPtr<ID3D12Resource> commands_[kFrameCount][kPassCount];
    Microsoft::WRL::ComPtr<ID3D12Resource> counters_[kFrameCount][kPassCount];
    Microsoft::WRL::ComPtr<ID3D12Resource> selection_[kFrameCount];
    Microsoft::WRL::ComPtr<ID3D12Resource> rejected_[kFrameCount];
    Microsoft::WRL::ComPtr<ID3D12Resource> readback_[kFrameCount];
};
