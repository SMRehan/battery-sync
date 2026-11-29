"""Devices (home): phone card, other devices as fill pills, banners for source and permission problems."""
from __future__ import annotations

import data as D
from common import ic_flags, icon, icon_all, sicon
from kit import banner, btn, device_list, ibtn, nav, screen, titlebar

BOARDS: list[dict] = []


def L(lang: str, en: str, ur: str) -> str:
    return en if lang == "en" else ur


def ma(v: int) -> str:
    return f"{'−' if v < 0 else '+'}{abs(v):,} mA"


def phone_card(p: dict, lang: str) -> dict:
    s = D.strings(lang)
    fam = "low" if p["lvl"] <= D.LOW else "phone"
    hot = p["temp"] >= 40
    if p["state"] == "chg":
        state = f'{s["charging"]} · {ma(p["current"])}'
        nxt = L(lang, f'80% at {p["to80"]} · full by {p["full"]}', f'{p["to80"]} پر 80% · {p["full"]} تک مکمل')
    else:
        state = f'{s["discharging"]} · {ma(p["current"])}'
        if p.get("shutdown"):
            nxt = L(lang, f'Shuts down in about {p["shutdown"]} · plug in now', f'تقریباً {p["shutdown"]} میں بند ہو جائے گا · ابھی چارج کریں')
        else:
            nxt = L(lang, f'30% at {p["next30"]} · in {p["in30"]}',
                    f'{p["next30"]} پر 30% · {p["in30"].replace(" h ", " گھنٹے ").replace(" m", " منٹ")} میں')
    temp = f'{p["temp"]:.1f} °C'
    aria = f'{p["name"]}, {p["lvl"]}%, {state}. {nxt}'
    return {"fam": fam, "lvl": p["lvl"], "name": p["name"], "pct": f'{p["lvl"]}%', "status": state, "next": nxt,
            "temp": temp, "health": f'{s["health"]} {p["health"]}%', "aria": aria, "hot": hot,
            "chg": p["state"] == "chg", "lowsg": fam == "low" and p["state"] != "chg",
            "plain": not (p["state"] == "chg" or fam == "low")}


SG = (f'<sc-if value="[[ph.chg]]" hint-placeholder-val="[[false]]"><span class="sg" aria-hidden="true">{icon("bolt", 16)}</span></sc-if>'
      f'<sc-if value="[[ph.lowsg]]" hint-placeholder-val="[[false]]"><span class="sg" aria-hidden="true">{icon("low", 16)}</span></sc-if>')

PHONE_CARD = f"""
<a class="pcard fill fam-[[ph.fam]]" href="APhone.dc.html" style="--lvl: [[ph.lvl]]" aria-label="[[ph.aria]]">
  <span class="pcard__top"><span style="--knock: var(--fill); display:inline-flex"><sc-if value="[[ph.chg]]" hint-placeholder-val="[[false]]">{sicon("phone", "charging")}</sc-if><sc-if value="[[ph.lowsg]]" hint-placeholder-val="[[false]]">{sicon("phone", "low")}</sc-if><sc-if value="[[ph.plain]]" hint-placeholder-val="[[true]]">{icon("phone")}</sc-if></span><span class="t-title" dir="auto">[[ph.name]]</span></span>
  <span class="pcard__row"><span class="num-l">[[ph.pct]]</span></span>
  <span class="t-label">[[ph.status]]</span>
  <span class="pcard__facts"><span>{icon("heat")}[[ph.temp]]<sc-if value="[[ph.hot]]" hint-placeholder-val="[[false]]"> · [[s.hot]]</sc-if></span><span>{icon("shield")}[[ph.health]]</span></span>
  <span class="pcard__next">{icon("trend", cls="mirror")}<span>[[ph.next]]</span></span>
</a>"""

icon_all_u = icon_all(24).replace("[[d.", "[[u.")

BODY = f"""
<sc-if value="[[b_source]]" hint-placeholder-val="[[false]]">{banner("heat", "sync", '<p class="t-sub" style="color:inherit">[[s.bSource]]</p>', '<a class="btn btn--text" href="ASource.dc.html">[[s.details]]</a>')}</sc-if>
<sc-if value="[[b_perm]]" hint-placeholder-val="[[false]]">{banner("info", "nearby", '<p class="t-sub" style="color:inherit">[[s.bPerm]]</p>', '<button class="btn btn--text" type="button">[[s.allow]]</button>')}</sc-if>
{PHONE_CARD}
<sc-if value="[[has_devs]]" hint-placeholder-val="[[true]]">
<h2 class="h2">[[s.otherDevices]]<small>[[count]]</small></h2>
{device_list()}
<sc-if value="[[has_nolevel]]" hint-placeholder-val="[[false]]"><p class="t-sub divtxt">[[nolevel]]</p></sc-if>
</sc-if>
<sc-if value="[[empty]]" hint-placeholder-val="[[false]]">
<h2 class="h2">[[s.otherDevices]]</h2>
<div class="card" style="gap:12px; padding:20px">
  <p class="t-title">[[s.emptyTitle]]</p>
  <p class="t-sub">[[s.emptyText]]</p>
  <div class="chips" style="gap:8px">{btn("[[s.allow]]", "tonal", ic="nearby")}{btn("[[s.installWatch]]", "text", ic="watch")}</div>
</div>
</sc-if>
<sc-if value="[[has_up]]" hint-placeholder-val="[[true]]">
<h2 class="h2">[[s.comingUp]]</h2>
<div class="group"><sc-for list="[[up]]" as="u" hint-placeholder-count="3"><div class="pred"><span class="pill__ic" aria-hidden="true" style="color:var(--primary)">{icon_all_u}</span>
<div class="pred__main"><p class="t-title">[[u.title]]</p><p class="t-sub">[[u.sub]]</p><p class="pred__track">{icon("check", 14)}[[u.track]]</p></div></div></sc-for></div>
</sc-if>
<div class="spacer"></div>
"""

TEMPLATE = screen(BODY, top=titlebar("[[s.devices]]", ibtn("settings", "[[s.settings]]", "ASettings.dc.html")), bottom=nav("devices"))

UP = {
    "demo": [
        ("controller", ("Wireless controller runs out around 21:10", "وائرلیس کنٹرولر تقریباً 21:10 پر ختم ہو جائے گا"),
         ("About 1 h 45 m of play left", "تقریباً 1 گھنٹہ 45 منٹ کھیل باقی"),
         ("Learning: 2 sessions so far", "سیکھ رہا ہے: اب تک 2 سیشن")),
        ("buds", ("Buds have enough for Monday 08:10", "پیر 08:10 کے لیے ایئربڈز میں کافی چارج ہے"),
         ("About 2 h 10 m left; you usually listen 45 m", "تقریباً 2 گھنٹے 10 منٹ باقی؛ آپ عموماً 45 منٹ سنتے ہیں"),
         ("Right on 9 of the last 10 mornings", "پچھلی 10 صبحوں میں سے 9 بار درست")),
        ("watch", ("Watch lasts until about Sun 21:30", "گھڑی تقریباً اتوار 21:30 تک چلے گی"),
         ("Counted from when it leaves the charger", "چارجر سے اترنے کے وقت سے"),
         ("Off by 1 h 10 m on average over 21 days", "21 دنوں میں اوسطاً 1 گھنٹہ 10 منٹ کا فرق")),
    ],
    "worst": [
        ("phone", ("Phone shuts down around 19:33", "فون تقریباً 19:33 پر بند ہو جائے گا"),
         ("Draining at −2,871 mA. Plug in now.", "−2,871 mA پر خرچ ہو رہا ہے۔ ابھی چارج کریں۔"),
         ("Off by 3 min on average over 9 days", "9 دنوں میں اوسطاً 3 منٹ کا فرق")),
        ("keyboard", ("Keychron K3 Pro (Bluetooth 5.1) runs out around 20:05", "کی بورڈ تقریباً 20:05 پر ختم ہو جائے گا"),
         ("About 40 m of typing left", "تقریباً 40 منٹ ٹائپنگ باقی"),
         ("Learning: 1 session so far", "سیکھ رہا ہے: اب تک 1 سیشن")),
    ],
    "one": [],
}


def vals(data: str, lang: str, state: str) -> dict:
    s = D.strings(lang)
    p = D.phone(data, state)
    devs = D.raw_devices(data, state)
    if state == "permission":
        devs = [d for d in devs if d["kind"] == "watch"]
    rows = [D.pill(r, lang) for r in D.expand(devs, lang)]
    nl = D.no_level(devs)
    s |= {
        "hot": L(lang, "hot", "گرم"),
        "bSource": L(lang, "No data from Automate since 18:10. Own recording continues, so levels stay live.",
                     "18:10 سے Automate سے کوئی ڈیٹا نہیں آیا۔ اپنی ریکارڈنگ جاری ہے، اس لیے سطحیں تازہ رہیں گی۔"),
        "bPerm": L(lang, "Allow Nearby devices to see your earbuds, headphones and controllers here.",
                   "اپنے ایئربڈز، ہیڈفونز اور کنٹرولرز یہاں دیکھنے کے لیے Nearby devices کی اجازت دیں۔"),
        "details": L(lang, "Details", "تفصیل"), "allow": L(lang, "Allow nearby devices", "اجازت دیں"),
        "emptyTitle": L(lang, "No other devices yet", "ابھی کوئی دوسرا آلہ نہیں"),
        "emptyText": L(lang, "Earbuds, headphones, controllers and other Bluetooth devices show up here when they "
                             "connect. Your watch shows up once battery-sync is installed on it.",
                       "ایئربڈز، ہیڈفونز، کنٹرولرز اور دوسرے بلوٹوتھ آلات منسلک ہوتے ہی یہاں نظر آئیں گے۔ گھڑی پر battery-sync انسٹال کرنے کے بعد گھڑی بھی نظر آئے گی۔"),
        "installWatch": L(lang, "Install on watch", "گھڑی پر انسٹال کریں"),
    }
    n = len(rows)
    count = L(lang, f"{n} with a battery level" if n != 1 else "1 with a battery level", f"{n} بیٹری کے ساتھ")
    nolevel = ""
    if nl:
        names = ", ".join(nl)
        nolevel = L(lang, f"{len(nl)} connected devices don't report a battery level: {names}.",
                    f"{len(nl)} منسلک آلات بیٹری کی سطح نہیں بتاتے: {names}۔")
    s["comingUp"] = L(lang, "Coming up", "آگے کیا ہے")
    up = [{"title": L(lang, *t), "sub": L(lang, *sub), "track": L(lang, *tr), **ic_flags(k)} for k, t, sub, tr in UP[data]]
    return {"up": up, "has_up": bool(up), "s": s, "ph": phone_card(p, lang), "devs": rows, "has_devs": bool(rows), "empty": not rows,
            "count": count, "nolevel": nolevel, "has_nolevel": bool(nl), "sb": f'{p["lvl"]}%',
            "b_source": state == "source" or data == "worst", "b_perm": state == "permission"}


BOARDS.append({"name": "AHome", "title": "Devices", "page": "phone", "template": TEMPLATE, "vals": vals,
               "states": ["default", "charging", "source", "permission"], "langs": True})
