"""Build battery-sync design tokens from seed colours.

    uv run --python 3.12 --with materialyoucolor python -I design/tokens/build_tokens.py

Writes, next to this file:
  tokens.json     every colour role (M3 + battery roles), type, shape, space, motion. Boards and code use only these.
  contrast.json   WCAG ratios for every text/background pair the design uses, per scheme. Fails are listed first.
  compose/        Kotlin sources a Compose theme can be pasted from (Color.kt, Type.kt, Shape.kt, Motion.kt).

Colour model (DESIGN.md "Colour"):
  - On Android 12+ the app uses the wallpaper's dynamic scheme. "brand" is the static fallback (Android 8-11, Play
    screenshots, app icon). "wallBlue" and "wallWarm" are two sample wallpaper schemes so boards can show Material You.
  - Battery roles are tones of a family, by connection level relative to the screen (DESIGN.md "Battery families"):
    self (blue) = primary, direct (purple) = tertiary, relayed (teal) = secondary, error = critical,
    neutral-variant = not connected. On API 31+ each tone maps to an android.R.color.system_* resource.
    Android 8-11, the watch and the Mac use FIXED blue/purple/teal palettes (LEVEL_HUES) instead of the wallpaper's.
"""
from __future__ import annotations

import json
from pathlib import Path

from materialyoucolor.blend.blend import Blend
from materialyoucolor.dynamiccolor.dynamic_scheme import DynamicScheme
from materialyoucolor.dynamiccolor.material_dynamic_colors import MaterialDynamicColors as M
from materialyoucolor.dynamiccolor.variant import Variant
from materialyoucolor.hct import Hct
from materialyoucolor.palettes.tonal_palette import TonalPalette
from materialyoucolor.scheme.scheme_tonal_spot import SchemeTonalSpot

HERE = Path(__file__).parent


def argb(hexs: str) -> int:
    return int("FF" + hexs.lstrip("#"), 16)


def hx(i: int) -> str:
    return "#%06X" % (i & 0xFFFFFF)


# ------------------------------------------------------------------ seeds
SEEDS = {
    # brand: a lime "charge" primary with a cyan tertiary for accessories, so phone and accessory differ in hue AND
    # read as one family. Chosen over teal (sibling dataquartz apps), blue (SaaS default) and violet (assistant palette).
    "brand": {"primary": "#7FA800", "tertiary": "#1F8FA6", "label": "battery-sync fallback"},
    # Sample wallpapers for Material You. wallBlue matches the blue on Rehan's current watch face.
    "wallBlue": {"seed": "#3E6DB5", "label": "Dynamic: blue wallpaper"},
    "wallWarm": {"seed": "#B4613A", "label": "Dynamic: warm wallpaper"},
}
HEAT_SEED = "#E39A00"  # amber, harmonised toward each scheme's primary

ROLES = [
    "primary", "onPrimary", "primaryContainer", "onPrimaryContainer", "inversePrimary",
    "secondary", "onSecondary", "secondaryContainer", "onSecondaryContainer",
    "tertiary", "onTertiary", "tertiaryContainer", "onTertiaryContainer",
    "background", "onBackground", "surface", "onSurface", "surfaceVariant", "onSurfaceVariant", "surfaceTint",
    "inverseSurface", "inverseOnSurface", "error", "onError", "errorContainer", "onErrorContainer",
    "outline", "outlineVariant", "scrim", "surfaceBright", "surfaceDim", "surfaceContainerLowest",
    "surfaceContainerLow", "surfaceContainer", "surfaceContainerHigh", "surfaceContainerHighest",
]


def scheme_for(name: str, dark: bool) -> DynamicScheme:
    s = SEEDS[name]
    if "seed" in s:
        return SchemeTonalSpot(Hct.from_int(argb(s["seed"])), dark, 0.0, spec_version="2021")
    p = Hct.from_int(argb(s["primary"]))
    t = Hct.from_int(argb(s["tertiary"]))
    return DynamicScheme(
        source_color_hct=p, variant=Variant.TONAL_SPOT, contrast_level=0.0, is_dark=dark, spec_version="2021",
        primary_palette=TonalPalette.from_hue_and_chroma(p.hue, 44.0),
        secondary_palette=TonalPalette.from_hue_and_chroma(p.hue, 14.0),
        tertiary_palette=TonalPalette.from_hue_and_chroma(t.hue, 36.0),
        neutral_palette=TonalPalette.from_hue_and_chroma(p.hue, 3.0),
        neutral_variant_palette=TonalPalette.from_hue_and_chroma(p.hue, 7.0),
        error_palette=TonalPalette.from_hue_and_chroma(25.0, 84.0),
    )


def role(s: DynamicScheme, r: str) -> str:
    return hx(getattr(M, r).get_argb(s))


# Battery roles: (family, tone) per theme. Families: primary=phone, tertiary=accessory, error=low, nv=not connected.
# Light follows Pixel's A16 widget tones exactly. Dark lifts the fill to 40 and the track to 20 so the bar reads on
# the dark surface (Pixel's 30/10 is near invisible on surface tone 6); content stays >= 4.5:1 on both.
BATTERY = {
    "light": {"fill": 70, "track": 90, "content": 10, "statusBg": 10, "statusGlyph": 90, "trackOnWidget": 90,
              "chargeFill": 60, "chargeStripe": 70, "line": 40},
    "dark": {"fill": 40, "track": 20, "content": 90, "statusBg": 90, "statusGlyph": 20, "trackOnWidget": 20,
             "chargeFill": 30, "chargeStripe": 40, "line": 80},
}
# Connection levels (viewer-relative). Rehan, 5 Dec 2026: the fills are FIXED blue / purple / teal tonal palettes at
# chroma 36 on every Android version, the watch and the Mac (blue from the default seed). No Material You for the fills:
# dynamic palettes made teal grey-ish on blue wallpapers and blue orange on warm ones. FAMILIES is only the fallback
# mapping for the dynamic schemes' own palettes (low = error, stale = neutral-variant are fixed too).
FAMILIES = {"self": "primary", "direct": "tertiary", "relayed": "secondary", "low": "error", "stale": "neutral_variant"}
LEVEL_FIXED = {"self": ("seed", "#3E6DB5"), "direct": ("hue", 314.0), "relayed": ("hue", 190.0)}
# Not connected is washed out (lighter fill in light, darker in dark) so it stays apart from the low-chroma relayed
# family (system_accent2) on any wallpaper: deltaE76 >= 12 between them (contrast.json).
STALE_TONES = {"light": {"fill": 80, "track": 95, "chargeFill": 70, "chargeStripe": 80},
               "dark": {"fill": 30, "track": 10, "chargeFill": 20, "chargeStripe": 30}}
LEVEL_CHROMA = 36.0
# Watch tiles and rings sit on black: bright tone. Watch rows and the Mac use the dark and light battery roles above.
WEAR_RING_TONE = 80
CHARGING_GREEN = "#6FDD8B"  # watch complication only (existing WearColors.charging)
CRITICAL_RED = "#FF5449"    # watch complication (existing WearColors.critical)
# android.R.color.system_<accent>_<shade>: shade = 1000 - 10*tone (tone 0 -> 1000 ... tone 100 -> 0; tone 99 -> 10, 95 -> 50)
SYSTEM_RES = {"primary": "system_accent1", "tertiary": "system_accent3", "neutral_variant": "system_neutral2",
              "secondary": "system_accent2", "neutral": "system_neutral1", "error": None}


def palette(s: DynamicScheme, fam: str) -> TonalPalette:
    return getattr(s, f"{fam}_palette")


def level_palette(key: str) -> TonalPalette:
    """Fixed palette of a connection level: blue from the default seed's hue, purple and teal at fixed hues."""
    kind, v = LEVEL_FIXED[key]
    if kind == "seed":
        h = Hct.from_int(argb(v)).hue
        return TonalPalette.from_hue_and_chroma(h, LEVEL_CHROMA)
    return TonalPalette.from_hue_and_chroma(v, LEVEL_CHROMA)


def battery_roles(s: DynamicScheme, theme: str, fixed: bool = False) -> dict:
    out = {}
    for key, fam in FAMILIES.items():
        pal = level_palette(key) if fixed and key in LEVEL_FIXED else palette(s, fam)
        if fixed and key == "stale":  # the same blue-grey on every fixed surface, whatever the scheme's own hue
            pal = palette(scheme_for("wallBlue", theme == "dark"), "neutral_variant")
        tones = {**BATTERY[theme], **(STALE_TONES[theme] if key == "stale" else {})}
        out[key] = {k: hx(pal.tone(t)) for k, t in tones.items()}
    return out


def fixed_levels() -> dict:
    """Blue / purple / teal for the watch and the Mac (and Android 8-11): light, dark, and the watch's ring tone."""
    s = scheme_for("wallBlue", False)
    out = {"light": battery_roles(s, "light", True), "dark": battery_roles(scheme_for("wallBlue", True), "dark", True)}
    out["wearRing"] = {k: hx(level_palette(k).tone(WEAR_RING_TONE)) for k in LEVEL_FIXED}
    out["wearRing"]["low"] = hx(palette(s, "error").tone(WEAR_RING_TONE))
    out["wearRing"]["stale"] = hx(palette(s, "neutral_variant").tone(60))
    out["wearTones"] = {k: {str(t): hx(level_palette(k).tone(t)) for t in (10, 20, 30, 40, 60, 70, 80, 90)} for k in LEVEL_FIXED}
    out["charging"] = CHARGING_GREEN
    out["critical"] = CRITICAL_RED
    out["seeds"] = {"self": LEVEL_FIXED["self"][1], "direct": "hue 314, chroma 36", "relayed": "hue 190, chroma 36"}
    return out


def lab(h: str) -> tuple[float, float, float]:
    r, g, b = (int(h[i:i + 2], 16) / 255 for i in (1, 3, 5))
    f = lambda c: c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4
    r, g, b = f(r), f(g), f(b)
    x = (0.4124 * r + 0.3576 * g + 0.1805 * b) / 0.95047
    y = 0.2126 * r + 0.7152 * g + 0.0722 * b
    z = (0.0193 * r + 0.1192 * g + 0.9505 * b) / 1.08883
    g2 = lambda t: t ** (1 / 3) if t > 0.008856 else 7.787 * t + 16 / 116
    fx, fy, fz = g2(x), g2(y), g2(z)
    return 116 * fy - 16, 500 * (fx - fy), 200 * (fy - fz)


def delta_e(a: str, b: str) -> float:
    la, lb = lab(a), lab(b)
    return round(sum((x - y) ** 2 for x, y in zip(la, lb)) ** 0.5, 1)


def heat_roles(s: DynamicScheme, theme: str) -> dict:
    h = Blend.harmonize(argb(HEAT_SEED), argb(role(s, "primary")))
    pal = TonalPalette.from_hue_and_chroma(Hct.from_int(h).hue, 52.0)
    if theme == "light":
        return {"heat": hx(pal.tone(40)), "onHeat": hx(pal.tone(100)), "heatContainer": hx(pal.tone(90)),
                "onHeatContainer": hx(pal.tone(10))}
    return {"heat": hx(pal.tone(80)), "onHeat": hx(pal.tone(20)), "heatContainer": hx(pal.tone(30)),
            "onHeatContainer": hx(pal.tone(90))}


def widget_roles(s: DynamicScheme, theme: str) -> dict:
    sec = palette(s, "secondary")
    return {"background": hx(sec.tone(95 if theme == "light" else 10)),
            "content": hx(sec.tone(10 if theme == "light" else 90)),
            "contentMuted": hx(palette(s, "neutral_variant").tone(30 if theme == "light" else 80))}


def wear_roles(s: DynamicScheme) -> dict:
    """Wear Material 3 is dark-only. Background is pure black by platform convention (OLED; logged in review.md)."""
    P, T, N, NV, E = (palette(s, f) for f in ("primary", "tertiary", "neutral", "neutral_variant", "error"))
    return {
        "background": "#000000", "onBackground": hx(N.tone(100)),
        "surfaceContainerLow": hx(N.tone(10)), "surfaceContainer": hx(N.tone(15)), "surfaceContainerHigh": hx(N.tone(20)),
        "onSurface": hx(N.tone(95)), "onSurfaceVariant": hx(NV.tone(80)), "outline": hx(NV.tone(60)),
        "outlineVariant": hx(NV.tone(30)),
        "primary": hx(P.tone(80)), "onPrimary": hx(P.tone(20)), "primaryContainer": hx(P.tone(30)),
        "onPrimaryContainer": hx(P.tone(90)), "primaryDim": hx(P.tone(70)),
        "tertiary": hx(T.tone(80)), "onTertiary": hx(T.tone(20)), "tertiaryContainer": hx(T.tone(30)),
        "onTertiaryContainer": hx(T.tone(90)),
        "error": hx(E.tone(80)), "onError": hx(E.tone(20)), "errorContainer": hx(E.tone(30)),
        "onErrorContainer": hx(E.tone(90)),
        "stale": hx(NV.tone(60)), "staleTrack": hx(NV.tone(25)), "track": hx(N.tone(25)),
    }


def tonal(s: DynamicScheme) -> dict:
    tones = [0, 10, 15, 20, 25, 30, 40, 50, 60, 70, 80, 90, 95, 98, 99, 100]
    return {f: {str(t): hx(palette(s, f).tone(t)) for t in tones}
            for f in ("primary", "secondary", "tertiary", "neutral", "neutral_variant", "error")}


# ------------------------------------------------------------------ contrast
def lum(h: str) -> float:
    r, g, b = (int(h[i:i + 2], 16) / 255 for i in (1, 3, 5))
    f = lambda c: c / 12.92 if c <= 0.03928 else ((c + 0.055) / 1.055) ** 2.4
    return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b)


def ratio(a: str, b: str) -> float:
    x, y = lum(a), lum(b)
    return round((max(x, y) + 0.05) / (min(x, y) + 0.05), 2)


def pairs(c: dict) -> list[tuple[str, str, str, float]]:
    """(label, fg, bg, need). need 4.5 = body text, 3 = large text / graphics."""
    m, b, h, w = c["m3"], c["battery"], c["heat"], c["widget"]
    out = [
        ("onSurface/surface", m["onSurface"], m["surface"], 4.5),
        ("onSurfaceVariant/surface", m["onSurfaceVariant"], m["surface"], 4.5),
        ("onSurfaceVariant/surfaceContainer", m["onSurfaceVariant"], m["surfaceContainer"], 4.5),
        ("onSurfaceVariant/surfaceContainerHigh", m["onSurfaceVariant"], m["surfaceContainerHigh"], 4.5),
        ("onSurface/surfaceContainerHighest", m["onSurface"], m["surfaceContainerHighest"], 4.5),
        ("primary/surface", m["primary"], m["surface"], 4.5),
        ("primary/surfaceContainer", m["primary"], m["surfaceContainer"], 4.5),
        ("onPrimary/primary", m["onPrimary"], m["primary"], 4.5),
        ("onPrimaryContainer/primaryContainer", m["onPrimaryContainer"], m["primaryContainer"], 4.5),
        ("onSecondaryContainer/secondaryContainer", m["onSecondaryContainer"], m["secondaryContainer"], 4.5),
        ("onTertiaryContainer/tertiaryContainer", m["onTertiaryContainer"], m["tertiaryContainer"], 4.5),
        ("error/surface", m["error"], m["surface"], 4.5),
        ("onErrorContainer/errorContainer", m["onErrorContainer"], m["errorContainer"], 4.5),
        ("outline/surface (control boundary)", m["outline"], m["surface"], 3.0),
        ("heat/surface", h["heat"], m["surface"], 4.5),
        ("onHeatContainer/heatContainer", h["onHeatContainer"], h["heatContainer"], 4.5),
        ("widget content/background", w["content"], w["background"], 4.5),
        ("widget contentMuted/background", w["contentMuted"], w["background"], 4.5),
    ]
    for fam, r in b.items():
        out += [(f"battery.{fam} content/fill", r["content"], r["fill"], 4.5),
                (f"battery.{fam} content/track", r["content"], r["track"], 4.5),
                (f"battery.{fam} statusGlyph/statusBg", r["statusGlyph"], r["statusBg"], 3.0),
                (f"battery.{fam} fill/track (bar, supplementary)", r["fill"], r["track"], 1.5)]
    return out


LEVEL_KEYS = ("self", "direct", "relayed")
MIN_DELTA_E = 12.0  # CIE76 between any two level fills (and between level fills and the critical / not-connected fills)


def distinct_rows(b: dict) -> list[dict]:
    """Pairwise distance between the level families' fills: they must read as different colours, not shades."""
    keys = list(LEVEL_KEYS) + ["low", "stale"]
    rows = []
    for i, a in enumerate(keys):
        for c in keys[i + 1:]:
            v = delta_e(b[a]["fill"], b[c]["fill"])
            rows.append({"pair": f"{a} vs {c} (fill, deltaE76)", "a": b[a]["fill"], "b": b[c]["fill"], "deltaE": v,
                         "need": MIN_DELTA_E, "pass": v >= MIN_DELTA_E})
    return rows


def wear_pairs(w: dict) -> list:
    return [("onSurface/background", w["onSurface"], w["background"], 4.5),
            ("onSurfaceVariant/surfaceContainer", w["onSurfaceVariant"], w["surfaceContainer"], 4.5),
            ("onSurface/surfaceContainer", w["onSurface"], w["surfaceContainer"], 4.5),
            ("primary/background", w["primary"], w["background"], 4.5),
            ("primary/surfaceContainer", w["primary"], w["surfaceContainer"], 4.5),
            ("tertiary/surfaceContainer", w["tertiary"], w["surfaceContainer"], 4.5),
            ("onPrimary/primary", w["onPrimary"], w["primary"], 4.5),
            ("error/surfaceContainer", w["error"], w["surfaceContainer"], 4.5),
            ("stale/background", w["stale"], w["background"], 4.5),
            ("primary arc/track", w["primary"], w["track"], 3.0)]


# ------------------------------------------------------------------ non-colour tokens
FONT = {
    "family": "Archivo",
    "source": "Google Fonts, variable: wdth 62..125, wght 100..900 (OFL). Bundle archivo_variable.ttf in res/font.",
    "urdu": "Noto Nastaliq Urdu (OFL), only for Urdu text; line-height 2.0x",
    "watchFaceSample": "Watch faces draw complication text in THEIR font; boards show faces in Roboto Flex as a stand-in.",
    "features": "tnum on every number that updates; never proportional figures next to a live value",
}
# Compose TextStyle tokens. size/lineHeight in sp, tracking in sp, wdth axis value.
TYPE = {
    "numeralHero": {"size": 88, "line": 88, "weight": 600, "wdth": 112, "tracking": -3.0, "use": "phone detail %"},
    "numeralLarge": {"size": 56, "line": 56, "weight": 600, "wdth": 108, "tracking": -1.6, "use": "home phone card %"},
    "numeralMedium": {"size": 32, "line": 36, "weight": 600, "wdth": 104, "tracking": -0.6, "use": "stat tiles, widget hero"},
    "headlineMedium": {"size": 28, "line": 34, "weight": 600, "wdth": 100, "tracking": -0.5, "use": "screen title (large app bar)"},
    "titleLarge": {"size": 22, "line": 28, "weight": 600, "wdth": 100, "tracking": -0.2, "use": "top app bar, sheet title"},
    "titleMedium": {"size": 16, "line": 22, "weight": 600, "wdth": 100, "tracking": 0.0, "use": "row title, card title"},
    "bodyLarge": {"size": 16, "line": 24, "weight": 400, "wdth": 100, "tracking": 0.0, "use": "body"},
    "bodyMedium": {"size": 14, "line": 20, "weight": 400, "wdth": 100, "tracking": 0.1, "use": "supporting text"},
    "labelLarge": {"size": 14, "line": 20, "weight": 600, "wdth": 100, "tracking": 0.1, "use": "buttons, chips, % in rows"},
    "labelMedium": {"size": 12, "line": 16, "weight": 600, "wdth": 100, "tracking": 0.3, "use": "chart axes, badges (sentence case)"},
}
WEAR_TYPE = {  # dp; Wear M3 scale, Archivo narrowed for round screens
    "numeralDisplay": {"size": 40, "line": 40, "weight": 600, "wdth": 92, "tracking": -1.0},
    "titleMedium": {"size": 16, "line": 20, "weight": 600, "wdth": 90, "tracking": 0.0},
    "labelMedium": {"size": 15, "line": 18, "weight": 600, "wdth": 90, "tracking": 0.0},
    "bodyMedium": {"size": 14, "line": 18, "weight": 400, "wdth": 92, "tracking": 0.1},
    "bodySmall": {"size": 12, "line": 16, "weight": 500, "wdth": 92, "tracking": 0.2},
    "arcSmall": {"size": 14, "line": 16, "weight": 600, "wdth": 88, "tracking": 0.2},
}
SHAPE = {"extraSmall": 4, "small": 8, "medium": 12, "large": 16, "largeIncreased": 20, "extraLarge": 28, "full": 999,
         "deviceRow": 20, "deviceCard": 28, "widgetOuterFallback": 28, "widgetPadding": 10,
         "widgetInner": "systemRadius - widgetPadding (concentric; 18 with the 28 fallback)"}
SPACE = {"unit": 8, "scale": [0, 4, 8, 12, 16, 24, 32, 48, 64], "screenMargin": 16, "rowGap": 6, "sectionGap": 24,
         "touchTarget": 48, "wearTouchTarget": 48, "widgetRowGap": 4}
MOTION = {
    "durations": {"press": 100, "small": 150, "levelChange": 300, "stateChange": 200, "sheet": 350, "screen": 300},
    "easing": {"standard": "cubic-bezier(0.2, 0, 0, 1)", "emphasizedDecelerate": "cubic-bezier(0.05, 0.7, 0.1, 1)",
               "emphasizedAccelerate": "cubic-bezier(0.3, 0, 0.8, 0.15)"},
    "springs": {"spatialDefault": {"dampingRatio": 0.9, "stiffness": 700},
                "spatialFast": {"dampingRatio": 0.9, "stiffness": 1400},
                "effectsDefault": {"dampingRatio": 1.0, "stiffness": 1600}},
    "rules": [
        "Fill width animates only when the level changes while visible: scaleX from the old value, 300 ms standard.",
        "No entrance animation on Devices (opened many times a day).",
        "Charging start/stop: bolt badge cross-fades 200 ms; no pulsing, no shimmer.",
        "Live mA/temperature numbers never animate; tabular figures keep them still.",
        "Sheets and screen changes use Material motion (spatial springs, shared axis).",
        "Reduced motion (animator scale 0 / Remove animations): every change is instant.",
    ],
}


def build() -> dict:
    schemes = {}
    contrast = {"fails": [], "schemes": {}}
    for name in SEEDS:
        schemes[name] = {"label": SEEDS[name]["label"], "seeds": {k: v for k, v in SEEDS[name].items() if k != "label"}}
        for theme in ("light", "dark"):
            s = scheme_for(name, theme == "dark")
            # brand = the static fallback (Android 8-11, Play screenshots): fixed blue/purple/teal levels.
            # Battery levels are the same fixed blue/purple/teal/red/grey in every scheme (no Material You for the fills).
            c = {"m3": {r: role(s, r) for r in ROLES}, "battery": battery_roles(s, theme, fixed=True),
                 "heat": heat_roles(s, theme), "widget": widget_roles(s, theme)}
            schemes[name][theme] = c
            rows = []
            for label, fg, bg, need in pairs(c):
                v = ratio(fg, bg)
                rows.append({"pair": label, "fg": fg, "bg": bg, "ratio": v, "need": need, "pass": v >= need})
                if v < need:
                    contrast["fails"].append(f"{name}/{theme}: {label} {v} < {need}")
            for d in distinct_rows(c["battery"]):
                rows.append(d)
                if not d["pass"]:
                    contrast["fails"].append(f"{name}/{theme}: {d['pair']} {d['deltaE']} < {d['need']}")
            contrast["schemes"][f"{name}/{theme}"] = rows
        sd = scheme_for(name, True)
        schemes[name]["wear"] = wear_roles(sd)
        wrows = []
        for label, fg, bg, need in wear_pairs(schemes[name]["wear"]):
            v = ratio(fg, bg)
            wrows.append({"pair": label, "fg": fg, "bg": bg, "ratio": v, "need": need, "pass": v >= need})
            if v < need:
                contrast["fails"].append(f"{name}/wear: {label} {v} < {need}")
        contrast["schemes"][f"{name}/wear"] = wrows
        schemes[name]["tonal"] = {"light": tonal(scheme_for(name, False))}
    tokens = {
        "$description": "battery-sync design tokens. Generated by build_tokens.py; do not hand-edit. Boards and the "
                        "Compose theme use only these values. See DESIGN.md.",
        "package": "com.rehansyed.batterysync",
        "color": {
            "schemes": schemes,
            "levels": fixed_levels(),
            "batteryToneMap": {"families": FAMILIES, "fixedLevels": {k: LEVEL_FIXED[k] for k in LEVEL_FIXED}, "tones": BATTERY, "androidSystemRes": SYSTEM_RES,
                               "note": "API 31+: tone t of a family = @android:color/<res>_<1000-10t> (t=70 -> _300). "
                                       "Error has no system palette: use the static error tones."},
            "heatSeed": HEAT_SEED,
            "lowThreshold": "config_lowBatteryWarningLevel from the android package, else 15",
        },
        "font": FONT, "type": TYPE, "wearType": WEAR_TYPE, "shape": SHAPE, "space": SPACE, "motion": MOTION,
    }
    return tokens, contrast


# ------------------------------------------------------------------ Kotlin
def kt_color(h: str) -> str:
    return f"Color(0xFF{h[1:]})"


def compose_files(tokens: dict) -> dict[str, str]:
    b = tokens["color"]["schemes"]["brand"]
    lines = ["// GENERATED by design/tokens/build_tokens.py from tokens.json. Copy into the app's ui.theme package.",
             "package com.rehansyed.batterysync.ui.theme", "",
             "import androidx.compose.material3.darkColorScheme", "import androidx.compose.material3.lightColorScheme",
             "import androidx.compose.runtime.Immutable", "import androidx.compose.ui.graphics.Color", ""]
    for theme in ("light", "dark"):
        m = b[theme]["m3"]
        fn = "lightColorScheme" if theme == "light" else "darkColorScheme"
        lines.append(f"/** Static fallback scheme (no dynamic colour: Android 8-11). */")
        lines.append(f"val Brand{theme.title()}Scheme = {fn}(")
        lines += [f"    {r} = {kt_color(m[r])}," for r in ROLES if r not in ("surfaceTint",)]
        lines.append(")")
        lines.append("")
    lines += ["/** One battery colour family: the pill's fill, its track and the text/icon drawn over both. */",
              "@Immutable", "data class BatteryRoles(val fill: Color, val track: Color, val content: Color,",
              "    val statusBg: Color, val statusGlyph: Color, val chargeFill: Color, val chargeStripe: Color, val line: Color)", "",
              "/** Colour = connection level relative to the screen: self (blue), direct (purple), relayed (teal); low and stale override. */",
              "@Immutable", "data class BatteryColors(val self: BatteryRoles, val direct: BatteryRoles, val relayed: BatteryRoles,",
              "    val low: BatteryRoles, val stale: BatteryRoles, val heat: Color, val onHeat: Color,",
              "    val heatContainer: Color, val onHeatContainer: Color)", ""]
    for theme in ("light", "dark"):
        bt, h = b[theme]["battery"], b[theme]["heat"]
        lines.append(f"val Brand{theme.title()}Battery = BatteryColors(")
        for k in ("self", "direct", "relayed", "low", "stale"):
            r = bt[k]
            lines.append(f"    {k} = BatteryRoles({kt_color(r['fill'])}, {kt_color(r['track'])}, {kt_color(r['content'])}, "
                         f"{kt_color(r['statusBg'])}, {kt_color(r['statusGlyph'])}, {kt_color(r['chargeFill'])}, "
                         f"{kt_color(r['chargeStripe'])}, {kt_color(r['line'])}),")
        lines.append(f"    heat = {kt_color(h['heat'])}, onHeat = {kt_color(h['onHeat'])}, "
                     f"heatContainer = {kt_color(h['heatContainer'])}, onHeatContainer = {kt_color(h['onHeatContainer'])},")
        lines.append(")")
        lines.append("")
    lines += [
        "/*",
        " * Battery fills are these fixed tones on every Android version (no Material You for the fills); only heat is harmonised",
        " * toward colorScheme.primary (tones 40/100/90/10 light, 80/20/30/90 dark). Roles: fill, track, content, statusBg,",
        " * statusGlyph, chargeFill/chargeStripe (rising level), line (history chart).",
        " */",
    ]
    color_kt = "\n".join(lines) + "\n"

    t = tokens["type"]
    tl = ["// GENERATED by design/tokens/build_tokens.py. Archivo variable font (res/font/archivo_variable.ttf).",
          "package com.rehansyed.batterysync.ui.theme", "",
          "import androidx.compose.ui.text.ExperimentalTextApi", "import androidx.compose.ui.text.TextStyle",
          "import androidx.compose.ui.text.font.Font", "import androidx.compose.ui.text.font.FontFamily",
          "import androidx.compose.ui.text.font.FontVariation", "import androidx.compose.ui.text.font.FontWeight",
          "import androidx.compose.ui.text.style.LineHeightStyle", "import androidx.compose.ui.unit.sp",
          "import com.rehansyed.batterysync.R", "",
          "@OptIn(ExperimentalTextApi::class)",
          "private fun archivo(weight: Int, width: Float) = FontFamily(",
          "    Font(R.font.archivo_variable, FontWeight(weight),",
          "        variationSettings = FontVariation.Settings(FontVariation.weight(weight), FontVariation.width(width)))",
          ")", "", "object BatteryType {"]
    for k, v in t.items():
        tl.append(f"    /** {v['use']} */")
        tl.append(f"    val {k} = TextStyle(fontFamily = archivo({v['weight']}, {v['wdth']}f), fontWeight = FontWeight({v['weight']}),")
        tl.append(f"        fontSize = {v['size']}.sp, lineHeight = {v['line']}.sp, letterSpacing = {v['tracking']}.sp,")
        tl.append("        fontFeatureSettings = \"tnum\", lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None))")
    tl.append("}")
    type_kt = "\n".join(tl) + "\n"

    s = tokens["shape"]
    shape_kt = "\n".join([
        "// GENERATED by design/tokens/build_tokens.py.",
        "package com.rehansyed.batterysync.ui.theme", "",
        "import androidx.compose.foundation.shape.RoundedCornerShape", "import androidx.compose.material3.Shapes",
        "import androidx.compose.ui.unit.dp", "",
        f"val BatteryShapes = Shapes(extraSmall = RoundedCornerShape({s['extraSmall']}.dp), small = RoundedCornerShape({s['small']}.dp),",
        f"    medium = RoundedCornerShape({s['medium']}.dp), large = RoundedCornerShape({s['large']}.dp),",
        f"    extraLarge = RoundedCornerShape({s['extraLarge']}.dp))",
        f"val DeviceRowShape = RoundedCornerShape({s['deviceRow']}.dp)",
        f"val DeviceCardShape = RoundedCornerShape({s['deviceCard']}.dp)", ""])
    mo = tokens["motion"]
    motion_kt = "\n".join([
        "// GENERATED by design/tokens/build_tokens.py.",
        "package com.rehansyed.batterysync.ui.theme", "",
        "import androidx.compose.animation.core.CubicBezierEasing", "import androidx.compose.animation.core.spring",
        "import androidx.compose.animation.core.tween", "",
        "object BatteryMotion {",
        "    val Standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)",
        "    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)",
        f"    /** Fill bar when the level changes while visible. Skip when animations are off. */",
        f"    fun <T> levelChange() = tween<T>(durationMillis = {mo['durations']['levelChange']}, easing = Standard)",
        f"    fun <T> stateChange() = tween<T>(durationMillis = {mo['durations']['stateChange']}, easing = Standard)",
        f"    fun <T> spatial() = spring<T>(dampingRatio = {mo['springs']['spatialDefault']['dampingRatio']}f, stiffness = {mo['springs']['spatialDefault']['stiffness']}f)",
        "}", ""])
    lv = tokens["color"]["levels"]
    w = ["// GENERATED by design/tokens/build_tokens.py (tokens.json color.levels). Watch colours: blue = the watch, purple = its own",
         "// Bluetooth devices, teal = through the phone. Green is only the charging complication (WearColors.charging).",
         "package com.rehansyed.batterysync.wear", "",
         "/** One connection level on the watch: [ring] on black (tiles), [fill]/[chargeFill]/[chargeStripe] in the app rows. */",
         "internal class WearLevel(val ring: Long, val fill: Long, val chargeFill: Long, val chargeStripe: Long,",
         "    val primary: Long, val primaryDim: Long, val container: Long, val onPrimary: Long, val onContainer: Long)", "",
         "internal object WearLevels {"]
    for k in ("self", "direct", "relayed"):
        t = lv["wearTones"][k]
        d = lv["dark"][k]
        c = lambda h: "0xFF" + h[1:]
        w.append(f"    val {k} = WearLevel(ring = {c(lv['wearRing'][k])}, fill = {c(d['fill'])}, chargeFill = {c(d['chargeFill'])}, "
                 f"chargeStripe = {c(d['chargeStripe'])}, primary = {c(t['80'])}, primaryDim = {c(t['70'])}, container = {c(t['30'])}, "
                 f"onPrimary = {c(t['20'])}, onContainer = {c(t['90'])})")
    w += ["}", ""]
    return {"WearLevels.kt": "\n".join(w), "Color.kt": color_kt, "Type.kt": type_kt, "Shape.kt": shape_kt, "Motion.kt": motion_kt}


if __name__ == "__main__":
    tokens, contrast = build()
    (HERE / "tokens.json").write_text(json.dumps(tokens, indent=2) + "\n")
    (HERE / "contrast.json").write_text(json.dumps(contrast, indent=2) + "\n")
    out = HERE / "compose"
    out.mkdir(exist_ok=True)
    for name, src in compose_files(tokens).items():
        (out / name).write_text(src)
    print(f"tokens.json, contrast.json, compose/*.kt written. contrast fails: {len(contrast['fails'])}")
    for f in contrast["fails"]:
        print("  FAIL", f)
