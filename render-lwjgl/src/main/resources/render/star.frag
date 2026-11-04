#version 330 core
in vec3 vColor;
uniform float uGlow;
out vec4 fragColor;
void main() {
    float radius = length(gl_PointCoord - vec2(0.5)) * 2.0;
    if (radius > 1.0) discard;
    float core = 1.0 - smoothstep(0.0, 1.0, radius);
    float halo = pow(core, 1.0 + 3.0 * (1.0 - uGlow));
    fragColor = vec4(vColor * halo, halo);
}
