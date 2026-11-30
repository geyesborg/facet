#!/usr/bin/env python3
"""Generate a deterministic, source-linked index of property reads and marker strings.

This is a lexical index, not a Java evaluator. Only the Java system-property
reader APIs below are indexed - the four JDK readers plus the project's own
DebugProps.bool, which reads the same namespace through the shared switch parse;
translation keys and setProperty calls are not knobs.
Simple static String constants are resolved within a file or by an unambiguous class
name. Computed keys/other accessors require reading the source; no defaults are guessed.

The glprobe bundle section at the end is not source-derived: it renders the
bundle -> instrument correspondence declared by the scene catalog
(docs/glprobe-scenes.json, the canonical home of bundle definitions), so the
correspondence is maintained by this same regeneration instead of by hand.
"""
from __future__ import annotations

import argparse
from collections import defaultdict
import json
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "docs/instruments.md"
SCAN_DIRS = (
    "facet-vulkan/src/main", "forge122/src/main", "common/src/main",
    "facet-core/src/main", "facet-core/src/harness",
    "validation/client",
)
STRING = r'"(?:\\.|[^"\\])*"'
LEXICAL = re.compile(STRING + r"|'(?:\\.|[^'\\])*'|//[^\n]*|/\*.*?\*/", re.DOTALL)
KEY = re.compile(r"(?:facet|celeritas)\.[A-Za-z0-9._-]+\Z")
IDENT = r"[A-Za-z_$][A-Za-z0-9_$]*"
CONSTANT = re.compile(
    rf'\b(?:static\s+final|final\s+static)\s+String\s+({IDENT})\s*=\s*({STRING})\s*;'
)
READER = re.compile(
    rf'\b(System\s*\.\s*getProperty|Boolean\s*\.\s*getBoolean|'
    rf'Integer\s*\.\s*getInteger|Long\s*\.\s*getLong|'
    rf'DebugProps\s*\.\s*bool)\s*\(\s*'
    rf'({STRING}|{IDENT}(?:\s*\.\s*{IDENT})*)\s*(?=[,)])'
)
MARKER = re.compile(r"\bFACET_[A-Z][A-Z0-9_]*\b")


def without_comments(text: str) -> str:
    # Keep strings and line offsets intact. A regex removing // alone eats URLs
    # inside string literals, and then silently loses the property reads after it.
    return LEXICAL.sub(
        lambda m: re.sub(r"[^\n]", " ", m.group()) if m.group().startswith("/") else m.group(), text
    )


def java_files():
    return sorted({path for base in SCAN_DIRS for path in (ROOT / base).rglob("*.java")
                   if not {"build", ".gradle", "test"}.intersection(path.relative_to(ROOT).parts)})


def collect(paths=None, root=None):
    root = Path(root) if root is not None else ROOT
    sources = {}
    constants = {}
    qualified = defaultdict(set)
    for path in sorted(map(Path, java_files() if paths is None else paths)):
        code = without_comments(path.read_text(encoding="utf-8"))
        sources[path] = code
        values = {name: literal[1:-1] for name, literal in CONSTANT.findall(code)}
        constants[path] = values
        for name, value in values.items():
            qualified[f"{path.stem}.{name}"].add(value)

    props = defaultdict(list)
    markers = defaultdict(list)
    for path, code in sources.items():
        rel = path.relative_to(root).as_posix()
        # Match readers only outside string/char literals. Keep the original code
        # for the argument parser, but mask literals when locating the API name.
        masked = LEXICAL.sub(lambda m: re.sub(r"[^\n]", " ", m.group()), code)
        for match in READER.finditer(code):
            if not masked[match.start():match.start() + 1].strip():
                continue
            api = re.sub(r"\s", "", match.group(1))
            arg = re.sub(r"\s", "", match.group(2)) if not match.group(2).startswith('"') else match.group(2)
            if arg.startswith('"'):
                name = arg[1:-1]
            elif "." not in arg:
                name = constants[path].get(arg)
            else:
                values = qualified.get(".".join(arg.split(".")[-2:]), set())
                name = next(iter(values)) if len(values) == 1 else None
            if name and KEY.fullmatch(name):
                line = code.count("\n", 0, match.start()) + 1
                props[name].append((rel, line, api))
        for literal in LEXICAL.finditer(code):
            if not literal.group().startswith('"'):
                continue
            line = code.count("\n", 0, literal.start()) + 1
            for marker in MARKER.findall(literal.group()):
                if not marker.endswith("_"):
                    markers[marker].append((rel, line))
    for entries in (*props.values(), *markers.values()):
        entries[:] = sorted(set(entries))
    return props, markers


def group_of(name: str) -> str:
    return ".".join(name.split(".")[:2])


CATALOG = ROOT / "docs/glprobe-scenes.json"


def resolve_bundles(catalog: dict, props, markers) -> list:
    """Resolve the scene catalog's bundle -> instrument correspondence.

    The catalog (docs/glprobe-scenes.json) is canonical for what a bundle
    contains; this index only renders the correspondence so it stays
    mechanically in sync (glprobe evolution stage 3, design section 3.1:
    the bundle -> instrument table lives in docs/instruments.md and is
    maintained by regeneration). An entry that names a collected property
    or marker links to its index locations; an entry that names neither
    (terminal census, harness JSON, VUID collection) is a readout label
    and is listed as-is, never silently dropped.
    """
    resolved = []
    for bundle_id in sorted(catalog.get("bundles", {})):
        bundle = catalog["bundles"][bundle_id]
        entries = []
        for entry in bundle.get("instruments", []):
            if entry in props:
                entries.append((entry, "プロパティ", props[entry]))
            elif entry in markers:
                entries.append((entry, "マーカー", markers[entry]))
            else:
                hit = next((m for m in sorted(markers)
                            if entry.startswith(m + " ")), None)
                if hit is not None:
                    entries.append((entry, "マーカー", markers[hit]))
                else:
                    entries.append((entry, "読み出し", []))
        resolved.append({"id": bundle_id, "version": bundle.get("version"),
                         "entries": entries})
    return resolved


def load_bundles(props, markers, path=None) -> list:
    path = Path(path) if path is not None else CATALOG
    if not path.exists():
        return []
    return resolve_bundles(json.loads(path.read_text(encoding="utf-8")),
                           props, markers)


def location(rel: str, line: int) -> str:
    return f"[{Path(rel).name}:{line}](<../{rel}#L{line}>)"


def render(props, markers, bundles=None) -> str:
    out = [
        "# Facet 計器索引（自動生成）", "",
        "生成: `python3 scripts/instrument-index.py`。手で編集しない。", "",
        f"システムプロパティの読み取りキー **{len(props)} 個**／文字列内マーカー **{len(markers)} 個**。",
        "機能設定・故障注入も含む。すべてが計測用スイッチという意味ではない。", "",
        "名前を検索してリンク先の実装を読む。既定値・有効条件・出力上限は推測で掲載しない。",
        "索引は `System.getProperty` / `Boolean.getBoolean` / `Integer.getInteger` / `Long.getLong` / `DebugProps.bool` の",
        "リテラルまたは単純な static String 定数引数だけを収録する。計算されたキー・別API・テストは対象外。",
        "マーカーは接頭辞つきの文字列も収録するが、ログ出力以外の参照も含む。`--check` は鮮度検査であり網羅性の証明ではない。", "",
        "手順と測定用途は [開発・検証手順](<development.md>)。全文を毎回ロードせず、用途から探す。", "",
        "## 名前空間", "", "| 名前空間 | 読み取りキー数 |", "|---|---|",
    ]
    groups = defaultdict(list)
    for name in props:
        groups[group_of(name)].append(name)
    for group in sorted(groups):
        out.append(f"| [{group}](#group-{group.replace('.', '-')}) | {len(groups[group])} |")
    for group in sorted(groups):
        out.extend(["", f'<a id="group-{group.replace(".", "-")}"></a>', f"## `{group}.*`", "",
                    "| キー | 読み取りAPI | 位置 |", "|---|---|---|"])
        for name in sorted(groups[group]):
            entries = props[name]
            apis = ", ".join(f"`{api}`" for api in sorted({entry[2] for entry in entries}))
            links = ", ".join(location(rel, line) for rel, line, _ in entries)
            out.append(f"| `{name}` | {apis} | {links} |")
    out.extend(["", "## 文字列内マーカー", "", "| マーカー | 位置 |", "|---|---|"])
    for name in sorted(markers):
        links = ", ".join(location(rel, line) for rel, line in markers[name])
        out.append(f"| `{name}` | {links} |")
    if bundles:
        out.extend(["", "## 計器バンドル（glprobe 場面カタログ）", "",
                    "出典は `docs/glprobe-scenes.json` の `bundles`（正本はカタログ側）で、バンドル→計器の対応を再生成で機械的に保つための表。",
                    "プロパティ／マーカーとして解決できた項目は索引内の位置へリンクする。解決できない項目は読み出し名としてそのまま載せる（終端 census・ハーネス JSON・VUID 収集など、ソース計器でない読み出し）。", "",
                    "| バンドル | 版 | 計器・読み出し | 種別 | 位置 |", "|---|---|---|---|---|"])
        for bundle in bundles:
            for entry, kind, entries in bundle["entries"]:
                links = ", ".join(location(rel, line) for rel, line, *_ in entries)
                out.append(f"| `{bundle['id']}` | {bundle['version']} | `{entry}` | {kind} | {links} |")
    return "\n".join(out) + "\n"


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="差分があれば非ゼロ終了")
    args = parser.parse_args()
    props, markers = collect()
    text = render(props, markers, load_bundles(props, markers))
    if args.check:
        current = OUT.read_text(encoding="utf-8") if OUT.exists() else ""
        if current != text:
            print("docs/instruments.md が古い。python3 scripts/instrument-index.py を実行する。", file=sys.stderr)
            old_lines, new_lines = current.splitlines(), text.splitlines()
            for index in range(max(len(old_lines), len(new_lines))):
                old = old_lines[index] if index < len(old_lines) else "<なし>"
                new = new_lines[index] if index < len(new_lines) else "<なし>"
                if old != new:
                    print(f"  最初の差分 {index + 1} 行目:\n    いま: {old[:160]}\n    生成: {new[:160]}", file=sys.stderr)
                    break
            return 1
        print("docs/instruments.md は最新。")
        return 0
    OUT.write_text(text, encoding="utf-8")
    print(f"wrote {OUT.relative_to(ROOT)} ({len(text.encode('utf-8'))} bytes)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
