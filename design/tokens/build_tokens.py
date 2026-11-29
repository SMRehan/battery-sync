"""Build battery-sync design tokens from seed colours.

    uv run --python 3.12 --with materialyoucolor python -I design/tokens/build_tokens.py

Writes, next to this file:
  tokens.json     every colour role (M3 + battery roles), type, shape, space, motion. Boards and code use only these.
  contrast.json   WCAG ratios for every text/background pair the design uses, per scheme. Fails are listed first.
  compose/        Kotlin sources a Compose theme can be pasted from (Color.kt, Type.kt, Shape.kt, Motion.kt).

Colour model (DESIGN.md "Colour"):
  - On Android 12+ the app uses the wallpaper's dynamic scheme. "brand" is the static fallback (Android 8-11, Play
    screenshots, app icon). "wallBlue" and "wallWarm" are two sample wallpaper schemes so boards can show Material You.
  - Battery roles are tones of a family: primary = the phone, tertiary = accessories (Pixel "Batteries" widget rule),
    error = low, neutral-variant = not connected. On API 31+ each tone maps to an android.R.color.system_* resource.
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
    "light": {"fill": 70, "track": 90, "content": 10, "statusBg": 10, "statusGlyph": 90, "trackOnWidget": 90},
    "dark": {"fill": 40, "track": 20, "content": 90, "statusBg": 90, "statusGlyph": 20, "trackOnWidget": 20},
}
FAMILIES = {"phone": "primary", "accessory": "tertiary", "low": "error", "stale": "neutral_variant"}
# android.R.color.system_<accent>_<shade>: shade = 1000 - 10*tone (tone 0 -> 1000 ... tone 100 -> 0; tone 99 -> 10, 95 -> 50)
SYSTEM_RES = {"primary": "system_accent1", "tertiary": "system_accent3", "neutral_variant": "system_neutral2",
              "secondary": "system_accent2", "neutral": "system_neutral1", "error": None}


def palette(s: DynamicScheme, fam: str) -> TonalPalette:
    return getattr(s, f"{fam}_palette")


def battery_roles(s: DynamicScheme, theme: str) -> dict:
    out = {}
    for key, fam in FAMILIES.items():
        pal = palette(s, fam)
        out[key] = {k: hx(pal.tone(t)) for k, t in BATTERY[theme].items()}
    return out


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
            c = {"m3": {r: role(s, r) for r in ROLES}, "battery": battery_roles(s, theme), "heat": heat_roles(s, theme),
                 "widget": widget_roles(s, theme)}
            schemes[name][theme] = c
            rows = []
            for label, fg, bg, need in pairs(c):
                v = ratio(fg, bg)
                rows.append({"pair": label, "fg": fg, "bg": bg, "ratio": v, "need": need, "pass": v >= need})
                if v < need:
                    contrast["fails"].append(f"{name}/{theme}: {label} {v} < {need}")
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
            "batteryToneMap": {"families": FAMILIES, "tones": BATTERY, "androidSystemRes": SYSTEM_RES,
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
              "    val statusBg: Color, val statusGlyph: Color)", "",
              "@Immutable", "data class BatteryColors(val phone: BatteryRoles, val accessory: BatteryRoles,",
              "    val low: BatteryRoles, val stale: BatteryRoles, val heat: Color, val onHeat: Color,",
              "    val heatContainer: Color, val onHeatContainer: Color)", ""]
    for theme in ("light", "dark"):
        bt, h = b[theme]["battery"], b[theme]["heat"]
        lines.append(f"val Brand{theme.title()}Battery = BatteryColors(")
        for k in ("phone", "accessory", "low", "stale"):
            r = bt[k]
            lines.append(f"    {k} = BatteryRoles({kt_color(r['fill'])}, {kt_color(r['track'])}, {kt_color(r['content'])}, "
                         f"{kt_color(r['statusBg'])}, {kt_color(r['statusGlyph'])}),")
        lines.append(f"    heat = {kt_color(h['heat'])}, onHeat = {kt_color(h['onHeat'])}, "
                     f"heatContainer = {kt_color(h['heatContainer'])}, onHeatContainer = {kt_color(h['onHeatContainer'])},")
        lines.append(")")
        lines.append("")
    lines += [
        "/*",
        " * Dynamic colour (API 31+): build BatteryColors from system tonal resources so pills follow the wallpaper:",
        " *   phone     = system_accent1_<shade>, accessory = system_accent3_<shade>, stale = system_neutral2_<shade>",
        " *   light: fill tone 70 (_300), track 90 (_100), content 10 (_900), statusBg 10 (_900), statusGlyph 90 (_100)",
        " *   dark:  fill tone 40 (_600), track 20 (_800), content 90 (_100), statusBg 90 (_100), statusGlyph 20 (_800)",
        " *   low uses the static error tones above (there is no system error palette).",
        " *   heat = harmonize(heatSeed, colorScheme.primary) then tones 40/100/90/10 (light), 80/20/30/90 (dark).",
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
    return {"Color.kt": color_kt, "Type.kt": type_kt, "Shape.kt": shape_kt, "Motion.kt": motion_kt}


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
