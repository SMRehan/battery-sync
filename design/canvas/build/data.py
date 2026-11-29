"""Sample data shared by every board, so all boards agree.

Demo: Saturday 28 November 2026, 19:24, matching Rehan's watch face screenshot (phone 82%, watch 100%).
Worst: the realistic worst case (long user-set names, critical and hot phone, split buds, stale devices, no level).
One: only the phone, no other devices yet.

Ordering and merging follow Pixel's Batteries widget (research/pixel-battery-widget.md §4): connected before not
connected, then lowest first; buds merge into one row when L and R differ by <= 24 points and share charging and
connected state. battery-sync keeps the phone first on every surface (decision logged in design/review.md).
"""
from __future__ import annotations

from common import ic_flags

LOW = 15  # config_lowBatteryWarningLevel fallback

# --------------------------------------------------------------------------------------------- strings (en / ur)
S = {
    "back": ("Back", "واپس"),
    "navDevices": ("Devices", "آلات"), "navHistory": ("History", "تاریخچہ"), "navAlerts": ("Alerts", "الرٹس"),
    "navLabel": ("Main", "مرکزی"),
    "devices": ("Devices", "آلات"), "settings": ("Settings", "ترتیبات"), "otherDevices": ("Other devices", "دوسرے آلات"),
    "connected": ("Connected", "منسلک"), "notConnected": ("Not connected", "منسلک نہیں"),
    "charging": ("Charging", "چارج ہو رہا ہے"), "discharging": ("Discharging", "ڈسچارج ہو رہا ہے"),
    "charged": ("Charged", "مکمل چارج"), "onCharger": ("on charger", "چارجر پر"), "low": ("Low", "کم"),
    "left": ("Left", "بایاں"), "right": ("Right", "دایاں"), "case": ("Case", "کیس"),
    "health": ("Health", "صحت"), "noLevel": ("No battery level reported", "بیٹری کی سطح نہیں بتائی"),
    "batteries": ("Batteries", "بیٹریاں"), "open": ("Open", "کھولیں"), "refresh": ("Refresh", "تازہ کریں"),
    "phone": ("Phone", "فون"), "watch": ("Watch", "گھڑی"), "updated": ("Updated", "اپ ڈیٹ"),
    "phoneNotConnected": ("Phone not connected", "فون منسلک نہیں"), "lastUpdate": ("Last update", "آخری اپ ڈیٹ"),
    "noReading": ("No reading yet", "ابھی کوئی ریڈنگ نہیں"),
}


def strings(lang: str) -> dict:
    i = 0 if lang == "en" else 1
    return {k: v[i] for k, v in S.items()}


def ago(minutes: int, lang: str) -> str:
    if minutes < 60:
        n, u = minutes, ("m", "منٹ")
    elif minutes < 48 * 60:
        n, u = minutes // 60, ("h", "گھنٹے")
    else:
        n, u = minutes // (24 * 60), ("d", "دن")
    return f"{n} {u[0]} ago" if lang == "en" else f"{n} {u[1]} پہلے"


def ago_short(minutes: int) -> str:
    """Complication-length age: 26m, 2h, 3d."""
    if minutes < 60:
        return f"{minutes}m"
    if minutes < 48 * 60:
        return f"{minutes // 60}h"
    return f"{minutes // 1440}d"


# --------------------------------------------------------------------------------------------- devices
def _phone(name, lvl, state, current, temp, volt, health, **kw):
    return {"kind": "phone", "name": name, "lvl": lvl, "state": state, "current": current, "temp": temp,
            "volt": volt, "health": health, "connected": True, "age": 0} | kw


DATA = {
    "demo": {
        "phone": _phone("Pixel 8", 82, "disch", -412, 31.4, 3.86, 87, until="23:40", next30="23:40", in30="4 h 16 m",
                        next10="01:05", in10="5 h 41 m", rate="6.1"),
        "devices": [
            {"kind": "watch", "name": "Pixel Watch 2", "lvl": 100, "state": "full", "connected": True, "age": 0, "since": "18:45"},
            {"kind": "buds", "name": "Pixel Buds Pro 2", "L": 64, "R": 58, "C": 41, "chgL": False, "chgR": False,
             "chgC": False, "connected": True, "age": 0},
            {"kind": "headphones", "name": "WH-1000XM5", "lvl": 47, "state": "disch", "connected": False, "age": 124},
            {"kind": "controller", "name": "Wireless controller", "lvl": 12, "state": "disch", "connected": True, "age": 0},
        ],
    },
    "worst": {
        "phone": _phone("Aleksandra's Pixel 9 Pro Fold", 3, "disch", -2871, 44.8, 3.41, 78, until="19:33",
                        next30=None, in30=None, next10=None, in10=None, shutdown="9 min", rate="24.6"),
        "devices": [
            {"kind": "watch", "name": "Galaxy Watch7 Classic (Aleksandra Wiśniewska-Kowalczyk)", "lvl": 31, "state": "disch",
             "connected": False, "age": 3 * 1440 + 302},
            {"kind": "buds", "name": "Buds Pro – Bartholomew's spare pair for the gym bag", "L": 100, "R": 12, "C": None,
             "chgL": True, "chgR": False, "chgC": False, "connected": True, "age": 0},
            {"kind": "controller", "name": "DualSense Wireless Controller", "lvl": 1, "state": "chg", "connected": True, "age": 0},
            {"kind": "keyboard", "name": "Keychron K3 Pro (Bluetooth 5.1)", "lvl": 7, "state": "disch", "connected": True, "age": 0},
            {"kind": "headphones", "name": "WH-1000XM5", "lvl": 100, "state": "disch", "connected": False, "age": 26},
            {"kind": "stylus", "name": "Pen", "lvl": 100, "state": "full", "connected": True, "age": 0},
            {"kind": "speaker", "name": "Kitchen speaker", "lvl": None, "state": "disch", "connected": True, "age": 0},
            {"kind": "car", "name": "Car audio", "lvl": None, "state": "disch", "connected": True, "age": 0},
        ],
    },
    "one": {
        "phone": _phone("Pixel 8", 54, "chg", 1580, 33.0, 4.12, 87, full="20:35", to80="19:52", in80="28 m"),
        "devices": [],
    },
}

CHARGING_PHONE = _phone("Pixel 8", 64, "chg", 1612, 33.0, 4.08, 87, full="20:35", to80="19:52", in80="28 m")


def phone(data: str, state: str = "default") -> dict:
    p = dict(DATA[data]["phone"])
    if state == "charging" and data == "demo":
        p = dict(CHARGING_PHONE)
    return p


def raw_devices(data: str, state: str = "default") -> list[dict]:
    devs = [dict(d) for d in DATA[data]["devices"]]
    if state == "disconnected" and data == "demo":
        for d in devs:
            if d["kind"] in ("watch", "buds"):
                d["connected"], d["age"] = False, 74
                if d["kind"] == "watch":
                    d["state"] = "disch"
    return devs


def fam_for(lvl, connected: bool, kind: str) -> str:
    if lvl is None:
        return "none"
    if not connected:
        return "stale"
    if lvl <= LOW:
        return "low"
    return "phone" if kind == "phone" else "accessory"


def _status(d: dict, lvl, chg: bool, s: dict, lang: str) -> tuple[str, dict]:
    flags = {"sg": False, "sg_bolt": False, "sg_low": False, "sg_unlinked": False, "sg_heat": False}
    if lvl is None:
        return s["noLevel"], flags
    if not d["connected"]:
        flags |= {"sg": True, "sg_unlinked": True}
        return f'{s["notConnected"]} · {ago(d["age"], lang)}', flags
    if chg:
        flags |= {"sg": True, "sg_bolt": True}
        return s["charging"], flags
    if d.get("state") == "full":
        flags |= {"sg": True, "sg_bolt": True}
        return f'{s["charged"]} · {s["onCharger"]}', flags
    if lvl <= LOW:
        flags |= {"sg": True, "sg_low": True}
        return f'{s["low"]} · {s["connected"].lower() if lang == "en" else s["connected"]}', flags
    return s["connected"], flags


def pct(lvl) -> str:
    return "—" if lvl is None else f"{lvl}%"


HREF = {"watch": "AWatch.dc.html", "buds": "ABuds.dc.html", "budL": "ABuds.dc.html", "budR": "ABuds.dc.html",
        "case": "ABuds.dc.html", "phone": "APhone.dc.html"}


def expand(devs: list[dict], lang: str, *, keep_case: bool = True) -> list[dict]:
    """Raw devices -> display rows (buds merged or split), sorted connected-first then lowest-first."""
    s = strings(lang)
    rows = []
    for d in devs:
        if d["kind"] != "buds":
            lvl = d["lvl"]
            line, flags = _status(d, lvl, d.get("state") == "chg", s, lang)
            rows.append({"kind": d["kind"], "name": d["name"], "lvl": lvl, "line": line, "flags": flags,
                         "connected": d["connected"], "age": d.get("age", 0), "group": d["name"], "sort": lvl if lvl is not None else 999})
            continue
        L, R, C = d["L"], d["R"], d["C"]
        merge = (L is not None and R is not None and abs(L - R) <= 24 and d["chgL"] == d["chgR"])
        group_min = min(x for x in (L, R, C) if x is not None)
        if merge:
            lvl = min(L, R)
            line_bits = [f'{s["left"]} {L}%', f'{s["right"]} {R}%'] + ([f'{s["case"]} {C}%'] if C is not None else [])
            _, flags = _status(d, lvl, d["chgL"], s, lang)
            line = " · ".join(line_bits) if d["connected"] else f'{s["notConnected"]} · {ago(d["age"], lang)}'
            rows.append({"kind": "buds", "name": d["name"], "lvl": lvl, "line": line, "flags": flags,
                         "connected": d["connected"], "age": d.get("age", 0), "group": d["name"], "sort": group_min})
        else:
            for side, lv, chg in (("budL", L, d["chgL"]), ("budR", R, d["chgR"])):
                line, flags = _status(d, lv, chg, s, lang)
                lab = s["left"] if side == "budL" else s["right"]
                rows.append({"kind": side, "name": d["name"], "lvl": lv, "line": f"{lab} · {line}", "flags": flags,
                             "connected": d["connected"], "age": d.get("age", 0), "group": d["name"], "sort": group_min})
            if keep_case:
                line, flags = _status(d, C, d["chgC"], s, lang)
                rows.append({"kind": "case", "name": d["name"], "lvl": C, "line": f'{s["case"]} · {line}', "flags": flags,
                             "connected": d["connected"], "age": d.get("age", 0), "group": d["name"], "sort": group_min})
    known = [r for r in rows if r["lvl"] is not None or r["kind"] == "case"]
    known.sort(key=lambda r: (not r["connected"], r["sort"]))  # stable: L, R, case stay together
    return known


def no_level(devs: list[dict]) -> list[str]:
    return [d["name"] for d in devs if d["kind"] != "buds" and d.get("lvl") is None]


def pill(r: dict, lang: str) -> dict:
    fam = fam_for(r["lvl"], r["connected"], r["kind"])
    s = strings(lang)
    aria = f'{r["name"]}, {pct(r["lvl"])}, {r["line"]}'
    return {"fam": fam, "lvl": r["lvl"] or 0, "name": r["name"], "line": r["line"], "pct": pct(r["lvl"]),
            "href": HREF.get(r["kind"], "ADevice.dc.html"), "aria": aria, **r["flags"], **ic_flags(r["kind"])}


def pills(data: str, lang: str, state: str = "default") -> list[dict]:
    return [pill(r, lang) for r in expand(raw_devices(data, state), lang)]
