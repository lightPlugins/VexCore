#version 330
#extension GL_ARB_separate_shader_objects : require

#if !defined(IS_GUI) && !defined(IS_SEE_THROUGH)
#include <minecraft:fog.glsl>
#endif

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:oit.glsl>

uniform sampler2D Sampler0;

#if !defined(IS_GUI) && !defined(IS_SEE_THROUGH)
layout(location = 0) in float sphericalVertexDistance;
layout(location = 1) in float cylindricalVertexDistance;
#endif

layout(location = 2) in vec4 vertexColor;
layout(location = 3) in vec2 texCoord0;

#ifndef OIT_ALPHA_ONLY
layout(location = 0) out vec4 fragColor;
#endif
#if defined(IS_GUI) && !defined(IS_GRAYSCALE)
layout(location = 4) flat in float vexUi;
layout(location = 5) in vec2 vexPanelPoint;
layout(location = 6) flat in vec2 vexPanelSize;
layout(location = 7) flat in float vexPanelRadius;
layout(location = 8) flat in float vexSolidPixel;
layout(location = 9) in vec2 vexRewardPoint;
layout(location = 10) flat in float vexRewardFrame;
layout(location = 11) flat in float vexRewardAge;
layout(location = 12) in vec2 vexProgressionCell;
layout(location = 13) flat in int vexProgressionPart;

int vex_progression_piece(vec2 point) {
    return (point.x > 2.8 + (point.y - 8.0) * 0.26 ? 1 : 0)
        + (point.y > 8.5 - point.x * 0.37 ? 2 : 0);
}

float vex_progression_ink(vec2 offset, int piece) {
    vec2 point = vexProgressionCell - offset;
    if (any(lessThan(point, vec2(0.0))) || any(greaterThanEqual(point, vec2(18.0, 22.0)))) return 0.0;
    if (piece >= 0 && vex_progression_piece(point) != piece) return 0.0;
    float alpha = texture(Sampler0, texCoord0 - offset / vec2(textureSize(Sampler0, 0))).a;
    return alpha * step(0.01, alpha);
}

float vex_progression_shine(float diagonal, float start, float duration, float direction) {
    float progress = (vexRewardAge - start) / duration;
    float distance = abs(diagonal * direction - mix(-134.0, 134.0, clamp(progress, 0.0, 1.0)));
    float tail = 1.0 - smoothstep(0.0, 24.0, distance);
    float core = 1.0 - smoothstep(1.0, 6.0, distance);
    return (0.52 * tail + 0.48 * core) * step(0.0, progress) * (1.0 - step(1.0, progress));
}

vec4 vex_experience_bar() {
    vec2 point = vexProgressionCell;
    vec2 distance = abs(point - vec2(68.0, 4.0)) - vec2(65.0, 1.0);
    float edge = length(max(distance, vec2(0.0))) + min(max(distance.x, distance.y), 0.0);
    float alpha = 1.0 - smoothstep(2.4, 3.0, edge);
    float rim = smoothstep(1.3, 2.4, edge);
    float fill = mix(vexRewardPoint.x, vexRewardPoint.y, smoothstep(6.0, 25.0, vexRewardAge));
    float head = 2.0 + 132.0 * fill;
    float ink = (1.0 - smoothstep(head - 0.5, head + 0.5, point.x))
        * (1.0 - rim) * step(0.001, fill);
    float gleam = (1.0 - smoothstep(0.0, 12.0, abs(point.x - head)))
        * (1.0 - smoothstep(25.0, 34.0, vexRewardAge));
    vec3 track = mix(vec3(0.10, 0.065, 0.17), vec3(0.43, 0.30, 0.62), rim);
    vec3 gold = mix(vec3(0.68, 0.37, 0.68), vec3(1.0, 0.84, 0.49), 1.0 - point.y / 8.0);
    gold = mix(gold, vec3(1.0, 0.95, 0.72), gleam);
    return vec4(mix(track, gold, ink), vertexColor.a * alpha) * ColorModulator;
}
#endif

#if defined(IS_GUI) && !defined(IS_GRAYSCALE)
float vex_lobby_hash(vec2 seed) {
    return fract(sin(dot(seed, vec2(127.1, 311.7))) * 43758.5453);
}

vec4 vex_lobby_texel(ivec2 point) {
    vec4 sampleColor = texelFetch(Sampler0, point, 0);
    return vec4(sampleColor.rgb * sampleColor.a, sampleColor.a);
}

vec4 vex_lobby_filtered(vec2 uv) {
    // Restrict filtering to this glyph's atlas rectangle and avoid dark fringes on its transparent edges.
    ivec2 origin = ivec2(round(vexRewardPoint));
    ivec2 tileSize = ivec2(round(vexPanelPoint));
    vec2 texel = uv * vec2(textureSize(Sampler0, 0));
    if (vexProgressionPart == -9 && vexRewardFrame > 0.0) {
        float localY = (texel.y - float(origin.y)) * 0.5;
        origin.y += (int(vexRewardFrame) - 1) * tileSize.y;
        texel.y = float(origin.y) + localY;
    }
    ivec2 end = origin + tileSize - ivec2(1);
    vec2 point = clamp(texel - 0.5, vec2(origin), vec2(end));
    ivec2 low = ivec2(floor(point));
    ivec2 high = min(low + ivec2(1), end);
    vec2 fraction = fract(point);
    vec4 top = mix(vex_lobby_texel(low), vex_lobby_texel(ivec2(high.x, low.y)), fraction.x);
    vec4 bottom = mix(vex_lobby_texel(ivec2(low.x, high.y)), vex_lobby_texel(high), fraction.x);
    vec4 color = mix(top, bottom, fraction.y);
    return vec4(color.rgb / max(color.a, 0.0001), color.a);
}

float vex_lobby_meteor(vec2 pixel, float width, float seconds, float period, float track) {
    float clock = seconds + track * 2.73;
    float window = floor(clock / period);
    float seed = vex_lobby_hash(vec2(window, 31.0 + track));
    float age = mod(clock, period) - mix(0.35, period - 1.65, seed);
    if (age <= 0.0 || age >= 1.45) return 0.0;
    float location = vex_lobby_hash(vec2(window, 17.0 + track));
    float directionX = track == 1.0 ? 1.0 : -1.0;
    float startX = directionX > 0.0 ? mix(0.14, 0.61, location) : mix(0.42, 0.92, location);
    vec2 start = vec2(width * startX, 12.0 + 14.0 * track + 22.0 * seed);
    vec2 direction = normalize(vec2(directionX, mix(0.26, 0.51, seed)));
    vec2 head = start + direction * mix(93.0, 152.0, location) * (age / 1.45);
    vec2 delta = pixel - head;
    float tail = -dot(delta, direction);
    float reach = min(mix(31.0, 56.0, location), 2.0 + age * 96.0);
    float streak = step(0.0, tail) * (1.0 - smoothstep(0.0, reach, tail))
        * (1.0 - smoothstep(0.20, 1.55, abs(dot(delta, vec2(-direction.y, direction.x)))));
    float tip = 1.0 - smoothstep(0.25, 2.05, length(delta));
    return max(tip, streak * 0.72) * smoothstep(0.0, 0.16, age) * (1.0 - smoothstep(0.85, 1.45, age));
}

vec4 vex_lobby_night(vec2 uv, float width, float seconds) {
    const float skyHeight = 148.0;
    vec2 grid = vec2(clamp(ceil(width / 9.5), 38.0, 106.0), 15.0);
    vec2 tile = uv * grid;
    vec2 cell = floor(tile);
    vec2 spot = vec2(vex_lobby_hash(cell + 1.0), vex_lobby_hash(cell + 19.0));
    spot = 0.18 + 0.64 * spot;
    vec2 starDelta = (fract(tile) - spot) * vec2(width, skyHeight) / grid;
    float starSeed = vex_lobby_hash(cell);
    float size = vex_lobby_hash(cell + 33.0);
    float radius = mix(0.72, 1.55, size);
    float cycle = floor(mix(185.0, 475.0, size));
    float pulse = 0.5 + 0.5 * sin(6.2831853 * (seconds * cycle / 1200.0 + spot.x));
    float shimmer = mix(0.14, mix(0.48, 0.96, size), pow(pulse, 2.4));
    float stars = step(0.69, starSeed) * shimmer * (1.0 - smoothstep(0.13, radius, length(starDelta)));
    stars *= 1.0 - smoothstep(0.61, 0.98, uv.y);

    // Independent periods stagger the flights, with occasional overlapping trails.
    vec2 pixel = uv * vec2(width, skyHeight);
    float meteor = max(vex_lobby_meteor(pixel, width, seconds, 5.0, 0.0),
        max(vex_lobby_meteor(pixel, width, seconds, 8.0, 1.0),
            vex_lobby_meteor(pixel, width, seconds, 12.0, 2.0)));
    return vec4(mix(vec3(0.77, 0.83, 1.0), vec3(1.0, 0.95, 0.84), meteor), max(stars, meteor));
}
#endif

void main() {
#ifdef IS_GRAYSCALE
    vec4 texColor = texture(Sampler0, texCoord0).rrrr;
#else
    vec4 texColor = texture(Sampler0, texCoord0);
#endif

    vec4 color = texColor * vertexColor * ColorModulator;
#if defined(IS_GUI) && !defined(IS_GRAYSCALE)
    if (vexProgressionPart == -8) {
        color = vex_lobby_night(vexProgressionCell, vexRewardPoint.x, vexRewardAge) * vertexColor * ColorModulator;
    } else if (vexProgressionPart == -9) {
        float edge = min(vexProgressionCell.x, vexProgressionCell.y - vexProgressionCell.x);
        color = vex_lobby_filtered(texCoord0) * vertexColor * ColorModulator;
        color.a *= smoothstep(0.0, 20.0, edge);
    } else if (vexProgressionPart == -11) {
        color = vex_lobby_filtered(texCoord0) * vertexColor * ColorModulator;
    } else if (vexProgressionPart == -10) {
        float x = vexProgressionCell.x * 108.0;
        float center = mix(-12.0, 120.0, clamp(vexRewardAge / 9.0, 0.0, 1.0));
        float glow = (1.0 - smoothstep(0.0, 14.0, abs(x - center)))
            * (1.0 - smoothstep(0.06, 0.46, vexProgressionCell.y));
        color = vec4(1.0, 0.81, 0.47, glow) * vertexColor * ColorModulator;
    } else if (vexProgressionPart == -7) {
        // One full-color star stores six alpha masks in the last two bits of each RGB channel.
        ivec3 bits = ivec3(round(texColor.rgb * 255.0)) & ivec3(3);
        int mask = bits.r | (bits.g << 2) | (bits.b << 4);
        int frame = int(floor(vexRewardAge));
        float from = float((mask >> frame) & 1);
        float to = float((mask >> (frame + 1)) & 1);
        color.a *= mix(from, to, smoothstep(0.0, 1.0, fract(vexRewardAge)));
    } else if (vexProgressionPart == -6) {
        // A single sweep follows the dots continuously across all illuminated links on the page.
        float distance = abs(mod(vexRewardPoint.x - vexRewardAge + 200.0, 400.0) - 200.0);
        color.rgb = mix(color.rgb, vec3(1.0, 0.96, 0.77), 1.0 - smoothstep(0.0, 9.0, distance));
    } else if (vexProgressionPart <= -2) {
        // At tile seams a metadata texel replaces one source pixel. Recover a neighboring
        // artwork sample so that even bright skylines do not show a grid of tiny holes.
        ivec4 mark = ivec4(round(texColor * 255.0));
        if (mark.r == 73 && mark.g == 86 && mark.a == 1 && mark.b >= 95 && mark.b <= 98) {
            ivec2 atlas = textureSize(Sampler0, 0);
            ivec2 point = ivec2(floor(texCoord0 * vec2(atlas)));
            // Both atlas rows and individual bitmap glyphs carry the 0..4 horizontal tile coordinate.
            ivec2 inward = ivec2(vexRewardPoint.x < float(mark.b - 95) + 0.5 ? 1 : -1,
                vexRewardPoint.y < 0.5 ? 1 : -1);
            color = texelFetch(Sampler0, clamp(point + inward, ivec2(0), atlas - 1), 0)
                * vertexColor * ColorModulator;
        }
        // Scale three can crop away the panorama's baked feather on smaller monitors.
        if (vexProgressionPart == -2 || vexProgressionPart == -4) {
            float edge = min(vexProgressionCell.x, vexProgressionCell.y - vexProgressionCell.x);
            color.a *= smoothstep(0.0, 20.0, edge);
        }
        // A fully opaque bitmap pixel can cover a missing atlas row without applying its feather twice.
        if (vexProgressionPart <= -4 && color.a < 1.0) discard;
        if (vexRewardAge >= 0.0) {
            if (vexRewardAge >= 1.0) discard;
            // The incoming layer covers t*a. Source-over leaves (1-t*a) of this outgoing
            // layer visible, so its final contribution must be a*(1-t). Together they
            // retain the original coverage a throughout the crossfade, including its feather.
            color.a *= (1.0 - vexRewardAge) / (1.0 - vexRewardAge * color.a);
        }
    }
    if (vexPanelSize.x > 0.0) {
        vec2 distance = abs(vexPanelPoint - vexPanelSize * 0.5)
            - (vexPanelSize * 0.5 - vec2(vexPanelRadius));
        if (length(max(distance, vec2(0.0))) + min(max(distance.x, distance.y), 0.0) > vexPanelRadius) discard;
        color = vertexColor * ColorModulator;
    }
    if (vexSolidPixel > 0.5) color = vertexColor * ColorModulator;
    if (vexProgressionPart == 8) {
        color = vex_experience_bar();
    } else if (vexProgressionPart >= 0) {
        bool shard = vexProgressionPart >= 2 && vexProgressionPart <= 5;
        int piece = shard ? vexProgressionPart - 2 : -1;
        float ink = texColor.a * step(0.01, texColor.a);
        if (shard && vex_progression_piece(vexProgressionCell) != piece) ink = 0.0;
        vec3 face = color.rgb;
        float backing = 0.0;
        if (vexProgressionPart != 6) {
            // Sample inside the marked cell to keep the shadow on the same animation and glyph quad.
            float offset = vexProgressionPart == 0 ? 1.0 : 0.65;
            float shadow = vex_progression_ink(vec2(offset, offset * 2.0), piece);
            float penumbra = max(vex_progression_ink(vec2(0.0, offset * 2.0), piece),
                vex_progression_ink(vec2(offset * 2.0, offset * 2.0), piece));
            backing = max(shadow * 0.90, penumbra * 0.52) * (1.0 - ink);
        }
        if (vexProgressionPart <= 1) {
            float diagonal = vexRewardPoint.x + vexRewardPoint.y * 0.68;
            float gold = vex_progression_shine(diagonal, 13.0, 16.0, 1.0);
            float violet = vex_progression_shine(diagonal, 36.0, 18.0, -1.0);
            float white = vex_progression_shine(diagonal, 62.0, 19.0, 1.0);
            float flash = (1.0 - smoothstep(11.0, 14.5, vexRewardAge)) * step(10.0, vexRewardAge);
            face = mix(face, vec3(1.0, 0.96, 0.73), max(gold, flash * 0.68));
            face = mix(face, vec3(0.90, 0.76, 1.0), violet);
            face = mix(face, vec3(1.0, 0.99, 0.95), white);
            if (vexRewardAge >= 82.0) {
                // Break the face and shadow with the same moving threshold so they leave together.
                vec2 pixel = floor(vexRewardPoint * 0.72);
                float grain = fract(52.9829189 * fract(dot(pixel, vec2(0.06711056, 0.00583715))));
                float dissolve = (vexRewardAge - 86.0 - abs(vexRewardPoint.x) * 0.035
                    - max(vexRewardPoint.y, 0.0) * 0.052) / 10.0;
                float threshold = grain * 0.70 + 0.20;
                float mask = 1.0 - smoothstep(threshold, threshold + 0.10, dissolve);
                float ember = smoothstep(threshold - 0.20, threshold, dissolve);
                float flare = smoothstep(82.0, 87.0, vexRewardAge)
                    * (1.0 - smoothstep(87.0, 92.0, vexRewardAge));
                face = mix(face, vec3(1.0, 0.97, 0.78), flare * 0.82);
                face = mix(face, vec3(0.80, 0.54, 1.0), ember);
                ink *= mask;
                backing *= mask;
            }
        } else if (shard) {
            face = mix(face, vec3(1.0, 0.70, 0.32),
                smoothstep(10.0, 11.5, vexRewardAge) * (1.0 - smoothstep(14.0, 20.0, vexRewardAge)));
        }
        float coverage = ink + backing;
        color = vec4((face * ink + vec3(0.075, 0.035, 0.115) * backing) / max(coverage, 0.001),
            coverage * vertexColor.a * ColorModulator.a);
    } else if (vexRewardFrame > 0.5) {
        float edge = min(min(vexRewardPoint.x, 224.0 - vexRewardPoint.x),
            min(vexRewardPoint.y, 40.0 - vexRewardPoint.y));
        float sweep = mix(-32.0, 280.0, clamp((vexRewardAge - 3.0) / 11.0, 0.0, 1.0));
        float band = 1.0 - smoothstep(0.0, 28.0, abs(vexRewardPoint.x + vexRewardPoint.y * 0.65 - sweep));
        float shine = band * (1.0 - step(4.0, edge)) * step(3.0, vexRewardAge)
            * (1.0 - step(14.0, vexRewardAge));
        color.rgb = min(vec3(1.0), color.rgb + vec3(0.50, 0.40, 0.64) * shine);
    }
#endif
    float cutoff = 0.1;
#if defined(IS_GUI) && !defined(IS_GRAYSCALE)
    if (vexUi > 0.5) cutoff = 0.005;
#endif
    if (color.a < cutoff) {
        discard;
    }

#ifdef OIT_ALPHA_ONLY
    executeAlphaOnlyPhase(gl_FragCoord.z, color.a);
#else
#ifdef OIT_ACCUMULATE
    color = sampleColorForAccumulation(color);
#endif
#if !defined(IS_SEE_THROUGH) && !defined(IS_GUI)
#ifdef OIT_ACCUMULATE
    vec4 fogColor = vec4(FogColor.rgb * color.a, FogColor.a);
#else
    vec4 fogColor = FogColor;
#endif
    color = apply_fog(color, sphericalVertexDistance, cylindricalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, fogColor);
#endif
    fragColor = color;
#endif
}
