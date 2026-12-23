"""Small numpy modelling kit used by the dream world builders. Runs inside Blender's Python.

Conventions: Blender axes while modelling (x right, y ahead of the wearer, z up, metres).
Every solid vertex carries an albedo, an emission colour, and a sway weight. Cycles bakes the
light into the vertices, so the headset draws the island with no lights and no textures.
"""
import json
import math
import struct

import numpy as np

TAU = math.tau


# --- noise -------------------------------------------------------------------------------------

def _hash(ix, iy, iz, seed):
    n = (ix * 374761393 + iy * 668265263 + iz * 2147483647 + seed * 1274126177) & 0xFFFFFFFF
    n = ((n ^ (n >> 13)) * 1274126177) & 0xFFFFFFFF
    n = ((n ^ (n >> 16)) * 2246822519) & 0xFFFFFFFF
    return ((n ^ (n >> 13)) & 0xFFFFFF) / float(0xFFFFFF)


def noise(p, seed=0):
    p = np.asarray(p, float)
    base = np.floor(p).astype(np.int64)
    f = p - base
    f = f * f * f * (f * (f * 6 - 15) + 10)
    out = np.zeros(len(p))
    for dx in (0, 1):
        for dy in (0, 1):
            for dz in (0, 1):
                w = (np.where(dx, f[:, 0], 1 - f[:, 0]) * np.where(dy, f[:, 1], 1 - f[:, 1])
                     * np.where(dz, f[:, 2], 1 - f[:, 2]))
                out += w * _hash(base[:, 0] + dx, base[:, 1] + dy, base[:, 2] + dz, seed)
    return out


def fbm(p, octaves=4, seed=0):
    p = np.asarray(p, float)
    total, amp, norm = np.zeros(len(p)), 1.0, 0.0
    for o in range(octaves):
        total += amp * noise(p * 2 ** o + o * 17.3, seed + o)
        norm += amp
        amp *= .5
    return total / norm


def smooth(a, b, x):
    t = np.clip((np.asarray(x, float) - a) / (b - a), 0, 1)
    return t * t * (3 - 2 * t)


def lin(hexa):
    """#rrggbb to linear RGB."""
    c = np.array([int(hexa[i:i + 2], 16) for i in (1, 3, 5)]) / 255
    return np.where(c <= .04045, c / 12.92, ((c + .055) / 1.055) ** 2.4)


def mix(a, b, t):
    t = np.asarray(t, float)
    if t.ndim:
        t = t[:, None]
    return np.asarray(a) * (1 - t) + np.asarray(b) * t


# --- batches -----------------------------------------------------------------------------------

class Batch:
    """Accumulates geometry. One batch becomes one draw call."""

    def __init__(self, name):
        self.name, self.n = name, 0
        self.v, self.f, self.c, self.e, self.s, self.flat = [], [], [], [], [], []

    def add(self, v, f, color, emit=0, sway=0, flat=False):
        v = np.asarray(v, float)
        f = np.asarray(f, int)
        if f.shape[1] == 4:
            f = np.concatenate([f[:, [0, 1, 2]], f[:, [0, 2, 3]]])
        f = f[(f[:, 0] != f[:, 1]) & (f[:, 1] != f[:, 2]) & (f[:, 0] != f[:, 2])]
        color = np.asarray(color, float)
        emit = np.asarray(emit, float)
        if emit.ndim == 0:
            emit = np.full(3, float(emit))
        if flat:  # split so the facets stay crisp
            v = v[f].reshape(-1, 3)
            if color.ndim == 2:
                color = color[f].mean(1).repeat(3, 0)
            if emit.ndim == 2:
                emit = emit[f].mean(1).repeat(3, 0)
            if np.ndim(sway):
                sway = np.asarray(sway)[f].reshape(-1)
            f = np.arange(len(v)).reshape(-1, 3)
        self.v.append(v)
        self.f.append(f + self.n)
        self.c.append(np.broadcast_to(color, (len(v), 3)).copy())
        self.e.append(np.broadcast_to(emit, (len(v), 3)).copy())
        self.s.append(np.broadcast_to(np.asarray(sway, float), (len(v),)).copy())
        self.n += len(v)

    def arrays(self):
        return [np.concatenate(x) for x in (self.v, self.f, self.c, self.e, self.s)]


# --- shapes ------------------------------------------------------------------------------------

def rot(axis, angle):
    axis = np.asarray(axis, float) / np.linalg.norm(axis)
    x, y, z = axis
    c, s = math.cos(angle), math.sin(angle)
    k = np.array([[0, -z, y], [z, 0, -x], [-y, x, 0]])
    return np.eye(3) + s * k + (1 - c) * k @ k


def place(v, at=(0, 0, 0), yaw=0, scale=1, tilt=None):
    v = np.asarray(v, float) * scale
    if tilt is not None:
        v = v @ rot(*tilt).T
    return v @ rot((0, 0, 1), yaw).T + np.asarray(at, float)


def sphere(rings=12, seg=18, squash=(1, 1, 1)):
    v = [(0, 0, 1)]
    for i in range(1, rings):
        a = math.pi * i / rings
        for j in range(seg):
            b = TAU * j / seg
            v.append((math.sin(a) * math.cos(b), math.sin(a) * math.sin(b), math.cos(a)))
    v.append((0, 0, -1))
    f = [(0, 1 + j, 1 + (j + 1) % seg) for j in range(seg)]
    for i in range(rings - 2):
        for j in range(seg):
            a, b = 1 + i * seg + j, 1 + i * seg + (j + 1) % seg
            f += [(a, a + seg, b + seg), (a, b + seg, b)]
    last = 1 + (rings - 2) * seg
    f += [(last + j, len(v) - 1, last + (j + 1) % seg) for j in range(seg)]
    return np.array(v) * squash, np.array(f)


def lathe(profile, seg=24, wobble=0):
    """Revolve (radius, height) pairs, listed bottom to top."""
    v, f = [], []
    for r, h in profile:
        for j in range(seg):
            a = TAU * j / seg
            k = 1 + wobble * math.sin(a * 5 + h * 9)
            v.append((r * k * math.cos(a), r * k * math.sin(a), h))
    for i in range(len(profile) - 1):
        for j in range(seg):
            a, b = i * seg + j, i * seg + (j + 1) % seg
            f.append((a, b, b + seg, a + seg))
    return np.array(v), np.array(f)


def tube(path, radii, seg=10, caps=True):
    path = np.asarray(path, float)
    radii = np.broadcast_to(radii, (len(path),))
    tangent = np.gradient(path, axis=0)
    tangent /= np.linalg.norm(tangent, axis=1)[:, None] + 1e-9
    side = np.cross(tangent[0], (0, 0, 1) if abs(tangent[0][2]) < .9 else (1, 0, 0))
    v, f = [], []
    for p, t, r in zip(path, tangent, radii):
        side = side - t * side.dot(t)
        side /= np.linalg.norm(side) + 1e-9
        up = np.cross(t, side)
        a = np.arange(seg) * TAU / seg
        v.append(p + r * (np.cos(a)[:, None] * side + np.sin(a)[:, None] * up))
    v = np.concatenate(v)
    for i in range(len(path) - 1):
        for j in range(seg):
            a, b = i * seg + j, i * seg + (j + 1) % seg
            f.append((a, b, b + seg, a + seg))
    if caps:
        for end, order in ((0, -1), (len(path) - 1, 1)):
            v = np.vstack([v, path[end]])
            for j in range(seg):
                tri = (end * seg + j, end * seg + (j + 1) % seg, len(v) - 1)
                f.append((tri[0], tri[1], tri[2], tri[2]) if order > 0 else (tri[1], tri[0], tri[2], tri[2]))
    return v, np.array(f)


def box(size, cuts=(1, 1, 1), bevel=.0):
    """A subdivided box centred on the origin. Subdivision gives the vertex bake room for shadows."""
    v, f = [], []
    size = np.asarray(size, float) / 2
    for axis in range(3):
        for sign in (-1, 1):
            u, w = (axis + 1) % 3, (axis + 2) % 3
            nu, nw, start = cuts[u] + 1, cuts[w] + 1, len(v)
            for i in range(nu):
                for j in range(nw):
                    p = np.zeros(3)
                    p[axis], p[u], p[w] = sign, 2 * i / (nu - 1) - 1, 2 * j / (nw - 1) - 1
                    v.append(p * size)
            for i in range(nu - 1):
                for j in range(nw - 1):
                    a = start + i * nw + j
                    quad = (a, a + nw, a + nw + 1, a + 1)
                    f.append(quad if sign > 0 else quad[::-1])
    v = np.array(v)
    if bevel:  # pull corners in for a hand-carved look
        k = np.abs(v) / size
        corner = np.sort(k, 1)[:, 1]
        v = v * (1 - bevel * smooth(.8, 1, corner))[:, None]
    return v, np.array(f)


def bezier(a, b, c, n=12):
    t = np.linspace(0, 1, n)[:, None]
    a, b, c = (np.asarray(x, float) for x in (a, b, c))
    return (1 - t) ** 2 * a + 2 * t * (1 - t) * b + t * t * c


# --- GLB ---------------------------------------------------------------------------------------

def _yup(v):
    v = np.asarray(v, float)
    return np.stack([v[:, 0], v[:, 2], -v[:, 1]], 1)


def write_glb(path, parts, materials, image=None, markers=()):
    """parts: dicts with name, material, v, n, uv, rgba, f. Colours are written as normalised bytes."""
    blob, views, accessors, meshes, nodes = bytearray(), [], [], [], []

    def push(data, target=None):
        while len(blob) % 4:
            blob.append(0)
        view = {"buffer": 0, "byteOffset": len(blob), "byteLength": len(data)}
        if target:
            view["target"] = target
        blob.extend(data)
        views.append(view)
        return len(views) - 1

    def accessor(array, kind, component, normalized=False, bounds=False, target=34962):
        a = {"bufferView": push(array.tobytes(), target), "componentType": component, "count": len(array), "type": kind}
        if normalized:
            a["normalized"] = True
        if bounds:
            a["min"], a["max"] = array.min(0).tolist(), array.max(0).tolist()
        accessors.append(a)
        return len(accessors) - 1

    names = [m["name"] for m in materials]
    for part in parts:
        attributes = {
            "POSITION": accessor(_yup(part["v"]).astype("<f4"), "VEC3", 5126, bounds=True),
            "NORMAL": accessor(_yup(part["n"]).astype("<f4"), "VEC3", 5126),
            "TEXCOORD_0": accessor(np.asarray(part["uv"]).astype("<f4"), "VEC2", 5126),
            "COLOR_0": accessor((np.clip(part["rgba"], 0, 1) * 255 + .5).astype("u1"), "VEC4", 5121, True),
        }
        index = accessor(np.asarray(part["f"]).astype("<u4").reshape(-1), "SCALAR", 5125, target=34963)
        meshes.append({"name": part["name"], "primitives": [
            {"attributes": attributes, "indices": index, "material": names.index(part["material"])}]})
        nodes.append({"name": part["name"], "mesh": len(meshes) - 1})
    for name, at in markers:
        nodes.append({"name": name, "translation": _yup([at])[0].tolist()})
    doc = {"asset": {"version": "2.0", "generator": "Hearth quest/dream"}, "scene": 0,
           "scenes": [{"nodes": list(range(len(nodes)))}], "nodes": nodes, "meshes": meshes, "materials": materials}
    if image:
        doc["images"] = [{"bufferView": push(open(image, "rb").read()), "mimeType": "image/png"}]
        doc["samplers"] = [{"magFilter": 9729, "minFilter": 9987, "wrapS": 10497, "wrapT": 10497}]
        doc["textures"] = [{"source": 0, "sampler": 0}]
    while len(blob) % 4:
        blob.append(0)
    doc.update(accessors=accessors, bufferViews=views, buffers=[{"byteLength": len(blob)}])
    head = json.dumps(doc, separators=(",", ":")).encode()
    head += b" " * (-len(head) % 4)
    with open(path, "wb") as out:
        out.write(struct.pack("<III", 0x46546C67, 2, 28 + len(head) + len(blob)))
        out.write(struct.pack("<II", len(head), 0x4E4F534A) + head)
        out.write(struct.pack("<II", len(blob), 0x004E4942) + blob)


def material(name, shader, blend=False, double=False, textured=False):
    pbr = {"baseColorFactor": [1, 1, 1, 1], "metallicFactor": 0, "roughnessFactor": 1}
    if textured:
        pbr["baseColorTexture"] = {"index": 0}
    return {"name": name, "pbrMetallicRoughness": pbr, "alphaMode": "BLEND" if blend else "OPAQUE",
            "doubleSided": double, "extras": {"meta_spatial_sdk_shader": f"dream/{shader}"}}
