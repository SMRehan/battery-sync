"""First run: welcome, nearby devices, notifications, usage access (Play prominent disclosure), watch."""
from __future__ import annotations

import data as D
from common import icon
from icons import app_mark
from kit import btn, screen

BOARDS: list[dict] = []

ILLU = {
    "welcome": f'<div style="display:grid; place-items:center; padding:12px 0 0">{app_mark(120)}</div>',
}


def fact(ic: str, title: str, text: str) -> str:
    return (f'<div class="row" style="align-items:flex-start">{icon(ic)}<span class="row__main"><span class="t-title">{title}</span>'
            f'<span class="t-sub">{text}</span></span></div>')


STEPS = {
    "welcome": f"""
{ILLU["welcome"]}
<h1 class="num-m" style="padding:16px 4px 8px">Every battery you carry, in one place</h1>
<p class="t-body" style="padding:0 4px 20px">Your phone, your watch, earbuds and other Bluetooth devices: level, health, history
and when each will run out. Worked out on this phone.</p>
<div class="group">
{fact("offline", "No internet permission", "Nothing you record leaves your phone and watch.")}
{fact("lock", "No account, no ads", "Open it and it works.")}
</div>""",
    "nearby": f"""
<div style="padding:8px 4px 8px; color:var(--primary)">{icon("nearby", 48)}</div>
<h1 class="num-m" style="padding:0 4px 8px">See your earbuds, headphones and controllers</h1>
<p class="t-body" style="padding:0 4px 20px">Android calls this permission Nearby devices. battery-sync uses it to read the
battery level your Bluetooth devices report.</p>
<div class="group">
{fact("check", "What it reads", "Device name, type and battery level, and whether it's connected.")}
{fact("close", "What it doesn't", "Your location, or devices that aren't yours.")}
</div>""",
    "notifications": f"""
<div style="padding:8px 4px 8px; color:var(--primary)">{icon("bell", 48)}</div>
<h1 class="num-m" style="padding:0 4px 8px">Alerts you choose</h1>
<p class="t-body" style="padding:0 4px 20px">Charge alarm at 80%, low battery, heat while charging, and accessories running low.
You pick which in Alerts.</p>
<div class="group">
{fact("phone", "One quiet notification stays", "Android requires it while battery-sync records. It lists every connected device and the ones that left in the last 6 hours, and never makes a sound.")}
</div>""",
    "usage": f"""
<div style="padding:8px 4px 8px; color:var(--primary)">{icon("apps", 48)}</div>
<h1 class="num-m" style="padding:0 4px 8px">Show which apps use your battery?</h1>
<p class="t-body" style="padding:0 4px 16px">To split battery use by app, battery-sync needs <b>usage access</b>: a record of which
apps were open and when.</p>
<div class="group">
{fact("check", "What is read", "App names and the times each app was in use. Combined with battery readings to give per-app use.")}
{fact("lock", "Where it goes", "Nowhere. It's stored on this phone only and deleted with the app. battery-sync has no internet permission.")}
{fact("close", "What is not read", "Anything inside apps: messages, browsing, photos or location.")}
</div>
<p class="t-sub divtxt">Optional. Everything else works without it. Turn it off any time in Android Settings › Usage access.</p>""",
    "watch": f"""
<div style="display:grid; place-items:center; padding:8px 0 0">
  <div style="width:168px; height:168px; border-radius:50%; background:#000; display:grid; place-items:center; color:#fff; position:relative">
    <svg width="150" height="150" viewBox="0 0 150 150" aria-hidden="true"><circle cx="75" cy="75" r="62" fill="none" stroke="var(--n30)" stroke-width="8"/>
    <circle cx="75" cy="75" r="62" fill="none" stroke="var(--p80)" stroke-width="8" stroke-linecap="round" stroke-dasharray="319.4 389.6" transform="rotate(-90 75 75)"/></svg>
    <span style="position:absolute; font: 600 34px/1 Archivo; font-stretch:92%">82%</span>
  </div>
</div>
<h1 class="num-m" style="padding:16px 4px 8px">Pixel Watch 2 found</h1>
<p class="t-body" style="padding:0 4px 20px">Install battery-sync on the watch to see your phone's battery in a complication and a
tile, and to record the watch's own battery.</p>
<div class="group">{fact("sync", "Updates within a minute", "Plug in your phone and the watch shows it charging, even while the screen is off.")}</div>""",
}

ACTIONS = {
    "welcome": ("Get started", "AOnboarding.dc.html", None),
    "nearby": ("Allow", None, "Skip"),
    "notifications": ("Allow notifications", None, "Skip"),
    "usage": ("Agree and continue", None, "Not now"),
    "watch": ("Install on watch", None, "Later"),
}

BODY = "".join(f'<sc-if value="[[st_{k}]]" hint-placeholder-val="[[{str(k == "welcome").lower()}]]">{v}</sc-if>' for k, v in STEPS.items())
BOTTOM = ("".join(
    f'<sc-if value="[[st_{k}]]" hint-placeholder-val="[[{str(k == "welcome").lower()}]]"><div style="flex:none; display:flex; gap:12px; '
    f'padding:12px 16px 16px; justify-content:flex-end; flex-wrap:wrap">{btn(sec, "text") if sec else ""}'
    f'{btn(prim, "filled", href=href) if href else btn(prim, "filled")}</div></sc-if>' for k, (prim, href, sec) in ACTIONS.items()))

TEMPLATE = screen(BODY, top='<div style="height:8px"></div>', bottom=BOTTOM)


def vals(data: str, lang: str, state: str) -> dict:
    return {"s": D.strings(lang), "sb": f'{D.phone(data)["lvl"]}%'} | {f"st_{k}": k == state for k in STEPS}


BOARDS.append({"name": "AOnboarding", "title": "First run", "page": "phone", "template": TEMPLATE, "vals": vals,
               "states": list(STEPS), "data_opts": ("demo",)})
