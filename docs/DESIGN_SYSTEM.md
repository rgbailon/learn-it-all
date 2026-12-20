# WonderShelf — Design System & Mockup Fidelity

Build notes for the Android TV (Leanback) app. Every screen maps1:1 to
[`android-tv-learning-library-mockup.pdf`](android-tv-learning-library-mockup.pdf)
(6 pages, landscape A4; screen mockups drawn at 16:9 TV proportion).
Page renders live in [`mockup-pages/`](mockup-pages/).

## Age colours + tokens (mockup page 6)

| Shelf | Ages | Colour | Profile door |
|---|---|---|---|
| Sprouts | 2-5 | `#FF6B6B` | S · ABC & Play · 8 categories |
| Explorers | 6-11 | `#FFB703` | E · School Adventures · 11 categories |
| Makers | 12-14 | `#2EC4B6` | M · Create & Code · 10 categories |
| Achievers | 15-18 | `#4EA8FF` | A · Exam & Future · 11 categories |
| Launch | 19-25 | `#7B61FF` | L · Career & Money · 8 categories |
| Grow | 26-64 | `#06A77D` | G · Work & Life · 9 categories |
| Wisdom | 65+ | `#E07A5F` | W · Joy & Memory · 5 categories |

Surfaces: library wall `#101C3D` · paper book `#FFFDF6` · wood shelf
`#8B5A2B` (edge `#6B4423`) · focus ring `#FFC93C` at **3.5dp + 1.12×
scale with6dp lift and elevation shadow** (never colour alone).

Colour names live in `res/values/colors.xml`, dimensions in
`res/values/dimens.xml`, all copy in `res/values/strings.xml`.

## Screen-by-screen mapping

### Page 1 — cover
- `res/drawable/banner.png` (320×180) carries the bunting + wordmark into
  the TV launcher row; app label = **WonderShelf**.

### Page 01 — HOME, the library wall → `MainActivity` + `WallFragment(HOME)`
1. **Top bar**: two-line logo, tabs Home / Library / Age Shelves / My Shelf /
   Search (active = yellow underline), search pill, live clock, profile
   avatar letter — `view_top_bar.xml` + `TopBarController`.
2. **Continue Watching strip** (first wall row): red accent, title
   `Book - Chapter`, meta `Shelf Ages · Chapter n of m · x min left`,
   PLAY + DETAILS pills. Seeded on first run with the mockup state
   (chapters 1-3 DONE, chapter 4 IN PROGRESS 62%).
3. **Shelf rail**: colour dot + `AGES 2-5 · SPROUTS` + subtitle +
   `See all >` (opens Library filtered to that shelf).
4. **Book card**: colour spine · age tag pill · duration `8-15m` (computed
   from chapter lengths) · 18sp title · skill line · play circle — all
   derived from the text file.
5. **Wood plank** under every rail (`wood_plank.xml`).
6. **Focus**: yellow ring + 1.12× lift (`FocusFx`), reduced-motion aware.
7. **Hint bar** pinned to the bottom of every screen.

### Page 02 — AGE PICKER / PROFILES → `AgePickerFragment`
- "Who is learning today?" + 7 doors (4+3 grid) with coloured age band,
  avatar circle, name, tagline, `N categories`, plus **+ Add profile**
  (name, age, language, optional PIN) and the kids-filter tip.
- OK on a door activates its profile and enters Home; PIN prompt when the
  profile has one; long-press a teen/adult door (15+) sets the PIN.

### Page 03 — BOOK DETAIL → `DetailsActivity`
- Left cover: shelf-coloured rounded panel — `AGES …`, shelf name, 36sp
  title, description (first two source bullets), big decor letters
  (first letter yellow), **PLAY CHAPTER 1**, `N videos · X min total ·
  EN / ES`, `Skills: …` (first three source bullets).
- Right: `Book — Chapters` header + chapter rows: number (filled circle
  while focused), title, duration, `DONE` (teal) / `IN PROGRESS n%`
  (yellow + progress bar).
- OK plays a chapter · long-press shows the yt-dlp search query ·
  `+` toggles My Shelf · BACK returns.

### Page 04 — PLAYER → `PlaybackActivity`
- Full-screen `SurfaceView` + `MediaPlayer`; stream resolved through the
  yt-dlp server (6 h cache; shows an error if the resolver is offline).
- Right queue panel: `UP NEXT ON THIS SHELF` — Now (red) / Next (yellow)
  / Shelf (teal) pills; OK on Next switches chapter, OK on Shelf opens
  that book.
- Bottom controls: `3:05 / 5:00`, yellow seek bar (D-pad ±10 s, OK
  play/pause), CC (default ON), Speed ×0.75-1.5, `Next chapter >`.
- Captions: VTT cues fetched with the stream and rendered in a bottom
  overlay.
- Autoplay next chapter like turning a page (ON by default); bedtime
  mode dims the UI; center pause button while paused.
- BACK hides controls first, then returns to the book.

### Page 05 — DESIGN SYSTEM → this document + `FocusFx` + resources

## D-pad flow (page 6)

```
OK on shelf door -> shelf page (all books in that age)
OK on book       -> book detail + chapter playlist
OK on chapter    -> player (autoplay next chapter)
BACK             -> previous shelf / home     MENU -> settings
Search: leanback on-screen keyboard; kids search limited to profile shelf
```

Type scale: title 28sp+ bold · card title 18sp · body 14sp min ·
no text < 12sp on TV.

## Accessibility & build checks (page 6)

- Safe area 24dp (48px) / overscan respected via layout margins.
- Focus always visible: ring + scale + shadow — never colour alone
  (age text + label accompany every colour).
- Reduced motion respected (`Settings.Global.ANIMATOR_DURATION_SCALE`).
- Captions default ON for learning videos (setting persists).
- Tested layout logic at 1080p landscape, remote-only (no touch/mouse);
  `android.hardware.touchscreen` is `required=false`.

## Data model (page 6)

```
AgeShelf ──▶ BookPlaylist ──▶ ChapterVideo
 (stage)      (category)        (bullet)
```

Generated from `data/learning-categories-kids-to-adults.txt` by
`tools/generate_shelf_content.py` into `assets/shelf_content.json`;
counts verified against the mockup CONTENT MAP on every `--check` run.
