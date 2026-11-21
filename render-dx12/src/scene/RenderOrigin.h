#pragma once

#include <DirectXMath.h>

struct RenderOrigin {
    double x = 0.0;
    double y = 0.0;

    static RenderOrigin at(double x, double y) { return {x, y}; }

    DirectX::XMFLOAT3 relative(double absoluteX, double absoluteY, double height = 0.0) const {
        return {
            static_cast<float>((absoluteX - x) / 10.0),
            static_cast<float>(height),
            static_cast<float>(-(absoluteY - y) / 10.0),
        };
    }
};
