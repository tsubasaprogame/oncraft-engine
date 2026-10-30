#version 330 core

in vec3 vNormal;
in vec3 vWorldPosition;

uniform vec3 uColor;
uniform vec3 uLightDirection;

out vec4 fragColor;

void main() {
    float diffuse = max(dot(normalize(vNormal), normalize(-uLightDirection)), 0.0);
    float light = 0.25 + 0.75 * diffuse;
    fragColor = vec4(uColor * light, 1.0);
}
