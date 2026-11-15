#include "dx/Renderer.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <d3d12.h>
#include <d3dcompiler.h>
#include <dxgi1_5.h>
#include <filesystem>
#include <stdexcept>
#include <string>
#include <vector>
#include <wrl.h>

#include "dx/GpuProfiler.h"
#include "dx/GpuVisibility.h"
#include "dx/OverlayRenderer.h"
#include "presentation/LocationPresentation.h"
#include "render/InstanceData.h"
#include "render/Visibility.h"
#include "scene/MeshFactory.h"
#include "scene/SceneOrigin.h"

#pragma comment(lib, "d3d12.lib")
#pragma comment(lib, "dxgi.lib")
#pragma comment(lib, "dxguid.lib")
#pragma comment(lib, "d3dcompiler.lib")

namespace {

std::string utf8FromWide(const wchar_t* text) {
    if (!text || !*text) return {};
    const int size = WideCharToMultiByte(CP_UTF8, 0, text, -1, nullptr, 0, nullptr, nullptr);
    if (size <= 1) return {};
    std::string out(static_cast<std::size_t>(size - 1), '\0');
    WideCharToMultiByte(CP_UTF8, 0, text, -1, out.data(), size, nullptr, nullptr);
    return out;
}

std::string formatDriverVersion(const LARGE_INTEGER& version) {
    const auto value = static_cast<unsigned long long>(version.QuadPart);
    char buffer[64] = {};
    std::snprintf(buffer, sizeof(buffer), "%u.%u.%u.%u",
                  static_cast<unsigned>((value >> 48) & 0xFFFF),
                  static_cast<unsigned>((value >> 32) & 0xFFFF),
                  static_cast<unsigned>((value >> 16) & 0xFFFF),
                  static_cast<unsigned>(value & 0xFFFF));
    return buffer;
}

std::string formatLuid(const LUID& luid) {
    char buffer[40] = {};
    std::snprintf(buffer, sizeof(buffer), "luid-%08X-%08X",
                  static_cast<unsigned>(luid.HighPart),
                  static_cast<unsigned>(luid.LowPart));
    return buffer;
}

using Microsoft::WRL::ComPtr;
using DirectX::XMFLOAT3;
using DirectX::XMFLOAT4X4;
using DirectX::XMMATRIX;

constexpr UINT kFrameCount = 2;
constexpr UINT kMaxInstances = 4096;
constexpr FLOAT kClearColor[4] = {0.015f, 0.025f, 0.055f, 1.0f};
constexpr FLOAT kFacilityClearColor[4] = {0.003f, 0.004f, 0.008f, 1.0f};

void check(HRESULT result, const char* operation) {
    if (FAILED(result)) {
        throw std::runtime_error(std::string(operation) + " failed with HRESULT " + std::to_string(result));
    }
}

D3D12_HEAP_PROPERTIES heapProperties(D3D12_HEAP_TYPE type) {
    D3D12_HEAP_PROPERTIES properties = {};
    properties.Type = type;
    properties.CPUPageProperty = D3D12_CPU_PAGE_PROPERTY_UNKNOWN;
    properties.MemoryPoolPreference = D3D12_MEMORY_POOL_UNKNOWN;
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
              &heap,
              D3D12_HEAP_FLAG_NONE,
              &description,
              state,
              nullptr,
              IID_PPV_ARGS(&resource)),
          "CreateCommittedResource(buffer)");
    return resource;
}

void writeBuffer(ID3D12Resource* resource, const void* data, SIZE_T size) {
    void* mapped = nullptr;
    const D3D12_RANGE readRange = {0, 0};
    check(resource->Map(0, &readRange, &mapped), "Map(upload buffer)");
    std::memcpy(mapped, data, size);
    resource->Unmap(0, nullptr);
}

struct SceneConstants {
    XMFLOAT4X4 viewProjection;
    XMFLOAT3 lightDirection;
    float padding = 0;
    XMFLOAT3 cameraRight;
    float cameraRightPadding = 0;
    XMFLOAT3 cameraUp;
    float cameraUpPadding = 0;
};

struct GpuMesh {
    ComPtr<ID3D12Resource> vertices;
    ComPtr<ID3D12Resource> indices;
    D3D12_VERTEX_BUFFER_VIEW vertexView = {};
    D3D12_INDEX_BUFFER_VIEW indexView = {};
    UINT indexCount = 0;
};

GpuMesh uploadMesh(
    ID3D12Device* device,
    ID3D12GraphicsCommandList* commandList,
    const Mesh& mesh,
    std::vector<ComPtr<ID3D12Resource>>& staging) {
    GpuMesh gpu;
    const UINT64 vertexBytes = mesh.vertices.size() * sizeof(MeshVertex);
    const UINT64 indexBytes = mesh.indices.size() * sizeof(std::uint32_t);
    gpu.vertices = createBuffer(device, D3D12_HEAP_TYPE_DEFAULT, vertexBytes, D3D12_RESOURCE_STATE_COPY_DEST);
    gpu.indices = createBuffer(device, D3D12_HEAP_TYPE_DEFAULT, indexBytes, D3D12_RESOURCE_STATE_COPY_DEST);
    auto vertexStaging = createBuffer(
        device, D3D12_HEAP_TYPE_UPLOAD, vertexBytes, D3D12_RESOURCE_STATE_GENERIC_READ);
    auto indexStaging = createBuffer(
        device, D3D12_HEAP_TYPE_UPLOAD, indexBytes, D3D12_RESOURCE_STATE_GENERIC_READ);
    writeBuffer(vertexStaging.Get(), mesh.vertices.data(), static_cast<SIZE_T>(vertexBytes));
    writeBuffer(indexStaging.Get(), mesh.indices.data(), static_cast<SIZE_T>(indexBytes));
    commandList->CopyBufferRegion(gpu.vertices.Get(), 0, vertexStaging.Get(), 0, vertexBytes);
    commandList->CopyBufferRegion(gpu.indices.Get(), 0, indexStaging.Get(), 0, indexBytes);

    D3D12_RESOURCE_BARRIER barriers[2] = {};
    ID3D12Resource* resources[] = {gpu.vertices.Get(), gpu.indices.Get()};
    for (UINT index = 0; index < 2; ++index) {
        barriers[index].Type = D3D12_RESOURCE_BARRIER_TYPE_TRANSITION;
        barriers[index].Transition.pResource = resources[index];
        barriers[index].Transition.Subresource = D3D12_RESOURCE_BARRIER_ALL_SUBRESOURCES;
        barriers[index].Transition.StateBefore = D3D12_RESOURCE_STATE_COPY_DEST;
        barriers[index].Transition.StateAfter = D3D12_RESOURCE_STATE_GENERIC_READ;
    }
    commandList->ResourceBarrier(2, barriers);
    staging.push_back(std::move(vertexStaging));
    staging.push_back(std::move(indexStaging));

    gpu.vertexView.BufferLocation = gpu.vertices->GetGPUVirtualAddress();
    gpu.vertexView.StrideInBytes = sizeof(MeshVertex);
    gpu.vertexView.SizeInBytes = static_cast<UINT>(vertexBytes);
    gpu.indexView.BufferLocation = gpu.indices->GetGPUVirtualAddress();
    gpu.indexView.Format = DXGI_FORMAT_R32_UINT;
    gpu.indexView.SizeInBytes = static_cast<UINT>(indexBytes);
    gpu.indexCount = static_cast<UINT>(mesh.indices.size());
    return gpu;
}

ComPtr<ID3DBlob> compileShader(
    const char* entry, const char* target, const char* sourceName = "instanced.hlsl") {
    namespace fs = std::filesystem;
    const fs::path source = fs::path("render-dx12/shaders") / sourceName;
    const fs::path outputDirectory = fs::path("render-dx12/build/shaders");
    fs::create_directories(outputDirectory);
    const fs::path cached = outputDirectory / (std::string(entry) + ".cso");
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
        source.c_str(), nullptr, nullptr, entry, target, flags, 0, &blob, &errors);
    if (FAILED(result)) {
        const std::string details = errors
            ? std::string(static_cast<const char*>(errors->GetBufferPointer()), errors->GetBufferSize())
            : std::string("no compiler diagnostics");
        throw std::runtime_error("Shader compilation failed: " + details);
    }
    check(D3DWriteBlobToFile(blob.Get(), cached.c_str(), TRUE), "D3DWriteBlobToFile");
    return blob;
}

} // namespace

struct Renderer::Impl {
    HWND window = nullptr;
    int width = 1280;
    int height = 720;
    UINT frameIndex = 0;
    UINT rtvDescriptorSize = 0;
    UINT64 nextFenceValue = 1;
    UINT64 frameFenceValues[kFrameCount] = {};
    HANDLE fenceEvent = nullptr;

    ComPtr<ID3D12Device> device;
    ComPtr<ID3D12CommandQueue> queue;
    ComPtr<IDXGISwapChain3> swapChain;
    UINT swapChainFlags = 0;
    bool allowTearing = false;
    std::string adapterName = "unknown";
    std::string driverVersion;
    std::string deviceUuid;
    ComPtr<ID3D12DescriptorHeap> rtvHeap;
    ComPtr<ID3D12DescriptorHeap> dsvHeap;
    ComPtr<ID3D12Resource> backBuffers[kFrameCount];
    ComPtr<ID3D12Resource> depthBuffer;
    ComPtr<ID3D12CommandAllocator> allocators[kFrameCount];
    ComPtr<ID3D12GraphicsCommandList> commandList;
    ComPtr<ID3D12Fence> fence;
    ComPtr<ID3D12RootSignature> rootSignature;
    ComPtr<ID3D12PipelineState> pipeline;
    ComPtr<ID3D12PipelineState> gpuPipeline;
    ComPtr<ID3D12PipelineState> impostorPipeline;
    ComPtr<ID3D12Resource> constantBuffers[kFrameCount];
    ComPtr<ID3D12Resource> bodyInstanceBuffers[kFrameCount];
    ComPtr<ID3D12Resource> shipInstanceBuffers[kFrameCount];
    GpuMesh sphere;
    GpuMesh planet100K;
    GpuMesh sphereLod;
    GpuMesh ship;
    GpuMesh shipLod;
    GpuMesh impostorQuad;
    SkyRenderer sky;
    OverlayRenderer overlay;
    GpuVisibility visibility;
    MeshShaderRenderer meshShaders;
    GpuProfiler profiler;
    GpuProfileSample completedProfile;
    RenderCapabilities capabilities{true, true, false, false};
    PipelineMode requestedPipeline = PipelineMode::Auto;
    MeshShaderMode::Value meshShaderMode = MeshShaderMode::Auto;
    bool gpuOcclusionRequested = false;
    bool gpuLodRequested = false;
    bool currentMeshShaders = false;
    std::string meshInitializationError;
    CompletedVisibility completedVisibility;
    CompletedMeshlets completedMeshlets;
    std::vector<InstanceData> bodies;
    std::vector<InstanceData> ships;
    std::vector<GpuObject> gpuBodies;
    std::vector<GpuObject> gpuShips;
    std::vector<PrioritizedObject> bodyPriority;
    std::vector<PrioritizedObject> shipPriority;
    std::vector<std::size_t> bodySources;
    std::vector<std::size_t> shipSources;
    std::vector<BoundingSphere> bodyBounds;
    std::vector<BoundingSphere> shipBounds;
    PipelineMode currentPipeline = PipelineMode::Legacy;
    bool hasCameraHistory = false;
    XMFLOAT3 previousEye = {};
    std::string previousSystemId;

    void waitForGpu() {
        if (!queue || !fence || !fenceEvent) return;
        const UINT64 value = nextFenceValue++;
        check(queue->Signal(fence.Get(), value), "Fence Signal");
        if (fence->GetCompletedValue() < value) {
            check(fence->SetEventOnCompletion(value, fenceEvent), "SetEventOnCompletion");
            WaitForSingleObject(fenceEvent, INFINITE);
        }
    }

    void waitForFrameSlot(UINT slot) {
        const UINT64 value = frameFenceValues[slot];
        if (value == 0 || fence->GetCompletedValue() >= value) return;
        check(fence->SetEventOnCompletion(value, fenceEvent), "SetEventOnCompletion(frame slot)");
        WaitForSingleObject(fenceEvent, INFINITE);
    }

    void signalFrameSlot(UINT slot) {
        const UINT64 value = nextFenceValue++;
        check(queue->Signal(fence.Get(), value), "Fence Signal(frame slot)");
        frameFenceValues[slot] = value;
    }

    void createRenderTargets() {
        D3D12_CPU_DESCRIPTOR_HANDLE rtv = rtvHeap->GetCPUDescriptorHandleForHeapStart();
        for (UINT index = 0; index < kFrameCount; ++index) {
            check(swapChain->GetBuffer(index, IID_PPV_ARGS(&backBuffers[index])), "SwapChain GetBuffer");
            device->CreateRenderTargetView(backBuffers[index].Get(), nullptr, rtv);
            rtv.ptr += rtvDescriptorSize;
        }

        D3D12_RESOURCE_DESC depth = {};
        depth.Dimension = D3D12_RESOURCE_DIMENSION_TEXTURE2D;
        depth.Width = static_cast<UINT64>(width);
        depth.Height = static_cast<UINT>(height);
        depth.DepthOrArraySize = 1;
        depth.MipLevels = 1;
        depth.Format = DXGI_FORMAT_R32_TYPELESS;
        depth.SampleDesc.Count = 1;
        depth.Flags = D3D12_RESOURCE_FLAG_ALLOW_DEPTH_STENCIL;
        D3D12_CLEAR_VALUE clear = {};
        clear.Format = DXGI_FORMAT_D32_FLOAT;
        clear.DepthStencil.Depth = 1.0f;
        const auto heap = heapProperties(D3D12_HEAP_TYPE_DEFAULT);
        check(device->CreateCommittedResource(
                  &heap,
                  D3D12_HEAP_FLAG_NONE,
                  &depth,
                  D3D12_RESOURCE_STATE_DEPTH_WRITE,
                  &clear,
                  IID_PPV_ARGS(&depthBuffer)),
              "Create depth buffer");
        D3D12_DEPTH_STENCIL_VIEW_DESC depthView = {};
        depthView.Format = DXGI_FORMAT_D32_FLOAT;
        depthView.ViewDimension = D3D12_DSV_DIMENSION_TEXTURE2D;
        device->CreateDepthStencilView(depthBuffer.Get(), &depthView, dsvHeap->GetCPUDescriptorHandleForHeapStart());
    }

    void initializePipeline() {
        D3D12_ROOT_PARAMETER parameter = {};
        parameter.ParameterType = D3D12_ROOT_PARAMETER_TYPE_CBV;
        parameter.ShaderVisibility = D3D12_SHADER_VISIBILITY_ALL;
        parameter.Descriptor.ShaderRegister = 0;
        D3D12_ROOT_SIGNATURE_DESC rootDescription = {};
        rootDescription.NumParameters = 1;
        rootDescription.pParameters = &parameter;
        rootDescription.Flags = D3D12_ROOT_SIGNATURE_FLAG_ALLOW_INPUT_ASSEMBLER_INPUT_LAYOUT;
        ComPtr<ID3DBlob> serialized;
        ComPtr<ID3DBlob> errors;
        check(D3D12SerializeRootSignature(&rootDescription, D3D_ROOT_SIGNATURE_VERSION_1, &serialized, &errors),
              "Serialize root signature");
        check(device->CreateRootSignature(
                  0, serialized->GetBufferPointer(), serialized->GetBufferSize(), IID_PPV_ARGS(&rootSignature)),
              "Create root signature");

        const ComPtr<ID3DBlob> vertexShader = compileShader("VSMain", "vs_5_0");
        const ComPtr<ID3DBlob> pixelShader = compileShader("PSMain", "ps_5_0");

        std::array<D3D12_INPUT_ELEMENT_DESC, 10> input = {};
        input[0] = {"POSITION", 0, DXGI_FORMAT_R32G32B32_FLOAT, 0, 0,
                    D3D12_INPUT_CLASSIFICATION_PER_VERTEX_DATA, 0};
        input[1] = {"NORMAL", 0, DXGI_FORMAT_R32G32B32_FLOAT, 0, 12,
                    D3D12_INPUT_CLASSIFICATION_PER_VERTEX_DATA, 0};
        for (UINT row = 0; row < 4; ++row) {
            input[2 + row] = {"TEXCOORD", row, DXGI_FORMAT_R32G32B32A32_FLOAT, 1, row * 16,
                              D3D12_INPUT_CLASSIFICATION_PER_INSTANCE_DATA, 1};
        }
        for (UINT row = 0; row < 3; ++row) {
            input[6 + row] = {"TEXCOORD", 4 + row, DXGI_FORMAT_R32G32B32_FLOAT, 1, 64 + row * 16,
                              D3D12_INPUT_CLASSIFICATION_PER_INSTANCE_DATA, 1};
        }
        input[9] = {"COLOR", 0, DXGI_FORMAT_R32G32B32_FLOAT, 1, 112,
                    D3D12_INPUT_CLASSIFICATION_PER_INSTANCE_DATA, 1};

        D3D12_GRAPHICS_PIPELINE_STATE_DESC description = {};
        description.pRootSignature = rootSignature.Get();
        description.VS = {vertexShader->GetBufferPointer(), vertexShader->GetBufferSize()};
        description.PS = {pixelShader->GetBufferPointer(), pixelShader->GetBufferSize()};
        description.InputLayout = {input.data(), static_cast<UINT>(input.size())};
        description.PrimitiveTopologyType = D3D12_PRIMITIVE_TOPOLOGY_TYPE_TRIANGLE;
        description.RTVFormats[0] = DXGI_FORMAT_R8G8B8A8_UNORM;
        description.NumRenderTargets = 1;
        description.DSVFormat = DXGI_FORMAT_D32_FLOAT;
        description.SampleDesc.Count = 1;
        description.SampleMask = UINT_MAX;
        description.BlendState.RenderTarget[0].RenderTargetWriteMask = D3D12_COLOR_WRITE_ENABLE_ALL;
        description.RasterizerState.FillMode = D3D12_FILL_MODE_SOLID;
        description.RasterizerState.CullMode = D3D12_CULL_MODE_BACK;
        // Match the outward-facing sphere/ship triangles with the top-left D3D viewport.
        description.RasterizerState.FrontCounterClockwise = FALSE;
        description.RasterizerState.DepthClipEnable = TRUE;
        description.DepthStencilState.DepthEnable = TRUE;
        description.DepthStencilState.DepthWriteMask = D3D12_DEPTH_WRITE_MASK_ALL;
        description.DepthStencilState.DepthFunc = D3D12_COMPARISON_FUNC_LESS_EQUAL;
        check(device->CreateGraphicsPipelineState(&description, IID_PPV_ARGS(&pipeline)),
              "Create graphics pipeline");
        description.DepthStencilState.DepthFunc = D3D12_COMPARISON_FUNC_GREATER_EQUAL;
        check(device->CreateGraphicsPipelineState(&description, IID_PPV_ARGS(&gpuPipeline)),
              "Create reversed-Z graphics pipeline");
        const ComPtr<ID3DBlob> impostorVertex = compileShader("VSImpostor", "vs_5_0", "impostor.hlsl");
        const ComPtr<ID3DBlob> impostorPixel = compileShader("PSImpostor", "ps_5_0", "impostor.hlsl");
        description.VS = {impostorVertex->GetBufferPointer(), impostorVertex->GetBufferSize()};
        description.PS = {impostorPixel->GetBufferPointer(), impostorPixel->GetBufferSize()};
        description.RasterizerState.CullMode = D3D12_CULL_MODE_NONE;
        check(device->CreateGraphicsPipelineState(&description, IID_PPV_ARGS(&impostorPipeline)),
              "Create reversed-Z impostor pipeline");
    }

    void initialize(
        HWND hwnd,
        int initialWidth,
        int initialHeight,
        const SkyOptions& skyOptions,
        PipelineMode pipelineMode,
        bool gpuOcclusion,
        bool gpuLod,
        MeshShaderMode::Value requestedMeshShaders,
        bool forceWarp) {
        window = hwnd;
        width = std::max(initialWidth, 1);
        height = std::max(initialHeight, 1);
        requestedPipeline = pipelineMode;
        meshShaderMode = requestedMeshShaders;
        gpuOcclusionRequested = gpuOcclusion;
        gpuLodRequested = gpuLod;
#ifdef _DEBUG
        ComPtr<ID3D12Debug> debug;
        if (SUCCEEDED(D3D12GetDebugInterface(IID_PPV_ARGS(&debug)))) debug->EnableDebugLayer();
#endif
        UINT factoryFlags = 0;
#ifdef _DEBUG
        factoryFlags |= DXGI_CREATE_FACTORY_DEBUG;
#endif
        ComPtr<IDXGIFactory4> factory;
        HRESULT factoryResult = CreateDXGIFactory2(factoryFlags, IID_PPV_ARGS(&factory));
        if (FAILED(factoryResult) && factoryFlags != 0) {
            // The DXGI debug layer is an optional Windows component and is
            // absent in a clean Windows Sandbox. Fall back to a normal factory
            // instead of failing the whole client.
            factoryFlags = 0;
            factoryResult = CreateDXGIFactory2(factoryFlags, IID_PPV_ARGS(&factory));
        }
        check(factoryResult, "Create DXGI factory");
        ComPtr<IDXGIFactory5> factory5;
        BOOL tearingSupported = FALSE;
        if (SUCCEEDED(factory.As(&factory5)) &&
            SUCCEEDED(factory5->CheckFeatureSupport(
                DXGI_FEATURE_PRESENT_ALLOW_TEARING, &tearingSupported, sizeof(tearingSupported))) &&
            tearingSupported) {
            allowTearing = true;
            swapChainFlags = DXGI_SWAP_CHAIN_FLAG_ALLOW_TEARING;
        }
        if (forceWarp) {
            ComPtr<IDXGIAdapter1> warpAdapter;
            check(factory->EnumWarpAdapter(IID_PPV_ARGS(&warpAdapter)), "Enumerate WARP adapter");
            check(D3D12CreateDevice(warpAdapter.Get(), D3D_FEATURE_LEVEL_11_0, IID_PPV_ARGS(&device)),
                  "Create WARP D3D12 device");
        } else {
            check(D3D12CreateDevice(nullptr, D3D_FEATURE_LEVEL_11_0, IID_PPV_ARGS(&device)),
                  "Create D3D12 device");
        }
        {
            // Benchmark metadata: the adapter behind the device, its UMD
            // version and a stable LUID for cross-run comparison. Asking the
            // factory by LUID is more reliable than IDXGIDevice::GetAdapter
            // for an explicitly created WARP device.
            ComPtr<IDXGIAdapter1> adapter;
            const LUID luid = device->GetAdapterLuid();
            HRESULT enumerated = factory->EnumAdapterByLuid(luid, IID_PPV_ARGS(&adapter));
            if (FAILED(enumerated)) {
                ComPtr<IDXGIDevice> dxgiDevice;
                if (SUCCEEDED(device.As(&dxgiDevice))) {
                    ComPtr<IDXGIAdapter> baseAdapter;
                    if (SUCCEEDED(dxgiDevice->GetAdapter(&baseAdapter))) {
                        baseAdapter.As(&adapter);
                    }
                }
            }
            if (adapter) {
                DXGI_ADAPTER_DESC1 description = {};
                if (SUCCEEDED(adapter->GetDesc1(&description))) {
                    adapterName = utf8FromWide(description.Description);
                    deviceUuid = formatLuid(description.AdapterLuid);
                }
                LARGE_INTEGER umdVersion = {};
                if (SUCCEEDED(adapter->CheckInterfaceSupport(
                        __uuidof(IDXGIDevice), &umdVersion))) {
                    driverVersion = formatDriverVersion(umdVersion);
                }
            }
            if (adapterName.empty() || adapterName == "unknown") {
                std::fprintf(stderr, "ADAPTER: enum=0x%08lX luid=%08X-%08X\n",
                             static_cast<unsigned long>(enumerated),
                             static_cast<unsigned>(luid.HighPart),
                             static_cast<unsigned>(luid.LowPart));
            }
        }
        D3D12_FEATURE_DATA_D3D12_OPTIONS7 options7 = {};
        capabilities.meshShaders = SUCCEEDED(device->CheckFeatureSupport(
            D3D12_FEATURE_D3D12_OPTIONS7, &options7, sizeof(options7))) &&
            options7.MeshShaderTier >= D3D12_MESH_SHADER_TIER_1;

        D3D12_COMMAND_QUEUE_DESC queueDescription = {};
        queueDescription.Type = D3D12_COMMAND_LIST_TYPE_DIRECT;
        check(device->CreateCommandQueue(&queueDescription, IID_PPV_ARGS(&queue)), "Create command queue");

        DXGI_SWAP_CHAIN_DESC1 swapDescription = {};
        swapDescription.Width = static_cast<UINT>(width);
        swapDescription.Height = static_cast<UINT>(height);
        swapDescription.Format = DXGI_FORMAT_R8G8B8A8_UNORM;
        swapDescription.SampleDesc.Count = 1;
        swapDescription.BufferUsage = DXGI_USAGE_RENDER_TARGET_OUTPUT;
        swapDescription.BufferCount = kFrameCount;
        swapDescription.SwapEffect = DXGI_SWAP_EFFECT_FLIP_DISCARD;
        swapDescription.Flags = swapChainFlags;
        ComPtr<IDXGISwapChain1> swapChain1;
        check(factory->CreateSwapChainForHwnd(queue.Get(), window, &swapDescription, nullptr, nullptr, &swapChain1),
              "Create swap chain");
        check(swapChain1.As(&swapChain), "Query IDXGISwapChain3");

        D3D12_DESCRIPTOR_HEAP_DESC rtvDescription = {};
        rtvDescription.Type = D3D12_DESCRIPTOR_HEAP_TYPE_RTV;
        rtvDescription.NumDescriptors = kFrameCount;
        check(device->CreateDescriptorHeap(&rtvDescription, IID_PPV_ARGS(&rtvHeap)), "Create RTV heap");
        rtvDescriptorSize = device->GetDescriptorHandleIncrementSize(D3D12_DESCRIPTOR_HEAP_TYPE_RTV);
        D3D12_DESCRIPTOR_HEAP_DESC dsvDescription = {};
        dsvDescription.Type = D3D12_DESCRIPTOR_HEAP_TYPE_DSV;
        dsvDescription.NumDescriptors = 1;
        check(device->CreateDescriptorHeap(&dsvDescription, IID_PPV_ARGS(&dsvHeap)), "Create DSV heap");
        createRenderTargets();

        for (UINT index = 0; index < kFrameCount; ++index) {
            check(device->CreateCommandAllocator(D3D12_COMMAND_LIST_TYPE_DIRECT, IID_PPV_ARGS(&allocators[index])),
                  "Create command allocator");
            constantBuffers[index] = createBuffer(
                device.Get(), D3D12_HEAP_TYPE_UPLOAD, 256, D3D12_RESOURCE_STATE_GENERIC_READ);
            bodyInstanceBuffers[index] = createBuffer(
                device.Get(), D3D12_HEAP_TYPE_UPLOAD, sizeof(InstanceData) * kMaxInstances,
                D3D12_RESOURCE_STATE_GENERIC_READ);
            shipInstanceBuffers[index] = createBuffer(
                device.Get(), D3D12_HEAP_TYPE_UPLOAD, sizeof(InstanceData) * kMaxInstances,
                D3D12_RESOURCE_STATE_GENERIC_READ);
        }
        check(device->CreateCommandList(
                  0, D3D12_COMMAND_LIST_TYPE_DIRECT, allocators[0].Get(), nullptr, IID_PPV_ARGS(&commandList)),
              "Create command list");
        commandList->Close();
        check(device->CreateFence(0, D3D12_FENCE_FLAG_NONE, IID_PPV_ARGS(&fence)), "Create fence");
        fenceEvent = CreateEventW(nullptr, FALSE, FALSE, nullptr);
        if (!fenceEvent) throw std::runtime_error("CreateEvent failed");
        frameIndex = swapChain->GetCurrentBackBufferIndex();

        initializePipeline();
        visibility.initialize(device.Get(), kMaxInstances);
        profiler.initialize(device.Get(), queue.Get());
        visibility.initializeDepth(device.Get(), depthBuffer.Get(), static_cast<UINT>(width), static_cast<UINT>(height));
        capabilities.depthPyramid = visibility.hiZMipCount() > 0;
        bodies.reserve(kMaxInstances);
        ships.reserve(kMaxInstances);
        gpuBodies.reserve(kMaxInstances);
        gpuShips.reserve(kMaxInstances);
        bodyPriority.reserve(kMaxInstances);
        shipPriority.reserve(kMaxInstances);
        std::vector<ComPtr<ID3D12Resource>> meshStaging;
        check(allocators[0]->Reset(), "Reset mesh upload allocator");
        check(commandList->Reset(allocators[0].Get(), nullptr), "Reset mesh upload command list");
        sphere = uploadMesh(device.Get(), commandList.Get(), MeshFactory::createSphere(), meshStaging);
        const Mesh planetMesh = MeshFactory::createPlanet100K();
        planet100K = uploadMesh(device.Get(), commandList.Get(), planetMesh, meshStaging);
        const Mesh planetLodMesh = MeshFactory::createSphere(12, 6);
        const Mesh planetImpostorMesh = MeshFactory::createQuad();
        const MeshletMesh planetMeshlets = buildMeshlets(planetMesh);
        const MeshletMesh planetLodMeshlets = buildMeshlets(planetLodMesh);
        const MeshletMesh planetImpostorMeshlets = buildMeshlets(planetImpostorMesh);
        const std::vector<MeshletLodInput> meshletInputs = {
            {&planetMesh, &planetMeshlets, 0},
            {&planetLodMesh, &planetLodMeshlets, 1},
            {&planetImpostorMesh, &planetImpostorMeshlets, 2},
        };
        try {
            meshShaders.initialize(
                device.Get(), commandList.Get(), meshletInputs,
                meshShaderMode, capabilities.meshShaders, meshStaging);
        } catch (const std::exception& error) {
            meshInitializationError = error.what();
        }
        sphereLod = uploadMesh(device.Get(), commandList.Get(), MeshFactory::createSphere(12, 6), meshStaging);
        ship = uploadMesh(device.Get(), commandList.Get(), MeshFactory::createShip(), meshStaging);
        shipLod = uploadMesh(device.Get(), commandList.Get(), MeshFactory::createShipLod(), meshStaging);
        impostorQuad = uploadMesh(device.Get(), commandList.Get(), MeshFactory::createQuad(), meshStaging);
        check(commandList->Close(), "Close mesh upload command list");
        ID3D12CommandList* uploadLists[] = {commandList.Get()};
        queue->ExecuteCommandLists(1, uploadLists);
        waitForGpu();
        meshStaging.clear();
        sky.initialize(device.Get(), queue.Get(), "render-dx12/assets/render", skyOptions);
        overlay.initialize(device.Get());
        overlay.resize(width, height);
        std::filesystem::create_directories("render-dx12/build");
        FILE* features = nullptr;
        fopen_s(&features, "render-dx12/build/render-features.txt", "w");
        if (features) {
            const bool layeredReady = skyOptions.mode == SkyMode::Layered
                && sky.skyTextureCount() == 5 && sky.skyArraySlices() == 12;
            const bool textureReady = skyOptions.mode == SkyMode::Texture
                && sky.skyTextureCount() == 3 && sky.skyArraySlices() == 12;
            if (skyOptions.skyEnabled && (layeredReady || textureReady)) {
                const char* modeName = skyOptions.mode == SkyMode::Layered ? "LAYERED" : "TEXTURE";
                fprintf(features, "BACKGROUND OK mode=%s textures=%d slices=%d\n",
                    modeName, sky.skyTextureCount(), sky.skyArraySlices());
            } else {
                fprintf(features, "BACKGROUND DISABLED textures=%d slices=%d\n",
                    sky.skyTextureCount(), sky.skyArraySlices());
            }
            fprintf(features, overlay.ready() ? "OVERLAY OK\n" : "OVERLAY DISABLED\n");
            fprintf(features, "PRESENT MODE tearing=%d\n", allowTearing ? 1 : 0);
            fprintf(features, "FRAME SCHEDULING slots=%u wait_after_present=0\n", kFrameCount);
            fprintf(features, "MESH STORAGE heap=DEFAULT\n");
            fprintf(features, "MESH SHADERS supported=%d ready=%d meshlets=%u fallback=%s\n",
                meshShaders.supported() ? 1 : 0, meshShaders.ready() ? 1 : 0,
                meshShaders.meshletCount(), meshShaders.fallbackReason().c_str());
            if (!meshInitializationError.empty()) {
                fprintf(features, "MESH SHADER INITIALIZATION ERROR %s\n", meshInitializationError.c_str());
            }
            fclose(features);
        }
    }

    void resize(int newWidth, int newHeight) {
        if (newWidth <= 0 || newHeight <= 0 || !swapChain) return;
        if (newWidth == width && newHeight == height) return;
        waitForGpu();
        width = newWidth;
        height = newHeight;
        for (auto& buffer : backBuffers) buffer.Reset();
        depthBuffer.Reset();
        check(swapChain->ResizeBuffers(
                  kFrameCount, static_cast<UINT>(width), static_cast<UINT>(height),
                  DXGI_FORMAT_R8G8B8A8_UNORM, swapChainFlags),
              "Resize swap chain");
        createRenderTargets();
        visibility.initializeDepth(device.Get(), depthBuffer.Get(), static_cast<UINT>(width), static_cast<UINT>(height));
        overlay.resize(width, height);
        frameIndex = swapChain->GetCurrentBackBufferIndex();
    }

    RenderFrameStats drawMesh(
        const GpuMesh& mesh,
        ID3D12Resource* instanceBuffer,
        const std::vector<InstanceData>& instances) {
        if (instances.empty()) return {};
        const UINT bytes = static_cast<UINT>(instances.size() * sizeof(InstanceData));
        writeBuffer(instanceBuffer, instances.data(), bytes);
        D3D12_VERTEX_BUFFER_VIEW views[2] = {};
        views[0] = mesh.vertexView;
        views[1].BufferLocation = instanceBuffer->GetGPUVirtualAddress();
        views[1].SizeInBytes = bytes;
        views[1].StrideInBytes = sizeof(InstanceData);
        commandList->IASetVertexBuffers(0, 2, views);
        commandList->IASetIndexBuffer(&mesh.indexView);
        commandList->DrawIndexedInstanced(mesh.indexCount, static_cast<UINT>(instances.size()), 0, 0, 0);
        return {
            0,
            static_cast<std::uint32_t>(instances.size()),
            static_cast<std::uint64_t>(mesh.indexCount / 3) * instances.size(),
            1,
        };
    }

    RenderFrameStats render(
        const Snapshot* snapshot,
        const XMFLOAT3& target,
        const OrbitCamera& camera,
        bool vsync,
        const CombatModel* combat,
        const InteractionModel* interaction,
        InteractionLayout* interactionLayout) {
        const auto cpuStarted = std::chrono::steady_clock::now();
        const RenderOrigin origin = snapshot
            ? SceneOrigin::fromSnapshot(*snapshot)
            : RenderOrigin::at(0.0, 0.0);
        RenderFrameStats stats;
        if (snapshot) stats.candidates = static_cast<std::uint32_t>(snapshot->ships.size() + snapshot->bodies.size());
        const bool renderable = snapshot && snapshot->location.kind != "FACILITY";
        const bool planetScene = renderable && snapshot->location.kind == "PLANET";
        const PipelineMode activePipeline = renderable
            ? selectPipeline(requestedPipeline, static_cast<int>(stats.candidates), capabilities)
            : PipelineMode::Legacy;
        if (activePipeline != currentPipeline) {
            completedVisibility = {};
            currentPipeline = activePipeline;
            visibility.invalidateHistory();
        }
        stats.pipeline = activePipeline;
        stats.gpuOcclusion = activePipeline == PipelineMode::Gpu && gpuOcclusionRequested;
        stats.computeCulling = activePipeline == PipelineMode::Gpu;
        stats.indexedIndirect = activePipeline == PipelineMode::Gpu;
        const bool useGpu = activePipeline == PipelineMode::Gpu;
        stats.gpuLod = useGpu && requestedPipeline == PipelineMode::Gpu && gpuLodRequested;
        if (useGpu && stats.gpuOcclusion) {
            stats.hiZMipCount = visibility.hiZMipCount();
            stats.hiZWidth = static_cast<std::uint32_t>(width);
            stats.hiZHeight = static_cast<std::uint32_t>(height);
        }
        const XMMATRIX viewProjection = camera.viewProjection(
            static_cast<float>(width) / static_cast<float>(height), target, useGpu);
        const XMFLOAT3 eye = camera.position(target);
        const DirectX::XMVECTOR forwardVector = DirectX::XMVector3Normalize(DirectX::XMVectorSubtract(
            DirectX::XMLoadFloat3(&target), DirectX::XMLoadFloat3(&eye)));
        XMFLOAT3 forward;
        DirectX::XMStoreFloat3(&forward, forwardVector);
        const float eyeDeltaX = eye.x - previousEye.x;
        const float eyeDeltaY = eye.y - previousEye.y;
        const float eyeDeltaZ = eye.z - previousEye.z;
        const bool cameraContinuous = hasCameraHistory &&
            eyeDeltaX * eyeDeltaX + eyeDeltaY * eyeDeltaY + eyeDeltaZ * eyeDeltaZ < 100.0f;
        const bool sameSystem = snapshot && previousSystemId == snapshot->systemId;
        const bool allowPreviousDepth = cameraContinuous && sameSystem;
        previousEye = eye;
        previousSystemId = snapshot ? snapshot->systemId : std::string{};
        hasCameraHistory = snapshot != nullptr;

        waitForFrameSlot(frameIndex);
        if (useGpu) {
            const auto completed = visibility.readCompleted(frameIndex);
            if (completed.valid) completedVisibility = completed;
            const auto meshCompleted = meshShaders.readCompleted(frameIndex);
            if (meshCompleted.valid) completedMeshlets = meshCompleted;
        }
        const auto profile = profiler.readCompleted(frameIndex);
        if (profile.valid) completedProfile = profile;
        stats.gpuTotalMs = completedProfile.totalMs;
        stats.gpuSkyMs = completedProfile.skyMs;
        stats.gpuEarlyCullMs = completedProfile.earlyCullMs;
        stats.gpuEarlyDrawMs = completedProfile.earlyDrawMs;
        stats.gpuHiZMs = completedProfile.hiZMs;
        stats.gpuLateCullMs = completedProfile.lateCullMs;
        stats.gpuLateDrawMs = completedProfile.lateDrawMs;
        allocators[frameIndex]->Reset();
        commandList->Reset(allocators[frameIndex].Get(), useGpu ? gpuPipeline.Get() : pipeline.Get());
        profiler.beginFrame(commandList.Get(), frameIndex);
        commandList->SetGraphicsRootSignature(rootSignature.Get());

        SceneConstants constants = {};
        DirectX::XMStoreFloat4x4(&constants.viewProjection, viewProjection);
        constants.lightDirection = {-0.45f, -1.0f, -0.3f};
        const XMMATRIX view = camera.view(target);
        const DirectX::XMVECTOR rightVector = DirectX::XMVector3Normalize(DirectX::XMVectorSet(
            DirectX::XMVectorGetX(view.r[0]), DirectX::XMVectorGetX(view.r[1]),
            DirectX::XMVectorGetX(view.r[2]), 0.0f));
        const DirectX::XMVECTOR upVector = DirectX::XMVector3Normalize(DirectX::XMVectorSet(
            DirectX::XMVectorGetY(view.r[0]), DirectX::XMVectorGetY(view.r[1]),
            DirectX::XMVectorGetY(view.r[2]), 0.0f));
        DirectX::XMStoreFloat3(&constants.cameraRight, rightVector);
        DirectX::XMStoreFloat3(&constants.cameraUp, upVector);
        writeBuffer(constantBuffers[frameIndex].Get(), &constants, sizeof(constants));
        commandList->SetGraphicsRootConstantBufferView(
            0, constantBuffers[frameIndex]->GetGPUVirtualAddress());

        D3D12_VIEWPORT viewport = {0, 0, static_cast<float>(width), static_cast<float>(height), 0, 1};
        const RECT scissor = {0, 0, width, height};
        commandList->RSSetViewports(1, &viewport);
        commandList->RSSetScissorRects(1, &scissor);
        commandList->IASetPrimitiveTopology(D3D_PRIMITIVE_TOPOLOGY_TRIANGLELIST);

        D3D12_RESOURCE_BARRIER barrier = {};
        barrier.Type = D3D12_RESOURCE_BARRIER_TYPE_TRANSITION;
        barrier.Transition.pResource = backBuffers[frameIndex].Get();
        barrier.Transition.Subresource = D3D12_RESOURCE_BARRIER_ALL_SUBRESOURCES;
        barrier.Transition.StateBefore = D3D12_RESOURCE_STATE_PRESENT;
        barrier.Transition.StateAfter = D3D12_RESOURCE_STATE_RENDER_TARGET;
        commandList->ResourceBarrier(1, &barrier);

        D3D12_CPU_DESCRIPTOR_HANDLE rtv = rtvHeap->GetCPUDescriptorHandleForHeapStart();
        rtv.ptr += static_cast<SIZE_T>(frameIndex) * rtvDescriptorSize;
        const D3D12_CPU_DESCRIPTOR_HANDLE dsv = dsvHeap->GetCPUDescriptorHandleForHeapStart();
        commandList->OMSetRenderTargets(1, &rtv, FALSE, &dsv);
        const FLOAT* clear = snapshot && snapshot->location.kind == "FACILITY"
            ? kFacilityClearColor
            : kClearColor;
        commandList->ClearRenderTargetView(rtv, clear, 0, nullptr);
        commandList->ClearDepthStencilView(dsv, D3D12_CLEAR_FLAG_DEPTH, useGpu ? 0.0f : 1.0f, 0, 0, nullptr);
        profiler.beginPass(commandList.Get(), frameIndex, GpuProfilePass::Sky);
        if (renderable) {
            sky.drawSky(
                commandList.Get(), frameIndex, camera, target,
                static_cast<float>(width) / static_cast<float>(height), snapshot->tick);
        }
        profiler.endPass(commandList.Get(), frameIndex, GpuProfilePass::Sky);
        commandList->SetPipelineState(useGpu ? gpuPipeline.Get() : pipeline.Get());
        commandList->SetGraphicsRootSignature(rootSignature.Get());
        commandList->SetGraphicsRootConstantBufferView(
            0, constantBuffers[frameIndex]->GetGPUVirtualAddress());

        if (renderable) {
            bodies.clear();
            ships.clear();
            gpuBodies.clear();
            gpuShips.clear();
            bodySources.clear();
            shipSources.clear();
            bodyBounds.clear();
            shipBounds.clear();
            for (std::size_t index = 0; index < snapshot->bodies.size(); ++index) {
                const Body& body = snapshot->bodies[index];
                if (snapshot->location.kind == "PLANET" && body.id != snapshot->location.planetId) continue;
                float radius = static_cast<float>(std::max(body.radius / 10.0, 0.15));
                if (snapshot->location.kind == "PLANET") radius *= 4.0f;
                XMFLOAT3 color = {0.35f, 0.58f, 0.85f};
                if (body.kind == "MOON") color = {0.55f, 0.55f, 0.62f};
                if (body.kind == "STATION") color = {0.65f, 0.68f, 0.72f};
                const auto relative = origin.relative(body.position.x, body.position.y);
                const XMMATRIX world = DirectX::XMMatrixScaling(radius, radius, radius) *
                    DirectX::XMMatrixTranslation(relative.x, relative.y, relative.z);
                bodySources.push_back(index);
                bodyBounds.push_back({relative, radius});
                if (useGpu) {
                    GpuObject object = {};
                    object.instance = makeInstance(world, color);
                    object.centerRadius = {relative.x, relative.y, relative.z, radius};
                    object.stableId = static_cast<std::uint32_t>(index);
                    gpuBodies.push_back(object);
                } else {
                    bodies.push_back(makeInstance(world, color));
                }
            }
            if (snapshot->location.kind == "SPACE") {
                for (std::size_t index = 0; index < snapshot->ships.size(); ++index) {
                    const Ship& shipData = snapshot->ships[index];
                    const XMFLOAT3 color = shipData.player
                        ? XMFLOAT3{0.15f, 0.85f, 1.0f}
                        : XMFLOAT3{1.0f, 0.48f, 0.12f};
                    const auto relative = origin.relative(shipData.position.x, shipData.position.y, 0.65f);
                    const XMMATRIX world = DirectX::XMMatrixScaling(1.2f, 0.5f, 2.0f) *
                        DirectX::XMMatrixRotationY(DirectX::XMConvertToRadians(static_cast<float>(shipData.heading))) *
                        DirectX::XMMatrixTranslation(relative.x, relative.y, relative.z);
                    shipSources.push_back(index);
                    shipBounds.push_back({relative, 2.0f});
                    if (useGpu) {
                        GpuObject object = {};
                        object.instance = makeInstance(world, color);
                        object.centerRadius = {relative.x, relative.y, relative.z, 2.0f};
                        object.critical = shipData.player ? 1u : 0u;
                        object.stableId = static_cast<std::uint32_t>(index);
                        gpuShips.push_back(object);
                    } else {
                        ships.push_back(makeInstance(world, color));
                    }
                }
            }

            auto boundObjects = [&](auto& objects, auto& priorities, const auto& sources,
                                    const auto& bounds, bool bodyBatch) -> std::uint32_t {
                if (objects.size() <= kMaxInstances) return 0;
                priorities.clear();
                priorities.reserve(objects.size());
                for (std::size_t index = 0; index < objects.size(); ++index) {
                    const auto& sphere = bounds[index];
                    const float x = eye.x - sphere.center.x;
                    const float y = eye.y - sphere.center.y;
                    const float z = eye.z - sphere.center.z;
                    const std::size_t source = sources[index];
                    priorities.push_back({
                        bodyBatch ? snapshot->bodies[source].id : snapshot->ships[source].id,
                        !bodyBatch && snapshot->ships[source].player,
                        static_cast<double>(x * x + y * y + z * z), index});
                }
                std::uint32_t overflow = 0;
                const auto retained = prioritizedIndices(priorities, kMaxInstances, overflow);
                using Object = typename std::decay_t<decltype(objects)>::value_type;
                std::vector<Object> kept;
                kept.reserve(retained.size());
                for (const std::size_t index : retained) kept.push_back(objects[index]);
                objects = std::move(kept);
                return overflow;
            };
            const std::uint32_t bodyOverflow = useGpu
                ? boundObjects(gpuBodies, bodyPriority, bodySources, bodyBounds, true)
                : boundObjects(bodies, bodyPriority, bodySources, bodyBounds, true);
            const std::uint32_t shipOverflow = useGpu
                ? boundObjects(gpuShips, shipPriority, shipSources, shipBounds, false)
                : boundObjects(ships, shipPriority, shipSources, shipBounds, false);
            stats.overflow = bodyOverflow + shipOverflow;

            stats.uploadedInstances = static_cast<std::uint32_t>(useGpu
                ? gpuBodies.size() + gpuShips.size() : bodies.size() + ships.size());
            stats.instanceCapacity = useGpu ? kMaxInstances : 0;
            const GpuMesh& bodyMesh = planetScene ? planet100K : sphere;
            stats.meshletFallbackReason = meshShaders.fallbackReason().empty()
                ? std::string("disabled") : meshShaders.fallbackReason();
            const bool useMeshShaders = planetScene && useGpu && meshShaders.ready() &&
                gpuBodies.size() == 1 && gpuShips.empty();
            if (useMeshShaders != currentMeshShaders) {
                completedVisibility = {};
                completedMeshlets = {};
                currentMeshShaders = useMeshShaders;
                visibility.invalidateHistory();
                meshShaders.invalidateHistory();
            }
            stats.meshShaders = useMeshShaders;
            stats.computeCulling = useGpu && !useMeshShaders;
            stats.indexedIndirect = useGpu && !useMeshShaders;
            if (useMeshShaders) {
                stats.meshletFallbackReason.clear();
                stats.meshletsTested = completedMeshlets.tested;
                stats.meshletsDrawn = completedMeshlets.drawn;
                stats.meshletTriangles = completedMeshlets.triangles;
                stats.meshletReadbackAge = completedMeshlets.readbackAge;
                stats.meshletsEarlyDrawn = completedMeshlets.earlyDrawn;
                stats.meshletsLateDrawn = completedMeshlets.lateDrawn;
                stats.meshletsOccluded = completedMeshlets.occluded;
                stats.meshletRepresentation = completedMeshlets.representation;
            }
            if (useGpu) {
                if (useMeshShaders) {
                    writeBuffer(
                        bodyInstanceBuffers[frameIndex].Get(), &gpuBodies.front().instance, sizeof(InstanceData));
                    MeshletFrame meshFrame = {};
                    meshFrame.slot = frameIndex;
                    meshFrame.sceneConstants = constantBuffers[frameIndex].Get();
                    meshFrame.instanceBuffer = bodyInstanceBuffers[frameIndex].Get();
                    meshFrame.viewProjection = viewProjection;
                    meshFrame.eye = eye;
                    meshFrame.forward = forward;
                    meshFrame.width = static_cast<UINT>(width);
                    meshFrame.height = static_cast<UINT>(height);
                    meshFrame.hiZMipCount = std::max(visibility.hiZMipCount(), 1u);
                    meshFrame.occlusionEnabled = stats.gpuOcclusion && allowPreviousDepth && visibility.historyValid();
                    meshFrame.lodEnabled = stats.gpuLod;
                    meshFrame.hiZHeap = visibility.hiZHeap();
                    meshFrame.hiZDescriptor = visibility.hiZDescriptor();
                    profiler.beginPass(commandList.Get(), frameIndex, GpuProfilePass::EarlyCull);
                    profiler.endPass(commandList.Get(), frameIndex, GpuProfilePass::EarlyCull);
                    profiler.beginPass(commandList.Get(), frameIndex, GpuProfilePass::EarlyDraw);
                    meshShaders.recordEarly(commandList.Get(), meshFrame);
                    profiler.endPass(commandList.Get(), frameIndex, GpuProfilePass::EarlyDraw);
                    if (stats.gpuOcclusion) {
                        profiler.beginPass(commandList.Get(), frameIndex, GpuProfilePass::HiZEarly);
                        visibility.recordBuildHiZ(commandList.Get(), frameIndex);
                        profiler.endPass(commandList.Get(), frameIndex, GpuProfilePass::HiZEarly);
                        profiler.beginPass(commandList.Get(), frameIndex, GpuProfilePass::LateCull);
                        profiler.endPass(commandList.Get(), frameIndex, GpuProfilePass::LateCull);
                        profiler.beginPass(commandList.Get(), frameIndex, GpuProfilePass::LateDraw);
                        meshShaders.recordLate(commandList.Get(), meshFrame);
                        profiler.endPass(commandList.Get(), frameIndex, GpuProfilePass::LateDraw);
                        profiler.beginPass(commandList.Get(), frameIndex, GpuProfilePass::HiZLate);
                        visibility.recordBuildHiZ(commandList.Get(), frameIndex);
                        profiler.endPass(commandList.Get(), frameIndex, GpuProfilePass::HiZLate);
                    } else {
                        for (const auto pass : {GpuProfilePass::HiZEarly, GpuProfilePass::LateCull,
                                 GpuProfilePass::LateDraw, GpuProfilePass::HiZLate}) {
                            profiler.beginPass(commandList.Get(), frameIndex, pass);
                            profiler.endPass(commandList.Get(), frameIndex, pass);
                        }
                    }
                    meshShaders.copyCompleted(commandList.Get(), frameIndex);
                    visibility.setHistoryValid(stats.gpuOcclusion);
                    stats.drawSubmissions = stats.gpuOcclusion ? 2u : 1u;
                    stats.indirectCommands = stats.drawSubmissions;
                    stats.drawnInstances = completedMeshlets.drawn > 0 ? 1u : 0u;
                    stats.drawnTriangles = completedMeshlets.triangles;
                    stats.readbackAge = completedMeshlets.readbackAge;
                    if (stats.drawnInstances > 0) {
                        if (completedMeshlets.representation == 0) stats.lod0Instances = 1;
                        else if (completedMeshlets.representation == 1) stats.lod1Instances = 1;
                        else stats.impostorInstances = 1;
                    }
                    stats.occlusionCulled = stats.drawnInstances == 0 && completedMeshlets.occluded > 0 ? 1u : 0u;
                    stats.lateRestored = completedMeshlets.earlyDrawn == 0 && completedMeshlets.lateDrawn > 0 ? 1u : 0u;
                } else {
                visibility.upload(frameIndex, 0, gpuBodies.data(), static_cast<UINT>(gpuBodies.size()), bodyOverflow);
                visibility.upload(frameIndex, 1, gpuShips.data(), static_cast<UINT>(gpuShips.size()), shipOverflow);
                GpuVisibilityFrame visibilityFrame = {};
                visibilityFrame.slot = frameIndex;
                visibilityFrame.viewProjection = viewProjection;
                visibilityFrame.eye = eye;
                visibilityFrame.forward = forward;
                visibilityFrame.width = static_cast<UINT>(width);
                visibilityFrame.height = static_cast<UINT>(height);
                visibilityFrame.occlusionEnabled = stats.gpuOcclusion && allowPreviousDepth;
                visibilityFrame.lodEnabled = stats.gpuLod;
                visibilityFrame.batches[0] = {
                    static_cast<UINT>(gpuBodies.size()), bodyMesh.indexCount, 0,
                    sphereLod.indexCount, impostorQuad.indexCount};
                visibilityFrame.batches[1] = {
                    static_cast<UINT>(gpuShips.size()), ship.indexCount, 96,
                    shipLod.indexCount, impostorQuad.indexCount};
                profiler.beginPass(commandList.Get(), frameIndex, GpuProfilePass::EarlyCull);
                visibility.record(commandList.Get(), visibilityFrame);
                profiler.endPass(commandList.Get(), frameIndex, GpuProfilePass::EarlyCull);
                commandList->SetPipelineState(gpuPipeline.Get());

                auto drawIndirect = [&](const GpuMesh& mesh, UINT batch, bool submitted,
                                        bool late, UINT representation) {
                    if (!submitted) return;
                    commandList->SetPipelineState(
                        representation == 2 ? impostorPipeline.Get() : gpuPipeline.Get());
                    D3D12_VERTEX_BUFFER_VIEW views[2] = {};
                    views[0] = mesh.vertexView;
                    views[1].BufferLocation = visibility.visibleBuffer(
                        frameIndex, batch, representation)->GetGPUVirtualAddress();
                    views[1].SizeInBytes = kMaxInstances * sizeof(InstanceData);
                    views[1].StrideInBytes = sizeof(InstanceData);
                    commandList->IASetVertexBuffers(0, 2, views);
                    commandList->IASetIndexBuffer(&mesh.indexView);
                    visibility.draw(commandList.Get(), frameIndex, batch, late, representation);
                    ++stats.indirectCommands;
                };
                auto drawRepresentations = [&](UINT batch, bool late) {
                    const bool submitted = batch == 0 ? !gpuBodies.empty() : !gpuShips.empty();
                    const std::array<const GpuMesh*, 3> meshes = batch == 0
                        ? std::array<const GpuMesh*, 3>{&bodyMesh, &sphereLod, &impostorQuad}
                        : std::array<const GpuMesh*, 3>{&ship, &shipLod, &impostorQuad};
                    const UINT representationCount = stats.gpuLod ? kRenderRepresentationCount : 1u;
                    for (UINT representation = 0; representation < representationCount; ++representation) {
                        drawIndirect(*meshes[representation], batch, submitted, late, representation);
                    }
                };
                profiler.beginPass(commandList.Get(), frameIndex, GpuProfilePass::EarlyDraw);
                drawRepresentations(0, false);
                drawRepresentations(1, false);
                profiler.endPass(commandList.Get(), frameIndex, GpuProfilePass::EarlyDraw);
                if (stats.gpuOcclusion) {
                    profiler.beginPass(commandList.Get(), frameIndex, GpuProfilePass::HiZEarly);
                    visibility.recordBuildHiZ(commandList.Get(), frameIndex);
                    profiler.endPass(commandList.Get(), frameIndex, GpuProfilePass::HiZEarly);
                    profiler.beginPass(commandList.Get(), frameIndex, GpuProfilePass::LateCull);
                    visibility.recordLate(commandList.Get(), visibilityFrame);
                    profiler.endPass(commandList.Get(), frameIndex, GpuProfilePass::LateCull);
                    commandList->SetPipelineState(gpuPipeline.Get());
                    profiler.beginPass(commandList.Get(), frameIndex, GpuProfilePass::LateDraw);
                    drawRepresentations(0, true);
                    drawRepresentations(1, true);
                    profiler.endPass(commandList.Get(), frameIndex, GpuProfilePass::LateDraw);
                    profiler.beginPass(commandList.Get(), frameIndex, GpuProfilePass::HiZLate);
                    visibility.recordBuildHiZ(commandList.Get(), frameIndex);
                    profiler.endPass(commandList.Get(), frameIndex, GpuProfilePass::HiZLate);
                } else {
                    for (const auto pass : {GpuProfilePass::HiZEarly, GpuProfilePass::LateCull,
                             GpuProfilePass::LateDraw, GpuProfilePass::HiZLate}) {
                        profiler.beginPass(commandList.Get(), frameIndex, pass);
                        profiler.endPass(commandList.Get(), frameIndex, pass);
                    }
                }
                visibility.copyCompleted(commandList.Get(), frameIndex, stats.gpuOcclusion);
                stats.drawSubmissions = stats.indirectCommands;
                stats.drawnInstances = completedVisibility.drawnInstances;
                stats.drawnTriangles = completedVisibility.drawnTriangles;
                stats.lod0Instances = completedVisibility.lod0Instances;
                stats.lod1Instances = completedVisibility.lod1Instances;
                stats.impostorInstances = completedVisibility.impostorInstances;
                stats.frustumCulled = completedVisibility.frustumCulled;
                stats.distanceCulled = completedVisibility.distanceCulled;
                stats.occlusionCulled = completedVisibility.occlusionCulled;
                stats.lateRestored = completedVisibility.lateRestored;
                stats.readbackAge = completedVisibility.readbackAge;
                }
            } else {
                profiler.beginPass(commandList.Get(), frameIndex, GpuProfilePass::EarlyCull);
                profiler.endPass(commandList.Get(), frameIndex, GpuProfilePass::EarlyCull);
                profiler.beginPass(commandList.Get(), frameIndex, GpuProfilePass::EarlyDraw);
                const auto bodyStats = drawMesh(bodyMesh, bodyInstanceBuffers[frameIndex].Get(), bodies);
                const auto shipStats = drawMesh(ship, shipInstanceBuffers[frameIndex].Get(), ships);
                profiler.endPass(commandList.Get(), frameIndex, GpuProfilePass::EarlyDraw);
                for (const auto pass : {GpuProfilePass::HiZEarly, GpuProfilePass::LateCull,
                         GpuProfilePass::LateDraw, GpuProfilePass::HiZLate}) {
                    profiler.beginPass(commandList.Get(), frameIndex, pass);
                    profiler.endPass(commandList.Get(), frameIndex, pass);
                }
                stats.drawnInstances = bodyStats.drawnInstances + shipStats.drawnInstances;
                stats.drawnTriangles = bodyStats.drawnTriangles + shipStats.drawnTriangles;
                stats.drawSubmissions = bodyStats.drawSubmissions + shipStats.drawSubmissions;
            }
        }
        if (!renderable) {
            for (const auto pass : {GpuProfilePass::EarlyCull, GpuProfilePass::EarlyDraw,
                     GpuProfilePass::HiZEarly, GpuProfilePass::LateCull,
                     GpuProfilePass::LateDraw, GpuProfilePass::HiZLate}) {
                profiler.beginPass(commandList.Get(), frameIndex, pass);
                profiler.endPass(commandList.Get(), frameIndex, pass);
            }
        }
        if (snapshot) {
            overlay.draw(commandList.Get(), presentLocation(*snapshot), combat, interaction,
                         camera, target, origin, width, height, interactionLayout);
        }

        barrier.Transition.StateBefore = D3D12_RESOURCE_STATE_RENDER_TARGET;
        barrier.Transition.StateAfter = D3D12_RESOURCE_STATE_PRESENT;
        commandList->ResourceBarrier(1, &barrier);
        profiler.endFrame(commandList.Get(), frameIndex);
        const auto submitStarted = std::chrono::steady_clock::now();
        stats.cpuPrepareMs = std::chrono::duration<double, std::milli>(submitStarted - cpuStarted).count();
        const HRESULT closeResult = commandList->Close();
        if (FAILED(closeResult)) {
            std::string details = "Close command list failed";
            ComPtr<ID3D12InfoQueue> infoQueue;
            if (SUCCEEDED(device.As(&infoQueue))) {
                const UINT64 count = infoQueue->GetNumStoredMessages();
                for (UINT64 index = 0; index < count; ++index) {
                    SIZE_T size = 0;
                    infoQueue->GetMessage(index, nullptr, &size);
                    std::vector<std::byte> storage(size);
                    auto* message = reinterpret_cast<D3D12_MESSAGE*>(storage.data());
                    if (SUCCEEDED(infoQueue->GetMessage(index, message, &size))) {
                        details += "\n" + std::string(message->pDescription);
                    }
                }
                infoQueue->ClearStoredMessages();
            }
            throw std::runtime_error(details);
        }
        ID3D12CommandList* lists[] = {commandList.Get()};
        queue->ExecuteCommandLists(1, lists);
        const UINT presentFlags = !vsync && allowTearing ? DXGI_PRESENT_ALLOW_TEARING : 0;
        check(swapChain->Present(vsync ? 1 : 0, presentFlags), "Present");
        signalFrameSlot(frameIndex);
        stats.cpuSubmitMs = std::chrono::duration<double, std::milli>(
            std::chrono::steady_clock::now() - submitStarted).count();
        frameIndex = swapChain->GetCurrentBackBufferIndex();
        return stats;
    }

    void shutdown() {
        waitForGpu();
        if (fenceEvent) {
            CloseHandle(fenceEvent);
            fenceEvent = nullptr;
        }
    }
};

Renderer::Renderer() : impl_(std::make_unique<Impl>()) {}
Renderer::~Renderer() = default;
void Renderer::initialize(
    HWND window,
    int width,
    int height,
    const SkyOptions& skyOptions,
    PipelineMode requestedPipeline,
    bool gpuOcclusion,
    bool gpuLod,
    MeshShaderMode::Value meshShaders,
    bool forceWarp) {
    impl_->initialize(
        window, width, height, skyOptions, requestedPipeline, gpuOcclusion, gpuLod, meshShaders, forceWarp);
}
void Renderer::resize(int width, int height) { impl_->resize(width, height); }
RenderFrameStats Renderer::render(
    const Snapshot* snapshot,
    const DirectX::XMFLOAT3& target,
    const OrbitCamera& camera,
    bool vsync,
    const CombatModel* combat,
    const InteractionModel* interaction,
    InteractionLayout* interactionLayout) {
    return impl_->render(snapshot, target, camera, vsync, combat, interaction, interactionLayout);
}
void Renderer::shutdown() {
    if (!impl_) return;
    impl_->shutdown();
    impl_.reset();
}
const std::string& Renderer::adapterName() const { return impl_->adapterName; }
const std::string& Renderer::driverVersion() const { return impl_->driverVersion; }
const std::string& Renderer::deviceUuid() const { return impl_->deviceUuid; }
bool Renderer::tearingAllowed() const { return impl_->allowTearing; }
