"""Generate every battery-sync board and canvas.json.

    uv run --python 3.12 python design/canvas/build/build.py [Board1,Board2]

Boards go to design/canvas/project/. Each module exposes BOARDS (screens: name, title, page, template, vals, size,
states, langs, wear, css) and optionally COMPOSITES (boards that import others side by side with pinned tweaks).
Render and check them with:

    node design/canvas/build/render.mjs design/canvas/project design/canvas/renders
"""
from __future__ import annotations

import importlib
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import kit  # noqa: E402
from common import OUT, write_board, write_composite  # noqa: E402

MODULES = ["a_home", "a_phone", "a_health", "a_devices", "a_history", "a_alerts", "a_settings", "a_onboarding",
           "a_shade", "widgets", "wear", "icons", "composites"]

PAGES = [
    ("phone", "Phone app"),
    ("states", "Phone app: states and flows"),
    ("widgets", "Home-screen widgets"),
    ("watch", "Watch: complications, tile, app"),
    ("icons", "Icons and app icon"),
    ("dark", "Dark theme"),
    ("stress", "Stress tests: worst case, 200% text, Urdu"),
]


def main(only: set[str] | None) -> list[dict]:
    OUT.mkdir(parents=True, exist_ok=True)
    boards, comps = [], []
    for m in MODULES:
        if not (Path(__file__).parent / f"{m}.py").exists():
            continue
        mod = importlib.import_module(m)
        boards += getattr(mod, "BOARDS", [])
        comps += getattr(mod, "COMPOSITES", [])
    for b in boards:
        if not only or b["name"] in only:
            write_board(b, b.get("css", kit.CSS))
    for c in comps:
        if not only or c["name"] in only:
            write_composite(c)
        else:
            gap = c.get("gap", 48)
            c["size"] = (sum(f.get("w", 412) for f in c["frames"]) + gap * (len(c["frames"]) - 1),
                         max(f.get("h", 915) for f in c["frames"]) + 44)
    return boards + comps


def canvas(made: list[dict]) -> dict:
    boards, notes, order = {}, {}, []
    for pid, pname in PAGES:
        items = [b for b in made if b.get("page") == pid]
        screens = [b for b in items if "frames" not in b]
        comps = [b for b in items if "frames" in b]
        x = y = 0
        row_h = maxw = 0
        per_row = 6
        for i, b in enumerate(screens):
            if i and i % per_row == 0:
                y += row_h + 160
                x = row_h = 0
            w, h = b.get("size", (412, 915))
            boards[f"{b['name']}.dc.html"] = {"x": x, "y": y, "w": w, "h": h, "title": b["title"], "page": pid}
            order.append(f"{b['name']}.dc.html")
            x += w + 80
            row_h = max(row_h, h)
            maxw = max(maxw, x - 80)
        y = (y + row_h + 300) if screens else 0
        for c in comps:
            w, h = c["size"]
            boards[f"{c['name']}.dc.html"] = {"x": 0, "y": y, "w": w, "h": h, "title": c["title"], "page": pid}
            order.append(f"{c['name']}.dc.html")
            y += h + 300
            maxw = max(maxw, w)
        notes[f"t-{pid}"] = {"x": 0, "y": -300, "text": pname, "kind": "title1", "maxW": max(maxw, 900), "page": pid}
    return {"v": 3, "createdOnFiles": {"v": 1, "at": "2026-11-28T19:30:00Z"}, "title": "battery-sync design",
            "launch": {"view": "canvas", "page": "phone"},
            "pages": [{"id": pid, "name": name} for pid, name in PAGES],
            "boards": boards, "order": order, "notes": notes, "designSystems": []}


if __name__ == "__main__":
    only = set(sys.argv[1].split(",")) if len(sys.argv) > 1 else None
    made = main(only)
    if not only:
        (OUT / "canvas.json").write_text(json.dumps(canvas(made), indent=2, ensure_ascii=False) + "\n")
    print(f"wrote {len(made) if not only else len(only)} boards to {OUT}")
