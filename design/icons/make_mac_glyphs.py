"""Export battery-sync's device and data-path glyphs for the Mac app and its widgets, from the phone's own drawables.

    uv run --python 3.12 python design/icons/make_mac_glyphs.py [--drawables <dir>]

Reads the VectorDrawables the phone ships (phone/src/main/res/drawable/ic_bs_*.xml, made by make_android_drawables.py from
design/icons/material-symbols-rounded and design/icons/aosp, and the ic_src_* data-path glyphs), so the Mac draws exactly the
phone's art. Every path is resolved here (relative commands, arcs to cubic Béziers, group translate/scale, the viewport) into
absolute move / line / quad / cubic / close operations in a unit square, written to
mac/Sources/BatterySyncWidgetData/BSGlyphData.swift (Foundation only: the app, the widget extension and the tests compile it).
Run it again after changing an icon for the phone. Licences: Material Symbols and AOSP icons are Apache 2.0.
"""
from __future__ import annotations

import math
import re
import xml.etree.ElementTree as ET
from pathlib import Path

import sys

ROOT = Path(__file__).resolve().parents[2]
DRAWABLES = ROOT / "phone/src/main/res/drawable"
if "--drawables" in sys.argv:  # another checkout's drawables (e.g. the phone branch that adds new icons before it is merged)
    DRAWABLES = Path(sys.argv[sys.argv.index("--drawables") + 1]).resolve()
DOC = ROOT / "docs/mac-companion.md"
OUT = ROOT / "mac/Sources/BatterySyncWidgetData/BSGlyphData.swift"
A = "{http://schemas.android.com/apk/res/android}"

# Swift case name -> phone drawable. Device glyphs as the phone's DeviceKind icons, data-path glyphs as its legend.
GLYPHS = {
    "phone": "ic_bs_phone", "watch": "ic_bs_watch", "buds": "ic_bs_buds", "budLeft": "ic_bs_budl", "budRight": "ic_bs_budr",
    "budCase": "ic_bs_case", "headphones": "ic_bs_headphones", "speaker": "ic_bs_speaker", "car": "ic_bs_car",
    "controller": "ic_bs_controller", "stylus": "ic_bs_stylus", "keyboard": "ic_bs_keyboard", "bluetooth": "ic_bs_bluetooth",
    "laptop": "ic_bs_laptop", "home": "ic_bs_home", "mouse": "ic_bs_mouse", "key": "ic_bs_key", "apps": "ic_bs_apps", "bolt": "ic_bs_bolt", "plug": "ic_bs_full", "offline": "ic_bs_offline", "low": "ic_bs_low",
    "srcBluetooth": "ic_src_bluetooth", "srcDesktop": "ic_src_desktop", "srcHome": "ic_src_home", "srcLaptop": "ic_src_laptop",
    "srcPhone": "ic_src_phone", "srcSync": "ic_src_sync", "srcWatch": "ic_src_watch",
}

# The picked-icon keys of the wire format (docs/mac-companion.md, "Picked icon"): the phone sends one of these as `icon`. Every key
# whose drawable exists becomes a glyph, so a new key in the doc plus its ic_bs_<key>.xml is picked up by running this script again.
# The glyph's case name is the key, except where it is already taken by the kind glyphs above.
KEY_ALIASES = {"earbuds": ("buds", "ic_bs_buds")}
FALLBACK_KEYS = ["earbuds", "headphones", "speaker", "controller", "keyboard", "mouse", "trackpad", "stylus", "phone", "tablet", "watch",
                 "laptop", "desktop", "car", "doorbell", "camera", "lock", "thermostat", "sensor", "light", "home", "bluetooth"]


def wire_keys() -> list[str]:
    m = re.search(r"catalog keys:\s*((?:`[a-z_]+`[,. ]*)+)", DOC.read_text()) if DOC.exists() else None
    return re.findall(r"`([a-z_]+)`", m.group(1)) if m else FALLBACK_KEYS


for key in wire_keys():
    case, drawable = KEY_ALIASES.get(key, (key, f"ic_bs_{key}"))
    if case in GLYPHS:
        continue
    if (DRAWABLES / f"{drawable}.xml").exists():
        GLYPHS[case] = drawable
    else:
        print(f"note: no drawable {drawable}.xml for the picked icon '{key}' yet; it draws the kind's icon until the art lands", file=sys.stderr)

TOKEN = re.compile(r"[A-Za-z]|[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?")


def arc_to_cubics(x1, y1, rx, ry, phi, large, sweep, x2, y2):
    """SVG elliptical arc (endpoint form) as cubic Béziers: [(c1x, c1y, c2x, c2y, x, y), ...] (SVG spec F.6)."""
    if rx == 0 or ry == 0 or (x1 == x2 and y1 == y2):
        return [(x1, y1, x2, y2, x2, y2)]
    rx, ry = abs(rx), abs(ry)
    cp, sp = math.cos(math.radians(phi)), math.sin(math.radians(phi))
    dx, dy = (x1 - x2) / 2, (y1 - y2) / 2
    x1p, y1p = cp * dx + sp * dy, -sp * dx + cp * dy
    lam = x1p ** 2 / rx ** 2 + y1p ** 2 / ry ** 2
    if lam > 1:
        rx, ry = rx * math.sqrt(lam), ry * math.sqrt(lam)
    num = rx ** 2 * ry ** 2 - rx ** 2 * y1p ** 2 - ry ** 2 * x1p ** 2
    den = rx ** 2 * y1p ** 2 + ry ** 2 * x1p ** 2
    co = math.sqrt(max(0.0, num / den)) * (-1 if large == sweep else 1)
    cxp, cyp = co * rx * y1p / ry, -co * ry * x1p / rx
    cx, cy = cp * cxp - sp * cyp + (x1 + x2) / 2, sp * cxp + cp * cyp + (y1 + y2) / 2

    def ang(ux, uy, vx, vy):
        a = math.atan2(ux * vy - uy * vx, ux * vx + uy * vy)
        return a

    t1 = ang(1, 0, (x1p - cxp) / rx, (y1p - cyp) / ry)
    dt = ang((x1p - cxp) / rx, (y1p - cyp) / ry, (-x1p - cxp) / rx, (-y1p - cyp) / ry)
    if not sweep and dt > 0:
        dt -= 2 * math.pi
    elif sweep and dt < 0:
        dt += 2 * math.pi
    n = max(1, math.ceil(abs(dt) / (math.pi / 2)))
    d = dt / n
    k = 4 / 3 * math.tan(d / 4)
    out = []
    for i in range(n):
        a1, a2 = t1 + i * d, t1 + (i + 1) * d

        def pt(a, r=1.0):
            ex, ey = rx * math.cos(a), ry * math.sin(a)
            return cp * ex - sp * ey + cx, sp * ex + cp * ey + cy

        p1, p2 = pt(a1), pt(a2)
        d1 = (-rx * math.sin(a1), ry * math.cos(a1))
        d2 = (-rx * math.sin(a2), ry * math.cos(a2))
        c1 = (p1[0] + k * (cp * d1[0] - sp * d1[1]), p1[1] + k * (sp * d1[0] + cp * d1[1]))
        c2 = (p2[0] - k * (cp * d2[0] - sp * d2[1]), p2[1] - k * (sp * d2[0] + cp * d2[1]))
        out.append((c1[0], c1[1], c2[0], c2[1], p2[0], p2[1]))
    return out


def parse_path(d: str):
    """SVG / VectorDrawable path data -> absolute ops: ("M", x, y) ("L", x, y) ("Q", cx, cy, x, y) ("C", ...) ("Z",)."""
    toks = TOKEN.findall(d)
    i, cmd = 0, None
    x = y = sx = sy = 0.0
    last_c = last_q = None
    ops = []

    def num():
        nonlocal i
        v = float(toks[i]); i += 1
        return v

    while i < len(toks):
        if toks[i].isalpha():
            cmd = toks[i]; i += 1
            if cmd in "Zz":
                ops.append(("Z",)); x, y = sx, sy; last_c = last_q = None
                continue
        rel = cmd.islower()
        c = cmd.upper()
        ox, oy = (x, y) if rel else (0.0, 0.0)
        if c == "M":
            x, y = ox + num(), oy + num(); sx, sy = x, y; ops.append(("M", x, y)); cmd = "l" if rel else "L"; last_c = last_q = None
        elif c == "L":
            x, y = ox + num(), oy + num(); ops.append(("L", x, y)); last_c = last_q = None
        elif c == "H":
            x = (x if rel else 0.0) + num(); ops.append(("L", x, y)); last_c = last_q = None
        elif c == "V":
            y = (y if rel else 0.0) + num(); ops.append(("L", x, y)); last_c = last_q = None
        elif c == "C":
            c1 = (ox + num(), oy + num()); c2 = (ox + num(), oy + num()); x, y = ox + num(), oy + num()
            ops.append(("C", *c1, *c2, x, y)); last_c, last_q = c2, None
        elif c == "S":
            c1 = (2 * x - last_c[0], 2 * y - last_c[1]) if last_c else (x, y)
            c2 = (ox + num(), oy + num()); x, y = ox + num(), oy + num()
            ops.append(("C", *c1, *c2, x, y)); last_c, last_q = c2, None
        elif c == "Q":
            q = (ox + num(), oy + num()); x, y = ox + num(), oy + num()
            ops.append(("Q", *q, x, y)); last_q, last_c = q, None
        elif c == "T":
            q = (2 * x - last_q[0], 2 * y - last_q[1]) if last_q else (x, y)
            x, y = ox + num(), oy + num()
            ops.append(("Q", *q, x, y)); last_q, last_c = q, None
        elif c == "A":
            rx, ry, phi, large, sweep = num(), num(), num(), num(), num()
            nx, ny = ox + num(), oy + num()
            for seg in arc_to_cubics(x, y, rx, ry, phi, int(large), int(sweep), nx, ny):
                ops.append(("C", *seg))
            x, y = nx, ny; last_c = last_q = None
        else:
            raise ValueError(f"unsupported path command {cmd}")
    return ops


def glyph(name: str):
    root = ET.parse(DRAWABLES / f"{name}.xml").getroot()
    vw, vh = float(root.get(A + "viewportWidth")), float(root.get(A + "viewportHeight"))
    s = max(vw, vh)
    out = []

    def walk(node, tx, ty, kx, ky):
        for ch in node:
            if ch.tag == "group":
                for bad in ("rotation", "pivotX", "pivotY"):
                    if ch.get(A + bad) not in (None, "0", "0.0"):
                        raise ValueError(f"{name}: group {bad} is not supported")
                gtx, gty = float(ch.get(A + "translateX", 0)), float(ch.get(A + "translateY", 0))
                gkx, gky = float(ch.get(A + "scaleX", 1)), float(ch.get(A + "scaleY", 1))
                # child point p -> (p * gk + gt) in the parent's space, then the parent's own transform
                walk(ch, tx + kx * gtx, ty + ky * gty, kx * gkx, ky * gky)
            elif ch.tag == "path":
                ops = parse_path(ch.get(A + "pathData"))
                even = ch.get(A + "fillType") == "evenOdd"
                flat = []
                for op in ops:
                    code = {"M": 0, "L": 1, "Q": 2, "C": 3, "Z": 4}[op[0]]
                    pts = op[1:]
                    flat.append(code)
                    for j in range(0, len(pts), 2):
                        px, py = (pts[j] * kx + tx) / s, (pts[j + 1] * ky + ty) / s
                        flat.extend((round(px, 5), round(py, 5)))
                out.append((even, flat))

    walk(root, (s - vw) / 2, (s - vh) / 2, 1.0, 1.0)
    return out


def fmt(v):
    return str(int(v)) if float(v).is_integer() else f"{v:.5f}".rstrip("0")


lines = [
    "// Generated by design/icons/make_mac_glyphs.py from the phone's drawables (phone/src/main/res/drawable). Do not edit.",
    "// Material Symbols Rounded and AOSP icons, Apache 2.0.",
    "",
    "/// battery-sync's own glyphs, the same art as the phone app (ic_bs_* device icons, ic_src_* data-path glyphs).",
    "public enum BSGlyph: String, CaseIterable, Sendable {",
    "    case " + ", ".join(GLYPHS) + "",
    "",
    "    /// Paths in a unit square (y down): ops 0 move(x y), 1 line(x y), 2 quad(cx cy x y), 3 cubic(c1x c1y c2x c2y x y), 4 close.",
    "    public var paths: [BSGlyphPath] {",
    "        switch self {",
]
for case, drawable in GLYPHS.items():
    paths = glyph(drawable)
    body = ", ".join(f"BSGlyphPath(evenOdd: {'true' if e else 'false'}, ops: [{', '.join(fmt(v) for v in ops)}])" for e, ops in paths)
    lines.append(f"        case .{case}: return [{body}]  // {drawable}")
lines += ["        }", "    }", "}", "",
          "public struct BSGlyphPath: Sendable {",
          "    public let evenOdd: Bool",
          "    public let ops: [Double]",
          "}", ""]
OUT.write_text("\n".join(lines))
print(f"wrote {OUT.relative_to(ROOT)}: {len(GLYPHS)} glyphs")
