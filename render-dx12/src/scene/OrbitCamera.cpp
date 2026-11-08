#include "scene/OrbitCamera.h"

#include <algorithm>
#include <cmath>

using namespace DirectX;

void OrbitCamera::rotate(float delta) {
    yaw += delta;
}

void OrbitCamera::zoom(float delta) {
    distance = std::clamp(distance + delta, 10.0f, 250.0f);
}

XMFLOAT3 OrbitCamera::position(const XMFLOAT3& target) const {
    return {
        target.x + std::sin(yaw) * distance,
        target.y + distance * heightFactor,
        target.z + std::cos(yaw) * distance,
    };
}

XMMATRIX OrbitCamera::view(const XMFLOAT3& target) const {
    const XMFLOAT3 eye = position(target);
    return XMMatrixLookAtRH(
        XMLoadFloat3(&eye), XMLoadFloat3(&target), XMVectorSet(0, 1, 0, 0));
}

XMMATRIX OrbitCamera::projection(float aspect, bool reversedZ) const {
    constexpr float nearPlane = 0.1f;
    constexpr float farPlane = 2000.0f;
    return XMMatrixPerspectiveFovRH(
        XMConvertToRadians(60.0f), aspect,
        reversedZ ? farPlane : nearPlane,
        reversedZ ? nearPlane : farPlane);
}

XMMATRIX OrbitCamera::viewProjection(float aspect, const XMFLOAT3& target, bool reversedZ) const {
    return XMMatrixMultiply(view(target), projection(aspect, reversedZ));
}

bool OrbitCamera::worldToScreen(
    const XMFLOAT3& world,
    int width,
    int height,
    const XMFLOAT3& target,
    XMFLOAT2& output) const {
    if (width <= 0 || height <= 0) return false;
    const XMVECTOR clip = XMVector4Transform(
        XMVectorSet(world.x, world.y, world.z, 1.0f),
        viewProjection(static_cast<float>(width) / static_cast<float>(height), target));
    const float w = XMVectorGetW(clip);
    if (w <= 0.0f) return false;
    const float ndcX = XMVectorGetX(clip) / w;
    const float ndcY = XMVectorGetY(clip) / w;
    output = {
        (ndcX + 1.0f) * static_cast<float>(width) / 2.0f,
        (1.0f - ndcY) * static_cast<float>(height) / 2.0f,
    };
    return true;
}

bool OrbitCamera::screenToGround(
    double windowX,
    double windowY,
    int width,
    int height,
    const XMFLOAT3& target,
    XMFLOAT3& output) const {
    if (width <= 0 || height <= 0) return false;
    const double nx = 2.0 * windowX / width - 1.0;
    const double ny = 1.0 - 2.0 * windowY / height;

    // Как и Matrix4d в Kotlin-версии: луч считаем в double, без обращения
    // плохо обусловленной float-матрицы projection*view.
    const double sinYaw = std::sin(static_cast<double>(yaw));
    const double cosYaw = std::cos(static_cast<double>(yaw));
    double fx = -sinYaw;
    double fy = -heightFactor;
    double fz = -cosYaw;
    const double forwardLength = std::sqrt(fx * fx + fy * fy + fz * fz);
    fx /= forwardLength;
    fy /= forwardLength;
    fz /= forwardLength;

    double rx = -fz;
    double rz = fx;
    const double rightLength = std::sqrt(rx * rx + rz * rz);
    rx /= rightLength;
    rz /= rightLength;
    const double ux = -fy * rz;
    const double uy = fx * rz - fz * rx;
    const double uz = fy * rx;

    const double tangent = std::tan(30.0 * 3.14159265358979323846 / 180.0);
    const double sx = nx * tangent * static_cast<double>(width) / static_cast<double>(height);
    const double sy = ny * tangent;
    double dx = fx + rx * sx + ux * sy;
    double dy = fy + uy * sy;
    double dz = fz + rz * sx + uz * sy;
    const double directionLength = std::sqrt(dx * dx + dy * dy + dz * dz);
    dx /= directionLength;
    dy /= directionLength;
    dz /= directionLength;
    if (std::abs(dy) < 0.00001) return false;

    const double eyeX = target.x + sinYaw * distance;
    const double eyeY = target.y + distance * heightFactor;
    const double eyeZ = target.z + cosYaw * distance;
    const double groundDistance = -eyeY / dy;
    if (groundDistance < 0.0) return false;
    output = {
        static_cast<float>(eyeX + dx * groundDistance),
        0.0f,
        static_cast<float>(eyeZ + dz * groundDistance),
    };
    return true;
}
