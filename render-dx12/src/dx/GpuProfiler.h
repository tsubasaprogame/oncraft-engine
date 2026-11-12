#pragma once

#include <array>
#include <cstdint>

#include <d3d12.h>
#include <wrl.h>

struct GpuProfileSample {
    bool valid = false;
    double totalMs = 0.0;
    double skyMs = 0.0;
    double earlyCullMs = 0.0;
    double earlyDrawMs = 0.0;
    double hiZMs = 0.0;
    double lateCullMs = 0.0;
    double lateDrawMs = 0.0;
    std::uint32_t readbackAge = 0;
};

enum class GpuProfilePass : UINT {
    Sky = 0,
    EarlyCull = 1,
    EarlyDraw = 2,
    HiZEarly = 3,
    LateCull = 4,
    LateDraw = 5,
    HiZLate = 6,
    Count = 7,
};

class GpuProfiler {
public:
    static constexpr UINT kFrameSlots = 2;

    void initialize(ID3D12Device* device, ID3D12CommandQueue* queue);
    void beginFrame(ID3D12GraphicsCommandList* commandList, UINT slot);
    void beginPass(ID3D12GraphicsCommandList* commandList, UINT slot, GpuProfilePass pass);
    void endPass(ID3D12GraphicsCommandList* commandList, UINT slot, GpuProfilePass pass);
    void endFrame(ID3D12GraphicsCommandList* commandList, UINT slot);
    GpuProfileSample readCompleted(UINT slot);

private:
    static constexpr UINT kTimestampCount = 16;

    void timestamp(ID3D12GraphicsCommandList* commandList, UINT slot, UINT index);
    double elapsed(const std::uint64_t* timestamps, UINT begin, UINT end) const;

    UINT64 frequency_ = 1;
    std::uint64_t submittedSerial_ = 0;
    std::uint64_t lastCompletedSerial_ = 0;
    std::array<std::uint64_t, kFrameSlots> slotSerials_ = {};
    Microsoft::WRL::ComPtr<ID3D12QueryHeap> queryHeap_;
    std::array<Microsoft::WRL::ComPtr<ID3D12Resource>, kFrameSlots> readback_;
};
