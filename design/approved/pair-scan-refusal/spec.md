**Approved 2026-12-08: Option A**

# Pair Scan Refusal (#1901, PR #2906)

Affected screen: Pair with Lensly, scanning state. Caption: lumio/src/main/java/app/lumio/ui/scan/SegmentedViewfinder.kt:106 (maxLines = 1, ellipsis, ClearAirType.time); called from lumio/src/main/java/app/lumio/ui/pair/PairWithLensly.kt:96. Camera height 300 dp (PairWithLensly.kt:55); brackets: box 196 dp wide, 46 dp from top, 62 dp from foot (SegmentedViewfinder.kt:56-62). Review page: review.html. Generators: gen.py (frames), review_gen.py (page). Frames: 360 dp, scale 1.75, 100% and 200%.

Recommendation: Option A.

## Token table (ClearAirColors.kt, ClearAirType.kt)
| Role | Font | Size/line | Colour (dark / light) |
|---|---|---|---|
| Today's caption; option C caption | JetBrains Mono Medium (ClearAirType.time) | 12/17 sp | paper #FBF6EC both |
| A: card text | Archivo 92 Regular (ClearAirType.small) | 13/18 sp | ink #F5EFE4 / #2B2530 |
| A: card | sheet #1F1C22 / #FFFDF8, 1 dp hairline #36313B / #E6DDCC, radius 16, padding 14, glyph 20 dp | | glyph rose #FF8A80 / #B3261E |
| B: panel text | Archivo 92 Regular | 15/20 sp | ink |
| B: panel | sheet, hairline, radius 26, min height 300 dp, padding 24/20, glyph 28 dp rose | | |
| B: button | Archivo 114 SemiBold (ClearAirType.button), capsule, min height 48 dp | 15.5/20 sp | primary on onPrimary |
| C: camera | grows with the lines; caption side padding 16 dp (today none) | | |

## Sizes measured from the renders (100%)
- A: card 100 dp tall, 12 dp under the camera; page grows 112 dp.
- B: panel 300 dp, same as the camera; no camera while shown.
- C: camera 368 dp (5 mono lines at 296 dp), +68 dp.
- 200%: every option scrolls; A card about 12 lines, C camera about 540 dp.

## Deviations and gaps
- The alert glyph is drawn as SVG; the builder uses the existing catalogued alert glyph.
- Large "before" frames are generated; the real "before" frames are the supplied 100% screenshots.
- Option B adds a "Scan Again" label and a camera-off state: new wording and behaviour, not yet approved.
- The review page embeds PNGs, not live HTML (5-minute limit).
