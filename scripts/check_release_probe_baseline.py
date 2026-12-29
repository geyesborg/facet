#!/usr/bin/env python3
"""Release-jar probe scan: zero *Probe* classes outside a shrinking baseline (#2525 unit 1).

The diag source set / diag jar migration (#2525) moves probe code out of the
release jar family by family. This scan is the contract each move is measured
against: it lists the top-level *Probe* classes in a built release jar and
compares them with the checked-in baseline allowlist
(scripts/release_probe_baseline.txt).

Both directions fail:
- a probe class in the jar but not in the baseline is new probe code shipping
  in release, which is exactly what the migration exists to stop;
- a baseline entry absent from the jar is stale: the baseline only shrinks,
  and the shrink must be recorded in the same change that moves a family out,
  not left as a silent allowance for the class to come back.

Inner and anonymous classes (Foo$Bar, Foo$1) fold to their top-level class,
so a baselined probe needs one line and moving a probe out cannot leave an
inner class behind unnoticed. The match is the case-sensitive substring
"Probe" in the simple class name, the *Probe* glob as written in the ruling.

Usage: check_release_probe_baseline.py <release.jar> [--baseline <file>]
Exit 0 when the jar matches the baseline exactly, 1 otherwise.
"""

import argparse
from pathlib import Path
import sys
import zipfile

DEFAULT_BASELINE = Path(__file__).resolve().parent / "release_probe_baseline.txt"


def top_level_probe_classes(entry_names):
    """Top-level fully-qualified names of *Probe* classes among jar entries."""
    probes = set()
    for name in entry_names:
        if not name.endswith(".class") or name.endswith("/"):
            continue
        class_name = name[: -len(".class")].replace("/", ".")
        top_level = class_name.split("$", 1)[0]
        simple = top_level.rsplit(".", 1)[-1]
        if "Probe" in simple:
            probes.add(top_level)
    return probes


def read_baseline(text):
    """Parse the baseline allowlist; returns (entries, errors)."""
    entries = []
    errors = []
    for number, raw in enumerate(text.splitlines(), start=1):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if line in entries:
            errors.append(f"baseline line {number}: duplicate entry {line}")
        entries.append(line)
    if entries != sorted(entries):
        errors.append("baseline entries are not sorted; keep the list sorted so diffs stay reviewable")
    return entries, errors


def scan_errors(entry_names, baseline_entries):
    """Compare jar entries against the baseline; returns a list of errors."""
    errors = []
    if not any(name.endswith(".class") for name in entry_names):
        errors.append("jar contains no .class entries; refusing to pass an empty or wrong artifact")
        return errors
    found = top_level_probe_classes(entry_names)
    baseline = set(baseline_entries)
    for name in sorted(found - baseline):
        errors.append(f"probe class in release jar but not in baseline: {name}")
    for name in sorted(baseline - found):
        errors.append(f"stale baseline entry, class no longer in release jar (shrink the baseline): {name}")
    return errors


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("jar", help="built release jar to scan")
    parser.add_argument("--baseline", default=str(DEFAULT_BASELINE),
                        help="baseline allowlist file (default: scripts/release_probe_baseline.txt)")
    args = parser.parse_args(argv)

    baseline_path = Path(args.baseline)
    try:
        entries, errors = read_baseline(baseline_path.read_text(encoding="utf-8"))
    except OSError as exc:
        print(f"cannot read baseline {baseline_path}: {exc}", file=sys.stderr)
        return 1
    try:
        with zipfile.ZipFile(args.jar) as jar:
            names = jar.namelist()
    except (OSError, zipfile.BadZipFile) as exc:
        print(f"cannot read jar {args.jar}: {exc}", file=sys.stderr)
        return 1

    errors += scan_errors(names, entries)
    if errors:
        for error in errors:
            print(error, file=sys.stderr)
        return 1
    print(f"release probe baseline OK: {len(entries)} baselined *Probe* classes, no others in {args.jar}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
