"""Settings and Data source (own recording, Privileged: Shizuku, Privileged: Automate with token, status banners)."""
from __future__ import annotations

import data as D
from common import icon
from kit import banner, btn, screen, switch, topbar

BOARDS: list[dict] = []


def nav_row(ic: str, title: str, sub: str, href: str, end: str = "") -> str:
    e = f'<span class="row__end">{end}</span>' if end else ""
    return (f'<a class="row" href="{href}">{icon(ic)}<span class="row__main"><span class="t-title">{title}</span>'
            f'<span class="t-sub">{sub}</span></span>{e}{icon("chevron")}</a>')


SETTINGS = f"""
<h2 class="h2">Readings</h2>
<div class="group">
  {nav_row("sync", "Data source", "[[sourceSummary]]", "ASource.dc.html")}
  {nav_row("trend", "Charge-again level", "Predictions count down to this level", "ASettings.dc.html", "30%")}
  {nav_row("low", "Low level", "For the low alert and the red fill", "ASettings.dc.html", "20%")}
  {nav_row("heat", "Temperature unit", "Celsius", "ASettings.dc.html", "°C")}
</div>
<h2 class="h2">Devices</h2>
<div class="group">
  {nav_row("watch", "Watch", "[[watchSummary]]", "AWatch.dc.html")}
  {nav_row("close", "Hidden devices", "Devices you chose not to show", "ASettings.dc.html", "[[hidden]]")}
  {nav_row("bluetooth", "Device types", "Change how a device is shown if its icon is wrong", "ASettings.dc.html")}
</div>
<h2 class="h2">Home screen and watch</h2>
<div class="group">
  {nav_row("apps", "Add a widget", "Four sizes, in your wallpaper's colours", "AWidgets.dc.html")}
  {nav_row("watch", "Watch complications and tile", "Phone, watch, or both in one", "WFace.dc.html")}
</div>
<h2 class="h2">Privacy</h2>
<div class="group">
  <div class="row" style="align-items:flex-start">{icon("offline")}<span class="row__main"><span class="t-title">No internet access</span><span class="t-sub">battery-sync has no internet permission. Readings stay on this phone and your watch. No ads, no analytics.</span></span></div>
  <button class="row" type="button">{icon("copy")}<span class="row__main"><span class="t-title">Export history</span><span class="t-sub">A CSV file you save where you choose</span></span></button>
  <button class="row" type="button" style="color:var(--error)">{icon("close")}<span class="row__main"><span class="t-title">Delete all history</span><span class="t-sub" style="color:inherit">Asks first. Cannot be undone.</span></span></button>
</div>
<h2 class="h2">About</h2>
<div class="group">
  <div class="row">{icon("info")}<span class="row__main"><span class="t-title">Version 1.0.0</span><span class="t-sub">com.rehansyed.batterysync</span></span></div>
  <a class="row" href="https://example.com/privacy">{icon("lock")}<span class="row__main"><span class="t-title">Privacy policy</span></span>{icon("external")}</a>
</div>
<div class="spacer"></div>
"""


def settings_vals(data: str, lang: str, state: str) -> dict:
    return {"s": D.strings(lang), "sb": f'{D.phone(data)["lvl"]}%',
            "sourceSummary": {"demo": "Own recording and Automate", "worst": "Own recording and Automate · no data since 18:10",
                              "one": "Own recording"}[data],
            "watchSummary": {"demo": "Pixel Watch 2 · connected · app 1.0.0",
                             "worst": "Galaxy Watch7 Classic (Aleksandra Wiśniewska-Kowalczyk) · not seen for 3 days",
                             "one": "No watch app found"}[data],
            "hidden": {"demo": "2", "worst": "0", "one": "0"}[data]}


BOARDS.append({"name": "ASettings", "title": "Settings", "page": "phone", "vals": settings_vals,
               "template": screen(SETTINGS, top=topbar("Settings", "AHome.dc.html"))})

# ------------------------------------------------------------------ data source
STATUS = f"""<p class="pred__track" style="color:var(--[[c]]); font-size:var(--t14); gap:8px">[[ic]]<span>[[txt]]</span></p>"""


def status(prefix: str) -> str:
    out = []
    for tone, ic in (("ok", "check"), ("warn", "clock"), ("bad", "info"), ("off", "info")):
        color = {"ok": "on-surface-variant", "warn": "heat", "bad": "error", "off": "on-surface-variant"}[tone]
        out.append(f'<sc-if value="[[{prefix}_{tone}]]" hint-placeholder-val="[[false]]"><p class="pred__track" '
                   f'style="color:var(--{color}); font-size:var(--t14); gap:8px; align-items:flex-start">{icon(ic, 16)}'
                   f'<span>[[{prefix}Status]]</span></p></sc-if>')
    return "".join(out)


SOURCE = f"""
<p class="t-body" style="padding:0 4px 12px">Where readings come from. Use more than one and each reading is tagged with its
source, so History can compare them.</p>
<sc-if value="[[b_privoff]]" hint-placeholder-val="[[false]]">{banner("heat", "key", '<p class="t-title" style="color:inherit">Automate’s privileged mode is off</p><p class="t-sub" style="color:inherit">Since 18:40. Its heartbeats still arrive, but readings that need privilege (capacity, per-bud levels) stopped. It restarts on a trusted Wi-Fi network.</p>', btn("Open Automate", "text", ic="external"))}</sc-if>
<sc-if value="[[b_nodata]]" hint-placeholder-val="[[false]]">{banner("heat", "clock", '<p class="t-title" style="color:inherit">No data from Automate since 18:10</p><p class="t-sub" style="color:inherit">3 reports missed. Own recording continues, so levels stay live. Check that the flow is running.</p>', btn("Open Automate", "text", ic="external"))}</sc-if>
<sc-if value="[[b_token]]" hint-placeholder-val="[[false]]">{banner("error", "key", '<p class="t-title" style="color:inherit">Wrong token from Automate</p><p class="t-sub" style="color:inherit">The last 3 reports (19:05, 19:10, 19:15) used a different token and were ignored. Copy the token below into the flow.</p>', btn("Copy token", "text", ic="copy"))}</sc-if>
<sc-if value="[[b_perm]]" hint-placeholder-val="[[false]]">{banner("error", "lock", '<p class="t-title" style="color:inherit">Battery stats permission missing</p><p class="t-sub" style="color:inherit">Android removed the grant, which happens after a reinstall or on a new phone. Grant it again through Shizuku.</p>', btn("Grant again", "text"))}</sc-if>

<div class="card" style="gap:6px">
  <div style="display:flex; align-items:center; gap:14px">{icon("phone")}<div class="row__main"><p class="t-title">Own recording</p></div>{switch("Own recording")}</div>
  <p class="t-sub">Measures every 2 s while charging or while the app is open, every minute otherwise. Works on every phone.</p>
  {status("own")}
</div>
<div style="height:8px"></div>
<div class="card" style="gap:6px">
  <div style="display:flex; align-items:center; gap:14px">{icon("key")}<div class="row__main"><p class="t-title">Privileged: Shizuku</p></div>
  <button class="swtap" type="button" role="switch" aria-checked="[[shizOn]]" aria-label="Privileged: Shizuku"><span class="sw" aria-checked="[[shizOn]]" aria-hidden="true"></span></button></div>
  <p class="t-sub">A one-time grant through Shizuku. Adds Android's own health number, first-use date and per-app battery use.</p>
  {status("shiz")}
  <sc-if value="[[shizSetup]]" hint-placeholder-val="[[true]]"><div style="display:flex; gap:8px; padding-top:4px">{btn("Set up", "tonal")}{btn("What Shizuku is", "text", ic="external")}</div></sc-if>
</div>
<div style="height:8px"></div>
<div class="card" style="gap:8px">
  <div style="display:flex; align-items:center; gap:14px">{icon("sync")}<div class="row__main"><p class="t-title">Privileged: Automate</p></div>{switch("Privileged: Automate")}</div>
  <p class="t-sub">An Automate flow re-grants access and sends what the grant alone can't read: full capacity from the kernel
  and per-bud levels. Sends every 15 min and when you open the app.</p>
  <div style="height:6px"></div>
  <div class="field" data-error="[[tokenError]]" style="background:var(--surface-container)"><span class="field__label">Token for this phone</span>
    <span class="field__val tnum">[[token]]</span>{'<button class="ib" type="button" aria-label="Copy token">' + icon("copy") + '</button>'}{'<button class="ib" type="button" aria-label="Make a new token">' + icon("refresh") + '</button>'}</div>
  <p class="fieldhelp">Paste it into the flow's first block. A new token stops the old flow.</p>
  {status("auto")}
  <div style="display:flex; gap:8px; flex-wrap:wrap; padding-top:4px">{btn("Get the flow", "tonal", ic="external")}{btn("Send test", "text")}</div>
</div>
<p class="t-sub divtxt">The privileged sources are optional and meant for people comfortable with Shizuku or Automate. battery-sync never
asks for root.</p>
<div class="spacer"></div>
"""


def source_vals(data: str, lang: str, state: str) -> dict:
    v = {"s": D.strings(lang), "sb": f'{D.phone(data)["lvl"]}%', "token": "BSYNC-7Q4K-M2XD-9PFA", "tokenError": None,
         "shizOn": "false", "shizSetup": True}
    if data == "worst" and state == "ok":
        state = "nodata"
    for k in ("privoff", "nodata", "token", "perm"):
        v[f"b_{k}"] = state == k
    for p in ("own", "shiz", "auto"):
        for t in ("ok", "warn", "bad", "off"):
            v[f"{p}_{t}"] = False
    v |= {"own_ok": True, "ownStatus": "Running · last reading 19:24"}
    v |= {"shiz_off": True, "shizStatus": "Not set up"}
    v |= {"auto_ok": True, "autoStatus": "Last report 19:20 · on time for 6 days"}
    if state == "privoff":
        v |= {"auto_ok": False, "auto_warn": True, "autoStatus": "Heartbeat 19:20 · privileged mode off since 18:40"}
    elif state == "nodata":
        v |= {"auto_ok": False, "auto_warn": True, "autoStatus": "No data since 18:10 · 3 reports missed"}
    elif state == "token":
        v |= {"auto_ok": False, "auto_bad": True, "autoStatus": "Ignored 3 reports with a different token", "tokenError": ""}
    elif state == "perm":
        v |= {"shizOn": "true", "shizSetup": False, "shiz_off": False, "shiz_bad": True,
              "shizStatus": "Shizuku is running, but the battery stats grant is missing"}
    return v


BOARDS.append({"name": "ASource", "title": "Data source", "page": "phone", "vals": source_vals,
               "states": ["ok", "privoff", "nodata", "token", "perm"],
               "template": screen(SOURCE, top=topbar("Data source", "ASettings.dc.html"))})
