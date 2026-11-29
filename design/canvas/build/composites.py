"""Boards that show other boards side by side with pinned tweaks: states, flows, dark theme, stress tests."""
from __future__ import annotations

COMPOSITES: list[dict] = []


def f(board: str, label: str, w: int = 412, h: int = 915, **props) -> dict:
    return {"board": board, "label": label, "w": w, "h": h, "props": props}


def watch(board: str, label: str, **props) -> dict:
    return {"board": board, "label": label, "w": 384, "h": 384, "props": props, "radius": 192}


def add(name, title, page, frames, **kw):
    COMPOSITES.append({"name": name, "title": title, "page": page, "frames": frames, **kw})


add("CFlowOnboarding", "First run: welcome to watch", "states",
    [f("AOnboarding", "Welcome", state="welcome"), f("AOnboarding", "Nearby devices", state="nearby"),
     f("AOnboarding", "Notifications", state="notifications"), f("AOnboarding", "Usage access (prominent disclosure)", state="usage"),
     f("AOnboarding", "Watch found", state="watch")])
add("CHomeStates", "Devices: states", "states",
    [f("AHome", "Default", state="default"), f("AHome", "Phone charging", state="charging"), f("AHome", "Source went quiet", state="source"),
     f("AHome", "Nearby devices not allowed", state="permission"), f("AHome", "Only the phone", data="one", state="default")])
add("CPhoneStates", "Phone and health: states", "states",
    [f("APhone", "Discharging", state="discharging"), f("APhone", "Charging, alarm at 80%", state="charging"),
     f("APhone", "Hot while charging", state="hot"), f("AHealth", "Health", state="default"), f("AHealth", "Choosing the method", state="override")])
add("CSourceStates", "Data source: status banners", "states",
    [f("ASource", "All working", state="ok"), f("ASource", "Privileged mode off", state="privoff"), f("ASource", "No data since 18:10", state="nodata"),
     f("ASource", "Wrong token", state="token"), f("ASource", "Permission missing", state="perm")])
add("CShadeStates", "Notifications", "states",
    [f("AShade", "One ongoing notification, expanded", state="expanded"), f("AShade", "Collapsed", state="collapsed"),
     f("AShade", "Phone charging: same notification", state="charging"), f("AShade", "An alert: heads-up, clears itself", state="alert"),
     f("AShade", "Worst case", state="expanded", data="worst"), f("AShade", "Dark", state="expanded", theme="dark")])

add("CWidgetStates", "Widgets: states", "widgets",
    [f("AWidgets", "Default", state="default"), f("AWidgets", "Phone charging", state="charging"),
     f("AWidgets", "Watch and buds out of range", state="disconnected"), f("AWidgets", "Only the phone", data="one", state="default"),
     f("AWidgets", "Dark", theme="dark", state="default")])
add("CWidgetColours", "Widgets in three wallpapers, light and dark", "widgets",
    [f("AWidgets", "Brand, light", colour="brand", theme="light"), f("AWidgets", "Blue wallpaper, light", colour="wallBlue", theme="light"),
     f("AWidgets", "Warm wallpaper, light", colour="wallWarm", theme="light"), f("AWidgets", "Blue wallpaper, dark", colour="wallBlue", theme="dark"),
     f("AWidgets", "Warm wallpaper, dark", colour="wallWarm", theme="dark")])

add("CFaceStates", "Complications on a face: states", "watch",
    [watch("WFace", "Connected", state="connected"), watch("WFace", "Phone charging", state="charging"), watch("WFace", "Phone low", state="low"),
     watch("WFace", "Phone not connected", state="notconnected"), watch("WFace", "No reading yet", state="nodata")],
    text_opts=["100%", "124%"])
add("CTileAppStates", "Tile and app: states", "watch",
    [watch("WTile", "Tile", state="default"), watch("WTile", "Tile, phone not connected", state="notconnected"),
     watch("WApp", "App", state="default"), watch("WApp", "App, phone not connected", state="notconnected"),
     watch("WTile", "Tile, blue face colours", state="default", colour="wallBlue")],
    text_opts=["100%", "124%"])

add("CDarkPhone", "Dark: main screens", "dark",
    [f("AHome", "Devices", theme="dark"), f("APhone", "Phone", theme="dark"), f("AHealth", "Health", theme="dark"),
     f("AHistory", "History", theme="dark"), f("AAlerts", "Alerts", theme="dark")])
add("CDarkMore", "Dark: details, settings, first run", "dark",
    [f("AWatch", "Watch", theme="dark"), f("ABuds", "Earbuds", theme="dark"), f("ADevice", "Other device", theme="dark"),
     f("ASettings", "Settings", theme="dark"), f("ASource", "Data source: wrong token", theme="dark", state="token"),
     f("AOnboarding", "Usage access", theme="dark", state="usage"), f("AShade", "Notification", theme="dark", state="expanded")])
add("CDarkWallpapers", "Dark: Devices in three wallpapers", "dark",
    [f("AHome", "Brand", theme="dark", colour="brand"), f("AHome", "Blue wallpaper", theme="dark", colour="wallBlue"),
     f("AHome", "Warm wallpaper", theme="dark", colour="wallWarm"), f("AHome", "Blue, light", theme="light", colour="wallBlue"),
     f("AHome", "Warm, light", theme="light", colour="wallWarm")])

add("CStressWorst", "Worst case: long names, critical and hot, split buds, stale", "stress",
    [f("AHome", "Devices", data="worst"), f("APhone", "Phone", data="worst"), f("AHealth", "Health: methods disagree", data="worst"),
     f("AHistory", "History", data="worst"), f("AAlerts", "Alerts", data="worst"), f("ABuds", "Split buds", data="worst"),
     f("AWidgets", "Widgets", data="worst")])
add("CStressText", "200% text (Android 14 non-linear scaling)", "stress",
    [f("AHome", "Devices", text="200%"), f("APhone", "Phone", text="200%"), f("AHealth", "Health", text="200%"),
     f("ASource", "Data source", text="200%", state="token"), f("AWidgets", "Widgets", text="200%"), f("AAlerts", "Alerts", text="200%")])
add("CStressOne", "One device: only the phone, first day", "stress",
    [f("AHome", "Devices", data="one"), f("APhone", "Phone", data="one"), f("AHealth", "Health: learning", data="one"),
     f("AHistory", "History", data="one"), f("AAlerts", "Alerts: none yet", data="one"), f("AWidgets", "Widgets", data="one")])
add("CStressUrdu", "Urdu, right to left", "stress",
    [f("AHome", "Devices", lang="ur"), f("AHome", "Devices, dark", lang="ur", theme="dark"), f("AWidgets", "Widgets", lang="ur"),
     watch("WTile", "Tile", lang="ur", text="100%"), watch("WApp", "App", lang="ur", text="100%")])

# ---- dark beside light on each page (Rehan, 28 Nov: "design in dark theme as well")
add("CPhoneDarkA", "Dark: Devices to Other device", "phone",
    [f("AHome", "Devices", theme="dark"), f("APhone", "Phone", theme="dark"), f("AHealth", "Battery health", theme="dark"),
     f("AWatch", "Watch", theme="dark"), f("ABuds", "Earbuds", theme="dark"), f("ADevice", "Other device", theme="dark")])
add("CPhoneDarkB", "Dark: History to Notification", "phone",
    [f("AHistory", "History", theme="dark"), f("AAlerts", "Alerts", theme="dark"), f("ASettings", "Settings", theme="dark"),
     f("ASource", "Data source", theme="dark"), f("AOnboarding", "First run", theme="dark"), f("AShade", "Notification", theme="dark", state="expanded")])
add("CDeviceHealth", "Health for every device: watch, earbuds, headphones", "states",
    [f("AWatch", "Watch: mAh vs capacity you entered"), f("ABuds", "Earbuds: listening time vs rated life"),
     f("ADevice", "Headphones: not set up", state="default"), f("ADevice", "Entering rated life", state="setup"),
     f("ADevice", "Headphones: health set", state="health")])
add("CWidgetsDark", "Widgets, dark", "widgets",
    [f("AWidgets", "Default", theme="dark"), f("AWidgets", "Charging", theme="dark", state="charging"),
     f("AWidgets", "Out of range", theme="dark", state="disconnected"), f("AWidgets2", "1x1, 2x1, 2x2", theme="dark"),
     f("AWidgets2", "1x1, 2x1, 2x2, charging", theme="dark", state="charging")])
add("CWidgets2States", "Small widgets: states", "widgets",
    [f("AWidgets2", "Default"), f("AWidgets2", "Charging", state="charging"), f("AWidgets2", "Watch out of range", state="disconnected"),
     f("AWidgets2", "Blue wallpaper", colour="wallBlue"), f("AWidgets2", "Worst case", data="worst")])
add("CWatchPhone", "Phone on the watch: tile and app screen", "watch",
    [watch("WTilePhone", "Tile", state="default"), watch("WTilePhone", "Tile, charging", state="charging"),
     watch("WTilePhone", "Tile, not connected", state="notconnected"), watch("WAppPhone", "App: phone", state="default"),
     watch("WAppPhone", "App: phone charging", state="charging"), watch("WAppPhone", "App: not connected", state="notconnected")],
    text_opts=["100%", "124%"])
add("CIconsDark", "Icons and app icon, dark", "icons",
    [f("IIcons", "Icon set", theme="dark", w=1320, h=980), f("IAppIcon", "App icon", theme="dark", w=1320, h=760)])

add("CMyFaceStates", "Your face's slot types: edge arc, curved text, squares, icon row", "watch",
    [watch("WMyFace", "Connected", state="connected"), watch("WMyFace", "Charging", state="charging"), watch("WMyFace", "Low: red tint", state="low"), watch("WMyFace", "Watch charging", state="watchcharging"),
     watch("WMyFace", "Not connected: grey, age counts itself", state="notconnected"), watch("WMyFace", "Always-on (ambient)", state="ambient")],
    text_opts=["100%", "124%"])
