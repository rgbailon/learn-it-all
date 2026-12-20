#!/usr/bin/env python3
"""
WonderShelf yt-dlp resolver
===========================

Companion server for the WonderShelf Android TV app. The TV never scrapes
YouTube itself — it asks this server, which runs yt-dlp on your computer /
LAN and hands back a direct, playable stream URL (plus optional VTT
subtitles) that the TV's MediaPlayer can play.

Endpoints
---------
GET  /health
     -> { "service": "wondershelf-ytdlp", "version": "...", "yt_dlp": "..." }

GET  /api/resolve?query=<search text>&age_min=6&age_max=11
GET  /api/resolve?url=<video url>
     -> { "id", "title", "duration", "url", "subtitles": {lang:[{url,ext}]} }
     Query searches are age-aware (optional age_min/age_max add a school-
     level hint) and pick the most course/lesson/playlist-like result —
     songs and music videos are filtered out.

GET  /api/search?query=<text>&count=5&age_min=&age_max=
     -> { "results": [ { "id", "title", "duration" } ] }

GET  /api/playlist?query=<topic>&age_min=&age_max=&count=10
     -> { "title", "source": "playlist"|"course", "count", "ageHint",
          "videos": [ { "id", "title", "duration", "webpageUrl" } ] }
     Turns one topic into a full course: prefers a real YouTube playlist,
     otherwise assembles the best course-like videos. Metadata only — the
     player resolves each video's stream lazily via /api/resolve.

GET  /api/library
     -> { "chapters": { "<chapterId>": "<videoId>", ... } }

POST /api/library/build
     body: { "chapters": [ {"id": "...", "query": "..."} ], "force": false }
     -> { "resolved": n, "failed": m }   (resolves each chapter search,
        rate-limited, and caches chapterId -> videoId)

Run
---
    python3 -m pip install -r requirements.txt
    python3 server.py --port 8765

requirements.txt installs yt-dlp[default] (with yt-dlp-ejs). A JavaScript
runtime (Node.js or Deno) must be on PATH so YouTube exposes MP4 formats.
The server also answers UDP discovery broadcasts on the same port, so the
app on the same Wi-Fi finds it automatically. Manual override in the app:
Settings -> yt-dlp resolver address -> http://<your-computer-ip>:8765
(emulator: http://10.0.2.2:8765)
"""

from __future__ import annotations

import argparse
import json
import re
import socket
import sys
import threading
import time
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

try:
    import yt_dlp
    from yt_dlp.version import __version__ as YT_DLP_VERSION
except ImportError:  # pragma: no cover - exercised only without dependency
    yt_dlp = None
    YT_DLP_VERSION = None

SERVICE = "wondershelf-ytdlp"
VERSION = "1.3.0"
DISCOVERY_MAGIC = b"WONDERSHELF_DISCOVER"

# Progressive HTTPS MP4 first (best for android.media.MediaPlayer), then a
# safe fallback to lower-bandwidth or HLS streams.
FORMAT_SELECTOR = (
    "b[protocol=https][ext=mp4]/"
    "b[protocol=http][ext=mp4]/"
    "b[protocol^=http][height<=720]/"
    "b[height<=720]/"
    "b"
)

# How many raw YouTube hits to pull per query before scoring them.
SEARCH_POOL = 10

# How many ranked candidates to try extracting before giving up.
MAX_RESOLVE_CANDIDATES = 4

# Cached stream URLs expire (YouTube links carry an `expire` timestamp).
STREAM_EXPIRY_MARGIN_SECONDS = 300

# Songs / music videos must never surface: the TV plays courses, lessons
# and playlists. ("music lesson" titles survive — only actual music-video
# and song markers disqualify an entry.)
MUSIC_RE = re.compile(
    r"(official\s+(music\s+)?video|music\s+video|\blyrics?\b|full\s+album|"
    r"\bkaraoke\b|\bremix\b|sing[-\s]along|\bsongs?\b|lullaby|"
    r"\binstrumental\b|\bconcert\b)",
    re.IGNORECASE,
)

# Positive signals of real learning content (course / lesson / series).
EDU_RE = re.compile(
    r"\b(course|lesson|tutorial|class|lecture|chapter|module|unit|series|"
    r"how[-\s]to|guide|beginner|homeschool|grade|kindergarten|preschool|"
    r"learn|learning|educat(?:ion|ional)|study|training|workshop|"
    r"curriculum|practice|explained|introduction|basics|"
    r"step[-\s]by[-\s]step)\b",
    re.IGNORECASE,
)

# Pause between library-build searches so we stay polite to YouTube.
BUILD_DELAY_SECONDS = 0.6

_CACHE_LOCK = threading.Lock()
_CACHE: dict = {"streams": {}, "library": {}}
_CACHE_DIR: Path | None = None


# ---------------------------------------------------------------------------
# yt-dlp core
# ---------------------------------------------------------------------------

def ydl_options(flat: bool = False) -> dict:
    opts = {
        "quiet": True,
        "no_warnings": True,
        "noplaylist": True,
        "skip_download": True,
        "socket_timeout": 20,
        # YouTube needs a JavaScript runtime to expose playable MP4 formats.
        # yt-dlp tries each configured runtime and uses the first available.
        "js_runtimes": {"deno": {}, "node": {}, "bun": {}},
    }
    if flat:
        # Search only: fetch titles/metadata quickly without resolving each
        # of the 10 search hits (which used to take 45-70s per chapter).
        opts["extract_flat"] = True
        opts["format"] = None
    else:
        opts["format"] = FORMAT_SELECTOR
        # A playlist URL resolves to its first playable video.
        opts["playlistend"] = 1
    return opts


def extract_info(spec: str, flat: bool = False) -> dict:
    """Single seam for tests to stub: spec is a URL or `ytsearchN:query`."""
    if yt_dlp is None:
        raise RuntimeError(
            "yt-dlp is not installed. Run: python3 -m pip install yt-dlp"
        )
    with yt_dlp.YoutubeDL(ydl_options(flat=flat)) as ydl:
        return ydl.extract_info(spec, download=False)


def _is_webpage_url(url: str | None) -> bool:
    """True when yt-dlp handed back a watch-page URL instead of a stream."""
    if not url or "://" not in url:
        return True
    host = urllib.parse.urlparse(url).netloc.lower()
    return any(
        domain in host
        for domain in ("youtube.com", "youtu.be", "youtube-nocookie.com")
    )


def flatten(info: dict) -> dict | None:
    """Unwrap search-playlist results and keep only what the TV needs."""
    if not info:
        return None
    if info.get("_type") == "playlist":
        entries = info.get("entries") or []
        if not entries:
            return None
        info = entries[0]

    stream_url = info.get("url")
    if _is_webpage_url(stream_url):
        # A format was not selected (or a webpage extractor ran): prefer the
        # first explicitly requested format, else give up.
        requested = info.get("requested_formats") or []
        stream_url = requested[0].get("url") if requested else None
    if _is_webpage_url(stream_url):
        return None

    return {
        "id": info.get("id"),
        "title": info.get("title"),
        "duration": info.get("duration"),
        "url": stream_url,
        "subtitles": info.get("subtitles") or {},
        "webpage_url": info.get("webpage_url"),
    }


def _coerce_age(value) -> int | None:
    try:
        return int(value)
    except (TypeError, ValueError):
        return None


def level_hint(age_min: int | None, age_max: int | None) -> str:
    """Age band -> school-level hint appended to the YouTube search."""
    if age_min is None and age_max is None:
        return ""
    lo = age_min if age_min is not None else age_max
    hi = age_max if age_max is not None else age_min
    if hi <= 5:
        return "for preschool kids"
    if lo <= 11:
        return "for elementary school kids"
    if lo <= 14:
        return "for middle school students"
    if lo <= 18:
        return "for high school students"
    if lo <= 25:
        return "for college students"
    if lo >= 65:
        return "for seniors"
    return "for adult learners"


def _search_text(query: str, age_min: int | None, age_max: int | None) -> str:
    hint = level_hint(age_min, age_max)
    return f"{query} {hint}".strip() if hint else query


def _simplify_query(query: str) -> str:
    """Drop punctuation (parentheses, commas, periods) that can make
    YouTube's search return zero hits."""
    simplified = re.sub(r"[^\w\s&+/-]", " ", query)
    return " ".join(simplified.split())


def _search_variants(
    query: str, age_min: int | None, age_max: int | None
) -> list[str]:
    """Search texts to try in order: exact + age hint, simplified + hint,
    then the same without the age hint. YouTube occasionally returns zero
    hits for long punctuated queries with a school-level hint."""
    base = " ".join(query.split())
    simplified = _simplify_query(base)
    hint = level_hint(age_min, age_max)
    variants: list[str] = []

    def add(text: str) -> None:
        text = " ".join(text.split())
        if text and text not in variants:
            variants.append(text)

    if hint:
        add(f"{base} {hint}")
        if simplified != base:
            add(f"{simplified} {hint}")
    add(base)
    if simplified != base:
        add(simplified)
    return variants


def score_entry(entry: dict) -> float | None:
    """Rank one search hit; None = music (excluded unless nothing else exists)."""
    text = (
        f"{entry.get('title') or ''} "
        f"{entry.get('channel') or entry.get('uploader') or ''}"
    )
    if MUSIC_RE.search(text):
        return None
    score = 0.0
    if entry.get("_type") == "playlist":
        score += 6.0  # a playlist head = a full course / series
    if EDU_RE.search(text):
        score += 4.0
    duration = entry.get("duration") or 0
    if duration >= 600:
        score += 3.0  # full lessons and course segments
    elif duration >= 300:
        score += 2.0
    elif duration >= 180:
        score += 1.0
    elif 0 < duration < 120:
        score -= 2.0  # clips and song-length snippets
    return score


def rank_entries(entries: list) -> list[dict]:
    """Course-like entries best first; music entries last (fallback only).

    Music is never chosen while any non-music result can play; if every hit
    looks like music we still return one so playback never dead-ends.
    """
    clean: list[tuple[float, dict]] = []
    music: list[dict] = []
    for entry in entries or []:
        if not entry:
            continue
        score = score_entry(entry)
        if score is None:
            music.append(entry)
        else:
            clean.append((score, entry))
    clean.sort(key=lambda pair: pair[0], reverse=True)
    return [entry for _, entry in clean] + music


def _stream_expired(result: dict) -> bool:
    """True when a cached googlevideo URL is (nearly) expired."""
    url = result.get("url") or ""
    match = re.search(r"(?:[?&/])expire(?:=|/)(\d+)", url)
    if not match:
        return False
    try:
        expires_at = int(match.group(1))
    except ValueError:
        return False
    return expires_at <= time.time() + STREAM_EXPIRY_MARGIN_SECONDS


def _entry_spec(entry: dict) -> str | None:
    """Watch/playlist URL to fully extract for a ranked search hit."""
    if not entry:
        return None
    if entry.get("_type") == "playlist":
        nested = entry.get("entries") or []
        if nested:
            return _entry_spec(nested[0])
    for key in ("webpage_url", "url"):
        value = entry.get(key)
        if value and "://" in value:
            return value
    video_id = entry.get("id")
    if video_id:
        return f"https://www.youtube.com/watch?v={video_id}"
    return None


def resolve(
    query: str | None = None,
    url: str | None = None,
    age_min: int | None = None,
    age_max: int | None = None,
    refresh: bool = False,
) -> dict | None:
    """Resolve a chapter search query (or a known URL) to a playable stream.

    Query mode first runs a fast flat ytsearch to rank candidates, then fully
    extracts only the best candidate (falling back to the next best on error).
    """
    search_text = ""
    if url:
        key = f"url:{url}"
    elif query:
        search_text = _search_text(query, age_min, age_max)
        key = f"query:{search_text.strip().lower()}"
    else:
        return None

    if not refresh:
        with _CACHE_LOCK:
            cached = _CACHE["streams"].get(key)
        if cached and not _stream_expired(cached):
            return cached

    result = None
    if url:
        info = extract_info(url)
        result = flatten(info)
    else:
        candidates: list[str] = []
        seen_specs: set[str] = set()
        last_error: Exception | None = None
        search_ok = False
        for variant in _search_variants(query, age_min, age_max):
            try:
                info = extract_info(
                    f"ytsearch{SEARCH_POOL}:{variant}", flat=True
                )
            except Exception as exc:  # noqa: BLE001 - try a simpler query
                last_error = exc
                continue
            search_ok = True
            for candidate in rank_entries((info or {}).get("entries") or []):
                candidate_spec = _entry_spec(candidate)
                if not candidate_spec or candidate_spec in seen_specs:
                    continue
                seen_specs.add(candidate_spec)
                candidates.append(candidate_spec)
                if len(candidates) >= MAX_RESOLVE_CANDIDATES:
                    break
            if candidates:
                break
        if not candidates and not search_ok and last_error is not None:
            raise last_error
        # Best course-like candidate first; keep trying lower-ranked ones
        # until one yields a playable stream (music is ranked last).
        for candidate_spec in candidates:
            try:
                full = extract_info(candidate_spec)
            except Exception:  # noqa: BLE001 - try the next ranked hit
                continue
            result = flatten(full)
            if result is not None:
                break
    if result:
        with _CACHE_LOCK:
            _CACHE["streams"][key] = result
            _save_cache()
    return result


def search(
    query: str,
    count: int = 5,
    age_min: int | None = None,
    age_max: int | None = None,
) -> list[dict]:
    search_text = _search_text(query, age_min, age_max)
    info = extract_info(
        f"ytsearch{max(count * 3, SEARCH_POOL)}:{search_text}", flat=True
    )
    if not info:
        return []
    entries = [e for e in (info.get("entries") or [info]) if e]
    ordered = rank_entries(entries)
    non_music = [e for e in ordered if score_entry(e) is not None]
    pool = non_music or ordered
    results = []
    for entry in pool[:count]:
        results.append(
            {
                "id": entry.get("id"),
                "title": entry.get("title"),
                "duration": entry.get("duration"),
                "channel": entry.get("channel") or entry.get("uploader"),
            }
        )
    return results


def playlist_options() -> dict:
    """Fast flat listing options: metadata only, no per-video extraction."""
    opts = ydl_options()
    opts.update(
        {
            "extract_flat": "in_playlist",
            "playlist_items": "1-30",
            "noplaylist": False,
        }
    )
    return opts


def extract_listing(spec: str) -> dict:
    """Second seam for tests: flat course/playlists metadata (fast)."""
    if yt_dlp is None:  # pragma: no cover - exercised only without dependency
        raise RuntimeError(
            "yt-dlp is not installed. Run: python3 -m pip install yt-dlp"
        )
    with yt_dlp.YoutubeDL(playlist_options()) as ydl:
        return ydl.extract_info(spec, download=False)


def _playlist_items(head: dict) -> list:
    """Flat search hits may not expand a playlist — fetch its items."""
    page = head.get("webpage_url")
    if not page:
        raw = str(head.get("url") or "")
        if raw.startswith("http"):
            page = raw
        elif raw:
            page = f"https://www.youtube.com/playlist?list={raw}"
    if not page:
        return []
    try:
        info = extract_listing(page)
    except Exception:  # noqa: BLE001 - a broken playlist just loses preference
        return []
    return [x for x in ((info or {}).get("entries") or []) if x]


def playlist(
    query: str,
    age_min: int | None = None,
    age_max: int | None = None,
    count: int = 10,
) -> dict | None:
    """Turn one topic into a full course.

    Prefers a real YouTube playlist (a genuine multi-video course, kept in
    order); otherwise assembles the most course-like standalone videos.
    Returns metadata only — each video's stream is resolved lazily by
    /api/resolve when the player reaches it.
    """
    search_text = _search_text(query, age_min, age_max)
    key = f"playlist:{search_text.strip().lower()}|{count}"
    with _CACHE_LOCK:
        cached = _CACHE["streams"].get(key)
    if cached:
        return cached

    info = extract_listing(f"ytsearch{SEARCH_POOL}:{search_text}")
    entries = [e for e in ((info or {}).get("entries") or []) if e]

    def meta(entry: dict) -> dict:
        vid = entry.get("id")
        page = entry.get("webpage_url")
        if not page:
            raw = str(entry.get("url") or "")
            page = raw if raw.startswith("http") else None
        if not page and vid:
            page = f"https://www.youtube.com/watch?v={vid}"
        return {
            "id": vid,
            "title": entry.get("title"),
            "duration": entry.get("duration"),
            "webpageUrl": page,
        }

    ranked = rank_entries(entries)
    title: str | None = None
    source = "course"
    videos: list[dict] = []

    # 1) A real playlist = a full course series (best-scored one first).
    for entry in ranked:
        if entry.get("_type") != "playlist":
            continue
        items = [x for x in (entry.get("entries") or []) if x] or _playlist_items(entry)
        if items:
            videos = [meta(x) for x in items[:count]]
            title = entry.get("title")
            source = "playlist"
            break

    # 2) Otherwise assemble the most course-like standalone videos.
    if not videos:
        candidates = [e for e in ranked if score_entry(e) is not None] or ranked
        videos = [meta(e) for e in candidates[:count] if e.get("id")]
        source = "course"

    if not videos:
        return None

    result = {
        "title": title or query,
        "source": source,
        "count": len(videos),
        "ageHint": level_hint(age_min, age_max),
        "videos": videos,
    }
    with _CACHE_LOCK:
        _CACHE["streams"][key] = result
        _save_cache()
    return result


def build_library(chapters: list[dict], force: bool = False) -> dict:
    """Resolve [{id, query}] to chapterId -> videoId, with a polite delay."""
    resolved = 0
    failed = 0
    for chapter in chapters:
        chapter_id = str(chapter.get("id", ""))
        query = chapter.get("query") or ""
        if not chapter_id or not query:
            failed += 1
            continue
        with _CACHE_LOCK:
            known = _CACHE["library"].get(chapter_id)
        if known and not force:
            resolved += 1
            continue
        try:
            result = resolve(
                query=query,
                age_min=_coerce_age(chapter.get("age_min")),
                age_max=_coerce_age(chapter.get("age_max")),
            )
        except Exception as exc:  # noqa: BLE001 - report and continue
            print(f"[library] FAIL {chapter_id}: {exc}", file=sys.stderr)
            result = None
        if result and result.get("id"):
            with _CACHE_LOCK:
                _CACHE["library"][chapter_id] = result["id"]
                _save_cache()
            resolved += 1
        else:
            failed += 1
        time.sleep(BUILD_DELAY_SECONDS)
    return {"resolved": resolved, "failed": failed}


# ---------------------------------------------------------------------------
# Cache persistence
# ---------------------------------------------------------------------------

def _load_cache() -> None:
    if _CACHE_DIR is None:
        return
    for name in ("streams", "library"):
        path = _CACHE_DIR / f"{name}.json"
        if path.exists():
            try:
                _CACHE[name] = json.loads(path.read_text(encoding="utf-8"))
            except (OSError, json.JSONDecodeError):
                _CACHE[name] = {}


def _save_cache() -> None:
    if _CACHE_DIR is None:
        return
    try:
        _CACHE_DIR.mkdir(parents=True, exist_ok=True)
        (_CACHE_DIR / "streams.json").write_text(
            json.dumps(_CACHE["streams"], indent=2), encoding="utf-8"
        )
        (_CACHE_DIR / "library.json").write_text(
            json.dumps(_CACHE["library"], indent=2), encoding="utf-8"
        )
    except OSError as exc:  # pragma: no cover
        print(f"[cache] write failed: {exc}", file=sys.stderr)


# ---------------------------------------------------------------------------
# HTTP layer
# ---------------------------------------------------------------------------

class Handler(BaseHTTPRequestHandler):
    server_version = SERVICE + "/" + VERSION

    def _send_json(self, payload: dict, status: int = 200) -> None:
        body = json.dumps(payload).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        self.send_header("Access-Control-Allow-Headers", "Content-Type")
        self.end_headers()
        try:
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError):
            # Client gave up / disconnected — nothing else to do.
            pass

    def do_OPTIONS(self) -> None:  # CORS preflight
        self._send_json({"ok": True})

    def do_GET(self) -> None:
        parsed = urllib.parse.urlparse(self.path)
        params = urllib.parse.parse_qs(parsed.query)
        route = parsed.path.rstrip("/") or "/"

        try:
            if route in ("/", "/health"):
                self._send_json(
                    {
                        "service": SERVICE,
                        "version": VERSION,
                        "yt_dlp": YT_DLP_VERSION,
                    }
                )
                return

            if route == "/api/resolve":
                url = (params.get("url") or [""])[0].strip()
                query = (params.get("query") or [""])[0].strip()
                if url.lower() in ("null", "undefined"):
                    url = ""
                age_min = _coerce_age((params.get("age_min") or [""])[0])
                age_max = _coerce_age((params.get("age_max") or [""])[0])
                refresh = (params.get("refresh") or [""])[0].lower() in (
                    "1",
                    "true",
                    "yes",
                )
                if not url and not query:
                    self._send_json(
                        {"error": "pass ?query=... or ?url=..."}, 400
                    )
                    return
                try:
                    result = resolve(
                        query=query or None,
                        url=url or None,
                        age_min=age_min,
                        age_max=age_max,
                        refresh=refresh,
                    )
                except Exception as exc:  # noqa: BLE001
                    self._send_json({"error": str(exc)}, 502)
                    return
                if result is None:
                    self._send_json({"error": "no stream found"}, 404)
                else:
                    self._send_json(result)
                return

            if route == "/api/search":
                query = (params.get("query") or [""])[0]
                if not query:
                    self._send_json({"error": "pass ?query=..."}, 400)
                    return
                count = min(int((params.get("count") or ["5"])[0]), 20)
                age_min = _coerce_age((params.get("age_min") or [""])[0])
                age_max = _coerce_age((params.get("age_max") or [""])[0])
                try:
                    results = search(query, count, age_min, age_max)
                except Exception as exc:  # noqa: BLE001
                    self._send_json({"error": str(exc)}, 502)
                    return
                self._send_json({"results": results})
                return

            if route == "/api/playlist":
                query = (params.get("query") or [""])[0]
                if not query:
                    self._send_json({"error": "pass ?query=..."}, 400)
                    return
                age_min = _coerce_age((params.get("age_min") or [""])[0])
                age_max = _coerce_age((params.get("age_max") or [""])[0])
                try:
                    count = min(max(int((params.get("count") or ["10"])[0]), 1), 30)
                except ValueError:
                    count = 10
                try:
                    result = playlist(query, age_min, age_max, count)
                except Exception as exc:  # noqa: BLE001
                    self._send_json({"error": str(exc)}, 502)
                    return
                if result is None:
                    self._send_json({"error": "no course found"}, 404)
                else:
                    self._send_json(result)
                return

            if route == "/api/library":
                with _CACHE_LOCK:
                    library = dict(_CACHE["library"])
                self._send_json({"chapters": library})
                return

            self._send_json({"error": "not found"}, 404)
        except Exception as exc:  # noqa: BLE001
            self._send_json({"error": str(exc)}, 500)

    def do_POST(self) -> None:
        parsed = urllib.parse.urlparse(self.path)
        route = parsed.path.rstrip("/")
        length = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(length) if length else b"{}"
        try:
            body = json.loads(raw or b"{}")
        except json.JSONDecodeError:
            self._send_json({"error": "invalid JSON"}, 400)
            return

        if route == "/api/library/build":
            chapters = body.get("chapters") or []
            if not isinstance(chapters, list) or not chapters:
                self._send_json(
                    {"error": "body must contain a 'chapters' array"}, 400
                )
                return
            try:
                outcome = build_library(
                    chapters, force=bool(body.get("force", False))
                )
            except Exception as exc:  # noqa: BLE001
                self._send_json({"error": str(exc)}, 502)
                return
            self._send_json(outcome)
            return

        self._send_json({"error": "not found"}, 404)

    def log_message(self, fmt: str, *args) -> None:  # quieter default logging
        sys.stderr.write("[http] " + (fmt % args) + "\n")


# ---------------------------------------------------------------------------
# LAN discovery: the app broadcasts on UDP 8765 and we answer with our port,
# so it can find the resolver on Wi-Fi without typing a LAN IP.
# ---------------------------------------------------------------------------

def start_discovery_responder(port: int) -> socket.socket | None:
    """Listen for UDP discovery probes on [port]; returns the socket or None."""
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    try:
        sock.bind(("", port))
    except OSError as exc:
        print(f"[discovery] UDP {port} unavailable: {exc}", file=sys.stderr)
        sock.close()
        return None
    sock.settimeout(1.0)
    payload = json.dumps(
        {"service": SERVICE, "version": VERSION, "port": port}
    ).encode("utf-8")

    def serve() -> None:
        while True:
            try:
                data, addr = sock.recvfrom(512)
            except socket.timeout:
                continue
            except OSError:
                break
            if data.strip() != DISCOVERY_MAGIC:
                continue
            try:
                sock.sendto(payload, addr)
            except OSError:
                pass

    threading.Thread(target=serve, name="discovery", daemon=True).start()
    return sock


# ---------------------------------------------------------------------------
# Entry point
# ---------------------------------------------------------------------------

def main(argv: list[str] | None = None) -> int:
    global _CACHE_DIR
    parser = argparse.ArgumentParser(description="WonderShelf yt-dlp resolver")
    parser.add_argument("--host", default="0.0.0.0")
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument(
        "--cache-dir",
        default=str(Path(__file__).resolve().parent / "data"),
        help="where resolved streams / library json are cached",
    )
    args = parser.parse_args(argv)

    if yt_dlp is None:
        print(
            "ERROR: yt-dlp is not installed.\n"
            "  python3 -m pip install -r requirements.txt",
            file=sys.stderr,
        )
        return 2

    _CACHE_DIR = Path(args.cache_dir)
    _load_cache()

    server = ThreadingHTTPServer((args.host, args.port), Handler)
    discovery = start_discovery_responder(args.port)
    print(f"{SERVICE} {VERSION} (yt-dlp {YT_DLP_VERSION})")
    print(f"listening on http://{args.host}:{args.port}")
    if discovery is not None:
        print(f"LAN discovery: UDP {args.port}")
    print(f"cache dir: {_CACHE_DIR}")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nbye")
    finally:
        if discovery is not None:
            discovery.close()
        server.server_close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
