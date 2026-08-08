package com.xhl.xmb.wave

/**
 * GLSL ES 3.00 sources for the three layers of the XMB background, ported from
 * `ps3xmbwave/spline.js` and `ps3xmbwave/particles.js` of
 * linkev/PlayStation-3-XMB (MIT).
 *
 * The wave is a flat grid squashed onto the middle of the screen: every vertex
 * takes its height from the displacement texture the CPU side pipeline writes,
 * the rows of the grid end up almost on top of each other, and what comes out is
 * the bundle of thin bright ribbons the console draws. The brightness is a
 * fresnel term over the surface normal, which is why the ribbons glow where the
 * sheet turns away from the viewer.
 */
object WaveShaders {

    // ------------------------------------------------------------ background

    const val BG_VERTEX = """#version 300 es
precision highp float;

in vec2 aPos;
out vec2 vUvYDown;

void main() {
    vUvYDown = vec2(aPos.x * 0.5 + 0.5, 1.0 - (aPos.y * 0.5 + 0.5));
    gl_Position = vec4(aPos, 0.0, 1.0);
}
"""

    const val BG_FRAGMENT = """#version 300 es
precision highp float;

in vec2 vUvYDown;
out vec4 oColor;

uniform vec3 uColorStart;
uniform vec3 uColorEnd;
uniform vec2 uDir;
uniform float uTMin;
uniform float uTSpan;

float hash21(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453123);
}

void main() {
    float t = dot(vUvYDown, uDir);
    float u = clamp((t - uTMin) / max(uTSpan, 1e-6), 0.0, 1.0);
    float g = u * u * (3.0 - 2.0 * u);
    vec3 col = mix(uColorStart, uColorEnd, g);
    // one bit of dither, otherwise these very gentle gradients band on 8 bit panels
    col += (hash21(gl_FragCoord.xy) - 0.5) * (1.0 / 255.0);
    oColor = vec4(col, 1.0);
}
"""

    // ----------------------------------------------------------------- wave

    const val WAVE_VERTEX = """#version 300 es
precision highp float;

in vec2 aPos;
out vec3 vPos;

uniform sampler2D uSplineTex;
uniform float uTime;
uniform float uFlowSpeed;
uniform float uTension;
uniform float uDamping;
uniform float uLength;
uniform float uSpacing;
uniform float uPerturbation;
uniform float uPerturbationScale;
uniform float uTimeStep;
uniform float uWaveCosAmp;
uniform float uWaveBias;
uniform float uWaveHeightScale;
uniform float uWaveSoftClip;
uniform float uFfdYAmp;
uniform float uFfdZAmp;
uniform float uZDetailScale;
uniform vec3 uFfdScale1;
uniform vec3 uFfdScale2;
uniform vec3 uFfdOffset;

void main() {
    vec3 p = vec3(aPos.x, 0.0, aPos.y);
    vec2 uv = (aPos + 1.0) * 0.5;
    p.y = texture(uSplineTex, uv).r;

    // free form deformation, the pair of boxes the XMB scene graph wraps the wave in
    vec3 ffd1 = p * uFfdScale1 + uFfdOffset;
    vec3 ffd2 = p * uFfdScale2 + uFfdOffset;
    p.y += sin(ffd1.x + uTime * uFlowSpeed) * uFfdYAmp;
    p.z += cos(ffd2.z + uTime * uFlowSpeed) * uFfdZAmp;

    float baseWave = cos(p.x * 2.0 - uTime * 0.5 * uTimeStep) * uWaveCosAmp + uWaveBias;
    baseWave *= (1.0 - uDamping);
    baseWave += uTension * sin(p.x * uLength + uTime * uFlowSpeed * uTimeStep * 0.25);

    float structured = uPerturbation * uPerturbationScale * (
        sin((p.x * uLength * 6.0 + p.z * 0.5) * uSpacing * 0.01 + uTime * uFlowSpeed * uTimeStep * 0.7) * 0.5 +
        sin((p.x * uLength * 10.0 - p.z * 0.8) * uSpacing * 0.005 - uTime * uFlowSpeed * uTimeStep * 0.35) * 0.25
    );

    float totalWave = (baseWave + structured) * uWaveHeightScale;
    totalWave = uWaveSoftClip * tanh(totalWave / max(uWaveSoftClip, 1e-4));
    p.y -= totalWave;

    // a second, scrolling read of the same texture pushes the rows apart in depth
    vec2 uv2 = vec2(fract(uv.x - uTime * uFlowSpeed * 0.04 * uTimeStep), uv.y);
    p.z -= texture(uSplineTex, uv2).r * uZDetailScale;

    gl_Position = vec4(p, 1.0);
    vPos = p;
}
"""

    const val WAVE_FRAGMENT = """#version 300 es
precision highp float;

in vec3 vPos;
out vec4 oColor;

uniform vec3 uTint;
uniform float uOpacity;
uniform float uBrightness;
uniform float uFresnelPower;
uniform float uFresnelScale;

void main() {
    vec3 dx = dFdx(vPos);
    vec3 dy = dFdy(vPos);
    vec3 n = normalize(cross(dx, dy));
    float f = uFresnelScale * pow(max(1.0 + dot(vec3(0.0, 0.0, -1.0), n), 0.0), uFresnelPower);
    oColor = vec4(uTint, f * uOpacity * uBrightness);
}
"""

    // -------------------------------------------------------------- particles

    const val DOT_VERTEX = """#version 300 es
precision highp float;

in vec3 aSeed;
out float vAlpha;

uniform float uTime;
uniform float uFlowSpeed;
uniform float uRatio;
uniform float uSizeBase;
uniform float uSizeVar;

void main() {
    gl_PointSize = aSeed.z * uSizeVar + uSizeBase;

    float time = uTime * uFlowSpeed;
    float x = fract(time * (aSeed.x - 0.5) / 15.0 + aSeed.y * 50.0) * 2.0 - 1.0;
    float y = sin(sign(aSeed.y) * time * (aSeed.y + 1.5) / 4.0 + aSeed.x * 100.0)
            / ((6.0 - aSeed.x * 4.0 * aSeed.y) / uRatio);

    float opVar = mix(
        sin(time * (aSeed.x + 0.5) * 12.0 + aSeed.y * 10.0),
        sin(time * (aSeed.y + 1.5) * 6.0 + aSeed.x * 4.0),
        y * 0.5 + 0.5) * aSeed.x + aSeed.y;

    vAlpha = opVar * opVar * (1.0 - fract(aSeed.x + time * 0.00285));
    gl_Position = vec4(x, y, 0.0, 1.0);
}
"""

    const val DOT_FRAGMENT = """#version 300 es
precision highp float;

in float vAlpha;
out vec4 oColor;

uniform vec3 uTint;
uniform float uOpacity;

void main() {
    vec2 c = gl_PointCoord * 2.0 - 1.0;
    float d = dot(c, c);
    if (d > 1.0) discard;
    float sparkle = (1.0 - d) * (1.0 - d);
    oColor = vec4(uTint * (vAlpha * uOpacity * sparkle), 1.0);
}
"""
}
