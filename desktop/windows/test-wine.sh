#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Run after build.sh, with a dedicated Wine prefix and a raw English PCM file.
set -euo pipefail
cd "$(dirname "$0")"
: "${WINEPREFIX:?Set WINEPREFIX to a disposable Wine prefix}"
fixture=$(realpath "${1:?Expected a 16 kHz mono s16le English fixture}")
test -s "$fixture"
test -x target/linker/ld
mkdir -p target/test/models
cp target/bundle/* target/test/models/
cargo rustc --tests --release --locked --target x86_64-pc-windows-gnu \
    --message-format=json -- -C "link-arg=-B$PWD/target/linker/" >target/test/build.json
exe=$(python3 -c 'import json,sys; print(next(o["executable"] for o in map(json.loads,sys.stdin) if o.get("executable")))' <target/test/build.json)
cp "$exe" target/test/TinyFlow-tests.exe
export TINYFLOW_PCM=$(winepath -w "$fixture")
wine target/test/TinyFlow-tests.exe --nocapture --test-threads=1
