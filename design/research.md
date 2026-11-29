# Design research notes (2026-11-28)

Platform facts the boards depend on. Product evidence is in the maintainer's private research notes (not in this repo); this file covers only what the visual design needed on top of it. Items marked (memory) are from platform documentation as I know it and should be checked against current docs before code relies on them.

## Phone widgets

- Pixel's "Batteries" widget anatomy, colours, ordering and size buckets. The design copies its rules (fill pill, primary for phone / tertiary for accessories, connected first then lowest first, L/R merge at ≤ 24 points, case dropped unless low, max four rows, concentric radii) and changes two things: a 4×2 "hero" layout instead of four tall pills, and dark-mode tones lifted to 40/20 so the fill reads on dark wallpapers.
- Responsive RemoteViews need API 31; below that, one layout per declared size. (memory)
- `system_app_widget_background_radius` is 16–28dp depending on launcher; designs use 28 and concentric inner radii.

## Watch complications (Wear OS, androidx.wear.watchface.complications.data 1.2) (memory)

- Types we provide: `SHORT_TEXT` (text, optional title, optional monochrome icon; text is meant to be about 7 characters), `LONG_TEXT` (text, title, icon or small image), `RANGED_VALUE` (value/min/max, optional text, title, icon, and `colorRamp` with interpolated or stepped colours), `SMALL_IMAGE` (ICON or PHOTO style).
- The watch face renders everything: font, layout, colour of text. Only the icon (monochrome), the small image (ours, full colour) and the ranged colour ramp come from us. Boards draw a generic face (Roboto Flex as a stand-in) to show realistic results.
- `NO_DATA` can carry a placeholder so faces show "--%" instead of an empty slot.
- Combined phone + watch: no single type holds two ranged values, so the combined source offers SHORT_TEXT / LONG_TEXT text, plus a SMALL_IMAGE (PHOTO) bitmap we render with two concentric arcs. Some faces crop PHOTO images to a circle; the arcs are inset 10% to survive that.

## Tiles (ProtoLayout Material 3, protolayout-material3 1.3) (memory)

- `primaryLayout` = title slot, main slot, bottom slot (edge-hugging button). Main slot components include `buttonGroup`, `circularProgressIndicator`, data cards (`textDataCard`, `iconDataCard`, `graphicDataCard`).
- Tiles cannot animate meaningfully and refresh on visibility or on request; the tile shows "Updated 19:24" only when the newest reading is older than 2 minutes.
- Pixel Watch 2: 384×384 px, 320 dpi → 192dp round. Watch boards are drawn at 2 px per dp (384×384).

## Wear OS app

- Wear Compose Material 3: `TransformingLazyColumn`, `TitleCard`, `EdgeButton`, `ListHeader`, dark scheme only, dynamic colour from the watch face on Wear OS 6. (memory)
- Minimum touch target 48dp.
- Font scale on Wear tops out around 1.24, so watch boards are checked at 100% and 124%.

## Play policy for the screens

- **Prominent disclosure** for usage access: must be shown in the app during normal use, before the system settings page; must say what data is accessed (app usage events), how it is used (per-app battery use, on the phone only), that it is not shared; must need an affirmative tap ("Agree and continue"); declining must leave the app usable. Cannot live only in the privacy policy. (memory)
- **specialUse foreground service** needs a visible notification. On Android 14+ users can dismiss it; the design keeps it silent, low-importance and useful (current level and next prediction). (memory)
- **No brand logos** in the icon set or store screenshots; device names users have set are shown as text only.
- Android 16 adds **progress-centric notifications** (`Notification.ProgressStyle`) and promoted "Live Updates". The charging notification is designed for that style with a plain progress fallback. (memory)

## Font

- Archivo (Omnibus-Type, OFL) on Google Fonts: variable `wdth` 62–125, `wght` 100–900, with tabular figures. One family covers wide numerals (phone), normal text, and narrow watch text. Compose uses `FontVariation.Settings` (API 26+) on a bundled variable TTF.
- Noto Nastaliq Urdu for Urdu text; Android's default Urdu locale uses Latin digits, so numbers stay in Archivo.

## Watch face slots (observed on a Wear OS 5 watch face, 2026-11-28)

A Watch Face Format face (`DeclarativeWatchFaceRuntime`) binds complication slots like these:
- RANGED_VALUE edge arcs, each with a one-colour `colorRamp` and a tinted icon.
- LONG_TEXT curved slots (watch and phone battery in one line, with a separate ambient icon).
- SHORT_TEXT curved slots and SHORT_TEXT squares (icon + text, title dropped).

## Combined phone + watch mode (2026-11-28)

- Some Watch Face Format faces use a convention for curved LONG_TEXT slots: when the complication text starts with U+FEFF, the face draws `[watch icon] [BATTERY_PERCENT]% [phone icon] [COMPLICATION.TEXT]`, taking the watch icon from `SMALL_IMAGE_AMBIENT` / `MONOCHROMATIC_IMAGE_AMBIENT` and the phone icon from `SMALL_IMAGE` / `MONOCHROMATIC_IMAGE`.
- A phone-battery provider takes part by sending text `"\ufeff" + level + "%"`, title = phone name, `MonochromaticImage(phoneStateIcon, ambient = watchStateIcon)` and `SmallImage(phoneStateIcon, ICON, ambient = watchStateIcon)`.
- WFF supports `InlineImage` inside `TextCircular`, but only from the face's own resources or the complication's image fields; a provider cannot add more icons than those fields.
