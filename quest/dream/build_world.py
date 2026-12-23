"""Build the Hearth dream island.

    blender --background --factory-startup --python quest/dream/build_world.py -- [--draft]

Everything here is generated. No downloaded models, textures or fonts.
Writes GLBs to quest/src/main/assets/dream. Light is baked into vertex colours:
  COLOR_0 rgb = sqrt(baked light / 4), COLOR_0 a = distance-independent emission weight
  TEXCOORD_0  = (firelight, sway). Firelight stays separate so the hearth can flicker.
"""
import os
import sys

import bpy
import numpy as np
from mathutils.kdtree import KDTree

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from bake import bake, dusk, lamp, relax, studio, to_object  # noqa: E402
from kit import *  # noqa: E402,F403

DRAFT = "--draft" in sys.argv
SAMPLES = 48 if DRAFT else 384
OUT = os.path.normpath(os.path.join(HERE, "../src/main/assets/dream"))
os.makedirs(OUT, exist_ok=True)
rng = np.random.default_rng(12)

# Palette: Hearth's mint and apricot, set in a violet dusk.
GRASS_DARK, GRASS, GRASS_TIP = lin("#23605a"), lin("#3f9478"), lin("#7fd69a")
ROCK, ROCK_LIGHT, SOIL = lin("#6b5a7d"), lin("#a792b4"), lin("#5a3f4e")
WOOD, WOOD_LIGHT, BARK = lin("#9a5f42"), lin("#d69a68"), lin("#6d4a54")
MINT, APRICOT, CREAM = lin("#94efdc"), lin("#ffbf90"), lin("#fff0d2")
ROSE, BLUSH, PEACH = lin("#ee7fa6"), lin("#ffb3c1"), lin("#ffd3a8")

FIRE = np.array((-1.55, 2.25, 0.0))
PIP = np.array((1.35, 1.75, 0.0))
TREE = np.array((3.5, -1.6, 0.0))
HOUSE = np.array((-3.7, -3.4, 0.0))


def edge(angle, seed, base):
    p = np.stack([np.cos(angle) * 1.7, np.sin(angle) * 1.7, np.full_like(angle, seed)], 1)
    return base * (.78 + .44 * fbm(p, 3, seed))


HOME_R = 7.4


def ground(x, y):
    """Height of the home island. The wearer's circle is perfectly flat at zero."""
    x, y = np.asarray(x, float), np.asarray(y, float)
    r = np.hypot(x, y)
    p = np.stack([x * .55, y * .55, np.zeros_like(x)], 1)
    hills = (fbm(p, 4, 5) - .42) * 1.0
    knoll = .75 * np.exp(-((x - TREE[0]) ** 2 + (y - TREE[1]) ** 2) / 4.5)
    h = (hills + knoll) * smooth(2.1, 4.6, r)
    for spot, size in ((FIRE, 1.0), (PIP, .8)):
        h = h * smooth(size * .7, size * 1.7, np.hypot(x - spot[0], y - spot[1]))
    near = smooth(1.4, 3.0, np.hypot(x - HOUSE[0], y - HOUSE[1]))
    h = h * near + .1 * (1 - near)
    # The meadow falls away ahead, so the cloud sea opens up from a seated height.
    front = smooth(3.2, 7.6, y + .35 * x) * smooth(6.5, 2.5, -y)
    return h * (1 - .75 * front) - 1.25 * front


def island(batch, at, radius, depth, seed, top=None, rings=26, seg=96, core=0.0, lush=1.0):
    """Grassy top, crumbling rim, hanging rock underneath."""
    angle = np.arange(seg) * TAU / seg
    rim = edge(angle, seed, radius)
    v = [np.array([[0, 0, 0.]])]
    for i in range(1, rings + 1):
        k = (i / rings) ** .8
        ring = np.stack([np.cos(angle) * rim * k, np.sin(angle) * rim * k, np.zeros(seg)], 1)
        v.append(ring)
    v = np.concatenate(v)
    if top is None:
        q = v / radius
        v[:, 2] = (fbm(q * 2.3 + seed, 4, seed) - .45) * radius * .34 * lush
    else:
        v[:, 2] = top(v[:, 0], v[:, 1])
    reach = np.hypot(v[:, 0], v[:, 1]) / np.concatenate([[1], np.tile(rim, rings)])
    v[:, 2] -= smooth(.86, 1, reach) * radius * .045
    f = [(0, 1 + j, 1 + (j + 1) % seg) for j in range(seg)]
    for i in range(rings - 1):
        for j in range(seg):
            a, b = 1 + i * seg + j, 1 + i * seg + (j + 1) % seg
            f += [(a, a + seg, b + seg), (a, b + seg, b)]
    n = fbm(v / radius * 7 + seed, 4, seed + 3)
    colour = mix(GRASS_DARK, GRASS, smooth(.3, .62, n))
    if top is ground:
        patch = fbm(v * .55 + 31, 3, 77)
        colour = mix(colour, lin("#6fc79a"), smooth(.5, .72, patch) * .75)
        colour = mix(colour, lin("#5b5f9c"), smooth(.46, .28, patch) * .55)
    colour = mix(colour, SOIL, smooth(.93, 1, reach) * .8)
    if top is ground:
        path = path_mask(v[:, 0], v[:, 1])
        colour = mix(colour, lin("#c9a287"), path * (.55 + .45 * n))
        burnt = 1 - smooth(.35, .95, np.hypot(v[:, 0] - FIRE[0], v[:, 1] - FIRE[1]))
        colour = mix(colour, lin("#4c3a44"), burnt)
    batch.add(v + at, f, colour)
    # Underside: layers of rock shrinking into a ragged root.
    layers = 22 if radius > 5 else 15
    under, rows = [], []
    lip = v[-seg:]
    for i in range(layers + 1):
        k = i / layers
        shrink = (1 - k) ** .72 * (1 + .1 * math.sin(k * 21 + seed)) + .02
        ring = lip.copy()
        ring[:, :2] *= shrink
        ring[:, 2] = lip[:, 2] * (1 - k) - depth * (k ** 1.15)
        crag = fbm(ring / radius * 3.4 + seed * 3, 4, seed + 9) - .5
        ring[:, :2] *= (1 + crag * 1.0 * min(1, k * 5))[:, None]
        ring[:, 2] += crag * depth * .32 * min(1, k * 4)
        under.append(ring)
        rows.append(np.full(seg, k))
    u, k = np.concatenate(under), np.concatenate(rows)
    f = [(i * seg + j, (i + 1) * seg + j, (i + 1) * seg + (j + 1) % seg, i * seg + (j + 1) % seg)
         for i in range(layers) for j in range(seg)]
    strata = np.sin(u[:, 2] / depth * 46 + fbm(u / radius * 4, 3, seed) * 7) * .5 + .5
    colour = mix(ROCK, ROCK_LIGHT, strata * .6 + .2 * fbm(u / radius * 9, 3, seed))
    colour = mix(SOIL, colour, smooth(.02, .14, k))
    drip = smooth(.62, .8, fbm(np.stack([np.arctan2(u[:, 1], u[:, 0]) * 3, k * 1.2, k * 0 + seed], 1), 3, seed + 1))
    colour = mix(colour, GRASS_DARK, drip * (1 - smooth(.25, .5, k)))
    batch.add(u + at, f, colour, flat=radius < 5)
    return rim


def path_mask(x, y):
    """A worn trail from the deck to the cottage door, and another to the fire."""
    out = np.zeros(len(x))
    p = np.stack([x, y], 1)
    for a, b, width in (((-.6, -.7), (HOUSE[0] + .95, HOUSE[1] + .95), .34), ((-.6, .8), (FIRE[0], FIRE[1]), .36)):
        a, b = np.array(a), np.array(b)
        t = np.clip(((p - a) @ (b - a)) / ((b - a) @ (b - a)), 0, 1)
        spot = a + t[:, None] * (b - a) + np.stack([np.sin(t * 5) * .16, 0 * t], 1)
        out = np.maximum(out, 1 - smooth(width * .6, width * 1.35, np.linalg.norm(p - spot, axis=1)))
    return out


solid, grass, leaves, far = Batch("island"), Batch("grass"), Batch("blossom"), Batch("far")
island(solid, (0, 0, 0), HOME_R, 7.5, 4, top=ground, rings=78, seg=200)

# --- the wearer's deck: planks, brass inlay, a woven rug ------------------------------------------
R = 1.32
for i, x in enumerate(np.arange(-R + .09, R, .185)):
    half = math.sqrt(max(R * R - x * x, 0))
    if half < .2:
        continue
    cut = rng.uniform(-.35, .35) * half
    for lo, hi in ((-half, cut - .006), (cut + .006, half)):
        v, f = box((.172, hi - lo, .05), (3, max(4, int((hi - lo) / .07)), 1), .012)
        shade = rng.uniform(0, 1)
        grain = fbm(v * (22, 2.4, 1) + i * 9, 3, i)
        batch_colour = mix(WOOD, WOOD_LIGHT, np.clip(.25 + .5 * shade + (grain - .5) * .9, 0, 1))
        solid.add(v + (x, (lo + hi) / 2, -.012), f, batch_colour)
a = np.linspace(0, TAU, 129)
ring = np.stack([np.cos(a) * (R + .035), np.sin(a) * (R + .035), np.full(129, .016)], 1)
v, f = tube(ring, .032, 8, False)
solid.add(v, f, lin("#7a4c3a"))
ring[:, :2] *= .955
ring[:, 2] = .0155
v, f = tube(ring, .0075, 6, False)
solid.add(v, f, MINT, MINT * .9)
# Rug: polar mesh with woven bands.
M = 288
rr = np.linspace(0, .74, 100)
spin = np.arange(M) * TAU / M
v = np.concatenate([np.stack([np.cos(spin) * r, np.sin(spin) * r, np.full(M, .0215)], 1) for r in rr])
f = [(i * M + j, (i + 1) * M + j, (i + 1) * M + (j + 1) % M, i * M + (j + 1) % M) for i in range(99) for j in range(M)]
rad, ang = np.hypot(v[:, 0], v[:, 1]), np.arctan2(v[:, 1], v[:, 0])
petal = np.cos(ang * 8) * .06 + .34
c = np.tile(lin("#27556b"), (len(v), 1))
c = np.where((rad < petal)[:, None], lin("#e58a6b"), c)
c = np.where((rad < petal * .72)[:, None], CREAM * .85, c)
c = np.where((rad < .11)[:, None], lin("#eeb054"), c)
c = np.where(((rad > .5) & (rad < .53))[:, None], CREAM * .85, c)
c = np.where(((rad > .57) & (rad < .69) & (np.cos(ang * 24) > 0))[:, None], lin("#57b8a6"), c)
c = c * (.86 + .14 * np.sin(rad * 420))[:, None]
solid.add(v, f, c)

# --- the hearth ----------------------------------------------------------------------------------
for i in range(15):
    t = i / 15 * TAU
    v, f = sphere(8, 12, (rng.uniform(.10, .13), rng.uniform(.11, .15), rng.uniform(.085, .13)))
    v *= (1 + .3 * (fbm(v * 9 + i * 7, 3, i) - .5))[:, None]
    solid.add(place(v, FIRE + (math.cos(t) * .5, math.sin(t) * .5, .06), t), f,
              mix(ROCK, ROCK_LIGHT, rng.uniform(.2, .9)) * .9)
for i in range(6):
    t = i / 6 * TAU + .3
    a0 = FIRE + (math.cos(t) * .34, math.sin(t) * .34, .05)
    b0 = FIRE + (-math.cos(t) * .04, -math.sin(t) * .04, .36)
    line = np.linspace(a0, b0, 14)
    v, f = tube(line, np.linspace(.055, .04, 14), 10)
    hot = smooth(.10, .36, v[:, 2]) * fbm(v * 26, 3, i) ** 2
    solid.add(v, f, mix(lin("#4a2f33"), lin("#1a1218"), hot), hot[:, None] * lin("#ff6a1f") * 3.2)
# Log seats either side of the fire.
for at, yaw, length in ((FIRE + (-1.05, .15, .16), 1.45, .95), (FIRE + (.05, 1.15, .16), .05, 1.05)):
    line = np.stack([np.linspace(-length / 2, length / 2, 26), 0 * np.arange(26), np.sin(np.arange(26) * .5) * .006], 1)
    v, f = tube(line, .15, 28)
    v[:, 1:] *= (1 + .16 * (fbm(np.column_stack([v[:, 0] * 2, np.arctan2(v[:, 2], v[:, 1]) * 4, 0 * v[:, 0]]), 3, 8) - .5))[:, None]
    end = np.abs(v[:, 0]) > length / 2 - .003
    rings = .5 + .5 * np.sin(np.hypot(v[:, 1], v[:, 2]) * 160)
    c = np.where(end[:, None], mix(WOOD_LIGHT, WOOD, rings), mix(BARK, WOOD, fbm(v * (3, 18, 18), 3, 4)))
    solid.add(place(v, at, yaw), f, c)

# --- Pip's cushion, books and tea ------------------------------------------------------------------
v, f = sphere(18, 40, (.40, .40, .10))
v[:, 2] = np.where(v[:, 2] > 0, v[:, 2] * .8, v[:, 2]) + .085
seam = 1 - smooth(.0, .012, np.abs(v[:, 2] - .085))
band = np.cos(np.arctan2(v[:, 1], v[:, 0]) * 10) > 0
c = np.where(band[:, None], lin("#3fae9d"), lin("#2b7f86"))
solid.add(v + PIP, f, mix(c, lin("#f1c56a"), seam))
side = PIP + (.62, .28, 0)
top = 0.0
for i, (w, d, h, colour) in enumerate(((.34, .25, .055, "#c94f55"), (.31, .23, .045, "#eeb054"), (.28, .21, .05, "#2f8f86"))):
    top += h / 2
    turn = (-.2, .16, -.05)[i]
    v, f = box((w, d, h), (6, 5, 1), .02)
    solid.add(place(v, side + (0, 0, top), turn), f, lin(colour))
    v, f = box((w * .965, d * .965, h * .72), (6, 5, 1))
    solid.add(place(v, side + (.008, -.008, top), turn), f, CREAM)
    top += h / 2
v, f = lathe([(0, .0), (.034, .0), (.046, .02), (.052, .055), (.05, .085), (.046, .085), (.044, .06), (0, .058)], 28)
solid.add(v + side + (0, 0, top), f, np.where((v[:, 2] < .0595)[:, None] & (np.hypot(v[:, 0], v[:, 1]) < .045)[:, None],
                                              lin("#7a3f24"), lin("#eaf6ee")))
handle = np.stack([.05 + np.sin(np.linspace(.2, 2.9, 14)) * .03, 0 * np.arange(14), np.linspace(.02, .072, 14)], 1)
v, f = tube(handle, .0065, 8)
solid.add(v + side + (0, 0, top), f, lin("#eaf6ee"))

# --- the wishing tree ------------------------------------------------------------------------------
tips = []


def branch(start, direction, length, radius, depth, seed):
    r = np.random.default_rng(seed)
    n = max(7, int(length * 9))
    p, d, path = np.array(start, float), np.array(direction, float), []
    for i in range(n):
        path.append(p.copy())
        d += r.normal(0, .13, 3) * (1, 1, .6) + (0, 0, .02 if depth else .0)
        d /= np.linalg.norm(d)
        p = p + d * length / (n - 1)
    radii = np.linspace(radius, radius * .58, n)
    if depth == 0:
        radii = radii * (1 + 1.25 * np.exp(-np.linspace(0, 6.5, n)))
    v, f = tube(path, radii, 22 if depth == 0 else 10 if depth < 3 else 6)
    bark = fbm(v * (16, 16, 3.5), 3, seed)
    ring_of = np.minimum(np.arange(len(v)) // (22 if depth == 0 else 10 if depth < 3 else 6), n - 1)
    v = v + (v - np.array(path)[ring_of]) * ((bark - .5) * .35)[:, None]
    solid.add(v, f, mix(BARK * .8, lin("#a27a80"), bark))
    if depth >= 3 or length < .5:
        tips.append(path[-1])
        tips.append(path[len(path) // 2])
        return
    kids = 4 if depth == 0 else 3
    for k in range(kids):
        t = r.uniform(.55, 1) if k else 1
        base = path[int(t * (n - 1))]
        turn = k / kids * TAU + r.uniform(-.5, .5)
        spread = r.uniform(.6, 1.0)
        nd = np.array([math.cos(turn) * spread, math.sin(turn) * spread, r.uniform(.35, .8)])
        if depth == 0:  # reach over the deck so there are blossoms overhead
            nd[0] -= .28
            nd[1] += .18
        branch(base, nd / np.linalg.norm(nd), length * r.uniform(.6, .76), radius * .52, depth + 1, seed * 7 + k + 1)


root = TREE + (0, 0, ground(TREE[:1], TREE[1:2])[0] - .12)
branch(root, (-.14, .08, 1), 2.35, .235, 0, 21)
for k in range(7):  # roots
    t = k / 7 * TAU + .4
    out = np.array([math.cos(t), math.sin(t)])
    q = bezier((*(out * .16), .42), (*(out * .5), .12), (*(out * (1 + .25 * math.sin(k * 3))), 0), 16)
    q[:, 2] += ground(q[:, 0] + TREE[0], q[:, 1] + TREE[1]) - .03
    v, f = tube(q + (TREE[0], TREE[1], 0), np.linspace(.12, .025, 16), 9)
    solid.add(v, f, mix(BARK * .75, lin("#8f6a74"), fbm(v * 14, 3, k)))
tips = np.array(tips)
crown = tips.mean(0)
count = 3000 if DRAFT else 9000
centre = tips[rng.integers(0, len(tips), count)] + rng.normal(0, 1, (count, 3)) * (.34, .34, .25)
centre = centre[np.hypot(centre[:, 0], centre[:, 1]) + centre[:, 2] > 2.2]
size = rng.uniform(.045, .095, len(centre))
out = centre - crown
out /= np.linalg.norm(out, axis=1)[:, None]
facing = out * .9 + rng.normal(0, .65, centre.shape)
facing /= np.linalg.norm(facing, axis=1)[:, None]
side_ = np.cross(facing, rng.normal(0, 1, centre.shape))
side_ /= np.linalg.norm(side_, axis=1)[:, None]
up_ = np.cross(facing, side_)
# A petal: six points, gently cupped.
shape = [(0, -1, 0), (.62, -.25, .16), (.45, .62, .1), (0, 1, 0), (-.45, .62, .1), (-.62, -.25, .16)]
v = np.stack([centre + size[:, None] * (x * side_ + y * up_ + z * facing) for x, y, z in shape], 1).reshape(-1, 3)
f = (np.arange(len(centre))[:, None, None] * 6 + np.array([(0, 1, 5), (1, 2, 5), (2, 4, 5), (2, 3, 4)])[None]).reshape(-1, 3)
tone = np.clip(fbm(centre * 1.1, 3, 8) * 1.5 - .25 + rng.normal(0, .12, len(centre)), 0, 1)
c = np.where((tone < .5)[:, None], mix(ROSE, BLUSH, tone * 2), mix(BLUSH, PEACH, tone * 2 - 1))
glow = np.clip(rng.normal(.10, .06, len(centre)), .03, .3) + (rng.random(len(centre)) < .035) * .8
leaves.add(v, f, c.repeat(6, 0), (c * glow[:, None]).repeat(6, 0), .55)

# --- cottage ------------------------------------------------------------------------------------------
yaw = math.atan2(-HOUSE[1], -HOUSE[0]) - math.pi / 2  # door faces the wearer


def home(v, f, colour, emit=0, flat=False):
    solid.add(place(v, HOUSE + (0, 0, .1), yaw), f, colour, emit, flat=flat)


W, D, H = 1.15, .95, 1.75
v, f = box((W * 2, D * 2, H), (30, 26, 24), 0)
v[:, 2] += H / 2
v[:, :2] *= (1 + .05 * np.sin(v[:, 2] * 1.9) + .035 * (fbm(v * 1.7, 3, 3) - .5))[:, None]
plaster = mix(lin("#e9cdb0"), lin("#fbe8cf"), fbm(v * 5, 4, 2))
plaster = mix(lin("#9c8197"), plaster, smooth(.0, .34, v[:, 2] + .16 * fbm(v * 6, 3, 1)))
home(v, f, plaster)
for x in (-W, W):  # timber corners
    for y in (-D, D):
        v, f = box((.14, .14, H), (1, 1, 14), .02)
        home(v + (x, y, H / 2), f, WOOD * .8)
# A swooping shingled roof.
rows, cols = 24, 44
u = np.linspace(-1, 1, rows + 1)
w = np.linspace(-1, 1, cols + 1)
for shell in (0, 1):
    v = []
    for a_ in u:
        for b_ in w:
            swoop = abs(a_)
            x = a_ * (W + .42)
            z = H + 1.28 * (1 - swoop) ** 1.35 - .16 * swoop + .16 * b_ * b_ - shell * .09
            z += .02 * math.sin(swoop * 60) * (1 - shell)
            v.append((x * (1 + .02 * math.sin(b_ * 40)), b_ * (D + .38), z))
    v = np.array(v)
    f = np.array([(i * (cols + 1) + j, (i + 1) * (cols + 1) + j, (i + 1) * (cols + 1) + j + 1, i * (cols + 1) + j + 1)
                  for i in range(rows) for j in range(cols)])
    if shell:
        f = f[:, ::-1]
    tile = noise(np.stack([np.abs(v[:, 0]) * 9, v[:, 1] * 7, 0 * v[:, 0]], 1), 5)
    home(v, f, mix(lin("#b14b57"), lin("#ee8b69"), tile) if not shell else WOOD * .6)
for sign in (-1, 1):  # gables
    zs = np.linspace(0, 1, 14)
    v, f = [], []
    for t in zs:
        half = (1 - t) * W * 1.02
        z = H - .12 + (1.28 * t ** 1.35 + .02) * 1.0
        v += [(x * half, sign * D * .98, z) for x in np.linspace(-1, 1, 12)]
    f = [(i * 12 + j, i * 12 + j + 1, (i + 1) * 12 + j + 1, (i + 1) * 12 + j) for i in range(13) for j in range(11)]
    f = np.array(f)
    home(np.array(v), f if sign < 0 else f[:, ::-1], lin("#f3d9bb"))
WARM = lin("#ffc777")


def round_window(at, r, normal_y=1, glow=2.6):
    t = np.linspace(0, TAU, 33)
    disc = np.vstack([[0, 0, 0], np.stack([np.cos(t[:-1]) * r, 0 * t[:-1], np.sin(t[:-1]) * r], 1)])
    f = np.array([(0, 1 + (j + 1) % 32, 1 + j) for j in range(32)])
    home(disc + at, f, WARM, WARM * glow)
    v, f = tube(np.stack([np.cos(t) * r, 0 * t, np.sin(t) * r], 1), .04, 8, False)
    home(v + at, f, WOOD)
    for bar in ((r, 0, 0), (0, 0, r)):
        v, f = tube(np.array([-np.array(bar), bar]), .018, 6)
        home(v + at + (0, .015, 0), f, WOOD)


front = D * 1.045
door = np.stack([np.cos(np.linspace(0, math.pi, 25)) * .34, 0 * np.arange(25), .72 + np.sin(np.linspace(0, math.pi, 25)) * .34], 1)
poly = np.vstack([[(0, 0, .55)], [(.34, 0, .0)], door, [(-.34, 0, .0)]])
f = np.array([(0, j + 1, j) for j in range(1, len(poly) - 1)] + [(0, 1, len(poly) - 1)])
home(poly + (-.42, front + .03, 0), f, lin("#2f9b8f"))
v, f = tube(np.vstack([[(.34, 0, 0)], door, [(-.34, 0, 0)]]), .05, 8)
home(v + (-.42, front + .035, 0), f, WOOD)
v, f = sphere(8, 10, (.03, .03, .03))
home(v + (-.2, front + .07, .55), f, lin("#f0c05a"), lin("#f0c05a") * .4)
round_window(np.array((.52, front + .05, .98)), .27)
round_window(np.array((0, front + .03, H + .5)), .17)
v, f = box((.3, .3, 1.1), (3, 3, 9), .02)
home(v + (.7, -.35, H + .95), f, mix(ROCK, ROCK_LIGHT, noise(v * 11, 4)), flat=True)
v, f = box((.9, .4, .12), (8, 4, 1), .03)
home(v + (-.42, front + .24, -.02), f, ROCK_LIGHT)
v, f = box((.66, .16, .13), (6, 2, 1), .02)
home(v + (.52, front + .12, .6), f, WOOD)
for i in range(26):
    v, f = sphere(5, 7, (.045, .045, .045))
    home(v + (.52 + rng.uniform(-.3, .3), front + .13 + rng.uniform(-.06, .08), .69 + rng.uniform(0, .07)), f,
         [ROSE, PEACH, MINT * .7, GRASS][i % 4], [ROSE, PEACH, MINT * .7, GRASS][i % 4] * .12)

# --- string lights ---------------------------------------------------------------------------------------
posts = [np.array((-2.75, .55, 0)), np.array((2.75, 1.15, 0)), np.array((-3.1, 3.7, 0))]
heads = []
for p in posts:
    z = ground(p[:1], p[1:2])[0]
    q = np.array([(p[0], p[1], z - .1 + 2.35 * t) for t in np.linspace(0, 1, 18)])
    q[:, 0] += np.sin(np.linspace(0, 3, 18)) * .035
    v, f = tube(q, np.linspace(.05, .03, 18), 10)
    solid.add(v, f, mix(BARK, WOOD, noise(v * (12, 12, 3), 6)))
    heads.append(q[-1])
anchor = tips[np.argmin(np.linalg.norm(tips - (1.9, -.6, 2.7), axis=1))]
eave = place(np.array([(W, front, H + .1)]), HOUSE + (0, 0, .1), yaw)[0]
for a_, b_, sag, bulbs in ((heads[0], heads[2], .38, 9), (heads[2], heads[1], .30, 15), (heads[1], anchor, .3, 7), (eave, heads[0], .32, 7)):
    mid = (a_ + b_) / 2 - (0, 0, sag * 2)
    q = bezier(a_, mid, b_, 34)
    v, f = tube(q, .006, 5)
    solid.add(v, f, lin("#3a2b3c"))
    for i in range(bulbs):
        at = q[int((i + .5) / bulbs * 33)]
        v, f = sphere(8, 10, (.032, .032, .042))
        tint = [lin("#ffd08a"), lin("#ffb27d"), lin("#a5f1df")][i % 3]
        solid.add(v + at - (0, 0, .05), f, tint, tint * 3.0)

# --- mushrooms, stones, flowers, grass ------------------------------------------------------------------------
def scatter(n, inner, outer=.93, clear=.12):
    out = []
    while len(out) < n:
        t, r = rng.uniform(0, TAU), math.sqrt(rng.uniform(0, 1)) * HOME_R * 1.2
        x, y = r * math.cos(t), r * math.sin(t)
        if r < inner or r > edge(np.array([t]), 4, HOME_R)[0] * outer:
            continue
        if math.hypot(x - FIRE[0], y - FIRE[1]) < .78 or math.hypot(x - PIP[0], y - PIP[1]) < .5:
            continue
        local = place(np.array([(x - HOUSE[0], y - HOUSE[1], 0)]), yaw=-yaw)[0]
        if abs(local[0]) < W + .1 and abs(local[1]) < D + .25 or path_mask(np.array([x]), np.array([y]))[0] > clear:
            continue
        out.append((x, y))
    out = np.array(out)
    return np.column_stack([out, ground(out[:, 0], out[:, 1])])


for i, at in enumerate(scatter(46, 1.75)):
    s = rng.uniform(.5, 1.5)
    v, f = lathe([(.012, -.02), (.014, .03), (.011, .075), (.05, .07), (.056, .083), (.04, .115), (.014, .13), (.001, .132)], 16)
    cap = smooth(.066, .075, v[:, 2])
    tint = [MINT, lin("#8fb4ff"), lin("#ffb0d0")][i % 3]
    solid.add(place(v, at, 0, s, ((1, .4, 0), rng.uniform(-.2, .2))), f, mix(CREAM, tint, cap),
              mix(tint * .12, tint * 1.15, cap))
for i, at in enumerate(scatter(60, 1.6)):
    v, f = sphere(7, 10, rng.uniform(.04, .2) * np.array((1, rng.uniform(.6, 1.1), rng.uniform(.4, .7))))
    v *= (1 + .5 * (fbm(v * 8 + i * 5, 3, i) - .5))[:, None]
    solid.add(place(v, at, rng.uniform(0, 6)), f, mix(ROCK, ROCK_LIGHT, rng.uniform(.1, .9)), flat=True)

tufts = scatter(2200 if DRAFT else 8200, 1.42, .95, .35)
dist = np.hypot(tufts[:, 0], tufts[:, 1])
for blade in range(3):
    n = len(tufts)
    base = tufts + np.column_stack([rng.normal(0, .035, (n, 2)), np.full(n, -.01)])
    lean = np.column_stack([rng.normal(0, .5, (n, 2)), np.ones(n)])
    lean /= np.linalg.norm(lean, axis=1)[:, None]
    tall = rng.uniform(.055, .19, n) * (.75 + .6 * fbm(tufts * 1.3, 2, 9))
    t = rng.uniform(0, TAU, n)
    w = np.column_stack([np.cos(t), np.sin(t), 0 * t]) * .0085 * (1 + dist * .13)[:, None]
    bend = np.column_stack([rng.normal(0, .3, (n, 2)), 0 * t]) * tall[:, None]
    v = np.stack([base - w, base + w, base - w * .75 + lean * (tall * .55)[:, None] + bend * .25,
                  base + w * .75 + lean * (tall * .55)[:, None] + bend * .25, base + lean * tall[:, None] + bend], 1)
    f = np.arange(n)[:, None, None] * 5 + np.array([(0, 1, 3), (0, 3, 2), (2, 3, 4)])[None]
    k = np.array([0, 0, .5, .5, 1])
    warm = fbm(tufts * .7, 3, 15)
    tipc = mix(GRASS_TIP, lin("#a79be6"), smooth(.55, .8, warm) * .5)
    c = (GRASS_DARK * .9)[None, None] * (1 - k)[None, :, None] + tipc[:, None] * k[None, :, None]
    grass.add(v.reshape(-1, 3), f.reshape(-1, 3), c.reshape(-1, 3), 0, np.tile(k * k * .8, n))
blooms = scatter(380, 1.5, .95, .3)
for i, at in enumerate(blooms):
    tall, s = rng.uniform(.09, .2), rng.uniform(.013, .024)
    tint = [ROSE, PEACH, lin("#a9b8ff"), CREAM][i % 4]
    pts = [at + (0, 0, tall)]
    for k in range(5):
        for r_, off in ((1.5, -.35), (1.5, .35)):
            pts.append(at + (math.cos(k * TAU / 5 + off) * s * r_, math.sin(k * TAU / 5 + off) * s * r_, tall + .008))
    f = [(0, 1 + 2 * k, 2 + 2 * k) for k in range(5)]
    grass.add(np.array(pts), f, tint, tint * .3, .7)
    stem = np.array([at + (-.003, 0, 0), at + (.003, 0, 0), at + (0, 0, tall)])
    grass.add(stem, [(0, 1, 2)], GRASS, 0, (0, 0, .7))

# --- other islands ---------------------------------------------------------------------------------------------
falls = []


def far_tree(at, s, tint, seed):
    v, f = tube(bezier(at, at + (0, 0, .5 * s), at + (.12 * s, 0, s), 7), np.linspace(.1, .05, 7) * s, 7)
    far.add(v, f, BARK)
    r = np.random.default_rng(seed)
    for k in range(6):
        v, f = sphere(8, 12, np.array((.42, .42, .34)) * s * r.uniform(.7, 1.15))
        v *= (1 + .55 * (fbm(v / s * 5 + k * 3 + seed, 3, seed + k) - .5))[:, None]
        c = mix(tint * .8, np.minimum(tint * 1.15, 1), smooth(-.3, .3, v[:, 2] / s))
        far.add(v + at + r.normal(0, .3, 3) * s * (1, 1, .45) + (.1 * s, 0, 1.15 * s), f, c, c * .06)


def far_house(at, s, yaw_, roof, tall=1.0):
    def put(v, f, c, e=0, flat=True):
        far.add(place(v, at, yaw_, s), f, c, e, flat=flat)
    v, f = box((1, .85, tall), (4, 4, 4))
    put(v + (0, 0, tall / 2), f, lin("#f4dcc4"))
    v = np.array([(-.65, -.6, tall), (.65, -.6, tall), (.65, .6, tall), (-.65, .6, tall), (0, -.55, tall + .75), (0, .55, tall + .75)])
    put(v, np.array([(0, 4, 5, 3), (1, 2, 5, 4), (0, 1, 4, 4), (2, 3, 5, 5), (0, 3, 2, 1)]), roof)
    for level in range(max(1, int(tall))):
        for x in (-.24, .24):
            for y, order in ((-.436, 1), (.436, -1)):
                q = np.array([(x - .1, y, level + .35), (x + .1, y, level + .35), (x + .1, y, level + .68), (x - .1, y, level + .68)])
                put(q, np.array([(0, 1, 2, 3)[::order]]), WARM, WARM * 3.0)


# bearing (degrees right of ahead), distance, height of the top, radius, depth, seed, contents
ISLANDS = [(-27, 34, -1.5, 6.5, 8, 11, "village"), (31, 40, 2.5, 7.0, 10, 14, "tower"), (62, 27, -3.5, 4.5, 6, 23, "grove"),
           (-66, 30, 3.5, 4.8, 7, 27, "grove"), (4, 62, -2.5, 9.0, 11, 31, "village"), (112, 38, 1.0, 6.5, 9, 37, "village"),
           (-118, 33, -1.0, 6.0, 8, 41, "tower"), (170, 42, 3.0, 7.5, 10, 43, "grove"),
           (-10, 23, -6.0, 1.5, 2.2, 51, ""), (15, 19, -4.0, 1.0, 1.6, 53, ""), (43, 21, 1.8, .9, 1.5, 57, ""),
           (-44, 20, .6, 1.1, 1.7, 59, "sprig"), (-88, 17, -2.0, 1.2, 1.9, 61, "sprig"), (88, 18, 2.6, 1.1, 1.6, 67, "sprig"),
           (145, 21, -1.2, 1.3, 2.0, 71, "sprig"), (-150, 20, 2.2, 1.2, 1.8, 73, "")]
for bearing, distance, z, radius, depth, seed, kind in ISLANDS:
    t = math.radians(bearing)
    at = np.array((math.sin(t) * distance, math.cos(t) * distance, z))
    rim = island(far, at, radius, depth, seed, rings=12 if radius > 2 else 6, seg=64 if radius > 2 else 28)
    r = np.random.default_rng(seed)

    def surface(x, y):
        q = np.array([[x, y, 0.]]) / radius
        return at + (x, y, (fbm(q * 2.3 + seed, 4, seed)[0] - .45) * radius * .34 - .05)

    tints = [ROSE, BLUSH, PEACH, lin("#4aa88f"), lin("#7a8fd8")]
    n = {"village": 5, "tower": 5, "grove": 9, "sprig": 1}.get(kind, 0)
    for k in range(n):
        a_, d_ = k * 2.4 + seed, radius * (.28 + .42 * r.random())
        if kind == "sprig":
            d_ = 0
        far_tree(surface(math.cos(a_) * d_, math.sin(a_) * d_), radius * r.uniform(.2, .32) * (1.8 if kind == "sprig" else 1), tints[(k + seed) % 5], seed + k)
    if kind == "village":
        for k in range(7):
            a_, d_ = k * 1.9 + seed * .7, radius * (.12 + .085 * k)
            far_house(surface(math.cos(a_) * d_, math.sin(a_) * d_), radius * r.uniform(.12, .17), r.uniform(0, 3),
                      [lin("#d9635c"), lin("#3c9c98"), lin("#e79b5b")][k % 3], 1 + (k % 3 == 0))
    if kind == "tower":
        base = surface(0, 0)
        s = radius * .16
        v, f = lathe([(1.0, -.3), (.8, .8), (.66, 2.2), (.58, 3.8), (.95, 4.05), (.95, 4.35), (.62, 4.4), (.62, 5.1)], 20)
        stripe = np.sin(v[:, 2] * 3.2) > .2
        far.add(v * s + base, f, np.where(stripe[:, None], lin("#e8d3d6"), lin("#c06070")), flat=True)
        v, f = lathe([(.55, 4.4), (.58, 4.75), (.55, 5.1)], 16)
        far.add(v * s * 1.14 + base - (0, 0, .7 * s), f, WARM, WARM * 5)
        v, f = lathe([(1.0, 5.05), (.5, 5.7), (.02, 6.5)], 20)
        far.add(v * s + base, f, lin("#2f8f8c"), flat=True)
        for k in range(6):
            q = np.array([(-.09, 0, 0), (.09, 0, 0), (.09, 0, .3), (-.09, 0, .3)])
            far.add(place(q + (0, -.79 + k * .035, .8 + k * .5), base, k * 1.1, s), [(0, 1, 2, 3)], WARM, WARM * 3)
    if radius > 4:  # waterfall from the rim facing the wearer
        toward = math.atan2(-at[1], -at[0]) + r.uniform(-.5, .5)
        j = int((toward % TAU) / TAU * 64) % 64
        start = at + (math.cos(j / 64 * TAU) * rim[j] * .97, math.sin(j / 64 * TAU) * rim[j] * .97, -radius * .03)
        falls.append((start, j / 64 * TAU, radius * .11, z + 9.5))


# --- bake ------------------------------------------------------------------------------------------------------
emission = studio(SAMPLES)
objects = [to_object(b) for b in (solid, grass, leaves, far)]
for obj in objects:
    print("mesh", obj.name, len(obj.data.vertices), "vertices", len(obj.data.polygons), "triangles")

background, moon, glow_back = dusk()
hearth = lamp("POINT", "Hearth", (1.0, .47, .17), 60, shadow_soft_size=.16)
hearth.location = FIRE + (0, 0, .48)


hearth.hide_render = True
ambient = bake(objects)
hearth.hide_render, moon.hide_render, glow_back.hide_render = False, True, True
background.inputs[1].default_value = 0
emission.inputs["Strength"].default_value = 0
firelight = bake(objects)


parts = {}
for batch, obj, light, fire in zip((solid, grass, leaves, far), objects, ambient, firelight):
    v, f, c, e, s = batch.arrays()
    normals = np.empty(len(v) * 3, "f4")
    obj.data.vertices.foreach_get("normal", normals)
    albedo = np.maximum(c, .02)
    if batch is grass:
        # Thin blades bake badly one side at a time. They borrow the light falling on the soil beneath them.
        soil = parts["island"]["irradiance"]
        tree_ = KDTree(len(soil[0]))
        for i, point in enumerate(soil[0]):
            tree_.insert(point, i)
        tree_.balance()
        nearest = np.array([tree_.find(q)[1] for q in v * (1, 1, 0) + np.column_stack([0 * v[:, :2], ground(v[:, 0], v[:, 1])])])
        reach = (1 + .9 * np.clip(s, 0, .8))[:, None]
        light, fire = soil[1][nearest] * c * reach * 1.15 + e, soil[2][nearest] * c * reach * 1.2
    elif batch is not leaves:  # smooth the light, not the paint
        light = relax((light - e) / albedo, f) * albedo + e
        fire = relax(fire / albedo, f) * albedo
    if batch is solid:
        flat_ = np.flatnonzero((np.hypot(v[:, 0], v[:, 1]) < HOME_R * 1.3) & (np.arange(len(v)) < 1 + 78 * 200))
        lift = relax(np.column_stack([light / albedo]), f, 3)[flat_], relax(fire / albedo, f, 3)[flat_]
        irradiance = (v[flat_], *lift)
    heat = (fire @ (.6, .3, .1)) if batch is not far else np.zeros(len(v))
    glow = np.clip(e.max(1) / 3, 0, 1)
    parts[batch.name] = dict(name=batch.name, v=v, n=normals.reshape(-1, 3), f=f, uv=np.column_stack([heat, s]),
                             rgba=np.column_stack([np.sqrt(np.clip(light, 0, 4) / 4), glow]))
    if batch is solid:
        parts["island"]["irradiance"] = irradiance
    print("light", batch.name, "median", np.median(light, 0).round(3), "p99", np.percentile(light, 99, 0).round(2),
          "fire p99", np.percentile(heat, 99).round(3))

MARKS = [("ahead", (0, 10, 0)), ("right", (10, 0, 0)), ("hearth", FIRE + (0, 0, .4)), ("pip", PIP + (0, 0, .16)), ("crown", crown)]
write_glb(os.path.join(OUT, "island.glb"),
          [dict(parts["island"], material="solid"), dict(parts["grass"], material="soft"), dict(parts["blossom"], material="soft")],
          [material("solid", "solid"), material("soft", "solid", double=True)], markers=MARKS)
write_glb(os.path.join(OUT, "far.glb"), [dict(parts["far"], material="solid")], [material("solid", "solid")])
np.savez(os.path.join(HERE, ".world.npz"), falls=np.array([(*p, a_, w_, h_) for p, a_, w_, h_ in falls]), crown=crown, fire=FIRE,
         tips=tips)
for name in ("island.glb", "far.glb"):
    print(name, os.path.getsize(os.path.join(OUT, name)) // 1024, "KB")
