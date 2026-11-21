#pragma once

#include <DirectXMath.h>

class OrbitCamera {
public:
    float yaw = 0.6f;
    float distance = 70.0f;
    float heightFactor = 0.7f;

    void rotate(float delta);
    void zoom(float delta);
    DirectX::XMFLOAT3 position(const DirectX::XMFLOAT3& target) const;
    DirectX::XMMATRIX view(const DirectX::XMFLOAT3& target) const;
    DirectX::XMMATRIX projection(float aspect, bool reversedZ = false) const;
    DirectX::XMMATRIX viewProjection(
        float aspect, const DirectX::XMFLOAT3& target, bool reversedZ = false) const;
    bool worldToScreen(
        const DirectX::XMFLOAT3& world,
        int width,
        int height,
        const DirectX::XMFLOAT3& target,
        DirectX::XMFLOAT2& output) const;
    bool screenToGround(
        double windowX,
        double windowY,
        int width,
        int height,
        const DirectX::XMFLOAT3& target,
        DirectX::XMFLOAT3& output) const;
};
