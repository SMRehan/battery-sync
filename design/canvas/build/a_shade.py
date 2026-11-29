"""Notification shade: recording (foreground service), charging live update, charge alarm, source silent, heat."""
from __future__ import annotations

import data as D
from common import icon, icon_all, state_badges
import kit

BOARDS: list[dict] = []

CSS = """
.shade { width: 412px; height: 915px; background: var(--surface-container-highest); color: var(--on-surface); display: flex; flex-direction: column; }
.qs { padding: 8px 16px 16px; display: flex; flex-direction: column; gap: 10px; }
.qs__row { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
.qs__tile { min-height: 64px; border-radius: 20px; padding: 10px 16px; background: var(--surface-container-high); display: flex; align-items: center; gap: 10px;
  font: 600 var(--t14)/1.25 "Archivo", sans-serif; }
.qs__tile[data-on] { background: var(--primary); color: var(--on-primary); }
.notifs { flex: 1; min-height: 0; overflow: hidden; padding: 0 8px; display: flex; flex-direction: column; gap: 2px; }
.nf { background: var(--surface); padding: 14px 16px 12px; display: flex; flex-direction: column; gap: 6px; }
.nf:first-child { border-radius: 24px 24px 6px 6px; } .nf:last-child { border-radius: 6px 6px 24px 24px; }
.nf--solo { border-radius: 24px !important; margin-bottom: 10px; }
.nf__head { display: flex; align-items: center; gap: 8px; font: 500 var(--t12)/1.3 "Archivo", sans-serif; color: var(--on-surface-variant); }
.nf__badge { width: 20px; height: 20px; border-radius: 50%; display: grid; place-items: center; background: var(--primary); color: var(--on-primary); }
.nf__badge svg { width: 14px; height: 14px; }
.nf__title { font: 600 var(--t15)/1.35 "Archivo", sans-serif; }
.nf__text { font: 400 var(--t14)/1.43 "Archivo", sans-serif; color: var(--on-surface-variant); }
.nf__acts { display: flex; gap: 4px; margin: 0 -12px -6px; flex-wrap: wrap; }
.nf__acts .btn { padding: 0 12px; }
.prog { position: relative; height: 10px; border-radius: 5px; background: var(--primary-container); margin: 6px 0 2px; }
.prog i { position: absolute; left: 0; top: 0; bottom: 0; border-radius: 5px; background: var(--primary); }
.prog b { position: absolute; top: -4px; width: 4px; height: 18px; border-radius: 2px; background: var(--on-surface); }
.nlist { display: flex; flex-direction: column; gap: 4px; margin-top: 6px; }
.npill { min-height: 40px; border-radius: 14px; padding: 0 12px; display: flex; align-items: center; gap: 10px; }
.npill .pill__ic, .nchip .pill__ic { width: 20px; height: 20px; }
.npill__name { flex: 1 1 auto; min-width: 0; font: 600 var(--t14)/1.25 "Archivo", sans-serif; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.npill__line { flex: 0 1 auto; min-width: 0; font: 400 var(--t12)/1.25 "Archivo", sans-serif; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.npill__pct { flex: none; font: 600 var(--t14)/1 "Archivo", sans-serif; font-stretch: 104%; }
.nchips { display: flex; gap: 6px; flex-wrap: wrap; margin-top: 4px; }
.nchip { display: inline-flex; align-items: center; gap: 6px; height: 32px; padding: 0 10px; border-radius: 10px; font: 600 var(--t13)/1 "Archivo", sans-serif; }
.nchip .pill__ic { width: 16px; height: 16px; }
.nf--hu { box-shadow: 0 6px 18px rgb(0 0 0 / .18); }
.prog__labels { display: flex; justify-content: space-between; font: 600 var(--t12)/1.3 "Archivo", sans-serif; color: var(--on-surface-variant); }
"""


def badge(name: str, tone: str = "primary") -> str:
    style = {"primary": "", "heat": ' style="background:var(--heat); color:var(--on-heat)"',
             "error": ' style="background:var(--error); color:var(--on-error)"'}[tone]
    return f'<span class="nf__badge"{style}>{icon(name, 14)}</span>'


def nf(head_icon: str, app: str, when: str, title: str, text: str, acts: list[str] = (), extra: str = "", tone="primary",
       solo: bool = False) -> str:
    a = "".join(f'<button class="btn btn--text" type="button">{x}</button>' for x in acts)
    acts_html = f'<div class="nf__acts">{a}</div>' if acts else ""
    cls = "nf nf--solo" if solo else "nf"
    return (f'<section class="{cls}" aria-label="{title}"><div class="nf__head">{badge(head_icon, tone)}<span>{app}</span><span>·</span>'
            f'<span>{when}</span></div><p class="nf__title">{title}</p><p class="nf__text">{text}</p>{extra}{acts_html}</section>')


PROG = ('<div><div class="prog" role="progressbar" aria-valuenow="64" aria-valuemin="0" aria-valuemax="100" aria-label="Charging, 64%">'
        '<i style="width:64%"></i><b style="left:calc(80% - 2px)"></b></div>'
        '<div class="prog__labels"><span>64% now</span><span>80% at 19:52 · full 20:35</span></div></div>')

NROW = f"""<div class="nlist" role="list"><sc-for list="[[rows]]" as="d" hint-placeholder-count="4">
<div class="npill fill fam-[[d.fam]]" role="listitem" style="--lvl: [[d.lvl]]" aria-label="[[d.aria]]">
<span class="pill__ic sicon" aria-hidden="true">{icon_all(20)}{state_badges("d")}</span><span class="npill__name" dir="auto">[[d.name]]</span>
<span class="npill__line">[[d.short]]</span><span class="npill__pct">[[d.pct]]</span></div></sc-for></div>"""

ONGOING = f"""<section class="nf nf--solo" aria-label="battery-sync, ongoing">
<div class="nf__head">{badge("phone")}<span>battery-sync</span><span>·</span><span>[[ongoingWhen]]</span><span style="margin-inline-start:auto">{icon("down", 18)}</span></div>
<p class="nf__title">[[ongoingTitle]]</p><p class="nf__text">[[ongoingText]]</p>
<sc-if value="[[chg]]" hint-placeholder-val="[[false]]">{PROG}</sc-if>
<sc-if value="[[expanded]]" hint-placeholder-val="[[true]]">{NROW}
<div class="nf__acts"><button class="btn btn--text" type="button">Refresh</button><button class="btn btn--text" type="button">[[act2]]</button></div></sc-if>
<sc-if value="[[collapsed]]" hint-placeholder-val="[[false]]"><div class="nchips"><sc-for list="[[rows]]" as="d" hint-placeholder-count="4"><span class="nchip fill fam-[[d.fam]]" style="--lvl: [[d.lvl]]"><span class="pill__ic" aria-hidden="true">{icon_all(16)}</span>[[d.pct]]</span></sc-for></div></sc-if>
</section>"""

HEADSUP = f"""<section class="nf nf--solo nf--hu" aria-label="Alert">
<div class="nf__head">{badge("low", "error")}<span>battery-sync · alert</span><span>·</span><span>now</span></div>
<p class="nf__title">Wireless controller at 12%</p><p class="nf__text">About 1 h 45 m of play left. This alert clears itself in 1 min and stays in Alerts.</p>
<div class="nf__acts"><button class="btn btn--text" type="button">Mute for today</button></div></section>"""

TEMPLATE = f"""<div class="b shade" data-theme="[[theme]]" data-pal="[[pal]]" data-text="[[text]]" data-lang="en" dir="ltr" data-frame="screen">
<div class="sb" aria-hidden="true"><span class="tnum">19:24</span><span class="tnum">Sat 28 Nov</span></div>
<div class="qs" aria-hidden="true"><div class="qs__row"><div class="qs__tile" data-on="">{icon("nearby", 20)}Wi-Fi</div><div class="qs__tile" data-on="">{icon("bluetooth", 20)}Bluetooth</div>
<div class="qs__tile">{icon("low", 20)}Battery Saver</div><div class="qs__tile">{icon("bell", 20)}Do Not Disturb</div></div></div>
<div class="notifs">
<sc-if value="[[alert]]" hint-placeholder-val="[[false]]">{HEADSUP}</sc-if>
{ONGOING}

</div>
<div class="gest" aria-hidden="true"></div>
</div>"""


def vals(data: str, lang: str, state: str) -> dict:
    rows = []
    for r in D.expand(D.raw_devices(data), "en", keep_case=False):
        if not r["connected"] and r.get("age", 0) > 6 * 60:  # recently disconnected = last 6 h
            continue
        p = D.pill(r, "en")
        p["short"] = r["line"] if r["connected"] else D.ago(r["age"], "en")
        if r["kind"] == "buds":
            p["short"] = r["line"].replace("Left ", "L ").replace("Right ", "R ").replace("Case ", "C ")
        rows.append(p)
    chg = state == "charging"
    v = {"rows": rows, "chg": chg, "expanded": state != "collapsed", "collapsed": state == "collapsed",
         "alert": state == "alert", "other": state in ("expanded", "collapsed")}
    if chg:
        v |= {"ongoingTitle": "Pixel 8 charging to 80% · 19:52", "ongoingText": "+1,612 mA · 33.0 °C", "ongoingWhen": "since 19:02",
              "act2": "Charge to 100%"}
    else:
        p = D.phone(data)
        v |= {"ongoingTitle": f"{p['name']} {p['lvl']}% · 30% at 23:40" if data == "demo" else f"{p['name']} {p['lvl']}% · plug in now",
              "ongoingText": f"{len(rows)} other devices · −412 mA · 31.4 °C" if data == "demo" else f"{len(rows)} other devices · −2,871 mA · 44.8 °C",
              "ongoingWhen": "now", "act2": "Hide for 1 h"}
    return v


BOARDS.append({"name": "AShade", "title": "Notifications", "page": "phone", "template": TEMPLATE, "vals": vals,
               "states": ["expanded", "collapsed", "charging", "alert"], "data_opts": ("demo", "worst"), "css": kit.CSS + CSS})
