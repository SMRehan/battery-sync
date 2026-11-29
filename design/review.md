# Design review log (2026-11-28)

What each design skill flagged, how it was fixed, the checks that ran, and the decisions waiting for Rehan.
Kept in `design/` rather than `docs/design/` because this session may only touch `DESIGN.md` and `design/` while the code session works in the same folder.

## Decisions for Rehan

| # | Decision | Recommendation | Why it needs you |
|---|---|---|---|
| 1 | Watch background is pure black `#000000` | Keep | Wear OS convention for OLED power and the round mask; your global rule says no pure black. Phone stays tone 6 (`#131410`). |
| 2 | Phone always shown first on every widget | Keep | Pixel drops the phone when accessories fill every slot. battery-sync is about the phone too, so it stays; accessories get the remaining slots. |
| 3 | 4×1 widget shows 3 pills (one per 110dp, Pixel's rule) | Keep | Four fit only by dropping the status glyph or truncating "100%". |
| 4 | Dark battery tones 40/20 instead of Pixel's 30/10 | Keep | Pixel's track vanishes on a tone-6 surface. Ours differs from the system widget in dark mode. |
| 5 | Brand fallback: lime primary (`#7FA800` seed), cyan tertiary (`#1F8FA6`) | Your call | Only shows below Android 12, in Play screenshots and in the app icon; Material You covers the rest. |
| 6 | Font: Archivo (variable width) | Keep | One family gives wide numerals, normal text and narrow watch text; not Inter, not Roboto. |
| 7 | Urdu boards: Devices, widgets, tile and watch app only | Extend later | Translations are mine and need a native check; other screens are English-only for now. |
| 8 | Watch text tweak is 100% / 124% (not 130% / 200%) | Keep | Wear's largest font setting is about 1.24×. |
| 9 | Combined complication uses a SMALL_IMAGE bitmap with two rings | Try on your face | Some faces crop or tint images; SHORT_TEXT "82·100" and LONG_TEXT are the fallbacks. |
| 10 | "Coming up" section added to Devices | Keep | Not in the brief: it fills the lower half with cross-device predictions (controller runs out 21:10, buds enough for Monday). |
| 12 | Accessory health uses rated battery life (hours), not design capacity (mAh) | Keep | You asked to ask for design capacity. Accessories report only a %, so mAh can't be measured; hours of use per full charge can. mAh is still asked for the watch, which measures its own charge, and is optional elsewhere. |
| 13 | One ongoing notification; alerts are short heads-up notices | Keep | Android won't let one notification both stay silent and ring for the charge alarm, so alerts are separate but clear themselves after 1 min. |
| 14 | Icons: Material Symbols Rounded, state in the icon (option 3); no symbols in complication text | **Decided by Rehan, 28 Nov** | Matches the Wear OS watch faces it sits on. Earbud and keyboard symbols are Google's, not ours. |
| 15 | Combined phone + watch mode (U+FEFF text prefix, watch icon in the ambient-image field) | **Decided by Rehan, 28 Nov**; on by default behind a setting | Undocumented convention between some face makers and phone-battery complications: other faces may show the watch icon in always-on. |
| 16 | Device icons match the Pixel's (round buds, left/right, oval case, filled watch, headphones) | **Decided by Rehan, 28 Nov** | Pixel's `ic_tws_*` are closed source, so they come from AOSP (Apache 2.0), which ships identical earbud and headphone shapes; left/right are derived from the AOSP earbuds and the case is our drawing. Ship AOSP's NOTICE in the licences screen. |
| 17 | Earbuds case icon: Pixel's own `ic_tws_case` was used in the first boards | **Replaced, 28 Nov** | Google's proprietary asset, so it was removed from the repo and its history. The case is now our own drawing, `design/icons/aosp/battery_sync_earbud_case.svg` (same oval-case idea, not a copy). |
| 11 | Warm wallpapers: low (error) and phone (primary) fills are close in hue | Accept | Low pills also carry the low glyph, the word "Low" and a short fill; the alternative is overriding the error colour per scheme. |

## Skills applied

| Skill | What it drove | Flagged, and the fix |
|---|---|---|
| ui-ux-pro-max | `--design-system` run (no existing system). Its palette (sky blue + green CTA) and its landing-page pattern were rejected for this product; kept: minimal Swiss style, tabular numbers, line charts with direct labels and a text alternative, Compose theming through `ColorScheme` tokens. | Charts relying on colour: series now differ by dash style, with a legend and a sessions list as the text alternative. |
| apple-design | Wayfinding (every detail screen has a real back target), "specific labels" (Devices, History, Alerts, not Home), restraint in motion, reduced motion as cross-fade. Translucent materials were not used: Material 3 tonal surfaces instead. | — |
| emil-design-eng | Animation decision table: Devices opens many times a day, so no entrance animation; level changes animate 300 ms only while visible; no charging shimmer. | — |
| mobile-native | Native app, so the web viewport fixes do not apply. Applied: 48dp targets, edge-to-edge with status and gesture areas, press feedback on press (Compose ripple), status bar matching each theme. Skipped (web only): tap-highlight, 100dvh, input zoom, overscroll CSS. | Switch, chip and filter targets were 32dp tall: the 48dp wrapper now carries the role. |
| break-ui | Worst-case data set: 30-character user-set names, 3% critical + 44.8 °C phone, split buds (100 vs 12) with unknown case, 3-day-stale watch, devices with no level, 8 devices. "One" set: only the phone, first day. | Buds rows showed the same truncated name twice: the line now says Left/Right; chips with long names capped at 220dp with an ellipsis; tall-widget second line now ellipsizes instead of clipping. |
| redesign-skill | Audit of generic patterns: no 3-column icon cards, no pill badges as eyebrows, sentence case, real copy, realistic numbers (3,968 mAh, 14 min), tabular figures. | A thin divider inside the phone card was removed; an eyebrow label above the tip title was folded into the title. |
| taste-skill | House rules applied to app screens (the skill itself targets landing pages, so its draw/inspect scripts were not run): no eyebrows, no monospace, no gradients, no shadows at rest (only sheets), no glass, no uppercase tracked labels, one typeface. The "idea" step drove the system: a device's charge is the fill of its own shape. | — |
| minimalist-skill | Warm off-white ground with near-black text, colour only where it means something. Its 1px-border cards and serif headings were not used (Material 3 tonal surfaces; one sans family). | — |
| find-animation-opportunities | Kept: level change (state), charging badge cross-fade (state), sheet spring (spatial), onboarding shared axis. Rejected: Devices entrance stagger (tens of times a day), animated live mA (data being read), charging pulse (decoration on a frequent screen). | — |
| review-animations | Motion spec in `tokens.json` checked against the ten standards: transform-only fill (`scaleX`/clip), durations ≤ 300 ms, standard/emphasized easing (no ease-in), reduced motion honoured. Verdict: approve. | — |
| pick-ui-library | Compose stack, so its web picks do not apply. Within the stack: Material 3 + Wear Compose Material 3 + ProtoLayout Material 3; RemoteViews (not Glance) for the clip-drawable fill, as Pixel does. | — |

## Rendering and checks

Every board was rendered headless at its real size (phone 412×915dp, watch 192dp at 2 px/dp) for the default tweaks and every tweak value varied one at a time, and each screenshot was looked at. The renderer checks unresolved placeholders, scroll regions that overflow by under 80 px, horizontal overflow, WCAG AA text contrast against the painted background, 48dp touch targets and dead links.

Last full run: 35 boards, 280 renders. Contrast, touch targets, placeholders, horizontal overflow and dead links: 0 issues.
Scroll near-misses (Alerts with no history, onboarding at 130%/200%) were tightened; Alerts and Onboarding then passed all
198 tweak combinations. Screenshots of the phone screens, widgets and watch boards were inspected by eye; the stress, dark,
icon and app-icon composites were rendered and machine-checked but **not yet inspected by eye**.

## Fixed during review

- Not-connected glyph was unreadable at 16dp: redrawn as a broken link with a slash. Buds glyph read as a butterfly: redrawn as two buds with stems.
- Devices had an empty 64dp row above the title: title and settings now share one row.
- Watch boards first used dp values as pixels (half size): all watch type and layout redone at 2 px per dp.
- Urdu: numbers with units ("−412 mA", "64%") and Latin device names ("Pixel 8") were reordered by the bidi algorithm: numbers are now isolated (LRI/PDI) and names use first-strong isolation; widgets mirror with logical offsets.
- Long-text complication truncated: text shortened to "Phone 82%" with the watch and prediction in the title line.
- History's charging bands filled half the chart: moved to a strip under the chart next to the screen-on strip.

## Not verified

- Nothing ran on a real phone or watch: widget sizes on other launchers, how real faces draw our complications, and the SMALL_IMAGE crop.
- Urdu copy needs a native speaker's check.
- Archivo's rendering in Compose with `FontVariation` was not tested.
