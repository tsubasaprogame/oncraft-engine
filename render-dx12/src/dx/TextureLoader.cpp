#include "dx/TextureLoader.h"

#include <cstring>
#include <stdexcept>
#include <string>

#include <wincodec.h>

namespace {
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

Microsoft::WRL::ComPtr<ID3D12Resource> createUploadBuffer(ID3D12Device* device, UINT64 size) {
    D3D12_RESOURCE_DESC description = {};
    description.Dimension = D3D12_RESOURCE_DIMENSION_BUFFER;
    description.Width = size;
    description.Height = 1;
    description.DepthOrArraySize = 1;
    description.MipLevels = 1;
    description.SampleDesc.Count = 1;
    description.Layout = D3D12_TEXTURE_LAYOUT_ROW_MAJOR;
    const auto heap = heapProperties(D3D12_HEAP_TYPE_UPLOAD);
    Microsoft::WRL::ComPtr<ID3D12Resource> resource;
    check(device->CreateCommittedResource(
        &heap, D3D12_HEAP_FLAG_NONE, &description, D3D12_RESOURCE_STATE_GENERIC_READ,
        nullptr, IID_PPV_ARGS(&resource)), "Create texture upload buffer");
    return resource;
}
}

DecodedImage decodeWicImage(const std::filesystem::path& path) {
    using Microsoft::WRL::ComPtr;
    ComPtr<IWICImagingFactory> factory;
    check(CoCreateInstance(
        CLSID_WICImagingFactory, nullptr, CLSCTX_INPROC_SERVER,
        IID_PPV_ARGS(&factory)), "Create WIC factory");
    ComPtr<IWICBitmapDecoder> decoder;
    check(factory->CreateDecoderFromFilename(
        path.c_str(), nullptr, GENERIC_READ, WICDecodeMetadataCacheOnLoad,
        &decoder), "Open WIC image");
    ComPtr<IWICBitmapFrameDecode> frame;
    check(decoder->GetFrame(0, &frame), "Read WIC frame");
    ComPtr<IWICFormatConverter> converter;
    check(factory->CreateFormatConverter(&converter), "Create WIC converter");
    check(converter->Initialize(
        frame.Get(), GUID_WICPixelFormat32bppRGBA, WICBitmapDitherTypeNone,
        nullptr, 0.0, WICBitmapPaletteTypeCustom), "Convert WIC image to RGBA8");

    DecodedImage image;
    check(frame->GetSize(&image.width, &image.height), "Read WIC dimensions");
    if (image.width == 0 || image.height == 0 ||
        static_cast<UINT64>(image.width) * image.height > UINT32_MAX / 4) {
        throw std::runtime_error("Invalid WIC image dimensions");
    }
    image.rgba.resize(static_cast<std::size_t>(image.width) * image.height * 4);
    check(converter->CopyPixels(
        nullptr, image.width * 4, static_cast<UINT>(image.rgba.size()), image.rgba.data()),
        "Copy WIC pixels");
    return image;
}

DecodedImage solidImage(std::uint8_t red, std::uint8_t green, std::uint8_t blue, std::uint8_t alpha) {
    DecodedImage image;
    image.width = 1;
    image.height = 1;
    image.rgba = {red, green, blue, alpha};
    return image;
}

GpuTexture uploadWicTexture(
    ID3D12Device* device,
    ID3D12GraphicsCommandList* commandList,
    const DecodedImage& image) {
    D3D12_RESOURCE_DESC description = {};
    description.Dimension = D3D12_RESOURCE_DIMENSION_TEXTURE2D;
    description.Width = image.width;
    description.Height = image.height;
    description.DepthOrArraySize = 1;
    description.MipLevels = 1;
    description.Format = DXGI_FORMAT_R8G8B8A8_UNORM;
    description.SampleDesc.Count = 1;

    GpuTexture texture;
    const auto defaultHeap = heapProperties(D3D12_HEAP_TYPE_DEFAULT);
    check(device->CreateCommittedResource(
        &defaultHeap, D3D12_HEAP_FLAG_NONE, &description, D3D12_RESOURCE_STATE_COPY_DEST,
        nullptr, IID_PPV_ARGS(&texture.resource)), "Create GPU texture");

    D3D12_PLACED_SUBRESOURCE_FOOTPRINT footprint = {};
    UINT rowCount = 0;
    UINT64 rowBytes = 0;
    UINT64 totalBytes = 0;
    device->GetCopyableFootprints(
        &description, 0, 1, 0, &footprint, &rowCount, &rowBytes, &totalBytes);
    texture.upload = createUploadBuffer(device, totalBytes);
    void* mapped = nullptr;
    const D3D12_RANGE readRange = {0, 0};
    check(texture.upload->Map(0, &readRange, &mapped), "Map texture upload");
    auto* destination = static_cast<std::uint8_t*>(mapped) + footprint.Offset;
    const UINT sourceStride = image.width * 4;
    for (UINT row = 0; row < rowCount; ++row) {
        std::memcpy(
            destination + static_cast<std::size_t>(row) * footprint.Footprint.RowPitch,
            image.rgba.data() + static_cast<std::size_t>(row) * sourceStride,
            sourceStride);
    }
    texture.upload->Unmap(0, nullptr);

    D3D12_TEXTURE_COPY_LOCATION target = {};
    target.pResource = texture.resource.Get();
    target.Type = D3D12_TEXTURE_COPY_TYPE_SUBRESOURCE_INDEX;
    target.SubresourceIndex = 0;
    D3D12_TEXTURE_COPY_LOCATION source = {};
    source.pResource = texture.upload.Get();
    source.Type = D3D12_TEXTURE_COPY_TYPE_PLACED_FOOTPRINT;
    source.PlacedFootprint = footprint;
    commandList->CopyTextureRegion(&target, 0, 0, 0, &source, nullptr);

    D3D12_RESOURCE_BARRIER barrier = {};
    barrier.Type = D3D12_RESOURCE_BARRIER_TYPE_TRANSITION;
    barrier.Transition.pResource = texture.resource.Get();
    barrier.Transition.StateBefore = D3D12_RESOURCE_STATE_COPY_DEST;
    barrier.Transition.StateAfter = D3D12_RESOURCE_STATE_PIXEL_SHADER_RESOURCE;
    commandList->ResourceBarrier(1, &barrier);
    return texture;
}

GpuTexture uploadWicTextureArray(
    ID3D12Device* device,
    ID3D12GraphicsCommandList* commandList,
    const std::vector<DecodedImage>& images) {
    if (images.empty() || images.size() > UINT16_MAX) {
        throw std::invalid_argument("Texture array must contain between 1 and 65535 images");
    }
    const auto width = images.front().width;
    const auto height = images.front().height;
    if (width == 0 || height == 0) throw std::invalid_argument("Texture array images must be nonempty");
    const auto expectedBytes = static_cast<std::size_t>(width) * height * 4;
    for (const auto& image : images) {
        if (image.width != width || image.height != height || image.rgba.size() != expectedBytes) {
            throw std::invalid_argument("Texture array images must have identical dimensions and RGBA8 data");
        }
    }

    D3D12_RESOURCE_DESC description = {};
    description.Dimension = D3D12_RESOURCE_DIMENSION_TEXTURE2D;
    description.Width = width;
    description.Height = height;
    description.DepthOrArraySize = static_cast<UINT16>(images.size());
    description.MipLevels = 1;
    description.Format = DXGI_FORMAT_R8G8B8A8_UNORM;
    description.SampleDesc.Count = 1;

    GpuTexture texture;
    const auto defaultHeap = heapProperties(D3D12_HEAP_TYPE_DEFAULT);
    check(device->CreateCommittedResource(
        &defaultHeap, D3D12_HEAP_FLAG_NONE, &description, D3D12_RESOURCE_STATE_COPY_DEST,
        nullptr, IID_PPV_ARGS(&texture.resource)), "Create GPU texture array");

    const UINT sliceCount = static_cast<UINT>(images.size());
    std::vector<D3D12_PLACED_SUBRESOURCE_FOOTPRINT> footprints(sliceCount);
    std::vector<UINT> rowCounts(sliceCount);
    std::vector<UINT64> rowBytes(sliceCount);
    UINT64 totalBytes = 0;
    device->GetCopyableFootprints(
        &description, 0, sliceCount, 0, footprints.data(), rowCounts.data(), rowBytes.data(), &totalBytes);
    texture.upload = createUploadBuffer(device, totalBytes);
    void* mapped = nullptr;
    const D3D12_RANGE readRange = {0, 0};
    check(texture.upload->Map(0, &readRange, &mapped), "Map texture array upload");
    auto* mappedBytes = static_cast<std::uint8_t*>(mapped);
    const UINT sourceStride = width * 4;
    for (UINT slice = 0; slice < sliceCount; ++slice) {
        auto* destination = mappedBytes + footprints[slice].Offset;
        const auto& image = images[slice];
        for (UINT row = 0; row < rowCounts[slice]; ++row) {
            std::memcpy(
                destination + static_cast<std::size_t>(row) * footprints[slice].Footprint.RowPitch,
                image.rgba.data() + static_cast<std::size_t>(row) * sourceStride,
                sourceStride);
        }
    }
    texture.upload->Unmap(0, nullptr);

    for (UINT slice = 0; slice < sliceCount; ++slice) {
        D3D12_TEXTURE_COPY_LOCATION target = {};
        target.pResource = texture.resource.Get();
        target.Type = D3D12_TEXTURE_COPY_TYPE_SUBRESOURCE_INDEX;
        target.SubresourceIndex = slice; // One mip level: array slice and subresource index coincide.
        D3D12_TEXTURE_COPY_LOCATION source = {};
        source.pResource = texture.upload.Get();
        source.Type = D3D12_TEXTURE_COPY_TYPE_PLACED_FOOTPRINT;
        source.PlacedFootprint = footprints[slice];
        commandList->CopyTextureRegion(&target, 0, 0, 0, &source, nullptr);
    }

    D3D12_RESOURCE_BARRIER barrier = {};
    barrier.Type = D3D12_RESOURCE_BARRIER_TYPE_TRANSITION;
    barrier.Transition.pResource = texture.resource.Get();
    barrier.Transition.Subresource = D3D12_RESOURCE_BARRIER_ALL_SUBRESOURCES;
    barrier.Transition.StateBefore = D3D12_RESOURCE_STATE_COPY_DEST;
    barrier.Transition.StateAfter = D3D12_RESOURCE_STATE_PIXEL_SHADER_RESOURCE;
    commandList->ResourceBarrier(1, &barrier);
    return texture;
}
