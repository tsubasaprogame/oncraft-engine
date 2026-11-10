#include "dx/MeshShaderRenderer.h"

#include <algorithm>
#include <cstring>
#include <dxcapi.h>
#include <filesystem>
#include <stdexcept>
#include <string>
#include <vector>

#include "render/Visibility.h"

#pragma comment(lib, "dxcompiler.lib")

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
    description.Width = std::max<UINT64>(size, 1);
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
          "CreateCommittedResource(meshlet buffer)");
    return resource;
}

void writeBuffer(ID3D12Resource* resource, const void* data, SIZE_T size) {
    if (size == 0) return;
    void* mapped = nullptr;
    const D3D12_RANGE readRange = {0, 0};
    check(resource->Map(0, &readRange, &mapped), "Map(meshlet upload)");
    std::memcpy(mapped, data, size);
    resource->Unmap(0, nullptr);
}

ComPtr<ID3D12Resource> uploadBuffer(
    ID3D12Device* device,
    ID3D12GraphicsCommandList* commandList,
    const void* data,
    UINT64 bytes,
    std::vector<ComPtr<ID3D12Resource>>& staging) {
    auto destination = createBuffer(
        device, D3D12_HEAP_TYPE_DEFAULT, bytes, D3D12_RESOURCE_STATE_COPY_DEST);
    auto upload = createBuffer(device, D3D12_HEAP_TYPE_UPLOAD, bytes, D3D12_RESOURCE_STATE_GENERIC_READ);
    writeBuffer(upload.Get(), data, static_cast<SIZE_T>(bytes));
    commandList->CopyBufferRegion(destination.Get(), 0, upload.Get(), 0, bytes);
    D3D12_RESOURCE_BARRIER barrier = {};
    barrier.Type = D3D12_RESOURCE_BARRIER_TYPE_TRANSITION;
    barrier.Transition.pResource = destination.Get();
    barrier.Transition.Subresource = D3D12_RESOURCE_BARRIER_ALL_SUBRESOURCES;
    barrier.Transition.StateBefore = D3D12_RESOURCE_STATE_COPY_DEST;
    barrier.Transition.StateAfter = D3D12_RESOURCE_STATE_NON_PIXEL_SHADER_RESOURCE;
    commandList->ResourceBarrier(1, &barrier);
    staging.push_back(std::move(upload));
    return destination;
}

ComPtr<IDxcBlob> compileShader(
    IDxcCompiler3* compiler,
    IDxcUtils* utils,
    const wchar_t* entry,
    const wchar_t* target) {
    const std::filesystem::path source = std::filesystem::path("render-dx12/shaders") / "meshlet.hlsl";
    ComPtr<IDxcBlobEncoding> sourceBlob;
    check(utils->LoadFile(source.c_str(), nullptr, &sourceBlob), "DXC LoadFile(meshlet.hlsl)");
    DxcBuffer sourceBuffer = {};
    sourceBuffer.Ptr = sourceBlob->GetBufferPointer();
    sourceBuffer.Size = sourceBlob->GetBufferSize();
    sourceBuffer.Encoding = DXC_CP_ACP;
    std::vector<LPCWSTR> arguments = {
        source.c_str(), L"-E", entry, L"-T", target, L"-HV", L"2021",
#ifdef _DEBUG
        L"-Zi", L"-Od",
#else
        L"-O3",
#endif
    };
    ComPtr<IDxcResult> result;
    check(compiler->Compile(
              &sourceBuffer, arguments.data(), static_cast<UINT32>(arguments.size()),
              nullptr, IID_PPV_ARGS(&result)),
          "DXC Compile(meshlet.hlsl)");
    HRESULT status = E_FAIL;
    check(result->GetStatus(&status), "DXC GetStatus");
    if (FAILED(status)) {
        ComPtr<IDxcBlobEncoding> errors;
        std::string details = "no compiler diagnostics";
        if (SUCCEEDED(result->GetErrorBuffer(&errors)) && errors && errors->GetBufferSize() > 0) {
            details.assign(
                static_cast<const char*>(errors->GetBufferPointer()), errors->GetBufferSize());
        }
        throw std::runtime_error("Mesh shader compilation failed: " + details);
    }
    ComPtr<IDxcBlob> shader;
    check(result->GetResult(&shader), "DXC GetResult(meshlet.hlsl)");
    if (!shader || shader->GetBufferSize() == 0) {
        throw std::runtime_error("DXC returned an empty mesh shader");
    }
    return shader;
}

struct GpuMeshlet {
    DirectX::XMFLOAT3 center;
    float radius;
    DirectX::XMFLOAT3 coneApex;
    float coneCutoff;
    DirectX::XMFLOAT3 coneAxis;
    std::uint32_t vertexOffset;
    std::uint32_t triangleOffset;
    std::uint32_t vertexCount;
    std::uint32_t triangleCount;
    std::uint32_t representation;
};
static_assert(sizeof(GpuMeshlet) == 64, "GPU meshlet layout must match HLSL");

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

} // namespace

void MeshShaderRenderer::initialize(
    ID3D12Device* device,
    ID3D12GraphicsCommandList* commandList,
    const std::vector<MeshletLodInput>& inputs,
    MeshShaderMode::Value mode,
    bool hardwareSupported,
    std::vector<ComPtr<ID3D12Resource>>& staging) {
    supported_ = hardwareSupported;
    ready_ = false;
    lodHistoryValid_ = false;
    if (!inputs.empty() && inputs[0].meshlets) meshletCount_ = inputs[0].meshlets->meshlets.size();
    if (mode == MeshShaderMode::Off) {
        fallbackReason_ = "disabled";
        return;
    }
    if (!hardwareSupported) {
        fallbackReason_ = "unsupported";
        return;
    }
    if (inputs.size() != 3) {
        fallbackReason_ = "initialization_failed";
        return;
    }

    try {
        std::vector<MeshVertex> packedVertices;
        std::vector<GpuMeshlet> packedMeshlets;
        std::vector<std::uint32_t> packedRemap;
        std::vector<std::uint32_t> packedTriangles;
        for (const auto& input : inputs) {
            if (!input.mesh || !input.meshlets || input.representation >= 3 ||
                input.mesh->vertices.empty() || input.meshlets->meshlets.empty()) {
                throw std::invalid_argument("Meshlet LOD inputs must contain three non-empty representations");
            }
            const UINT representation = input.representation;
            firstMeshlets_[representation] = static_cast<UINT>(packedMeshlets.size());
            const auto vertexBase = static_cast<std::uint32_t>(packedVertices.size());
            const auto remapBase = static_cast<std::uint32_t>(packedRemap.size());
            const auto triangleBase = static_cast<std::uint32_t>(packedTriangles.size());
            packedVertices.insert(packedVertices.end(), input.mesh->vertices.begin(), input.mesh->vertices.end());
            for (const std::uint32_t index : input.meshlets->vertices) {
                packedRemap.push_back(vertexBase + index);
            }
            packedTriangles.insert(
                packedTriangles.end(), input.meshlets->triangles.begin(), input.meshlets->triangles.end());
            for (const auto& source : input.meshlets->meshlets) {
                packedMeshlets.push_back({
                    source.bounds.center, source.bounds.radius,
                    source.bounds.coneApex, source.bounds.coneCutoff,
                    source.bounds.coneAxis, source.vertexOffset + remapBase,
                    source.triangleOffset + triangleBase, source.vertexCount,
                    source.triangleCount, representation});
            }
            meshletCounts_[representation] = static_cast<UINT>(input.meshlets->meshlets.size());
        }
        meshletCount_ = meshletCounts_[0];
        totalMeshletCount_ = packedMeshlets.size();
        groupCount_ = (totalMeshletCount_ + 63) / 64;
        if (totalMeshletCount_ == 0 || groupCount_ == 0) {
            fallbackReason_ = "initialization_failed";
            return;
        }

        D3D12_ROOT_PARAMETER parameters[12] = {};
        parameters[0].ParameterType = D3D12_ROOT_PARAMETER_TYPE_CBV;
        parameters[0].Descriptor.ShaderRegister = 0;
        parameters[0].ShaderVisibility = D3D12_SHADER_VISIBILITY_ALL;
        parameters[1].ParameterType = D3D12_ROOT_PARAMETER_TYPE_CBV;
        parameters[1].Descriptor.ShaderRegister = 1;
        parameters[1].ShaderVisibility = D3D12_SHADER_VISIBILITY_ALL;
        for (UINT index = 0; index < 5; ++index) {
            parameters[2 + index].ParameterType = D3D12_ROOT_PARAMETER_TYPE_SRV;
            parameters[2 + index].Descriptor.ShaderRegister = index;
            parameters[2 + index].ShaderVisibility = D3D12_SHADER_VISIBILITY_ALL;
        }
        parameters[7].ParameterType = D3D12_ROOT_PARAMETER_TYPE_UAV;
        parameters[7].Descriptor.ShaderRegister = 0;
        parameters[7].ShaderVisibility = D3D12_SHADER_VISIBILITY_ALL;
        D3D12_DESCRIPTOR_RANGE hiZRange = {};
        hiZRange.RangeType = D3D12_DESCRIPTOR_RANGE_TYPE_SRV;
        hiZRange.NumDescriptors = 1;
        hiZRange.BaseShaderRegister = 5;
        hiZRange.OffsetInDescriptorsFromTableStart = 0;
        parameters[8].ParameterType = D3D12_ROOT_PARAMETER_TYPE_DESCRIPTOR_TABLE;
        parameters[8].DescriptorTable.NumDescriptorRanges = 1;
        parameters[8].DescriptorTable.pDescriptorRanges = &hiZRange;
        parameters[8].ShaderVisibility = D3D12_SHADER_VISIBILITY_ALL;
        for (UINT index = 9; index < 12; ++index) {
            parameters[index].ParameterType = D3D12_ROOT_PARAMETER_TYPE_UAV;
            parameters[index].Descriptor.ShaderRegister = index - 8;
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
        rootDescription.NumParameters = 12;
        rootDescription.pParameters = parameters;
        rootDescription.NumStaticSamplers = 1;
        rootDescription.pStaticSamplers = &sampler;
        ComPtr<ID3DBlob> serialized;
        ComPtr<ID3DBlob> rootErrors;
        check(D3D12SerializeRootSignature(
                  &rootDescription, D3D_ROOT_SIGNATURE_VERSION_1, &serialized, &rootErrors),
              "Serialize meshlet root signature");
        check(device->CreateRootSignature(
                  0, serialized->GetBufferPointer(), serialized->GetBufferSize(), IID_PPV_ARGS(&rootSignature_)),
              "Create meshlet root signature");

        ComPtr<IDxcUtils> utils;
        ComPtr<IDxcCompiler3> compiler;
        check(DxcCreateInstance(CLSID_DxcUtils, IID_PPV_ARGS(&utils)), "Create DXC utils");
        check(DxcCreateInstance(CLSID_DxcCompiler, IID_PPV_ARGS(&compiler)), "Create DXC compiler");
        const auto selection = compileShader(compiler.Get(), utils.Get(), L"CSMain", L"cs_6_5");
        const auto amplification = compileShader(compiler.Get(), utils.Get(), L"ASMain", L"as_6_5");
        const auto meshShader = compileShader(compiler.Get(), utils.Get(), L"MSMain", L"ms_6_5");
        const auto pixelShader = compileShader(compiler.Get(), utils.Get(), L"PSMain", L"ps_6_5");

        struct PipelineStateStream {
            alignas(8) D3D12_PIPELINE_STATE_SUBOBJECT_TYPE rootType = D3D12_PIPELINE_STATE_SUBOBJECT_TYPE_ROOT_SIGNATURE;
            ID3D12RootSignature* root = nullptr;
            alignas(8) D3D12_PIPELINE_STATE_SUBOBJECT_TYPE asType = D3D12_PIPELINE_STATE_SUBOBJECT_TYPE_AS;
            D3D12_SHADER_BYTECODE as = {};
            alignas(8) D3D12_PIPELINE_STATE_SUBOBJECT_TYPE msType = D3D12_PIPELINE_STATE_SUBOBJECT_TYPE_MS;
            D3D12_SHADER_BYTECODE ms = {};
            alignas(8) D3D12_PIPELINE_STATE_SUBOBJECT_TYPE psType = D3D12_PIPELINE_STATE_SUBOBJECT_TYPE_PS;
            D3D12_SHADER_BYTECODE ps = {};
            alignas(8) D3D12_PIPELINE_STATE_SUBOBJECT_TYPE blendType = D3D12_PIPELINE_STATE_SUBOBJECT_TYPE_BLEND;
            D3D12_BLEND_DESC blend = {};
            alignas(8) D3D12_PIPELINE_STATE_SUBOBJECT_TYPE sampleMaskType = D3D12_PIPELINE_STATE_SUBOBJECT_TYPE_SAMPLE_MASK;
            UINT sampleMask = UINT_MAX;
            alignas(8) D3D12_PIPELINE_STATE_SUBOBJECT_TYPE rasterizerType = D3D12_PIPELINE_STATE_SUBOBJECT_TYPE_RASTERIZER;
            D3D12_RASTERIZER_DESC rasterizer = {};
            alignas(8) D3D12_PIPELINE_STATE_SUBOBJECT_TYPE depthType = D3D12_PIPELINE_STATE_SUBOBJECT_TYPE_DEPTH_STENCIL;
            D3D12_DEPTH_STENCIL_DESC depth = {};
            alignas(8) D3D12_PIPELINE_STATE_SUBOBJECT_TYPE topologyType = D3D12_PIPELINE_STATE_SUBOBJECT_TYPE_PRIMITIVE_TOPOLOGY;
            D3D12_PRIMITIVE_TOPOLOGY_TYPE topology = D3D12_PRIMITIVE_TOPOLOGY_TYPE_TRIANGLE;
            alignas(8) D3D12_PIPELINE_STATE_SUBOBJECT_TYPE formatsType = D3D12_PIPELINE_STATE_SUBOBJECT_TYPE_RENDER_TARGET_FORMATS;
            D3D12_RT_FORMAT_ARRAY formats = {};
            alignas(8) D3D12_PIPELINE_STATE_SUBOBJECT_TYPE depthFormatType = D3D12_PIPELINE_STATE_SUBOBJECT_TYPE_DEPTH_STENCIL_FORMAT;
            DXGI_FORMAT depthFormat = DXGI_FORMAT_D32_FLOAT;
            alignas(8) D3D12_PIPELINE_STATE_SUBOBJECT_TYPE sampleType = D3D12_PIPELINE_STATE_SUBOBJECT_TYPE_SAMPLE_DESC;
            DXGI_SAMPLE_DESC sample = {1, 0};
        } stream;
        stream.root = rootSignature_.Get();
        stream.as = {amplification->GetBufferPointer(), amplification->GetBufferSize()};
        stream.ms = {meshShader->GetBufferPointer(), meshShader->GetBufferSize()};
        stream.ps = {pixelShader->GetBufferPointer(), pixelShader->GetBufferSize()};
        stream.blend.RenderTarget[0].RenderTargetWriteMask = D3D12_COLOR_WRITE_ENABLE_ALL;
        stream.rasterizer.FillMode = D3D12_FILL_MODE_SOLID;
        stream.rasterizer.CullMode = D3D12_CULL_MODE_BACK;
        stream.rasterizer.FrontCounterClockwise = FALSE;
        stream.rasterizer.DepthClipEnable = TRUE;
        stream.depth.DepthEnable = TRUE;
        stream.depth.DepthWriteMask = D3D12_DEPTH_WRITE_MASK_ALL;
        stream.depth.DepthFunc = D3D12_COMPARISON_FUNC_GREATER_EQUAL;
        stream.formats.NumRenderTargets = 1;
        stream.formats.RTFormats[0] = DXGI_FORMAT_R8G8B8A8_UNORM;
        D3D12_PIPELINE_STATE_STREAM_DESC streamDescription = {sizeof(stream), &stream};
        ComPtr<ID3D12Device2> device2;
        check(device->QueryInterface(IID_PPV_ARGS(&device2)), "Query ID3D12Device2");
        check(device2->CreatePipelineState(&streamDescription, IID_PPV_ARGS(&pipeline_)),
              "Create mesh shader pipeline");
        D3D12_COMPUTE_PIPELINE_STATE_DESC computeDescription = {};
        computeDescription.pRootSignature = rootSignature_.Get();
        computeDescription.CS = {selection->GetBufferPointer(), selection->GetBufferSize()};
        check(device->CreateComputePipelineState(&computeDescription, IID_PPV_ARGS(&selectionPipeline_)),
              "Create meshlet LOD selection pipeline");

        D3D12_INDIRECT_ARGUMENT_DESC argument = {};
        argument.Type = D3D12_INDIRECT_ARGUMENT_TYPE_DISPATCH_MESH;
        D3D12_COMMAND_SIGNATURE_DESC signatureDescription = {};
        signatureDescription.ByteStride = sizeof(D3D12_DISPATCH_MESH_ARGUMENTS);
        signatureDescription.NumArgumentDescs = 1;
        signatureDescription.pArgumentDescs = &argument;
        check(device->CreateCommandSignature(&signatureDescription, nullptr, IID_PPV_ARGS(&commandSignature_)),
              "Create DispatchMesh command signature");
        check(commandList->QueryInterface(IID_PPV_ARGS(&meshCommandList_)), "Query ID3D12GraphicsCommandList6");

        sourceVertices_ = uploadBuffer(
            device, commandList, packedVertices.data(), packedVertices.size() * sizeof(MeshVertex), staging);
        meshlets_ = uploadBuffer(
            device, commandList, packedMeshlets.data(), packedMeshlets.size() * sizeof(GpuMeshlet), staging);
        vertexRemap_ = uploadBuffer(
            device, commandList, packedRemap.data(), packedRemap.size() * sizeof(std::uint32_t), staging);
        triangles_ = uploadBuffer(
            device, commandList, packedTriangles.data(), packedTriangles.size() * sizeof(std::uint32_t), staging);
        lodHistory_ = createBuffer(
            device, D3D12_HEAP_TYPE_DEFAULT, sizeof(std::uint32_t),
            D3D12_RESOURCE_STATE_UNORDERED_ACCESS, D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS);

        const UINT counterBytes = static_cast<UINT>(groupCount_ * sizeof(GroupCounters));
        for (UINT slot = 0; slot < kFrameCount; ++slot) {
            for (UINT pass = 0; pass < kPassCount; ++pass) {
                constants_[slot][pass] = createBuffer(
                    device, D3D12_HEAP_TYPE_UPLOAD, 256, D3D12_RESOURCE_STATE_GENERIC_READ);
                commands_[slot][pass] = createBuffer(
                    device, D3D12_HEAP_TYPE_UPLOAD, sizeof(D3D12_DISPATCH_MESH_ARGUMENTS),
                    D3D12_RESOURCE_STATE_GENERIC_READ);
                counters_[slot][pass] = createBuffer(
                    device, D3D12_HEAP_TYPE_DEFAULT, counterBytes,
                    D3D12_RESOURCE_STATE_UNORDERED_ACCESS, D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS);
                const D3D12_DISPATCH_MESH_ARGUMENTS arguments = {static_cast<UINT>(groupCount_), 1, 1};
                writeBuffer(commands_[slot][pass].Get(), &arguments, sizeof(arguments));
            }
            selection_[slot] = createBuffer(
                device, D3D12_HEAP_TYPE_DEFAULT, 16,
                D3D12_RESOURCE_STATE_UNORDERED_ACCESS, D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS);
            rejected_[slot] = createBuffer(
                device, D3D12_HEAP_TYPE_DEFAULT, totalMeshletCount_ * sizeof(std::uint32_t),
                D3D12_RESOURCE_STATE_UNORDERED_ACCESS, D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS);
            readback_[slot] = createBuffer(
                device, D3D12_HEAP_TYPE_READBACK, counterBytes * kPassCount, D3D12_RESOURCE_STATE_COPY_DEST);
        }
        fallbackReason_.clear();
        ready_ = true;
    } catch (...) {
        ready_ = false;
        fallbackReason_ = "initialization_failed";
        throw;
    }
}

void MeshShaderRenderer::writeConstants(const MeshletFrame& frame, UINT pass) {
    MeshletConstants constants = {};
    const FrustumPlanes frustum = extractFrustum(frame.viewProjection);
    std::copy(frustum.values.begin(), frustum.values.end(), constants.planes);
    constants.eye = frame.eye;
    constants.projectionScaleY = frame.projectionScaleY;
    constants.forward = frame.forward;
    constants.width = std::max(frame.width, 1u);
    constants.height = std::max(frame.height, 1u);
    constants.lodEnabled = frame.lodEnabled ? 1u : 0u;
    constants.occlusionEnabled = frame.occlusionEnabled ? 1u : 0u;
    constants.latePass = pass;
    constants.hiZMipCount = std::max(frame.hiZMipCount, 1u);
    constants.historyValid = lodHistoryValid_ ? 1u : 0u;
    std::copy(firstMeshlets_.begin(), firstMeshlets_.end(), constants.firstMeshlets);
    std::copy(meshletCounts_.begin(), meshletCounts_.end(), constants.meshletCounts);
    writeBuffer(constants_[frame.slot][pass].Get(), &constants, sizeof(constants));
}

void MeshShaderRenderer::setComputeRoots(
    ID3D12GraphicsCommandList* commandList, const MeshletFrame& frame, UINT pass) {
    if (frame.hiZHeap) {
        ID3D12DescriptorHeap* heaps[] = {frame.hiZHeap};
        commandList->SetDescriptorHeaps(1, heaps);
    }
    commandList->SetComputeRootSignature(rootSignature_.Get());
    commandList->SetComputeRootConstantBufferView(0, frame.sceneConstants->GetGPUVirtualAddress());
    commandList->SetComputeRootConstantBufferView(1, constants_[frame.slot][pass]->GetGPUVirtualAddress());
    commandList->SetComputeRootShaderResourceView(2, sourceVertices_->GetGPUVirtualAddress());
    commandList->SetComputeRootShaderResourceView(3, meshlets_->GetGPUVirtualAddress());
    commandList->SetComputeRootShaderResourceView(4, vertexRemap_->GetGPUVirtualAddress());
    commandList->SetComputeRootShaderResourceView(5, triangles_->GetGPUVirtualAddress());
    commandList->SetComputeRootShaderResourceView(6, frame.instanceBuffer->GetGPUVirtualAddress());
    commandList->SetComputeRootUnorderedAccessView(7, counters_[frame.slot][pass]->GetGPUVirtualAddress());
    commandList->SetComputeRootDescriptorTable(8, frame.hiZDescriptor);
    commandList->SetComputeRootUnorderedAccessView(9, selection_[frame.slot]->GetGPUVirtualAddress());
    commandList->SetComputeRootUnorderedAccessView(10, lodHistory_->GetGPUVirtualAddress());
    commandList->SetComputeRootUnorderedAccessView(11, rejected_[frame.slot]->GetGPUVirtualAddress());
}

void MeshShaderRenderer::setGraphicsRoots(
    ID3D12GraphicsCommandList* commandList, const MeshletFrame& frame, UINT pass) {
    if (frame.hiZHeap) {
        ID3D12DescriptorHeap* heaps[] = {frame.hiZHeap};
        commandList->SetDescriptorHeaps(1, heaps);
    }
    commandList->SetGraphicsRootSignature(rootSignature_.Get());
    commandList->SetGraphicsRootConstantBufferView(0, frame.sceneConstants->GetGPUVirtualAddress());
    commandList->SetGraphicsRootConstantBufferView(1, constants_[frame.slot][pass]->GetGPUVirtualAddress());
    commandList->SetGraphicsRootShaderResourceView(2, sourceVertices_->GetGPUVirtualAddress());
    commandList->SetGraphicsRootShaderResourceView(3, meshlets_->GetGPUVirtualAddress());
    commandList->SetGraphicsRootShaderResourceView(4, vertexRemap_->GetGPUVirtualAddress());
    commandList->SetGraphicsRootShaderResourceView(5, triangles_->GetGPUVirtualAddress());
    commandList->SetGraphicsRootShaderResourceView(6, frame.instanceBuffer->GetGPUVirtualAddress());
    commandList->SetGraphicsRootUnorderedAccessView(7, counters_[frame.slot][pass]->GetGPUVirtualAddress());
    commandList->SetGraphicsRootDescriptorTable(8, frame.hiZDescriptor);
    commandList->SetGraphicsRootUnorderedAccessView(9, selection_[frame.slot]->GetGPUVirtualAddress());
    commandList->SetGraphicsRootUnorderedAccessView(10, lodHistory_->GetGPUVirtualAddress());
    commandList->SetGraphicsRootUnorderedAccessView(11, rejected_[frame.slot]->GetGPUVirtualAddress());
}

void MeshShaderRenderer::recordEarly(ID3D12GraphicsCommandList* commandList, const MeshletFrame& frame) {
    if (!ready_ || frame.slot >= kFrameCount) return;
    slotLateSubmitted_[frame.slot] = false;
    writeConstants(frame, 0);
    setComputeRoots(commandList, frame, 0);
    commandList->SetPipelineState(selectionPipeline_.Get());
    commandList->Dispatch(1, 1, 1);
    uavBarrier(commandList, selection_[frame.slot].Get());
    setGraphicsRoots(commandList, frame, 0);
    commandList->SetPipelineState(pipeline_.Get());
    meshCommandList_->ExecuteIndirect(
        commandSignature_.Get(), 1, commands_[frame.slot][0].Get(), 0, nullptr, 0);
    lodHistoryValid_ = true;
}

void MeshShaderRenderer::recordLate(ID3D12GraphicsCommandList* commandList, const MeshletFrame& frame) {
    if (!ready_ || frame.slot >= kFrameCount) return;
    writeConstants(frame, 1);
    setGraphicsRoots(commandList, frame, 1);
    uavBarrier(commandList, selection_[frame.slot].Get());
    uavBarrier(commandList, rejected_[frame.slot].Get());
    commandList->SetPipelineState(pipeline_.Get());
    meshCommandList_->ExecuteIndirect(
        commandSignature_.Get(), 1, commands_[frame.slot][1].Get(), 0, nullptr, 0);
    slotLateSubmitted_[frame.slot] = true;
}

void MeshShaderRenderer::copyCompleted(ID3D12GraphicsCommandList* commandList, UINT slot) {
    if (!ready_ || slot >= kFrameCount) return;
    const UINT bytes = static_cast<UINT>(groupCount_ * sizeof(GroupCounters));
    const UINT passes = slotLateSubmitted_[slot] ? 2u : 1u;
    for (UINT pass = 0; pass < passes; ++pass) {
        transition(commandList, counters_[slot][pass].Get(),
            D3D12_RESOURCE_STATE_UNORDERED_ACCESS, D3D12_RESOURCE_STATE_COPY_SOURCE);
        commandList->CopyBufferRegion(
            readback_[slot].Get(), pass * bytes, counters_[slot][pass].Get(), 0, bytes);
        transition(commandList, counters_[slot][pass].Get(),
            D3D12_RESOURCE_STATE_COPY_SOURCE, D3D12_RESOURCE_STATE_UNORDERED_ACCESS);
    }
    slotSerials_[slot] = ++submittedSerial_;
}

CompletedMeshlets MeshShaderRenderer::readCompleted(UINT slot) {
    CompletedMeshlets result;
    if (slot >= kFrameCount || slotSerials_[slot] == 0 || slotSerials_[slot] == lastCompletedSerial_) {
        return result;
    }
    const UINT bytes = static_cast<UINT>(groupCount_ * sizeof(GroupCounters));
    const UINT totalBytes = bytes * kPassCount;
    const D3D12_RANGE readRange = {0, totalBytes};
    void* mapped = nullptr;
    check(readback_[slot]->Map(0, &readRange, &mapped), "Map(completed meshlets)");
    const auto* counters = static_cast<const GroupCounters*>(mapped);
    const UINT passes = slotLateSubmitted_[slot] ? 2u : 1u;
    for (UINT pass = 0; pass < passes; ++pass) {
        for (std::size_t group = 0; group < groupCount_; ++group) {
            const auto& source = counters[pass * groupCount_ + group];
            if (pass == 0) {
                result.tested += source.tested;
                result.earlyDrawn += source.drawn;
                result.occluded += source.occluded;
                if (group == 0) result.representation = source.representation;
            } else {
                result.lateDrawn += source.drawn;
            }
            result.drawn += source.drawn;
            result.triangles += source.triangles;
        }
    }
    readback_[slot]->Unmap(0, nullptr);
    result.readbackAge = static_cast<std::uint32_t>(submittedSerial_ - slotSerials_[slot]);
    result.valid = true;
    lastCompletedSerial_ = slotSerials_[slot];
    return result;
}
