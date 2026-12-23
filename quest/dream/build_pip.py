"""Model, paint and rig Pip the fox.

    blender --background --factory-startup --python quest/dream/build_pip.py

He sits facing -y (glTF +z), about 0.75 m tall. Clips: Idle, Talk, Listen, Think, Happy. Each starts and
ends on the same pose, so the app can switch between them without a jump.
"""
import os
import sys

import bpy
import numpy as np
from mathutils import Euler, Vector

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from bake import bake, studio, to_object  # noqa: E402
from kit import *  # noqa: E402,F403

OUT = os.path.normpath(os.path.join(HERE, "../src/main/assets/dream/pip.glb"))
ORANGE, DEEP, CREAM = lin("#f7823f"), lin("#dd5a2c"), lin("#fff1d8")
SOCK, INNER, BLUSH = lin("#5d3140"), lin("#d9696c"), lin("#ff9c8c")
MINT, TEAL, INK, GOLD = lin("#8ff0da"), lin("#35b9a6"), lin("#191426"), lin("#ffc75a")

studio(160)
pieces = []  # (numpy batch, weights) in one mesh


def ellipsoid(at, size, turn=(0, 0, 0)):
    v, f = sphere(28, 40, size)
    return v @ np.array(Euler(turn).to_matrix()).T + at, f


def fused(shapes, voxel=.0085, rounds=9):
    """Melt overlapping shapes into one smooth skin."""
    batch = Batch("raw")
    for v, f in shapes:
        batch.add(v, f, (1, 1, 1))
    obj = to_object(batch)
    bpy.context.view_layer.objects.active = obj
    remesh = obj.modifiers.new("melt", "REMESH")
    remesh.mode, remesh.voxel_size = "VOXEL", voxel
    soft = obj.modifiers.new("soft", "SMOOTH")
    soft.factor, soft.iterations = .5, rounds
    mesh = obj.evaluated_get(bpy.context.evaluated_depsgraph_get()).to_mesh()
    mesh.calc_loop_triangles()
    v, f = np.empty(len(mesh.vertices) * 3), np.empty(len(mesh.loop_triangles) * 3, int)
    mesh.vertices.foreach_get("co", v)
    mesh.loop_triangles.foreach_get("vertices", f)
    bpy.data.objects.remove(obj)
    return v.reshape(-1, 3), f.reshape(-1, 3)


model, weights = Batch("Pip"), []
BONES = ["root", "body", "head", "ear.L", "ear.R", "eye.L", "eye.R", "mouth", "tail.1", "tail.2", "tail.3", "tail.4", "arm.L", "arm.R", "bell"]


def put(v, f, colour, weight, emit=0):
    model.add(v, f, colour, emit)
    w = np.zeros((len(v), len(BONES)))
    if isinstance(weight, str):
        w[:, BONES.index(weight)] = 1
    else:
        for name, value in weight.items():
            w[:, BONES.index(name)] = value
    weights.append(w / w.sum(1)[:, None])


# --- body: a pear with haunches and two neat front legs ---------------------------------------------------
shapes = [ellipsoid((0, .03, .19), (.155, .145, .19)), ellipsoid((0, -.005, .32), (.115, .105, .13))]
for x in (-1, 1):
    shapes += [ellipsoid((.115 * x, .00, .10), (.078, .125, .100), (0, 0, .25 * x)),
               ellipsoid((.135 * x, -.125, .036), (.045, .075, .036), (0, 0, .15 * x)),
               ellipsoid((.064 * x, -.105, .215), (.043, .046, .165), (-.14, .03 * x, 0)),
               ellipsoid((.062 * x, -.150, .042), (.047, .064, .042))]
v, f = fused(shapes, .008, 7)
bib = smooth(.105, .075, np.hypot(v[:, 0] * 1.0, (v[:, 2] - .27) * .55)) * smooth(-.02, -.055, v[:, 1])
paws = smooth(.115, .085, v[:, 2] + .012 * np.sin(v[:, 0] * 90)) * smooth(-.05, -.085, v[:, 1])
c = mix(ORANGE, DEEP, smooth(.02, .14, v[:, 1]) * .6 + .2 * fbm(v * 14, 3, 2))
c = mix(mix(c, CREAM, bib), SOCK, paws)
arm = smooth(.055, .035, np.abs(np.abs(v[:, 0]) - .064)) * smooth(-.075, -.115, v[:, 1]) * smooth(.36, .24, v[:, 2])
put(v, f, c, {"body": 1 - arm, "arm.L": arm * (v[:, 0] > 0), "arm.R": arm * (v[:, 0] <= 0)})

# --- head: wide cheeks, small muzzle, tall ears ---------------------------------------------------------------
H = np.array((0, -.03, .555))
shapes = [ellipsoid(H, (.200, .165, .158)), ellipsoid(H + (0, -.03, -.045), (.205, .135, .095)), ellipsoid(H + (0, -.150, -.062), (.072, .085, .052)),
          ellipsoid(H + (0, -.02, .10), (.12, .11, .08))]
for x in (-1, 1):  # cheek tufts
    shapes.append(ellipsoid(H + (.185 * x, -.01, -.075), (.075, .055, .036), (0, .55 * x, 0)))
head_v, head_f = fused(shapes, .0085, 8)
ears = []
for x in (-1, 1):
    a, tip = H + (.112 * x, .005, .105), H + (.166 * x, .015, .292)
    line = bezier(a, (a + tip) / 2 + (.022 * x, 0, .012), tip, 18)
    r = np.interp(np.linspace(0, 1, 18), [0, .3, .7, 1], [.074, .068, .042, .012])
    v, f = tube(line, r, 26)
    mid = line[np.minimum(np.arange(len(v)) // 26, 17)]
    v[:, 1] = mid[:, 1] + (v[:, 1] - mid[:, 1]) * .52
    facing = mid[:, 1] - v[:, 1]
    v[:, 1] += np.clip(facing, 0, None) * 1.35 * (np.abs(v[:, 0] - mid[:, 0]) < .8 * .07)  # scoop
    ears.append((v, f, x, facing))
v = head_v
up, ahead, wide = v[:, 2] - H[2], H[1] - v[:, 1], np.abs(v[:, 0])
mask_line = -.012 - .040 * np.cos(np.clip(wide / .085, 0, math.pi)) + .055 * smooth(.09, .2, wide)
white = smooth(.007, -.007, up - mask_line) * smooth(-.02, .03, ahead)
c = mix(ORANGE, DEEP, smooth(.10, .20, up) * .45 + .15 * fbm(v * 12, 3, 5))
c = mix(c, CREAM, white)
blush = np.exp(-(((wide - .128) / .030) ** 2 + ((up + .040) / .017) ** 2)) * smooth(.03, .08, ahead)
put(v, head_f, mix(c, BLUSH, blush * .85), "head")
for v, f, x, facing in ears:
    t = np.clip((v[:, 2] - H[2] - .105) / .187, 0, 1)
    centre_x = H[0] + (.112 + .058 * t + .012 * np.sin(t * 3)) * x
    inside = smooth(.040, .028, np.abs(v[:, 0] - centre_x) / (1.05 - t * .85).clip(.12)) * smooth(.001, .006, facing) * smooth(.80, .58, t)
    c = mix(mix(ORANGE, SOCK, smooth(.70, .90, t)), INNER, inside)
    share = smooth(.02, .28, t)
    put(v, f, c, {"head": 1 - share, "ear.L" if x > 0 else "ear.R": share})
for x, name in ((1, "eye.L"), (-1, "eye.R")):
    at = H + (.078 * x, -.146, .012)
    v, f = sphere(18, 24, (.0315, .015, .0420))
    turn = rot((0, 0, 1), .38 * x)
    iris = mix(INK, lin("#3a2540"), smooth(.0, -.03, v[:, 2]))
    put(v @ turn.T + at, f, iris, name)
    for dx, dz, r in ((-.0095, .0155, .0108), (.0110, -.0160, .0056)):
        q, g = sphere(8, 10, (r, r * .5, r))
        put(q + at + turn @ np.array((dx, -.0136, dz)), g, (1, 1, 1), name, .9)
    brow = np.array([H + (x * bx, -.139 + .10 * (bx - .07), .082 + .008 * math.sin((bx - .055) * 60)) for bx in np.linspace(.055, .10, 9)])
    q, g = tube(brow, .0052 * np.sin(np.linspace(.35, 2.8, 9)), 8)
    put(q, g, DEEP * .7, "head")
nose_at = H + (0, -.233, -.040)
v, f = sphere(14, 20, (.0225, .017, .0155))
put(v + nose_at, f, INK, "head")
q, g = sphere(6, 8, (.006, .003, .004))
put(q + nose_at + (-.006, -.0145, .007), g, (1, 1, 1), "head", .5)
smile = np.array([H + (x, -.222 + 2.4 * x * x + .2 * abs(x), -.0800 + 5.5 * x * x) for x in np.linspace(-.047, .047, 21)])
for point in smile:  # lay it on the muzzle, wherever the surface ended up
    close = np.hypot(head_v[:, 0] - point[0], head_v[:, 2] - point[2]) < .011
    point[1] = head_v[close & (head_v[:, 1] < H[1])][:, 1].min() - .0005
v, f = tube(smile, .0036, 7)
put(v, f, INK, "head")
v, f = sphere(14, 20, (.0245, .012, .022))  # opens when he talks; the bone holds it nearly shut at rest
tongue = smooth(-.004, -.010, v[:, 2])
lip = smile[len(smile) // 2, 1] - H[1]
put(v + H + (0, lip + .0085, -.092), f, mix(lin("#5a1f30"), lin("#ff8a86"), tongue), "mouth")

# --- tail: a plume that wraps to his left ------------------------------------------------------------------------
points = np.array([(.02, .13, .07), (.10, .22, .08), (.24, .24, .12), (.345, .15, .20), (.375, .05, .31), (.335, -.01, .42)])
t = np.linspace(0, 1, 44)
line = np.stack([np.interp(t, np.linspace(0, 1, 6), points[:, k]) for k in range(3)], 1)
for _ in range(14):
    line[1:-1] = (line[:-2] + line[1:-1] * 2 + line[2:]) / 4
radii = np.interp(t, [0, .15, .5, .8, .95, 1], [.030, .058, .098, .074, .024, .004])
v, f = tube(line, radii, 34)
k = t[np.minimum(np.arange(len(v)) // 34, 43)]
around_ = np.tile(np.arange(34), 45)[:len(v)] / 34 * TAU
mid = line[np.minimum(np.arange(len(v)) // 34, 43)]
v = mid + (v - mid) * (1 + .10 * np.sin(around_ * 5 + k * 16) * smooth(.1, .4, k))[:, None]
zig = .69 + .035 * np.sin(around_ * 6)
c = mix(mix(ORANGE, DEEP, .3 + .3 * np.sin(around_ * 5 + k * 16)), CREAM, smooth(-.012, .012, k - zig))
stops = np.array([.12, .38, .64, .9])
near = np.exp(-((k[:, None] - stops[None]) / .15) ** 2)
put(v, f, c, {f"tail.{i + 1}": near[:, i] + 1e-6 for i in range(4)})

# --- scarf and bell ------------------------------------------------------------------------------------------------
a = np.linspace(0, TAU, 61)
loop = np.stack([np.cos(a) * .118, np.sin(a) * .108 - .012, .412 + .010 * np.sin(a * 2) - .012 * np.cos(a - math.pi * 1.5)], 1)
v, f = tube(loop, .036, 18, False)
v[:, 2] += .004 * np.sin(np.repeat(a, 18) * 11)
stripe = np.sin(np.repeat(a, 18) * 12) > .55
put(v, f, np.where(stripe[:, None], TEAL, MINT * .95), "body")
for x, length in ((.050, .135), (.088, .105)):
    q = bezier((x, -.112, .400), (x + .012, -.172, .350), (x + .018, -.158, .400 - length), 14)
    v, f = tube(q, np.linspace(.016, .030, 14), 14)
    m_ = q[np.minimum(np.arange(len(v)) // 14, 13)]
    v[:, 1] = m_[:, 1] + (v[:, 1] - m_[:, 1]) * .32
    band = np.abs((m_[:, 2] - (.400 - length)) - .022) < .006
    put(v, f, np.where(band[:, None], CREAM, MINT * .9), "body")
v, f = sphere(18, 24, (.026, .026, .027))
slot = (np.abs(v[:, 0]) < .003) & (v[:, 2] < 0)
put(v + (0, -.158, .372), f, np.where(slot[:, None], INK, GOLD), "bell")

# --- light and paint --------------------------------------------------------------------------------------------------
obj = to_object(model)
obj.name = obj.data.name = "Pip"
world = bpy.data.worlds.new("Soft")
bpy.context.scene.world = world
world.use_nodes = True
background = next(n for n in world.node_tree.nodes if n.type == "BACKGROUND")
background.inputs[0].default_value, background.inputs[1].default_value = (1, 1, 1, 1), 1.0
lit = bake([obj])[0]
albedo, emit = np.concatenate(model.c), np.concatenate(model.e)
lit = np.clip(np.maximum(lit, albedo * .28) + emit * .5, 0, 1)
mesh = obj.data
for name in ("Col", "Emit"):
    mesh.attributes.remove(mesh.attributes[name])
mesh.color_attributes["Bake"].data.foreach_set("color", np.column_stack([np.sqrt(lit), np.ones(len(lit))]).astype("f4").ravel())
mesh.materials.clear()
paint = bpy.data.materials.new("pip")
paint["meta_spatial_sdk_shader"] = "dream/pip"
paint.use_backface_culling = True
mesh.materials.append(paint)

# --- rig ----------------------------------------------------------------------------------------------------------------
rig = bpy.data.objects.new("Rig", bpy.data.armatures.new("Rig"))
bpy.context.collection.objects.link(rig)
bpy.context.view_layer.objects.active = rig
bpy.ops.object.select_all(action="DESELECT")
rig.select_set(True)
bpy.ops.object.mode_set(mode="EDIT")
seat = {"root": ((0, 0, 0), None), "body": ((0, .03, .05), "root"), "head": ((0, 0, .43), "body"), "ear.L": (tuple(H + (.112, .005, .115)), "head"),
        "ear.R": (tuple(H + (-.112, .005, .115)), "head"), "eye.L": (tuple(H + (.078, -.146, .012)), "head"), "eye.R": (tuple(H + (-.078, -.146, .012)), "head"),
        "mouth": (tuple(H + (0, -.205, -.078)), "head"), "arm.L": ((.064, -.08, .33), "body"), "arm.R": ((-.064, -.08, .33), "body"), "bell": ((0, -.14, .40), "body")}
for i in range(4):
    seat[f"tail.{i + 1}"] = (tuple(line[int((0, .25, .5, .76)[i] * 43)]), f"tail.{i}" if i else "body")
for name in BONES:
    at, parent = seat[name]
    bone = rig.data.edit_bones.new(name)
    bone.head, bone.tail = at, Vector(at) + Vector((0, 0, .06))  # upright bones: local x, z, y = world x, -y... see key()
    if parent:
        bone.parent = rig.data.edit_bones[parent]
bpy.ops.object.mode_set(mode="OBJECT")
w = np.concatenate(weights)
for i, name in enumerate(BONES):
    group = obj.vertex_groups.new(name=name)
    column = np.round(w[:, i], 3)
    for value in np.unique(column):
        if value > .004:
            group.add(np.flatnonzero(column == value).tolist(), float(value), "REPLACE")
obj.parent = rig
obj.modifiers.new("Rig", "ARMATURE").object = rig
rest = {name: rig.data.bones[name].matrix_local.to_3x3() for name in BONES}
FPS = 24
bpy.context.scene.render.fps = FPS
rig.animation_data_create()


def clip(name, seconds, pose, step=2):
    """pose(u, t) returns {bone: (euler in model axes, offset, scale)}. u runs 0..1 and must close the loop."""
    action = bpy.data.actions.new(name)
    rig.animation_data.action = action
    frames = int(seconds * FPS)
    for frame in range(0, frames + 1, step):
        now = pose(frame / frames, frame / FPS)
        for bone in BONES:
            turn, move, scale = now.get(bone, ((0, 0, 0), (0, 0, 0), 1))
            if bone == "mouth" and "mouth" not in now:
                scale = (.35, 1, .04)
            pb = rig.pose.bones[bone]
            m = rest[bone]
            pb.rotation_mode = "QUATERNION"
            pb.rotation_quaternion = (m.inverted() @ Euler(turn).to_matrix() @ m).to_quaternion()
            pb.location = m.inverted() @ Vector(move)
            scale = (scale,) * 3 if np.isscalar(scale) else scale
            pb.scale = (abs((m.inverted() @ Vector((scale[0], 0, 0))).length), abs((m.inverted() @ Vector((0, 0, scale[2]))).length), abs(scale[1]))
            pb.keyframe_insert("rotation_quaternion", frame=frame)
            pb.keyframe_insert("scale", frame=frame)
            if any(move) or frame in (0, frames) or bone in ("body", "root"):
                pb.keyframe_insert("location", frame=frame)
    track = rig.animation_data.nla_tracks.new()
    track.name = name
    track.strips.new(name, 0, action).name = name
    rig.animation_data.action = None


S = lambda u, n=1, p=0.0: math.sin(TAU * (u * n + p))


def shut(u, *moments):
    return min([1.0] + [abs(u - m) / .012 if abs(u - m) < .012 else 1 for m in moments])


def base(u, blinks=(), slow=2, wag=.10):
    lid = max(shut(u, *blinks), .08)
    tail = lambda i: ((0, wag * .5 * (S(u, slow, -.12 * i)), wag * S(u, slow, -.12 * i)), (0, 0, 0), 1)
    return {"body": ((.012 * S(u, slow), 0, 0), (0, 0, 0), (1 + .008 * S(u, slow), 1 + .012 * S(u, slow), 1 + .012 * S(u, slow))),
            "eye.L": ((0, 0, 0), (0, 0, 0), (1, 1, lid)), "eye.R": ((0, 0, 0), (0, 0, 0), (1, 1, lid)),
            **{f"tail.{i + 1}": tail(i) for i in range(4)}, "bell": ((.05 * S(u, slow, .2), .05 * S(u, slow, .1), 0), (0, 0, 0), 1)}


def bump(u, a, b):
    return math.sin(math.pi * (u - a) / (b - a)) ** 2 if a < u < b else 0.0


def idle(u, t):
    p = base(u, (.18, .55, .58, .86), 2, .12)
    look = bump(u, .28, .52) - .8 * bump(u, .66, .90)
    p["head"] = ((.025 * S(u, 2, .1) + .05 * bump(u, .66, .9), .05 * look, .22 * look), (0, 0, 0), 1)
    twitch = bump(u, .40, .44) + bump(u, .45, .49)
    p["ear.L"] = ((0, .22 * twitch, 0), (0, 0, 0), 1)
    p["ear.R"] = ((0, -.22 * bump(u, .78, .82), 0), (0, 0, 0), 1)
    return p


def talk(u, t):
    p = base(u, (.30, .82), 2, .16)
    open_ = abs(S(u, 7)) * (.55 + .45 * abs(S(u, 3, .1)))
    p["mouth"] = ((0, 0, 0), (0, 0, 0), (.55 + .45 * open_, 1, .12 + .88 * open_))
    p["head"] = ((.045 * S(u, 4) + .02, .05 * S(u, 1), .07 * S(u, 2)), (0, 0, .006 * abs(S(u, 4))), 1)
    lift = bump(u, .10, .48)
    p["arm.L"] = ((-.95 * lift, .22 * lift, .10 * lift * S(u, 5)), (0, 0, 0), 1)
    lift = bump(u, .54, .92)
    p["arm.R"] = ((-.80 * lift, -.20 * lift, .10 * lift * S(u, 5)), (0, 0, 0), 1)
    p["ear.L"], p["ear.R"] = ((0, .05 * S(u, 4), 0), (0, 0, 0), 1), ((0, -.05 * S(u, 4), 0), (0, 0, 0), 1)
    return p


def listen(u, t):
    p = base(u, (.35, .8), 1, .05)
    k = .5 - .5 * math.cos(TAU * min(u, 1 - u) * 2) if min(u, 1 - u) < .25 else 1
    p["head"] = ((-.05 * k, .24 * k + .02 * S(u, 2) * k, .10 * k), (0, 0, 0), 1)
    p["ear.L"], p["ear.R"] = ((-.10 * k, -.10 * k, 0), (0, 0, 0), 1 + .08 * k), ((-.10 * k, .10 * k, 0), (0, 0, 0), 1 + .08 * k)
    return p


def think(u, t):
    p = base(u, (.5,), 1, .07)
    k = min(1, min(u, 1 - u) * 5)
    k = k * k * (3 - 2 * k)
    p["head"] = ((-.20 * k, -.10 * k, -.24 * k + .03 * S(u, 2) * k), (0, 0, 0), 1)
    p["arm.R"] = ((-1.55 * k, .30 * k, .06 * S(u, 4) * k), (0, 0, 0), 1)
    p["ear.L"] = ((0, .16 * k, 0), (0, 0, 0), 1)
    return p


def happy(u, t):
    p = base(u, (), 6, .30)
    hop = bump(u, .12, .42) + .65 * bump(u, .50, .76)
    crouch = bump(u, .0, .14) + bump(u, .41, .51)
    p["root"] = ((0, 0, 0), (0, 0, .20 * hop), (1 + .06 * crouch - .03 * hop, 1 + .06 * crouch - .03 * hop, 1 - .11 * crouch + .05 * hop))
    k = min(1, min(u, 1 - u) * 8)
    p["arm.L"], p["arm.R"] = ((-2.0 * k, .55 * k, .25 * S(u, 6) * k), (0, 0, 0), 1), ((-2.0 * k, -.55 * k, -.25 * S(u, 6) * k), (0, 0, 0), 1)
    p["head"] = ((-.16 * k, .13 * S(u, 3) * k, 0), (0, 0, 0), 1)
    p["mouth"] = ((0, 0, 0), (0, 0, 0), (.35 + .75 * k, 1, .04 + .95 * k))
    p["eye.L"] = p["eye.R"] = ((0, 0, 0), (0, 0, 0), (1 + .15 * k, 1, 1 - .62 * k))
    p["ear.L"], p["ear.R"] = ((0, .16 * hop, 0), (0, 0, 0), 1), ((0, -.16 * hop, 0), (0, 0, 0), 1)
    return p


clip("Idle", 8, idle)
clip("Talk", 4, talk, 1)
clip("Listen", 5, listen)
clip("Think", 5, think)
clip("Happy", 1.9, happy, 1)
for name, at in (("nose", (0, -1, .5)),):
    empty = bpy.data.objects.new(name, None)
    empty.location = at
    bpy.context.collection.objects.link(empty)
bpy.ops.object.select_all(action="SELECT")
bpy.ops.export_scene.gltf(filepath=OUT, export_format="GLB", export_extras=True, export_yup=True, export_animation_mode="NLA_TRACKS",
                          export_vertex_color="NAME", export_vertex_color_name="Bake", export_all_vertex_colors=False, export_influence_nb=4, export_skins=True, export_optimize_animation_size=True,
                          export_texcoords=False, export_force_sampling=True, export_lights=False, export_cameras=False)
print("pip", len(mesh.vertices), "vertices", len(mesh.polygons), "triangles", os.path.getsize(OUT) // 1024, "KB")
