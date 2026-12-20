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

GET  /api/resolve?query=<search text>
GET  /api/resolve?url=<video url>
     -> { "id", "title", "duration", "url", "subtitles": {lang:[{url,ext}]} }

GET  /api/search?query=<text>&count=5
     -> { "results": [ { "id", "title", "duration" } ] }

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

Then in the TV app: Settings -> yt-dlp resolver address ->
http://<your-computer-ip>:8765   (emulator: http://10.0.2.2:8765)
"""

from __future__ import annotations

import argparse
import json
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
VERSION = "1.0.0"

# Progressive MP4 first (best for android.media.MediaPlayer), then a safe
# fallback to the best single-file stream.
FORMAT_SELECTOR = "b[ext=mp4]/b[height<=720]/b"

# Pause between library-build searches so we stay polite to YouTube.
BUILD_DELAY_SECONDS = 0.6

_CACHE_LOCK = threading.Lock()
_CACHE: dict = {"streams": {}, "library": {}}
_CACHE_DIR: Path | None = None


# ---------------------------------------------------------------------------
# yt-dlp core
# ---------------------------------------------------------------------------

def ydl_options() -> dict:
    return {
        "quiet": True,
        "no_warnings": True,
        "noplaylist": True,
        "format": FORMAT_SELECTOR,
        "skip_download": True,
        "socket_timeout": 20,
    }


def extract_info(spec: str) -> dict:
    """Single seam for tests to stub: spec is a URL or `ytsearch1:query`."""
    if yt_dlp is None:
        raise RuntimeError(
            "yt-dlp is not installed. Run: python3 -m pip install yt-dlp"
        )
    with yt_dlp.YoutubeDL(ydl_options()) as ydl:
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


def resolve(query: str | None = None, url: str | None = None) -> dict | None:
    """Resolve a chapter search query (or a known URL) to a playable stream."""
    if url:
        spec = url
        key = f"url:{url}"
    elif query:
        spec = f"ytsearch1:{query}"
        key = f"query:{query.strip().lower()}"
    else:
        return None

    with _CACHE_LOCK:
        cached = _CACHE["streams"].get(key)
    if cached:
        return cached

    result = flatten(extract_info(spec))
    if result:
        with _CACHE_LOCK:
            _CACHE["streams"][key] = result
            _save_cache()
    return result


def search(query: str, count: int = 5) -> list[dict]:
    info = extract_info(f"ytsearch{count}:{query}")
    if not info:
        return []
    entries = info.get("entries") or [info]
    results = []
    for entry in entries:
        if not entry:
            continue
        results.append(
            {
                "id": entry.get("id"),
                "title": entry.get("title"),
                "duration": entry.get("duration"),
                "channel": entry.get("channel") or entry.get("uploader"),
            }
        )
    return results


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
            result = resolve(query=query)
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
        self.wfile.write(body)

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
                url = (params.get("url") or [""])[0]
                query = (params.get("query") or [""])[0]
                if not url and not query:
                    self._send_json(
                        {"error": "pass ?query=... or ?url=..."}, 400
                    )
                    return
                try:
                    result = resolve(query=query or None, url=url or None)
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
                try:
                    results = search(query, count)
                except Exception as exc:  # noqa: BLE001
                    self._send_json({"error": str(exc)}, 502)
                    return
                self._send_json({"results": results})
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
    print(f"{SERVICE} {VERSION} (yt-dlp {YT_DLP_VERSION})")
    print(f"listening on http://{args.host}:{args.port}")
    print(f"cache dir: {_CACHE_DIR}")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nbye")
    finally:
        server.server_close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
