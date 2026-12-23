#version 430
#extension GL_ARB_separate_shader_objects : enable
#extension GL_ARB_shading_language_420pack : enable
#include <dream/fragment.glsl>
void main() {
  vec3 p = vertexOut.worldPosition;
  if (dreamInside(p, dreamReveal()) < 0.0) discard;
  outColor = vec4(dreamTone(dreamClouds(p, dreamEye(), dreamTime())), 1.0);
}
