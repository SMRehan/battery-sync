"""Wear OS: complications on a face, complication spec sheet, tile, and the watch app. 2 px per dp (Pixel Watch 2: 192dp).

Complications are drawn by the watch face (its font, its layout); only data, the monochrome icon, the colour ramp and
the SMALL_IMAGE bitmap are ours. Faces are shown in Roboto Flex as a stand-in for a typical face font.
"""
from __future__ import annotations

import math

import data as D
import kit
from common import icon, icon_all, state_badges

BOARDS: list[dict] = []

CSS = """
.wear { color-scheme: dark; }
.wr { width: 384px; height: 384px; border-radius: 50%; background: #000; position: relative; overflow: hidden; color: var(--w-on-surface);
  font-family: "Archivo", sans-serif; }
/* face (a typical third-party face; text is the face's, Roboto Flex stands in) */
.face__date { position: absolute; left: 0; right: 0; top: 30px; text-align: center; font: 500 var(--t13)/1 "Roboto Flex", "Noto Emoji", sans-serif; color: var(--w-on-surface-variant); }
.face__time { position: absolute; left: 0; right: 0; top: 50px; text-align: center; font: 400 var(--t48)/1 "Roboto Flex", "Noto Emoji", sans-serif; letter-spacing: -2px; }
.slot { position: absolute; width: 104px; height: 104px; border-radius: 50%; background: var(--w-surface-container); display: grid; place-items: center; }
.slot svg.arc { position: absolute; inset: 0; }
.slot__in { position: relative; display: flex; flex-direction: column; align-items: center; gap: 0; text-align: center; }
.slot__in svg { width: 26px; height: 26px; }
.slot__text { font: 600 var(--t13)/1.05 "Roboto Flex", "Noto Emoji", sans-serif; font-stretch: 80%; white-space: nowrap; }
.slot__title { font: 500 var(--t9)/1.1 "Roboto Flex", "Noto Emoji", sans-serif; font-stretch: 85%; color: var(--w-on-surface-variant); white-space: nowrap; }
.long { position: absolute; left: 52px; right: 52px; height: 76px; border-radius: 38px; background: var(--w-surface-container); display: flex; align-items: center;
  gap: 10px; padding: 0 20px; }
.long svg { width: 28px; height: 28px; flex: none; }
.long__t { min-width: 0; display: flex; flex-direction: column; }
.long__text { font: 600 var(--t12)/1.15 "Roboto Flex", "Noto Emoji", sans-serif; font-stretch: 80%; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.long__title { font: 500 var(--t10)/1.2 "Roboto Flex", "Noto Emoji", sans-serif; font-stretch: 85%; color: var(--w-on-surface-variant); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.stale { color: var(--w-stale); }
/* the lowest level, centred exactly in the hole of the ring image (part of our bitmap, so it does not scale with face text) */
.ringlow { position: absolute; inset: 0; display: grid; place-items: center; font: 600 15px/1 "Archivo", sans-serif; font-stretch: 88%; letter-spacing: -.3px; }
/* spec sheet */
.spec { width: 2300px; background: #131410; color: #e4e2dc; padding: 40px 48px; display: grid; grid-template-columns: 260px repeat(6, minmax(0, 1fr)); gap: 16px 16px;
  align-items: center; font-family: "Archivo", sans-serif; }
.spec h2 { grid-column: 1 / -1; font: 600 30px/1.2 "Archivo", sans-serif; margin: 0; }
.spec .intro { grid-column: 1 / -1; font: 400 17px/1.5 "Archivo", "Noto Emoji", sans-serif; color: #c6c7ba; max-width: 1000px; margin: -8px 0 12px; }
.spec__col { font: 600 17px/1.3 "Archivo", sans-serif; color: #c6c7ba; text-align: center; }
.spec__row { font: 600 17px/1.35 "Archivo", sans-serif; }
.spec__row small { display: block; font: 400 15px/1.4 "Archivo", sans-serif; color: #c6c7ba; }
.cell { height: 148px; border-radius: 24px; background: #000; display: grid; place-items: center; position: relative; }
.cell .slot, .cell .long { position: relative; left: auto; right: auto; top: auto; }
.cell .long { width: 352px; }
/* tile (ProtoLayout Material 3 primaryLayout) */
.tile__title { position: absolute; top: 30px; left: 0; right: 0; text-align: center; font: 600 var(--t14)/1.2 "Archivo", sans-serif; font-stretch: 90%; }
.tile__sub { position: absolute; top: 66px; left: 0; right: 0; text-align: center; font: 500 var(--t10)/1.2 "Archivo", sans-serif; color: var(--w-on-surface-variant); }
.tgrid { position: absolute; left: 34px; right: 34px; top: 100px; display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 14px 10px; }
.tcell { display: flex; align-items: center; gap: 8px; min-width: 0; }
.ring { position: relative; flex: none; width: 72px; height: 72px; display: grid; place-items: center; color: var(--w-on-surface); }
.ring svg.arc { position: absolute; inset: 0; }
.ring__ic svg { width: 30px; height: 30px; }
.tcell__pct { font: 600 var(--t15)/1.05 "Archivo", sans-serif; font-stretch: 90%; }
.tcell__lab { font: 500 var(--t10)/1.2 "Archivo", sans-serif; font-stretch: 92%; color: var(--w-on-surface-variant); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.edge { position: absolute; left: 92px; right: 92px; bottom: 6px; height: 100px; border-radius: 40px 40px 120px 120px; background: var(--w-primary); color: var(--w-on-primary);
  display: flex; align-items: flex-start; justify-content: center; padding-top: 22px; gap: 8px; font: 600 var(--t14)/1.2 "Archivo", sans-serif; }
.edge svg { width: 32px; height: 32px; }
/* app (Wear Compose Material 3) */
.wlist { position: absolute; left: 0; right: 0; top: 0; bottom: 0; padding: 34px 28px 0; display: flex; flex-direction: column; gap: 8px; align-items: stretch; }
.wlist > * { flex: none; }
.wlist__h { text-align: center; font: 600 var(--t14)/1.2 "Archivo", sans-serif; font-stretch: 90%; padding-bottom: 4px; }
.wcard { border-radius: 36px; padding: 16px 24px 18px; display: flex; flex-direction: column; gap: 0; color: var(--w-on-surface); }
.wfill { position: relative; isolation: isolate; overflow: hidden; background: var(--w-surface-container); }
.wfill::before { content: ""; position: absolute; inset: 0; z-index: -1; background: var(--wf); clip-path: inset(0 calc(100% - var(--lvl) * 1%) 0 0); }
.b[dir="rtl"] .wfill::before { clip-path: inset(0 0 0 calc(100% - var(--lvl) * 1%)); }
.wf-phone { --wf: var(--p40); } .wf-accessory { --wf: var(--t40); } .wf-low { --wf: var(--w-error-container); } .wf-stale { --wf: var(--nv30); } .wf-none { --wf: transparent; }
.wcard__top { display: flex; align-items: center; gap: 8px; font: 600 var(--t12)/1.2 "Archivo", sans-serif; min-width: 0; }
.wcard__top span { flex: 1; min-width: 0; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.wcard__top svg { width: 28px; height: 28px; }
.wcard__pct { font: 600 var(--t28)/1.05 "Archivo", sans-serif; font-stretch: 96%; letter-spacing: -1px; }
.wcard__line { font: 500 var(--t11)/1.25 "Archivo", sans-serif; }
.wrow { min-height: 104px; border-radius: 52px; padding: 0 26px; display: flex; align-items: center; gap: 12px; }
.wrow__name { flex: 1; min-width: 0; font: 600 var(--t12)/1.2 "Archivo", sans-serif; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.wrow__name small { display: block; font: 500 var(--t10)/1.25 "Archivo", sans-serif; overflow: hidden; text-overflow: ellipsis; }
.wrow__pct { flex: none; font: 600 var(--t14)/1 "Archivo", sans-serif; font-stretch: 92%; }
.wrow svg { width: 32px; height: 32px; flex: none; }
.wbanner { border-radius: 36px; padding: 14px 22px; background: var(--w-surface-container-high); display: flex; gap: 10px; align-items: center; font: 500 var(--t11)/1.3 "Archivo", sans-serif; }
.wbanner svg { width: 28px; height: 28px; flex: none; color: var(--w-error); }
"""

RING_R = 40


def arc(pct: float, size: int, stroke: int, color: str, track: str = "var(--w-track)", sweep: float = 300) -> str:
    """A ring gauge open at the bottom (300 degrees), like Wear's ranged-value style."""
    r = size / 2 - stroke / 2 - 2
    c = 2 * math.pi * r
    total = c * sweep / 360
    on = total * max(0.0, min(pct, 100)) / 100
    rot = 90 + (360 - sweep) / 2
    return (f'<svg class="arc" width="{size}" height="{size}" viewBox="0 0 {size} {size}" aria-hidden="true">'
            f'<circle cx="{size/2}" cy="{size/2}" r="{r:.1f}" fill="none" stroke="{track}" stroke-width="{stroke}" stroke-linecap="round" '
            f'stroke-dasharray="{total:.1f} {c:.1f}" transform="rotate({rot} {size/2} {size/2})"/>'
            + (f'<circle cx="{size/2}" cy="{size/2}" r="{r:.1f}" fill="none" stroke="{color}" stroke-width="{stroke}" stroke-linecap="round" '
               f'stroke-dasharray="{on:.1f} {c:.1f}" transform="rotate({rot} {size/2} {size/2})"/>' if on > 0 else "") + "</svg>")


def two_rings(phone: float, watch: float, phone_color: str, watch_color: str = "var(--w-tertiary)") -> str:
    """Our SMALL_IMAGE (PHOTO) bitmap: phone on the outer ring, watch on the inner ring, phone % in the middle."""
    return (arc(phone, 104, 9, phone_color, sweep=360) +
            f'<span style="position:absolute; inset:14px">{arc(watch, 76, 8, watch_color, sweep=360)}</span>')


# ---- complication HTML (sizes at 2 px per dp; text sizes use the face's scale)
def pic(ic: str, size: int = 24) -> str:
    """Complication icon with the state inside (option 3): bolt badge, ! badge, off symbol."""
    from common import sicon
    st = {"bolt": "charging", "low": "low", "unlinked": "away"}.get(ic)
    return sicon("phone", st, size) if st else icon(ic, size)


def c_ranged(pct, text, ic, color, title="", top=None, left=None, lab=""):
    pos = f' style="top:{top}px; left:{left}px"' if top is not None else ""
    t = f'<span class="slot__title">{title}</span>' if title else ""
    return (f'<div class="slot"{pos} role="img" aria-label="{lab}">{arc(pct, 104, 8, color)}<span class="slot__in"><span style="color:{color}">{pic(ic)}</span>'
            f'<span class="slot__text">{text}</span>{t}</span></div>')


def c_short(text, title, ic, top=None, left=None, lab="", cls="", tint="inherit"):
    pos = f' style="top:{top}px; left:{left}px"' if top is not None else ""
    return (f'<div class="slot {cls}"{pos} role="img" aria-label="{lab}"><span class="slot__in"><span style="color:{tint}">{pic(ic)}</span><span class="slot__text">{text}</span>'
            f'<span class="slot__title">{title}</span></span></div>')


def c_long(text, title, ic, top=None, lab="", cls="", top_=None):
    top = top_ if top_ is not None else top
    pos = f' style="top:{top}px"' if top is not None else ""
    return (f'<div class="long {cls}"{pos} role="img" aria-label="{lab}">{pic(ic)}<span class="long__t"><span class="long__text">{text}</span>'
            f'<span class="long__title">{title}</span></span></div>')


def multi_rings(rings, size=104, stroke=6, gap=2):
    """Our SMALL_IMAGE bitmap for all devices: one 270-degree arc per device (phone outermost), starting at 12 o'clock.
    The open top-left quarter holds a small device symbol at the start of each arc, in that arc's colour."""
    from common import ICON_PATHS, ICON_VB, MS_VIEWBOX
    out = [f'<svg class="arc" width="{size}" height="{size}" viewBox="0 0 {size} {size}" aria-hidden="true">']
    c = size / 2
    for i, ring in enumerate(rings):
        pct, color, kind = ring
        r = c - stroke / 2 - 2 - i * (stroke + gap)
        circ = 2 * math.pi * r
        sweep = circ * 0.75
        out.append(f'<circle cx="{c}" cy="{c}" r="{r:.1f}" fill="none" stroke="var(--w-track)" stroke-width="{stroke}" stroke-linecap="round" '
                   f'stroke-dasharray="{sweep:.1f} {circ:.1f}" transform="rotate(-90 {c} {c})"/>')
        if pct > 0:
            out.append(f'<circle cx="{c}" cy="{c}" r="{r:.1f}" fill="none" stroke="{color}" stroke-width="{stroke}" stroke-linecap="round" '
                       f'stroke-dasharray="{sweep * pct / 100:.1f} {circ:.1f}" transform="rotate(-90 {c} {c})"/>')
        g = 12  # symbol size in px (6dp)
        gx, gy = c - g - 3, c - r - g / 2
        out.append(f'<svg x="{gx:.1f}" y="{gy:.1f}" width="{g}" height="{g}" style="width:{g}px; height:{g}px" viewBox="{ICON_VB.get(kind, MS_VIEWBOX)}" '
                   f'fill="{color}">{ICON_PATHS[kind]}</svg>')
    out.append("</svg>")
    return "".join(out)


def c_allimage(st, top=None, left=None, size=104):
    pos = f' style="top:{top}px; left:{left}px; width:{size}px; height:{size}px"' if top is not None else f' style="width:{size}px; height:{size}px"'
    return (f'<div class="slot"{pos} role="img" aria-label="{st["alllab"]}">{multi_rings(st["rings"], size)}'
            f'<span class="ringlow" style="color:{st["lowc"]}">{st["low"]}</span></div>')


WSTATE = {"connected": "normal", "charging": "normal", "low": "normal", "notconnected": "normal", "nodata": "normal", "ambient": "normal",
          "watchcharging": "charging"}
PSTATE = {"connected": "normal", "charging": "charging", "low": "low", "notconnected": "away", "nodata": "normal", "ambient": "normal"}


def c_combined(st, k):
    """How a combined-mode face (Analog M4 and the Amoled Watchfaces family) draws our phone complication:
    [watch icon from the ambient-image field] [face's own watch %] [phone state icon] [our text]."""
    from common import sicon
    ptxt = st["ptext"] + (" 1h" if k == "notconnected" else "")
    stale = " stale" if k in ("notconnected", "nodata", "ambient") else ""
    tint = st["pc"]
    return (f'<div class="long{stale}" style="width:352px; gap:8px" role="img" aria-label="Watch 100%, {st["lab"]}">'
            f'<span style="display:inline-flex; color:{tint}">{sicon("watch", WSTATE[k], 26)}</span><span class="long__text">100%</span>'
            f'<span style="width:6px"></span><span style="display:inline-flex; color:{tint}">{sicon("phone", PSTATE[k], 26)}</span>'
            f'<span class="long__text">{ptxt}</span></div>')


def c_acc(st, k):
    """Lowest connected accessory: its own icon with state, level, its type as the title."""
    from common import sicon
    if k in ("notconnected", "nodata"):
        return (f'<div class="slot stale" role="img" aria-label="Accessories unknown while the phone is away"><span class="slot__in">'
                f'{sicon("controller", "away", 26)}<span class="slot__text">12%</span><span class="slot__title">{"1h ago" if k == "notconnected" else "--"}</span></span></div>')
    col = "#9e9e9e" if k == "ambient" else "var(--w-error)"
    return (f'<div class="slot" role="img" aria-label="Controller 12%, low"><span class="slot__in"><span style="display:inline-flex; color:{col}">'
            f'{sicon("controller", "low", 26)}</span><span class="slot__text">12%</span><span class="slot__title">controller</span></span></div>')


def c_image(phone, watch, center, phone_color, top=None, left=None, lab=""):
    pos = f' style="top:{top}px; left:{left}px"' if top is not None else ""
    return (f'<div class="slot"{pos} role="img" aria-label="{lab}">{two_rings(phone, watch, phone_color)}'
            f'<span class="slot__in"><span class="slot__text" style="font-family:Archivo; font-stretch:90%">{center}</span></span></div>')


# ------------------------------------------------------------------ states
STATES = {
    # phone pct, phone text, ranged title, phone icon, phone colour, combined short text, combined title, long text, long title, watch pct
    "connected": dict(p=82, ptext="82%", ptitle="", pic="phone", pc="var(--w-primary)", stext="82 ⌚100", stitle="phone·watch",
                      ltext="📱82  ⌚100", ltitle="30% at 23:40", otext="🎮12🪫  🎧58", otitle="lowest first", w=100, lab="Phone 82%, watch 100%"),
    "charging": dict(p=64, ptext="64%", ptitle="", pic="bolt", pc="var(--w-primary)", stext="64⚡⌚100", stitle="charging",
                     ltext="📱64⚡  ⌚100", ltitle="80% at 19:52", otext="🎮12🪫  🎧58", otitle="lowest first", w=100, lab="Phone 64% charging, watch 100%"),
    "low": dict(p=9, ptext="9%", ptitle="low", pic="low", pc="var(--w-error)", stext="9🪫⌚100", stitle="phone low",
                ltext="📱9🪫  ⌚100", ltitle="Charge the phone", otext="🎮12🪫  🎧58", otitle="lowest first", w=100, lab="Phone 9% low, watch 100%"),
    "notconnected": dict(p=82, ptext="82%", ptitle="1h ago", pic="unlinked", pc="var(--w-stale)", stext="82 ⌚100", stitle="1h ago",
                         ltext="📵82  ⌚100", ltitle="Phone not connected · 1h ago", otext="🎮12  🎧58", otitle="from the phone, 1h ago", w=100, lab="Phone 82% one hour ago, not connected; watch 100%"),
    "ambient": dict(p=82, ptext="82%", ptitle="", pic="phone", pc="#9e9e9e", stext="82 ⌚100", stitle="phone·watch",
                    ltext="📱82  ⌚100", ltitle="30% at 23:40", otext="🎮12🪫  🎧58", otitle="lowest first", w=100, lab="Always-on: phone 82%, watch 100%"),
    "nodata": dict(p=0, ptext="--%", ptitle="", pic="phone", pc="var(--w-stale)", stext="-- ⌚100", stitle="phone·watch",
                   ltext="📱--  ⌚100", ltitle="Waiting for the phone", otext="--", otitle="waiting for the phone", w=100, lab="No phone reading yet, watch 100%"),
}

FACE = """<div class="b wear wr face" data-pal="[[pal]]" data-theme="dark" data-text="[[text]]" data-lang="en" dir="ltr" data-frame="watch">
<p class="face__date">Sat 28 Nov</p><p class="face__time">19:24</p>{slots}</div>"""


def face_template() -> str:
    parts = []
    for k, st in STATES.items():
        stale = " stale" if k in ("notconnected", "nodata") else ""
        slots = (c_ranged(st["p"], st["ptext"], st["pic"], st["pc"], st["ptitle"], top=146, left=24, lab=f"Phone battery, {st['lab']}")
                 + c_image(st["p"], st["w"], st["ptext"].replace("%", ""), st["pc"], top=146, left=140, lab=st["lab"])
                 + c_short("100%", "watch", "watch", top=146, left=256, lab="Watch battery 100%")
                 + c_long(st["ltext"], st["ltitle"], "unlinked" if k == "notconnected" else "devices", top=282, lab=st["lab"], cls=stale.strip(), top_=260))
        parts.append(f'<sc-if value="[[st_{k}]]" hint-placeholder-val="[[{str(k == "connected").lower()}]]">{slots}</sc-if>')
    return FACE.replace("{slots}", "".join(parts))


def face_vals(data: str, lang: str, state: str) -> dict:
    return {f"st_{k}": k == state for k in STATES}


BOARDS.append({"name": "WFace", "title": "Complications on a watch face", "page": "watch", "template": face_template(),
               "vals": face_vals, "states": list(STATES), "wear": True, "size": (384, 384), "data_opts": ("demo",),
               "css": kit.CSS + CSS})

# ------------------------------------------------------------------ spec sheet
ALL = {'connected': {'alltext': '📱82 ⌚100 🎮12\U0001faab', 'alltitle': '🎧58 · 30% at 23:40', 'rings': [(82, 'var(--w-primary)', 'phone'), (100, 'var(--w-tertiary)', 'watch'), (12, 'var(--w-error)', 'controller'), (58, 'var(--w-tertiary)', 'buds')], 'low': '12', 'lowc': 'var(--w-error)', 'alllab': 'All devices: phone 82, watch 100, controller 12 low, buds 58'}, 'charging': {'alltext': '📱64⚡ ⌚100 🎮12\U0001faab', 'alltitle': '🎧58 · 80% at 19:52', 'rings': [(64, 'var(--w-primary)', 'phone'), (100, 'var(--w-tertiary)', 'watch'), (12, 'var(--w-error)', 'controller'), (58, 'var(--w-tertiary)', 'buds')], 'low': '12', 'lowc': 'var(--w-error)', 'alllab': 'All devices: phone 64 charging, watch 100, controller 12 low, buds 58'}, 'low': {'alltext': '📱9\U0001faab ⌚100 🎮12\U0001faab', 'alltitle': '🎧58 · charge the phone', 'rings': [(9, 'var(--w-error)', 'phone'), (100, 'var(--w-tertiary)', 'watch'), (12, 'var(--w-error)', 'controller'), (58, 'var(--w-tertiary)', 'buds')], 'low': '9', 'lowc': 'var(--w-error)', 'alllab': 'All devices: phone 9 low, watch 100, controller 12 low, buds 58'}, 'notconnected': {'alltext': '📵82 1h ⌚100', 'alltitle': '🎮12 🎧58 · as of 1h ago', 'rings': [(82, 'var(--w-stale)', 'phone'), (100, 'var(--w-tertiary)', 'watch'), (12, 'var(--w-stale)', 'controller'), (58, 'var(--w-stale)', 'buds')], 'low': '1h', 'lowc': 'var(--w-stale)', 'alllab': 'Phone not connected, last 82 one hour ago, watch 100'}, 'nodata': {'alltext': '📱-- ⌚100', 'alltitle': 'Waiting for the phone', 'rings': [(0, 'var(--w-stale)', 'phone'), (100, 'var(--w-tertiary)', 'watch'), (0, 'var(--w-stale)', 'controller'), (0, 'var(--w-stale)', 'buds')], 'low': '--', 'lowc': 'var(--w-stale)', 'alllab': 'No phone reading yet, watch 100'}, 'ambient': {'alltext': '📱82 ⌚100 🎮12\U0001faab', 'alltitle': '🎧58 · 30% at 23:40', 'rings': [(82, '#9e9e9e', 'phone'), (100, '#9e9e9e', 'watch'), (12, '#9e9e9e', 'controller'), (58, '#9e9e9e', 'buds')], 'low': '12', 'lowc': '#9e9e9e', 'alllab': 'All devices: phone 82, watch 100, controller 12 low, buds 58'}}
for _k, _v in ALL.items():
    STATES[_k].update(_v)
    # curved slots hold about 16 characters: phone, watch, then the lowest accessory; the healthiest ones drop first
    STATES[_k]["curved"] = " ".join(_v["alltext"].split(" ")[:3])

COLS = [("connected", "Connected"), ("charging", "Charging"), ("low", "Low"), ("notconnected", "Not connected"), ("nodata", "No reading yet"), ("ambient", "Always-on")]


def spec_template() -> str:
    cells = ['<h2>Complications</h2><p class="intro">Every type the app provides, in every state. The face draws text in its own '
             'font and colours; we supply the values, the monochrome icon, the colour ramp and the two-ring image. Icons are Material Symbols Rounded with the state in the icon: a bolt badge when charging, a ! badge when low, the '
             '"off" symbol when out of range (never a bolt unless the reading is live). Icons carry a tint the face keeps; ages and '
             'countdowns are time-dependent text. No symbols inside text: a face can only place our icons from the icon fields. '
             'Phone + watch uses the combined mode that Analog M4 and Phone Battery Complication share.</p>',
             '<span></span>'] + [f'<span class="spec__col">{lab}</span>' for _, lab in COLS]
    rows = [
        ("Phone · RANGED_VALUE", "value 0–100, state icon, text, one-colour ramp",
         lambda s, k: c_ranged(s["p"], s["ptext"], s["pic"], s["pc"], s["ptitle"], lab=s["lab"])),
        ("Phone · SHORT_TEXT", "state icon + level; title is often hidden by the face",
         lambda s, k: c_short(s["ptext"], s["ptitle"] or "phone", s["pic"], lab=s["lab"], cls="stale" if k in ("notconnected", "nodata") else "", tint=s["pc"])),
        ("Phone · MONOCHROMATIC_IMAGE", "state icon only, tinted: for icon rows",
         lambda s, k: f'<div class="slot" style="width:72px; height:72px; background:transparent" role="img" aria-label="{s["lab"]}"><span style="color:{s["pc"]}; display:inline-flex">{pic(s["pic"], 40)}</span></div>'),
        ("Phone + watch · LONG_TEXT, combined mode", "text starts with U+FEFF; watch icon in the ambient-image field. Faces that support it draw watch + phone",
         lambda s, k: c_combined(s, k)),
        ("Phone · LONG_TEXT, other faces", "the same data on a face without combined mode",
         lambda s, k: c_long(s["ptext"] + (" · 1h" if k == "notconnected" else ""), s["ltitle"], s["pic"], lab=s["lab"],
                             cls="stale" if k in ("notconnected", "nodata") else "")),
        ("Lowest accessory · SHORT_TEXT", "the lowest connected accessory, with its own state icon",
         lambda s, k: c_acc(s, k)),
        ("All devices · SMALL_IMAGE", "our bitmap: an arc per device, phone outermost, its symbol at the arc start; lowest level in the middle",
         lambda s, k: c_allimage(s)),
    ]
    for name, sub, fn in rows:
        cells.append(f'<p class="spec__row">{name}<small>{sub}</small></p>')
        for k, _ in COLS:
            cells.append(f'<div class="cell">{fn(STATES[k], k)}</div>')
    return (f'<div class="b wear spec" data-pal="[[pal]]" data-theme="dark" data-text="[[text]]" data-lang="en" dir="ltr" data-frame="spec">'
            f'{"".join(cells)}</div>')


BOARDS.append({"name": "WComplications", "title": "Complication types and states", "page": "watch", "template": spec_template(),
               "vals": face_vals, "wear": True, "size": (2300, 1530), "data_opts": ("demo",), "css": kit.CSS + CSS})

# ------------------------------------------------------------------ tile
TILE = f"""<div class="b wear wr" data-pal="[[pal]]" data-theme="dark" data-text="[[text]]" data-lang="[[lang]]" dir="[[dir]]" lang="[[lang]]" data-frame="watch">
<p class="tile__title">[[s.batteries]]</p><p class="tile__sub">[[sub]]</p>
<div class="tgrid"><sc-for list="[[cells]]" as="d" hint-placeholder-count="4"><div class="tcell" role="img" aria-label="[[d.aria]]">
<span class="ring"><sc-if value="[[d.live]]" hint-placeholder-val="[[true]]">[[RING]]</sc-if><span class="ring__ic sicon" style="color:[[d.color]]">{icon_all(30)}{state_badges("d")}</span></span>
<span style="min-width:0"><span class="tcell__pct" style="display:block">[[d.pct]]</span><span class="tcell__lab" style="display:block">[[d.lab]]</span></span></div></sc-for></div>
<a class="edge" href="WApp.dc.html">[[s.open]]</a>
</div>"""


def ring_markup() -> str:
    """A ring per cell needs the level, so it is drawn from CSS conic-gradient-free SVG using a dasharray variable."""
    size, stroke = 72, 7
    r = size / 2 - stroke / 2 - 2
    c = 2 * math.pi * r
    return (f'<svg class="arc" width="{size}" height="{size}" viewBox="0 0 {size} {size}" aria-hidden="true">'
            f'<circle cx="{size/2}" cy="{size/2}" r="{r:.1f}" fill="none" stroke="var(--w-track)" stroke-width="{stroke}"/>'
            f'<circle cx="{size/2}" cy="{size/2}" r="{r:.1f}" fill="none" stroke="{{{{ d.color }}}}" stroke-width="{stroke}" stroke-linecap="round" '
            f'stroke-dasharray="{{{{ d.dash }}}} {c:.1f}" transform="rotate(-90 {size/2} {size/2})"/></svg>')


TILE = TILE.replace("[[RING]]", ring_markup())
RING_C = 2 * math.pi * (72 / 2 - 7 / 2 - 2)

COLOR = {"phone": "var(--w-primary)", "accessory": "var(--w-tertiary)", "low": "var(--w-error)", "stale": "var(--w-stale)", "none": "var(--w-stale)"}


def tile_cells(data: str, lang: str, state: str) -> list[dict]:
    from common import ic_flags
    s = D.strings(lang)
    p = D.phone(data)
    rows = D.expand(D.raw_devices(data), lang, keep_case=False)
    phone_conn = state != "notconnected"
    out = []
    pfam = "stale" if not phone_conn else ("low" if p["lvl"] <= D.LOW else "phone")
    flags0 = {"sg_bolt": p["state"] == "chg", "sg_low": pfam == "low", "sg_unlinked": pfam == "stale"}
    out.append({**flags0, "pct": f'{p["lvl"]}%', "lab": s["phone"] if phone_conn else D.ago(74, lang), "color": COLOR[pfam],
                "dash": f'{RING_C * p["lvl"] / 100:.1f}', "live": True, "aria": f'{s["phone"]} {p["lvl"]}%', **ic_flags("phone")})
    out.append({"sg_bolt": True, "sg_low": False, "sg_unlinked": False, "pct": "100%", "lab": s["watch"], "color": COLOR["accessory"], "dash": f"{RING_C:.1f}", "live": True,
                "aria": f'{s["watch"]} 100%', **ic_flags("watch")})
    for r in [r for r in rows if r["kind"] != "watch"][:2]:
        fam = D.fam_for(r["lvl"], r["connected"] and phone_conn, r["kind"])
        kinds = {"buds": ("Buds", "ایئربڈز"), "budL": ("Left bud", "بایاں"), "budR": ("Right bud", "دایاں"), "controller": ("Controller", "کنٹرولر"),
                 "headphones": ("Headphones", "ہیڈفون"), "keyboard": ("Keyboard", "کی بورڈ"), "stylus": ("Stylus", "اسٹائلس")}
        kl = kinds.get(r["kind"], ("Device", "آلہ"))[0 if lang == "en" else 1]
        lab = kl if r["connected"] and phone_conn else D.ago(r.get("age", 0) or 74, lang)
        out.append({"sg_bolt": r["flags"]["sg_bolt"] and fam != "stale", "sg_low": fam == "low", "sg_unlinked": fam == "stale",
                    "pct": D.pct(r["lvl"]), "lab": lab, "color": COLOR[fam], "dash": f'{RING_C * (r["lvl"] or 0) / 100:.1f}', "live": True,
                    "aria": f'{r["name"]} {D.pct(r["lvl"])}', **ic_flags(r["kind"])})
    return out


def tile_vals(data: str, lang: str, state: str) -> dict:
    s = D.strings(lang)
    sub = ("19:24" if state != "notconnected" else (f'{s["phoneNotConnected"]} · 18:10'))
    return {"s": s, "cells": tile_cells(data, lang, state), "sub": sub}


BOARDS.append({"name": "WTile", "title": "Tile: all devices", "page": "watch", "template": TILE, "vals": tile_vals,
               "states": ["default", "notconnected"], "wear": True, "size": (384, 384), "langs": True, "data_opts": ("demo", "worst"),
               "css": kit.CSS + CSS})

# ------------------------------------------------------------------ app
APP = f"""<div class="b wear wr" data-pal="[[pal]]" data-theme="dark" data-text="[[text]]" data-lang="[[lang]]" dir="[[dir]]" lang="[[lang]]" data-frame="watch">
<div class="wlist">
<p class="wlist__h">[[s.batteries]]</p>
<sc-if value="[[nc]]" hint-placeholder-val="[[false]]"><div class="wbanner" role="status">{icon("unlinked")}<span>[[ncText]]</span></div></sc-if>
<a class="wcard wfill wf-[[ph.fam]]" href="WAppPhone.dc.html" style="--lvl: [[ph.lvl]]" aria-label="[[ph.aria]]">
<span class="wcard__top">{icon("phone")}<span dir="auto">[[ph.name]]</span></span><span class="wcard__pct">[[ph.pct]]</span><span class="wcard__line">[[ph.line]]</span></a>
<sc-for list="[[rows]]" as="d" hint-placeholder-count="2"><a class="wrow wfill wf-[[d.fam]]" href="WApp.dc.html" style="--lvl: [[d.lvl]]" aria-label="[[d.aria]]">
<span class="sicon" style="--knock: var(--wf)">{icon_all(26)}{state_badges("d")}</span><span class="wrow__name"><span dir="auto" style="display:block; overflow:hidden; text-overflow:ellipsis">[[d.name]]</span><small>[[d.line]]</small></span><span class="wrow__pct">[[d.pct]]</span></a></sc-for>
</div>
<button class="edge" type="button" style="border:0">{icon("refresh")}<span class="sr">[[s.refresh]]</span></button>
</div>"""


def app_vals(data: str, lang: str, state: str) -> dict:
    s = D.strings(lang)
    p = D.phone(data)
    nc = state == "notconnected"
    pfam = "stale" if nc else ("low" if p["lvl"] <= D.LOW else "phone")
    if nc:
        line = f'{s["notConnected"]} · {D.ago(74, lang)}'
    elif p.get("shutdown"):
        line = "Plug in now" if lang == "en" else "ابھی چارج کریں"
    else:
        line = f'30% at {p["next30"]}' if lang == "en" else f'{p["next30"]} پر 30%'
    rows = []
    for r in D.expand(D.raw_devices(data), lang, keep_case=False):
        conn = r["connected"] and not nc
        if r["kind"] == "watch":
            continue
        rr = dict(r)
        if not conn and r["connected"]:
            rr["line"] = f'{s["lastUpdate"]} 18:10' if lang == "en" else f'{s["lastUpdate"]} 18:10'
        pl = D.pill(rr, lang)
        pl["fam"] = D.fam_for(r["lvl"], conn, r["kind"])
        rows.append(pl)
    ph = {"fam": pfam, "lvl": p["lvl"], "pct": f'{p["lvl"]}%', "name": p["name"], "line": line, "aria": f'{p["name"]} {p["lvl"]}%, {line}'}
    return {"s": s, "nc": nc, "ncText": f'{s["phoneNotConnected"]} · {s["lastUpdate"]} 18:10', "ph": ph, "rows": rows[:3]}


BOARDS.append({"name": "WApp", "title": "Watch app", "page": "watch", "template": APP, "vals": app_vals,
               "states": ["default", "notconnected"], "wear": True, "size": (384, 384), "langs": True, "data_opts": ("demo", "worst"),
               "css": kit.CSS + CSS})

# ------------------------------------------------------------------ phone tile and phone screen on the watch
CSS_PHONE = """
.big { position: absolute; left: 50%; transform: translateX(-50%); display: grid; place-items: center; }
.big svg.arc { position: absolute; inset: 0; }
.big__in { position: relative; display: flex; flex-direction: column; align-items: center; gap: 2px; text-align: center; }
.big__in svg { width: 30px; height: 30px; }
.big__pct { font: 600 var(--t28)/1 "Archivo", sans-serif; font-stretch: 96%; letter-spacing: -1px; }
.big__sub { font: 500 var(--t11)/1.2 "Archivo", sans-serif; color: var(--w-on-surface-variant); }
.under { position: absolute; left: 60px; right: 60px; text-align: center; font: 600 var(--t13)/1.25 "Archivo", sans-serif; }
.under small { display: block; font: 500 var(--t11)/1.25 "Archivo", sans-serif; color: var(--w-on-surface-variant); }
.wear[data-text="124"] .big__sub, .wear[data-text="124"] .under small { display: none; }
.wear[data-text="124"] .big__in svg { display: none; }
.wfacts { position: absolute; left: 40px; right: 40px; top: 300px; display: flex; gap: 6px; justify-content: center; }
.wfact { border-radius: 26px; background: var(--w-surface-container); padding: 10px 16px; font: 600 var(--t12)/1.1 "Archivo", sans-serif; text-align: center; }
.wfact small { display: block; font: 500 var(--t10)/1.2 "Archivo", sans-serif; color: var(--w-on-surface-variant); }
"""

PHONE_STATES = {
    "default": dict(p=82, pct="82%", ic="phone", color="var(--w-primary)", sub="Discharging", l1="30% at 23:40", l2="in 4 h 16 m · watch 100%"),
    "charging": dict(p=64, pct="64%", ic="bolt", color="var(--w-primary)", sub="+1,612 mA", l1="80% at 19:52", l2="full 20:35 · alarm on"),
    "notconnected": dict(p=82, pct="82%", ic="unlinked", color="var(--w-stale)", sub="1 h ago", l1="Phone not connected", l2="Last update 18:10"),
}


def phone_tile() -> str:
    parts = []
    for k, st in PHONE_STATES.items():
        parts.append(f'<sc-if value="[[st_{k}]]" hint-placeholder-val="[[{str(k == "default").lower()}]]">'
                     f'<div class="big" style="top:62px; width:148px; height:148px" role="img" aria-label="Phone {st["pct"]}, {st["l1"]}">{arc(st["p"], 148, 11, st["color"])}'
                     f'<span class="big__in">{pic(st["ic"])}<span class="big__pct">{st["pct"]}</span><span class="big__sub">{st["sub"]}</span></span></div>'
                     f'<p class="under" style="top:214px">{st["l1"]}<small>{st["l2"]}</small></p></sc-if>')
    return (f'<div class="b wear wr" data-pal="[[pal]]" data-theme="dark" data-text="[[text]]" data-lang="en" dir="ltr" data-frame="watch">'
            f'<p class="tile__title" style="top:26px">Pixel 8</p>{"".join(parts)}'
            f'<a class="edge" href="WAppPhone.dc.html">Open</a></div>')


def phone_screen() -> str:
    parts = []
    for k, st in PHONE_STATES.items():
        facts = ('<div class="wfacts"><span class="wfact">31.4 °C<small>temp</small></span><span class="wfact">87%<small>health</small></span></div>'
                 if k != "notconnected" else '<div class="wfacts"><span class="wfact">18:10<small>last update</small></span></div>')
        parts.append(f'<sc-if value="[[st_{k}]]" hint-placeholder-val="[[{str(k == "default").lower()}]]">'
                     f'<div class="big" style="top:58px; width:150px; height:150px" role="img" aria-label="Phone {st["pct"]}">{arc(st["p"], 150, 11, st["color"], sweep=360)}'
                     f'<span class="big__in">{pic(st["ic"])}<span class="big__pct">{st["pct"]}</span></span></div>'
                     f'<p class="under" style="top:216px">{st["l1"]}<small>{st["l2"]}</small></p>{facts}</sc-if>')
    return (f'<div class="b wear wr" data-pal="[[pal]]" data-theme="dark" data-text="[[text]]" data-lang="en" dir="ltr" data-frame="watch">'
            f'<p class="tile__title" style="top:34px; pointer-events:none">Pixel 8</p>{"".join(parts)}</div>')


def phone_vals(data: str, lang: str, state: str) -> dict:
    return {f"st_{k}": k == state for k in PHONE_STATES}


BOARDS.append({"name": "WTilePhone", "title": "Tile: phone", "page": "watch", "template": phone_tile(), "vals": phone_vals,
               "states": list(PHONE_STATES), "wear": True, "size": (384, 384), "data_opts": ("demo",), "css": kit.CSS + CSS + CSS_PHONE})
BOARDS.append({"name": "WAppPhone", "title": "Watch app: phone", "page": "watch", "template": phone_screen(), "vals": phone_vals,
               "states": list(PHONE_STATES), "wear": True, "size": (384, 384), "data_opts": ("demo",), "css": kit.CSS + CSS + CSS_PHONE})

# ------------------------------------------------------------------ on a face laid out like Rehan's (edge arcs, curved text, 2x2 squares)
# From the watch (adb dumpsys, 28 Nov): slot 13 curved LONG_TEXT = Phone Battery Complication (watch + phone in one line, separate
# ambient icon); Fitbit tints its monochrome icons and the face keeps the tint; edge arcs take a one-colour colorRamp from the
# provider; prayer times uses TimeDifferenceText, which the face keeps current without pushes.
CSS_MY = """
.my svg.layer { position: absolute; inset: 0; }
.my text { font-family: "Roboto Flex", "Noto Emoji", sans-serif; font-weight: 600; }
.sqs { position: absolute; left: 82px; top: 82px; width: 220px; height: 220px; display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.sqs > div { border-radius: 30px; background: var(--w-surface-container); display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 2px;
  font: 600 var(--t13)/1.1 "Roboto Flex", "Noto Emoji", sans-serif; font-stretch: 85%; text-align: center; }
.sqs small { font: 500 var(--t10)/1.1 "Roboto Flex", "Noto Emoji", sans-serif; color: var(--w-on-surface-variant); }
.sqs svg { width: 26px; height: 26px; }
.sqs .slot svg.arc { width: 100%; height: 100%; }
.sqs .slot { position: relative; background: transparent; }
.ctx { color: var(--w-on-surface-variant); }
.sqs .sqv { font: 600 var(--t15)/1.05 "Roboto Flex", "Noto Emoji", sans-serif; font-stretch: 85%; white-space: nowrap; }
.amb .sqs > div { background: transparent; box-shadow: inset 0 0 0 2px #3a3a3a; }
.amb .sqs > div, .amb .sqs small { color: #bdbdbd; }
.bot { position: absolute; left: 0; right: 0; bottom: 18px; display: flex; justify-content: center; gap: 16px; }
.bot svg { width: 26px; height: 26px; }
"""

MY = {
    # pct, tint (icon + arc colour ramp), icon, square text, square title, curved long text, arc label
    "connected": dict(p=82, tint="var(--w-primary)", ic="phone", sq="82%", sqt="30% in 4h16", lt="📱82  ⌚100", ot="🎮12🪫  🎧58", arc="82"),
    "charging": dict(p=64, tint="var(--w-primary)", ic="bolt", sq="64%", sqt="80% 19:52", lt="📱64⚡  ⌚100", ot="🎮12🪫  🎧58", arc="64"),
    "low": dict(p=9, tint="var(--w-error)", ic="low", sq="9%", sqt="charge now", lt="📱9🪫  ⌚100", ot="🎮12🪫  🎧58", arc="9"),
    "notconnected": dict(p=82, tint="var(--w-stale)", ic="unlinked", sq="82%", sqt="1h ago", lt="📵82 1h  ⌚100", ot="🎮12  🎧58 · 1h", arc="82"),
    "watchcharging": dict(p=82, tint="var(--w-primary)", ic="phone", sq="82%", sqt="30% in 4h16", lt="", ot="", arc="82"),
    "ambient": dict(p=82, tint="#bdbdbd", ic="phone", sq="82%", sqt="30% in 4h16", lt="📱82  ⌚100", ot="🎮12🪫  🎧58", arc="82"),
}


def _pt(r, deg, c=192):
    a = math.radians(deg)
    return c + r * math.cos(a), c + r * math.sin(a)


def edge_arc(start, end, pct, color, label, r=176, w=13, track="var(--w-track)", amb=False):
    """Bezel arc from start to end degrees (clockwise, 0 = 3 o'clock), filled to pct, value label at the fill end."""
    x1, y1 = _pt(r, start); x2, y2 = _pt(r, end)
    span = end - start
    full = f'M{x1:.1f} {y1:.1f} A{r} {r} 0 0 1 {x2:.1f} {y2:.1f}'
    fe = start + span * pct / 100
    fx, fy = _pt(r, fe)
    fill = f'M{x1:.1f} {y1:.1f} A{r} {r} 0 0 1 {fx:.1f} {fy:.1f}'
    lx, ly = _pt(r - 30, fe)
    out = (f'<path d="{full}" fill="none" stroke="{track}" stroke-width="{w}" stroke-linecap="round"/>'
           + (f'<path d="{fill}" fill="none" stroke="{color}" stroke-width="{w}" stroke-linecap="round"/>' if pct > 0 else "")
           + f'<circle cx="{fx:.1f}" cy="{fy:.1f}" r="{w / 2 + 3}" fill="{"#000" if amb else "#fff"}" stroke="{color}" stroke-width="3"/>'
           + f'<text x="{lx:.1f}" y="{ly + 7:.1f}" text-anchor="middle" font-size="22" fill="{color}">{label}</text>')
    return out


def curved(text, start, end, r, color, uid, size=22, bottom=False):
    """Text along the bezel. Bottom text runs counter-clockwise so it reads upright."""
    if bottom:
        x1, y1 = _pt(r, end); x2, y2 = _pt(r, start)
        d = f'M{x1:.1f} {y1:.1f} A{r} {r} 0 0 0 {x2:.1f} {y2:.1f}'
    else:
        x1, y1 = _pt(r, start); x2, y2 = _pt(r, end)
        d = f'M{x1:.1f} {y1:.1f} A{r} {r} 0 0 1 {x2:.1f} {y2:.1f}'
    return (f'<defs><path id="{uid}" d="{d}"/></defs><text font-size="{size}" fill="{color}" style="font-stretch:85%">'
            f'<textPath href="#{uid}" startOffset="50%" text-anchor="middle">{text}</textPath></text>')


def svg_state_icon(kind: str, state: str, size: float, color: str) -> str:
    """The state icon as SVG elements centred on (0,0), for placing along a curve."""
    from common import ICON_PATHS, ICON_VB, MS_VIEWBOX, OFF, DEVICE_ICON
    name = DEVICE_ICON.get(kind, kind)
    if state == "away" and name in OFF:
        name, state = OFF[name], "normal"
    h = size / 2
    out = f'<svg x="{-h}" y="{-h}" width="{size}" height="{size}" viewBox="{ICON_VB.get(name, MS_VIEWBOX)}" fill="{color}">{ICON_PATHS[name]}</svg>'
    if state in ("charging", "low"):
        b = size * .58
        bx, by = h * .55, h * .5
        glyph = ('<path d="M12.6 7.2 9.2 12.5h2.6l-.7 4.3 3.7-5.4H12.2z" fill="#000"/>' if state == "charging" else
                 '<path d="M12 7.8v4.9" stroke="#000" stroke-width="2.4" stroke-linecap="round"/><circle cx="12" cy="16.1" r="1.4" fill="#000"/>')
        out += (f'<svg x="{bx - b / 2}" y="{by - b / 2}" width="{b}" height="{b}" viewBox="0 0 24 24"><circle cx="12" cy="12" r="12" fill="#000"/>'
                f'<circle cx="12" cy="12" r="9.5" fill="{color}"/>{glyph}</svg>')
    return out


def combined_curve(items, mid: float, r: float, color: str, uid: str, font: int = 21, icon_px: int = 24) -> str:
    """Analog M4's combined mode along the bottom-left curve: items run counter-clockwise (reading downward), upright.
    items: ("icon", kind, state) | ("text", str) | ("gap", px)."""
    widths = []
    for it in items:
        widths.append(icon_px if it[0] == "icon" else it[1] if it[0] == "gap" else len(it[1]) * font * 0.56)
    span = sum(widths) / r
    a = math.radians(mid) + span / 2
    out = []
    for i, (it, w) in enumerate(zip(items, widths)):
        da = w / r
        if it[0] == "icon":
            ac = a - da / 2
            x, y = 192 + (r - font * .36) * math.cos(ac), 192 + (r - font * .36) * math.sin(ac)
            out.append(f'<g transform="translate({x:.1f} {y:.1f}) rotate({math.degrees(ac) - 90:.1f})">{svg_state_icon(it[1], it[2], icon_px, color)}</g>')
        elif it[0] == "text":
            x1, y1 = 192 + r * math.cos(a), 192 + r * math.sin(a)
            x2, y2 = 192 + r * math.cos(a - da - .2), 192 + r * math.sin(a - da - .2)
            out.append(f'<defs><path id="{uid}{i}" d="M{x1:.1f} {y1:.1f} A{r} {r} 0 0 0 {x2:.1f} {y2:.1f}"/></defs>'
                       f'<text font-size="{font}" fill="{color}"><textPath href="#{uid}{i}">{it[1]}</textPath></text>')
        a -= da
    return "".join(out)


def my_face() -> str:
    parts = []
    for k, st in MY.items():
        amb = k == "ambient"
        ctx = "#9e9e9e" if amb else "var(--w-on-surface-variant)"
        svg = (f'<svg class="layer" width="384" height="384" viewBox="0 0 384 384" aria-hidden="true">'
               + edge_arc(186, 262, st["p"], st["tint"], st["arc"], amb=amb, track="#222" if amb else "var(--w-track)")
               + edge_arc(8, 84, 44, ctx, "", amb=amb, track="#222" if amb else "var(--w-track)")
               + curved("Isha  in 1h 12m", -78, -12, 160, ctx, f"tr{k}", size=20)
               + combined_curve([("icon", "watch", WSTATE[k]), ("gap", 4), ("text", "100%"), ("gap", 12),
                                 ("icon", "phone", PSTATE.get(k, "normal")), ("gap", 4), ("text", st["sq"] + (" 1h" if k == "notconnected" else ""))],
                                147, 166, st["tint"], f"cb{k}", font=20, icon_px=23)
               + '</svg>')
        icon_tint = f'<span style="color:{st["tint"]}; display:inline-flex">{pic(st["ic"])}</span>'
        sqs = (f'<div class="sqs">'
               f'<div class="ctx"><small>Sat</small><span class="sqv">28 Nov</span></div>'
               f'<div role="img" aria-label="Phone {st["sq"]}, {st["sqt"]}">{icon_tint}<span class="sqv" style="color:{"#bdbdbd" if amb else "var(--w-on-surface)"}">{st["sq"]}</span></div>'
               f'<div class="ctx"><span class="sqv">10°</span></div>'
               f'<div style="position:relative">{c_allimage(STATES.get(k, STATES["connected"]), size=96)}</div></div>')
        bot = f'<div class="bot" style="color:#7d7d7d">{icon("chart")}<span style="color:{st["tint"]}; display:inline-flex">{pic(st["ic"])}</span>{icon("bolt") if not amb else ""}</div>'
        parts.append(f'<sc-if value="[[st_{k}]]" hint-placeholder-val="[[{str(k == "connected").lower()}]]"><div class="{"amb" if amb else ""}" style="position:absolute; inset:0">{svg}{sqs}{bot}</div></sc-if>')
    return (f'<div class="b wear wr my" data-pal="[[pal]]" data-theme="dark" data-text="[[text]]" data-lang="en" dir="ltr" data-frame="watch">'
            f'{"".join(parts)}</div>')


def my_vals(data: str, lang: str, state: str) -> dict:
    return {f"st_{k}": k == state for k in MY}


BOARDS.append({"name": "WMyFace", "title": "Complications on a face like yours", "page": "watch", "template": my_face(), "vals": my_vals,
               "states": list(MY), "wear": True, "size": (384, 384), "data_opts": ("demo",), "css": kit.CSS + CSS + CSS_MY})
