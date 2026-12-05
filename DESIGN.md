# battery-sync design system

Status: draft v1, 2026-11-28, awaiting Rehan's review. Scope and evidence: the maintainer's private research notes (not in this repo).

battery-sync is one Android app plus a Wear OS companion that shows battery level, charging state, health, history and predictions for the phone, a Wear OS watch and Bluetooth accessories. It replaces AccuBattery, Phone Battery Complication and Energy Monitor, and its phone widget follows Pixel's "Batteries" widget.

## Where things live

| What | Path |
|---|---|
| This document | `DESIGN.md` |
| **Build handover** (start here if you are implementing) | `design/HANDOVER.md` |
| Icons as Android VectorDrawables | `design/icons/android/ic_bs_*.xml` (`design/icons/make_android_drawables.py`) |
| Tokens (colour, type, shape, space, motion), generated | `design/tokens/tokens.json` |
| Token generator (Material colour utilities, seeds) | `design/tokens/build_tokens.py` |
| Contrast report for every pair the design uses | `design/tokens/contrast.json` |
| Compose theme sources to copy into `phone/` and `wear/` | `design/tokens/compose/{Color,Type,Shape,Motion}.kt` |
| Boards (one `.dc.html` per screen) and `canvas.json` | `design/canvas/project/` |
| Board generator and headless renderer | `design/canvas/build/` |
| Research notes for design decisions | `design/research.md` |
| Skill findings and fixes, open questions | `design/review.md` |

Regenerate tokens with `uv run --python 3.12 --with materialyoucolor python -I design/tokens/build_tokens.py`. Never hand-edit `tokens.json` or the Kotlin files; change the seeds or rules in the generator.

## The idea

**A device's charge is the fill of its own shape.** Every surface that shows a level is a container that fills from the start edge to that level: the device rows in the app, the widget pills, the tile rings, the complication arc, the app icon. Pixel's widget does this for rows; battery-sync makes it the only way a level is drawn, so a glance at any surface reads the same way. Numbers sit on top of the fill and stay legible over both the filled and empty parts.

The second rule is **every reading has an age**. When a value is older than 2 minutes, it carries an age stamp ("2 h ago", "since 18:10"). A device that is not connected keeps its last level, its fill turns neutral, and it shows the not-connected glyph. Nothing that is not live is ever drawn as charging.

## Colour

### Model

- **Android 12+ uses the wallpaper's dynamic scheme** (Material You). The app never forces its own colours over the user's, except the battery fills, which are fixed by connection level (below).
- **`brand`** is the static fallback for Android 8 to 11, Play screenshots and the app icon: a lime primary (seed `#7FA800`) with a cyan tertiary (seed `#1F8FA6`). Chosen so phone and accessories differ in hue and still read as one family. Rejected: teal (other dataquartz apps), blue (generic), violet (assistant palette).
- Boards have a **Colour** tweak with `brand` plus two sample wallpaper schemes, `wallBlue` (seed `#3E6DB5`, a typical blue watch-face scheme) and `wallWarm` (seed `#B4613A`), so every screen is checked in more than one dynamic scheme.
- All roles are M3 2021 spec (Compose material3 `ColorScheme`). Full values: `tokens.json` → `color.schemes.<name>.<light|dark>.m3`.

### Battery families (the fill): colour is the connection level

Colour tells you **how a reading reaches the screen you are looking at**, so the same device can be a different colour on the phone, the watch and the Mac. Approved by Rehan on 5 Dec 2026.

| Family | Meaning | On the phone | On the watch | On a Mac |
|---|---|---|---|---|
| `self` (blue) | the device itself | the phone | the watch | that Mac |
| `direct` (purple) | anything the viewing device has its own link to (Bluetooth, BLE or the Wear data layer); the device type does not decide it | buds, the watch, any Bluetooth device the phone reads, the Mac itself | the phone itself, devices the watch reads over its own Bluetooth (`watchbt:`) | its own Bluetooth mouse, keyboard, trackpad, and the phone it is linked to |
| `relayed` (teal) | reaches the viewer one hop further, through another device | devices a Mac relays (its mouse, keyboard, peer Macs), devices the watch reads, Home Assistant | the phone's devices, Macs and their devices | the phone's devices, other Macs and theirs |
| `low` (red) | critical, at any level | level at or below the low threshold (`config_lowBatteryWarningLevel`, else 15), including plugged in and holding (with the plug icon); not while charging | same | same |
| `stale` (grey) | not connected, or reading older than 30 min | same | same | same |

- **Green is only the watch complication's charging colour** (`#6FDD8B`). Everywhere else charging is stripes plus the bolt, in the row's own colour.
- State still lives in the icon: red also keeps the battery-with-"!" badge, grey the not-connected glyph. Nothing is colour alone.
- One shared function decides the level: `ConnectionLevel.of(state, viewer)` in `shared/` (`Viewer.PHONE`, `Viewer.WATCH`), tested in `ConnectionLevelTest`. It reads the reading's source: `phone` is self; the Mac itself (`mac:<id>`), the watch and Bluetooth the phone reads itself are direct; `watchbt:`, `macdev:`, devices flagged `fromMac`, a Mac or Home Assistant value source are relayed. The Mac app applies the same table in Swift.
- Each family has the same five roles at fixed tones, plus `chargeFill`, `chargeStripe` and `line` (history chart line):

| Role | Light | Dark | Used for |
|---|---|---|---|
| `fill` | 70 | 40 | the filled part |
| `track` | 90 | 20 | the empty part (the container) |
| `content` | 10 | 90 | icon, name, % drawn over fill and track |
| `statusBg` | 10 | 90 | 22dp circle behind a status glyph |
| `statusGlyph` | 90 | 20 | bolt, plug, alert glyph |
| `chargeFill` / `chargeStripe` | 60 / 70 | 30 / 40 | the stripes of a rising level |
| `line` | 40 | 80 | the history chart's line |

`stale` is washed out so it reads as faded next to the live families: fill 80 and track 95 in light, fill 30 and track 10 in dark.

**Where the hues come from.** Fixed on every surface and every Android version: no Material You for the fills (Rehan, 5 Dec 2026: dynamic palettes made teal grey on blue wallpapers and blue orange on warm ones). Blue = the default seed's hue (`#3E6DB5`, hue 262), purple = hue 314, teal = hue 190, red = the error palette, grey = the neutral-variant palette of the default seed, all tonal palettes at chroma 36 (`tokens.json` → `color.levels` light and dark; `color.levels.wearRing` for tiles on black; `color.levels.wearTones` for the watch's tile scheme). Every scheme's `battery` roles hold these same values. The app's chrome (surfaces, buttons) still follows the wallpaper on Android 12+, and the `brand` scheme's chrome stays lime on Android 8–11; only the battery fills are fixed.
- `contrast.json` checks, for every scheme and theme, WCAG AA of content on fill and track, and a CIE76 distance of at least 12 between every pair of fills (`self` / `direct` / `relayed` / `low` / `stale`).
- Code: `BatteryColors` / `batteryColors()` in `ui/theme`, `WearLevels` in `wear`, widget and notification colour resources (`widget_<family>_*`, `notif_<family>_*`, identical in every `values*` folder) written by `design/tokens/build_android_res.py`.

### Other colour roles

- **Heat**: an amber seed (`#E39A00`) harmonised toward the scheme's primary, tones 40/90/10 light and 80/30/90 dark. Shown as a badge and in alerts, never as a fill.
- **Widget background**: secondary 95 (light) / 10 (dark), matching Pixel's `system_accent2_50/_800` intent.
- **Wear**: dark-only. Background `#000000` (Wear OS convention for OLED; this is the one place pure black is allowed, see `review.md`), surfaces neutral 10/15/20, stale neutral-variant 60. Battery colours by connection level, not by family: tile rings use the level's tone 80 on black, app rows the dark `fill`/`chargeFill`/`chargeStripe` (`color.levels`, generated into `WearLevels.kt`); the tile theme's primary is the blue `self` palette and its tertiary the purple `direct` palette. Green stays only on the charging complication.
- No gradients, no glows, no colour used alone. Every state with a colour also has a glyph and words.

## Type

One family, **Archivo** (variable, `wdth` 62–125, `wght` 100–900, OFL), bundled as `res/font/archivo_variable.ttf`. Wide cuts for big numerals, normal for text, narrowed for the watch. Urdu text uses **Noto Nastaliq Urdu** with line height 2.0×. Never Inter, never Roboto in our own surfaces.

| Token | sp / line | Weight, width | Use |
|---|---|---|---|
| `numeralHero` | 88 / 88, −3 | 600, 112 | phone detail % |
| `numeralLarge` | 56 / 56, −1.6 | 600, 108 | Devices: phone card % |
| `numeralMedium` | 32 / 36, −0.6 | 600, 104 | stat tiles, widget hero |
| `headlineMedium` | 28 / 34, −0.5 | 600, 100 | large top app bar |
| `titleLarge` | 22 / 28, −0.2 | 600, 100 | small top app bar, sheet title |
| `titleMedium` | 16 / 22 | 600, 100 | row and card titles |
| `bodyLarge` | 16 / 24 | 400, 100 | body |
| `bodyMedium` | 14 / 20, +0.1 | 400, 100 | supporting text |
| `labelLarge` | 14 / 20, +0.1 | 600, 100 | buttons, chips, % in rows |
| `labelMedium` | 12 / 16, +0.3 | 600, 100 | chart axes, badges |

- Tabular figures (`tnum`) on every number that updates.
- Sentence case everywhere. No uppercase tracked labels.
- Units: `82%` (no space), `31.4 °C`, `3.86 V`, `−412 mA` (true minus, negative = discharging), `4 h 16 m`, 24-hour clock (`23:40`), dates `Sat 28 Nov`.
- Text scales with the system font size; boards are checked at 100%, 130% and 200% using Android 14's non-linear font scaling (large text grows less).
- Wear type (`wearType` in tokens) uses Archivo at width 88–92 so values fit round screens. Wear's largest font setting is about 124%, so watch boards are checked at 100% and 124%, not 200%.

## Shape and space

- Shapes (dp): extraSmall 4, small 8, medium 12, large 16, extraLarge 28, full. Device row 20, device card 28.
- Widgets: outer radius `system_app_widget_background_radius` (28 fallback), padding 10, inner radius outer − padding (concentric, Pixel's rule).
- 8dp grid: 4, 8, 12, 16, 24, 32, 48, 64. Screen margin 16. Rows in a group 6 apart. Sections 24 apart.
- Touch targets 48dp minimum, phone and watch.
- Surfaces separate by tone (surfaceContainer steps), not by lines or shadows. Elevation only for what floats: sheets, menus, dialogs.

## Health for every device

| Device | How health % is worked out | What the user enters |
|---|---|---|
| Phone | full capacity ÷ design capacity, by the methods on the Health screen | nothing (design capacity is read from the phone; editable) |
| Watch | the watch's own charge counter over full charges ÷ design capacity | design capacity in mAh when the watch doesn't report it |
| Earbuds, headphones, controllers, other Bluetooth devices | listening/use time per full charge ÷ rated battery life | rated battery life per charge (hours); mAh optional, shown only |

Bluetooth accessories report only a level, never charge in mAh, so a design capacity alone cannot give their health; the rated battery life can. The first number appears after 3 full charges (90% or more down to 20% or less). Health is labelled with its method everywhere it is shown.

## Iconography

**Material Symbols Rounded** (Apache 2.0, weight 400, 24dp), chosen by Rehan on 28 Nov: the family many Wear OS watch faces use, so battery-sync blends with the system. SVGs and names: `design/icons/material-symbols-rounded/` (mapping in `design/canvas/build/common.py` → `MS_NAME`). In Compose use the same names (Material Symbols font or vector drawables). Board: **Icons**.

- Devices: the shapes Pixel phones show, from AOSP (Apache 2.0, `design/icons/aosp/`): earbuds `ic_bt_untethered_earbuds`, left/right derived from it, the case is our own drawing (`design/icons/aosp/battery_sync_earbud_case.svg`; it replaced Pixel's closed-source `ic_tws_case`, which is not in this repo), watch `ic_watch_24dp`, headphones `ic_bt_headphones_a2dp`, stylus `ic_stylus`. Material Symbols for `smartphone`, `speaker`, `directions_car`, `sports_esports`, `keyboard`, `bluetooth` and all interface icons. Pixel's own `ic_tws_left/right/case` and Pixel Watch/Pixel 8 icons are closed source and not used.
- Sources (the glyph before a status line): `sync` (battery-sync on the device), `bluetooth` (level only), `home` (from Home Assistant; also the device icon of a Home Assistant device with no better type). No Home Assistant logo (no brand logos).
- **State lives in the icon**, on every surface (app, widgets, notification, tile, watch app, complications): charging = bolt badge in the row's own colour (green only on the watch complication), plugged in = plug, low = ! badge (red, at any connection level), not connected = `mobile_off` / `watch_off` or a slash (grey). The badge is knocked out of the surface behind it (`--knock`). Helpers: `sicon()` and `state_badges()` in `common.py`.
- Device type comes from Bluetooth class and name patterns, as Pixel does. **No brand logos and no product images** (Play IP policy). Names users set are shown as data.
- App icon: an adaptive icon of two pills filled to different levels (phone over accessory) on the primary container; a monochrome layer for themed icons. Board: **Icons**.

## Components

| Component | Anatomy | Notes |
|---|---|---|
| **DevicePill** | fill-from-start bar, 20dp radius, 64dp tall; icon 24, name (titleMedium), status line (bodyMedium), % (labelLarge→titleMedium), optional 22dp status circle | Whole pill is one button and one content description: "Pixel Buds Pro 2, left 64%, right 58%, case 41%, connected". |
| **PhoneCard** | Devices hero: 28dp card, fill across the card, numeralLarge %, state line, next prediction | Only the phone gets a card. |
| **BudsPill** | merged L/R pill (min of the two) when they differ by ≤ 24 points and share charging and connected state; otherwise separate L and R pills; case pill under them | Pixel rule. Case pill hidden on the widget when not low. |
| **AgeStamp** | clock glyph + "2 h ago" / "since 18:10" | Any reading older than 2 min; not-connected devices use the link-break glyph instead. |
| **StatTile** | 2×2 grid tile: label, numeralMedium value, unit, one-line context | Current, temperature, voltage, health. |
| **PredictionRow** | outcome ("30% at 23:40"), lead time, track record ("off by 14 min on average, 12 days") | Track record is mandatory; without it: "Learning, 3 more days". |
| **Coming up** | Devices section under the device list: the next 2–3 cross-device predictions (controller runs out at 21:10, buds enough for Monday 08:10, watch until Sun 21:30) | Hidden when there is nothing to predict. |
| **MethodRow** | health method name, value, sample count, agreement mark, "Used" chip on the picked one | Override opens a sheet; picked by the app unless the user overrides. |
| **SourceBanner** | full-width tonal banner at top of Devices and Data source: glyph, one sentence, one action | States: privileged off, no data since HH:MM, wrong token, permission missing. Error container for wrong token and permission missing, heat container for privileged off and no data. |
| **History chart** | level line (primary), charging spans as flat primary-container bands, screen-on strip below, prediction as a dashed line with its band | Direct labels, no legend box; a sessions list under it is the text alternative. |

## Screens

Navigation: a 3-item navigation bar, **Devices**, **History**, **Alerts**. Settings from the Devices top bar. Detail screens push on top with a back arrow to their real parent.

| Board | Parent | Purpose |
|---|---|---|
| Onboarding (states: welcome, nearby devices, notifications, usage access disclosure, watch) | none | First run. The usage-access screen is the Play prominent disclosure: what is read, why, stays on the phone, "Agree and continue" / "Not now". |
| Devices | root | Phone card, then devices: connected first, then lowest first; not-connected kept with last level and age; "Coming up" predictions. Source banner when needed. |
| Phone | Devices | Live current, temperature, voltage, charge alarm target, time to full / to 30% / to 10%, wear of this charge, predictions with track record. |
| Health | Phone | Every method's estimate with samples and agreement, the picked one, override sheet, health history chart, "about 14 months to 80%". |
| Watch | Devices | Watch level, charging, health from the watch's own charge counter against the design capacity (entered by the user when the watch doesn't report it), runtime-per-charge trend. |
| Other device | Devices | Any other accessory (example: headphones out of range): last level with age, health (set-up sheet asks for rated battery life, optional mAh), 7-day lows, alert, show on widgets, device type, level source, hide. |
| Earbuds | Devices | Left, right, case; health % = listening time per full charge ÷ rated battery life (entered by the user); "charge before your usual 08:10 use". |
| History | root | Device picker, day/week/month, level chart, charge sessions, prediction scorecard. |
| Alerts | root | Recent alerts and tips (rare, each with the user's own numbers), alert rules. |
| Settings | Devices | Alerts, units, data source, watch, widgets, privacy (no network, no analytics), about. |
| Data source | Settings | Own recording, Privileged: Shizuku, Privileged: Automate (token field), Home Assistant (status line, Set up / Manage); the four status banners. |
| Home Assistant | Data source | Address and token fields, Test connection with the result in words, the battery sensors grouped by area with checkboxes (nothing shown until ticked), Sync now, Remove (confirmed). Devices from it carry the `home` source mark and "From Home Assistant". |
| Notification | system | **One** ongoing notification (the foreground service): phone status in the title, then every connected device and every device that left in the last 6 h as mini fill pills; collapsed it shows a chip per device. While charging, the same notification gains the progress bar (Android 16 ProgressStyle) and "Charge to 100%". On the lock screen and always-on display (with "hide sensitive content" on) it shows its public version, the phone line only ("Charging · 37%", "+462 mA · +3 devices") with a count of other devices and never a device name. The lock screen keeps the progress bar; the always-on display draws the Live Update collapsed (title, text and chip). Alerts (low, alarm, heat, source silent) are short heads-up notices that clear themselves after 1 min and stay in Alerts. |

## Widgets

Built with RemoteViews (clip-drawable fill, responsive `RemoteViews(Map<SizeF, RemoteViews>)`), Material You colours from system resources. Ordering: phone first when shown, then connected before not connected, then lowest first; buds merged by the ≤ 24-point rule; the case dropped unless low; at most four rows.

| Size | Cells | Layout |
|---|---|---|
| Small | 2×1 | one pill: the phone, icon + % (status glyph replaces % below 110dp) |
| Row | 4×1 | one pill per 110dp of width (three on a 4-column grid), icon + %; status as a badge on the icon; at 200% text the icon drops and the % stays |
| Hero | 4×2 | phone hero on the start side (36sp %, "Until 23:40"), up to three accessory pills stacked on the end side with short names |
| Tall | 2×3 | vertical stack of up to four pills with names |
| One | 1×1 | the phone as a filled square, icon + % |
| Pair | 2×1 | phone and watch side by side as filled squares |
| Grid | 2×2 | phone + three lowest devices as filled squares with type labels |

Tap a pill: opens that device in the app. Disconnected pills keep their last level, use the stale family and show the link-break glyph. On widgets the status glyph (bolt, low, not connected) is a 15dp badge on the device icon, so the pill keeps both identity and state at 110dp. The phone is always the first pill (Pixel drops it when accessories fill every slot; see `design/review.md`).

Since v0.1.10:
- **Text is Archivo, like the app.** A launcher draws a widget in its own process and ignores `@font/` resources, so every text run (%, names, lines, current) is drawn as an Archivo bitmap (the app's `wght`/`wdth` per style: % 600/104, names 600/100, lines 400/100, current 600/100, tabular figures) and tinted with the family's content colour. The widget keeps one content description.
- **The data path is a 16dp chip**: a disc in the family's content colour with the 10dp glyph in its track colour, in the top-end corner of the 4x1, 2x1 and 2x2 cells and in the top row of the squares and the hero tile. The phone the widget runs on has none. The 4x2 and 2x3 cards keep the plain glyph leading their second line.
- **Charging line**: on the 4x1 and 2x1, while the phone or the watch charges with a real current, a 10sp line under the % gives it ("+1.2 A", "+410 mA", or "+4.6 W" with the W setting; no sign at five slots). Other devices get no line, never a %/h estimate.

## Watch

### Complications (drawn by the watch face)

The face draws the text, so our job is the data. Push-driven (update period 0), phone writes urgent Data Layer items on a charge-state change and on every 1% change.

| Data source | Types | Connected | Not connected |
|---|---|---|---|
| Phone battery | RANGED_VALUE, SHORT_TEXT, LONG_TEXT | value 82/100, text "82%", phone icon (bolt variant while charging), colour ramp error → primary | text "82%", title "2h ago", icon = phone with link-break; ranged value kept but the face shows it with the stale icon; never the bolt |
| Watch battery | RANGED_VALUE, SHORT_TEXT, LONG_TEXT | measured on the watch, so always live | n/a |
| Phone + watch | LONG_TEXT in combined mode (see below) | `[watch] 100% [phone] 82%` on supporting faces | `[watch] 100% [mobile_off] 82% 1h` |
| Lowest accessory | SHORT_TEXT | `[controller !] 12%`, title "controller" | accessory icon with slash, "1h ago" |
| All devices | SMALL_IMAGE (photo) | ring image | rings turn grey, "1h" in the middle |
| no reading yet | all | NO_DATA placeholder "--%" | same |
| Phone state icon | MONOCHROMATIC_IMAGE | phone / bolt / low glyph, tinted | not-connected glyph, grey |

Rules taken from a Wear OS watch (28 Nov; a Watch Face Format face with edge arcs, two curved-text slots, a 2×2 grid of squares and an icon row):
- **Tint the monochrome icon** by state (primary, error when low, stale grey when not connected). Faces keep a provider's tint, as they do for Fitbit's red heart.
- **Give RANGED_VALUE a one-colour `colorRamp`** in the same state colour; edge arcs draw it and put the short text ("82") at the end of the fill. Keep RANGED text to digits only.
- **Squares show icon + text only** (the face drops the title), so SHORT_TEXT must make sense without its title: "82%", "82·100".
- **No symbols inside complication text.** Text fields are plain text, and a face can only place our icons from the icon fields, so each complication shows one device: its state icon plus its level.
- **Combined phone + watch mode** (a convention some Watch Face Format faces use): send the phone LONG_TEXT with text starting with U+FEFF (`"\ufeff82%"`), the phone state icon as `monochromaticImage.image` and `smallImage.image`, and the **watch** state icon as their `ambientImage`. Such a face draws `[watch icon] <its own watch %> [phone icon] 82%`. Other faces draw `[phone icon] 82%`, and in always-on they may show the watch icon instead of a dim phone, so this is a setting: "Combined phone + watch on supported faces", on by default. Append the age when away: `"\ufeff82% 1h"` (time-dependent text).
- **Lowest accessory** (SHORT_TEXT): the lowest connected accessory's own state icon, its level, its type as the title (`[controller !] 12%`, "controller").
- **All devices in one complication**: the ring image (SMALL_IMAGE), the only type where every device keeps its own symbol and colour.
  - SMALL_IMAGE (our bitmap): one 270° arc per device starting at 12 o'clock, phone outermost, then watch, then accessories lowest first (up to 4), each in its own colour (phone primary, accessories tertiary, low red, stale grey). The open top-left quarter holds each device's symbol at the start of its arc, in the arc's colour. The number in the middle is the lowest level of any device, in that device's colour (12 = the controller), so the image says which battery needs attention first. Arcs are 3dp thick with 1dp gaps so the middle stays about 16dp wide.
- **Ages and countdowns are time-dependent text** (`TimeDifferenceText` from the reading's timestamp), so "1h ago" and "in 4h16" stay right with no pushes while the phone is away.
- **Every icon has an ambient (outline) version** for always-on, as Phone Battery Complication already supplies.

### Tile

ProtoLayout Material 3 `primaryLayout`: title "Batteries" with the update time under it, main slot a 2×2 grid of circular progress rings (phone, watch, then the two lowest accessories) with the device icon in the ring and the % and device type beside it, bottom slot an edge button "Open". Not-connected rings use the stale colour and show the age instead of the type. Refreshes on visible.

### Phone tile

A second tile for the phone alone: one large ring (open at the bottom), the %, "30% at 23:40" and the watch's level under it, edge button "Open". At the largest font size the state line and icon drop.

### App

Wear Compose Material 3, `TransformingLazyColumn`: phone card first (level, state, next prediction), then the watch, then the phone's devices; edge button "Refresh". Not connected: banner "Phone not connected · last update 18:10" above the cards, values with ages.

## Motion

Full rules: `tokens.json` → `motion`. In short:

- Level changes animate the fill with `scaleX` from the old value, 300 ms, standard easing, only while visible.
- No entrance animation on Devices (opened many times a day). No shimmer or pulse while charging.
- Charging on/off: bolt badge cross-fades in 200 ms.
- Live numbers never animate.
- Sheets and screen changes use Material motion (spatial spring 0.9 / 700, shared axis).
- Remove animations / animator scale 0: everything is instant.

## Accessibility

- WCAG 2.1 AA: text 4.5:1 (3:1 at 24sp+ bold), controls 3:1; checked per scheme in `contrast.json` and per board by the renderer.
- Touch targets 48dp; every pill, chip and icon button.
- Each device pill has one content description with name, level, charging and connection, like Pixel's widget.
- Colour is never the only signal: low has an alert glyph and the word "Low"; not connected has the link-break glyph and an age; charging has the bolt and the word "Charging".
- Charts have a text alternative (the sessions list and the method list).
- Layouts mirror in RTL (Urdu boards); the fill grows from the start edge (right in RTL).

## Never

- Pure black on the phone; gradients; glows; shadows on things at rest; glass/blur panels.
- Brand logos, product photos, or emoji anywhere (complication text included).
- A device drawn as charging when the reading is not live.
- A prediction without its track record.
- A health number without its method and sample count.
- Uppercase tracked labels, eyebrows above headings, monospace for numbers (use `tnum`).
- Icon-topped feature cards, rows of identical marketing cards, "Oops!", exclamation marks.
- Inter, Roboto, or a second Latin typeface.
- Copy like "seamless", "unlock", "supercharge".
