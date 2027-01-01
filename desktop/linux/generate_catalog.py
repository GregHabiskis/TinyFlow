#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Regenerate the Linux catalog from the checked-out TinyFlow Android sources."""

import argparse
import json
from pathlib import Path
import re


HERE = Path(__file__).resolve().parent
MODEL = r'ModelFile\("([a-z0-9_.-]+)",\s*(\d+),\s*"([0-9a-f]{64})"\)'


def build_catalog(android_root):
    sources = android_root / "app/src/main/java/org/tinyflow"
    models = (sources / "Models.kt").read_text(encoding="utf-8")
    languages = (sources / "Language.kt").read_text(encoding="utf-8")
    revision = re.search(r'\bREV = "([0-9a-f]{40})"', models).group(1)
    base = re.search(
        r'URL\("(https://[^"$]+)/\$REV/models/\$\{part\.name\}\.gz"\)', models
    ).group(1)
    files = {}

    def add_file(name, size, digest):
        if name in files:
            raise ValueError(f"Duplicate Android model file: {name}")
        files[name] = {"bytes": int(size), "sha256": digest}
        return name

    shared = {
        kind: add_file(*re.search(rf"\bval {kind} = {MODEL}", models).groups())
        for kind in ("vad", "para")
    }
    packs = {}
    block = languages.split("private val packs = mapOf(", 1)[1].split("\n)", 1)[0]
    for line in filter(str.strip, block.splitlines()):
        pack, *spec = re.fullmatch(rf'\s*"([^"]+)" to {MODEL},?', line).groups()
        if pack in packs:
            raise ValueError(f"Duplicate Android pack: {pack}")
        packs[pack] = add_file(*spec)

    entries = {}
    block = languages.split("pack: String) {", 1)[1].split(";", 1)[0]
    for line in filter(str.strip, block.splitlines()):
        code, label, pack = re.fullmatch(
            r'\s*[A-Z0-9_]+\("([^"]+)", "([^"]+)", "([^"]+)"\),?', line
        ).groups()
        if code in entries:
            raise ValueError(f"Duplicate Android language: {code}")
        entries[code] = {"label": label, "model": packs[pack]}
    if not entries or set(packs.values()) != {entry["model"] for entry in entries.values()}:
        raise ValueError("Android language and pack tables disagree")

    return {
        "revision": revision,
        "base_url": f"{base}/{revision}/models/",
        "shared": shared,
        "files": files,
        "languages": entries,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--android-root", type=Path, default=HERE.parents[1])
    parser.add_argument("--output", type=Path, default=HERE / "catalog.json")
    parser.add_argument("--check", action="store_true", help="fail if the catalog differs")
    args = parser.parse_args()
    rendered = json.dumps(build_catalog(args.android_root), ensure_ascii=False, indent=2) + "\n"
    if args.check:
        if args.output.read_bytes() != rendered.encode("utf-8"):
            parser.exit(1, f"{args.output} differs from the Android model catalog\n")
    else:
        args.output.write_bytes(rendered.encode("utf-8"))


if __name__ == "__main__":
    main()
