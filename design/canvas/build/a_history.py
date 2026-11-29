"""History: device picker, day/week/month, level chart with charging bands and forecast, charge sessions, scorecard."""
from __future__ import annotations

import data as D
from charts import level_chart
from common import icon
from kit import ibtn, nav, screen, titlebar

BOARDS: list[dict] = []

DAY = level_chart(
    [(0, 92), (1.2, 100), (7.33, 100), (9, 91), (12, 66), (14.5, 52), (16, 40), (18.03, 19), (19.08, 84), (19.4, 82)],
    charging=[(0, 7.33), (18.03, 19.08)], screen=[(7.4, 8.1), (8.6, 9.4), (11.8, 13.3), (14.1, 15.2), (16.4, 17.9), (19.1, 19.4)],
    now=19.4, forecast=[(19.4, 82), (23.67, 30)],
    label="Phone level today: charged overnight to 100%, down to 19% by 18:02, charged to 84% by 19:05, 82% now, "
          "forecast 30% at 23:40")
WORST_DAY = level_chart(
    [(0, 61), (6, 52), (9.5, 30), (12, 18), (13.5, 2), (14.0, 1), (16.02, 9), (17.2, 84), (19.4, 3)],
    charging=[(14.0, 17.2)], screen=[(6.2, 12.9), (15.3, 19.4)], now=19.4, forecast=[(19.4, 3), (19.55, 0)],
    label="Phone level today with heavy drain: 84% at 17:12 down to 3% now")
ONE_DAY = level_chart([(17.0, 41), (19.03, 41), (19.4, 54)], charging=[(19.03, 19.4)], screen=[(17.1, 18.0)], now=19.4,
                      forecast=[(19.4, 54), (19.87, 80)], label="Recording started at 17:00: 41%, charging since 19:02, 54% now")

SESSION = f"""<div class="row" style="align-items:flex-start">{icon("bolt")}<span class="row__main"><span class="t-title">[[x.title]]</span>
<span class="t-sub">[[x.sub]]</span><sc-if value="[[x.flag]]" hint-placeholder-val="[[false]]"><span style="margin-top:4px"><span class="tag" data-tone="heat">{icon("heat", 14)}[[x.flagText]]</span></span></sc-if></span>
<span class="row__end">[[x.when]]</span></div>"""

BODY = f"""
<div class="chips" role="tablist" aria-label="Device" style="flex-wrap:nowrap; overflow-x:auto; scrollbar-width:none; margin:0 -16px; padding:0 16px">
<sc-for list="[[devs]]" as="c" hint-placeholder-count="4"><button class="chiptap" role="tab" type="button" aria-selected="[[c.on]]"><span class="chip" aria-selected="[[c.on]]" style="max-width:220px; overflow:hidden; text-overflow:ellipsis; display:inline-block; line-height:32px">[[c.label]]</span></button></sc-for></div>
<div style="height:8px"></div>
<div class="seg" role="tablist" aria-label="Range"><button class="seg__i" role="tab" aria-selected="true" type="button">Day</button><button class="seg__i" role="tab" aria-selected="false" type="button">Week</button><button class="seg__i" role="tab" aria-selected="false" type="button">Month</button></div>
<div style="display:flex; align-items:center; gap:4px; padding:12px 0 8px">{ibtn("back", "Previous day")}<p class="t-title" style="flex:1; text-align:center">Today, Sat 28 Nov</p><button class="ib" type="button" aria-label="Next day" aria-disabled="true" style="opacity:.38">{icon("chevron")}</button></div>
<div class="chart">
<sc-if value="[[c_demo]]" hint-placeholder-val="[[true]]">{DAY}</sc-if>
<sc-if value="[[c_worst]]" hint-placeholder-val="[[false]]">{WORST_DAY}</sc-if>
<sc-if value="[[c_one]]" hint-placeholder-val="[[false]]">{ONE_DAY}</sc-if>
<div class="chart__legend" aria-hidden="true"><span><i class="key"></i>Level</span><span><i class="key key--dash"></i>Forecast</span><span><i class="key" style="border-top-width:6px; border-radius:3px"></i>Charging</span><span><i class="key" style="border-color:var(--tertiary); border-top-width:6px; border-radius:3px"></i>Screen on</span></div>
</div>
<div class="stats" style="grid-template-columns: repeat(3, minmax(0, 1fr)); margin-top:8px">
<sc-for list="[[sums]]" as="t" hint-placeholder-count="3"><div class="stat"><span class="t-sub">[[t.label]]</span><span class="num-s">[[t.value]]</span></div></sc-for>
</div>
<h2 class="h2">Charges<small>[[sessionCount]]</small></h2>
<div class="group"><sc-for list="[[sessions]]" as="x" hint-placeholder-count="2">{SESSION}</sc-for></div>
<h2 class="h2">How predictions did</h2>
<div class="group"><sc-for list="[[score]]" as="r" hint-placeholder-count="2"><div class="pred">{icon("trend", cls="mirror")}<div class="pred__main">
<p class="t-title">[[r.title]]</p><p class="t-sub">[[r.sub]]</p></div></div></sc-for></div>
<div class="spacer"></div>
"""

TEMPLATE = screen(BODY, top=titlebar("History", ibtn("more", "More options")), bottom=nav("history"))


def vals(data: str, lang: str, state: str) -> dict:
    devs = [{"label": "Phone", "on": "true"}] + [{"label": n, "on": "false"} for n in
                                                  {"demo": ["Watch", "Buds", "Controller", "Headphones"],
                                                   "worst": ["Galaxy Watch7 Classic (Aleksandra Wiśniewska-Kowalczyk)", "Buds Pro – Bartholomew's spare pair", "DualSense", "Keychron K3 Pro"],
                                                   "one": []}[data]]
    v = {"s": D.strings(lang), "sb": f'{D.phone(data)["lvl"]}%', "devs": devs, "c_demo": data == "demo",
         "c_worst": data == "worst", "c_one": data == "one"}
    if data == "demo":
        v |= {"sums": [{"label": "Used", "value": "116%"}, {"label": "Screen on", "value": "4 h 32 m"}, {"label": "Charges", "value": "2"}],
              "sessionCount": "2 today",
              "sessions": [{"title": "19% → 84%", "sub": "2,958 mAh · 0.29 cycles of wear · up to 33.1 °C", "when": "18:02–19:05", "flag": False, "flagText": ""},
                           {"title": "24% → 100%", "sub": "3,012 mAh · 0.52 cycles of wear · 5 h 10 m at 100%", "when": "Fri 23:41–07:20",
                            "flag": True, "flagText": "Long at 100% while warm"}],
              "score": [{"title": "30% time: off by 14 min", "sub": "Median of the last 12 days. Yesterday: 23:12 predicted, 23:20 actual."},
                        {"title": "Full time: off by 6 min", "sub": "Median of the last 30 charges."}]}
    elif data == "worst":
        v |= {"sums": [{"label": "Used", "value": "142%"}, {"label": "Screen on", "value": "10 h 41 m"}, {"label": "Charges", "value": "1"}],
              "sessionCount": "1 today",
              "sessions": [{"title": "1% → 84%", "sub": "3,402 mAh · 0.34 cycles of wear · up to 44.8 °C", "when": "14:01–17:12",
                            "flag": True, "flagText": "Hot: 41–45 °C for 52 min"}],
              "score": [{"title": "Shutdown time: off by 3 min", "sub": "Median of the last 9 days."}]}
    else:
        v |= {"sums": [{"label": "Used", "value": "0%"}, {"label": "Screen on", "value": "54 m"}, {"label": "Charges", "value": "1"}],
              "sessionCount": "1 in progress",
              "sessions": [{"title": "41% → 54% so far", "sub": "Charging since 19:02 · 1,580 mA", "when": "19:02–now", "flag": False, "flagText": ""}],
              "score": [{"title": "Nothing to score yet", "sub": "Predictions are checked once there is a full day of data."}]}
    return v


BOARDS.append({"name": "AHistory", "title": "History", "page": "phone", "template": TEMPLATE, "vals": vals})
