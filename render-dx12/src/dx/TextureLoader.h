#pragma once

#include <cstdint>
#include <filesystem>
#include <vector>

#include <d3d12.h>
#include <wrl.h>

struct DecodedImage {
    std::uint32_t width = 0;
    std::uint32_t height = 0;
    std::vector<std::uint8_t> rgba;
};

struct GpuTexture {
    Microsoft::WRL::ComPtr<ID3D12Resource> resource;
    Microsoft::WRL::ComPtr<ID3D12Resource> upload;
};

DecodedImage decodeWicImage(const std::filesystem::path& path);
DecodedImage solidImage(std::uint8_t red, std::uint8_t green, std::uint8_t blue, std::uint8_t alpha);
GpuTexture uploadWicTexture(
    ID3D12Device* device,
    ID3D12GraphicsCommandList* commandList,
    const DecodedImage& image);
GpuTexture uploadWicTextureArray(
    ID3D12Device* device,
    ID3D12GraphicsCommandList* commandList,
    const std::vector<DecodedImage>& images);
