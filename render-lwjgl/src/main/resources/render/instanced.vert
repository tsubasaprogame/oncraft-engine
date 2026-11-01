#version 330 core

layout (location = 0) in vec3 aPosition;
layout (location = 1) in vec3 aNormal;
layout (location = 2) in mat4 aModel;
layout (location = 6) in mat3 aNormalMatrix;
layout (location = 9) in vec3 aColor;

uniform mat4 uViewProjection;

out vec3 vNormal;
out vec3 vWorldPosition;
out vec3 vColor;

void main() {
    vec4 worldPosition = aModel * vec4(aPosition, 1.0);
    vWorldPosition = worldPosition.xyz;
    vNormal = aNormalMatrix * aNormal;
    vColor = aColor;
    gl_Position = uViewProjection * worldPosition;
}
