"""Scene kit: "layered parallax scenery" for every home page.

ONE camera, ONE lens, ONE horizon and a FIXED set of depth slots shared by all scenes; only the artwork
changes. Flat two-tone toon shading (emission, no lights) so the renders read as painted 2D layers.

  L0 sky        global panorama behind all pages (pans slowest)
  L1 far        global panorama: hazy silhouettes on the shared horizon
  L2 mid        per page: ruins / landmarks, lags the page a little
  L3 focal      per page: the stage in the dead centre; the page's main component sits on it (locked to the page)
  L4 near       per page: foliage frame at the edges only, leads the page a little
  light         per page, additive (glows, rays), moves with L3

Run headless (free Blender, no paid tools):
  flatpak run --filesystem=/tmp --filesystem=/home/aashir/work org.blender.Blender -b --factory-startup \
      --python <abs>/design/scenery/kit.py -- <outdir> [scene,scene] [--scale 0.5] [--preview]
Writes <outdir>/kit_<scene>_<slot>.webp (+ kit_world_L0/L1.webp) and kit.json (slots, parallax, anchors).
"""
import bpy, bmesh, json, math, os, random, sys
from bpy_extras.object_utils import world_to_camera_view
from mathutils import Vector

argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
OUT = os.path.abspath(argv[0] if argv else "kit-out")
ONLY = next((a.split(",") for a in argv[1:] if not a.startswith("--") and not a.replace(".", "").isdigit()), None)
SCALE = float(argv[argv.index("--scale") + 1]) if "--scale" in argv else 1.0
PREVIEW = "--preview" in argv
os.makedirs(OUT, exist_ok=True)

# ---------------- shared constants (mirrored in the app's renderer) ----------------
W, H = 1800, 900                         # base frame (2:1, phones crop to their aspect)
CAM_Z, LENS, SENSOR, SHIFT_Y = 1.6, 35.0, 36.0, 0.06   # eye height, lens, sensor; shift puts the horizon at 62% down
SLOTS = {"L0": 220.0, "L1": 70.0, "L2": 26.0, "L3": 18.0, "L4": 5.0}   # distance from the camera (m)
GLOBAL_PAN = {"L0": 0.06, "L1": 0.20}   # global panoramas: frame widths moved per page swiped
PAGE_LAG = {"L2": -0.18, "L3": 0.0, "L4": 0.12, "light": 0.0}  # per-page layers: extra shift (frame widths) at a full page offset
PAGES = 8                                # panoramas are wide enough for this many pages
HAZE = {"L0": 0.0, "L1": 0.62, "L2": 0.30, "L3": 0.06, "L4": 0.0}   # aerial perspective toward the haze colour
FOCAL = 1.3                              # L3 stages are built at 1/FOCAL and scaled up about the ground centre
LIGHT = Vector((-0.55, -0.55, 0.63)).normalized()   # warm key from upper left, same in every scene

# palette family (overgrown ruins at golden hour)
C = dict(
    sky_top="#4f7f8c", sky_low="#f2c99b", haze="#d9b99a", sun="#ffe2b0",
    stone="#bfae93", stone2="#a89679", stone_dk="#7d6f5e", moss="#7d9a52", leaf="#5d7f45", leaf_dk="#34503b",
    near="#22352c", near2="#2e4636", wood="#7a5a3a", wood_dk="#5b412a", lantern="#ffb35c", cool="#7fd1c7",
    red="#c8463a", cloth="#3e6f8a", gold="#d9a441", paper="#efe6d2", dark="#1c2227",
)


def rgb(h, a=1.0):
    h = h.lstrip("#"); c = [int(h[i:i + 2], 16) / 255 for i in (0, 2, 4)]
    return tuple(x ** 2.2 for x in c) + (a,)   # sRGB -> linear


def mixc(a, b, t): return tuple(a[i] * (1 - t) + b[i] * t for i in range(3)) + (1.0,)


# ---------------- scene / materials ----------------
_mats = {}


def new_scene():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    _mats.clear()  # the reset deleted them
    sc = bpy.context.scene
    sc.render.engine = "CYCLES"
    p = bpy.context.preferences.addons["cycles"].preferences
    try:
        p.compute_device_type = "OPTIX"; p.get_devices()
        for d in p.devices: d.use = d.type == "OPTIX"
        sc.cycles.device = "GPU"
    except Exception:
        pass
    sc.cycles.samples = 12 if PREVIEW else 32   # emission only: samples are just anti-aliasing
    sc.cycles.use_denoising = False
    sc.cycles.max_bounces = 0
    sc.view_settings.view_transform = "Standard"   # exact palette colours
    w = bpy.data.worlds.new("w"); sc.world = w
    w.use_nodes = True
    w.node_tree.nodes["Background"].inputs[0].default_value = (0, 0, 0, 1)
    return sc


def toon(col, slot, shade=True, grad=0.16, noise=0.07, emit=1.0):
    """Two-tone flat paint: lit / cool shadow by N.L (constant ramp), lighter toward the top, a little brush noise,
    then mixed toward the haze colour by the slot's depth."""
    key = (col, slot, shade, grad, noise, emit)
    if key in _mats: return _mats[key]
    m = bpy.data.materials.new(f"t{len(_mats)}"); m.use_nodes = True
    nt = m.node_tree; n = nt.nodes; L = nt.links; n.clear()
    out = n.new("ShaderNodeOutputMaterial"); em = n.new("ShaderNodeEmission"); em.inputs[1].default_value = emit
    base = rgb(col); shadow = (base[0] * .58, base[1] * .63, base[2] * .80, 1)
    ramp = n.new("ShaderNodeValToRGB"); ramp.color_ramp.interpolation = "CONSTANT"
    ramp.color_ramp.elements[0].color = shadow if shade else base
    ramp.color_ramp.elements[1].position = 0.12; ramp.color_ramp.elements[1].color = base
    geo = n.new("ShaderNodeNewGeometry"); dot = n.new("ShaderNodeVectorMath"); dot.operation = "DOT_PRODUCT"
    dot.inputs[1].default_value = LIGHT
    L.new(geo.outputs["Normal"], dot.inputs[0]); L.new(dot.outputs["Value"], ramp.inputs[0])
    tc = n.new("ShaderNodeTexCoord"); sep = n.new("ShaderNodeSeparateXYZ"); L.new(tc.outputs["Generated"], sep.inputs[0])
    g = n.new("ShaderNodeMapRange"); g.inputs[3].default_value = 1 - grad; g.inputs[4].default_value = 1 + grad * .4
    L.new(sep.outputs["Z"], g.inputs[0])
    nz = n.new("ShaderNodeTexNoise"); nz.inputs["Scale"].default_value = 2.2; nz.inputs["Detail"].default_value = 3
    L.new(tc.outputs["Object"], nz.inputs["Vector"])
    nm = n.new("ShaderNodeMapRange"); nm.inputs[3].default_value = 1 - noise; nm.inputs[4].default_value = 1 + noise
    L.new(nz.outputs["Fac"], nm.inputs[0])
    mul = n.new("ShaderNodeMath"); mul.operation = "MULTIPLY"; L.new(g.outputs[0], mul.inputs[0]); L.new(nm.outputs[0], mul.inputs[1])
    comb = n.new("ShaderNodeCombineColor")
    for i in range(3): L.new(mul.outputs[0], comb.inputs[i])
    mm = n.new("ShaderNodeMix"); mm.data_type = "RGBA"; mm.blend_type = "MULTIPLY"; mm.inputs[0].default_value = 1
    L.new(ramp.outputs["Color"], mm.inputs[6]); L.new(comb.outputs[0], mm.inputs[7])
    hz = n.new("ShaderNodeMix"); hz.data_type = "RGBA"; hz.inputs[0].default_value = HAZE.get(slot, 0)
    hz.inputs[7].default_value = rgb(C["haze"])
    L.new(mm.outputs[2], hz.inputs[6]); L.new(hz.outputs[2], em.inputs[0])
    L.new(em.outputs[0], out.inputs[0])
    _mats[key] = m
    return m


def glow(col, strength=1.0):
    """Additive light: emission whose brightness falls off radially (for halos, lantern glows, rays)."""
    m = bpy.data.materials.new("glow"); m.use_nodes = True
    nt = m.node_tree; n = nt.nodes; L = nt.links; n.clear()
    out = n.new("ShaderNodeOutputMaterial"); em = n.new("ShaderNodeEmission"); em.inputs[0].default_value = rgb(col)
    tc = n.new("ShaderNodeTexCoord"); grad = n.new("ShaderNodeTexGradient"); grad.gradient_type = "SPHERICAL"
    mp = n.new("ShaderNodeMapping"); mp.inputs["Location"].default_value = (-1, -1, -1); mp.inputs["Scale"].default_value = (2, 2, 2)
    L.new(tc.outputs["Generated"], mp.inputs[0]); L.new(mp.outputs[0], grad.inputs[0])  # bbox -> -1..1: 1 at the centre, 0 at the rim
    pw = n.new("ShaderNodeMath"); pw.operation = "POWER"; pw.inputs[1].default_value = 2.2
    L.new(grad.outputs["Fac"], pw.inputs[0])
    st = n.new("ShaderNodeMath"); st.operation = "MULTIPLY"; st.inputs[1].default_value = strength
    L.new(pw.outputs[0], st.inputs[0]); L.new(st.outputs[0], em.inputs[1]); L.new(em.outputs[0], out.inputs[0])
    return m


def _obj(name, mesh, slot, mat):
    o = bpy.data.objects.new(name, mesh); bpy.context.collection.objects.link(o)
    o["slot"] = slot
    if mat: o.data.materials.append(mat)
    return o


def prism(slot, col, pts, y, depth=0.3, rot=0, piv=None, shade=True, mat=None, name="p"):
    """Flat cut-out: polygon pts [(x, z)] in the camera-facing XZ plane at distance y, extruded `depth` away."""
    if piv and rot:
        cx, cz = piv; a = math.radians(rot)
        pts = [(cx + (x - cx) * math.cos(a) - (z - cz) * math.sin(a), cz + (x - cx) * math.sin(a) + (z - cz) * math.cos(a)) for x, z in pts]
    bm = bmesh.new()
    f = [bm.verts.new((x, y, z)) for x, z in pts]; b = [bm.verts.new((x, y + depth, z)) for x, z in pts]
    bm.faces.new(f[::-1]); bm.faces.new(b)
    k = len(pts)
    for i in range(k): bm.faces.new((f[i], f[(i + 1) % k], b[(i + 1) % k], b[i]))
    me = bpy.data.meshes.new(name); bm.to_mesh(me); bm.free()
    return _obj(name, me, slot, mat or toon(col, slot, shade))


def rect(slot, col, x, z, w, h, y, depth=0.3, **k):
    return prism(slot, col, [(x - w / 2, z), (x + w / 2, z), (x + w / 2, z + h), (x - w / 2, z + h)], y, depth, **k)


def blob(slot, col, loc, r, sq=(1, 0.5, 1), seg=14, mat=None):
    """Painted bush / cloud puff: toon-shaded sphere (the lit/shadow split gives the painterly volume)."""
    me = bpy.data.meshes.new("b"); bm = bmesh.new()
    bmesh.ops.create_uvsphere(bm, u_segments=seg, v_segments=max(6, seg // 2), radius=r); bm.to_mesh(me); bm.free()
    for p in me.polygons: p.use_smooth = True
    o = _obj("blob", me, slot, mat or toon(col, slot)); o.location = loc; o.scale = sq
    return o


def cyl(slot, col, x, y, z0, r, h, seg=20):
    me = bpy.data.meshes.new("c"); bm = bmesh.new()
    bmesh.ops.create_cone(bm, cap_ends=True, segments=seg, radius1=r, radius2=r, depth=h); bm.to_mesh(me); bm.free()
    o = _obj("cyl", me, slot, toon(col, slot)); o.location = (x, y, z0 + h / 2)
    return o


def ellipse(cx, cz, rx, rz, n=24, a0=0, a1=360):
    return [(cx + rx * math.cos(math.radians(a0 + (a1 - a0) * i / n)), cz + rz * math.sin(math.radians(a0 + (a1 - a0) * i / n))) for i in range(n + 1 if a1 - a0 < 360 else n)]


def arch(slot, col, cx, y, w, h, t, depth=0.5, broken=0.0):
    """Stone arch from two half polygons (outer square shoulders, round opening). broken = cut the right top."""
    r_in = w / 2 - t; spring = h - w / 2
    for side in (-1, 1):
        if side == 1 and broken > 0.5:
            pts = [(cx + r_in, 0), (cx + w / 2, 0), (cx + w / 2, spring * (1 - broken * 0.4)), (cx + r_in, spring * (1 - broken * 0.25))]
        else:
            outer = [(cx + side * w / 2, 0), (cx + side * w / 2, h)] + [(cx, h)]
            inner = [(cx + side * r_in * math.cos(math.radians(a)), spring + r_in * math.sin(math.radians(a))) for a in range(90, -1, -10)] if side == 1 else \
                    [(cx - r_in * math.cos(math.radians(a)), spring + r_in * math.sin(math.radians(a))) for a in range(90, -1, -10)]
            pts = outer + inner + [(cx + side * r_in, 0)]
            if side == -1: pts = pts[::-1]
        prism(slot, col, pts, y, depth)


def column(slot, x, y, h, r=0.35, broken=True, col="stone"):
    cyl(slot, C[col], x, y, 0, r, h, 16)
    rect(slot, C["stone2"], x, 0, r * 3, 0.25, y - 0.2, depth=r * 2.4)
    if not broken: rect(slot, C["stone2"], x, h, r * 3, 0.28, y - 0.2, depth=r * 2.4)
    else: prism(slot, C[col], [(x - r, h), (x + r, h), (x + r * .6, h + r * 1.1), (x - r * .2, h + r * .5)], y - r, r * 2)


def vine(slot, pts, y, r=0.05, col="leaf", leaves=True, rng=None):
    cu = bpy.data.curves.new("v", "CURVE"); cu.dimensions = "3D"; cu.bevel_depth = r; cu.bevel_resolution = 1
    sp = cu.splines.new("POLY"); sp.points.add(len(pts) - 1)
    for i, (x, z) in enumerate(pts): sp.points[i].co = (x, y, z, 1)
    o = bpy.data.objects.new("vine", cu); bpy.context.collection.objects.link(o); o["slot"] = slot
    cu.materials.append(toon(C["leaf_dk"], slot))
    if leaves:
        rng = rng or random.Random(1)
        for i in range(len(pts) - 1):
            for k in range(3):
                t = rng.random(); x = pts[i][0] + (pts[i + 1][0] - pts[i][0]) * t; z = pts[i][1] + (pts[i + 1][1] - pts[i][1]) * t
                leaf(slot, x, y - 0.05, z, r * 7 * (0.7 + rng.random() * .6), rng.uniform(-70, 70), C[col] if rng.random() > .3 else C["moss"])
    return o


def leaf(slot, x, y, z, s, rot, col):
    pts = [(x + s * .5 * math.sin(math.radians(a)) * (1 - abs(math.cos(math.radians(a))) * .2), z - s * math.cos(math.radians(a))) for a in range(0, 360, 30)]
    pts = [(x + (px - x) * 0.55, pz) for px, pz in pts]
    return prism(slot, col, pts, y, 0.02, rot=rot, piv=(x, z))


def hang(slot, x0, x1, top, sag, y, rng, n=6):
    """A vine hanging between two points (catenary-ish)."""
    pts = [(x0 + (x1 - x0) * i / n, top - sag * math.sin(math.pi * i / n)) for i in range(n + 1)]
    return vine(slot, pts, y, rng=rng)


def drop(slot, x, top, length, y, rng):
    pts = [(x + math.sin(i * 1.3) * .08, top - length * i / 5) for i in range(6)]
    return vine(slot, pts, y, r=0.035, rng=rng)


def anchor(name, x, z, w, h, y):
    me = bpy.data.meshes.new(name); bm = bmesh.new()
    for dx, dz in ((-w / 2, -h / 2), (w / 2, -h / 2), (w / 2, h / 2), (-w / 2, h / 2)): bm.verts.new((x + dx, y, z + dz))
    bm.to_mesh(me); bm.free()
    o = bpy.data.objects.new(name, me); bpy.context.collection.objects.link(o); o["anchor"] = name; o.hide_render = True
    return o


# ---------------- shared pieces ----------------
def fw(slot, extra=0.0):
    """Half width (m) of the base frame at the slot's distance, plus overscan."""
    return SLOTS[slot] * (SENSOR / 2) / LENS * (1 + extra)


def ground(slot, col, z=0.0, bumps=7, amp=0.25, extra=0.4, seed=3, y=None):
    rng = random.Random(seed); hw = fw(slot, extra); d = y if y is not None else SLOTS[slot]
    pts = [(-hw, -20)] + [(-hw + 2 * hw * i / bumps, z + rng.uniform(-amp, amp)) for i in range(bumps + 1)] + [(hw, -20)]
    prism(slot, col, pts, d, 2.0, name="ground")


def tufts(slot, xs, y, rng, z=0.0, size=0.5):
    for x in xs:
        for k in range(3):
            blob(slot, C["leaf"] if k else C["moss"], (x + rng.uniform(-.4, .4) * size, y - .3, z + size * .3), size * rng.uniform(.5, .9), (1, .5, .7))


def near_frame(rng, left=True, right=True, top=True, warm=False):
    """L4: dark foliage only at the edges and a hanging fringe at the top; the centre stays clear."""
    y = SLOTS["L4"]; hw = fw("L4", PAGE_LAG["L4"] * 2)
    top_z = CAM_Z + SHIFT_Y * 2 * fw("L4") + fw("L4") / 2
    for side, on in ((-1, left), (1, right)):
        if not on: continue
        x0 = side * hw
        for k in range(7):   # leaf fan hugging the edge (outer ~10% of the frame)
            ang = side * rng.uniform(10, 60); s = rng.uniform(.22, .42)
            leaf("L4", x0 - side * rng.uniform(.5, .75), y, rng.uniform(.6, 2.1), s, ang, C["near"] if k % 2 else C["near2"])
        for k in range(3):
            blob("L4", C["near2"], (x0 - side * rng.uniform(.3, .5), y + .2, rng.uniform(.6, 1.0)), rng.uniform(.18, .3), (1, .3, 1))
        drop("L4", x0 - side * rng.uniform(.6, 1.1), top_z + .2, rng.uniform(.8, 1.4), y, rng)
    for i in range(46):   # low grass fringe along the bottom edge (stays under ~8% of the height)
        x = -hw + 2 * hw * i / 45 + rng.uniform(-.05, .05); z0 = CAM_Z + SHIFT_Y * 2 * fw("L4") - fw("L4") / 2 - .05
        hgt = rng.uniform(.12, .3) * (1.6 if abs(x) > hw * .6 else 1)
        prism("L4", C["near2"] if i % 3 else C["near"], [(x - .05, z0), (x + .05, z0), (x + rng.uniform(-.06, .06), z0 + hgt)], y, .02)
    if top:
        hang("L4", -hw, -hw * .62, top_z + .05, .22, y, rng, 4); hang("L4", hw * .62, hw, top_z + .05, .2, y, rng, 4)


def lantern(x, z, y, slot="L3", light=True):
    rect(slot, C["dark"], x, z, 0.18, 0.28, y, 0.18)
    rect(slot, C["lantern"], x, z + .05, 0.12, 0.17, y - .02, 0.1, mat=toon(C["lantern"], slot, shade=False, grad=0, noise=0))
    if light:
        o = blob("light", C["lantern"], (x, y - .3, z + .14), 1.1, (1, .05, 1), mat=glow(C["lantern"], 2.2))


def rays(x, z, y, length=9, spread=18, n=4, col="sun", strength=.18):
    """Soft god rays from the upper left (same light direction everywhere)."""
    for i in range(n):
        a = math.radians(-58 + (i - n / 2) * spread / n)
        p = [(x, z), (x + math.cos(a) * length - .6, z + math.sin(a) * length), (x + math.cos(a) * length + .6, z + math.sin(a) * length)]
        prism("light", C[col], p, y, 0.01, mat=glow(C[col], strength), shade=False)


# ---------------- world panoramas (shared by all pages) ----------------
def world():
    rng = random.Random(7)
    # L0 sky: gradient wall + sun + cloud puffs
    y = SLOTS["L0"]; hw = fw("L0", GLOBAL_PAN["L0"] * (PAGES - 1) + .05)
    me = bpy.data.meshes.new("sky"); bm = bmesh.new()
    zs = (-60, CAM_Z + 25, CAM_Z + 70, CAM_Z + 140)
    cols = (C["sky_low"], C["sky_low"], "#c9b79c", C["sky_top"])
    rows = []
    for z in zs: rows.append((bm.verts.new((-hw, y, z)), bm.verts.new((hw, y, z))))
    for i in range(len(rows) - 1): bm.faces.new((rows[i][0], rows[i][1], rows[i + 1][1], rows[i + 1][0]))
    bm.to_mesh(me); bm.free()
    ca = me.color_attributes.new("c", "FLOAT_COLOR", "POINT")
    for i, v in enumerate(me.vertices): ca.data[i].color = rgb(cols[i // 2])
    m = bpy.data.materials.new("sky"); m.use_nodes = True; nt = m.node_tree; nt.nodes.clear()
    em = nt.nodes.new("ShaderNodeEmission"); at = nt.nodes.new("ShaderNodeVertexColor"); at.layer_name = "c"; out = nt.nodes.new("ShaderNodeOutputMaterial")
    nt.links.new(at.outputs[0], em.inputs[0]); nt.links.new(em.outputs[0], out.inputs[0])
    _obj("sky", me, "L0", m)
    blob("L0", C["sun"], (-hw * .55, y - 5, CAM_Z + 30), 9, (1, .1, 1), mat=toon(C["sun"], "L0", shade=False, grad=0, noise=0))
    for k, (r, c) in enumerate(((13, "#f8dcb4"), (18, "#f5d2a8"))):   # painted halo rings
        blob("L0", c, (-hw * .55, y - 4 + k, CAM_Z + 30), r, (1, .1, 1), mat=toon(c, "L0", shade=False, grad=0, noise=.02))
    for i in range(26):
        x = rng.uniform(-hw, hw); z = CAM_Z + rng.uniform(40, 120)
        for k in range(5): blob("L0", "#f7dcc0" if k < 3 else "#e9c3a4", (x + k * 6 - 12, y - 10 - k, z + rng.uniform(-3, 3)), rng.uniform(6, 11), (1.6, .1, .7))
    # L1 far: hazy ridge, ruined towers, tree silhouettes on the shared horizon
    y = SLOTS["L1"]; hw = fw("L1", GLOBAL_PAN["L1"] * (PAGES - 1) + .05)
    pts = [(-hw, -40)] + [(-hw + 2 * hw * i / 60, 1.2 + 4 * math.sin(i * .37) ** 2 + rng.uniform(0, 1.6)) for i in range(61)] + [(hw, -40)]
    prism("L1", C["leaf_dk"], pts, y + 4, 1, name="ridge")
    for i in range(16):
        x = -hw + (i + rng.random()) * 2 * hw / 16; h = rng.uniform(6, 16); w = rng.uniform(2, 4)
        prism("L1", C["stone_dk"], [(x - w / 2, 0), (x + w / 2, 0), (x + w / 2, h * .8), (x + w * .1, h), (x - w / 2, h * .9)], y, 1)
        if rng.random() > .5: arch("L1", C["stone_dk"], x + w * 1.4, y + .5, w * 1.4, h * .6, .5, .5, broken=1)
    for i in range(40):
        x = rng.uniform(-hw, hw); h = rng.uniform(3, 8)
        blob("L1", C["leaf_dk"], (x, y - 1, h), rng.uniform(1.6, 3), (1, .3, 1.3))
        rect("L1", C["leaf_dk"], x, 0, .3, h, y - 1, .3)
    ground("L1", C["leaf_dk"], z=0.4, bumps=40, amp=.5, extra=GLOBAL_PAN["L1"] * (PAGES - 1) + .05)


# ---------------- pages ----------------
def stage_base(rng, w=7.0, h=0.9, col="stone"):
    """Shared L3 stage: a stone dais in the dead centre + ground + tufts + a worn path toward the camera, and L2 ground behind."""
    y = SLOTS["L3"]
    for i in range(7):   # path stones on the ground in front of the dais (perspective: wider and lower as they come closer)
        yy = y - 1.6 - i * 1.1; ww = 1.9 + i * .25
        rect("L3", C["stone2"] if i % 2 else C["stone"], rng.uniform(-.15, .15), -.12, ww, .1, yy, .9)
    ground("L3", C["moss"], z=-0.15, amp=.1, extra=.05, seed=rng.randint(0, 99))
    rect("L3", C[col], 0, -0.4, w, h + .4, y - .6, 1.2)
    rect("L3", C["stone2"], 0, h - .12, w + .3, .22, y - .7, 1.4)
    for x in (-w / 2 - .2, w / 2 + .2): tufts("L3", [x], y - .9, rng, z=0, size=.7)
    ground("L2", C["leaf"], z=-0.2, amp=.35, extra=abs(PAGE_LAG["L2"]) * 2 + .05, seed=rng.randint(0, 99))


def mid_ruins(rng, kind="columns"):
    y = SLOTS["L2"]; hw = fw("L2", abs(PAGE_LAG["L2"]) * 2)
    for side in (-1, 1):
        for k in range(3):
            x = side * (6.5 + k * 4.4 + rng.uniform(-.6, .6))
            if kind == "columns": column("L2", x, y, rng.uniform(4, 9), .5)
            elif kind == "arches": arch("L2", C["stone"], x, y, 3.6, 6.5 + rng.uniform(-1, 1.5), .7, broken=rng.random() > .6)
            blob("L2", C["leaf"], (x + rng.uniform(-1, 1), y - .8, rng.uniform(1, 3)), rng.uniform(1, 1.8), (1.3, .4, .9))
        hang("L2", side * 7, side * 11.2, 7.5, 1.2, y - 1, rng)
    for x in (-hw * .9, hw * .9): blob("L2", C["leaf_dk"], (x, y, 3), 4, (1, .4, 1.2))


def tablet(w, h, z0, col="stone", face="dark", frame=0.25, y=None):
    """Stone tablet in the centre whose dark face holds the page's component (anchor 'focal')."""
    y = y or SLOTS["L3"] - .4
    rect("L3", C[col], 0, z0, w + frame * 2, h + frame * 2, y, .5)
    rect("L3", C[face], 0, z0 + frame, w, h, y - .05, .1, mat=toon(C[face], "L3", shade=False, grad=.06, noise=.03))
    anchor("focal", 0, z0 + frame + h / 2, w, h, y - .06)


def soundboard(rng):
    mid_ruins(rng, "columns")
    y = SLOTS["L2"]
    for i, z in enumerate((0, .8, 1.6)):  # amphitheatre steps either side
        for side in (-1, 1): rect("L2", C["stone2"], side * (13 - i), z, 6, .8, y + i, 1)
    stage_base(rng, 8.4)
    tablet(5.4, 2.7, 0.95)
    for side in (-1, 1):
        column("L3", side * 3.6, SLOTS["L3"] - .5, 3.9, .28, broken=False)
        lantern(side * 3.6, 4.15, SLOTS["L3"] - .9)
        hang("L3", side * 3.6, side * 1.2, 4.3, .4, SLOTS["L3"] - .95, rng, 4)
    rays(-6, 8, SLOTS["L3"] - 2, strength=.12)
    near_frame(rng)


def spotify(rng):
    mid_ruins(rng, "arches")
    y = SLOTS["L2"]
    prism("L2", C["stone"], ellipse(0, 6.5, 4.2, 4.2, 40), y + 2, .6)  # moon window disc behind the stage
    prism("L2", C["sky_low"], ellipse(0, 6.5, 3.3, 3.3, 40), y + 1.9, .1, mat=toon(C["sky_low"], "L2", shade=False, grad=0))
    stage_base(rng, 7.6)
    tablet(5.0, 2.6, 0.95)
    rect("L3", C["stone2"], 0, .25, 4.2, .4, SLOTS["L3"] - 1.0, .3)  # volume ledge below the screen
    anchor("volume", 0, .45, 3.9, .3, SLOTS["L3"] - 1.05)
    blob("light", C["paper"], (0, SLOTS["L3"] - .2, 2.25), 4.2, (1.25, .05, .85), mat=glow("#ffffff", 1.1))  # backlight (tinted live)
    hang("L3", -3.2, 1.0, 4.0, .5, SLOTS["L3"] - .9, rng, 5)
    near_frame(rng)


def clock(rng):
    mid_ruins(rng, "columns")
    y = SLOTS["L2"]
    rect("L2", C["stone"], 0, 0, 4.4, 11, y + 3, 1.5)  # tower behind
    prism("L2", C["stone2"], [(-2.6, 11), (2.6, 11), (0, 13.5)], y + 2.9, 1.6)
    stage_base(rng, 6.4)
    rect("L3", C["stone"], 0, .9, 1.4, .8, SLOTS["L3"] - .6, .6)
    prism("L3", C["stone"], ellipse(0, 2.95, 1.75, 1.75, 48), SLOTS["L3"] - .5, .5)
    prism("L3", C["dark"], ellipse(0, 2.95, 1.5, 1.5, 48), SLOTS["L3"] - .56, .05, mat=toon(C["dark"], "L3", shade=False, grad=0, noise=.02))
    anchor("focal", 0, 2.95, 3.0, 3.0, SLOTS["L3"] - .6)
    for side in (-1, 1): lantern(side * 2.6, 1.0, SLOTS["L3"] - .9)
    near_frame(rng)


def claude(rng):
    mid_ruins(rng, "arches")
    stage_base(rng, 7.0)
    y = SLOTS["L3"] - .5
    for side in (-1, 1): rect("L3", C["wood"], side * 2.6, .9, .35, 3.6, y, .35)
    rect("L3", C["wood_dk"], 0, 4.3, 6.4, .35, y - .1, .45); rect("L3", C["wood"], 0, 3.85, 5.6, .22, y - .05, .35)
    prism("L3", C["stone"], ellipse(0, 2.45, 1.45, 1.45, 40), y + .2, .3)
    prism("L3", C["dark"], ellipse(0, 2.45, 1.2, 1.2, 40), y + .1, .05, mat=toon(C["dark"], "L3", shade=False, grad=0, noise=.02))
    anchor("focal", 0, 2.45, 4.2, 2.8, y)
    blob("light", C["cool"], (0, y - .5, 2.45), 2.6, (1, .05, 1), mat=glow("#ffffff", 1.3))  # orb glow (tinted by state)
    for side in (-1, 1): lantern(side * 3.4, 1.0, y - .4)
    near_frame(rng)


def launcher(rng):
    mid_ruins(rng, "columns")
    stage_base(rng, 9.0)
    y = SLOTS["L3"] - .5
    for i, x in enumerate((-3.3, -1.1, 1.1, 3.3)):
        arch("L3", C["stone"], x, y, 1.9, 2.9 - abs(i - 1.5) * .15, .28, .4)
        prism("L3", C["dark"], [(x - .67, .9)] + ellipse(x, 2.2, .67, .67, 12, 0, 180)[::-1][::-1] + [(x + .67, .9)], y + .15, .05,
              mat=toon(C["dark"], "L3", shade=False, grad=0, noise=.02))
    anchor("focal", 0, 2.0, 8.4, 2.4, y)
    hang("L3", -4.4, 4.4, 3.4, .5, y - .5, rng, 8)
    near_frame(rng)


def clip(rng):
    mid_ruins(rng, "arches")
    stage_base(rng, 6.0)
    y = SLOTS["L3"] - .5
    rect("L3", C["stone"], 0, .9, 2.6, 1.0, y, 1.0)
    prism("L3", C["stone2"], ellipse(0, 2.7, 1.6, .5, 32), y - .3, 1.2)
    prism("L3", C["stone"], ellipse(0, 3.0, 1.3, 1.3, 40), y + .1, .3)
    prism("L3", C["dark"], ellipse(0, 3.0, 1.08, 1.08, 40), y, .05, mat=toon(C["dark"], "L3", shade=False, grad=0, noise=.02))
    anchor("focal", 0, 3.0, 2.2, 2.2, y - .4)
    blob("light", C["red"], (0, y - .6, 3.0), 2.2, (1, .05, 1), mat=glow(C["red"], .8))
    for side in (-1, 1): lantern(side * 2.2, 1.0, y - .4)
    near_frame(rng)


def league(rng):
    mid_ruins(rng, "columns")
    y2 = SLOTS["L2"]
    for side in (-1, 1): rect("L2", C["cloth"], side * 5.5, 3, 1.4, 4.5, y2 - 1, .05)  # banners
    stage_base(rng, 8.0)
    y = SLOTS["L3"] - .5
    arch("L3", C["stone"], 0, y + .2, 6.4, 5.1, .75, .7)
    rect("L3", C["gold"], 0, 4.55, 1.2, .45, y - .2, .1)
    rect("L3", C["dark"], 0, .9, 4.9, 3.0, y + .5, .05, mat=toon(C["dark"], "L3", shade=False, grad=.1, noise=.02))
    anchor("focal", 0, 2.4, 4.6, 2.8, y)
    for side in (-1, 1): rect("L3", C["cloth"], side * 2.1, 2.0, .7, 2.1, y - .5, .04); lantern(side * 3.6, 1.0, y - .6)
    rays(-6, 8, y - 2, strength=.12)
    near_frame(rng)


def garage(rng):
    mid_ruins(rng, "arches")
    y2 = SLOTS["L2"]
    prism("L2", C["wood_dk"], [(5, 0), (12, 0), (12, 4.5), (8.5, 6.5), (5, 4.5)], y2 - 1.5, 2)  # workshop shed
    stage_base(rng, 9.6, col="stone2")
    y = SLOTS["L3"] - .5
    for x in (-3.1, 1.7): rect("L3", C["wood_dk"], x, .9, .25, 3.6, y + .1, .25)   # notice board on posts (off-centre left: secondaries right)
    rect("L3", C["wood"], -0.7, 1.35, 5.4, 2.9, y, .2)
    rect("L3", "#9c7a52", -0.7, 1.55, 5.0, 2.5, y - .03, .05, mat=toon("#9c7a52", "L3", shade=False, grad=.08, noise=.12))
    anchor("board", -0.7, 2.8, 4.8, 2.3, y - .04)
    # secondary objects (small, right of the board)
    xs = 3.25
    rect("L3", C["wood_dk"], xs, .9, 1.0, .8, y - .3, .6)                      # crate (pair box)
    anchor("pair", xs, 1.3, .7, .6, y - .35)
    rect("L3", C["dark"], xs, 1.75, .95, .6, y - .2, .1); anchor("monitor", xs, 2.05, .85, .5, y - .25)   # small screen on the crate
    rect("L3", C["paper"], xs - .1, 3.0, .55, .7, y - .1, .05); anchor("guide", xs - .1, 3.35, .55, .7, y - .15)   # clipboard on a post
    rect("L3", C["wood_dk"], xs - .1, 2.4, .1, 1.7, y + .05, .1)
    rect("L3", "#e8e9ec", 4.35, 3.55, .7, .24, y - .1, .05); anchor("plate", 4.35, 3.67, .7, .24, y - .15)
    prism("L3", C["dark"], ellipse(4.35, 3.1, .17, .17, 20), y - .1, .1); anchor("check", 4.35, 3.1, .36, .36, y - .15)
    rect("L3", C["gold"], 4.35, 1.85, .55, .55, y - .1, .12)                     # e-stop box; red cap in its own layer
    prism("cap", C["red"], ellipse(4.35, 2.125, .2, .2, 28), y - .25, .15)
    anchor("forget", 4.35, 2.125, .45, .45, y - .3)
    lantern(-0.7, 4.6, y - .5)
    near_frame(rng, right=False)


SCENES = {"soundboard": soundboard, "spotify": spotify, "clock": clock, "claude": claude,
          "launcher": launcher, "clip": clip, "league": league, "garage": garage}


# ---------------- render ----------------
def camera(sc):
    cd = bpy.data.cameras.new("cam"); cd.lens = LENS; cd.sensor_fit = "HORIZONTAL"; cd.sensor_width = SENSOR; cd.shift_y = SHIFT_Y
    cd.clip_end = 1000
    cam = bpy.data.objects.new("cam", cd); sc.collection.objects.link(cam)
    cam.location = (0, 0, CAM_Z); cam.rotation_euler = (math.radians(90), 0, 0)
    sc.camera = cam
    return cam


def frame(sc, cam, f):
    """Same camera, wider sensor = the same perspective with more on each side (overscan factor f)."""
    cam.data.sensor_width = SENSOR * f; cam.data.shift_y = SHIFT_Y / f
    sc.render.resolution_x = int(W * f * SCALE); sc.render.resolution_y = int(H * SCALE); sc.render.resolution_percentage = 100
    bpy.context.view_layer.update()


def anchors(sc, cam):
    frame(sc, cam, 1.0)
    out = {}
    for o in sc.objects:
        if "anchor" in o:
            pts = [world_to_camera_view(sc, cam, o.matrix_world @ v.co) for v in o.data.vertices]
            xs, ys = [p.x for p in pts], [p.y for p in pts]
            out[o["anchor"]] = [round(min(xs), 4), round(1 - max(ys), 4), round(max(xs), 4), round(1 - min(ys), 4)]
    return out


def render_layers(sc, cam, name, layers):
    meta = {}
    for slot, f in layers:
        for o in sc.objects:
            if "slot" in o: o.hide_render = o["slot"] != slot
        additive = slot == "light"
        sc.render.film_transparent = not additive and slot != "L0"
        sc.render.image_settings.file_format = "PNG" if PREVIEW else "WEBP"
        if not PREVIEW: sc.render.image_settings.quality = 82
        sc.render.image_settings.color_mode = "RGB" if additive or slot == "L0" else "RGBA"
        frame(sc, cam, f)
        sc.render.filepath = f"{OUT}/kit_{name}_{slot}." + ("png" if PREVIEW else "webp")
        bpy.ops.render.render(write_still=True)
        meta[slot] = {"overscan": f, "additive": additive}
    return meta


path = f"{OUT}/kit.json"
allm = json.load(open(path)) if os.path.exists(path) else {}
allm["constants"] = {"frame": [W, H], "camZ": CAM_Z, "lens": LENS, "shiftY": SHIFT_Y, "slots": SLOTS, "globalPan": GLOBAL_PAN,
                     "pageLag": PAGE_LAG, "pages": PAGES, "haze": HAZE, "focal": FOCAL, "horizon": 0.5 + SHIFT_Y * 2}
allm.setdefault("scenes", {})
if not ONLY or "world" in ONLY:
    sc = new_scene(); cam = camera(sc); world()
    allm["world"] = render_layers(sc, cam, "world", [("L0", 1 + GLOBAL_PAN["L0"] * (PAGES - 1)), ("L1", 1 + GLOBAL_PAN["L1"] * (PAGES - 1))])
for n, build in SCENES.items():
    if ONLY and n not in ONLY: continue
    sc = new_scene(); cam = camera(sc); build(random.Random(sum(map(ord, n))))
    for o in sc.objects:   # one shared focal scale: stages, their lights and anchors grow about the ground centre
        if o.get("slot") in ("L3", "light", "cap") or "anchor" in o:
            o.location = (o.location.x * FOCAL, o.location.y, o.location.z * FOCAL); o.scale = (o.scale.x * FOCAL, o.scale.y, o.scale.z * FOCAL)
    lay = [("L2", 1 + abs(PAGE_LAG["L2"]) * 2), ("L3", 1.0), ("L4", 1 + PAGE_LAG["L4"] * 2), ("light", 1.0)]
    if any(o.get("slot") == "cap" for o in sc.objects): lay.append(("cap", 1.0))
    m = render_layers(sc, cam, n, lay)
    allm["scenes"][n] = {"layers": m, "anchors": anchors(sc, cam)}
json.dump(allm, open(path, "w"), indent=1)
print("DONE", OUT)
