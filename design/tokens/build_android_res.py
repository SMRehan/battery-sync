"""Write the per-family colour resources the widgets and the notification read, from tokens.json.

    python3 design/tokens/build_android_res.py

Updates phone/src/main/res/{values,values-night,values-v31,values-night-v31}/{widget,notif}_colors.xml in place:
every `widget_<family>_<role>` / `notif_<family>_<role>` line gets the token value, and missing relayed lines are added.
Families are connection levels (DESIGN.md "Battery families"): self, direct, relayed, plus low and stale.
Every API level holds the fixed blue / purple / teal / red / grey hex values from tokens.json (brand scheme); there is no
Material You mapping for the fills.
"""
from __future__ import annotations

import json
import re
from pathlib import Path

HERE = Path(__file__).parent
RES = HERE.parent.parent / "phone/src/main/res"
T = json.loads((HERE / "tokens.json").read_text())
TONES = T["color"]["batteryToneMap"]["tones"]
SYS = {"self": "system_accent1", "direct": "system_accent3", "relayed": "system_accent2", "stale": "system_neutral2"}
FAMS = ["self", "direct", "relayed", "low", "stale"]
STALE = {"light": {"fill": 80, "track": 95, "chargeFill": 70, "chargeStripe": 80},
         "dark": {"fill": 30, "track": 10, "chargeFill": 20, "chargeStripe": 30}}
# (resource role, token role): widget has sbg/sglyph, notif has content only
WIDGET_ROLES = [("fill", "fill"), ("track", "track"), ("on", "content"), ("sbg", "statusBg"), ("sglyph", "statusGlyph"),
                ("chgfill", "chargeFill"), ("chgstripe", "chargeStripe")]
NOTIF_ROLES = [("fill", "fill"), ("track", "track"), ("content", "content"), ("chgfill", "chargeFill"),
               ("chgstripe", "chargeStripe")]


def tone(theme: str, fam: str, role: str) -> int:
    return STALE[theme][role] if fam == "stale" and role in STALE[theme] else TONES[theme][role]


def value(theme: str, fam: str, role: str, v31: bool) -> str:
    # Fixed on every API level (no Material You for the fills): the v31 files hold the same values.
    h = T["color"]["schemes"]["brand"][theme]["battery"][fam][role]
    return "#FF" + h[1:]


def update(path: Path, prefix: str, roles, theme: str, v31: bool) -> None:
    want = {}
    for fam in FAMS:
        for rr, tr in roles:
            want[f"{prefix}_{fam}_{rr}"] = value(theme, fam, tr, v31)
    if prefix == "notif":  # the history strip's line accent: the self family's line tone
        want["notif_strip_line"] = value(theme, "self", "line", v31)
    text = path.read_text()
    seen = set()

    def sub(m):
        name = m.group(1)
        if name in want:
            seen.add(name)
            hexv = want[name]
            if not v31 and prefix == "notif":
                hexv = "#" + hexv[3:]  # the notification file keeps 6-digit colours
            return f'<color name="{name}">{hexv}</color>'
        return m.group(0)

    text = re.sub(r'<color name="([a-z0-9_]+)">[^<]*</color>', sub, text)
    missing = [n for n in want if n not in seen]
    if missing:
        add = "\n".join(f'    <color name="{n}">{want[n] if v31 or prefix == "widget" else "#" + want[n][3:]}</color>' for n in missing)
        text = text.replace("</resources>", f"{add}\n</resources>")
    path.write_text(text)


for folder, theme, v31 in (("values", "light", False), ("values-night", "dark", False), ("values-v31", "light", True),
                           ("values-night-v31", "dark", True)):
    update(RES / folder / "widget_colors.xml", "widget", WIDGET_ROLES, theme, v31)
    update(RES / folder / "notif_colors.xml", "notif", NOTIF_ROLES, theme, v31)
print("widget_colors.xml, notif_colors.xml written for 4 variants")
