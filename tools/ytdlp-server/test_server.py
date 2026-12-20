#!/usr/bin/env python3
"""
Tests for the WonderShelf yt-dlp resolver server.

The yt-dlp extractor is stubbed (no network), so these run offline and
verify the HTTP contract the Android TV app depends on:

    python3 -m unittest discover -s tools/ytdlp-server -v
"""

from __future__ import annotations

import json
import socket
import sys
import threading
import time
import unittest
import unittest.mock
from http.client import HTTPConnection
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import server  # noqa: E402


FIXTURE = {
    "id": "abc123",
    "title": "Phonics lesson for kids",
    "duration": 312,
    "url": "https://cdn.example/video.mp4?expire=1",
    "subtitles": {
        "en": [
            {"ext": "json", "url": "https://sub.example/en.json"},
            {"ext": "vtt", "url": "https://sub.example/en.vtt"},
        ]
    },
    "webpage_url": "https://www.youtube.com/watch?v=abc123",
}


def watch_url(video_id: str) -> str:
    return f"https://www.youtube.com/watch?v={video_id}"


def flat_entry(video_id: str, title: str, duration: int, **extra) -> dict:
    entry = {
        "_type": "url",
        "id": video_id,
        "title": title,
        "duration": duration,
        "url": watch_url(video_id),
        "webpage_url": watch_url(video_id),
    }
    entry.update(extra)
    return entry


def full_info(entry: dict) -> dict:
    """Full extraction result for a flat search entry."""
    video_id = entry.get("id") or "abc123"
    return {
        "id": video_id,
        "title": entry.get("title"),
        "duration": entry.get("duration"),
        "url": f"https://cdn.example/{video_id}.mp4",
        "subtitles": {},
        "webpage_url": entry.get("webpage_url") or watch_url(video_id),
    }


class ResolveSeam:
    """Replacement for server.extract_info (the single stub seam).

    Flat search calls return the configured flat entries; full extraction
    calls return a playable stream for the matching video id.
    """

    def __init__(self, entries: list[dict] | None = None):
        self.entries = list(entries) if entries is not None else [
            flat_entry("abc123", "Phonics lesson for kids", 312)
        ]
        self.calls: list[tuple[str, bool]] = []
        self.fail_ids: set[str] = set()
        self.empty_search_substrings: set[str] = set()
        self.search_error: Exception | None = None
        self.default = dict(FIXTURE)

    def _all_entries(self, entries=None):
        for entry in entries if entries is not None else self.entries:
            yield entry
            yield from self._all_entries(entry.get("entries") or [])

    def __call__(self, spec: str, flat: bool = False) -> dict:
        self.calls.append((spec, flat))
        if spec.startswith("ytsearch"):
            if self.search_error is not None:
                raise self.search_error
            if any(token in spec for token in self.empty_search_substrings):
                return {"_type": "playlist", "entries": []}
            return {
                "_type": "playlist",
                "entries": [dict(e) for e in self.entries],
            }
        for entry in self._all_entries():
            video_id = entry.get("id")
            if not video_id:
                continue
            if f"v={video_id}" in spec or spec.rstrip("/").endswith(video_id):
                if video_id in self.fail_ids:
                    raise RuntimeError(f"{video_id} unavailable")
                if entry.get("_type") == "playlist":
                    break
                return full_info(entry)
        if "youtu.be/x" in spec:
            return dict(FIXTURE)
        return dict(self.default)

    @property
    def search_calls(self) -> list[str]:
        return [spec for spec, flat in self.calls if flat]

    @property
    def extract_calls(self) -> list[str]:
        return [spec for spec, flat in self.calls if not flat]


class FlattenTests(unittest.TestCase):
    def test_flatten_plain_entry(self):
        out = server.flatten(dict(FIXTURE))
        self.assertEqual(out["id"], "abc123")
        self.assertEqual(out["url"], FIXTURE["url"])
        self.assertEqual(out["subtitles"]["en"][1]["ext"], "vtt")

    def test_flatten_unwraps_search_playlist(self):
        out = server.flatten({"_type": "playlist", "entries": [dict(FIXTURE)]})
        self.assertEqual(out["id"], "abc123")

    def test_flatten_empty_playlist(self):
        self.assertIsNone(server.flatten({"_type": "playlist", "entries": []}))

    def test_flatten_rejects_webpage_url(self):
        info = dict(FIXTURE)
        info["url"] = "https://www.youtube.com/watch?v=abc123"
        info.pop("requested_formats", None)
        self.assertIsNone(server.flatten(info))

    def test_flatten_falls_back_to_requested_formats(self):
        info = dict(FIXTURE)
        info["url"] = "https://www.youtube.com/watch?v=abc123"
        info["requested_formats"] = [{"url": "https://cdn.example/fmt.mp4"}]
        out = server.flatten(info)
        self.assertEqual(out["url"], "https://cdn.example/fmt.mp4")


class OptionsTests(unittest.TestCase):
    def test_ydl_options_prefer_progressive_https_mp4(self):
        opts = server.ydl_options()
        self.assertIn("node", opts["js_runtimes"])
        self.assertIn("deno", opts["js_runtimes"])
        self.assertTrue(opts["format"].startswith("b[protocol=https][ext=mp4]"))
        self.assertEqual(opts["playlistend"], 1)

    def test_flat_options_skip_format_and_enable_flat(self):
        opts = server.ydl_options(flat=True)
        self.assertTrue(opts["extract_flat"])
        self.assertIsNone(opts["format"])
        self.assertNotIn("playlistend", opts)


class DiscoveryTests(unittest.TestCase):
    def test_responder_answers_discovery_probe(self):
        # Pick a free UDP port, then start the responder on it.
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as probe:
            probe.bind(("127.0.0.1", 0))
            port = probe.getsockname()[1]
        responder = server.start_discovery_responder(port)
        self.assertIsNotNone(responder)
        try:
            with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as client:
                client.settimeout(2)
                client.sendto(server.DISCOVERY_MAGIC, ("127.0.0.1", port))
                data, _ = client.recvfrom(512)
                payload = json.loads(data)
                self.assertEqual(payload["service"], "wondershelf-ytdlp")
                self.assertEqual(payload["port"], port)
        finally:
            responder.close()

    def test_responder_ignores_other_datagrams(self):
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as probe:
            probe.bind(("127.0.0.1", 0))
            port = probe.getsockname()[1]
        responder = server.start_discovery_responder(port)
        self.assertIsNotNone(responder)
        try:
            with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as client:
                client.settimeout(0.3)
                client.sendto(b"not-a-probe", ("127.0.0.1", port))
                with self.assertRaises(socket.timeout):
                    client.recvfrom(512)
        finally:
            responder.close()


class ResolveTests(unittest.TestCase):
    def setUp(self):
        self.original = server.extract_info
        self.seam = ResolveSeam()
        server.extract_info = self.seam
        server._CACHE["streams"].clear()
        server._CACHE["library"].clear()

    def tearDown(self):
        server.extract_info = self.original

    def _with_entries(self, entries):
        self.seam = ResolveSeam(entries)
        server.extract_info = self.seam

    @staticmethod
    def _video(video_id, title, duration):
        return flat_entry(video_id, title, duration)

    def test_resolve_by_query_uses_flat_search_then_extracts(self):
        out = server.resolve(query="Algebra basics lesson")
        self.assertEqual(out["id"], "abc123")
        self.assertEqual(self.seam.search_calls, ["ytsearch10:Algebra basics lesson"])
        self.assertEqual(self.seam.extract_calls, [watch_url("abc123")])

    def test_resolve_age_hint_appended(self):
        server.resolve(
            query="vocabulary building lesson", age_min=6, age_max=11
        )
        self.assertIn(
            "ytsearch10:vocabulary building lesson for elementary school kids",
            self.seam.search_calls,
        )

    def test_level_hints_by_age_band(self):
        self.assertEqual(server.level_hint(2, 5), "for preschool kids")
        self.assertEqual(server.level_hint(6, 11), "for elementary school kids")
        self.assertEqual(server.level_hint(12, 14), "for middle school students")
        self.assertEqual(server.level_hint(15, 18), "for high school students")
        self.assertEqual(server.level_hint(19, 25), "for college students")
        self.assertEqual(server.level_hint(26, 64), "for adult learners")
        self.assertEqual(server.level_hint(65, 120), "for seniors")
        self.assertEqual(server.level_hint(None, None), "")

    def test_search_variants_handle_punctuation_and_age_hint(self):
        variants = server._search_variants(
            "Languages Language certification exams (DELE, DELF, HSK, etc.) lesson",
            15,
            18,
        )
        self.assertEqual(
            variants,
            [
                "Languages Language certification exams (DELE, DELF, HSK, etc.) lesson for high school students",
                "Languages Language certification exams DELE DELF HSK etc lesson for high school students",
                "Languages Language certification exams (DELE, DELF, HSK, etc.) lesson",
                "Languages Language certification exams DELE DELF HSK etc lesson",
            ],
        )

    def test_resolve_retries_simplified_query_when_search_empty(self):
        # YouTube returns zero hits for the punctuated query + age hint.
        self.seam.empty_search_substrings.add("(")
        out = server.resolve(
            query="Languages Language certification exams (DELE, DELF, HSK, etc.) lesson",
            age_min=15,
            age_max=18,
        )
        self.assertEqual(out["id"], "abc123")
        self.assertEqual(len(self.seam.search_calls), 2)
        self.assertIn("(", self.seam.search_calls[0])
        self.assertNotIn("(", self.seam.search_calls[1])
        self.assertEqual(self.seam.extract_calls, [watch_url("abc123")])

    def test_resolve_raises_when_every_search_errors(self):
        self.seam.search_error = RuntimeError("network down")
        with self.assertRaises(RuntimeError):
            server.resolve(query="algebra lesson", age_min=12, age_max=14)
        self.assertEqual(len(self.seam.search_calls), 2)  # hint + plain query

    def test_resolve_prefers_lesson_over_song(self):
        song = self._video("song1", "ABC Phonics Song", 180)
        lesson = self._video("lesson1", "Phonics lesson for beginners", 620)
        self._with_entries([song, lesson])
        out = server.resolve(query="phonics lesson")
        self.assertEqual(out["id"], "lesson1")
        self.assertEqual(self.seam.extract_calls, [watch_url("lesson1")])

    def test_resolve_prefers_playlist_over_single_video(self):
        plain = self._video("vid1", "Quick clip", 90)
        playlist = {
            "_type": "playlist",
            "id": "PL1",
            "title": "Complete math course for kids",
            "url": "https://www.youtube.com/playlist?list=PL1",
            "entries": [self._video("pl-first", "First lesson", 620)],
        }
        self._with_entries([plain, playlist])
        out = server.resolve(query="math for kids", age_min=6, age_max=11)
        self.assertEqual(out["id"], "pl-first")

    def test_resolve_falls_back_to_next_candidate(self):
        first = self._video("bad1", "Broken lesson for beginners", 620)
        second = self._video("good2", "Working lesson for beginners", 620)
        self._with_entries([first, second])
        self.seam.fail_ids.add("bad1")
        out = server.resolve(query="lesson fallback")
        self.assertEqual(out["id"], "good2")
        self.assertEqual(
            self.seam.extract_calls,
            [watch_url("bad1"), watch_url("good2")],
        )

    def test_resolve_music_only_falls_back(self):
        # Every hit looks like music: still return one so playback works.
        songs = [
            self._video("s1", "Counting Song", 170),
            self._video("s2", "Alphabet Song lyrics", 200),
        ]
        self._with_entries(songs)
        out = server.resolve(query="alphabet lesson")
        self.assertEqual(out["id"], "s1")

    def test_resolve_music_kept_out_when_alternatives_exist(self):
        songs_and_more = [
            self._video("s1", "Number Song", 150),
            self._video("t1", "Numbers tutorial for kids", 480),
            self._video("s2", "Numbers music video", 210),
        ]
        self._with_entries(songs_and_more)
        out = server.resolve(query="numbers lesson", age_min=6, age_max=11)
        self.assertEqual(out["id"], "t1")

    def test_resolve_by_url(self):
        out = server.resolve(url="https://youtu.be/abc123")
        self.assertEqual(out["id"], "abc123")
        self.assertEqual(self.seam.calls, [("https://youtu.be/abc123", False)])

    def test_resolve_caches(self):
        server.resolve(query="same query")
        server.resolve(query="same query")
        self.assertEqual(len(self.seam.calls), 2)  # flat search + one extract

    def test_resolve_refreshes_expired_cache(self):
        stale = dict(FIXTURE)
        stale["url"] = "https://cdn.example/video.mp4?expire=1"
        key = "query:same query"
        server._CACHE["streams"][key] = stale
        out = server.resolve(query="same query")
        self.assertEqual(out["id"], "abc123")
        self.assertEqual(len(self.seam.calls), 2)

    def test_resolve_refresh_bypasses_cache(self):
        server.resolve(query="same query")
        server.resolve(query="same query", refresh=True)
        self.assertEqual(len(self.seam.calls), 4)

    def test_resolve_requires_input(self):
        self.assertIsNone(server.resolve())

    def test_build_library_resolves_and_skips_known(self):
        chapters = [
            {"id": "c1", "query": "lesson one"},
            {"id": "c2", "query": "lesson two"},
        ]
        with unittest.mock.patch("server.BUILD_DELAY_SECONDS", 0):
            outcome = server.build_library(chapters)
        self.assertEqual(outcome, {"resolved": 2, "failed": 0})
        library = server._CACHE["library"]
        self.assertEqual(library["c1"], "abc123")
        self.assertEqual(library["c2"], "abc123")
        # second run: both known -> no extra extraction calls
        before = len(self.seam.calls)
        with unittest.mock.patch("server.BUILD_DELAY_SECONDS", 0):
            server.build_library(chapters)
        self.assertEqual(len(self.seam.calls), before)

    def test_build_library_counts_failures(self):
        with unittest.mock.patch("server.BUILD_DELAY_SECONDS", 0):
            outcome = server.build_library([{"id": "", "query": ""}])
        self.assertEqual(outcome["failed"], 1)


class PlaylistTests(unittest.TestCase):
    """One topic -> a full course (playlist preferred, course fallback)."""

    def setUp(self):
        self.original = server.extract_listing
        self.specs: list[str] = []
        server._CACHE["streams"].clear()
        server._CACHE["library"].clear()

    def tearDown(self):
        server.extract_listing = self.original

    def _with(self, payload):
        def seam(spec):
            self.specs.append(spec)
            return payload

        server.extract_listing = seam

    def test_playlist_prefers_real_playlist(self):
        self._with(
            {
                "_type": "playlist",
                "entries": [
                    {"id": "vid-a", "title": "Random clip", "duration": 60, "url": "vid-a"},
                    {
                        "_type": "playlist",
                        "id": "PL1",
                        "title": "Complete math course",
                        "url": "PL1",
                        "entries": [
                            {"id": "m1", "title": "Math lesson 1", "duration": 600, "url": "m1"},
                            {"id": "m2", "title": "Math lesson 2", "duration": 540, "url": "m2"},
                        ],
                    },
                ],
            }
        )
        out = server.playlist("math for kids", age_min=6, age_max=11, count=10)
        self.assertEqual(out["source"], "playlist")
        self.assertEqual(out["title"], "Complete math course")
        self.assertEqual([v["id"] for v in out["videos"]], ["m1", "m2"])
        self.assertTrue(
            out["videos"][0]["webpageUrl"].startswith("https://www.youtube.com/watch?v=")
        )
        # age-aware search text
        self.assertIn("ytsearch10:math for kids for elementary school kids", self.specs)

    def test_playlist_falls_back_to_course_videos(self):
        self._with(
            {
                "_type": "playlist",
                "entries": [
                    {"id": "song1", "title": "Counting Song", "duration": 150, "url": "song1"},
                    {"id": "les1", "title": "Counting lesson for kids", "duration": 700, "url": "les1"},
                    {"id": "les2", "title": "Numbers class tutorial", "duration": 500, "url": "les2"},
                ],
            }
        )
        out = server.playlist("counting lesson", age_min=2, age_max=5, count=5)
        self.assertEqual(out["source"], "course")
        ids = [v["id"] for v in out["videos"]]
        self.assertNotIn("song1", ids)  # songs filtered out
        self.assertEqual(ids[0], "les1")  # highest course score first
        self.assertEqual(out["ageHint"], "for preschool kids")

    def test_playlist_music_only_still_returns(self):
        self._with(
            {
                "_type": "playlist",
                "entries": [
                    {"id": "s1", "title": "Alphabet Song", "duration": 170, "url": "s1"},
                    {"id": "s2", "title": "ABC music video", "duration": 200, "url": "s2"},
                ],
            }
        )
        out = server.playlist("alphabet lesson")
        self.assertEqual(out["count"], 2)  # nothing else to offer — still play
        self.assertEqual(out["videos"][0]["id"], "s1")

    def test_playlist_caches(self):
        self._with(
            {"_type": "playlist", "entries": [{"id": "x", "title": "t", "duration": 10, "url": "x"}]}
        )
        server.playlist("same topic")
        server.playlist("same topic")
        self.assertEqual(len(self.specs), 1)


class HttpTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.original_extract = server.extract_info
        cls.original_listing = server.extract_listing
        server.extract_info = ResolveSeam()
        server.extract_listing = ResolveSeam()
        server._CACHE["streams"].clear()
        server._CACHE["library"].clear()
        cls.httpd = server.ThreadingHTTPServer(("127.0.0.1", 0), server.Handler)
        cls.port = cls.httpd.server_address[1]
        cls.thread = threading.Thread(target=cls.httpd.serve_forever, daemon=True)
        cls.thread.start()

    @classmethod
    def tearDownClass(cls):
        cls.httpd.shutdown()
        cls.httpd.server_close()
        server.extract_info = cls.original_extract
        server.extract_listing = cls.original_listing

    def request(self, method, path, body=None):
        conn = HTTPConnection("127.0.0.1", self.port, timeout=10)
        headers = {"Content-Type": "application/json"} if body else {}
        conn.request(method, path, body=json.dumps(body) if body else None, headers=headers)
        response = conn.getresponse()
        payload = json.loads(response.read().decode("utf-8"))
        cors = response.getheader("Access-Control-Allow-Origin")
        conn.close()
        return response.status, payload, cors

    def test_health(self):
        status, payload, cors = self.request("GET", "/health")
        self.assertEqual(status, 200)
        self.assertEqual(payload["service"], "wondershelf-ytdlp")
        self.assertEqual(cors, "*")

    def test_resolve_query(self):
        status, payload, _ = self.request("GET", "/api/resolve?query=letters%20song")
        self.assertEqual(status, 200)
        self.assertEqual(payload["id"], "abc123")
        self.assertTrue(payload["url"].startswith("https://"))

    def test_resolve_url(self):
        status, payload, _ = self.request("GET", "/api/resolve?url=https%3A%2F%2Fyoutu.be%2Fx")
        self.assertEqual(status, 200)
        self.assertEqual(payload["id"], "abc123")

    def test_resolve_null_url_falls_back_to_query(self):
        status, payload, _ = self.request(
            "GET", "/api/resolve?url=null&query=letters%20lesson"
        )
        self.assertEqual(status, 200)
        self.assertEqual(payload["id"], "abc123")

    def test_resolve_requires_param(self):
        status, payload, _ = self.request("GET", "/api/resolve")
        self.assertEqual(status, 400)
        self.assertIn("error", payload)

    def test_search(self):
        status, payload, _ = self.request("GET", "/api/search?query=counting&count=3")
        self.assertEqual(status, 200)
        self.assertEqual(len(payload["results"]), 1)
        self.assertEqual(payload["results"][0]["id"], "abc123")

    def test_playlist_endpoint(self):
        status, payload, cors = self.request(
            "GET", "/api/playlist?query=math%20lesson&age_min=6&age_max=11"
        )
        self.assertEqual(status, 200)
        self.assertEqual(payload["count"], 1)
        self.assertTrue(payload["videos"][0]["webpageUrl"].startswith("https://"))
        self.assertEqual(payload["source"], "course")
        self.assertEqual(cors, "*")

    def test_playlist_requires_query(self):
        status, payload, _ = self.request("GET", "/api/playlist")
        self.assertEqual(status, 400)
        self.assertIn("error", payload)

    def test_library_roundtrip(self):
        status, _, _ = self.request(
            "POST",
            "/api/library/build",
            {"chapters": [{"id": "http-c1", "query": "some lesson"}]},
        )
        self.assertEqual(status, 200)
        status, payload, _ = self.request("GET", "/api/library")
        self.assertEqual(status, 200)
        self.assertEqual(payload["chapters"]["http-c1"], "abc123")

    def test_library_build_validation(self):
        status, payload, _ = self.request("POST", "/api/library/build", {"chapters": []})
        self.assertEqual(status, 400)
        self.assertIn("error", payload)

    def test_unknown_route(self):
        status, payload, _ = self.request("GET", "/nope")
        self.assertEqual(status, 404)
        self.assertIn("error", payload)


if __name__ == "__main__":
    unittest.main(verbosity=2)
