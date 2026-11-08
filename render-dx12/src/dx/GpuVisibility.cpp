#include "dx/GpuVisibility.h"

#include <algorithm>
#include <cstring>
#include <d3dcompiler.h>
#include <filesystem>
#include <stdexcept>
#include <string>
#include <vector>

namespace {

using Microsoft::WRL::ComPtr;

void check(HRESULT result, const char* operation) {
    if (FAILED(result)) {
        throw std::runtime_error(std::string(operation) + " failed with HRESULT " + std::to_string(result));
    }
}

D3D12_HEAP_PROPERTIES heapProperties(D3D12_HEAP_TYPE type) {
    D3D12_HEAP_PROPERTIES properties = {};
    properties.Type = type;
    properties.CreationNodeMask = 1;
    properties.VisibleNodeMask = 1;
    return properties;
}

D3D12_RESOURCE_DESC bufferDescription(UINT64 size, D3D12_RESOURCE_FLAGS flags = D3D12_RESOURCE_FLAG_NONE) {
    D3D12_RESOURCE_DESC description = {};
    description.Dimension = D3D12_RESOURCE_DIMENSION_BUFFER;
    description.Width = size;
    description.Height = 1;
    description.DepthOrArraySize = 1;
    description.MipLevels = 1;
    description.Format = DXGI_FORMAT_UNKNOWN;
    description.SampleDesc.Count = 1;
    description.Layout = D3D12_TEXTURE_LAYOUT_ROW_MAJOR;
    description.Flags = flags;
    return description;
}

ComPtr<ID3D12Resource> createBuffer(
    ID3D12Device* device,
    D3D12_HEAP_TYPE heapType,
    UINT64 size,
    D3D12_RESOURCE_STATES state,
    D3D12_RESOURCE_FLAGS flags = D3D12_RESOURCE_FLAG_NONE) {
    const auto heap = heapProperties(heapType);
    const auto description = bufferDescription(size, flags);
    ComPtr<ID3D12Resource> resource;
    check(device->CreateCommittedResource(
              &heap, D3D12_HEAP_FLAG_NONE, &description, state, nullptr, IID_PPV_ARGS(&resource)),
          "CreateCommittedResource(visibility buffer)");
    return resource;
}

void writeBuffer(ID3D12Resource* resource, UINT64 offset, const void* data, SIZE_T size) {
    void* mapped = nullptr;
    const D3D12_RANGE readRange = {0, 0};
    check(resource->Map(0, &readRange, &mapped), "Map(visibility upload)");
    std::memcpy(static_cast<std::byte*>(mapped) + offset, data, size);
    resource->Unmap(0, nullptr);
}

ComPtr<ID3DBlob> compileShader(const wchar_t* sourceName, const char* cacheName) {
    namespace fs = std::filesystem;
    const fs::path source = fs::path("render-dx12/shaders") / sourceName;
    const fs::path outputDirectory = fs::path("render-dx12/build/shaders");
    fs::create_directories(outputDirectory);
    const fs::path cached = outputDirectory / (std::string(cacheName) + ".cso");
    std::error_code sourceTimeError;
    std::error_code cacheTimeError;
    const auto sourceTime = fs::last_write_time(source, sourceTimeError);
    const auto cacheTime = fs::last_write_time(cached, cacheTimeError);
    ComPtr<ID3DBlob> blob;
    if (!sourceTimeError && !cacheTimeError && cacheTime >= sourceTime &&
        SUCCEEDED(D3DReadFileToBlob(cached.c_str(), &blob))) {
        return blob;
    }
    UINT flags = 0;
#ifdef _DEBUG
    flags = D3DCOMPILE_DEBUG | D3DCOMPILE_SKIP_OPTIMIZATION;
#endif
    ComPtr<ID3DBlob> errors;
    const HRESULT result = D3DCompileFromFile(
        source.c_str(), nullptr, nullptr, "CSMain", "cs_5_1", flags, 0, &blob, &errors);
    if (FAILED(result)) {
        const std::string details = errors
            ? std::string(static_cast<const char*>(errors->GetBufferPointer()), errors->GetBufferSize())
            : std::string("no compiler diagnostics");
        throw std::runtime_error("Visibility shader compilation failed: " + details);
    }
    check(D3DWriteBlobToFile(blob.Get(), cached.c_str(), TRUE), "Write visibility shader cache");
    return blob;
}

void transition(
    ID3D12GraphicsCommandList* commandList,
    ID3D12Resource* resource,
    D3D12_RESOURCE_STATES before,
    D3D12_RESOURCE_STATES after) {
    D3D12_RESOURCE_BARRIER barrier = {};
    barrier.Type = D3D12_RESOURCE_BARRIER_TYPE_TRANSITION;
    barrier.Transition.pResource = resource;
    barrier.Transition.Subresource = D3D12_RESOURCE_BARRIER_ALL_SUBRESOURCES;
    barrier.Transition.StateBefore = before;
    barrier.Transition.StateAfter = after;
    commandList->ResourceBarrier(1, &barrier);
}

} // namespace

void GpuVisibility::initialize(ID3D12Device* device, UINT capacity) {
    capacity_ = capacity;
    D3D12_ROOT_PARAMETER parameters[4] = {};
    parameters[0].ParameterType = D3D12_ROOT_PARAMETER_TYPE_CBV;
    parameters[0].Descriptor.ShaderRegister = 0;
    parameters[0].ShaderVisibility = D3D12_SHADER_VISIBILITY_ALL;
    parameters[1].ParameterType = D3D12_ROOT_PARAMETER_TYPE_SRV;
    parameters[1].Descriptor.ShaderRegister = 0;
    parameters[1].ShaderVisibility = D3D12_SHADER_VISIBILITY_ALL;
    parameters[2].ParameterType = D3D12_ROOT_PARAMETER_TYPE_UAV;
    parameters[2].Descriptor.ShaderRegister = 0;
    parameters[2].ShaderVisibility = D3D12_SHADER_VISIBILITY_ALL;
    parameters[3].ParameterType = D3D12_ROOT_PARAMETER_TYPE_UAV;
    parameters[3].Descriptor.ShaderRegister = 1;
    parameters[3].ShaderVisibility = D3D12_SHADER_VISIBILITY_ALL;
    D3D12_ROOT_SIGNATURE_DESC rootDescription = {};
    rootDescription.NumParameters = 4;
    rootDescription.pParameters = parameters;
    ComPtr<ID3DBlob> serialized;
    ComPtr<ID3DBlob> errors;
    check(D3D12SerializeRootSignature(&rootDescription, D3D_ROOT_SIGNATURE_VERSION_1, &serialized, &errors),
          "Serialize visibility root signature");
    check(device->CreateRootSignature(
              0, serialized->GetBufferPointer(), serialized->GetBufferSize(), IID_PPV_ARGS(&rootSignature_)),
          "Create visibility root signature");

    const auto resetShader = compileShader(L"visibility_reset.hlsl", "visibility_reset");
    const auto cullShader = compileShader(L"visibility_cull.hlsl", "visibility_cull");
    D3D12_COMPUTE_PIPELINE_STATE_DESC computeDescription = {};
    computeDescription.pRootSignature = rootSignature_.Get();
    computeDescription.CS = {resetShader->GetBufferPointer(), resetShader->GetBufferSize()};
    check(device->CreateComputePipelineState(&computeDescription, IID_PPV_ARGS(&resetPipeline_)),
          "Create visibility reset pipeline");
    computeDescription.CS = {cullShader->GetBufferPointer(), cullShader->GetBufferSize()};
    check(device->CreateComputePipelineState(&computeDescription, IID_PPV_ARGS(&cullPipeline_)),
          "Create visibility cull pipeline");

    D3D12_INDIRECT_ARGUMENT_DESC argument = {};
    argument.Type = D3D12_INDIRECT_ARGUMENT_TYPE_DRAW_INDEXED;
    D3D12_COMMAND_SIGNATURE_DESC signatureDescription = {};
    signatureDescription.ByteStride = 32;
    signatureDescription.NumArgumentDescs = 1;
    signatureDescription.pArgumentDescs = &argument;
    check(device->CreateCommandSignature(&signatureDescription, nullptr, IID_PPV_ARGS(&commandSignature_)),
          "Create indexed indirect command signature");

    for (UINT slot = 0; slot < kVisibilityFrameCount; ++slot) {
        for (UINT batch = 0; batch < kVisibilityBatchCount; ++batch) {
            objects_[slot][batch] = createBuffer(
                device, D3D12_HEAP_TYPE_UPLOAD, sizeof(GpuObject) * capacity_,
                D3D12_RESOURCE_STATE_GENERIC_READ);
            visible_[slot][batch] = createBuffer(
                device, D3D12_HEAP_TYPE_DEFAULT, sizeof(InstanceData) * capacity_,
                D3D12_RESOURCE_STATE_UNORDERED_ACCESS, D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS);
        }
        commands_[slot] = createBuffer(
            device, D3D12_HEAP_TYPE_DEFAULT, kVisibilityCommandBytes,
            D3D12_RESOURCE_STATE_UNORDERED_ACCESS, D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS);
        readback_[slot] = createBuffer(
            device, D3D12_HEAP_TYPE_READBACK, kVisibilityCommandBytes, D3D12_RESOURCE_STATE_COPY_DEST);
        constants_[slot] = createBuffer(
            device, D3D12_HEAP_TYPE_UPLOAD, 3 * 256, D3D12_RESOURCE_STATE_GENERIC_READ);
    }
}

void GpuVisibility::writeConstants(UINT slot, UINT index, const VisibilityConstants& constants) {
    writeBuffer(constants_[slot].Get(), index * 256, &constants, sizeof(constants));
}

void GpuVisibility::upload(
    UINT slot,
    UINT batch,
    const GpuObject* objects,
    UINT count,
    std::uint32_t overflow) {
    if (count > capacity_) throw std::invalid_argument("GPU visibility capacity exceeded");
    if (count > 0) writeBuffer(objects_[slot][batch].Get(), 0, objects, count * sizeof(GpuObject));
    slotOverflow_[slot] = batch == 0 ? overflow : slotOverflow_[slot] + overflow;
}

void GpuVisibility::setBatchRoots(
    ID3D12GraphicsCommandList* commandList,
    UINT slot,
    UINT batch,
    UINT constantIndex) {
    commandList->SetComputeRootConstantBufferView(
        0, constants_[slot]->GetGPUVirtualAddress() + constantIndex * 256);
    commandList->SetComputeRootShaderResourceView(1, objects_[slot][batch]->GetGPUVirtualAddress());
    commandList->SetComputeRootUnorderedAccessView(2, visible_[slot][batch]->GetGPUVirtualAddress());
    commandList->SetComputeRootUnorderedAccessView(3, commands_[slot]->GetGPUVirtualAddress());
}

void GpuVisibility::record(ID3D12GraphicsCommandList* commandList, const GpuVisibilityFrame& frame) {
    if (frame.slot >= kVisibilityFrameCount) throw std::invalid_argument("Invalid visibility frame slot");
    const UINT slot = frame.slot;
    if (slotSubmitted_[slot]) {
        transition(commandList, commands_[slot].Get(),
            D3D12_RESOURCE_STATE_INDIRECT_ARGUMENT | D3D12_RESOURCE_STATE_COPY_SOURCE,
            D3D12_RESOURCE_STATE_UNORDERED_ACCESS);
        for (UINT batch = 0; batch < kVisibilityBatchCount; ++batch) {
            transition(commandList, visible_[slot][batch].Get(),
                D3D12_RESOURCE_STATE_VERTEX_AND_CONSTANT_BUFFER,
                D3D12_RESOURCE_STATE_UNORDERED_ACCESS);
        }
    }

    VisibilityConstants constants = {};
    DirectX::XMStoreFloat4x4(&constants.viewProjection, frame.viewProjection);
    const FrustumPlanes frustum = extractFrustum(frame.viewProjection);
    std::copy(frustum.values.begin(), frustum.values.end(), constants.planes);
    constants.eye = frame.eye;
    constants.maximumDistance = frame.maximumDistance;
    constants.capacity = capacity_;
    constants.bodyCount = frame.batches[0].objectCount;
    constants.shipCount = frame.batches[1].objectCount;
    constants.bodyIndexCount = frame.batches[0].indexCount;
    constants.shipIndexCount = frame.batches[1].indexCount;
    writeConstants(slot, 0, constants);

    commandList->SetComputeRootSignature(rootSignature_.Get());
    setBatchRoots(commandList, slot, 0, 0);
    commandList->SetPipelineState(resetPipeline_.Get());
    commandList->Dispatch(1, 1, 1);
    D3D12_RESOURCE_BARRIER resetBarrier = {};
    resetBarrier.Type = D3D12_RESOURCE_BARRIER_TYPE_UAV;
    resetBarrier.UAV.pResource = commands_[slot].Get();
    commandList->ResourceBarrier(1, &resetBarrier);

    for (UINT batch = 0; batch < kVisibilityBatchCount; ++batch) {
        const auto& source = frame.batches[batch];
        constants.objectCount = source.objectCount;
        constants.commandOffset = source.commandOffset;
        constants.indexCount = source.indexCount;
        writeConstants(slot, batch + 1, constants);
        setBatchRoots(commandList, slot, batch, batch + 1);
        commandList->SetPipelineState(cullPipeline_.Get());
        if (source.objectCount > 0) commandList->Dispatch((source.objectCount + 63) / 64, 1, 1);
    }

    D3D12_RESOURCE_BARRIER uavBarrier = {};
    uavBarrier.Type = D3D12_RESOURCE_BARRIER_TYPE_UAV;
    uavBarrier.UAV.pResource = commands_[slot].Get();
    commandList->ResourceBarrier(1, &uavBarrier);
    transition(commandList, commands_[slot].Get(), D3D12_RESOURCE_STATE_UNORDERED_ACCESS,
        D3D12_RESOURCE_STATE_INDIRECT_ARGUMENT | D3D12_RESOURCE_STATE_COPY_SOURCE);
    for (UINT batch = 0; batch < kVisibilityBatchCount; ++batch) {
        transition(commandList, visible_[slot][batch].Get(), D3D12_RESOURCE_STATE_UNORDERED_ACCESS,
            D3D12_RESOURCE_STATE_VERTEX_AND_CONSTANT_BUFFER);
    }
    commandList->CopyBufferRegion(readback_[slot].Get(), 0, commands_[slot].Get(), 0, kVisibilityCommandBytes);
    slotSubmitted_[slot] = true;
    slotSerials_[slot] = ++submittedSerial_;
}

void GpuVisibility::draw(ID3D12GraphicsCommandList* commandList, UINT slot, UINT batch) const {
    if (slot >= kVisibilityFrameCount || batch >= kVisibilityBatchCount) return;
    commandList->ExecuteIndirect(commandSignature_.Get(), 1, commands_[slot].Get(), batch * 32, nullptr, 0);
}

CompletedVisibility GpuVisibility::readCompleted(UINT slot) {
    CompletedVisibility result;
    if (slot >= kVisibilityFrameCount || !slotSubmitted_[slot] || slotSerials_[slot] == 0) return result;
    const std::uint64_t completedSerial = slotSerials_[slot];
    if (completedSerial == lastCompletedSerial_) return result;
    const D3D12_RANGE readRange = {0, kVisibilityCommandBytes};
    void* mapped = nullptr;
    check(readback_[slot]->Map(0, &readRange, &mapped), "Map(completed visibility)");
    const auto* bytes = static_cast<const std::byte*>(mapped);
    auto readUint = [&](UINT offset) {
        std::uint32_t value = 0;
        std::memcpy(&value, bytes + offset, sizeof(value));
        return value;
    };
    const UINT bodyCount = readUint(4);
    const UINT shipCount = readUint(36);
    result.drawnInstances = bodyCount + shipCount;
    result.drawnTriangles = static_cast<std::uint64_t>(bodyCount) * readUint(0) / 3 +
        static_cast<std::uint64_t>(shipCount) * readUint(32) / 3;
    result.frustumCulled = readUint(264) + readUint(268);
    result.distanceCulled = readUint(272) + readUint(276);
    result.overflow = slotOverflow_[slot];
    result.readbackAge = static_cast<std::uint32_t>(submittedSerial_ - completedSerial);
    result.valid = true;
    readback_[slot]->Unmap(0, nullptr);
    lastCompletedSerial_ = completedSerial;
    return result;
}
