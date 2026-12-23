#version 430
#extension GL_ARB_separate_shader_objects : enable
#extension GL_ARB_shading_language_420pack : enable
#include <dream/fragment.glsl>
void main() {
  vec3 p = vertexOut.worldPosition;
  vec4 c = dreamFall(vertexOut.albedoCoord, p, dreamEye(), dreamTime());
  outColor = vec4(dreamTone(c.rgb), c.a * step(0.0, dreamInside(p, dreamReveal())));
}
