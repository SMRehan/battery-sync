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

## What the app does now: tint only, no SmallImage

No complication sends a SmallImage (`NEUTRAL_IMAGE = NeutralImage.NEVER`). The SMALL_IMAGE complication type, which must carry an image, is the one
exception. The state is carried by the glyph and by the tint of the monochromatic image: green with the bolt glyph while charging, red with the solid
"!" glyph (`ic_cs_<key>_crit_a`) while critical, no tint otherwise so the face draws it in its own colour.

Why: on the real watch (Analog M4, WFF runtime dump) the face held our data with the monochromatic image `ic_bs_phone` and `smallImage=null`, yet it
still drew the green bolt. A WFF face keeps drawing the last SmallImage bitmap it was given when later data has none. The `SmallImageGate` of 0.1.14
(answer NoData once, then the real data) did not clear it there: on the test face it removed the green bolt but the either/or pattern then drew
nothing, and `EmptyComplicationData` is rejected by the library ("Cannot send data of TYPE_NOT_CONFIGURED or TYPE_EMPTY") and kills the provider
process. The same face does honour the monochromatic image's tint (another provider sends tint `0xffff5356` and the heart is drawn red), so the tint
is the one channel that follows the data, in both directions.

Cost: a face that tints the monochromatic image itself multiplies our tint, so green and red can shift (teal, mauve on the test face).
A watch that already holds a stale SmallImage from an older build needs the face to load again once (pick another face and back).
