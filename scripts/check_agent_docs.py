#!/usr/bin/env python3
"""Check maintained entry docs, not historical claims or renderer acceptance.

Catch misspelled executable -D keys, broken local links, and accidental
growth of the repeatedly-read instruction/state documents. Known property
keys are collected by scanning Java string literals directly; there is no
generated instrument index to keep in sync.
"""
from __future__ import annotations

from pathlib import Path
import re
import sys
from urllib.parse import unquote, urlsplit

ROOT = Path(__file__).resolve().parent.parent
MAINTAINED = (
    "AGENTS.md", "README.md", "docs/goal.md", "docs/plan.md",
    "docs/development.md", "docs/verification-traps.md",
    ".agents/skills/facet-verify/SKILL.md",
)
SCAN_DIRS = (
    "facet-vulkan/src/main", "forge122/src/main", "common/src/main",
    "facet-core/src/main", "facet-core/src/harness",
    "validation/client",
)
# Byte budgets prevent returning to megabyte entrypoints; they are not token counts.
BUDGETS = {"AGENTS.md": 10 * 1024, "docs/goal.md": 8 * 1024, "docs/plan.md": 16 * 1024}
FLAG = re.compile(r"-D((?:facet|celeritas)\.[A-Za-z0-9_-]+(?:\.[A-Za-z0-9_-]+)*)(?=[=\s`])")
KEY_LITERAL = re.compile(r'"((?:facet|celeritas)\.[A-Za-z0-9._-]+)"')
LINK = re.compile(r"\[[^\]\n]*\]\((?:<([^>\n]+)>|([^\s)]+))\)")
LIVE_ID = re.compile(r"goal-[0-9a-f]{8}-[0-9a-f-]{27,}")


def known_property_keys(root=ROOT):
    root = Path(root)
    keys = set()
    for base in SCAN_DIRS:
        for path in (root / base).rglob("*.java"):
            if {"build", ".gradle", "test"}.intersection(path.relative_to(root).parts):
                continue
            keys.update(KEY_LITERAL.findall(path.read_text(encoding="utf-8", errors="ignore")))
    return keys


def property_problems(text, keys):
    return [f"unknown executable JVM property: {name}" for name in sorted(set(FLAG.findall(text)) - set(keys))]


def link_problems(path, text):
    problems = []
    for match in LINK.finditer(text):
        target = match.group(1) or match.group(2)
        parts = urlsplit(target)
        if parts.scheme or parts.netloc or not parts.path:
            continue
        resolved = path.parent / unquote(parts.path)
        if not resolved.exists():
            problems.append(f"broken local link: {target}")
    return problems


def check(root=ROOT):
    root = Path(root)
    props = known_property_keys(root)
    problems = []
    for rel in MAINTAINED:
        path = root / rel
        if not path.is_file():
            problems.append(f"{rel}: missing maintained document")
            continue
        text = path.read_text(encoding="utf-8")
        for problem in property_problems(text, props) + link_problems(path, text):
            problems.append(f"{rel}: {problem}")
        if rel in BUDGETS and path.stat().st_size > BUDGETS[rel]:
            problems.append(f"{rel}: {path.stat().st_size} bytes exceeds entrypoint budget {BUDGETS[rel]}")
        if rel == "docs/goal.md":
            if LIVE_ID.search(text):
                problems.append(f"{rel}: session Goal UUID belongs in the goal API, not the product specification")
            if re.search(r"(?m)^## (?:最終指示|聖典)", text):
                problems.append(f"{rel}: archived execution directives leaked into the product goal")
    return problems


def main():
    problems = check()
    for problem in problems:
        print(f"FAIL: {problem}", file=sys.stderr)
    if problems:
        return 1
    print("Agent docs: executable flags, local links and entrypoint budgets OK.")
    print("This does not validate historical assertions, semantics, GPU results or performance.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
