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
SLOTS = {"L0": 220.0, "L1": 70.0, "L2": 42.0, "L3": 18.0, "L4": 3.2}   # distance from the camera (m): sets each layer's scale; the parallax itself is GLOBAL_PAN / PAGE_LAG
GLOBAL_PAN = {"L0": 0.025, "L1": 0.09}   # global panoramas: frame widths moved per page swiped (barely: they are far away)
PAGE_LAG = {"L2": -0.34, "L3": 0.0, "L4": 0.38, "light": 0.0}  # per-page layers: extra shift (frame widths) at a full page offset
PAGES = 7                                # panoramas are wide enough for this many pages
PAGE_SLOTS = ["L2", "light", "L3", "L4"]   # EXACTLY these layers, in draw order, for every page (light sits behind the stage: a backlight that never washes the controls) (enforced below + KitDataTest)
WORLD_SLOTS = ["L0", "L1"]               # shared panoramas behind every page
HAZE = {"L0": 0.0, "L1": 0.62, "L2": 0.30, "L3": 0.06, "L4": 0.0}   # aerial perspective toward the haze colour
FOCAL = 1.3                              # L3 stages are built at 1/FOCAL and scaled up about the ground centre
LIGHT = Vector((-0.55, -0.55, 0.63)).normalized()   # warm key from upper left, same in every scene

# palette family (overgrown ruins at golden hour)
C = dict(
    sky_top="#4f7f8c", sky_low="#f2c99b", haze="#d9b99a", sun="#ffe2b0",
    stone="#bfae93", stone2="#a89679", stone_dk="#7d6f5e", moss="#7d9a52", leaf="#5d7f45", leaf_dk="#34503b",
    near="#22352c", near2="#2e4636", wood="#7a5a3a", wood_dk="#5b412a", lantern="#ffb35c", cool="#7fd1c7",
    red="#c8463a", cloth="#3e6f8a", gold="#d9a441", paper="#efe6d2", dark="#1c2227",
    marble="#ece6da", marble2="#d6cdbd", bronze="#a8743a", bronze_dk="#6e4a26", terra="#c2643c", terra_dk="#8e4128",
    figure="#2a1d17", lichen="#c9b25a", olive="#8c9a66", olive_dk="#5f7048", cypress="#2f4a37", flame="#ffcf6e", shadow="#5a4c3e",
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


def toon(col, slot, shade=True, grad=0.16, noise=0.07, emit=1.0, tones=2):
    """Flat paint: one fill colour, at most a hard two-tone split (cool shadow by N.L through a constant ramp),
    mixed toward the haze colour by the slot's depth. No gradients, no noise (grad/noise kept for call compatibility)."""
    key = (col, slot, shade, grad, noise, emit, tones)
    if key in _mats: return _mats[key]
    m = bpy.data.materials.new(f"t{len(_mats)}"); m.use_nodes = True
    nt = m.node_tree; n = nt.nodes; L = nt.links; n.clear()
    out = n.new("ShaderNodeOutputMaterial"); em = n.new("ShaderNodeEmission"); em.inputs[1].default_value = emit
    base = rgb(col); shadow = (base[0] * .58, base[1] * .63, base[2] * .80, 1)
    ramp = n.new("ShaderNodeValToRGB"); ramp.color_ramp.interpolation = "CONSTANT"
    ramp.color_ramp.elements[0].color = shadow if shade else base
    ramp.color_ramp.elements[1].position = 0.12; ramp.color_ramp.elements[1].color = base
    if tones == 3:   # fluting: a third, lit step so alternating facets read as flutes (still hard steps, no gradient)
        e = ramp.color_ramp.elements.new(0.62); e.color = tuple(min(1, c * 1.16) for c in base[:3]) + (1,)
    geo = n.new("ShaderNodeNewGeometry"); dot = n.new("ShaderNodeVectorMath"); dot.operation = "DOT_PRODUCT"
    dot.inputs[1].default_value = LIGHT
    L.new(geo.outputs["Normal"], dot.inputs[0]); L.new(dot.outputs["Value"], ramp.inputs[0])
    hz = n.new("ShaderNodeMix"); hz.data_type = "RGBA"; hz.inputs[0].default_value = HAZE.get(slot, 0)
    hz.inputs[7].default_value = rgb(C["haze"])
    L.new(ramp.outputs["Color"], hz.inputs[6]); L.new(hz.outputs[2], em.inputs[0])
    L.new(em.outputs[0], out.inputs[0])
    _mats[key] = m
    return m


def glow(col, strength=1.0):
    """Additive light: one flat emission colour (no falloff); halo() stacks a few of these into hard steps."""
    m = bpy.data.materials.new("glow"); m.use_nodes = True
    nt = m.node_tree; n = nt.nodes; n.clear()
    out = n.new("ShaderNodeOutputMaterial"); em = n.new("ShaderNodeEmission")
    em.inputs[0].default_value = rgb(col); em.inputs[1].default_value = strength
    nt.links.new(em.outputs[0], out.inputs[0])
    return m


def halo(x, y, z, r, col, strength=1.0, rx=None, steps=(1.0, .68, .4)):
    """Posterised glow on the light layer: concentric flat discs, brighter toward the middle (hard edges, no blur)."""
    for k, f in enumerate(steps):
        prism("light", col, ellipse(x, z, (rx or r) * f, r * f, 40), y - k * .02, .01, mat=glow(col, strength * (.035 + .035 * k)))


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


# ---------------- Greek pieces ----------------
def lathe(slot, profile, x, y, z0, seg=24, mat=None, col="marble", flutes=0, name="lathe"):
    """Solid of revolution from [(r, z)] (bottom to top). flutes>0 alternates the radius so the shaft is fluted."""
    bm = bmesh.new(); rings = []
    n = flutes * 2 if flutes else seg
    for r, z in profile:
        ring = []
        for i in range(n):
            a = 2 * math.pi * i / n; rr = r * (0.9 if flutes and i % 2 else 1.0)
            ring.append(bm.verts.new((x + rr * math.cos(a), y + rr * math.sin(a), z0 + z)))
        rings.append(ring)
    for a, b in zip(rings, rings[1:]):
        for i in range(n): bm.faces.new((a[i], a[(i + 1) % n], b[(i + 1) % n], b[i]))
    bm.faces.new(rings[0][::-1]); bm.faces.new(rings[-1])
    me = bpy.data.meshes.new(name); bm.to_mesh(me); bm.free()
    return _obj(name, me, slot, mat or toon(C[col], slot))


def greek_column(slot, x, y, h, r=0.35, order="doric", broken=0.0, col="marble", rng=None):
    """Fluted column with entasis, a capital (doric echinus + abacus, or ionic volutes) and a stepped base.
    broken > 0 snaps the shaft at that fraction and drops the capital; moss and a crack on the shaft."""
    rng = rng or random.Random(int(x * 10 + h))
    hs = h * (1 - broken) if broken else h - r * 1.1
    lathe(slot, [(r * 1.0, 0), (r * 0.97, hs * .4), (r * 0.82, hs)], x, y, r * .3, flutes=10, mat=toon(C[col], slot, tones=3))
    for k in range(-2, 3):   # flutes: thin hard lines on the shaft face, following the entasis
        fx0, fx1 = x + k * r * .34, x + k * r * .34 * .82
        prism(slot, C["marble2"] if k else C["stone2"], [(fx0 - r * .05, r * .3), (fx0 + r * .05, r * .3), (fx1 + r * .04, r * .3 + hs), (fx1 - r * .04, r * .3 + hs)], y - r * 1.01, .01, shade=False)
    prism(slot, C["marble2"], [(x + r * .55, r * .3), (x + r, r * .3), (x + r * .82, r * .3 + hs), (x + r * .45, r * .3 + hs)], y - r * 1.012, .01, shade=False)   # shaded side
    rect(slot, C["marble2"], x, 0, r * 2.9, r * .18, y - r * 1.4, depth=r * 2.8)          # plinth
    lathe(slot, [(r * 1.25, r * .18), (r * 1.25, r * .3), (r * 1.05, r * .34)], x, y, 0, seg=20, col="marble2")   # torus
    if not broken:
        top = r * .3 + hs
        lathe(slot, [(r * .84, 0), (r * 1.2, r * .32), (r * 1.25, r * .36)], x, y, top, seg=20, col=col)      # echinus
        rect(slot, C["marble2"], x, top + r * .36, r * 2.7, r * .3, y - r * 1.35, depth=r * 2.7)               # abacus
        if order == "ionic":
            for side in (-1, 1):   # volutes: flat spirals on the capital's face
                pts = [(x + side * (r * 1.15 + r * .42 * (1 - t / 18) * math.cos(t * .62)), top + r * .2 + r * .42 * (1 - t / 18) * math.sin(t * .62)) for t in range(19)]
                pts += [(px + side * r * .07, pz) for px, pz in pts[::-1]]
                prism(slot, C["marble2"], pts, y - r * 1.45, .05)
    else:   # jagged break
        top = r * .3 + hs
        prism(slot, C[col], [(x - r * .84, top), (x + r * .84, top), (x + r * .5, top + r * .5), (x + r * .1, top + r * .15), (x - r * .4, top + r * .7)], y - r, r * 2)
    # crack + moss (flat shapes on the face)
    cz = r * .3 + hs * rng.uniform(.3, .7)
    pts = [(x - r * .3 + k % 2 * r * .25, cz + k * r * .35) for k in range(5)]
    prism(slot, C["stone_dk"], pts + [(px + .04, pz) for px, pz in pts[::-1]], y - r * 1.02, .02)
    for k in range(3): blob(slot, C["moss"] if k else C["leaf"], (x + rng.uniform(-r, r), y - r * .9, r * .3 + rng.uniform(0, .3)), r * rng.uniform(.35, .6), (1, .3, .5))


def entablature(slot, x0, x1, z, y, h=.9, col="marble", pediment=True):
    """Architrave, triglyph frieze, cornice and (optionally) a pediment with a raking cornice."""
    w = x1 - x0; cx = (x0 + x1) / 2
    rect(slot, C[col], cx, z, w, h * .34, y, .6)                                    # architrave
    rect(slot, C["marble2"], cx, z + h * .34, w, h * .4, y + .05, .55)              # frieze ground
    n = max(4, int(w / .9))
    for i in range(n + 1):                                                          # triglyphs
        tx = x0 + w * i / n
        for k in (-1, 0, 1): rect(slot, C["stone_dk"] if k else C["stone2"], tx + k * .09, z + h * .37, .07, h * .34, y - .02, .05)
    rect(slot, C[col], cx, z + h * .74, w * 1.04, h * .26, y - .05, .7)             # cornice
    meander(slot, x0 + .2, x1 - .2, z + h * .78, y - .1, h * .16, col="terra")
    if pediment:
        top = z + h + w * .16
        prism(slot, C[col], [(x0 - w * .03, z + h), (x1 + w * .03, z + h), (cx, top + .25)], y, .6)
        prism(slot, C["marble2"], [(x0 + w * .06, z + h + .12), (x1 - w * .06, z + h + .12), (cx, top - .12)], y - .02, .05)
        for k in (-1, 1): blob(slot, C["terra"], (cx + k * w * .28, y - .1, z + h + .25), .16, (1, .3, 1))   # acroteria buds


def meander(slot, x0, x1, z, y, s=0.2, col="terra"):
    """Greek key band: repeating hooked squares as thin flat strips."""
    u = s / 4; n = max(1, int((x1 - x0) / s))
    for i in range(n):
        x = x0 + i * s
        for (a, b, c, d) in ((0, 0, 4, .8), (3.2, 0, 4, 4), (1, 3.2, 4, 4), (1, 1.6, 1.8, 4), (1, 1.6, 2.6, 2.4)):
            rect(slot, C[col], x + (a + c) / 2 * u, z + b * u, (c - a) * u, (d - b) * u, y, .02, shade=False)


def amphora(slot, x, z, y, s=1.0, col="terra", band=True):
    """Lathe-turned amphora with handles and a black-figure band."""
    prof = [(.18, 0), (.22, .06), (.12, .1), (.34, .4), (.42, .75), (.36, 1.05), (.16, 1.3), (.13, 1.55), (.2, 1.62)]
    lathe(slot, [(r * s, h * s) for r, h in prof], x, y, z, seg=22, col=col)
    for side in (-1, 1):
        pts = [(x + side * s * (.14 + .22 * math.sin(math.radians(a))), z + s * (1.45 - .35 * (1 - math.cos(math.radians(a))))) for a in range(0, 181, 20)]
        prism(slot, C[col], pts + [(px + side * .05 * s, pz) for px, pz in pts[::-1]], y - .05 * s, .06 * s)
    if band:
        rect(slot, C["figure"], x, z + .62 * s, .78 * s, .2 * s, y - .43 * s, .02, shade=False)
        meander(slot, x - .3 * s, x + .3 * s, z + .66 * s, y - .44 * s, .12 * s, col="terra_dk" if col == "terra" else "terra")


def olive_tree(slot, x, y, h, rng):
    """Gnarled olive: twisted trunk and silver-green crown clusters (flat toon puffs)."""
    pts = [(x + math.sin(i * 1.7) * .25 * (1 - i / 6), h * .55 * i / 5) for i in range(6)]
    vine(slot, pts, y, r=.16 * h / 4, leaves=False)
    for k in range(2):
        bx = x + (k * 2 - 1) * h * .18
        vine(slot, [pts[3], (bx, h * .62), (bx + (k * 2 - 1) * h * .1, h * .72)], y, r=.07 * h / 4, leaves=False)
    for i in range(9):
        a = rng.uniform(0, 2 * math.pi); d = rng.uniform(.1, .5) * h * .45
        blob(slot, C["olive"] if i % 3 else C["olive_dk"], (x + math.cos(a) * d * 1.4, y - .2, h * .72 + math.sin(a) * d * .5), h * rng.uniform(.12, .2), (1.3, .3, .75))


def cypress(slot, x, y, h):
    prism(slot, C["cypress"], [(x - h * .09, 0)] + [(x + h * .11 * math.sin(math.pi * t / 10) * (1 - t / 12), h * t / 10) for t in range(11)] + [(x + h * .09, 0)], y, .3)


def brazier(x, z, y, slot="L3", light=True):
    """Bronze tripod brazier with a flat, layered flame and a stepped halo (replaces the lanterns)."""
    for k in (-1, 0, 1): prism(slot, C["bronze_dk"], [(x + k * .06, z + .5), (x + k * .2, z), (x + k * .2 + .05, z), (x + k * .06 + .05, z + .5)], y, .04)
    lathe(slot, [(.08, 0), (.26, .12), (.3, .2)], x, y - .2, z + .5, seg=18, col="bronze")
    for k, (c, f) in enumerate(((C["lantern"], 1.0), (C["flame"], .6))):
        prism(slot, c, [(x - .2 * f, z + .7), (x - .1 * f, z + .95 + .2 * f), (x, z + .82 + .5 * f), (x + .12 * f, z + 1.0 + .15 * f), (x + .2 * f, z + .7)], y - .5 - k * .01, .02, mat=toon(c, slot, shade=False))
    if light: halo(x, y - .8, z + .9, 1.0, C["lantern"], 1.3)


_glb = {}
def poly_prop(slot, name, x, z, y, height, col):
    """A CC0 Poly Haven model (scratch download, never shipped) re-painted with the flat toon material and scaled to `height`."""
    path = os.environ.get("KON_MODELS", "") + f"/{name}/{name}_1k.gltf"
    if not os.path.exists(path): return amphora(slot, x, z, y, height / 1.62, col)   # pipeline still runs without the downloads
    before = set(bpy.data.objects)
    bpy.ops.import_scene.gltf(filepath=path)
    new = [o for o in bpy.data.objects if o not in before and o.type == "MESH"]
    for o in bpy.data.objects:
        if o not in before and o.type != "MESH": bpy.data.objects.remove(o)
    zs = [(o.matrix_world @ v.co).z for o in new for v in o.data.vertices]
    k = height / (max(zs) - min(zs))
    for o in new:
        o.parent = None; o["slot"] = slot; o.data.materials.clear(); o.data.materials.append(toon(C[col], slot))
        for p in o.data.polygons: p.use_smooth = False
        o.scale = (o.scale.x * k, o.scale.y * k, o.scale.z * k); o.location = (x + o.location.x * k, y + o.location.y * k, z - min(zs) * k + o.location.z * k)
    return new


def weather(slot, x0, x1, z0, z1, y, rng, n=6, base="marble"):
    """Flat weathering on a stone face: hairline cracks, stains, chipped corners, lichen and moss patches, grain flecks.
    Everything is a flat shape a hair in front of the face (y - .012), so it stays 2D."""
    yy = y - .012; w = x1 - x0; h = z1 - z0
    dk = {"marble": "marble2", "stone": "stone2", "stone2": "stone_dk", "marble2": "stone2"}.get(base, "stone2")
    for _ in range(max(1, n // 3)):   # hairline crack: a zigzag 1-2% of the face wide
        cx = rng.uniform(x0 + w * .1, x1 - w * .1); cz = rng.uniform(z0, z1 - h * .3); pts = []
        for k in range(5): pts.append((cx + rng.uniform(-.06, .06) * w ** .5, cz + k * h * .09))
        prism(slot, C["stone_dk"], pts + [(px + .025, pz) for px, pz in pts[::-1]], yy, .005, shade=False)
    for _ in range(n // 3):   # stains: soft-cornered darker patches
        sx = rng.uniform(x0, x1); sz = rng.uniform(z0, z1); r = rng.uniform(.025, .06) * min(w, 3)
        prism(slot, C[dk], ellipse(sx, sz, r * 1.4, r * .6, 9), yy, .004, shade=False)
    for side in (-1, 1):   # chipped corners: small notches in the shadow colour
        if rng.random() < .7:
            cx = x0 if side < 0 else x1; cz = z1 if rng.random() < .6 else z0; d = rng.uniform(.06, .14)
            prism(slot, C["shadow"], [(cx, cz), (cx - side * d * 1.6, cz), (cx - side * d * .4, cz - d * (1 if cz == z1 else -1))], yy - .002, .004, shade=False)
    for _ in range(max(1, n // 3)):   # lichen (ochre) + moss patches hugging the lower edge
        lx = rng.uniform(x0, x1); lz = z0 + rng.uniform(0, h * .3)
        for k in range(3): prism(slot, C["lichen"] if k == 0 else C["moss"], ellipse(lx + k * .05, lz + k * .03, rng.uniform(.05, .11), rng.uniform(.03, .06), 7), yy - .003, .004, shade=False)
    for _ in range(n * 2):   # grain flecks
        gx = rng.uniform(x0, x1); gz = rng.uniform(z0, z1)
        prism(slot, C[dk], ellipse(gx, gz, .018, .012, 5), yy, .003, shade=False)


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
        x0 = side * fw("L4") * 1.04   # leaves sit at the visible edge at rest, then sweep in strongly as you swipe
        for k in range(4):   # leaf fan hugging the edge (outer ~10% of the frame)
            ang = side * rng.uniform(10, 60); s = rng.uniform(.2, .34)
            leaf("L4", x0 - side * rng.uniform(.04, .16), y, rng.uniform(.95, 2.3), s, ang, C["near"] if k % 2 else C["near2"])
        blob("L4", C["near2"], (x0 - side * rng.uniform(.02, .1), y + .2, rng.uniform(1.0, 1.3)), rng.uniform(.12, .2), (1, .3, 1))
        drop("L4", x0 - side * rng.uniform(.08, .22), top_z + .1, rng.uniform(.5, .9), y, rng)
    for i in range(28):   # low grass fringe along the bottom edge (stays under ~8% of the height)
        x = -hw + 2 * hw * i / 27 + rng.uniform(-.05, .05); z0 = CAM_Z + SHIFT_Y * 2 * fw("L4") - fw("L4") / 2 - .05
        hgt = rng.uniform(.08, .2) * (1.6 if abs(x) > hw * .6 else 1)
        prism("L4", C["near2"] if i % 3 else C["near"], [(x - .05, z0), (x + .05, z0), (x + rng.uniform(-.06, .06), z0 + hgt)], y, .02)
    if top:
        hang("L4", -hw, -hw * .62, top_z + .05, .22, y, rng, 4); hang("L4", hw * .62, hw, top_z + .05, .2, y, rng, 4)


def lantern(x, z, y, slot="L3", light=True):
    """Fire bowl (was a lantern): a small bronze bowl with a flat flame and a stepped halo."""
    lathe(slot, [(.05, 0), (.2, .1), (.24, .16)], x, y - .1, z, seg=16, col="bronze")
    for k, (c, f) in enumerate(((C["lantern"], 1.0), (C["flame"], .6))):
        prism(slot, c, [(x - .16 * f, z + .16), (x - .08 * f, z + .34 + .14 * f), (x, z + .26 + .36 * f), (x + .1 * f, z + .4 + .1 * f), (x + .16 * f, z + .16)], y - .35 - k * .01, .02, mat=toon(c, slot, shade=False))
    if light:
        halo(x, y - .5, z + .3, .9, C["lantern"], 1.4)


def rays(x, z, y, length=9, spread=18, n=4, col="sun", strength=.18):
    """Flat god-ray wedges from the upper left (same light direction everywhere)."""
    for i in range(n):
        a = math.radians(-58 + (i - n / 2) * spread / n)
        p = [(x, z), (x + math.cos(a) * length - .6, z + math.sin(a) * length), (x + math.cos(a) * length + .6, z + math.sin(a) * length)]
        prism("light", C[col], p, y, 0.01, mat=glow(C[col], strength), shade=False)


# ---------------- world panoramas (shared by all pages) ----------------
def world():
    rng = random.Random(7)
    # L0 sky: gradient wall + sun + cloud puffs
    y = SLOTS["L0"]; hw = fw("L0", GLOBAL_PAN["L0"] * (PAGES - 1) + .05)
    bands = [(-60, CAM_Z + 22, C["sky_low"]), (CAM_Z + 22, CAM_Z + 40, "#ecc39a"), (CAM_Z + 40, CAM_Z + 62, "#d9b89b"),
             (CAM_Z + 62, CAM_Z + 88, "#cdbda4"), (CAM_Z + 88, CAM_Z + 200, "#a9bab1")]   # posterised sky: flat bands, no gradient
    for z0, z1, c in bands: rect("L0", c, 0, z0, 2 * hw, z1 - z0, y + 2, .1, mat=toon(c, "L0", shade=False))
    blob("L0", C["sun"], (-hw * .55, y - 5, CAM_Z + 30), 9, (1, .1, 1), mat=toon(C["sun"], "L0", shade=False, grad=0, noise=0))
    for k, (r, c) in enumerate(((13, "#f8dcb4"), (18, "#f5d2a8"))):   # painted halo rings
        blob("L0", c, (-hw * .55, y - 4 + k, CAM_Z + 30), r, (1, .1, 1), mat=toon(c, "L0", shade=False, grad=0, noise=.02))
    for i in range(9):
        x = rng.uniform(-hw, hw); z = CAM_Z + rng.uniform(70, 200)
        for k in range(5): blob("L0", "#f7dcc0" if k < 3 else "#e9c3a4", (x + k * 6 - 12, y - 10 - k, z + rng.uniform(-3, 3)), rng.uniform(6, 11), (1.6, .1, .7))
    # L1 far: hazy ridge, ruined towers, tree silhouettes on the shared horizon
    y = SLOTS["L1"]; hw = fw("L1", GLOBAL_PAN["L1"] * (PAGES - 1) + .05)
    pts = [(-hw, -40)] + [(-hw + 2 * hw * i / 60, 1.2 + 4 * math.sin(i * .37) ** 2 + rng.uniform(0, 1.6)) for i in range(61)] + [(hw, -40)]
    prism("L1", C["leaf_dk"], pts, y + 4, 1, name="ridge")
    for i in range(6):
        x = -hw + (i + rng.random()) * 2 * hw / 6; h = rng.uniform(5, 12); w = rng.uniform(3, 5)
        prism("L1", C["stone_dk"], [(x - w / 2, 0), (x + w / 2, 0), (x + w / 2, h * .8), (x + w * .1, h), (x - w / 2, h * .9)], y, 1)
        if rng.random() > .5: arch("L1", C["stone_dk"], x + w * 1.4, y + .5, w * 1.4, h * .6, .5, .5, broken=1)
    for i in range(3):   # far temples on the hills
        tx = -hw + (i + .5) * 2 * hw / 5 + rng.uniform(-6, 6); tw = rng.uniform(10, 16); base = 2 + rng.uniform(0, 3)
        rect("L1", C["stone_dk"], tx, base, tw, 1, y - 2, 1)
        for c in range(7): rect("L1", C["stone_dk"], tx - tw / 2 + .8 + c * (tw - 1.6) / 6, base + 1, .7, 5, y - 2, .5)
        rect("L1", C["stone_dk"], tx, base + 6, tw, 1.2, y - 2, 1)
        prism("L1", C["stone_dk"], [(tx - tw / 2, base + 7.2), (tx + tw / 2, base + 7.2), (tx, base + 9.4)], y - 2, 1)
    for i in range(10): cypress("L1", rng.uniform(-hw, hw), y - 1.5, rng.uniform(10, 18))
    for i in range(14):
        x = rng.uniform(-hw, hw); h = rng.uniform(5, 12)
        blob("L1", C["leaf_dk"], (x, y - 1, h), rng.uniform(1.6, 3), (1, .3, 1.3))
        rect("L1", C["leaf_dk"], x, 0, .3, h, y - 1, .3)
    ground("L1", C["leaf_dk"], z=0.4, bumps=40, amp=.5, extra=GLOBAL_PAN["L1"] * (PAGES - 1) + .05)


# ---------------- pages ----------------
def stage_base(rng, w=7.0, h=0.9, col="stone"):
    """Shared L3 stage: a stone dais in the dead centre + ground + tufts + a worn path toward the camera, and L2 ground behind."""
    y = SLOTS["L3"]
    prism("L3", C["stone2"], [(-1.3, -.4), (1.3, -.4), (2.9, -2.6), (-2.9, -2.6)], y - 1.0, .05)   # flat path toward the viewer
    prism("L3", C["stone"], [(-.9, -.4), (.9, -.4), (1.1, -.9), (-1.1, -.9)], y - 1.05, .05)
    ground("L3", C["moss"], z=-0.15, amp=.1, extra=.05, seed=rng.randint(0, 99))
    for k in range(3):   # krepidoma: three marble steps, each with a hard shadow line under its nose
        sh = (h + .4) / 3; z0 = -0.4 + k * sh
        rect("L3", (C["marble"] if k % 2 == 0 else C["marble2"]) if col == "stone" else C[col], 0, z0 - .2, w + (2 - k) * .6, sh + .2, y - .6 - (2 - k) * .12, 1.2)
        rect("L3", C["shadow"], 0, z0 + sh - .07, w + (2 - k) * .6 - .1, .06, y - .6 - (2 - k) * .12 - .01, .01, shade=False)
        ww = (w + (2 - k) * .6) / 2; weather("L3", -ww, ww, z0 - .2, z0 + sh - .1, y - .6 - (2 - k) * .12, rng, 9)
    rect("L3", C["marble2"], 0, h - .12, w + .3, .22, y - .7, 1.4)
    meander("L3", -w / 2 + .3, w / 2 - .3, h - .3, y - 1.0, .18, col="terra")
    rect("L3", C["shadow"], 0, h - .44, w - .2, .08, y - .98, .02, shade=False)   # hard cast shadow under the top step
    tufts("L3", [w / 2 + .2], y - .9, rng, z=0, size=.6)
    ground("L2", C["leaf"], z=-0.2, amp=.35, extra=abs(PAGE_LAG["L2"]) * 2 + .05, seed=rng.randint(0, 99))


def mid_ruins(rng, kind="columns"):
    """L2, kept sparse: one ruin per side, one olive and one cypress; the middle stays open."""
    y = SLOTS["L2"]; hw = fw("L2")
    for side in (-1, 1):
        x = side * hw * rng.uniform(.62, .72)
        if kind == "columns": greek_column("L2", x, y, rng.uniform(7, 11), .7, broken=rng.choice((.35, .5)), rng=rng)
        else: arch("L2", C["stone"], x, y, 5.5, 10 + rng.uniform(-1, 1.5), 1.0, broken=1 if side > 0 else 0)
    olive_tree("L2", -hw * .9, y - 1.5, 8, rng); cypress("L2", hw * .88, y + 1, 14)


def tablet(w, h, z0, col="stone", face="dark", frame=0.25, y=None):
    """Stone tablet in the centre whose dark face holds the page's component (anchor 'focal')."""
    y = y or SLOTS["L3"] - .4
    rect("L3", C[col], 0, z0, w + frame * 2, h + frame * 2, y, .5)
    weather("L3", -w / 2 - frame, w / 2 + frame, z0, z0 + h + frame * 2, y, random.Random(int(w * 100)), 10, base=col)
    rect("L3", C[face], 0, z0 + frame, w, h, y - .05, .1, mat=toon(C[face], "L3", shade=False, grad=.06, noise=.03))
    anchor("focal", 0, z0 + frame + h / 2, w, h, y - .06)


def soundboard(rng):
    mid_ruins(rng, "columns")
    stage_base(rng, 10.2)
    tablet(7.4, 3.5, 0.95)
    for side in (-1, 1):
        greek_column("L3", side * 4.6, SLOTS["L3"] - .5, 4.6, .28, order="ionic", rng=rng)
        lantern(side * 4.6, 4.88, SLOTS["L3"] - .9)
    poly_prop("L3", "antique_ceramic_vase_01", -5.6, .9, SLOTS["L3"] - 1.2, 1.1, "terra")   # props: 2 columns + fire bowls, 1 vase
    near_frame(rng)


def spotify(rng):
    mid_ruins(rng, "arches")
    y = SLOTS["L2"]
    prism("L2", C["stone"], ellipse(0, 6.8, 4.6, 4.6, 40), y + 2, .6)  # moon window disc behind the stage
    prism("L2", C["sky_low"], ellipse(0, 6.8, 3.7, 3.7, 40), y + 1.9, .1, mat=toon(C["sky_low"], "L2", shade=False))
    stage_base(rng, 9.0)
    tablet(6.6, 3.1, 1.05)
    rect("L3", C["stone2"], 0, .3, 5.6, .45, SLOTS["L3"] - 1.0, .3)  # volume ledge below the screen
    anchor("volume", 0, .52, 5.2, .32, SLOTS["L3"] - 1.05)
    halo(0, SLOTS["L3"] - .2, 2.85, 3.0, "#ffffff", .7, rx=4.9)  # backlight, white: the app tints it with the cover colour
    hang("L3", -3.9, 1.2, 4.6, .5, SLOTS["L3"] - .9, rng, 5)
    near_frame(rng)


def clock(rng):
    mid_ruins(rng, "columns")
    y = SLOTS["L2"]
    for k in range(4): greek_column("L2", -4.5 + k * 3, y + 3, 9.5, .6, broken=0, rng=rng)   # temple front behind the clock
    entablature("L2", -5.6, 5.6, 9.5, y + 2.6, 1.8)
    stage_base(rng, 6.4)
    rect("L3", C["stone"], 0, .9, 1.4, .8, SLOTS["L3"] - .6, .6)
    prism("L3", C["stone"], ellipse(0, 2.95, 1.75, 1.75, 48), SLOTS["L3"] - .5, .5)
    prism("L3", C["dark"], ellipse(0, 2.95, 1.5, 1.5, 48), SLOTS["L3"] - .56, .05, mat=toon(C["dark"], "L3", shade=False, grad=0, noise=.02))
    anchor("focal", 0, 2.95, 3.0, 3.0, SLOTS["L3"] - .6)
    for side in (-1, 1): brazier(side * 2.6, .9, SLOTS["L3"] - .9)
    near_frame(rng)


def claude(rng):
    """Statue field: an open dais; the app draws one statue on a pedestal per Claude Code session (a carousel)
    and the walking avatar along the focal rect's bottom edge (the ground line). Nothing in the middle."""
    mid_ruins(rng, "columns")
    y2 = SLOTS["L2"]
    for k in range(5): greek_column("L2", -9 + k * 4.5, y2 + 4, 8.5, .65, order="ionic", broken=(.45 if k == 3 else 0), rng=rng)   # temple porch behind
    entablature("L2", -10.2, 4.5, 8.5, y2 + 3.6, 1.7)
    stage_base(rng, 12.0)
    y = SLOTS["L3"] - .5
    for side in (-1, 1):   # props: 2 amphorae, 2 braziers; the middle stays empty for the statues
        amphora("L3", side * 5.6, .9, y - .8, .7)
        brazier(side * 6.5, .9, y - .6)
    anchor("focal", 0, .9 + 2.0, 11.0, 4.0, y)   # bottom edge = dais top = the ground line
    halo(0, y + .6, 2.6, 3.4, "#ffffff", .22, rx=5.2)  # backlight, white: the app tints it by the focused session's state
    near_frame(rng)


def launcher(rng):
    """Carousel of gateways: the stage is a long terrace; the app draws one gateway sprite per entry on it (anchor 'focal')."""
    mid_ruins(rng, "columns")
    stage_base(rng, 11.0)
    y = SLOTS["L3"] - .5
    rect("L3", C["stone2"], 0, .9, 10.4, .3, y, .6)   # terrace lip the gateways stand on
    for side in (-1, 1):
        rect("L3", C["stone"], side * 5.6, .9, .5, 3.9, y - .1, .5)
        lantern(side * 5.6, 4.85, y - .5)
    hang("L3", -5.6, 5.6, 4.9, .7, y - .6, rng, 10)
    anchor("focal", 0, 2.75, 10.0, 3.5, y)
    near_frame(rng)


def league(rng):
    mid_ruins(rng, "columns")
    y2 = SLOTS["L2"]
    for side in (-1, 1): rect("L2", C["terra"], side * 5.5, 3, 1.4, 4.5, y2 - 1, .05)  # terracotta banners
    stage_base(rng, 8.0)
    y = SLOTS["L3"] - .5
    arch("L3", C["stone"], 0, y + .2, 6.4, 5.1, .75, .7)
    rect("L3", C["gold"], 0, 4.55, 1.2, .45, y - .2, .1)
    rect("L3", C["dark"], 0, .9, 4.9, 3.0, y + .5, .05, mat=toon(C["dark"], "L3", shade=False, grad=.1, noise=.02))
    anchor("focal", 0, 2.4, 4.6, 2.8, y)
    for side in (-1, 1): rect("L3", C["terra"], side * 2.1, 2.0, .7, 2.1, y - .5, .04); lantern(side * 3.6, 1.0, y - .6)
    rays(-6, 8, y - 2, strength=.035)
    near_frame(rng)


def garage(rng):
    mid_ruins(rng, "arches")
    y2 = SLOTS["L2"]
    prism("L2", C["wood_dk"], [(5, 0), (12, 0), (12, 4.5), (8.5, 6.5), (5, 4.5)], y2 - 1.5, 2)  # workshop shed
    stage_base(rng, 9.6, col="stone2")
    y = SLOTS["L3"] - .5
    for x in (-4.4, 2.0): rect("L3", C["wood_dk"], x, .9, .25, 4.4, y + .1, .25)   # notice board on posts (off-centre left: secondaries right)
    rect("L3", C["wood"], -1.2, 1.2, 6.8, 3.75, y, .2)
    rect("L3", "#9c7a52", -1.2, 1.4, 6.4, 3.35, y - .03, .05, mat=toon("#9c7a52", "L3", shade=False))
    anchor("board", -1.2, 3.075, 6.3, 3.25, y - .04)
    # secondary objects (small, right of the board)
    xs = 3.25
    rect("L3", C["wood"], xs, .9, 1.0, .8, y - .3, .6)                         # crate (pair box)
    anchor("pair", xs, 1.3, .7, .6, y - .35)
    rect("L3", C["dark"], xs, 1.75, .95, .6, y - .2, .1); anchor("monitor", xs, 2.05, .85, .5, y - .25)   # small screen on the crate
    rect("L3", C["paper"], xs - .1, 3.0, .55, .7, y - .1, .05); anchor("guide", xs - .1, 3.35, .55, .7, y - .15)   # clipboard on a post
    rect("L3", C["wood_dk"], xs - .1, 2.4, .1, 1.7, y + .05, .1)
    rect("L3", "#e8e9ec", 4.35, 3.52, 1.0, .3, y - .1, .05); anchor("plate", 4.35, 3.67, 1.0, .3, y - .15)
    prism("L3", C["dark"], ellipse(4.35, 3.1, .17, .17, 20), y - .1, .1); anchor("check", 4.35, 3.1, .36, .36, y - .15)
    rect("L3", C["gold"], 4.35, 1.85, .55, .55, y - .1, .12)                     # e-stop box; the app draws the red cap (it moves)
    anchor("forget", 4.35, 2.125, .45, .45, y - .3)
    lantern(-4.4, 5.35, y - .5)
    near_frame(rng, right=False)


SCENES = {"soundboard": soundboard, "spotify": spotify, "clock": clock, "claude": claude,
          "launcher": launcher, "league": league, "garage": garage}


# ---------------- render ----------------
def camera(sc):
    cd = bpy.data.cameras.new("cam"); cd.type = "ORTHO"; cd.sensor_fit = "HORIZONTAL"; cd.clip_end = 1000
    cam = bpy.data.objects.new("cam", cd); sc.collection.objects.link(cam)
    cam.location = (0, 0, CAM_Z); cam.rotation_euler = (math.radians(90), 0, 0)
    sc.camera = cam
    return cam


def frame(sc, cam, f, slot):
    """Same eye, same horizon. Each slot is shot orthographically with the width the perspective lens would see at the
    slot's distance, so every layer is a flat 2D sheet (no side faces) at the right size. f = overscan (wider, same centre)."""
    cam.data.ortho_scale = 2 * fw(slot if slot in SLOTS else "L3") * f; cam.data.shift_y = SHIFT_Y / f
    sc.render.resolution_x = int(W * f * SCALE); sc.render.resolution_y = int(H * SCALE); sc.render.resolution_percentage = 100
    bpy.context.view_layer.update()


def anchors(sc, cam):
    frame(sc, cam, 1.0, "L3")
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
        frame(sc, cam, f, slot)
        sc.render.filepath = f"{OUT}/kit_{name}_{slot}." + ("png" if PREVIEW else "webp")
        bpy.ops.render.render(write_still=True)
        meta[slot] = {"overscan": f, "additive": additive}
    return meta


def gateway_sprite():
    """One gateway (stone arch + dark opening + a vine), its own sprite: the launcher carousel draws one per entry."""
    sc = new_scene(); cam = camera(sc); rng = random.Random(5); y = SLOTS["L3"]
    arch("L3", C["stone"], 0, y, 2.0, 3.0, .3, .4)
    prism("L3", C["dark"], [(.7, 0)] + ellipse(0, 2.3, .7, .7, 16, 0, 180) + [(-.7, 0)], y + .2, .05, mat=toon(C["dark"], "L3", shade=False))
    rect("L3", C["stone2"], 0, -.25, 2.4, .25, y - .1, .5)
    hang("L3", -1.0, 1.0, 3.05, .35, y - .2, rng, 5)
    anchor("opening", 0, 1.15, 1.2, 1.6, y)
    cam.location = (0, 0, 1.4); cam.data.ortho_scale = 3.0; cam.data.shift_y = 0
    sc.render.resolution_x = sc.render.resolution_y = int(360 * SCALE); sc.render.film_transparent = True
    sc.render.image_settings.file_format = "PNG" if PREVIEW else "WEBP"; sc.render.image_settings.color_mode = "RGBA"
    if not PREVIEW: sc.render.image_settings.quality = 82
    bpy.context.view_layer.update()
    o = next(o for o in sc.objects if o.get("anchor") == "opening")
    pts = [world_to_camera_view(sc, cam, o.matrix_world @ v.co) for v in o.data.vertices]
    sc.render.filepath = f"{OUT}/kit_gateway." + ("png" if PREVIEW else "webp"); bpy.ops.render.render(write_still=True)
    return {"size": [360, 360], "anchors": {"opening": [round(min(p.x for p in pts), 4), round(1 - max(p.y for p in pts), 4),
                                                         round(max(p.x for p in pts), 4), round(1 - min(p.y for p in pts), 4)]}}


path = f"{OUT}/kit.json"
allm = json.load(open(path)) if os.path.exists(path) else {}
allm["constants"] = {"frame": [W, H], "camZ": CAM_Z, "shiftY": SHIFT_Y, "slots": SLOTS, "pageSlots": PAGE_SLOTS, "worldSlots": WORLD_SLOTS,
                     "globalPan": GLOBAL_PAN, "pageLag": PAGE_LAG, "pages": PAGES, "haze": HAZE, "focal": FOCAL, "horizon": 0.5 + SHIFT_Y * 2}
allm["scenes"] = {k: v for k, v in allm.get("scenes", {}).items() if k in SCENES}   # dropped pages leave no stale entries
allm.setdefault("sprites", {})
if not ONLY or "world" in ONLY:
    sc = new_scene(); cam = camera(sc); world()
    allm["world"] = render_layers(sc, cam, "world", [(s_, 1 + GLOBAL_PAN[s_] * (PAGES - 1)) for s_ in WORLD_SLOTS])
if not ONLY or "gateway" in ONLY:
    allm["sprites"]["gateway"] = gateway_sprite()
OVERSCAN = {"L2": 1 + abs(PAGE_LAG["L2"]) * 2, "L3": 1.0, "L4": 1 + PAGE_LAG["L4"] * 2, "light": 1.0}
for n, build in SCENES.items():
    if ONLY and n not in ONLY: continue
    sc = new_scene(); cam = camera(sc); build(random.Random(sum(map(ord, n))))
    bad = {o.get("slot") for o in sc.objects if "slot" in o} - set(PAGE_SLOTS)
    assert not bad, f"{n}: art outside the page slots {bad}: merge it into one of {PAGE_SLOTS}"
    for o in sc.objects:   # one shared focal scale: stages, their lights and anchors grow about the ground centre
        if o.get("slot") in ("L3", "light") or "anchor" in o:
            o.location = (o.location.x * FOCAL, o.location.y, o.location.z * FOCAL); o.scale = (o.scale.x * FOCAL, o.scale.y, o.scale.z * FOCAL)
    m = render_layers(sc, cam, n, [(s_, OVERSCAN[s_]) for s_ in PAGE_SLOTS])
    allm["scenes"][n] = {"layers": m, "anchors": anchors(sc, cam)}
for n, v in allm["scenes"].items():
    assert list(v["layers"]) == PAGE_SLOTS, f"{n}: layers {list(v['layers'])} != {PAGE_SLOTS}"
json.dump(allm, open(path, "w"), indent=1)
print("DONE", OUT)
