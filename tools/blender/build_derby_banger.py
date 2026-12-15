"""Build the procedural oncraft race car "Derby Banger" in Blender 5.x.

Run inside Blender (live via blender MCP or headless):
    blender --background --python tools/blender/build_derby_banger.py

Authoring frame (Blender, Z up, +Y forward) maps to the OnCraft model
contract through the glTF exporter (export_yup=True):
    model +X = right, +Y = up, -Z = forward (metres, origin on the ground
    under the car centre).

Outputs go to race-assets/cars/derby_banger/:
    wheel.glb
    body_<livery>.glb              (5 clean liveries)
    body_<livery>_damaged.glb      (5 damaged stages)
    truck_manifest.json
    derby_banger.race-car.json
    derby_banger.blend             (ignored by git)
"""

import json
import math
import os
from pathlib import Path

import bmesh
import bpy
from mathutils import Vector

REPO_ROOT = Path(__file__).resolve().parents[2]
OUT_DIR = str(REPO_ROOT / "race-assets" / "cars" / "derby_banger")
BLEND_PATH = os.path.join(OUT_DIR, "derby_banger.blend")

WHEEL_X = 0.85
WHEEL_FRONT_Y = 1.45
WHEEL_REAR_Y = -1.45
WHEEL_RADIUS = 0.35
WHEEL_WIDTH = 0.215

LIVERIES = [
    {
        "id": "rusty_rooster",
        "name": "Rusty Rooster",
        "primary": "#B3261E",
        "secondary": "#F2E8D5",
    },
    {
        "id": "midnight_wrecker",
        "name": "Midnight Wrecker",
        "primary": "#1F3A93",
        "secondary": "#F2C230",
    },
    {
        "id": "toxic_lemon",
        "name": "Toxic Lemon",
        "primary": "#E0B400",
        "secondary": "#23262B",
    },
    {
        "id": "swamp_rat",
        "name": "Swamp Rat",
        "primary": "#4C5B2F",
        "secondary": "#E8E2D0",
    },
    {
        "id": "copperhead",
        "name": "Copperhead",
        "primary": "#C25E1A",
        "secondary": "#1E1E24",
    },
]

MATS = {}


def hex_to_linear(hex_color):
    value = hex_color.lstrip("#")
    channels = [int(value[i:i + 2], 16) / 255.0 for i in (0, 2, 4)]

    def conv(c):
        return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4

    return tuple(conv(c) for c in channels)


def principled(mat):
    return next(n for n in mat.node_tree.nodes if n.type == "BSDF_PRINCIPLED")


def make_material(name, hex_color, metallic=0.0, roughness=0.5,
                  emission=None, emission_strength=0.0, existing=False):
    mat = bpy.data.materials.get(name) if existing else None
    if mat is None:
        mat = bpy.data.materials.new(name)
    mat.use_nodes = True
    bsdf = principled(mat)
    bsdf.inputs["Base Color"].default_value = (*hex_to_linear(hex_color), 1.0)
    bsdf.inputs["Metallic"].default_value = metallic
    bsdf.inputs["Roughness"].default_value = roughness
    if emission is not None:
        if "Emission Color" in bsdf.inputs:
            bsdf.inputs["Emission Color"].default_value = (*hex_to_linear(emission), 1.0)
        elif "Emission" in bsdf.inputs:
            bsdf.inputs["Emission"].default_value = (*hex_to_linear(emission), 1.0)
        if "Emission Strength" in bsdf.inputs:
            bsdf.inputs["Emission Strength"].default_value = emission_strength
    MATS[name] = mat
    return mat


def ensure_materials():
    make_material("paint_primary", LIVERIES[0]["primary"], metallic=0.35, roughness=0.36, existing=True)
    make_material("paint_secondary", LIVERIES[0]["secondary"], metallic=0.18, roughness=0.45, existing=True)
    make_material("steel_dark", "#3A3E44", metallic=0.78, roughness=0.44, existing=True)
    make_material("rim_steel", "#9AA0A6", metallic=0.85, roughness=0.32, existing=True)
    make_material("chrome", "#C8CCD0", metallic=1.0, roughness=0.18, existing=True)
    make_material("grille_dark", "#14161A", metallic=0.35, roughness=0.62, existing=True)
    make_material("rubber", "#151515", metallic=0.0, roughness=0.93, existing=True)
    make_material("interior_dark", "#1B1C1F", metallic=0.05, roughness=0.85, existing=True)
    make_material("glass_dark", "#1D2A33", metallic=0.25, roughness=0.08, existing=True)
    make_material("light_front", "#FFF1C4", metallic=0.0, roughness=0.15,
                  emission="#FFF1C4", emission_strength=2.4, existing=True)
    make_material("light_rear", "#D51E12", metallic=0.0, roughness=0.2,
                  emission="#FF2A1C", emission_strength=1.8, existing=True)


def clear_scene():
    for obj in list(bpy.data.objects):
        bpy.data.objects.remove(obj, do_unlink=True)
    for mesh in list(bpy.data.meshes):
        if mesh.users == 0:
            bpy.data.meshes.remove(mesh)


def select_only(obj):
    bpy.ops.object.select_all(action="DESELECT")
    obj.select_set(True)
    bpy.context.view_layer.objects.active = obj


def recalc_normals(obj):
    bm = bmesh.new()
    bm.from_mesh(obj.data)
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(obj.data)
    bm.free()
    obj.data.update()


def finish(obj, bevel=0.0, segments=2, smooth_angle=35.0):
    select_only(obj)
    if bevel > 0.0:
        mod = obj.modifiers.new("Bevel", "BEVEL")
        mod.width = bevel
        mod.segments = segments
        mod.limit_method = "ANGLE"
        mod.angle_limit = math.radians(35.0)
        try:
            bpy.ops.object.modifier_apply(modifier=mod.name)
        except Exception:
            obj.modifiers.remove(mod)
    if smooth_angle is not None:
        try:
            bpy.ops.object.shade_smooth_by_angle(angle=math.radians(smooth_angle))
        except Exception:
            for poly in obj.data.polygons:
                poly.use_smooth = True
    obj.select_set(False)
    return obj


def new_mesh_object(name, verts, faces, material=None, origin=(0.0, 0.0, 0.0)):
    origin_vec = Vector(origin)
    mesh = bpy.data.meshes.new(name)
    mesh.from_pydata([tuple(Vector(v) - origin_vec) for v in verts], [], faces)
    mesh.validate()
    mesh.update()
    obj = bpy.data.objects.new(name, mesh)
    obj.location = origin_vec
    bpy.context.collection.objects.link(obj)
    if material is not None:
        mesh.materials.append(material)
    recalc_normals(obj)
    return obj


def make_box(name, center, size, material, bevel=0.02, segments=2, smooth_angle=35.0):
    cx, cy, cz = center
    hx, hy, hz = size[0] / 2.0, size[1] / 2.0, size[2] / 2.0
    verts = [
        (cx - hx, cy - hy, cz - hz), (cx + hx, cy - hy, cz - hz),
        (cx + hx, cy + hy, cz - hz), (cx - hx, cy + hy, cz - hz),
        (cx - hx, cy - hy, cz + hz), (cx + hx, cy - hy, cz + hz),
        (cx + hx, cy + hy, cz + hz), (cx - hx, cy + hy, cz + hz),
    ]
    faces = [
        (0, 3, 2, 1), (4, 5, 6, 7),
        (0, 1, 5, 4), (1, 2, 6, 5),
        (2, 3, 7, 6), (3, 0, 4, 7),
    ]
    obj = new_mesh_object(name, verts, faces, material, origin=center)
    return finish(obj, bevel=bevel, segments=segments, smooth_angle=smooth_angle)


def make_prism_x(name, profile_yz, x_min, x_max, material, origin, bevel=0.02, segments=2):
    count = len(profile_yz)
    verts = []
    for x in (x_min, x_max):
        for (y, z) in profile_yz:
            verts.append((x, y, z))
    faces = []
    faces.append(tuple(range(count - 1, -1, -1)))
    faces.append(tuple(range(count, 2 * count)))
    for i in range(count):
        j = (i + 1) % count
        faces.append((i, j, count + j, count + i))
    obj = new_mesh_object(name, verts, faces, material, origin=origin)
    return finish(obj, bevel=bevel, segments=segments, smooth_angle=35.0)


def make_cylinder_axis(name, center, radius, length, axis, material,
                       segments=28, origin=None, bevel=0.0, bevel_segments=2,
                       smooth_angle=42.0):
    axis_vec = Vector(axis).normalized()
    center_vec = Vector(center)
    ref = Vector((0.0, 0.0, 1.0))
    if abs(axis_vec.dot(ref)) > 0.9:
        ref = Vector((0.0, 1.0, 0.0))
    u = axis_vec.cross(ref).normalized()
    v = axis_vec.cross(u).normalized()
    origin_vec = center_vec if origin is None else Vector(origin)
    verts = []
    faces = []
    for end in (-length / 2.0, length / 2.0):
        for i in range(segments):
            angle = 2.0 * math.pi * i / segments
            verts.append(
                center_vec + axis_vec * end
                + u * (math.cos(angle) * radius) + v * (math.sin(angle) * radius)
            )
    for i in range(segments):
        j = (i + 1) % segments
        faces.append((i, j, segments + j, segments + i))
    faces.append(tuple(range(segments - 1, -1, -1)))
    faces.append(tuple(range(segments, 2 * segments)))
    obj = new_mesh_object(name, verts, faces, material, origin=origin_vec)
    return finish(obj, bevel=bevel, segments=bevel_segments, smooth_angle=smooth_angle)


def make_plate(name, quad, thickness, material, origin=None):
    points = [Vector(p) for p in quad]
    normal = (points[1] - points[0]).cross(points[3] - points[0]).normalized()
    offset = normal * (thickness / 2.0)
    verts = [p + offset for p in points] + [p - offset for p in points]
    faces = [
        (0, 1, 2, 3), (7, 6, 5, 4),
        (0, 4, 5, 1), (1, 5, 6, 2),
        (2, 6, 7, 3), (3, 7, 4, 0),
    ]
    if origin is None:
        origin = sum(points, Vector()) / len(points)
    obj = new_mesh_object(name, verts, faces, material, origin=origin)
    return finish(obj, bevel=0.008, segments=1, smooth_angle=35.0)


def make_beam(name, p1, p2, width, height, material, bevel=0.01):
    p1 = Vector(p1)
    p2 = Vector(p2)
    direction = (p2 - p1).normalized()
    ref = Vector((0.0, 0.0, 1.0))
    if abs(direction.dot(ref)) > 0.95:
        ref = Vector((0.0, 1.0, 0.0))
    u = direction.cross(ref).normalized()
    v = direction.cross(u).normalized()
    mid = (p1 + p2) / 2.0
    verts = []
    for end in (p1, p2):
        for (su, sv) in ((-1, -1), (1, -1), (1, 1), (-1, 1)):
            verts.append(end + u * (width * 0.5 * su) + v * (height * 0.5 * sv))
    faces = [
        (0, 1, 2, 3), (4, 7, 6, 5),
        (0, 4, 5, 1), (1, 5, 6, 2),
        (2, 6, 7, 3), (3, 7, 4, 0),
    ]
    obj = new_mesh_object(name, verts, faces, material, origin=mid)
    return finish(obj, bevel=bevel, segments=1, smooth_angle=35.0)


def make_tube(name, p1, p2, radius, material, segments=12):
    p1 = Vector(p1)
    p2 = Vector(p2)
    axis = p2 - p1
    length = axis.length
    center = (p1 + p2) / 2.0
    obj = make_cylinder_axis(
        name, center, radius, length, axis, material,
        segments=segments, origin=center, bevel=0.0, smooth_angle=55.0,
    )
    return obj


def make_fender(name, x_in, x_out, y_center, z_center, r_in, r_out,
                a0_deg, a1_deg, material, segments=14):
    verts = []
    faces = []
    for i in range(segments + 1):
        angle = math.radians(a0_deg + (a1_deg - a0_deg) * i / segments)
        cy = math.cos(angle)
        sz = math.sin(angle)
        for (r, x) in ((r_in, x_in), (r_out, x_in), (r_out, x_out), (r_in, x_out)):
            verts.append((x, y_center + r * cy, z_center + r * sz))
    for i in range(segments):
        base = i * 4
        nxt = (i + 1) * 4
        for k in range(4):
            k2 = (k + 1) % 4
            faces.append((base + k, base + k2, nxt + k2, nxt + k))
    last = segments * 4
    faces.append((0, 1, 2, 3))
    faces.append((last, last + 3, last + 2, last + 1))
    origin = ((x_in + x_out) / 2.0, y_center, z_center)
    obj = new_mesh_object(name, verts, faces, material, origin=origin)
    return finish(obj, bevel=0.012, segments=2, smooth_angle=45.0)


def boolean_difference(target, cutter):
    mod = target.modifiers.new("Cut", "BOOLEAN")
    mod.operation = "DIFFERENCE"
    mod.solver = "EXACT"
    mod.object = cutter
    select_only(target)
    try:
        bpy.ops.object.modifier_apply(modifier=mod.name)
    except Exception:
        target.modifiers.remove(mod)
    bpy.data.objects.remove(cutter, do_unlink=True)


def join_objects(name, objects):
    if not objects:
        return None
    if len(objects) == 1:
        objects[0].name = name
        return objects[0]
    bpy.ops.object.select_all(action="DESELECT")
    for obj in objects:
        obj.select_set(True)
    bpy.context.view_layer.objects.active = objects[0]
    bpy.ops.object.join()
    result = bpy.context.view_layer.objects.active
    result.name = name
    result.data.name = name
    return result


def parent_to(child, parent):
    world = child.matrix_world.copy()
    child.parent = parent
    child.matrix_parent_inverse = parent.matrix_world.inverted()
    child.matrix_world = world


def dent_mesh(obj, world_center, radius, depth, direction):
    mesh = obj.data
    inv = obj.matrix_world.inverted()
    center_local = inv @ Vector(world_center)
    rot_inv = obj.matrix_world.to_3x3().inverted()
    disp = (rot_inv @ Vector(direction)).normalized() * depth
    for vertex in mesh.vertices:
        dist = (vertex.co - center_local).length
        if dist < radius:
            falloff = (1.0 - (dist / radius) ** 2) ** 2
            vertex.co += disp * falloff
    mesh.update()


def build_wheel(clear=True, export=True):
    if clear:
        clear_scene()
    rubber = MATS["rubber"]
    rim_steel = MATS["rim_steel"]
    steel_dark = MATS["steel_dark"]
    chrome = MATS["chrome"]
    grille = MATS["grille_dark"]

    tire = make_cylinder_axis(
        "tire", (0, 0, 0), WHEEL_RADIUS, WHEEL_WIDTH, (1, 0, 0), rubber,
        segments=36, origin=(0, 0, 0), bevel=0.035, bevel_segments=3,
        smooth_angle=50.0,
    )
    rim = make_cylinder_axis(
        "rim", (0, 0, 0), 0.205, 0.238, (1, 0, 0), rim_steel,
        segments=28, origin=(0, 0, 0), bevel=0.012, bevel_segments=2,
        smooth_angle=45.0,
    )
    hub = make_cylinder_axis(
        "hub", (0, 0, 0), 0.075, 0.255, (1, 0, 0), steel_dark,
        segments=20, origin=(0, 0, 0), bevel=0.008, bevel_segments=1,
        smooth_angle=45.0,
    )

    bolts = []
    for i in range(5):
        angle = math.radians(90.0 + i * 72.0)
        y = math.cos(angle) * 0.112
        z = math.sin(angle) * 0.112
        bolts.append(make_cylinder_axis(
            f"bolt_{i}", (0, y, z), 0.018, 0.262, (1, 0, 0), chrome,
            segments=12, origin=(0, 0, 0), bevel=0.004, bevel_segments=1,
            smooth_angle=45.0,
        ))
    bolts_obj = join_objects("bolts", bolts)

    holes = []
    for i in range(8):
        angle = math.radians(i * 45.0 + 22.5)
        y = math.cos(angle) * 0.145
        z = math.sin(angle) * 0.145
        holes.append(make_cylinder_axis(
            f"hole_{i}", (0, y, z), 0.032, 0.243, (1, 0, 0), grille,
            segments=12, origin=(0, 0, 0), bevel=0.0, smooth_angle=45.0,
        ))
    holes_obj = join_objects("rim_holes", holes)

    wheel_objects = [tire, rim, hub, bolts_obj, holes_obj]
    if export:
        export_selection("wheel.glb", wheel_objects)
    return wheel_objects


def build_car():
    clear_scene()
    p = MATS
    parts = {}

    # --- lower body shell with wheel arch cut-outs -------------------------
    profile = [
        (2.16, 0.44), (2.20, 0.66), (2.12, 0.82), (1.02, 0.90),
        (-1.36, 0.90), (-2.06, 0.84), (-2.20, 0.68), (-2.16, 0.44),
        (-2.04, 0.36), (2.04, 0.36),
    ]
    body = make_prism_x(
        "body_shell", profile, -0.90, 0.90, p["paint_primary"],
        origin=(0, 0, 0), bevel=0.025, segments=2,
    )
    for wheel_y in (WHEEL_FRONT_Y, WHEEL_REAR_Y):
        cutter = make_cylinder_axis(
            "arch_cutter", (0, wheel_y, WHEEL_RADIUS), 0.45, 2.2, (1, 0, 0),
            None, segments=32, origin=(0, 0, 0), bevel=0.0, smooth_angle=None,
        )
        boolean_difference(body, cutter)
    finish(body, bevel=0.0, smooth_angle=38.0)
    parts["body_shell"] = body

    # --- hood with scoop ----------------------------------------------------
    hood_profile = [
        (1.00, 0.86), (2.08, 0.785), (2.08, 0.825), (1.00, 0.90),
    ]
    hood = make_prism_x(
        "hood", hood_profile, -0.84, 0.84, p["paint_primary"],
        origin=(0, 1.54, 0.86), bevel=0.018, segments=2,
    )
    parts["hood"] = hood
    scoop = make_box(
        "hood_scoop", (0.0, 1.42, 0.925), (0.40, 0.52, 0.06),
        p["paint_secondary"], bevel=0.02, segments=2,
    )
    parent_to(scoop, hood)

    # --- trunk lid ----------------------------------------------------------
    trunk_profile = [
        (-1.38, 0.86), (-2.08, 0.79), (-2.08, 0.83), (-1.38, 0.895),
    ]
    trunk = make_prism_x(
        "trunk", trunk_profile, -0.84, 0.84, p["paint_primary"],
        origin=(0, -1.73, 0.85), bevel=0.018, segments=2,
    )
    parts["trunk"] = trunk

    # --- roof + stripe ------------------------------------------------------
    roof = make_box(
        "roof", (0.0, -0.25, 1.42), (1.36, 1.22, 0.075),
        p["paint_primary"], bevel=0.035, segments=3,
    )
    parts["roof"] = roof
    roof_stripe = make_box(
        "roof_stripe", (0.0, -0.25, 1.459), (0.34, 1.12, 0.014),
        p["paint_secondary"], bevel=0.004, segments=1,
    )
    parent_to(roof_stripe, roof)

    # --- cabin frame (pillars + roof rails) ---------------------------------
    frame_objects = []
    for side, sx in (("l", -1.0), ("r", 1.0)):
        frame_objects.append(make_beam(
            f"pillar_a_{side}",
            (sx * 0.84, 0.98, 0.88), (sx * 0.65, 0.36, 1.40),
            0.075, 0.065, p["paint_primary"], bevel=0.012,
        ))
        frame_objects.append(make_beam(
            f"pillar_c_{side}",
            (sx * 0.84, -1.34, 0.88), (sx * 0.65, -0.86, 1.40),
            0.10, 0.09, p["paint_primary"], bevel=0.012,
        ))
        frame_objects.append(make_beam(
            f"pillar_b_{side}",
            (sx * 0.82, -0.26, 0.89), (sx * 0.68, -0.26, 1.40),
            0.062, 0.055, p["paint_primary"], bevel=0.01,
        ))
        frame_objects.append(make_beam(
            f"rail_{side}",
            (sx * 0.68, 0.36, 1.405), (sx * 0.68, -0.86, 1.405),
            0.058, 0.05, p["paint_primary"], bevel=0.008,
        ))
    frame_objects.append(make_beam(
        "header_front", (-0.65, 0.36, 1.40), (0.65, 0.36, 1.40),
        0.058, 0.05, p["paint_primary"], bevel=0.008,
    ))
    frame_objects.append(make_beam(
        "header_rear", (-0.65, -0.86, 1.40), (0.65, -0.86, 1.40),
        0.058, 0.05, p["paint_primary"], bevel=0.008,
    ))
    parts["cabin_frame"] = join_objects("cabin_frame", frame_objects)

    # --- glass --------------------------------------------------------------
    glass_windshield = make_plate(
        "glass_windshield",
        [(-0.79, 0.93, 0.905), (0.79, 0.93, 0.905),
         (0.62, 0.38, 1.385), (-0.62, 0.38, 1.385)],
        0.012, p["glass_dark"],
    )
    glass_rear = make_plate(
        "glass_rear",
        [(-0.79, -1.30, 0.905), (0.79, -1.30, 0.905),
         (0.62, -0.88, 1.385), (-0.62, -0.88, 1.385)],
        0.012, p["glass_dark"],
    )
    parts["glass_windshield"] = glass_windshield
    parts["glass_rear"] = glass_rear

    # --- roll cage + seat ---------------------------------------------------
    cage_tubes = [
        ((-0.60, -0.64, 0.90), (-0.58, -0.52, 1.36)),
        ((-0.58, -0.52, 1.36), (0.58, -0.52, 1.36)),
        ((0.58, -0.52, 1.36), (0.60, -0.64, 0.90)),
        ((0.58, -0.52, 1.36), (-0.58, -0.62, 0.92)),
        ((-0.58, 0.55, 0.92), (-0.56, 0.48, 1.34)),
        ((0.58, 0.55, 0.92), (0.56, 0.48, 1.34)),
        ((-0.56, 0.48, 1.34), (0.56, 0.48, 1.34)),
        ((-0.56, 0.48, 1.34), (-0.56, -0.52, 1.35)),
        ((0.56, 0.48, 1.34), (0.56, -0.52, 1.35)),
        ((-0.66, 0.72, 0.95), (-0.66, -0.45, 1.28)),
        ((-0.66, -0.45, 0.95), (-0.66, 0.72, 1.28)),
        ((0.66, 0.72, 0.95), (0.66, -0.45, 1.28)),
        ((0.66, -0.45, 0.95), (0.66, 0.72, 1.28)),
        ((-0.56, 0.48, 1.34), (-0.58, -0.52, 1.36)),
        ((0.56, 0.48, 1.34), (0.58, -0.52, 1.36)),
    ]
    cage_objects = [
        make_tube(f"cage_{i}", a, b, 0.026, p["steel_dark"])
        for i, (a, b) in enumerate(cage_tubes)
    ]
    parts["roll_cage"] = join_objects("roll_cage", cage_objects)

    seat_base = make_box(
        "seat_base", (0.0, -0.18, 0.98), (0.56, 0.56, 0.14),
        p["interior_dark"], bevel=0.03, segments=2,
    )
    seat_back = make_box(
        "seat_back", (0.0, -0.44, 1.12), (0.52, 0.14, 0.58),
        p["interior_dark"], bevel=0.03, segments=2,
    )
    seat_back.rotation_euler.x = math.radians(12.0)
    parts["seat"] = join_objects("seat", [seat_base, seat_back])

    # --- doors --------------------------------------------------------------
    for side, sx in (("l", -1.0), ("r", 1.0)):
        parts[f"door_f{side}"] = make_box(
            f"door_f{side}", (sx * 0.925, 0.46, 0.64), (0.045, 0.98, 0.44),
            p["paint_primary"], bevel=0.016, segments=2,
        )
        parts[f"door_r{side}"] = make_box(
            f"door_r{side}", (sx * 0.925, -0.55, 0.64), (0.045, 0.92, 0.44),
            p["paint_primary"], bevel=0.016, segments=2,
        )
        handle = make_box(
            f"door_handle_f{side}", (sx * 0.952, 0.10, 0.76), (0.018, 0.14, 0.035),
            p["steel_dark"], bevel=0.006, segments=1,
        )
        parent_to(handle, parts[f"door_f{side}"])
        handle_r = make_box(
            f"door_handle_r{side}", (sx * 0.952, -0.20, 0.76), (0.018, 0.14, 0.035),
            p["steel_dark"], bevel=0.006, segments=1,
        )
        parent_to(handle_r, parts[f"door_r{side}"])

    # --- fenders (wheel arch flares) ---------------------------------------
    for axle, wy in (("f", WHEEL_FRONT_Y), ("r", WHEEL_REAR_Y)):
        for side, sx in (("l", -1.0), ("r", 1.0)):
            x_in = sx * 0.905
            x_out = sx * 0.985
            parts[f"fender_{axle}{side}"] = make_fender(
                f"fender_{axle}{side}", min(x_in, x_out), max(x_in, x_out),
                wy, WHEEL_RADIUS, 0.455, 0.545, 6.0, 174.0,
                p["paint_primary"], segments=16,
            )

    # --- bumpers, grille, lights, exhaust ----------------------------------
    parts["bumper_front"] = make_box(
        "bumper_front", (0.0, 2.24, 0.58), (1.96, 0.17, 0.21),
        p["steel_dark"], bevel=0.032, segments=3,
    )
    parts["bumper_rear"] = make_box(
        "bumper_rear", (0.0, -2.24, 0.58), (1.96, 0.17, 0.21),
        p["steel_dark"], bevel=0.032, segments=3,
    )
    parts["grille"] = make_box(
        "grille", (0.0, 2.185, 0.72), (0.90, 0.055, 0.15),
        p["grille_dark"], bevel=0.01, segments=1,
    )
    parts["headlight_l"] = make_cylinder_axis(
        "headlight_l", (-0.66, 2.185, 0.72), 0.095, 0.055, (0, 1, 0),
        p["light_front"], segments=24, bevel=0.01, bevel_segments=1,
        smooth_angle=45.0,
    )
    parts["headlight_r"] = make_cylinder_axis(
        "headlight_r", (0.66, 2.185, 0.72), 0.095, 0.055, (0, 1, 0),
        p["light_front"], segments=24, bevel=0.01, bevel_segments=1,
        smooth_angle=45.0,
    )
    parts["taillight_l"] = make_box(
        "taillight_l", (-0.66, -2.185, 0.72), (0.24, 0.055, 0.10),
        p["light_rear"], bevel=0.015, segments=1,
    )
    parts["taillight_r"] = make_box(
        "taillight_r", (0.66, -2.185, 0.72), (0.24, 0.055, 0.10),
        p["light_rear"], bevel=0.015, segments=1,
    )
    parts["exhaust"] = make_tube(
        "exhaust", (0.56, -2.16, 0.38), (0.56, -2.30, 0.38), 0.05, p["chrome"],
    )
    return parts


def apply_damage(parts):
    dent_mesh(parts["body_shell"], (0.91, 1.28, 0.72), 0.55, 0.13, (-1.0, -0.15, -0.1))
    dent_mesh(parts["body_shell"], (-0.91, -1.95, 0.66), 0.50, 0.11, (1.0, 0.2, 0.05))
    dent_mesh(parts["body_shell"], (0.55, 2.2, 0.62), 0.45, 0.09, (0.0, -0.85, 0.1))
    dent_mesh(parts["roof"], (0.28, -0.05, 1.46), 0.55, 0.10, (0.15, 0.0, -1.0))
    dent_mesh(parts["hood"], (-0.35, 1.55, 0.91), 0.45, 0.05, (0.0, 0.0, -1.0))

    parts["hood"].rotation_euler.x = math.radians(9.0)
    parts["hood"].location.z += 0.035
    parts["hood"].location.y -= 0.04
    parts["trunk"].rotation_euler.x = math.radians(-7.0)
    parts["trunk"].location.z += 0.02

    parts["door_fl"].rotation_euler.y = math.radians(-9.0)
    parts["door_fl"].rotation_euler.z = math.radians(-4.0)
    parts["door_fl"].location.x -= 0.035
    parts["door_fl"].location.z -= 0.015
    parts["door_fr"].rotation_euler.y = math.radians(6.0)
    parts["door_fr"].rotation_euler.z = math.radians(3.0)
    parts["door_fr"].location.x += 0.02
    parts["door_rl"].rotation_euler.y = math.radians(7.0)
    parts["door_rl"].rotation_euler.z = math.radians(5.0)
    parts["door_rl"].location.x -= 0.02
    parts["door_rr"].rotation_euler.y = math.radians(-5.0)
    parts["door_rr"].rotation_euler.z = math.radians(-3.0)
    parts["door_rr"].location.x += 0.03

    parts["fender_fl"].rotation_euler.x = math.radians(12.0)
    parts["fender_fl"].location.z -= 0.03
    parts["fender_fl"].location.x -= 0.02
    parts["fender_fr"].rotation_euler.x = math.radians(-8.0)
    parts["fender_fr"].location.z += 0.015
    parts["fender_rl"].rotation_euler.z = math.radians(-10.0)
    parts["fender_rl"].location.z -= 0.02
    parts["fender_rr"].rotation_euler.z = math.radians(7.0)

    parts["bumper_front"].location.y += 0.05
    parts["bumper_front"].location.z -= 0.07
    parts["bumper_front"].rotation_euler.y = math.radians(9.0)
    parts["bumper_front"].rotation_euler.x = math.radians(-4.0)
    parts["bumper_rear"].location.z -= 0.04
    parts["bumper_rear"].rotation_euler.y = math.radians(-6.0)
    parts["bumper_rear"].rotation_euler.z = math.radians(4.0)

    # Broken glass: the side windows are already open; remove the remaining
    # windshield and rear plate in the damaged stage.
    for key in ("glass_windshield", "glass_rear"):
        glass = parts.pop(key, None)
        if glass is not None:
            bpy.data.objects.remove(glass, do_unlink=True)


def set_livery(livery, damaged=False):
    primary = MATS["paint_primary"]
    secondary = MATS["paint_secondary"]
    bsdf_p = principled(primary)
    bsdf_s = principled(secondary)
    bsdf_p.inputs["Base Color"].default_value = (*hex_to_linear(livery["primary"]), 1.0)
    bsdf_s.inputs["Base Color"].default_value = (*hex_to_linear(livery["secondary"]), 1.0)
    if damaged:
        bsdf_p.inputs["Metallic"].default_value = 0.12
        bsdf_p.inputs["Roughness"].default_value = 0.66
        bsdf_s.inputs["Metallic"].default_value = 0.08
        bsdf_s.inputs["Roughness"].default_value = 0.70
    else:
        bsdf_p.inputs["Metallic"].default_value = 0.35
        bsdf_p.inputs["Roughness"].default_value = 0.36
        bsdf_s.inputs["Metallic"].default_value = 0.18
        bsdf_s.inputs["Roughness"].default_value = 0.45


def car_mesh_objects(parts):
    objects = []
    for obj in parts.values():
        objects.append(obj)
        for child in obj.children:
            if child.type == "MESH":
                objects.append(child)
    # Deduplicate while preserving order.
    seen = set()
    result = []
    for obj in objects:
        if obj.name not in seen:
            seen.add(obj.name)
            result.append(obj)
    return result


def export_selection(filename, objects):
    bpy.ops.object.select_all(action="DESELECT")
    for obj in objects:
        obj.hide_set(False)
        obj.hide_render = False
        obj.select_set(True)
    bpy.context.view_layer.objects.active = objects[0]
    path = os.path.join(OUT_DIR, filename)
    bpy.ops.export_scene.gltf(
        filepath=path,
        export_format="GLB",
        use_selection=True,
        export_apply=True,
        export_yup=True,
        export_cameras=False,
        export_lights=False,
        export_animations=False,
        export_skins=False,
        export_normals=True,
        export_tangents=False,
        export_materials="EXPORT",
    )
    print(f"exported {filename} ({len(objects)} objects, {os.path.getsize(path)} bytes)")


def write_manifest():
    # All four wheels share wheel.glb, so `wheelModels` stays empty: each
    # wheel resolves through the generic `truck_wheel` model slot and the demo
    # derives the 0.35 m rolling radius from each wheel centre's Y coordinate.
    manifest = {
        "wheelModels": [],
        "wheels": [
            {
                "index": 0,
                "axle": "front",
                "side": "left",
                "center": [-WHEEL_X, WHEEL_RADIUS, -WHEEL_FRONT_Y],
                "steered": True,
                "rotation": [0, 0, 0, 1],
            },
            {
                "index": 1,
                "axle": "front",
                "side": "right",
                "center": [WHEEL_X, WHEEL_RADIUS, -WHEEL_FRONT_Y],
                "steered": True,
                "rotation": [0, 0, 0, 1],
            },
            {
                "index": 2,
                "axle": "rear",
                "side": "left",
                "center": [-WHEEL_X, WHEEL_RADIUS, -WHEEL_REAR_Y],
                "steered": False,
                "rotation": [0, 0, 0, 1],
            },
            {
                "index": 3,
                "axle": "rear",
                "side": "right",
                "center": [WHEEL_X, WHEEL_RADIUS, -WHEEL_REAR_Y],
                "steered": False,
                "rotation": [0, 0, 0, 1],
            },
        ],
    }
    with open(os.path.join(OUT_DIR, "truck_manifest.json"), "w", encoding="utf-8") as handle:
        json.dump(manifest, handle, indent=2)
        handle.write("\n")


def write_car_spec(parts):
    panels = [
        ("body_shell", 1200, "structural"),
        ("hood", 160, "panel"),
        ("trunk", 130, "panel"),
        ("roof", 140, "panel"),
        ("door_fl", 110, "panel"),
        ("door_fr", 110, "panel"),
        ("door_rl", 95, "panel"),
        ("door_rr", 95, "panel"),
        ("fender_fl", 65, "panel"),
        ("fender_fr", 65, "panel"),
        ("fender_rl", 60, "panel"),
        ("fender_rr", 60, "panel"),
        ("bumper_front", 180, "bumper"),
        ("bumper_rear", 180, "bumper"),
        ("glass_windshield", 40, "glass"),
        ("glass_rear", 40, "glass"),
        ("cabin_frame", 220, "structural"),
        ("roll_cage", 90, "structural"),
        ("seat", 25, "cosmetic"),
        ("grille", 25, "cosmetic"),
        ("headlight_l", 20, "light"),
        ("headlight_r", 20, "light"),
        ("taillight_l", 15, "light"),
        ("taillight_r", 15, "light"),
        ("exhaust", 25, "cosmetic"),
    ]
    spec = {
        "schema": "oncraft.race-car",
        "version": 1,
        "id": "derby_banger",
        "name": "Derby Banger",
        "class": "derby",
        "description": "Stripped full-size sedan welded for demolition derby.",
        "license": "Original procedural asset generated by tools/blender/build_derby_banger.py (CC0-1.0)",
        "physics": {
            "massKg": 1200,
            "chassisHalfExtents": [0.9, 0.35, 1.9],
            "wheelbaseM": 2.9,
            "trackWidthM": 1.7,
            "wheelRadiusM": WHEEL_RADIUS,
            "wheelWidthM": WHEEL_WIDTH,
            "driveMode": "REAR_WHEEL_DRIVE",
            "engineMaxTorqueNm": 700,
            "engineMaxRpm": 6000,
            "engineMinRpm": 1000,
            "gearRatios": [2.66, 1.78, 1.3, 1.0, 0.74],
            "differentialRatio": 3.42,
        },
        "visual": {
            "modelFrame": {"forward": "-Z", "up": "+Y", "right": "+X", "units": "m"},
            "manifest": "truck_manifest.json",
            "wheelModel": "wheel.glb",
            "defaultLivery": "rusty_rooster",
            "liveries": [
                {
                    "id": livery["id"],
                    "name": livery["name"],
                    "primaryColor": livery["primary"],
                    "secondaryColor": livery["secondary"],
                    "bodyModel": f"body_{livery['id']}.glb",
                    "bodyModelDamaged": f"body_{livery['id']}_damaged.glb",
                }
                for livery in LIVERIES
            ],
            "parts": [
                {
                    "id": name,
                    "node": name,
                    "massKg": mass,
                    "kind": kind,
                    "detachable": name in {
                        "hood", "trunk", "door_fl", "door_fr", "door_rl", "door_rr",
                        "bumper_front", "bumper_rear", "fender_fl", "fender_fr",
                        "fender_rl", "fender_rr", "glass_windshield", "glass_rear",
                    },
                }
                for (name, mass, kind) in panels
            ],
        },
        "damage": {
            "stages": [
                {"id": "clean", "healthRatioMin": 0.5, "modelField": "bodyModel"},
                {"id": "damaged", "healthRatioMin": 0.0, "modelField": "bodyModelDamaged"},
            ],
            "defaultImpactThresholdJ": 180.0,
        },
    }
    with open(os.path.join(OUT_DIR, "derby_banger.race-car.json"), "w", encoding="utf-8") as handle:
        json.dump(spec, handle, indent=2)
        handle.write("\n")


def build_all():
    os.makedirs(OUT_DIR, exist_ok=True)
    ensure_materials()

    build_wheel()

    for pass_index in range(2):
        parts = build_car()
        if pass_index == 1:
            apply_damage(parts)
        objects = car_mesh_objects(parts)
        for livery in LIVERIES:
            set_livery(livery, damaged=(pass_index == 1))
            suffix = "_damaged" if pass_index == 1 else ""
            export_selection(f"body_{livery['id']}{suffix}.glb", objects)

    write_manifest()
    write_car_spec(parts)

    # Rebuild the clean car for the open Blender session and save the .blend.
    parts = build_car()
    set_livery(LIVERIES[0], damaged=False)
    preview_wheels = build_wheel(clear=False, export=False)
    preview_wheel = join_objects("preview_wheel", preview_wheels)
    for index, (wx, wy, steered) in enumerate((
        (-WHEEL_X, WHEEL_FRONT_Y, True),
        (WHEEL_X, WHEEL_FRONT_Y, True),
        (-WHEEL_X, WHEEL_REAR_Y, False),
        (WHEEL_X, WHEEL_REAR_Y, False),
    )):
        if index == 0:
            wheel_obj = preview_wheel
        else:
            wheel_obj = preview_wheel.copy()
            wheel_obj.data = preview_wheel.data
            wheel_obj.name = f"preview_wheel_{index}"
            bpy.context.collection.objects.link(wheel_obj)
        wheel_obj.location = (wx, wy, WHEEL_RADIUS)
    # Add a preview camera + key light for inspection (not exported).
    camera_data = bpy.data.cameras.new("PreviewCamera")
    camera = bpy.data.objects.new("PreviewCamera", camera_data)
    camera.location = (4.6, 5.2, 3.0)
    direction = Vector((0.0, 0.0, 0.65)) - camera.location
    camera.rotation_euler = direction.to_track_quat("-Z", "Y").to_euler()
    camera_data.lens = 50
    bpy.context.collection.objects.link(camera)
    bpy.context.scene.camera = camera

    sun_data = bpy.data.lights.new("PreviewSun", "SUN")
    sun_data.energy = 3.5
    sun = bpy.data.objects.new("PreviewSun", sun_data)
    sun.rotation_euler = (math.radians(50.0), math.radians(15.0), math.radians(35.0))
    bpy.context.collection.objects.link(sun)

    bpy.ops.wm.save_as_mainfile(filepath=BLEND_PATH)
    print("DONE derby_banger built:", OUT_DIR)


build_all()
