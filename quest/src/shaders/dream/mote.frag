#version 430
#extension GL_ARB_separate_shader_objects : enable
#extension GL_ARB_shading_language_420pack : enable
#include <dream/fragment.glsl>
void main() {
  vec4 c = dreamMoteColour(vertexOut.albedoCoord, vertexOut.color.rgb, vertexOut.worldNormal.x + 0.01, vertexOut.worldNormal.y, vertexOut.worldNormal.z);
  outColor = vec4(dreamTone(c.rgb), c.a);
}
