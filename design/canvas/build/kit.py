"""Android (Compose Material 3) components as HTML for the boards. Classes mirror the components in DESIGN.md."""
from __future__ import annotations

from common import icon, icon_all, state_badges

W, H = 412, 915  # Pixel 8, dp

CSS = """
.scr { width: 412px; height: 915px; display: flex; flex-direction: column; background: var(--surface); color: var(--on-surface); }
.sb { flex: none; height: 40px; padding: 0 20px 0 24px; display: flex; align-items: center; justify-content: space-between;
  font: 500 15px/1 "Archivo", sans-serif; font-stretch: 100%; color: var(--on-surface); }
.sb__icons { display: flex; gap: 6px; align-items: center; }
.sb__icons svg { width: 16px; height: 16px; }
.sb__bat { display: inline-flex; align-items: center; gap: 4px; }
.gest { flex: none; height: 24px; display: flex; align-items: center; justify-content: center; background: inherit; }
.gest::after { content: ""; width: 108px; height: 4px; border-radius: 2px; background: var(--on-surface); opacity: .5; }
.body { flex: 1; min-height: 0; overflow-y: auto; scrollbar-width: none; padding: 0 16px; display: flex; flex-direction: column; overflow-wrap: anywhere; }
.body::-webkit-scrollbar { display: none; }
.body > * { flex: none; }
/* top app bars */
.tab { flex: none; min-height: 64px; display: flex; align-items: center; gap: 4px; padding: 0 4px; }
.tab__title { flex: 1; min-width: 0; font: 600 var(--t22)/1.25 "Archivo", sans-serif; letter-spacing: -.2px; line-height: var(--ul, 1.25);
  white-space: nowrap; overflow: hidden; text-overflow: ellipsis; padding: 0 4px; }
.tab--large { flex-direction: column; align-items: stretch; gap: 0; padding: 0 4px; min-height: 0; }
.tab--large .tab__row { min-height: 64px; display: flex; align-items: center; justify-content: flex-end; gap: 4px; }
.tab--title { min-height: 80px; padding: 8px 4px 4px 16px; }
.tab--title h1 { flex: 1; min-width: 0; font: 600 var(--t32)/1.1 "Archivo", sans-serif; font-stretch: 104%; letter-spacing: -.6px; line-height: var(--ul, 1.1); }
.b[dir="rtl"] .tab--title { padding: 8px 16px 4px 4px; }
.tab--large h1 { padding: 0 12px 12px; font: 600 var(--t32)/1.1 "Archivo", sans-serif; font-stretch: 104%; letter-spacing: -.6px; line-height: var(--ul, 1.1); }
.ib { flex: none; width: 48px; height: 48px; border-radius: 50%; display: grid; place-items: center; color: var(--on-surface-variant); }
.ib--on { color: var(--on-surface); }
/* text */
.h2 { font: 600 var(--t16)/1.35 "Archivo", sans-serif; line-height: var(--ul, 1.35); color: var(--on-surface); padding: 24px 4px 10px;
  display: flex; align-items: baseline; justify-content: space-between; gap: 12px; }
.h2 small { font: 400 var(--t14)/1.4 "Archivo", sans-serif; color: var(--on-surface-variant); }
.t-title { font: 600 var(--t16)/1.35 "Archivo", sans-serif; line-height: var(--ul, 1.35); }
.t-body { font: 400 var(--t16)/1.5 "Archivo", sans-serif; line-height: var(--ul, 1.5); }
.t-sub { font: 400 var(--t14)/1.43 "Archivo", sans-serif; line-height: var(--ul, 1.43); letter-spacing: .1px; color: var(--on-surface-variant); }
.t-label { font: 600 var(--t14)/1.43 "Archivo", sans-serif; letter-spacing: .1px; line-height: var(--ul, 1.43); }
.t-small { font: 600 var(--t12)/1.33 "Archivo", sans-serif; letter-spacing: .3px; line-height: var(--ul, 1.33); }
.num-hero { font: 600 var(--t88)/1 "Archivo", sans-serif; font-stretch: 112%; letter-spacing: -3px; }
.num-l { font: 600 var(--t56)/1 "Archivo", sans-serif; font-stretch: 108%; letter-spacing: -1.6px; }
.num-m { font: 600 var(--t32)/1.12 "Archivo", sans-serif; font-stretch: 104%; letter-spacing: -.6px; }
.num-s { font: 600 var(--t20)/1.2 "Archivo", sans-serif; font-stretch: 104%; letter-spacing: -.2px; }
.unit { font-size: .55em; letter-spacing: 0; font-weight: 600; margin-inline-start: 2px; }
.muted { color: var(--on-surface-variant); }
/* device pill */
.dlist { display: flex; flex-direction: column; gap: 6px; }
.pill { min-height: 68px; border-radius: 20px; padding: 10px 16px; display: flex; align-items: center; gap: 14px; text-align: start; width: 100%; }
.pill__main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 1px; }
.pill__name { font: 600 var(--t16)/1.35 "Archivo", sans-serif; line-height: var(--ul, 1.35); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.pill__line { font: 400 var(--t14)/1.4 "Archivo", sans-serif; line-height: var(--ul, 1.4); display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.pill__line svg { width: 16px; height: 16px; }
.pill__pct { flex: none; font: 600 var(--t20)/1 "Archivo", sans-serif; font-stretch: 104%; letter-spacing: -.2px; }
.pill__ic { flex: none; width: 24px; height: 24px; display: grid; place-items: center; --knock: var(--fill); }
.pill__end { flex: none; display: flex; align-items: center; gap: 10px; }
/* phone card */
.pcard { border-radius: 28px; padding: 18px 20px 18px; display: flex; flex-direction: column; gap: 6px; text-align: start; width: 100%; }
.pcard__top { display: flex; align-items: center; gap: 10px; }
.pcard__top .t-title { flex: 1; min-width: 0; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.pcard__row { display: flex; align-items: flex-end; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.pcard__facts { display: flex; flex-wrap: wrap; gap: 4px 14px; font: 400 var(--t14)/1.4 "Archivo", sans-serif; line-height: var(--ul, 1.4); }
.pcard__facts span { display: inline-flex; align-items: center; gap: 5px; }
.pcard__facts svg { width: 16px; height: 16px; }
.pcard__next { margin-top: 10px; display: flex; align-items: center; gap: 8px; font: 600 var(--t14)/1.4 "Archivo", sans-serif; line-height: var(--ul, 1.4); }
.pcard__next svg { width: 18px; height: 18px; }
/* banners and notices */
.banner { border-radius: 20px; padding: 14px 16px 6px; display: flex; flex-direction: column; gap: 2px; margin-bottom: 12px; }
.banner__row { display: flex; gap: 12px; align-items: flex-start; }
.banner__row svg { margin-top: 1px; }
.banner__text { flex: 1; min-width: 0; }
.banner__acts { display: flex; justify-content: flex-end; gap: 4px; margin-right: -8px; }
.banner[data-tone="error"] { background: var(--error-container); color: var(--on-error-container); }
.banner[data-tone="heat"] { background: var(--heat-container); color: var(--on-heat-container); }
.banner[data-tone="info"] { background: var(--secondary-container); color: var(--on-secondary-container); }
.banner .btn--text { color: inherit; }
/* buttons */
.btn { display: inline-flex; align-items: center; justify-content: center; gap: 8px; min-height: 48px; padding: 0 24px; border-radius: 999px;
  font: 600 var(--t14)/1.2 "Archivo", sans-serif; letter-spacing: .1px; white-space: nowrap; }
.btn svg { width: 18px; height: 18px; }
.btn--filled { background: var(--primary); color: var(--on-primary); }
.btn--tonal { background: var(--secondary-container); color: var(--on-secondary-container); }
.btn--outlined { box-shadow: inset 0 0 0 1px var(--outline); color: var(--primary); }
.btn--text { color: var(--primary); padding: 0 12px; }
.btn--block { width: 100%; }
/* groups / list rows */
.group { display: flex; flex-direction: column; gap: 2px; border-radius: 20px; overflow: hidden; }
.row { background: var(--surface-container); min-height: 56px; padding: 12px 16px; display: flex; align-items: center; gap: 14px; text-align: start; width: 100%; }
.row__main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.row__end { flex: none; display: flex; align-items: center; gap: 8px; color: var(--on-surface-variant); font: 600 var(--t14)/1.3 "Archivo", sans-serif; }
.row > svg { color: var(--on-surface-variant); }
.card { background: var(--surface-container); border-radius: 24px; padding: 16px; display: flex; flex-direction: column; gap: 8px; }
.card--hi { background: var(--surface-container-high); }
/* chips, segmented, switches */
.chips { display: flex; gap: 8px; flex-wrap: wrap; }
.chip { display: inline-flex; align-items: center; gap: 6px; min-height: 32px; padding: 0 14px; border-radius: 10px; font: 600 var(--t14)/1.2 "Archivo", sans-serif;
  box-shadow: inset 0 0 0 1px var(--outline-variant); color: var(--on-surface-variant); white-space: nowrap; }
.chip svg { width: 18px; height: 18px; }
.chip[aria-pressed="true"], .chip[aria-selected="true"] { background: var(--secondary-container); color: var(--on-secondary-container); box-shadow: none; }
.chiptap { min-height: 48px; display: inline-flex; align-items: center; }
.tag { display: inline-flex; align-items: center; gap: 4px; padding: 2px 8px; border-radius: 8px; font: 600 var(--t12)/1.4 "Archivo", sans-serif; letter-spacing: .2px;
  background: var(--secondary-container); color: var(--on-secondary-container); white-space: nowrap; }
.tag svg { width: 14px; height: 14px; }
.tag[data-tone="primary"] { background: var(--primary-container); color: var(--on-primary-container); }
.tag[data-tone="error"] { background: var(--error-container); color: var(--on-error-container); }
.tag[data-tone="heat"] { background: var(--heat-container); color: var(--on-heat-container); }
.seg { display: flex; border-radius: 999px; box-shadow: inset 0 0 0 1px var(--outline); overflow: hidden; }
.seg__i { flex: 1; min-height: 48px; display: flex; align-items: center; justify-content: center; gap: 6px; font: 600 var(--t14)/1.2 "Archivo", sans-serif;
  color: var(--on-surface); padding: 0 8px; text-align: center; }
.seg__i + .seg__i { box-shadow: inset 1px 0 0 var(--outline); }
.seg__i[aria-selected="true"] { background: var(--secondary-container); color: var(--on-secondary-container); }
.seg__i svg { width: 18px; height: 18px; }
.sw { flex: none; width: 52px; height: 32px; border-radius: 16px; position: relative; background: var(--surface-container-highest); box-shadow: inset 0 0 0 2px var(--outline); }
.sw::after { content: ""; position: absolute; left: 8px; top: 8px; width: 16px; height: 16px; border-radius: 50%; background: var(--outline); }
.sw[aria-checked="true"] { background: var(--primary); box-shadow: none; }
.sw[aria-checked="true"]::after { left: 24px; top: 4px; width: 24px; height: 24px; background: var(--on-primary); }
.b[dir="rtl"] .sw::after { left: auto; right: 8px; }
.b[dir="rtl"] .sw[aria-checked="true"]::after { right: 24px; }
.swtap { flex: none; min-width: 52px; min-height: 48px; display: grid; place-items: center; }
.radio { flex: none; width: 20px; height: 20px; border-radius: 50%; box-shadow: inset 0 0 0 2px var(--on-surface-variant); display: grid; place-items: center; }
.radio[aria-checked="true"] { box-shadow: inset 0 0 0 2px var(--primary); }
.radio[aria-checked="true"]::after { content: ""; width: 10px; height: 10px; border-radius: 50%; background: var(--primary); }
.field { position: relative; border-radius: 4px; box-shadow: inset 0 0 0 1px var(--outline); min-height: 56px; padding: 14px 16px; display: flex; align-items: center; gap: 8px;
  font: 400 var(--t16)/1.5 "Archivo", sans-serif; background: var(--surface); }
.field[data-error] { box-shadow: inset 0 0 0 2px var(--error); }
.field__label { position: absolute; top: -9px; left: 12px; padding: 0 4px; font: 400 var(--t12)/1.4 "Archivo", sans-serif; color: var(--on-surface-variant); background: inherit; }
.b[dir="rtl"] .field__label { left: auto; right: 12px; }
.field[data-error] .field__label { color: var(--error); }
.field__val { flex: 1; min-width: 0; overflow-wrap: anywhere; font-stretch: 100%; letter-spacing: .5px; }
.fieldhelp { font: 400 var(--t12)/1.4 "Archivo", sans-serif; color: var(--on-surface-variant); padding: 4px 16px 0; }
.fieldhelp[data-error] { color: var(--error); }
/* slider */
.slider { position: relative; height: 44px; display: flex; align-items: center; }
.slider__track { position: absolute; left: 0; right: 0; height: 16px; border-radius: 8px; background: var(--secondary-container); overflow: hidden; }
.slider__on { position: absolute; left: 0; top: 0; bottom: 0; background: var(--primary); border-radius: 8px; }
.slider__thumb { position: absolute; width: 4px; height: 44px; border-radius: 2px; background: var(--primary); transform: translateX(-50%); }
.b[dir="rtl"] .slider__on { left: auto; right: 0; }
/* stats */
.stats { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
.stat { background: var(--surface-container); border-radius: 20px; padding: 14px 16px; display: flex; flex-direction: column; gap: 2px; min-width: 0; text-align: start; }
.stat[data-tone="heat"] { background: var(--heat-container); color: var(--on-heat-container); }
.stat[data-tone="heat"] .t-sub { color: inherit; }
.stat__label { display: flex; align-items: center; gap: 6px; font: 600 var(--t14)/1.3 "Archivo", sans-serif; line-height: var(--ul, 1.3); }
.stat__label svg { width: 18px; height: 18px; }
/* prediction rows */
.pred { background: var(--surface-container); padding: 14px 16px; display: flex; gap: 14px; align-items: flex-start; }
.pred > svg { margin-top: 2px; color: var(--primary); }
.pred__main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.pred__track { display: flex; align-items: center; gap: 6px; font: 400 var(--t13)/1.4 "Archivo", sans-serif; color: var(--on-surface-variant); line-height: var(--ul, 1.4); }
.pred__track svg { width: 14px; height: 14px; }
/* nav bar */
.nav { flex: none; height: 80px; display: flex; background: var(--surface-container); padding: 12px 8px 16px; }
.nav__i { flex: 1; display: flex; flex-direction: column; align-items: center; gap: 4px; font: 600 var(--t12)/1.33 "Archivo", sans-serif; color: var(--on-surface-variant); min-height: 48px; }
.nav__pill { width: 64px; height: 32px; border-radius: 16px; display: grid; place-items: center; }
.nav__i[aria-current="page"] { color: var(--on-surface); }
.nav__i[aria-current="page"] .nav__pill { background: var(--secondary-container); color: var(--on-secondary-container); }
/* sheet */
.scrim { position: absolute; inset: 0; background: var(--scrim); opacity: .32; z-index: 5; }
.sheet { position: absolute; left: 0; right: 0; bottom: 0; z-index: 6; background: var(--surface-container-low); border-radius: 28px 28px 0 0;
  display: flex; flex-direction: column; max-height: 88%; box-shadow: 0 -2px 16px rgb(0 0 0 / .18); }
.sheet__grab { align-self: center; width: 32px; height: 4px; border-radius: 2px; background: var(--on-surface-variant); opacity: .4; margin: 16px 0 12px; }
.sheet__body { padding: 0 20px 8px; overflow-y: auto; scrollbar-width: none; display: flex; flex-direction: column; gap: 10px; min-height: 0; }
.sheet__title { font: 600 var(--t22)/1.25 "Archivo", sans-serif; letter-spacing: -.2px; line-height: var(--ul, 1.25); }
/* charts */
.chart { background: var(--surface-container); border-radius: 24px; padding: 16px 12px 12px; display: flex; flex-direction: column; gap: 8px; }
.chart svg text { font: 600 11px "Archivo", sans-serif; fill: var(--on-surface-variant); }
.chart__legend { display: flex; flex-wrap: wrap; gap: 4px 14px; padding: 0 4px; font: 400 var(--t13)/1.4 "Archivo", sans-serif; color: var(--on-surface-variant); }
.chart__legend span { display: inline-flex; align-items: center; gap: 6px; }
.key { display: inline-block; width: 18px; height: 0; border-top: 3px solid var(--primary); }
.key--dash { border-top-style: dashed; }
.key--dot { border-top-style: dotted; }
.key--band { height: 10px; border: 0; border-radius: 3px; background: var(--primary-container); }
/* misc */
.spacer { height: 16px; }
.divtxt { padding: 16px 4px 0; }
.mark { display: block; }
"""


def status_bar(level: str = "[[sb]]", time: str = "19:24") -> str:
    bat = ('<span class="sb__bat"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" '
           'aria-hidden="true"><rect x="7" y="4" width="10" height="17" rx="2.4"/><path d="M10.5 2.5h3"/>'
           '<rect x="9.5" y="9" width="5" height="9.5" rx=".8" fill="currentColor" stroke="none"/></svg>'
           f'<span class="tnum">{level}</span></span>')
    wifi = ('<svg width="16" height="16" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M12 20.5 1.5 9a15 15 0 0 1 21 0z"/></svg>')
    sig = ('<svg width="16" height="16" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M21 3v18H3z"/></svg>')
    return f'<div class="sb" aria-hidden="true"><span class="tnum">{time}</span><span class="sb__icons">{wifi}{sig}{bat}</span></div>'


def gesture() -> str:
    return '<div class="gest" aria-hidden="true"></div>'


def ibtn(name: str, label: str, href: str | None = None, on: bool = False) -> str:
    cls = "ib ib--on" if on else "ib"
    if href:
        return f'<a class="{cls}" href="{href}" aria-label="{label}">{icon(name)}</a>'
    return f'<button class="{cls}" type="button" aria-label="{label}">{icon(name)}</button>'


def topbar(title: str, back: str | None, actions: str = "") -> str:
    b = f'<a class="ib ib--on" href="{back}" aria-label="[[s.back]]">{icon("back")}</a>' if back else ""
    return f'<header class="tab">{b}<h1 class="tab__title">{title}</h1>{actions}</header>'


def titlebar(title: str, actions: str = "") -> str:
    """Root screens: title and actions on one 80dp row (no empty 64dp action row above a large title)."""
    return f'<header class="tab tab--title"><h1>{title}</h1>{actions}</header>'


def largebar(title: str, actions: str = "") -> str:
    return f'<header class="tab tab--large"><div class="tab__row">{actions}</div><h1>{title}</h1></header>'


def nav(active: str) -> str:
    items = [("devices", "AHome.dc.html", "[[s.navDevices]]", "devices"), ("history", "AHistory.dc.html", "[[s.navHistory]]", "history"),
             ("alerts", "AAlerts.dc.html", "[[s.navAlerts]]", "bell")]
    out = []
    for key, href, label, ic in items:
        cur = ' aria-current="page"' if key == active else ""
        out.append(f'<a class="nav__i" href="{href}"{cur}><span class="nav__pill">{icon(ic)}</span>{label}</a>')
    return f'<nav class="nav" aria-label="[[s.navLabel]]">{"".join(out)}</nav>'


def screen(body: str, *, top: str = "", bottom: str = "", overlay: str = "", extra: str = "") -> str:
    return (f'<div class="b scr {extra}" data-theme="[[theme]]" data-pal="[[pal]]" data-text="[[text]]" data-lang="[[lang]]" '
            f'dir="[[dir]]" lang="[[lang]]" data-frame="screen">'
            f'{status_bar()}{top}<div class="body" data-scroll="body">{body}</div>{bottom}{gesture()}{overlay}</div>')


def banner(tone: str, ic: str, text: str, acts: str) -> str:
    return (f'<div class="banner" data-tone="{tone}" role="status"><div class="banner__row">{icon(ic)}'
            f'<div class="banner__text">{text}</div></div><div class="banner__acts">{acts}</div></div>')


def btn(label: str, kind: str = "filled", href: str | None = None, ic: str | None = None, block: bool = False) -> str:
    cls = f"btn btn--{kind}" + (" btn--block" if block else "")
    inner = (icon(ic) if ic else "") + label
    return f'<a class="{cls}" href="{href}">{inner}</a>' if href else f'<button class="{cls}" type="button">{inner}</button>'


def device_list(var: str = "devs", href_key: str = "d.href") -> str:
    """Device pills from a runtime list. Each item: fam, lvl, name, line, pct, href, aria, status flags, ic_* flags."""
    return (f'<div class="dlist" role="list"><sc-for list="[[{var}]]" as="d" hint-placeholder-count="4">'
            f'<a class="pill fill fam-[[d.fam]]" role="listitem" href="[[{href_key}]]" style="--lvl: [[d.lvl]]" aria-label="[[d.aria]]">'
            f'<span class="pill__ic sicon" aria-hidden="true">{icon_all(24)}{state_badges("d")}</span>'
            f'<span class="pill__main"><span class="pill__name" dir="auto">[[d.name]]</span><span class="pill__line">[[d.line]]</span></span>'
            f'<span class="pill__end"><span class="pill__pct">[[d.pct]]</span></span></a></sc-for></div>')


def switch(label: str, on: str = "true") -> str:
    """M3 switch: the 48dp tap area carries the role; the 52x32 track is drawn inside it."""
    return (f'<button class="swtap" type="button" role="switch" aria-checked="{on}" aria-label="{label}">'
            f'<span class="sw" aria-checked="{on}" aria-hidden="true"></span></button>')
