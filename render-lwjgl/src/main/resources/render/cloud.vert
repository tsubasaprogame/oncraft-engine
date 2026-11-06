#version 330 core
layout(location = 0) in vec3 aPosition;
uniform mat4 uModel;
uniform mat4 uViewProjection;
uniform float uCloudTop;
out vec3 vLocalPos;
void main() {
    vLocalPos = aPosition * uCloudTop;
    gl_Position = uViewProjection * uModel * vec4(vLocalPos, 1.0);
}
