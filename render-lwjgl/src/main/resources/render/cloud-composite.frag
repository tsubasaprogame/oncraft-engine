#version 330 core
in vec2 vUv;
uniform sampler2D uCloud;
uniform vec2 uLowTexel;
out vec4 fragColor;
void main() {
    // Source tent upsample; output remains premultiplied for GL_ONE / GL_ONE_MINUS_SRC_ALPHA.
    vec2 o = uLowTexel * 0.75;
    vec4 sum = texture(uCloud, vUv) * 0.36;
    float weightSum = 0.36;
    for (int k = 0; k < 4; k++) {
        vec2 uv = vUv + o * vec2(k == 0 || k == 2 ? 1.0 : -1.0, k < 2 ? 1.0 : -1.0);
        sum += texture(uCloud, uv) * 0.16;
        weightSum += 0.16;
    }
    fragColor = sum / weightSum;
}
