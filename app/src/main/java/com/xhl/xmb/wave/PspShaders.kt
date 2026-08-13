package com.xhl.xmb.wave

/**
 * GLSL ES 3.00 source for the PSP background, ported from
 * `shaders/effects/rainbow_spline.frag` of "PSP XMB Original Theme Wave
 * Animation" (Steam Workshop item 3019859948).
 *
 * Where the console's wave is geometry — a grid displaced by a texture the CPU
 * refills, see [WaveShaders] — the handheld's is one full screen pass and no
 * geometry at all. Every pixel asks how far it lies under each of the two
 * crests, and a pixel above a crest is simply not part of that sheet; the
 * ribbon the eye reads along the edge is the bright lip of [PspSettings.EDGE_GLOW],
 * and the wash that fills the bottom of the screen is [PspSettings.DEPTH_GLOW]
 * coming on with depth.
 *
 * It pairs with [WaveShaders.BG_VERTEX], which hands down the y down uv this
 * wants: the sheets rest two thirds of the way down from the top.
 */
object PspShaders {

    const val FRAGMENT = """#version 300 es
precision highp float;

in vec2 vUvYDown;
out vec4 oColor;

uniform vec2 uResolution;
uniform float uTime;
uniform float uIntensity;

uniform vec3 uGradientNear;
uniform vec3 uGradientFar;
uniform vec2 uCornerFlip;
uniform vec3 uSheet1;
uniform vec3 uSheet2;

uniform float uTimeScale;
uniform float uBreathePeriod1;
uniform float uBreathePeriod2;
uniform float uBreatheAmount;
uniform float uWaveLength;
uniform float uWavePeriod;
uniform float uWaveAmplitude;
uniform float uWaveWobble;
uniform float uRipplePeriod;
uniform float uRippleAmp1;
uniform float uRippleAmp2;
uniform float uBaseline;
uniform float uUnitsAcross;
uniform float uUnitHeight;
uniform float uWideAspect;
uniform float uWideUnitsPerAspect;
uniform float uWideUnitHeight;
uniform float uReferenceAspect;
uniform float uSheetDivisor;
uniform float uEdgeGlow;
uniform float uEdgeDepth;
uniform float uDepthGlow;
uniform float uDepthDepth;
uniform float uReferenceHeight;
uniform float uDither;
uniform float uOverWallpaper;

float hash21(vec2 p) {
    return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453);
}

/**
 * The gradient behind the sheets, which is not a ramp along one direction the
 * way the console's is but the product of the two axes: it reaches the near
 * colour in a single corner and washes out to the far one along both edges
 * away from it. uCornerFlip says which corner that is, one component an axis.
 */
vec3 background(vec2 uv) {
    vec2 c = mix(uv, 1.0 - uv, uCornerFlip);
    return mix(uGradientFar, uGradientNear, c.x * c.y);
}

/**
 * How much a sheet brightens [depth] pixels under its crest: the thin lip
 * right at the surface, which fades away downwards, and the slow lift that
 * comes on the deeper the sheet goes.
 */
float glow(float depth) {
    return uEdgeGlow * smoothstep(0.0, 1.0, 1.0 - clamp(depth / uEdgeDepth, 0.0, 1.0)) +
        uDepthGlow * smoothstep(0.0, 1.0, clamp(depth / uDepthDepth, 0.0, 1.0));
}

/**
 * One sheet: nothing at all above its crest, and below it a fraction of its
 * colour plus the glow in the same hue. The glow is normalised by the
 * strongest channel, so it is the shape of the colour that is added and not
 * white — a dim sheet lights up in its own tone rather than washing out.
 */
vec3 sheet(float dist, vec3 color, float depthScale) {
    if (dist >= 0.0) return vec3(0.0);
    vec3 base = color / uSheetDivisor;
    float peak = max(base.x, max(base.y, base.z));
    return base + glow(-dist * depthScale) * base / max(peak, 1e-4);
}

vec3 sheets(vec2 uv) {
    float aspect = uResolution.x / uResolution.y;
    bool wide = aspect > uWideAspect;

    // The sheets are laid out on a field that is never narrower than the 16:9
    // the scene was fitted on, and a screen narrower than that is a window on
    // the middle of it — the console's own trick of drawing the wave into a
    // viewport larger than the screen, see WaveRenderer.setWaveViewport.
    //
    // Both axes have to be taken together. Widening the field alone would raise
    // the crest without lengthening it, and the sheets would come out as steep
    // in portrait as they are gentle in landscape; a window magnifies the two by
    // the same factor, so the shape stays the one the handheld draws and only
    // less of it fits on screen.
    float span = max(uResolution.x, uResolution.y * uReferenceAspect);
    float zoom = span / uResolution.x;

    float units = wide ? aspect * uWideUnitsPerAspect : uUnitsAcross;
    float unitHeight = wide ? uResolution.y * uWideUnitHeight : span * uUnitHeight;

    float x = (uv.x - 0.5) * units / zoom + units * 0.5;
    float y = uv.y * uResolution.y;
    float baseline = uResolution.y * uBaseline;

    float time = uTime * uTimeScale;
    float breathe1 = 1.0 + sin(time / uBreathePeriod1) * uBreatheAmount;
    float breathe2 = 1.0 + sin(time / uBreathePeriod2) * uBreatheAmount;
    float ripple = time / uRipplePeriod;

    float crest1 = sin(x / uWaveLength - time / uWavePeriod) * uWaveAmplitude * breathe1 +
        sin(x + ripple) * uRippleAmp1;
    // The second sheet reads a clock of its own that is dragged back and forth,
    // so the two crests drift apart and back together instead of running level.
    float time2 = time + sin(ripple) * uWaveWobble;
    float crest2 = sin(x / uWaveLength - time2 / uWavePeriod) * uWaveAmplitude * breathe2 +
        sin(x + ripple) * uRippleAmp2;

    // The two depths above are in pixels of a 1080 tall screen, so on anything
    // else they are taken in the same proportion rather than the same pixels.
    float depthScale = uReferenceHeight / max(uResolution.y, 1.0);
    return sheet(crest1 * unitHeight - y + baseline, uSheet1, depthScale) +
        sheet(crest2 * unitHeight - y + baseline, uSheet2, depthScale);
}

void main() {
    vec2 offset = 0.5 / uResolution;
    vec3 col = vec3(0.0);
    for (int i = 0; i < 2; i++) {
        for (int j = 0; j < 2; j++) {
            col += sheets(vUvYDown + vec2(float(i), float(j)) * offset);
        }
    }
    col *= 0.25 * uIntensity;

    if (uOverWallpaper > 0.5) {
        float a = max(col.r, max(col.g, col.b));
        a = clamp(a * 3.0, 0.0, 1.0);
        oColor = vec4(col, a);
    } else {
        col = background(vUvYDown) + col;
        col += uDither - hash21(gl_FragCoord.xy) * uDither * 2.0;
        oColor = vec4(col, 1.0);
    }
}
"""
}
