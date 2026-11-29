"""Alerts and tips: one tip backed by the user's own numbers, recent alerts, alert rules."""
from __future__ import annotations

import data as D
from common import icon
from kit import btn, ibtn, nav, screen, switch, titlebar

BOARDS: list[dict] = []

ICONS = ("low", "alarm", "sync", "heat", "trend", "unlinked")


def ic_choice(var: str) -> str:
    return "".join(f'<sc-if value="[[{var}.i_{k}]]" hint-placeholder-val="[[false]]">{icon(k, cls="mirror" if k == "trend" else "")}</sc-if>' for k in ICONS)


RECENT = f"""<div class="row" style="align-items:flex-start"><span style="color:var(--on-surface-variant)">{ic_choice("a")}</span>
<span class="row__main"><span class="t-title">[[a.title]]</span><span class="t-sub">[[a.sub]]</span></span><span class="row__end">[[a.when]]</span></div>"""

RULE = f"""<div class="row"><span class="row__main"><span class="t-title">[[r.title]]</span><span class="t-sub">[[r.sub]]</span></span>
<button class="swtap" type="button" role="switch" aria-checked="[[r.on]]" aria-label="[[r.title]]"><span class="sw" aria-checked="[[r.on]]" aria-hidden="true"></span></button></div>"""

BODY = f"""
<sc-if value="[[hasTip]]" hint-placeholder-val="[[true]]">
<section class="card card--hi" style="padding:18px 18px 8px; gap:8px" aria-label="Tip">
  <p class="t-title" style="font-size:var(--t18); display:flex; gap:10px; align-items:flex-start"><span style="color:var(--primary); margin-top:1px">{icon("tip")}</span><span>[[tipTitle]]</span></p>
  <p class="t-body">[[tipText]]</p>
  <div style="display:flex; justify-content:flex-end; gap:4px; flex-wrap:wrap; margin-right:-8px">{btn("Not now", "text")}{btn("Open battery settings", "text", ic="external")}</div>
</section>
</sc-if>
<h2 class="h2">Recent<small>[[recentCount]]</small></h2>
<sc-if value="[[hasRecent]]" hint-placeholder-val="[[true]]"><div class="group"><sc-for list="[[recent]]" as="a" hint-placeholder-count="4">{RECENT}</sc-for></div></sc-if>
<sc-if value="[[noRecent]]" hint-placeholder-val="[[false]]"><div class="card"><p class="t-title">Nothing yet</p><p class="t-sub">Alerts you turn on below show up here, and as notifications.</p></div></sc-if>
<h2 class="h2">Alert me when</h2>
<div class="group"><sc-for list="[[rules]]" as="r" hint-placeholder-count="6">{RULE}</sc-for></div>
<div style="height:4px"></div>
"""

TEMPLATE = screen(BODY, top=titlebar("Alerts", ibtn("settings", "Settings", "ASettings.dc.html")), bottom=nav("alerts"))


def a(i, title, sub, when):
    return {"title": title, "sub": sub, "when": when} | {f"i_{k}": k == i for k in ICONS}


def vals(data: str, lang: str, state: str) -> dict:
    rules = [
        {"title": "Charging reaches 80%", "sub": "Charge alarm. Quiet 23:00–07:00.", "on": "true"},
        {"title": "Phone drops to 20%", "sub": "Once per discharge", "on": "true"},
        {"title": "Drain is unusually high", "sub": "Against your usual for this hour: 6.4% per hour now", "on": "true"},
        {"title": "Phone is hot", "sub": "Above 40 °C while charging, 45 °C otherwise", "on": "true"},
        {"title": "An accessory drops to 20%", "sub": "Watch, earbuds, controllers and more", "on": "true"},
        {"title": "A data source goes quiet", "sub": "After 3 missed reports from Automate or Shizuku", "on": "false"},
    ]
    v = {"s": D.strings(lang), "sb": f'{D.phone(data)["lvl"]}%', "rules": rules}
    if data == "one":
        return v | {"hasTip": False, "tipTitle": "", "tipText": "", "recent": [], "hasRecent": False, "noRecent": True, "recentCount": ""}
    tip = ("5 of the last 7 nights at 100% for over 6 h, above 30 °C",
           "Full charge and heat together wear the battery fastest. Android's adaptive charging holds at 80% until shortly "
           "before your alarm.")
    recent = [a("low", "Wireless controller at 12%", "Still connected", "18:51"),
              a("alarm", "Pixel 8 reached 80%", "Charge alarm · you unplugged at 84%", "18:57"),
              a("sync", "Automate went quiet", "No reports from 02:14 to 07:40. Own recording covered the gap.", "Thu"),
              a("heat", "41.2 °C while charging", "Charging slowed for 18 min", "Wed"),
              a("trend", "High drain with the screen off", "18% per hour against your usual 1.2%. Top app: Maps.", "Tue")]
    if data == "worst":
        recent = [a("low", "Aleksandra's Pixel 9 Pro Fold at 3%", "Shuts down in about 9 min", "19:22"),
                  a("heat", "44.8 °C and draining at −2,871 mA", "For 14 min. Top app: Camera.", "19:18"),
                  a("low", "DualSense Wireless Controller at 1%", "Now charging", "19:02"),
                  a("unlinked", "Galaxy Watch7 Classic (Aleksandra Wiśniewska-Kowalczyk) not seen for 3 days",
                    "Last level 31%. Its alerts pause until it reconnects.", "Sat"),
                  a("sync", "No data from Automate since 18:10", "Own recording continues", "18:55")] + recent
    return v | {"hasTip": True, "tipTitle": tip[0], "tipText": tip[1], "recent": recent, "hasRecent": True, "noRecent": False,
                "recentCount": f"{len(recent)} this week"}


BOARDS.append({"name": "AAlerts", "title": "Alerts and tips", "page": "phone", "template": TEMPLATE, "vals": vals})
