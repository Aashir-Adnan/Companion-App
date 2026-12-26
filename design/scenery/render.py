"""Kön scenery: builds the three scenes procedurally in Blender (no imported assets, no licences)
and renders each as separate transparent WebP layers for portrait and landscape, plus anchors.json
(where the Compose controls sit, as fractions of the frame).

  flatpak run --filesystem=/home/aashir/work org.blender.Blender -b --factory-startup \
      --python design/scenery/render.py -- <outdir> [club,living,garage] [--preview] [--scale 0.5]

--preview renders one composite PNG per composition (all layers on) to check framing.
"""
import bpy, math, json, os, sys, random
from mathutils import Vector
from bpy_extras.object_utils import world_to_camera_view as w2c

argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
OUT = os.path.abspath(argv[0] if argv else "scenery-out")
ONLY = next((a.split(",") for a in argv[1:] if not a.startswith("--") and not a.replace(".", "").isdigit()), None)
PREVIEW = "--preview" in argv
ANCHORS_ONLY = "--anchors-only" in argv  # recompute anchors.json without rendering
SCALE = float(argv[argv.index("--scale") + 1]) if "--scale" in argv else 1.0
# Light layers are pure emission: over a transparent film their alpha is 0, so they render as RGB on
# black and the app adds them (BlendMode.Plus / CSS screen).
ADDITIVE = {"beams", "beam", "glow", "lampon"}
PORTRAIT, LANDSCAPE = (900, 1800), (1800, 900)  # ~1080p class, 1:2 (phones crop the rest)
os.makedirs(OUT, exist_ok=True)


def lin(h):
    h = h.lstrip("#")
    c = [int(h[i:i + 2], 16) / 255 for i in (0, 2, 4)]
    return tuple(x / 12.92 if x <= 0.04045 else ((x + 0.055) / 1.055) ** 2.4 for x in c)


# ---------- scene + materials ----------
def new_scene():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    sc = bpy.context.scene
    sc.render.engine = "CYCLES"
    p = bpy.context.preferences.addons["cycles"].preferences
    try:
        p.compute_device_type = "OPTIX"; p.get_devices()
        for d in p.devices: d.use = d.type == "OPTIX"
        sc.cycles.device = "GPU"
    except Exception:
        pass
    sc.cycles.samples = 24 if PREVIEW else 96
    sc.cycles.use_denoising = True
    sc.cycles.max_bounces = 6
    sc.render.film_transparent = True
    sc.view_settings.view_transform = "AgX"
    for lk in ("AgX - Medium High Contrast", "Medium High Contrast"):
        try: sc.view_settings.look = lk; break
        except TypeError: pass
    w = bpy.data.worlds.new("w"); sc.world = w
    w.use_nodes = True
    w.node_tree.nodes["Background"].inputs[0].default_value = (0.004, 0.004, 0.006, 1)
    random.seed(7)
    return sc


def node_mat(name):
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    return m, m.node_tree.nodes, m.node_tree.links, m.node_tree.nodes["Principled BSDF"]


def M(name, col, rough=0.5, metal=0.0, emit=None, es=0.0, coat=0.0):
    m, n, l, b = node_mat(name)
    b.inputs["Base Color"].default_value = (*lin(col), 1)
    b.inputs["Roughness"].default_value = rough
    b.inputs["Metallic"].default_value = metal
    if coat: b.inputs["Coat Weight"].default_value = coat
    if emit:
        b.inputs["Emission Color"].default_value = (*lin(emit), 1)
        b.inputs["Emission Strength"].default_value = es
    return m


def M_noise(name, a, b_, scale=8.0, rough=0.6, bump=0.15, metal=0.0, stripes=False):
    """Two-tone procedural surface (concrete, wood, fabric) with a little bump."""
    m, n, l, b = node_mat(name)
    tc = n.new("ShaderNodeTexCoord"); src = tc.outputs["Object"]
    if stripes:
        wv = n.new("ShaderNodeTexWave"); wv.inputs["Scale"].default_value = scale; wv.inputs["Distortion"].default_value = 6
        l.new(src, wv.inputs["Vector"]); f = wv.outputs["Fac"]
    else:
        nz = n.new("ShaderNodeTexNoise"); nz.inputs["Scale"].default_value = scale; nz.inputs["Detail"].default_value = 8
        l.new(src, nz.inputs["Vector"]); f = nz.outputs["Fac"]
    ramp = n.new("ShaderNodeValToRGB")
    ramp.color_ramp.elements[0].color = (*lin(a), 1); ramp.color_ramp.elements[1].color = (*lin(b_), 1)
    l.new(f, ramp.inputs["Fac"]); l.new(ramp.outputs["Color"], b.inputs["Base Color"])
    bm = n.new("ShaderNodeBump"); bm.inputs["Strength"].default_value = bump
    l.new(f, bm.inputs["Height"]); l.new(bm.outputs["Normal"], b.inputs["Normal"])
    b.inputs["Roughness"].default_value = rough; b.inputs["Metallic"].default_value = metal
    return m


def M_beam(name, col, strength=2.0, along="Z"):
    """Additive light shaft: emission fading out along the cone, transparent elsewhere."""
    m = bpy.data.materials.new(name); m.use_nodes = True
    n, l = m.node_tree.nodes, m.node_tree.links
    for x in list(n): n.remove(x)
    out = n.new("ShaderNodeOutputMaterial")
    tc = n.new("ShaderNodeTexCoord"); sep = n.new("ShaderNodeSeparateXYZ"); l.new(tc.outputs["Generated"], sep.inputs[0])
    ramp = n.new("ShaderNodeValToRGB")
    ramp.color_ramp.elements[0].color = (0, 0, 0, 1); ramp.color_ramp.elements[1].color = (1, 1, 1, 1)
    ramp.color_ramp.elements[0].position = 0.0; ramp.color_ramp.elements[1].position = 1.0
    l.new(sep.outputs[along], ramp.inputs["Fac"])
    lw = n.new("ShaderNodeLayerWeight"); lw.inputs["Blend"].default_value = 0.35  # soft edges
    inv = n.new("ShaderNodeMath"); inv.operation = "SUBTRACT"; inv.inputs[0].default_value = 1
    l.new(lw.outputs["Facing"], inv.inputs[1])
    sq = n.new("ShaderNodeMath"); sq.operation = "POWER"; sq.inputs[1].default_value = 2.5; l.new(inv.outputs[0], sq.inputs[0])
    mul = n.new("ShaderNodeMath"); mul.operation = "MULTIPLY"; l.new(ramp.outputs["Color"], mul.inputs[0]); l.new(sq.outputs[0], mul.inputs[1])
    em = n.new("ShaderNodeEmission"); em.inputs["Color"].default_value = (*lin(col), 1)
    sm = n.new("ShaderNodeMath"); sm.operation = "MULTIPLY"; sm.inputs[1].default_value = strength
    l.new(mul.outputs[0], sm.inputs[0]); l.new(sm.outputs[0], em.inputs["Strength"])
    tr = n.new("ShaderNodeBsdfTransparent"); add = n.new("ShaderNodeAddShader")
    l.new(em.outputs[0], add.inputs[0]); l.new(tr.outputs[0], add.inputs[1]); l.new(add.outputs[0], out.inputs["Surface"])
    return m


def M_glow(name, strength=3.0):
    """White radial glow card (tinted in the app). Fully transparent at the rim."""
    m = bpy.data.materials.new(name); m.use_nodes = True
    n, l = m.node_tree.nodes, m.node_tree.links
    for x in list(n): n.remove(x)
    out = n.new("ShaderNodeOutputMaterial")
    tc = n.new("ShaderNodeTexCoord"); mp = n.new("ShaderNodeMapping")
    mp.inputs["Location"].default_value = (-1, -1, 0); mp.inputs["Scale"].default_value = (2, 2, 0); l.new(tc.outputs["Generated"], mp.inputs[0])
    gr = n.new("ShaderNodeTexGradient"); gr.gradient_type = "SPHERICAL"; l.new(mp.outputs[0], gr.inputs[0])
    pw = n.new("ShaderNodeMath"); pw.operation = "POWER"; pw.inputs[1].default_value = 2.2; l.new(gr.outputs["Fac"], pw.inputs[0])
    em = n.new("ShaderNodeEmission"); em.inputs["Color"].default_value = (1, 1, 1, 1)
    st = n.new("ShaderNodeMath"); st.operation = "MULTIPLY"; st.inputs[1].default_value = strength; l.new(pw.outputs[0], st.inputs[0]); l.new(st.outputs[0], em.inputs["Strength"])
    tr = n.new("ShaderNodeBsdfTransparent"); add = n.new("ShaderNodeAddShader")
    l.new(em.outputs[0], add.inputs[0]); l.new(tr.outputs[0], add.inputs[1]); l.new(add.outputs[0], out.inputs["Surface"])
    return m


def M_led(name, cols, scale=(24, 8), strength=4.0):
    """LED wall: pixel grid (bricks with dark mortar) coloured by a horizontal gradient."""
    m, n, l, b = node_mat(name)
    tc = n.new("ShaderNodeTexCoord"); sep = n.new("ShaderNodeSeparateXYZ"); l.new(tc.outputs["Generated"], sep.inputs[0])
    ramp = n.new("ShaderNodeValToRGB"); el = ramp.color_ramp.elements
    el[0].color = (*lin(cols[0]), 1); el[1].color = (*lin(cols[-1]), 1)
    for i, c in enumerate(cols[1:-1], 1): e = el.new(i / (len(cols) - 1)); e.color = (*lin(c), 1)
    nz = n.new("ShaderNodeTexNoise"); nz.inputs["Scale"].default_value = 3; l.new(tc.outputs["Generated"], nz.inputs["Vector"])
    mix = n.new("ShaderNodeMath"); mix.operation = "ADD"; l.new(sep.outputs["X"], mix.inputs[0]); l.new(nz.outputs["Fac"], mix.inputs[1])
    half = n.new("ShaderNodeMath"); half.operation = "MULTIPLY"; half.inputs[1].default_value = 0.6; l.new(mix.outputs[0], half.inputs[0]); l.new(half.outputs[0], ramp.inputs["Fac"])
    br = n.new("ShaderNodeTexBrick"); br.offset = 0; br.inputs["Scale"].default_value = scale[0]
    br.inputs["Mortar Size"].default_value = 0.012; br.inputs["Brick Width"].default_value = 0.5; br.inputs["Row Height"].default_value = 0.5
    br.inputs["Color1"].default_value = (1, 1, 1, 1); br.inputs["Color2"].default_value = (0.75, 0.75, 0.75, 1); br.inputs["Mortar"].default_value = (0, 0, 0, 1)
    l.new(tc.outputs["UV"], br.inputs["Vector"])
    cm = n.new("ShaderNodeMix"); cm.data_type = "RGBA"; cm.blend_type = "MULTIPLY"; cm.inputs[0].default_value = 1
    l.new(ramp.outputs["Color"], cm.inputs[6]); l.new(br.outputs["Color"], cm.inputs[7])
    l.new(cm.outputs[2], b.inputs["Emission Color"]); b.inputs["Emission Strength"].default_value = strength
    b.inputs["Base Color"].default_value = (0.01, 0.01, 0.01, 1)
    return m


# ---------- primitives (every object gets a layer tag) ----------
ORIENT = [None]  # objects built while set to "p"/"l" exist only in that composition


def _fin(o, layer, m, bev=0.0, smooth=False):
    o["layer"] = layer
    if ORIENT[0]: o["orient"] = ORIENT[0]
    if m: o.data.materials.append(m)
    if bev:
        md = o.modifiers.new("b", "BEVEL"); md.width = bev; md.segments = 3; md.limit_method = "ANGLE"
    if smooth:
        for p in o.data.polygons: p.use_smooth = True
    return o


def box(layer, m, size, loc, rot=(0, 0, 0), bev=0.01):
    bpy.ops.mesh.primitive_cube_add(size=1, location=loc, rotation=[math.radians(r) for r in rot])
    o = bpy.context.object; o.scale = size; bpy.ops.object.transform_apply(scale=True)
    return _fin(o, layer, m, bev)


def cyl(layer, m, r, d, loc, rot=(0, 0, 0), v=48, bev=0.004):
    bpy.ops.mesh.primitive_cylinder_add(radius=r, depth=d, location=loc, rotation=[math.radians(x) for x in rot], vertices=v)
    return _fin(bpy.context.object, layer, m, bev, smooth=True)


def sph(layer, m, r, loc, scale=(1, 1, 1)):
    bpy.ops.mesh.primitive_uv_sphere_add(radius=r, location=loc, segments=32, ring_count=16)
    o = bpy.context.object; o.scale = scale; bpy.ops.object.transform_apply(scale=True)
    return _fin(o, layer, m, smooth=True)


def tor(layer, m, R, r, loc, rot=(90, 0, 0)):
    bpy.ops.mesh.primitive_torus_add(major_radius=R, minor_radius=r, location=loc, rotation=[math.radians(x) for x in rot], major_segments=48, minor_segments=16)
    return _fin(bpy.context.object, layer, m, smooth=True)


def plane(layer, m, size, loc, rot=(90, 0, 0)):
    bpy.ops.mesh.primitive_plane_add(size=1, location=loc, rotation=[math.radians(r) for r in rot])
    o = bpy.context.object; o.scale = (size[0], size[1], 1); bpy.ops.object.transform_apply(scale=True)
    return _fin(o, layer, m)


def cone(layer, m, r_base, length, apex, target):
    """Light shaft from apex towards target, Generated Z runs 0 at the far end .. 1 at the apex."""
    bpy.ops.mesh.primitive_cone_add(radius1=r_base, radius2=0.03, depth=length, vertices=48, location=(0, 0, 0))
    o = bpy.context.object
    d = Vector(target) - Vector(apex)
    o.rotation_mode = "QUATERNION"; o.rotation_quaternion = (-d).to_track_quat("Z", "Y")
    o.location = Vector(apex) + d.normalized() * (length / 2)
    return _fin(o, layer, m, smooth=True)


def anchor(name, size, loc, rot=(90, 0, 0)):
    bpy.ops.mesh.primitive_plane_add(size=1, location=loc, rotation=[math.radians(r) for r in rot])
    o = bpy.context.object; o.scale = (size[0], size[1], 1); bpy.ops.object.transform_apply(scale=True)
    o["anchor"] = name; o.hide_render = True
    if ORIENT[0]: o["orient"] = ORIENT[0]
    return o


def light(kind, loc, energy, col="#FFFFFF", target=None, size=1.0, spot=40):
    d = bpy.data.lights.new("l", kind); d.energy = energy; d.color = lin(col)
    if kind == "AREA": d.size = size
    if kind == "SPOT": d.spot_size = math.radians(spot); d.spot_blend = 0.6; d.shadow_soft_size = 0.05
    if kind == "POINT": d.shadow_soft_size = size
    o = bpy.data.objects.new("l", d); bpy.context.collection.objects.link(o); o.location = loc
    if target:
        o.rotation_mode = "QUATERNION"; o.rotation_quaternion = (Vector(loc) - Vector(target)).to_track_quat("Z", "Y")
    return o


def camera(name, loc, target, lens, sensor_fit="HORIZONTAL"):
    d = bpy.data.cameras.new(name); d.lens = lens; d.sensor_fit = sensor_fit; d.sensor_width = 36
    o = bpy.data.objects.new(name, d); bpy.context.collection.objects.link(o); o.location = loc
    o.rotation_mode = "QUATERNION"; o.rotation_quaternion = (Vector(loc) - Vector(target)).to_track_quat("Z", "Y")
    return o


def on_screen(cam, aspect, fx, fy, wfrac, w):
    """World point + rotation for a panel of width w whose centre lands at screen (fx, fy) and that spans
    wfrac of the frame width, parallel to the image plane (so it projects to an exact rectangle)."""
    L = cam.data.lens
    z = w * L / (36 * wfrac)
    R_ = cam.rotation_quaternion
    xl, yl = (fx - 0.5) * 36 / L, (0.5 - fy) * 36 * aspect / L
    return cam.location + R_ @ Vector((xl * z, yl * z, -z)), R_, z


def face_panel(layer, m, cam, aspect, fx, fy, wfrac, w, h, name, depth=0.06):
    """Bezel + face + anchor parallel to the image plane. Returns the bottom-edge centre."""
    c, q, _ = on_screen(cam, aspect, fx, fy, wfrac, w)
    up, back = q @ Vector((0, 1, 0)), q @ Vector((0, 0, 1))
    for (sx, sy, d, mm, an) in ((w + 0.08, h + 0.08, depth, M("ctrl", "#111216", rough=0.3, metal=0.4), None), (w, h, 0, m, None), (w * 0.97, h * 0.97, -0.002, None, name)):
        if an:
            o = anchor(an, (sx, sy), (0, 0, 0), rot=(0, 0, 0))
        elif d:
            bpy.ops.mesh.primitive_cube_add(size=1); o = bpy.context.object; o.scale = (sx, sy, d); bpy.ops.object.transform_apply(scale=True); _fin(o, layer, mm, 0.02)
        else:
            o = plane(layer, mm, (sx, sy), (0, 0, 0), rot=(0, 0, 0))
        o.rotation_mode = "QUATERNION"; o.rotation_quaternion = q
        o.location = c + back * (-d / 2 - 0.004 if d else (0.002 if an else 0))
    return c - up * (h / 2 + 0.04), back


def limb(layer, m, p1, p2, r):
    p1, p2 = Vector(p1), Vector(p2); d = p2 - p1
    bpy.ops.mesh.primitive_cylinder_add(radius=r, depth=d.length, location=(p1 + p2) / 2, vertices=12)
    o = bpy.context.object; o.rotation_mode = "QUATERNION"; o.rotation_quaternion = d.to_track_quat("Z", "Y")
    _fin(o, layer, m, smooth=True); sph(layer, m, r, p2)
    return o


# ---------- person silhouette (crowd) ----------
def person(layer, m, x, y, h=1.0, arm=0, lean=0.0):
    k = h
    bpy.ops.mesh.primitive_cone_add(radius1=0.17 * k, radius2=0.235 * k, depth=0.62 * k, location=(x, y, 1.14 * k), vertices=24)
    o = bpy.context.object; o.scale = (1, 0.6, 1); bpy.ops.object.transform_apply(scale=True); _fin(o, layer, m, smooth=True)
    sph(layer, m, 0.24 * k, (x, y, 1.43 * k), (1.0, 0.55, 0.32))       # shoulders
    sph(layer, m, 0.105 * k, (x + lean, y, 1.66 * k), (0.88, 1.0, 1.12))  # head
    limb(layer, m, (x, y, 1.45 * k), (x + lean * 0.6, y, 1.6 * k), 0.05 * k)  # neck
    for side in (-1, 1):
        sh = (x + side * 0.22 * k, y, 1.44 * k)
        if arm == side or arm == 2:
            el = (sh[0] + side * 0.12 * k, y, 1.74 * k)
            limb(layer, m, sh, el, 0.048 * k); limb(layer, m, el, (el[0] + side * 0.04 * k, y, 2.02 * k), 0.042 * k)
        else:
            el = (sh[0] + side * 0.05 * k, y, 1.16 * k)
            limb(layer, m, sh, el, 0.05 * k); limb(layer, m, el, (el[0] - side * 0.02 * k, y, 0.9 * k), 0.045 * k)


# ---------- CLUB ----------
def club():
    sc = new_scene()
    plane("bg", M("floor", "#0c0c10", rough=0.22, coat=0.5), (40, 40), (0, 8, 0), rot=(0, 0, 0))
    wall = M_noise("wall", "#0b0b10", "#13121a", scale=3, rough=0.8)
    box("bg", wall, (40, 0.3, 14), (0, 11.5, 7), bev=0)
    for x in (-8.5, 8.5): box("bg", wall, (0.3, 24, 14), (x, 4, 7), bev=0)
    box("bg", M("ceil", "#07070a", rough=0.9), (40, 30, 0.2), (0, 6, 7.2), bev=0)
    strip_m = M("ceilstrip", "#000000", emit="#6c7bd6", es=1.6)
    for x in (-6, -3.6, -1.2, 1.2, 3.6, 6): box("bg", strip_m, (0.08, 10, 0.04), (x, 6, 7.08), bev=0)
    led = M_led("led", ["#1DB7A6", "#4FA8F0", "#9B7BF0", "#E86AA8", "#F2735B"], scale=(30, 10), strength=1.1)
    frame = M("frame", "#08080a", rough=0.4, metal=0.6)
    box("bg", frame, (15.4, 0.2, 6.8), (0, 11.3, 3.6), bev=0.02)
    plane("bg", led, (15, 6.4), (0, 11.18, 3.6))
    metal = M("metal", "#3a3d44", rough=0.35, metal=1.0)
    for z in (5.6, 6.0):
        for y in (5.8, 6.2): box("bg", metal, (17, 0.06, 0.06), (0, y, z), bev=0.004)
    for i in range(34): box("bg", metal, (0.03, 0.42, 0.42), (-8.25 + i * 0.5, 6.0, 5.8), rot=(45, 0, 0), bev=0)
    can = M("can", "#0a0a0c", rough=0.3, metal=0.8)
    beams = [(-5.2, "#E86AA8", (-2.2, 5.5, 0)), (-1.8, "#3FE0CD", (1.6, 4.2, 0)), (1.8, "#9B7BF0", (-1.4, 4.2, 0)), (5.2, "#F0B23E", (2.4, 5.5, 0))]
    for x, c, tgt in beams:
        apex = (x, 6.0, 5.45)
        cyl("bg", can, 0.16, 0.34, (x, 6.0, 5.55), v=24)
        sph("bg", M("lens" + c, "#ffffff", emit=c, es=30), 0.12, apex, (1, 1, 0.3))
        light("SPOT", apex, 2200, c, tgt, spot=26)
        cone("beams", M_beam("beam" + c, c, 0.55), 1.3, 7.2, apex, tgt)
    for z in (4.4, 4.7): box("bg", metal, (17, 0.06, 0.06), (0, 2.6, z), bev=0.004)
    for i in range(34): box("bg", metal, (0.03, 0.3, 0.3), (-8.25 + i * 0.5, 2.6, 4.55), rot=(45, 0, 0), bev=0)
    for x, c, tgt in [(-2.6, "#4FA8F0", (-0.8, 9, 3)), (0, "#E86AA8", (0.6, 9, 2.4)), (2.6, "#1DB7A6", (1.0, 9, 3))]:
        apex = (x, 2.6, 4.2)
        cyl("bg", can, 0.12, 0.26, (x, 2.6, 4.3), v=24)
        sph("bg", M("lens2" + c, "#ffffff", emit=c, es=30), 0.09, apex, (1, 1, 0.3))
        cone("beams", M_beam("beam2" + c, c, 0.35), 1.0, 6.5, apex, tgt)
    bpy.ops.mesh.primitive_ico_sphere_add(radius=0.38, subdivisions=3, location=(0, 6.8, 4.7))
    _fin(bpy.context.object, "bg", M("ball", "#d8dce3", rough=0.08, metal=1.0))
    box("bg", metal, (0.01, 0.01, 2.2), (0, 6.8, 6.0), bev=0)
    light("AREA", (0, 10.6, 3.4), 700, "#9B7BF0", (0, 0, 1.5), size=14)
    light("AREA", (0, 1.5, 6.5), 160, "#4FA8F0", (0, 5, 0), size=6)
    skin = M("crowd", "#0a0a0e", rough=0.5)
    skin2 = M("crowd2", "#040406", rough=0.55)
    for i in range(24):
        person("crowd_back_%d" % (i % 3), skin, i * 0.6 - 6.9 + random.uniform(-0.15, 0.15), 7.0 + random.uniform(-0.4, 0.4), random.uniform(0.94, 1.06), arm=random.choice([0, 0, 0, 1, -1, 2]), lean=random.uniform(-0.04, 0.04))
    for i in range(17):
        person("crowd_front_%d" % (i % 3), skin2, i * 0.75 - 6.0 + random.uniform(-0.15, 0.15), 4.4 + random.uniform(-0.3, 0.3), random.uniform(0.97, 1.08), arm=random.choice([0, 0, 1, -1, 2]), lean=random.uniform(-0.05, 0.05))
    light("AREA", (0, 0.2, 2.6), 50, "#3FE0CD", (0, 1.3, 1.2), size=1.6)
    cams = {
        "portrait": camera("cp", (0, -0.5, 2.3), (0, 4.2, 0.59), 24),
        "landscape": camera("cl", (0, -1.9, 2.75), (0, 5.0, 1.0), 26),
    }
    bpy.context.view_layer.update()
    wood = M_noise("booth", "#121217", "#1a1a20", scale=20, rough=0.45)
    face = M("face", "#07080a", rough=0.6)
    vinyl = M_noise("vinyl", "#050506", "#0e0e10", scale=200, rough=0.18, bump=0.05)
    plinth = M("plinth", "#16171c", rough=0.3, metal=0.5)
    for o_, (fy, wfrac, w, h) in (("p", (0.7, 0.84, 1.7, 1.55)), ("l", (0.585, 0.62, 2.5, 0.9))):
        ORIENT[0] = o_
        cam = cams["portrait" if o_ == "p" else "landscape"]
        aspect = 2.0 if o_ == "p" else 0.5
        bot, back = face_panel("desk", face, cam, aspect, 0.5, fy, wfrac, w, h, "pads")
        top = bot.z - 0.02
        box("desk", wood, (7.0, 1.2, top), (0, bot.y + 0.35, top / 2), bev=0.03)
        box("desk", M("deskTop", "#16171c", rough=0.28, coat=0.7), (7.2, 1.4, 0.05), (0, bot.y + 0.3, top), bev=0.01)
        box("desk", M("strip", "#000000", emit="#1DB7A6", es=5), (7.0, 0.01, 0.015), (0, bot.y - 0.25, top - 0.06), bev=0)
        for sx in (-1, 1):  # turntables: plinth, vinyl, label, tonearm
            x = sx * (w / 2 + 0.5); y = bot.y + 0.3
            box("desk", plinth, (0.72, 0.6, 0.08), (x, y, top + 0.05), bev=0.015)
            cyl("desk", vinyl, 0.26, 0.012, (x - 0.05, y, top + 0.1))
            cyl("desk", M("label%d" % sx, "#E86AA8" if sx < 0 else "#3FE0CD", rough=0.5), 0.07, 0.014, (x - 0.05, y, top + 0.102))
            limb("desk", M("arm2", "#9aa0a8", metal=1, rough=0.3), (x + 0.28, y + 0.22, top + 0.13), (x + 0.12, y - 0.12, top + 0.12), 0.008)
        light("AREA", (0, bot.y - 1.2, top + 1.6), 30, "#ffffff", (0, bot.y + 0.3, top), size=3)
    ORIENT[0] = None
    return sc, cams, ["bg", "beams", "crowd_back_0", "crowd_back_1", "crowd_back_2", "crowd_front_0", "crowd_front_1", "crowd_front_2", "desk"]


# ---------- LIVING ROOM ----------
def living():
    sc = new_scene()
    plane("bg", M_noise("floor", "#2a1d14", "#3b2a1d", scale=6, rough=0.35, stripes=True, bump=0.05), (14, 14), (0, 1, 0), rot=(0, 0, 0))
    wall = M_noise("wall", "#23252c", "#2b2e36", scale=4, rough=0.85, bump=0.08)
    box("bg", wall, (14, 0.2, 5), (0, 3.6, 2.5), bev=0)
    box("bg", wall, (0.2, 10, 5), (-3.0, -1, 2.5), bev=0)
    box("bg", wall, (0.2, 10, 5), (3.6, -1, 2.5), bev=0)
    box("bg", M("ceil", "#1a1b20", rough=0.9), (14, 14, 0.1), (0, 0, 3.0), bev=0)
    box("bg", M("skirt", "#15161b", rough=0.5), (14, 0.04, 0.12), (0, 3.49, 0.06), bev=0)
    city = M_led("city", ["#0f1c33", "#22385c", "#3a2f5c"], scale=(60, 30), strength=0.5)
    plane("bg", city, (2.2, 1.6), (-3.05, 1.2, 1.7), rot=(90, 0, 90))
    fr = M("wframe", "#0b0c10", rough=0.4)
    for z in (0.88, 2.52): box("bg", fr, (0.12, 2.3, 0.06), (-2.9, 1.2, z), bev=0.005)
    for y in (0.07, 1.2, 2.33): box("bg", fr, (0.12, 0.06, 1.7), (-2.9, y, 1.7), bev=0.005)
    light("AREA", (-2.8, 1.2, 1.7), 30, "#6e8fd6", (2, 1.2, 1.2), size=2)
    rug = M_noise("rug", "#2a2c35", "#343743", scale=30, rough=0.95, bump=0.3)
    r = cyl("bg", rug, 1.6, 0.01, (0.3, 1.5, 0.005), v=64); r.scale = (1.5, 0.75, 1)
    con = M_noise("console", "#1a1410", "#241c16", scale=12, rough=0.4, stripes=True)
    blk = M("blk", "#0b0b0d", rough=0.3)
    box("bg", con, (2.6, 0.42, 0.46), (0, 3.25, 0.33), bev=0.015)
    for x in (-0.65, 0.65): box("bg", blk, (1.2, 0.01, 0.34), (x, 3.035, 0.33), bev=0.004)
    cyl("bg", M("vase", "#c9c3b6", rough=0.25), 0.07, 0.26, (-1.05, 3.25, 0.69), v=32)
    for i, c in enumerate(("#3a4a5c", "#5c3a3a", "#2e2e2e")): box("bg", M("book%d" % i, c, rough=0.7), (0.05, 0.2, 0.26 - i * 0.03), (0.95 + i * 0.06, 3.25, 0.69 - i * 0.015), bev=0.003)
    bez = M("bezel", "#060607", rough=0.25, metal=0.5)
    box("tv", bez, (2.26, 0.05, 1.3), (0, 3.45, 1.6), bev=0.008)
    plane("tv", M("screen", "#040405", rough=0.25, coat=0.25), (2.2, 1.24), (0, 3.42, 1.6))
    anchor("screen", (2.2, 1.24), (0, 3.415, 1.6))
    plane("glow", M_glow("glow", 0.45), (4.0, 2.7), (0, 3.48, 1.6))
    plane("glow", M_glow("floorglow", 0.2), (3.0, 1.4), (0, 3.0, 0.012), rot=(0, 0, 0))
    spk = M("spk", "#101115", rough=0.4)  # soundbar on the console = the volume slider
    box("soundbar", spk, (1.9, 0.16, 0.17), (0, 3.2, 0.645), bev=0.03)
    plane("soundbar", M_noise("cloth", "#0a0a0c", "#15161a", scale=160, rough=0.95, bump=0.4), (1.82, 0.13), (0, 3.118, 0.645))
    anchor("volume", (1.78, 0.12), (0, 3.112, 0.645))
    pot = M("pot", "#2b2b2f", rough=0.5); leaf = M("leaf", "#2a4f33", rough=0.5)
    px, py = -1.95, 3.0
    cyl("plant", pot, 0.18, 0.36, (px, py, 0.18), v=32)
    for i in range(9):
        a = i * 2.39996; rr = 0.08 + 0.03 * i; z = 0.5 + 0.11 * i
        tip = (px + math.cos(a) * (rr + 0.18), py + math.sin(a) * 0.15, z + 0.3)
        limb("plant", M("stem", "#1d3a24"), (px, py, 0.34), tip, 0.008)
        sph("plant", leaf, 0.16, tip, (0.42, 0.18, 0.95))
    pole = M("pole", "#2a2d34", metal=1, rough=0.3)
    cyl("bg", pole, 0.012, 1.6, (2.55, 3.1, 0.8), v=12)
    cyl("bg", pole, 0.15, 0.02, (2.55, 3.1, 0.01), v=32)
    cyl("bg", M("shade", "#d9c9a8", emit="#F0B23E", es=2.5, rough=0.8), 0.22, 0.3, (2.55, 3.1, 1.7), v=32)
    light("POINT", (2.55, 3.1, 1.68), 150, "#F0B23E", size=0.15)
    light("AREA", (0.3, 1.0, 2.9), 130, "#e8e0d0", (0.3, 1.0, 0), size=3)
    light("AREA", (0.3, -1.6, 1.6), 6, "#9fb0d0", (0.3, 3, 1.0), size=2)
    cams = {
        "portrait": camera("cp", (0, 0.5, 0.96), (0, 3.4, 0.96), 40),  # TV ~84% wide: still whole on 21:9 phones
        "landscape": camera("cl", (0, 0.04, 1.22), (0, 3.4, 1.22), 25),
    }
    return sc, cams, ["bg", "glow", "plant", "tv", "soundbar"]


# ---------- GARAGE ----------
def garage():
    sc = new_scene()
    conc = M_noise("conc", "#1a1b1e", "#26272b", scale=14, rough=0.6, bump=0.1)
    plane("bg", conc, (14, 10), (0, 1.5, 0), rot=(0, 0, 0))
    corr = M_noise("corr", "#1f2a2c", "#253235", scale=30, rough=0.45, metal=0.5, stripes=True, bump=0.6)
    box("bg", corr, (14, 0.15, 5), (0, 4.2, 2.5), bev=0)
    box("bg", corr, (0.15, 8, 5), (-3.0, 0, 2.5), bev=0)
    box("bg", corr, (0.15, 8, 5), (3.2, 0, 2.5), bev=0)
    # roller door slats (upper wall band)
    slat = M("slat", "#2b3033", rough=0.4, metal=0.7)
    for i in range(7): box("bg", slat, (6.0, 0.06, 0.14), (0.2, 4.1, 2.75 + i * 0.15), bev=0.01)
    box("bg", M("hazard", "#E8A33D", rough=0.5), (14, 0.02, 0.06), (0, 4.11, 2.62), bev=0)
    # pegboard with tools, clipboard (guide), licence plate (version) + check knob
    peg = M_noise("peg", "#6b5a43", "#7a6750", scale=40, rough=0.8, bump=0.1)
    box("bg", peg, (2.6, 0.03, 1.15), (-0.95, 4.1, 1.95), bev=0.005)
    holes = M("holes", "#0b0b0b", rough=1)
    for ix in range(25):
        for iz in range(10):
            cyl("bg", holes, 0.01, 0.005, (-2.15 + ix * 0.1, 4.083, 1.45 + iz * 0.1), rot=(90, 0, 0), v=8, bev=0)
    steel = M("steel", "#9aa0a8", rough=0.25, metal=1)
    red = M("red", "#a8322d", rough=0.4)
    # wrench, hammer, screwdrivers, pliers
    box("bg", steel, (0.04, 0.02, 0.55), (-2.25, 4.07, 1.95), bev=0.006); tor("bg", steel, 0.05, 0.018, (-2.25, 4.07, 2.25), rot=(90, 0, 0))
    box("bg", M("handle", "#5a3a22", rough=0.6), (0.04, 0.03, 0.5), (-2.05, 4.07, 1.9), bev=0.008); box("bg", steel, (0.2, 0.04, 0.06), (-2.05, 4.06, 2.17), bev=0.008)
    for k, c in enumerate(("#a8322d", "#1DB7A6", "#E8A33D")):
        cyl("bg", M("sd%d" % k, c, rough=0.4), 0.02, 0.14, (-1.9 + k * 0.08, 4.06, 2.12), v=16); cyl("bg", steel, 0.006, 0.18, (-1.9 + k * 0.08, 4.06, 1.97), v=8)
    # clipboard (guide)
    box("bg", M("board", "#4a3a2a", rough=0.7), (0.52, 0.02, 0.7), (-0.55, 4.07, 2.06), bev=0.01)
    plane("bg", M("paper", "#e8e6df", rough=0.9), (0.45, 0.58), (-0.55, 4.058, 2.03))
    box("bg", steel, (0.2, 0.025, 0.06), (-0.55, 4.05, 2.38), bev=0.006)
    anchor("guide", (0.5, 0.68), (-0.55, 4.05, 2.06))
    # licence plate (version) + big check-for-updates knob under it
    box("bg", M("plate", "#e8e9ec", rough=0.35, metal=0.2), (0.9, 0.015, 0.3), (0.42, 4.07, 2.38), bev=0.012)
    anchor("plate", (0.86, 0.27), (0.42, 4.06, 2.38))
    cyl("bg", M("knobring", "#2b3033", rough=0.35, metal=0.7), 0.21, 0.03, (0.42, 4.06, 1.92), rot=(90, 0, 0))
    cyl("bg", M("knob", "#16171a", rough=0.3, metal=0.4), 0.17, 0.06, (0.42, 4.04, 1.92), rot=(90, 0, 0))
    anchor("check", (0.42, 0.42), (0.42, 4.0, 1.92))
    # gear on the wall (slowly turns in app: own layer)
    gear = M("gear", "#3a3d44", rough=0.35, metal=1)
    cyl("gear", gear, 0.22, 0.04, (1.15, 4.1, 2.95), rot=(90, 0, 0))
    for i in range(10):
        a = i * math.pi / 5
        box("gear", gear, (0.07, 0.04, 0.08), (1.15 + math.cos(a) * 0.25, 4.1, 2.95 + math.sin(a) * 0.25), rot=(0, -math.degrees(a), 0), bev=0.005)
    cyl("gear", M("hub", "#1a1b1e"), 0.07, 0.06, (1.15, 4.08, 2.95), rot=(90, 0, 0))
    anchor("gear", (0.66, 0.66), (1.15, 4.05, 2.95))
    # workbench
    oak = M_noise("oak", "#5a4128", "#6e5132", scale=5, rough=0.5, stripes=True, bump=0.05)
    box("bench", oak, (4.2, 0.85, 0.07), (0.15, 3.5, 0.92), bev=0.01)
    cab = M("cab", "#20262a", rough=0.35, metal=0.6)
    box("bench", cab, (4.0, 0.7, 0.86), (0.15, 3.55, 0.45), bev=0.01)
    hand = M("hand", "#8a8f99", metal=1, rough=0.3)
    for x in (-1.25, 0.15, 1.55):
        box("bench", M("seam", "#0b0d0f"), (0.005, 0.01, 0.84), (x + 0.7, 3.195, 0.45), bev=0)
    for x, z in ((-1.25, 0.8), (1.55, 0.8), (1.55, 0.25)):
        box("bench", hand, (0.3, 0.025, 0.025), (x, 3.18, z), bev=0.005)
    # monitor (paired computer)
    mon = M("mon", "#0a0b0d", rough=0.3, metal=0.3)
    box("bench", mon, (0.98, 0.05, 0.62), (-0.45, 3.55, 1.34), bev=0.012)
    plane("bench", M("monscr", "#06080b", rough=0.08, coat=1), (0.92, 0.55), (-0.45, 3.522, 1.35))
    box("bench", mon, (0.06, 0.06, 0.12), (-0.45, 3.6, 0.99), bev=0.005)
    box("bench", mon, (0.32, 0.2, 0.02), (-0.45, 3.6, 0.965), bev=0.005)
    anchor("monitor", (0.9, 0.53), (-0.45, 3.518, 1.35))
    # pair box
    box("bench", M("pairbox", "#2c3236", rough=0.4, metal=0.5), (0.4, 0.34, 0.36), (0.27, 3.4, 1.14), bev=0.025)
    anchor("pair", (0.34, 0.3), (0.27, 3.228, 1.14))
    # desk lamp (its light = Keep screen on)
    arm = M("arm", "#1DB7A6", rough=0.35, metal=0.4)
    cyl("bench", arm, 0.1, 0.03, (0.98, 3.6, 0.97), v=32)
    cyl("bench", arm, 0.014, 0.46, (0.96, 3.6, 1.19), rot=(0, -8, 0), v=12)
    cyl("bench", arm, 0.014, 0.3, (0.84, 3.6, 1.47), rot=(0, 62, 0), v=12)
    bpy.ops.mesh.primitive_cone_add(radius1=0.09, radius2=0.035, depth=0.13, location=(0.7, 3.6, 1.5), rotation=(0, math.radians(150), 0), vertices=32)
    _fin(bpy.context.object, "bench", arm, smooth=True)
    sph("lampon", M("bulb", "#ffffff", emit="#F0B23E", es=30), 0.035, (0.68, 3.6, 1.46))
    cone("lampon", M_beam("lampbeam", "#F0B23E", 0.35), 0.36, 0.5, (0.68, 3.6, 1.46), (0.62, 3.5, 0.95))
    # switch panel (keep screen on) + e-stop (forget): on the cabinet front in portrait; on the wall either
    # side of the pegboard in landscape, so both stay clear of the nav at the bottom of a short screen
    for o_, (kx, kz, ky, fx, fz, fy) in (("p", (0.55, 0.5, 3.19, -0.55, 0.5, 3.18)), ("l", (1.62, 1.9, 4.08, -1.35, 1.9, 4.07))):
        ORIENT[0] = o_
        box("bench", M("panel", "#0e0f11", rough=0.4), (0.62, 0.03, 0.36), (kx, ky, kz), bev=0.012)
        anchor("keep", (0.58, 0.32), (kx, ky - 0.02, kz))
        box("bench", M("estop", "#d9a31f", rough=0.45), (0.44, 0.04, 0.44), (fx, fy, fz), bev=0.025)
        cyl("bench", M("estopRed", "#c62e28", rough=0.25, coat=0.6), 0.15, 0.08, (fx, fy - 0.05, fz), rot=(90, 0, 0))
        anchor("forget", (0.4, 0.4), (fx, fy - 0.1, fz))
    ORIENT[0] = None
    # pendant light + beam
    shade = M("pshade", "#2b3033", rough=0.4, metal=0.8)
    cyl("bg", M("cord", "#0a0a0a"), 0.005, 0.9, (0.1, 3.0, 3.05), v=8, bev=0)
    bpy.ops.mesh.primitive_cone_add(radius1=0.22, radius2=0.05, depth=0.2, location=(0.1, 3.0, 2.55), vertices=32)
    _fin(bpy.context.object, "bg", shade, smooth=True)
    sph("bg", M("pbulb", "#ffffff", emit="#F0B23E", es=25), 0.05, (0.1, 3.0, 2.45))
    light("SPOT", (0.1, 3.0, 2.44), 300, "#F5C27A", (0.0, 3.4, 0.9), spot=80)
    cone("beam", M_beam("pbeam", "#F0B23E", 0.2), 1.1, 1.5, (0.1, 3.0, 2.44), (0.0, 3.3, 0.95))
    light("AREA", (0.2, 0.8, 2.9), 160, "#d9e0ff", (0.2, 3.5, 0.5), size=3)
    box("bg", M("gceil", "#15171a", rough=0.9), (14, 12, 0.1), (0, 0, 3.4), bev=0)
    light("AREA", (1.0, 2.6, 0.2), 10, "#1DB7A6", (0.5, 3.6, 1.2), size=1.0)
    # props (foreground): tyre stack + oil drum
    tyre = M_noise("tyre", "#0a0a0b", "#121214", scale=80, rough=0.85, bump=0.3)
    rimm = M("rim2", "#55595f", metal=1, rough=0.3)
    for i in range(3):
        tor("props", tyre, 0.3, 0.12, (-1.55, 1.9, 0.12 + i * 0.24), rot=(0, 0, 0))
        cyl("props", rimm, 0.2, 0.18, (-1.55, 1.9, 0.12 + i * 0.24), v=32)
    drum = M("drum", "#2a3238", rough=0.4, metal=0.5)
    cyl("props", drum, 0.3, 0.9, (1.75, 2.3, 0.45), v=48)
    for z in (0.3, 0.6): tor("props", M("drumring", "#1c2226", metal=0.6, rough=0.4), 0.302, 0.012, (1.75, 2.3, z), rot=(0, 0, 0))
    tor("props", tyre, 0.3, 0.12, (-0.85, 2.75, 0.12), rot=(0, 0, 0)); cyl("props", rimm, 0.2, 0.18, (-0.85, 2.75, 0.12), v=32)
    box("bg", M("tube", "#ffffff", emit="#e8eeff", es=6), (1.6, 0.06, 0.04), (0.1, 2.0, 3.3), bev=0.01)
    box("bg", M("fixture", "#2b3033", metal=0.6, rough=0.4), (1.7, 0.14, 0.05), (0.1, 2.0, 3.34), bev=0.01)
    cams = {
        "portrait": camera("cp", (0, -1.0, 1.75), (0, 4.1, 1.45), 72),
        "landscape": camera("cl", (0, -1.0, 1.713), (0, 4.1, 1.583), 37),
    }
    return sc, cams, ["bg", "gear", "beam", "bench", "lampon", "props"]


# ---------- render ----------
def anchors_for(sc, cam):
    out = {}
    for o in sc.objects:
        if "anchor" in o:
            if o.get("orient", cam.name[1]) != cam.name[1]: continue
            pts = [w2c(sc, cam, o.matrix_world @ v.co) for v in o.data.vertices]
            xs, ys = [p.x for p in pts], [p.y for p in pts]
            out[o["anchor"]] = [round(min(xs), 4), round(1 - max(ys), 4), round(max(xs), 4), round(1 - min(ys), 4)]
    return out


def render_all(name, build):
    sc, cams, layers = build()
    meta = {}
    for orient, cam in cams.items():
        sc.camera = cam
        for o in sc.objects:
            if "layer" in o: o.hide_render = o.get("orient", orient[0]) != orient[0]
        w, h = PORTRAIT if orient == "portrait" else LANDSCAPE
        sc.render.resolution_x, sc.render.resolution_y = int(w * SCALE), int(h * SCALE)
        sc.render.resolution_percentage = 100
        bpy.context.view_layer.update()  # camera matrices are stale until the depsgraph runs
        meta[orient] = {"size": [w, h], "anchors": anchors_for(sc, cam), "layers": layers, "additive": [l for l in layers if l in ADDITIVE]}
        if ANCHORS_ONLY:
            continue
        if PREVIEW:
            for o in sc.objects:
                if "layer" in o: o.visible_camera = True
            sc.render.image_settings.file_format = "PNG"
            sc.render.filepath = f"{OUT}/{name}_{orient}_all.png"
            bpy.ops.render.render(write_still=True)
            continue
        sc.render.image_settings.file_format = "WEBP"
        sc.render.image_settings.quality = 78
        bgn = sc.world.node_tree.nodes["Background"].inputs[0]
        base = tuple(bgn.default_value)
        for L in layers:
            for o in sc.objects:
                if "layer" in o: o.visible_camera = o["layer"] == L
            add = L in ADDITIVE
            sc.render.film_transparent = not add
            sc.render.image_settings.color_mode = "RGB" if add else "RGBA"
            bgn.default_value = (0, 0, 0, 1) if add else base
            sc.render.filepath = f"{OUT}/scn_{name}_{orient[0]}_{L}.webp"
            bpy.ops.render.render(write_still=True)
    return meta


SCENES = {"club": club, "living": living, "garage": garage}
path = f"{OUT}/anchors.json"
allmeta = json.load(open(path)) if os.path.exists(path) else {}
for n, f in SCENES.items():
    if ONLY and n not in ONLY: continue
    allmeta[n] = render_all(n, f)
json.dump(allmeta, open(path, "w"), indent=1)
print("DONE", OUT)
