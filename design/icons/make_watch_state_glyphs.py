"""Derive the watch's device-state glyphs ic_bs_<kind>_{charging,full,low}.xml for keyboard, mouse and the selectable icon keys
(doorbell, camera, lock, thermostat, sensor, light, tablet, trackpad, desktop, home).

    python3 design/icons/make_watch_state_glyphs.py

The badge geometry (clip ring, bolt / plug / "!" disc, 0.87719 scale) is the Round 5 board's, copied from the controller's state glyphs;
only the Material Symbols device path changes. Run after make_android_drawables.py and make_custom_device_icons.py (the plain glyphs of the new keys); the other kinds' state glyphs come from the boards.
"""
import re
from pathlib import Path

KEYS = ("keyboard", "mouse", "doorbell", "camera", "lock", "thermostat", "sensor", "light", "tablet", "trackpad", "desktop", "home")
W = Path(__file__).resolve().parents[2] / "wear/src/main/res/drawable"
paths = {k: re.search(r'pathData="([^"]+)"', (W / f"ic_bs_{k}.xml").read_text()).group(1) for k in KEYS}
for st in ("charging", "full", "low"):
    template = (W / f"ic_bs_controller_{st}.xml").read_text()
    for k, d in paths.items():
        out = template.replace("ic_bs_controller", f"ic_bs_{k}")
        out = re.sub(r'(<group android:translateY="960">\s*<path android:fillColor="@android:color/white" android:pathData=")[^"]+(")',
                     lambda m: m.group(1) + d + m.group(2), out)
        assert d in out
        (W / f"ic_bs_{k}_{st}.xml").write_text(out)
