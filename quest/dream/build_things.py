"""Build the sky whale, the word lantern, and the effect meshes (dome, clouds, motes, flame, falls).

    blender --background --factory-startup --python quest/dream/build_things.py

Run build_world.py first. It records where the waterfalls start.
"""
import os
import sys

import bpy
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from bake import bake, dusk, relax, studio, to_object  # noqa: E402
from kit import *  # noqa: E402,F403

OUT = os.path.normpath(os.path.join(HERE, "../src/main/assets/dream"))
rng = np.random.default_rng(5)
world = np.load(os.path.join(HERE, ".world.npz"))

# --- whale: nose at +y, nine metres long ---------------------------------------------------------------
LENGTH = 9.0
whale, along, flip = Batch("whale"), [], []
SKIN, SKIN_LIGHT, BELLY = lin("#4668b4"), lin("#86aee6"), lin("#f0efff")


def wadd(v, f, c, e=0, paddle=0, flat=False):
    whale.add(v, f, c, e, 0, flat)
    new = whale.v[-1]
    along.append(np.clip(.5 - new[:, 1] / LENGTH, 0, 1))
    flip.append(np.full(len(new), 0.) if flat else np.broadcast_to(np.asarray(paddle, float), (len(v),)).copy())


def section(s):
    """Half width, half height and spine height along the body, nose to tail."""
    keys = np.array([0, .03, .10, .22, .36, .52, .68, .82, .93, 1])
    w = np.interp(s, keys, [.10, .42, .82, 1.12, 1.20, 1.02, .66, .34, .15, .09])
    h = np.interp(s, keys, [.08, .32, .62, .90, 1.02, .90, .60, .34, .19, .10])
    z = np.interp(s, keys, [-.18, -.16, -.08, 0, .04, .06, .10, .14, .16, .17])
    return w, h, z


rows, seg = 120, 64
s = np.linspace(0, 1, rows)
kernel = np.ones(9) / 9
w, h, z = (np.convolve(np.pad(x, 4, "edge"), kernel, "valid") for x in section(s))
w[0] = h[0] = .02
angle = np.arange(seg) * TAU / seg
v = np.stack([np.cos(angle)[None] * w[:, None], np.repeat((.5 - s)[:, None] * LENGTH, seg, 1),
              np.sin(angle)[None] * h[:, None] * np.where(np.sin(angle) < 0, .92, 1)[None] + z[:, None]], 2).reshape(-1, 3)
S, A = np.repeat(s, seg), np.tile(angle, rows)
under = smooth(.05, -.45, np.sin(A))
groove = under * smooth(.02, .1, S) * smooth(.52, .36, S)
v[:, 2] += groove * (np.cos(A * 34) * .5 + .5) * .045
f = [(i * seg + j, i * seg + (j + 1) % seg, (i + 1) * seg + (j + 1) % seg, (i + 1) * seg + j) for i in range(rows - 1) for j in range(seg)]
f = np.array(f)[:, ::-1]
c = mix(SKIN, SKIN_LIGHT, smooth(.35, .75, fbm(v * 1.4, 4, 3)) * .7)
c = mix(c, BELLY, under * (.85 + .15 * np.cos(A * 34)))
speck = noise(v * 13, 9) > .83
c = np.where((speck & (under < .3))[:, None], mix(c, BELLY, .5), c)
wadd(v, f, c)


def fin(outline, thickness, root, colour, paddle, lift=0.0, n=26, m=8):
    """A tapered blade between a leading and a trailing edge curve."""
    lead, trail = outline
    t = np.linspace(0, 1, n)
    a, b = bezier(*lead, n), bezier(*trail, n)
    k = np.linspace(0, 1, m)
    top, low = [], []
    for i in range(n):
        line = a[i] * (1 - k)[:, None] + b[i] * k[:, None]
        puff = thickness * np.sin(np.pi * np.clip(k * .94 + .03, 0, 1)) * (1 - t[i] * .85)
        top.append(line + np.stack([0 * k, 0 * k, puff + lift * t[i] ** 2], 1))
        low.append(line - np.stack([0 * k, 0 * k, puff - lift * t[i] ** 2], 1))
    grid = np.array([(i * m + j, (i + 1) * m + j, (i + 1) * m + j + 1, i * m + j + 1) for i in range(n - 1) for j in range(m - 1)])
    w_ = np.repeat(t, m)
    c_ = mix(colour, BELLY, smooth(.82, 1, w_)[:, None][:, 0] * .5)
    for part, order in ((np.concatenate(top), 1), (np.concatenate(low), -1)):
        q = part + root
        nx = np.cross(q[grid[0][1]] - q[grid[0][0]], q[grid[0][3]] - q[grid[0][0]])[2]
        g = grid if (nx > 0) == (order > 0) else grid[:, ::-1]
        wadd(q, g, c_, 0, w_ * paddle)


for x in (-1, 1):
    fin((((0, .55, 0), (1.3 * x, .55, -.5), (2.75 * x, -.75, -.75)), ((0, -.35, 0), (1.1 * x, -.45, -.5), (2.75 * x, -.8, -.75))),
        .10, np.array((.92 * x, 1.35, -.38)), SKIN, 1)
    fin((((0, .42, 0), (.75 * x, .2, 0), (1.75 * x, -.78, .06)), ((0, -.42, 0), (.6 * x, -.22, 0), (1.75 * x, -.82, .06))),
        .075, np.array((0, -4.25, .17)), SKIN, 0)
v, f = sphere(10, 14, (.075, .075, .085))
for x in (-1, 1):
    wadd(v + (1.0 * x, 3.0, -.18), f, lin("#0d1020"))
    wadd(v * .3 + (1.065 * x, 3.03, -.14), f, lin("#ffffff"), .8)
# Constellations along the back.
for i in range(150):
    s_, a_ = rng.uniform(.05, .93), rng.uniform(.12, .88) * math.pi
    i_ = int(s_ * (rows - 1))
    at = np.array((math.cos(a_) * w[i_], (.5 - s_) * LENGTH, math.sin(a_) * h[i_] + z[i_]))
    v, f = sphere(5, 7, np.full(3, rng.uniform(.012, .034)))
    tint = lin("#aef6e6") if i % 3 else lin("#ffe2b0")
    wadd(v + at, f, tint, tint * 2.6)
# A garden and a lit cottage carried on the back.
i_ = int(.38 * (rows - 1))
crest = np.array((0, .12 * LENGTH, h[i_] + z[i_]))
v, f = sphere(12, 30, (.72, 1.05, .20))
wadd(v + crest - (0, 0, .06), f, mix(lin("#2f7a63"), lin("#7fd0a0"), fbm(v * 5, 3, 2)))
for at, size, tint in (((.18, -.55, .12), .62, "#ffb3c1"), ((-.35, .42, .08), .42, "#ffd3a8"), ((.40, .30, .06), .36, "#ee7fa6")):
    base = crest + at
    v, f = tube(bezier(base, base + (0, 0, .5 * size), base + (.1 * size, 0, size), 6), np.linspace(.09, .05, 6) * size, 7)
    wadd(v, f, lin("#6d4a54"))
    for k in range(6):
        v, f = sphere(8, 11, np.array((.42, .42, .34)) * size * rng.uniform(.7, 1.1))
        v *= (1 + .5 * (fbm(v / size * 5 + k * 3, 3, k) - .5))[:, None]
        wadd(v + base + rng.normal(0, .28, 3) * size * (1, 1, .4) + (.1 * size, 0, 1.1 * size), f, lin(tint), lin(tint) * .08)
at = crest + (-.10, .02, .10)
v, f = box((.40, .36, .36), (4, 4, 4))
wadd(v + at + (0, 0, .18), f, lin("#f4dcc4"), flat=True)
v = np.array([(-.27, -.25, .36), (.27, -.25, .36), (.27, .25, .36), (-.27, .25, .36), (0, -.23, .66), (0, .23, .66)]) + at
wadd(v, np.array([(0, 4, 5, 3), (1, 2, 5, 4), (0, 1, 4, 4), (2, 3, 5, 5), (0, 3, 2, 1)]), lin("#d9635c"), flat=True)
for x in (-.203, .203):
    q = np.array([(x, -.07, .13), (x, .07, .13), (x, .07, .27), (x, -.07, .27)]) + at
    wadd(q, [(0, 1, 2, 3)] if x > 0 else [(3, 2, 1, 0)], lin("#ffc777"), lin("#ffc777") * 4)

# --- word lantern: thirty centimetres of lit paper -----------------------------------------------------
lamp_ = Batch("lantern")
profile = [(.066, -.13), (.090, -.115), (.110, -.05), (.118, .03), (.108, .10), (.078, .145), (.030, .162), (.001, .164)]
fine = np.array([[np.interp(t, np.linspace(0, 1, len(profile)), [p[k] for p in profile]) for k in (0, 1)] for t in np.linspace(0, 1, 26)])
v, f = lathe(fine, 32)
rib = np.abs(np.cos(np.arctan2(v[:, 1], v[:, 0]) * 4))
v[:, :2] *= (1 + .045 * (1 - rib ** 6))[:, None]
low = smooth(.16, -.12, v[:, 2])
paper = mix(lin("#ff8f4d"), lin("#ffd691"), low)
heat = .30 + 1.55 * low ** 1.4
ribs = smooth(.985, .998, rib)
lamp_.add(v, f, paper, paper * (heat * (1 - .55 * ribs))[:, None])
inner = v.copy()
inner[:, :2] *= .96
lamp_.add(inner, np.array(f)[:, ::-1], paper, lin("#ffcf85") * 2.4)
ring = np.linspace(0, TAU, 33)
v, f = tube(np.stack([np.cos(ring) * .068, np.sin(ring) * .068, np.full(33, -.132)], 1), .0055, 6, False)
lamp_.add(v, f, lin("#7a4632"), lin("#ff9b4a") * .5)
v, f = sphere(8, 10, (.02, .02, .032))
lamp_.add(v + (0, 0, -.115), f, lin("#fff0c0"), lin("#ffdf9a") * 3.6)
for k in range(5):  # tassel
    v, f = tube(np.array([(.004 * k - .008, 0, -.14), (.006 * k - .012, 0, -.215 - .008 * (k % 2))]), .0035, 5)
    lamp_.add(v, f, lin("#e8615a"), lin("#e8615a") * .4)

studio(256)
objects = [to_object(whale), to_object(lamp_)]
objects[1].location = (0, 0, -40)
dusk()
light = bake(objects)
for batch, obj, lit in zip((whale, lamp_), objects, light):
    v, f, c, e, _ = batch.arrays()
    lit = relax((lit - e) / np.maximum(c, .02), f) * np.maximum(c, .02) + e
    if batch is whale:
        lit += c * .10
    n = np.empty(len(v) * 3, "f4")
    obj.data.vertices.foreach_get("normal", n)
    uv = np.column_stack([np.concatenate(flip), np.concatenate(along)]) if batch is whale else np.zeros((len(v), 2))
    rgba = np.column_stack([np.sqrt(np.clip(lit, 0, 4) / 4), np.clip(e.max(1) / 3, 0, 1)])
    path = os.path.join(OUT, batch.name + ".glb")
    write_glb(path, [dict(name=batch.name, material=batch.name, v=v, n=n.reshape(-1, 3), f=f, uv=uv, rgba=rgba)],
              [material(batch.name, batch.name, double=batch is whale)], markers=[("nose", (0, LENGTH / 2, 0)), ("ahead", (0, 10, 0)), ("right", (10, 0, 0))])
    print(batch.name, len(v), "vertices", os.path.getsize(path) // 1024, "KB")


# --- tiling noise -------------------------------------------------------------------------------------------
def tile(octaves, start, seed, ridged=False):
    n, r = 512, np.random.default_rng(seed)
    total, amp, norm = np.zeros((n, n)), 1.0, 0.0
    for o in range(octaves):
        cells = start * 2 ** o
        grad = r.uniform(0, TAU, (cells, cells))
        x = np.arange(n) / n * cells
        i, t = x.astype(int), x % 1
        fade = t * t * t * (t * (t * 6 - 15) + 10)
        layer = np.zeros((n, n))
        for dy in (0, 1):
            for dx in (0, 1):
                g = grad[np.ix_((i + dy) % cells, (i + dx) % cells)]
                dot = np.cos(g) * (t - dx)[None] + np.sin(g) * (t - dy)[:, None]
                layer += dot * (fade if dx else 1 - fade)[None] * (fade if dy else 1 - fade)[:, None]
        total += amp * (1 - np.abs(layer) * 2.6 if ridged else layer)
        norm += amp
        amp *= .5
    total -= total.mean()
    return np.clip(.5 + total / (total.std() * 5), 0, 1)


billow = tile(5, 6, 2, True)
channels = np.stack([tile(5, 4, 1), billow, tile(4, 16, 3)], 2)
# Stored as sRGB so the sampler hands the shader these exact values back.
coded = np.where(channels <= .0031308, channels * 12.92, 1.055 * channels ** (1 / 2.4) - .055)
image = bpy.data.images.new("noise", 512, 512, alpha=False)
image.colorspace_settings.name = "Non-Color"
image.pixels.foreach_set(np.dstack([coded, np.ones((512, 512))]).astype("f4").ravel())
noise_png = os.path.join(HERE, ".noise.png")
image.filepath_raw, image.file_format = noise_png, "PNG"
image.save()

# --- effect meshes ---------------------------------------------------------------------------------------------
parts = []


def part(name, v, f, uv, rgba=(1, 1, 1, 1), n=(0, 0, 1)):
    v = np.asarray(v, float)
    parts.append(dict(name=name, material=name, v=v, n=np.broadcast_to(np.asarray(n, float), v.shape), f=np.asarray(f), uv=np.asarray(uv, float),
                      rgba=np.broadcast_to(np.asarray(rgba, float), (len(v), 4))))


az, el = np.linspace(0, 1, 97), np.linspace(-.35, math.pi / 2, 40)
grid = np.array([(a, e) for e in el for a in az])
v = np.stack([np.sin(grid[:, 0] * TAU) * np.cos(grid[:, 1]), np.cos(grid[:, 0] * TAU) * np.cos(grid[:, 1]), np.sin(grid[:, 1])], 1) * 95
f = np.array([(i * 97 + j, i * 97 + j + 1, (i + 1) * 97 + j + 1, (i + 1) * 97 + j) for i in range(39) for j in range(96)])
part("sky", v, np.concatenate([f[:, [0, 1, 2]], f[:, [0, 2, 3]]]), grid, n=(0, 0, -1))
radius = np.concatenate([np.linspace(0, 40, 41), np.linspace(43, 93.5, 18)])
v = np.array([(math.cos(t) * r, math.sin(t) * r, -8) for r in radius for t in np.arange(96) * TAU / 96])
f = np.array([(i * 96 + j, (i + 1) * 96 + j, (i + 1) * 96 + (j + 1) % 96, i * 96 + (j + 1) % 96) for i in range(58) for j in range(96)])
part("cloud", v, np.concatenate([f[:, [0, 1, 2]], f[:, [0, 2, 3]]]), v[:, :2] * 0)

centre, seed, rgba = [], [], []


def motes(n, kind, position, tint):
    for i in range(n):
        centre.append(position(i))
        seed.append(len(seed))
        rgba.append((*np.clip(tint(i), 0, 1), kind / 4 + .125))


def around(i, inner, outer, low, high):
    t, r = rng.uniform(0, TAU), rng.uniform(inner, outer)
    return math.cos(t) * r, math.sin(t) * r, rng.uniform(low, high)


tips = world["tips"]
motes(150, 0, lambda i: around(i, 1.6, 7.5, .2, 1.9), lambda i: lin("#b8ffd9") if i % 4 else lin("#ffd98a"))
motes(110, 1, lambda i: tips[rng.integers(len(tips))] + rng.normal(0, .5, 3), lambda i: lin(("#ffb3c1", "#ffd3a8", "#ee7fa6")[i % 3]))
motes(54, 2, lambda i: world["fire"], lambda i: np.array((1.0, .42, .10)))
motes(150, 3, lambda i: around(i, 18, 60, -3, 3), lambda i: np.array((1.0, .5, .2)))
centre, seed, rgba = np.array(centre), np.array(seed), np.array(rgba)
corners = np.array([(.25, .25), (.75, .25), (.75, .75), (.25, .75)])
uv = np.tile(corners, (len(centre), 1))
uv[:, 0] += seed.repeat(4)
part("mote", centre.repeat(4, 0), np.arange(len(centre))[:, None, None] * 4 + np.array([(0, 1, 2), (0, 2, 3)])[None], uv, rgba.repeat(4, 0))
parts[-1]["f"] = parts[-1]["f"].reshape(-1, 3)
part("flame", np.repeat(world["fire"][None], 4, 0) + np.array([(-.5, 0, 0), (.5, 0, 0), (.5, 0, 1.5), (-.5, 0, 1.5)]), [(0, 1, 2), (0, 2, 3)],
     [(0, 0), (1, 0), (1, 1), (0, 1)])
v, f, uv = [], [], []
for x, y, z, a, width, drop in world["falls"]:
    start = len(v)
    out, side = np.array((math.cos(a), math.sin(a), 0)), np.array((-math.sin(a), math.cos(a), 0))
    for i in range(18):
        k = i / 17
        at = np.array((x, y, z)) + out * (.10 * width + 1.3 * width * math.sqrt(k)) - (0, 0, drop * k)
        for q in np.linspace(-1, 1, 5):
            v.append(at + side * q * width * (.5 + .35 * k) + out * (1 - q * q) * .15 * width)
            uv.append((q * .5 + .5, k))
    f += [(start + i * 5 + j, start + i * 5 + j + 1, start + (i + 1) * 5 + j + 1) for i in range(17) for j in range(4)]
    f += [(start + i * 5 + j, start + (i + 1) * 5 + j + 1, start + (i + 1) * 5 + j) for i in range(17) for j in range(4)]
part("fall", v, f, uv)
write_glb(os.path.join(OUT, "effects.glb"), parts,
          [material("sky", "sky", double=True, textured=True), material("cloud", "cloud", double=True, textured=True),
           material("fall", "fall", True, True, True), material("mote", "mote", True, True, True), material("flame", "flame", True, True, True)],
          image=noise_png, markers=[("ahead", (0, 10, 0)), ("right", (10, 0, 0))])
print("effects", os.path.getsize(os.path.join(OUT, "effects.glb")) // 1024, "KB")
