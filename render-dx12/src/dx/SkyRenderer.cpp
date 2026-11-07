#include "dx/SkyRenderer.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstring>
#include <d3dcompiler.h>
#include <fstream>
#include <stdexcept>
#include <string>
#include <vector>
#include <wrl.h>

#include "dx/TextureLoader.h"
#include "scene/StarCatalog.h"

namespace {
using Microsoft::WRL::ComPtr;
using DirectX::XMFLOAT3;
using DirectX::XMFLOAT4X4;
using DirectX::XMMATRIX;

constexpr unsigned kFrameCount = 2;

void check(HRESULT result, const char* operation) {
    if (FAILED(result)) {
        throw std::runtime_error(std::string(operation) + " failed with HRESULT " + std::to_string(result));
    }
}

D3D12_HEAP_PROPERTIES uploadHeap() {
    D3D12_HEAP_PROPERTIES properties = {};
    properties.Type = D3D12_HEAP_TYPE_UPLOAD;
    properties.CPUPageProperty = D3D12_CPU_PAGE_PROPERTY_UNKNOWN;
    properties.MemoryPoolPreference = D3D12_MEMORY_POOL_UNKNOWN;
    properties.CreationNodeMask = 1;
    properties.VisibleNodeMask = 1;
    return properties;
}

ComPtr<ID3D12Resource> createUploadBuffer(ID3D12Device* device, UINT64 size) {
    D3D12_RESOURCE_DESC description = {};
    description.Dimension = D3D12_RESOURCE_DIMENSION_BUFFER;
    description.Width = size;
    description.Height = 1;
    description.DepthOrArraySize = 1;
    description.MipLevels = 1;
    description.SampleDesc.Count = 1;
    description.Layout = D3D12_TEXTURE_LAYOUT_ROW_MAJOR;
    const auto heap = uploadHeap();
    ComPtr<ID3D12Resource> resource;
    check(device->CreateCommittedResource(
        &heap, D3D12_HEAP_FLAG_NONE, &description, D3D12_RESOURCE_STATE_GENERIC_READ,
        nullptr, IID_PPV_ARGS(&resource)), "Create sky upload buffer");
    return resource;
}

void writeBuffer(ID3D12Resource* resource, const void* data, SIZE_T size) {
    void* mapped = nullptr;
    const D3D12_RANGE readRange = {0, 0};
    check(resource->Map(0, &readRange, &mapped), "Map sky buffer");
    std::memcpy(mapped, data, size);
    resource->Unmap(0, nullptr);
}

ComPtr<ID3DBlob> compileShader(
    const std::filesystem::path& source,
    const char* entry,
    const char* target) {
    const std::filesystem::path outputDirectory = "render-dx12/build/shaders";
    std::filesystem::create_directories(outputDirectory);
    const auto cached = outputDirectory /
        (source.stem().string() + "-" + entry + ".cso");
    std::error_code sourceTimeError;
    std::error_code cacheTimeError;
    const auto sourceTime = std::filesystem::last_write_time(source, sourceTimeError);
    const auto cacheTime = std::filesystem::last_write_time(cached, cacheTimeError);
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
        throw std::runtime_error(source.filename().string() + ": " + details);
    }
    check(D3DWriteBlobToFile(blob.Get(), cached.c_str(), TRUE), "Cache sky shader");
    return blob;
}

struct SkyConstants {
    XMFLOAT4X4 inverseViewProjection;
    float brightness = 1;
    float saturation = 1;
    float timeSeconds = 0;
    float nebulaEnabled0 = 0;
    float nebulaEnabled1 = 0;
    float padding0 = 0;
    float padding1 = 0;
};

struct StarConstants {
    XMFLOAT4X4 viewProjection;
    float viewportWidth = 1;
    float viewportHeight = 1;
    float glow = 0.35f;
    float padding = 0;
};

struct BaseStar {
    XMFLOAT3 direction;
    float distance;
    XMFLOAT3 color;
    float size;
};

struct StarVertex {
    XMFLOAT3 position;
    XMFLOAT3 color;
    float size;
};
}

struct SkyRenderer::Impl {
    ID3D12Device* device = nullptr;
    SkyOptions options;
    int textureCount = 0;
    bool backgroundLoaded = false;
    bool nebula0Loaded = false;
    bool nebula1Loaded = false;
    std::ofstream warnings;

    ComPtr<ID3D12RootSignature> skyRootSignature;
    ComPtr<ID3D12PipelineState> skyPipeline;
    ComPtr<ID3D12DescriptorHeap> skyDescriptors;
    ComPtr<ID3D12Resource> skyConstants[kFrameCount];
    GpuTexture background;
    GpuTexture nebula0;
    GpuTexture nebula1;

    ComPtr<ID3D12RootSignature> starRootSignature;
    ComPtr<ID3D12PipelineState> starPipeline;
    ComPtr<ID3D12Resource> starConstants[kFrameCount];
    ComPtr<ID3D12Resource> starVertices[kFrameCount];
    std::vector<BaseStar> baseStars;
    std::vector<StarVertex> uploadStars;

    DecodedImage loadImage(const std::filesystem::path& path, bool& loaded, bool transparentFallback) {
        try {
            auto image = decodeWicImage(path);
            loaded = true;
            ++textureCount;
            return image;
        } catch (const std::exception& error) {
            warnings << "Sky texture is unavailable: " << path.string() << ": " << error.what() << '\n';
            loaded = false;
            return transparentFallback ? solidImage(0, 0, 0, 0) : solidImage(0, 0, 0, 255);
        }
    }

    void initializeSkyRoot() {
        D3D12_DESCRIPTOR_RANGE range = {};
        range.RangeType = D3D12_DESCRIPTOR_RANGE_TYPE_SRV;
        range.NumDescriptors = 3;
        range.BaseShaderRegister = 0;
        range.OffsetInDescriptorsFromTableStart = D3D12_DESCRIPTOR_RANGE_OFFSET_APPEND;
        D3D12_ROOT_PARAMETER parameters[2] = {};
        parameters[0].ParameterType = D3D12_ROOT_PARAMETER_TYPE_CBV;
        parameters[0].ShaderVisibility = D3D12_SHADER_VISIBILITY_PIXEL;
        parameters[0].Descriptor.ShaderRegister = 0;
        parameters[1].ParameterType = D3D12_ROOT_PARAMETER_TYPE_DESCRIPTOR_TABLE;
        parameters[1].ShaderVisibility = D3D12_SHADER_VISIBILITY_PIXEL;
        parameters[1].DescriptorTable.NumDescriptorRanges = 1;
        parameters[1].DescriptorTable.pDescriptorRanges = &range;
        D3D12_STATIC_SAMPLER_DESC sampler = {};
        sampler.Filter = D3D12_FILTER_MIN_MAG_LINEAR_MIP_POINT;
        sampler.AddressU = D3D12_TEXTURE_ADDRESS_MODE_WRAP;
        sampler.AddressV = D3D12_TEXTURE_ADDRESS_MODE_CLAMP;
        sampler.AddressW = D3D12_TEXTURE_ADDRESS_MODE_CLAMP;
        sampler.ShaderRegister = 0;
        sampler.ShaderVisibility = D3D12_SHADER_VISIBILITY_PIXEL;
        D3D12_ROOT_SIGNATURE_DESC description = {};
        description.NumParameters = 2;
        description.pParameters = parameters;
        description.NumStaticSamplers = 1;
        description.pStaticSamplers = &sampler;
        ComPtr<ID3DBlob> serialized;
        ComPtr<ID3DBlob> errors;
        check(D3D12SerializeRootSignature(
            &description, D3D_ROOT_SIGNATURE_VERSION_1, &serialized, &errors), "Serialize sky root signature");
        check(device->CreateRootSignature(
            0, serialized->GetBufferPointer(), serialized->GetBufferSize(),
            IID_PPV_ARGS(&skyRootSignature)), "Create sky root signature");
    }

    void initializeSkyPipeline() {
        const auto vertex = compileShader("render-dx12/shaders/sky.hlsl", "VSMain", "vs_5_0");
        const auto pixel = compileShader("render-dx12/shaders/sky.hlsl", "PSMain", "ps_5_0");
        D3D12_GRAPHICS_PIPELINE_STATE_DESC description = {};
        description.pRootSignature = skyRootSignature.Get();
        description.VS = {vertex->GetBufferPointer(), vertex->GetBufferSize()};
        description.PS = {pixel->GetBufferPointer(), pixel->GetBufferSize()};
        description.PrimitiveTopologyType = D3D12_PRIMITIVE_TOPOLOGY_TYPE_TRIANGLE;
        description.RTVFormats[0] = DXGI_FORMAT_R8G8B8A8_UNORM;
        description.NumRenderTargets = 1;
        description.DSVFormat = DXGI_FORMAT_D32_FLOAT;
        description.SampleDesc.Count = 1;
        description.SampleMask = UINT_MAX;
        description.BlendState.RenderTarget[0].RenderTargetWriteMask = D3D12_COLOR_WRITE_ENABLE_ALL;
        description.RasterizerState.FillMode = D3D12_FILL_MODE_SOLID;
        description.RasterizerState.CullMode = D3D12_CULL_MODE_NONE;
        description.DepthStencilState.DepthEnable = FALSE;
        description.DepthStencilState.DepthWriteMask = D3D12_DEPTH_WRITE_MASK_ZERO;
        check(device->CreateGraphicsPipelineState(
            &description, IID_PPV_ARGS(&skyPipeline)), "Create sky pipeline");
    }

    void initializeStarRoot() {
        D3D12_ROOT_PARAMETER parameter = {};
        parameter.ParameterType = D3D12_ROOT_PARAMETER_TYPE_CBV;
        parameter.ShaderVisibility = D3D12_SHADER_VISIBILITY_ALL;
        parameter.Descriptor.ShaderRegister = 0;
        D3D12_ROOT_SIGNATURE_DESC description = {};
        description.NumParameters = 1;
        description.pParameters = &parameter;
        description.Flags = D3D12_ROOT_SIGNATURE_FLAG_ALLOW_INPUT_ASSEMBLER_INPUT_LAYOUT;
        ComPtr<ID3DBlob> serialized;
        ComPtr<ID3DBlob> errors;
        check(D3D12SerializeRootSignature(
            &description, D3D_ROOT_SIGNATURE_VERSION_1, &serialized, &errors), "Serialize star root signature");
        check(device->CreateRootSignature(
            0, serialized->GetBufferPointer(), serialized->GetBufferSize(),
            IID_PPV_ARGS(&starRootSignature)), "Create star root signature");
    }

    void initializeStarPipeline() {
        const auto vertex = compileShader("render-dx12/shaders/star.hlsl", "VSMain", "vs_5_0");
        const auto geometry = compileShader("render-dx12/shaders/star.hlsl", "GSMain", "gs_5_0");
        const auto pixel = compileShader("render-dx12/shaders/star.hlsl", "PSMain", "ps_5_0");
        std::array<D3D12_INPUT_ELEMENT_DESC, 3> input = {};
        input[0] = {"POSITION", 0, DXGI_FORMAT_R32G32B32_FLOAT, 0, 0,
                    D3D12_INPUT_CLASSIFICATION_PER_VERTEX_DATA, 0};
        input[1] = {"COLOR", 0, DXGI_FORMAT_R32G32B32_FLOAT, 0, 12,
                    D3D12_INPUT_CLASSIFICATION_PER_VERTEX_DATA, 0};
        input[2] = {"TEXCOORD", 0, DXGI_FORMAT_R32_FLOAT, 0, 24,
                    D3D12_INPUT_CLASSIFICATION_PER_VERTEX_DATA, 0};
        D3D12_GRAPHICS_PIPELINE_STATE_DESC description = {};
        description.pRootSignature = starRootSignature.Get();
        description.VS = {vertex->GetBufferPointer(), vertex->GetBufferSize()};
        description.GS = {geometry->GetBufferPointer(), geometry->GetBufferSize()};
        description.PS = {pixel->GetBufferPointer(), pixel->GetBufferSize()};
        description.InputLayout = {input.data(), static_cast<UINT>(input.size())};
        description.PrimitiveTopologyType = D3D12_PRIMITIVE_TOPOLOGY_TYPE_POINT;
        description.RTVFormats[0] = DXGI_FORMAT_R8G8B8A8_UNORM;
        description.NumRenderTargets = 1;
        description.DSVFormat = DXGI_FORMAT_D32_FLOAT;
        description.SampleDesc.Count = 1;
        description.SampleMask = UINT_MAX;
        auto& blend = description.BlendState.RenderTarget[0];
        blend.BlendEnable = TRUE;
        blend.SrcBlend = D3D12_BLEND_ONE;
        blend.DestBlend = D3D12_BLEND_ONE;
        blend.BlendOp = D3D12_BLEND_OP_ADD;
        blend.SrcBlendAlpha = D3D12_BLEND_ONE;
        blend.DestBlendAlpha = D3D12_BLEND_ONE;
        blend.BlendOpAlpha = D3D12_BLEND_OP_ADD;
        blend.RenderTargetWriteMask = D3D12_COLOR_WRITE_ENABLE_ALL;
        description.RasterizerState.FillMode = D3D12_FILL_MODE_SOLID;
        description.RasterizerState.CullMode = D3D12_CULL_MODE_NONE;
        description.RasterizerState.DepthClipEnable = TRUE;
        description.DepthStencilState.DepthEnable = TRUE;
        description.DepthStencilState.DepthWriteMask = D3D12_DEPTH_WRITE_MASK_ZERO;
        description.DepthStencilState.DepthFunc = D3D12_COMPARISON_FUNC_LESS_EQUAL;
        check(device->CreateGraphicsPipelineState(
            &description, IID_PPV_ARGS(&starPipeline)), "Create star pipeline");
    }

    void uploadSkyTextures(ID3D12CommandQueue* queue, const std::filesystem::path& root) {
        ComPtr<ID3D12CommandAllocator> allocator;
        ComPtr<ID3D12GraphicsCommandList> list;
        check(device->CreateCommandAllocator(
            D3D12_COMMAND_LIST_TYPE_DIRECT, IID_PPV_ARGS(&allocator)), "Create texture allocator");
        check(device->CreateCommandList(
            0, D3D12_COMMAND_LIST_TYPE_DIRECT, allocator.Get(), nullptr,
            IID_PPV_ARGS(&list)), "Create texture command list");
        background = uploadWicTexture(
            device, list.Get(), loadImage(root / "space-panorama.png", backgroundLoaded, false));
        nebula0 = uploadWicTexture(
            device, list.Get(), loadImage(root / "nebula-cyan.png", nebula0Loaded, true));
        nebula1 = uploadWicTexture(
            device, list.Get(), loadImage(root / "nebula-violet.png", nebula1Loaded, true));
        check(list->Close(), "Close texture command list");
        ID3D12CommandList* lists[] = {list.Get()};
        queue->ExecuteCommandLists(1, lists);
        ComPtr<ID3D12Fence> fence;
        check(device->CreateFence(0, D3D12_FENCE_FLAG_NONE, IID_PPV_ARGS(&fence)), "Create texture fence");
        HANDLE event = CreateEventW(nullptr, FALSE, FALSE, nullptr);
        if (!event) throw std::runtime_error("Create texture fence event failed");
        check(queue->Signal(fence.Get(), 1), "Signal texture fence");
        if (fence->GetCompletedValue() < 1) {
            check(fence->SetEventOnCompletion(1, event), "Wait texture fence");
            WaitForSingleObject(event, INFINITE);
        }
        CloseHandle(event);
        background.upload.Reset();
        nebula0.upload.Reset();
        nebula1.upload.Reset();
    }

    void initializeSky(ID3D12CommandQueue* queue, const std::filesystem::path& root) {
        initializeSkyRoot();
        initializeSkyPipeline();
        uploadSkyTextures(queue, root);
        D3D12_DESCRIPTOR_HEAP_DESC heap = {};
        heap.Type = D3D12_DESCRIPTOR_HEAP_TYPE_CBV_SRV_UAV;
        heap.NumDescriptors = 3;
        heap.Flags = D3D12_DESCRIPTOR_HEAP_FLAG_SHADER_VISIBLE;
        check(device->CreateDescriptorHeap(&heap, IID_PPV_ARGS(&skyDescriptors)), "Create sky SRV heap");
        const UINT stride = device->GetDescriptorHandleIncrementSize(D3D12_DESCRIPTOR_HEAP_TYPE_CBV_SRV_UAV);
        auto handle = skyDescriptors->GetCPUDescriptorHandleForHeapStart();
        ID3D12Resource* textures[] = {background.resource.Get(), nebula0.resource.Get(), nebula1.resource.Get()};
        for (ID3D12Resource* texture : textures) {
            D3D12_SHADER_RESOURCE_VIEW_DESC view = {};
            view.Shader4ComponentMapping = D3D12_DEFAULT_SHADER_4_COMPONENT_MAPPING;
            view.Format = DXGI_FORMAT_R8G8B8A8_UNORM;
            view.ViewDimension = D3D12_SRV_DIMENSION_TEXTURE2D;
            view.Texture2D.MipLevels = 1;
            device->CreateShaderResourceView(texture, &view, handle);
            handle.ptr += stride;
        }
        for (auto& constants : skyConstants) {
            constants = createUploadBuffer(device, 256);
        }
    }

    void initializeStars() {
        const auto catalog = StarCatalog::load("render-dx12/assets/render/stars.csv", &warnings);
        baseStars.reserve(catalog.stars.size());
        for (const auto& star : catalog.stars) {
            BaseStar base = {};
            base.direction = starDirection(star);
            base.distance = starRenderDistance(star);
            if (star.colorIndex && *star.colorIndex <= 0.0) base.color = {0.70f, 0.82f, 1.0f};
            else if (!star.colorIndex || *star.colorIndex <= 0.65) base.color = {1.0f, 0.96f, 0.90f};
            else if (*star.colorIndex <= 1.2) base.color = {1.0f, 0.82f, 0.55f};
            else base.color = {1.0f, 0.55f, 0.35f};
            base.size = std::clamp(static_cast<float>(8.0 / (star.magnitude + 2.0)), 1.2f, 5.0f);
            baseStars.push_back(base);
        }
        if (baseStars.empty()) return;
        initializeStarRoot();
        initializeStarPipeline();
        uploadStars.resize(baseStars.size());
        for (auto& constants : starConstants) constants = createUploadBuffer(device, 256);
        for (auto& vertices : starVertices) {
            vertices = createUploadBuffer(device, baseStars.size() * sizeof(StarVertex));
        }
    }

    void initialize(
        ID3D12Device* owner,
        ID3D12CommandQueue* queue,
        const std::filesystem::path& assetRoot,
        const SkyOptions& settings) {
        device = owner;
        options = settings;
        std::filesystem::create_directories("render-dx12/build");
        warnings.open("render-dx12/build/render-warnings.txt", std::ios::trunc);
        if (options.skyEnabled) initializeSky(queue, assetRoot);
        if (options.starsEnabled) initializeStars();
    }

    void drawSky(
        ID3D12GraphicsCommandList* list,
        unsigned frameIndex,
        const OrbitCamera& camera,
        const XMFLOAT3& target,
        float aspect,
        long long tick) {
        if (!options.skyEnabled || !backgroundLoaded || !skyPipeline) return;
        DirectX::XMMATRIX view = camera.view(target);
        view.r[3] = DirectX::XMVectorSet(0, 0, 0, 1);
        const XMMATRIX inverse = DirectX::XMMatrixInverse(
            nullptr, DirectX::XMMatrixMultiply(view, camera.projection(aspect)));
        SkyConstants constants;
        DirectX::XMStoreFloat4x4(&constants.inverseViewProjection, inverse);
        constants.brightness = options.brightness;
        constants.saturation = options.saturation;
        constants.timeSeconds = static_cast<float>(tick / 30.0);
        constants.nebulaEnabled0 = nebula0Loaded ? 1.0f : 0.0f;
        constants.nebulaEnabled1 = nebula1Loaded ? 1.0f : 0.0f;
        writeBuffer(skyConstants[frameIndex].Get(), &constants, sizeof(constants));
        list->SetPipelineState(skyPipeline.Get());
        list->SetGraphicsRootSignature(skyRootSignature.Get());
        list->SetGraphicsRootConstantBufferView(
            0, skyConstants[frameIndex]->GetGPUVirtualAddress());
        ID3D12DescriptorHeap* heaps[] = {skyDescriptors.Get()};
        list->SetDescriptorHeaps(1, heaps);
        list->SetGraphicsRootDescriptorTable(
            1, skyDescriptors->GetGPUDescriptorHandleForHeapStart());
        list->IASetPrimitiveTopology(D3D_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
        list->DrawInstanced(3, 1, 0, 0);
    }

    void drawStars(
        ID3D12GraphicsCommandList* list,
        unsigned frameIndex,
        const OrbitCamera& camera,
        const XMFLOAT3& target,
        float aspect,
        int width,
        int height) {
        if (!options.starsEnabled || baseStars.empty() || !starPipeline) return;
        const XMFLOAT3 cameraPosition = camera.position(target);
        const float saturation = options.saturation;
        const float sizeScale = std::sqrt(options.brightness);
        for (std::size_t index = 0; index < baseStars.size(); ++index) {
            const auto& base = baseStars[index];
            auto& output = uploadStars[index];
            output.position = starApparentPosition(
                base.direction, base.distance, cameraPosition, options.parallaxGain);
            const float luminance = 0.2126f * base.color.x + 0.7152f * base.color.y + 0.0722f * base.color.z;
            output.color = {
                luminance + (base.color.x - luminance) * saturation,
                luminance + (base.color.y - luminance) * saturation,
                luminance + (base.color.z - luminance) * saturation,
            };
            output.size = std::clamp(base.size * sizeScale, 0.0f, 8.0f);
        }
        const SIZE_T bytes = uploadStars.size() * sizeof(StarVertex);
        writeBuffer(starVertices[frameIndex].Get(), uploadStars.data(), bytes);
        StarConstants constants;
        DirectX::XMStoreFloat4x4(&constants.viewProjection, camera.viewProjection(aspect, target));
        constants.viewportWidth = static_cast<float>(width);
        constants.viewportHeight = static_cast<float>(height);
        constants.glow = options.glow;
        writeBuffer(starConstants[frameIndex].Get(), &constants, sizeof(constants));
        D3D12_VERTEX_BUFFER_VIEW view = {};
        view.BufferLocation = starVertices[frameIndex]->GetGPUVirtualAddress();
        view.SizeInBytes = static_cast<UINT>(bytes);
        view.StrideInBytes = sizeof(StarVertex);
        list->SetPipelineState(starPipeline.Get());
        list->SetGraphicsRootSignature(starRootSignature.Get());
        list->SetGraphicsRootConstantBufferView(
            0, starConstants[frameIndex]->GetGPUVirtualAddress());
        list->IASetPrimitiveTopology(D3D_PRIMITIVE_TOPOLOGY_POINTLIST);
        list->IASetVertexBuffers(0, 1, &view);
        list->IASetIndexBuffer(nullptr);
        list->DrawInstanced(static_cast<UINT>(uploadStars.size()), 1, 0, 0);
    }
};

SkyRenderer::SkyRenderer() : impl_(std::make_unique<Impl>()) {}
SkyRenderer::~SkyRenderer() = default;
void SkyRenderer::initialize(
    ID3D12Device* device,
    ID3D12CommandQueue* queue,
    const std::filesystem::path& root,
    const SkyOptions& options) {
    impl_->initialize(device, queue, root, options);
}
void SkyRenderer::drawSky(
    ID3D12GraphicsCommandList* list,
    unsigned frame,
    const OrbitCamera& camera,
    const DirectX::XMFLOAT3& target,
    float aspect,
    long long tick) {
    impl_->drawSky(list, frame, camera, target, aspect, tick);
}
void SkyRenderer::drawStars(
    ID3D12GraphicsCommandList* list,
    unsigned frame,
    const OrbitCamera& camera,
    const DirectX::XMFLOAT3& target,
    float aspect,
    int width,
    int height) {
    impl_->drawStars(list, frame, camera, target, aspect, width, height);
}
int SkyRenderer::skyTextureCount() const { return impl_->textureCount; }
std::size_t SkyRenderer::starCount() const { return impl_->baseStars.size(); }
