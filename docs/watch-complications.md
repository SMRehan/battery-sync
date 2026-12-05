# Watch complications: the images a face draws

The complication services answer a face with text, a monochromatic image (a face tints it with its own colour) and, while charging or critical, a
full-colour SmallImage (type ICON, drawn as it is). This note is what a Watch Face Format (WFF) face does with them, found on the test face in
`design/wff-testface` on a Wear OS 6 emulator (the declarative runtime, `com.google.wear.watchface.runtime`).

## The test face

`design/wff-testface` is a WFF face with one LONG_TEXT slot that draws, side by side: A "either/or" (SMALL_IMAGE when the data has one, else the
monochromatic image tinted by the face), B the monochromatic image tinted by the face, C the SmallImage, D the ambient monochromatic image (the
combined complication's watch icon). Build it on a machine with the Android SDK (`ANDROID_HOME=... design/wff-testface/build.sh`), install it on a
Wear emulator, pick it as the face and "Combined (test variants)" (the debug `TestVariantComplicationService`) for its slot. Then:

    adb shell am broadcast -a com.rehansyed.batterysync.debug.SEED -n com.rehansyed.batterysync/com.rehansyed.batterysync.wear.complication.SeedReceiver \
        --ei level 47 --es charge charging|discharging --es variant NONE|ICON_RES|PHOTO_RES|TRANSPARENT|WHITE|NEVER|NODATA

Format notes found on the way (the stock faces in `/product/app/*WF` are the reference): `watch_face_info.xml` is required (`<Category value=.../>`);
complication images are `<PartImage tintColor="..."><Image resource="[COMPLICATION.SMALL_IMAGE]"/></PartImage>` (the attribute is `resource`, `source`
fails), and `<Condition>` on `[COMPLICATION.SMALL_IMAGE] != null` picks between them.

## What a face does (emulator, runtime logs show `[slot:TEXT]` and `[slot:TITLE]` only, as on the real watch)

- A SmallImage the data once had is **not cleared** by a later update without one. After the phone stops charging, the face still treats SMALL_IMAGE as
  present: pattern C and the "SmallImage when present" branch of pattern A draw nothing (the emulator face has no bitmap to show; Analog M4 on
  the real watch kept drawing the last bitmap). A NoData answer in between does not reset it, and neither does the next update. Only the face
  loading again (reinstalling it, picking another face and back) does.
- An update that carries a SmallImage replaces the old one at once, so a SmallImage in every state never sticks.
- The monochromatic image is always refreshed, and a face's `tintColor` multiplies the tint of ours: green becomes teal on a blue-tinting face.
- SmallImage drawn from a resource (`ICON_RES`, `PHOTO_RES`) renders in the vector's default grey, not the face's colour; the face does not tint a SmallImage.

| Strategy (`NeutralImage`) | After charging, neutral | Face colour when neutral | Green / red |
|---|---|---|---|
| `NONE` (today) | blank in A and C: the icon vanishes or the old image stays | yes, if the face falls back to the monochromatic image | yes |
| `ICON_RES`, `PHOTO_RES` | replaced, but grey | no | yes |
| `TRANSPARENT` | blank in A and C (hides the monochromatic image in an either/or face) | only where the face draws both | yes |
| `WHITE` | replaced at once, white, every state | no (white) | yes |
| `NODATA` (NoData, then data) | as `NONE`: the sticky state survives it | as `NONE` | yes |
| `NEVER` (no SmallImage at all, from a freshly loaded face) | always the monochromatic image, in the face's colour; nothing can stick | yes | no: the face tints it (teal, mauve) |

A slot that was ever given a SmallImage keeps that state until the face reloads, so `NEVER` and `NONE` need a face reload on a watch that already ran an
older build; `WHITE` works at once.

## What the app does now

**Device complications** (phone, watch, lowest) send no SmallImage (`NEUTRAL_IMAGE = NeutralImage.NEVER`; the SMALL_IMAGE type must carry one). The state is the
glyph and the tint of the monochromatic image: green with the bolt while charging, red with the solid "!" while critical, untinted otherwise so the
face draws it in its own colour. 0.1.14's `SmallImageGate` (NoData once, then the data) did not clear a cached SmallImage on the real watch, and
`EmptyComplicationData` is rejected by the library ("Cannot send data of TYPE_NOT_CONFIGURED or TYPE_EMPTY") and kills the provider process.

**Combined complication** (`COMBINED_NEUTRAL_IMAGE = NeutralImage.WHITE`) sends a SmallImage in every state, because of how Analog M4 draws it. From the face's
own XML (slot 2, LONG_TEXT): when the text starts with U+FEFF it draws `InlineImage color=[CONFIGURATION.themeColor.0] resource=baseline_watch_white_48
source=COMPLICATION.SMALL_IMAGE_AMBIENT`, the battery %, then the same for `baseline_smartphone_white_48` with `source=COMPLICATION.SMALL_IMAGE`, then our text.
It never reads the monochromatic image, so a tint is ignored, and with no SmallImage it falls back to its own white glyphs in the theme colour.

Measured on the emulator with the unchanged Analog M4 (theme colour a near-white lavender, RGB about 219,222,254):

| What we send as SmallImage | What the face draws |
|---|---|
| none, in every state | its fallback glyph in the theme colour |
| white bitmap (type ICON or PHOTO) | exactly the theme colour, same as the fallback: the face multiplies our bitmap by `color` |
| green or red bitmap | green or red, hue kept, slightly dimmed (multiplied, not replaced) |
| glyph from our own resource (ICON or PHOTO) | theme colour, slightly dimmer (grey vector) |
| Icon from the face's own package resource | draws, looks the same as the fallback |
| green bitmap while charging, then none | the green bitmap is still drawn afterwards (stale), only a face reload clears it |
| a SmallImage in every state (white, green, red) | each update replaces the previous one at once, nothing stale |

So a white bitmap when neutral gives the face's colour, a green or red one keeps its hue, and because every update carries an image nothing goes stale. ICON vs PHOTO makes no
difference. Cost: faces that read the monochromatic image of the combined complication (not Analog M4) get the same glyphs and tints there, and a face that draws the SmallImage over it shows white when neutral.

## Glyph drawings

The complication glyphs of the three looks share one drawing. The plain glyph is `ic_bs_<key>`; the charging, full and critical glyphs of the INSIDE style
(`ic_cs_<key>_chg_a`, `_full_a`, `_crit_a`) are that glyph's own outer outline filled solid with the bolt, the plug or the "!" cut out
(`design/icons/make_complication_icons.py` takes the outer contours of the plain drawable, drops its inner contours, and cuts the mark at the main
contour's centre). Only the fill, the cut-out and the colour change between states. Every device kind and every picked icon has its own silhouette. Two
glyphs that are only thin strokes have a hand-drawn envelope instead: the Bluetooth rune and the sensor's wifi arcs (`MANUAL` in the script).
The plug look (`_full_a`, `_full_b`) is drawn for a device that is on power and not charging at any level (`ChargeState.NOT_CHARGING`: the phone's BatteryManager hold, the Mac's external power with charging off) as well as for one full on the charger; the title word is "PLUG" below 100 % and "FULL" at 100 %, in the face's colours either way.

The OUTSIDE style (`_b`) draws the plain glyph's own resource scaled with the bolt or plug beside it (and low's "!" disc on it), so it was never a different drawing.
