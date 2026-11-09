#pragma once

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

struct CompletedMeshlets {
    bool valid = false;
    std::uint32_t tested = 0;
    std::uint32_t drawn = 0;
    std::uint32_t triangles = 0;
    std::uint32_t readbackAge = 0;
};

class MeshShaderRenderer {
public:
    static constexpr UINT kFrameCount = 2;

    void initialize(
        ID3D12Device* device,
        ID3D12GraphicsCommandList* commandList,
        const Mesh& mesh,
        const MeshletMesh& meshlets,
        MeshShaderMode::Value mode,
        bool hardwareSupported,
        std::vector<Microsoft::WRL::ComPtr<ID3D12Resource>>& staging);

    void record(
        ID3D12GraphicsCommandList* commandList,
        UINT slot,
        ID3D12Resource* sceneConstants,
        ID3D12Resource* instanceBuffer,
        const DirectX::XMMATRIX& viewProjection,
        const DirectX::XMFLOAT3& eye);
    CompletedMeshlets readCompleted(UINT slot);

    bool supported() const { return supported_; }
    bool ready() const { return ready_; }
    std::uint32_t meshletCount() const { return static_cast<std::uint32_t>(meshletCount_); }
    const std::string& fallbackReason() const { return fallbackReason_; }

private:
    struct MeshletConstants {
        DirectX::XMFLOAT4 planes[6];
        DirectX::XMFLOAT3 eye;
        std::uint32_t meshletCount;
    };
    struct GroupCounters {
        std::uint32_t tested;
        std::uint32_t drawn;
        std::uint32_t triangles;
        std::uint32_t padding;
    };

    bool supported_ = false;
    bool ready_ = false;
    std::size_t meshletCount_ = 0;
    std::size_t groupCount_ = 0;
    std::string fallbackReason_ = "disabled";
    std::uint64_t submittedSerial_ = 0;
    std::uint64_t lastCompletedSerial_ = 0;
    std::uint64_t slotSerials_[kFrameCount] = {};
    Microsoft::WRL::ComPtr<ID3D12RootSignature> rootSignature_;
    Microsoft::WRL::ComPtr<ID3D12PipelineState> pipeline_;
    Microsoft::WRL::ComPtr<ID3D12CommandSignature> commandSignature_;
    Microsoft::WRL::ComPtr<ID3D12GraphicsCommandList6> meshCommandList_;
    Microsoft::WRL::ComPtr<ID3D12Resource> sourceVertices_;
    Microsoft::WRL::ComPtr<ID3D12Resource> meshlets_;
    Microsoft::WRL::ComPtr<ID3D12Resource> vertexRemap_;
    Microsoft::WRL::ComPtr<ID3D12Resource> triangles_;
    Microsoft::WRL::ComPtr<ID3D12Resource> constants_[kFrameCount];
    Microsoft::WRL::ComPtr<ID3D12Resource> commands_[kFrameCount];
    Microsoft::WRL::ComPtr<ID3D12Resource> counters_[kFrameCount];
    Microsoft::WRL::ComPtr<ID3D12Resource> readback_[kFrameCount];
};
