# WonderShelf — Learn It All TV

An **Android TV (Leanback)** learning library built exactly to the layout in
[`docs/android-tv-learning-library-mockup.pdf`](docs/android-tv-learning-library-mockup.pdf),
with all content generated **1:1 from**
[`data/learning-categories-kids-to-adults.txt`](data/learning-categories-kids-to-adults.txt),
and video streams resolved through **yt-dlp**.

> A kids-vibe learning library where every book is a video playlist.
> Books stand on wooden shelves, grouped by age — so a child, teen and adult
> each find their own shelf in seconds with the remote.

```
┌─ Screens (mockup pages 2-5) ─────────────────────────────────────────────┐
│  HOME          continue-watching strip + wooden shelf rails + book cards │
│  AGE SHELVES   "Who is learning today?" — 7 shelf doors + add profile   │
│  BOOK DETAIL   coloured cover + course outline (lessons)                 │
│  PLAYER        full-screen video + collapsible course panel + CC/Speed   │
│  LIBRARY / MY SHELF / SEARCH / SETTINGS                                 │
└──────────────────────────────────────────────────────────────────────────┘
┌─ Data pipeline (mockup page 6) ──────────────────────────────────────────┐
│  learning-categories-kids-to-adults.txt                                 │
│        │  tools/generate_shelf_content.py                               │
│        ▼                                                                 │
│  app/src/main/assets/shelf_content.json                                 │
│        AgeShelf → BookPlaylist → ChapterVideo                           │
│        7 shelves · 62 books · 332 chapters · 15 cross · 9 domains       │
│        ▼  ContentRepository (org.json, bundled with the APK)            │
│  UI rows → book detail → player                                         │
└──────────────────────────────────────────────────────────────────────────┘
┌─ Playback (yt-dlp) ──────────────────────────────────────────────────────┐
│  Android TV app ──HTTP──▶ tools/ytdlp-server/server.py ──▶ yt-dlp        │
│  (lesson → course playlist)  (your PC / LAN, :8765)      (YouTube etc.)  │
│       ◀──── direct MP4 stream URL + VTT subtitles ────────              │
│  offline: playback shows the connection error (no demo fallback)         │
└──────────────────────────────────────────────────────────────────────────┘
```

## Content model — text file → app (exact)

`tools/generate_shelf_content.py` parses the source text with no invented
data:

| Text file | App model | Count |
|---|---|---|
| `STAGE n: … (Ages X-Y)` | `AgeShelf` (wooden shelf) | 7 |
| numbered category `n. …` | `BookPlaylist` (book) | 62 |
| bullet `- …` | `ChapterVideo` (chapter/video) | 332 |
| `CROSS-CUTTING CATEGORIES` | quick-reference cards | 15 |
| `TOPICS BY DOMAIN` | domain index rows | 9 |

Category counts per shelf match the mockup's CONTENT MAP exactly
(8 / 11 / 10 / 11 / 8 / 9 / 5). Every chapter keeps the source wording
verbatim and carries the yt-dlp search query used for playback.

```bash
python3 tools/generate_shelf_content.py          # regenerate assets JSON
python3 tools/generate_shelf_content.py --check  # verify against the .txt
```

## Organization — a curriculum per age

Picking an age door opens that stage **every related topic, grouped the way
school is organized** (each group is a rail on HOME / LIBRARY):

| Group | Typical subjects |
|---|---|
| **CORE ACADEMICS** | Mathematics, Science, Language & Literacy, Social Studies, Humanities |
| **STEM & TECHNOLOGY** | Technology, Coding, Computing, Digital Skills |
| **LANGUAGES** | Languages, Language Learning |
| **ARTS & MEDIA** | Arts & Creativity, Media & Design |
| **HEALTH & SPORTS** | Physical Education, Sports, Health & Wellness |
| **BUSINESS & MONEY** | Business, Finance, Career & Entrepreneurship |
| **LIFE & PERSONAL** | Life Skills, Social-Emotional, Enrichment, Parenting |
| **PRACTICAL & LIFE** | catch-all for practical topics |

62 books across the 7 ages map into these groups; the group order is fixed
(curriculum order) and every age renders the same way.

## Courses — every lesson is a playlist

Opening a subject shows its **course outline** (the lessons from the text
file). Playing a lesson does **not** load one video — it loads a **course**:

1. The app asks `GET /api/playlist?query=…&age_min=…&age_max=…`.
2. The resolver age-bands the search (school-level hint), pulls 10 hits and
   **prefers a real YouTube playlist** (a genuine multi-video course, kept in
   order); if none exists it assembles the best course-like videos —
   **songs and music videos are filtered out**.
3. The player plays the course's videos in order (up to 15), resolving each
   video's stream lazily through `/api/resolve` as it is reached.

**Player**: full-screen video with a **collapsible course panel** on the
right (the playlist of videos for the lesson, plus the next lesson and next
books). Collapse it with the **FULLSCREEN** button, the panel's **HIDE**, the
edge handle, or the **MENU** key for true full-screen; controls auto-hide.

`docs/CONTENT_MAP.md` is the generated human-readable dump of everything
the app contains.

## Design system (mockup page 6)

| Token | Value | Where |
|---|---|---|
| Sprouts 2-5 | `#FF6B6B` | spine, tags, doors, covers |
| Explorers 6-11 | `#FFB703` | ″ |
| Makers 12-14 | `#2EC4B6` | ″ |
| Achievers 15-18 | `#4EA8FF` | ″ |
| Launch 19-25 | `#7B61FF` | ″ |
| Grow 26-64 | `#06A77D` | ″ |
| Wisdom 65+ | `#E07A5F` | ″ |
| Library wall | `#101C3D` | window / screen background |
| Paper book | `#FFFDF6` | every card + cover |
| Wood shelf | `#8B5A2B` | plank under every rail |
| Focus ring | `#FFC93C` 3.5dp + 1.12× lift | every focusable |

Typography: title 30sp+, card title 18sp, body 14sp min, never < 12sp.
Safe margin 24dp (48px @1080p xhdpi). Focus is never colour-only —
ring + scale + shadow carry the state, and reduced-motion is respected.
See [`docs/DESIGN_SYSTEM.md`](docs/DESIGN_SYSTEM.md) for the full
screen-by-screen mapping to the mockup.

## D-pad flow (mockup page 6)

```
OK on shelf door -> shelf page (all books in that age)
OK on book       -> book detail + chapter playlist
OK on chapter    -> player (autoplay next chapter like turning a page)
BACK             -> previous shelf / home      MENU -> settings
+                -> toggle My Shelf            long-press OK -> details
```

Kids profiles (2-11) hide teen/adult shelves; search is limited to the
active profile's shelves. Long-press a teen/adult door (15+) to set the
grown-up PIN.

## Build the Android TV app

Requirements: Android Studio (or a JDK 17+ + Android SDK 37).

```bash
./gradlew assembleDebug          # APK: app/build/outputs/apk/debug/
```

Install on a TV / emulator:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The app declares `LEANBACK_LAUNCHER` (appears on the TV home row),
requires no touchscreen, and ships a 320×180 TV banner.

## Run the yt-dlp resolver

The TV asks the resolver for a playable stream per chapter (it never
scrapes YouTube itself). yt-dlp is a Python program — Android apps can't
run Python inside the APK — so resolution happens in this small companion
server. **You normally don't have to start it by hand:**

### Automatic (recommended)

- **Building or Run-ing the app starts it.** `app/build.gradle.kts`
  registers an `ensureResolver` task wired into `assembleDebug` /
  `installDebug` / `assembleRelease`: if port 8765 isn't already up, it
  launches `tools/ytdlp-server/server.py` in the background (output goes
  to `tools/ytdlp-server/data/resolver-auto.log`) and waits until the
  port accepts connections. Never fails the build — prints guidance if
  Python is missing.
- **Windows, one click:** double-click **`start-resolver.bat`** at the
  repo root — it installs yt-dlp, opens firewall port 8765, and starts
  the server. Run it once as `start-resolver.bat --startup` to also add
  it to Windows auto-start; after that it comes up at every sign-in and
  the app is fully hands-off.

### Manual

```bash
python3 -m pip install -r tools/ytdlp-server/requirements.txt
python3 tools/ytdlp-server/server.py --port 8765
```

Then in the app: **Settings → yt-dlp resolver address** can stay blank —
the app **auto-discovers the resolver on the same Wi-Fi** via a UDP
broadcast on port 8765 (the server answers automatically). You can still
enter an explicit address such as `http://<your-computer-ip>:8765` (the
emulator uses `http://10.0.2.2:8765`). **Settings → Test** diagnoses the
connection (server not running vs firewall vs wrong address); with the
field blank it runs discovery and reports the resolver it found.

Requirements on the computer: `requirements.txt` installs
`yt-dlp[default]` (with `yt-dlp-ejs`), and **Node.js or Deno must be on
PATH** so YouTube exposes playable MP4 formats. `start-resolver.bat`
updates the dependencies and warns if no JS runtime is found.

Searches are **age-aware**: the app sends the shelf's age band
(`age_min`/`age_max`), the resolver appends the matching school level
(e.g. *for elementary school kids*), pulls 10 YouTube hits and plays the
most course-like one — **courses, lessons and playlists win; songs and
music videos are filtered out** (falling back only if nothing else exists).

| Endpoint | Purpose |
|---|---|
| `GET /health` | connection test (Settings → Test) |
| `GET /api/resolve?query=…&age_min=…&age_max=…` | age-aware chapter search → MP4 stream + VTT subs (course/playlist preferred, songs filtered) |
| `GET /api/resolve?url=…` | known video URL → stream |
| `GET /api/playlist?query=…&age_min=…&age_max=…` | **one topic → a full course**: prefers a real YouTube playlist, else the best course-like videos (metadata only; streams resolve lazily) |
| `GET /api/search?query=…` | ranked search (debugging) |
| `GET /api/library` | cached `chapterId → videoId` overlay |
| `POST /api/library/build` | pre-resolve every chapter of the library |

The app caches resolved streams for 6 h; with the resolver offline
playback shows the connection error (there is no demo fallback). Tests
(offline, extractor stubbed):

```bash
python3 -m unittest discover -s tools/ytdlp-server -p "test_*.py"
```

## Project layout

```
app/src/main/java/com/example/learnitall/
├── MainActivity.kt            top bar + tab host, MENU → settings
├── app/AppState.kt            process-wide stores (init once)
├── data/                      Models, ContentRepository, Profile/Progress/
│                              Settings/PlaybackCache (SharedPreferences)
├── net/YtDlpClient.kt         HTTP client for the resolver server
├── ui/                        FocusFx, TopBarController, Wall (home/library/
│                              my-shelf), AgePicker, Details, Search, Settings
└── playback/                  PlaybackActivity (MediaPlayer + SurfaceView),
                               SeekBarView, QueueAdapter, VttParser
tools/generate_shelf_content.py   .txt → assets/shelf_content.json
tools/ytdlp-server/               resolver server + unit tests
data/                             canonical source text (input)
docs/                             mockup PDF, page renders, design notes
```

## Verification run in this repo

```text
python3 tools/generate_shelf_content.py --check   → OK (7/62/332/15/9)
XML + resource cross-reference check              → 48 files OK
tree-sitter Kotlin parse (24 files)               → 0 syntax problems
python3 -m unittest discover -s tools/ytdlp-server → 29 tests OK
live server smoke (health/resolve/library/CORS)    → OK
```
