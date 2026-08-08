package com.xhl.xmb.wave

/**
 * The XMB background: a dark vertical gradient in the theme colour, crossed by a
 * stack of slowly breathing ribbons, each one with a thin bright crest, plus a
 * few sparkles drifting upwards.
 */
object WaveShaders {

    const val VERTEX = """
attribute vec2 aPos;
varying vec2 vUv;
void main() {
    vUv = aPos * 0.5 + 0.5;
    gl_Position = vec4(aPos, 0.0, 1.0);
}
"""

    const val FRAGMENT = """
precision highp float;

varying vec2 vUv;

uniform vec2  uRes;
uniform float uTime;
uniform vec3  uTop;
uniform vec3  uBottom;
uniform vec3  uWave;
uniform float uIntensity;
uniform float uParticles;

float hash21(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453123);
}

// One ribbon: a few sines at different scales, the classic XMB silhouette.
float ribbon(float x, float t, float seed) {
    return 0.055 * sin(x *  3.40 + t * 0.33 + seed * 1.7)
         + 0.030 * sin(x *  6.10 - t * 0.24 + seed * 3.1)
         + 0.016 * sin(x * 10.70 + t * 0.47 + seed * 5.3)
         + 0.008 * sin(x * 17.30 - t * 0.39 + seed * 7.9);
}

void main() {
    vec2 uv = vUv;
    float aspect = uRes.x / max(uRes.y, 1.0);

    vec2 q = uv - 0.5;
    q.x *= aspect;

    // the whole wave field is tilted by a few degrees, like on the console
    const float ca =  0.99848;
    const float sa = -0.05495;
    vec2 r = vec2(q.x * ca - q.y * sa, q.x * sa + q.y * ca);

    vec3 col = mix(uBottom, uTop, smoothstep(0.0, 1.0, uv.y));
    col += uTop * 0.12 * exp(-5.0 * abs(uv.y - 0.45));

    float vig = length(vec2((uv.x - 0.5) * 1.05, (uv.y - 0.5) * 0.95));
    col *= 1.0 - 0.45 * smoothstep(0.25, 0.95, vig);

    float glow = 0.0;
    float crest = 0.0;
    for (int i = 0; i < 5; i++) {
        float fi = float(i);
        float base = -0.015 - fi * 0.048;
        float y = base + ribbon(r.x, uTime + fi * 6.0, fi * 1.37) * (1.0 - fi * 0.11);
        float d = r.y - y;
        float w = 0.13 + fi * 0.065;
        glow += smoothstep(w, 0.0, abs(d)) * (0.085 - fi * 0.011);
        float e = d / (0.0042 + fi * 0.0016);
        crest += exp(-e * e) * (0.85 - fi * 0.14);
    }

    col += uWave * glow * uIntensity * 3.0;
    col += mix(uWave, vec3(1.0), 0.72) * crest * uIntensity;

    if (uParticles > 0.5) {
        vec2 g = vec2(uv.x * aspect * 6.0, uv.y * 6.0);
        vec2 id = floor(g);
        vec2 f = fract(g);
        float h1 = hash21(id);
        float h2 = hash21(id + vec2(17.3, 9.1));
        float ph = fract(h2 + uTime * (0.010 + 0.020 * h1));
        vec2 cp = vec2(0.2 + 0.6 * h1, 0.12 + 0.76 * (1.0 - ph));
        float dd = length(f - cp);
        float fade = sin(3.14159 * ph);
        float s = smoothstep(0.075, 0.0, dd) * fade * (0.35 + 0.65 * h2);
        col += mix(uWave, vec3(1.0), 0.6) * s * 0.55;
    }

    // dither, otherwise the gradient bands on 8 bit panels
    col += (hash21(gl_FragCoord.xy) - 0.5) * (1.0 / 255.0);

    gl_FragColor = vec4(col, 1.0);
}
"""
}
