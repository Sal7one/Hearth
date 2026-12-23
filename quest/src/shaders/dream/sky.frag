#version 430
#extension GL_ARB_separate_shader_objects : enable
#extension GL_ARB_shading_language_420pack : enable
#include <dream/fragment.glsl>
void main() {
  // The dome's uv is azimuth and height in dream space, so the sky never depends on the importer.
  float turn = vertexOut.albedoCoord.x * 6.2831853, height = vertexOut.albedoCoord.y;
  float flatness = cos(height);
  vec3 d = vec3(sin(turn) * flatness, cos(turn) * flatness, sin(height));
  float gate = dreamSkyInside(d, dreamReveal(), DREAM_NOISE(d.xy * 1.7 + d.z).b);
  if (gate < 0.0) discard;
  vec3 c = dreamSky(d, dreamTime());
  c += DREAM_MINT * 1.2 * smoothstep(0.05, 0.0, gate) * step(dreamReveal(), 0.995);
  outColor = vec4(dreamTone(c), 1.0);
}
