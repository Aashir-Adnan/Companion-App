#!/usr/bin/env python3
"""python3 design/build-fonts.py <Cinzel[wght].ttf> <Alegreya[wght].ttf>
-> desktop/ui/fonts/{cinzel,alegreya}.woff2: Latin-1 + UI punctuation, weight axis narrowed.
Uses the system libharfbuzz-subset (ctypes) and woff2_compress; no Python deps."""
import ctypes as C, os, shutil, subprocess, sys, tempfile

hb = C.CDLL("libharfbuzz-subset.so.0")
for n, r in [("hb_blob_create_from_file", C.c_void_p), ("hb_face_create", C.c_void_p), ("hb_subset_input_create_or_fail", C.c_void_p),
             ("hb_subset_input_unicode_set", C.c_void_p), ("hb_subset_or_fail", C.c_void_p), ("hb_face_reference_blob", C.c_void_p),
             ("hb_blob_get_data", C.c_void_p), ("hb_subset_input_set_axis_range", C.c_int)]:
    getattr(hb, n).restype = r
hb.hb_blob_create_from_file.argtypes = [C.c_char_p]
hb.hb_face_create.argtypes = [C.c_void_p, C.c_uint]
hb.hb_subset_input_unicode_set.argtypes = [C.c_void_p]
hb.hb_set_add_range.argtypes = [C.c_void_p, C.c_uint, C.c_uint]
hb.hb_set_add.argtypes = [C.c_void_p, C.c_uint]
hb.hb_subset_or_fail.argtypes = [C.c_void_p, C.c_void_p]
hb.hb_face_reference_blob.argtypes = [C.c_void_p]
hb.hb_blob_get_data.argtypes = [C.c_void_p, C.POINTER(C.c_uint)]
hb.hb_subset_input_set_axis_range.argtypes = [C.c_void_p, C.c_void_p, C.c_uint, C.c_float, C.c_float, C.c_float]

EXTRA = "–—‘’“”…·•▸→←×√"  # every non-Latin-1 char used in strings.js
WGHT = int.from_bytes(b"wght", "big")

def subset(src, dst, lo, hi, dflt):
    face = hb.hb_face_create(hb.hb_blob_create_from_file(src.encode()), 0)
    inp = hb.hb_subset_input_create_or_fail()
    s = hb.hb_subset_input_unicode_set(inp)
    hb.hb_set_add_range(s, 0x20, 0x7E); hb.hb_set_add_range(s, 0xA0, 0xFF)
    for ch in EXTRA: hb.hb_set_add(s, ord(ch))
    assert hb.hb_subset_input_set_axis_range(inp, face, WGHT, lo, hi, dflt), "axis range failed"
    out = hb.hb_subset_or_fail(face, inp); assert out, "subset failed"
    n = C.c_uint(); p = hb.hb_blob_get_data(hb.hb_face_reference_blob(out), C.byref(n))
    with tempfile.TemporaryDirectory() as d:
        ttf = os.path.join(d, "f.ttf"); open(ttf, "wb").write(C.string_at(p, n.value))
        subprocess.run(["woff2_compress", ttf], check=True, capture_output=True)
        shutil.move(os.path.join(d, "f.woff2"), dst)
    print(dst, os.path.getsize(dst), "bytes")

root = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "desktop", "ui", "fonts")
os.makedirs(root, exist_ok=True)
subset(sys.argv[1], os.path.join(root, "cinzel.woff2"), 600, 800, 700)
subset(sys.argv[2], os.path.join(root, "alegreya.woff2"), 400, 700, 400)
