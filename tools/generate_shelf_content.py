#!/usr/bin/env python3
"""
WonderShelf - Learn It All TV
=============================

Generates ``app/src/main/assets/shelf_content.json`` from the source of truth

    data/learning-categories-kids-to-adults.txt

Data model (exactly as specified by the mockup, page 6):

    AgeShelf -> BookPlaylist -> ChapterVideo

Mapping rules (1:1 with the text file, nothing invented):

  * Every ``STAGE n: ... (Ages X-Y)``  -> one AgeShelf  (a wooden shelf).
  * Every numbered category ``n. ...``  -> one BookPlaylist  (a book on it).
  * Every bullet ``- ...``              -> one ChapterVideo  (a chapter/video).
  * The ``CROSS-CUTTING CATEGORIES``    -> a cross-cutting index (all ages).
  * The ``TOPICS BY DOMAIN`` index      -> a quick-reference domain index.

Shelf names / colours / profile letters come from the design system on
mockup page 6 (AGE COLOURS + TOKENS) and the age picker on page 3.

Usage:
    python3 tools/generate_shelf_content.py
    python3 tools/generate_shelf_content.py --check   # verify only
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE_TXT = ROOT / "data" / "learning-categories-kids-to-adults.txt"
OUT_JSON = ROOT / "app" / "src" / "main" / "assets" / "shelf_content.json"
OUT_MAP = ROOT / "docs" / "CONTENT_MAP.md"

# ---------------------------------------------------------------------------
# Design system (mockup page 6: AGE COLOURS + TOKENS / CONTENT MAP)
# ---------------------------------------------------------------------------
SHELF_META = [
    # stage, shelfId, profile letter, shelf name, tagline, colour, subtitle
    (1, "s1", "S", "SPROUTS",   "ABC & Play",       "#FF6B6B",
     "ABC, counting, feelings & sing-along play"),
    (2, "s2", "E", "EXPLORERS", "School Adventures", "#FFB703",
     "School subjects as adventure storybooks"),
    (3, "s3", "M", "MAKERS",    "Create & Code",    "#2EC4B6",
     "Create, code, film and think bigger"),
    (4, "s4", "A", "ACHIEVERS", "Exam & Future",    "#4EA8FF",
     "Exams, career, money and life after school"),
    (5, "s5", "L", "LAUNCH",    "Career & Money",   "#7B61FF",
     "Career, money and grown-up skills"),
    (6, "s6", "G", "GROW",      "Work & Life",      "#06A77D",
     "Work, family and lifelong learning"),
    (7, "s7", "W", "WISDOM",    "Joy & Memory",     "#E07A5F",
     "Joy, memory and gentle learning"),
]

# Expected category counts per stage (mockup page 6 CONTENT MAP, verified
# against the text file).
EXPECTED_COUNTS = {1: 8, 2: 11, 3: 10, 4: 11, 5: 8, 6: 9, 7: 5}

# Presentation order of the categories on each stage sheet of
# docs/learning-pathways-flowchart.pdf — visual reading order (left column
# top-to-bottom, then the right column), verified page by page against the
# rendered PDF. The wording and counts stay exactly as in the text file;
# only the order in which a stage lists its categories differs.
CHART_ORDER: dict[int, list[str]] = {
    1: [
        "Language & Literacy",
        "Motor Skills & Physical Development",
        "Social & Emotional Learning (Early)",
        "Languages (Early Exposure)",
        "Math & Logic (Early)",
        "Science & Nature (Early)",
        "Arts & Creativity (Early)",
        "Life Skills (Early)",
    ],
    2: [
        "Language & Literacy",
        "Science",
        "Arts & Creativity",
        "Languages",
        "Social-Emotional & Character",
        "Special Interest / Enrichment",
        "Mathematics",
        "Social Studies / Humanities",
        "Technology & Digital Skills",
        "Physical Education & Sports",
        "Life Skills (Kids)",
    ],
    3: [
        "Language & Literature",
        "Science",
        "Technology & Coding",
        "Languages",
        "Social-Emotional & Leadership",
        "Mathematics",
        "Humanities",
        "Arts & Media",
        "Sports & Health",
        "Life & Future Skills",
    ],
    4: [
        "Language & Communication",
        "Science",
        "Technology & Computing",
        "Sports, Health & Wellness",
        "Career & College Preparation",
        "Mathematics",
        "Humanities & Social Sciences",
        "Business & Entrepreneurship",
        "Arts, Media & Design",
        "Languages",
        "Life Skills (Teens)",
    ],
    5: [
        "Higher Education & Academic Learning",
        "Technology & Digital Skills",
        "Languages & Communication",
        "Creative & Practical Skills",
        "Career & Professional Skills",
        "Business, Money & Entrepreneurship",
        "Health, Fitness & Wellness",
        "Life Skills (Adults)",
    ],
    6: [
        "Career Advancement & Professional Development",
        "Technology",
        "Family & Parenting",
        "Language Learning (Adults)",
        "Practical Adult Life Skills",
        "Business & Finance",
        "Health & Personal Development",
        "Creative, Cultural & Hobby Learning",
        "Civic & Community Skills",
    ],
    7: [
        "Health & Wellness",
        "Mental & Social Learning",
        "Technology for Seniors",
        "Practical & Financial",
        "Creative & Cultural",
    ],
}

STOPWORDS = {"the", "and", "of", "a", "an", "to", "for", "in", "on", "at"}

# ---------------------------------------------------------------------------
# Parsing
# ---------------------------------------------------------------------------

STAGE_RE = re.compile(r"^STAGE\s+(\d+):\s*(.+?)\s*\(Ages\s+(.+?)\)\s*$")
CATEGORY_RE = re.compile(r"^(\d+)\.\s+(.+)$")
BULLET_RE = re.compile(r"^\s*-\s*(.+)$")


def parse_source(text: str) -> dict:
    """Parse the text file into stages / categories / skills + reference indexes."""
    lines = text.splitlines()

    stages: dict[int, dict] = {}
    current_stage: int | None = None
    current_category: dict | None = None
    mode = "stages"          # stages | cross | domains | done
    cross_cutting: list[dict] = []
    domains: list[dict] = []
    current_domain: dict | None = None

    def close_category() -> None:
        nonlocal current_category
        if current_stage is not None and current_category is not None:
            stages[current_stage]["categories"].append(current_category)
        current_category = None

    for raw in lines:
        line = raw.rstrip()
        stripped = line.strip()

        # Section banners -------------------------------------------------
        if stripped.startswith("=" * 10):
            continue
        if stripped.startswith("CROSS-CUTTING CATEGORIES"):
            close_category()
            current_stage, mode = None, "cross"
            continue
        if stripped.startswith("TOPICS BY DOMAIN"):
            close_category()
            current_stage, mode = None, "domains"
            continue
        if stripped.startswith("STAGE ") and (m := STAGE_RE.match(stripped)):
            close_category()
            stage_no = int(m.group(1))
            current_stage = stage_no
            mode = "stages"
            stages[stage_no] = {
                "stage": stage_no,
                "title": m.group(2).strip(),
                "age_label": m.group(3).strip(),
                "categories": [],
            }
            continue

        if mode == "stages":
            if current_stage is None:
                continue
            if m := CATEGORY_RE.match(stripped):
                close_category()
                current_category = {
                    "number": int(m.group(1)),
                    "title": m.group(2).strip(),
                    "skills": [],
                }
                continue
            if m := BULLET_RE.match(line):
                skill = m.group(1).strip()
                # Strip the stray "-81 " counter artefact (dash glued to digits)
                # while leaving normal "- 81 ..." style bullets untouched.
                if re.match(r"^\s*-\d", line):
                    skill = re.sub(r"^\d+\s+", "", skill)
                if current_category is not None:
                    current_category["skills"].append(skill)
                continue

        elif mode == "cross":
            if m := CATEGORY_RE.match(stripped):
                cross_cutting.append({
                    "number": int(m.group(1)),
                    "title": m.group(2).strip(),
                })
            # single-line note ("These apply at every stage...") is skipped
            continue

        elif mode == "domains":
            if stripped in ("---------------------------------------------------------------------",
                            "End of file. Generated as a general learning categories list.",
                            "No personal data included."):
                mode = "done"
                continue
            if m := BULLET_RE.match(line):
                if current_domain is not None:
                    current_domain["topics"].append(m.group(1).strip())
                continue
            # Indented continuation line of a wrapped topic list
            if line.startswith(" ") and stripped:
                if current_domain is not None and current_domain["topics"]:
                    current_domain["topics"][-1] += " " + stripped
                continue
            # Flush-left non-bullet line = a domain heading, e.g. "ACADEMIC"
            if stripped:
                current_domain = {"name": stripped, "topics": []}
                domains.append(current_domain)
            continue

    # Domains store one wrapped comma-separated bullet each; split it into the
    # individual topics exactly as listed in the source file.
    for d in domains:
        if len(d["topics"]) == 1:
            d["topics"] = [t.strip() for t in d["topics"][0].split(",") if t.strip()]

    close_category()

    return {
        "stages": [stages[i] for i in sorted(stages)],
        "cross_cutting": cross_cutting,
        "domains": domains,
    }


# ---------------------------------------------------------------------------
# Enrichment (deterministic, derived only from the parsed text)
# ---------------------------------------------------------------------------

def chapter_minutes(skill: str) -> int:
    """Deterministic per-video length: 4-9 min, scales with skill text length."""
    return max(4, min(9, 4 + len(skill) // 20))


def decor_letters(title: str) -> str:
    """Big cover letters: initials of up to 3 significant words, or the first
    three letters of the title when the title has fewer than three words."""
    words = [w for w in re.split(r"[^A-Za-z0-9]+", title) if w and w.lower() not in STOPWORDS]
    if len(words) >= 3:
        return " ".join(w[0].upper() for w in words[:3])
    letters = re.sub(r"[^A-Za-z0-9]", "", title).upper()[:3]
    return " ".join(letters)


def trim(text: str, limit: int = 32) -> str:
    return text if len(text) <= limit else text[: limit - 1].rstrip() + "\u2026"


def to_chart_order(stage_no: int, categories: list[dict]) -> list[dict]:
    """Sort a stage's categories into the flowchart's stage-sheet order.

    Titles unknown to ``CHART_ORDER`` keep their relative order at the end so
    a source-file addition can never crash the generator; ``verify()`` reports
    any such drift as an error.
    """
    chart = CHART_ORDER.get(stage_no, [])
    position = {title: i for i, title in enumerate(chart)}
    return sorted(categories, key=lambda c: position.get(c["title"], len(chart)))


def build_shelf(stage: dict, meta: tuple) -> dict:
    stage_no, shelf_id, letter, shelf_name, tagline, colour, subtitle = meta
    books = []
    for cat in to_chart_order(stage_no, stage["categories"]):
        skills = cat["skills"]
        minutes = [chapter_minutes(s) for s in skills]
        chapters = [
            {
                "id": f"{shelf_id}-b{cat['number']}-c{i + 1}",
                "number": i + 1,
                "title": skill,
                "minutes": minutes[i],
                # yt-dlp search query used by the companion resolver server
                "query": f"{cat['title']} {skill} lesson",
                "youtubeUrl": None,
                "videoId": None,
            }
            for i, skill in enumerate(skills)
        ]
        description = ". ".join(skills[:2]) + ("." if skills else "")
        books.append({
            "id": f"{shelf_id}-b{cat['number']}",
            "number": cat["number"],
            "title": cat["title"],
            "skill": trim(skills[0]) if skills else "",
            "description": description,
            "skills": skills[:3],
            "decor": decor_letters(cat["title"]),
            "videoCount": len(chapters),
            "minutesTotal": sum(minutes),
            "minutesMin": min(minutes) if minutes else 4,
            "minutesMax": max(minutes) if minutes else 9,
            "languages": ["EN", "ES"],
            "chapters": chapters,
        })
    return {
        "id": shelf_id,
        "stage": stage_no,
        "title": stage["title"],
        "ageLabel": stage["age_label"],
        "ageMin": int(re.match(r"\d+", stage["age_label"]).group()),
        # "65+" means open-ended; store a high cap so profile matching works.
        "ageMax": (120 if stage["age_label"].endswith("+")
                   else int(re.findall(r"\d+", stage["age_label"])[-1])),
        "color": colour,
        "subtitle": subtitle,
        "profile": {"letter": letter, "name": shelf_name, "tagline": tagline},
        "categoryCount": len(books),
        "books": books,
    }


def build(parsed: dict) -> dict:
    by_stage = {s["stage"]: s for s in parsed["stages"]}
    shelves = [build_shelf(by_stage[meta[0]], meta) for meta in SHELF_META]
    return {
        "version": 1,
        "source": "data/learning-categories-kids-to-adults.txt",
        "model": "AgeShelf -> BookPlaylist -> ChapterVideo",
        "shelves": shelves,
        "crossCutting": parsed["cross_cutting"],
        "domains": parsed["domains"],
    }


def verify(doc: dict) -> list[str]:
    """Accuracy checks against the source text + mockup content map."""
    errors: list[str] = []
    if len(doc["shelves"]) != 7:
        errors.append(f"expected 7 shelves, got {len(doc['shelves'])}")
    for shelf, expected in zip(doc["shelves"], [EXPECTED_COUNTS[i] for i in range(1, 8)]):
        if shelf["categoryCount"] != expected:
            errors.append(
                f"stage {shelf['stage']}: expected {expected} categories, "
                f"got {shelf['categoryCount']}"
            )
        chart = CHART_ORDER.get(shelf["stage"], [])
        titles = [b["title"] for b in shelf["books"]]
        if titles != chart:
            errors.append(
                f"stage {shelf['stage']}: category order does not match the "
                f"learning-pathways flowchart"
            )
        if len(chart) != expected:
            errors.append(
                f"CHART_ORDER stage {shelf['stage']}: expected {expected} titles, "
                f"got {len(chart)}"
            )
        for book in shelf["books"]:
            if book["videoCount"] < 1:
                errors.append(f"book {book['id']} has no chapters")
            if book["minutesTotal"] != sum(c["minutes"] for c in book["chapters"]):
                errors.append(f"book {book['id']} total minutes mismatch")
    if len(doc["crossCutting"]) != 15:
        errors.append(f"expected 15 cross-cutting categories, got {len(doc['crossCutting'])}")
    if len(doc["domains"]) != 9:
        errors.append(f"expected 9 domains, got {len(doc['domains'])}")
    return errors


def write_content_map(doc: dict, path: Path) -> None:
    lines = [
        "# WonderShelf Content Map",
        "",
        "Generated from `data/learning-categories-kids-to-adults.txt` by",
        "`tools/generate_shelf_content.py`. Verified against the mockup",
        "(page 6, CONTENT MAP).",
        "",
        "| Stage | Shelf | Ages | Books (=categories) | Chapters (=skills) | Colour |",
        "|---|---|---|---|---|---|",
    ]
    for s in doc["shelves"]:
        chapters = sum(b["videoCount"] for b in s["books"])
        lines.append(
            f"| {s['stage']} | {s['profile']['name']} | {s['ageLabel']} | "
            f"{s['categoryCount']} | {chapters} | `{s['color']}` |"
        )
    lines += ["", "## Books per shelf", ""]
    for s in doc["shelves"]:
        lines.append(f"### {s['profile']['name']} ({s['ageLabel']}) — {s['subtitle']}")
        lines.append("")
        for b in s["books"]:
            lines.append(
                f"- **{b['title']}** — {b['videoCount']} chapters, "
                f"{b['minutesTotal']} min  "
                f"`{b['id']}`"
            )
            for c in b["chapters"]:
                lines.append(f"  - {c['number']}. {c['title']} ({c['minutes']} min)")
        lines.append("")
    lines += ["## Cross-cutting categories (all ages)", ""]
    lines += [f"{c['number']}. {c['title']}" for c in doc["crossCutting"]]
    lines += ["", "## Topics by domain (quick reference index)", ""]
    for d in doc["domains"]:
        lines.append(f"- **{d['name']}**: {', '.join(d['topics'])}")
    lines.append("")
    path.write_text("\n".join(lines), encoding="utf-8")


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--check", action="store_true",
                    help="only verify the existing JSON against the text file")
    args = ap.parse_args()

    parsed = parse_source(SOURCE_TXT.read_text(encoding="utf-8"))
    doc = build(parsed)
    errors = verify(doc)

    if args.check:
        if not OUT_JSON.exists():
            print("FAIL: shelf_content.json missing (run without --check)", file=sys.stderr)
            return 1
        on_disk = json.loads(OUT_JSON.read_text(encoding="utf-8"))
        if on_disk != doc:
            errors.append("shelf_content.json is out of date with the generator")
    else:
        OUT_JSON.parent.mkdir(parents=True, exist_ok=True)
        OUT_JSON.write_text(json.dumps(doc, indent=2, ensure_ascii=False) + "\n",
                            encoding="utf-8")
        OUT_MAP.parent.mkdir(parents=True, exist_ok=True)
        write_content_map(doc, OUT_MAP)

    total_books = sum(s["categoryCount"] for s in doc["shelves"])
    total_chapters = sum(b["videoCount"] for s in doc["shelves"] for b in s["books"])
    print(f"shelves={len(doc['shelves'])} books={total_books} "
          f"chapters={total_chapters} cross={len(doc['crossCutting'])} "
          f"domains={len(doc['domains'])}")

    if errors:
        for e in errors:
            print(f"FAIL: {e}", file=sys.stderr)
        return 1
    print("OK: content matches learning-categories-kids-to-adults.txt")
    return 0


if __name__ == "__main__":
    sys.exit(main())
