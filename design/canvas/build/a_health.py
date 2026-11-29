"""Battery health: every method's estimate with samples and agreement, the picked one, override sheet, history chart."""
from __future__ import annotations

import data as D
from charts import health_chart
from common import icon
from kit import btn, screen, topbar

BOARDS: list[dict] = []

DEMO_CHART = health_chart([
    {"values": [(0, 92.1), (3, 91.0), (6, 89.6), (9, 88.1), (11, 87.2)], "style": "solid", "color": "var(--primary)", "width": 3.5},
    {"values": [(11, 87.2), (18, 83.6), (25, 80.0)], "style": "dot", "color": "var(--primary)", "width": 3},
    {"values": [(0, 92.6), (2, 91.9), (5, 90.2), (8, 88.9), (11, 87.4)], "style": "dash", "color": "var(--tertiary)"},
    {"values": [(0, 92.0), (4, 91.0), (8, 89.0), (11, 87.0)], "style": "dashdot", "color": "var(--on-surface-variant)"},
    {"values": [(1, 90.4), (4, 88.9), (7, 87.0), (11, 84.9)], "style": "dash", "color": "var(--outline)", "width": 2},
], label="Health from December 2025 to now, 92% to 87%, projected to reach 80% around January 2028")

WORST_CHART = health_chart([
    {"values": [(9, 81.0), (10, 79.5), (11, 78.0)], "style": "solid", "color": "var(--primary)", "width": 3.5},
    {"values": [(10, 94.0), (11, 91.0)], "style": "dash", "color": "var(--tertiary)"},
    {"values": [(9, 86.0), (11, 83.0)], "style": "dash", "color": "var(--outline)", "width": 2},
], label="Health over the last three months: methods disagree between 78% and 91%")

METHOD = f"""<div class="row" style="align-items:flex-start">
<span class="row__main"><span class="t-title">[[m.name]]</span><span class="t-sub">[[m.how]]</span>
<span class="pred__track">[[m.samples]]</span>
<span style="display:flex; gap:6px; margin-top:4px; flex-wrap:wrap"><sc-if value="[[m.used]]" hint-placeholder-val="[[false]]"><span class="tag" data-tone="primary">{icon("check", 14)}Used</span></sc-if>
<span class="tag" data-tone="[[m.tone]]">[[m.agree]]</span></span></span>
<span class="num-s" style="color:var(--on-surface)">[[m.value]]</span></div>"""

SHEET = f"""<div class="scrim" aria-hidden="true"></div>
<div class="sheet" role="dialog" aria-label="Health number to show"><span class="sheet__grab" aria-hidden="true"></span>
<div class="sheet__body">
  <h2 class="sheet__title">Health number to show</h2>
  <p class="t-sub">Automatic picks the method with the most data that agrees with the others. Your choice applies to the
  home screen, widgets and the watch.</p>
  <div class="group" role="radiogroup" aria-label="Method">
  <sc-for list="[[choices]]" as="c" hint-placeholder-count="5"><label class="row" data-tap><span class="radio" aria-checked="[[c.on]]"></span>
  <span class="row__main"><span class="t-title">[[c.name]]</span><span class="t-sub">[[c.sub]]</span></span><span class="row__end">[[c.value]]</span></label></sc-for>
  </div>
  <div style="display:flex; justify-content:flex-end; gap:8px; padding:8px 0 4px">{btn("Cancel", "text")}{btn("Use charge counter", "filled")}</div>
</div></div>"""

BODY = f"""
<section class="pcard fill fam-phone" style="--lvl: [[lvl]]" aria-label="[[aria]]">
  <span class="pcard__top">{icon("shield")}<span class="t-title">[[usedLine]]</span></span>
  <span class="num-l">[[pct]]</span>
  <span class="t-label">[[capLine]]</span>
  <span class="pcard__facts"><span>{icon("sync")}[[cycles]]</span></span>
</section>
<p class="t-body" style="display:flex; gap:10px; padding:14px 4px 0">{icon("info")}<span>[[agreeLine]]</span></p>
<h2 class="h2">Methods<small>[[methodCount]]</small></h2>
<div class="group"><sc-for list="[[methods]]" as="m" hint-placeholder-count="4">{METHOD}</sc-for></div>
<div style="display:flex; gap:8px; padding-top:12px">{btn("Change method", "tonal", href="#override")}</div>
<h2 class="h2">Over time</h2>
<div class="chart">
<sc-if value="[[c_demo]]" hint-placeholder-val="[[true]]">{DEMO_CHART}</sc-if>
<sc-if value="[[c_worst]]" hint-placeholder-val="[[false]]">{WORST_CHART}</sc-if>
<sc-if value="[[c_one]]" hint-placeholder-val="[[false]]"><p class="t-sub" style="padding:24px 8px">A chart appears after the first estimate.</p></sc-if>
<div class="chart__legend" aria-hidden="true"><span><i class="key"></i>Used</span><span><i class="key key--dot"></i>Projection</span><span><i class="key key--dash" style="border-color:var(--tertiary)"></i>Charge counter</span><span><i class="key key--dash" style="border-color:var(--outline)"></i>Integration</span></div>
</div>
<div class="card" style="margin-top:8px">
  <p class="t-title">[[projTitle]]</p>
  <p class="t-sub">[[projSub]]</p>
  <p class="pred__track">{icon("check", 14)}[[projTrack]]</p>
</div>
<p class="t-sub divtxt">Health is today's full capacity as a share of the design capacity. Methods disagree after short or hot
charges, or when the phone's charge counter is coarse.</p>
<div class="spacer"></div>
"""

OVERLAY = f'<sc-if value="[[sheet]]" hint-placeholder-val="[[false]]">{SHEET}</sc-if>'
TEMPLATE = screen(BODY, top=topbar("Battery health", "APhone.dc.html"), overlay=OVERLAY)


def m(name, how, samples, value, agree, tone, used=False):
    return {"name": name, "how": how, "samples": samples, "value": value, "agree": agree, "tone": tone, "used": used}


def vals(data: str, lang: str, state: str) -> dict:
    v = {"s": D.strings(lang), "sb": f'{D.phone(data)["lvl"]}%', "sheet": state == "override",
         "c_demo": data == "demo", "c_worst": data == "worst", "c_one": data == "one"}
    if data == "demo":
        methods = [m("Kernel capacity", "charge_full ÷ charge_full_design, read by the Automate flow", "1 reading, today 19:20",
                     "87.2%", "Most direct", "none", used=True),
                   m("Charge counter", "mAh counted by the battery over full charges", "23 charges of 60% or more · ±1.1",
                     "87.4%", "Agrees", "none"),
                   m("Android health", "Reported by Android (needs the battery stats grant)", "Updated daily · last 06:12",
                     "87%", "Agrees", "none"),
                   m("Current integration", "Current × time while charging, as AccuBattery does", "18 charges · ±2.6",
                     "84.9%", "2.3 points lower", "heat")]
        v |= {"lvl": 87, "pct": "87%", "usedLine": "Kernel capacity · picked automatically",
              "capLine": "3,968 of 4,550 mAh design capacity", "cycles": "1,069 charge cycles",
              "agreeLine": "3 of 4 methods agree within 1 point. Current integration reads low because 9 of its charges were hot.",
              "methodCount": "4 methods", "aria": "Health 87%, 3,968 of 4,550 mAh",
              "projTitle": "80% in about 14 months (Jan 2028)",
              "projSub": "Losing about 0.5 points a month since May, faster in summer.",
              "projTrack": "Checked monthly: off by 0.4 points so far"}
    elif data == "worst":
        methods = [m("Android health", "Reported by Android (needs the battery stats grant)", "Updated daily · last 06:12",
                     "78%", "Picked until there is more data", "none", used=True),
                   m("Charge counter", "mAh counted by the battery over full charges", "2 charges of 60% or more · ±6.0",
                     "91%", "13 points higher", "heat"),
                   m("Current integration", "Current × time while charging, as AccuBattery does", "4 charges · ±4.8",
                     "83%", "5 points higher", "heat"),
                   m("Kernel capacity", "Needs the Automate flow (Settings › Data source)", "No readings", "—", "Not set up", "none")]
        v |= {"lvl": 78, "pct": "78%", "usedLine": "Android health · methods disagree",
              "capLine": "About 3,550 of 4,550 mAh design capacity", "cycles": "Cycle count not reported by this phone",
              "agreeLine": "Methods disagree by up to 13 points. battery-sync shows Android's number until there are 3 full charges to compare.",
              "methodCount": "3 with data", "aria": "Health 78%, methods disagree",
              "projTitle": "No projection yet", "projSub": "Needs 3 months of agreeing estimates.",
              "projTrack": "Nothing to check yet"}
    else:
        methods = [m("Charge counter", "mAh counted by the battery over full charges", "1 of 3 charges of 60% or more",
                     "—", "Learning", "none"),
                   m("Current integration", "Current × time while charging", "1 of 3 charges", "—", "Learning", "none"),
                   m("Android health", "Needs the battery stats grant (Shizuku or Automate)", "Not set up", "—", "Not set up", "none"),
                   m("Kernel capacity", "Needs the Automate flow", "Not set up", "—", "Not set up", "none")]
        v |= {"lvl": 0, "pct": "—", "usedLine": "No estimate yet", "capLine": "Design capacity 4,550 mAh",
              "cycles": "1,069 charge cycles",
              "agreeLine": "The first estimate comes after 2 more charges from below 40% to above 90%.",
              "methodCount": "none ready", "aria": "Health not known yet",
              "projTitle": "No projection yet", "projSub": "Needs 3 months of estimates.", "projTrack": "Nothing to check yet"}
    v["methods"] = methods
    v["choices"] = [{"name": "Automatic", "sub": "Now: Kernel capacity", "value": "87.2%", "on": "false"},
                    {"name": "Kernel capacity", "sub": "1 reading", "value": "87.2%", "on": "false"},
                    {"name": "Charge counter", "sub": "23 charges", "value": "87.4%", "on": "true"},
                    {"name": "Android health", "sub": "Daily", "value": "87%", "on": "false"},
                    {"name": "Current integration", "sub": "18 charges", "value": "84.9%", "on": "false"}]
    return v


BOARDS.append({"name": "AHealth", "title": "Battery health", "page": "phone", "template": TEMPLATE, "vals": vals,
               "states": ["default", "override"]})
