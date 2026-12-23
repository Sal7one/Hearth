"""Cycles setup shared by the builders: numpy batches in, light per vertex out."""
import bpy
import numpy as np
from mathutils import Vector

from kit import lin

MATERIAL = None


def to_object(batch):
    v, f, c, e, s = batch.arrays()
    mesh = bpy.data.meshes.new(batch.name)
    mesh.vertices.add(len(v))
    mesh.vertices.foreach_set("co", v.astype("f4").ravel())
    mesh.loops.add(len(f) * 3)
    mesh.loops.foreach_set("vertex_index", f.astype("i4").ravel())
    mesh.polygons.add(len(f))
    mesh.polygons.foreach_set("loop_start", np.arange(0, len(f) * 3, 3, dtype="i4"))
    mesh.polygons.foreach_set("use_smooth", np.ones(len(f), bool))
    mesh.update(calc_edges=True)
    for name, data in (("Col", c), ("Emit", e)):
        layer = mesh.attributes.new(name, "FLOAT_COLOR", "POINT")
        layer.data.foreach_set("color", np.column_stack([data, np.ones(len(v))]).astype("f4").ravel())
    mesh.color_attributes.new("Bake", "FLOAT_COLOR", "POINT")
    mesh.color_attributes.active_color = mesh.color_attributes["Bake"]
    obj = bpy.data.objects.new(batch.name, mesh)
    bpy.context.collection.objects.link(obj)
    mesh.materials.append(MATERIAL)
    return obj


def studio(samples):
    """An empty Cycles scene whose one material paints from vertex colours."""
    global MATERIAL
    bpy.ops.wm.read_factory_settings(use_empty=True)
    scene = bpy.context.scene
    scene.render.engine = "CYCLES"
    scene.cycles.samples = samples
    scene.cycles.max_bounces = 5
    scene.cycles.sample_clamp_indirect = 4
    prefs = bpy.context.preferences.addons["cycles"].preferences
    prefs.compute_device_type = "OPTIX"
    prefs.get_devices()
    for device in prefs.devices:
        device.use = device.type == "OPTIX"
    scene.cycles.device = "GPU"

    MATERIAL = bpy.data.materials.new("Bake")
    MATERIAL.use_nodes = True
    nodes, links = MATERIAL.node_tree.nodes, MATERIAL.node_tree.links
    nodes.clear()
    surface_out = nodes.new("ShaderNodeOutputMaterial")
    diffuse, emission, total = nodes.new("ShaderNodeBsdfDiffuse"), nodes.new("ShaderNodeEmission"), nodes.new("ShaderNodeAddShader")
    for name, target in (("Col", diffuse), ("Emit", emission)):
        attribute = nodes.new("ShaderNodeAttribute")
        attribute.attribute_name = name
        links.new(attribute.outputs["Color"], target.inputs["Color"])
    links.new(diffuse.outputs[0], total.inputs[0])
    links.new(emission.outputs[0], total.inputs[1])
    links.new(total.outputs[0], surface_out.inputs["Surface"])
    return emission


def lamp(kind, name, colour, energy, **kw):
    data = bpy.data.lights.new(name, kind)
    data.color, data.energy = colour, energy
    for key, value in kw.items():
        setattr(data, key, value)
    obj = bpy.data.objects.new(name, data)
    bpy.context.collection.objects.link(obj)
    return obj


def dusk():
    """Dusk: indigo above, coral at the horizon, a cool moon ahead and the afterglow to the right."""
    scene = bpy.context.scene
    world = bpy.data.worlds.new("Dusk")
    scene.world = world
    world.use_nodes = True
    wn, wl = world.node_tree.nodes, world.node_tree.links
    coords, split = wn.new("ShaderNodeTexCoord"), wn.new("ShaderNodeSeparateXYZ")
    ramp = wn.new("ShaderNodeValToRGB")
    wl.new(coords.outputs["Generated"], split.inputs[0])
    shift = wn.new("ShaderNodeMath")
    shift.operation, shift.inputs[1].default_value, shift.inputs[2].default_value = "MULTIPLY_ADD", .5, .5
    wl.new(split.outputs["Z"], shift.inputs[0])
    wl.new(shift.outputs[0], ramp.inputs[0])
    stops = ramp.color_ramp.elements
    stops[0].position, stops[0].color = .30, (*lin("#7a5f9e"), 1)
    stops[1].position, stops[1].color = .95, (*lin("#4a5fae"), 1)
    warm_stop = stops.new(.52)
    warm_stop.color = (*lin("#f59a8c"), 1)
    upper = stops.new(.68)
    upper.color = (*lin("#8d72c4"), 1)
    background = wn["Background"] if "Background" in wn else wn.new("ShaderNodeBackground")
    wl.new(ramp.outputs[0], background.inputs[0])
    background.inputs[1].default_value = .62
    moon = lamp("SUN", "Moon", (.72, .82, 1.0), 2.5, angle=.06)
    moon.rotation_euler = Vector((.22, -1, -.62)).to_track_quat("-Z", "Y").to_euler()  # from ahead and slightly left
    glow_back = lamp("SUN", "Afterglow", (1.0, .52, .38), 1.25, angle=.5)
    glow_back.rotation_euler = Vector((-.9, .12, -.26)).to_track_quat("-Z", "Y").to_euler()
    return background, moon, glow_back


def bake(objects):
    out = []
    for obj in objects:
        bpy.ops.object.select_all(action="DESELECT")
        obj.select_set(True)
        bpy.context.view_layer.objects.active = obj
        bpy.ops.object.bake(type="COMBINED", target="VERTEX_COLORS")
        data = np.empty(len(obj.data.vertices) * 4, "f4")
        obj.data.color_attributes["Bake"].data.foreach_get("color", data)
        out.append(np.nan_to_num(data.reshape(-1, 4)[:, :3]))
    return out


def relax(value, f, rounds=1):
    """Average each vertex with its neighbours once to remove bake speckle, keeping edges mostly intact."""
    for _ in range(rounds):
        total_, weight = value.copy() * 2, np.full(len(value), 2.0)
        for a_, b_ in ((0, 1), (1, 2), (2, 0)):
            np.add.at(total_, f[:, a_], value[f[:, b_]])
            np.add.at(total_, f[:, b_], value[f[:, a_]])
            np.add.at(weight, f[:, a_], 1)
            np.add.at(weight, f[:, b_], 1)
        value = total_ / weight[:, None]
    return value
