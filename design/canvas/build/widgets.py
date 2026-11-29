"""Home-screen widgets on a Pixel 8 home screen: small (2x1), row (4x1), hero (4x2), tall (2x3).

Rules (DESIGN.md "Widgets"): phone first, then connected before not connected, then lowest first; buds merge when L/R
differ by <= 24; the case only when low; at most four. Fill from the start edge; phone = primary, others = tertiary.
"""
from __future__ import annotations

import data as D
import kit
from common import icon, icon_all, state_badges
from icons import app_mark

BOARDS: list[dict] = []

CSS = """
.home { width: 412px; height: 915px; position: relative; display: flex; flex-direction: column; color: #fff; }
.home > .wall { position: absolute; inset: 0; z-index: 0; background: var(--s80); overflow: hidden; }
.b[data-theme="dark"].home > .wall { background: var(--s20); }
.wall::before { content: ""; position: absolute; left: -10%; right: -10%; bottom: 0; height: 58%; background: var(--p60); border-radius: 50% 50% 0 0 / 22% 22% 0 0; }
.wall::after { content: ""; position: absolute; left: -30%; right: 20%; bottom: 0; height: 34%; background: var(--p40); border-radius: 0 70% 0 0 / 0 40% 0 0; }
.b[data-theme="dark"] .wall::before { background: var(--p30); } .b[data-theme="dark"] .wall::after { background: var(--p20); }
.home > :not(.wall):not(.dock):not(.gest) { position: relative; z-index: 1; }
.dock { z-index: 1; }
.home .sb { color: var(--s10); } .b[data-theme="dark"].home .sb { color: var(--s90); }
.glance { padding: 18px 26px 6px; font: 600 var(--t20)/1.3 "Archivo", sans-serif; color: var(--s10); }
.b[data-theme="dark"] .glance { color: var(--s90); }
.grid { position: relative; flex: 1; }
.wg { position: absolute; background: var(--wg-bg); color: var(--wg-on); border-radius: 28px; padding: 10px; display: flex; gap: 5px; overflow: hidden; }
.wg--col { flex-direction: column; gap: 4px; }
.wp { flex: 1 1 0; min-width: 0; min-height: 0; border-radius: 18px; display: flex; align-items: center; gap: 6px; padding: 0 12px; color: var(--on); }
.wp__ic { flex: none; width: 22px; height: 22px; display: grid; place-items: center; position: relative; }
.wp__ic { margin-inline-end: 4px; }
.wp__badge { position: absolute; right: -6px; bottom: -5px; width: 15px; height: 15px; border-radius: 50%; background: var(--sbg); color: var(--sglyph); display: grid; place-items: center; box-shadow: 0 0 0 2px var(--fill); }
.wp__badge svg { width: 11px !important; height: 11px !important; }
.b[dir="rtl"] .wp__badge { right: auto; left: -6px; }
.wp__name small, .wp__name > span { display: block; overflow: hidden; text-overflow: ellipsis; }
.wp__ic svg { width: 22px; height: 22px; }
.wp__pct { flex: none; font: 600 var(--t16)/1 "Archivo", sans-serif; font-stretch: 104%; }
.wp__name { flex: 1; min-width: 0; font: 600 var(--t14)/1.3 "Archivo", sans-serif; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.wp__name small { display: block; font: 400 var(--t12)/1.3 "Archivo", sans-serif; }
.wp .sg { width: 20px; height: 20px; } .wp .sg svg { width: 14px; height: 14px; }
.wp--center { justify-content: center; }
.wg-row .wp { justify-content: center; }
.b[data-text="200"] .wg-row .wp__ic { display: none; }
.b[data-text="200"] .wg-tall .wp__name small, .b[data-text="200"] .wg-hero .wp__name { display: none; }
.wh { flex: 1.05 1 0; min-width: 0; border-radius: 18px; padding: 14px 14px 12px; display: flex; flex-direction: column; color: var(--on); }
.wh__top { display: flex; align-items: center; gap: 6px; font: 600 var(--t14)/1.3 "Archivo", sans-serif; min-width: 0; }
.wh__top span { flex: 1; min-width: 0; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.wh__pct { margin-top: auto; font: 600 var(--t36)/1 "Archivo", sans-serif; font-stretch: 108%; letter-spacing: -.8px; }
.wh__status { font: 500 var(--t13)/1.3 "Archivo", sans-serif; margin-top: 4px; }
.apps { position: absolute; display: grid; grid-template-columns: repeat(2, 76px); gap: 14px 32px; }
.app { display: flex; flex-direction: column; align-items: center; gap: 6px; font: 500 var(--t12)/1.2 "Archivo", sans-serif; color: var(--s10); }
.b[data-theme="dark"] .app { color: var(--s90); }
.app__i { width: 56px; height: 56px; border-radius: 50%; background: var(--s90); box-shadow: inset 0 0 0 1px rgb(0 0 0 / .06); }
.dock { position: absolute; left: 14px; right: 14px; bottom: 34px; display: flex; flex-direction: column; gap: 18px; }
.dock__apps { display: flex; justify-content: space-around; }
.dock__apps .app__i { width: 56px; height: 56px; }
.search { height: 52px; border-radius: 26px; background: var(--s90); color: var(--s30); display: flex; align-items: center; padding: 0 20px; gap: 10px;
  font: 500 var(--t16)/1 "Archivo", sans-serif; }
.b[data-theme="dark"] .search { background: var(--s20); color: var(--s80); }
.b[data-theme="dark"] .app__i { background: var(--s30); }
.wlabel { position: absolute; font: 600 11px/1 "Archivo", sans-serif; color: var(--s10); opacity: .0; }
"""

SG = ('<sc-if value="[[d.sg]]" hint-placeholder-val="[[false]]"><span class="wp__badge" aria-hidden="true">'
      f'<sc-if value="[[d.sg_bolt]]" hint-placeholder-val="[[false]]">{icon("bolt", 11)}</sc-if>'
      f'<sc-if value="[[d.sg_low]]" hint-placeholder-val="[[false]]">{icon("low", 11)}</sc-if>'
      f'<sc-if value="[[d.sg_unlinked]]" hint-placeholder-val="[[false]]">{icon("unlinked", 11)}</sc-if></span></sc-if>')


def pills(var: str, *, names: bool, center: bool = False) -> str:
    name = ('<span class="wp__name"><span dir="auto">[[d.name]]</span><small>[[d.line]]</small></span>' if names == "full"
            else '<span class="wp__name" dir="auto">[[d.short]]</span>' if names else "")
    cls = "wp fill fam-[[d.fam]]" + (" wp--center" if center else "")
    return (f'<sc-for list="[[{var}]]" as="d" hint-placeholder-count="3"><a class="{cls}" href="[[d.href]]" style="--lvl: [[d.lvl]]" '
            f'aria-label="[[d.aria]]"><span class="wp__ic sicon" aria-hidden="true" style="--knock: var(--fill)">{icon_all(22)}{state_badges("d")}</span>{name}<span class="wp__pct">[[d.pct]]</span></a></sc-for>')


def app(label: str, mark: bool = False) -> str:
    i = app_mark(56, mask="circle") if mark else '<span class="app__i"></span>'
    return f'<a class="app" href="AHome.dc.html">{i}<span>{label}</span></a>' if mark else f'<span class="app" aria-hidden="true">{i}<span>{label}</span></span>'


HERO_PH = f"""<a class="wh fill fam-[[hero.fam]]" href="APhone.dc.html" style="--lvl: [[hero.lvl]]" aria-label="[[hero.aria]]">
<span class="wh__top">{icon("phone", 20)}<span dir="auto">[[hero.name]]</span><sc-if value="[[hero.chg]]" hint-placeholder-val="[[false]]"><span class="sg" style="width:20px;height:20px" aria-hidden="true">{icon("bolt", 14)}</span></sc-if></span>
<span class="wh__pct">[[hero.pct]]</span><span class="wh__status">[[hero.status]]</span></a>"""

TEMPLATE = f"""<div class="b home" data-theme="[[theme]]" data-pal="[[pal]]" data-text="[[text]]" data-lang="[[lang]]" dir="[[dir]]" lang="[[lang]]" data-frame="screen">
<div class="wall" aria-hidden="true"></div>
{kit.status_bar()}
<p class="glance" data-skip-contrast>[[glance]]</p>
<div class="grid">
  <div class="wg wg-row" style="inset-inline-start:14px; top:12px; width:384px; height:84px" role="group" aria-label="[[s.batteries]]">{pills("row", names=False)}</div>
  <div class="wg" style="inset-inline-start:14px; top:112px; width:384px; height:184px" role="group" aria-label="[[s.batteries]]">{HERO_PH}
    <div class="wg--col wg-hero" style="display:flex; flex:1 1 0; min-width:0; gap:4px">{pills("heroList", names=True)}</div></div>
  <div class="wg wg--col wg-tall" style="inset-inline-start:14px; top:312px; width:184px; height:280px" role="group" aria-label="[[s.batteries]]">{pills("tall", names="full")}</div>
  <div class="wg" style="inset-inline-start:214px; top:312px; width:184px; height:84px" role="group" aria-label="[[s.batteries]]">{pills("small", names=False, center=True)}</div>
  <div class="apps" data-skip-contrast style="inset-inline-start:222px; top:416px">{app("battery-sync", True)}{app("Clock")}{app("Fit")}{app("Files")}</div>
</div>
<div class="dock" data-skip-contrast><div class="dock__apps">{app("Phone")}{app("Messages")}{app("Chrome")}{app("Camera")}</div>
<div class="search" aria-hidden="true">{icon("info", 20)}<span>Search</span></div></div>
<div class="gest" aria-hidden="true" style="position:absolute; bottom:0; left:0; right:0; background:transparent"></div>
</div>"""


def wpill(r: dict, lang: str) -> dict:
    p = D.pill(r, lang)
    p["short"] = r["name"]
    return p


def phone_row(p: dict, lang: str) -> dict:
    s = D.strings(lang)
    fam = "low" if p["lvl"] <= D.LOW else "phone"
    chg = p["state"] == "chg"
    if chg:
        status = (f'Full by {p["full"]}' if lang == "en" else f'{p["full"]} تک مکمل')
    elif p.get("shutdown"):
        status = "Plug in now" if lang == "en" else "ابھی چارج کریں"
    else:
        status = (f'Until {p["until"]}' if lang == "en" else f'{p["until"]} تک')
    flags = {"sg": chg or fam == "low", "sg_bolt": chg, "sg_low": fam == "low" and not chg, "sg_unlinked": False, "sg_heat": False}
    from common import ic_flags
    return {"fam": fam, "lvl": p["lvl"], "name": p["name"], "short": p["name"], "line": status, "pct": f'{p["lvl"]}%',
            "href": "APhone.dc.html", "aria": f'{p["name"]}, {p["lvl"]}%, {status}', "status": status, "chg": chg,
            **flags, **ic_flags("phone")}


def vals(data: str, lang: str, state: str) -> dict:
    s = D.strings(lang)
    p = D.phone(data, state)
    ph = phone_row(p, lang)
    devs = D.raw_devices(data, state)
    rows = [wpill(r, lang) for r in D.expand(devs, lang, keep_case=False)]
    allrows = [ph] + rows
    glance = "Sat 28 Nov · 11 °C" if lang == "en" else "ہفتہ 28 نومبر · 11 °C"
    if data == "one":
        ph_wide = dict(ph)
        return {"s": s, "sb": ph["pct"], "glance": glance, "row": [ph_wide], "hero": ph, "heroList": [], "tall": [ph],
                "small": [ph]}
    return {"s": s, "sb": ph["pct"], "glance": glance, "row": allrows[:3], "hero": ph, "heroList": rows[:3],
            "tall": allrows[:4], "small": [ph]}


BOARDS.append({"name": "AWidgets", "title": "Widgets on the home screen", "page": "widgets", "template": TEMPLATE, "vals": vals,
               "states": ["default", "charging", "disconnected"], "langs": True, "css": kit.CSS + CSS})

# ------------------------------------------------------------------ second home screen: 1x1, 2x2, phone + watch 2x1
CSS2 = """
.sq { flex: 1 1 0; min-width: 0; border-radius: 18px; padding: 10px 12px; display: flex; flex-direction: column; justify-content: space-between; color: var(--on); }
.sq__top { display: flex; align-items: center; justify-content: space-between; gap: 4px; }
.sq__top svg { width: 22px; height: 22px; }
.sq__pct { font: 600 var(--t22)/1 "Archivo", sans-serif; font-stretch: 106%; letter-spacing: -.3px; }
.sq__name { font: 500 var(--t12)/1.2 "Archivo", sans-serif; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.wg--grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); grid-template-rows: repeat(2, minmax(0, 1fr)); gap: 5px; }
.b[data-text="200"] .sq__name { display: none; }
.wg[style*="width:88px"] .sq__name { display: none; }
.wg[style*="width:88px"] .sq { padding: 8px; }
"""

SQ = (f'<sc-for list="[[{{v}}]]" as="d" hint-placeholder-count="4"><a class="sq fill fam-[[d.fam]]" href="[[d.href]]" style="--lvl: [[d.lvl]]" aria-label="[[d.aria]]">'
      f'<span class="sq__top"><span class="wp__ic sicon" aria-hidden="true" style="--knock: var(--fill)">{icon_all(22)}{state_badges("d")}</span></span>'
      f'<span><span class="sq__pct" style="display:block">[[d.pct]]</span><span class="sq__name" dir="auto" style="display:block">[[d.short]]</span></span></a></sc-for>')

TEMPLATE2 = f"""<div class="b home" data-theme="[[theme]]" data-pal="[[pal]]" data-text="[[text]]" data-lang="[[lang]]" dir="[[dir]]" lang="[[lang]]" data-frame="screen">
<div class="wall" aria-hidden="true"></div>
{kit.status_bar()}
<p class="glance" data-skip-contrast>[[glance]]</p>
<div class="grid">
  <div class="wg" style="inset-inline-start:14px; top:12px; width:88px; height:88px; padding:6px" role="group" aria-label="[[s.batteries]]">{SQ.replace("{v}", "one1")}</div>
  <div class="wg" style="inset-inline-start:118px; top:12px; width:184px; height:88px" role="group" aria-label="[[s.batteries]]">{SQ.replace("{v}", "pair")}</div>
  <div class="wg wg--grid" style="inset-inline-start:14px; top:116px; width:184px; height:184px" role="group" aria-label="[[s.batteries]]">{SQ.replace("{v}", "four")}</div>
  <div class="apps" data-skip-contrast style="inset-inline-start:222px; top:120px">{app("battery-sync", True)}{app("Clock")}{app("Fit")}{app("Files")}</div>
</div>
<div class="dock" data-skip-contrast><div class="dock__apps">{app("Phone")}{app("Messages")}{app("Chrome")}{app("Camera")}</div>
<div class="search" aria-hidden="true">{icon("info", 20)}<span>Search</span></div></div>
<div class="gest" aria-hidden="true" style="position:absolute; bottom:0; left:0; right:0; background:transparent"></div>
</div>"""


def vals2(data: str, lang: str, state: str) -> dict:
    v = vals(data, lang, state)
    s = D.strings(lang)
    ph = dict(v["hero"]); ph["short"] = s["phone"]
    devs = [wpill(r, lang) for r in D.expand(D.raw_devices(data, state), lang, keep_case=False)]
    watch = [d for d in devs if d.get("ic_watch")]
    kinds = {"buds": "Buds", "controller": "Controller", "headphones": "Headphones", "keyboard": "Keyboard", "budL": "Left bud",
             "budR": "Right bud", "stylus": "Stylus", "watch": "Watch"}
    for d in devs:
        k = next((k for k in kinds if d.get(f"ic_{k}")), None)
        d["short"] = kinds.get(k, d["name"]) if lang == "en" else d["name"]
    return v | {"one1": [ph], "pair": [ph] + watch[:1], "four": ([ph] + devs)[:4]}


BOARDS.append({"name": "AWidgets2", "title": "Widgets: 1x1, 2x1 phone + watch, 2x2", "page": "widgets", "template": TEMPLATE2, "vals": vals2,
               "states": ["default", "charging", "disconnected"], "langs": True, "css": kit.CSS + CSS + CSS2})
