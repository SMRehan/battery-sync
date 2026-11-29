"""Phone detail: live level, current, temperature, voltage, health, predictions with track record, charge alarm, wear."""
from __future__ import annotations

import data as D
from common import icon
from kit import banner, ibtn, screen, switch, topbar

BOARDS: list[dict] = []


def ma(v: int) -> str:
    return f"{'−' if v < 0 else '+'}{abs(v):,} mA"


PRED = f"""<div class="group"><sc-for list="[[preds]]" as="r" hint-placeholder-count="3"><div class="pred">
<sc-if value="[[r.alarm]]" hint-placeholder-val="[[false]]">{icon("alarm")}</sc-if>
<sc-if value="[[r.trend]]" hint-placeholder-val="[[true]]">{icon("trend", cls="mirror")}</sc-if>
<sc-if value="[[r.bolt]]" hint-placeholder-val="[[false]]">{icon("bolt")}</sc-if>
<sc-if value="[[r.low]]" hint-placeholder-val="[[false]]">{icon("low")}</sc-if>
<sc-if value="[[r.clock]]" hint-placeholder-val="[[false]]">{icon("clock")}</sc-if>
<div class="pred__main"><p class="t-title">[[r.title]]</p><p class="t-sub">[[r.sub]]</p>
<p class="pred__track">{icon("check", 14)}[[r.track]]</p></div></div></sc-for></div>"""

BODY = f"""
<sc-if value="[[hot]]" hint-placeholder-val="[[false]]">{banner("heat", "heat", '<p class="t-title" style="color:inherit">[[heatTitle]]</p><p class="t-sub" style="color:inherit">[[heatText]]</p>', '<button class="btn btn--text" type="button">Why this matters</button>')}</sc-if>
<section class="pcard fill fam-[[fam]]" style="--lvl: [[lvl]]; padding: 20px 20px 22px" aria-label="[[aria]]">
  <span class="num-hero">[[pct]]</span>
  <span class="t-title" style="display:flex; align-items:center; gap:8px; margin-top:4px">
    <sc-if value="[[chg]]" hint-placeholder-val="[[false]]"><span class="sg">{icon("bolt", 16)}</span></sc-if>[[stateLine]]</span>
  <span class="t-sub" style="color:inherit">[[rateLine]]</span>
</section>
<div style="height:8px"></div>
<div class="stats">
  <div class="stat"><span class="stat__label">{icon("bolt")}Current</span><span class="num-m">[[current]]<span class="unit">mA</span></span><span class="t-sub">[[currentSub]]</span></div>
  <div class="stat" data-tone="[[tempTone]]"><span class="stat__label">{icon("heat")}Temperature</span><span class="num-m">[[temp]]<span class="unit">°C</span></span><span class="t-sub">[[tempSub]]</span></div>
  <div class="stat"><span class="stat__label">{icon("chart")}Voltage</span><span class="num-m">[[volt]]<span class="unit">V</span></span><span class="t-sub">[[voltSub]]</span></div>
  <a class="stat" href="AHealth.dc.html"><span class="stat__label">{icon("shield")}Health{icon("chevron", 18)}</span><span class="num-m">[[health]]<span class="unit">%</span></span><span class="t-sub">[[healthSub]]</span></a>
</div>
<h2 class="h2">Predictions<small>checked against what happened</small></h2>
{PRED}
<h2 class="h2">Charge alarm</h2>
<div class="card" style="gap:4px">
  <div style="display:flex; align-items:center; gap:14px">{icon("alarm")}<div class="row__main"><p class="t-title">Ring at [[alarm]]%</p><p class="t-sub">While charging. Quiet 23:00–07:00.</p></div>{switch("Charge alarm")}</div>
  <div class="slider" role="slider" aria-label="Alarm level" aria-valuenow="[[alarm]]" aria-valuemin="50" aria-valuemax="100"><span class="slider__track"><span class="slider__on" style="width: 60%"></span></span><span class="slider__thumb" style="left: 60%"></span></div>
  <div style="display:flex; justify-content:space-between" class="t-small muted" aria-hidden="true"><span>50%</span><span>100%</span></div>
</div>
<h2 class="h2">[[wearTitle]]</h2>
<div class="card">
  <p class="t-body">[[wearMain]]</p>
  <p class="t-sub">[[wearSub]]</p>
</div>
<div style="height:12px"></div>
<div class="group">
  <a class="row" href="AHistory.dc.html">{icon("history")}<span class="row__main"><span class="t-title">History</span><span class="t-sub">Levels, charges and how predictions did</span></span>{icon("chevron")}</a>
  <a class="row" href="AHealth.dc.html">{icon("shield")}<span class="row__main"><span class="t-title">Health</span><span class="t-sub">Every method, side by side</span></span>{icon("chevron")}</a>
</div>
<div class="spacer"></div>
"""

TEMPLATE = screen(BODY, top=topbar("[[name]]", "AHome.dc.html", ibtn("more", "More options")))


def vals(data: str, lang: str, state: str) -> dict:
    p = D.phone(data, "charging" if state in ("charging", "hot") else "default")
    if data == "worst":
        state = "worst"
    if data == "one":
        state = "one"
    chg = p["state"] == "chg"
    lvl = p["lvl"]
    temp = p["temp"]
    if state == "hot":
        temp = 41.2
    hot = temp >= 40
    fam = "low" if lvl <= D.LOW else "phone"
    v = {"s": D.strings(lang), "name": p["name"], "lvl": lvl, "pct": f"{lvl}%", "fam": fam, "chg": chg, "sb": f"{lvl}%",
         "current": f"{'−' if p['current'] < 0 else '+'}{abs(p['current']):,}", "temp": f"{temp:.1f}", "volt": f"{p['volt']:.2f}",
         "health": str(p["health"]), "alarm": 80, "hot": hot, "tempTone": "heat" if hot else "none"}
    v["currentSub"] = "Live, every 2 s" + (" · charging" if chg else " · screen on")
    v["tempSub"] = ("Hot: charging slows above 40 °C" if hot else "Normal")
    v["voltSub"] = "Normal range" if p["volt"] > 3.5 else "Low: under load"
    v["healthSub"] = "3,968 of 4,550 mAh" if data != "worst" else "Methods disagree"
    v["heatTitle"] = f"{temp:.1f} °C " + ("while charging" if chg else "and draining fast")
    v["heatText"] = ("Above 40 °C the phone slows charging and the battery wears faster. Take it out of the sun or the case."
                     if chg else "Something is working the phone hard: −2,871 mA for 14 min. Battery use by app is in History.")
    if state == "worst":
        v |= {"stateLine": "Discharging · critical", "rateLine": f"{ma(p['current'])} now · 24.6% per hour",
              "aria": f"{p['name']}, 3%, discharging, about 9 minutes left"}
        preds = [
            {"low": True, "title": "Shuts down around 19:33", "sub": "In about 9 min at this rate",
             "track": "Off by 3 min on average over 9 days"},
            {"trend": True, "title": "Charged to 80% by 20:41 if you plug in now", "sub": "Your usual charger, 27 W",
             "track": "Off by 6 min on average over 41 charges"},
        ]
        v |= {"wearTitle": "Since unplugged at 17:12", "wearMain": "Used 81% in 2 h 12 m. Screen on 1 h 58 m.",
              "wearSub": "Last charge: 9% → 84%, 16:01–17:12, 3,402 mAh, wear 0.34 cycles."}
    elif state == "one":
        v |= {"stateLine": "Charging · fast", "rateLine": f"{ma(p['current'])} now · started 19:02 at 41%",
              "aria": f"{p['name']}, 54%, charging"}
        preds = [{"alarm": True, "title": "80% at 19:52", "sub": "In 28 m · charge alarm rings",
                  "track": "Learning: 1 charge so far, needs 3"},
                 {"bolt": True, "title": "Full at 20:35", "sub": "In 1 h 11 m", "track": "From Android's own estimate until battery-sync has 3 charges"}]
        v |= {"wearTitle": "This charge", "wearMain": "Wear so far: 0.06 cycles.",
              "wearSub": "Stopping at 80% keeps this charge at 0.14 cycles. Charging to 100% would make it 0.41."}
    elif chg:
        v |= {"stateLine": "Charging · fast", "rateLine": f"{ma(p['current'])} now · started 19:02 at 41%",
              "aria": f"{p['name']}, {lvl}%, charging, 80% at 19:52"}
        preds = [{"alarm": True, "title": "80% at 19:52", "sub": "In 28 m · charge alarm rings",
                  "track": "Off by 2 min on average over 30 charges"},
                 {"bolt": True, "title": "Full at 20:35", "sub": "In 1 h 11 m", "track": "Off by 6 min on average over 30 charges"},
                 {"clock": True, "title": "Lasts until about 14:00 tomorrow from 80%", "sub": "At your usual Sunday use",
                  "track": "Off by 48 min on average over 8 Sundays"}]
        v |= {"wearTitle": "This charge", "wearMain": "Wear so far: 0.11 cycles.",
              "wearSub": "Stopping at 80% keeps this charge at 0.19 cycles. Charging to 100% would make it 0.46."}
    else:
        v |= {"stateLine": "Discharging", "rateLine": f"{ma(p['current'])} now · 6.1% per hour since 19:05",
              "aria": f"{p['name']}, 82%, discharging, 30% at 23:40"}
        preds = [{"trend": True, "title": "30% at 23:40", "sub": "In 4 h 16 m · your charge-again level",
                  "track": "Off by 14 min on average over 12 days"},
                 {"low": True, "title": "10% at 01:05", "sub": "In 5 h 41 m", "track": "Off by 22 min on average over 12 days"},
                 {"clock": True, "title": "About 35% at 23:00", "sub": "When you usually plug in on Saturdays",
                  "track": "Off by 3 points on average over 9 nights"}]
        v |= {"wearTitle": "Since unplugged at 19:05", "wearMain": "Used 2% in 19 m. Screen on 12 m.",
              "wearSub": "Last charge: 19% → 84%, 18:02–19:05, 2,958 mAh, wear 0.29 cycles."}
    for r in preds:
        for k in ("alarm", "trend", "bolt", "low", "clock"):
            r.setdefault(k, False)
    v["preds"] = preds
    return v


BOARDS.append({"name": "APhone", "title": "Phone", "page": "phone", "template": TEMPLATE, "vals": vals,
               "states": ["discharging", "charging", "hot"]})
