#include "dx/GpuProfiler.h"

#include <cstring>
#include <stdexcept>
#include <string>

namespace {

void check(HRESULT result, const char* operation) {
    if (FAILED(result)) {
        throw std::runtime_error(std::string(operation) + " failed with HRESULT " + std::to_string(result));
    }
}

} // namespace

void GpuProfiler::initialize(ID3D12Device* device, ID3D12CommandQueue* queue) {
    check(queue->GetTimestampFrequency(&frequency_), "Get DX12 timestamp frequency");
    if (frequency_ == 0) throw std::runtime_error("DX12 timestamp frequency is unavailable");

    D3D12_QUERY_HEAP_DESC queryDescription = {};
    queryDescription.Type = D3D12_QUERY_HEAP_TYPE_TIMESTAMP;
    queryDescription.Count = kFrameSlots * kTimestampCount;
    check(device->CreateQueryHeap(&queryDescription, IID_PPV_ARGS(&queryHeap_)),
          "Create GPU timestamp query heap");

    D3D12_HEAP_PROPERTIES heap = {};
    heap.Type = D3D12_HEAP_TYPE_READBACK;
    heap.CreationNodeMask = 1;
    heap.VisibleNodeMask = 1;
    D3D12_RESOURCE_DESC buffer = {};
    buffer.Dimension = D3D12_RESOURCE_DIMENSION_BUFFER;
    buffer.Width = sizeof(std::uint64_t) * kTimestampCount;
    buffer.Height = 1;
    buffer.DepthOrArraySize = 1;
    buffer.MipLevels = 1;
    buffer.Format = DXGI_FORMAT_UNKNOWN;
    buffer.SampleDesc.Count = 1;
    buffer.Layout = D3D12_TEXTURE_LAYOUT_ROW_MAJOR;
    for (UINT slot = 0; slot < kFrameSlots; ++slot) {
        check(device->CreateCommittedResource(
                  &heap, D3D12_HEAP_FLAG_NONE, &buffer, D3D12_RESOURCE_STATE_COPY_DEST,
                  nullptr, IID_PPV_ARGS(&readback_[slot])),
              "Create GPU timestamp readback");
    }
}

void GpuProfiler::timestamp(ID3D12GraphicsCommandList* commandList, UINT slot, UINT index) {
    commandList->EndQuery(queryHeap_.Get(), D3D12_QUERY_TYPE_TIMESTAMP, slot * kTimestampCount + index);
}

void GpuProfiler::beginFrame(ID3D12GraphicsCommandList* commandList, UINT slot) {
    timestamp(commandList, slot, 0);
}

void GpuProfiler::beginPass(ID3D12GraphicsCommandList* commandList, UINT slot, GpuProfilePass pass) {
    timestamp(commandList, slot, 1 + static_cast<UINT>(pass) * 2);
}

void GpuProfiler::endPass(ID3D12GraphicsCommandList* commandList, UINT slot, GpuProfilePass pass) {
    timestamp(commandList, slot, 2 + static_cast<UINT>(pass) * 2);
}

void GpuProfiler::endFrame(ID3D12GraphicsCommandList* commandList, UINT slot) {
    timestamp(commandList, slot, 15);
    commandList->ResolveQueryData(
        queryHeap_.Get(), D3D12_QUERY_TYPE_TIMESTAMP, slot * kTimestampCount, kTimestampCount,
        readback_[slot].Get(), 0);
    slotSerials_[slot] = ++submittedSerial_;
}

double GpuProfiler::elapsed(const std::uint64_t* timestamps, UINT begin, UINT end) const {
    return timestamps[end] >= timestamps[begin]
        ? static_cast<double>(timestamps[end] - timestamps[begin]) * 1000.0 / static_cast<double>(frequency_)
        : 0.0;
}

GpuProfileSample GpuProfiler::readCompleted(UINT slot) {
    GpuProfileSample sample;
    if (slot >= kFrameSlots || slotSerials_[slot] == 0 || slotSerials_[slot] == lastCompletedSerial_) {
        return sample;
    }
    const std::uint64_t completedSerial = slotSerials_[slot];
    const D3D12_RANGE readRange = {0, sizeof(std::uint64_t) * kTimestampCount};
    void* mapped = nullptr;
    check(readback_[slot]->Map(0, &readRange, &mapped), "Map(GPU timestamp readback)");
    std::uint64_t timestamps[kTimestampCount] = {};
    std::memcpy(timestamps, mapped, sizeof(timestamps));
    readback_[slot]->Unmap(0, nullptr);

    sample.totalMs = elapsed(timestamps, 0, 15);
    sample.skyMs = elapsed(timestamps, 1, 2);
    sample.earlyCullMs = elapsed(timestamps, 3, 4);
    sample.earlyDrawMs = elapsed(timestamps, 5, 6);
    sample.hiZMs = elapsed(timestamps, 7, 8) + elapsed(timestamps, 13, 14);
    sample.lateCullMs = elapsed(timestamps, 9, 10);
    sample.lateDrawMs = elapsed(timestamps, 11, 12);
    sample.readbackAge = static_cast<std::uint32_t>(submittedSerial_ - completedSerial);
    sample.valid = true;
    lastCompletedSerial_ = completedSerial;
    return sample;
}
