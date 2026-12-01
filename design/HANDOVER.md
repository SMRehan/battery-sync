# battery-sync: design handover

For whoever builds `phone/`, `wear/` and `shared/`. Date: 2026-11-28. Status: design reviewed with Rehan screen by screen; decisions 14–17 in `design/review.md` are his. 

**Canvas:** the 47 boards live in `design/canvas/project/` (rebuild with `design/canvas/build/build.py`): 47 boards on 7 pages (Phone app, States and flows, Widgets, Watch, Icons, Dark, Stress). Every board has tweaks for theme, colour scheme, text size and data (demo / worst / one); several have a state tweak.

## 1. What to read, in order

| File | What it gives you |
|---|---|
| `DESIGN.md` | The rules: colour model, battery families, type, shape, components, every screen, widgets, watch, motion, accessibility, "never" list |
| `design/tokens/tokens.json` | Every value (generated; do not hand-edit) |
| `design/tokens/compose/{Color,Type,Shape,Motion}.kt` | Paste-ready theme code, package `com.rehansyed.batterysync.ui.theme` |
| `design/icons/android/ic_bs_*.xml` | All 48 icons as VectorDrawables, verified with aapt2 |
| `design/research.md` | Platform facts the design depends on, incl. the combined phone + watch complication convention |
| `design/review.md` | Decisions (who decided what), skill findings, what is not verified |
| This file | How to build it |

Regenerate: tokens `uv run --python 3.12 --with materialyoucolor python -I design/tokens/build_tokens.py`; icons `uv run --python 3.12 python design/icons/make_android_drawables.py`; boards `uv run --python 3.12 python design/canvas/build/build.py`; checks `node design/canvas/build/render.mjs design/canvas/project <outdir>`.

## 2. Theme

1. Copy `design/tokens/compose/*.kt` into `phone/` (and the colour/type parts into `wear/`).
2. Bundle **Archivo** variable (`res/font/archivo_variable.ttf`, Google Fonts, OFL; axes `wdth` 62–125, `wght` 100–900). `Type.kt` sets width and weight per style through `FontVariation.Settings`. Turn on `tnum` for every number that updates.
3. Colour: `dynamicLightColorScheme` / `dynamicDarkColorScheme` on API 31+, `BrandLightScheme` / `BrandDarkScheme` below. Never force brand colours over dynamic.
4. **Battery colours are tones, not M3 roles.** Build a `BatteryColors` (in `Color.kt`) and provide it through a `CompositionLocal`:

| Family | When | Source on API 31+ |
|---|---|---|
| phone | this phone | `system_accent1_<shade>` |
| accessory | every other device | `system_accent3_<shade>` |
| low | level ≤ `config_lowBatteryWarningLevel` (else 15) | static error tones (no system palette) |
| stale | not connected, or reading older than 30 min | `system_neutral2_<shade>` |

   Tones: light fill 70 / track 90 / content 10; dark fill 40 / track 20 / content 90. Shade = `1000 − 10 × tone` (tone 70 → `_300`).
5. Heat colour: harmonise `#E39A00` toward `colorScheme.primary`, then tones 40/100/90/10 (light), 80/20/30/90 (dark).
6. Motion: `BatteryMotion` in `Motion.kt`. The fill animates only when the level changes while visible (300 ms, standard easing). Nothing animates when "Remove animations" is on.

## 3. Components to build once

| Component | Spec (dp) | Board to match |
|---|---|---|
| `DevicePill` | 68 min height, radius 20, padding 10/16, gap 14; icon 24, name `titleMedium`, line `bodyMedium`, % 20sp/600/wdth 104. Fill = clip from the start edge, straight cut, mirrored in RTL. One content description: "Name, 58%, Left 64% · Right 58% · Case 41%" | Devices |
| `PhoneCard` | radius 28, padding 18/20; `numeralLarge` 56sp; state line, temp + health facts, next prediction | Devices |
| `StateIcon(kind, state)` | base icon + badge: charging = bolt badge, low = ! badge (red), not connected = `ic_bs_phoneoff` / `ic_bs_watchoff`, or the base icon with a diagonal slash. Badge = 58% of the icon, bottom-end, knocked out of the surface behind it | Icons (matrix) |
| `StatTile` | radius 20, padding 14/16, `numeralMedium` 32sp + unit at 0.55em | Phone |
| `PredictionRow` | icon, outcome (`titleMedium`), lead time, track record line (13sp, check icon). **Never show a prediction without its track record**; without one: "Learning: N more days" | Phone, Devices |
| `MethodRow` | name, how, samples, value, agreement tag, "Used" tag | Battery health |
| `SourceBanner` | radius 20; heat container (privileged off, no data) or error container (wrong token, permission missing); one action | Data source states |
| Charts | Canvas-drawn: level line (primary 3dp), dashed forecast, charging strip and screen-on strip under the plot; text alternative = the sessions list | History, Health |

## 4. Screens

All boards are 412×915dp (Pixel 8). Root screens use the 3-item navigation bar (Devices, History, Alerts); Settings from Devices' top bar; details push with a back arrow to their real parent.

Devices · Phone (discharging / charging / hot) · Battery health (+ method sheet) · Watch · Earbuds · Other device (+ rated-life sheet) · History · Alerts · Settings · Data source (ok / privileged off / no data / wrong token / permission missing) · First run (welcome / nearby / notifications / usage disclosure / watch) · Notification.

Data each screen needs is in the board's sample data (`design/canvas/build/data.py` and each `a_*.py` module's `vals()`); the demo scenario is Sat 28 Nov 19:24 with phone 82%, watch 100% on its charger, buds L64/R58/case 41, controller 12% (low), headphones 47% out of range since 17:20.

Rules that are easy to miss:
- Ordering everywhere: phone first; then connected before not connected; then lowest first. Buds merge into one row when |L − R| ≤ 24 and both are charging or both are not; otherwise Left and Right rows. The case shows on widgets and the tile only when low; always in the app and notification.
- Any reading older than 2 min shows its age; not connected keeps the last level in the stale family. **Never draw charging unless the reading is live.**
- Usage access screen is the Play prominent disclosure: it must appear before the system settings page and needs an explicit "Agree and continue".

## 5. Health

| Device | Health % | User input |
|---|---|---|
| Phone | full capacity ÷ design capacity; four methods (kernel capacity via Automate, charge counter, Android health, current integration), each with samples and agreement; the app picks one, user can override | none (design capacity editable) |
| Watch | watch's own charge counter over full charges ÷ design capacity | design capacity (mAh) when the watch doesn't report it |
| Earbuds, headphones, other BT | use time per full charge ÷ rated battery life | rated battery life (hours); mAh optional, display only |

First number after 3 full charges (≥ 90% down to ≤ 20%, no charging in between). Always label the method.

## 6. Notification (one, always)

- One ongoing notification (the `specialUse` foreground service), silent channel. Title: phone level + next prediction. Body: a custom expanded view (`DecoratedCustomViewStyle`) with a mini fill pill per device: every connected device plus any that left in the last 6 h (with its age). Collapsed: a chip per device. Actions: Refresh, Hide for 1 h.
- While charging, the **same** notification becomes progress-centric (`Notification.ProgressStyle`, API 36; plain progress below): bar with a marker at the alarm level, "80% at 19:52 · full 20:35", action "Charge to 100%".
- The notification is private; its public version (lock screen, always-on display) carries the phone line, the progress bar and a device count ("+3 devices"), never a device name.
- The ongoing notification has its own group (`bs.status`) with a silent summary, so Android 16 never force-groups it with the update notice or the alerts (a group child without a summary is grouped like an ungrouped one, which hid it behind a group header on the lock screen). The alerts keep their summary-less group.
- Alerts (low, alarm reached, heat, source silent) are separate short heads-up notifications with `setTimeoutAfter(60_000)` and stay in the Alerts screen. Reason: one notification can't be both silent and ringing.

## 7. Widgets (RemoteViews)

`RemoteViews(Map<SizeF, RemoteViews>)`, clip-drawable fill (`<clip android:clipOrientation="horizontal" android:gravity="start">`, `setImageLevel(pct * 100)`), colours from `@android:color/system_accent*`. Outer radius `system_app_widget_background_radius` (28 fallback), padding 10, inner radius = outer − 10. Background secondary 95 / 10.

| Size | Layout |
|---|---|
| 1×1 | phone square: icon + % |
| 2×1 small | phone pill |
| 2×1 pair | phone + watch squares |
| 4×1 row | one pill per 110dp (3 on 4 columns), icon + %; at 200% font the icon drops |
| 2×2 grid | phone + 3 lowest, squares with type labels |
| 4×2 hero | phone tile (36sp %, "Until 23:40") + 3 accessory pills |
| 2×3 tall | 4 pills with name and line |

State is a 15dp badge on the device icon. Tap a pill → that device's screen.

## 8. Wear OS

Wear Compose Material 3; dark only; background `#000000` (decision 1). Watch tokens: `tokens.json → color.schemes.<scheme>.wear`.

### Complications (`ComplicationDataSourceService`, update period 0, push from the phone)

| Data source | Types | Content |
|---|---|---|
| Phone battery | RANGED_VALUE, SHORT_TEXT, LONG_TEXT, MONOCHROMATIC_IMAGE | value/text = level; `MonochromaticImage` = phone **state icon** (normal, charging, low, `phoneoff` when away), tinted with the state colour; RANGED gets a one-colour `colorRamp` in the same colour; age as `TimeDifferenceText` from the reading time when away ("1h") |
| Phone + watch (combined mode) | LONG_TEXT | see below |
| Watch battery | RANGED_VALUE, SHORT_TEXT | measured on the watch; watch state icon |
| Lowest accessory | SHORT_TEXT | that accessory's state icon, its level, its type as title |
| All devices | SMALL_IMAGE (PHOTO) | the ring bitmap: one 270° arc per device (phone outermost, then watch, then accessories lowest first, max 4), each in its own colour, its icon at the arc start, lowest level in the middle. Render to a 104×104 px bitmap on the watch |

**No symbols inside complication text**: faces draw only the icon fields.

**Combined phone + watch mode** (a convention used by some Watch Face Format faces), behind the setting "Combined phone + watch on supported faces", default on:

```kotlin
LongTextComplicationData.Builder(
    text = PlainComplicationText.Builder("﻿$phoneLevel%").build(),      // U+FEFF triggers the face's combined layout
    contentDescription = PlainComplicationText.Builder("Phone $phoneLevel%").build(),
)
    .setTitle(PlainComplicationText.Builder(phoneName).build())
    .setMonochromaticImage(MonochromaticImage.Builder(phoneStateIcon).setAmbientImage(watchStateIcon).build())
    .setSmallImage(SmallImage.Builder(phoneStateIcon, SmallImageType.ICON).setAmbientImage(watchStateIcon).build())
    .build()
```

Such a face renders `[watch icon] <its own watch %> [phone icon] 82%`. When the phone is away the text becomes `"﻿82% 1h"` and the phone icon `phoneoff`. Other faces show `[phone icon] 82%`.

### Tiles (ProtoLayout Material 3)

- "Batteries": `primaryLayout`, title + update time, main = 2×2 cells of `circularProgressIndicator` (72px ring at 2 px/dp) with the state icon inside and % + type beside it; phone, watch, then the two lowest accessories; edge button "Open". Phone away: title subline "Phone not connected · 18:10", rings grey with ages.
- "Phone": one large ring (open at the bottom), %, next prediction, watch level; edge button "Open". At the largest font the sub-lines drop.

### App

`TransformingLazyColumn`: header, phone card (fill, 28sp %, next prediction) → phone screen (ring, prediction, temp, health), then device rows (fill, state icon, name, line, %). Edge button: Refresh. Phone away: banner "Phone not connected · Last update 18:10".

## 9. Icons

`design/icons/android/ic_bs_<key>.xml` (tinted with `?attr/colorControlNormal`; set the real tint in code):
- Devices from AOSP (Apache 2.0, shapes Pixel phones show): `buds`, `budl`, `budr` (derived), `watch`, `headphones`, `stylus`.
- `case` is our own drawing, `design/icons/aosp/battery_sync_earbud_case.svg`. It replaced Pixel's closed-source `ic_tws_case`, which is not shipped or kept in this repo (decision 17).
- Everything else: Material Symbols Rounded (Apache 2.0).
- Add the AOSP and Material Symbols notices to the app's open-source licences screen.
- Device type from Bluetooth class + name patterns, as Pixel does. No brand logos.

## 10. Acceptance checklist

- [ ] Light, dark and two wallpaper schemes match the boards (Dark page; Widgets → colours).
- [ ] Text and controls pass AA in all six schemes (`design/tokens/contrast.json` lists every pair).
- [ ] 48dp touch targets on phone and watch.
- [ ] Font scale 130% and 200% (Android 14 non-linear) without clipping (Stress page); Wear at 124%.
- [ ] RTL Urdu: layouts mirror, the fill grows from the right, numbers with units stay in order (Stress → Urdu).
- [ ] Colour is never the only signal: every state has its badge and words.
- [ ] Worst case (long names, 3% hot phone, split buds, 3-day stale watch) and phone-only states hold (Stress page).
- [ ] Reduced motion: no fill animation.
- [ ] Combined mode verified on a face that supports it; plain mode verified on one other face.

## 11. Not verified / open

- Nothing has run on a real phone or watch; Archivo via `FontVariation` untested in Compose.
- Urdu strings are drafts; need a native check.
- Combined mode on faces outside the Amoled Watchfaces family may show the watch icon in always-on (hence the setting).
- Decision list for Rehan: `design/review.md` (items 1–13 open, 14–17 decided).
