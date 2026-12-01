"""Shared pieces for the battery-sync board generator: token CSS, font scaling, icons, board writer.

Every colour comes from design/tokens/tokens.json (built by design/tokens/build_tokens.py). Templates are written with
[[ path ]] holes, converted to the runtime's {{ path }} by T(), so Python f-strings stay readable.

Tweaks on every board: theme (light/dark), colour (brand / two sample wallpapers), text (100/130/200 % with Android 14
non-linear font scaling), data (demo / worst / one) and, where designed, lang (en / ur, RTL) and state.
"""
from __future__ import annotations

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]  # battery-sync
TOKENS = json.loads((ROOT / "design/tokens/tokens.json").read_text())
OUT = ROOT / "design/canvas/project"
SCHEMES = TOKENS["color"]["schemes"]
PALS = ["brand", "wallBlue", "wallWarm"]

FONTS = ("https://fonts.googleapis.com/css2?family=Archivo:wdth,wght@62..125,100..900&amp;"
         "family=Noto+Nastaliq+Urdu:wght@400..700&amp;family=Roboto+Flex:opsz,wdth,wght@8..144,25..151,100..1000&amp;family=Noto+Emoji:wght@400..700&amp;display=swap")


def T(s: str) -> str:
    return s.replace("[[", "{{ ").replace("]]", " }}")


def kebab(s: str) -> str:
    return "".join("-" + c.lower() if c.isupper() else c for c in s)


# ------------------------------------------------------------------ font scaling (Android 14 non-linear)
FROM = [8, 10, 12, 14, 18, 20, 24, 30, 100]
TABLE = {1.3: [10.4, 13, 15.6, 18.8, 21.6, 23.6, 26.4, 30, 100], 2.0: [16, 20, 24, 26, 30, 34, 36, 38, 100]}
SIZES = [9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 20, 22, 24, 26, 28, 32, 36, 40, 44, 48, 56, 64, 72, 88]
WEAR_SCALE = {"100": 1.0, "124": 1.24}


def scaled(sp: float, scale: float) -> float:
    if scale == 1.0:
        return sp
    to = TABLE[scale]
    if sp <= FROM[0]:
        return sp * scale
    for i in range(1, len(FROM)):
        if sp <= FROM[i]:
            a, b, x, y = FROM[i - 1], FROM[i], to[i - 1], to[i]
            return round(x + (y - x) * (sp - a) / (b - a), 1)
    return sp


def text_css() -> str:
    out = []
    for key, scale in (("100", 1.0), ("130", 1.3), ("200", 2.0)):
        decl = "".join(f"--t{s}: {scaled(s, scale):g}px; " for s in SIZES)
        out.append(f'.b[data-text="{key}"] {{ {decl}}}')
    for key, scale in WEAR_SCALE.items():
        decl = "".join(f"--t{s}: {round(2 * s * scale, 1):g}px; " for s in SIZES)  # 2 px per dp
        out.append(f'.wear[data-text="{key}"] {{ {decl}}}')
    return "\n".join(out)


# ------------------------------------------------------------------ colour CSS
def scheme_css() -> str:
    out = []
    for pal in PALS:
        for theme in ("light", "dark"):
            c = SCHEMES[pal][theme]
            d = {f"--{kebab(k)}": v for k, v in c["m3"].items()}
            for fam, short in (("phone", "ph"), ("accessory", "ac"), ("low", "lo"), ("stale", "st")):
                r = c["battery"][fam]
                d |= {f"--{short}-fill": r["fill"], f"--{short}-track": r["track"], f"--{short}-on": r["content"],
                      f"--{short}-sbg": r["statusBg"], f"--{short}-sglyph": r["statusGlyph"]}
            d |= {f"--{kebab(k)}": v for k, v in c["heat"].items()}
            d |= {"--wg-bg": c["widget"]["background"], "--wg-on": c["widget"]["content"],
                  "--wg-muted": c["widget"]["contentMuted"]}
            # P/T/N tones from the light tonal table for illustrations (app icon, wallpaper)
            tn = SCHEMES[pal]["tonal"]["light"]
            for fam, short in (("primary", "p"), ("tertiary", "t"), ("secondary", "s"), ("neutral", "n"),
                               ("neutral_variant", "nv")):
                for tone in ("10", "20", "30", "40", "60", "70", "80", "90", "95"):
                    d[f"--{short}{tone}"] = tn[fam][tone]
            sel = f'.b[data-pal="{pal}"][data-theme="{theme}"]'
            out.append(sel + " {" + " ".join(f"{k}: {v};" for k, v in d.items()) + f" color-scheme: {theme}; }}")
        w = SCHEMES[pal]["wear"]
        out.append(f'.wear[data-pal="{pal}"] {{' + " ".join(f"--w-{kebab(k)}: {v};" for k, v in w.items()) + " }")
    return "\n".join(out)


BASE_CSS = """
.b { box-sizing: border-box; position: relative; overflow: hidden; font-family: "Archivo", "Noto Nastaliq Urdu", sans-serif;
  font-stretch: 100%; -webkit-font-smoothing: antialiased; text-rendering: optimizeLegibility; font-variant-numeric: tabular-nums; }
.b *, .b *::before, .b *::after { box-sizing: border-box; }
.b :where(h1, h2, h3, h4, p, ul, ol, dl, dd, figure) { margin: 0; }
.b :where(ul, ol) { padding: 0; list-style: none; }
.b :where(a) { color: inherit; text-decoration: none; }
.b :where(button) { font: inherit; color: inherit; border: 0; background: none; padding: 0; cursor: pointer; text-align: inherit; }
.b[data-lang="ur"] { --ul: 1.95; }
.b svg { flex: none; display: block; }
.b[dir="rtl"] .mirror { transform: scaleX(-1); }
.sr { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); white-space: nowrap; }
/* fill-from-start: the level is a clip of a full-size fill, like Pixel's clip drawable (straight cut edge) */
.fill { position: relative; isolation: isolate; background: var(--track); color: var(--on); overflow: hidden; }
.fill::before { content: ""; position: absolute; inset: 0; z-index: -1; background: var(--fill);
  clip-path: inset(0 calc(100% - var(--lvl, 0) * 1%) 0 0); }
.b[dir="rtl"] .fill::before { clip-path: inset(0 0 0 calc(100% - var(--lvl, 0) * 1%)); }
.fam-phone { --fill: var(--ph-fill); --track: var(--ph-track); --on: var(--ph-on); --sbg: var(--ph-sbg); --sglyph: var(--ph-sglyph); }
.fam-accessory { --fill: var(--ac-fill); --track: var(--ac-track); --on: var(--ac-on); --sbg: var(--ac-sbg); --sglyph: var(--ac-sglyph); }
.fam-low { --fill: var(--lo-fill); --track: var(--lo-track); --on: var(--lo-on); --sbg: var(--lo-sbg); --sglyph: var(--lo-sglyph); }
.fam-stale { --fill: var(--st-fill); --track: var(--st-track); --on: var(--st-on); --sbg: var(--st-sbg); --sglyph: var(--st-sglyph); }
.fam-none { --fill: transparent; --track: var(--surface-container); --on: var(--on-surface-variant); --sbg: var(--on-surface-variant); --sglyph: var(--surface); }
.sg { flex: none; width: 22px; height: 22px; border-radius: 50%; background: var(--sbg); color: var(--sglyph); display: grid; place-items: center; }
.sg svg { width: 16px; height: 16px; }
.sicon { position: relative; display: inline-grid; place-items: center; flex: none; }
.sicon > svg:first-child { grid-area: 1 / 1; }
.b .sicon svg.sicon__badge { position: absolute; right: -14%; bottom: -12%; width: 58%; height: 58%; }
.b .sicon svg.sicon__slash { position: absolute; inset: 0; width: 100%; height: 100%; }
"""

# ------------------------------------------------------------------ icons (24dp grid, 2dp stroke, round joins)
# Material Symbols Rounded (Apache 2.0), FILL 0, weight 400: design/icons/material-symbols-rounded/. Chosen by Rehan, 28 Nov
# (option 3): the same family his watch face and Phone Battery Complication use, so the product blends with the system.
MS_DIR = ROOT / "design/icons/material-symbols-rounded"
MS_NAME = {
    # devices
    "phone": "smartphone", "watch": "watch", "budL": "earbud_left", "budR": "earbud_right", "buds": "earbuds", "case": "earbud_case",
    "headphones": "headphones", "speaker": "speaker", "car": "directions_car", "controller": "sports_esports", "stylus": "stylus",
    "keyboard": "keyboard", "mouse": "mouse", "bluetooth": "bluetooth",
    # status
    "bolt": "bolt", "unlinked": "link_off", "low": "battery_alert", "heat": "device_thermostat", "clock": "schedule", "key": "key",
    "shield": "shield", "shieldCheck": "verified_user", "phoneOff": "mobile_off", "watchOff": "watch_off",
    # interface
    "settings": "settings", "back": "arrow_back", "chevron": "chevron_right", "down": "expand_more", "devices": "devices",
    "history": "history", "bell": "notifications", "refresh": "refresh", "info": "info", "check": "check", "copy": "content_copy",
    "close": "close", "plus": "add", "more": "more_vert", "tip": "lightbulb", "trend": "trending_down", "alarm": "alarm",
    "apps": "apps", "lock": "lock", "offline": "public_off", "chart": "bar_chart", "edit": "edit", "external": "open_in_new",
    "sync": "sync", "nearby": "nearby", "home": "home",
}


def _ms_inner(name: str) -> str:
    import re as _re
    svg = (MS_DIR / f"{name}.svg").read_text()
    return _re.sub(r"^<svg[^>]*>|</svg>\s*$", "", svg.strip())


ICON_PATHS = {k: _ms_inner(v) for k, v in MS_NAME.items()}
MS_VIEWBOX = "0 -960 960 960"
ICON_VB: dict[str, str] = {}

# Device icons that match what Rehan's Pixel shows, from AOSP (Apache 2.0): design/icons/aosp/README.md
AOSP_DIR = ROOT / "design/icons/aosp"
AOSP = {"buds": "ic_bt_untethered_earbuds", "budL": "derived_earbud_left", "budR": "derived_earbud_right",
        "case": "battery_sync_earbud_case", "watch": "ic_watch_24dp", "headphones": "ic_bt_headphones_a2dp", "stylus": "ic_stylus"}
for _k, _f in AOSP.items():
    import re as _re
    _svg = (AOSP_DIR / f"{_f}.svg").read_text()
    ICON_VB[_k] = _re.search(r'viewBox="([^"]+)"', _svg).group(1)
    # paths inherit the colour of the surface (the files carry fill="currentColor", which beats a parent's fill)
    ICON_PATHS[_k] = _re.sub(r"^<svg[^>]*>|</svg>\s*$", "", _svg.strip()).replace(' fill="currentColor"', "")
_S = 'fill="currentColor"'
DEVICE_ICON = {"phone": "phone", "watch": "watch", "budL": "budL", "budR": "budR", "buds": "buds", "case": "case",
               "headphones": "headphones", "speaker": "speaker", "car": "car", "controller": "controller",
               "stylus": "stylus", "keyboard": "keyboard", "mouse": "mouse", "generic": "bluetooth"}
DIRECTIONAL = {"back", "chevron", "history", "external"}


def icon(name: str, size: int = 24, label: str | None = None, cls: str = "") -> str:
    a = f'role="img" aria-label="{label}"' if label else 'aria-hidden="true"'
    c = (cls + (" mirror" if name in DIRECTIONAL else "")).strip()
    cattr = f' class="{c}"' if c else ""
    return f'<svg{cattr} width="{size}" height="{size}" viewBox="{ICON_VB.get(name, MS_VIEWBOX)}" {_S} {a}>{ICON_PATHS[name]}</svg>'


OFF = {"phone": "phoneOff", "watch": "watchOff"}
BADGE_GLYPH = {"charging": "bolt", "low": "priority"}


def sicon(kind: str, state: str = "normal", size: int = 24) -> str:
    """State icon, monochrome in currentColor: base symbol + bolt badge (charging) / ! badge (low) / off symbol (not connected).
    Badge glyphs are knocked out in black so they read on the watch and inside complications."""
    name = DEVICE_ICON.get(kind, kind)
    if state == "away":
        if name in OFF:
            return icon(OFF[name], size)
        return (f'<span class="sicon" style="width:{size}px; height:{size}px">{icon(name, size)}'
                f'<svg class="sicon__slash" width="{size}" height="{size}" viewBox="0 0 24 24" aria-hidden="true">'
                f'<path d="M3.5 3.5 20.5 20.5" stroke="var(--knock, #000)" stroke-width="5" stroke-linecap="round"/>'
                f'<path d="M3.5 3.5 20.5 20.5" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"/></svg></span>')
    if state not in ("charging", "low"):
        return icon(name, size)
    glyph = ('<path d="M12.6 7.2 9.2 12.5h2.6l-.7 4.3 3.7-5.4H12.2z" fill="var(--knock, #000)"/>' if state == "charging" else
             '<path d="M12 7.8v4.9" stroke="var(--knock, #000)" stroke-width="2.4" stroke-linecap="round"/><circle cx="12" cy="16.1" r="1.4" fill="var(--knock, #000)"/>')
    b = round(size * .58)
    return (f'<span class="sicon" style="width:{size}px; height:{size}px">{icon(name, size)}'
            f'<svg class="sicon__badge" width="{b}" height="{b}" viewBox="0 0 24 24" aria-hidden="true">'
            f'<circle cx="12" cy="12" r="12" fill="var(--knock, #000)"/><circle cx="12" cy="12" r="9.5" fill="currentColor"/>{glyph}</svg></span>')


def state_badges(var: str = "d") -> str:
    """Badges for a runtime item: bolt (charging), ! (low), slash (not connected). Put inside a .sicon wrapper."""
    bolt = '<path d="M12.6 7.2 9.2 12.5h2.6l-.7 4.3 3.7-5.4H12.2z" fill="var(--knock, #000)"/>'
    bang = ('<path d="M12 7.8v4.9" stroke="var(--knock, #000)" stroke-width="2.4" stroke-linecap="round"/>'
            '<circle cx="12" cy="16.1" r="1.4" fill="var(--knock, #000)"/>')
    def badge(g):
        return (f'<svg class="sicon__badge" width="14" height="14" viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="12" r="12" '
                f'fill="var(--knock, #000)"/><circle cx="12" cy="12" r="9.5" fill="currentColor"/>{g}</svg>')
    slash = ('<svg class="sicon__slash" width="24" height="24" viewBox="0 0 24 24" aria-hidden="true"><path d="M3.5 3.5 20.5 20.5" '
             'stroke="var(--knock, #000)" stroke-width="5" stroke-linecap="round"/><path d="M3.5 3.5 20.5 20.5" stroke="currentColor" '
             'stroke-width="2.2" stroke-linecap="round"/></svg>')
    return (f'<sc-if value="[[{var}.sg_bolt]]" hint-placeholder-val="[[false]]">{badge(bolt)}</sc-if>'
            f'<sc-if value="[[{var}.sg_low]]" hint-placeholder-val="[[false]]">{badge(bang)}</sc-if>'
            f'<sc-if value="[[{var}.sg_unlinked]]" hint-placeholder-val="[[false]]">{slash}</sc-if>')


def icon_all(size: int = 24) -> str:
    """Every icon stacked, shown by [data-ic] matching a runtime value: used inside loops where the icon varies."""
    return "".join(f'<sc-if value="[[d.ic_{k}]]" hint-placeholder-val="[[false]]">{icon(k, size)}</sc-if>'
                   for k in ICON_PATHS if k in DEVICE_ICON.values())


def ic_flags(kind: str) -> dict:
    """Flags for icon_all(): {'ic_phone': True, ...}."""
    name = DEVICE_ICON.get(kind, kind)
    return {f"ic_{k}": (k == name) for k in set(DEVICE_ICON.values())}


# ------------------------------------------------------------------ board writer
LOGIC = """
const V = __VALUES__;
class Component extends DCLogic {
  renderVals() {
    const p = this.props;
    const data = p.data ?? "demo", lang = p.lang ?? "en", state = p.state ?? __DEFSTATE__;
    const v = V[data + "|" + lang + "|" + state] ?? V["demo|" + lang + "|" + state] ?? V["demo|en|" + state] ?? Object.values(V)[0];
    const text = (p.text ?? __DEFTEXT__).replace("%", "");
    return { ...v, theme: p.theme ?? __DEFTHEME__, pal: p.colour ?? "brand", text, data, lang, state, dir: lang === "ur" ? "rtl" : "ltr" };
  }
}
"""


def board_css(extra: str) -> str:
    return BASE_CSS + scheme_css() + "\n" + text_css() + "\n" + extra


def props_for(*, langs: bool, states: list[str] | None, default_state: str | None, wear: bool, data_opts,
              default_theme: str = "light") -> dict:
    p = {"theme": {"editor": "enum", "options": ["light", "dark"], "default": default_theme},
         "colour": {"editor": "enum", "options": PALS, "default": "brand"},
         "text": {"editor": "enum", "options": ["100%", "124%"] if wear else ["100%", "130%", "200%"], "default": "100%"},
         "data": {"editor": "enum", "options": list(data_opts), "default": "demo"}}
    if wear:
        p.pop("theme")
    if langs:
        p["lang"] = {"editor": "enum", "options": ["en", "ur"], "default": "en"}
    if states:
        p["state"] = {"editor": "enum", "options": states, "default": default_state or states[0]}
    return p


_NUM = __import__("re").compile(r"[−+]?\d[\d,.:]*\s?(?:%|mAh|mA|°C|V)?")
_SKIP = {"href", "fam", "theme", "pal", "dir", "lang", "data", "text"}


def bidi_iso(v, key: str = ""):
    """RTL: isolate every number+unit run (LRI ... PDI) so '−412 mA' and '64%' keep their order inside Urdu text."""
    if isinstance(v, dict):
        return {k: bidi_iso(x, k) for k, x in v.items()}
    if isinstance(v, str) and key == "name":
        return "\u2068" + v + "\u2069"  # first-strong isolate: a Latin device name stays in one piece
    if isinstance(v, list):
        return [bidi_iso(x, key) for x in v]
    if isinstance(v, str) and key not in _SKIP and not v.endswith(".dc.html"):
        return _NUM.sub(lambda m: "\u2066" + m.group(0) + "\u2069", v)
    return v


def write_board(b: dict, css: str) -> None:
    """b: name, title, template, vals(data, lang, state) -> dict, size, states, langs, wear, data_opts."""
    size = b.get("size", (412, 915))
    states = b.get("states")
    data_opts = b.get("data_opts", ("demo", "worst", "one"))
    langs = b.get("langs", False)
    values = {}
    for d in data_opts:
        for lang in (("en", "ur") if langs else ("en",)):
            for s in states or ["default"]:
                v = b["vals"](d, lang, s)
                values[f"{d}|{lang}|{s}"] = bidi_iso(v) if lang == "ur" else v
    props = props_for(langs=langs, states=states, default_state=b.get("default_state"), wear=b.get("wear", False),
                      data_opts=data_opts, default_theme=b.get("default_theme", "light"))
    props["$preview"] = {"width": size[0], "height": size[1]}
    logic = (LOGIC.replace("__VALUES__", json.dumps(values, ensure_ascii=False))
             .replace("__DEFSTATE__", json.dumps(b.get("default_state") or (states[0] if states else "default")))
             .replace("__DEFTEXT__", json.dumps("100%"))
             .replace("__DEFTHEME__", json.dumps("dark" if b.get("wear") else b.get("default_theme", "light"))))
    html = f"""<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<title>{b['title']}</title>
<script src="./support.js"></script>
</head>
<body>
<x-dc>
<helmet>
<link rel="preconnect" href="https://fonts.googleapis.com">
<link href="{FONTS}" rel="stylesheet">{b.get("extra_head", "")}
<style>
body{{margin:0}}
{board_css(css)}
</style>
</helmet>
{T(b['template']).strip()}
</x-dc>
<script type="text/x-dc" data-dc-script data-props='{json.dumps(props, ensure_ascii=False).replace("'", "&#39;")}'>
{logic.strip()}
</script>
</body>
</html>
"""
    (OUT / f"{b['name']}.dc.html").write_text(html)


def write_composite(c: dict) -> None:
    """A board that shows several boards side by side with pinned tweaks.

    c: name, title, frames [{board, label, props, w, h}], props defaults (theme/colour/text/data), passthrough keys.
    """
    gap = c.get("gap", 48)
    cells, x = [], 0
    pass_keys = c.get("pass", ("theme", "colour", "text", "data"))
    for f in c["frames"]:
        w, h = f.get("w", 412), f.get("h", 915)
        pinned = f.get("props", {})
        attrs = " ".join(f'{k}="{v}"' for k, v in pinned.items())
        through = " ".join(f'{k}="{{{{ {k} }}}}"' for k in pass_keys if k not in pinned)
        cells.append(f'<div class="cmp-cell" style="left: {x}px; width: {w}px"><p class="cmp-label">{f["label"]}</p>'
                     f'<div class="cmp-frame" style="width: {w}px; height: {h}px; border-radius: {f.get("radius", 16)}px">'
                     f'<dc-import name="{f["board"]}" {through} {attrs} hint-size="{w}px,{h}px" '
                     f'style="width: {w}px; height: {h}px"></dc-import></div></div>')
        x += w + gap
    width = x - gap
    height = max(f.get("h", 915) for f in c["frames"]) + 44
    d = {"theme": "light", "colour": "brand", "text": "100%", "data": "demo"} | c.get("defaults", {})
    p = {"theme": {"editor": "enum", "options": ["light", "dark"], "default": d["theme"]},
         "colour": {"editor": "enum", "options": PALS, "default": d["colour"]},
         "text": {"editor": "enum", "options": c.get("text_opts", ["100%", "130%", "200%"]), "default": d["text"]},
         "data": {"editor": "enum", "options": ["demo", "worst", "one"], "default": d["data"]},
         "$preview": {"width": width, "height": height}}
    html = f"""<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<title>{c['title']}</title>
<script src="./support.js"></script>
</head>
<body>
<x-dc>
<helmet>
<link rel="preconnect" href="https://fonts.googleapis.com">
<link href="{FONTS}" rel="stylesheet">
<style>
body{{margin:0}}
.cmp {{ position: relative; font-family: "Archivo", sans-serif; background: #e9e8e3; }}
.cmp-cell {{ position: absolute; top: 0; }}
.cmp-label {{ margin: 0 0 12px; height: 32px; font: 600 18px/32px "Archivo", sans-serif; color: #2b2c27; }}
.cmp-frame {{ position: relative; overflow: hidden; }}
</style>
</helmet>
<div class="cmp" data-frame="{c['name']}" style="width: {width}px; height: {height}px">
{"".join(cells)}
</div>
</x-dc>
<script type="text/x-dc" data-dc-script data-props='{json.dumps(p)}'>
class Component extends DCLogic {{
  renderVals() {{
    const p = this.props;
    return {{ theme: p.theme ?? {json.dumps(d["theme"])}, colour: p.colour ?? {json.dumps(d["colour"])}, text: p.text ?? {json.dumps(d["text"])}, data: p.data ?? {json.dumps(d["data"])} }};
  }}
}}
</script>
</body>
</html>
"""
    (OUT / f"{c['name']}.dc.html").write_text(html)
    c["size"] = (width, height)
