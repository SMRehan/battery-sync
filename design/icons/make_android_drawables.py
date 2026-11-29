"""Export every battery-sync icon as an Android VectorDrawable (res/drawable XML) into design/icons/android/.

    uv run --python 3.12 python design/icons/make_android_drawables.py

Names: ic_bs_<key>.xml, keys as in design/canvas/build/common.py (MS_NAME / AOSP). Tinted with ?attr/colorControlNormal;
set the real colour with ImageView tint / Compose `tint`. AOSP icons are copied as-is (Apache 2.0, keep the header).
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "design/canvas/build"))
from common import AOSP, AOSP_DIR, MS_DIR, MS_NAME  # noqa: E402

OUT = ROOT / "design/icons/android"
OUT.mkdir(parents=True, exist_ok=True)


def from_material(key: str, name: str) -> str:
    svg = (MS_DIR / f"{name}.svg").read_text()
    paths = re.findall(r'<path d="([^"]+)"', svg)
    body = "".join(f'\n        <path android:fillColor="@android:color/white" android:pathData="{d}"/>' for d in paths)
    # Material SVGs use viewBox 0 -960 960 960; VectorDrawable needs a 0-origin viewport, so shift down by 960.
    return ('<?xml version="1.0" encoding="utf-8"?>\n<!-- Material Symbols Rounded "' + name + '", Apache 2.0 -->\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp"\n'
            '    android:viewportWidth="960" android:viewportHeight="960" android:tint="?attr/colorControlNormal">\n'
            f'    <group android:translateY="960">{body}\n    </group>\n</vector>\n')


def from_svg(svg_path: Path, note: str) -> str:
    svg = svg_path.read_text()
    vb = [float(x) for x in re.search(r'viewBox="([^"]+)"', svg).group(1).split()]
    out = []
    for g in re.finditer(r'<g transform="translate\(([-\d.]+) ([-\d.]+)\) scale\(([-\d.]+)(?: ([-\d.]+))?\)">(.*?)</g>', svg, re.S):
        tx, ty, sx, sy, inner = g.group(1), g.group(2), g.group(3), g.group(4) or g.group(3), g.group(5)
        ps = "".join(f'\n            <path android:fillColor="@android:color/white" android:pathData="{d}"/>' for d in re.findall(r'd="([^"]+)"', inner))
        out.append(f'\n    <group android:translateX="{tx}" android:translateY="{ty}" android:scaleX="{sx}" android:scaleY="{sy}">{ps}\n    </group>')
    if not out:
        for m in re.finditer(r'<path ([^>]*)/>', svg):
            d = re.search(r'd="([^"]+)"', m.group(1)).group(1)
            ft = ' android:fillType="evenOdd"' if 'evenodd' in m.group(1) else ""
            out.append(f'\n    <path android:fillColor="@android:color/white"{ft} android:pathData="{d}"/>')
    return ('<?xml version="1.0" encoding="utf-8"?>\n<!-- ' + note + ' -->\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp"\n'
            f'    android:viewportWidth="{vb[2]:g}" android:viewportHeight="{vb[3]:g}" android:tint="?attr/colorControlNormal">'
            + "".join(out) + "\n</vector>\n")


made = []
for key, name in MS_NAME.items():
    if key in AOSP:
        continue
    (OUT / f"ic_bs_{key.lower()}.xml").write_text(from_material(key, name))
    made.append(key)
for key, f in AOSP.items():
    src = AOSP_DIR / f"{f}.xml"
    if src.exists():  # original AOSP drawable: copy verbatim (licence header included)
        (OUT / f"ic_bs_{key.lower()}.xml").write_text(src.read_text())
    else:
        note = "Derived from AOSP ic_bt_untethered_earbuds, Apache 2.0" if "derived" in f else "battery-sync drawing"
        (OUT / f"ic_bs_{key.lower()}.xml").write_text(from_svg(AOSP_DIR / f"{f}.svg", note))
    made.append(key)
print(f"{len(made)} drawables in {OUT}")
