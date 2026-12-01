"""The selectable device icons that are not a DeviceKind: eight hand-drawn glyphs, their watch state variants and the Kotlin lookup.

    uv run --python 3.12 python design/icons/make_custom_device_icons.py

Icon keys the user can pick for a device: the DeviceKind ones (phone, watch, buds, headphones, speaker, car, controller, stylus, bluetooth,
laptop, keyboard, mouse) plus doorbell, camera, thermostat, sensor, light, tablet, trackpad, desktop, lock and home.

Writes, for the 8 new keys (doorbell, camera, thermostat, sensor, light, tablet, trackpad, desktop):
    ic_bs_<key>.xml in phone/src/main/res/drawable, wear/src/main/res/drawable and design/icons/android
and ic_bs_home.xml into the wear drawables (copied from the phone's Material Symbols one; lock already exists there), then
wear/.../complication/IconKeyGlyphs.kt, the lookup of every ic_bs_<key>[_charging|_full|_low] and ic_cs_<key>_{low,crit,chg_b,full_b}.

Run order for a clean regeneration (each script only adds files, nothing existing changes):
    make_custom_device_icons.py   plain glyphs + Kotlin lookup
    make_watch_state_glyphs.py    ic_bs_<key>_{charging,full,low} (watch)
    make_complication_icons.py    ic_cs_<key>_{low,crit,chg_b,full_b} (watch)

Drawing: Material Symbols Rounded look, 960 grid (the Material viewBox, shifted down 960 by a group like the other ic_bs files),
weight 400 = an 80 unit stroke, 80 units of padding around an 800 unit box (the optical size of ic_bs_speaker), rounded joins and caps,
filled outlines (not strokes) so the drawables tint like every other ic_bs_*. Solid contours run clockwise, holes counter-clockwise (nonzero fill).
"""
from __future__ import annotations

import math
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PHONE = ROOT / "phone/src/main/res/drawable"
WEAR = ROOT / "wear/src/main/res/drawable"
DESIGN = ROOT / "design/icons/android"
KT = ROOT / "wear/src/main/java/com/rehansyed/batterysync/wear/complication/IconKeyGlyphs.kt"

NEW_KEYS = ("doorbell", "camera", "thermostat", "sensor", "light", "tablet", "trackpad", "desktop")
# Every selectable icon that is not a DeviceKind (lock and home are Material Symbols, the rest are drawn below).
ALL_KEYS = ("doorbell", "camera", "lock", "thermostat", "sensor", "light", "tablet", "trackpad", "desktop", "home")

W = 80  # stroke weight (400 at 24dp on a 960 grid)


def n(x: float) -> str:
    s = f"{x:.1f}".rstrip("0").rstrip(".")
    return "0" if s in ("-0", "") else s


class P:
    """Absolute-coordinate path builder in screen space (y down, 0..960); emitted with y shifted by -960 (Material's viewBox)."""

    def __init__(self) -> None:
        self.d: list[str] = []

    def _pt(self, x: float, y: float) -> str:
        return f"{n(x)} {n(y - 960)}"

    def m(self, x, y): self.d.append("M" + self._pt(x, y)); return self
    def l(self, x, y): self.d.append("L" + self._pt(x, y)); return self
    def a(self, r, x, y, large=0, sweep=1): self.d.append(f"A{n(r)} {n(r)} 0 {large} {sweep} " + self._pt(x, y)); return self
    def z(self): self.d.append("Z"); return self

    def rrect(self, x0, y0, x1, y1, r, cw=True):
        """Rounded rectangle; clockwise (solid) or counter-clockwise (hole)."""
        r = max(0.0, min(r, (x1 - x0) / 2, (y1 - y0) / 2))
        if r == 0:  # plain rectangle: no zero-radius arcs
            pts = [(x0, y0), (x1, y0), (x1, y1), (x0, y1)]
            pts = pts if cw else [pts[0], pts[3], pts[2], pts[1]]
            self.m(*pts[0])
            for q in pts[1:]:
                self.l(*q)
            return self.z()
        if cw:
            self.m(x0 + r, y0).l(x1 - r, y0).a(r, x1, y0 + r).l(x1, y1 - r).a(r, x1 - r, y1).l(x0 + r, y1).a(r, x0, y1 - r).l(x0, y0 + r).a(r, x0 + r, y0)
        else:
            self.m(x0 + r, y0).a(r, x0, y0 + r, 0, 0).l(x0, y1 - r).a(r, x0 + r, y1, 0, 0).l(x1 - r, y1).a(r, x1, y1 - r, 0, 0).l(x1, y0 + r).a(r, x1 - r, y0, 0, 0)
        return self.z()

    def circle(self, cx, cy, r, cw=True):
        s = 1 if cw else 0
        self.m(cx - r, cy).a(r, cx + r, cy, 0, s).a(r, cx - r, cy, 0, s)
        return self.z()

    def ring(self, cx, cy, r_out, weight=W):
        return self.circle(cx, cy, r_out).circle(cx, cy, r_out - weight, cw=False)

    def frame(self, x0, y0, x1, y1, r, weight=W):
        """Rounded-rectangle outline of the given stroke weight (outer r, inner r - weight)."""
        self.rrect(x0, y0, x1, y1, r)
        return self.rrect(x0 + weight, y0 + weight, x1 - weight, y1 - weight, max(r - weight, 24), cw=False)

    def arc_stroke(self, cx, cy, r, a0, a1, weight=W):
        """Round-capped arc stroke of centre-line radius r from angle a0 to a1 (degrees, 0 = up, clockwise), as one filled outline."""
        ro, ri, rc = r + weight / 2, r - weight / 2, weight / 2

        def pt(rad, ang):
            t = math.radians(ang)
            return cx + rad * math.sin(t), cy - rad * math.cos(t)

        large = 1 if (a1 - a0) > 180 else 0
        self.m(*pt(ro, a0)).a(ro, *pt(ro, a1), large, 1)
        self.a(rc, *pt(ri, a1), 0, 1)  # round cap at the end
        self.a(ri, *pt(ri, a0), large, 0)
        self.a(rc, *pt(ro, a0), 0, 1)  # round cap at the start
        return self.z()

    def pill(self, x0, y0, x1, y1):
        return self.rrect(x0, y0, x1, y1, min(x1 - x0, y1 - y0) / 2)

    def data(self) -> str:
        return "".join(self.d)


def doorbell() -> str:
    # A video doorbell: a tall, narrow plate (about 0.4 as wide as it is tall; the speaker is 0.7), a small camera lens at the top and a
    # round push button below it. Solid lens and button, so it is never read as the speaker's two rings.
    p = P().frame(310, 60, 650, 900, 110, weight=64)   # the plate
    p.circle(480, 290, 52)                             # the camera lens
    p.circle(480, 660, 100)                            # the push button
    return p.data()


def camera() -> str:
    # A wall/desk security camera: body with a lens on a stem and a foot (not a photo camera).
    p = P().frame(120, 160, 840, 560, 130)
    p.circle(630, 360, 80)                          # lens
    p.circle(300, 360, 28)                          # status LED
    p.rrect(440, 540, 520, 700, 0)                  # stem (overlaps the body's bottom edge; nonzero fill merges them)
    p.pill(300, 700, 660, 780)                      # foot
    return p.data()


def thermostat() -> str:
    p = P().ring(480, 480, 400)                     # the round body
    p.arc_stroke(480, 480, 190, -115, 115)          # the temperature arc, open at the bottom
    p.circle(480, 480, 55)                          # the dial centre
    return p.data()


def sensor() -> str:
    p = P().circle(480, 660, 100)                   # the puck
    p.arc_stroke(480, 660, 235, -58, 58)            # two concentric signal arcs
    p.arc_stroke(480, 660, 405, -58, 58)
    return p.data()


def light() -> str:
    # A bulb: glass ring, solid neck, two base bars (the Material "lightbulb" proportions).
    p = P().circle(480, 350, 270).rrect(390, 540, 570, 690, 40)
    p.circle(480, 350, 190, cw=False)               # the glass hole
    p.pill(360, 735, 600, 795)
    p.pill(410, 825, 550, 880)
    return p.data()


def tablet() -> str:
    p = P().frame(170, 80, 790, 880, 110)
    p.pill(380, 670, 580, 730)                      # the home line
    return p.data()


def trackpad() -> str:
    p = P().frame(80, 220, 880, 740, 130)
    p.rrect(160, 520, 800, 580, 0)                  # the divider above the click zones
    p.rrect(450, 560, 510, 660, 0)                  # the split between left and right click
    return p.data()


def desktop() -> str:
    p = P().frame(80, 120, 880, 640, 100)
    p.rrect(440, 620, 520, 770, 0)                  # neck
    p.pill(280, 760, 680, 840)                      # base
    return p.data()


PATHS = {"doorbell": doorbell, "camera": camera, "thermostat": thermostat, "sensor": sensor, "light": light, "tablet": tablet,
         "trackpad": trackpad, "desktop": desktop}

TEMPLATE = ('<?xml version="1.0" encoding="utf-8"?>\n<!-- battery-sync drawing in the Material Symbols Rounded style ({key}); '
            'generated by design/icons/make_custom_device_icons.py, do not edit by hand. -->\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp"\n'
            '    android:viewportWidth="960" android:viewportHeight="960" android:tint="?android:attr/colorControlNormal">\n'
            '    <group android:translateY="960">\n'
            '        <path android:fillColor="@android:color/white" android:pathData="{d}"/>\n'
            '    </group>\n</vector>\n')


def write_kotlin() -> None:
    def table(fmt: str) -> str:
        return "mapOf(" + ", ".join(f'"{k}" to R.drawable.{fmt.format(k=k)}' for k in ALL_KEYS) + ")"

    text = f'''package com.rehansyed.batterysync.wear.complication

import com.rehansyed.batterysync.wear.R

// Generated by design/icons/make_custom_device_icons.py; do not edit by hand.
/** Drawables of the selectable device icons that are not a DeviceKind, by icon key ({", ".join(ALL_KEYS)}). */
internal object IconKeyGlyphs {{
    val plain: Map<String, Int> = {table("ic_bs_{k}")}

    /** ic_bs_<key>_charging / _full / _low: glyph with a badge, for tiles and rings. */
    val charging: Map<String, Int> = {table("ic_bs_{k}_charging")}
    val full: Map<String, Int> = {table("ic_bs_{k}_full")}
    val lowBadge: Map<String, Int> = {table("ic_bs_{k}_low")}

    /** ic_cs_<key>_low / _crit / _chg_b / _full_b: the complication looks. */
    val low: Map<String, Int> = {table("ic_cs_{k}_low")}
    val crit: Map<String, Int> = {table("ic_cs_{k}_crit")}
    val chgB: Map<String, Int> = {table("ic_cs_{k}_chg_b")}
    val fullB: Map<String, Int> = {table("ic_cs_{k}_full_b")}
}}
'''
    KT.write_text(text)


def main() -> None:
    for key in NEW_KEYS:
        text = TEMPLATE.format(key=key, d=PATHS[key]())
        for d in (PHONE, WEAR, DESIGN):
            d.mkdir(parents=True, exist_ok=True)
            (d / f"ic_bs_{key}.xml").write_text(text)
    (WEAR / "ic_bs_home.xml").write_text((PHONE / "ic_bs_home.xml").read_text())  # lock is already in the wear drawables
    write_kotlin()
    print(f"{len(NEW_KEYS)} glyphs x 3 folders, wear ic_bs_home, {KT.name}")


if __name__ == "__main__":
    main()
