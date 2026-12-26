#version 300 es
precision highp float;

uniform vec2 uSize;      // pixels
uniform float uTime;     // runs faster while it is active, so never multiply it by something that changes
uniform float uLevel;    // loudness right now, 0 to 1
uniform float uEnergy;   // how awake it is, 0 to 1
uniform float uSweep;    // how far the light has travelled along the rings
uniform vec3 uCore;
uniform vec3 uGlow;
uniform vec3 uDeep;
out vec4 color;

float hash(vec3 p) {
    p = fract(p * 0.3183099 + vec3(0.1, 0.2, 0.3));
    p *= 17.0;
    return fract(p.x * p.y * p.z * (p.x + p.y + p.z));
}

float noise(vec3 p) {
    vec3 i = floor(p), f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(mix(hash(i), hash(i + vec3(1, 0, 0)), f.x), mix(hash(i + vec3(0, 1, 0)), hash(i + vec3(1, 1, 0)), f.x), f.y),
        mix(mix(hash(i + vec3(0, 0, 1)), hash(i + vec3(1, 0, 1)), f.x), mix(hash(i + vec3(0, 1, 1)), hash(i + vec3(1, 1, 1)), f.x), f.y),
        f.z);
}

const mat3 turn = mat3(0.00, 0.80, 0.60, -0.80, 0.36, -0.48, -0.60, -0.48, 0.64);

// Thin bright threads where layers of noise cross their middle value, bent by slower noise so they flow.
float threads(vec3 p, float t) {
    p += 0.9 * vec3(noise(p * 1.3 + t * 0.35), noise(p * 1.3 + 7.0 - t * 0.3), noise(p * 1.3 + 13.0 + t * 0.25)) - 0.45;
    float sum = 0.0, weight = 0.62;
    for (int i = 0; i < 4; i++) {
        float ridge = 1.0 - abs(2.0 * noise(p + t * 0.12) - 1.0);
        sum += weight * pow(ridge, 7.0);
        p = turn * p * 2.03;
        weight *= 0.62;
    }
    return sum;
}

mat2 spin(float a) { float c = cos(a), s = sin(a); return mat2(c, -s, s, c); }

// A tilted circle around the ball. Its far half is hidden behind the ball.
float ring(vec2 p, float radius, float tilt, float angle, float width, bool front, float dash) {
    p = spin(angle) * p;
    vec2 q = vec2(p.x, p.y / tilt);
    float d = abs(length(q) - radius) * mix(tilt, 1.0, abs(p.x) / radius);
    float along = atan(q.y, q.x);
    float light = 0.35 + 0.65 * pow(0.5 + 0.5 * sin(along + dash), 3.0);
    float line = smoothstep(width, 0.0, d) + 0.25 * exp(-d * 60.0);
    float side = front ? smoothstep(-0.02, 0.02, -p.y) : smoothstep(-0.02, 0.02, p.y);
    return line * light * side;
}

float specks(vec2 p, float t) {
    float sum = 0.0;
    for (int i = 0; i < 14; i++) {
        float n = float(i);
        float a = n * 2.399 + t * (0.05 + 0.04 * fract(n * 0.37));
        float r = 0.80 + 0.26 * fract(n * 0.618) + 0.02 * sin(t * 0.7 + n);
        vec2 at = r * vec2(cos(a), sin(a) * 0.92);
        float d = length(p - at);
        float size = 0.004 + 0.006 * fract(n * 0.731);
        sum += (smoothstep(size, size * 0.3, d) + 0.18 * exp(-d * 45.0)) * (0.4 + 0.6 * sin(t * 1.3 + n * 5.0) * sin(t * 1.3 + n * 5.0));
    }
    return sum;
}

void main() {
    // The ball has radius 0.66 at rest, which leaves room for the rings and for growing with the voice.
    vec2 p = (2.0 * gl_FragCoord.xy - uSize) / min(uSize.x, uSize.y);
    float t = uTime;
    float r = length(p);
    vec2 dir = p / max(r, 1e-4);

    // The outline ripples with the voice, like a drop on a loudspeaker.
    float slow = noise(vec3(dir * 1.6, t * 0.5)) - 0.5;
    float fast = noise(vec3(dir * 4.5, t * 3.2)) - 0.5;
    float radius = 0.64 + 0.045 * uLevel + 0.035 * slow + uLevel * 0.16 * fast;

    float light = 0.0, white = 0.0, alpha = 0.0;
    float k = r / radius;
    if (k < 1.0) {
        float z = sqrt(1.0 - k * k);
        vec3 front = vec3(dir * k, z), back = vec3(dir * k, -z);
        front.xz = spin(t * 0.16) * front.xz;
        back.xz = spin(t * 0.16) * back.xz;
        float near = threads(front * 2.1, t);
        float far = threads(back * 2.1 + 3.0, t);
        float edge = pow(1.0 - z, 1.6);
        float plasma = near * near * (0.95 + 1.1 * edge) + far * far * 0.42;
        light += plasma * (0.75 + 0.55 * uEnergy + 0.7 * uLevel);
        light += 0.22 * edge + 0.02;
        white += pow(near, 5.0) * (0.22 + 0.4 * uLevel);
        alpha = 0.55 + 0.35 * edge;
    }
    // The rim, ragged and bright on the sides.
    float rim = abs(r - radius);
    float ragged = 0.45 + 1.1 * noise(vec3(dir * 5.0, t * 0.8)) * (0.6 + 0.4 * abs(dir.x));
    light += (0.55 * exp(-rim * 55.0) + 0.22 * exp(-rim * 14.0)) * ragged * (0.7 + 0.5 * uEnergy + 0.8 * uLevel);
    white += 0.35 * exp(-rim * 110.0) * ragged * ragged * (0.5 + uLevel);

    // Wisps thrown off the outside.
    if (r > radius && r < 1.0) {
        float out_ = (r - radius) / 0.30;
        float wisp = pow(noise(vec3(dir * 5.5, r * 5.0 - t * 0.8)), 3.0);
        light += wisp * exp(-out_ * 3.2) * (0.7 + 1.8 * uLevel);
    }

    // The core with its halo and small dial.
    float beat = 1.0 + 0.10 * sin(t * 1.8) + 0.6 * uLevel;
    light += 0.8 * exp(-r * 13.0 / beat) + 0.16 * exp(-r * 5.0 / beat);
    white += 1.5 * smoothstep(0.075 * beat, 0.0, r) + 0.7 * exp(-r * 26.0 / beat);
    float dial = 0.5 + 0.5 * sin(atan(p.y, p.x) * 36.0 + t * 0.5);
    light += 0.35 * smoothstep(0.010, 0.0, abs(r - 0.135 * (1.0 + 0.25 * uLevel))) + 0.30 * smoothstep(0.014, 0.0, abs(r - 0.175 * (1.0 + 0.35 * uLevel))) * dial;

    // Rings around the ball.
    float w = 0.0065;
    float behind = smoothstep(radius - 0.01, radius + 0.01, r);
    light += (0.6 + 0.5 * uEnergy) * (
        ring(p - vec2(0.0, -0.20), 0.86, 0.17, 0.03, w, true, uSweep) + behind * ring(p - vec2(0.0, -0.20), 0.86, 0.17, 0.03, w, false, uSweep) +
        ring(p - vec2(0.0, 0.24), 0.83, 0.20, -0.05, w, true, -uSweep * 0.8 + 2.0) + behind * ring(p - vec2(0.0, 0.24), 0.83, 0.20, -0.05, w, false, -uSweep * 0.8 + 2.0));

    // The flare across the middle.
    float flare = exp(-abs(p.y) * (90.0 - 50.0 * uLevel)) * exp(-abs(p.x) * 1.5);
    light += flare * (0.35 + 0.35 * uEnergy + 0.9 * uLevel);
    light += specks(p, t) * (0.5 + 0.5 * uEnergy);

    // Soft light around everything, gone before the edge of the picture.
    light += 0.16 * exp(-max(r - radius, 0.0) * 6.0) * (0.6 + 0.6 * uEnergy + uLevel);
    vec2 border = abs(2.0 * gl_FragCoord.xy / uSize - 1.0);
    float fade = smoothstep(1.0, 0.86, border.x) * smoothstep(1.0, 0.86, border.y);

    light *= 0.42 + 0.58 * uEnergy;
    white *= 0.45 + 0.55 * uEnergy;
    vec3 c = mix(uDeep, uGlow, smoothstep(0.0, 0.7, light)) * light;
    c += uCore * (smoothstep(0.9, 2.4, light) * 0.45 + white);
    c = 1.0 - exp(-c * 1.35);
    // Premultiplied. Light adds to the background, and the ball itself darkens it a little.
    float cover = max(max(c.r, max(c.g, c.b)), alpha * 0.6);
    color = vec4(c, cover) * fade;
}
