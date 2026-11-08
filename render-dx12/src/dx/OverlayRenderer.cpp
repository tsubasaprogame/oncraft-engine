#include "dx/OverlayRenderer.h"

#include "presentation/OverlayVisibility.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <d2d1.h>
#include <d3dcompiler.h>
#include <dwrite.h>
#include <filesystem>
#include <stdexcept>
#include <string>
#include <wincodec.h>
#include <wrl.h>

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
    properties.CPUPageProperty = D3D12_CPU_PAGE_PROPERTY_UNKNOWN;
    properties.MemoryPoolPreference = D3D12_MEMORY_POOL_UNKNOWN;
    properties.CreationNodeMask = 1;
    properties.VisibleNodeMask = 1;
    return properties;
}

ComPtr<ID3DBlob> compileShader(const char* entry, const char* target) {
    const std::filesystem::path source = "render-dx12/shaders/overlay.hlsl";
    const std::filesystem::path outputDirectory = "render-dx12/build/shaders";
    std::filesystem::create_directories(outputDirectory);
    const auto cached = outputDirectory / (std::string("overlay-") + entry + ".cso");
    std::error_code sourceTimeError;
    std::error_code cacheTimeError;
    const auto sourceTime = std::filesystem::last_write_time(source, sourceTimeError);
    const auto cacheTime = std::filesystem::last_write_time(cached, cacheTimeError);
    ComPtr<ID3DBlob> blob;
    if (!sourceTimeError && !cacheTimeError && cacheTime >= sourceTime &&
        SUCCEEDED(D3DReadFileToBlob(cached.c_str(), &blob))) return blob;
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
        throw std::runtime_error("overlay.hlsl: " + details);
    }
    check(D3DWriteBlobToFile(blob.Get(), cached.c_str(), TRUE), "Cache overlay shader");
    return blob;
}

std::wstring widen(const std::string& text) {
    if (text.empty()) return {};
    const int size = MultiByteToWideChar(CP_UTF8, 0, text.data(), static_cast<int>(text.size()), nullptr, 0);
    if (size <= 0) return std::wstring(text.begin(), text.end());
    std::wstring result(static_cast<std::size_t>(size), L'\0');
    MultiByteToWideChar(CP_UTF8, 0, text.data(), static_cast<int>(text.size()), result.data(), size);
    return result;
}
}

struct OverlayRenderer::Impl {
    ID3D12Device* device = nullptr;
    int width = 0;
    int height = 0;
    RenderOrigin origin;
    UINT uploadRowPitch = 0;
    bool isReady = false;

    ComPtr<ID3D12RootSignature> rootSignature;
    ComPtr<ID3D12PipelineState> pipeline;
    ComPtr<ID3D12DescriptorHeap> descriptorHeap;
    ComPtr<ID3D12Resource> texture;
    ComPtr<ID3D12Resource> upload;
    LocationModel cachedLocation;
    CombatModel cachedCombat;
    bool cacheValid = false;

    ComPtr<IWICImagingFactory> wicFactory;
    ComPtr<IWICBitmap> bitmap;
    ComPtr<ID2D1Factory> d2dFactory;
    ComPtr<ID2D1RenderTarget> renderTarget;
    ComPtr<ID2D1SolidColorBrush> brush;
    ComPtr<IDWriteFactory> writeFactory;

    void initialize(ID3D12Device* owner) {
        device = owner;
        check(CoCreateInstance(
            CLSID_WICImagingFactory, nullptr, CLSCTX_INPROC_SERVER,
            IID_PPV_ARGS(&wicFactory)), "Create overlay WIC factory");
        check(D2D1CreateFactory(
            D2D1_FACTORY_TYPE_SINGLE_THREADED, IID_PPV_ARGS(&d2dFactory)), "Create D2D factory");
        check(DWriteCreateFactory(
            DWRITE_FACTORY_TYPE_SHARED, __uuidof(IDWriteFactory),
            reinterpret_cast<IUnknown**>(writeFactory.GetAddressOf())), "Create DirectWrite factory");

        D3D12_DESCRIPTOR_RANGE range = {};
        range.RangeType = D3D12_DESCRIPTOR_RANGE_TYPE_SRV;
        range.NumDescriptors = 1;
        range.OffsetInDescriptorsFromTableStart = D3D12_DESCRIPTOR_RANGE_OFFSET_APPEND;
        D3D12_ROOT_PARAMETER parameter = {};
        parameter.ParameterType = D3D12_ROOT_PARAMETER_TYPE_DESCRIPTOR_TABLE;
        parameter.ShaderVisibility = D3D12_SHADER_VISIBILITY_PIXEL;
        parameter.DescriptorTable.NumDescriptorRanges = 1;
        parameter.DescriptorTable.pDescriptorRanges = &range;
        D3D12_STATIC_SAMPLER_DESC sampler = {};
        sampler.Filter = D3D12_FILTER_MIN_MAG_LINEAR_MIP_POINT;
        sampler.AddressU = D3D12_TEXTURE_ADDRESS_MODE_CLAMP;
        sampler.AddressV = D3D12_TEXTURE_ADDRESS_MODE_CLAMP;
        sampler.AddressW = D3D12_TEXTURE_ADDRESS_MODE_CLAMP;
        sampler.ShaderVisibility = D3D12_SHADER_VISIBILITY_PIXEL;
        D3D12_ROOT_SIGNATURE_DESC root = {};
        root.NumParameters = 1;
        root.pParameters = &parameter;
        root.NumStaticSamplers = 1;
        root.pStaticSamplers = &sampler;
        ComPtr<ID3DBlob> serialized;
        ComPtr<ID3DBlob> errors;
        check(D3D12SerializeRootSignature(
            &root, D3D_ROOT_SIGNATURE_VERSION_1, &serialized, &errors), "Serialize overlay root signature");
        check(device->CreateRootSignature(
            0, serialized->GetBufferPointer(), serialized->GetBufferSize(),
            IID_PPV_ARGS(&rootSignature)), "Create overlay root signature");

        const auto vertex = compileShader("VSMain", "vs_5_0");
        const auto pixel = compileShader("PSMain", "ps_5_0");
        D3D12_GRAPHICS_PIPELINE_STATE_DESC description = {};
        description.pRootSignature = rootSignature.Get();
        description.VS = {vertex->GetBufferPointer(), vertex->GetBufferSize()};
        description.PS = {pixel->GetBufferPointer(), pixel->GetBufferSize()};
        description.PrimitiveTopologyType = D3D12_PRIMITIVE_TOPOLOGY_TYPE_TRIANGLE;
        description.RTVFormats[0] = DXGI_FORMAT_R8G8B8A8_UNORM;
        description.NumRenderTargets = 1;
        description.DSVFormat = DXGI_FORMAT_D32_FLOAT;
        description.SampleDesc.Count = 1;
        description.SampleMask = UINT_MAX;
        auto& blend = description.BlendState.RenderTarget[0];
        blend.BlendEnable = TRUE;
        blend.SrcBlend = D3D12_BLEND_ONE;
        blend.DestBlend = D3D12_BLEND_INV_SRC_ALPHA;
        blend.BlendOp = D3D12_BLEND_OP_ADD;
        blend.SrcBlendAlpha = D3D12_BLEND_ONE;
        blend.DestBlendAlpha = D3D12_BLEND_INV_SRC_ALPHA;
        blend.BlendOpAlpha = D3D12_BLEND_OP_ADD;
        blend.RenderTargetWriteMask = D3D12_COLOR_WRITE_ENABLE_ALL;
        description.RasterizerState.FillMode = D3D12_FILL_MODE_SOLID;
        description.RasterizerState.CullMode = D3D12_CULL_MODE_NONE;
        description.DepthStencilState.DepthEnable = FALSE;
        description.DepthStencilState.DepthWriteMask = D3D12_DEPTH_WRITE_MASK_ZERO;
        check(device->CreateGraphicsPipelineState(
            &description, IID_PPV_ARGS(&pipeline)), "Create overlay pipeline");
        isReady = true;
    }

    void resize(int newWidth, int newHeight) {
        width = std::max(1, newWidth);
        height = std::max(1, newHeight);
        cacheValid = false;
        brush.Reset();
        renderTarget.Reset();
        bitmap.Reset();
        texture.Reset();
        upload.Reset();
        descriptorHeap.Reset();

        check(wicFactory->CreateBitmap(
            static_cast<UINT>(width), static_cast<UINT>(height), GUID_WICPixelFormat32bppPBGRA,
            WICBitmapCacheOnLoad, &bitmap), "Create overlay WIC bitmap");
        auto properties = D2D1::RenderTargetProperties(
            D2D1_RENDER_TARGET_TYPE_DEFAULT,
            D2D1::PixelFormat(DXGI_FORMAT_B8G8R8A8_UNORM, D2D1_ALPHA_MODE_PREMULTIPLIED),
            96.0f, 96.0f);
        check(d2dFactory->CreateWicBitmapRenderTarget(
            bitmap.Get(), &properties, &renderTarget), "Create D2D bitmap target");
        check(renderTarget->CreateSolidColorBrush({}, &brush), "Create overlay brush");

        D3D12_RESOURCE_DESC description = {};
        description.Dimension = D3D12_RESOURCE_DIMENSION_TEXTURE2D;
        description.Width = static_cast<UINT64>(width);
        description.Height = static_cast<UINT>(height);
        description.DepthOrArraySize = 1;
        description.MipLevels = 1;
        description.Format = DXGI_FORMAT_R8G8B8A8_UNORM;
        description.SampleDesc.Count = 1;
        const auto defaultHeap = heapProperties(D3D12_HEAP_TYPE_DEFAULT);
        check(device->CreateCommittedResource(
            &defaultHeap, D3D12_HEAP_FLAG_NONE, &description, D3D12_RESOURCE_STATE_PIXEL_SHADER_RESOURCE,
            nullptr, IID_PPV_ARGS(&texture)), "Create overlay texture");

        D3D12_PLACED_SUBRESOURCE_FOOTPRINT footprint = {};
        UINT rows = 0;
        UINT64 rowBytes = 0;
        UINT64 totalBytes = 0;
        device->GetCopyableFootprints(&description, 0, 1, 0, &footprint, &rows, &rowBytes, &totalBytes);
        uploadRowPitch = footprint.Footprint.RowPitch;
        D3D12_RESOURCE_DESC buffer = {};
        buffer.Dimension = D3D12_RESOURCE_DIMENSION_BUFFER;
        buffer.Width = totalBytes;
        buffer.Height = 1;
        buffer.DepthOrArraySize = 1;
        buffer.MipLevels = 1;
        buffer.SampleDesc.Count = 1;
        buffer.Layout = D3D12_TEXTURE_LAYOUT_ROW_MAJOR;
        const auto uploadHeap = heapProperties(D3D12_HEAP_TYPE_UPLOAD);
        check(device->CreateCommittedResource(
            &uploadHeap, D3D12_HEAP_FLAG_NONE, &buffer, D3D12_RESOURCE_STATE_GENERIC_READ,
            nullptr, IID_PPV_ARGS(&upload)), "Create overlay upload buffer");

        D3D12_DESCRIPTOR_HEAP_DESC heap = {};
        heap.Type = D3D12_DESCRIPTOR_HEAP_TYPE_CBV_SRV_UAV;
        heap.NumDescriptors = 1;
        heap.Flags = D3D12_DESCRIPTOR_HEAP_FLAG_SHADER_VISIBLE;
        check(device->CreateDescriptorHeap(&heap, IID_PPV_ARGS(&descriptorHeap)), "Create overlay SRV heap");
        D3D12_SHADER_RESOURCE_VIEW_DESC view = {};
        view.Shader4ComponentMapping = D3D12_DEFAULT_SHADER_4_COMPONENT_MAPPING;
        view.Format = DXGI_FORMAT_R8G8B8A8_UNORM;
        view.ViewDimension = D3D12_SRV_DIMENSION_TEXTURE2D;
        view.Texture2D.MipLevels = 1;
        device->CreateShaderResourceView(
            texture.Get(), &view, descriptorHeap->GetCPUDescriptorHandleForHeapStart());
    }

    void color(float red, float green, float blue, float alpha) {
        brush->SetColor({red, green, blue, alpha});
    }

    void rect(float x, float y, float rectWidth, float rectHeight) {
        if (rectWidth <= 0 || rectHeight <= 0) return;
        renderTarget->FillRectangle({x, y, x + rectWidth, y + rectHeight}, brush.Get());
    }

    void outline(float x, float y, float rectWidth, float rectHeight, float thickness = 1.5f) {
        renderTarget->DrawRectangle({x, y, x + rectWidth, y + rectHeight}, brush.Get(), thickness);
    }

    void line(float x1, float y1, float x2, float y2, float thickness = 1.5f) {
        renderTarget->DrawLine({x1, y1}, {x2, y2}, brush.Get(), thickness);
    }

    void circle(float x, float y, float radius, float thickness = 1.5f) {
        renderTarget->DrawEllipse({{x, y}, radius, radius}, brush.Get(), thickness);
    }

    void color(const Rgba& rgba) {
        color(rgba.red, rgba.green, rgba.blue, rgba.alpha);
    }

    std::optional<DirectX::XMFLOAT2> project(
        const Point& point,
        const OrbitCamera& camera,
        const DirectX::XMFLOAT3& target,
        float height = 0.65f) const {
        DirectX::XMFLOAT2 output;
        const auto relative = origin.relative(point.x, point.y, height);
        if (!camera.worldToScreen(relative, width, this->height, target, output)) {
            return std::nullopt;
        }
        return output;
    }

    void text(
        const std::string& value,
        float x,
        float y,
        float textWidth,
        float textHeight,
        float size,
        DWRITE_TEXT_ALIGNMENT alignment = DWRITE_TEXT_ALIGNMENT_LEADING) {
        ComPtr<IDWriteTextFormat> format;
        check(writeFactory->CreateTextFormat(
            L"Segoe UI", nullptr, DWRITE_FONT_WEIGHT_NORMAL, DWRITE_FONT_STYLE_NORMAL,
            DWRITE_FONT_STRETCH_NORMAL, size, L"ru-RU", &format), "Create overlay text format");
        format->SetTextAlignment(alignment);
        format->SetParagraphAlignment(DWRITE_PARAGRAPH_ALIGNMENT_CENTER);
        const std::wstring wide = widen(value);
        renderTarget->DrawText(
            wide.c_str(), static_cast<UINT32>(wide.size()), format.Get(),
            {x, y, x + textWidth, y + textHeight}, brush.Get(), D2D1_DRAW_TEXT_OPTIONS_CLIP);
    }

    void drawLocation(const LocationModel& model) {
        if (model.landingProgress) {
            const float barWidth = std::max(0.0f, std::min(width - 32.0f, 360.0f));
            const float left = (width - barWidth) / 2.0f;
            color(0.06f, 0.08f, 0.12f, 0.9f);
            rect(left, 22, barWidth, 8);
            color(0.15f, 0.85f, 1.0f, 0.95f);
            rect(left + 1, 23, (barWidth - 2) * std::clamp(*model.landingProgress, 0, 90) / 90.0f, 6);
        }
        if (!model.facilityPips.empty()) {
            const float radius = std::min(width, height) * 0.3f;
            for (std::size_t index = 0; index < model.facilityPips.size(); ++index) {
                const auto& pip = model.facilityPips[index];
                const double angle = -3.14159265358979323846 / 2.0 +
                    index * 2.0 * 3.14159265358979323846 / model.facilityPips.size();
                const float centerX = model.facilityPips.size() == 1
                    ? width / 2.0f : width / 2.0f + std::cos(angle) * radius;
                const float centerY = model.facilityPips.size() == 1
                    ? height / 2.0f : height / 2.0f + std::sin(angle) * radius;
                color(0.06f, 0.08f, 0.12f, 0.9f);
                rect(centerX - 17, centerY - 17, 34, 34);
                color(0.15f, 0.85f, 1.0f, 1.0f);
                outline(centerX - 17, centerY - 17, 34, 34);
                text(std::to_string(pip.key), centerX - 17, centerY - 17, 34, 34, 18,
                     DWRITE_TEXT_ALIGNMENT_CENTER);
            }
        }
    }

    void drawCombat(
        const CombatModel& model,
        const OrbitCamera& camera,
        const DirectX::XMFLOAT3& target) {
        constexpr double pi = 3.14159265358979323846;
        for (const auto& ring : model.rangeRings) {
            color(ring.color.red, ring.color.green, ring.color.blue, 0.28f);
            std::optional<DirectX::XMFLOAT2> previous;
            for (int segment = 0; segment <= 64; ++segment) {
                const double angle = segment * 2.0 * pi / 64.0;
                const Point edge{
                    ring.center.x + std::cos(angle) * ring.radius,
                    ring.center.y + std::sin(angle) * ring.radius};
                auto current = project(edge, camera, target, 0.0f);
                if (previous && current) {
                    line(previous->x, previous->y, current->x, current->y, 1.0f);
                }
                previous = current;
            }
        }

        if (model.autopilot) {
            const auto from = project(model.autopilot->from, camera, target);
            const auto destination = project(model.autopilot->target, camera, target);
            color(0.2f, 0.85f, 1.0f, 0.9f);
            if (from && destination) {
                line(from->x, from->y, destination->x, destination->y, 2.0f);
            }
            if (destination) {
                circle(destination->x, destination->y, 18, 2.0f);
                line(destination->x, destination->y - 30, destination->x, destination->y + 22, 2.0f);
                line(destination->x, destination->y - 30, destination->x + 18, destination->y - 23, 2.0f);
                line(destination->x + 18, destination->y - 23, destination->x, destination->y - 16, 2.0f);
            }
        }

        if (model.inCombat) {
            for (const auto& ship : model.ships) {
                const auto screen = project(ship.position, camera, target);
                if (!screen) continue;
                color(0.02f, 0.025f, 0.035f, 0.9f);
                rect(screen->x - 28, screen->y - 48, 56, 6);
                color(ship.hpFraction < 0.3f ? 1.0f : 0.25f,
                      ship.hpFraction < 0.3f ? 0.25f : 0.95f, 0.25f, 0.95f);
                rect(screen->x - 27, screen->y - 47, 54 * ship.hpFraction, 4);
            }
        }

        for (const auto& marker : model.targetMarkers) {
            const auto screen = project(marker.position, camera, target);
            if (!screen) continue;
            color(marker.color);
            circle(screen->x, screen->y, 19, 2.0f);
            for (std::size_t index = 0; index < marker.digits.size(); ++index) {
                const auto& digit = marker.digits[index];
                const float x = screen->x + 24 + static_cast<float>(index) * 21;
                color(0.02f, 0.025f, 0.035f, 0.92f);
                rect(x, screen->y - 10, 19, 20);
                color(digit.color);
                outline(x, screen->y - 10, 19, 20, 1.0f);
                text(std::to_string(digit.slotIndex + 1), x, screen->y - 10, 19, 20, 12,
                     DWRITE_TEXT_ALIGNMENT_CENTER);
            }
        }

        for (const auto& beam : model.beams) {
            const auto from = project(beam.from, camera, target);
            const auto to = project(beam.to, camera, target);
            if (!from || !to) continue;
            color(beam.color);
            line(from->x, from->y, to->x, to->y, 3.0f);
        }

        for (const auto& destruction : model.destructions) {
            const auto screen = project(destruction.position, camera, target);
            if (!screen) continue;
            color(1.0f, 0.42f, 0.08f, 1.0f - destruction.progress);
            circle(screen->x, screen->y, 25 + destruction.progress * 65, 3.0f);
        }

        if (!model.slotPips.empty()) {
            const float totalWidth = static_cast<float>(model.slotPips.size()) * 36 - 6;
            const float left = (width - totalWidth) / 2.0f;
            const float y = height - 52.0f;
            for (const auto& pip : model.slotPips) {
                const float x = left + pip.ordinal * 36.0f;
                color(0.025f, 0.035f, 0.05f, 0.94f);
                rect(x, y, 30, 30);
                color(pip.color);
                outline(x, y, 30, 30, 2.0f);
                text(std::to_string(pip.ordinal + 1), x, y, 30, 30, 16,
                     DWRITE_TEXT_ALIGNMENT_CENTER);
                if (pip.targetColor) {
                    color(*pip.targetColor);
                    rect(x + 4, y + 34, 22, 3);
                }
            }
        }

        if (model.inCombat) {
            auto hullPanel = [this](const HullPanelModel& panel, float x, float y) {
                color(0.025f, 0.035f, 0.055f, 0.92f);
                rect(x, y, 230, 58);
                color(0.15f, 0.85f, 1.0f, 1.0f);
                text("КОРПУС", x + 12, y + 4, 206, 22, 14);
                const std::string hp = std::to_string(panel.currentHp) + " / " + std::to_string(panel.maxHp);
                text(hp, x + 12, y + 25, 206, 27, 20);
                color(0.08f, 0.1f, 0.13f, 1.0f);
                rect(x + 12, y + 51, 206, 3);
                color(0.25f, 0.95f, 0.35f, 1.0f);
                const float fraction = panel.maxHp > 0
                    ? std::clamp(static_cast<float>(panel.currentHp) / panel.maxHp, 0.0f, 1.0f) : 0.0f;
                rect(x + 12, y + 51, 206 * fraction, 3);
            };
            if (model.hud.player) hullPanel(*model.hud.player, 16, 16);
            if (model.hud.target) {
                color(0.8f, 0.35f, 0.12f, 1.0f);
                text("ЦЕЛЬ", width - 246.0f, 8, 230, 20, 12);
                hullPanel(*model.hud.target, width - 246.0f, 28);
            }
            color(0.96f, 0.84f, 0.35f, 1.0f);
            text(model.hud.turnText, width / 2.0f - 130, 14, 260, 28, 20,
                 DWRITE_TEXT_ALIGNMENT_CENTER);
            color(0.75f, 0.8f, 0.88f, 1.0f);
            std::string phase = model.hud.phaseText;
            if (model.hud.remainingTicks) phase += " · " + std::to_string(*model.hud.remainingTicks);
            text(phase, width / 2.0f - 150, 42, 300, 24, 13,
                 DWRITE_TEXT_ALIGNMENT_CENTER);
        }
    }

    void color(std::uint32_t argb) {
        color(
            static_cast<float>((argb >> 16) & 0xFF) / 255.0f,
            static_cast<float>((argb >> 8) & 0xFF) / 255.0f,
            static_cast<float>(argb & 0xFF) / 255.0f,
            static_cast<float>((argb >> 24) & 0xFF) / 255.0f);
    }

    ComPtr<IDWriteTextFormat> format(float size, DWRITE_TEXT_ALIGNMENT alignment, bool centeredVertically) {
        ComPtr<IDWriteTextFormat> result;
        check(writeFactory->CreateTextFormat(
            L"Segoe UI", nullptr, DWRITE_FONT_WEIGHT_NORMAL, DWRITE_FONT_STYLE_NORMAL,
            DWRITE_FONT_STRETCH_NORMAL, size, L"ru-RU", &result), "Create interaction text format");
        result->SetTextAlignment(alignment);
        result->SetParagraphAlignment(centeredVertically
            ? DWRITE_PARAGRAPH_ALIGNMENT_CENTER : DWRITE_PARAGRAPH_ALIGNMENT_NEAR);
        result->SetWordWrapping(DWRITE_WORD_WRAPPING_WRAP);
        return result;
    }

    float measureText(const std::string& value, float textWidth, float size) {
        const std::wstring wide = widen(value);
        ComPtr<IDWriteTextLayout> layout;
        check(writeFactory->CreateTextLayout(
            wide.c_str(), static_cast<UINT32>(wide.size()), format(size, DWRITE_TEXT_ALIGNMENT_LEADING, false).Get(),
            std::max(1.0f, textWidth), 10000.0f, &layout), "Measure interaction text");
        DWRITE_TEXT_METRICS metrics = {};
        check(layout->GetMetrics(&metrics), "Read interaction text metrics");
        return metrics.height;
    }

    void textBlock(
        const std::string& value, const UiRect& rectangle, float size,
        DWRITE_TEXT_ALIGNMENT alignment = DWRITE_TEXT_ALIGNMENT_LEADING,
        bool centeredVertically = false) {
        if (rectangle.width <= 0 || rectangle.height <= 0) return;
        const std::wstring wide = widen(value);
        const auto textFormat = format(size, alignment, centeredVertically);
        renderTarget->DrawText(
            wide.c_str(), static_cast<UINT32>(wide.size()), textFormat.Get(),
            {rectangle.x, rectangle.y, rectangle.right(), rectangle.bottom()}, brush.Get(),
            D2D1_DRAW_TEXT_OPTIONS_CLIP);
    }

    void clip(const UiRect& rectangle) {
        renderTarget->PushAxisAlignedClip(
            {rectangle.x, rectangle.y, rectangle.right(), rectangle.bottom()},
            D2D1_ANTIALIAS_MODE_PER_PRIMITIVE);
    }

    void scrollbar(const UiRect& viewport, float contentHeight, float scroll, const UiPalette& palette) {
        if (contentHeight <= viewport.height || viewport.height <= 0) return;
        const float trackWidth = 5.0f;
        const float thumbHeight = std::max(24.0f, viewport.height * viewport.height / contentHeight);
        const float travel = viewport.height - thumbHeight;
        const float fraction = std::clamp(scroll / std::max(1.0f, contentHeight - viewport.height), 0.0f, 1.0f);
        color(palette.panelRaised);
        rect(viewport.right() - trackWidth - 3, viewport.y + 3, trackWidth, viewport.height - 6);
        color(palette.accent);
        rect(viewport.right() - trackWidth - 3, viewport.y + 3 + travel * fraction,
             trackWidth, thumbHeight);
    }

    void drawInteraction(const InteractionModel& model, InteractionLayout* output) {
        const auto palette = interactionPalette(model.lightTheme);
        const float innerWidth = std::max(1.0f, width - 80.0f);
        const float bodyWidth = width >= 720 ? (innerWidth - 16.0f) * 0.70f : innerWidth;
        const float subtitleHeight = measureText(model.subtitle, bodyWidth - 32.0f, 16.0f);
        const float bodyHeight = measureText(model.body, bodyWidth - 32.0f, 18.0f);
        const float bodyContentHeight = 16.0f + subtitleHeight + 8.0f + bodyHeight + 16.0f;
        const auto layout = measureInteractionLayout(
            width, height, bodyContentHeight, static_cast<int>(model.choices.size()),
            model.bodyScroll, model.choicesScroll, model.activityNavigation);
        if (output) *output = layout;

        color(palette.window);
        rect(0, 0, static_cast<float>(width), static_cast<float>(height));
        color(palette.panelRaised);
        rect(0, 0, static_cast<float>(width), 72);
        color(palette.text);
        textBlock(model.title, {24, 8, std::max(0.0f, width - 190.0f), 32}, 24);
        color(palette.accent);
        textBlock(model.status, {24, 40, std::max(0.0f, width - 190.0f), 24}, 14);

        color(palette.panel);
        rect(layout.body.x, layout.body.y, layout.body.width, layout.body.height);
        color(palette.border);
        outline(layout.body.x, layout.body.y, layout.body.width, layout.body.height);
        clip(layout.body);
        const float textX = layout.body.x + 16;
        const float textWidth = std::max(0.0f, layout.body.width - 32);
        const float contentY = layout.body.y + 16 - layout.bodyScroll;
        color(palette.textSecondary);
        textBlock(model.subtitle, {textX, contentY, textWidth, subtitleHeight + 4}, 16);
        color(palette.text);
        textBlock(model.body, {textX, contentY + subtitleHeight + 8, textWidth, bodyHeight + 4}, 18);
        renderTarget->PopAxisAlignedClip();
        scrollbar(layout.body, bodyContentHeight, layout.bodyScroll, palette);

        if (layout.summary.width > 0 && layout.summary.height > 0) {
            color(palette.panelRaised);
            rect(layout.summary.x, layout.summary.y, layout.summary.width, layout.summary.height);
            color(palette.border);
            outline(layout.summary.x, layout.summary.y, layout.summary.width, layout.summary.height);
            clip(layout.summary);
            float y = layout.summary.y + 16;
            color(palette.accent);
            const float summaryHeight = measureText(model.summaryTitle, layout.summary.width - 32, 17);
            textBlock(model.summaryTitle, {layout.summary.x + 16, y, layout.summary.width - 32, summaryHeight + 4}, 17);
            y += summaryHeight + 16;
            color(palette.textSecondary);
            for (const auto& lineValue : model.summaryLines) {
                const float lineHeight = measureText(lineValue, layout.summary.width - 32, 14);
                textBlock(lineValue, {layout.summary.x + 16, y, layout.summary.width - 32, lineHeight + 4}, 14);
                y += lineHeight + 12;
            }
            renderTarget->PopAxisAlignedClip();
        }

        if (layout.choicesViewport.height > 0) {
            color(palette.panel);
            rect(layout.choicesViewport.x, layout.choicesViewport.y,
                 layout.choicesViewport.width, layout.choicesViewport.height);
            clip(layout.choicesViewport);
            for (std::size_t index = 0; index < model.choices.size() && index < layout.choiceRects.size(); ++index) {
                const auto& choice = model.choices[index];
                const auto& rectangle = layout.choiceRects[index];
                const bool hovered = static_cast<int>(index) == model.hoveredChoiceIndex;
                color(hovered && choice.enabled ? palette.choiceHover : palette.choice);
                rect(rectangle.x, rectangle.y, rectangle.width, rectangle.height);
                color(static_cast<int>(index) == model.focusedChoiceIndex && choice.enabled
                    ? palette.accent : palette.border);
                outline(rectangle.x, rectangle.y, rectangle.width, rectangle.height,
                    static_cast<int>(index) == model.focusedChoiceIndex ? 2.0f : 1.0f);
                color(choice.enabled ? palette.text : palette.textSecondary);
                textBlock(std::to_string(index + 1) + ". " + choice.text,
                    {rectangle.x + 14, rectangle.y + 3, rectangle.width - 28, rectangle.height - 6},
                    16, DWRITE_TEXT_ALIGNMENT_LEADING, true);
            }
            renderTarget->PopAxisAlignedClip();
            const float contentHeight = 48 + model.choices.size() * 52 - 8;
            scrollbar(layout.choicesViewport, contentHeight, layout.choicesScroll, palette);
        }

        for (const auto* navigation : {&layout.previousActivityRect, &layout.nextActivityRect}) {
            if (navigation->width <= 0) continue;
            color(palette.choice);
            rect(navigation->x, navigation->y, navigation->width, navigation->height);
            color(palette.accent);
            outline(navigation->x, navigation->y, navigation->width, navigation->height);
            textBlock(navigation == &layout.previousActivityRect ? "<" : ">", *navigation, 24,
                      DWRITE_TEXT_ALIGNMENT_CENTER, true);
        }
        color(palette.textSecondary);
        textBlock("F2 — тема   Tab — задания   Esc — назад", {24, height - 22.0f, width - 48.0f, 18}, 12);
    }

    void draw(
        ID3D12GraphicsCommandList* list,
        const LocationModel& location,
        const CombatModel* combat,
        const InteractionModel* interaction,
        const OrbitCamera& camera,
        const DirectX::XMFLOAT3& target,
        const RenderOrigin& renderOrigin,
        InteractionLayout* interactionLayout) {
        origin = renderOrigin;
        if (!isReady || !renderTarget || !texture || !upload) return;
        if (interactionLayout) *interactionLayout = {};
        if (!hasOverlayContent(location, combat, interaction)) return;
        const bool dynamic = hasDynamicOverlayContent(location, combat, interaction);
        const bool redraw = dynamic || !cacheValid ||
            !hasSameStaticOverlayContent(location, combat, cachedLocation, &cachedCombat);
        if (redraw) {
            renderTarget->BeginDraw();
            renderTarget->Clear({0, 0, 0, 0});
            renderTarget->SetTransform(D2D1::Matrix3x2F::Identity());
            if (interaction) {
                drawInteraction(*interaction, interactionLayout);
            } else {
                drawLocation(location);
                if (combat) drawCombat(*combat, camera, target);
            }
            check(renderTarget->EndDraw(), "Draw overlay bitmap");

            WICRect lockRect = {0, 0, width, height};
            ComPtr<IWICBitmapLock> lock;
            check(bitmap->Lock(&lockRect, WICBitmapLockRead, &lock), "Lock overlay bitmap");
            UINT stride = 0;
            UINT byteCount = 0;
            BYTE* pixels = nullptr;
            check(lock->GetStride(&stride), "Read overlay stride");
            check(lock->GetDataPointer(&byteCount, &pixels), "Read overlay pixels");
            void* mapped = nullptr;
            const D3D12_RANGE readRange = {0, 0};
            check(upload->Map(0, &readRange, &mapped), "Map overlay upload");
            auto* destination = static_cast<BYTE*>(mapped);
            for (int row = 0; row < height; ++row) {
                std::memcpy(destination + static_cast<std::size_t>(row) * uploadRowPitch,
                            pixels + static_cast<std::size_t>(row) * stride, width * 4);
            }
            upload->Unmap(0, nullptr);
            lock.Reset();

            D3D12_RESOURCE_BARRIER barrier = {};
            barrier.Type = D3D12_RESOURCE_BARRIER_TYPE_TRANSITION;
            barrier.Transition.pResource = texture.Get();
            barrier.Transition.StateBefore = D3D12_RESOURCE_STATE_PIXEL_SHADER_RESOURCE;
            barrier.Transition.StateAfter = D3D12_RESOURCE_STATE_COPY_DEST;
            list->ResourceBarrier(1, &barrier);
            D3D12_TEXTURE_COPY_LOCATION copyTarget = {};
            copyTarget.pResource = texture.Get();
            copyTarget.Type = D3D12_TEXTURE_COPY_TYPE_SUBRESOURCE_INDEX;
            D3D12_TEXTURE_COPY_LOCATION source = {};
            source.pResource = upload.Get();
            source.Type = D3D12_TEXTURE_COPY_TYPE_PLACED_FOOTPRINT;
            source.PlacedFootprint.Footprint.Format = DXGI_FORMAT_R8G8B8A8_UNORM;
            source.PlacedFootprint.Footprint.Width = static_cast<UINT>(width);
            source.PlacedFootprint.Footprint.Height = static_cast<UINT>(height);
            source.PlacedFootprint.Footprint.Depth = 1;
            source.PlacedFootprint.Footprint.RowPitch = uploadRowPitch;
            list->CopyTextureRegion(&copyTarget, 0, 0, 0, &source, nullptr);
            barrier.Transition.StateBefore = D3D12_RESOURCE_STATE_COPY_DEST;
            barrier.Transition.StateAfter = D3D12_RESOURCE_STATE_PIXEL_SHADER_RESOURCE;
            list->ResourceBarrier(1, &barrier);

            if (dynamic) {
                cacheValid = false;
            } else {
                cachedLocation = location;
                cachedCombat = combat ? *combat : CombatModel{};
                cacheValid = true;
            }
        }

        list->SetPipelineState(pipeline.Get());
        list->SetGraphicsRootSignature(rootSignature.Get());
        ID3D12DescriptorHeap* heaps[] = {descriptorHeap.Get()};
        list->SetDescriptorHeaps(1, heaps);
        list->SetGraphicsRootDescriptorTable(0, descriptorHeap->GetGPUDescriptorHandleForHeapStart());
        list->IASetPrimitiveTopology(D3D_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
        list->DrawInstanced(3, 1, 0, 0);
    }
};

OverlayRenderer::OverlayRenderer() : impl_(std::make_unique<Impl>()) {}
OverlayRenderer::~OverlayRenderer() = default;
void OverlayRenderer::initialize(ID3D12Device* device) { impl_->initialize(device); }
void OverlayRenderer::resize(int width, int height) { impl_->resize(width, height); }
void OverlayRenderer::draw(
    ID3D12GraphicsCommandList* list,
    const LocationModel& location,
    const CombatModel* combat,
    const InteractionModel* interaction,
    const OrbitCamera& camera,
    const DirectX::XMFLOAT3& cameraTarget,
    const RenderOrigin& origin,
    int width,
    int height,
    InteractionLayout* interactionLayout) {
    if (impl_->width != width || impl_->height != height) impl_->resize(width, height);
    impl_->draw(list, location, combat, interaction, camera, cameraTarget, origin, interactionLayout);
}
bool OverlayRenderer::ready() const { return impl_->isReady; }
