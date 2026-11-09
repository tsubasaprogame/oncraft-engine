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
    std::uint32_t padding;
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

} // namespace

void MeshShaderRenderer::initialize(
    ID3D12Device* device,
    ID3D12GraphicsCommandList* commandList,
    const Mesh& mesh,
    const MeshletMesh& meshletMesh,
    MeshShaderMode::Value mode,
    bool hardwareSupported,
    std::vector<ComPtr<ID3D12Resource>>& staging) {
    supported_ = hardwareSupported;
    ready_ = false;
    meshletCount_ = meshletMesh.meshlets.size();
    groupCount_ = (meshletCount_ + 63) / 64;
    if (mode == MeshShaderMode::Off) {
        fallbackReason_ = "disabled";
        return;
    }
    if (!hardwareSupported) {
        fallbackReason_ = "unsupported";
        return;
    }
    if (meshletCount_ == 0 || meshletMesh.sourceTriangleCount == 0) {
        fallbackReason_ = "initialization_failed";
        return;
    }

    try {
        D3D12_ROOT_PARAMETER parameters[8] = {};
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
        D3D12_ROOT_SIGNATURE_DESC rootDescription = {};
        rootDescription.NumParameters = 8;
        rootDescription.pParameters = parameters;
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
            device, commandList, mesh.vertices.data(), mesh.vertices.size() * sizeof(MeshVertex), staging);
        std::vector<GpuMeshlet> gpuMeshlets(meshletMesh.meshlets.size());
        for (std::size_t index = 0; index < gpuMeshlets.size(); ++index) {
            const auto& source = meshletMesh.meshlets[index];
            gpuMeshlets[index] = {
                source.bounds.center, source.bounds.radius,
                source.bounds.coneApex, source.bounds.coneCutoff,
                source.bounds.coneAxis, source.vertexOffset,
                source.triangleOffset, source.vertexCount, source.triangleCount, 0};
        }
        meshlets_ = uploadBuffer(
            device, commandList, gpuMeshlets.data(), gpuMeshlets.size() * sizeof(GpuMeshlet), staging);
        vertexRemap_ = uploadBuffer(
            device, commandList, meshletMesh.vertices.data(),
            meshletMesh.vertices.size() * sizeof(std::uint32_t), staging);
        triangles_ = uploadBuffer(
            device, commandList, meshletMesh.triangles.data(),
            meshletMesh.triangles.size() * sizeof(std::uint32_t), staging);

        for (UINT slot = 0; slot < kFrameCount; ++slot) {
            constants_[slot] = createBuffer(
                device, D3D12_HEAP_TYPE_UPLOAD, 256, D3D12_RESOURCE_STATE_GENERIC_READ);
            commands_[slot] = createBuffer(
                device, D3D12_HEAP_TYPE_UPLOAD, sizeof(D3D12_DISPATCH_MESH_ARGUMENTS),
                D3D12_RESOURCE_STATE_GENERIC_READ);
            counters_[slot] = createBuffer(
                device, D3D12_HEAP_TYPE_DEFAULT, groupCount_ * sizeof(GroupCounters),
                D3D12_RESOURCE_STATE_UNORDERED_ACCESS, D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS);
            readback_[slot] = createBuffer(
                device, D3D12_HEAP_TYPE_READBACK, groupCount_ * sizeof(GroupCounters),
                D3D12_RESOURCE_STATE_COPY_DEST);
        }
        fallbackReason_.clear();
        ready_ = true;
    } catch (...) {
        ready_ = false;
        fallbackReason_ = "initialization_failed";
        throw;
    }
}

void MeshShaderRenderer::record(
    ID3D12GraphicsCommandList* commandList,
    UINT slot,
    ID3D12Resource* sceneConstants,
    ID3D12Resource* instanceBuffer,
    const DirectX::XMMATRIX& viewProjection,
    const DirectX::XMFLOAT3& eye) {
    if (!ready_ || slot >= kFrameCount) return;
    MeshletConstants constants = {};
    const FrustumPlanes frustum = extractFrustum(viewProjection);
    std::copy(frustum.values.begin(), frustum.values.end(), constants.planes);
    constants.eye = eye;
    constants.meshletCount = static_cast<std::uint32_t>(meshletCount_);
    writeBuffer(constants_[slot].Get(), &constants, sizeof(constants));
    const D3D12_DISPATCH_MESH_ARGUMENTS arguments = {static_cast<UINT>(groupCount_), 1, 1};
    writeBuffer(commands_[slot].Get(), &arguments, sizeof(arguments));

    commandList->SetPipelineState(pipeline_.Get());
    commandList->SetGraphicsRootSignature(rootSignature_.Get());
    commandList->SetGraphicsRootConstantBufferView(0, sceneConstants->GetGPUVirtualAddress());
    commandList->SetGraphicsRootConstantBufferView(1, constants_[slot]->GetGPUVirtualAddress());
    commandList->SetGraphicsRootShaderResourceView(2, sourceVertices_->GetGPUVirtualAddress());
    commandList->SetGraphicsRootShaderResourceView(3, meshlets_->GetGPUVirtualAddress());
    commandList->SetGraphicsRootShaderResourceView(4, vertexRemap_->GetGPUVirtualAddress());
    commandList->SetGraphicsRootShaderResourceView(5, triangles_->GetGPUVirtualAddress());
    commandList->SetGraphicsRootShaderResourceView(6, instanceBuffer->GetGPUVirtualAddress());
    commandList->SetGraphicsRootUnorderedAccessView(7, counters_[slot]->GetGPUVirtualAddress());
    meshCommandList_->ExecuteIndirect(commandSignature_.Get(), 1, commands_[slot].Get(), 0, nullptr, 0);

    D3D12_RESOURCE_BARRIER barrier = {};
    barrier.Type = D3D12_RESOURCE_BARRIER_TYPE_UAV;
    barrier.UAV.pResource = counters_[slot].Get();
    commandList->ResourceBarrier(1, &barrier);
    transition(commandList, counters_[slot].Get(),
        D3D12_RESOURCE_STATE_UNORDERED_ACCESS, D3D12_RESOURCE_STATE_COPY_SOURCE);
    commandList->CopyBufferRegion(
        readback_[slot].Get(), 0, counters_[slot].Get(), 0, groupCount_ * sizeof(GroupCounters));
    transition(commandList, counters_[slot].Get(),
        D3D12_RESOURCE_STATE_COPY_SOURCE, D3D12_RESOURCE_STATE_UNORDERED_ACCESS);
    slotSerials_[slot] = ++submittedSerial_;
}

CompletedMeshlets MeshShaderRenderer::readCompleted(UINT slot) {
    CompletedMeshlets result;
    if (slot >= kFrameCount || slotSerials_[slot] == 0 || slotSerials_[slot] == lastCompletedSerial_) {
        return result;
    }
    const UINT bytes = static_cast<UINT>(groupCount_ * sizeof(GroupCounters));
    const D3D12_RANGE readRange = {0, bytes};
    void* mapped = nullptr;
    check(readback_[slot]->Map(0, &readRange, &mapped), "Map(completed meshlets)");
    const auto* counters = static_cast<const GroupCounters*>(mapped);
    for (std::size_t group = 0; group < groupCount_; ++group) {
        result.tested += counters[group].tested;
        result.drawn += counters[group].drawn;
        result.triangles += counters[group].triangles;
    }
    readback_[slot]->Unmap(0, nullptr);
    result.readbackAge = static_cast<std::uint32_t>(submittedSerial_ - slotSerials_[slot]);
    result.valid = true;
    lastCompletedSerial_ = slotSerials_[slot];
    return result;
}
