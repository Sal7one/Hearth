#version 430
#extension GL_ARB_separate_shader_objects : enable
#extension GL_ARB_shading_language_420pack : enable
#include <dream/fragment.glsl>
void main() {
  if (dreamInside(vertexOut.worldPosition, dreamReveal()) < 0.0) discard;
  outColor = vec4(dreamTone(dreamSolid(vertexOut.color, vertexOut.albedoCoord.x, vertexOut.worldPosition, dreamEye(),
      dreamTime(), dreamReveal(), dreamEnergy())), 1.0);
}
