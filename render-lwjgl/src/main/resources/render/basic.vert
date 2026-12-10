#version 330 core

layout (location = 0) in vec3 aPosition;
layout (location = 1) in vec3 aNormal;

uniform mat4 uModel;
uniform mat3 uNormalMatrix;
uniform mat4 uMvp;
uniform vec3 uColor;

out vec3 vNormal;
out vec3 vWorldPosition;
out vec3 vColor;

void main() {
    vec4 worldPosition = uModel * vec4(aPosition, 1.0);
    vWorldPosition = worldPosition.xyz;
    vNormal = uNormalMatrix * aNormal;
    vColor = uColor;
    gl_Position = uMvp * vec4(aPosition, 1.0);
}
