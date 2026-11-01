#version 330 core

layout (location = 0) in vec2 aPosition;
layout (location = 1) in vec2 aUv;
layout (location = 2) in vec4 aColor;

uniform vec2 uViewport;
uniform vec2 uContentScale;

out vec2 vUv;
out vec4 vColor;

void main() {
    vec2 position = aPosition * uContentScale;
    vec2 clip = vec2(
        position.x / uViewport.x * 2.0 - 1.0,
        1.0 - position.y / uViewport.y * 2.0
    );
    gl_Position = vec4(clip, 0.0, 1.0);
    vUv = aUv;
    vColor = aColor;
}
