"""LUT helpers for x100 (run with tools/.venv/bin/python).

  derive  OUT.cube --provia P.cube --target T.cube   Build a "Provia -> target" LUT that works on normal (non-linear)
                                                     photos, from two LUTs that expect linear-contrast input:
                                                     out = target(provia^-1(x)). Same idea as abpy's Provia->Classic Neg.
  sheet   OUT.jpg --images a.jpg ... --luts x.cube ... [--refs real_fuji.jpg ...]
                                                     Contact sheet: one row per test image, original + each LUT.
                                                     Optional top row of real Fuji JPEGs for reference.
  check                                              Self-check: our derive() reproduces abpy's shipped
                                                     Provia->Classic Neg LUT from its two linear LUTs.
"""
import argparse
import sys
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFont, ImageOps
from scipy.interpolate import LinearNDInterpolator, NearestNDInterpolator, RegularGridInterpolator

TILE = 420


def read_cube(path):
    size, rows = 0, []
    for line in Path(path).read_text().splitlines():
        line = line.strip()
        if line.startswith("LUT_3D_SIZE"):
            size = int(line.split()[1])
        elif line and (line[0].isdigit() or line[0] in "-."):
            rows.append([float(v) for v in line.split()[:3]])
    lut = np.asarray(rows, dtype=np.float32)
    assert size and len(lut) == size ** 3, f"{path}: bad cube"
    return lut.reshape(size, size, size, 3)  # [b, g, r] -> rgb (red fastest in the file)


def write_cube(path, lut, title):
    n = lut.shape[0]
    with open(path, "w") as f:
        f.write(f'TITLE "{title}"\nLUT_3D_SIZE {n}\n')
        for r, g, b in lut.reshape(-1, 3):
            f.write(f"{r:.6f} {g:.6f} {b:.6f}\n")


def apply(lut, rgb):
    """rgb float [..., 3] in 0..1 -> graded, trilinear like the GPU."""
    n = lut.shape[0]
    x = np.linspace(0, 1, n)
    f = RegularGridInterpolator((x, x, x), lut)
    return f(np.clip(rgb[..., ::-1], 0, 1).reshape(-1, 3)).reshape(rgb.shape)  # query in (b, g, r)


def derive(provia, target, n=33):
    pts = provia.reshape(-1, 3)  # provia outputs (rgb)
    vals = target.reshape(-1, 3)  # target outputs for the same linear inputs
    lin = LinearNDInterpolator(pts, vals)
    x = np.linspace(0, 1, n)
    b, g, r = np.meshgrid(x, x, x, indexing="ij")
    q = np.stack([r, g, b], -1).reshape(-1, 3)
    out = lin(q)
    holes = np.isnan(out[:, 0])  # colours Provia never produces: borrow the nearest known one
    out[holes] = NearestNDInterpolator(pts, vals)(q[holes])
    return np.clip(out, 0, 1).reshape(n, n, n, 3)


def load_tile(path):
    im = ImageOps.exif_transpose(Image.open(path)).convert("RGB")
    im.thumbnail((TILE, TILE))
    return np.asarray(im, dtype=np.float32) / 255


def label(arr, text):
    im = Image.fromarray((np.clip(arr, 0, 1) * 255).astype(np.uint8))
    d = ImageDraw.Draw(im)
    font = ImageFont.load_default(size=16)
    d.rectangle([0, 0, im.width, 24], fill=(0, 0, 0))
    d.text((6, 3), text, fill=(255, 179, 0), font=font)
    return im


def sheet(out, images, luts, refs):
    cols = ["original"] + [Path(p).stem for p in luts]
    tables = [read_cube(p) for p in luts]
    rows = []
    if refs:
        rows.append([label(load_tile(p), f"REAL FUJI {Path(p).name}") for p in refs])
    for p in images:
        src = load_tile(p)
        rows.append([label(src, "original")] + [label(apply(t, src), c) for t, c in zip(tables, cols[1:])])
    w = max(len(r) for r in rows) * TILE
    h = sum(max(t.height for t in r) for r in rows)
    canvas = Image.new("RGB", (w, h), (20, 20, 20))
    y = 0
    for r in rows:
        for i, t in enumerate(r):
            canvas.paste(t, (i * TILE, y))
        y += max(t.height for t in r)
    canvas.save(out, quality=88)
    print(f"-> {out} ({w}x{h})")


def check():
    root = Path(__file__).parent / "candidates/FujifilmCameraProfiles"
    ours = derive(read_cube(root / "cube lut/provia_sRGB.cube"), read_cube(root / "cube lut/classic neg_sRGB.cube"), n=32)
    theirs = read_cube(root / "provia conversion luts/Provia to Classic Neg sRGB.cube")
    err = np.abs(ours - theirs)
    print(f"derive vs abpy Provia->Classic Neg: mean {err.mean():.4f}, p99 {np.percentile(err, 99):.4f}")
    assert err.mean() < 0.02, "derive() does not reproduce the reference conversion LUT"


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    d = sub.add_parser("derive")
    d.add_argument("out")
    d.add_argument("--provia", required=True)
    d.add_argument("--target", required=True)
    s = sub.add_parser("sheet")
    s.add_argument("out")
    s.add_argument("--images", nargs="+", required=True)
    s.add_argument("--luts", nargs="+", required=True)
    s.add_argument("--refs", nargs="*", default=[])
    sub.add_parser("check")
    a = ap.parse_args()
    if a.cmd == "derive":
        write_cube(a.out, derive(read_cube(a.provia), read_cube(a.target)), Path(a.out).stem)
        print(f"-> {a.out}")
    elif a.cmd == "sheet":
        sheet(a.out, a.images, a.luts, a.refs)
    else:
        check()
    sys.exit(0)
