package com.xhl.xmb.wave

/**
 * The XMB background, in the three passes the console itself uses: a diagonal
 * two colour gradient, the wave, and additive sparkles on top.
 *
 * The wave is not a glowing band. On a real PS3 it is a bundle of many
 * hair-thin, almost white strands that run the whole width of the screen in one
 * slow S curve, bunching together and fanning apart as they travel. Each strand
 * is drawn here as a two pixel wide ribbon whose spine is evaluated in the
 * vertex shader, which is what keeps them crisp instead of blurry.
 */
object WaveShaders {

    // ------------------------------------------------------------ background

    const val BG_VERTEX = """
attribute vec2 aPos;
varying vec2 vUv;
void main() {
    vUv = aPos * 0.5 + 0.5;
    gl_Position = vec4(aPos, 0.0, 1.0);
}
"""

    const val BG_FRAGMENT = """
precision mediump float;

varying vec2 vUv;
uniform vec2 uRes;
uniform vec3 uStart;
uniform vec3 uEnd;
uniform vec2 uDir;

float hash21(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453123);
}

void main() {
    float aspect = uRes.x / max(uRes.y, 1.0);
    // screen space with y pointing down, which is how the gradient angles are stored
    vec2 p = vec2((vUv.x - 0.5) * aspect, 0.5 - vUv.y);
    float halfSpan = abs(uDir.x) * aspect * 0.5 + abs(uDir.y) * 0.5;
    float t = clamp((dot(p, uDir) + halfSpan) / (2.0 * halfSpan), 0.0, 1.0);

    vec3 col = mix(uStart, uEnd, t);
    // dither, otherwise a smooth gradient bands badly on 8 bit panels
    col += (hash21(gl_FragCoord.xy) - 0.5) * (1.0 / 255.0);
    gl_FragColor = vec4(col, 1.0);
}
"""

    // ----------------------------------------------------------------- wave

    const val WAVE_VERTEX = """
attribute float aU;
attribute float aSide;
attribute float aStrand;

uniform float uTime;
uniform float uCount;
uniform float uAspect;
uniform float uHalfWidth;
uniform float uAmp;

varying float vSide;
varying float vAlpha;

// Spine of one strand. s in [-1, 1] picks the strand inside the bundle.
float strandY(float u, float s, float t) {
    float x = u * 6.2831853;
    float y  = 0.115 * sin(x * 0.85 + t * 0.19 + s * 0.30);
    y += 0.055 * sin(x * 1.60 - t * 0.13 + s * 0.55);
    y += 0.022 * sin(x * 2.70 + t * 0.27 + s * 0.90);
    y += 0.010 * sin(x * 4.30 - t * 0.23 + s * 1.40);
    // the bundle breathes: strands squeeze together, then fan apart again
    float fan = 0.35 + 0.65 * (0.5 + 0.5 * sin(x * 0.70 + t * 0.16));
    y += s * 0.052 * fan;
    return y;
}

void main() {
    float s = (uCount > 1.0) ? (aStrand / (uCount - 1.0)) * 2.0 - 1.0 : 0.0;

    float e = 0.0035;
    float y0 = strandY(aU, s, uTime) * uAmp + 0.02;
    float y1 = strandY(aU + e, s, uTime) * uAmp + 0.02;
    float x0 = aU * 2.0 - 1.0;

    // widen the ribbon along the normal of its own spine
    vec2 npx = normalize(vec2(-(y1 - y0), e * 2.0 * uAspect));
    vec2 nn = vec2(npx.x / uAspect, npx.y) * uHalfWidth;

    gl_Position = vec4(x0 + aSide * nn.x, y0 + aSide * nn.y, 0.0, 1.0);

    vSide = aSide;
    vAlpha = 0.40 + 0.60 * fract(sin(aStrand * 12.9898) * 43758.5453);
}
"""

    const val WAVE_FRAGMENT = """
precision mediump float;

varying float vSide;
varying float vAlpha;

uniform vec3 uTint;
uniform float uOpacity;

void main() {
    float a = 1.0 - abs(vSide);
    a *= a;
    gl_FragColor = vec4(uTint * (a * vAlpha * uOpacity), 1.0);
}
"""

    // ------------------------------------------------------------- sparkles

    const val DOT_VERTEX = """
attribute vec3 aSeed;

uniform float uTime;
uniform float uPointSize;

varying float vBright;

void main() {
    float speed = 0.010 + 0.030 * aSeed.z;
    float u = fract(aSeed.x + uTime * speed);
    float x = u * 2.0 - 1.0;

    // squeeze the cloud towards the middle of the screen, where the wave runs
    float d = (aSeed.y - 0.5) * 2.0;
    float y = 0.02 + sign(d) * d * d * 0.60;

    vec2 wobble = vec2(0.0, 0.010 * sin(uTime * (0.35 + aSeed.z) + aSeed.x * 21.0));
    gl_Position = vec4(x, y + wobble.y, 0.0, 1.0);

    vBright = 0.45 + 0.55 * (0.5 + 0.5 * sin(uTime * (0.8 + aSeed.z * 1.7) + aSeed.x * 31.0));
    gl_PointSize = uPointSize * (0.55 + 0.85 * aSeed.z);
}
"""

    const val DOT_FRAGMENT = """
precision mediump float;

varying float vBright;

uniform vec3 uTint;
uniform float uOpacity;

void main() {
    float r = length(gl_PointCoord - vec2(0.5)) * 2.0;
    float a = 1.0 - smoothstep(0.25, 1.0, r);
    gl_FragColor = vec4(uTint * (a * vBright * uOpacity), 1.0);
}
"""
}
