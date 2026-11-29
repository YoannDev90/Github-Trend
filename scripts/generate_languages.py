#!/usr/bin/env python3
"""Builds data/languages.json: the Octoverse base order plus a monthly GitHub count.

Octoverse ranks languages by monthly contributors once a year and publishes no
API, so its top list is checked in as data/octoverse-baseline.json. The monthly
indicator comes from the GitHub search API, one request per language, which is
what lets the order of everything below the base move as the world moves.

Run from the repository root; CI runs it on a schedule (see
.github/workflows/languages.yml) and commits the result.
"""

from __future__ import annotations

import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
BASELINE = ROOT / "data" / "octoverse-baseline.json"
OUTPUT = ROOT / "data" / "languages.json"

# Languages below the Octoverse base. They only need to be common enough to
# appear in the colours catalogue and in a trending page.
EXTRA_LANGUAGES = [
    "C++", "C", "PHP", "Shell", "Go", "Rust", "Ruby", "Kotlin", "Swift", "Dart",
    "Scala", "R", "Lua", "Haskell", "Elixir", "Zig", "Nim", "Julia", "Perl",
    "Objective-C", "Jupyter Notebook", "HTML", "CSS", "Vue", "Svelte",
    "Solidity", "PowerShell", "Assembly", "MATLAB", "Groovy", "F#", "Erlang",
    "OCaml", "Crystal", "Fortran", "Clojure", "Visual Basic .NET", "Emacs Lisp",
]

API = "https://api.github.com/search/repositories"
# Unauthenticated search allows 10 requests a minute, authenticated 30.
PAUSE_SECONDS = 2.2


def search_count(language: str, token: str | None) -> int:
    query = urllib.parse.urlencode(
        {"q": f'language:"{language}"', "per_page": 1}
    )
    request = urllib.request.Request(
        f"{API}?{query}",
        headers={
            "Accept": "application/vnd.github+json",
            "User-Agent": "Github-Trend-languages/1.0",
            **({"Authorization": f"Bearer {token}"} if token else {}),
        },
    )
    for attempt in range(4):
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                return int(json.load(response)["total_count"])
        except urllib.error.HTTPError as error:
            if error.code in (403, 429) and attempt < 3:
                time.sleep(20 * (attempt + 1))
                continue
            raise
    raise RuntimeError(f"could not count {language}")


def build(base: list[str], counts: dict[str, int]) -> list[dict]:
    """Base languages keep the Octoverse order; the rest follow the count."""
    ordered: list[dict] = []
    for position, language in enumerate(base, start=1):
        ordered.append(
            {
                "language": language,
                "octoverseRank": position,
                "repos": counts.get(language, 0),
            }
        )

    rest = sorted(
        (language for language in counts if language not in base),
        key=lambda language: (-counts[language], language),
    )
    for language in rest:
        ordered.append(
            {"language": language, "octoverseRank": 0, "repos": counts[language]}
        )

    for position, entry in enumerate(ordered, start=1):
        entry["rank"] = position
    return ordered


def main() -> int:
    token = os.environ.get("GITHUB_TOKEN") or None
    baseline = json.loads(BASELINE.read_text())
    base = baseline["languages"]

    wanted: list[str] = []
    for language in base + EXTRA_LANGUAGES:
        if language not in wanted:
            wanted.append(language)

    counts: dict[str, int] = {}
    for index, language in enumerate(wanted, start=1):
        if index > 1:
            time.sleep(PAUSE_SECONDS)
        try:
            counts[language] = search_count(language, token)
        except Exception as error:  # noqa: BLE001 - one language must not sink the run
            print(f"skip {language}: {error}", file=sys.stderr)
        else:
            print(f"{language}: {counts[language]}")

    if len(counts) < len(wanted) // 2:
        print("too many failures, keeping the previous file", file=sys.stderr)
        return 1

    payload = {
        "generatedAt": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "base": {
            "name": "Octoverse",
            "edition": baseline["edition"],
            "measured": baseline["measured"],
            "metric": baseline["metric"],
            "source": baseline["source"],
        },
        "indicator": {
            "name": "GitHub repository count",
            "endpoint": API,
            "measuredAt": datetime.now(timezone.utc).strftime("%Y-%m-%d"),
        },
        "languages": build(base, counts),
    }
    OUTPUT.write_text(json.dumps(payload, indent=2, ensure_ascii=False) + "\n")
    print(f"wrote {OUTPUT.relative_to(ROOT)} with {len(payload['languages'])} languages")
    return 0


if __name__ == "__main__":
    sys.exit(main())
