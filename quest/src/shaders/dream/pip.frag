#version 430
#extension GL_ARB_separate_shader_objects : enable
#extension GL_ARB_shading_language_420pack : enable
#include <dream/fragment.glsl>
void main() {
  vec3 p = vertexOut.worldPosition;
  if (dreamInside(p, dreamReveal()) < 0.0) discard;
  vec4 a = dreamFragAxes();
  vec3 w = normalize(vertexOut.worldNormal);
  vec3 n = vec3(dot(w.xz, a.zw), dot(w.xz, a.xy), w.y);
  outColor = vec4(dreamTone(dreamFur(vertexOut.color.rgb, n, p, dreamEye(), dreamTime(), dreamEnergy())), 1.0);
}
