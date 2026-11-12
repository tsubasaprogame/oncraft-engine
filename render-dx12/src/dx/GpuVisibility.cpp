#include "dx/GpuVisibility.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <d3dcompiler.h>
#include <filesystem>
#include <stdexcept>
#include <string>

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

void uavBarrier(ID3D12GraphicsCommandList* commandList, ID3D12Resource* resource) {
    D3D12_RESOURCE_BARRIER barrier = {};
    barrier.Type = D3D12_RESOURCE_BARRIER_TYPE_UAV;
    barrier.UAV.pResource = resource;
    commandList->ResourceBarrier(1, &barrier);
}

D3D12_DESCRIPTOR_RANGE descriptorRange(D3D12_DESCRIPTOR_RANGE_TYPE type, UINT shaderRegister) {
    D3D12_DESCRIPTOR_RANGE range = {};
    range.RangeType = type;
    range.NumDescriptors = 1;
    range.BaseShaderRegister = shaderRegister;
    range.OffsetInDescriptorsFromTableStart = D3D12_DESCRIPTOR_RANGE_OFFSET_APPEND;
    return range;
}

void descriptorTable(D3D12_ROOT_PARAMETER& parameter, const D3D12_DESCRIPTOR_RANGE& range) {
    parameter.ParameterType = D3D12_ROOT_PARAMETER_TYPE_DESCRIPTOR_TABLE;
    parameter.ShaderVisibility = D3D12_SHADER_VISIBILITY_ALL;
    parameter.DescriptorTable.NumDescriptorRanges = 1;
    parameter.DescriptorTable.pDescriptorRanges = &range;
}

ComPtr<ID3D12RootSignature> createRootSignature(ID3D12Device* device, D3D12_ROOT_SIGNATURE_DESC description) {
    ComPtr<ID3DBlob> serialized;
    ComPtr<ID3DBlob> errors;
    check(D3D12SerializeRootSignature(&description, D3D_ROOT_SIGNATURE_VERSION_1, &serialized, &errors),
          "Serialize GPU visibility root signature");
    ComPtr<ID3D12RootSignature> root;
    check(device->CreateRootSignature(
              0, serialized->GetBufferPointer(), serialized->GetBufferSize(), IID_PPV_ARGS(&root)),
          "Create GPU visibility root signature");
    return root;
}

} // namespace

void GpuVisibility::initialize(ID3D12Device* device, UINT capacity) {
    capacity_ = capacity;
    descriptorSize_ = device->GetDescriptorHandleIncrementSize(D3D12_DESCRIPTOR_HEAP_TYPE_CBV_SRV_UAV);
    D3D12_ROOT_PARAMETER parameters[10] = {};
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
    parameters[4].ParameterType = D3D12_ROOT_PARAMETER_TYPE_UAV;
    parameters[4].Descriptor.ShaderRegister = 2;
    parameters[4].ShaderVisibility = D3D12_SHADER_VISIBILITY_ALL;
    parameters[5].ParameterType = D3D12_ROOT_PARAMETER_TYPE_UAV;
    parameters[5].Descriptor.ShaderRegister = 3;
    parameters[5].ShaderVisibility = D3D12_SHADER_VISIBILITY_ALL;
    const auto hiZRange = descriptorRange(D3D12_DESCRIPTOR_RANGE_TYPE_SRV, 1);
    descriptorTable(parameters[6], hiZRange);
    for (UINT index = 7; index < 10; ++index) {
        parameters[index].ParameterType = D3D12_ROOT_PARAMETER_TYPE_UAV;
        parameters[index].Descriptor.ShaderRegister = index - 3;
        parameters[index].ShaderVisibility = D3D12_SHADER_VISIBILITY_ALL;
    }
    D3D12_STATIC_SAMPLER_DESC sampler = {};
    sampler.Filter = D3D12_FILTER_MIN_MAG_MIP_POINT;
    sampler.AddressU = D3D12_TEXTURE_ADDRESS_MODE_CLAMP;
    sampler.AddressV = D3D12_TEXTURE_ADDRESS_MODE_CLAMP;
    sampler.AddressW = D3D12_TEXTURE_ADDRESS_MODE_CLAMP;
    sampler.ShaderRegister = 0;
    sampler.ShaderVisibility = D3D12_SHADER_VISIBILITY_ALL;
    D3D12_ROOT_SIGNATURE_DESC rootDescription = {};
    rootDescription.NumParameters = 10;
    rootDescription.pParameters = parameters;
    rootDescription.NumStaticSamplers = 1;
    rootDescription.pStaticSamplers = &sampler;
    rootSignature_ = createRootSignature(device, rootDescription);

    D3D12_ROOT_PARAMETER copyParameters[3] = {};
    copyParameters[0].ParameterType = D3D12_ROOT_PARAMETER_TYPE_CBV;
    copyParameters[0].Descriptor.ShaderRegister = 0;
    const auto depthRange = descriptorRange(D3D12_DESCRIPTOR_RANGE_TYPE_SRV, 0);
    const auto copyUavRange = descriptorRange(D3D12_DESCRIPTOR_RANGE_TYPE_UAV, 0);
    descriptorTable(copyParameters[1], depthRange);
    descriptorTable(copyParameters[2], copyUavRange);
    rootDescription = {};
    rootDescription.NumParameters = 3;
    rootDescription.pParameters = copyParameters;
    hiZCopyRootSignature_ = createRootSignature(device, rootDescription);

    D3D12_ROOT_PARAMETER reduceParameters[3] = {};
    reduceParameters[0].ParameterType = D3D12_ROOT_PARAMETER_TYPE_CBV;
    reduceParameters[0].Descriptor.ShaderRegister = 0;
    const auto sourceUavRange = descriptorRange(D3D12_DESCRIPTOR_RANGE_TYPE_UAV, 0);
    const auto destinationUavRange = descriptorRange(D3D12_DESCRIPTOR_RANGE_TYPE_UAV, 1);
    descriptorTable(reduceParameters[1], sourceUavRange);
    descriptorTable(reduceParameters[2], destinationUavRange);
    rootDescription.pParameters = reduceParameters;
    hiZReduceRootSignature_ = createRootSignature(device, rootDescription);

    const auto resetShader = compileShader(L"visibility_reset.hlsl", "visibility_reset");
    const auto cullShader = compileShader(L"visibility_cull.hlsl", "visibility_cull");
    const auto copyShader = compileShader(L"hiz_copy.hlsl", "hiz_copy");
    const auto reduceShader = compileShader(L"hiz_reduce.hlsl", "hiz_reduce");
    D3D12_COMPUTE_PIPELINE_STATE_DESC computeDescription = {};
    computeDescription.pRootSignature = rootSignature_.Get();
    computeDescription.CS = {resetShader->GetBufferPointer(), resetShader->GetBufferSize()};
    check(device->CreateComputePipelineState(&computeDescription, IID_PPV_ARGS(&resetPipeline_)),
          "Create visibility reset pipeline");
    computeDescription.CS = {cullShader->GetBufferPointer(), cullShader->GetBufferSize()};
    check(device->CreateComputePipelineState(&computeDescription, IID_PPV_ARGS(&cullPipeline_)),
          "Create visibility cull pipeline");
    computeDescription.pRootSignature = hiZCopyRootSignature_.Get();
    computeDescription.CS = {copyShader->GetBufferPointer(), copyShader->GetBufferSize()};
    check(device->CreateComputePipelineState(&computeDescription, IID_PPV_ARGS(&hiZCopyPipeline_)),
          "Create Hi-Z copy pipeline");
    computeDescription.pRootSignature = hiZReduceRootSignature_.Get();
    computeDescription.CS = {reduceShader->GetBufferPointer(), reduceShader->GetBufferSize()};
    check(device->CreateComputePipelineState(&computeDescription, IID_PPV_ARGS(&hiZReducePipeline_)),
          "Create Hi-Z reduce pipeline");

    D3D12_INDIRECT_ARGUMENT_DESC argument = {};
    argument.Type = D3D12_INDIRECT_ARGUMENT_TYPE_DRAW_INDEXED;
    D3D12_COMMAND_SIGNATURE_DESC signatureDescription = {};
    signatureDescription.ByteStride = 32;
    signatureDescription.NumArgumentDescs = 1;
    signatureDescription.pArgumentDescs = &argument;
    check(device->CreateCommandSignature(&signatureDescription, nullptr, IID_PPV_ARGS(&commandSignature_)),
          "Create indexed indirect command signature");
    argument.Type = D3D12_INDIRECT_ARGUMENT_TYPE_DISPATCH;
    check(device->CreateCommandSignature(&signatureDescription, nullptr, IID_PPV_ARGS(&dispatchSignature_)),
          "Create indirect dispatch signature");

    for (UINT slot = 0; slot < kVisibilityFrameCount; ++slot) {
        for (UINT batch = 0; batch < kVisibilityBatchCount; ++batch) {
            objects_[slot][batch] = createBuffer(
                device, D3D12_HEAP_TYPE_UPLOAD, sizeof(GpuObject) * capacity_, D3D12_RESOURCE_STATE_GENERIC_READ);
            rejected_[slot][batch] = createBuffer(
                device, D3D12_HEAP_TYPE_DEFAULT, sizeof(GpuObject) * capacity_,
                D3D12_RESOURCE_STATE_UNORDERED_ACCESS, D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS);
            for (UINT representation = 0; representation < kRenderRepresentationCount; ++representation) {
                visible_[slot][batch][representation] = createBuffer(
                    device, D3D12_HEAP_TYPE_DEFAULT, sizeof(InstanceData) * capacity_,
                    D3D12_RESOURCE_STATE_UNORDERED_ACCESS, D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS);
            }
            lodHistory_[slot][batch] = createBuffer(
                device, D3D12_HEAP_TYPE_DEFAULT, sizeof(std::uint32_t) * capacity_,
                D3D12_RESOURCE_STATE_UNORDERED_ACCESS, D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS);
        }
        commands_[slot] = createBuffer(
            device, D3D12_HEAP_TYPE_DEFAULT, kVisibilityCommandBytes,
            D3D12_RESOURCE_STATE_UNORDERED_ACCESS, D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS);
        dispatchCommands_[slot] = createBuffer(
            device, D3D12_HEAP_TYPE_DEFAULT, 128,
            D3D12_RESOURCE_STATE_UNORDERED_ACCESS, D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS);
        readback_[slot] = createBuffer(
            device, D3D12_HEAP_TYPE_READBACK, kVisibilityCommandBytes, D3D12_RESOURCE_STATE_COPY_DEST);
        constants_[slot] = createBuffer(
            device, D3D12_HEAP_TYPE_UPLOAD, 24 * 256, D3D12_RESOURCE_STATE_GENERIC_READ);
    }
}

void GpuVisibility::initializeDepth(ID3D12Device* device, ID3D12Resource* depth, UINT width, UINT height) {
    depth_ = depth;
    hiZ_.Reset();
    descriptorHeap_.Reset();
    hiZWidth_ = std::max(width, 1u);
    hiZHeight_ = std::max(height, 1u);
    hiZMipCount_ = 1 + static_cast<UINT>(std::floor(std::log2(
        static_cast<double>(std::max(hiZWidth_, hiZHeight_)))));
    D3D12_RESOURCE_DESC description = {};
    description.Dimension = D3D12_RESOURCE_DIMENSION_TEXTURE2D;
    description.Width = hiZWidth_;
    description.Height = hiZHeight_;
    description.DepthOrArraySize = 1;
    description.MipLevels = static_cast<UINT16>(hiZMipCount_);
    description.Format = DXGI_FORMAT_R32_FLOAT;
    description.SampleDesc.Count = 1;
    description.Flags = D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS;
    const auto heap = heapProperties(D3D12_HEAP_TYPE_DEFAULT);
    check(device->CreateCommittedResource(
              &heap, D3D12_HEAP_FLAG_NONE, &description,
              D3D12_RESOURCE_STATE_NON_PIXEL_SHADER_RESOURCE, nullptr, IID_PPV_ARGS(&hiZ_)),
          "Create Hi-Z pyramid");
    D3D12_DESCRIPTOR_HEAP_DESC heapDescription = {};
    heapDescription.Type = D3D12_DESCRIPTOR_HEAP_TYPE_CBV_SRV_UAV;
    heapDescription.NumDescriptors = 2 + hiZMipCount_;
    heapDescription.Flags = D3D12_DESCRIPTOR_HEAP_FLAG_SHADER_VISIBLE;
    check(device->CreateDescriptorHeap(&heapDescription, IID_PPV_ARGS(&descriptorHeap_)),
          "Create Hi-Z descriptor heap");
    D3D12_CPU_DESCRIPTOR_HANDLE cpu = descriptorHeap_->GetCPUDescriptorHandleForHeapStart();
    D3D12_SHADER_RESOURCE_VIEW_DESC depthSrv = {};
    depthSrv.Format = DXGI_FORMAT_R32_FLOAT;
    depthSrv.ViewDimension = D3D12_SRV_DIMENSION_TEXTURE2D;
    depthSrv.Shader4ComponentMapping = D3D12_DEFAULT_SHADER_4_COMPONENT_MAPPING;
    depthSrv.Texture2D.MipLevels = 1;
    device->CreateShaderResourceView(depth_.Get(), &depthSrv, cpu);
    cpu.ptr += descriptorSize_;
    D3D12_SHADER_RESOURCE_VIEW_DESC hiZSrv = depthSrv;
    hiZSrv.Texture2D.MipLevels = hiZMipCount_;
    device->CreateShaderResourceView(hiZ_.Get(), &hiZSrv, cpu);
    for (UINT mip = 0; mip < hiZMipCount_; ++mip) {
        cpu.ptr += descriptorSize_;
        D3D12_UNORDERED_ACCESS_VIEW_DESC uav = {};
        uav.Format = DXGI_FORMAT_R32_FLOAT;
        uav.ViewDimension = D3D12_UAV_DIMENSION_TEXTURE2D;
        uav.Texture2D.MipSlice = mip;
        device->CreateUnorderedAccessView(hiZ_.Get(), nullptr, &uav, cpu);
    }
    invalidateHistory();
}

void GpuVisibility::invalidateHistory() {
    historyValid_ = false;
}

D3D12_GPU_DESCRIPTOR_HANDLE GpuVisibility::gpuDescriptor(UINT index) const {
    auto handle = descriptorHeap_->GetGPUDescriptorHandleForHeapStart();
    handle.ptr += static_cast<SIZE_T>(index) * descriptorSize_;
    return handle;
}

void GpuVisibility::writeConstants(UINT slot, UINT index, const VisibilityConstants& constants) {
    writeBuffer(constants_[slot].Get(), index * 256, &constants, sizeof(constants));
}

void GpuVisibility::upload(
    UINT slot, UINT batch, const GpuObject* objects, UINT count, std::uint32_t overflow) {
    if (count > capacity_) throw std::invalid_argument("GPU visibility capacity exceeded");
    if (count > 0) writeBuffer(objects_[slot][batch].Get(), 0, objects, count * sizeof(GpuObject));
    slotOverflow_[slot] = batch == 0 ? overflow : slotOverflow_[slot] + overflow;
}

void GpuVisibility::setBatchRoots(
    ID3D12GraphicsCommandList* commandList, UINT slot, UINT batch, UINT constantIndex, bool late) {
    (void)late;
    commandList->SetComputeRootConstantBufferView(
        0, constants_[slot]->GetGPUVirtualAddress() + constantIndex * 256);
    commandList->SetComputeRootShaderResourceView(1, objects_[slot][batch]->GetGPUVirtualAddress());
    commandList->SetComputeRootUnorderedAccessView(2, visible_[slot][batch][0]->GetGPUVirtualAddress());
    commandList->SetComputeRootUnorderedAccessView(3, commands_[slot]->GetGPUVirtualAddress());
    commandList->SetComputeRootUnorderedAccessView(4, rejected_[slot][batch]->GetGPUVirtualAddress());
    commandList->SetComputeRootUnorderedAccessView(5, dispatchCommands_[slot]->GetGPUVirtualAddress());
    commandList->SetComputeRootDescriptorTable(6, gpuDescriptor(1));
    commandList->SetComputeRootUnorderedAccessView(7, visible_[slot][batch][1]->GetGPUVirtualAddress());
    commandList->SetComputeRootUnorderedAccessView(8, visible_[slot][batch][2]->GetGPUVirtualAddress());
    commandList->SetComputeRootUnorderedAccessView(9, lodHistory_[slot][batch]->GetGPUVirtualAddress());
}

void GpuVisibility::record(ID3D12GraphicsCommandList* commandList, const GpuVisibilityFrame& frame) {
    if (frame.slot >= kVisibilityFrameCount) throw std::invalid_argument("Invalid visibility frame slot");
    const UINT slot = frame.slot;
    if (slotSubmitted_[slot]) {
        transition(commandList, commands_[slot].Get(),
            D3D12_RESOURCE_STATE_INDIRECT_ARGUMENT | D3D12_RESOURCE_STATE_COPY_SOURCE,
            D3D12_RESOURCE_STATE_UNORDERED_ACCESS);
        transition(commandList, dispatchCommands_[slot].Get(),
            D3D12_RESOURCE_STATE_INDIRECT_ARGUMENT, D3D12_RESOURCE_STATE_UNORDERED_ACCESS);
        for (UINT batch = 0; batch < kVisibilityBatchCount; ++batch) {
            for (UINT representation = 0; representation < kRenderRepresentationCount; ++representation) {
                transition(commandList, visible_[slot][batch][representation].Get(),
                    D3D12_RESOURCE_STATE_VERTEX_AND_CONSTANT_BUFFER, D3D12_RESOURCE_STATE_UNORDERED_ACCESS);
            }
        }
    }

    VisibilityConstants constants = {};
    DirectX::XMStoreFloat4x4(&constants.viewProjection, frame.viewProjection);
    const FrustumPlanes frustum = extractFrustum(frame.viewProjection);
    std::copy(frustum.values.begin(), frustum.values.end(), constants.planes);
    constants.eye = frame.eye;
    constants.maximumDistance = frame.maximumDistance;
    constants.forward = frame.forward;
    constants.projectionScaleY = frame.projectionScaleY;
    constants.capacity = capacity_;
    constants.bodyIndexCount = frame.batches[0].indexCount;
    constants.bodyLod1IndexCount = frame.batches[0].lod1IndexCount;
    constants.bodyImpostorIndexCount = frame.batches[0].impostorIndexCount;
    constants.shipIndexCount = frame.batches[1].indexCount;
    constants.shipLod1IndexCount = frame.batches[1].lod1IndexCount;
    constants.shipImpostorIndexCount = frame.batches[1].impostorIndexCount;
    constants.width = frame.width;
    constants.height = frame.height;
    constants.occlusionEnabled = frame.occlusionEnabled && historyValid_ ? 1u : 0u;
    constants.hiZMipCount = std::max(hiZMipCount_, 1u);
    writeConstants(slot, 0, constants);

    ID3D12DescriptorHeap* heaps[] = {descriptorHeap_.Get()};
    commandList->SetDescriptorHeaps(1, heaps);
    commandList->SetComputeRootSignature(rootSignature_.Get());
    setBatchRoots(commandList, slot, 0, 0, false);
    commandList->SetPipelineState(resetPipeline_.Get());
    commandList->Dispatch(1, 1, 1);
    uavBarrier(commandList, commands_[slot].Get());
    uavBarrier(commandList, dispatchCommands_[slot].Get());

    for (UINT batch = 0; batch < kVisibilityBatchCount; ++batch) {
        const auto& source = frame.batches[batch];
        constants.objectCount = source.objectCount;
        constants.commandOffset = source.commandOffset;
        constants.rejectedCountOffset = 496 + batch * 4;
        constants.lodEnabled = frame.lodEnabled ? (lodHistoryValid_[slot][batch] ? 2u : 1u) : 0u;
        writeConstants(slot, batch + 1, constants);
        setBatchRoots(commandList, slot, batch, batch + 1, false);
        commandList->SetPipelineState(cullPipeline_.Get());
        if (source.objectCount > 0) {
            commandList->Dispatch((source.objectCount + 63) / 64, 1, 1);
            if (frame.lodEnabled) lodHistoryValid_[slot][batch] = true;
        }
    }
    uavBarrier(commandList, commands_[slot].Get());
    uavBarrier(commandList, dispatchCommands_[slot].Get());
    transition(commandList, commands_[slot].Get(),
        D3D12_RESOURCE_STATE_UNORDERED_ACCESS, D3D12_RESOURCE_STATE_INDIRECT_ARGUMENT);
    transition(commandList, dispatchCommands_[slot].Get(),
        D3D12_RESOURCE_STATE_UNORDERED_ACCESS, D3D12_RESOURCE_STATE_INDIRECT_ARGUMENT);
    for (UINT batch = 0; batch < kVisibilityBatchCount; ++batch) {
        uavBarrier(commandList, rejected_[slot][batch].Get());
        for (UINT representation = 0; representation < kRenderRepresentationCount; ++representation) {
            transition(commandList, visible_[slot][batch][representation].Get(),
                D3D12_RESOURCE_STATE_UNORDERED_ACCESS, D3D12_RESOURCE_STATE_VERTEX_AND_CONSTANT_BUFFER);
        }
    }
    slotSubmitted_[slot] = true;
}

void GpuVisibility::draw(
    ID3D12GraphicsCommandList* commandList, UINT slot, UINT batch, bool late, UINT representation) const {
    if (slot >= kVisibilityFrameCount || batch >= kVisibilityBatchCount ||
        representation >= kRenderRepresentationCount) return;
    const UINT offset = (late ? 192u : 0u) + batch * 96u + representation * 32u;
    commandList->ExecuteIndirect(commandSignature_.Get(), 1, commands_[slot].Get(), offset, nullptr, 0);
}

void GpuVisibility::recordBuildHiZ(ID3D12GraphicsCommandList* commandList, UINT slot) {
    if (!hiZ_ || !depth_ || slot >= kVisibilityFrameCount) return;
    transition(commandList, depth_.Get(), D3D12_RESOURCE_STATE_DEPTH_WRITE,
        D3D12_RESOURCE_STATE_NON_PIXEL_SHADER_RESOURCE);
    transition(commandList, hiZ_.Get(), D3D12_RESOURCE_STATE_NON_PIXEL_SHADER_RESOURCE,
        D3D12_RESOURCE_STATE_UNORDERED_ACCESS);
    ID3D12DescriptorHeap* heaps[] = {descriptorHeap_.Get()};
    commandList->SetDescriptorHeaps(1, heaps);
    struct HiZConstants {
        UINT width;
        UINT height;
        UINT sourceMip;
        UINT destinationMip;
        UINT padding[60];
    };
    static_assert(sizeof(HiZConstants) == 256, "Hi-Z constants must be 256 bytes");
    HiZConstants constants = {hiZWidth_, hiZHeight_, 0, 0, {}};
    writeBuffer(constants_[slot].Get(), 3 * 256, &constants, sizeof(constants));
    commandList->SetComputeRootSignature(hiZCopyRootSignature_.Get());
    commandList->SetPipelineState(hiZCopyPipeline_.Get());
    commandList->SetComputeRootConstantBufferView(0, constants_[slot]->GetGPUVirtualAddress() + 3 * 256);
    commandList->SetComputeRootDescriptorTable(1, gpuDescriptor(0));
    commandList->SetComputeRootDescriptorTable(2, gpuDescriptor(2));
    commandList->Dispatch((hiZWidth_ + 7) / 8, (hiZHeight_ + 7) / 8, 1);
    uavBarrier(commandList, hiZ_.Get());

    commandList->SetComputeRootSignature(hiZReduceRootSignature_.Get());
    commandList->SetPipelineState(hiZReducePipeline_.Get());
    UINT mipWidth = hiZWidth_;
    UINT mipHeight = hiZHeight_;
    for (UINT mip = 1; mip < hiZMipCount_; ++mip) {
        mipWidth = std::max(1u, mipWidth / 2);
        mipHeight = std::max(1u, mipHeight / 2);
        constants.width = mipWidth;
        constants.height = mipHeight;
        constants.sourceMip = mip - 1;
        constants.destinationMip = mip;
        const UINT constantIndex = 3 + mip;
        writeBuffer(constants_[slot].Get(), constantIndex * 256, &constants, sizeof(constants));
        commandList->SetComputeRootConstantBufferView(
            0, constants_[slot]->GetGPUVirtualAddress() + constantIndex * 256);
        commandList->SetComputeRootDescriptorTable(1, gpuDescriptor(2 + mip - 1));
        commandList->SetComputeRootDescriptorTable(2, gpuDescriptor(2 + mip));
        commandList->Dispatch((mipWidth + 7) / 8, (mipHeight + 7) / 8, 1);
        uavBarrier(commandList, hiZ_.Get());
    }
    transition(commandList, hiZ_.Get(), D3D12_RESOURCE_STATE_UNORDERED_ACCESS,
        D3D12_RESOURCE_STATE_NON_PIXEL_SHADER_RESOURCE);
    transition(commandList, depth_.Get(), D3D12_RESOURCE_STATE_NON_PIXEL_SHADER_RESOURCE,
        D3D12_RESOURCE_STATE_DEPTH_WRITE);
}

void GpuVisibility::recordLate(ID3D12GraphicsCommandList* commandList, const GpuVisibilityFrame& frame) {
    const UINT slot = frame.slot;
    VisibilityConstants constants = {};
    DirectX::XMStoreFloat4x4(&constants.viewProjection, frame.viewProjection);
    const FrustumPlanes frustum = extractFrustum(frame.viewProjection);
    std::copy(frustum.values.begin(), frustum.values.end(), constants.planes);
    constants.eye = frame.eye;
    constants.maximumDistance = frame.maximumDistance;
    constants.forward = frame.forward;
    constants.projectionScaleY = frame.projectionScaleY;
    constants.capacity = capacity_;
    constants.width = frame.width;
    constants.height = frame.height;
    constants.occlusionEnabled = 1;
    constants.latePass = 1;
    constants.hiZMipCount = std::max(hiZMipCount_, 1u);
    ID3D12DescriptorHeap* heaps[] = {descriptorHeap_.Get()};
    commandList->SetDescriptorHeaps(1, heaps);
    commandList->SetComputeRootSignature(rootSignature_.Get());
    commandList->SetPipelineState(cullPipeline_.Get());
    transition(commandList, commands_[slot].Get(),
        D3D12_RESOURCE_STATE_INDIRECT_ARGUMENT, D3D12_RESOURCE_STATE_UNORDERED_ACCESS);
    for (UINT batch = 0; batch < kVisibilityBatchCount; ++batch) {
        for (UINT representation = 0; representation < kRenderRepresentationCount; ++representation) {
            transition(commandList, visible_[slot][batch][representation].Get(),
                D3D12_RESOURCE_STATE_VERTEX_AND_CONSTANT_BUFFER, D3D12_RESOURCE_STATE_UNORDERED_ACCESS);
        }
    }
    for (UINT batch = 0; batch < kVisibilityBatchCount; ++batch) {
        constants.objectCount = capacity_;
        constants.commandOffset = 192 + batch * 96;
        constants.rejectedCountOffset = 496 + batch * 4;
        const UINT constantIndex = 20 + batch;
        writeConstants(slot, constantIndex, constants);
        setBatchRoots(commandList, slot, batch, constantIndex, true);
        if (frame.batches[batch].objectCount > 0) {
            commandList->ExecuteIndirect(
                dispatchSignature_.Get(), 1, dispatchCommands_[slot].Get(), batch * 32, nullptr, 0);
        }
    }
    uavBarrier(commandList, commands_[slot].Get());
    transition(commandList, commands_[slot].Get(),
        D3D12_RESOURCE_STATE_UNORDERED_ACCESS, D3D12_RESOURCE_STATE_INDIRECT_ARGUMENT);
    for (UINT batch = 0; batch < kVisibilityBatchCount; ++batch) {
        for (UINT representation = 0; representation < kRenderRepresentationCount; ++representation) {
            transition(commandList, visible_[slot][batch][representation].Get(),
                D3D12_RESOURCE_STATE_UNORDERED_ACCESS, D3D12_RESOURCE_STATE_VERTEX_AND_CONSTANT_BUFFER);
        }
    }
}

void GpuVisibility::copyCompleted(
    ID3D12GraphicsCommandList* commandList, UINT slot, bool occlusionActive) {
    transition(commandList, commands_[slot].Get(), D3D12_RESOURCE_STATE_INDIRECT_ARGUMENT,
        D3D12_RESOURCE_STATE_INDIRECT_ARGUMENT | D3D12_RESOURCE_STATE_COPY_SOURCE);
    commandList->CopyBufferRegion(readback_[slot].Get(), 0, commands_[slot].Get(), 0, kVisibilityCommandBytes);
    slotSerials_[slot] = ++submittedSerial_;
    historyValid_ = occlusionActive;
}

CompletedVisibility GpuVisibility::readCompleted(UINT slot) {
    CompletedVisibility result;
    if (slot >= kVisibilityFrameCount || slotSerials_[slot] == 0) return result;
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
    for (UINT late = 0; late < 2; ++late) {
        for (UINT batch = 0; batch < kVisibilityBatchCount; ++batch) {
            for (UINT representation = 0; representation < kRenderRepresentationCount; ++representation) {
                const UINT offset = late * 192 + batch * 96 + representation * 32;
                const UINT count = readUint(offset + 4);
                result.drawnInstances += count;
                result.drawnTriangles += static_cast<std::uint64_t>(count) * readUint(offset) / 3;
                if (representation == 0) result.lod0Instances += count;
                else if (representation == 1) result.lod1Instances += count;
                else result.impostorInstances += count;
            }
        }
    }
    result.frustumCulled = readUint(384) + readUint(388);
    result.distanceCulled = readUint(392) + readUint(396);
    result.lateRestored = readUint(408) + readUint(412);
    const UINT rejected = readUint(496) + readUint(500);
    result.occlusionCulled = rejected > result.lateRestored ? rejected - result.lateRestored : 0;
    result.overflow = slotOverflow_[slot];
    result.readbackAge = static_cast<std::uint32_t>(submittedSerial_ - completedSerial);
    result.valid = true;
    readback_[slot]->Unmap(0, nullptr);
    lastCompletedSerial_ = completedSerial;
    return result;
}
