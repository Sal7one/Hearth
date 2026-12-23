#version 430
#extension GL_ARB_separate_shader_objects : enable
#extension GL_ARB_shading_language_420pack : enable
#include <dream/fragment.glsl>
void main() {
  float gate = dreamSkyInside(vec3(0.0, 0.0, 0.45), dreamReveal(), 0.0);
  if (gate < 0.0) discard;
  outColor = vec4(dreamTone(dreamSolid(vertexOut.color, 0.0, vertexOut.worldPosition, dreamEye(), dreamTime(), 1.0, dreamEnergy())), 1.0);
}
