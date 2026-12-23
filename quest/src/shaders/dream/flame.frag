#version 430
#extension GL_ARB_separate_shader_objects : enable
#extension GL_ARB_shading_language_420pack : enable
#include <dream/fragment.glsl>
void main() {
  vec4 c = dreamFlame(vertexOut.albedoCoord, dreamTime(), dreamEnergy());
  outColor = vec4(dreamTone(c.rgb), c.a);
}
