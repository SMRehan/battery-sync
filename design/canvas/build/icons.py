"""Icon set board and app icon board. The app mark: two pills filled to different levels (phone over accessory)."""
from __future__ import annotations

import kit
from common import ICON_PATHS, icon, sicon

BOARDS: list[dict] = []
_uid = [0]


def app_mark(size: int = 108, *, mono: bool = False, mask: str = "squircle", bg: bool = True) -> str:
    """Adaptive icon drawn on the 108dp canvas. Foreground stays inside the 66dp safe zone (21..87)."""
    _uid[0] += 1
    u = f"m{_uid[0]}"
    shape = {"circle": '<circle cx="54" cy="54" r="54"/>',
             "squircle": '<path d="M54 0C88 0 108 20 108 54S88 108 54 108 0 88 0 54 20 0 54 0z"/>',
             "square": '<rect width="108" height="108" rx="24"/>', "none": '<rect width="108" height="108"/>'}[mask]
    if mono:
        bgc, t1, f1, t2, f2 = "var(--mono-bg, #1f201c)", "var(--mono-fg, #c6c7ba)", "var(--mono-fg, #c6c7ba)", "var(--mono-fg, #c6c7ba)", "var(--mono-fg, #c6c7ba)"
        o_track = ' opacity=".35"'
    else:
        bgc, t1, f1, t2, f2 = "var(--p90)", "var(--p80)", "var(--p40)", "var(--t80)", "var(--t40)"
        o_track = ""
    pill1 = '<rect x="23" y="33" width="62" height="19" rx="9.5"/>'
    pill2 = '<rect x="23" y="56" width="62" height="19" rx="9.5"/>'
    return (f'<svg class="mark" width="{size}" height="{size}" viewBox="0 0 108 108" role="img" aria-label="battery-sync">'
            f'<defs><clipPath id="{u}s">{shape}</clipPath><clipPath id="{u}a">{pill1}</clipPath><clipPath id="{u}b">{pill2}</clipPath></defs>'
            f'<g clip-path="url(#{u}s)">' + (f'<rect width="108" height="108" fill="{bgc}"/>' if bg else "") +
            f'<g fill="{t1}"{o_track}>{pill1}</g><rect x="23" y="33" width="47" height="19" fill="{f1}" clip-path="url(#{u}a)"/>'
            f'<g fill="{t2}"{o_track}>{pill2}</g><rect x="23" y="56" width="28" height="19" fill="{f2}" clip-path="url(#{u}b)"/>'
            '</g></svg>')


CSS = """
.ib-board { width: 1320px; height: 980px; background: var(--surface); color: var(--on-surface); padding: 48px 56px; display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 40px 56px; align-content: start; }
.ib-board h2 { font: 600 var(--t22)/1.25 "Archivo", sans-serif; margin: 0 0 6px; }
.ib-board .t-sub { margin-bottom: 18px; max-width: 560px; }
.ic-grid { display: grid; grid-template-columns: repeat(5, minmax(0, 1fr)); gap: 10px; }
.ic-cell { background: var(--surface-container); border-radius: 18px; padding: 14px 8px 10px; display: flex; flex-direction: column; align-items: center; gap: 10px;
  font: 500 var(--t13)/1.3 "Archivo", sans-serif; color: var(--on-surface-variant); text-align: center; }
.ic-cell svg { color: var(--on-surface); }
.ic-pair { display: flex; gap: 14px; align-items: center; }
.ic-big svg { width: 40px; height: 40px; }
.mx { display: grid; grid-template-columns: 110px repeat(4, minmax(0, 1fr)); gap: 6px; align-items: center; }
.mx__h { font: 600 var(--t13)/1.2 "Archivo", sans-serif; color: var(--on-surface-variant); text-align: center; }
.mx__r { font: 500 var(--t14)/1.2 "Archivo", sans-serif; }
.mx__c { background: var(--surface-container); border-radius: 14px; height: 52px; display: grid; place-items: center; }
.ai-board { width: 1320px; height: 760px; background: var(--surface); color: var(--on-surface); padding: 48px 56px; display: flex; flex-direction: column; gap: 28px; }
.ai-row { display: flex; gap: 40px; align-items: flex-end; flex-wrap: wrap; }
.ai-cell { display: flex; flex-direction: column; gap: 12px; align-items: center; font: 500 var(--t14)/1.3 "Archivo", sans-serif; color: var(--on-surface-variant); text-align: center; }
.ai-wall { border-radius: 28px; padding: 28px; display: flex; gap: 28px; align-items: center; }
"""

DEVICES = [("phone", "Phone"), ("watch", "Watch"), ("budL", "Left bud"), ("budR", "Right bud"), ("buds", "Buds"),
           ("case", "Case"), ("headphones", "Headphones"), ("speaker", "Speaker"), ("car", "Car"), ("controller", "Controller"),
           ("stylus", "Stylus"), ("keyboard", "Keyboard"), ("bluetooth", "Other device")]
STATUS = [("bolt", "Charging"), ("unlinked", "Not connected"), ("low", "Low"), ("heat", "Heat"), ("clock", "Age"),
          ("key", "Privileged"), ("shield", "Health"), ("sync", "Source")]
UI = ["devices", "history", "bell", "settings", "back", "chevron", "trend", "alarm", "tip", "refresh", "copy", "info",
      "offline", "lock", "apps", "nearby", "chart", "external", "more", "check"]


def cell(name: str, label: str) -> str:
    return f'<div class="ic-cell"><span class="ic-pair">{icon(name, 24)}<span class="ic-big">{icon(name, 40)}</span></span>{label}</div>'


def status_cell(name: str, label: str, fam: str) -> str:
    return (f'<div class="ic-cell fam-{fam}"><span class="ic-pair"><span class="sg">{icon(name, 16)}</span>'
            f'<span class="ic-big">{icon(name, 40)}</span></span>{label}</div>')


FAMS = {"bolt": "phone", "unlinked": "stale", "low": "low", "heat": "phone", "clock": "stale", "key": "accessory", "shield": "phone", "sync": "accessory"}

STATES = [("normal", "Normal"), ("charging", "Charging"), ("low", "Low"), ("away", "Not connected")]
MATRIX = ["phone", "watch", "buds", "budL", "case", "headphones", "controller", "keyboard", "stylus", "bluetooth"]
FAMC = {"normal": "var(--primary)", "charging": "var(--primary)", "low": "var(--error)", "away": "var(--outline)"}


def matrix() -> str:
    head = '<span></span>' + "".join(f'<span class="mx__h">{l}</span>' for _, l in STATES)
    rows = []
    for k in MATRIX:
        lab = dict(DEVICES).get(k, k)
        rows.append(f'<span class="mx__r">{lab}</span>' + "".join(
            f'<span class="mx__c" style="color:{FAMC[st]}; --knock: var(--surface-container)">{sicon(k, st, 32)}</span>' for st, _ in STATES))
    return f'<div class="mx">{head}{"".join(rows)}</div>'


ICON_BOARD = f"""<div class="b ib-board" data-theme="[[theme]]" data-pal="[[pal]]" data-text="[[text]]" data-lang="en" data-frame="icons">
<section><h2>Devices</h2><p class="t-sub">The shapes Pixel phones show: earbuds, left/right buds, watch, headphones and stylus from AOSP (Apache 2.0; left/right derived from the AOSP earbuds, the case drawn to match). Everything else is Material Symbols Rounded. Picked from the Bluetooth class and name. No brand logos. Files: design/icons/.</p><div class="ic-grid">{"".join(cell(n, l) for n, l in DEVICES)}</div>
<h2 style="margin-top:28px">Interface</h2><p class="t-sub">Same family. Directional icons mirror in RTL.</p>
<div class="ic-grid" style="grid-template-columns: repeat(10, minmax(0, 1fr))">{"".join(f'<div class="ic-cell" style="padding:12px 4px" title="{n}">{icon(n, 24)}<span class="sr">{n}</span></div>' for n in UI)}</div></section>
<section><h2>State lives in the icon</h2><p class="t-sub">One icon per device carries its state everywhere: app, widgets,
notification, tile, watch app and complications. Charging: bolt badge. Low: ! badge, red. Not connected: the off symbol
(phone, watch) or a slash, grey. Words always accompany it outside complications.</p>{matrix()}</section>
</div>"""

APP_BOARD = f"""<div class="b ai-board" data-theme="[[theme]]" data-pal="[[pal]]" data-text="[[text]]" data-lang="en" data-frame="appicon">
<div><h2 class="num-m">App icon</h2><p class="t-sub" style="max-width:720px">Two pills filled to different levels: the phone
(primary) over an accessory (tertiary), the same shape as the widget. Adaptive icon on a 108dp canvas; the pills stay inside the
66dp safe zone so every launcher mask keeps them whole.</p></div>
<div class="ai-row">
  <div class="ai-cell">{app_mark(192, mask="squircle")}Squircle mask, 192</div>
  <div class="ai-cell">{app_mark(192, mask="circle")}Circle mask, 192</div>
  <div class="ai-cell">{app_mark(192, mask="square")}Rounded square, 192</div>
  <div class="ai-cell">{app_mark(48, mask="circle")}{app_mark(36, mask="circle")}Launcher 48 and 36</div>
  <div class="ai-cell" style="--mono-bg: var(--s90); --mono-fg: var(--s30)">{app_mark(120, mono=True, mask="circle")}Themed (monochrome)</div>
</div>
<div class="ai-row">
  <div class="ai-wall" style="background: var(--p30)">{app_mark(88, mask="circle")}<span style="--mono-bg: var(--p90); --mono-fg: var(--p30)">{app_mark(88, mono=True, mask="circle")}</span><span class="t-label" style="color: var(--p90)">On a dark wallpaper,<br>full colour and themed</span></div>
  <div class="ai-wall" style="background: var(--t90)">{app_mark(88, mask="circle")}<span style="--mono-bg: var(--t30); --mono-fg: var(--t90)">{app_mark(88, mono=True, mask="circle")}</span><span class="t-label" style="color: var(--t30)">On a light wallpaper,<br>full colour and themed</span></div>
  <div class="ai-cell">{app_mark(128, mask="none")}Play Store 512 (full bleed)</div>
</div>
</div>"""


def plain_vals(data: str, lang: str, state: str) -> dict:
    return {}


BOARDS.append({"name": "IIcons", "title": "Icon set", "page": "icons", "template": ICON_BOARD, "vals": plain_vals,
               "size": (1320, 980), "data_opts": ("demo",), "css": kit.CSS + CSS})
BOARDS.append({"name": "IAppIcon", "title": "App icon", "page": "icons", "template": APP_BOARD, "vals": plain_vals,
               "size": (1320, 760), "data_opts": ("demo",), "css": kit.CSS + CSS})
