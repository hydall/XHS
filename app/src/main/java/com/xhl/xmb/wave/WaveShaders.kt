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
out vec2 vUv;

void main() {
    vUv = aPos * 0.5 + 0.5;
    vUvYDown = vec2(vUv.x, 1.0 - vUv.y);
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
uniform float uAlpha;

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
    // Opaque under the wave on its own; over the wallpaper this same quad is
    // the dimming, drawn black and see-through so the wave stays above it.
    oColor = vec4(col, uAlpha);
}
"""

    /**
     * The blurred snapshot of the wallpaper, drawn where the wave lies over it
     * and the wallpaper is asked to be blurred. The wave's surface is below the
     * window and above the wallpaper, so a blur drawn anywhere but here would
     * take the ribbons with it; this quad puts the blurred wallpaper under them
     * instead, dimming included, and the frame stops being see-through.
     *
     * The uv runs y down, and so does a bitmap, so the top of the screen reads
     * the top of the snapshot.
     */
    const val BG_TEXTURE_FRAGMENT = """#version 300 es
precision mediump float;

in vec2 vUvYDown;
out vec4 oColor;

uniform sampler2D uTex;
uniform float uDim;

void main() {
    oColor = vec4(texture(uTex, vUvYDown).rgb * (1.0 - uDim), 1.0);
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
uniform float uVerticalScale;
uniform float uVerticalOffset;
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
    p.y = p.y * uVerticalScale + uVerticalOffset;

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
uniform float uSizeScale;
uniform float uVerticalScale;
uniform float uVerticalOffset;

void main() {
    float time = uTime * uFlowSpeed;
    float id = fract(sin(dot(aSeed.xy, vec2(127.1, 311.7))) * 43758.5453123);
    float life = fract(time * (0.018 + id * 0.028) + aSeed.x);
    float x = aSeed.x * 2.0 - 1.0;
    float y = aSeed.y * 2.0 - 1.0;
    x += sin(time * (0.55 + id * 0.35) + id * 61.0) * 0.08;
    x += sin(time * (0.17 + id * 0.21) + id * 127.0) * 0.05;
    y += cos(time * (0.41 + id * 0.29) + id * 83.0) * 0.07 * uRatio;
    y += sin(time * (0.13 + id * 0.18) + id * 149.0) * 0.04 * uRatio;
    y = y * uVerticalScale + uVerticalOffset;

    float sparkle = 0.5 + 0.5 * sin(time * (3.0 + id * 5.0) + id * 80.0);
    float burst = smoothstep(0.78, 0.98, sparkle);
    float farewell = smoothstep(0.82, 0.96, life) * (1.0 - smoothstep(0.96, 1.0, life));
    float farewellGlint = step(0.72, id) * farewell * smoothstep(0.65, 0.98, sparkle);
    // uSizeScale is one in the frame itself and the downscale in the glow pass,
    // where the same sparkle has to cover the same part of a smaller buffer.
    gl_PointSize = (aSeed.z * uSizeVar + uSizeBase) *
        mix(0.35, 1.0, max(burst, farewellGlint * 1.35)) * uSizeScale;

    vAlpha = burst * mix(0.45, 1.0, sparkle) * (0.35 + 0.65 * life) + farewellGlint;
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
    // Added, not laid over, so the alpha carries the same weight the colour
    // does: written as one the sparkles would punch opaque discs into a frame
    // that is only see-through where nothing was drawn.
    float glow = vAlpha * uOpacity * sparkle;
    oColor = vec4(uTint * glow, glow);
}
"""

    // ------------------------------------------------------------------ bloom

    /**
     * One axis of a separable gaussian over the glow buffer. Nine taps folded
     * into five: each pair of neighbours is read once, halfway between them and
     * weighted for both, which is what the linear filter is already doing.
     *
     * [uStep] is how far one tap moves, in uv, and carries the axis with it —
     * horizontal on the way out of the buffer, vertical on the way back.
     */
    const val BLUR_FRAGMENT = """#version 300 es
precision mediump float;

in vec2 vUv;
out vec4 oColor;

uniform sampler2D uTex;
uniform vec2 uStep;

void main() {
    vec4 sum = texture(uTex, vUv) * 0.2270270270;
    sum += (texture(uTex, vUv + uStep * 1.3846153846) +
            texture(uTex, vUv - uStep * 1.3846153846)) * 0.3162162162;
    sum += (texture(uTex, vUv + uStep * 3.2307692308) +
            texture(uTex, vUv - uStep * 3.2307692308)) * 0.0702702703;
    oColor = sum;
}
"""

    /**
     * The blurred copy laid back over the frame it was made from, added rather
     * than mixed in: that is what makes the ribbons and the sparkles bleed into
     * what is around them instead of merely being lighter.
     *
     * The buffer holds light already weighted by how much of it was there, so
     * the colour goes out as it is and the alpha is taken from its brightest
     * channel — over the wallpaper the glow has to make the frame that much less
     * see-through, exactly as the sparkles below it do.
     */
    const val BLOOM_FRAGMENT = """#version 300 es
precision mediump float;

in vec2 vUv;
out vec4 oColor;

uniform sampler2D uTex;
uniform float uStrength;

void main() {
    vec3 c = texture(uTex, vUv).rgb * uStrength;
    oColor = vec4(c, max(max(c.r, c.g), c.b));
}
"""
}
