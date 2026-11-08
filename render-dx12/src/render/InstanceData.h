#pragma once

#include <DirectXMath.h>

struct InstanceData {
    DirectX::XMFLOAT4X4 world;
    DirectX::XMFLOAT3 normal0;
    float normalPad0 = 0;
    DirectX::XMFLOAT3 normal1;
    float normalPad1 = 0;
    DirectX::XMFLOAT3 normal2;
    float normalPad2 = 0;
    DirectX::XMFLOAT3 color;
    float colorPad = 0;
};
static_assert(sizeof(InstanceData) == 128, "Instance layout must match HLSL");

inline InstanceData makeInstance(
    const DirectX::XMMATRIX& world,
    const DirectX::XMFLOAT3& color) {
    InstanceData instance = {};
    DirectX::XMStoreFloat4x4(&instance.world, world);
    const DirectX::XMMATRIX normal = DirectX::XMMatrixTranspose(DirectX::XMMatrixInverse(nullptr, world));
    DirectX::XMStoreFloat3(&instance.normal0, normal.r[0]);
    DirectX::XMStoreFloat3(&instance.normal1, normal.r[1]);
    DirectX::XMStoreFloat3(&instance.normal2, normal.r[2]);
    instance.color = color;
    return instance;
}
