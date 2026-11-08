#include "dx/SkyRenderer.h"

#include <algorithm>
#include <cstring>
#include <d3dcompiler.h>
#include <fstream>
#include <stdexcept>
#include <string>
#include <wrl.h>

#include "dx/TextureLoader.h"

namespace {
using Microsoft::WRL::ComPtr;
using DirectX::XMFLOAT3;
using DirectX::XMFLOAT4;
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
    const auto cached = outputDirectory / (source.stem().string() + "-" + entry + ".cso");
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

float colorChannel(unsigned color, unsigned shift) {
    return static_cast<float>((color >> shift) & 0xFF) / 255.0f;
}

XMFLOAT4 paletteColor(unsigned color) {
    return {colorChannel(color, 16), colorChannel(color, 8), colorChannel(color, 0), 0.0f};
}

struct SkyConstants {
    XMFLOAT4X4 inverseViewProjection;
    float brightness = 1;
    float saturation = 1;
    float timeSeconds = 0;
    int mode = 1;
    float nebulaEnabled[2] = {0, 0};
    int quality = 0;
    float skySeed = 1337;
    XMFLOAT3 viewForward = {0, 0, -1};
    float nebulaIntensity = 1;
    float starIntensity = 1;
    float parallaxStrength = 1;
    int nebulaCount = 0;
    int starCount = 0;
    XMFLOAT4 palette[7] = {};
    XMFLOAT4 nebulaA[kMaxNebulaLayers] = {};
    XMFLOAT4 nebulaB[kMaxNebulaLayers] = {};
    XMFLOAT4 nebulaC[kMaxNebulaLayers] = {};
    XMFLOAT4 nebulaD[kMaxNebulaLayers] = {};
    XMFLOAT4 starA[kMaxStarLayers] = {};
    XMFLOAT4 starB[kMaxStarLayers] = {};
    XMFLOAT4 starC[kMaxStarLayers] = {};
    XMFLOAT4 galaxyA = {};
    XMFLOAT4 galaxyB = {};
    XMFLOAT4 galaxyC = {};
    XMFLOAT4 galaxyD = {};
    XMFLOAT4 galaxyE = {};
    XMFLOAT3 cameraPosition = {0, 0, 0};
    float layeredPadding = 0;
    XMFLOAT4 layeredA[kMaxNebulaLayers] = {};
    XMFLOAT4 layeredB[kMaxNebulaLayers] = {};
    DirectX::XMINT4 layeredOrder[2] = {};
};
static_assert(sizeof(SkyConstants) == 896, "Sky constant buffer must match HLSL packing");
}

struct SkyRenderer::Impl {
    ID3D12Device* device = nullptr;
    SkyOptions options;
    int textureCount = 0;
    bool backgroundLoaded = false;
    bool nebula0Loaded = false;
    bool nebula1Loaded = false;
    bool nebula2Loaded = false;
    bool galaxyLoaded = false;
    std::ofstream warnings;
    std::unique_ptr<SkyProfileStore> profileStore;

    ComPtr<ID3D12RootSignature> skyRootSignature;
    ComPtr<ID3D12RootSignature> proceduralRootSignature;
    ComPtr<ID3D12PipelineState> skyPipeline;
    ComPtr<ID3D12PipelineState> proceduralPipeline;
    ComPtr<ID3D12DescriptorHeap> skyDescriptors;
    ComPtr<ID3D12Resource> skyConstants[kFrameCount];
    GpuTexture background;
    GpuTexture nebula0;
    GpuTexture nebula1;
    GpuTexture nebula2;
    GpuTexture galaxyTexture;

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
        range.NumDescriptors = 5;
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

    void initializeProceduralRoot() {
        D3D12_ROOT_PARAMETER parameter = {};
        parameter.ParameterType = D3D12_ROOT_PARAMETER_TYPE_CBV;
        parameter.ShaderVisibility = D3D12_SHADER_VISIBILITY_PIXEL;
        parameter.Descriptor.ShaderRegister = 0;
        D3D12_ROOT_SIGNATURE_DESC description = {};
        description.NumParameters = 1;
        description.pParameters = &parameter;
        ComPtr<ID3DBlob> serialized;
        ComPtr<ID3DBlob> errors;
        check(D3D12SerializeRootSignature(
            &description, D3D_ROOT_SIGNATURE_VERSION_1, &serialized, &errors), "Serialize procedural sky root signature");
        check(device->CreateRootSignature(
            0, serialized->GetBufferPointer(), serialized->GetBufferSize(),
            IID_PPV_ARGS(&proceduralRootSignature)), "Create procedural sky root signature");
    }

    ComPtr<ID3D12PipelineState> createPipeline(ID3D12RootSignature* root, const char* name) {
        const auto vertex = compileShader("render-dx12/shaders/sky.hlsl", "VSMain", "vs_5_0");
        const char* pixelEntry = root == proceduralRootSignature.Get() ? "PSProcedural" : "PSMain";
        const auto pixel = compileShader("render-dx12/shaders/sky.hlsl", pixelEntry, "ps_5_0");
        D3D12_GRAPHICS_PIPELINE_STATE_DESC description = {};
        description.pRootSignature = root;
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
        ComPtr<ID3D12PipelineState> pipeline;
        check(device->CreateGraphicsPipelineState(&description, IID_PPV_ARGS(&pipeline)), name);
        return pipeline;
    }

    void uploadSkyTextures(ID3D12CommandQueue* queue, const std::filesystem::path& root) {
        ComPtr<ID3D12CommandAllocator> allocator;
        ComPtr<ID3D12GraphicsCommandList> list;
        check(device->CreateCommandAllocator(
            D3D12_COMMAND_LIST_TYPE_DIRECT, IID_PPV_ARGS(&allocator)), "Create texture allocator");
        check(device->CreateCommandList(
            0, D3D12_COMMAND_LIST_TYPE_DIRECT, allocator.Get(), nullptr,
            IID_PPV_ARGS(&list)), "Create texture command list");
        if (options.mode == SkyMode::Layered) {
            background = uploadWicTexture(device, list.Get(), loadImage(
                root / "layered" / "far-haze.png", backgroundLoaded, false));
            nebula0 = uploadWicTexture(device, list.Get(), loadImage(
                root / "layered" / "main-emission.png", nebula0Loaded, false));
            nebula1 = uploadWicTexture(device, list.Get(), loadImage(
                root / "layered" / "dust.png", nebula1Loaded, false));
            nebula2 = uploadWicTexture(device, list.Get(), loadImage(
                root / "layered" / "near-filaments.png", nebula2Loaded, false));
            galaxyTexture = uploadWicTexture(device, list.Get(), loadImage(
                root / "layered" / "galaxy.png", galaxyLoaded, true));
        } else {
            background = uploadWicTexture(
                device, list.Get(), loadImage(root / "space-panorama.png", backgroundLoaded, false));
            nebula0 = uploadWicTexture(
                device, list.Get(), loadImage(root / "nebula-cyan.png", nebula0Loaded, true));
            nebula1 = uploadWicTexture(
                device, list.Get(), loadImage(root / "nebula-violet.png", nebula1Loaded, true));
            nebula2 = uploadWicTexture(device, list.Get(), solidImage(0, 0, 0, 0));
            galaxyTexture = uploadWicTexture(device, list.Get(), solidImage(0, 0, 0, 0));
        }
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
        nebula2.upload.Reset();
        galaxyTexture.upload.Reset();
    }

    void initializeTextureDescriptors() {
        D3D12_DESCRIPTOR_HEAP_DESC heap = {};
        heap.Type = D3D12_DESCRIPTOR_HEAP_TYPE_CBV_SRV_UAV;
        heap.NumDescriptors = 5;
        heap.Flags = D3D12_DESCRIPTOR_HEAP_FLAG_SHADER_VISIBLE;
        check(device->CreateDescriptorHeap(&heap, IID_PPV_ARGS(&skyDescriptors)), "Create sky SRV heap");
        const UINT stride = device->GetDescriptorHandleIncrementSize(D3D12_DESCRIPTOR_HEAP_TYPE_CBV_SRV_UAV);
        auto handle = skyDescriptors->GetCPUDescriptorHandleForHeapStart();
        ID3D12Resource* textures[] = {
            background.resource.Get(), nebula0.resource.Get(), nebula1.resource.Get(),
            nebula2.resource.Get(), galaxyTexture.resource.Get(),
        };
        for (ID3D12Resource* texture : textures) {
            D3D12_SHADER_RESOURCE_VIEW_DESC view = {};
            view.Shader4ComponentMapping = D3D12_DEFAULT_SHADER_4_COMPONENT_MAPPING;
            view.Format = DXGI_FORMAT_R8G8B8A8_UNORM;
            view.ViewDimension = D3D12_SRV_DIMENSION_TEXTURE2D;
            view.Texture2D.MipLevels = 1;
            device->CreateShaderResourceView(texture, &view, handle);
            handle.ptr += stride;
        }
    }

    void initializeSky(ID3D12CommandQueue* queue, const std::filesystem::path& root) {
        if (options.mode == SkyMode::Procedural) {
            initializeProceduralRoot();
            proceduralPipeline = createPipeline(proceduralRootSignature.Get(), "Create procedural sky pipeline");
        } else {
            initializeSkyRoot();
            skyPipeline = createPipeline(skyRootSignature.Get(), "Create sky pipeline");
            uploadSkyTextures(queue, root);
            initializeTextureDescriptors();
        }
        for (auto& constants : skyConstants) constants = createUploadBuffer(device, 1024);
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
        const auto profilePath = options.profilePath.empty() ? assetRoot / "sky-profile.json" : options.profilePath;
        SkyProfile initial;
        try {
            initial = loadDefaultSkyProfile(profilePath);
        } catch (const std::exception& error) {
            warnings << "Sky profile was not loaded: " << profilePath.string() << ": " << error.what() << '\n';
            initial = parseSkyProfile(R"({"version":1})");
        }
        profileStore = std::make_unique<SkyProfileStore>(
            std::move(initial), profilePath, options.watchProfile, &warnings);
        if (options.skyEnabled) initializeSky(queue, assetRoot);
    }

    void packProfile(SkyConstants& constants, const SkyProfile& profile) {
        constants.skySeed = static_cast<float>(profile.seed);
        constants.nebulaIntensity = profile.nebulaIntensity;
        constants.starIntensity = profile.starIntensity;
        constants.parallaxStrength = profile.parallaxStrength;
        constants.palette[0] = paletteColor(profile.palette.voidColor);
        constants.palette[1] = paletteColor(profile.palette.shadow);
        constants.palette[2] = paletteColor(profile.palette.mid);
        constants.palette[3] = paletteColor(profile.palette.core);
        constants.palette[4] = paletteColor(profile.palette.accent);
        constants.palette[5] = paletteColor(profile.palette.starWarm);
        constants.palette[6] = paletteColor(profile.palette.starCool);
        constants.nebulaCount = static_cast<int>(std::min(
            profile.nebulaLayers.size(), options.quality == SkyQuality::Lite ? size_t{2} : kMaxNebulaLayers));
        for (size_t index = 0; index < kMaxNebulaLayers; ++index) {
            if (index < profile.nebulaLayers.size()) {
                const auto& layer = profile.nebulaLayers[index];
                constants.nebulaA[index] = {layer.depth, layer.parallax, layer.scale, layer.density};
                constants.nebulaB[index] = {layer.opacity, layer.warp, static_cast<float>(layer.detail), layer.rotationDegreesPerSecond};
                constants.nebulaC[index] = {layer.driftPerSecond[0], layer.driftPerSecond[1], layer.driftPerSecond[2], layer.evolutionSpeed};
                constants.nebulaD[index] = {layer.colorWeights[0], layer.colorWeights[1], layer.colorWeights[2], layer.enabled ? 1.0f : 0.0f};
            }
            if (index < profile.layeredSky.layers.size()) {
                const auto& layer = profile.layeredSky.layers[index];
                constants.layeredA[index] = {
                    layer.depth, layer.opacity, layer.rotationDegreesPerSecond, layer.enabled ? 1.0f : 0.0f,
                };
                constants.layeredB[index] = {
                    layer.driftPerSecond[0], layer.driftPerSecond[1], layer.driftPerSecond[2],
                    layer.blend == LayeredBlend::Additive ? 1.0f : 0.0f,
                };
            }
        }
        const auto order = layeredCompositionOrder(profile.layeredSky);
        for (size_t index = 0; index < order.size(); ++index) {
            (&constants.layeredOrder[index / 4].x)[index % 4] = order[index];
        }

        const auto& stars = options.mode == SkyMode::Layered ? profile.layeredSky.stars : profile.starLayers;
        constants.starCount = static_cast<int>(std::min(stars.size(), kMaxStarLayers));
        for (size_t index = 0; index < stars.size() && index < kMaxStarLayers; ++index) {
            const auto& layer = stars[index];
            constants.starA[index] = {layer.density, layer.size, layer.brightness, layer.depth};
            constants.starB[index] = {layer.parallax, layer.rotationDegreesPerSecond, static_cast<float>(layer.seedOffset), layer.enabled ? 1.0f : 0.0f};
            constants.starC[index] = {layer.driftPerSecond[0], layer.driftPerSecond[1], layer.driftPerSecond[2], 0.0f};
        }
        if (options.mode == SkyMode::Layered) {
            const auto& galaxy = profile.layeredSky.galaxy;
            constants.galaxyA = {galaxy.center[0], galaxy.center[1], galaxy.center[2], galaxy.enabled ? 1.0f : 0.0f};
            constants.galaxyB = {galaxy.depth, 0.0f, galaxy.angularSizeDegrees, galaxy.tiltDegrees};
            constants.galaxyC = {galaxy.rollDegrees, 0.0f, 0.0f, galaxy.opacity};
            constants.galaxyD = {0.0f, 0.0f, galaxy.rotationDegreesPerSecond, 0.0f};
            constants.galaxyE = {galaxy.driftPerSecond[0], galaxy.driftPerSecond[1], galaxy.driftPerSecond[2], 0.0f};
        } else {
            const auto& galaxy = profile.galaxy;
            constants.galaxyA = {galaxy.center[0], galaxy.center[1], galaxy.center[2], galaxy.enabled ? 1.0f : 0.0f};
            constants.galaxyB = {galaxy.depth, galaxy.parallax, galaxy.angularSizeDegrees, galaxy.tiltDegrees};
            constants.galaxyC = {galaxy.rollDegrees, static_cast<float>(galaxy.arms), galaxy.twist, galaxy.core};
            constants.galaxyD = {galaxy.disk, galaxy.dust, galaxy.rotationDegreesPerSecond, static_cast<float>(galaxy.seedOffset)};
            constants.galaxyE = {galaxy.driftPerSecond[0], galaxy.driftPerSecond[1], galaxy.driftPerSecond[2], 0.0f};
        }
    }

    void drawSky(
        ID3D12GraphicsCommandList* list,
        unsigned frameIndex,
        const OrbitCamera& camera,
        const XMFLOAT3& target,
        float aspect,
        long long tick) {
        const bool procedural = options.mode == SkyMode::Procedural;
        const bool layered = options.mode == SkyMode::Layered;
        const auto& profile = profileStore->current();
        const bool missingLayer = layered && (!nebula0Loaded || !nebula1Loaded || !nebula2Loaded ||
            (profile.layeredSky.galaxy.enabled && !galaxyLoaded));
        if (!options.skyEnabled || (!procedural && !backgroundLoaded) || missingLayer ||
            (procedural ? !proceduralPipeline : !skyPipeline)) return;
        DirectX::XMMATRIX view = camera.view(target);
        SkyConstants constants = {};
        const XMMATRIX cameraInverse = DirectX::XMMatrixInverse(nullptr, view);
        DirectX::XMStoreFloat3(&constants.cameraPosition, cameraInverse.r[3]);
        view.r[3] = DirectX::XMVectorSet(0, 0, 0, 1);
        const XMMATRIX inverseView = DirectX::XMMatrixInverse(nullptr, view);
        const XMMATRIX inverse = DirectX::XMMatrixInverse(
            nullptr, DirectX::XMMatrixMultiply(view, camera.projection(aspect)));
        DirectX::XMStoreFloat4x4(&constants.inverseViewProjection, inverse);
        const auto forward = DirectX::XMVector3Normalize(DirectX::XMVector3TransformNormal(
            DirectX::XMVectorSet(0, 0, -1, 0), inverseView));
        DirectX::XMStoreFloat3(&constants.viewForward, forward);
        constants.brightness = options.brightness;
        constants.saturation = options.saturation;
        constants.timeSeconds = static_cast<float>(tick / 30.0) * profile.animationSpeed;
        constants.mode = procedural ? 1 : layered ? 2 : 0;
        constants.quality = options.quality == SkyQuality::Lite ? 1 : 0;
        constants.nebulaEnabled[0] = nebula0Loaded ? 1.0f : 0.0f;
        constants.nebulaEnabled[1] = nebula1Loaded ? 1.0f : 0.0f;
        if (options.mode != SkyMode::Texture) packProfile(constants, profile);
        writeBuffer(skyConstants[frameIndex].Get(), &constants, sizeof(constants));
        list->SetPipelineState(procedural ? proceduralPipeline.Get() : skyPipeline.Get());
        list->SetGraphicsRootSignature(procedural ? proceduralRootSignature.Get() : skyRootSignature.Get());
        list->SetGraphicsRootConstantBufferView(0, skyConstants[frameIndex]->GetGPUVirtualAddress());
        if (!procedural) {
            ID3D12DescriptorHeap* heaps[] = {skyDescriptors.Get()};
            list->SetDescriptorHeaps(1, heaps);
            list->SetGraphicsRootDescriptorTable(1, skyDescriptors->GetGPUDescriptorHandleForHeapStart());
        }
        list->IASetPrimitiveTopology(D3D_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
        list->DrawInstanced(3, 1, 0, 0);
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
int SkyRenderer::skyTextureCount() const { return impl_->textureCount; }
