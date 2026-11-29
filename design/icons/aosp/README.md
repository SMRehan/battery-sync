# Device icons from AOSP (Apache 2.0)

Chosen to match the device icons Pixel phones show. Pixel's own `ic_tws_*` drawables are closed source,
so these come from the Android Open Source Project, which ships identical or near-identical shapes:

| battery-sync key | File | Source |
|---|---|---|
| buds | ic_bt_untethered_earbuds | frameworks/base/packages/SettingsLib/res/drawable (identical to Pixel's ic_tws_buds) |
| budL | derived_earbud_left | upper bud of ic_bt_untethered_earbuds, scaled (derived work) |
| budR | derived_earbud_right | the same, mirrored (derived work) |
| case | battery_sync_earbud_case | our own drawing (Pixel's ic_tws_case is closed source) |
| watch | ic_watch_24dp | packages/apps/Settings/res/drawable |
| headphones | ic_bt_headphones_a2dp | frameworks/base/core/res/res/drawable (identical to Pixel's) |
| stylus | ic_stylus | packages/apps/Settings/res/drawable |

Copyright The Android Open Source Project, Apache License 2.0 (https://www.apache.org/licenses/LICENSE-2.0).
Keep the NOTICE in the app's open-source licences screen.
