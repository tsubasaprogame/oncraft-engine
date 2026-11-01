#version 330 core

uniform sampler2D uAtlas;

in vec2 vUv;
in vec4 vColor;

out vec4 fragColor;

void main() {
    float coverage = texture(uAtlas, vUv).r;
    fragColor = vec4(vColor.rgb, vColor.a * coverage);
}
