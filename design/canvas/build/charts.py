"""Inline SVG charts drawn from sample data. Colours are CSS variables, so charts follow theme and scheme."""
from __future__ import annotations


def _path(points: list[tuple[float, float]]) -> str:
    return "M" + " L".join(f"{x:.1f} {y:.1f}" for x, y in points)


def health_chart(series: list[dict], *, w: int = 356, h: int = 190, label: str) -> str:
    """series: [{values: [(month_index, pct)], style: solid|dash|dot|dashdot, color, width}] over months 0..26.
    Month 0 = Dec 2025, 11 = Nov 2026 (now), 25 = Jan 2028. y from 78 to 100."""
    left, right, top, bottom = 30, 8, 10, 22
    pw, ph = w - left - right, h - top - bottom
    x = lambda m: left + pw * m / 26
    y = lambda v: top + ph * (100 - v) / 22
    out = [f'<svg width="{w}" height="{h}" viewBox="0 0 {w} {h}" role="img" aria-label="{label}">']
    for v in (80, 90, 100):
        out.append(f'<line x1="{left}" x2="{w - right}" y1="{y(v):.1f}" y2="{y(v):.1f}" stroke="var(--outline-variant)" stroke-width="1" '
                   f'stroke-dasharray="{"0" if v == 80 else "2 4"}"/>')
        out.append(f'<text x="{left - 6}" y="{y(v) + 4:.1f}" text-anchor="end">{v}%</text>')
    out.append(f'<rect x="{x(11):.1f}" y="{top}" width="{x(26) - x(11):.1f}" height="{ph}" fill="var(--surface-container-high)" opacity=".7"/>')
    for m, t in ((0, "Dec"), (6, "Jun"), (11, "Now"), (18, "Jun 27"), (25, "Jan 28")):
        out.append(f'<text x="{x(m):.1f}" y="{h - 6}" text-anchor="middle">{t}</text>')
    dash = {"solid": "", "dash": "7 5", "dot": "1.5 4.5", "dashdot": "9 4 2 4"}
    for s in series:
        pts = [(x(m), y(v)) for m, v in s["values"]]
        out.append(f'<path d="{_path(pts)}" fill="none" stroke="{s["color"]}" stroke-width="{s.get("width", 2.5)}" '
                   f'stroke-linecap="round" stroke-linejoin="round" stroke-dasharray="{dash[s["style"]]}"/>')
    out.append(f'<circle cx="{x(25):.1f}" cy="{y(80):.1f}" r="4.5" fill="var(--primary)"/>')
    out.append(f'<text x="{x(25) - 8:.1f}" y="{y(80) - 9:.1f}" text-anchor="end" style="fill: var(--on-surface)">80% about Jan 2028</text>')
    out.append("</svg>")
    return "".join(out)


def level_chart(points: list[tuple[float, float]], *, charging: list[tuple[float, float]], screen: list[tuple[float, float]],
                now: float, forecast: list[tuple[float, float]], w: int = 356, h: int = 210, label: str,
                hours: int = 24, ticks=((0, "00"), (6, "06"), (12, "12"), (18, "18"), (24, "24"))) -> str:
    """Level over a day: line (primary), charging bands, screen-on strip, dashed forecast."""
    left, right, top, bottom = 34, 8, 10, 48
    pw, ph = w - left - right, h - top - bottom
    x = lambda t: left + pw * t / hours
    y = lambda v: top + ph * (100 - v) / 100
    out = [f'<svg width="{w}" height="{h}" viewBox="0 0 {w} {h}" role="img" aria-label="{label}">']
    for v in (0, 50, 100):
        out.append(f'<line x1="{left}" x2="{w - right}" y1="{y(v):.1f}" y2="{y(v):.1f}" stroke="var(--outline-variant)" stroke-width="1" '
                   f'stroke-dasharray="{"0" if v == 0 else "2 4"}"/>')
        out.append(f'<text x="{left - 6}" y="{y(v) + 4:.1f}" text-anchor="end">{v}%</text>')
    out.append(f'<path d="{_path([(x(t), y(v)) for t, v in points])}" fill="none" stroke="var(--primary)" stroke-width="3" '
               f'stroke-linejoin="round" stroke-linecap="round"/>')
    if forecast:
        out.append(f'<path d="{_path([(x(t), y(v)) for t, v in forecast])}" fill="none" stroke="var(--primary)" stroke-width="2.5" '
                   f'stroke-dasharray="6 5" stroke-linecap="round"/>')
        ft, fv = forecast[-1]
        out.append(f'<circle cx="{x(ft):.1f}" cy="{y(fv):.1f}" r="4" fill="var(--surface-container)" stroke="var(--primary)" stroke-width="2.5"/>')
    nx = x(now)
    out.append(f'<line x1="{nx:.1f}" x2="{nx:.1f}" y1="{top}" y2="{top + ph}" stroke="var(--on-surface)" stroke-width="1.5"/>')
    cy = top + ph + 7
    out.append(f'<rect x="{left}" y="{cy}" width="{pw}" height="6" rx="3" fill="var(--surface-container-highest)"/>')
    for a, b in charging:
        out.append(f'<rect x="{x(a):.1f}" y="{cy}" width="{max(x(b) - x(a), 2):.1f}" height="6" rx="3" fill="var(--primary)"/>')
    sy = cy + 10
    out.append(f'<rect x="{left}" y="{sy}" width="{pw}" height="6" rx="3" fill="var(--surface-container-highest)"/>')
    for a, b in screen:
        out.append(f'<rect x="{x(a):.1f}" y="{sy}" width="{max(x(b) - x(a), 2):.1f}" height="6" rx="3" fill="var(--tertiary)"/>')
    for t, lab in ticks:
        out.append(f'<text x="{x(t):.1f}" y="{h - 6}" text-anchor="middle">{lab}</text>')
    out.append("</svg>")
    return "".join(out)


def bars(values: list[float], *, labels: list[str], unit: str, w: int = 356, h: int = 150, label: str, vmax: float,
         highlight_last: bool = True) -> str:
    left, right, top, bottom = 30, 6, 12, 22
    pw, ph = w - left - right, h - top - bottom
    n = len(values)
    bw = pw / n
    out = [f'<svg width="{w}" height="{h}" viewBox="0 0 {w} {h}" role="img" aria-label="{label}">']
    for v in (0, vmax / 2, vmax):
        yy = top + ph * (1 - v / vmax)
        out.append(f'<line x1="{left}" x2="{w - right}" y1="{yy:.1f}" y2="{yy:.1f}" stroke="var(--outline-variant)" stroke-dasharray="{"0" if v == 0 else "2 4"}"/>')
        out.append(f'<text x="{left - 6}" y="{yy + 4:.1f}" text-anchor="end">{v:g}{unit}</text>')
    for i, v in enumerate(values):
        bh = ph * v / vmax
        fill = "var(--tertiary)" if (highlight_last and i == n - 1) else "var(--tertiary-container)"
        out.append(f'<rect x="{left + i * bw + bw * 0.18:.1f}" y="{top + ph - bh:.1f}" width="{bw * 0.64:.1f}" height="{bh:.1f}" rx="4" fill="{fill}"/>')
        if labels[i]:
            out.append(f'<text x="{left + i * bw + bw / 2:.1f}" y="{h - 6}" text-anchor="middle">{labels[i]}</text>')
    out.append("</svg>")
    return "".join(out)
