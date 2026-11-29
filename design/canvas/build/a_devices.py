"""Accessory detail: watch (measured on the watch), earbuds (L/R/case, runtime-per-charge proxy), any other device."""
from __future__ import annotations

import data as D
from charts import bars
from common import icon
from kit import btn, ibtn, screen, switch, topbar

BOARDS: list[dict] = []

HERO = f"""
<section class="pcard fill fam-[[fam]]" style="--lvl: [[lvl]]; padding: 20px 20px 22px" aria-label="[[aria]]">
  <span class="pcard__top">[[deviceIcon]]<span class="t-title">[[kindLabel]]</span></span>
  <span class="num-hero">[[pct]]</span>
  <span class="t-title" style="display:flex; align-items:center; gap:8px">
    <sc-if value="[[sgBolt]]" hint-placeholder-val="[[false]]"><span class="sg">{icon("bolt", 16)}</span></sc-if>
    <sc-if value="[[sgUnlinked]]" hint-placeholder-val="[[false]]"><span class="sg">{icon("unlinked", 16)}</span></sc-if>[[stateLine]]</span>
  <span class="t-sub" style="color:inherit; display:flex; align-items:center; gap:6px">{icon("clock", 16)}[[ageLine]]</span>
</section>"""

PREDS = f"""<div class="group"><sc-for list="[[preds]]" as="r" hint-placeholder-count="2"><div class="pred">{icon("trend", cls="mirror")}
<div class="pred__main"><p class="t-title">[[r.title]]</p><p class="t-sub">[[r.sub]]</p>
<p class="pred__track">{icon("check", 14)}[[r.track]]</p></div></div></sc-for></div>"""


def hero_icon(kind: str) -> str:
    return icon(kind)


# ------------------------------------------------------------------ watch
WATCH_BARS = bars([33, 32, 34, 31, 32, 30, 31, 31, 30, 29, 31, 30], labels=["Jun", "", "", "Aug", "", "", "Sep", "", "", "Nov", "", "Now"],
                  unit=" h", vmax=40, label="Runtime per charge, June to November: from 33 to 30 hours")

WATCH_BODY = f"""
{HERO.replace("[[deviceIcon]]", icon("watch"))}
<div style="height:8px"></div>
<div class="stats">
  <div class="stat"><span class="stat__label">{icon("heat")}Temperature</span><span class="num-m">[[temp]]<span class="unit">°C</span></span><span class="t-sub">Normal</span></div>
  <div class="stat"><span class="stat__label">{icon("chart")}Voltage</span><span class="num-m">[[volt]]<span class="unit">V</span></span><span class="t-sub">Full</span></div>
  <div class="stat"><span class="stat__label">{icon("shield")}Health</span><span class="num-m">[[health]]<span class="unit">%</span></span><span class="t-sub">[[healthSub]]</span></div>
  <div class="stat"><span class="stat__label">{icon("clock")}Per charge</span><span class="num-m">[[runtime]]<span class="unit">h</span></span><span class="t-sub">Average, 30 days</span></div>
</div>
<h2 class="h2">Coming up</h2>
{PREDS}
<h2 class="h2">Runtime per charge<small>down 9% since June</small></h2>
<div class="chart">{WATCH_BARS}</div>
<h2 class="h2">On this phone</h2>
<div class="group">
  <div class="row">{icon("bell")}<span class="row__main"><span class="t-title">Alert at 20%</span><span class="t-sub">On the phone and the watch</span></span>{switch("Alert at 20%")}</div>
  <div class="row">{icon("devices")}<span class="row__main"><span class="t-title">Devices paired to the watch</span><span class="t-sub">None report a battery level</span></span></div>
</div>
<div class="spacer"></div>
"""


def watch_vals(data: str, lang: str, state: str) -> dict:
    base = {"s": D.strings(lang), "sb": f'{D.phone(data)["lvl"]}%', "kindLabel": "Measured on the watch"}
    if data == "worst":
        return base | {"name": "Galaxy Watch7 Classic (Aleksandra Wiśniewska-Kowalczyk)", "fam": "stale", "lvl": 31, "pct": "31%",
                       "sgBolt": False, "sgUnlinked": True, "stateLine": "Not connected", "ageLine": "Last reading Wed 14:02 · 3 days ago",
                       "aria": "Watch, 31%, not connected, last reading Wednesday 14:02", "temp": "—", "volt": "—", "health": "91",
                       "healthSub": "From 4 charges, last Wed", "runtime": "26",
                       "preds": [{"title": "No prediction while it's away", "sub": "Predictions resume when the watch reconnects",
                                  "track": "Last check Wed: off by 50 min"}]}
    return base | {"name": "Pixel Watch 2", "fam": "accessory", "lvl": 100, "pct": "100%", "sgBolt": True, "sgUnlinked": False,
                   "stateLine": "Charged · on charger since 18:45", "ageLine": "Live · updated 19:24",
                   "aria": "Pixel Watch 2, 100%, charged, on charger", "temp": "29.0", "volt": "4.38", "health": "94",
                   "healthSub": "288 of 306 mAh · capacity you entered", "runtime": "31",
                   "preds": [{"title": "Lasts until about Sun 21:30", "sub": "Counted from when it leaves the charger",
                              "track": "Off by 1 h 10 m on average over 21 days"},
                             {"title": "Charge before bed on Sunday", "sub": "Otherwise it runs out around 03:00 Monday",
                              "track": "From the same forecast"}]}


BOARDS.append({"name": "AWatch", "title": "Watch", "page": "phone", "vals": watch_vals,
               "template": screen(WATCH_BODY, top=topbar("[[name]]", "AHome.dc.html", ibtn("more", "More options")))})

# ------------------------------------------------------------------ earbuds
BUDS_BARS = bars([5.7, 5.6, 5.6, 5.4, 5.3, 5.3, 5.2, 5.1, 5.0, 4.9, 4.9, 4.8], labels=["Dec", "", "", "Mar", "", "", "Jun", "", "", "Sep", "", "Now"],
                 unit=" h", vmax=6, label="Runtime per full charge, December to now: 5 hours 40 minutes down to 4 hours 50 minutes")

BUD_PILLS = f"""<div class="dlist"><sc-for list="[[parts]]" as="d" hint-placeholder-count="3">
<div class="pill fill fam-[[d.fam]]" style="--lvl: [[d.lvl]]; min-height: 76px" role="group" aria-label="[[d.aria]]">
<span class="pill__ic" aria-hidden="true"><sc-if value="[[d.ic_budL]]" hint-placeholder-val="[[false]]">{icon("budL")}</sc-if><sc-if value="[[d.ic_budR]]" hint-placeholder-val="[[false]]">{icon("budR")}</sc-if><sc-if value="[[d.ic_case]]" hint-placeholder-val="[[false]]">{icon("case")}</sc-if></span>
<span class="pill__main"><span class="pill__name">[[d.label]]</span><span class="pill__line">[[d.line]]</span></span>
<span class="pill__end"><sc-if value="[[d.sg_bolt]]" hint-placeholder-val="[[false]]"><span class="sg" aria-hidden="true">{icon("bolt", 16)}</span></sc-if><sc-if value="[[d.sg_low]]" hint-placeholder-val="[[false]]"><span class="sg" aria-hidden="true">{icon("low", 16)}</span></sc-if><span class="num-s">[[d.pct]]</span></span>
</div></sc-for></div>"""

BUDS_BODY = f"""
<p class="t-sub" style="display:flex; align-items:center; gap:6px; padding:0 4px 12px">{icon("clock", 16)}[[ageLine]]</p>
{BUD_PILLS}
<h2 class="h2">Coming up</h2>
{PREDS}
<h2 class="h2">Health</h2>
<section class="pcard fill fam-accessory" style="--lvl: [[hLvl]]" aria-label="[[hAria]]">
  <span class="pcard__top">{icon("shield")}<span class="t-title">[[hMethod]]</span></span>
  <span class="num-l">[[hPct]]</span>
  <span class="t-label">[[hLine]]</span>
</section>
<div class="group" style="margin-top:8px">
  <a class="row" href="#rated">{icon("edit")}<span class="row__main"><span class="t-title">Rated battery life</span><span class="t-sub">[[ratedSub]]</span></span><span class="row__end">[[rated]]</span>{icon("chevron")}</a>
</div>
<h2 class="h2">Listening time per full charge</h2>
<div class="chart">{BUDS_BARS}</div>
<p class="t-sub divtxt">[[proxyTitle]]</p>
<h2 class="h2">On this phone</h2>
<div class="group">
  <div class="row">{icon("bell")}<span class="row__main"><span class="t-title">Alert at 20%</span><span class="t-sub">Lowest bud or the case</span></span>{switch("Alert at 20%")}</div>
  <div class="row">{icon("info")}<span class="row__main"><span class="t-title">Where these numbers come from</span><span class="t-sub">Left, right and case levels come from the buds' Fast Pair broadcasts, so they can lag a few minutes.</span></span></div>
</div>
<div class="spacer"></div>
"""


def part(kind, label, lvl, line, chg=False, connected=True):
    fam = D.fam_for(lvl, connected, kind)
    return {"fam": fam, "lvl": lvl or 0, "label": label, "line": line, "pct": D.pct(lvl), "aria": f"{label}, {D.pct(lvl)}, {line}",
            "ic_budL": kind == "budL", "ic_budR": kind == "budR", "ic_case": kind == "case",
            "sg_bolt": chg, "sg_low": (lvl is not None and lvl <= D.LOW and not chg)}


def buds_vals(data: str, lang: str, state: str) -> dict:
    base = {"s": D.strings(lang), "sb": f'{D.phone(data)["lvl"]}%'}
    if data == "worst":
        return base | {"name": "Buds Pro – Bartholomew's spare pair for the gym bag", "ageLine": "Connected · last broadcast 19:23",
                       "parts": [part("budL", "Left", 100, "Charging in the case", chg=True), part("budR", "Right", 12, "In use · low"),
                                 part("case", "Case", None, "Level not reported")],
                       "preds": [{"title": "Right bud runs out around 19:50", "sub": "About 25 m of listening left",
                                  "track": "Learning: 2 sessions so far"}],
                       "proxyTitle": "Needs 3 full charges to time.", "hLvl": 0, "hPct": "—", "hMethod": "Learning: 1 of 3 full charges",
                       "hLine": "Rated life 8 h, from you", "hAria": "Health not known yet", "rated": "8 h", "ratedSub": "Per charge, from the box. You entered it."}
    return base | {"name": "Pixel Buds Pro 2", "ageLine": "Connected · last broadcast 19:21 (3 min ago)",
                   "parts": [part("budL", "Left", 64, "In use"), part("budR", "Right", 58, "In use"), part("case", "Case", 41, "Closed")],
                   "preds": [{"title": "Enough for Monday 08:10", "sub": "About 2 h 10 m left; you usually listen 45 m",
                              "track": "Right on 9 of the last 10 mornings"},
                             {"title": "Case can refill the buds once more", "sub": "41% case ≈ one full charge of both buds",
                              "track": "From the last 14 refills"}],
                   "proxyTitle": "Earbuds don't report health or charge in mAh, so battery-sync times how long a full charge lasts and compares it with the rated life you entered.",
                   "hLvl": 81, "hPct": "81%", "hMethod": "Listening time vs rated life", "hLine": "4 h 50 m per charge of a rated 6 h · 12 charges",
                   "hAria": "Earbuds health 81%, 4 hours 50 minutes per charge of a rated 6 hours", "rated": "6 h",
                   "ratedSub": "Per charge, with noise cancelling on. You entered it."}


BOARDS.append({"name": "ABuds", "title": "Earbuds", "page": "phone", "vals": buds_vals, "data_opts": ("demo", "worst"),
               "template": screen(BUDS_BODY, top=topbar("[[name]]", "AHome.dc.html", ibtn("more", "More options")))})

# ------------------------------------------------------------------ any other device
DEV_BODY = f"""
{HERO.replace("[[deviceIcon]]", icon("headphones"))}
<p class="t-sub divtxt">[[note]]</p>
<h2 class="h2">Health</h2>
<sc-if value="[[hSet]]" hint-placeholder-val="[[false]]"><section class="pcard fill fam-stale" style="--lvl: 88" aria-label="Health 88%">
  <span class="pcard__top">{icon("shield")}<span class="t-title">Listening time vs rated life</span></span>
  <span class="num-l">88%</span><span class="t-label">26 h 20 m per charge of a rated 30 h · 6 charges</span></section></sc-if>
<sc-if value="[[hUnset]]" hint-placeholder-val="[[true]]"><div class="card" style="gap:10px; padding:18px">
  <p class="t-title">See this device's battery health</p>
  <p class="t-sub">Tell battery-sync how long a full charge should last. It times real charges and shows health as a percentage of that.</p>
  <div>{btn("Add rated battery life", "tonal", href="#setup", ic="edit")}</div></div></sc-if>
<h2 class="h2">Last 7 days</h2>
<div class="chart">{bars([100, 88, 74, 61, 61, 52, 47], labels=["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"], unit="%", vmax=100,
                         label="Daily lowest level over the last 7 days, from 100% down to 47%")}</div>
<h2 class="h2">Settings for this device</h2>
<div class="group">
  <div class="row">{icon("bell")}<span class="row__main"><span class="t-title">Alert at 20%</span></span>{switch("Alert at 20%")}</div>
  <div class="row">{icon("apps")}<span class="row__main"><span class="t-title">Show on widgets</span></span>{switch("Show on widgets")}</div>
  <a class="row" href="ASettings.dc.html">{icon("headphones")}<span class="row__main"><span class="t-title">Device type</span><span class="t-sub">Headphones · from its Bluetooth class</span></span>{icon("chevron")}</a>
  <div class="row">{icon("info")}<span class="row__main"><span class="t-title">Battery level source</span><span class="t-sub">Bluetooth hands-free profile</span></span></div>
  <button class="row" type="button" style="color:var(--error)">{icon("close")}<span class="row__main"><span class="t-title">Hide this device</span></span></button>
</div>
<div class="spacer"></div>
"""



SETUP = f"""<div class="scrim" aria-hidden="true"></div>
<div class="sheet" role="dialog" aria-label="Rated battery life"><span class="sheet__grab" aria-hidden="true"></span>
<div class="sheet__body">
  <h2 class="sheet__title">Battery health for WH-1000XM5</h2>
  <p class="t-sub">Headphones and earbuds report only a level, not charge in mAh. So battery-sync times full charges and compares them with
  the battery life the maker promises.</p>
  <div style="height:6px"></div>
  <div class="field" style="background:var(--surface-container-low)"><span class="field__label">Rated battery life per charge</span>
    <span class="field__val">30</span><span class="t-sub">hours</span></div>
  <p class="fieldhelp">From the box or the maker's site. Use the figure for how you listen, for example with noise cancelling on.</p>
  <div style="height:4px"></div>
  <div class="field" style="background:var(--surface-container-low)"><span class="field__label">Battery capacity (optional)</span>
    <span class="field__val muted">e.g. 1,200</span><span class="t-sub">mAh</span></div>
  <p class="fieldhelp">Shown on the device page only. Health for this device comes from timing; mAh is used for watches, which measure their own charge.</p>
  <div class="card card--hi" style="gap:4px; margin-top:4px"><p class="t-label">First health number after 3 full charges</p>
  <p class="t-sub">A full charge is 90% or more down to 20% or less, with no charging in between.</p></div>
  <div style="display:flex; justify-content:flex-end; gap:8px; padding:8px 0 4px">{btn("Cancel", "text")}{btn("Save", "filled")}</div>
</div></div>"""

def dev_vals(data: str, lang: str, state: str) -> dict:
    return {"s": D.strings(lang), "sb": f'{D.phone(data)["lvl"]}%', "name": "WH-1000XM5", "kindLabel": "Headphones", "fam": "stale",
            "lvl": 47, "pct": "47%", "sgBolt": False, "sgUnlinked": True, "stateLine": "Not connected",
            "ageLine": "Last reading 17:20 · 2 h ago", "aria": "WH-1000XM5, 47%, not connected, last reading 17:20",
            "note": "This is the last level the headphones reported. It updates when they reconnect.",
            "hSet": state == "health", "hUnset": state != "health", "sheet": state == "setup"}


BOARDS.append({"name": "ADevice", "title": "Other device", "page": "phone", "vals": dev_vals, "data_opts": ("demo",),
               "states": ["default", "setup", "health"],
               "template": screen(DEV_BODY, top=topbar("[[name]]", "AHome.dc.html", ibtn("more", "More options")),
                                  overlay='<sc-if value="[[sheet]]" hint-placeholder-val="[[false]]">' + SETUP + '</sc-if>')})
